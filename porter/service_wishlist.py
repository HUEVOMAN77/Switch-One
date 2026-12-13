"""Cazador de servicios (KYVREN 1.2 «MOTOR ADAPTATIVO», Fase 3).

La compatibilidad se guía por datos, no por corazonadas: este módulo lee la
evidencia que las corridas reales ya dejan — el `run-summary.json` de la
Fase 0 (`stubs_called` con conteo, `imports_missing`, desenlace, frames) y
el registro del host (`UNIMPL <nombre>` al primer llamado y el informe
`stubs_called_report` al salir o crashear, `hle.c`) — agrega por servicio
`nn::` y por import faltante, y escribe `docs/SERVICE_WISHLIST.md` rankeado
con la evidencia al lado: qué juegos lo piden, cuántas veces, en cuántos
títulos aparece y cuánto pesa en los fallos.

La entrada es lo que Edward ya comparte sin pasos extra: el zip de
«Compartir registro» (trae `game.txt`, `log.txt`, `log.prev.txt`,
`run-summary.json` y `run-summary.prev.json`), una carpeta de paquetes o
de registros sueltos, o archivos individuales. Cada par
summary/registro con el mismo sufijo (`` y `.prev`) es una corrida; el
summary manda en los conteos y el registro aporta los nombres que el
summary truncó (tope de 256) o que no llegó a escribir.

Reglas de honestidad, las mismas del resto de la capa:

- Importado no es llamado: solo los stubs que el juego llamó son trabajo.
  Los importados y nunca llamados van en su propia sección, sin rankear
  como si bloquearan.
- Un JSON parcial o corrupto no tumba la herramienta ni se lee como
  «cero stubs»: se reporta como problema, se rescata lo que se pueda
  (título y desenlace) y esa corrida queda marcada sin datos de stubs.
- Una lista truncada (`stubs_called_truncated` /
  `imports_missing_truncated`) hace de cada conteo una cota inferior, y
  el documento lo dice.
- La misma corrida compartida dos veces (mismo summary byte a byte en
  contenido) se cuenta una vez y el duplicado se anota.
- Nada aquí marca un servicio como resuelto: eso solo lo dice una
  corrida real posterior con el stub ya implementado y sin llamar.

Uso:

    python3 -m porter.service_wishlist <zip|carpeta|archivo>... \
        [--out docs/SERVICE_WISHLIST.md] [--json wishlist.json]

Sin `--out` escribe el documento en stdout. Código de salida 0 aunque
haya archivos corruptos (van reportados en el documento); 2 si una ruta
de entrada no existe, para no pisar el wishlist por un error de tipeo.
"""
import argparse
import hashlib
import json
import re
import sys
import zipfile
from collections import defaultdict
from dataclasses import dataclass, field
from pathlib import Path

# Desenlaces de dm_run_summary_write / stubs_called_report y su clase.
# "exited" con 0 frames no es un éxito: el juego salió sin dibujar (p. ej.
# el lector de montaje rechazó el dump), así que pesa como fallo temprano,
# separado del crash para no disfrazar ninguno de los dos.
FAILED = "fallo"
EARLY = "salida temprana"
OK = "ok"
INTERRUPTED = "interrumpida"
UNKNOWN = "desconocido"
BAD_CLASSES = (FAILED, EARLY)

_SUMMARY_RE = re.compile(r"^run-summary(.*)\.json$")
_LOG_RE = re.compile(r"^log(.*)\.txt$")
# El formato exacto de hle.c: `UNIMPL <nombre> (x0=... x1=... x2=...)`.
# Sin el `(x0=` la prosa del encabezado ("each logs UNIMPL when the game
# first calls it") inventaba un stub llamado «when» en cada corrida real.
_UNIMPL_RE = re.compile(r"\bUNIMPL\s+(\S+)\s+\(x0=")
_STUB_CALLED_RE = re.compile(r"stub called \d+/\d+:\s+(\S+)\s+\((\d+) calls?\)")
_STUBS_CALLED_HEAD_RE = re.compile(
    r"stubs called \(([^)]*)\):\s+(\d+) of (\d+) imported")
