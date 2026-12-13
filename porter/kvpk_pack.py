# Paquete comprimido propio KVPK v1 (docs/PAQUETE_COMPRIMIDO.md): todo el RomFS extraído en UN archivo
# romfs.kvpk, para que la extracción completa (~15 GB en Wonder) no quede ocupando el teléfono. Reemplaza
# al Modo Montaje como camino de ahorro: el montaje desde el dump original falló 5 veces en real y se
# abandona como ahorro; esto parte de la preparación clásica que ya funciona, empaqueta su RomFS, lo
# verifica byte a byte contra el original y solo entonces el porter poda la extracción. El host lee el
# paquete por bloques (DM_ROMFS_KVPK en env.txt), sin descomprimirlo entero ni al disco ni a la RAM.
#
# Formato KVPK v1 (común a porter, host y app; no cambiar sin subir la versión):
#   header, 128 bytes little-endian: magic 'KVPK', u32 version=1, u32 block_size=262144, u32 file_count,
#     u32 block_count, u64 total_raw, u64 index_off, u64 index_len, sha256(index)[32] en offset 44,
#     resto ceros hasta 128
#   stream virtual = concatenación del contenido de los archivos ordenados por ruta (posix, sin '/' inicial);
#     bloques de block_size sobre el stream; cada bloque se guarda crudo si zstd no achica, si no un frame zstd
#   índice en index_off: primero file_count entradas {u16 path_len, path utf8, u64 stream_off, u64 size,
#     u8 kind (0 archivo, 1 directorio; directorios con size 0 y ruta sin '/' final)}, después block_count
#     entradas {u64 comp_off, u32 comp_len, u32 raw_len, u8 codec (0 crudo, 1 zstd), sha256(raw)[32]}
#   file_count cuenta archivos Y directorios (las entradas del índice); los directorios vacíos viajan como
#     entradas kind=1 y no aportan bytes al stream.
import concurrent.futures as cf
import hashlib
import os
import struct
from pathlib import Path

from porter.romfs_pack import zstd_mod

MAGIC, VERSION, BLOCK = b'KVPK', 1, 262144
HEADER_SIZE = 128
LEVEL = 3               # el nivel por defecto de zstd, como romfs_pack: el decoder del host cuesta lo mismo
HDR = struct.Struct('<4sIIIIQQQ32s52x')          # 4+16+24+32+52 = 128; sha256(index) cae en offset 44
assert HDR.size == HEADER_SIZE
_FILE_TAIL = struct.Struct('<QQB')               # stream_off, size, kind, tras u16 path_len + path
_BLOCK_ENT = struct.Struct('<QIIB32s')           # comp_off, comp_len, raw_len, codec, sha256(raw)
KIND_FILE, KIND_DIR = 0, 1
CODEC_RAW, CODEC_ZSTD = 0, 1


class KvpkError(ValueError):
    """Un paquete KVPK dañado, truncado o que no coincide con el árbol original."""


def _zstd_or_raise():
    zstd = zstd_mod()
    if not zstd:
        raise RuntimeError(f'Python {os.sys.version_info[0]}.{os.sys.version_info[1]} has no compression.zstd '
                           '(3.14+): pip install backports.zstd')
    return zstd


def _scan(src):
    """[(ruta posix, kind, tamaño, Path)] de todo el árbol, ordenado por ruta. Los archivos en ese orden
    forman el stream virtual. Un enlace simbólico o algo que no sea archivo/directorio se rechaza con
    motivo: el RomFS extraído es archivos reales, y seguir un enlace podría empaquetar fuera del árbol."""
    src = Path(src)
    if not src.is_dir():
        raise KvpkError(f'not a folder to pack: {src}')
    entries = []
    for root, dirs, files in os.walk(src):
        for name in dirs + files:
            p = Path(root) / name
            rel = p.relative_to(src).as_posix()
            if p.is_symlink():
                raise KvpkError(f'symbolic link in the tree to pack, not packed: {rel}')
            if p.is_dir():
                entries.append((rel, KIND_DIR, 0, p))
            elif p.is_file():
                entries.append((rel, KIND_FILE, p.stat().st_size, p))
            else:
                raise KvpkError(f'not a file or folder in the tree to pack: {rel}')
    entries.sort(key=lambda e: e[0])
    return entries


