// BC -> ETC2/EAC transcoding. Input is linear BC blocks after deswizzling, not Tegra storage.
// One BC block is decoded to 16 RGBA texels on the stack and then encoded to one destination block:
// there is no full-image RGBA decode, and the staging buffer never holds a decoded image.
#include "nvn_transcode.h"
#include "nvn_transcode_cache.h"
#include "nvn_bc.h"
#include <stddef.h>
#include <stdint.h>
#include <string.h>

int nvn_bc_transcode(int format, unsigned width, unsigned height, unsigned depth,
                     const void *src, size_t src_size, size_t src_row, size_t src_slice,
                     void *dst, size_t dst_size, size_t dst_row, size_t dst_slice,
                     enum nvn_tex_transcode_dst dst_fmt) {
    // The destination must be the one the table gives for this format on a device with ETC2 or with ASTC: a caller
    // that mixes formats and destinations would write blocks the image's format does not describe. (The table's
    // ETC2 branch is the canonical mapping for the ETC2/EAC formats, its ASTC branch for BC7/BC6H.)
    if (nvn_tex_transcode_dst(format, 0, 1) != dst_fmt && nvn_tex_transcode_dst(format, 1, 0) != dst_fmt) return -1;
    unsigned src_bpb = nvn_bc_block_size(format);
    int dst_bpb = nvn_tex_transcode_dst_bpb(dst_fmt);
    if (!src_bpb || !dst_bpb) return -1;
    if (!width || !height || !depth || !src || !dst) return -1;
    // Pitches are bytes; slices contain ceil(height/4) block rows. A pitch smaller than one block, a slice smaller
    // than one block row, or a buffer that cannot hold the blocks is truncated input, as in nvn_bc_decode().
    unsigned cols = (width + 3) / 4, rows = (height + 3) / 4;
    if (!cols || !rows) return -1;
    if (src_row < src_bpb || dst_row < (size_t)dst_bpb) return -1;
    if (rows > SIZE_MAX / src_row || src_slice < src_row * rows) return -1;
    if (rows > SIZE_MAX / dst_row || dst_slice < dst_row * rows) return -1;
    if (depth > SIZE_MAX / src_slice || src_size < src_slice * depth) return -1;
    if (depth > SIZE_MAX / dst_slice || dst_size < dst_slice * depth) return -1;
    // Fase 4: the whole-texture cache. A hit fills dst from disk and the
    // encode below never runs; a miss encodes as before and the result is
    // stored (best-effort) once the whole texture succeeded. With the cache
    // off, corrupt or full, this is a no-op and the bytes are byte-identical
    // to an uncached encode (the cache never changes the fallback: a -1
    // still means CPU decode, as before).
    if (nvn_tex_cache_lookup(format, width, height, depth, src, src_size, src_row, src_slice,
                             dst, dst_size, dst_row, dst_slice, dst_fmt)) return 0;
    const uint8_t *s = (const uint8_t *)src;
    uint8_t *d = (uint8_t *)dst;
    // BC1/BC2/BC3 decode 4 bytes per texel, so the decoded block already is the 16 RGBA texels the encoder
    // wrapper takes. BC4/BC5 decode 1 or 2 bytes per texel (nvn_bc_pixel_size): those bytes land at stride 16
    // in a 64-byte buffer, not as 16 RGBA texels, so they are decoded into a tight 4x4 scratch and repacked
    // (R, and G for BC5) into the RGBA texels; B and A are unused by the EAC encoder. BC6H decodes 8 bytes
    // per texel (RGBA16F): its 128 bytes go straight to the ASTC HDR encoder, with no repack and no
    // half-to-float conversion.
    unsigned pixel = nvn_bc_pixel_size(format);
    for (unsigned z = 0; z < depth; z++) {
        for (unsigned y = 0; y < rows; y++) {
            for (unsigned x = 0; x < cols; x++) {
                const uint8_t *src_block = s + (size_t)z * src_slice + (size_t)y * src_row + (size_t)x * src_bpb;
                uint8_t *dst_block = d + (size_t)z * dst_slice + (size_t)y * dst_row + (size_t)x * dst_bpb;
                uint32_t rgba[16];
                uint16_t rgba16f[16 * 4];   // BC6H only: 16 RGBA16F texels (alpha decoded as 1.0)
                // The whole 4x4 block is decoded, edge blocks included: the padding texels are never sampled, so
                // they are encoded as-is instead of being clipped away.
                if (pixel == 4) {
                    if (nvn_bc_decode(format, 4, 4, 1, src_block, src_bpb, src_bpb, src_bpb, rgba, sizeof rgba, 16, sizeof rgba)) return -1;
                } else if (pixel == 8) {
                    if (nvn_bc_decode(format, 4, 4, 1, src_block, src_bpb, src_bpb, src_bpb, rgba16f, sizeof rgba16f, 32, sizeof rgba16f)) return -1;
                } else {
                    uint8_t px[16 * 2];   // 16 texels x at most 2 bytes (BC5); BC4 uses the first byte of each pair
                    if (nvn_bc_decode(format, 4, 4, 1, src_block, src_bpb, src_bpb, src_bpb, px, sizeof px, 4 * pixel, 16 * pixel)) return -1;
                    for (unsigned i = 0; i < 16; i++)
                        rgba[i] = (uint32_t)px[i * pixel] | ((uint32_t)(pixel == 2 ? px[i * pixel + 1] : 0) << 8) | (255u << 24);
                }
                uint64_t out[2];   // the largest destination block is 16 bytes; the encoder writes through this, never the caller's buffer
                if (dst_fmt == NVN_TEX_DST_ASTC_RGBA) {
                    // BC7 (sRGB takes the LDR_SRGB profile) and BC6H (HDR): astcenc, one block at a time.
                    if (pixel == 8) { if (dm_astc_encode_block_hdr(dst_fmt, rgba16f, out)) return -1; }
                    else if (dm_astc_encode_block_ldr(dst_fmt, format == 0x4e, rgba, out)) return -1;
                } else if (dm_etc2_encode_block(dst_fmt, rgba, out)) return -1;
                memcpy(dst_block, out, (size_t)dst_bpb);
            }
        }
    }
    // The whole texture encoded: store it (best-effort; a store failure
    // never fails the upload, the bytes are already in dst).
    nvn_tex_cache_store(format, width, height, depth, src, src_size, src_row, src_slice,
                        dst, dst_size, dst_row, dst_slice, dst_fmt);
    return 0;
}
