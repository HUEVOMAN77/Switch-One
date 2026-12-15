"""Retomar un paquete ya preparado sin re-portear (KYVREN, persistencia).

Al instalar otra versión encima, el paquete preparado sigue en disco: la
biblioteca lo reconoce por su manifiesto (nx2a-data.json) y el runtime por su
marcador (runtimes/<title ID>/build.json), y ninguno de los dos se juzga por
versión de la app ni por el sello del entorno. Lo que hacía re-portear era la
cola automática: encolaba sin esperar el escaneo de la biblioteca (la lista
todavía vacía parecía «sin preparar») y al arrancar el trabajo nadie volvía a
preguntar si el paquete ya estaba listo. La guarda vive en la app
(KyvrenRoot + PreparedPackReuse); este módulo es su espejo en el porter:

- stamp_pack(): al terminar una preparación verificada, el paquete guarda su
  sello (preparacion.json): hash de las filas de env.txt que NO son del
  jugador, hash de game.cfg, tamaños de shaders.dmsv / romfs.kvpk y conteo de
  módulos. Las filas del jugador (idioma, driver, interruptores: las que
  PackEnvStore reescribe) quedan fuera del hash a propósito: cambiar el
  driver no invalida el paquete.
- verify(): el veredicto de reutilización. REUSE = jugar directo;
  HOST_ONLY = el paquete está entero y solo falta/ sobra el runtime (el
  lanzamiento lo reconstruye solo, sin re-portear); REPREPARE = problema
  estructural (manifiesto de otro juego, RomFS ausente, bundle ausente,
  sello que no coincide). Un paquete viejo sin sello se juzga solo por
  estructura: nunca se invalida por no tener un archivo nuevo.
- preserve_player_env(): datapack.build regenera env.txt entero y borra el
  paquete anterior (salvo saves): sin esto, cada repreparación perdía el
  idioma, el driver manual y los interruptores del jugador.
"""
import hashlib
import json
import os
import re
from pathlib import Path

STAMP_FILE = 'preparacion.json'
SCHEMA = 1

# Las filas de env.txt que la app reescribe por el jugador (PackEnvStore.set):
# son suyas, viajan entre preparaciones y no entran en el hash del sello.
PLAYER_ENV_KEYS = frozenset({
    'DM_LANG', 'DM_VK_DRIVER', 'DM_VK_MT_REPLAY', 'DM_MENU_BUTTON',
    'DM_MOVIE_FAST', 'NX2A_EXTERNAL_DISPLAY', 'NX2A_DRIVER_GLOBAL',
    'NX2A_DRIVER_AUTO_APPLIED',
    # Las que la app escribe en cada arranque (TurboSettings,
    # PacingScaleSettings): jugar no invalida el paquete.
    'DM_TURBO', 'DM_DYN_SCALE',
})

HOOKS = ('libhook_impl.so', 'libmain_hook.so', 'libfile_redirect_hook.so',
         'libgsl_alloc_hook.so')

REUSE = 'reuse'
HOST_ONLY = 'host_only'
REPREPARE = 'reprepare'


def _rows(text):
    return [line.strip() for line in (text or '').splitlines() if line.strip()]


def _key(row):
    return row.split('=', 1)[0].strip() if '=' in row else ''


def env_core_text(text):
    """env.txt sin las filas del jugador: lo que la preparación escribió."""
    kept = [r for r in _rows(text)
            if r.startswith('#') or _key(r) not in PLAYER_ENV_KEYS]
    return ('\n'.join(kept) + '\n') if kept else ''


def _sha256(data):
    return hashlib.sha256(data).hexdigest()


def _file_sha256(path):
    h = hashlib.sha256()
    with Path(path).open('rb') as f:
        for block in iter(lambda: f.read(1024 * 1024), b''):
            h.update(block)
    return h.hexdigest()


def _size(path):
    try:
        return Path(path).stat().st_size
    except OSError:
        return 0


def _mods_files(pack):
    mods = Path(pack) / 'mods'
    if not mods.is_dir():
        return 0
    return sum(1 for p in mods.rglob('*') if p.is_file())


