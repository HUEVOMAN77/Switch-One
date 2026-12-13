"""Modo Montaje Fase 2: identidad de un dump sin preparar nada, con dumps sintéticos.

Se construye un PFS0 con un NCA de control sintético (cabecera AES-XTS, sección
RomFS AES-CTR con IVFC, NACP e icono) y claves de prueba generadas: ningún
juego ni clave real toca el repo. Lo que se prueba es el lector de
porter/mount_meta.py tal como correrá en el teléfono.
"""
import json
import struct
import sys
import tempfile
import unittest
import zlib
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from porter import dumps, mount_meta

try:
    from Crypto.Cipher import AES
except ImportError:
    from Cryptodome.Cipher import AES

BASE = 0x0100000000AAA000
HEADER_KEY = bytes(range(32))
KEY_AREA_KEK = b'K' * 16
TITLEKEK = b'T' * 16
CTR_KEY = b'C' * 16
TITLE_KEY = b'Y' * 16
GENERATION = 0x01020304
SECURE_VALUE = 0xA0B0C0D0
ICON_ES = b'\xff\xd8\xff\xe0icono-es\xff\xd9'
ICON_EN = b'\xff\xd8\xff\xe0icon-en\xff\xd9'


def xts_encrypt_sector(plain, sector, header_key):
    data = AES.new(header_key[:16], AES.MODE_ECB)
    tweak = AES.new(header_key[16:32], AES.MODE_ECB)
    t = int.from_bytes(tweak.encrypt(sector.to_bytes(16, 'big')), 'little')
    mask = (1 << 128) - 1
    out = bytearray()
    for i in range(0, len(plain), 16):
        tb = t.to_bytes(16, 'little')
        block = bytes(a ^ b for a, b in zip(plain[i:i + 16], tb))
        out += bytes(a ^ b for a, b in zip(data.encrypt(block), tb))
        t = ((t << 1) & mask) ^ (0x87 if t >> 127 else 0)
    return bytes(out)


def nacp(name_en='Synthetic Game', name_es='Juego Sintético', version='1.2.3'):
    data = bytearray(0x4000)
    for index, name in ((0, name_en), (5, name_es)):
        encoded = name.encode('utf-8')
        data[index * 0x300:index * 0x300 + len(encoded)] = encoded
    data[0x3060:0x3060 + len(version)] = version.encode()
    return bytes(data)


def romfs(files):
    """Un RomFS mínimo: raíz con los archivos dados, en orden."""
    dir_table = struct.pack('<IIIIII', 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0, 0, 0)
    entries = []
    data = bytearray()
    offsets = []
    for _name, content in files:
        offsets.append(len(data))
        data += content
        data += b'\0' * (-len(data) % 0x10)
    table = bytearray()
    for i, ((name, content), offset) in enumerate(zip(files, offsets)):
        entry_at = len(table)
        name_bytes = name.encode()
        entry_size = 0x20 + ((len(name_bytes) + 3) & ~3)
        sibling = entry_at + entry_size if i + 1 < len(files) else 0xFFFFFFFF
        table += struct.pack('<IIQQII', 0, sibling, offset, len(content), 0, len(name_bytes))
        table += name_bytes + b'\0' * (entry_size - 0x20 - len(name_bytes))
    header_size = 0x50
    dir_off = header_size
    file_off = dir_off + len(dir_table)
    data_off = file_off + len(table)
    header = struct.pack('<10Q', header_size,
                         0, 0,                       # dir hash
                         dir_off, len(dir_table),    # dir table
                         0, 0,                       # file hash
                         file_off, len(table),       # file table
                         data_off)
    return header + dir_table + bytes(table) + bytes(data)


def control_section(files, encryption=3):
    """(sección en claro, FsHeader) con IVFC real: num_levels=7 (el maestro
    cuenta como nivel 0) y 6 cabeceras de nivel, como un RomFS de verdad."""
    image = romfs(files)
    level_sizes = [0x20] * 5 + [len(image)]
    offsets = []
    at = 0
    for size in level_sizes:
        offsets.append(at)
        at += (size + 0x1FF) & ~0x1FF
    section = bytearray(at)
    section[offsets[-1]:offsets[-1] + len(image)] = image
    hash_data = bytearray(0xF8)
    hash_data[0:4] = b'IVFC'
    struct.pack_into('<II', hash_data, 4, 0x10000, 0x20)
    struct.pack_into('<I', hash_data, 0xC, 7)
    for i, (logical, size) in enumerate(zip(offsets, level_sizes)):
        struct.pack_into('<QQI', hash_data, 0x10 + i * 0x18, logical, size, 14)
    fs_header = bytearray(0x200)
    struct.pack_into('<HBBB', fs_header, 0, 2, 0, 3, encryption)
    fs_header[8:8 + 0xF8] = hash_data
    struct.pack_into('<II', fs_header, 0x140, GENERATION, SECURE_VALUE)
    return bytes(section), bytes(fs_header)