def _stream_blocks(entries, block=BLOCK):
    """El stream virtual en bloques de `block` bytes, leyendo archivo por archivo: nunca más de un bloque
    (y el pedazo que lo completa) en RAM, aunque un archivo pese GB. Si un archivo cambió de tamaño desde
    el escaneo, se dice en vez de empaquetar otra cosa que la que el índice anuncia."""
    buf = bytearray()
    for rel, kind, size, p in entries:
        if kind != KIND_FILE:
            continue
        left = size
        with open(p, 'rb') as f:
            while left:
                chunk = f.read(min(block, left))
                if not chunk:
                    raise KvpkError(f'the file shrank while packing: {rel}')
                left -= len(chunk)
                buf += chunk
                while len(buf) >= block:
                    yield bytes(buf[:block])
                    del buf[:block]
            if f.read(1):
                raise KvpkError(f'the file grew while packing: {rel}')
    if buf:
        yield bytes(buf)


def _compress_block(raw, zstd):
    """(codec, bytes guardados, sha256(raw)): crudo si zstd no achica, si no un frame zstd."""
    z = zstd.compress(raw, LEVEL)
    digest = hashlib.sha256(raw).digest()
    if len(z) < len(raw):
        return CODEC_ZSTD, z, digest
    return CODEC_RAW, raw, digest


def pack_tree(src_dir, dst_file, jobs=8, progress=None):
    """Empaqueta todo el árbol src_dir en el archivo dst_file (KVPK v1): archivos vacíos, directorios
    vacíos, nombres unicode y archivos grandes en streaming. jobs hilos comprimen bloques (zstd suelta el
    GIL) con una ventana acotada, así la RAM no crece con el tamaño del RomFS. progress(done, total) en
    bytes del stream. Escritura atómica: se escribe dst_file + '.tmp', se sincroniza y se renombra; si algo
    falla el .tmp se borra y ningún archivo válido a medias queda en dst_file (uno anterior queda intacto).
    Devuelve {'files', 'dirs', 'blocks', 'raw', 'packed'} (conteos y bytes)."""
    zstd = _zstd_or_raise()
    src, dst = Path(src_dir), Path(dst_file)
    entries = _scan(src)
    total_raw = sum(size for _rel, kind, size, _p in entries if kind == KIND_FILE)
    block_count = (total_raw + BLOCK - 1) // BLOCK
    # el índice se arma entero en RAM: son rutas y hashes, no contenido (un RomFS de decenas de miles de
    # archivos son unos MB); los bloques, que son los GB, van en streaming
    index = bytearray()
    stream_off = 0
    for rel, kind, size, _p in entries:
        path = rel.encode('utf-8')
        if len(path) > 0xFFFF:
            raise KvpkError(f'path too long for the KVPK index: {rel}')
        index += struct.pack('<H', len(path)) + path + _FILE_TAIL.pack(stream_off, size, kind)
        if kind == KIND_FILE:
            stream_off += size
    dst.parent.mkdir(parents=True, exist_ok=True)
    tmp = dst.with_name(dst.name + '.tmp')
    done = 0
    try:
        with open(tmp, 'wb') as out:
            out.write(bytes(HEADER_SIZE))       # el header va último, en el lugar dejado para él
            blocks_index = bytearray()
            comp_off = HEADER_SIZE
            window = max(1, jobs) * 2           # bloques en vuelo: acota la RAM con jobs hilos
            with cf.ThreadPoolExecutor(max(1, jobs)) as ex:
                pending = []
                source = iter(_stream_blocks(entries))

                def fill():
                    while len(pending) < window:
                        try:
                            raw = next(source)
                        except StopIteration:
                            return
                        pending.append((len(raw), ex.submit(_compress_block, raw, zstd)))

                fill()
                while pending:
                    raw_len, fut = pending.pop(0)
                    codec, stored, digest = fut.result()
                    out.write(stored)
                    blocks_index += _BLOCK_ENT.pack(comp_off, len(stored), raw_len, codec, digest)
                    comp_off += len(stored)
                    done += raw_len
                    if progress:
                        progress(done, total_raw)
                    fill()
            if done != total_raw:
                raise KvpkError(f'the tree changed while packing: {done} of {total_raw} bytes read')
            index += blocks_index
            index_off = comp_off
            out.write(index)
            out.seek(0)
            out.write(HDR.pack(MAGIC, VERSION, BLOCK, len(entries), block_count, total_raw,
                               index_off, len(index), hashlib.sha256(bytes(index)).digest()))
            out.flush()
            os.fsync(out.fileno())
        os.replace(tmp, dst)
    except BaseException:
        try:
            tmp.unlink()
        except OSError:
            pass
        raise
    return {'files': sum(1 for e in entries if e[1] == KIND_FILE),
            'dirs': sum(1 for e in entries if e[1] == KIND_DIR),
            'blocks': block_count, 'raw': total_raw, 'packed': dst.stat().st_size}


