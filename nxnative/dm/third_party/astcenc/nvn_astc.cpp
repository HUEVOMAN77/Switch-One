// Thin C wrapper over the vendored astcenc encoder (third_party/astcenc): one 4x4 block of 16 RGBA texels in,
// one ASTC 4x4 block out. The host is C; this file is the only C++ in the ASTC transcode path, and it lives with the
// encoder it wraps because build.py dispatches compiler flags by path (a .cpp in gfx/tex/ would get the C flags).
//
// astcenc takes RGBA bytes in order (no BGRA swap, unlike etcpak's nvn_etc2.cpp) and, for BC6H, half floats
// directly: the decoded RGBA16F texels go straight into an ASTCENC_TYPE_F16 image, with no half-to-float
// conversion. One context per profile is cached (LDR, LDR_SRGB, HDR): context allocation is expensive and the
// upload path encodes one block at a time, so the contexts are created lazily once and reused for every block
// after that. A single thread encodes (thread_count=1), as the upload path does; the contexts are not shared
// across threads. The preset is ASTCENC_PRE_FASTEST: the benchmark in tests/bench_bc_astc.py measures it, and
// the design note (docs/BC_TRANSCODE_DESIGN.md section 8) records what the host numbers mean on a phone.
// Known limitation of the ASTC HDR format, not of this wrapper: it cannot represent a negative texel value
// (its LNS endpoints are unsigned), so astcenc clamps negative texels to 0. A BC6H SFLOAT block with a
// negative texel loses that value; the other channels survive exactly.
#include "nvn_transcode.h"
#include "astcenc.h"
#include <string.h>

// One cached context per profile, created on first use. NULL until created, and NULL again if creation failed
// (the wrapper then returns -1 and the caller decodes on the CPU).
static struct astcenc_context *astc_ctx(int profile) {
    static struct astcenc_context *ctx[3];
    int i = profile == ASTCENC_PRF_LDR_SRGB ? 1 : profile == ASTCENC_PRF_HDR ? 2 : 0;
    if (ctx[i]) return ctx[i];
    struct astcenc_config cfg;
    if (astcenc_config_init((astcenc_profile)profile, 4, 4, 1, ASTCENC_PRE_FASTEST, 0, &cfg)) return NULL;
    if (astcenc_context_alloc(&cfg, 1, &ctx[i], NULL)) { ctx[i] = NULL; return NULL; }
    return ctx[i];
}

extern "C" int dm_astc_encode_block_ldr(enum nvn_tex_transcode_dst dst, int srgb, const uint32_t *rgba, uint64_t *out) {
    if (dst != NVN_TEX_DST_ASTC_RGBA || !rgba || !out) return -1;
    struct astcenc_context *ctx = astc_ctx(srgb ? ASTCENC_PRF_LDR_SRGB : ASTCENC_PRF_LDR);
    if (!ctx) return -1;
    struct astcenc_image img;
    memset(&img, 0, sizeof img);
    img.dim_x = 4; img.dim_y = 4; img.dim_z = 1; img.data_type = ASTCENC_TYPE_U8;
    uint8_t *rows[1] = { (uint8_t *)rgba };   // astcenc reads the texels; it does not write them
    img.data = (void **)rows;   // row_stride 0: tightly packed, 4 texels of 4 bytes a row
    struct astcenc_swizzle sw = { ASTCENC_SWZ_R, ASTCENC_SWZ_G, ASTCENC_SWZ_B, ASTCENC_SWZ_A };
    return astcenc_compress_image(ctx, &img, &sw, (uint8_t *)out, 16, 0) ? -1 : 0;
}

extern "C" int dm_astc_encode_block_hdr(enum nvn_tex_transcode_dst dst, const uint16_t *rgba16f, uint64_t *out) {
    if (dst != NVN_TEX_DST_ASTC_RGBA || !rgba16f || !out) return -1;
    struct astcenc_context *ctx = astc_ctx(ASTCENC_PRF_HDR);
    if (!ctx) return -1;
    struct astcenc_image img;
    memset(&img, 0, sizeof img);
    img.dim_x = 4; img.dim_y = 4; img.dim_z = 1; img.data_type = ASTCENC_TYPE_F16;
    uint16_t *rows[1] = { (uint16_t *)rgba16f };   // astcenc reads the half floats; it does not write them
    img.data = (void **)rows;   // row_stride 0: tightly packed, 4 texels of 8 bytes a row
    struct astcenc_swizzle sw = { ASTCENC_SWZ_R, ASTCENC_SWZ_G, ASTCENC_SWZ_B, ASTCENC_SWZ_A };
    return astcenc_compress_image(ctx, &img, &sw, (uint8_t *)out, 16, 0) ? -1 : 0;
}
