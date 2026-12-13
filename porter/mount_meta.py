# Modo Montaje, Fase 2: la identidad de un dump sin preparar nada.
#
# Lee solo los rangos que hacen falta del archivo original (NSP/XCI/NSZ/XCZ):
# la tabla PFS0/HFS0, las cabeceras NCA (AES-XTS con el header_key de las
# prod.keys del jugador, la misma cuenta que ya hacía meta_title en
# nxnative/scripts/build_ipa_from_nsp.py), y del NCA de control su sección
# RomFS (AES-CTR: clave del key area o title key del ticket común, contador
# Generation/SecureValue del FsHeader) para sacar control.nacp (nombre y
# versión) y el icono JPEG. No se extrae el RomFS del juego, no se escribe
# dentro del dump y no se toca el NCA de programa: el costo en disco es la
# miniatura que el llamador pida guardar (--icon-dir), unos KB por juego.
#
# nx_extract (LibHac) no tiene un modo "solo metadatos": sus modos extraen
# ExeFS/RomFS enteros (o el manifiesto del RomFS), así que el camino chico
# en el teléfono es este lector en el porter Python que ya corre ahí. Si un
# dump no se puede identificar (sin claves, corrupto, ticket personalizado,
# sección BKTR/dispersa/comprimida), el resultado lo dice con un código de
# motivo y el escaneo sigue con el resto: nunca tumba la biblioteca.
#
# Uso: python -m porter.mount_meta [-k prod.keys] [--icon-dir DIR] FILE...
# Imprime una lista JSON, un objeto por archivo, en el mismo orden.
import argparse
import io
import json
import os
import re
import struct
import sys
import zlib
from pathlib import Path

from porter import dumps

# Tipos de contenido del NCA (cabecera +0x205).
CONTENT_PROGRAM = 0
CONTENT_META = 1
CONTENT_CONTROL = 2
CONTENT_DATA = 4

HEADER_SIZE = 0xC00        # cabecera NCA + 4 FsHeader de 0x200
SECTOR = 0x200
MAX_CONTROL_NCA = 128 << 20   # un NCA de control real pesa unos MB; más que esto no es control
MAX_TABLE = 16 << 20          # tablas del RomFS de control (nombres de unos pocos archivos)
MAX_ICON = 4 << 20
MAX_NACP = 0x4000

# Orden de preferencia de idiomas del NACP (índice en la tabla de títulos):
# español latino, español, inglés americano, inglés británico, y después el
# primero que haya. El icono sigue el mismo criterio por nombre de archivo.
_NACP_PREFER = (5, 6, 0, 1)
_ICON_PREFER = (
    'icon_LatinAmericanSpanish.dat',
    'icon_Spanish.dat',
    'icon_AmericanEnglish.dat',
    'icon_BritishEnglish.dat',
)
_KEY_AREA_NAMES = ('application', 'ocean', 'system')


class MetaError(Exception):
    """Un dump que no se pudo identificar: código estable + detalle para el registro."""

    def __init__(self, code, detail=''):
        super().__init__(detail or code)
        self.code = code
        self.detail = detail or code


def _aes():
    try:
        return dumps.aes_mod()
    except Exception:
        raise MetaError('no_aes', 'pycryptodome is missing in the environment') from None


def parse_keys(path):
    """prod.keys -> {nombre: bytes}. Solo entradas hex de 16/32 bytes; el resto se ignora.

    Nunca se imprime un valor: los detalles de error nombran la entrada que
    falta (p. ej. key_area_key_application_0a), jamás su contenido.
    """
    if not path:
        return {}
    try:
        text = Path(path).expanduser().read_text(errors='replace')
    except OSError:
        return {}
    out = {}
    for line in text.splitlines():
        m = re.match(r'\s*([A-Za-z0-9_]+)\s*=\s*([0-9A-Fa-f]+)\s*$', line)
        if m and len(m.group(2)) in (32, 64):
            out[m.group(1).lower()] = bytes.fromhex(m.group(2))
    return out