_STUB_SERVICE_RE = re.compile(r"stub service (nn::\S+):\s+(\d+) missing")
_STUBS_HEAD_RE = re.compile(r"\bstubs=(\d+) \(imports with no implementation")


def service_of(name):
    """El servicio `nn::` de un nombre mangled, como `stub_service` en hle.c.

    `_ZN2nn2fs8MountRomEPKc` -> `nn::fs`. None para un nombre C plano o
    uno que no calza: agrupar mal es peor que no agrupar.
    """
    p = name
    if p.startswith("_ZNK2nn"):
        p = p[7:]
    elif p.startswith("_ZN2nn"):
        p = p[6:]
    else:
        return None
    m = re.match(r"(\d+)", p)
    if not m:
        return None
    n = int(m.group(1))
    rest = p[m.end():]
    if not n or len(rest) < n:
        return None
    return "nn::" + rest[:n]


def display_name(name):
    """`_ZN2nn2fs8MountRomEPKc` -> `nn::fs::MountRom`; si no parsea, el crudo.

    Solo para leer el documento: la identidad de un stub es siempre su
    nombre crudo, que es el que el registro y el summary traen.
    """
    p = name
    if p.startswith("_ZNK"):
        p = p[4:]
    elif p.startswith("_ZN"):
        p = p[3:]
    else:
        return name
    parts = []
    while p and p[0].isdigit():
        m = re.match(r"(\d+)", p)
        n = int(m.group(1))
        rest = p[m.end():]
        if not n or len(rest) < n:
            return name
        parts.append(rest[:n])
        p = rest[n:]
    if len(parts) < 2 or not p.startswith("E"):
        return name
    return "::".join(parts)


@dataclass
class StubCall:
    name: str
    calls: object = None          # int, o None si solo se sabe que llamó (>=1)
    source: str = "summary"       # summary | log


@dataclass
class Run:
    source: str                   # nombre del zip/carpeta, sin rutas del jugador
    title_id: str = ""
    game_name: str = ""
    outcome: str = ""
    frames: object = None         # int o None si no se midió / no se pudo leer
    mode: str = ""
    fps_mean: object = None
    stubs_called: list = field(default_factory=list)      # list[StubCall]
    imports_missing: list = field(default_factory=list)   # list[str]
    stubs_truncated: int = 0
    imports_truncated: int = 0
    stubs_known: bool = True      # False: summary corrupto, no es "cero stubs"
    fingerprint: str = ""

    @property
    def outcome_class(self):
        if self.outcome == "crashed":
            return FAILED
        if self.outcome in ("exited", "shutdown"):
            if self.frames is None:
                return UNKNOWN
            return OK if self.frames > 1 else EARLY
        if self.outcome == "running":
            return INTERRUPTED
        return UNKNOWN

    @property
    def title_key(self):
        return (self.title_id or self.game_name or "(sin título)").upper()

    @property
    def title_label(self):
        if self.game_name and self.title_id:
            return f"{self.game_name} ({self.title_id.upper()})"
        return self.game_name or self.title_id.upper() or "(sin título)"


@dataclass
class Evidence:
    runs: list = field(default_factory=list)
    problems: list = field(default_factory=list)   # str, en español
    duplicates: int = 0
    sources: list = field(default_factory=list)    # nombres de entrada leídos


def _as_int(value):
    if isinstance(value, bool):
        return None
    if isinstance(value, int):
        return value
    if isinstance(value, float) and value.is_integer():
        return int(value)
    return None


