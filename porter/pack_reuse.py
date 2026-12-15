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
- adopt_pack(): un paquete viejo sin sello que verifica REUSE/HOST_ONLY se
  sella en el acto: queda adoptado y la próxima apertura lo retoma sin
  re-portear, aunque la repreparación que lo encontró falle después.
- extraction_fresh() / reusable_credit(): qué de lo ya construido reemplaza
  trabajo de la próxima preparación, para la cuenta de espacio. Solo la
  extracción fresca completa (ExeFS/main + marcador del RomFS) y las cachés
  reutilizables reales descuentan; el contenedor NXZR y el esqueleto de una
  extracción podada NO: repreparar con la extracción podada vuelve a
  extraer el juego entero encima de lo que ya hay (Kimetsu, 2026-12-15:
  la cuenta restaba todo lo construido, contenedor incluido, y la
  re-extracción de ~8,9 GB se comió los 6,25 GB libres).
- clean_safe_partials(): los duplicados temporales que nunca se creen
  (extract/*.partial, el paquete .partial de datapack, parciales de
  shaders/manifiesto del contenedor) se borran antes de extraer; nunca
  guardados, nunca el contenedor, nunca el checkpoint de shaders.
"""
import hashlib
import json
import os
import re
import shutil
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


def adopt_pack(pack, title_id, runtime_dir=None, current_env_stamp='',
               host_key='', shader_key='', env_stamp=''):
    """Adopta un paquete sin sello que ya verifica: (veredicto, problemas,
    notas), como verify().

    REUSE/HOST_ONLY sin preparacion.json (paquete de una versión anterior
    a los sellos) se sella ahora con stamp_pack(): desde ahí se retoma
    como cualquier paquete sellado, sin re-portear. Un paquete que ya
    tiene sello no se toca (su sello es el de su preparación verificada),
    y uno REPREPARE tampoco: sellar un paquete roto lo haría pasar por
    bueno. Que sellar falle (disco lleno, permisos) no cambia el
    veredicto: se anota y el paquete se sigue juzgando por estructura."""
    verdict, problems, notes = verify(pack, title_id, runtime_dir,
                                      current_env_stamp=current_env_stamp)
    if verdict not in (REUSE, HOST_ONLY) or read_stamp(pack) is not None:
        return verdict, problems, notes
    try:
        stamp_pack(pack, title_id, host_key=host_key, shader_key=shader_key,
                   env_stamp=env_stamp or current_env_stamp)
    except OSError as e:
        return verdict, problems, notes + [
            f'no se pudo sellar el paquete adoptado ({e}); '
            'se sigue juzgando por estructura']
    return verdict, problems, notes + [
        'paquete adoptado: verificaba sin sello y quedó sellado '
        '(preparacion.json); se retoma sin re-portear']


def find_pack_dir(pack_root, title_id):
    """La carpeta del paquete de este juego en pack_root (la *-data cuyo
    manifiesto nombra el title ID), o None. El nombre de la carpeta sale
    del nombre del juego, que antes de extraer es provisional: el
    manifiesto es la identidad que vale. Los .partial no son paquetes."""
    root = Path(pack_root) if pack_root else None
    if root is None or not root.is_dir():
        return None
    for cand in sorted(root.glob('*-data')):
        if not cand.is_dir():
            continue
        try:
            manifest = json.loads(
                (cand / 'nx2a-data.json').read_text(encoding='utf-8'))
        except (OSError, ValueError):
            continue
        if isinstance(manifest, dict) and \
                str(manifest.get('title_id', '')).upper() == str(title_id).upper():
            return cand
    return None


def _romfs_has_file(romfs):
    """¿Queda algún archivo en el RomFS, o solo el esqueleto de carpetas
    que deja la poda (stream_pack delete_raw borra archivos, no carpetas)?
    Para en el primer archivo: en una extracción fresca aparece enseguida;
    en un esqueleto se recorren las carpetas vacías, que es barato."""
    for _root, _dirs, files in os.walk(romfs):
        if files:
            return True
    return False


def extraction_fresh(version_dir, romfs_marker='', any_romfs_file=False):
    """¿Esta extracción se reutiliza tal cual, sin re-extraer?

    La misma prueba que nsp.extract usa para reusar: ExeFS/main presente
    (y no vacío: un main de 0 bytes es un esqueleto, no un módulo) y el
    marcador del RomFS del perfil presente. Que la carpeta extract/<v>
    exista no alcanza: tras podar la extracción cruda (contenedor NXZR,
    montaje) queda el esqueleto con ExeFS y las carpetas del RomFS sin
    archivos, y juzgarlo por existencia saltaba la guarda de espacio y
    la repreparación re-extraía el juego entero sin haberlo exigido.

    Sin marcador conocido (la cuenta de espacio corre antes de resolver
    el perfil), any_romfs_file exige al menos un archivo en el RomFS:
    un esqueleto podado no lo tiene."""
    version_dir = Path(version_dir)
    main = version_dir / 'ExeFS' / 'main'
    if not main.is_file() or _size(main) == 0:
        return False
    romfs = version_dir / 'RomFS'
    if romfs_marker:
        return (romfs / romfs_marker).exists()
    if not romfs.is_dir():
        return False
    return _romfs_has_file(romfs) if any_romfs_file else True


def _tree_size(path, only_unlinked=False):
    """Bytes aparentes de un archivo o árbol. Con only_unlinked, solo los
    archivos con un único enlace: borrar un hard link cuyo otro nombre
    sigue en disco no libera nada, y el registro no debe prometerlo."""
    path = Path(path)
    try:
        if path.is_symlink():
            return 0
        if path.is_file():
            st = path.stat()
            return 0 if only_unlinked and st.st_nlink > 1 else st.st_size
    except OSError:
        return 0
    total = 0
    for root, _dirs, files in os.walk(path):
        for name in files:
            try:
                st = (Path(root) / name).stat()
            except OSError:
                continue
            if only_unlinked and st.st_nlink > 1:
                continue
            total += st.st_size
    return total


# Las cachés de la carpeta de construcción que la próxima preparación
# reutiliza de verdad (módulos reescritos, bundle de shaders y su paquete,
# capturas, DLC y datos del sistema ya extraídos): ocupan disco pero no
# hay que volver a escribirlas, así que descuentan de la cuenta. Lo que
# NO está acá no descuenta a propósito: el contenedor NXZR
# (android/romfs_nxzr) y su primo romfs_zstd son la copia empaquetada del
# RomFS — quedan en disco DURANTE la re-extracción, no la reemplazan —,
# y tampoco logs, tmp, perfiles, survey ni el host compilado.
_REUSABLE_CACHES = (
    'android/patched_*', 'android/nro_*', 'android/shaders.dmsv',
    'android/captured_shaders', 'shader/pkg', 'shader/checkpoint',
    'aoc', 'sysdata',
)


def reusable_credit(work, romfs_marker=''):
    """(crédito en bytes, extracciones frescas, esqueletos) de la carpeta
    de construcción, para la cuenta de espacio de check_space.

    Crédito solo por lo que reemplaza escritura de la próxima
    preparación: cada extracción fresca completa y las cachés
    reutilizables reales. Un esqueleto (extract/<v> sin marcador: la
    extracción cruda fue podada) no descuenta nada y se devuelve aparte,
    para que el mensaje diga que hay que re-extraer; el contenedor NXZR
    tampoco descuenta (ver _REUSABLE_CACHES)."""
    work = Path(work)
    credit, fresh, skeletons = 0, [], []
    extract = work / 'extract'
    if extract.is_dir():
        for version_dir in sorted(extract.iterdir()):
            if not version_dir.is_dir() or version_dir.name.endswith('.partial'):
                continue
            if extraction_fresh(version_dir, romfs_marker,
                                any_romfs_file=not romfs_marker):
                fresh.append(version_dir)
                credit += _tree_size(version_dir)
            elif (version_dir / 'ExeFS' / 'main').exists() \
                    or (version_dir / 'RomFS').exists():
                skeletons.append(version_dir)
    for pattern in _REUSABLE_CACHES:
        for cand in sorted(work.glob(pattern)):
            if cand.name.endswith('.partial'):
                continue
            credit += _tree_size(cand)
    return credit, fresh, skeletons


def container_present(work):
    """¿Hay un contenedor NXZR ya empaquetado en la carpeta de
    construcción? Solo para el mensaje de espacio: el contenedor queda
    en disco durante la re-extracción y no la reemplaza."""
    tree_root = Path(work) / 'android' / 'romfs_nxzr'
    try:
        return tree_root.is_dir() and any(tree_root.iterdir())
    except OSError:
        return False


# Parciales conocidos junto a su archivo bueno: el bundle de shaders a
# medias (el checkpoint reanuda la traducción; el parcial nunca se cree,
# el propio porter lo borra antes de traducir) y el manifiesto/journal
# del contenedor a medias de escribir (stream_pack escribe .partial y
# renombra; un .partial suelto es de una escritura cortada). Nunca se
# entra al árbol del contenedor: adentro un *.partial podría ser un
# archivo del juego ya comprometido.
_KNOWN_PARTIALS = (
    'android/shaders.dmsv.partial',
    'android/shaders.dmsv.shared-partial',
    'android/shaders.dmsv.capture-partial',
    'android/romfs_nxzr/*.stream.json.partial',
    'android/romfs_nxzr/*.stream.journal.partial',
)


def _partial_is_safe(path):
    """La última guarda antes de borrar un temporal: nombre de parcial,
    nada de guardados, nada de checkpoint, nunca el contenedor mismo."""
    name = path.name
    if 'checkpoint' in name or name in ('romfs_nxzr', 'saves'):
        return False
    if not (name.endswith('.partial') or name.endswith('-partial')):
        return False
    saves = path / 'saves'
    try:
        if saves.is_dir() and any(saves.iterdir()):
            return False   # un parcial con guardados adentro no se toca
    except OSError:
        return False
    return True


def clean_safe_partials(work, pack_root=None):
    """Borra los duplicados temporales seguros antes de extraer y
    devuelve (bytes liberados, rutas borradas).

    Seguros porque nunca se creen: extract/*.partial (extracción a
    medias; nsp.extract re-extrae la versión entera igual), el paquete
    .partial de datapack (datapack.build lo borra él mismo al armar; un
    paquete jugable es la carpeta *-data sin .partial) y los parciales
    conocidos de _KNOWN_PARTIALS. Nunca guardados (ni el .saves-keep de
    datapack, que no matchea ningún patrón, ni un parcial con saves/
    adentro), nunca el árbol del contenedor NXZR, nunca el checkpoint
    de shaders. Best effort: lo que no se pudo borrar queda y no frena
    la preparación. Los bytes liberados cuentan solo archivos sin otro
    enlace (borrar un hard link no libera)."""
    work = Path(work)
    candidates = []
    extract = work / 'extract'
    if extract.is_dir():
        candidates += sorted(extract.glob('*.partial'))
    for pattern in _KNOWN_PARTIALS:
        candidates += sorted(work.glob(pattern))
    if pack_root:
        root = Path(pack_root)
        if root.is_dir():
            candidates += sorted(root.glob('*-data.partial'))
    freed, removed = 0, []
    for cand in candidates:
        if cand in removed or not _partial_is_safe(cand):
            continue
        size = _tree_size(cand, only_unlinked=True)
        try:
            if cand.is_symlink() or cand.is_file():
                cand.unlink()
            elif cand.is_dir():
                shutil.rmtree(cand)
            else:
                continue
        except OSError:
            continue
        freed += size
        removed.append(cand)
    return freed, removed
