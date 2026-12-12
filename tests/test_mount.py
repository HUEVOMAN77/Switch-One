"""Modo Montaje Fases 3-4: nxnative/dm/mount/dm_mount.c, the random-access dump
reader, against synthetic dumps built here in Python (test keys only, no real
keys or games). The builder is an independent implementation of the same
formats porter/mount_meta.py reads (PFS0/HFS0, NCA header AES-XTS, section
AES-CTR, IVFC RomFS, hierarchical-SHA256 ExeFS, NCZ blocks), so bytes the C
reader returns are compared against the plaintext the builder started from:
full files, sampled unaligned ranges across block boundaries, listings and
ExeFS modules, plus the honest refusals (BKTR update alone, stream NCZ,
missing key named but never valued, corrupted hashes)."""
import hashlib
import os
import random
import struct
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO / 'tests'))
import host_cc  # noqa: E402

try:
    from Crypto.Cipher import AES
except ImportError:
    try:
        from Cryptodome.Cipher import AES
    except ImportError:
        AES = None
try:
    from compression import zstd
except ImportError:
    try:
        from backports import zstd
    except ImportError:
        zstd = None

# Test keys (deterministic, worthless anywhere else).
HEADER_KEY = bytes(range(32))
KEY_AREA_KEK = b'\xA0' * 16        # key_area_key_application_09
KEY_AREA_KEK_ALT = b'\xA1' * 16    # key_area_key_application_0a
TITLEKEK = b'\xB0' * 16            # titlekek_09
SECTION_KEY = b'\x5A' * 16
TITLE_ID = 0x0100ABCD12340000
GENERATION = 10                    # NCA key generation; prod.keys suffix 09


def align(n, a):
    return (n + a - 1) // a * a


def ctr(key, nonce, abs_off, data):
    c = AES.new(key, AES.MODE_CTR, nonce=nonce, initial_value=abs_off >> 4)
    return c.encrypt(data)


def xts_sector_encrypt(sector, plain):
    data = AES.new(HEADER_KEY[:16], AES.MODE_ECB)
    tweak = AES.new(HEADER_KEY[16:], AES.MODE_ECB)
    t = int.from_bytes(tweak.encrypt(sector.to_bytes(16, 'big')), 'little')
    mask = (1 << 128) - 1
    out = bytearray()
    for i in range(0, len(plain), 16):
        tb = t.to_bytes(16, 'little')
        block = bytes(a ^ b for a, b in zip(plain[i:i + 16], tb))
        out += bytes(a ^ b for a, b in zip(data.encrypt(block), tb))
        t = ((t << 1) & mask) ^ (0x87 if t >> 127 else 0)
    return bytes(out)