def _read_index(f, size):
    """(header dict, entradas de archivo, entradas de bloque) de un KVPK abierto, validado entero: magic,
    versión, tamaños, sha256 del índice, rutas sanas y únicas, stream contiguo, bloques contiguos entre el
    header y el índice. Un índice dañado se rechaza por su hash antes de creerle una sola entrada."""
    if size < HEADER_SIZE:
        raise KvpkError('not a KVPK package: shorter than its 128-byte header')
    f.seek(0)
    magic, version, block_size, file_count, block_count, total_raw, index_off, index_len, index_sha = \
        HDR.unpack(f.read(HEADER_SIZE))
    if magic != MAGIC:
        raise KvpkError('not a KVPK package: bad magic')
    if version != VERSION:
        raise KvpkError(f'KVPK version {version}, this reader knows version {VERSION}')
    if block_size != BLOCK:
        raise KvpkError(f'KVPK block size {block_size}, version {VERSION} fixes it at {BLOCK}')
    if index_off < HEADER_SIZE or index_off + index_len != size:
        raise KvpkError('KVPK index does not end the file (truncated or with bytes after it)')
    want_blocks = (total_raw + BLOCK - 1) // BLOCK
    if block_count != want_blocks:
        raise KvpkError(f'KVPK block count {block_count} does not match its {total_raw} raw bytes')
    f.seek(index_off)
    index = f.read(index_len)
    if len(index) != index_len or hashlib.sha256(index).digest() != index_sha:
        raise KvpkError('KVPK index is damaged: its sha256 does not match the header')
    pos = 0
    files, seen, stream_end = [], set(), 0
    for _ in range(file_count):
        if pos + 2 > index_len:
            raise KvpkError('KVPK index ends inside a file entry')
        (path_len,) = struct.unpack_from('<H', index, pos)
        pos += 2
        if pos + path_len + _FILE_TAIL.size > index_len:
            raise KvpkError('KVPK index ends inside a file entry')
        try:
            rel = index[pos:pos + path_len].decode('utf-8')
        except UnicodeDecodeError:
            raise KvpkError('KVPK index holds a path that is not utf8') from None
        pos += path_len
        stream_off, entry_size, kind = _FILE_TAIL.unpack_from(index, pos)
        pos += _FILE_TAIL.size
        if (not rel or rel.startswith('/') or rel.endswith('/') or '\\' in rel or '\0' in rel
                or any(part in ('', '.', '..') for part in rel.split('/'))):
            raise KvpkError(f'KVPK index holds an unsafe path: {rel!r}')
        if rel in seen:
            raise KvpkError(f'KVPK index repeats a path: {rel}')
        seen.add(rel)
        if kind not in (KIND_FILE, KIND_DIR):
            raise KvpkError(f'KVPK entry {rel} has kind {kind}')
        if kind == KIND_DIR and entry_size != 0:
            raise KvpkError(f'KVPK directory {rel} carries {entry_size} bytes')
        if stream_off != stream_end:
            raise KvpkError(f'KVPK stream is not contiguous at {rel}')
        if kind == KIND_FILE:
            stream_end += entry_size
        files.append({'path': rel, 'stream_off': stream_off, 'size': entry_size, 'kind': kind})
    if stream_end != total_raw:
        raise KvpkError(f'KVPK files add up to {stream_end} bytes, the header says {total_raw}')
    if pos + block_count * _BLOCK_ENT.size != index_len:
        raise KvpkError('KVPK index length does not match its file and block counts')
    blocks, comp_end = [], HEADER_SIZE
    for i in range(block_count):
        comp_off, comp_len, raw_len, codec, digest = _BLOCK_ENT.unpack_from(index, pos)
        pos += _BLOCK_ENT.size
        want_raw = min(BLOCK, total_raw - i * BLOCK)
        if raw_len != want_raw:
            raise KvpkError(f'KVPK block {i} raw length {raw_len}, expected {want_raw}')
        if codec not in (CODEC_RAW, CODEC_ZSTD):
            raise KvpkError(f'KVPK block {i} has codec {codec}')
        if codec == CODEC_RAW and comp_len != raw_len:
            raise KvpkError(f'KVPK raw block {i} stores {comp_len} of {raw_len} bytes')
        if codec == CODEC_ZSTD and not 0 < comp_len < raw_len:
            raise KvpkError(f'KVPK zstd block {i} stores {comp_len} of {raw_len} bytes (it did not shrink)')
        if comp_off != comp_end or comp_off + comp_len > index_off:
            raise KvpkError(f'KVPK block {i} does not sit where the previous one ended')
        comp_end += comp_len
        blocks.append({'comp_off': comp_off, 'comp_len': comp_len, 'raw_len': raw_len,
                       'codec': codec, 'sha256': digest})
    if comp_end != index_off:
        raise KvpkError('KVPK blocks do not end where the index starts')
    header = {'version': version, 'block_size': block_size, 'file_count': file_count,
              'block_count': block_count, 'total_raw': total_raw,
              'index_off': index_off, 'index_len': index_len}
    return header, files, blocks


