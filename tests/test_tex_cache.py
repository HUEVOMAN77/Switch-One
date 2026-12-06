"""Tests for the BC transcode cache (Fase 4).

The cache lives inside nvn_bc_transcode(): the first upload of a texture
encodes and stores the destination blocks under $DM_ROOT/tex_transcode_cache/
(or the directory set with nvn_tex_cache_set_dir()); later uploads of the
same content load them from disk. The tests below pin the contract: a hit
is byte-identical to a fresh encode, a corrupt or version-mismatched file
is a miss (and is rewritten), the cache is off without a directory, the
oldest entries are evicted past the cap, the key ignores the pitch, and a
second upload hits from disk (the module holds no payload in RAM).

The tests share one cache directory (each test uses distinct content, so
they do not interfere) and read stats deltas, so they do not depend on
execution order. The eviction test uses its own directory.
"""
import ctypes as C
import os
from pathlib import Path
import shutil
import struct
import sys
import tempfile
import time
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import test_bc_transcode as T  # noqa: E402


@unittest.skipUnless(shutil.which('cc') and shutil.which('g++'), 'a host C and C++ compiler are required')
class TexCache(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        T.BCTranscode.setUpClass()
        cls.t = T.BCTranscode('test_roundtrip_bc7_solid')
        cls.lib = cls.t.lib
        lib = cls.lib
        lib.nvn_tex_cache_set_dir.argtypes = [C.c_char_p]
        lib.nvn_tex_cache_set_dir.restype = None
        lib.nvn_tex_cache_set_max_bytes.argtypes = [C.c_size_t]
        lib.nvn_tex_cache_set_max_bytes.restype = None
        lib.nvn_tex_cache_stats.argtypes = [C.POINTER(C.c_ulong), C.POINTER(C.c_ulong),
                                            C.POINTER(C.c_ulong)]
        lib.nvn_tex_cache_stats.restype = None
        cls._old_nopcache = os.environ.pop('DM_VK_NOPCACHE', None)
        cls.cachedir = tempfile.TemporaryDirectory()
        lib.nvn_tex_cache_set_dir(cls.cachedir.name.encode())
        lib.nvn_tex_cache_set_max_bytes(0)   # the default cap

    @classmethod
    def tearDownClass(cls):
        cls.lib.nvn_tex_cache_set_dir(None)
        cls.cachedir.cleanup()
        if cls._old_nopcache is None:
            os.environ.pop('DM_VK_NOPCACHE', None)
        else:
            os.environ['DM_VK_NOPCACHE'] = cls._old_nopcache
        T.BCTranscode.tearDownClass()

    def stats(self):
        """(hits, misses, stores) so far."""
        h, m, s = C.c_ulong(), C.c_ulong(), C.c_ulong()
        self.lib.nvn_tex_cache_stats(C.byref(h), C.byref(m), C.byref(s))
        return h.value, m.value, s.value

    def files(self, directory=None):
        """Sorted entry filenames in the cache directory."""
        d = Path(directory or self.cachedir.name)
        return sorted(p.name for p in d.iterdir() if p.name.endswith('.bin'))

    def transcode(self, fmt, w, h, bc, dst_fmt):
        rc, out = self.t.transcode(fmt, w, h, 1, bc, dst_fmt)
        self.assertEqual(rc, 0, 'transcode failed')
        return out

    def transcode_pitched(self, fmt, w, h, blocks, src_extra, dst_extra, dst_fmt):
        """Transcode with padded pitches (same blocks, different row strides)."""
        cols, rows = (w + 3) // 4, (h + 3) // 4
        bpb = self.lib.nvn_bc_block_size(fmt)
        dbpb = self.lib.map_dst_bpb(dst_fmt)
        src_row, dst_row = cols * bpb + src_extra, cols * dbpb + dst_extra
        src_slice, dst_slice = rows * src_row + src_extra, rows * dst_row + dst_extra
        src = bytearray(src_slice)
        for y in range(rows):
            for x in range(cols):
                blk = blocks[y * cols + x]
                off = y * src_row + x * bpb
                src[off:off + bpb] = blk
        out_size = dst_slice
        out = C.create_string_buffer(out_size)
        rc = self.lib.nvn_bc_transcode(fmt, w, h, 1, bytes(src), len(src), src_row, src_slice,
                                       out, out_size, dst_row, dst_slice, dst_fmt)
        self.assertEqual(rc, 0, 'pitched transcode failed')
        # The tight destination, for comparison with the unpadded call.
        tight = bytearray(rows * cols * dbpb)
        for y in range(rows):
            for x in range(cols):
                off = y * dst_row + x * dbpb
                tight[y * cols * dbpb + x * dbpb:(y * cols + x + 1) * dbpb] = out.raw[off:off + dbpb]
        return bytes(tight)

    def bc7_solid(self, r, g, b):
        return self.t.bc7_block(bytes([r, g, b, 255]) * 16)

    def test_cache_hit_is_byte_identical(self):
        # First upload: a miss that stores; second upload: a hit with the same bytes.
        bc = self.bc7_solid(200, 30, 40)
        before = self.stats()
        first = self.transcode(T.BC7, 4, 4, bc, T.DST_ASTC_RGBA)
        mid = self.stats()
        second = self.transcode(T.BC7, 4, 4, bc, T.DST_ASTC_RGBA)
        after = self.stats()
        self.assertEqual(first, second, 'hit differs from the fresh encode')
        self.assertEqual((mid[0] - before[0], mid[1] - before[1], mid[2] - before[2]), (0, 1, 1),
                         f'first call stats delta {tuple(a - b for a, b in zip(mid, before))}')
        self.assertEqual((after[0] - mid[0], after[1] - mid[1], after[2] - mid[2]), (1, 0, 0),
                         f'second call stats delta {tuple(a - b for a, b in zip(after, mid))}')

    def test_cache_corrupt_payload_is_a_miss_and_is_rewritten(self):
        # Flip a payload byte: the digest no longer matches, so the next
        # upload misses, returns the right bytes, and rewrites the entry
        # (the call after that hits again).
        bc = self.bc7_solid(10, 200, 90)
        before = set(self.files())
        first = self.transcode(T.BC7, 4, 4, bc, T.DST_ASTC_RGBA)
        new = set(self.files()) - before
        self.assertEqual(len(new), 1, f'expected one new entry, got {new}')
        path = Path(self.cachedir.name) / new.pop()
        raw = bytearray(path.read_bytes())
        raw[104 + 5] ^= 0xff   # inside the payload (header is 104 bytes)
        path.write_bytes(bytes(raw))
        mid = self.stats()
        second = self.transcode(T.BC7, 4, 4, bc, T.DST_ASTC_RGBA)
        after = self.stats()
        self.assertEqual(first, second, 'corrupt entry: re-encode differs')
        self.assertEqual((after[1] - mid[1], after[2] - mid[2]), (1, 1),
                         f'corrupt entry stats delta {tuple(a - b for a, b in zip(after, mid))}')
        third = self.transcode(T.BC7, 4, 4, bc, T.DST_ASTC_RGBA)
        self.assertEqual(first, third, 'rewritten entry: hit differs')

    def test_cache_wrong_version_is_a_miss_and_is_rewritten(self):
        # A header with a bogus encoder version is stale: miss, right bytes,
        # and the rewritten header carries the real version again.
        bc = self.bc7_solid(90, 10, 200)
        before = set(self.files())
        first = self.transcode(T.BC7, 4, 4, bc, T.DST_ASTC_RGBA)
        new = set(self.files()) - before
        self.assertEqual(len(new), 1, f'expected one new entry, got {new}')
        path = Path(self.cachedir.name) / new.pop()
        raw = bytearray(path.read_bytes())
        raw[12:16] = struct.pack('<I', 99)   # enc_ver, at header offset 12
        path.write_bytes(bytes(raw))
        second = self.transcode(T.BC7, 4, 4, bc, T.DST_ASTC_RGBA)
        self.assertEqual(first, second, 'wrong version: re-encode differs')
        self.assertEqual(struct.unpack('<I', path.read_bytes()[12:16])[0], 1,
                         'rewritten header does not carry enc_ver 1')

    def test_cache_off_without_a_directory(self):
        # No directory: nothing is created anywhere, and the bytes are still
        # the fresh encode (the cache never changes the result).
        bc = self.bc7_solid(200, 200, 10)
        before_files = self.files()
        before = self.stats()
        self.lib.nvn_tex_cache_set_dir(None)
        try:
            plain = self.transcode(T.BC7, 4, 4, bc, T.DST_ASTC_RGBA)
        finally:
            self.lib.nvn_tex_cache_set_dir(self.cachedir.name.encode())
        self.assertEqual(self.files(), before_files, 'files appeared with the cache off')
        self.assertEqual(self.stats(), before, 'stats moved with the cache off')
        cached = self.transcode(T.BC7, 4, 4, bc, T.DST_ASTC_RGBA)
        self.assertEqual(plain, cached, 'uncached bytes differ from cached bytes')

    def test_cache_evicts_oldest_past_the_cap(self):
        # A cap of 260 bytes holds two 120-byte entries (header 104 +
        # 16-byte payload); the third store evicts the oldest. Behaviour
        # proves it: the evicted texture misses again, the newest hits.
        own = tempfile.TemporaryDirectory()
        self.lib.nvn_tex_cache_set_dir(own.name.encode())
        self.lib.nvn_tex_cache_set_max_bytes(260)
        try:
            outs = []
            for r, g, b in ((255, 0, 0), (0, 255, 0), (0, 0, 255)):
                outs.append(self.transcode(T.BC7, 4, 4, self.bc7_solid(r, g, b), T.DST_ASTC_RGBA))
                # Distinct mtimes, so "oldest" is well defined. Windows
                # mtime is second-granular (no st_mtim in MinGW), so the
                # stores are spaced out there.
                time.sleep(1.1 if os.name == 'nt' else 0.02)
            self.assertEqual(len(self.files(own.name)), 2, 'cap did not evict')
            before = self.stats()
            again_first = self.transcode(T.BC7, 4, 4, self.bc7_solid(255, 0, 0), T.DST_ASTC_RGBA)
            mid = self.stats()
            self.assertEqual(again_first, outs[0], 'evicted texture re-encodes differently')
            self.assertEqual(mid[1] - before[1], 1, 'evicted texture did not miss')
            again_last = self.transcode(T.BC7, 4, 4, self.bc7_solid(0, 0, 255), T.DST_ASTC_RGBA)
            after = self.stats()
            self.assertEqual(again_last, outs[2], 'newest texture differs on hit')
            self.assertEqual(after[0] - mid[0], 1, 'newest texture did not hit')
        finally:
            self.lib.nvn_tex_cache_set_max_bytes(0)
            self.lib.nvn_tex_cache_set_dir(self.cachedir.name.encode())
            own.cleanup()

    def test_cache_key_ignores_the_pitch(self):
        # The same blocks with padded pitches hit the same entry: one file,
        # and the bytes are identical to the tight upload.
        blocks = [self.bc7_solid(r, g, b) for r, g, b in
                  ((255, 0, 0), (0, 255, 0), (0, 0, 255), (255, 255, 255))]
        tight = self.transcode(T.BC7, 8, 8, b''.join(blocks), T.DST_ASTC_RGBA)
        before = self.files()
        padded = self.transcode_pitched(T.BC7, 8, 8, blocks, 16, 16, T.DST_ASTC_RGBA)
        self.assertEqual(tight, padded, 'padded upload differs from the tight one')
        self.assertEqual(self.files(), before, 'padded upload stored a second entry')

    def test_cache_distinct_content_is_distinct_entries(self):
        before = self.files()
        for r, g, b in ((1, 2, 3), (4, 5, 6)):
            self.transcode(T.BC7, 4, 4, self.bc7_solid(r, g, b), T.DST_ASTC_RGBA)
        self.assertEqual(len(self.files()) - len(before), 2, 'two contents did not store two entries')

    def test_cache_second_boot_hits_from_disk(self):
        # The module holds no payload in RAM by design, so a hit is a disk
        # read. Pin it: the entry file is byte-identical before and after
        # the hit (the hit neither rewrites nor extends it).
        bc = self.bc7_solid(77, 88, 99)
        before = set(self.files())
        first = self.transcode(T.BC7, 4, 4, bc, T.DST_ASTC_RGBA)
        new = set(self.files()) - before
        self.assertEqual(len(new), 1, f'expected one new entry, got {new}')
        path = Path(self.cachedir.name) / new.pop()
        on_disk_before = path.read_bytes()
        second = self.transcode(T.BC7, 4, 4, bc, T.DST_ASTC_RGBA)
        self.assertEqual(first, second, 'second boot differs from the first')
        self.assertEqual(path.read_bytes(), on_disk_before, 'the hit rewrote its entry')