def build_romfs(files):
    """{path: bytes} -> a RomFS image (hash tables zeroed; the reader walks
    the directory/file chains, as the real filesystem's tables lay them out)."""
    dirs = {''}
    for path in files:
        parts = path.split('/')[:-1]
        for i in range(len(parts)):
            dirs.add('/'.join(parts[:i + 1]))
    dir_list = sorted(dirs, key=lambda d: (d.count('/'), d))
    dir_index = {d: i for i, d in enumerate(dir_list)}
    children_dirs = {d: [] for d in dir_list}
    children_files = {d: [] for d in dir_list}
    for d in dir_list[1:]:
        children_dirs[d.rpartition('/')[0]].append(d)
    file_list = sorted(files)
    for f in file_list:
        children_files[f.rpartition('/')[0]].append(f)
    # File data offsets, 0x10-aligned like a real RomFS.
    data = bytearray()
    file_off = {}
    for f in file_list:
        data += b'\0' * (align(len(data), 0x10) - len(data))
        file_off[f] = len(data)
        data += files[f]
    # Directory entries: root first, then the rest; offsets assigned in order.
    dir_entry_size = {d: align(0x18 + len(d.rpartition('/')[2].encode()), 4) for d in dir_list}
    dir_at = {}
    at = 0
    for d in dir_list:
        dir_at[d] = at
        at += dir_entry_size[d]
    file_entry_size = {f: align(0x20 + len(f.rpartition('/')[2].encode()), 4) for f in file_list}
    file_at = {}
    at = 0
    for f in file_list:
        file_at[f] = at
        at += file_entry_size[f]
    dir_table = bytearray(sum(dir_entry_size.values()))
    NONE = 0xFFFFFFFF
    for d in dir_list:
        parent = d.rpartition('/')[0]
        siblings = children_dirs[parent] if d else []
        sibling = siblings[siblings.index(d) + 1] if d and siblings.index(d) + 1 < len(siblings) else None
        name = d.rpartition('/')[2].encode()
        struct.pack_into('<IIIIII', dir_table, dir_at[d],
                         dir_at[parent] if d else NONE,
                         dir_at[sibling] if sibling else NONE,
                         dir_at[children_dirs[d][0]] if children_dirs[d] else NONE,
                         file_at[children_files[d][0]] if children_files[d] else NONE,
                         NONE, len(name))
        dir_table[dir_at[d] + 0x18:dir_at[d] + 0x18 + len(name)] = name
    file_table = bytearray(sum(file_entry_size.values()))
    for f in file_list:
        parent = f.rpartition('/')[0]
        siblings = children_files[parent]
        sibling = siblings[siblings.index(f) + 1] if siblings.index(f) + 1 < len(siblings) else None
        name = f.rpartition('/')[2].encode()
        struct.pack_into('<IIQQII', file_table, file_at[f],
                         dir_at[parent], file_at[sibling] if sibling else NONE,
                         file_off[f], len(files[f]), NONE, len(name))
        file_table[file_at[f] + 0x20:file_at[f] + 0x20 + len(name)] = name
    dir_hash_size, file_hash_size = 0x40, 0x40
    dir_table_off = 0x50 + dir_hash_size
    file_hash_off = dir_table_off + len(dir_table)
    file_table_off = file_hash_off + file_hash_size
    data_off = align(file_table_off + len(file_table), 0x200)
    header = struct.pack('<10Q', 0x50, 0x50, dir_hash_size, dir_table_off, len(dir_table),
                         file_hash_off, file_hash_size, file_table_off, len(file_table), data_off)
    image = bytearray(data_off)
    image[0:0x50] = header
    image[dir_table_off:dir_table_off + len(dir_table)] = dir_table
    image[file_table_off:file_table_off + len(file_table)] = file_table
    return bytes(image) + bytes(data)


def wrap_ivfc(romfs, levels=2):
    """RomFS -> section plaintext + FsHeader hash_data (IVFC)."""
    block = 0x4000
    hashes = b''.join(hashlib.sha256(romfs[i:i + block]).digest()
                      for i in range(0, len(romfs), block))
    if levels == 3:
        hashes2 = b''.join(hashlib.sha256(hashes[i:i + block]).digest()
                           for i in range(0, len(hashes), block))
        l0, l1 = hashes2, hashes
        off0 = 0
        off1 = align(len(l0), 0x200)
        off2 = align(off1 + len(l1), 0x200)
        section = bytearray(off2)
        section[off0:off0 + len(l0)] = l0
        section[off1:off1 + len(l1)] = l1
        level_rows = [(off0, len(l0)), (off1, len(l1)), (off2, len(romfs))]
        master_src = l0
    else:
        off0 = 0
        off1 = align(len(hashes), 0x200)
        section = bytearray(off1)
        section[off0:off0 + len(hashes)] = hashes
        level_rows = [(off0, len(hashes)), (off1, len(romfs))]
        master_src = hashes
    hash_data = bytearray(0xF8)
    struct.pack_into('<4sIII', hash_data, 0, b'IVFC', 0x20000, 0x20, len(level_rows))
    for i, (off, size) in enumerate(level_rows):
        struct.pack_into('<QQII', hash_data, 0x10 + i * 0x18, off, size, 14, 0)
    hash_data[0xA0:0xC0] = hashlib.sha256(master_src).digest()
    return bytes(section) + romfs, bytes(hash_data)


