// BC -> ASTC/ETC2 block transcode: the contract and the seam.
//
// The host today has no transcoder. When a device has no BC texture
// compression, nxnative/dm/android/gfx_vk_tex.c decodes every BC texture on
// the CPU to an uncompressed image ("4 to 8 times the memory", gfx_vk_tex.c
// :130-131) with nvn_bc_decode() (nvn_bc.h: bcdec, one 4x4 block at a time).
// That is the path this item replaces: a BC block should be transcoded to
// an ASTC or ETC2 block and uploaded compressed, never decoded to RGBA.
//
// What exists here:
//   - the target choice, as a pure function (nvn_tex_transcode_target):
//     ASTC when the active driver has it, else ETC2, else off;
//   - the per-format gate (nvn_tex_transcode_format_ok): which NVN BC
//     formats a target can hold, so the caller never asks for an
//     impossible transcode (BC6H is HDR: no LDR target holds it);
//   - the transcode entry point (nvn_bc_transcode), with the exact
//     signature of nvn_bc_decode() so the call site is a drop-in.
//
// What does NOT exist yet: the transcoder itself. nvn_bc_transcode()
// returns -1 ("not available") and the caller falls back to nvn_bc_decode()
// exactly as today, so shipping this header changes no behaviour. Filling it
// in needs a real BC -> ASTC/ETC2 block transcoder (the standard one is
// Binomial's Basis Universal transcoder, which transcodes BC1/BC3/BC7 to
// ASTC and ETC2 block by block without a full decode). Hand-writing one
// here, uncompiled and untested on a phone, would be guessing at block
// layouts: that is the next step, not this one, and it must land with
// before/after measurements (frame time, RAM, port time) on a phone
// without BC, not on an Adreno.
//
// Call site (to wire when the transcoder lands): gfx_vk_tex.c, bc_decode
// (:82-96), where !V.has_bc takes the CPU path today:
//     if (getenv("DM_VK_TEX_TRANSCODE") && V.has_bc == 0) {
//         target = nvn_tex_transcode_target(V.has_astc, V.has_etc2);
//         if (target != NVN_TEX_OFF &&
//             nvn_tex_transcode_format_ok(fmt, target) &&
//             nvn_bc_transcode(fmt, w, h, d, src, ..., target) == 0)
//             upload the transcoded blocks as ASTC/ETC2;
//         else decode on CPU as today;
//     }
// The porter only records the request (DM_VK_TEX_TRANSCODE=1 in the pack's
// env.txt, per title ID, only for a game that renders with NVN); the host
// decides the target at run time from the ACTIVE driver (system or Turnip),
// which the app-side probe cannot see (it only measures the system driver).
// DM_VK_X_BC_CPU=1 keeps forcing the CPU path, as today.
//
// Format mapping (NVN format numbers are nvn_bc.h: 0x41..0x50):
//     BC1 (0x41/0x42/0x45/0x46) -> ASTC 4x4 RGBA, or ETC2 RGB8 when opaque
//         (0x41/0x45: nvn_bc_decode() forces alpha 255) / ETC2 RGBA8 with
//         1-bit alpha (0x42/0x46)
//     BC2 (0x43/0x47), BC3 (0x44/0x48) -> ASTC 4x4 RGBA, or ETC2 RGBA8
//     BC4 (0x49/0x4a, R only) -> ASTC 4x4 RGBA (R replicated), or EAC R11
//     BC5 (0x4b/0x4c, RG only) -> ASTC 4x4 RGBA (RG replicated), or EAC RG11
//     BC7 (0x4d/0x4e) -> ASTC 4x4 RGBA, or ETC2 RGBA8 (quality loss vs BC7)
//     BC6H (0x4f/0x50, HDR float) -> NO LDR target: always CPU decode
//     (ASTC HDR exists in Vulkan but the host path is LDR-only; transcoding
//     HDR to LDR would clip the range, so it stays out by design)
// Vulkan formats the host uploads the result as: ASTC 4x4
// VK_FORMAT_ASTC_4x4_UNORM_BLOCK (or _SRGB_BLOCK for sRGB sources),
// ETC2 VK_FORMAT_ETC2_R8G8B8_UNORM_BLOCK / _SRGB_BLOCK,
// VK_FORMAT_ETC2_R8G8B8A8_UNORM_BLOCK / _SRGB_BLOCK,
// EAC VK_FORMAT_EAC_R11_UNORM_BLOCK / VK_FORMAT_EAC_R11G11_UNORM_BLOCK.
// sRGB is preserved the same way nvn_bc_decode() preserves it: the image
// view does the conversion, the blocks carry the bytes.
//
// Pure C, no Vulkan headers: the host translates the target to its VkFormat.
#pragma once
#include <stddef.h>
#include <stdint.h>