def _parse_summary(text, source, problems):
    """Un run-summary.json -> Run parcial. Corrupto: problema + rescate."""
    run = Run(source=source)
    try:
        data = json.loads(text)
    except (ValueError, TypeError) as exc:
        run.stubs_known = False
        problems.append(
            f"`{source}`: run-summary ilegible ({exc.__class__.__name__}); "
            "la corrida se cuenta sin datos de stubs, no como cero stubs.")
        # Rescate honesto: título y desenlace si el texto los trae; el
        # resto queda desconocido, nunca inventado.
        m = re.search(r'"title_id"\s*:\s*"([0-9A-Fa-f]{16})"', text or "")
        if m:
            run.title_id = m.group(1)
        m = re.search(r'"outcome"\s*:\s*"([a-z]+)"', text or "")
        if m:
            run.outcome = m.group(1)
        run.fingerprint = hashlib.sha256((text or "").encode()).hexdigest()
        return run
    if not isinstance(data, dict):
        run.stubs_known = False
        problems.append(f"`{source}`: run-summary no es un objeto JSON; "
                        "la corrida se cuenta sin datos de stubs.")
        run.fingerprint = hashlib.sha256((text or "").encode()).hexdigest()
        return run
    run.fingerprint = hashlib.sha256(
        json.dumps(data, sort_keys=True).encode()).hexdigest()
    if isinstance(data.get("title_id"), str):
        run.title_id = data["title_id"]
    if isinstance(data.get("outcome"), str):
        run.outcome = data["outcome"]
    if isinstance(data.get("mode"), str):
        run.mode = data["mode"]
    run.frames = _as_int(data.get("frames"))
    fps = data.get("fps_mean")
    run.fps_mean = fps if isinstance(fps, (int, float)) and not isinstance(fps, bool) else None
    called = data.get("stubs_called")
    if isinstance(called, list):
        for entry in called:
            if isinstance(entry, dict) and isinstance(entry.get("name"), str) and entry["name"]:
                run.stubs_called.append(
                    StubCall(entry["name"], _as_int(entry.get("calls")), "summary"))
            elif isinstance(entry, str) and entry:
                run.stubs_called.append(StubCall(entry, None, "summary"))
            else:
                problems.append(f"`{source}`: entrada de stubs_called sin nombre; se salta.")
    elif called is not None:
        run.stubs_known = False
        problems.append(f"`{source}`: stubs_called no es una lista; stubs desconocidos.")
    imports = data.get("imports_missing")
    if isinstance(imports, list):
        run.imports_missing = [n for n in imports if isinstance(n, str) and n]
    elif imports is not None:
        problems.append(f"`{source}`: imports_missing no es una lista; se ignora.")
    run.stubs_truncated = _as_int(data.get("stubs_called_truncated")) or 0
    run.imports_truncated = _as_int(data.get("imports_missing_truncated")) or 0
    return run


def _parse_log(text):
    """Lo que el registro dice de stubs: {nombre: llamadas|None}, desenlace.

    `stub called k/n: NOMBRE (M calls)` trae el conteo exacto; `UNIMPL
    NOMBRE` solo prueba que llamó al menos una vez (conteo None). El
    encabezado `stubs called (crash|nnMain returned|...)` da el desenlace
    cuando no hay summary.
    """
    calls = {}
    for m in _STUB_CALLED_RE.finditer(text):
        calls[m.group(1)] = int(m.group(2))
    for m in _UNIMPL_RE.finditer(text):
        calls.setdefault(m.group(1), None)
    outcome = ""
    head = None
    for m in _STUBS_CALLED_HEAD_RE.finditer(text):
        head = m          # el último informe es el de la salida/crash
    if head:
        why = head.group(1).strip().lower()
        if "crash" in why:
            outcome = "crashed"
        elif "returned" in why or "shutdown" in why or "exit" in why:
            outcome = "exited"
    return calls, outcome


def _parse_game_txt(text):
    name, title = "", ""
    for line in (text or "").splitlines():
        if line.startswith("game:"):
            name = line[5:].strip()
        elif line.startswith("title id:"):
            title = line[9:].strip()
    return name, title