def nca(content_type, title_id, section=b'', fs_header=None, rights_id=b'',
        section_key=CTR_KEY, key_area=True):
    """Un NCA sintético: cabecera XTS + una sección CTR en 0x4000."""
    section_start = 0x4000
    section_end = section_start + ((len(section) + 0x1FF) & ~0x1FF)
    plain = bytearray(0xC00)
    plain[0x200:0x204] = b'NCA3'
    plain[0x205] = content_type
    plain[0x206] = 2          # KeyGenerationOld
    plain[0x207] = 0          # key area: application
    struct.pack_into('<Q', plain, 0x208, section_end if section else 0xC00)
    struct.pack_into('<Q', plain, 0x210, title_id)
    plain[0x220] = 3          # KeyGeneration -> master 2 -> *_02 en prod.keys
    plain[0x230:0x240] = rights_id or bytes(16)
    if section:
        struct.pack_into('<II', plain, 0x240, section_start // 0x200, section_end // 0x200)
        plain[0x400:0x600] = fs_header
    if key_area:
        key_area_plain = b'X' * 32 + section_key + bytes(16)
        plain[0x300:0x340] = AES.new(KEY_AREA_KEK, AES.MODE_ECB).encrypt(key_area_plain)
    encrypted_header = b''.join(
        xts_encrypt_sector(bytes(plain[i:i + 0x200]), i // 0x200, HEADER_KEY)
        for i in range(0, 0xC00, 0x200))
    if not section:
        return encrypted_header
    # IV CTR real: BE(secure_value) || BE(generation) (mount_meta._read_control);
    # el orden contrario era la invención anterior a la Fase 5
    nonce = struct.pack('>II', SECURE_VALUE, GENERATION)
    cipher = AES.new(section_key, AES.MODE_CTR, nonce=nonce,
                     initial_value=section_start >> 4)
    body = cipher.encrypt(section)
    return encrypted_header + bytes(section_start - 0xC00) + body + bytes(section_end - section_start - len(section))


def control_nca(title_id=BASE, rights_id=b'', section_key=CTR_KEY, encryption=3,
                name_es='Juego Sintético', version='1.2.3'):
    section, fs_header = control_section([
        ('control.nacp', nacp(name_es=name_es, version=version)),
        ('icon_AmericanEnglish.dat', ICON_EN),
        ('icon_LatinAmericanSpanish.dat', ICON_ES),
    ], encryption=encryption)
    return nca(mount_meta.CONTENT_CONTROL, title_id, section, fs_header,
               rights_id=rights_id, section_key=section_key)


def meta_nca(title_id):
    return nca(mount_meta.CONTENT_META, title_id)


def ticket(title_id, personalized=False):
    rights_id = bytes.fromhex(f'{title_id:016X}' + '0' * 16)
    data = bytearray(0x400)
    data[0x180:0x190] = AES.new(TITLEKEK, AES.MODE_ECB).encrypt(TITLE_KEY)
    data[0x281] = 1 if personalized else 0
    data[0x285] = 2           # revisión = master key 2 -> titlekek_02
    data[0x2A0:0x2B0] = rights_id
    return f'{rights_id.hex()}.tik', bytes(data)


def pfs0(files):
    return (dumps._pfs0_header([n for n, _ in files], [len(d) for _, d in files])
            + b''.join(d for _, d in files))


def hfs0(files):
    names = b''.join(n.encode() + b'\0' for n, _ in files)
    table, offset, string = b'', 0, 0
    for n, data in files:
        table += struct.pack('<QQII32sQ', offset, len(data), string, 0, bytes(32), 0)
        offset += len(data)
        string += len(n) + 1
    return (struct.pack('<4sIII', b'HFS0', len(files), len(names), 0)
            + table + names + b''.join(d for _, d in files))


class MountMeta(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory(prefix='nx2a_mount_meta_')
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.keys = self.root / 'prod.keys'
        self.keys.write_text(
            f'header_key = {HEADER_KEY.hex()}\n'
            f'key_area_key_application_02 = {KEY_AREA_KEK.hex()}\n'
            f'titlekek_02 = {TITLEKEK.hex()}\n')
        self.icons = self.root / 'icons'

    def write(self, name, data):
        path = self.root / name
        path.write_bytes(data)
        return path

    def base_nsp(self, name='Juego [0100000000AAA000][v0].nsp'):
        return self.write(name, pfs0([
            ('a' * 32 + '.nca', control_nca()),
            ('b' * 32 + '.nca', meta_nca(BASE)),
        ]))

    def test_base_game_name_version_and_spanish_icon_without_extracting(self):
        path = self.base_nsp()
        before = path.read_bytes()
        result = mount_meta.scan_files([path], self.keys, self.icons)[0]
        self.assertEqual(result['title_id'], '0100000000AAA000')
        self.assertEqual(result['app_title_id'], '0100000000AAA000')
        self.assertEqual(result['kind'], 'base')
        self.assertEqual(result['name'], 'Juego Sintético')
        self.assertEqual(result['version'], '1.2.3')
        self.assertIsNone(result['reason'])
        self.assertEqual(result['icon'], '0100000000AAA000.jpg')
        self.assertEqual((self.icons / result['icon']).read_bytes(), ICON_ES)
        self.assertEqual(path.read_bytes(), before)   # nunca se escribe dentro del dump

    def test_title_key_game_reads_through_its_common_ticket(self):
        rights_id = bytes.fromhex(f'{BASE:016X}' + '0' * 16)
        tik_name, tik = ticket(BASE)
        path = self.write('retail.nsp', pfs0([
            ('a' * 32 + '.nca', control_nca(rights_id=rights_id, section_key=TITLE_KEY)),
            ('b' * 32 + '.nca', meta_nca(BASE)),
            (tik_name, tik),
        ]))
        result = mount_meta.scan_files([path], self.keys, self.icons)[0]
        self.assertEqual(result['name'], 'Juego Sintético')
        self.assertIsNone(result['reason'])

    def test_personalized_ticket_is_a_reason_not_a_crash(self):
        rights_id = bytes.fromhex(f'{BASE:016X}' + '0' * 16)
        tik_name, tik = ticket(BASE, personalized=True)
        path = self.write('personal.nsp', pfs0([
            ('a' * 32 + '.nca', control_nca(rights_id=rights_id, section_key=TITLE_KEY)),
            (tik_name, tik),
        ]))
        result = mount_meta.scan_files([path], self.keys)[0]
        self.assertEqual(result['title_id'], '0100000000AAA000')
        self.assertIsNone(result['name'])
        self.assertEqual(result['reason'], 'personalized_ticket')

    def test_update_and_dlc_kinds_and_app_title(self):
        update = BASE + 0x800
        tik_name, tik = ticket(update)
        upd_path = self.write('update.nsp', pfs0([
            ('a' * 32 + '.nca', control_nca(version='2.0.0')),
            ('b' * 32 + '.nca', meta_nca(update)),
            (tik_name, tik),
        ]))
        dlc = BASE + 0x1001
        dlc_tik, dlc_data = ticket(dlc)
        dlc_path = self.write('dlc.nsp', pfs0([
            ('c' * 32 + '.nca', meta_nca(dlc)),
            (dlc_tik, dlc_data),
        ]))
        upd, dlc_result = mount_meta.scan_files([upd_path, dlc_path], self.keys)
        self.assertEqual((upd['kind'], upd['app_title_id'], upd['version']),
                         ('update', '0100000000AAA000', '2.0.0'))
        self.assertEqual((dlc_result['kind'], dlc_result['app_title_id']),
                         ('dlc', '0100000000AAA000'))
        self.assertIsNone(dlc_result['reason'])   # un DLC no trae control: se adjunta

    def test_no_keys_still_lists_the_game_by_ticket_and_filename(self):
        tik_name, tik = ticket(BASE)
        path = self.write('Sin Claves [0100000000AAA000][v0].nsp', pfs0([
            ('a' * 32 + '.nca', control_nca()),
            (tik_name, tik),
        ]))
        result = mount_meta.scan_files([path], None)[0]
        self.assertEqual(result['title_id'], '0100000000AAA000')
        self.assertEqual(result['kind'], 'base')
        self.assertIsNone(result['name'])
        self.assertEqual(result['reason'], 'no_keys')

    def test_missing_key_area_entry_names_the_entry_not_the_value(self):
        keys = self.root / 'solo-header.keys'
        keys.write_text(f'header_key = {HEADER_KEY.hex()}\n')
        result = mount_meta.scan_files([self.base_nsp()], keys)[0]
        self.assertEqual(result['reason'], 'missing_key')
        self.assertIn('key_area_key_application_02', result['detail'])
        self.assertNotIn(KEY_AREA_KEK.hex(), result['detail'])

    def test_corrupt_and_empty_files_do_not_stop_the_scan(self):
        corrupt = self.write('Roto [0100000000BBB000][v0].nsp', b'esto no es un dump')
        empty = self.write('vacio.nsp', b'')
        good = self.base_nsp()
        results = mount_meta.scan_files([corrupt, empty, good], self.keys, self.icons)
        self.assertEqual(results[0]['reason'], 'not_a_dump')
        self.assertEqual(results[0]['title_id'], '0100000000BBB000')   # etiqueta del nombre
        self.assertEqual(results[1]['reason'], 'empty_file')
        self.assertEqual(results[2]['name'], 'Juego Sintético')

    def test_unsupported_encryption_is_said_plainly(self):
        path = self.write('bktr.nsp', pfs0([
            ('a' * 32 + '.nca', control_nca(encryption=4)),
            ('b' * 32 + '.nca', meta_nca(BASE)),
        ]))
        result = mount_meta.scan_files([path], self.keys)[0]
        self.assertEqual(result['reason'], 'unsupported_encryption')
        self.assertEqual(result['title_id'], '0100000000AAA000')

    def test_cartridge_xci_reads_control_from_the_secure_partition(self):
        secure = hfs0([
            ('a' * 32 + '.nca', control_nca()),
            ('b' * 32 + '.nca', meta_nca(BASE)),
        ])
        header = bytearray(0x200)
        header[0x100:0x104] = b'HEAD'
        struct.pack_into('<Q', header, 0x130, 0x200)
        path = self.write('cartucho.xci', bytes(header) + hfs0([('secure', secure)]))
        result = mount_meta.scan_files([path], self.keys, self.icons)[0]
        self.assertEqual(result['name'], 'Juego Sintético')
        self.assertEqual(result['kind'], 'base')

    def test_compressed_nsz_control_expands_only_itself(self):
        zstd = dumps.zstd_mod()
        section, fs_header = control_section([
            ('control.nacp', nacp()),
            ('icon_LatinAmericanSpanish.dat', ICON_ES),
        ])
        plain_nca = nca(mount_meta.CONTENT_CONTROL, BASE, section, fs_header)
        section_start = 0x4000
        section_size = len(plain_nca) - section_start
        nonce = struct.pack('>II', SECURE_VALUE, GENERATION)   # contador NCZ: BE(secure) || BE(generation), como el IV real
        ncz = bytearray(plain_nca[:section_start])
        ncz += struct.pack('<8sQ', b'NCZSECTN', 1)
        ncz += struct.pack('<QQQQ16s16s', section_start, section_size, 3, 0,
                           CTR_KEY, nonce + bytes(8))
        ncz += zstd.compress(section + bytes(section_size - len(section)))
        path = self.write('comprimido.nsz', pfs0([
            ('a' * 32 + '.ncz', bytes(ncz)),
            ('b' * 32 + '.nca', meta_nca(BASE)),
        ]))
        result = mount_meta.scan_files([path], self.keys, self.icons)[0]
        self.assertEqual(result['name'], 'Juego Sintético')
        self.assertEqual((self.icons / result['icon']).read_bytes(), ICON_ES)

    def test_merged_dump_reports_every_title_and_the_newest_control(self):
        update = BASE + 0x800
        path = self.write('fusionado.nsp', pfs0([
            ('a' * 32 + '.nca', control_nca(version='1.0.0')),
            ('b' * 32 + '.nca', meta_nca(BASE)),
            ('c' * 32 + '.nca', control_nca(version='3.0.0')),
            ('d' * 32 + '.nca', meta_nca(update)),
        ]))
        result = mount_meta.scan_files([path], self.keys)[0]
        self.assertEqual(result['kind'], 'base')
        self.assertEqual(result['titles'], ['0100000000AAA000', '0100000000AAA800'])
        self.assertEqual(result['version'], '3.0.0')

    def test_cli_prints_one_json_list(self):
        import contextlib
        import io
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = mount_meta.main(['-k', str(self.keys), '--icon-dir', str(self.icons),
                                    str(self.base_nsp())])
        self.assertEqual(code, 0)
        rows = json.loads(out.getvalue())
        self.assertEqual(rows[0]['name'], 'Juego Sintético')


if __name__ == '__main__':
    unittest.main()
