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
            # Un hijo frenado por el ThermalPacer (SIGSTOP) no atiende el
            # SIGTERM hasta reanudar: SIGCONT lo deja morir limpio.
            os.kill(pid, signal.SIGCONT)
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


# ---- Ritmo térmico (Kimetsu 2026-12-15, reinicio tras «Ignorar y seguir») ----
# El vigilante de la app frenó por SEVERE, Edward tocó «Ignorar y seguir» y la
# etapa pesada siguió a máxima carga sostenida (sonda UE + split + traducción,
# 4 procesos) hasta que el teléfono se reinició solo: no fue un crash de la
# app, fue la protección del equipo. Ignorar no puede significar «sin ningún
# límite»: significa seguir avanzando a un ritmo que el teléfono aguanta.
# Dos mecanismos, ninguno cancela la preparación:
#   * cool_pause: pausa cooperativa entre etapas y en el progreso de la
#     sonda UE cuando el SoC pasa COOL_AT, hasta RESUME_AT o un tope de
#     espera (si no enfría, se sigue igual: nunca un cuelgue infinito);
#   * ThermalPacer: hilo que SIGSTOPa a los hijos del porter (split,
#     traductor .NET, clang del host, compresor) si el SoC pasa
#     PACER_STOP_AT y los reanuda al enfriar. El porter mismo nunca se
#     detiene: es quien vigila y quien dice el motivo.
COOL_AT_C = 76.0
RESUME_AT_C = 68.0
PACER_STOP_AT_C = 80.0
PACER_RESUME_AT_C = 70.0
COOL_MAX_WAIT_S = 120.0
COOL_POLL_S = 2.0


def cool_pause(temp_fn=thermal_celsius, say_fn=None, progress_fn=None,
               max_wait=COOL_MAX_WAIT_S, poll=COOL_POLL_S,
               sleep_fn=time.sleep, clock=time.monotonic):
    """Pausa de enfriamiento cooperativa: si el SoC está a COOL_AT_C o más,
    espera a que baje a RESUME_AT_C, con tope max_wait segundos. Devuelve los
    segundos esperados (0 si no hacía falta o no se puede medir la
    temperatura: sin medición no se frena nada, como el resto de la guarda).
    Nunca cancela: al cumplirse el tope se sigue, porque un teléfono que no
    enfría en dos minutos tampoco va a enfriar esperando para siempre y el
    checkpoint hace que avanzar despacio no pierda trabajo."""
    temp = temp_fn()
    if temp is None or temp < COOL_AT_C:
        return 0.0
    if say_fn:
        say_fn(f'[RED] teléfono caliente ({temp:.0f} °C): la preparación '
               f'espera a que enfríe para no reiniciar el equipo; sigue sola '
               f'y retoma donde iba, sin empezar de cero')
    start = clock()
    while clock() - start < max_wait:
        if progress_fn:
            waited = int(clock() - start)
            progress_fn(f'enfriando el teléfono ({temp:.0f} °C, {waited} s): '
                        'la preparación sigue sola al bajar el calor')
        sleep_fn(poll)
        temp = temp_fn()
        if temp is None or temp <= RESUME_AT_C:
            break
    waited = clock() - start
    if say_fn and temp is not None:
        say_fn(f'preparación reanudada tras enfriar {waited:.0f} s '
               f'(SoC a {temp:.0f} °C)')
    return waited


def _signal_descendants(sig, root_pid=None):
    sent = []
    for pid in descendant_pids(root_pid):
        try:
            os.kill(pid, sig)
            sent.append(pid)
        except OSError:
            pass
    return sent


class ThermalPacer(threading.Thread):
    """Frena (SIGSTOP) a los hijos del porter cuando el SoC pasa
    PACER_STOP_AT_C y los reanuda (SIGCONT) al bajar a PACER_RESUME_AT_C o
    tras COOL_MAX_WAIT_S frenados, lo que pase primero. Solo hijos: el
    porter sigue vivo para vigilar, decir el motivo y cerrar limpio. Al
    parar el pacer, todo hijo frenado se reanuda siempre."""

    def __init__(self, temp_fn=thermal_celsius, say_fn=None,
                 poll=COOL_POLL_S, max_stop=COOL_MAX_WAIT_S,
                 signal_fn=_signal_descendants, clock=time.monotonic):
        super().__init__(daemon=True, name='kyvren-thermal-pacer')
        self.temp_fn, self.say_fn = temp_fn, say_fn
        self.poll, self.max_stop = poll, max_stop
        self.signal_fn, self.clock = signal_fn, clock
        self._stop = threading.Event()
        self.stopped_since = None

    def stop(self):
        self._stop.set()
        self._resume()

    def _resume(self):
        if self.stopped_since is not None:
            self.stopped_since = None
            self.signal_fn(signal.SIGCONT)

    def run(self):
        while not self._stop.wait(self.poll):
            temp = self.temp_fn()
            if temp is None:
                self._resume()
                continue
            if self.stopped_since is None:
                if temp >= PACER_STOP_AT_C:
                    self.stopped_since = self.clock()
                    self.signal_fn(signal.SIGSTOP)
                    if self.say_fn:
                        self.say_fn(
                            f'[RED] teléfono muy caliente ({temp:.0f} °C): '
                            'pauso los procesos de preparación hasta que '
                            'enfríe, para que el equipo no se reinicie; '
                            'sigue solo, sin perder lo hecho')
            elif temp <= PACER_RESUME_AT_C or \
                    self.clock() - self.stopped_since >= self.max_stop:
                self._resume()
                if self.say_fn:
                    self.say_fn(f'preparación reanudada (SoC a {temp:.0f} °C)')


def exclusive_port_lock(say_fn=None):
    """Candado exclusivo de preparación (Kimetsu 2026-12-15 18:30).

    La cola de la app es secuencial, pero un porter huérfano de una
    sesión anterior (app cerrada/reiniciada) seguía preparando FighterZ
    mientras Kimetsu entraba a la sonda Unreal: dos preparaciones a la
    vez saturaron la memoria y el sistema mató Kimetsu con señal 9 en
    check_graphics, con la extracción ya completa. El candado vive en
    el porter mismo: el segundo espera (con aviso) hasta que el
    primero termina, venga de donde venga. Wonder no se toca: su
    preparación ya era la única cuando compiló bien.
    """
    import fcntl
    import tempfile
    base = Path(os.environ.get('KYVREN_FILES') or tempfile.gettempdir())
    try:
        base.mkdir(parents=True, exist_ok=True)
        fh = open(base / '.kyvren-port.lock', 'a+')
    except OSError:
        return None
    waited = False
    while True:
        try:
            fcntl.flock(fh, fcntl.LOCK_EX | fcntl.LOCK_NB)
            break
        except OSError:
            if not waited and say_fn:
                say_fn('Otra preparación sigue corriendo en el teléfono: '
                       'espero a que termine para no saturar la memoria')
            waited = True
            time.sleep(2.0)
    return fh