def _runs_from_container(files, source, problems):
    """files: {basename: texto} de un zip o carpeta -> list[Run].

    Empareja por sufijo: run-summary.json con log.txt (la última corrida)
    y run-summary.prev.json con log.prev.txt (la anterior), que es como
    «Compartir registro» los empaqueta. Un registro sin summary es una
    corrida solo-registro; un summary sin registro, solo-summary.
    """
    game_name, game_title = _parse_game_txt(files.get("game.txt", ""))
    summaries, logs = {}, {}
    for base, text in files.items():
        m = _SUMMARY_RE.match(base)
        if m:
            summaries[m.group(1)] = text
            continue
        m = _LOG_RE.match(base)
        if m:
            logs[m.group(1)] = text
    runs = []
    for suffix in sorted(set(summaries) | set(logs)):
        if suffix in summaries:
            run = _parse_summary(summaries[suffix], source, problems)
        else:
            run = Run(source=source)
            run.fingerprint = hashlib.sha256(logs[suffix].encode()).hexdigest()
        if suffix in logs:
            log_calls, log_outcome = _parse_log(logs[suffix])
            known = {s.name: s for s in run.stubs_called}
            for name, calls in sorted(log_calls.items()):
                if name in known:
                    if known[name].calls is None and calls is not None:
                        known[name].calls = calls
                else:
                    # El summary truncó a 256 o no llegó: el registro
                    # nombra el stub y eso es evidencia, con su fuente.
                    run.stubs_called.append(StubCall(name, calls, "log"))
                    if name not in run.imports_missing:
                        run.imports_missing.append(name)
            if not run.outcome and log_outcome:
                run.outcome = log_outcome
            if suffix not in summaries:
                run.stubs_known = True
        if not run.title_id and game_title:
            run.title_id = game_title
        if game_name:
            run.game_name = game_name
        runs.append(run)
    return runs


def _read_zip(path, problems):
    containers = defaultdict(dict)
    try:
        with zipfile.ZipFile(path) as zf:
            for info in zf.infolist():
                if info.is_dir():
                    continue
                base = Path(info.filename).name
                if base == "game.txt" or _SUMMARY_RE.match(base) or _LOG_RE.match(base):
                    try:
                        text = zf.read(info).decode("utf-8", "replace")
                    except Exception as exc:  # zip dañado: se reporta, no se cae
                        problems.append(f"`{path.name}`: no se pudo leer "
                                        f"`{info.filename}` ({exc.__class__.__name__}).")
                        continue
                    containers[str(Path(info.filename).parent)][base] = text
    except (zipfile.BadZipFile, OSError) as exc:
        problems.append(f"`{path.name}`: zip ilegible ({exc.__class__.__name__}); se salta.")
        return []
    runs = []
    for _folder, files in sorted(containers.items()):
        runs += _runs_from_container(files, path.name, problems)
    return runs


def _read_dir(path, problems):
    containers = defaultdict(dict)
    for p in sorted(path.rglob("*")):
        if not p.is_file():
            continue
        if p.suffix.lower() == ".zip":
            continue            # los zip dentro de una carpeta se leen aparte
        if p.name == "game.txt" or _SUMMARY_RE.match(p.name) or _LOG_RE.match(p.name):
            try:
                containers[str(p.parent)][p.name] = p.read_text(
                    encoding="utf-8", errors="replace")
            except OSError as exc:
                problems.append(f"`{p.name}`: no se pudo leer ({exc.__class__.__name__}).")
    runs = []
    for folder, files in sorted(containers.items()):
        label = Path(folder).name or path.name
        runs += _runs_from_container(files, label, problems)
    for p in sorted(path.rglob("*.zip")):
        runs += _read_zip(p, problems)
    return runs


