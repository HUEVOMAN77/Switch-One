"""Roundtrip, gating and fallback for the BC -> ETC2/EAC/ASTC transcode (Fases 1, 2 and 3).

Synthetic BC1/BC3 blocks go through the real nvn_bc_transcode() (the real
nvn_bc_decode() for the reference, the vendored etcpak encoder, and the
independent texcomp ETC2 decoder from tests/texcomp/), so the test proves the
whole path, not the encoder against itself. Fase 2 adds BC2 (same ETC2 RGBA
path as BC3) and BC4/BC5 UNORM (etcpak EAC R11/RG11, decoded back by the
independent texcomp EAC decoder). Fase 3 adds BC7 (astcenc ASTC 4x4 LDR,
decoded back by the independent texcomp ASTC decoder) and BC6H (astcenc ASTC
4x4 HDR, decoded back by the independent texcomp ASTC HDR decoder). The BC7
and BC6H input blocks are synthesised with texcomp's own BC7/BC6H encoders
(which are independent of astcenc); the reference is always nvn_bc_decode()
(bcdec). The gate (setting x device caps) is exercised through the real
transcode_on() / tex_transcode_dst_for() cut from gfx_vk_tex.c, with a
fixture getenv and a fake V.
"""
import ctypes as C
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import csrc  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
TEX = ROOT / 'nxnative/dm/gfx/tex'
ETCPAK = ROOT / 'nxnative/dm/third_party/etcpak'
ASTCENC = ROOT / 'nxnative/dm/third_party/astcenc'
TEXCOMP = ROOT / 'tests/texcomp'
COMPAT = ROOT / 'nxnative/dm/android/compat'
COMPAT_INC = COMPAT / 'include'   # CommonCrypto/CommonDigest.h (SHA-256) for the Fase 4 cache
VK_CORE = ROOT / 'nxnative/dm/third_party/vulkan-headers/include/vulkan/vulkan_core.h'

# NVN BC formats (nvn_bc.h: 0x41..0x50).
BC1_RGB, BC1_RGBA, BC2, BC3 = 0x41, 0x42, 0x43, 0x44
BC4, BC4_SNORM, BC5, BC5_SNORM, BC7, BC7_SRGB, BC6H, BC6H_UFLOAT = 0x49, 0x4a, 0x4b, 0x4c, 0x4d, 0x4e, 0x4f, 0x50
# Destinations (nvn_transcode.h: enum nvn_tex_transcode_dst).
DST_NONE, DST_ETC2_RGB, DST_ETC2_RGB_A1, DST_ETC2_RGBA = 0, 1, 2, 3
DST_EAC_R, DST_EAC_RG, DST_ASTC_RGBA = 4, 5, 6


class TCBC6HOptions(C.Structure):
    """tc_bc6h_options (texcomp.h): signed_float selects the SFLOAT variant."""
    _fields_ = [('signed_float', C.c_int), ('reserved', C.c_int)]


def vulkan_format(name):
    """One VkFormat value from the repo's own vulkan_core.h (no magic numbers)."""
    m = re.search(rf'\b{name} = (\d+),', VK_CORE.read_text(encoding='utf-8'))
    assert m, f'{name} not found in vulkan_core.h'
    return int(m.group(1))