// The pack's env.txt asks for the transcode (porter: phone_port.py,
// texture_env(); the app's per-game switch is GameConfig.textureTranscode).
// "1" means on; anything else (or absent) means off.
#define NVN_TEX_TRANSCODE_ENV "DM_VK_TEX_TRANSCODE"

enum nvn_tex_transcode_target {
    NVN_TEX_OFF = 0,  // no transcode: CPU decode as today
    NVN_TEX_ASTC = 1, // BC blocks -> ASTC 4x4 blocks
    NVN_TEX_ETC2 = 2, // BC blocks -> ETC2/EAC blocks
};

// The target for this device, from the ACTIVE driver's features (the host
// reads them in gfx_vk_core.c: V.has_bc, V.has_astc; ETC2 is
// ff.features.textureCompressionETC2). ASTC first: same 4x4 block as BC,
// with alpha, and the format Mali/PowerVR/Xclipse carry; ETC2 is the
// fallback. OFF when neither is there: CPU decode stays.
static inline enum nvn_tex_transcode_target
nvn_tex_transcode_target(int has_astc, int has_etc2) {
    if (has_astc) return NVN_TEX_ASTC;
    if (has_etc2) return NVN_TEX_ETC2;
    return NVN_TEX_OFF;
}

// Whether a BC format can be transcoded to a target at all. BC6H (0x4f /
// 0x50) is HDR float: no LDR target holds it, so it always decodes on CPU
// (nvn_bc_decode() to RGBA16F). Every other BC format the host decodes
// (0x41..0x4e) has an ASTC and an ETC2/EAC target; unknown formats are out.
static inline int
nvn_tex_transcode_format_ok(int format, enum nvn_tex_transcode_target target) {
    if (target == NVN_TEX_OFF) return 0;
    if (format < 0x41 || format > 0x50) return 0;
    if (format >= 0x4f) return 0; // BC6H: HDR, no LDR target
    return 1;
}

// Transcode one texture from linear BC blocks (after deswizzling, the same
// layout nvn_bc_decode() takes) to linear ASTC 4x4 or ETC2/EAC blocks.
// Pitches are bytes; slices contain ceil(height/4) block rows. Returns 0 on
// success, -1 when the transcoder is not available, the format/target pair
// is impossible, or any argument is invalid: the caller then decodes on CPU
// as today. NOT IMPLEMENTED yet: this stub only returns -1, so behaviour
// today is byte-identical to the CPU path. The real implementation replaces
// this body (same signature, same contract) and must transcode block by
// block without a full RGBA decode in between.
static inline int
nvn_bc_transcode(int format, unsigned width, unsigned height, unsigned depth,
                 const void *src, size_t src_size, size_t src_row, size_t src_slice,
                 void *dst, size_t dst_size, size_t dst_row, size_t dst_slice,
                 enum nvn_tex_transcode_target target) {
    (void)format; (void)width; (void)height; (void)depth;
    (void)src; (void)src_size; (void)src_row; (void)src_slice;
    (void)dst; (void)dst_size; (void)dst_row; (void)dst_slice;
    (void)target;
    return -1; // no transcoder in the host yet: the caller decodes on CPU
}