def collect(paths):
    """Lee todas las entradas y devuelve Evidence deduplicada.

    Lanza FileNotFoundError si una ruta no existe: un error de tipeo no
    debe producir un wishlist vacío que pise el bueno.
    """
    ev = Evidence()
    seen = set()
    for raw in paths:
        path = Path(raw)
        if not path.exists():
            raise FileNotFoundError(str(path))
        ev.sources.append(path.name)
        if path.is_dir():
            runs = _read_dir(path, ev.problems)
        elif path.suffix.lower() == ".zip":
            runs = _read_zip(path, ev.problems)
        elif _SUMMARY_RE.match(path.name) or _LOG_RE.match(path.name) or path.name == "game.txt":
            files = {path.name: path.read_text(encoding="utf-8", errors="replace")}
            # El game.txt hermano nombra la corrida suelta, si está.
            sibling = path.parent / "game.txt"
            if path.name != "game.txt" and sibling.is_file():
                files["game.txt"] = sibling.read_text(encoding="utf-8", errors="replace")
            runs = _runs_from_container(files, path.name, ev.problems)
        else:
            ev.problems.append(f"`{path.name}`: no es zip, carpeta, "
                               "run-summary ni registro; se salta.")
            runs = []
        for run in runs:
            if run.fingerprint and run.fingerprint in seen:
                ev.duplicates += 1
                continue
            seen.add(run.fingerprint)
            ev.runs.append(run)
    return ev


@dataclass
class StubAgg:
    name: str
    titles: set = field(default_factory=set)        # title_key donde llamó
    bad_titles: set = field(default_factory=set)    # ...en corrida mala
    runs: int = 0                                   # corridas donde llamó
    bad_runs: int = 0                               # fallo o salida temprana
    ok_runs: int = 0
    other_runs: int = 0                             # interrumpida/desconocido
    total_calls: int = 0                            # solo conteos conocidos
    unknown_call_runs: int = 0                      # llamó, conteo no medido
    imported_runs: int = 0                          # importado sin llamar
    imported_titles: set = field(default_factory=set)
    per_title: dict = field(default_factory=dict)   # label -> [corridas, llamadas|None, clases]

    @property
    def service(self):
        return service_of(self.name)

    @property
    def failure_weight(self):
        """Fracción de las corridas donde llamó que terminaron mal."""
        return self.bad_runs / self.runs if self.runs else 0.0

    def rank_key(self):
        # Primero lo que aparece en fallos, después alcance (títulos) y
        # recién después volumen de llamadas: un stub llamado un millón
        # de veces en un juego que corre bien no bloquea a nadie.
        return (-self.bad_runs, -len(self.bad_titles), -len(self.titles),
                -self.runs, -self.total_calls, self.name)


def aggregate(runs):
    """{nombre crudo: StubAgg} desde las corridas, llamados e importados."""
    aggs = {}
    for run in runs:
        called_names = set()
        for stub in run.stubs_called:
            called_names.add(stub.name)
            agg = aggs.setdefault(stub.name, StubAgg(stub.name))
            agg.titles.add(run.title_key)
            agg.runs += 1
            cls = run.outcome_class
            if cls in BAD_CLASSES:
                agg.bad_runs += 1
                agg.bad_titles.add(run.title_key)
            elif cls == OK:
                agg.ok_runs += 1
            else:
                agg.other_runs += 1
            if stub.calls is None:
                agg.unknown_call_runs += 1
            else:
                agg.total_calls += stub.calls
            slot = agg.per_title.setdefault(run.title_label, [0, 0, []])
            slot[0] += 1
            if stub.calls is not None:
                slot[1] += stub.calls
            if cls not in slot[2]:
                slot[2].append(cls)
        for name in run.imports_missing:
            if name in called_names:
                continue        # importado y llamado: ya contó arriba
            agg = aggs.setdefault(name, StubAgg(name))
            agg.imported_runs += 1
            agg.imported_titles.add(run.title_key)
    return aggs


def service_rollup(aggs):
    """{servicio: resumen} solo con stubs llamados: un servicio entero
    faltante es un trabajo; una función suelta en un servicio servido, otro."""
    out = {}
    for agg in aggs.values():
        if not agg.runs:
            continue
        svc = agg.service or "(sin servicio nn::)"
        slot = out.setdefault(svc, {"stubs": set(), "titles": set(),
                                    "bad_titles": set(), "bad_runs": 0,
                                    "runs": 0, "total_calls": 0})
        slot["stubs"].add(agg.name)
        slot["titles"] |= agg.titles
        slot["bad_titles"] |= agg.bad_titles
        slot["bad_runs"] += agg.bad_runs
        slot["runs"] += agg.runs
        slot["total_calls"] += agg.total_calls
    return out


