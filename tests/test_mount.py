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


def wrap_ivfc(romfs, levels=7):
    """RomFS -> section plaintext + FsHeader hash_data (IVFC), real layout.

    `levels` is the header's num_levels, which counts the master hash
    itself as level 0: a real RomFS reports 7 and carries 6 level headers
    (5 hash levels + the data level). Level headers sit at hash_data+0x10
    (0x18 each), 0x20 bytes of salt/reserved follow at +0xA0, and the
    master hash -- SHA-256 of the first hash level's first block, the
    level zero-padded to the block size -- is at +0xC0, as hactool/LibHac
    lay ivfc_hdr_t out. The old builder invented num_levels = header
    count with the master hash at +0xA0 over the whole first level, the
    reader matched the invention, and every real RomFS (Wonder's, 7
    levels) was refused at open."""
    assert 3 <= levels <= 7
    block = 0x4000
    # Hash levels from the data up: each hashes the next level's blocks
    # (a short last block zero-padded) and is stored padded to a block
    # multiple, as Nintendo writes them.
    chain = [romfs]
    for _ in range(levels - 2):
        below = chain[0]
        hashes = b''.join(hashlib.sha256(below[i:i + block].ljust(block, b'\0')).digest()
                          for i in range(0, len(below), block)) or hashlib.sha256(b'\0' * block).digest()
        chain.insert(0, hashes.ljust(align(len(hashes), block), b'\0'))
    level_rows = []
    section = bytearray()
    for data in chain:
        level_rows.append((len(section), len(data)))
        section += data
    hash_data = bytearray(0xF8)
    struct.pack_into('<4sIII', hash_data, 0, b'IVFC', 0x20000, 0x20, levels)
    for i, (off, size) in enumerate(level_rows):
        struct.pack_into('<QQII', hash_data, 0x10 + i * 0x18, off, size, 14, 0)
    hash_data[0xC0:0xE0] = hashlib.sha256(chain[0][:block].ljust(block, b'\0')).digest()
    return bytes(section), bytes(hash_data)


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


def wrap_sha256(pfs0, block=0x4000):
    """ExeFS PFS0 -> section plaintext + FsHeader hash_data (hierarchical SHA-256).

    Real layout (Switchbrew HierarchicalSha256Data): layer_count 2,
    region 0 is the hash table (one SHA-256 per block of the PFS0),
    region 1 is the PFS0 itself, master hash = SHA-256 of the hash table.
    The old builder invented hash-of-hashes + hashes + data-after-both,
    the reader matched the invention, and every real ExeFS failed."""
    table = b''.join(hashlib.sha256(pfs0[i:i + block].ljust(block, b'\0')).digest()
                     for i in range(0, len(pfs0), block))
    pfs0_off = align(len(table), 0x200)
    section = bytearray(pfs0_off)
    section[0:len(table)] = table
    hash_data = bytearray(0xF8)
    hash_data[0:0x20] = hashlib.sha256(table).digest()
    struct.pack_into('<II', hash_data, 0x20, block, 2)
    struct.pack_into('<QQ', hash_data, 0x28, 0, len(table))
    struct.pack_into('<QQ', hash_data, 0x38, pfs0_off, len(pfs0))
    return bytes(section) + pfs0, bytes(hash_data)


def fs_header(fs_type, hash_type, enc_type, hash_data, generation, secure, patch_info=b''):
    h = bytearray(0x200)
    struct.pack_into('<HBBB', h, 0, 2, fs_type, hash_type, enc_type)
    h[8:8 + 0xF8] = hash_data
    h[0x100:0x100 + len(patch_info)] = patch_info   # BKTR patch_info (Fase 6)
    struct.pack_into('<II', h, 0x140, generation, secure)
    return bytes(h)


def build_nca(title_id, content_type, sections, rights_id=b'\0' * 16,
              key_area_kek=KEY_AREA_KEK, corrupt=None, distribution=0):
    """sections: [(fs_type, plaintext, hash_type, hash_data, enc_type)] in
    order; section 0 starts at 0xC00 like a real program NCA. Returns
    (nca_bytes, plaintext_nca_bytes, section_ranges)."""
    offsets = []
    at = 0xC00
    for _t, plain, _h, _hd, _e, *_x in sections:
        offsets.append(at)
        at = align(at + len(plain), 0x200)
    plain_nca = bytearray(at)
    nonces = []
    for i, (_t, plain, _h, _hd, enc, *_x) in enumerate(sections):
        # CTR upper IV: BE(secure_value) || BE(generation), as Horizon
        # writes it (generation=2, secure=0x11223344+i in the FsHeader).
        nonce = struct.pack('>II', 0x11223344 + i, 2)
        nonces.append(nonce)
        plain_nca[offsets[i]:offsets[i] + len(plain)] = plain
    headers = []
    for i, (fs_type, _p, hash_type, hash_data, enc, *extra) in enumerate(sections):
        patch_info = extra[0].get('patch_info', b'') if extra else b''
        if extra and 'start' in extra[0]:
            assert offsets[i] == extra[0]['start'], (offsets[i], extra[0]['start'])
        headers.append(fs_header(fs_type, hash_type, enc, hash_data, 2, 0x11223344 + i, patch_info))
    while len(headers) < 4:
        headers.append(bytes(0x200))
    header = bytearray(0xC00)
    header[0x200:0x204] = b'NCA3'
    header[0x204] = distribution  # 0=Download, 1=GameCard (Switchbrew NCA)
    header[0x205] = content_type
    header[0x206] = GENERATION
    header[0x207] = 0  # key area: application
    struct.pack_into('<Q', header, 0x208, at)
    struct.pack_into('<Q', header, 0x210, title_id)
    header[0x220] = GENERATION
    header[0x230:0x240] = rights_id
    for i, (_t, plain, _h, _hd, _e, *_x) in enumerate(sections):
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
    for i, (_t, plain, _h, _hd, enc, *_x) in enumerate(sections):
        ranges.append((offsets[i], len(plain), enc, nonces[i]))
        if enc == 3:
            nca[offsets[i]:offsets[i] + len(plain)] = ctr(SECTION_KEY, nonces[i], offsets[i], plain)
    if corrupt == 'ivfc':
        # Flip a byte of the RomFS hash level (section 1, offset 0 in it).
        nca[offsets[1]] ^= 0xFF
    return bytes(nca), bytes(plain_nca), ranges


