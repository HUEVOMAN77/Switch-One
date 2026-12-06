"""Benchmark the BC transcode cache (Fase 4).

For each of BC1 -> ETC2, BC3 -> ETC2, BC7 -> ASTC and BC6H -> ASTC HDR,
on a 1024x1024 texture: (a) the CPU decode to RGBA8/RGBA16F (the path
today), (b) the transcode with a cold cache (encode + store), (c) the
transcode with a hot cache (second boot: load from disk). The numbers are
from this host, not a phone: the real-device benchmark is pending (see
fase4/NOTAS.md). Run it as:

    python tests/bench_bc_cache.py [--blocks N] [--repeats R]

It builds the same shared library as tests/test_bc_transcode.py, then
times whole-texture calls. The stats (hits/misses/stores) prove the hot
calls actually hit the cache.
"""
import argparse
import ctypes as C
import os
from pathlib import Path
import struct
import sys
import tempfile
import time

sys.path.insert(0, str(Path(__file__).resolve().parent))
import test_bc_transcode as T  # noqa: E402


def time_it(fn, repeats):
    """Best-of-repeats wall time in seconds for one call of fn()."""
    best = None
    for _ in range(repeats):
        t0 = time.perf_counter()
        fn()
        dt = time.perf_counter() - t0
        best = dt if best is None else min(best, dt)
    return best


def stats(lib):
    h, m, s = C.c_ulong(), C.c_ulong(), C.c_ulong()
    lib.nvn_tex_cache_stats(C.byref(h), C.byref(m), C.byref(s))
    return h.value, m.value, s.value


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--blocks', type=int, default=65536, help='blocks per texture (65536 = 1024x1024)')
    ap.add_argument('--repeats', type=int, default=5, help='timed repeats per measurement (best wins)')
    args = ap.parse_args()
    T.BCTranscode.setUpClass()
    t = T.BCTranscode('test_roundtrip_bc7_solid')
    lib = t.lib
    lib.nvn_tex_cache_set_dir.argtypes = [C.c_char_p]
    lib.nvn_tex_cache_set_dir.restype = None
    lib.nvn_tex_cache_set_max_bytes.argtypes = [C.c_size_t]
    lib.nvn_tex_cache_set_max_bytes.restype = None
    lib.nvn_tex_cache_stats.argtypes = [C.POINTER(C.c_ulong), C.POINTER(C.c_ulong),
                                        C.POINTER(C.c_ulong)]
    lib.nvn_tex_cache_stats.restype = None
    blocks = args.blocks
    side = int(blocks ** 0.5) * 4   # square texture holding `blocks` 4x4 blocks
    blocks = (side // 4) ** 2
    texels = blocks * 16
    print(f'host: {os.uname().machine}, python {sys.version.split()[0]}, '
          f'texture {side}x{side} ({blocks} blocks, {texels} texels)')
    # One block of each format, repeated over the texture.
    rgba = bytes(v for i in range(16) for v in (200, 30 + i * 4, 40, 255))
    bc1 = T.BCTranscode.bc1_block(0xF800, 0x07E0, [0] * 16) * blocks
    bc3 = T.BCTranscode.bc3_block(0, 255, [i % 8 for i in range(16)], 0x001F, 0x0000, [0] * 16) * blocks
    bc7 = t.bc7_block(rgba) * blocks
    rgb = struct.pack('<48f', *[v for i in range(16) for v in (0.25 + i * 0.25, 2.0, 0.5)])
    bc6h = t.bc6h_block(rgb, False) * blocks
    cachedir = tempfile.TemporaryDirectory()
    lib.nvn_tex_cache_set_max_bytes(0)

    def run(name, fmt, bc, dst, decode):
        # (a) CPU decode, the path today: time and output bytes.
        dt = time_it(lambda: decode(fmt, side, side, 1, bc), args.repeats)
        dec_bytes = len(decode(fmt, side, side, 1, bc)) if fmt != T.BC6H_UFLOAT else side * side * 8
        # (b) transcode, cold cache: a fresh directory per format, so the
        # first call encodes and stores (timed once: a second call would
        # hit); (c) hot: the same directory, so the calls load from disk.
        # Stats prove the cold call missed+stored and the hot calls hit.
        sub = tempfile.TemporaryDirectory(dir=cachedir.name)
        lib.nvn_tex_cache_set_dir(sub.name.encode())
        s0 = stats(lib)
        t0 = time.perf_counter()
        rc, cold_bytes = t.transcode(fmt, side, side, 1, bc, dst)
        cold = time.perf_counter() - t0
        assert rc == 0, f'{name}: cold transcode failed'
        s1 = stats(lib)
        assert (s1[1] - s0[1], s1[2] - s0[2]) == (1, 1), f'{name}: cold call stats {s0} -> {s1}'
        hot = time_it(lambda: t.transcode(fmt, side, side, 1, bc, dst), args.repeats)
        s2 = stats(lib)
        assert s2[0] - s1[0] >= args.repeats, f'{name}: hot calls did not hit {s1} -> {s2}'
        rc, hot_bytes = t.transcode(fmt, side, side, 1, bc, dst)
        assert rc == 0 and hot_bytes == cold_bytes, f'{name}: hot bytes differ from cold bytes'
        sub.cleanup()
        print(f'{name}: decode {dt * 1e3:.1f} ms ({dec_bytes / 1048576:.1f} MB out, '
              f'{dt / blocks * 1e6:.2f} us/block) | cold {cold * 1e3:.1f} ms '
              f'({len(cold_bytes) / 1048576:.1f} MB out, {cold / blocks * 1e6:.2f} us/block) | '
              f'hot {hot * 1e3:.1f} ms ({hot / blocks * 1e6:.2f} us/block) | '
              f'cold/hot {cold / hot:.0f}x, RGBA8/transcoded {dec_bytes / len(cold_bytes):.1f}x')
        return dt, cold, hot

    print('--- (a) CPU decode vs (b) transcode cold vs (c) transcode hot (cache) ---')
    results = {}
    results['BC1 '] = run('BC1  -> ETC2 RGB ', T.BC1_RGB, bc1, T.DST_ETC2_RGB, t.decode_bc)
    results['BC3 '] = run('BC3  -> ETC2 RGBA', T.BC3, bc3, T.DST_ETC2_RGBA, t.decode_bc)
    results['BC7 '] = run('BC7  -> ASTC LDR ', T.BC7, bc7, T.DST_ASTC_RGBA, t.decode_bc)
    results['BC6H'] = run('BC6H -> ASTC HDR ', T.BC6H_UFLOAT, bc6h, T.DST_ASTC_RGBA, t.decode_bc6h)
    print('--- interpretation ---')
    for name, (dt, cold, hot) in results.items():
        print(f'{name}: a 1024x1024 texture costs ~{cold * 1e3:.0f} ms cold (encode+store) '
              f'and ~{hot * 1e3:.1f} ms hot (cache load); the CPU decode costs ~{dt * 1e3:.0f} ms '
              f'and leaves {4 if name != "BC6H" else 8}x the bytes in memory')
    cachedir.cleanup()


if __name__ == '__main__':
    main()
