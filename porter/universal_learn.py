"""Universal aprende de los perfiles (KYVREN Sistema Dual, Fase 2).

La ruta universal ignoraba el perfil a propósito: en el teléfono el perfil
importado ni siquiera se copiaba a dm/games (sync_profile solo corría en la
ruta clásica), así que patch_nso.py no veía sus MATCH_* y el pack perdía sus
filas env y sus constantes de comportamiento (fps_target incluido). En un
checkout de escritorio, en cambio, los CUTS/STUBS por build ID y los MATCH_*
del perfil seleccionado por DM_GAME ya se aplicaban solos, sin interruptor,
sin registro y sin que el OFF del jugador pudiera evitarlo.

Este módulo es la parte pura del aprendizaje; la preparación
(porter/phone_port.py) lo aplica por los caminos que ya existen, sin
implementación paralela:

- Los parches de código van por el rewriter de siempre (patch_nso.py): la
  preparación copia el perfil importado a dm/games (profiles_layer, como la
  ruta clásica) y DM_GAME ya nombra el título, así que MATCH_CUTS,
  MATCH_STUBS, MATCH_FRAME_STEP y los CUTS/STUBS/FRAME_STEP por build ID se
  aplican igual que en un port con perfil. Los parches de SDK y de motor
  (sdk_patches.py / engine_patches.py) ya eran universales y lo siguen
  siendo, también con el aprendizaje apagado: son arreglos de la capa, no
  del perfil.
- Las filas env de android.tsv, las constantes de comportamiento de
  game.tsv y online_sdk entran como ajustes (universal.Adjustment con
  source='profile') ANTES de las excepciones de una línea y de la
  recuperación, así que apply_adjustments les da la precedencia pedida sin
  código nuevo: usuario > excepción > perfil > default universal. El
  usuario gana por sus caminos de siempre (fps_target del pack, el lift de
  la Fase 1 y los ajustes del pack); la excepción gana porque va después.
- DM_UNIVERSAL_LEARN (settings.tsv, default 1) viaja en env.txt y el host
  lo nombra en el registro; el OFF por juego vive en settings.txt del pack
  (universal_learn=0, como fps_target) o en --no-universal-learn, y la
  preparación lo respeta de verdad: no copia el perfil y le dice al
  rewriter DM_UNIVERSAL_LEARN=0 para que salte los parches de ese perfil
  aunque el árbol los tenga (patch_nso.py).
- Solo se aprende de un perfil para este título cuyo build registrado
  coincide con un módulo presente, o que trae reglas MATCH_* (el matcher
  verifica huellas función a función y salta lo que no calza). Un perfil de
  otro build sin MATCH no enseña nada: sus constantes no están probadas
  para este build.
- La huella (fingerprint) cubre game.tsv + android.tsv + patches.py: el
  sello de montaje la guarda y un perfil cambiado invalida los módulos en
  caché (phone_port.extract), igual que fps_build/fps_cuts de la Fase 1.

Nada de esto afirma compatibilidad: cuántos parches se inyectaron lo dice
el registro de preparación en español, y si el juego arranca lo dice la
corrida en el teléfono (docs/SISTEMA_DUAL.md, guion de la Fase 2).
"""
import ast
import hashlib
import json
import re
from pathlib import Path

from porter import universal

# Las constantes de comportamiento de game.tsv que un perfil puede enseñar:
# las mismas que una excepción cfg puede declarar (universal.CFG_EXCEPTION_KEYS).
# Identidad, módulos y partición de memoria NO se aprenden: se deducen de los
# archivos del juego, y un perfil viejo no debe pisar esa deducción.
CFG_KEYS = universal.CFG_EXCEPTION_KEYS

PATCH_TABLES = ('CUTS', 'STUBS', 'FRAME_STEP')
MATCH_TABLES = ('MATCH_CUTS', 'MATCH_STUBS', 'MATCH_FRAME_STEP')