def app_title_id(tid):
    """El title ID de la aplicación: base …000, update …800, DLC = base + 0x1000 + índice."""
    low = tid & 0xFFF
    if low == 0:
        return tid
    if low == 0x800:
        return tid & ~0xFFF
    return (tid & ~0xFFF) - 0x1000


def kind_of(tid):
    low = tid & 0xFFF
    if low == 0:
        return 'base'
    if low == 0x800:
        return 'update'
    return 'dlc'


# ---- cabecera NCA (AES-XTS, tweak de Nintendo) -----------------------------

def _xts_sector(ciphertext, sector, header_key):
    """Un sector de 0x200 de la cabecera NCA, descifrado.

    El tweak es el número de sector en big-endian cifrado con la segunda
    mitad del header_key, y la multiplicación en GF(2^128) va en
    little-endian (la rareza de Nintendo que meta_title ya documentaba).
    """
    AES = _aes()
    data = AES.new(header_key[:16], AES.MODE_ECB)
    tweak = AES.new(header_key[16:32], AES.MODE_ECB)
    t = int.from_bytes(tweak.encrypt(sector.to_bytes(16, 'big')), 'little')
    mask = (1 << 128) - 1
    out = bytearray()
    for i in range(0, len(ciphertext), 16):
        tb = t.to_bytes(16, 'little')
        block = bytes(a ^ b for a, b in zip(ciphertext[i:i + 16], tb))
        out += bytes(a ^ b for a, b in zip(data.decrypt(block), tb))
        t = ((t << 1) & mask) ^ (0x87 if t >> 127 else 0)
    return bytes(out)


class NcaHeader:
    __slots__ = ('magic', 'distribution', 'content_type', 'key_generation',
                 'key_area_index', 'title_id', 'rights_id', 'sections', 'fs_headers',
                 'encrypted_key_area')

    def __init__(self, plain):
        self.magic = plain[0x200:0x204]
        self.distribution = plain[0x204]
        self.content_type = plain[0x205]
        key_gen_old = plain[0x206]
        self.key_area_index = plain[0x207]
        self.title_id = struct.unpack_from('<Q', plain, 0x210)[0]
        key_gen = plain[0x220]
        # La generación efectiva es la mayor de las dos (Switchbrew: la
        # función de crypto devuelve max(x206, x220)).
        self.key_generation = max(key_gen_old, key_gen)
        self.rights_id = plain[0x230:0x240]
        self.sections = []
        for i in range(4):
            start, end = struct.unpack_from('<II', plain, 0x240 + i * 0x10)
            self.sections.append((start * SECTOR, end * SECTOR))
        self.fs_headers = [plain[0x400 + i * SECTOR:0x400 + (i + 1) * SECTOR] for i in range(4)]
        self.encrypted_key_area = plain[0x300:0x340]


def decrypt_header(raw, header_key):
    """Los primeros 0xC00 bytes de un NCA -> NcaHeader, o None si no es un NCA legible."""
    if len(raw) < HEADER_SIZE or len(header_key) != 32:
        return None
    # Primero el sector 1 (magic + campos): si no cuadra, no hace falta más.
    sector1 = _xts_sector(raw[SECTOR:2 * SECTOR], 1, header_key)
    if sector1[:4] not in (b'NCA3', b'NCA2'):
        return None
    plain = bytearray(HEADER_SIZE)
    plain[SECTOR:2 * SECTOR] = sector1
    plain[0:SECTOR] = _xts_sector(raw[0:SECTOR], 0, header_key)
    magic = bytes(sector1[:4])
    for i in range(2, 6):
        # NCA3: cada FsHeader es el sector que le toca. NCA2 (pre-1.0.0):
        # cada FsHeader se cifró como si fuera el sector 0.
        sector = i if magic == b'NCA3' else 0
        plain[i * SECTOR:(i + 1) * SECTOR] = _xts_sector(
            raw[i * SECTOR:(i + 1) * SECTOR], sector, header_key)
    return NcaHeader(bytes(plain))


# ---- lectura por rangos de una sección -------------------------------------

