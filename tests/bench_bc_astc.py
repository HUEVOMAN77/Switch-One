"""Benchmark the BC7/BC6H -> ASTC transcode (Fase 3, mandatory benchmark).

Measures the real nvn_bc_transcode() path (bcdec decode + astcenc encode,
preset ASTCENC_PRE_FASTEST, one cached context per profile) on this host,
not on a phone: the numbers below are a bound for the phone, not the phone's
number. The real-device benchmark is Fase 4. Run it as:

    python tests/bench_bc_astc.py [--blocks N] [--repeats R]

It builds the same shared library as tests/test_bc_transcode.py (44 s of
compile on this host), then times whole-texture transcodes of N blocks
(4096 blocks = a 256x256 texture, 65536 = 1024x1024), the bcdec decode alone
(for the decode/encode split), and the first (cold, context allocation)
versus warm calls.
"""
import argparse
import ctypes as C
import os
from pathlib import Path
import struct
import sys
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


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--blocks', type=int, default=4096, help='blocks per texture (4096 = 256x256)')
    ap.add_argument('--repeats', type=int, default=5, help='timed repeats per measurement (best wins)')
    args = ap.parse_args()
    T.BCTranscode.setUpClass()
    t = T.BCTranscode('test_roundtrip_bc7_solid')
    lib = t.lib
    blocks = args.blocks
    side = int(blocks ** 0.5) * 4   # square texture holding `blocks` 4x4 blocks
    blocks = (side // 4) ** 2
    print(f'host: {os.uname().machine}, python {sys.version.split()[0]}, '
          f'texture {side}x{side} ({blocks} blocks, {blocks * 16} texels)')
    # One BC7 block (gradient) and one BC6H block (ramp), repeated over the texture.
    rgba = bytes(v for i in range(16) for v in (200, 30 + i * 4, 40, 255))
    bc7 = t.bc7_block(rgba) * blocks
    rgb = struct.pack('<48f', *[v for i in range(16) for v in (0.25 + i * 0.25, 2.0, 0.5)])
    bc6h = t.bc6h_block(rgb, False) * blocks

    def report(name, fmt, bc, dst):
        # Cold: the first call allocates the astcenc context for the profile.
        cold = time_it(lambda: t.transcode(fmt, side, side, 1, bc, dst), 1)
        warm = time_it(lambda: t.transcode(fmt, side, side, 1, bc, dst), args.repeats)
        texels = blocks * 16
        print(f'{name}: cold {cold * 1e3:.1f} ms (context alloc + {blocks} blocks), '
              f'warm {warm * 1e3:.1f} ms = {warm / blocks * 1e6:.2f} us/block = '
              f'{texels / warm / 1e6:.1f} Mpx/s')
        return warm

    print('--- end-to-end nvn_bc_transcode (bcdec decode + astcenc encode, FASTEST) ---')
    w7 = report('BC7  -> ASTC LDR ', T.BC7, bc7, T.DST_ASTC_RGBA)
    w6 = report('BC6H -> ASTC HDR ', T.BC6H_UFLOAT, bc6h, T.DST_ASTC_RGBA)
    print('--- split: bcdec decode alone on the same data ---')
    for name, fmt, bc in (('BC7  decode', T.BC7, bc7), ('BC6H decode', T.BC6H_UFLOAT, bc6h)):
        dt = time_it(lambda: t.decode_bc6h(fmt, side, side, 1, bc) if fmt in (T.BC6H, T.BC6H_UFLOAT)
                     else t.decode_bc(fmt, side, side, 1, bc), args.repeats)
        print(f'{name}: {dt * 1e3:.1f} ms = {dt / blocks * 1e6:.2f} us/block')
    print('--- interpretation ---')
    for name, w in (('BC7 ', w7), ('BC6H', w6)):
        per_1k = w / blocks * 1024 * 1e3
        print(f'{name}: a 1024x1024 texture (65536 blocks) costs ~{w / blocks * 65536 * 1e3:.0f} ms on this host '
              f'({w / blocks * 1e6:.2f} us/block); a 256x256 texture costs ~{per_1k:.1f} ms')
    print('These are x86 host numbers (AVX2 here); the phone runs ARM64 NEON, so its numbers differ. '
          'The transcode happens once per texture upload, not per frame; the Fase 4 cache amortises it '
          'further. The real-device benchmark is Fase 4.')


if __name__ == '__main__':
    main()
