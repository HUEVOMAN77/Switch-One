"""Paquete comprimido propio KVPK v1: nxnative/dm/mount/dm_kvpk.c and its
dm_rom_provider integration, against a synthetic romfs.kvpk built here in
Python (an independent implementation of the format in dm_kvpk.h; no real
games anywhere). Bytes the C reader returns are compared against the
plaintext the builder started from: empty and multi-block files, partial
reads crossing blocks, listings, plus the honest refusals (damaged block
rejected with its reason, damaged index rejected at open, the provider
fallback/failed decision the JNI pre-check reports)."""
import ctypes
import hashlib
import os
import random
import struct
import subprocess
import tempfile
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
import sys
sys.path.insert(0, str(REPO / 'tests'))
import host_cc  # noqa: E402

BLOCK = 262144


def _zstd_compress(data):
    try:
        from compression import zstd
        return zstd.compress(data)
    except ImportError:
        pass
    try:
        from backports import zstd
        return zstd.compress(data)
    except ImportError:
        pass
    for name in ('libzstd.so.1', 'libzstd.so', 'libzstd.dylib'):
        try:
            lib = ctypes.CDLL(name)
            break
        except OSError:
            continue
    else:
        return None
    lib.ZSTD_compressBound.restype = ctypes.c_size_t
    lib.ZSTD_compress.restype = ctypes.c_size_t
    bound = lib.ZSTD_compressBound(len(data))
    out = ctypes.create_string_buffer(bound)
    n = lib.ZSTD_compress(out, bound, data, len(data), 3)
    if lib.ZSTD_isError(n):
        return None
    return out.raw[:n]


ZSTD_OK = _zstd_compress(b'x' * 1000) is not None


def build_kvpk(files, dirs=()):
    """{posix path: bytes} + explicit dir paths -> KVPK v1 bytes.

    Stream = files concatenated in path order; a block is stored as one
    zstd frame when that is smaller, raw otherwise. Layout: header,
    blocks, index."""
    paths = sorted(files)
    stream = b''.join(files[p] for p in paths)
    blocks = []
    body = bytearray()
    for off in range(0, len(stream), BLOCK):
        raw = stream[off:off + BLOCK]
        comp = _zstd_compress(raw) if ZSTD_OK else None
        if comp is not None and len(comp) < len(raw):
            blocks.append((128 + len(body), len(comp), len(raw), 1,
                           hashlib.sha256(raw).digest()))
            body += comp
        else:
            blocks.append((128 + len(body), len(raw), len(raw), 0,
                           hashlib.sha256(raw).digest()))
            body += raw
    entries = []
    pos = 0
    for p in paths:
        entries.append((p, pos, len(files[p]), 0))
        pos += len(files[p])
    for d in dirs:
        entries.append((d, 0, 0, 1))
    entries.sort(key=lambda e: e[0])
    index = bytearray()
    for p, off, size, kind in entries:
        pb = p.encode()
        index += struct.pack('<H', len(pb)) + pb
        index += struct.pack('<QQB', off, size, kind)
    for comp_off, comp_len, raw_len, codec, sha in blocks:
        index += struct.pack('<QIIB', comp_off, comp_len, raw_len, codec) + sha
    header = bytearray(128)
    header[0:4] = b'KVPK'
    struct.pack_into('<IIII', header, 4, 1, BLOCK, len(entries), len(blocks))
    struct.pack_into('<QQQ', header, 20, len(stream), 128 + len(body), len(index))
    header[44:76] = hashlib.sha256(bytes(index)).digest()
    return bytes(header) + bytes(body) + bytes(index)


RNG = random.Random(20261213)
FILES = {
    'empty.bin': b'',
    'data/small.txt': b'hola kvpk\n',
    'data/big.bin': (b'0123456789abcdef' * 4096) * 9,          # compressible, multi-block
    'sound/random.bnk': bytes(RNG.getrandbits(8) for _ in range(BLOCK + 12345)),
    'implicit/deep/leaf.bin': b'leaf' * 100,                    # no dir entries at all
    'z_last.bin': b'z' * 999,
}
DIRS = ('data', 'sound')