class _SectionReader:
    """Descifra rangos sueltos de una sección NCA sin leerla entera.

    source(offset_en_el_nca, tamaño) -> bytes crudos del contenedor (o del
    NCA expandido, si era un NCZ). El contador CTR usa el offset absoluto
    dentro del NCA (como el NCZ de dumps.py: initial_value = offset >> 4),
    no el relativo a la sección.
    """

    def __init__(self, source, encryption, key, nonce):
        self.source = source
        self.encryption = encryption
        self.key = key
        self.nonce = nonce

    def read(self, offset, size):
        if size < 0:
            raise MetaError('corrupt', 'negative read')
        if size == 0:
            return b''
        raw = self.source(offset, size)
        if len(raw) < size:
            raise MetaError('corrupt', 'the dump ends inside the control section')
        if self.encryption == 1:   # sin cifrar
            return raw
        AES = _aes()
        cipher = AES.new(self.key, AES.MODE_CTR, nonce=self.nonce,
                         initial_value=offset >> 4)
        # El rango puede no empezar en un bloque de 16: se descifra desde el
        # bloque anterior y se recorta (el contador ya va por bloque).
        skip = offset & 15
        if skip:
            cipher = AES.new(self.key, AES.MODE_CTR, nonce=self.nonce,
                             initial_value=(offset - skip) >> 4)
            raw = self.source(offset - skip, size + skip)
            if len(raw) < size + skip:
                raise MetaError('corrupt', 'the dump ends inside the control section')
            return cipher.decrypt(raw)[skip:]
        return cipher.decrypt(raw)


def _romfs_range(fs_header, section_size):
    """(offset, tamaño) del RomFS dentro de su sección, según el FsHeader.

    RomFS va con hash jerárquico de integridad (IVFC): el último nivel con
    tamaño es el sistema de archivos. Sin hash, el RomFS empieza en 0.
    """
    hash_type = fs_header[3]
    if hash_type == 1:
        return 0, section_size
    if hash_type != 3:
        raise MetaError('unsupported_section', f'hash type {hash_type} in the control section')
    hash_data = fs_header[8:8 + 0xF8]
    if hash_data[:4] != b'IVFC':
        raise MetaError('corrupt', 'the control section has no IVFC header')
    # Layout real IVFC: num_levels cuenta el hash maestro como nivel 0, así
    # que un RomFS real reporta 7 y trae 6 cabeceras de nivel en +0x10.
    max_layers = struct.unpack_from('<I', hash_data, 0xC)[0]
    if not 2 <= max_layers <= 7:
        raise MetaError('corrupt', f'IVFC with {max_layers} layers')
    levels = []
    for i in range(max_layers - 1):
        logical, size, _block_log = struct.unpack_from('<QQI', hash_data, 0x10 + i * 0x18)
        levels.append((logical, size))
    data_levels = [(o, s) for o, s in levels if s > 0]
    if not data_levels:
        raise MetaError('corrupt', 'IVFC without a data level')
    offset, size = data_levels[-1]
    if offset > section_size or size > section_size - offset:
        raise MetaError('corrupt', 'the IVFC data level runs past the section')
    return offset, size


def _check_section_supported(fs_header):
    encryption = fs_header[4]
    if encryption not in (1, 3):
        # 2 = XTS/AesCtrOld, 4 = AesCtrEx (BKTR de los updates de programa).
        # El control de un juego normal va en CTR; lo demás se dice, no se finge.
        raise MetaError('unsupported_encryption',
                        f'encryption type {encryption} in the control section')
    sparse_offset = struct.unpack_from('<Q', fs_header, 0x148)[0]
    compression_offset = struct.unpack_from('<Q', fs_header, 0x178)[0]
    if sparse_offset or compression_offset:
        raise MetaError('unsupported_section',
                        'sparse/compressed control section is not read for metadata yet')
    return encryption