def _esc(text):
    return str(text).replace("|", "\\|")


def _calls_text(agg):
    if agg.unknown_call_runs and agg.total_calls:
        return f"{agg.total_calls} (+{agg.unknown_call_runs} corrida(s) sin conteo)"
    if agg.unknown_call_runs:
        return f"≥{agg.unknown_call_runs} (sin conteo exacto)"
    return str(agg.total_calls)


def render_markdown(ev):
    runs = ev.runs
    aggs = aggregate(runs)
    called = sorted((a for a in aggs.values() if a.runs), key=lambda a: a.rank_key())
    imported_only = sorted((a for a in aggs.values() if not a.runs),
                           key=lambda a: (-len(a.imported_titles), -a.imported_runs, a.name))
    titles = {}
    for run in runs:
        titles.setdefault(run.title_key, run.title_label)
    bad_runs = [r for r in runs if r.outcome_class in BAD_CLASSES]
    truncated = [r for r in runs if r.stubs_truncated or r.imports_truncated]
    unknown_stubs = [r for r in runs if not r.stubs_known]

    lines = []
    lines.append("# SERVICE_WISHLIST — qué servicios faltan, según las corridas reales")
    lines.append("")
    lines.append("Generado por `porter/service_wishlist.py` (KYVREN 1.2, Fase 3) desde la")
    lines.append("evidencia de corridas reales: `run-summary.json` + registro del host, tal")
    lines.append("como salen de «Compartir registro». No editar a mano: se regenera con")
    lines.append("`python3 -m porter.service_wishlist <zips o carpetas> --out docs/SERVICE_WISHLIST.md`.")
    lines.append("Nada aquí está marcado resuelto: un servicio sale de esta lista cuando una")
    lines.append("corrida real posterior ya no lo llama, no antes.")
    lines.append("")
    lines.append("## Evidencia leída")
    lines.append("")
    lines.append(f"- Fuentes: {', '.join('`' + s + '`' for s in ev.sources) or '(ninguna)'}.")
    lines.append(f"- Corridas: {len(runs)} en {len(titles)} título(s); "
                 f"{len(bad_runs)} terminaron mal (fallo o salida sin dibujar), "
                 f"{sum(1 for r in runs if r.outcome_class == OK)} salieron bien, "
                 f"{sum(1 for r in runs if r.outcome_class == INTERRUPTED)} interrumpidas, "
                 f"{sum(1 for r in runs if r.outcome_class == UNKNOWN)} de desenlace desconocido.")
    if ev.duplicates:
        lines.append(f"- Corridas duplicadas (misma evidencia compartida dos veces), "
                     f"contadas una vez: {ev.duplicates}.")
    if truncated:
        lines.append(f"- {len(truncated)} corrida(s) traen la lista de stubs truncada "
                     "(tope de 256 del summary): sus conteos son cotas inferiores.")
    if unknown_stubs:
        lines.append(f"- {len(unknown_stubs)} corrida(s) sin datos de stubs legibles "
                     "(summary corrupto): no cuentan como cero stubs.")
    lines.append("")
    if runs:
        lines.append("| Juego | Modo | Desenlace | Frames | fps medio | Stubs llamados | Imports sin implementación |")
        lines.append("|---|---|---|---|---|---|---|")
        for run in sorted(runs, key=lambda r: (r.title_label, r.source, r.outcome)):
            stubs = (str(len(run.stubs_called)) if run.stubs_known else "sin datos")
            if run.stubs_truncated:
                stubs += f" (+{run.stubs_truncated} truncados)"
            imports = str(len(run.imports_missing))
            if run.imports_truncated:
                imports += f" (+{run.imports_truncated} truncados)"
            fps = f"{run.fps_mean:.2f}" if run.fps_mean is not None else "—"
            frames = str(run.frames) if run.frames is not None else "—"
            lines.append(f"| {_esc(run.title_label)} | {run.mode or '—'} | "
                         f"{run.outcome or 'desconocido'} ({run.outcome_class}) | {frames} | "
                         f"{fps} | {stubs} | {imports} |")
        lines.append("")
    if ev.problems:
        lines.append("### Problemas al leer la evidencia")
        lines.append("")
        for problem in ev.problems:
            lines.append(f"- {problem}")
        lines.append("")

    lines.append("## Ranking: stubs que los juegos llamaron y la capa no implementa")
    lines.append("")
    if not called:
        lines.append("**Ningún stub llamado en la evidencia leída.** Con cero stubs llamados no")
        lines.append("hay candidato top-1 que implementar sin inventar: los fallos de estas")
        lines.append("corridas no vinieron de un servicio faltante que el juego haya pedido,")
        lines.append("o la corrida murió antes de pedirlo. El mecanismo queda listo y el")
        lines.append("ranking se llena solo con la primera corrida que llame un stub.")
        lines.append("")
    else:
        lines.append("Orden: primero los que aparecen en corridas que terminaron mal, después")
        lines.append("alcance (títulos), después volumen de llamadas. «Peso en fallos» es la")
        lines.append("fracción de las corridas donde llamó que terminaron mal; aparecer en un")
        lines.append("fallo no prueba que lo causó (el stub devuelve 0 y el juego sigue), pero")
        lines.append("es la primera pista que hay que mirar, empezando por el nº 1.")
        lines.append("")
        lines.append("| # | Stub | Servicio | Títulos | Corridas | Mal / bien / otra | Peso en fallos | Llamadas | Qué juegos lo piden (corridas, desenlaces) |")
        lines.append("|---|---|---|---|---|---|---|---|---|")
        for i, agg in enumerate(called, 1):
            who = "; ".join(
                f"{_esc(label)} ×{slot[0]} ({', '.join(slot[2])})"
                for label, slot in sorted(agg.per_title.items()))
            lines.append(
                f"| {i} | `{_esc(display_name(agg.name))}`<br>`{_esc(agg.name)}` | "
                f"{agg.service or '—'} | {len(agg.titles)} | {agg.runs} | "
                f"{agg.bad_runs} / {agg.ok_runs} / {agg.other_runs} | "
                f"{agg.failure_weight:.0%} | {_calls_text(agg)} | {who} |")
        lines.append("")
        top = called[0]
        lines.append(f"### Primer candidato: `{display_name(top.name)}`")
        lines.append("")
        lines.append(f"Evidencia: llamado en {top.runs} corrida(s) de {len(top.titles)} "
                     f"título(s), {top.bad_runs} de ellas terminaron mal "
                     f"(peso en fallos {top.failure_weight:.0%}), "
                     f"{_calls_text(top)} llamadas contadas. Antes de implementarlo hay que")
        lines.append("confirmar en el registro de una de esas corridas que el fallo viene")
        lines.append("después del `UNIMPL` y no de otra causa; la implementación va aditiva")
        lines.append("y reversible en el HLE, referenciando documentación pública del")
        lines.append("servicio, y solo se marca resuelto cuando una corrida real posterior")
        lines.append("del mismo juego ya no lo llama y pasa de donde antes caía.")
        lines.append("")

    rollup = service_rollup(aggs)
    if rollup:
        lines.append("## Por servicio `nn::` (solo stubs llamados)")
        lines.append("")
        lines.append("| Servicio | Stubs distintos | Títulos | Corridas malas / total | Llamadas |")
        lines.append("|---|---|---|---|---|")
        for svc, slot in sorted(rollup.items(),
                                key=lambda kv: (-kv[1]["bad_runs"], -len(kv[1]["titles"]),
                                                -kv[1]["total_calls"], kv[0])):
            lines.append(f"| {svc} | {len(slot['stubs'])} | {len(slot['titles'])} | "
                         f"{slot['bad_runs']} / {slot['runs']} | {slot['total_calls']} |")
        lines.append("")

    lines.append("## Importados y nunca llamados (no bloquean: no se rankean)")
    lines.append("")
    if not imported_only:
        lines.append("Ninguno en la evidencia leída.")
    else:
        lines.append("El juego los nombra pero ninguna corrida los llamó: implementarlos hoy")
        lines.append("sería trabajo a ciegas. Si una corrida futura los llama, suben solos al")
        lines.append("ranking de arriba.")
        lines.append("")
        lines.append("| Stub | Servicio | Títulos que lo importan | Corridas |")
        lines.append("|---|---|---|---|")
        for agg in imported_only:
            lines.append(f"| `{_esc(display_name(agg.name))}`<br>`{_esc(agg.name)}` | "
                         f"{agg.service or '—'} | {len(agg.imported_titles)} | {agg.imported_runs} |")
    lines.append("")
    lines.append("## Qué evidencia falta y cómo se junta")
    lines.append("")
    lines.append("- Cada corrida nueva aporta si Edward toca «Compartir registro» en ese juego")
    lines.append("  después de jugar o de que falle: el zip ya trae `run-summary.json`, el")
    lines.append("  anterior (`.prev`) y ambos registros, sin pasos extra. Con esos zips se")
    lines.append("  regenera este documento y el ranking se actualiza solo.")
    lines.append("- Hacen falta sobre todo corridas de juegos que hoy no arrancan o caen:")
    lines.append("  un stub llamado justo antes de un crash es el candidato; un juego que")
    lines.append("  corre bien llamando stubs dice qué se puede implementar sin riesgo.")
    lines.append("- Una sola corrida no alcanza para declarar un servicio «el que bloquea»:")
    lines.append("  el peso en fallos y los títulos distintos son la señal, y la confirmación")
    lines.append("  es siempre la corrida posterior a implementarlo.")
    lines.append("")
    return "\n".join(lines)