def program_sections(romfs_files, modules, enc_romfs=3, ivfc_levels=7):
    romfs = build_romfs(romfs_files)
    romfs_section, romfs_hd = wrap_ivfc(romfs, ivfc_levels)
    exefs_section, exefs_hd = wrap_sha256(build_pfs0(sorted(modules.items())))
    return [(1, exefs_section, 2, exefs_hd, 3),
            (0, romfs_section, 3, romfs_hd, enc_romfs)]



def build_bucket_table(raw_entries, entry_size, end_offset):
    """Bucket-tree table bytes (node storage + entry sets, 0x4000 each)
    plus its 16-byte BKTR header, as the FsHeader patch_info carries it."""
    per_node = (0x4000 - 0x10) // entry_size
    sets = [raw_entries[i:i + per_node] for i in range(0, len(raw_entries), per_node)] or [[]]
    offsets_per_node = (0x4000 - 0x10) // 8
    l2 = 0
    if len(sets) > offsets_per_node:
        l2_count = (len(sets) + offsets_per_node - 1) // offsets_per_node
        l2 = (len(sets) - (offsets_per_node - (l2_count - 1)) + offsets_per_node - 1) // offsets_per_node
    node = bytearray((1 + l2) * 0x4000)
    # L1 node: index 0, count of set offsets, tree end offset; then the
    # first key of each entry set (the reader validates the shape).
    struct.pack_into('<IIQ', node, 0, 0, min(len(sets), offsets_per_node), end_offset)
    for i, group in enumerate(sets[:offsets_per_node]):
        struct.pack_into('<Q', node, 0x10 + i * 8, struct.unpack_from('<Q', group[0])[0] if group else 0)
    body = bytearray()
    for i, group in enumerate(sets):
        entry_set = bytearray(0x4000)
        set_end = end_offset
        struct.pack_into('<IIQ', entry_set, 0, i, len(group), set_end)
        for j, raw in enumerate(group):
            entry_set[0x10 + j * entry_size:0x10 + (j + 1) * entry_size] = raw
        body += entry_set
    header = struct.pack('<4sIII', b'BKTR', 1, len(raw_entries), 0)
    return bytes(node) + bytes(body), header


