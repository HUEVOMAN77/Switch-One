// BC -> ETC2/EAC/ASTC block transcode: the contract and the seam.
//
// The host today has no transcoder. When a device has no BC texture
// compression, nxnative/dm/android/gfx_vk_tex.c decodes every BC texture on
// the CPU to an uncompressed image ("4 to 8 times the memory", gfx_vk_tex.c
// :130-131) with nvn_bc_decode() (nvn_bc.h: bcdec, one 4x4 block at a time).
// That is the path this item replaces: a BC block should be transcoded to
// an ETC2/EAC block and uploaded compressed, never decoded to RGBA.
//
// What exists here (Fase 1):
//   - the destination choice, as a pure function
//     (nvn_tex_transcode_dst): which ETC2/EAC/ASTC block a BC format goes
//     to on this device, chosen PER FORMAT so the destination keeps the
//     source's bytes per block (docs/BC_TRANSCODE_DESIGN.md section 4).
//     The old "ASTC first for everything" rule is gone: it broke drawing
//     into 8-byte BC textures (BC1/BC4/BC5), whose stand-in views need the
//     same block size (gfx_vk_tex.c bc_standin_ok / block_view).
//   - the transcode entry point (nvn_bc_transcode), with the same shape as
//     nvn_bc_decode() plus the destination, so the call site is a drop-in.
//     It is defined in nvn_transcode.c and calls the vendored encoder
//     through dm_etc2_encode_block() below.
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
//   - BC7 (0x4d/0x4e) -> ASTC 4x4: Fase 3 (astcenc).
//   - BC6H (0x4f/0x50) is HDR float: no LDR target holds it, so it always
//     decodes on CPU (nvn_bc_decode() to RGBA16F).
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
//     BC7 (0x4d/0x4e)               -> none (ASTC 4x4, Fase 3)
//     BC6H (0x4f/0x50, HDR float)   -> none, always CPU decode
// Vulkan formats the host uploads the result as: ETC2
// VK_FORMAT_ETC2_R8G8B8_UNORM_BLOCK / _SRGB_BLOCK,
// VK_FORMAT_ETC2_R8G8B8A8_UNORM_BLOCK / _SRGB_BLOCK,
// EAC VK_FORMAT_EAC_R11_UNORM_BLOCK / VK_FORMAT_EAC_R11G11_UNORM_BLOCK.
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
// when the format is not BC at all (BC6H: HDR, no LDR target).
static inline enum nvn_tex_transcode_dst
nvn_tex_transcode_dst(int format, int has_astc, int has_etc2) {
    (void)has_astc; // Fase 2 has no ASTC encoder: ETC2/EAC is the only target.
                    // Fase 3 revisits this for the 16-byte formats.
    if (!has_etc2) return NVN_TEX_DST_NONE;
    switch (format) {
    case 0x41: case 0x45: return NVN_TEX_DST_ETC2_RGB;  // BC1 RGB, 8 bytes
    case 0x43: case 0x47: return NVN_TEX_DST_ETC2_RGBA; // BC2, 16 bytes (same path as BC3)
    case 0x44: case 0x48: return NVN_TEX_DST_ETC2_RGBA; // BC3, 16 bytes
    case 0x49: return NVN_TEX_DST_EAC_R;   // BC4 UNORM, 8 bytes
    case 0x4b: return NVN_TEX_DST_EAC_RG;  // BC5 UNORM, 16 bytes
    default: return NVN_TEX_DST_NONE; // BC1 RGBA (needs RGB8A1), BC4/BC5 SNORM (needs EAC SNORM), BC7, BC6H, non-BC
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
#ifdef __cplusplus
}
#endif
