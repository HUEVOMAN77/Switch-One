# Modo Montaje, Fase 5: «módulos en caché».
#
# Tras una preparación montada exitosa (porter/phone_port.py, --mount-romfs
# en modo app universal) el RomFS extraído se borra: el juego se lee del
# dump original (Fase 4) y en disco quedan solo los módulos (ExeFS +
# reescritos), game.cfg, el bundle de shaders y las cachés. Este módulo es
# la parte pura de eso: el sello que deja la preparación
# (<build folder>/mount-cache.json, con la huella del dump por
# tamaño+mtime) y la poda del RomFS extraído. Una preparación posterior
# con el mismo dump y el sello válido no re-extrae ni re-camina el RomFS:
# reusa módulos, gráficos, rewrite y paquete de shaders, y solo traduce
# capturas nuevas. Si el dump cambió (tamaño o mtime), el sello no vale y
# la preparación vuelve a extraer una vez, como la primera.
#
# No es montaje total y no se disfraza de tal: la primera preparación
# todavía extrae (el split de shaders camina archivos reales; leerlos del
# montaje en Python quedó documentado como límite en la Fase 6) y sin
# carpeta extraída ya no hay fallback si el dump no se puede montar (el
# host lo dice en el registro). Fase 6: el sello guarda la huella de cada
# dump de la lista (base + update + DLC) y la poda también borra el DLC
# extraído cuando sus dumps quedan montados.
import json
import shutil
from pathlib import Path

STAMP = 'mount-cache.json'


def dump_fingerprint(dump):
    """La huella barata de un dump: tamaño y mtime. Leer el archivo entero
    para hashearlo costaría lo que el montaje ahorra; un dump reemplazado
    por otro del mismo tamaño y mtime es el riesgo aceptado y dicho."""
    st = Path(dump).stat()
    return {'size': st.st_size, 'mtime_ns': st.st_mtime_ns}


def write_stamp(work, data):
    """El sello, entero o nada (tmp + replace): un sello a medias no debe
    habilitar un reuso que después falle a mitad de preparación."""
    work = Path(work)
    work.mkdir(parents=True, exist_ok=True)
    tmp = work / (STAMP + '.part')
    tmp.write_text(json.dumps(data, indent=2, sort_keys=True) + '\n', encoding='utf-8')
    tmp.replace(work / STAMP)
    return work / STAMP


def read_stamp(work):
    """El sello de una preparación montada anterior, o None si no hay o
    está roto (un sello roto es como no tener sello: se extrae de nuevo)."""
    try:
        data = json.loads((Path(work) / STAMP).read_text(encoding='utf-8'))
    except (OSError, ValueError):
        return None
    return data if isinstance(data, dict) else None


def stamp_matches(stamp, dumps, title_id):
    """Si el sello es de este juego y de estos dumps tal como están hoy
    (Fase 6: la lista entera base + update + DLC; un sello de la Fase 5,
    con solo el dump base, vale para una lista de uno)."""
    if not stamp or not dumps:
        return False
    if str(stamp.get('title_id', '')).upper() != str(title_id).upper():
        return False
    if isinstance(dumps, (str, Path)):
        dumps = [dumps]
    recorded = stamp.get('dumps')
    if not recorded:
        recorded = [{'path': stamp.get('dump'), 'size': stamp.get('dump_size'),
                     'mtime_ns': stamp.get('dump_mtime_ns')}]
    if len(recorded) != len(dumps):
        return False
    for rec, dump in zip(recorded, dumps):
        try:
            fp = dump_fingerprint(dump)
        except OSError:
            return False
        if rec.get('size') != fp['size'] or rec.get('mtime_ns') != fp['mtime_ns']:
            return False
    return True


def tree_bytes(root):
    root = Path(root)
    if root.is_file():
        return root.stat().st_size
    if not root.is_dir():
        return 0
    return sum(p.stat().st_size for p in root.rglob('*') if p.is_file())


def prune_extracted_romfs(work, prune_aoc=False):
    """Borra el RomFS extraído de la carpeta de construcción (todas las
    versiones) y su copia zstd si una preparación clásica anterior la dejó.
    Con prune_aoc (Fase 6, DLC montado desde sus dumps) también borra la
    carpeta aoc/ extraída. Quedan ExeFS, control e icono: los módulos en
    caché. Devuelve los bytes liberados. Nunca toca los dumps originales
    ni el paquete."""
    work = Path(work)
    freed = 0
    targets = []
    extract = work / 'extract'
    if extract.is_dir():
        targets += [d / 'RomFS' for d in sorted(extract.iterdir()) if d.is_dir()]
    targets.append(work / 'android' / 'romfs_zstd')
    if prune_aoc:
        targets.append(work / 'aoc')
    for target in targets:
        if target.is_dir():
            freed += tree_bytes(target)
            shutil.rmtree(target, ignore_errors=True)
    return freed


def prune_extracted_aoc(work):
    """Borra solo el DLC extraído (`aoc/`), sin tocar el RomFS extraído.

    Pulido del montaje: al convertir un paquete clásico ya preparado, el
    RomFS extraído se conserva como respaldo visible hasta verificar el
    montaje jugando, pero el DLC montado ya se lee de sus dumps y su
    extracción sí se poda. Devuelve los bytes liberados."""
    work = Path(work)
    target = work / 'aoc'
    if not target.is_dir():
        return 0
    freed = tree_bytes(target)
    shutil.rmtree(target, ignore_errors=True)
    return freed