def build_pfs0(entries):
    """[(name, bytes)] -> PFS0 image (NSP entries and ExeFS share the shape)."""
    strs = b''.join(n.encode() + b'\0' for n, _ in entries)
    header = struct.pack('<4sII4x', b'PFS0', len(entries), len(strs))
    table = bytearray()
    off = 0
    name_off = 0
    for name, data in entries:
        table += struct.pack('<QQII', off, len(data), name_off, 0)
        off += len(data)
        name_off += len(name.encode()) + 1
    return header + bytes(table) + strs + b''.join(d for _, d in entries)


def wrap_sha256(pfs0):
    """ExeFS PFS0 -> section plaintext + FsHeader hash_data (hierarchical SHA-256)."""
    block = 0x200
    layer1 = b''.join(hashlib.sha256(pfs0[i:i + block].ljust(block, b'\0')).digest()
                      for i in range(0, len(pfs0), block))
    layer0 = hashlib.sha256(layer1).digest()
    off0, off1 = 0, align(len(layer0), 0x200)
    data_off = off1 + len(layer1)
    section = bytearray(data_off)
    section[off0:off0 + len(layer0)] = layer0
    section[off1:off1 + len(layer1)] = layer1
    hash_data = bytearray(0xF8)
    hash_data[0:0x20] = hashlib.sha256(layer0).digest()
    struct.pack_into('<II', hash_data, 0x20, block, 2)
    struct.pack_into('<QQ', hash_data, 0x28, off0, len(layer0))
    struct.pack_into('<QQ', hash_data, 0x38, off1, len(layer1))
    return bytes(section) + pfs0, bytes(hash_data)


def fs_header(fs_type, hash_type, enc_type, hash_data, generation, secure):
    h = bytearray(0x200)
    struct.pack_into('<HBBB', h, 0, 2, fs_type, hash_type, enc_type)
    h[8:8 + 0xF8] = hash_data
    struct.pack_into('<II', h, 0x140, generation, secure)
    return bytes(h)