def _parse_romfs(reader, romfs_offset, romfs_size):
    """{nombre: (offset_en_el_romfs, tamaño)} de los archivos de la raíz."""
    header = reader.read(romfs_offset, 0x50)
    fields = struct.unpack_from('<10Q', header, 0)
    header_size = fields[0]
    dir_table_off, dir_table_size = fields[3], fields[4]
    file_table_off, file_table_size = fields[7], fields[8]
    data_offset = fields[9]
    if header_size != 0x50:
        raise MetaError('corrupt', 'not a RomFS header in the control section')
    for off, size in ((dir_table_off, dir_table_size), (file_table_off, file_table_size)):
        if off + size > romfs_size or size > MAX_TABLE:
            raise MetaError('corrupt', 'RomFS tables run past the control section')
    if data_offset > romfs_size:
        raise MetaError('corrupt', 'RomFS data offset runs past the control section')
    dir_table = reader.read(romfs_offset + dir_table_off, dir_table_size)
    file_table = reader.read(romfs_offset + file_table_off, file_table_size)
    if len(dir_table) < 0x18:
        raise MetaError('corrupt', 'empty RomFS directory table')
    # La raíz es la primera entrada; su cadena de archivos cuelga de +0xC.
    first_file = struct.unpack_from('<I', dir_table, 0xC)[0]
    files = {}
    seen = set()
    at = first_file
    while at != 0xFFFFFFFF:
        if at in seen or at + 0x20 > len(file_table):
            raise MetaError('corrupt', 'RomFS file table chain is broken')
        seen.add(at)
        _parent, sibling, offset, size = struct.unpack_from('<IIQQ', file_table, at)
        name_size = struct.unpack_from('<I', file_table, at + 0x1C)[0]
        if at + 0x20 + name_size > len(file_table) or name_size > 0x200:
            raise MetaError('corrupt', 'RomFS file name runs past its table')
        name = file_table[at + 0x20:at + 0x20 + name_size].decode('utf-8', 'replace')
        if data_offset + offset + size > romfs_size:
            raise MetaError('corrupt', f'RomFS file {name} runs past the control section')
        files[name] = (data_offset + offset, size)
        at = sibling
    return files


