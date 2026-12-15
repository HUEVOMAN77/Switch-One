# Guarda anti-congelamiento de la preparación (Kimetsu, 2026-12-15).
#
# La preparación llenó el almacenamiento a cero (extracción de ~8,9 GB
# sobre 6,25 GB libres) y Android congeló/reinició el teléfono. La
# guarda de espacio previa (check_space) juzga antes de extraer, pero
# nada vigilaba DURANTE: otra app, la caché o una cuenta corta podían
# llevar el disco a cero a mitad de camino, y el sistema se congela
# antes de que cualquier error en español pueda decirse.
#
# Este módulo es la parte pura y testeable:
#   * un piso de espacio libre que nunca se cruza (1,5 GB): el vigilante
#     lo revisa cada pocos segundos y, si se cruza, frena a los hijos
#     del porter (extracción, traductor de shaders) dejando el
#     checkpoint y los parciales seguros para reanudar;
#   * el tope de workers de shaders según temperatura y memoria: con el
#     SoC caliente, menos procesos .NET a la vez (el plan por memoria de
#     porter/memory.py ya existía; esto suma el calor, que era el otro
#     camino al congelamiento en el Nova 10).
import os, shutil, signal, threading, time
from pathlib import Path

# Piso duro: la preparación se detiene antes de bajar de acá. 1,5 GB
# deja aire al sistema y a la app para seguir respondiendo y decir el
# motivo; con el piso en 1 GB el margen de check_space ya lo consumía
# la propia cuenta y cualquier escritura extra llegaba a cero.
FLOOR_FREE_BYTES = 1536 * 2**20
POLL_SECONDS = 2.0
# Dos lecturas seguidas bajo el piso: una sola puede ser un pico de
# caché del sistema que se libera solo.
BREACH_POLLS = 2


def free_bytes(path):
    """Bytes libres del volumen de `path` (sube hasta un ancestro que
    exista), o None si no se puede medir: sin medición no se frena."""
    where = Path(path)
    while not where.exists() and where.parent != where:
        where = where.parent
    try:
        return shutil.disk_usage(where).free
    except OSError:
        return None


def thermal_celsius(root='/sys/class/thermal'):
    """La temperatura más alta plausible de las zonas térmicas, en °C,
    o None si el teléfono no la expone (EMUI puede no dejar leerla).

    Las zonas reportan miligrados o grados según el kernel; se
    normaliza y se descartan lecturas absurdas (<0 o >120 °C). La zona
    de batería se salta: manda el SoC, que es lo que calienta la
    traducción de shaders."""
    best = None
    try:
        zones = sorted(Path(root).glob('thermal_zone*'))
    except OSError:
        return None
    for zone in zones:
        try:
            kind = (zone / 'type').read_text(errors='replace').strip().lower()
            if 'battery' in kind or 'batt' in kind:
                continue
            raw = float((zone / 'temp').read_text(errors='replace').strip())
        except (OSError, ValueError):
            continue
        celsius = raw / 1000.0 if raw > 200 else raw
        if 0 < celsius <= 120 and (best is None or celsius > best):
            best = celsius
    return best


def worker_cap(requested, avail_mb, temp_c):
    """Workers de shaders permitidos: el pedido (plan por memoria de
    porter/memory.py), recortado por calor y por memoria disponible.

    Calor: ≥75 °C un solo worker, ≥68 °C dos, ≥62 °C tres. Memoria:
    bajo 1.600 MB disponibles, dos como máximo aunque el plan haya
    pedido más al arrancar la etapa (la memoria se lee de nuevo acá:
    el split de adelante pudo comerse parte). Nunca cero: un worker
    con checkpoint siempre puede avanzar sin congelar."""
    cap = max(1, int(requested))
    if temp_c is not None:
        if temp_c >= 75:
            cap = min(cap, 1)
        elif temp_c >= 68:
            cap = min(cap, 2)
        elif temp_c >= 62:
            cap = min(cap, 3)
    if avail_mb is not None and avail_mb < 1600:
        cap = min(cap, 2)
    return max(1, cap)


def descendant_pids(root_pid=None, proc='/proc'):
    """PIDs descendientes de `root_pid` (sin incluirlo), leyendo /proc.

    Solo hijos del porter: la app y el sistema quedan fuera por
    construcción. Sin /proc (escritorio) devuelve vacío."""
    root_pid = root_pid or os.getpid()
    children = {}
    try:
        entries = os.listdir(proc)
    except OSError:
        return []
    for name in entries:
        if not name.isdigit():
            continue
        try:
            stat = Path(proc, name, 'stat').read_text(errors='replace')
            # comm puede llevar espacios y paréntesis: ppid es el
            # segundo campo tras el último ')'.
            ppid = int(stat[stat.rfind(')') + 2:].split()[1])
        except (OSError, ValueError, IndexError):
            continue
        children.setdefault(ppid, []).append(int(name))
    out, stack = [], list(children.get(root_pid, ()))
    while stack:
        pid = stack.pop()
        out.append(pid)
        stack.extend(children.get(pid, ()))
    return out


def stop_descendants(root_pid=None, grace=5.0):
    """SIGTERM a los hijos del porter y SIGKILL a los que sigan tras
    `grace` segundos. Devuelve los PIDs frenados. El porter mismo no
    se toca: es quien tiene que decir el motivo y cerrar limpio, y el
    checkpoint de shaders queda en disco para reanudar."""
    pids = descendant_pids(root_pid)
    for pid in pids:
        try:
            os.kill(pid, signal.SIGTERM)
        except OSError:
            pass
    deadline = time.time() + grace
    alive = list(pids)
    while alive and time.time() < deadline:
        time.sleep(0.1)
        alive = [pid for pid in alive if Path(f'/proc/{pid}').exists()]
    for pid in alive:
        try:
            os.kill(pid, signal.SIGKILL)
        except OSError:
            pass
    return pids


class DiskWatchdog(threading.Thread):
    """Vigila el piso de espacio libre durante la preparación.

    Al cruzarlo (dos lecturas seguidas), llama `on_breach(free)` una
    sola vez: el porter frena a sus hijos y levanta el error en
    español. Daemon: nunca retiene el cierre del proceso."""

    def __init__(self, path, on_breach, floor=FLOOR_FREE_BYTES,
                 poll=POLL_SECONDS, free_fn=free_bytes):
        super().__init__(daemon=True, name='kyvren-disk-watchdog')
        self.path, self.on_breach = path, on_breach
        self.floor, self.poll, self.free_fn = floor, poll, free_fn
        self._stop = threading.Event()
        self.breached = False

    def stop(self):
        self._stop.set()

    def run(self):
        under = 0
        while not self._stop.wait(self.poll):
            free = self.free_fn(self.path)
            if free is None or free >= self.floor:
                under = 0
                continue
            under += 1
            if under >= BREACH_POLLS and not self.breached:
                self.breached = True
                try:
                    self.on_breach(free)
                except Exception:
                    pass   # frenar nunca debe tumbar al vigilante
                return