def build_nca(title_id, content_type, sections, rights_id=b'\0' * 16,
              key_area_kek=KEY_AREA_KEK, corrupt=None):
    """sections: [(fs_type, plaintext, hash_type, hash_data, enc_type)] in
    order; section 0 starts at 0xC00 like a real program NCA. Returns
    (nca_bytes, plaintext_nca_bytes, section_ranges)."""
    offsets = []
    at = 0xC00
    for _t, plain, _h, _hd, _e in sections:
        offsets.append(at)
        at = align(at + len(plain), 0x200)
    plain_nca = bytearray(at)
    nonces = []
    for i, (_t, plain, _h, _hd, enc) in enumerate(sections):
        nonce = struct.pack('>II', 2, 0x11223344 + i)
        nonces.append(nonce)
        plain_nca[offsets[i]:offsets[i] + len(plain)] = plain
    headers = []
    for i, (fs_type, _p, hash_type, hash_data, enc) in enumerate(sections):
        headers.append(fs_header(fs_type, hash_type, enc, hash_data, 2, 0x11223344 + i))
    while len(headers) < 4:
        headers.append(bytes(0x200))
    header = bytearray(0xC00)
    header[0x200:0x204] = b'NCA3'
    header[0x205] = content_type
    header[0x206] = GENERATION
    header[0x207] = 0  # key area: application
    struct.pack_into('<Q', header, 0x208, at)
    struct.pack_into('<Q', header, 0x210, title_id)
    header[0x220] = GENERATION
    header[0x230:0x240] = rights_id
    for i, (_t, plain, _h, _hd, _e) in enumerate(sections):
        struct.pack_into('<II', header, 0x240 + i * 0x10,
                         offsets[i] // 0x200, align(offsets[i] + len(plain), 0x200) // 0x200)
        header[0x280 + i * 0x20:0x280 + (i + 1) * 0x20] = hashlib.sha256(headers[i]).digest()
    key_area = b'\x11' * 0x20 + SECTION_KEY + b'\x22' * 0x10
    enc_key_area = AES.new(key_area_kek, AES.MODE_ECB).encrypt(key_area)
    header[0x300:0x340] = enc_key_area
    for i in range(4):
        header[0x400 + i * 0x200:0x400 + (i + 1) * 0x200] = headers[i]
    if corrupt == 'fs_header':
        header[0x400 + 0x10] ^= 0xFF  # after its hash was taken
    plain_nca[0:0xC00] = header
    nca = bytearray(plain_nca)
    for i in range(6):
        nca[i * 0x200:(i + 1) * 0x200] = xts_sector_encrypt(i, bytes(header[i * 0x200:(i + 1) * 0x200]))
    ranges = []
    for i, (_t, plain, _h, _hd, enc) in enumerate(sections):
        ranges.append((offsets[i], len(plain), enc, nonces[i]))
        if enc == 3:
            nca[offsets[i]:offsets[i] + len(plain)] = ctr(SECTION_KEY, nonces[i], offsets[i], plain)
    if corrupt == 'ivfc':
        # Flip a byte of the RomFS hash level (section 1, offset 0 in it).
        nca[offsets[1]] ^= 0xFF
    return bytes(nca), bytes(plain_nca), ranges


def program_sections(romfs_files, modules, enc_romfs=3, ivfc_levels=2):
    romfs = build_romfs(romfs_files)
    romfs_section, romfs_hd = wrap_ivfc(romfs, ivfc_levels)
    exefs_section, exefs_hd = wrap_sha256(build_pfs0(sorted(modules.items())))
    return [(1, exefs_section, 2, exefs_hd, 3),
            (0, romfs_section, 3, romfs_hd, enc_romfs)]


def nca_entry(nca):
    return (hashlib.sha256(nca).hexdigest()[:32] + '.nca', nca)


def build_ticket(rights_id):
    t = bytearray(0x2C0)
    t[0x180:0x190] = AES.new(TITLEKEK, AES.MODE_ECB).encrypt(SECTION_KEY)
    t[0x281] = 0   # common
    t[0x285] = GENERATION - 1
    return (rights_id.hex() + '.tik', bytes(t))


def build_ncz(nca, plain_nca, ranges, block_exp=16, stream=False):
    """An NCZ of the NCA: raw 0x4000 head, section table with clear keys,
    then block-compressed plaintext (or one zstd stream when stream=True)."""
    head = nca[:0x4000]
    sect = struct.pack('<8sQ', b'NCZSECTN', len(ranges))
    for off, size, enc, nonce in ranges:
        sect += struct.pack('<QQQQ16s16s', off, size, enc, 0, SECTION_KEY, nonce + b'\0' * 8)
    stream_plain = plain_nca[0x4000:]
    if stream:
        return head + sect + zstd.compress(stream_plain)
    block = 1 << block_exp
    blocks = []
    for i in range(0, len(stream_plain), block):
        chunk = stream_plain[i:i + block]
        packed = zstd.compress(chunk)
        blocks.append(packed if len(packed) < len(chunk) else chunk)
    block_head = (b'NCZBLOCK' + bytes([2, 1, 0, block_exp])
                  + struct.pack('<IQ', len(blocks), len(stream_plain))
                  + b''.join(struct.pack('<I', len(b)) for b in blocks))
    return head + sect + block_head + b''.join(blocks)


def build_xci(entries):
    """A card image: header, root HFS0 (normal/secure/logo), secure HFS0."""
    def hfs0(items, data_at):
        strs = b''.join(n.encode() + b'\0' for n, _ in items)
        header = struct.pack('<4sII4x', b'HFS0', len(items), len(strs))
        table = bytearray()
        off = 0
        name_off = 0
        for name, data in items:
            table += struct.pack('<QQII', off, len(data), name_off, 0)
            off += len(data)
            name_off += len(name.encode()) + 1
            table += b'\0' * 0x28  # HFS0 entries are 0x40 bytes
        return header + bytes(table) + strs
    secure_table = hfs0(entries, 0)
    secure = secure_table + b''.join(d for _, d in entries)
    root_items = [('normal', b''), ('secure', secure), ('logo', b'')]
    root_table = hfs0(root_items, 0)
    card = bytearray(0x1000)
    card[0x100:0x104] = b'HEAD'
    struct.pack_into('<Q', card, 0x130, 0x1000)
    return bytes(card) + root_table + secure


RND = random.Random(7)
BIG = bytes(RND.randrange(256) for _ in range(3 << 20))
ROMFS_FILES = {
    'data/small.txt': b'hola montaje\n',
    'data/big.bin': BIG,
    'data/exact.bin': bytes(range(256)) * 1024,          # exactly one 256 KiB block
    'data/plus.bin': b'\x5c' * ((256 << 10) + 1),
    'data/sub/deep/leaf.dat': b'leaf' * 100,
    'empty.bin': b'',
    'ñandú.txt': 'ñandú'.encode(),
    'sound/bank.bnk': bytes(RND.randrange(256) for _ in range(70000)),
}
MODULES = {'main': b'\x7fNSO-main' * 5000, 'sdk': b'sdk-bytes' * 3000, 'rtld': b'rtld' * 100}


@unittest.skipUnless(AES and zstd and host_cc.posix(), 'needs pycryptodome, zstd and a POSIX cc')
class MountReader(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        d = Path(cls.tmp.name)
        cls.harness = d / 't_mount'
        cmd = ['cc', '-O2', '-std=gnu11', '-Wall', '-Wextra',
               '-I', str(REPO / 'nxnative/dm/third_party/zstd'),
               str(REPO / 'nxnative/dm/mount/tests/t_mount.c'),
               str(REPO / 'nxnative/dm/mount/dm_mount.c'),
               str(REPO / 'nxnative/dm/mount/dm_rom_provider.c'),
               str(REPO / 'nxnative/dm/third_party/zstd/zstddeclib.c'),
               '-lpthread', '-o', str(cls.harness)]
        r = subprocess.run(cmd, capture_output=True, text=True, timeout=300)
        if r.returncode:
            raise AssertionError(f'harness build failed:\n{r.stderr}')
        cls.keys = cls.write_keys(d / 'prod.keys')
        # Base program + control, key-area crypto, in an NSP.
        sections = program_sections(ROMFS_FILES, MODULES)
        cls.program_nca, cls.program_plain, cls.ranges = build_nca(TITLE_ID, 0, sections)
        control_sections = program_sections({'control.nacp': b'nacp' * 100}, {'main': b'x'})
        control_nca, _, _ = build_nca(TITLE_ID, 2, control_sections[1:])
        cls.base_nsp = d / 'base.nsp'
        cls.base_nsp.write_bytes(build_pfs0([nca_entry(cls.program_nca), nca_entry(control_nca)]))
        # Title-key variant with a common ticket.
        rights_id = TITLE_ID.to_bytes(8, 'big') + b'\0' * 8
        tk_nca, _, _ = build_nca(TITLE_ID, 0, sections, rights_id=rights_id)
        cls.titlekey_nsp = d / 'titlekey.nsp'
        cls.titlekey_nsp.write_bytes(build_pfs0([nca_entry(tk_nca), build_ticket(rights_id)]))
        # XCI (secure partition, key area, no ticket).
        cls.base_xci = d / 'base.xci'
        cls.base_xci.write_bytes(build_xci([nca_entry(cls.program_nca)]))
        # NSZ block mode and stream mode.
        ncz = build_ncz(cls.program_nca, cls.program_plain, cls.ranges)
        cls.base_nsz = d / 'base.nsz'
        cls.base_nsz.write_bytes(build_pfs0([(hashlib.sha256(cls.program_nca).hexdigest()[:32] + '.ncz', ncz)]))
        stream_ncz = build_ncz(cls.program_nca, cls.program_plain, cls.ranges, stream=True)
        cls.stream_nsz = d / 'stream.nsz'
        cls.stream_nsz.write_bytes(build_pfs0([(hashlib.sha256(cls.program_nca).hexdigest()[:32] + '.ncz', stream_ncz)]))
        # Update alone: BKTR RomFS section.
        update_sections = program_sections(ROMFS_FILES, MODULES, enc_romfs=4)
        update_nca, _, _ = build_nca(TITLE_ID | 0x800, 0, update_sections)
        cls.update_nsp = d / 'update.nsp'
        cls.update_nsp.write_bytes(build_pfs0([nca_entry(update_nca)]))
        # Corrupted variants.
        bad, _, _ = build_nca(TITLE_ID, 0, sections, corrupt='ivfc')
        cls.bad_ivfc = d / 'bad-ivfc.nsp'
        cls.bad_ivfc.write_bytes(build_pfs0([nca_entry(bad)]))
        bad, _, _ = build_nca(TITLE_ID, 0, sections, corrupt='fs_header')
        cls.bad_fsheader = d / 'bad-fsheader.nsp'
        cls.bad_fsheader.write_bytes(build_pfs0([nca_entry(bad)]))
        # Key area encrypted with the generation-suffix KEK (0a), and a keys
        # file whose 09 entry is wrong but 0a is right: candidate fallback.
        alt_nca, _, _ = build_nca(TITLE_ID, 0, sections, key_area_kek=KEY_AREA_KEK_ALT)
        cls.alt_nsp = d / 'alt.nsp'
        cls.alt_nsp.write_bytes(build_pfs0([nca_entry(alt_nca)]))
        cls.keys_wrong_first = cls.write_keys(d / 'prod-wrong-first.keys',
                                              key_area_09=b'\x99' * 16)
        cls.keys_missing = cls.write_keys(d / 'prod-missing.keys', omit=('key_area_key_application_09',
                                                                         'key_area_key_application_0a'))
        cls.keys_no_header = cls.write_keys(d / 'prod-no-header.keys', omit=('header_key',))

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    @staticmethod
    def write_keys(path, omit=(), key_area_09=KEY_AREA_KEK):
        rows = {
            'header_key': HEADER_KEY.hex(),
            'key_area_key_application_09': key_area_09.hex(),
            'key_area_key_application_0a': KEY_AREA_KEK_ALT.hex(),
            'titlekek_09': TITLEKEK.hex(),
        }
        path.write_text(''.join(f'{k} = {v}\n' for k, v in rows.items() if k not in omit))
        return path

    def run_harness(self, *args, env=None):
        e = dict(os.environ)
        if env:
            e.update(env)
        return subprocess.run([str(self.harness), *args], capture_output=True, env=e, timeout=120)

    def assert_listing_and_bytes(self, dump, keys=None):
        keys = keys or self.keys
        r = self.run_harness('list', str(keys), str(dump))
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        listed = {}
        for line in r.stdout.decode().splitlines():
            kind, rest = line.split(' ', 1)
            if kind == 'f':
                path, size = rest.rsplit(' ', 1)
                listed[path.lstrip('/')] = int(size)
        self.assertEqual(listed, {p: len(b) for p, b in ROMFS_FILES.items()})
        for path, want in ROMFS_FILES.items():
            r = self.run_harness('cat', str(keys), str(dump), '/' + path)
            self.assertEqual(r.returncode, 0, r.stderr.decode())
            self.assertEqual(hashlib.sha256(r.stdout).hexdigest(),
                             hashlib.sha256(want).hexdigest(), path)
        # Sampled unaligned ranges across cache-block boundaries.
        for off, length in [(0, 17), (255, 1000), (65535, 70000), ((256 << 10) - 3, 6),
                            ((1 << 20) + 13, 123457), (len(BIG) - 10, 100)]:
            r = self.run_harness('range', str(keys), str(dump), '/data/big.bin', str(off), str(length))
            self.assertEqual(r.returncode, 0, r.stderr.decode())
            self.assertEqual(r.stdout, BIG[off:off + length], f'range {off}+{length}')
        r = self.run_harness('exefs-list', str(keys), str(dump))
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        self.assertEqual({l.rsplit(' ', 1)[0]: int(l.rsplit(' ', 1)[1])
                          for l in r.stdout.decode().splitlines()},
                         {n: len(b) for n, b in MODULES.items()})
        for name, want in MODULES.items():
            r = self.run_harness('exefs-cat', str(keys), str(dump), name)
            self.assertEqual(r.returncode, 0, r.stderr.decode())
            self.assertEqual(r.stdout, want, name)

    def test_selftest_vectors(self):
        r = self.run_harness('selftest')
        self.assertEqual(r.returncode, 0, r.stderr.decode())

    def test_nsp_key_area(self):
        self.assert_listing_and_bytes(self.base_nsp)

    def test_nsp_title_key_ticket(self):
        self.assert_listing_and_bytes(self.titlekey_nsp)

    def test_xci_secure_partition(self):
        self.assert_listing_and_bytes(self.base_xci)

    def test_nsz_block_mode(self):
        self.assert_listing_and_bytes(self.base_nsz)

    def test_generation_suffix_fallback(self):
        # Key area under the 0a KEK; the 09 entry in this keys file is wrong,
        # so the first candidate must fail its hash check and the second win.
        self.assert_listing_and_bytes(self.alt_nsp, keys=self.keys_wrong_first)

    def test_small_cache_still_correct(self):
        r = self.run_harness('cat', str(self.keys), str(self.base_nsp), '/data/big.bin',
                             env={'DM_MOUNT_BLOCK_CACHE_MB': '1'})
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        self.assertEqual(r.stdout, BIG)

    def test_info_and_open_time(self):
        r = self.run_harness('info', str(self.keys), str(self.base_nsp), str(self.update_nsp))
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        out = r.stdout.decode()
        self.assertIn(f'title {TITLE_ID:016X}', out)
        self.assertIn('1 update', out)
        self.assertIn('1 control', out)
        r = self.run_harness('bench', str(self.keys), str(self.base_nsp), '20')
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        print(r.stdout.decode().strip())  # measured open time, for the record

    def test_update_alone_is_refused_honestly(self):
        r = self.run_harness('info', str(self.keys), str(self.update_nsp))
        self.assertNotEqual(r.returncode, 0)
        self.assertIn('BKTR', r.stderr.decode())

    def test_stream_ncz_is_refused_honestly(self):
        r = self.run_harness('info', str(self.keys), str(self.stream_nsz))
        self.assertNotEqual(r.returncode, 0)
        self.assertIn('stream-compressed', r.stderr.decode())

    def test_missing_key_is_named_never_valued(self):
        r = self.run_harness('info', str(self.keys_missing), str(self.base_nsp))
        self.assertNotEqual(r.returncode, 0)
        err = r.stderr.decode()
        self.assertIn('key_area_key_application_09', err)
        self.assertNotIn(SECTION_KEY.hex(), err.lower())
        self.assertNotIn(KEY_AREA_KEK.hex(), err.lower())

    def test_no_header_key(self):
        r = self.run_harness('info', str(self.keys_no_header), str(self.base_nsp))
        self.assertNotEqual(r.returncode, 0)
        self.assertIn('header_key', r.stderr.decode())

    def test_corruption_is_caught_at_open(self):
        for dump, needle in [(self.bad_ivfc, 'master hash'), (self.bad_fsheader, 'SHA-256')]:
            r = self.run_harness('info', str(self.keys), str(dump))
            self.assertNotEqual(r.returncode, 0, dump)
            self.assertIn(needle, r.stderr.decode(), dump)

    # ---- Fase 4: the rom provider over the reader -------------------------

    def test_provider_mounted_serves_the_romfs(self):
        r = self.run_harness('prov-info', str(self.keys), str(self.base_nsp), '1')
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        out = r.stdout.decode()
        self.assertIn('state 1', out)                      # DM_ROM_MOUNTED
        self.assertIn(f'title {TITLE_ID:016X}', out)
        self.assertIn(f'dump {self.base_nsp}', out)
        work = int(out.split('work ')[1].splitlines()[0])
        self.assertGreater(work, 0)                        # the real table size (the host floors it at 0x1000)
        # Listing and bytes through the provider, same as the reader's.
        r = self.run_harness('prov-list', str(self.keys), str(self.base_nsp))
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        listed = {}
        for line in r.stdout.decode().splitlines():
            kind, rest = line.split(' ', 1)
            if kind == 'f':
                path, size = rest.rsplit(' ', 1)
                listed[path.lstrip('/')] = int(size)
        self.assertEqual(listed, {p: len(b) for p, b in ROMFS_FILES.items()})
        for path, want in ROMFS_FILES.items():
            r = self.run_harness('prov-cat', str(self.keys), str(self.base_nsp), '/' + path)
            self.assertEqual(r.returncode, 0, r.stderr.decode())
            self.assertEqual(r.stdout, want, path)
        for off, length in [(0, 17), ((256 << 10) - 3, 6), ((1 << 20) + 13, 123457),
                            (len(BIG) - 10, 100), (len(BIG), 10)]:
            r = self.run_harness('prov-range', str(self.keys), str(self.base_nsp),
                                 '/data/big.bin', str(off), str(length))
            self.assertEqual(r.returncode, 0, r.stderr.decode())
            self.assertEqual(r.stdout, BIG[off:off + length], f'range {off}+{length}')

    def test_provider_guest_semantics(self):
        def stat(path):
            r = self.run_harness('prov-stat', str(self.keys), str(self.base_nsp), path)
            return r.returncode, r.stdout.decode().strip()
        self.assertEqual(stat('/'), (0, 'dir'))
        self.assertEqual(stat('/data'), (0, 'dir'))
        self.assertEqual(stat('/data/small.txt'), (0, f"file {len(ROMFS_FILES['data/small.txt'])}"))
        self.assertEqual(stat('/data/../empty.bin'), (0, 'file 0'))   # .. walks the tree
        self.assertEqual(stat('/nope.bin'), (1, 'ENOENT'))
        self.assertEqual(stat('/../nope.bin'), (1, 'ENOENT'))         # above the root
        self.assertEqual(stat('/data/small.txt/deeper'), (1, 'ENOENT'))
        # Opening a directory as a file, and listing a file: the folder answers.
        r = self.run_harness('prov-cat', str(self.keys), str(self.base_nsp), '/data')
        self.assertNotEqual(r.returncode, 0)
        self.assertIn('EISDIR', r.stderr.decode())
        r = self.run_harness('prov-list', str(self.keys), str(self.base_nsp), '/data/small.txt')
        self.assertNotEqual(r.returncode, 0)
        # Writes never land: create over an entry is EEXIST, the rest EROFS.
        for path, create, want in [('/data/small.txt', '1', 'EEXIST'), ('/data', '1', 'EEXIST'),
                                   ('/new.bin', '1', 'EROFS'), ('/data/small.txt', '0', 'EROFS'),
                                   ('/new.bin', '0', 'EROFS')]:
            r = self.run_harness('prov-write', str(self.keys), str(self.base_nsp), path, create)
            self.assertEqual(r.stdout.decode().strip(), want, (path, create))

    def test_provider_fallback_decision(self):
        # No dump named: classic, no reason, nothing opened.
        r = self.run_harness('prov-info', str(self.keys), '-', '1')
        self.assertIn('state 0', r.stdout.decode())
        # A dump that cannot open, with the folder there: fallback, reason said.
        for keys, dump, needle in [(self.keys_missing, self.base_nsp, 'key_area_key_application_09'),
                                   (self.keys_no_header, self.base_nsp, 'header_key'),
                                   (self.keys, self.update_nsp, 'BKTR'),
                                   (self.keys, self.stream_nsz, 'stream-compressed'),
                                   (self.keys, self.bad_ivfc, 'master hash')]:
            r = self.run_harness('prov-info', str(keys), str(dump), '1')
            out = r.stdout.decode()
            self.assertIn('state 2', out, (dump, out))       # DM_ROM_FALLBACK
            self.assertIn(needle, out, dump)
            # The same dump with no folder to fall back to: failed, same reason.
            r = self.run_harness('prov-info', str(keys), str(dump), '0')
            out = r.stdout.decode()
            self.assertIn('state 3', out, (dump, out))       # DM_ROM_FAILED
            self.assertIn(needle, out, dump)
        # A dump path that is not there at all.
        r = self.run_harness('prov-info', str(self.keys), str(self.base_nsp) + '.gone', '1')
        self.assertIn('state 2', r.stdout.decode())


if __name__ == '__main__':
    unittest.main()
