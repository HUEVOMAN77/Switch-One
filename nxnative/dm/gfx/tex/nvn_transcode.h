// BC -> ETC2/EAC/ASTC block transcode: the contract and the seam.
//
// The host transcodes BC textures on devices without BC texture
// compression (Fases 1-4 of the transcode mission): when the pack asks for
// it (DM_VK_TEX_TRANSCODE=1 in env.txt) and the device has no BC,
// nxnative/dm/android/gfx_vk_tex.c transcodes every BC texture to its
// destination format at upload instead of decoding it on the CPU to an
// uncompressed image ("4 to 8 times the memory", gfx_vk_tex.c :130-131).
// The CPU decode (nvn_bc_decode(), nvn_bc.h: bcdec, one 4x4 block at a
// time) stays as the fallback for formats with no destination and when the
// setting is off, and DM_VK_X_BC_CPU=1 still forces it.
//
// What exists here (Fases 1-4):
//   - the destination choice, as a pure function
//     (nvn_tex_transcode_dst): which ETC2/EAC/ASTC block a BC format goes
//     to on this device, chosen PER FORMAT so the destination keeps the
//     source's bytes per block (docs/BC_TRANSCODE_DESIGN.md section 4).
//     The old "ASTC first for everything" rule is gone: it broke drawing
//     into 8-byte BC textures (BC1/BC4/BC5), whose stand-in views need the
//     same block size (gfx_vk_tex.c bc_standin_ok / block_view).
//   - the transcode entry point (nvn_bc_transcode), with the same shape as
//     nvn_bc_decode() plus the destination, so the call site is a drop-in.
//     It is defined in nvn_transcode.c and calls the vendored encoders
//     through dm_etc2_encode_block() and dm_astc_encode_block_*() below.
//     Since Fase 4 it consults the whole-texture disk cache first
//     (nvn_transcode_cache.h).
//
// Per-block flow (honest note, Fase 1): no candidate encoder transcodes
// BC endpoints straight to ETC2 endpoints. Each 4x4 block is decoded with
// bcdec to 16 RGBA texels on the stack and re-encoded by the vendored
// encoder (etcpak). What the design avoids is a full-image RGBA buffer:
// the intermediate is 16 pixels per block, never the whole texture.
// (The Fase 0 stub said "without a full decode"; that meant without a
// full-image RGBA decode, and this header now says so plainly.)
//
// Fase 1 scope: BC1 RGB (0x41/0x45) -> ETC2 RGB (8 bytes) and BC3
// (0x44/0x48) -> ETC2 RGBA8 (16 bytes). Fase 2 adds: BC2 (0x43/0x47) ->
// ETC2 RGBA8 (same path as BC3), BC4 UNORM (0x49) -> EAC R11 (8 bytes)
// and BC5 UNORM (0x4b) -> EAC RG11 (16 bytes), both through etcpak's
// CompressEacR/CompressEacRg. Everything else decodes on the CPU:
//   - BC1 RGBA (0x42/0x46, 1-bit alpha) has no bpb-preserving ETC2 target
//     in etcpak: ETC2 RGBA8 is 16 bytes (breaks the block size) and ETC2
//     RGB would drop the alpha. It needs an ETC2 RGB8A1 encoder: deferred,
//     no such encoder in the vendored set (the Fase 1 note said "Fase 2";
//     this phase does not add it).
//   - BC4/BC5 SNORM (0x4a/0x4c) stay on the CPU decode: etcpak's EAC
//     encoder takes uint8 input and minimises unsigned error
//     (ProcessAlpha_ETC2, unsigned min/max), so it can only emit EAC R11 /
//     RG11 UNORM. A SNORM texel fed to it would sample as UNORM, which is
//     wrong; an EAC SNORM encoder is Fase 3+ debt, not this phase.
//   - BC7 (0x4d/0x4e) -> ASTC 4x4: Fase 3 (astcenc). BC7 UNORM takes the
//     LDR profile, BC7 SRGB the LDR_SRGB profile.
//   - BC6H (0x4f/0x50) -> ASTC 4x4 HDR: Fase 3 (astcenc, profile HDR). The
//     table returns ASTC for it whenever the device has ASTC; the gate in
//     gfx_vk_tex.c (tex_transcode_dst_for) additionally requires
//     textureCompressionASTC_HDR (V.has_astc_hdr), so on a device with LDR
//     ASTC only, BC6H stays on the CPU decode (nvn_bc_decode() to RGBA16F).
//     Known limitation of the format, not of the wrapper: ASTC HDR cannot
//     represent a negative texel value (its LNS endpoints are unsigned), so
//     astcenc clamps negative texels to 0. BC6H SFLOAT textures with negative
//     texels lose those values; in practice negatives in game HDR content
//     are rare and small, and the other channels survive exactly.
//
// Call sites (wired in Fase 1): gfx_vk_tex.c, vk_fmt() (the gate: setting
// on, no BC on the device, destination supported) and pkg_upload_() /
// copy_b2t() (the upload and the buffer->texture copy, which call
// nvn_bc_transcode() after deswizzling). The porter only records the
// request (DM_VK_TEX_TRANSCODE=1 in the pack's env.txt, per title ID,
// only for a game that renders with NVN); the host decides the target at
// run time from the ACTIVE driver (system or Turnip), which the app-side
// probe cannot see (it only measures the system driver).
// DM_VK_X_BC_CPU=1 keeps forcing the CPU path, as today.
//
// Format mapping (NVN format numbers are nvn_bc.h: 0x41..0x50; the bytes
// per block below are nvn_fmt_bpb()'s, not the Fase 0 note's: BC5 is 16
// bytes per block, not 8, and EAC RG11 is 16, not 8):
//     BC1 RGB (0x41/0x45)           -> ETC2 RGB8, 8 bytes
//     BC1 RGBA (0x42/0x46)          -> none (needs RGB8A1, deferred)
//     BC2 (0x43/0x47)               -> ETC2 RGBA8, 16 bytes (Fase 2)
//     BC3 (0x44/0x48)               -> ETC2 RGBA8, 16 bytes
//     BC4 UNORM (0x49, R only)     -> EAC R11, 8 bytes (Fase 2)
//     BC4 SNORM (0x4a, R only)     -> none (EAC SNORM needs its own encoder)
//     BC5 UNORM (0x4b, RG only)    -> EAC RG11, 16 bytes (Fase 2)
//     BC5 SNORM (0x4c, RG only)    -> none (EAC SNORM needs its own encoder)
//     BC7 (0x4d/0x4e)               -> ASTC 4x4 RGBA, 16 bytes (Fase 3; sRGB takes the LDR_SRGB profile)
//     BC6H (0x4f/0x50, HDR float)   -> ASTC 4x4 HDR, 16 bytes (Fase 3; the gate additionally requires textureCompressionASTC_HDR)
// Vulkan formats the host uploads the result as: ETC2
// VK_FORMAT_ETC2_R8G8B8_UNORM_BLOCK / _SRGB_BLOCK,
// VK_FORMAT_ETC2_R8G8B8A8_UNORM_BLOCK / _SRGB_BLOCK,
// EAC VK_FORMAT_EAC_R11_UNORM_BLOCK / VK_FORMAT_EAC_R11G11_UNORM_BLOCK,
// ASTC VK_FORMAT_ASTC_4x4_UNORM_BLOCK / _SRGB_BLOCK / _SFLOAT_BLOCK.
// sRGB is preserved the same way nvn_bc_decode() preserves it: the image
// view does the conversion, the blocks carry the bytes.
//
// Pure C, no Vulkan headers: the host translates the destination to its
// VkFormat.
#pragma once
#include <stddef.h>
#include <stdint.h>

