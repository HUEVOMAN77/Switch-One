// Thin C wrapper over the vendored etcpak encoder (third_party/etcpak): one 4x4 block of 16 RGBA texels in,
// one ETC2/EAC block out. The host is C; this file is the only C++ in the transcode path, and it lives with the
// encoder it wraps because build.py dispatches compiler flags by path (a .cpp in gfx/tex/ would get the C flags).
//
// etcpak wants each texel as BGRA bytes (its FindBestFit reads b, g, r, then skips the alpha byte, and its RGBA
// path takes the alpha from byte 3), while the host's RGBA is R, G, B, A. The swap is done here, per texel,
// so the nvn_transcode.h contract (RGBA in) stays encoder-agnostic: a later encoder with a different order
// only changes this file. The EAC entry points read the same BGRA texels: CompressEacR takes byte 2 (R) and
// CompressEacRg takes bytes 2 and 1 (R, G) of each texel, so the swap is exactly what they need too.
// Both EAC entry points are UNORM only (uint8 input, unsigned error minimisation in ProcessAlpha_ETC2):
// there is no SNORM EAC encoder in the vendored set, so BC4/BC5 SNORM never reach this wrapper.
#include "nvn_transcode.h"
#include "ProcessRGB.hpp"

extern "C" int dm_etc2_encode_block(enum nvn_tex_transcode_dst dst, const uint32_t *rgba, uint64_t *out) {
    if (!rgba || !out) return -1;
    uint32_t bgra[16];
    for (int i = 0; i < 16; i++) {
        const uint8_t *p = (const uint8_t *)&rgba[i];
        uint8_t *q = (uint8_t *)&bgra[i];
        q[0] = p[2]; q[1] = p[1]; q[2] = p[0]; q[3] = p[3];   // R <-> B; G and A stay
    }
    switch (dst) {
    case NVN_TEX_DST_ETC2_RGB:
        CompressEtc2Rgb(bgra, out, 1, 4, true);   // one block, width 4 texels, heuristics on
        return 0;
    case NVN_TEX_DST_ETC2_RGBA:
        CompressEtc2Rgba(bgra, out, 1, 4, true);
        return 0;
    case NVN_TEX_DST_EAC_R:
        CompressEacR(bgra, out, 1, 4);   // one 8-byte EAC R11 UNORM block; no heuristics parameter
        return 0;
    case NVN_TEX_DST_EAC_RG:
        CompressEacRg(bgra, out, 1, 4);  // two 8-byte blocks: R11 then G11, 16 bytes through out[0..1]
        return 0;
    default:
        return -1;   // ASTC/RGB8A1: no encoder wired in this phase
    }
}