def _open(dst_file):
    f = open(dst_file, 'rb')
    try:
        return f, *_read_index(f, os.fstat(f.fileno()).st_size)
    except BaseException:
        f.close()
        raise


def _block_bytes(f, block, zstd, i):
    """Los bytes crudos de un bloque, con su sha256 comprobado: un bloque dañado se detecta aquí, lo lea
    quien lo lea (verify, unpack_file)."""
    f.seek(block['comp_off'])
    stored = f.read(block['comp_len'])
    if len(stored) != block['comp_len']:
        raise KvpkError(f'KVPK block {i} is truncated')
    if block['codec'] == CODEC_RAW:
        raw = stored
    else:
        if not zstd:
            raise KvpkError('this KVPK holds zstd blocks and Python has no compression.zstd '
                            '(3.14+): pip install backports.zstd')
        try:
            raw = zstd.decompress(stored)
        except Exception as e:
            raise KvpkError(f'KVPK block {i} does not decompress: {e}') from None
    if len(raw) != block['raw_len'] or hashlib.sha256(raw).digest() != block['sha256']:
        raise KvpkError(f'KVPK block {i} is damaged: its sha256 does not match the index')
    return raw


def list_entries(dst_file):
    """Las entradas del índice: [{'path', 'stream_off', 'size', 'kind'}] en orden de ruta (kind 0 archivo,
    1 directorio). No descomprime nada; el índice va validado por su sha256."""
    f, _header, files, _blocks = _open(dst_file)
    with f:
        return files


def list_files(dst_file):
    """Solo las rutas de archivo del paquete, en orden de ruta."""
    return [e['path'] for e in list_entries(dst_file) if e['kind'] == KIND_FILE]


def unpack_file(dst_file, rel_path):
    """Los bytes de un archivo del paquete (tests y lecturas chicas: carga el archivo entero en RAM; el
    host lee por bloques). KeyError si la ruta no está o es un directorio."""
    zstd = zstd_mod()
    f, _header, files, blocks = _open(dst_file)
    with f:
        entry = next((e for e in files if e['path'] == rel_path), None)
        if entry is None or entry['kind'] != KIND_FILE:
            raise KeyError(rel_path)
        start, end = entry['stream_off'], entry['stream_off'] + entry['size']
        out = bytearray()
        for i in range(start // BLOCK, (end + BLOCK - 1) // BLOCK):
            raw = _block_bytes(f, blocks[i], zstd, i)
            lo = max(start, i * BLOCK) - i * BLOCK
            hi = min(end, (i + 1) * BLOCK) - i * BLOCK
            out += raw[lo:hi]
        return bytes(out)


def verify(dst_file, src_dir):
    """Verifica el paquete contra el árbol original, byte a byte: el índice (sha256 en el header), que las
    entradas sean exactamente las del árbol (rutas, kinds y tamaños), el sha256 de cada bloque, y que el
    stream descomprimido sea el contenido de los archivos originales en orden. En streaming: un bloque por
    vez. Devuelve True si todo coincide; KvpkError con el motivo si no. Es la puerta antes de podar la
    extracción: sin este OK, el porter no borra nada."""
    zstd = zstd_mod()
    entries = _scan(src_dir)
    f, header, files, blocks = _open(dst_file)
    with f:
        mine = [(e['path'], e['kind'], e['size']) for e in files]
        theirs = [(rel, kind, size) for rel, kind, size, _p in entries]
        if mine != theirs:
            only_pkg = sorted({p for p, _k, _s in mine} - {p for p, _k, _s in theirs})
            only_src = sorted({p for p, _k, _s in theirs} - {p for p, _k, _s in mine})
            changed = sorted(p for (p, k, s), (p2, k2, s2) in zip(mine, theirs) if p == p2 and (k, s) != (k2, s2))
            raise KvpkError('KVPK does not match the original tree: '
                            f'only in the package {only_pkg[:5]}, only in the tree {only_src[:5]}, '
                            f'changed {changed[:5]}')
        expected = _stream_blocks(entries)
        for i, block in enumerate(blocks):
            raw = _block_bytes(f, block, zstd, i)       # incluye el sha256 del bloque
            want = next(expected, None)
            if want is None or raw != want:
                raise KvpkError(f'KVPK block {i} does not match the original files byte for byte')
        if next(expected, None) is not None:
            raise KvpkError('the original tree holds more bytes than the KVPK stream')
    return True