// The pack's env.txt asks for the transcode (porter: phone_port.py,
// texture_env(); the app's per-game switch is GameConfig.textureTranscode).
// "1" means on; anything else (or absent) means off.
#define NVN_TEX_TRANSCODE_ENV "DM_VK_TEX_TRANSCODE"

enum nvn_tex_transcode_dst {
    NVN_TEX_DST_NONE = 0,  // no transcode: CPU decode as today
    NVN_TEX_DST_ETC2_RGB,  // BC blocks -> ETC2 RGB8 blocks, 8 bytes each
    NVN_TEX_DST_ETC2_RGB_A1, // BC blocks -> ETC2 RGB8A1 blocks, 8 bytes each (deferred: no encoder)
    NVN_TEX_DST_ETC2_RGBA, // BC blocks -> ETC2 RGBA8 blocks, 16 bytes each
    NVN_TEX_DST_EAC_R,    // BC blocks -> EAC R11 UNORM blocks, 8 bytes each (Fase 2; SNORM stays CPU)
    NVN_TEX_DST_EAC_RG,   // BC blocks -> EAC RG11 UNORM blocks, 16 bytes each (Fase 2; SNORM stays CPU)
    NVN_TEX_DST_ASTC_RGBA, // BC blocks -> ASTC 4x4 RGBA blocks, 16 bytes each (Fase 3)
};

// Bytes per block of a destination (0 when there is none).
static inline int
nvn_tex_transcode_dst_bpb(enum nvn_tex_transcode_dst dst) {
    switch (dst) {
    case NVN_TEX_DST_ETC2_RGB: case NVN_TEX_DST_ETC2_RGB_A1: case NVN_TEX_DST_EAC_R: return 8;
    case NVN_TEX_DST_ETC2_RGBA: case NVN_TEX_DST_EAC_RG: case NVN_TEX_DST_ASTC_RGBA: return 16;
    default: return 0;
    }
}