class Learned:
    """Lo que un perfil enseña a la preparación universal de su juego."""

    def __init__(self, title_id, name, status, profile_dir, fingerprint,
                 patch_count, match_count, adjustments, fps_target, fps_ceiling):
        self.title_id = title_id
        self.name = name
        self.status = status
        self.dir = profile_dir
        self.fingerprint = fingerprint
        self.patch_count = patch_count    # CUTS/STUBS/FRAME_STEP de los builds presentes
        self.match_count = match_count    # reglas MATCH_* que el matcher intentará
        self.adjustments = adjustments    # universal.Adjustment source='profile'
        self.fps_target = fps_target      # el cap del perfil (0 = ninguno declarado)
        self.fps_ceiling = fps_ceiling

    @property
    def total_patches(self):
        return self.patch_count + self.match_count

    def describe(self):
        """La línea del registro de preparación, en español claro."""
        return (f'aprendí del perfil {self.name} ({self.title_id}): '
                f'{self.total_patches} parches'
                + (f' ({self.patch_count} por build, {self.match_count} por función)'
                   if self.match_count else '')
                + (f', {len(self.adjustments)} ajustes' if self.adjustments else ''))


def _rows(text):
    """{clave: [valores]} de un .tsv de perfil (game.tsv / android.tsv)."""
    out = {}
    for line in text.splitlines():
        if not line.strip() or line.startswith('#'):
            continue
        parts = line.split('\t')
        out.setdefault(parts[0].strip(), []).append('\t'.join(parts[1:]).strip())
    return out


def _table_counts(patches_text, build_ids):
    """(parches por build presente, reglas MATCH) de un patches.py, leído con
    ast sin ejecutarlo: ejecutar código de un perfil importado solo para
    contarlo sería correr lo que el rewriter correrá después de todos modos,
    pero el conteo debe poder fallar en silencio (un patches.py ilegible
    cuenta 0 y el rewriter dirá lo suyo al aplicarlo). CUTS cuenta cada corte
    literal de un build presente; STUBS/FRAME_STEP cuentan uno por build
    presente (la función entera es el parche); MATCH_* cuenta cada regla."""
    try:
        tree = ast.parse(patches_text)
    except (SyntaxError, ValueError):
        return 0, 0
    by_build, match = 0, 0
    for node in tree.body:
        targets = []
        if isinstance(node, ast.Assign):
            targets = [t.id for t in node.targets if isinstance(t, ast.Name)]
        elif isinstance(node, ast.AnnAssign) and isinstance(node.target, ast.Name):
            targets = [node.target.id]
        for name in targets:
            value = node.value
            if name in PATCH_TABLES and isinstance(value, ast.Dict):
                for key, val in zip(value.keys, value.values):
                    if not (isinstance(key, ast.Constant) and isinstance(key.value, str)):
                        continue
                    if key.value.lower() not in build_ids:
                        continue
                    if name == 'CUTS' and isinstance(val, (ast.List, ast.Tuple)):
                        by_build += len(val.elts)
                    else:
                        by_build += 1
            elif name in MATCH_TABLES and isinstance(value, ast.Dict):
                for val in value.values:
                    if isinstance(val, (ast.List, ast.Tuple)):
                        match += len(val.elts)
                    else:
                        match += 1
    return by_build, match