def stamp_pack(pack, title_id, host_key='', shader_key='', env_stamp=''):
    """Escribe preparacion.json (atómico, al final: su presencia dice que la
    preparación verificada terminó). Devuelve el dict escrito."""
    pack = Path(pack)
    env_file = pack / 'env.txt'
    cfg_file = pack / 'game.cfg'
    stamp = {
        'schema': SCHEMA,
        'title_id': str(title_id).upper(),
        'host_key': host_key or '',
        'shader_key': shader_key or '',
        'env_stamp': env_stamp or '',
        'env_core_sha256': _sha256(env_core_text(
            env_file.read_text(encoding='utf-8', errors='replace')
            if env_file.is_file() else '').encode('utf-8')),
        'game_cfg_sha256': _file_sha256(cfg_file) if cfg_file.is_file() else '',
        'sizes': {
            'shaders.dmsv': _size(pack / 'shaders.dmsv'),
            'romfs.kvpk': _size(pack / 'romfs.kvpk'),
        },
        'mods_files': _mods_files(pack),
    }
    pending = pack / (STAMP_FILE + '.part')
    with pending.open('w', encoding='utf-8') as f:
        json.dump(stamp, f, indent=2, sort_keys=True)
        f.write('\n')
        f.flush()
        os.fsync(f.fileno())
    os.replace(pending, pack / STAMP_FILE)
    return stamp


def read_stamp(pack):
    try:
        stamp = json.loads((Path(pack) / STAMP_FILE).read_text(encoding='utf-8'))
    except (OSError, ValueError):
        return None
    return stamp if isinstance(stamp, dict) and stamp.get('schema') == SCHEMA else None


def preserve_player_env(old_text, new_text):
    """env.txt nuevo con las filas del jugador del anterior: la última fila de
    cada clave suya manda, como en la lectura secuencial del host. Sin filas
    del jugador, el texto nuevo queda como estaba."""
    player = {}
    order = []
    for row in _rows(old_text):
        if row.startswith('#'):
            continue
        key = _key(row)
        if key in PLAYER_ENV_KEYS:
            if key not in player:
                order.append(key)
            player[key] = row
    if not player:
        return new_text
    kept = [r for r in _rows(new_text)
            if r.startswith('#') or _key(r) not in player]
    return '\n'.join(kept + [player[k] for k in order]) + '\n'


def _env_value(rows, key):
    found = None
    for row in rows:
        if not row.startswith('#') and _key(row) == key:
            found = row.split('=', 1)[1].strip()
    return found