@unittest.skipUnless(shutil.which('cc') and shutil.which('g++'), 'a host C and C++ compiler are required')
class BCTranscode(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls._old_env = os.environ.get('DM_VK_TEX_TRANSCODE')
        os.environ['DM_VK_TEX_TRANSCODE'] = '1'   # the gate reads it once, at first use
        tmp = Path(cls.tmp.name)
        # The gate helpers, cut from the real gfx_vk_tex.c (csrc: the cut fails loudly if the code moves).
        source = (ROOT / 'nxnative/dm/android/gfx_vk_tex.c').read_text(encoding='utf-8')
        gate = csrc.between(source, 'static int transcode_on(void)', '// The ETC2/EAC VkFormat')
        dstfmt = csrc.between(source, 'static VkFormat tex_dst_format(', '// Whether the device can sample')
        vk = {n: vulkan_format(n) for n in ('VK_FORMAT_ETC2_R8G8B8_UNORM_BLOCK', 'VK_FORMAT_ETC2_R8G8B8_SRGB_BLOCK',
                                            'VK_FORMAT_ETC2_R8G8B8A8_UNORM_BLOCK', 'VK_FORMAT_ETC2_R8G8B8A8_SRGB_BLOCK',
                                            'VK_FORMAT_EAC_R11_UNORM_BLOCK', 'VK_FORMAT_EAC_R11_SNORM_BLOCK',
                                            'VK_FORMAT_EAC_R11G11_UNORM_BLOCK', 'VK_FORMAT_EAC_R11G11_SNORM_BLOCK',
                                            'VK_FORMAT_ASTC_4x4_UNORM_BLOCK', 'VK_FORMAT_ASTC_4x4_SRGB_BLOCK',
                                            'VK_FORMAT_ASTC_4x4_SFLOAT_BLOCK')}
        cls.vk = vk
        wrapper = tmp / 'wrapper.c'
        wrapper.write_text('#include <stdint.h>\n#include <stdlib.h>\n#include <string.h>\n#include "nvn_transcode.h"\n'
                           'typedef int VkFormat;\n'
                           '#define VK_FORMAT_UNDEFINED 0\n'
                           + ''.join(f'#define {n} {v}\n' for n, v in vk.items())
                           + 'typedef struct { int has_bc, has_astc, has_astc_hdr, has_etc2; } vkdev_t;\n'
                           'vkdev_t V;\n' + gate + dstfmt
                           + 'int gate_dst_for(int f) { return (int)tex_transcode_dst_for(f); }\n'
                           'void set_caps(int bc, int astc, int astc_hdr, int etc2) { V.has_bc = bc; V.has_astc = astc; V.has_astc_hdr = astc_hdr; V.has_etc2 = etc2; }\n'
                           'int map_dst(int format, int has_astc, int has_etc2) { return (int)nvn_tex_transcode_dst(format, has_astc, has_etc2); }\n'
                           'int map_dst_bpb(int dst) { return nvn_tex_transcode_dst_bpb((enum nvn_tex_transcode_dst)dst); }\n'
                           'int dst_format(int dst, int fmt, int srgb) { return (int)tex_dst_format((enum nvn_tex_transcode_dst)dst, fmt, srgb); }\n')
        c_srcs = [TEX / 'nvn_transcode.c', TEX / 'nvn_transcode_cache.c', COMPAT / 'sha256.c',
                  TEX / 'nvn_bc.c', TEX / 'nvn_deswizzle.c', TEX / '../nvn/nvn_tex.c',
                  TEXCOMP / 'texcomp_etc2_decode.c', TEXCOMP / 'texcomp_astc_decode.c',
                  TEXCOMP / 'texcomp_astc_hdr.c', TEXCOMP / 'texcomp_astc.c',
                  TEXCOMP / 'texcomp_bc7.c', TEXCOMP / 'texcomp_bc6h.c', TEXCOMP / 'texcomp.c',
                  TEXCOMP / 'texcomp_math.c', TEXCOMP / 'texcomp_etc2.c', TEXCOMP / 'texcomp_eac.c', wrapper]
        cpp_srcs = [ETCPAK / 'ProcessRGB.cpp', ETCPAK / 'Tables.cpp', ETCPAK / 'Dither.cpp', ETCPAK / 'nvn_etc2.cpp']
        astc_srcs = [p for p in sorted(ASTCENC.glob('*.cpp'))]
        objs = []
        for i, s in enumerate(c_srcs):
            o = tmp / f'c{i}.o'
            try:
                subprocess.run(['cc', '-c', '-fPIC', '-O2', '-w', '-I', str(TEX), '-I', str(TEXCOMP),
                                '-I', str(COMPAT_INC), str(s), '-o', str(o)],
                               check=True, capture_output=True)
            except subprocess.CalledProcessError as e:
                # The compiler's message is the diagnosis: print it instead
                # of failing with only the command line (this bit the
                # Windows CI, whose log hid the real error twice).
                sys.stderr.write(e.stdout.decode(errors='replace'))
                sys.stderr.write(e.stderr.decode(errors='replace'))
                raise
            objs.append(o)
        for i, s in enumerate(cpp_srcs):
            o = tmp / f'cpp{i}.o'
            subprocess.run(['g++', '-c', '-fPIC', '-O2', '-std=c++17', '-w', '-I', str(ETCPAK), '-I', str(TEX), str(s), '-o', str(o)],
                           check=True, capture_output=True)
            objs.append(o)
        for i, s in enumerate(astc_srcs):
            o = tmp / f'astc{i}.o'
            subprocess.run(['g++', '-c', '-fPIC', '-O2', '-std=c++20', '-w', '-I', str(ASTCENC), '-I', str(TEX), str(s), '-o', str(o)],
                           check=True, capture_output=True)
            objs.append(o)
        cls.lib_path = tmp / 'transcode.so'
        link = ['g++', '-shared', *[str(o) for o in objs], '-o', str(cls.lib_path)]
        if os.name == 'nt':
            # Windows (MinGW): the Python process that loads this library does not have the MinGW runtime DLLs
            # on its search path, and astcenc's std::mutex / std::condition_variable pulls libwinpthread in
            # addition to libstdc++ / libgcc (nm -D: pthread_mutex_lock/unlock and pthread_once undefined,
            # where the etcpak-only library had none), so the load failed with FileNotFoundError ("or one of
            # its dependencies"). Link the runtime statically, test-only: the production host links it its own way.
            link[1:1] = ['-static-libgcc', '-static-libstdc++', '-Wl,-Bstatic', '-lwinpthread', '-Wl,-Bdynamic']
        subprocess.run(link, check=True, capture_output=True)
        if os.name == 'nt':
            # The static link above did not stop the load failing (run #194: same WinError 126), so the
            # missing DLL is not libstdc++ / libgcc / libwinpthread. Point the loader at the compiler's
            # own bin dir, where its runtime DLLs live: the loader that resolves this library's imports
            # does not search PATH for them.
            _gxx = shutil.which('g++')
            if _gxx:
                _bindir = str(Path(_gxx).resolve().parent)
                try:
                    os.add_dll_directory(_bindir)
                except (AttributeError, OSError):
                    os.environ['PATH'] = _bindir + os.pathsep + os.environ.get('PATH', '')
        try:
            cls.lib = C.CDLL(str(cls.lib_path))
        except OSError:
            if os.name == 'nt':
                # Name the missing DLL instead of guessing again: dump this library's imports.
                _od = shutil.which('objdump')
                if _od:
                    try:
                        _r = subprocess.run([_od, '-p', str(cls.lib_path)], capture_output=True, text=True, timeout=60)
                        print('transcode.so imports:', file=sys.stderr)
                        print('\n'.join(l for l in _r.stdout.splitlines() if 'DLL Name' in l), file=sys.stderr)
                    except Exception:
                        pass
            raise
        lib = cls.lib
        lib.nvn_bc_transcode.argtypes = [C.c_int, C.c_uint, C.c_uint, C.c_uint, C.c_void_p,
                                         C.c_size_t, C.c_size_t, C.c_size_t, C.c_void_p,
                                         C.c_size_t, C.c_size_t, C.c_size_t, C.c_int]
        lib.nvn_bc_transcode.restype = C.c_int
        lib.nvn_bc_decode.argtypes = [C.c_int, C.c_uint, C.c_uint, C.c_uint, C.c_void_p,
                                      C.c_size_t, C.c_size_t, C.c_size_t, C.c_void_p,
                                      C.c_size_t, C.c_size_t, C.c_size_t]
        lib.nvn_bc_decode.restype = C.c_int
        lib.nvn_fmt_bpb.argtypes = [C.c_int, C.c_void_p, C.c_void_p]
        lib.nvn_fmt_bpb.restype = C.c_uint
        lib.nvn_bc_block_size.argtypes = [C.c_int]
        lib.nvn_bc_block_size.restype = C.c_uint
        lib.tc_etc2_decompress_rgba8.argtypes = [C.c_void_p, C.c_uint, C.c_uint, C.c_int,
                                                 C.c_size_t, C.c_void_p, C.c_size_t]
        lib.tc_etc2_decompress_rgba8.restype = C.c_int
        lib.tc_eac_decompress_rgba8.argtypes = [C.c_void_p, C.c_uint, C.c_uint, C.c_int,
                                                C.c_size_t, C.c_void_p, C.c_size_t]
        lib.tc_eac_decompress_rgba8.restype = C.c_int
        lib.tc_astc_decompress_rgba8.argtypes = [C.c_void_p, C.c_uint, C.c_uint, C.c_uint,
                                                 C.c_uint, C.c_void_p, C.c_size_t]
        lib.tc_astc_decompress_rgba8.restype = C.c_int
        lib.tc_astc_hdr_decompress_rgbaf.argtypes = [C.c_void_p, C.c_uint, C.c_uint, C.c_uint,
                                                     C.c_uint, C.c_size_t, C.c_void_p, C.c_size_t]
        lib.tc_astc_hdr_decompress_rgbaf.restype = C.c_int
        lib.tc_bc7_compress_rgba8.argtypes = [C.c_void_p, C.c_uint, C.c_uint, C.c_size_t,
                                              C.c_void_p, C.c_void_p, C.c_size_t]
        lib.tc_bc7_compress_rgba8.restype = C.c_int
        lib.tc_bc6h_compress_rgb32f.argtypes = [C.c_void_p, C.c_uint, C.c_uint, C.c_size_t,
                                                C.c_void_p, C.c_void_p, C.c_size_t]
        lib.tc_bc6h_compress_rgb32f.restype = C.c_int
        lib.tc_bc6h_options_init.argtypes = [C.POINTER(TCBC6HOptions)]
        lib.tc_bc6h_options_init.restype = None
        lib.gate_dst_for.argtypes = [C.c_int]
        lib.gate_dst_for.restype = C.c_int
        lib.set_caps.argtypes = [C.c_int, C.c_int, C.c_int, C.c_int]
        lib.set_caps.restype = None
        lib.map_dst.argtypes = [C.c_int, C.c_int, C.c_int]
        lib.map_dst.restype = C.c_int
        lib.map_dst_bpb.argtypes = [C.c_int]
        lib.map_dst_bpb.restype = C.c_int
        lib.dst_format.argtypes = [C.c_int, C.c_int, C.c_int]
        lib.dst_format.restype = C.c_int
        lib.set_caps(0, 0, 0, 1)   # no BC, ETC2: the Fase 2 device

    @classmethod
    def tearDownClass(cls):
        if os.name == 'nt':   # Windows keeps a loaded DLL's file locked: unload it before the folder goes
            C.windll.kernel32.FreeLibrary(C.c_void_p(cls.lib._handle))
        cls.tmp.cleanup()
        if cls._old_env is None:
            os.environ.pop('DM_VK_TEX_TRANSCODE', None)
        else:
            os.environ['DM_VK_TEX_TRANSCODE'] = cls._old_env

    # -- helpers ---------------------------------------------------------
    def transcode(self, fmt, w, h, d, bc, dst_fmt):
        """BC bytes -> ETC2/EAC/ASTC bytes through the real nvn_bc_transcode(); (rc, bytes)."""
        cols, rows = (w + 3) // 4, (h + 3) // 4
        bpb = self.lib.nvn_bc_block_size(fmt)
        out_size = cols * rows * d * self.lib.map_dst_bpb(dst_fmt)
        out = C.create_string_buffer(out_size)
        rc = self.lib.nvn_bc_transcode(fmt, w, h, d, bc, len(bc), cols * bpb, cols * rows * bpb,
                                       out, out_size, cols * self.lib.map_dst_bpb(dst_fmt),
                                       cols * rows * self.lib.map_dst_bpb(dst_fmt), dst_fmt)
        return rc, out.raw

    def decode_bc(self, fmt, w, h, d, bc):
        """The CPU reference: nvn_bc_decode() to RGBA8."""
        out = C.create_string_buffer(w * h * d * 4)
        rc = self.lib.nvn_bc_decode(fmt, w, h, d, bc, len(bc), ((w + 3) // 4) * self.lib.nvn_bc_block_size(fmt),
                                    ((w + 3) // 4) * ((h + 3) // 4) * self.lib.nvn_bc_block_size(fmt),
                                    out, len(out), w * 4, w * h * 4)
        self.assertEqual(rc, 0, hex(fmt))
        return out.raw

    def decode_bc6h(self, fmt, w, h, d, bc):
        """The CPU reference for BC6H: nvn_bc_decode() to RGBA16F, unpacked to floats."""
        out = C.create_string_buffer(w * h * d * 8)
        cols = (w + 3) // 4
        bpb = self.lib.nvn_bc_block_size(fmt)
        rc = self.lib.nvn_bc_decode(fmt, w, h, d, bc, len(bc), cols * bpb, cols * ((h + 3) // 4) * bpb,
                                    out, len(out), w * 8, w * h * 8)
        self.assertEqual(rc, 0, hex(fmt))
        return struct.unpack(f'<{w * h * d * 4}e', out.raw)

    def decode_etc2(self, etc2, w, h, alpha):
        """The independent decoder: texcomp (from the OpenGL ES 3.0 spec) to RGBA8."""
        out = C.create_string_buffer(w * h * 4)
        rc = self.lib.tc_etc2_decompress_rgba8(etc2, w, h, alpha, w * 4, out, len(out))
        self.assertEqual(rc, 0, 'texcomp decode failed')
        return out.raw

    def decode_bc_chan(self, fmt, w, h, d, bc):
        """The CPU reference for BC4/BC5: nvn_bc_decode() to tight 1/2-byte texels; returns (R, G|None)."""
        pixel = 1 if fmt in (BC4, BC4_SNORM) else 2
        out = C.create_string_buffer(w * h * d * pixel)
        cols = (w + 3) // 4
        bpb = self.lib.nvn_bc_block_size(fmt)
        rc = self.lib.nvn_bc_decode(fmt, w, h, d, bc, len(bc), cols * bpb, cols * ((h + 3) // 4) * bpb,
                                    out, len(out), w * pixel, w * h * pixel)
        self.assertEqual(rc, 0, hex(fmt))
        raw = out.raw
        r = bytes(raw[i * pixel] for i in range(w * h * d))
        g = bytes(raw[i * pixel + 1] for i in range(w * h * d)) if pixel == 2 else None
        return r, g

    def decode_eac(self, eac, w, h, rg11):
        """The independent decoder: texcomp EAC R11/RG11 (from the OpenGL ES 3.0 spec) to RGBA8."""
        out = C.create_string_buffer(w * h * 4)
        rc = self.lib.tc_eac_decompress_rgba8(eac, w, h, rg11, w * 4, out, len(out))
        self.assertEqual(rc, 0, 'texcomp EAC decode failed')
        return out.raw

    def decode_astc(self, astc, w, h):
        """The independent decoder: texcomp ASTC 4x4 (from the ASTC spec) to RGBA8."""
        out = C.create_string_buffer(w * h * 4)
        rc = self.lib.tc_astc_decompress_rgba8(astc, w, h, 4, 4, out, len(out))
        self.assertEqual(rc, 0, 'texcomp ASTC decode failed')
        return out.raw

    def decode_astc_hdr(self, astc, w, h):
        """The independent decoder: texcomp ASTC HDR 4x4 (from the ASTC spec) to RGBA floats."""
        out = C.create_string_buffer(w * h * 16)
        rc = self.lib.tc_astc_hdr_decompress_rgbaf(astc, w, h, 4, 4, w * 16, out, len(out))
        self.assertEqual(rc, 0, 'texcomp ASTC HDR decode failed')
        return struct.unpack(f'<{w * h * 4}f', out.raw)

    def roundtrip_eac(self, fmt, dst_fmt, w, h, bc):
        """BC4/BC5 -> EAC -> texcomp decode, compared channel by channel with the CPU reference.

        Returns (max per-channel error, mean per-channel error) over R (and G for BC5); B and A
        carry nothing for these formats (texcomp writes B 0, A 255).
        """
        rc, eac = self.transcode(fmt, w, h, 1, bc, dst_fmt)
        self.assertEqual(rc, 0, hex(fmt))
        # The acceptance criterion: the transcoded texture occupies what the BC texture did, not 8x RGBA8.
        self.assertEqual(len(eac), len(bc), 'transcoded size must equal the BC size (bpb preserved)')
        rg11 = dst_fmt == DST_EAC_RG
        got = self.decode_eac(eac, w, h, 1 if rg11 else 0)
        want_r, want_g = self.decode_bc_chan(fmt, w, h, 1, bc)
        got_r = bytes(got[i * 4] for i in range(w * h))
        errs = [abs(a - b) for a, b in zip(got_r, want_r)]
        if rg11:
            got_g = bytes(got[i * 4 + 1] for i in range(w * h))
            errs += [abs(a - b) for a, b in zip(got_g, want_g)]
        return max(errs), sum(errs) / len(errs)

    @staticmethod
    def bc1_block(c0, c1, indices):
        """One BC1 block: two RGB565 endpoints and 16 2-bit indices, row-major."""
        bits = sum(i << (2 * n) for n, i in enumerate(indices))
        return struct.pack('<HHI', c0, c1, bits)

    @staticmethod
    def bc3_block(a0, a1, aindices, c0, c1, indices):
        """One BC3 block: 8-byte alpha block then the BC1 colour block."""
        abits = sum(i << (3 * n) for n, i in enumerate(aindices))
        return bytes([a0, a1]) + abits.to_bytes(6, 'little') + BCTranscode.bc1_block(c0, c1, indices)

    @staticmethod
    def bc2_block(alphas, c0, c1, indices):
        """One BC2 block: 16 4-bit explicit alpha values, then the BC1 colour block."""
        abits = sum((a & 0xF) << (4 * n) for n, a in enumerate(alphas))
        return abits.to_bytes(8, 'little') + BCTranscode.bc1_block(c0, c1, indices)

    @staticmethod
    def bc4_block(e0, e1, indices):
        """One BC4 block: two endpoints and 16 3-bit indices, row-major."""
        bits = sum(i << (3 * n) for n, i in enumerate(indices))
        return bytes([e0, e1]) + bits.to_bytes(6, 'little')

    @staticmethod
    def bc5_block(r0, r1, rindices, g0, g1, gindices):
        """One BC5 block: the R block then the G block."""
        return BCTranscode.bc4_block(r0, r1, rindices) + BCTranscode.bc4_block(g0, g1, gindices)

    def bc7_block(self, rgba):
        """One BC7 block, synthesised from 16 RGBA8 texels with texcomp's BC7 encoder (independent of astcenc)."""
        out = C.create_string_buffer(16)
        rc = self.lib.tc_bc7_compress_rgba8(rgba, 4, 4, 16, None, out, 16)
        self.assertEqual(rc, 0, 'texcomp BC7 encode failed')
        return out.raw

    def bc6h_block(self, rgb, signed):
        """One BC6H block, synthesised from 16 RGB floats with texcomp's BC6H encoder (independent of astcenc)."""
        opt = TCBC6HOptions()
        self.lib.tc_bc6h_options_init(C.byref(opt))
        opt.signed_float = 1 if signed else 0
        out = C.create_string_buffer(16)
        rc = self.lib.tc_bc6h_compress_rgb32f(rgb, 4, 4, 48, C.byref(opt), out, 16)
        self.assertEqual(rc, 0, 'texcomp BC6H encode failed')
        return out.raw

    @staticmethod
    def errors(a, b):
        """(max per-channel error, mean per-channel error) between two RGBA8 buffers."""
        diffs = [abs(x - y) for x, y in zip(a, b)]
        return max(diffs), sum(diffs) / len(diffs)

    @staticmethod
    def hdr_errors(a, b):
        """(max relative error, mean relative error) between two RGBA float buffers.

        HDR values span orders of magnitude, so the error is relative to the reference
        with an absolute floor of 0.02 (below that the texel is effectively black).
        """
        errs = [abs(x - y) / max(abs(y), 0.02) for x, y in zip(a, b)]
        return max(errs), sum(errs) / len(errs)

    def roundtrip(self, fmt, dst_fmt, w, h, bc, alpha):
        rc, etc2 = self.transcode(fmt, w, h, 1, bc, dst_fmt)
        self.assertEqual(rc, 0, hex(fmt))
        # The acceptance criterion: the transcoded texture occupies what the BC texture did, not 8x RGBA8.
        self.assertEqual(len(etc2), len(bc), 'transcoded size must equal the BC size (bpb preserved)')
        got = self.decode_etc2(etc2, w, h, alpha)
        want = self.decode_bc(fmt, w, h, 1, bc)
        return self.errors(got, want)

    def roundtrip_astc(self, fmt, w, h, bc):
        """BC7 -> ASTC -> texcomp decode, compared with the CPU reference (RGBA8)."""
        rc, astc = self.transcode(fmt, w, h, 1, bc, DST_ASTC_RGBA)
        self.assertEqual(rc, 0, hex(fmt))
        self.assertEqual(len(astc), len(bc), 'transcoded size must equal the BC size (bpb preserved)')
        got = self.decode_astc(astc, w, h)
        want = self.decode_bc(fmt, w, h, 1, bc)
        return self.errors(got, want)

    def roundtrip_astc_hdr(self, fmt, w, h, bc):
        """BC6H -> ASTC HDR -> texcomp HDR decode, compared with the CPU reference (RGBA floats).

        Returns (max relative error, mean relative error) over RGBA (the alpha decodes as 1.0
        on both sides and is compared too).
        """
        rc, astc = self.transcode(fmt, w, h, 1, bc, DST_ASTC_RGBA)
        self.assertEqual(rc, 0, hex(fmt))
        self.assertEqual(len(astc), len(bc), 'transcoded size must equal the BC size (bpb preserved)')
        got = self.decode_astc_hdr(astc, w, h)
        want = self.decode_bc6h(fmt, w, h, 1, bc)
        return self.hdr_errors(got, want)

    # -- the mapping table ----------------------------------------------
    def test_mapping_preserves_bpb(self):
        # (format, destination): the Fase 1 scope plus the Fase 2 rows, the Fase 3 rows (ASTC),
        # and the formats that stay on the CPU decode. The table is asked with ASTC caps here
        # (map_dst takes has_astc): BC7/BC6H need ASTC, the ETC2/EAC rows need ETC2.
        cases = [(0x41, DST_ETC2_RGB), (0x45, DST_ETC2_RGB), (0x44, DST_ETC2_RGBA), (0x48, DST_ETC2_RGBA),
                 (0x43, DST_ETC2_RGBA), (0x47, DST_ETC2_RGBA),
                 (0x49, DST_EAC_R), (0x4b, DST_EAC_RG),
                 (0x4d, DST_ASTC_RGBA), (0x4e, DST_ASTC_RGBA), (0x4f, DST_ASTC_RGBA), (0x50, DST_ASTC_RGBA),
                 (0x42, DST_NONE), (0x46, DST_NONE), (0x4a, DST_NONE), (0x4c, DST_NONE), (0x30, DST_NONE)]
        for fmt, want in cases:
            dst = self.lib.map_dst(fmt, 1, 1)
            self.assertEqual(dst, want, hex(fmt))
            if dst != DST_NONE:
                # R1: the destination keeps the source's bytes per block, from the real nvn_fmt_bpb().
                self.assertEqual(self.lib.map_dst_bpb(dst), self.lib.nvn_fmt_bpb(fmt, None, None), hex(fmt))
        # The Fase 0 note's numbers were wrong for BC5: it is 16 bytes per block, not 8 (and BC4 is 8).
        self.assertEqual(self.lib.nvn_fmt_bpb(0x4b, None, None), 16)
        self.assertEqual(self.lib.nvn_fmt_bpb(0x49, None, None), 8)
        # BC7/BC6H have no ETC2 destination: on an ETC2-only device they stay on the CPU decode.
        for fmt in (0x4d, 0x4e, 0x4f, 0x50):
            self.assertEqual(self.lib.map_dst(fmt, 0, 1), DST_NONE, hex(fmt))
            self.assertEqual(self.lib.map_dst(fmt, 0, 0), DST_NONE, hex(fmt))

    # -- the gate ---------------------------------------------------------
    def test_gate_setting_on_caps(self):
        lib = self.lib
        lib.set_caps(0, 0, 0, 1)   # no BC, ETC2: the Fase 2 device
        self.assertEqual(lib.gate_dst_for(0x41), DST_ETC2_RGB)
        self.assertEqual(lib.gate_dst_for(0x44), DST_ETC2_RGBA)
        self.assertEqual(lib.gate_dst_for(0x43), DST_ETC2_RGBA)   # BC2: same ETC2 RGBA path as BC3
        self.assertEqual(lib.gate_dst_for(0x49), DST_EAC_R)       # BC4 UNORM
        self.assertEqual(lib.gate_dst_for(0x4b), DST_EAC_RG)      # BC5 UNORM
        self.assertEqual(lib.gate_dst_for(0x42), DST_NONE)   # BC1 RGBA: no target (needs RGB8A1)
        self.assertEqual(lib.gate_dst_for(0x4a), DST_NONE)   # BC4 SNORM: no SNORM EAC encoder
        self.assertEqual(lib.gate_dst_for(0x4c), DST_NONE)   # BC5 SNORM: same
        self.assertEqual(lib.gate_dst_for(0x4d), DST_NONE)   # BC7: no ASTC on this device
        self.assertEqual(lib.gate_dst_for(0x4f), DST_NONE)   # BC6H: no ASTC on this device
        self.assertEqual(lib.gate_dst_for(0x30), DST_NONE)   # not BC at all
        lib.set_caps(1, 0, 0, 1)   # the device has BC: no transcode, whatever the setting
        self.assertEqual(lib.gate_dst_for(0x41), DST_NONE)
        self.assertEqual(lib.gate_dst_for(0x44), DST_NONE)
        self.assertEqual(lib.gate_dst_for(0x4d), DST_NONE)
        lib.set_caps(0, 1, 0, 0)   # ASTC LDR only: BC7 transcodes, BC6H does not (it needs ASTC HDR)
        self.assertEqual(lib.gate_dst_for(0x4d), DST_ASTC_RGBA)
        self.assertEqual(lib.gate_dst_for(0x4e), DST_ASTC_RGBA)
        self.assertEqual(lib.gate_dst_for(0x4f), DST_NONE)
        self.assertEqual(lib.gate_dst_for(0x50), DST_NONE)
        self.assertEqual(lib.gate_dst_for(0x41), DST_NONE)   # no ETC2 here: BC1 stays on the CPU decode
        lib.set_caps(0, 1, 1, 1)   # ASTC LDR + HDR + ETC2: everything transcodes
        self.assertEqual(lib.gate_dst_for(0x4d), DST_ASTC_RGBA)
        self.assertEqual(lib.gate_dst_for(0x4f), DST_ASTC_RGBA)
        self.assertEqual(lib.gate_dst_for(0x50), DST_ASTC_RGBA)
        self.assertEqual(lib.gate_dst_for(0x41), DST_ETC2_RGB)
        lib.set_caps(0, 0, 0, 0)   # neither: CPU decode
        self.assertEqual(lib.gate_dst_for(0x41), DST_NONE)
        self.assertEqual(lib.gate_dst_for(0x4d), DST_NONE)
        lib.set_caps(0, 0, 0, 1)

    def test_gate_setting_off(self):
        # transcode_on() caches the setting in a static: a fresh copy of the library reads the current environment.
        off = Path(self.tmp.name) / 'transcode_off.so'
        shutil.copyfile(self.lib_path, off)
        old = os.environ.get('DM_VK_TEX_TRANSCODE')
        os.environ['DM_VK_TEX_TRANSCODE'] = '0'
        lib2 = None
        try:
            lib2 = C.CDLL(str(off))
            lib2.gate_dst_for.argtypes = [C.c_int]
            lib2.gate_dst_for.restype = C.c_int
            lib2.set_caps.argtypes = [C.c_int, C.c_int, C.c_int, C.c_int]
            lib2.set_caps.restype = None
            lib2.set_caps(0, 1, 1, 1)
            self.assertEqual(lib2.gate_dst_for(0x41), DST_NONE)
            self.assertEqual(lib2.gate_dst_for(0x44), DST_NONE)
            self.assertEqual(lib2.gate_dst_for(0x4d), DST_NONE)
            self.assertEqual(lib2.gate_dst_for(0x4f), DST_NONE)
        finally:
            if os.name == 'nt' and lib2 is not None:
                C.windll.kernel32.FreeLibrary(C.c_void_p(lib2._handle))
            if old is None:
                os.environ.pop('DM_VK_TEX_TRANSCODE', None)
            else:
                os.environ['DM_VK_TEX_TRANSCODE'] = old

    def test_dst_format_srgb_twins(self):
        lib = self.lib
        self.assertEqual(lib.dst_format(DST_ETC2_RGB, 0x41, 0), self.vk['VK_FORMAT_ETC2_R8G8B8_UNORM_BLOCK'])
        self.assertEqual(lib.dst_format(DST_ETC2_RGB, 0x45, 1), self.vk['VK_FORMAT_ETC2_R8G8B8_SRGB_BLOCK'])
        self.assertEqual(lib.dst_format(DST_ETC2_RGBA, 0x44, 0), self.vk['VK_FORMAT_ETC2_R8G8B8A8_UNORM_BLOCK'])
        self.assertEqual(lib.dst_format(DST_ETC2_RGBA, 0x48, 1), self.vk['VK_FORMAT_ETC2_R8G8B8A8_SRGB_BLOCK'])
        self.assertEqual(lib.dst_format(DST_EAC_R, 0x49, 0), self.vk['VK_FORMAT_EAC_R11_UNORM_BLOCK'])
        self.assertEqual(lib.dst_format(DST_EAC_R, 0x4a, 0), self.vk['VK_FORMAT_EAC_R11_SNORM_BLOCK'])
        self.assertEqual(lib.dst_format(DST_EAC_RG, 0x4b, 0), self.vk['VK_FORMAT_EAC_R11G11_UNORM_BLOCK'])
        self.assertEqual(lib.dst_format(DST_EAC_RG, 0x4c, 0), self.vk['VK_FORMAT_EAC_R11G11_SNORM_BLOCK'])
        # EAC has no sRGB twin (and BC4/BC5 have no sRGB NVN format): srgb is ignored for EAC.
        self.assertEqual(lib.dst_format(DST_EAC_R, 0x49, 1), self.vk['VK_FORMAT_EAC_R11_UNORM_BLOCK'])
        self.assertEqual(lib.dst_format(DST_NONE, 0x41, 0), 0)   # VK_FORMAT_UNDEFINED: no VkFormat wired yet
        # ASTC (Fase 3): UNORM, SRGB, and SFLOAT for BC6H (both signed and unsigned take the float block).
        self.assertEqual(lib.dst_format(DST_ASTC_RGBA, 0x4d, 0), self.vk['VK_FORMAT_ASTC_4x4_UNORM_BLOCK'])
        self.assertEqual(lib.dst_format(DST_ASTC_RGBA, 0x4e, 1), self.vk['VK_FORMAT_ASTC_4x4_SRGB_BLOCK'])
        self.assertEqual(lib.dst_format(DST_ASTC_RGBA, 0x4f, 0), self.vk['VK_FORMAT_ASTC_4x4_SFLOAT_BLOCK'])
        self.assertEqual(lib.dst_format(DST_ASTC_RGBA, 0x50, 0), self.vk['VK_FORMAT_ASTC_4x4_SFLOAT_BLOCK'])

    # -- the roundtrip ----------------------------------------------------
    def test_roundtrip_bc1_solid(self):
        # Solid red and solid blue blocks: the ETC2 encoder must reproduce a flat colour closely.
        for c0, c1 in [(0xF800, 0x07E0), (0x001F, 0x0000)]:
            bc = self.bc1_block(c0, c1, [0] * 16)
            mx, mean = self.roundtrip(BC1_RGB, DST_ETC2_RGB, 4, 4, bc, 0)
            self.assertLessEqual(mx, 8, f'solid BC1 {c0:#x}: max error {mx}')
            self.assertLessEqual(mean, 2, f'solid BC1 {c0:#x}: mean error {mean:.2f}')

    def test_roundtrip_bc1_gradient(self):
        # Black -> white with all four BC1 indices: the interpolation steps must survive the transcode.
        bc = self.bc1_block(0x0000, 0xFFFF, [x % 4 for x in range(16)])
        mx, mean = self.roundtrip(BC1_RGB, DST_ETC2_RGB, 4, 4, bc, 0)
        self.assertLessEqual(mx, 16, f'BC1 gradient: max error {mx}')
        self.assertLessEqual(mean, 5, f'BC1 gradient: mean error {mean:.2f}')

    def test_roundtrip_bc3_alpha_and_colour(self):
        # Alpha ramp 0..255 across the block, solid blue colour: both the EAC alpha and the ETC2 colour must survive.
        bc = self.bc3_block(0, 255, [i % 8 for i in range(16)], 0x001F, 0x0000, [0] * 16)
        mx, mean = self.roundtrip(BC3, DST_ETC2_RGBA, 4, 4, bc, 1)
        self.assertLessEqual(mx, 16, f'BC3: max error {mx}')
        self.assertLessEqual(mean, 4, f'BC3: mean error {mean:.2f}')

    def test_roundtrip_bc2_alpha_and_colour(self):
        # Explicit 4-bit alpha ramp 0..15 across the block (decoded as 0..255 in steps of 17), solid blue colour:
        # BC2 takes the same ETC2 RGBA path as BC3. The EAC alpha block holds at most 8 distinct values, so a
        # 16-step ramp quantises in pairs (observed max 18, mean 8.6); the tolerances below are ~2x that.
        bc = self.bc2_block([i % 16 for i in range(16)], 0x001F, 0x0000, [0] * 16)
        mx, mean = self.roundtrip(BC2, DST_ETC2_RGBA, 4, 4, bc, 1)
        self.assertLessEqual(mx, 36, f'BC2: max error {mx}')
        self.assertLessEqual(mean, 18, f'BC2: mean error {mean:.2f}')

    def test_roundtrip_bc4_solid(self):
        # Solid R values: the EAC R11 encoder must reproduce a flat channel closely.
        for e0, e1 in [(200, 100), (0, 255)]:
            bc = self.bc4_block(e0, e1, [0] * 16)
            mx, mean = self.roundtrip_eac(BC4, DST_EAC_R, 4, 4, bc)
            self.assertLessEqual(mx, 8, f'solid BC4 {e0}: max error {mx}')
            self.assertLessEqual(mean, 2, f'solid BC4 {e0}: mean error {mean:.2f}')

    def test_roundtrip_bc4_gradient(self):
        # Black -> white with all eight BC4 indices: the interpolation steps must survive the transcode.
        # Observed max 8, mean 3.0; the tolerances below are ~2x that.
        bc = self.bc4_block(0, 255, [i % 8 for i in range(16)])
        mx, mean = self.roundtrip_eac(BC4, DST_EAC_R, 4, 4, bc)
        self.assertLessEqual(mx, 16, f'BC4 gradient: max error {mx}')
        self.assertLessEqual(mean, 6, f'BC4 gradient: mean error {mean:.2f}')

    def test_roundtrip_bc5_rg_ramps(self):
        # R ramps 0..255 while G ramps 255..0: both EAC channels must survive independently.
        # Observed max 13, mean 4.8; the tolerances below are ~2x that.
        bc = self.bc5_block(0, 255, [i % 8 for i in range(16)], 255, 0, [(7 - i) % 8 for i in range(16)])
        mx, mean = self.roundtrip_eac(BC5, DST_EAC_RG, 4, 4, bc)
        self.assertLessEqual(mx, 26, f'BC5: max error {mx}')
        self.assertLessEqual(mean, 10, f'BC5: mean error {mean:.2f}')

    def test_roundtrip_bc4_multi_block_and_edge(self):
        # 8x8, one solid R value per block: a wrong pitch would smear the blocks into each other.
        blocks = b''.join(self.bc4_block(e0, 100, [0] * 16) for e0 in (0, 85, 170, 255))
        mx, mean = self.roundtrip_eac(BC4, DST_EAC_R, 8, 8, blocks)
        self.assertLessEqual(mx, 8, f'8x8 BC4: max error {mx}')
        # 5x3: an edge texture (2x1 blocks); the padding texels are encoded but never sampled, so only the 5x3
        # in-bounds texels are compared.
        bc = self.bc4_block(200, 100, [0] * 16) * 2
        mx, mean = self.roundtrip_eac(BC4, DST_EAC_R, 5, 3, bc)
        self.assertLessEqual(mx, 8, f'5x3 BC4: max error {mx}')

    def test_roundtrip_multi_block_and_edge(self):
        # 8x8, one solid colour per block: a wrong pitch would smear the blocks into each other.
        blocks = b''.join(self.bc1_block(c0, 0x0000, [0] * 16)
                          for c0 in (0xF800, 0x07E0, 0x001F, 0xFFFF))
        mx, mean = self.roundtrip(BC1_RGB, DST_ETC2_RGB, 8, 8, blocks, 0)
        self.assertLessEqual(mx, 8, f'8x8 BC1: max error {mx}')
        # 5x3: an edge texture (2x1 blocks); the padding texels are encoded but never sampled, so only the 5x3
        # in-bounds texels are compared (the reference decoder clips the edge blocks, as does texcomp).
        bc = self.bc1_block(0xF800, 0x07E0, [0] * 16) * 2
        mx, mean = self.roundtrip(BC1_RGB, DST_ETC2_RGB, 5, 3, bc, 0)
        self.assertLessEqual(mx, 8, f'5x3 BC1: max error {mx}')

    def test_roundtrip_depth(self):
        # Two slices, different solid colours: the transcode walks slices, and each slice decodes back to its own colour.
        bc = self.bc1_block(0xF800, 0x07E0, [0] * 16) + self.bc1_block(0x001F, 0x0000, [0] * 16)
        rc, etc2 = self.transcode(BC1_RGB, 4, 4, 2, bc, DST_ETC2_RGB)
        self.assertEqual(rc, 0)
        self.assertEqual(len(etc2), len(bc))
        for i, want in enumerate((bytes([255, 0, 0, 255]) * 16, bytes([0, 0, 255, 255]) * 16)):
            got = self.decode_etc2(etc2[i * 8:(i + 1) * 8], 4, 4, 0)
            mx, mean = self.errors(got, want)
            self.assertLessEqual(mx, 8, f'slice {i}: max error {mx}')

    def test_roundtrip_bc7_solid(self):
        # Solid red and solid blue blocks: the ASTC encoder must reproduce a flat colour closely.
        for rgba in (bytes([255, 0, 0, 255]) * 16, bytes([0, 0, 255, 255]) * 16):
            bc = self.bc7_block(rgba)
            mx, mean = self.roundtrip_astc(BC7, 4, 4, bc)
            self.assertLessEqual(mx, 8, f'solid BC7: max error {mx}')
            self.assertLessEqual(mean, 2, f'solid BC7: mean error {mean:.2f}')

    def test_roundtrip_bc7_gradient(self):
        # Black -> white gradient and a colour ramp: the ASTC encoder must keep the steps.
        # Observed max 3, mean 0.75 (FASTEST); the tolerances below are ~5x that.
        rgba = bytes(v for i in range(16) for v in (i * 17, i * 17, i * 17, 255))
        mx, mean = self.roundtrip_astc(BC7, 4, 4, self.bc7_block(rgba))
        self.assertLessEqual(mx, 16, f'BC7 gradient: max error {mx}')
        self.assertLessEqual(mean, 5, f'BC7 gradient: mean error {mean:.2f}')
        rgba = bytes(v for i in range(16) for v in (200, 30 + i * 4, 40, 255))
        mx, mean = self.roundtrip_astc(BC7, 4, 4, self.bc7_block(rgba))
        self.assertLessEqual(mx, 16, f'BC7 colour ramp: max error {mx}')
        self.assertLessEqual(mean, 5, f'BC7 colour ramp: mean error {mean:.2f}')

    def test_roundtrip_bc7_srgb(self):
        # The sRGB variant takes the LDR_SRGB profile; the bytes must still roundtrip.
        rgba = bytes([200, 30, 40, 255]) * 16
        mx, mean = self.roundtrip_astc(BC7_SRGB, 4, 4, self.bc7_block(rgba))
        self.assertLessEqual(mx, 8, f'BC7 sRGB: max error {mx}')
        self.assertLessEqual(mean, 2, f'BC7 sRGB: mean error {mean:.2f}')

    def test_roundtrip_bc7_multi_block_and_edge(self):
        # 8x8, one solid colour per block: a wrong pitch would smear the blocks into each other.
        blocks = b''.join(self.bc7_block(bytes([r, g, b, 255]) * 16)
                          for r, g, b in ((255, 0, 0), (0, 255, 0), (0, 0, 255), (255, 255, 255)))
        mx, mean = self.roundtrip_astc(BC7, 8, 8, blocks)
        self.assertLessEqual(mx, 8, f'8x8 BC7: max error {mx}')
        # 5x3: an edge texture (2x1 blocks); the padding texels are encoded but never sampled.
        bc = self.bc7_block(bytes([255, 0, 0, 255]) * 16) * 2
        mx, mean = self.roundtrip_astc(BC7, 5, 3, bc)
        self.assertLessEqual(mx, 8, f'5x3 BC7: max error {mx}')

    def test_roundtrip_bc6h_solid(self):
        # Solid HDR colours, unsigned and signed: the ASTC HDR encoder must reproduce a flat value closely.
        # Observed max relative error 0.00 (FASTEST: solid blocks are exact); the tolerances below are ~5x the ramp error.
        # The signed case uses non-negative values: a negative texel cannot be represented in ASTC HDR at all
        # (its LNS endpoints are unsigned), so it clamps to 0 — that limitation is pinned by
        # test_roundtrip_bc6h_negative_clamps below, not hidden here.
        for signed, rgb in ((False, (0.25, 2.0, 0.5)), (False, (4.0, 1.0, 0.125)), (True, (0.5, 1.5, 0.25))):
            rgba = struct.pack('<48f', *[v for _ in range(16) for v in rgb])
            fmt = BC6H if signed else BC6H_UFLOAT
            mx, mean = self.roundtrip_astc_hdr(fmt, 4, 4, self.bc6h_block(rgba, signed))
            self.assertLessEqual(mx, 0.10, f'solid BC6H {rgb} signed={signed}: max rel error {mx:.3f}')
            self.assertLessEqual(mean, 0.05, f'solid BC6H {rgb} signed={signed}: mean rel error {mean:.3f}')

    def test_roundtrip_bc6h_negative_clamps(self):
        # ASTC HDR cannot represent a negative texel value: its LNS endpoints are unsigned
        # (texcomp's tc_astc_lns16_to_sf16 never sets a sign bit), so astcenc clamps negatives to 0.
        # This pins that documented limitation: the transcode still succeeds and the other channels survive.
        rgb = struct.pack('<48f', *[v for _ in range(16) for v in (-0.5, 1.5, 0.25)])
        bc = self.bc6h_block(rgb, True)
        rc, astc = self.transcode(BC6H, 4, 4, 1, bc, DST_ASTC_RGBA)
        self.assertEqual(rc, 0)
        self.assertEqual(len(astc), len(bc), 'transcoded size must equal the BC size (bpb preserved)')
        got = self.decode_astc_hdr(astc, 4, 4)
        want = self.decode_bc6h(BC6H, 4, 4, 1, bc)
        self.assertLess(want[0], 0, 'the reference must actually hold a negative R (else this test proves nothing)')
        for i in range(16):
            self.assertAlmostEqual(got[i * 4], 0.0, places=6, msg='negative R clamps to 0 in ASTC HDR')
            for c in (1, 2, 3):
                self.assertLessEqual(abs(got[i * 4 + c] - want[i * 4 + c]), 0.02,
                                     f'channel {c} of texel {i} must survive the clamp')

    def test_roundtrip_bc6h_ramps(self):
        # R ramps 0.25..4.0 while G stays 2.0 and B stays 0.5: the HDR range must survive the transcode.
        # Observed max relative error 0.10, mean 0.01 (FASTEST; the worst texel is the smallest value, 0.25);
        # the tolerances below are ~2x that.
        rgb = struct.pack('<48f', *[v for i in range(16) for v in (0.25 + i * 0.25, 2.0, 0.5)])
        mx, mean = self.roundtrip_astc_hdr(BC6H_UFLOAT, 4, 4, self.bc6h_block(rgb, False))
        self.assertLessEqual(mx, 0.20, f'BC6H ramp: max rel error {mx:.3f}')
        self.assertLessEqual(mean, 0.04, f'BC6H ramp: mean rel error {mean:.3f}')

    def test_roundtrip_bc6h_multi_block_and_edge(self):
        # 8x8, one solid HDR value per block: a wrong pitch would smear the blocks into each other.
        blocks = b''.join(self.bc6h_block(struct.pack('<48f', *[v for _ in range(16) for v in rgb]), False)
                          for rgb in ((0.25, 0.5, 1.0), (1.0, 2.0, 0.5), (2.0, 1.0, 4.0), (4.0, 0.25, 0.125)))
        mx, mean = self.roundtrip_astc_hdr(BC6H_UFLOAT, 8, 8, blocks)
        self.assertLessEqual(mx, 0.16, f'8x8 BC6H: max rel error {mx:.3f}')
        # 5x3: an edge texture (2x1 blocks); the padding texels are encoded but never sampled.
        bc = self.bc6h_block(struct.pack('<48f', *[v for _ in range(16) for v in (0.25, 2.0, 0.5)]), False) * 2
        mx, mean = self.roundtrip_astc_hdr(BC6H_UFLOAT, 5, 3, bc)
        self.assertLessEqual(mx, 0.16, f'5x3 BC6H: max rel error {mx:.3f}')

    # -- the fallback -----------------------------------------------------
    def test_fallback_invalid(self):
        bc = self.bc1_block(0xF800, 0x07E0, [0] * 16)
        out = C.create_string_buffer(8)
        lib = self.lib
        # Wrong destination for the format (BC1 -> ETC2 RGBA8: 16 bytes for an 8-byte format).
        self.assertEqual(lib.nvn_bc_transcode(0x41, 4, 4, 1, bc, 8, 8, 8, out, 8, 8, 8, DST_ETC2_RGBA), -1)
        # A format with no destination in Fase 1 (BC1 RGBA needs an RGB8A1 encoder).
        self.assertEqual(lib.nvn_bc_transcode(0x42, 4, 4, 1, bc, 8, 8, 8, out, 8, 8, 8, DST_ETC2_RGB), -1)
        # No destination at all.
        self.assertEqual(lib.nvn_bc_transcode(0x41, 4, 4, 1, bc, 8, 8, 8, out, 8, 8, 8, DST_NONE), -1)
        # Truncated source, destination too small, zero width, NULL source.
        self.assertEqual(lib.nvn_bc_transcode(0x41, 4, 4, 1, bc, 4, 8, 8, out, 8, 8, 8, DST_ETC2_RGB), -1)
        self.assertEqual(lib.nvn_bc_transcode(0x41, 4, 4, 1, bc, 8, 8, 8, out, 4, 8, 8, DST_ETC2_RGB), -1)
        self.assertEqual(lib.nvn_bc_transcode(0x41, 0, 4, 1, bc, 8, 8, 8, out, 8, 8, 8, DST_ETC2_RGB), -1)
        self.assertEqual(lib.nvn_bc_transcode(0x41, 4, 4, 1, None, 8, 8, 8, out, 8, 8, 8, DST_ETC2_RGB), -1)
        # A wrong destination for the format (BC1 -> ASTC RGBA: the table gives BC1 ETC2 RGB).
        self.assertEqual(lib.nvn_bc_transcode(0x41, 4, 4, 1, bc, 8, 8, 8, out, 8, 8, 8, DST_ASTC_RGBA), -1)
        # BC7/BC6H through an ETC2/EAC destination: the table gives them ASTC only.
        bc7 = self.bc7_block(bytes([255, 0, 0, 255]) * 16)
        self.assertEqual(lib.nvn_bc_transcode(0x4d, 4, 4, 1, bc7, 16, 16, 16, out, 16, 16, 16, DST_ETC2_RGBA), -1)
        bc6h = self.bc6h_block(struct.pack('<48f', *[v for _ in range(16) for v in (0.25, 2.0, 0.5)]), False)
        self.assertEqual(lib.nvn_bc_transcode(0x50, 4, 4, 1, bc6h, 16, 16, 16, out, 16, 16, 16, DST_ETC2_RGBA), -1)
        # A SNORM format with the UNORM destination: the table gives it NONE, so the transcode refuses.
        bc4 = self.bc4_block(200, 100, [0] * 16)
        self.assertEqual(lib.nvn_bc_transcode(0x4a, 4, 4, 1, bc4, 8, 8, 8, out, 8, 8, 8, DST_EAC_R), -1)
        # Wrong destinations for the format (BC4 -> ETC2 RGB, BC5 -> EAC R instead of RG).
        self.assertEqual(lib.nvn_bc_transcode(0x49, 4, 4, 1, bc4, 8, 8, 8, out, 8, 8, 8, DST_ETC2_RGB), -1)
        bc5 = self.bc5_block(0, 255, [0] * 16, 255, 0, [0] * 16)
        self.assertEqual(lib.nvn_bc_transcode(0x4b, 4, 4, 1, bc5, 16, 16, 16, out, 8, 8, 8, DST_EAC_R), -1)

    # -- the transfers (R5) and the clears (R4), structurally ------------
    def test_r4_clear_skips_transcoded(self):
        """vkCmdClearColorImage forbids compressed formats (VUID-vkCmdClearColorImage-image-00007), so clear_tex()
        must skip a transcoded image with a [RED] line instead of clearing it."""
        src = (ROOT / 'nxnative/dm/android/gfx_vk_exec_copies.inc').read_text(encoding='utf-8')
        clear = csrc.function(src, 'static void clear_tex(')
        self.assertIn('im->transcoded', clear)
        self.assertIn('VUID-vkCmdClearColorImage-image-00007', clear)
        self.assertIn('VKRED_ONCE(80', clear)

    def test_r5_transfers_see_transcoded_images(self):
        """A copy between two transcoded textures of the same format is a raw block copy (vkCmdCopyImage, both
        sides already ETC2); the blit detour through a transfer image only fires when the image's format differs
        from its vk format, which a transcoded image never does (img_new sets im->fmt = f->vk, the destination)."""
        tex = (ROOT / 'nxnative/dm/android/gfx_vk_tex.c').read_text(encoding='utf-8')
        self.assertIn('im->fmt = f->vk; im->transcoded = f->transcoded;', tex)
        copies = (ROOT / 'nxnative/dm/android/gfx_vk_exec_copies.inc').read_text(encoding='utf-8')
        t2t = csrc.function(copies, 'static void copy_t2t(')
        self.assertIn('sf->vk == df->vk', t2t)
        self.assertIn('vkCmdCopyImage(cb, s->img, VK_IMAGE_LAYOUT_GENERAL, d->img, VK_IMAGE_LAYOUT_GENERAL, 1, &r);', t2t)
        self.assertIn('if (s->fmt != sf->vk) {', t2t)
        self.assertIn('if (d->fmt != df->vk) {', t2t)
        # The blit gate asks the driver at run time and skips (with [RED]) when the format cannot blit: ETC2 cannot
        # be blitted on most drivers, so a scaled copy of a transcoded texture is skipped, never crashed.
        self.assertIn('VK_FORMAT_FEATURE_BLIT_SRC_BIT', t2t)
        self.assertIn('VK_FORMAT_FEATURE_BLIT_DST_BIT', t2t)
        # A buffer -> texture copy of a BC4/BC5 texture must transcode through the EAC destination, not skip it:
        # copy_b2t derives the destination from the image's own (EAC) format.
        b2t = csrc.function(copies, 'static void copy_b2t(')
        self.assertIn('VK_FORMAT_EAC_R11_UNORM_BLOCK', b2t)
        self.assertIn('VK_FORMAT_EAC_R11G11_UNORM_BLOCK', b2t)
        self.assertIn('NVN_TEX_DST_EAC_R', b2t)
        self.assertIn('NVN_TEX_DST_EAC_RG', b2t)
        # A buffer -> texture copy of a BC7/BC6H texture must transcode through the ASTC destination:
        # copy_b2t derives the destination from the image's own (ASTC 4x4) format.
        self.assertIn('VK_FORMAT_ASTC_4x4_UNORM_BLOCK', b2t)
        self.assertIn('VK_FORMAT_ASTC_4x4_SRGB_BLOCK', b2t)
        self.assertIn('VK_FORMAT_ASTC_4x4_SFLOAT_BLOCK', b2t)
        self.assertIn('NVN_TEX_DST_ASTC_RGBA', b2t)


if __name__ == '__main__':
    unittest.main()