def build_bktr_section(base_section, merged_files, section_start, secure=0x11223345,
                       ivfc_levels=7):
    """An update RomFS section (AesCtrEx/BKTR) whose virtual section is the
    merged RomFS, over the base section's plaintext. Virtual 0x4000 blocks
    identical to the base at the same offset become original ranges; the
    rest are patch data under three subsections (two CTR generations and
    one not-encrypted), then the indirect and aes-ctr-ex bucket tables
    encrypted with the plain section CTR. Returns (section_bytes_for_nca,
    section_plaintext_for_ncz, hash_data, patch_info, stats)."""
    virtual, hash_data = wrap_ivfc(build_romfs(merged_files), ivfc_levels)
    block = 0x4000
    reloc = []          # (virt, phys, is_patch)
    patch = bytearray()
    at = 0
    while at < len(virtual):
        chunk = virtual[at:at + block]
        is_patch = base_section[at:at + len(chunk)] != chunk
        if reloc and reloc[-1][2] == is_patch and \
                reloc[-1][1] + (at - reloc[-1][0]) == (len(patch) if is_patch else at):
            pass   # extend the current run
        else:
            reloc.append((at, len(patch) if is_patch else at, is_patch))
        if is_patch:
            patch += chunk
        at += len(chunk)
    indirect_off = align(len(patch), 0x200)
    patch_plain = bytes(patch).ljust(indirect_off, b'\0')
    reloc_raw = [struct.pack('<QQI', virt, phys, 1 if is_patch else 0)
                 for virt, phys, is_patch in reloc]
    indirect_table, indirect_header = build_bucket_table(reloc_raw, 20, len(virtual))
    aes_off = indirect_off + len(indirect_table)
    # Subsections over the patch data: generation 7, generation 9, plain;
    # then the tables region under the FsHeader generation (2).
    third = align(indirect_off // 3, 16)
    subsecs = [(0, 1, 7), (third, 1, 9), (2 * third, 0, 0)]
    subsec_raw = [struct.pack('<QB3xI', off, enc, gen) for off, enc, gen in subsecs]
    # Real layout: the subsection tree ends at the patch-data end
    # (indirect_off); the indirect table (0x8000+) sits between the
    # data and the aes-ctr-ex table, as in Wonder's merged XCI.
    aes_table, aes_header = build_bucket_table(subsec_raw, 16, indirect_off)
    # Encrypt patch data per subsection (counter from the absolute offset).
    patch_enc = bytearray(patch_plain)
    for (off, enc, gen), (next_off, _e, _g) in zip(subsecs, subsecs[1:] + [(indirect_off, 0, 0)]):
        if enc and off < indirect_off:
            end = min(next_off, indirect_off)
            nonce = struct.pack('>II', secure, gen)
            patch_enc[off:end] = ctr(SECTION_KEY, nonce, section_start + off, patch_plain[off:end])
    # Tables under the plain section CTR (FsHeader generation 2).
    nonce = struct.pack('>II', secure, 2)
    indirect_enc = ctr(SECTION_KEY, nonce, section_start + indirect_off, indirect_table)
    aes_enc = ctr(SECTION_KEY, nonce, section_start + aes_off, aes_table)
    patch_info = (struct.pack('<QQ', indirect_off, len(indirect_table)) + indirect_header +
                  struct.pack('<QQ', aes_off, len(aes_table)) + aes_header)
    stats = {'reloc': reloc, 'virtual': virtual,
             'original_bytes': sum((reloc[i + 1][0] if i + 1 < len(reloc) else len(virtual)) - r[0]
                                   for i, r in enumerate(reloc) if not r[2]),
             'patch_bytes': len(patch)}
    return (bytes(patch_enc) + indirect_enc + aes_enc,
            patch_plain + indirect_table + aes_table,
            hash_data, patch_info, stats)


def nca_entry(nca):
    return (hashlib.sha256(nca).hexdigest()[:32] + '.nca', nca)


def build_cnmt(title_id, version, meta_type, entries):
    """A CNMT as LibHac/Switchbrew lay it out: 0x20 header (title,
    version, type 0x80 Application / 0x81 Patch, extended-header size,
    content count), extended header (0x10 application, 0x18 patch),
    then 0x38 content records (hash, content ID = first 16 hash bytes =
    the NCA entry file name, 6-byte size, NcmContentType, id offset),
    then the trailing 0x20 digest. entries: [(nca_bytes, ncm_type)]."""
    ext_size = 0x10 if meta_type == 0x80 else 0x18
    ext = bytearray(ext_size)
    if meta_type == 0x80:
        struct.pack_into('<Q', ext, 0, title_id | 0x800)   # patch id
    else:
        struct.pack_into('<Q', ext, 0, title_id & ~0xFFF)  # application id
    header = bytearray(0x20)
    struct.pack_into('<QI', header, 0, title_id, version)
    header[0xC] = meta_type
    struct.pack_into('<HH', header, 0xE, ext_size, len(entries))
    body = bytearray(header) + ext
    for nca, ncm_type in entries:
        digest = hashlib.sha256(nca).digest()
        rec = bytearray(0x38)
        rec[0:0x20] = digest
        rec[0x20:0x30] = digest[:16]
        rec[0x30:0x36] = len(nca).to_bytes(6, 'little')
        rec[0x36] = ncm_type      # 1=Program, 3=Control
        rec[0x37] = 0             # id offset (program index)
        body += rec
    return bytes(body) + hashlib.sha256(bytes(body)).digest()


def meta_nca(title_id, cnmt, distribution=0):
    """A meta NCA (content type 1) whose RomFS holds the .cnmt file."""
    sections = program_sections({f'{title_id:016x}.cnmt': cnmt},
                                {'main': b'x'})[1:]
    nca, _, _ = build_nca(title_id, 1, sections, distribution=distribution)
    return nca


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
                str(REPO / 'nxnative/dm/mount/dm_kvpk.c'),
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
        # Update alone: BKTR RomFS section (no patch_info: refused for
        # having no base, before the tables are even looked at).
        update_sections = program_sections(ROMFS_FILES, MODULES, enc_romfs=4)
        update_nca, _, _ = build_nca(TITLE_ID, 0, update_sections)
        cls.update_nsp = d / 'update.nsp'
        cls.update_nsp.write_bytes(build_pfs0([nca_entry(update_nca)]))
        # ---- Fase 6: layered base + BKTR update + DLC -------------------
        # The merged RomFS the update produces: one file changed, one
        # added, one deleted; the rest (the 3 MB big.bin included) reads
        # from the base dump through original BKTR ranges.
        cls.merged_files = dict(ROMFS_FILES)
        cls.merged_files['data/small.txt'] = b'hola actualizacion\n'
        cls.merged_files['update/added.txt'] = b'nuevo en el update\n' * 50
        del cls.merged_files['sound/bank.bnk']
        cls.update_modules = {'main': b'\x7fNSO-main-update' * 4000,
                              'sdk': MODULES['sdk'], 'rtld': MODULES['rtld']}
        base_section = sections[1][1]
        upd_exefs_section, upd_exefs_hd = wrap_sha256(
            build_pfs0(sorted(cls.update_modules.items())))
        romfs_start = align(0xC00 + len(upd_exefs_section), 0x200)
        bktr_sec, bktr_plain, bktr_hd, patch_info, cls.bktr_stats = build_bktr_section(
            base_section, cls.merged_files, romfs_start)
        assert cls.bktr_stats['original_bytes'] > (1 << 20)  # base ranges really exercised
        assert cls.bktr_stats['patch_bytes'] > 0
        upd_sections = [(1, upd_exefs_section, 2, upd_exefs_hd, 3),
                        (0, bktr_sec, 3, bktr_hd, 4,
                         {'patch_info': patch_info, 'start': romfs_start})]
        upd_nca, upd_plain, upd_ranges = build_nca(TITLE_ID, 0, upd_sections)
        cls.bktr_update_nsp = d / 'update-bktr.nsp'
        cls.bktr_update_nsp.write_bytes(build_pfs0([nca_entry(upd_nca)]))
        # The same update as an NSZ: the expanded section is plaintext
        # (patch data and tables decrypted), as nsz stores it.
        upd_plain_ncz = bytearray(upd_plain)
        upd_plain_ncz[romfs_start:romfs_start + len(bktr_plain)] = bktr_plain
        upd_ncz = build_ncz(upd_nca, bytes(upd_plain_ncz), upd_ranges)
        cls.bktr_update_nsz = d / 'update-bktr.nsz'
        cls.bktr_update_nsz.write_bytes(build_pfs0(
            [(hashlib.sha256(upd_nca).hexdigest()[:32] + '.ncz', upd_ncz)]))
        # A plain full-RomFS update (no BKTR): its RomFS wins whole.
        plain_upd_sections = program_sections(cls.merged_files, cls.update_modules)
        plain_upd_nca, _, _ = build_nca(TITLE_ID, 0, plain_upd_sections)
        cls.plain_update_nsp = d / 'update-plain.nsp'
        cls.plain_update_nsp.write_bytes(build_pfs0([nca_entry(plain_upd_nca)]))
        # DLC index 3 (data NCA, RomFS only) and a merged dump with all.
        cls.dlc_files = {'dlc/extra.bin': b'contenido descargable' * 300,
                         'dlc/readme.txt': b'dlc tres\n'}
        dlc_sections = program_sections(cls.dlc_files, {'main': b'x'})[1:]
        dlc_nca, _, _ = build_nca(TITLE_ID + 0x1000 + 3, 4, dlc_sections)
        cls.dlc_nsp = d / 'dlc.nsp'
        cls.dlc_nsp.write_bytes(build_pfs0([nca_entry(dlc_nca)]))
        cls.merged_nsp = d / 'merged.nsp'
        cls.merged_nsp.write_bytes(build_pfs0(
            [nca_entry(cls.program_nca), nca_entry(upd_nca), nca_entry(dlc_nca)]))
        # A BKTR update with a damaged indirect table.
        damaged = bytearray(upd_nca)
        indirect_off = struct.unpack_from('<Q', patch_info, 0)[0]
        damaged[romfs_start + indirect_off + 0x4010] ^= 0xFF   # first indirect entry
        cls.bad_bktr_nsp = d / 'update-bktr-damaged.nsp'
        cls.bad_bktr_nsp.write_bytes(build_pfs0([nca_entry(bytes(damaged))]))
        # Corrupted variants.
        bad, _, _ = build_nca(TITLE_ID, 0, sections, corrupt='ivfc')
        cls.bad_ivfc = d / 'bad-ivfc.nsp'
        cls.bad_ivfc.write_bytes(build_pfs0([nca_entry(bad)]))
        bad, _, _ = build_nca(TITLE_ID, 0, sections, corrupt='fs_header')
        cls.bad_fsheader = d / 'bad-fsheader.nsp'
        cls.bad_fsheader.write_bytes(build_pfs0([nca_entry(bad)]))
        # Real-layout ExeFS at real scale: multi-MB modules, hash table
        # spanning many read chunks. This is the Wonder/Silksong shape the
        # invented synthetic layout never exercised.
        cls.big_modules = {'main': b'M' * (6 << 20), 'sdk': b'S' * (3 << 20),
                           'rtld': b'R' * 1000}
        big_sections = program_sections(ROMFS_FILES, cls.big_modules)
        big_nca, _, _ = build_nca(TITLE_ID, 0, big_sections)
        cls.big_exefs_nsp = d / 'big-exefs.nsp'
        cls.big_exefs_nsp.write_bytes(build_pfs0([nca_entry(big_nca)]))
        # Same, with one byte of the ExeFS hash table flipped in the
        # ciphertext (section 0 starts at 0xC00, hash table at its start):
        # a truly damaged dump must still be refused by name.
        damaged = bytearray(big_nca)
        damaged[0xC00 + 0x10] ^= 0xFF
        cls.bad_exefs_hash = d / 'bad-exefs-hash.nsp'
        cls.bad_exefs_hash.write_bytes(build_pfs0([nca_entry(bytes(damaged))]))
        # Real-layout IVFC at 6 and 7 levels (num_levels counts the master
        # hash; 7 is what a real RomFS like Wonder's reports), base and
        # BKTR update, plus a damaged first hash level at each count: the
        # master hash must still refuse it by name.
        cls.ivfc_files = {'data/small.txt': b'hola ivfc\n',
                          'data/blob.bin': bytes(range(256)) * 300}
        cls.ivfc_merged = dict(cls.ivfc_files)
        cls.ivfc_merged['data/small.txt'] = b'hola ivfc actualizado\n'
        cls.ivfc_merged['update/added.txt'] = b'nuevo\n' * 40
        cls.ivfc_base_nsp, cls.ivfc_bktr_nsp, cls.ivfc_bad_nsp = {}, {}, {}
        for levels in (6, 7):
            ivfc_sections = program_sections(cls.ivfc_files, {'main': b'm' * 100},
                                             ivfc_levels=levels)
            ivfc_nca, _, _ = build_nca(TITLE_ID, 0, ivfc_sections)
            cls.ivfc_base_nsp[levels] = d / f'ivfc{levels}-base.nsp'
            cls.ivfc_base_nsp[levels].write_bytes(build_pfs0([nca_entry(ivfc_nca)]))
            bad_nca, _, _ = build_nca(TITLE_ID, 0, ivfc_sections, corrupt='ivfc')
            cls.ivfc_bad_nsp[levels] = d / f'ivfc{levels}-bad-hash.nsp'
            cls.ivfc_bad_nsp[levels].write_bytes(build_pfs0([nca_entry(bad_nca)]))
            upd_exefs, upd_exefs_hd2 = wrap_sha256(build_pfs0([('main', b'u' * 100)]))
            ivfc_romfs_start = align(0xC00 + len(upd_exefs), 0x200)
            bktr_sec2, _plain2, bktr_hd2, patch_info2, _stats2 = build_bktr_section(
                ivfc_sections[1][1], cls.ivfc_merged, ivfc_romfs_start,
                ivfc_levels=levels)
            upd_sections2 = [(1, upd_exefs, 2, upd_exefs_hd2, 3),
                             (0, bktr_sec2, 3, bktr_hd2, 4,
                              {'patch_info': patch_info2, 'start': ivfc_romfs_start})]
            upd_nca2, _, _ = build_nca(TITLE_ID, 0, upd_sections2)
            cls.ivfc_bktr_nsp[levels] = d / f'ivfc{levels}-update-bktr.nsp'
            cls.ivfc_bktr_nsp[levels].write_bytes(build_pfs0([nca_entry(upd_nca2)]))
        # num_levels past the 6 level headers the struct holds: refused.
        over_sections = program_sections(cls.ivfc_files, {'main': b'm' * 100},
                                         ivfc_levels=7)
        over_hd = bytearray(over_sections[1][3])
        struct.pack_into('<I', over_hd, 0xC, 8)
        over_sections[1] = (0, over_sections[1][1], 3, bytes(over_hd), 3)
        over_nca, _, _ = build_nca(TITLE_ID, 0, over_sections)
        cls.ivfc8_nsp = d / 'ivfc8-base.nsp'
        cls.ivfc8_nsp.write_bytes(build_pfs0([nca_entry(over_nca)]))
        # Merged XCI: base + BKTR update in one secure partition.
        cls.merged_xci = d / 'merged.xci'
        cls.merged_xci.write_bytes(build_xci(
            [nca_entry(cls.program_nca), nca_entry(upd_nca)]))
        # ---- The Wonder shape, exactly: a merged XCI whose update
        # program/control NCAs carry the BASE title ID (only the patch
        # CNMT is titled base|0x800, version 327680 = v1.2.1's), base on
        # GameCard distribution, update on Download, both metas and both
        # controls beside them. The old reader selected by title ...800,
        # matched nothing, and served the base RomFS under update
        # modules (19012 files mounted vs 19034 merged, crash at
        # main+0x9386b0, 0 frames). Entry order puts the update first.
        base_card_nca, _, _ = build_nca(TITLE_ID, 0, sections, distribution=1)
        upd_control_sections = program_sections(
            {'control.nacp': b'nacp-update' * 100}, {'main': b'x'})
        upd_control_nca, _, _ = build_nca(TITLE_ID, 2,
                                          upd_control_sections[1:])
        app_cnmt = build_cnmt(TITLE_ID, 0, 0x80,
                              [(base_card_nca, 1), (control_nca, 3)])
        patch_cnmt = build_cnmt(TITLE_ID | 0x800, 327680, 0x81,
                                [(upd_nca, 1), (upd_control_nca, 3)])
        manual_nca, _, _ = build_nca(TITLE_ID, 3, control_sections[1:],
                                     distribution=1)
        cls.wonder_xci = d / 'wonder-merged.xci'
        cls.wonder_xci.write_bytes(build_xci([
            nca_entry(upd_nca), nca_entry(meta_nca(TITLE_ID | 0x800, patch_cnmt)),
            nca_entry(upd_control_nca), nca_entry(base_card_nca),
            nca_entry(meta_nca(TITLE_ID, app_cnmt, distribution=1)),
            nca_entry(control_nca), nca_entry(manual_nca)]))
        # Two patch versions in one card, the older update LAST: only
        # the CNMT version (not catalogue order) can pick the newest.
        cls.merged_files_v2 = dict(cls.merged_files)
        cls.merged_files_v2['data/small.txt'] = b'hola actualizacion v2\n'
        cls.merged_files_v2['update/added2.txt'] = b'solo en v2\n' * 40
        bktr_sec_v2, _p, bktr_hd_v2, patch_info_v2, _s = build_bktr_section(
            base_section, cls.merged_files_v2, romfs_start)
        upd_v2_sections = [(1, upd_exefs_section, 2, upd_exefs_hd, 3),
                           (0, bktr_sec_v2, 3, bktr_hd_v2, 4,
                            {'patch_info': patch_info_v2, 'start': romfs_start})]
        upd_v2_nca, _, _ = build_nca(TITLE_ID, 0, upd_v2_sections)
        cls.two_patches_xci = d / 'two-patches.xci'
        cls.two_patches_xci.write_bytes(build_xci([
            nca_entry(base_card_nca),
            nca_entry(meta_nca(TITLE_ID, app_cnmt, distribution=1)),
            nca_entry(upd_v2_nca),
            nca_entry(meta_nca(TITLE_ID | 0x800, build_cnmt(
                TITLE_ID | 0x800, 200, 0x81, [(upd_v2_nca, 1)]))),
            nca_entry(upd_nca),
            nca_entry(meta_nca(TITLE_ID | 0x800, build_cnmt(
                TITLE_ID | 0x800, 100, 0x81, [(upd_nca, 1)])))]))
        # A patch CNMT listing a program NCA that is not in the dump:
        # serving base-only is the Wonder crash, so the mount refuses.
        ghost_cnmt = build_cnmt(TITLE_ID | 0x800, 400, 0x81,
                                [(upd_v2_nca, 1)])
        cls.missing_patch_xci = d / 'missing-patch.xci'
        cls.missing_patch_xci.write_bytes(build_xci([
            nca_entry(base_card_nca),
            nca_entry(meta_nca(TITLE_ID, app_cnmt, distribution=1)),
            nca_entry(meta_nca(TITLE_ID | 0x800, ghost_cnmt))]))
        # A plain full-RomFS update merged into a card, no metas at all:
        # GameCard base + Download plain program of the same title.
        cls.plain_merged_xci = d / 'plain-merged.xci'
        cls.plain_merged_xci.write_bytes(build_xci(
            [nca_entry(plain_upd_nca), nca_entry(base_card_nca)]))
        # A BKTR patch program for ANOTHER title beside the base.
        other_sections = program_sections(ROMFS_FILES, MODULES, enc_romfs=4)
        other_upd_nca, _, _ = build_nca(0x0100ABCD99990000, 0, other_sections)
        cls.other_update_nsp = d / 'other-title-update.nsp'
        cls.other_update_nsp.write_bytes(build_pfs0([nca_entry(other_upd_nca)]))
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
        r = self.run_harness('info', str(self.keys), str(self.base_nsp), str(self.bktr_update_nsp))
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        out = r.stdout.decode()
        self.assertIn(f'title {TITLE_ID:016X}', out)
        self.assertIn('+ update', out)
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

    def test_real_layout_large_exefs(self):
        # Regression (Wonder/Silksong on the Nova 10): a real ExeFS
        # section -- hash table region, then the PFS0 region -- must open
        # and serve its modules, at multi-MB scale.
        r = self.run_harness('exefs-list', str(self.keys), str(self.big_exefs_nsp))
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        self.assertEqual({l.rsplit(' ', 1)[0]: int(l.rsplit(' ', 1)[1])
                          for l in r.stdout.decode().splitlines()},
                         {n: len(b) for n, b in self.big_modules.items()})
        for name, want in self.big_modules.items():
            r = self.run_harness('exefs-cat', str(self.keys), str(self.big_exefs_nsp), name)
            self.assertEqual(r.returncode, 0, r.stderr.decode())
            self.assertEqual(hashlib.sha256(r.stdout).hexdigest(),
                             hashlib.sha256(want).hexdigest(), name)
        r = self.run_harness('cat', str(self.keys), str(self.big_exefs_nsp),
                             '/data/small.txt')
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        self.assertEqual(r.stdout, ROMFS_FILES['data/small.txt'])

    def test_damaged_exefs_hash_table_is_refused(self):
        r = self.run_harness('info', str(self.keys), str(self.bad_exefs_hash))
        self.assertNotEqual(r.returncode, 0)
        self.assertIn('ExeFS', r.stderr.decode())
        self.assertIn('master hash', r.stderr.decode())

    def test_ivfc_builder_pins_real_header_layout(self):
        # Pin the offsets hactool/LibHac use, so builder and reader cannot
        # drift into a shared invention again: num_levels counts the
        # master hash, level headers at +0x10, salt/reserved at +0xA0,
        # master hash at +0xC0 over the first level's first block.
        romfs = build_romfs(self.ivfc_files)
        for levels in (6, 7):
            section, hash_data = wrap_ivfc(romfs, levels)
            self.assertEqual(struct.unpack_from('<4sIII', hash_data, 0),
                             (b'IVFC', 0x20000, 0x20, levels))
            rows = [struct.unpack_from('<QQII', hash_data, 0x10 + i * 0x18)
                    for i in range(levels - 1)]
            self.assertEqual(rows[-1][1], len(romfs))          # data level last
            self.assertEqual(section[rows[-1][0]:rows[-1][0] + len(romfs)], romfs)
            self.assertEqual(hash_data[0xA0:0xC0], b'\0' * 0x20)
            self.assertEqual(hash_data[0xC0:0xE0],
                             hashlib.sha256(section[:0x4000]).digest())

    def test_ivfc_6_and_7_levels_base_and_bktr(self):
        # Regression (Wonder on the Nova 10): a real RomFS reports IVFC
        # with 7 levels and was refused by the guard. Base and BKTR
        # update must open and serve at 6 and 7, a damaged first hash
        # level must still be refused by the master hash, and 8 levels
        # (past the struct's 6 headers) must be refused by name.
        for levels in (6, 7):
            r = self.run_harness('list', str(self.keys),
                                 str(self.ivfc_base_nsp[levels]))
            self.assertEqual(r.returncode, 0, r.stderr.decode())
            for path, want in self.ivfc_files.items():
                r = self.run_harness('cat', str(self.keys),
                                     str(self.ivfc_base_nsp[levels]), '/' + path)
                self.assertEqual(r.returncode, 0, r.stderr.decode())
                self.assertEqual(r.stdout, want, (levels, path))
            dumps = f'{self.ivfc_base_nsp[levels]}:{self.ivfc_bktr_nsp[levels]}'
            r = self.run_harness('list', str(self.keys), dumps)
            self.assertEqual(r.returncode, 0, r.stderr.decode())
            for path, want in self.ivfc_merged.items():
                r = self.run_harness('cat', str(self.keys), dumps, '/' + path)
                self.assertEqual(r.returncode, 0, r.stderr.decode())
                self.assertEqual(r.stdout, want, (levels, path))
            r = self.run_harness('info', str(self.keys),
                                 str(self.ivfc_bad_nsp[levels]))
            self.assertNotEqual(r.returncode, 0, levels)
            self.assertIn('master hash', r.stderr.decode(), levels)
        r = self.run_harness('info', str(self.keys), str(self.ivfc8_nsp))
        self.assertNotEqual(r.returncode, 0)
        self.assertIn('IVFC with 8 levels', r.stderr.decode())

    def test_merged_xci_base_plus_update(self):
        # One merged card image carrying base + BKTR update: the merged
        # RomFS serves, ExeFS is the update's.
        self.assert_merged(str(self.merged_xci))


    def test_wonder_merged_xci_update_carries_base_title(self):
        # Regression (Wonder v1.2.1 merged XCI on the Nova 10): the
        # update program header carries the base title ID; selection by
        # title ...800 mounted the base RomFS (19012 files) and the
        # update modules crashed before frame 1. CNMT selection must
        # serve the merged RomFS: updated file wins, update-only file
        # exists, deleted base file is gone, count is the merged count.
        self.assert_merged(str(self.wonder_xci))
        r = self.run_harness('info', str(self.keys), str(self.wonder_xci))
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        out, err = r.stdout.decode(), r.stderr.decode()
        self.assertIn('+ update', out)
        self.assertIn('BKTR overlay', out)
        self.assertIn(f'RomFS {len(self.merged_files)} files', out)
        self.assertIn('selection: base by CNMT, update by CNMT patch v327680', out)
        self.assertIn('2 control, 2 meta', out)
        # Permanent catalogue diagnostics: every NCA with its role, the
        # BKTR section and the distributions visible without guessing.
        self.assertIn('content meta %016X type Patch' % (TITLE_ID | 0x800), err)
        self.assertIn('version 327680', err)
        self.assertIn('role=base', err)
        self.assertIn('role=update', err)
        self.assertIn('distribution=GameCard', err)
        self.assertIn('enc4(BKTR)', err)
        self.assertIn('content=manual(3)', err)

    def test_cnmt_newest_patch_wins_over_catalogue_order(self):
        # Older patch last in the card: version, not order, decides.
        r = self.run_harness('cat', str(self.keys), str(self.two_patches_xci),
                             '/data/small.txt')
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        self.assertEqual(r.stdout, self.merged_files_v2['data/small.txt'])
        r = self.run_harness('cat', str(self.keys), str(self.two_patches_xci),
                             '/update/added2.txt')
        self.assertEqual(r.stdout, self.merged_files_v2['update/added2.txt'])
        r = self.run_harness('info', str(self.keys), str(self.two_patches_xci))
        self.assertIn('update by CNMT patch v200', r.stdout.decode())
        self.assertIn('patch program not selected (older or duplicate update)',
                      r.stderr.decode())

    def test_patch_cnmt_listing_missing_program_is_refused(self):
        r = self.run_harness('info', str(self.keys),
                             str(self.missing_patch_xci))
        self.assertNotEqual(r.returncode, 0)
        self.assertIn('lists a program NCA that is not in the dump',
                      r.stderr.decode())

    def test_plain_update_merged_card_without_meta(self):
        # No CNMT: GameCard base + Download plain program, same title.
        self.assert_merged(str(self.plain_merged_xci))
        r = self.run_harness('info', str(self.keys), str(self.plain_merged_xci))
        self.assertIn('plain program beside the base', r.stdout.decode())

    def test_update_for_another_title_is_ignored_with_reason(self):
        dumps = f'{self.base_nsp}:{self.other_update_nsp}'
        r = self.run_harness('info', str(self.keys), str(self.base_nsp),
                             str(self.other_update_nsp))
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        self.assertNotIn('+ update', r.stdout.decode())
        self.assertIn('patch program for another title, ignored',
                      r.stderr.decode())
        r = self.run_harness('cat', str(self.keys), dumps, '/data/small.txt')
        self.assertEqual(r.stdout, ROMFS_FILES['data/small.txt'])

    def test_rom_failure_is_logged_with_path_and_reason(self):
        # A missing rom file must leave its path in the log (the Wonder
        # crash left no fs failure at all), bounded against probe floods.
        r = self.run_harness('cat', str(self.keys), str(self.wonder_xci),
                             '/update/no-existe.bin')
        self.assertNotEqual(r.returncode, 0)
        err = r.stderr.decode()
        self.assertIn('rom stat failed: /update/no-existe.bin', err)  # harness stats before opening
        self.assertIn('rom failure #1', err)
        r = self.run_harness('fail-probe', str(self.keys),
                             str(self.wonder_xci), '40')
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        err = r.stderr.decode()
        self.assertIn('rom failure #1', err)
        self.assertIn('rom failure summary: 16 failures so far', err)
        self.assertIn('rom failure summary at close: 40 failures', err)
        # Bounded: 8 full lines + summaries, never 40 lines.
        self.assertLess(err.count('rom stat failed'), 12)

    # ---- Fase 6: update/DLC overlay -------------------------------------

    def assert_merged(self, dumps):
        """rom is the merged RomFS (update wins), ExeFS the update's."""
        r = self.run_harness('list', str(self.keys), dumps)
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        listed = {}
        for line in r.stdout.decode().splitlines():
            kind, rest = line.split(' ', 1)
            if kind == 'f':
                path, size = rest.rsplit(' ', 1)
                listed[path.lstrip('/')] = int(size)
        self.assertEqual(listed, {p: len(b) for p, b in self.merged_files.items()})
        for path, want in self.merged_files.items():
            r = self.run_harness('cat', str(self.keys), dumps, '/' + path)
            self.assertEqual(r.returncode, 0, r.stderr.decode())
            self.assertEqual(hashlib.sha256(r.stdout).hexdigest(),
                             hashlib.sha256(want).hexdigest(), path)
        # The deleted base file is gone; the changed one is the update's.
        r = self.run_harness('cat', str(self.keys), dumps, '/sound/bank.bnk')
        self.assertNotEqual(r.returncode, 0)
        # Unaligned ranges across patch/original boundaries and cache blocks.
        for off, length in [(0, 17), (65535, 70000), ((256 << 10) - 3, 6),
                            ((1 << 20) + 13, 123457), (len(BIG) - 10, 100)]:
            r = self.run_harness('range', str(self.keys), dumps, '/data/big.bin',
                                 str(off), str(length))
            self.assertEqual(r.returncode, 0, r.stderr.decode())
            self.assertEqual(r.stdout, BIG[off:off + length], f'range {off}+{length}')
        # ExeFS modules are the update's.
        for name, want in self.update_modules.items():
            r = self.run_harness('exefs-cat', str(self.keys), dumps, name)
            self.assertEqual(r.returncode, 0, r.stderr.decode())
            self.assertEqual(r.stdout, want, name)

    def test_bktr_update_overlay_separate_dumps(self):
        self.assert_merged(f'{self.base_nsp}:{self.bktr_update_nsp}')
        r = self.run_harness('info', str(self.keys), str(self.base_nsp),
                             str(self.bktr_update_nsp))
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        self.assertIn('BKTR overlay', r.stdout.decode())

    def test_bktr_update_overlay_merged_dump_and_dlc(self):
        self.assert_merged(str(self.merged_nsp))
        r = self.run_harness('prov-aoc-indices', str(self.keys), str(self.merged_nsp))
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        self.assertEqual(r.stdout.decode().split(), ['3'])
        r = self.run_harness('prov-aoc-list', str(self.keys), str(self.merged_nsp), '3')
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        listed = {line.split(' ', 1)[1].rsplit(' ', 1)[0].lstrip('/')
                  for line in r.stdout.decode().splitlines() if line.startswith('f ')}
        self.assertEqual(listed, set(self.dlc_files))
        for path, want in self.dlc_files.items():
            r = self.run_harness('prov-aoc-cat', str(self.keys), str(self.merged_nsp),
                                 '3', '/' + path)
            self.assertEqual(r.returncode, 0, r.stderr.decode())
            self.assertEqual(r.stdout, want, path)
        # An index that is not mounted answers not found, not empty.
        r = self.run_harness('prov-aoc-cat', str(self.keys), str(self.merged_nsp),
                             '4', '/dlc/readme.txt')
        self.assertNotEqual(r.returncode, 0)

    def test_dlc_separate_dump_beside_base(self):
        dumps = f'{self.base_nsp}:{self.dlc_nsp}'
        r = self.run_harness('prov-aoc-indices', str(self.keys), dumps)
        self.assertEqual(r.stdout.decode().split(), ['3'])
        r = self.run_harness('prov-aoc-cat', str(self.keys), dumps, '3', '/dlc/readme.txt')
        self.assertEqual(r.stdout, self.dlc_files['dlc/readme.txt'])
        # rom is still the base's, untouched by the DLC layer.
        r = self.run_harness('cat', str(self.keys), dumps, '/data/small.txt')
        self.assertEqual(r.stdout, ROMFS_FILES['data/small.txt'])

    def test_plain_update_romfs_wins(self):
        self.assert_merged(f'{self.base_nsp}:{self.plain_update_nsp}')

    def test_bktr_update_as_nsz(self):
        self.assert_merged(f'{self.base_nsp}:{self.bktr_update_nsz}')

    def test_provider_layered_dump_list(self):
        dumps = f'{self.base_nsp}:{self.bktr_update_nsp}:{self.dlc_nsp}'
        r = self.run_harness('prov-info', str(self.keys), dumps, '0')
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        self.assertIn('state 1', r.stdout.decode())
        r = self.run_harness('prov-cat', str(self.keys), dumps, '/update/added.txt')
        self.assertEqual(r.stdout, self.merged_files['update/added.txt'])
        r = self.run_harness('prov-cat', str(self.keys), dumps, '/data/small.txt')
        self.assertEqual(r.stdout, self.merged_files['data/small.txt'])

    def test_damaged_bktr_table_is_refused_with_reason(self):
        r = self.run_harness('info', str(self.keys), str(self.base_nsp),
                             str(self.bad_bktr_nsp))
        self.assertNotEqual(r.returncode, 0)
        err = r.stderr.decode()
        self.assertTrue(any(w in err for w in ('indirect', 'BKTR', 'master hash')), err)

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