def _nacp_name_version(data):
    """(nombre, versión de visualización) de un control.nacp, como nacp.py pero
    prefiriendo español cuando el juego lo trae."""
    version = ''
    if len(data) >= 0x3070:
        m = re.match(rb'\d+(\.\d+){0,2}', data[0x3060:0x3070])
        if m:
            version = m.group().decode()
    titles = data[:0x3000]
    try:   # SDKs nuevos: área de títulos comprimida (u16 tamaño + deflate crudo)
        size = struct.unpack_from('<H', data, 0)[0]
        inflated = zlib.decompress(data[2:2 + size], -15)
        if len(inflated) == 0x6000:
            titles = inflated
    except Exception:
        pass
    names = {}
    for i in range(len(titles) // 0x300):
        raw = titles[i * 0x300:i * 0x300 + 0x200].split(b'\0', 1)[0]
        if not raw:
            continue
        try:
            name = raw.decode('utf-8')
        except UnicodeDecodeError:
            continue
        if name.isprintable():
            names[i] = name
    for i in _NACP_PREFER:
        if i in names:
            return names[i], version
    if names:
        return names[min(names)], version
    return '', version


# ---- claves de sección ------------------------------------------------------

def _generation_candidates(generation):
    """Sufijos de prod.keys a probar para una generación de NCA/ticket.

    La generación del NCA es MasterKeyVersion + 1 (salvo 0/1, que son la 0),
    y prod.keys nombra las derivadas por master key: el candidato correcto
    es generación-1. El otro se prueba solo si el primero no valida contra
    el RomFS, por si un prod.keys viniera nombrado por generación.
    """
    primary = 0 if generation <= 1 else generation - 1
    out = [primary]
    if generation != primary:
        out.append(generation)
    return out


def _key_area_keys(header, keys):
    """Claves CTR candidatas del key area (slot 2), o MetaError con la entrada que falta."""
    if header.key_area_index >= len(_KEY_AREA_NAMES):
        raise MetaError('corrupt', f'key area index {header.key_area_index}')
    kind = _KEY_AREA_NAMES[header.key_area_index]
    AES = _aes()
    out = []
    missing = None
    for suffix in _generation_candidates(header.key_generation):
        name = f'key_area_key_{kind}_{suffix:02x}'
        kek = keys.get(name)
        if kek is None:
            missing = missing or name
            continue
        plain = AES.new(kek, AES.MODE_ECB).decrypt(header.encrypted_key_area)
        out.append(plain[0x20:0x30])   # slot 2: la clave AES-CTR
    if not out:
        raise MetaError('missing_key', f'prod.keys has no {missing}')
    return out


def _title_keys(header, tickets, keys):
    """Title keys candidatas desde el ticket común del contenedor."""
    ticket = tickets.get(header.rights_id)
    if ticket is None:
        raise MetaError('no_ticket',
                        'the control NCA uses a title key and the dump carries no ticket for it')
    if len(ticket) < 0x2B0:
        raise MetaError('corrupt', 'the ticket is too short')
    ticket_type = ticket[0x281]
    if ticket_type != 0:
        raise MetaError('personalized_ticket',
                        'the ticket is personalized; only common tickets are read for metadata')
    revision = ticket[0x285]
    AES = _aes()
    out = []
    missing = None
    for suffix in _generation_candidates(revision + 1):
        # La revisión del ticket ya es la master key; _generation_candidates
        # recibe generación = revisión+1 para que el primario sea la revisión.
        name = f'titlekek_{suffix:02x}'
        kek = keys.get(name)
        if kek is None:
            missing = missing or name
            continue
        out.append(AES.new(kek, AES.MODE_ECB).decrypt(ticket[0x180:0x190]))
    if not out:
        raise MetaError('missing_key', f'prod.keys has no {missing}')
    return out


# ---- un NCA de control ------------------------------------------------------

def _read_control(source, header, tickets, keys, ncz_sections):
    """(nombre, versión, icono_bytes|None) del NCA de control.

    source: lector por rangos del NCA (crudo o expandido de un NCZ).
    ncz_sections: secciones del NCZ [(offset, tamaño, crypto, clave, contador)]
    cuando el control venía comprimido; su clave/contador van en claro y
    ahorran el key area/title key (la cabecera sí necesitó header_key).
    """
    section_index = None
    for i, (start, end) in enumerate(header.sections):
        if end > start and header.fs_headers[i][2] == 0:   # FsType 0 = RomFS
            section_index = i
            break
    if section_index is None:
        raise MetaError('no_control', 'the control NCA has no RomFS section')
    start, end = header.sections[section_index]
    fs_header = header.fs_headers[section_index]
    encryption = _check_section_supported(fs_header)
    romfs_rel, romfs_size = _romfs_range(fs_header, end - start)
    generation, secure_value = struct.unpack_from('<II', fs_header, 0x140)
    # El IV superior CTR es BE(secure_value) || BE(generation): Horizon
    # escribe el u64 (secure<<32 | generation) en big-endian (Atmosphere
    # AesCtrStorage::MakeIv; hactool invierte los bytes guardados, que es
    # lo mismo). Hasta la Fase 5 las mitades iban cambiadas.
    nonce = struct.pack('>II', secure_value, generation)

    candidates = []   # (clave, nonce)
    if encryption == 1:
        candidates = [(b'', nonce)]
    else:
        for off, _size, crypto, key, counter in ncz_sections or ():
            if off == start and crypto in (3, 4) and len(key) == 16:
                candidates.append((key, counter[:8]))
        if not candidates:
            if any(header.rights_id):
                candidates = [(k, nonce) for k in _title_keys(header, tickets, keys)]
            else:
                candidates = [(k, nonce) for k in _key_area_keys(header, keys)]

    last_error = None
    for key, cand_nonce in candidates:
        reader = _SectionReader(source, encryption, key, cand_nonce)
        try:
            files = _parse_romfs(reader, start + romfs_rel, romfs_size)
            name = version = ''
            icon = None
            if 'control.nacp' in files:
                off, size = files['control.nacp']
                data = reader.read(start + romfs_rel + off, min(size, MAX_NACP))
                name, version = _nacp_name_version(data)
            icon_name = next((n for n in _ICON_PREFER if n in files), None)
            if icon_name is None:
                icon_name = next((n for n in sorted(files)
                                  if n.startswith('icon_') and n.endswith('.dat')), None)
            if icon_name is not None:
                off, size = files[icon_name]
                if 0 < size <= MAX_ICON:
                    data = reader.read(start + romfs_rel + off, size)
                    if data[:2] == b'\xff\xd8':   # JPEG, como lo guarda el control
                        icon = data
            if name or version or icon:
                return name, version, icon
            last_error = MetaError('decrypt_failed',
                                   'the control RomFS read but holds no name, version or icon')
        except MetaError as e:
            last_error = e
    raise last_error or MetaError('decrypt_failed', 'the control section did not decrypt')


# ---- un dump entero ---------------------------------------------------------

def _version_tuple(version):
    try:
        return tuple(int(p) for p in version.split('.') if p != '')
    except ValueError:
        return ()


def read_dump(path, keys, icon_dir=None):
    """La identidad de un dump, sin preparar nada. Nunca lanza por un dump malo:
    el motivo va en reason/detail y el resto de campos queda como se pudo leer."""
    path = Path(path)
    result = {
        'path': str(path),
        'file_name': path.name,
        'title_id': None,
        'titles': [],
        'app_title_id': None,
        'kind': 'unknown',
        'name': None,
        'version': None,
        'icon': None,
        'reason': None,
        'detail': None,
    }
    try:
        if not path.is_file():
            raise MetaError('missing_file', 'the file is not there')
        if path.stat().st_size == 0:
            raise MetaError('empty_file', 'the file is empty (a download cut short?)')
        entries = dumps.entries(path)
    except MetaError as e:
        result['reason'], result['detail'] = e.code, e.detail
        return result
    except Exception as e:   # BuildError de dumps.entries, OSError, struct.error...
        result['reason'] = 'not_a_dump'
        result['detail'] = str(e)
        # Aun así, la etiqueta [title ID] del nombre identifica algo.
        _fill_from_filename(result, path)
        return result

    with open(path, 'rb') as f:
        def read_at(offset, size):
            f.seek(offset)
            return f.read(size)

        tickets = {}        # rights_id -> bytes del ticket
        ticket_titles = []
        for name, offset, size in entries:
            if re.fullmatch(r'[0-9A-Fa-f]{32}\.tik', name):
                rights_id = bytes.fromhex(name[:32])
                ticket_titles.append(int(name[:16], 16))
                if 0 < size <= 0x1000:
                    tickets[rights_id] = read_at(offset, size)

        header_key = keys.get('header_key') if keys else None
        headers = []        # (entrada, NcaHeader) de cada NCA/NCZ legible
        if header_key:
            for name, offset, size in entries:
                if not name.lower().endswith(('.nca', '.ncz')) or size < HEADER_SIZE:
                    continue
                header = decrypt_header(read_at(offset, HEADER_SIZE), header_key)
                if header is not None:
                    headers.append((name, offset, size, header))

        meta_titles = sorted({h.title_id for _n, _o, _s, h in headers
                              if h.content_type == CONTENT_META})
        control_headers = [(n, o, s, h) for n, o, s, h in headers
                           if h.content_type == CONTENT_CONTROL]

        # Qué títulos trae el dump: en un cartucho mandan los meta (un ticket
        # suelto puede mentir, como ya documenta titles_of); en un NSP, los
        # tickets; sin ninguno, el control o la etiqueta del nombre.
        is_card = path.suffix.lower() in ('.xci', '.xcz')
        if is_card and meta_titles:
            titles = meta_titles
        elif ticket_titles:
            titles = sorted(set(ticket_titles))
        elif meta_titles:
            titles = meta_titles
        elif control_headers:
            titles = [control_headers[0][3].title_id]
        else:
            titles = []
        if titles:
            result['titles'] = [f'{t:016X}' for t in titles]
            primary = next((t for t in titles if kind_of(t) == 'base'), titles[0])
            result['title_id'] = f'{primary:016X}'
            result['app_title_id'] = f'{app_title_id(primary):016X}'
            result['kind'] = kind_of(primary)
            if len(titles) > 1 and any(kind_of(t) == 'base' for t in titles):
                result['kind'] = 'base'   # fusionado: base + update/DLC en un archivo
        else:
            _fill_from_filename(result, path)

        # Nombre/versión/icono desde el control (si hay varios, el de mayor
        # versión de visualización: un fusionado trae base y update).
        best = None
        control_error = None
        for name, offset, size, header in control_headers:
            try:
                source, ncz_sections = _nca_source(path, f, name, offset, size)
                got = _read_control(source, header, tickets, keys, ncz_sections)
            except MetaError as e:
                control_error = control_error or e
                continue
            if best is None or _version_tuple(got[1]) > _version_tuple(best[1]):
                best = got
        if best is not None:
            name, version, icon = best
            result['name'] = name or None
            result['version'] = version or None
            if icon and icon_dir:
                result['icon'] = _write_icon(icon_dir, result, icon)
            return result

        # Sin identidad legible: el motivo honesto, sin tumbar el escaneo.
        if not keys:
            result['reason'] = 'no_keys'
            result['detail'] = 'no prod.keys chosen'
        elif not header_key:
            result['reason'] = 'no_header_key'
            result['detail'] = 'prod.keys has no header_key'
        elif control_error is not None:
            result['reason'] = control_error.code
            result['detail'] = control_error.detail
        elif result['kind'] == 'dlc':
            result['reason'] = None   # un DLC no trae control: se adjunta a su juego
        elif not control_headers:
            result['reason'] = 'no_control'
            result['detail'] = 'no control NCA could be read in this dump'
        return result



def _nca_source(path, f, name, offset, size):
    """Lector por rangos de un NCA del contenedor; un NCZ se expande entero
    (solo el de control llega hasta aquí: unos MB, con tope) y sus secciones
    traen clave/contador en claro."""
    if not name.lower().endswith('.ncz'):
        def source(at, count):
            f.seek(offset + at)
            return f.read(count)
        return source, None
    try:
        expanded_size = dumps.nca_size(f, offset)
    except Exception as e:
        raise MetaError('corrupt', f'the compressed control does not parse: {e}') from None
    if expanded_size > MAX_CONTROL_NCA:
        raise MetaError('compressed_unsupported',
                        'the compressed control NCA is too large to read for metadata')
    try:
        sections, _block = dumps._ncz_head(f, offset)
        out = io.BytesIO()
        dumps._ncz(f, offset, offset + size, out, lambda n: None)
    except MetaError:
        raise
    except Exception as e:
        raise MetaError('compressed_unsupported',
                        f'the compressed control does not decompress: {e}') from None
    data = out.getvalue()
    return (lambda at, count: data[at:at + count]), sections


def _fill_from_filename(result, path):
    m = re.search(r'\[(0[0-9A-Fa-f]{15})\]', path.name)
    if m:
        tid = int(m.group(1), 16)
        result['title_id'] = f'{tid:016X}'
        result['titles'] = [result['title_id']]
        result['app_title_id'] = f'{app_title_id(tid):016X}'
        result['kind'] = kind_of(tid)


def _write_icon(icon_dir, result, icon):
    """La miniatura en el sandbox del llamador: <title ID>.jpg, escritura atómica."""
    key = result['app_title_id'] or result['title_id'] or 'sin-id'
    folder = Path(icon_dir)
    try:
        folder.mkdir(parents=True, exist_ok=True)
        target = folder / f'{key}.jpg'
        tmp = folder / f'{key}.jpg.partial'
        tmp.write_bytes(icon)
        os.replace(tmp, target)
        return target.name
    except OSError:
        return None


def scan_files(paths, keys_path=None, icon_dir=None):
    keys = parse_keys(keys_path)
    return [read_dump(p, keys, icon_dir) for p in paths]


def main(argv=None):
    ap = argparse.ArgumentParser(
        prog='porter.mount_meta',
        description='Game identity (name, version, icon) from dumps, without preparing anything.')
    ap.add_argument('-k', '--keys', help='prod.keys of the player')
    ap.add_argument('--icon-dir', help='folder for the cached icon thumbnails')
    ap.add_argument('files', nargs='+', help='NSP/XCI/NSZ/XCZ files to identify')
    a = ap.parse_args(argv)
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(encoding='utf-8', errors='replace')
    print(json.dumps(scan_files(a.files, a.keys, a.icon_dir), ensure_ascii=False))
    return 0


if __name__ == '__main__':
    sys.exit(main())