// The destination for one BC format on this device, from the ACTIVE
// driver's features (the host reads them in gfx_vk_core.c: V.has_bc,
// V.has_astc, V.has_etc2). Chosen per format so the destination keeps the
// source's bytes per block: ETC2/EAC for the 8-byte formats, ASTC for the
// 16-byte ones where it is the quality choice. NONE when the format has no
// destination in this phase, when the device has neither ETC2 nor ASTC, or
// when the format is not BC at all. BC6H returns ASTC here whenever the
// device has ASTC; the gate (gfx_vk_tex.c tex_transcode_dst_for) additionally
// requires textureCompressionASTC_HDR for it, so this table alone does not
// promise an HDR path.
static inline enum nvn_tex_transcode_dst
nvn_tex_transcode_dst(int format, int has_astc, int has_etc2) {
    if (has_astc) {
        switch (format) {
        case 0x4d: case 0x4e: return NVN_TEX_DST_ASTC_RGBA; // BC7, 16 bytes (Fase 3)
        case 0x4f: case 0x50: return NVN_TEX_DST_ASTC_RGBA; // BC6H, 16 bytes (Fase 3; HDR, gate-checked)
        default: break;
        }
    }
    if (!has_etc2) return NVN_TEX_DST_NONE;
    switch (format) {
    case 0x41: case 0x45: return NVN_TEX_DST_ETC2_RGB;  // BC1 RGB, 8 bytes
    case 0x43: case 0x47: return NVN_TEX_DST_ETC2_RGBA; // BC2, 16 bytes (same path as BC3)
    case 0x44: case 0x48: return NVN_TEX_DST_ETC2_RGBA; // BC3, 16 bytes
    case 0x49: return NVN_TEX_DST_EAC_R;   // BC4 UNORM, 8 bytes
    case 0x4b: return NVN_TEX_DST_EAC_RG;  // BC5 UNORM, 16 bytes
    default: return NVN_TEX_DST_NONE; // BC1 RGBA (needs RGB8A1), BC4/BC5 SNORM (needs EAC SNORM), non-BC
    }
}

// Transcode one texture from linear BC blocks (after deswizzling, the same
// layout nvn_bc_decode() takes) to linear ETC2/EAC/ASTC blocks.
// Pitches are bytes; slices contain ceil(height/4) block rows. Returns 0 on
// success, -1 when the format/destination pair is impossible, the encoder
// is not available for it, or any argument is invalid: the caller then
// decodes on CPU as today (vk_fmt() falls back before the image exists;
// mid-upload a -1 only skips the rest of that texture, see gfx_vk_tex.c).
// Per block the BC data is decoded to 16 RGBA texels on the stack and
// re-encoded; there is no full-image RGBA buffer.
// Fase 4: before encoding, the whole-texture cache (nvn_transcode_cache.h)
// is consulted (key: content + format + destination + dimensions); a hit
// fills dst from disk, a miss encodes and stores the result. The cached
// bytes are identical to a fresh encode, so a hit is indistinguishable
// from one except in time.
int nvn_bc_transcode(int format, unsigned width, unsigned height, unsigned depth,
                     const void *src, size_t src_size, size_t src_row, size_t src_slice,
                     void *dst, size_t dst_size, size_t dst_row, size_t dst_slice,
                     enum nvn_tex_transcode_dst dst_fmt);

// One 4x4 block through the vendored encoder: 16 RGBA texels (bytes R, G,
// B, A per texel, row-major) in, one ETC2/EAC block out (8 or 16 bytes, see
// nvn_tex_transcode_dst_bpb). Defined by the C++ wrapper over the vendored
// encoder (nvn_etc2.cpp); returns 0 on success, -1 when the destination
// has no encoder wired in this phase.
#ifdef __cplusplus
extern "C" {
#endif
int dm_etc2_encode_block(enum nvn_tex_transcode_dst dst, const uint32_t *rgba, uint64_t *out);
// One 4x4 block through the vendored ASTC encoder (nvn_astc.cpp, astcenc):
// 16 RGBA texels (bytes R, G, B, A per texel, row-major) in, one ASTC 4x4
// LDR block out (16 bytes). srgb picks the LDR_SRGB profile (BC7 SRGB);
// UNORM takes the LDR profile. Defined by the C++ wrapper over the vendored
// encoder; returns 0 on success, -1 when the destination has no ASTC encoder
// wired in this phase.
int dm_astc_encode_block_ldr(enum nvn_tex_transcode_dst dst, int srgb, const uint32_t *rgba, uint64_t *out);
// One 4x4 block through the vendored ASTC encoder (nvn_astc.cpp, astcenc):
// 16 RGBA16F texels (half floats R, G, B, A per texel, row-major, the alpha
// decoded from BC6H as 1.0) in, one ASTC 4x4 HDR block out (16 bytes).
// Returns 0 on success, -1 when the destination has no ASTC HDR encoder
// wired in this phase.
int dm_astc_encode_block_hdr(enum nvn_tex_transcode_dst dst, const uint16_t *rgba16f, uint64_t *out);
#ifdef __cplusplus
}
#endif