def to_json(ev):
    """La misma evidencia en máquina, para las fases siguientes."""
    aggs = aggregate(ev.runs)
    called = sorted((a for a in aggs.values() if a.runs), key=lambda a: a.rank_key())
    return {
        "sources": ev.sources,
        "runs": len(ev.runs),
        "duplicates_skipped": ev.duplicates,
        "problems": ev.problems,
        "ranking": [{
            "name": a.name,
            "display": display_name(a.name),
            "service": a.service,
            "titles": len(a.titles),
            "runs": a.runs,
            "bad_runs": a.bad_runs,
            "ok_runs": a.ok_runs,
            "other_runs": a.other_runs,
            "failure_weight": round(a.failure_weight, 4),
            "total_calls": a.total_calls,
            "unknown_call_runs": a.unknown_call_runs,
        } for a in called],
        "imported_never_called": sorted(
            a.name for a in aggs.values() if not a.runs),
    }


def main(argv=None):
    parser = argparse.ArgumentParser(
        description="Rankea los servicios/imports faltantes desde la evidencia "
                    "de corridas reales (run-summary.json + registro).")
    parser.add_argument("paths", nargs="+",
                        help="zips de «Compartir registro», carpetas o archivos sueltos")
    parser.add_argument("--out", help="dónde escribir el wishlist (default: stdout)")
    parser.add_argument("--json", help="también escribir la evidencia en JSON")
    args = parser.parse_args(argv)
    try:
        ev = collect(args.paths)
    except FileNotFoundError as exc:
        print(f"service_wishlist: no existe: {exc}", file=sys.stderr)
        return 2
    doc = render_markdown(ev)
    if args.out:
        Path(args.out).write_text(doc, encoding="utf-8")
    else:
        sys.stdout.write(doc)
    if args.json:
        Path(args.json).write_text(
            json.dumps(to_json(ev), indent=2, ensure_ascii=False) + "\n",
            encoding="utf-8")
    for problem in ev.problems:
        print(f"service_wishlist: {problem}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