def verify(pack, title_id, runtime_dir=None, current_env_stamp=''):
    """(veredicto, problemas, notas): ¿este paquete se retoma tal cual?

    Solo estructura e integridad barata (hashes de archivos chicos, tamaños
    de los grandes): hashear un bundle de 1 GB en cada apertura sería peor
    que el problema. El contenido grande ya lo verificó la preparación
    (prep_verify + reporte del bundle + contenedor verificado)."""
    pack = Path(pack)
    problems, notes, host_problems = [], [], []
    try:
        manifest = json.loads((pack / 'nx2a-data.json').read_text(encoding='utf-8'))
    except (OSError, ValueError):
        return REPREPARE, ['el paquete no tiene un manifiesto legible (nx2a-data.json)'], notes
    if not isinstance(manifest, dict) or \
            str(manifest.get('title_id', '')).upper() != str(title_id).upper() or \
            not re.fullmatch(r'[0-9A-Fa-f]{16}', str(manifest.get('title_id', ''))):
        return REPREPARE, ['el manifiesto del paquete no nombra este juego'], notes

    env_file = pack / 'env.txt'
    env_text = env_file.read_text(encoding='utf-8', errors='replace') \
        if env_file.is_file() else ''
    if not env_text:
        problems.append('al paquete le falta env.txt')
    rows = _rows(env_text)

    # De dónde lee rom el host: contenedor/KVPK, carpeta extraída, montaje o
    # el RomFS dentro del paquete. Una sola fuente presente alcanza; ninguna
    # es repreparar (no hay juego que lanzar).
    kvpk = _env_value(rows, 'DM_ROMFS_KVPK')
    romfs = _env_value(rows, 'DM_ROMFS')
    mount = _env_value(rows, 'DM_ROMFS_MOUNT')
    container = manifest.get('romfs_container') or {}
    container_tree = container.get('tree') if isinstance(container, dict) else None
    rom_ok = bool(
        (kvpk and _size(kvpk) > 0)
        or (romfs and Path(romfs).is_dir())
        or (mount and all(Path(p).is_file() for p in mount.split(':') if p))
        or (container_tree and Path(container_tree).is_dir())
        or (pack / 'RomFS').is_dir()
        or _size(pack / 'romfs.kvpk') > 0)
    if not rom_ok:
        problems.append('no se encuentra el RomFS/contenedor de este paquete')

    if _mods_files(pack) == 0:
        problems.append('al paquete le faltan los módulos reescritos (mods/)')
    if manifest.get('shaders') and _size(pack / 'shaders.dmsv') == 0:
        problems.append('al paquete le falta el bundle de shaders (shaders.dmsv)')
    if manifest.get('universal') and _size(pack / 'game.cfg') == 0:
        problems.append('al paquete universal le falta game.cfg')

    stamp = read_stamp(pack)
    if stamp is None:
        notes.append('paquete sin sello de preparación (viejo): se juzga por estructura')
    else:
        if str(stamp.get('title_id', '')).upper() != str(title_id).upper():
            problems.append('el sello de preparación es de otro juego')
        if stamp.get('env_core_sha256') != _sha256(
                env_core_text(env_text).encode('utf-8')):
            problems.append('env.txt cambió desde la preparación (fuera de las filas del jugador)')
        cfg = pack / 'game.cfg'
        cfg_hash = _file_sha256(cfg) if cfg.is_file() else ''
        if stamp.get('game_cfg_sha256', '') != cfg_hash:
            problems.append('game.cfg cambió desde la preparación')
        sizes = stamp.get('sizes') or {}
        for name in ('shaders.dmsv', 'romfs.kvpk'):
            if name in sizes and sizes[name] != _size(pack / name):
                problems.append(f'{name} cambió de tamaño desde la preparación')
        if 'mods_files' in stamp and stamp['mods_files'] != _mods_files(pack):
            problems.append('los módulos del paquete cambiaron desde la preparación')

    # El runtime: en el paquete (formato viejo) o en runtimes/<title ID>.
    # Que falte o sea de otro entorno no es re-portear: el lanzamiento lo
    # reconstruye solo (rebuild-runtime) y el paquete queda intacto.
    if _size(pack / 'host' / 'libdmhost.so') == 0:
        runtime = Path(runtime_dir) if runtime_dir else None
        marker = {}
        if runtime is not None:
            try:
                marker = json.loads((runtime / 'build.json').read_text(encoding='utf-8'))
            except (OSError, ValueError):
                marker = {}
        complete = runtime is not None and _size(runtime / 'libdmhost.so') > 0 \
            and all(_size(runtime / hook) > 0 for hook in HOOKS) and bool(marker)
        if not complete:
            host_problems.append('falta el runtime o su marcador: se reconstruye al jugar')
        else:
            marker_profile = str(marker.get('profile_h') or '')
            pack_profile = str(manifest.get('profile_h') or '')
            if marker_profile and pack_profile and marker_profile != pack_profile:
                host_problems.append('el runtime es de otra preparación: se reconstruye al jugar')
            marker_env = str(marker.get('env_stamp') or '')
            if marker_env and current_env_stamp and marker_env != current_env_stamp:
                host_problems.append('el entorno cambió desde que se compiló el host: '
                                     'solo el host se reconstruye al jugar')

    if problems:
        return REPREPARE, problems, notes
    if host_problems:
        return HOST_ONLY, host_problems, notes
    return REUSE, [], notes