def load(profile_dir, title_id, module_builds):
    """El aprendizaje de un perfil, o None cuando no hay perfil que enseñe:
    sin carpeta, sin game.tsv, de otro título, o de un build que no es el
    presente y sin reglas MATCH_*. module_builds: {módulo: build ID hex} de
    los módulos que el survey vio en los archivos del juego."""
    profile_dir = Path(profile_dir) if profile_dir else None
    if profile_dir is None or not (profile_dir / 'game.tsv').is_file():
        return None
    tid = str(title_id).upper()
    game_text = (profile_dir / 'game.tsv').read_text(encoding='utf-8', errors='replace')
    game = _rows(game_text)
    if game.get('title_id', [''])[0].upper() not in ('', tid):
        return None
    android_path = profile_dir / 'android.tsv'
    android_text = android_path.read_text(encoding='utf-8', errors='replace') if android_path.is_file() else ''
    android = _rows(android_text)
    patches_path = profile_dir / 'patches.py'
    patches_text = patches_path.read_text(encoding='utf-8', errors='replace') if patches_path.is_file() else ''

    present = {str(b).lower() for b in (module_builds or {}).values() if b}
    registered = set()
    for row in game.get('build', []):
        for field in row.split('\t'):
            if '=' in field:
                registered.add(field.split('=', 1)[1].strip().lower())
    patch_count, match_count = _table_counts(patches_text, present)
    if not (present & registered) and not match_count:
        return None   # otro build y sin matcher: nada probado para este build

    name = game.get('name', [tid])[0] or tid
    status = android.get('status', [''])[0]
    reason = f'perfil {name} ({tid})' + (f', estado {status}' if status else '')
    adjustments = []
    for key in CFG_KEYS:
        value = game.get(key, [''])[0].strip()
        if value:
            adjustments.append(universal.Adjustment(tid, 'cfg', f'{key}={value}', reason, 'profile'))
    for row in android.get('env', []):
        for value in row.split():
            if re.fullmatch(r'DM_[A-Z0-9_]+=[^\s]+', value) and not value.startswith('DM_UNIVERSAL_LEARN='):
                adjustments.append(universal.Adjustment(tid, 'env', value, reason, 'profile'))
    if game.get('online_sdk', [''])[0].strip() == '1':
        adjustments.append(universal.Adjustment(tid, 'sdk', 'online_sdk=1', reason, 'profile'))

    def _int(key):
        try:
            return int(game.get(key, ['0'])[0].strip() or 0)
        except ValueError:
            return 0

    digest = hashlib.sha256()
    for text in (game_text, android_text, patches_text):
        digest.update(text.encode('utf-8'))
        digest.update(b'\0')
    return Learned(tid, name, status, profile_dir, digest.hexdigest()[:16],
                   patch_count, match_count, adjustments,
                   _int('fps_target'), _int('fps_ceiling'))


def decide(choice, pack_choice, learned):
    """Si esta preparación aprende, como (aprende, motivo en español).
    choice: --universal-learn/--no-universal-learn de hoy (True/False/None);
    pack_choice: universal_learn de settings.txt del pack anterior
    (True/False/None). El OFF explícito gana siempre, venga de donde venga;
    sin perfil que enseñe no cambia nada."""
    if choice is False:
        return False, 'el jugador apagó el aprendizaje del perfil (--no-universal-learn)'
    if choice is None and pack_choice is False:
        return False, 'el jugador apagó el aprendizaje del perfil para este juego (universal_learn=0 en settings.txt)'
    if learned is None:
        return False, 'sin perfil probado para este título y build: la preparación universal no cambia'
    return True, learned.describe()


def pack_choice(pack):
    """universal_learn de settings.txt de un pack como True/False, o None
    cuando el jugador nunca eligió (sin pack, sin fila o valor ilegible)."""
    try:
        text = (Path(pack) / 'settings.txt').read_text(encoding='utf-8')
    except OSError:
        return None
    value = None
    for line in text.splitlines():
        key, eq, val = line.partition('=')
        if eq and key.strip() == 'universal_learn':
            value = val.strip()
    return {'1': True, '0': False}.get(value)


def find_pack_choice(pack_root, title_id):
    """La elección guardada de este juego buscando su pack por el manifest
    (el nombre del pack sale del NACP y aún no se conoce cuando la
    preparación decide). Sin pack o sin elección: None."""
    root = Path(pack_root) if pack_root else None
    if root is None or not root.is_dir():
        return None
    tid = str(title_id).upper()
    for manifest in sorted(root.glob('*-data/manifest.json')):
        try:
            data = json.loads(manifest.read_text(encoding='utf-8'))
        except (OSError, ValueError):
            continue
        if str(data.get('title_id', '')).upper() == tid:
            return pack_choice(manifest.parent)
    return None


def stamp_fingerprint(learned, applies):
    """La huella que el sello de montaje guarda: la del perfil aprendido, o
    '' cuando no se aprende (sin perfil o apagado). Un sello anterior a esta
    fase no tiene la clave y vale como '': si hoy se aprende, la primera
    preparación montada es completa una vez, como con fps_build."""
    return learned.fingerprint if (applies and learned is not None) else ''