@unittest.skipUnless(host_cc.posix(), 'needs a POSIX cc')
class KvpkReader(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        d = Path(cls.tmp.name)
        cls.harness = d / 't_kvpk'
        cmd = ['cc', '-O1', '-g', '-std=gnu11', '-Wall', '-Wextra',
               '-I', str(REPO / 'nxnative/dm/third_party/zstd'),
               str(REPO / 'nxnative/dm/mount/tests/t_kvpk.c'),
               str(REPO / 'nxnative/dm/mount/dm_kvpk.c'),
               str(REPO / 'nxnative/dm/mount/dm_rom_provider.c'),
               str(REPO / 'nxnative/dm/mount/dm_mount.c'),
               str(REPO / 'nxnative/dm/third_party/zstd/zstddeclib.c'),
               '-lpthread', '-o', str(cls.harness)]
        if host_cc.asan_ubsan('cc'):
            cmd[1:1] = ['-fsanitize=address,undefined', '-fno-sanitize-recover=all']
        r = subprocess.run(cmd, capture_output=True, text=True, timeout=600)
        if r.returncode:
            raise AssertionError(f'harness build failed:\n{r.stderr}')
        cls.pkg_bytes = build_kvpk(FILES, DIRS)
        cls.pkg = d / 'romfs.kvpk'
        cls.pkg.write_bytes(cls.pkg_bytes)

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def run_h(self, *args, env=None):
        e = dict(os.environ)
        e.pop('DM_ROMFS_KVPK', None)
        e.pop('DM_ROMFS_MOUNT', None)
        if env:
            e.update(env)
        return subprocess.run([str(self.harness), *args],
                              capture_output=True, timeout=120, env=e)

    def write_variant(self, name, data):
        p = Path(self.tmp.name) / name
        p.write_bytes(data)
        return p

    def test_info_and_stat(self):
        r = self.run_h('info', str(self.pkg))
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn(b'kvpk', r.stdout)
        for path, want in [('/', 'dir'), ('/data', 'dir'), ('/implicit', 'dir'),
                           ('/implicit/deep', 'dir'), ('/data/small.txt', 'file 10'),
                           ('data/../data/small.txt', 'file 10'),
                           ('/empty.bin', 'file 0'), ('/nope', 'ENOENT'),
                           ('/../etc', 'ENOENT'), ('/data/small.txt/x', 'ENOTDIR')]:
            r = self.run_h('stat', str(self.pkg), path)
            self.assertEqual(r.stdout.decode().strip(), want, path)

    def test_list(self):
        r = self.run_h('list', str(self.pkg))
        self.assertEqual(r.returncode, 0, r.stderr)
        lines = r.stdout.decode().splitlines()
        for want in ('d /data', 'd /implicit', 'd /implicit/deep', 'd /sound',
                     'f /empty.bin 0', 'f /z_last.bin 999',
                     f"f /data/big.bin {len(FILES['data/big.bin'])}",
                     'f /implicit/deep/leaf.bin 400'):
            self.assertIn(want, lines)

    def test_cat_byte_exact(self):
        for path, want in FILES.items():
            r = self.run_h('cat', str(self.pkg), '/' + path)
            self.assertEqual(r.returncode, 0, (path, r.stderr))
            self.assertEqual(hashlib.sha256(r.stdout).hexdigest(),
                             hashlib.sha256(want).hexdigest(), path)

    def test_range_crossing_blocks(self):
        want = FILES['data/big.bin']
        for off, length in [(0, 1), (BLOCK - 10, 20), (BLOCK - 1, 3),
                            (100000, 300000), (len(want) - 5, 100), (len(want), 10)]:
            r = self.run_h('range', str(self.pkg), '/data/big.bin', str(off), str(length))
            self.assertEqual(r.returncode, 0, r.stderr)
            self.assertEqual(r.stdout, want[off:off + length], (off, length))
        # A range spanning the seam between two files in the stream.
        r = self.run_h('range', str(self.pkg), '/sound/random.bnk',
                       str(BLOCK - 4), '100')
        self.assertEqual(r.stdout, FILES['sound/random.bnk'][BLOCK - 4:BLOCK + 96])

    def test_damaged_block_rejected_with_reason(self):
        data = bytearray(self.pkg_bytes)
        data[128 + 100] ^= 0xFF          # inside the first stored block
        bad = self.write_variant('bad-block.kvpk', bytes(data))
        r = self.run_h('info', str(bad))  # index is intact: it still opens
        self.assertEqual(r.returncode, 0, r.stderr)
        # The first file in stream order reads block 0.
        first = sorted(FILES)[1] if not FILES[sorted(FILES)[0]] else sorted(FILES)[0]
        r = self.run_h('cat', str(bad), '/' + first)
        self.assertNotEqual(r.returncode, 0)
        self.assertIn(b'damaged package', r.stderr)
        self.assertTrue(b'sha256 mismatch' in r.stderr or
                        b'does not decompress' in r.stderr, r.stderr)

    def test_damaged_index_rejected(self):
        data = bytearray(self.pkg_bytes)
        data[-10] ^= 0xFF                # inside the index (last bytes)
        bad = self.write_variant('bad-index.kvpk', bytes(data))
        r = self.run_h('info', str(bad))
        self.assertNotEqual(r.returncode, 0)
        self.assertIn(b'index sha256 mismatch', r.stderr)

    def test_bad_magic_and_truncated(self):
        bad = self.write_variant('bad-magic.kvpk', b'NOPE' + self.pkg_bytes[4:])
        r = self.run_h('info', str(bad))
        self.assertNotEqual(r.returncode, 0)
        self.assertIn(b'no KVPK magic', r.stderr)
        trunc = self.write_variant('trunc.kvpk', self.pkg_bytes[:200])
        r = self.run_h('info', str(trunc))
        self.assertNotEqual(r.returncode, 0)

    def test_provider_serves_kvpk(self):
        env = {'DM_ROMFS_KVPK': str(self.pkg)}
        r = self.run_h('prov-info', '1', env=env)
        self.assertIn(b'state 1', r.stdout)          # DM_ROM_MOUNTED
        r = self.run_h('prov-cat', '/data/small.txt', env=env)
        self.assertEqual(r.stdout, FILES['data/small.txt'])
        r = self.run_h('prov-list', '/', env=env)
        self.assertIn(b'f /empty.bin 0', r.stdout)
        r = self.run_h('prov-stat', '/data', env=env)
        self.assertEqual(r.stdout.decode().strip(), 'dir')
        r = self.run_h('prov-write', '/data/small.txt', '1', env=env)
        self.assertEqual(r.stdout.decode().strip(), 'EEXIST')
        r = self.run_h('prov-write', '/new.bin', '1', env=env)
        self.assertEqual(r.stdout.decode().strip(), 'EROFS')

    def test_provider_fallback_and_failed(self):
        data = bytearray(self.pkg_bytes)
        data[-10] ^= 0xFF
        bad = self.write_variant('bad-prov.kvpk', bytes(data))
        env = {'DM_ROMFS_KVPK': str(bad)}
        r = self.run_h('prov-info', '1', env=env)
        self.assertIn(b'state 2', r.stdout)          # DM_ROM_FALLBACK
        self.assertIn(b'index sha256 mismatch', r.stdout)
        r = self.run_h('prov-info', '0', env=env)
        self.assertIn(b'state 3', r.stdout)          # DM_ROM_FAILED

    def test_empty_package_and_tiny_cache(self):
        empty = self.write_variant('empty.kvpk', build_kvpk({}, ('onlydir',)))
        r = self.run_h('list', str(empty))
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn(b'd /onlydir', r.stdout)
        r = self.run_h('cat', str(self.pkg), '/data/big.bin',
                       env={'DM_KVPK_CACHE_BLOCKS': '1'})
        self.assertEqual(r.stdout, FILES['data/big.bin'])

    def test_provider_classic_without_env(self):
        r = self.run_h('prov-info', '1')
        self.assertIn(b'state 0', r.stdout)          # DM_ROM_CLASSIC


if __name__ == '__main__':
    unittest.main()
