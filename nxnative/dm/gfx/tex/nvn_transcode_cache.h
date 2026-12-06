// BC transcode cache (Fase 4): a whole texture's transcoded blocks, on disk.
//
// The encode dominates the transcode (Fase 3 benchmark, host: BC7 4.5
// us/block, BC6H 22.6 us/block; a 1024x1024 BC6H texture costs ~1.5 s),
// and it is paid on every upload. This cache pays it once: the first
// upload of a texture encodes and stores the destination blocks; later
// uploads of the same content load them from disk. The gate of the phase
// is that the cache amortises the cold encode on the second boot.
//
// Key: SHA-256 over (format, destination, width, height, depth) + the
// source blocks in z/y/x order, compact (no pitches), so the same texture
// uploaded with a different pitch hits the same entry. One file per entry
// in $DM_ROOT/tex_transcode_cache/, named from the first 16 hex digits of
// the key digest; the header carries the full digests, so a name collision
// can only cause a miss, never wrong bytes. Writes are atomic
// (<name>.tmp + fsync + rename, the pipeline cache's pattern); a corrupt,
// truncated or version-mismatched file is a miss (and is removed,
// best-effort). The cache never fails an upload: any I/O error, a missing
// directory or a full disk just means "encode as today".
//
// The kill-switch is DM_VK_NOPCACHE (settings.tsv): set, the cache is
// entirely off (no lookup, no store), exactly like the pipeline cache.
// Without DM_ROOT (or when the directory cannot be created) the cache is
// off too. Tests set the directory with nvn_tex_cache_set_dir().
//
// No payload is ever held in RAM: a hit always reads the file. The total
// size is tracked in memory (one lazy scan, then incremental); stores
// evict the oldest entries by mtime past a 256 MB cap (the pipeline
// cache's PCACHE_MAX_BYTES), with bounded work per store.
//
// Encoder version: NVN_TEX_CACHE_ENC_VER covers the encoders and the
// encode path as they stand in Fase 4 (etcpak + astcenc 6.0.0 + wrappers).
// Any change to an encoder or to the encode path must bump it, or stale
// entries would serve bytes the new encoder would not produce.
#pragma once
#include <stddef.h>
#include <stdint.h>
#include "nvn_transcode.h"

#define NVN_TEX_CACHE_SCHEMA 1
#define NVN_TEX_CACHE_ENC_VER 1
#define NVN_TEX_CACHE_MAGIC "DMTC1"
#define NVN_TEX_CACHE_MAX_BYTES (256u * 1024u * 1024u)
#define NVN_TEX_CACHE_MAX_ENTRY_BYTES (64u * 1024u * 1024u)

// One entry's header, fixed size, native byte order (the file is only
// ever read back on the device that wrote it, like the pipeline cache).
typedef struct {
    char magic[8];              // "DMTC1\0\0\0"
    uint32_t schema;            // NVN_TEX_CACHE_SCHEMA
    uint32_t enc_ver;           // NVN_TEX_CACHE_ENC_VER
    uint32_t format;            // NVN format (0x41..0x50)
    uint32_t dst_fmt;           // enum nvn_tex_transcode_dst
    uint32_t width, height, depth;
    uint32_t payload_bytes;     // compact destination blocks
    uint8_t origin_digest[32];  // SHA-256 of (header fields + compact source blocks)
    uint8_t payload_digest[32]; // SHA-256 of the compact payload blocks
} nvn_tex_cache_header_t;
_Static_assert(sizeof(nvn_tex_cache_header_t) == 104, "cache header must be 104 bytes");

// Test hooks. set_dir(NULL or "") disables the cache (the directory is
// resolved lazily, so a later set_dir takes effect on the next use).
// set_max_bytes(0) restores the default cap. stats() reads the cumulative
// counters (hits, misses, stores); a miss is counted only when a lookup
// was actually attempted with the cache on.
void nvn_tex_cache_set_dir(const char *dir);
void nvn_tex_cache_set_max_bytes(size_t max_bytes);
void nvn_tex_cache_stats(unsigned long *hits, unsigned long *misses, unsigned long *stores);

// Whole-texture lookup: 1 on hit (dst filled with the cached blocks,
// scattered with its pitches), 0 on miss or when the cache is off.
// Geometry is validated like nvn_bc_transcode(): invalid arguments are
// a miss, never a crash.
int nvn_tex_cache_lookup(int format, unsigned width, unsigned height, unsigned depth,
                         const void *src, size_t src_size, size_t src_row, size_t src_slice,
                         void *dst, size_t dst_size, size_t dst_row, size_t dst_slice,
                         enum nvn_tex_transcode_dst dst_fmt);

// Whole-texture store after a successful encode: best-effort, never
// fails the upload (any failure is silent). Only call after the encode
// succeeded for the whole texture; a partial destination is never stored.
void nvn_tex_cache_store(int format, unsigned width, unsigned height, unsigned depth,
                         const void *src, size_t src_size, size_t src_row, size_t src_slice,
                         const void *dst, size_t dst_size, size_t dst_row, size_t dst_slice,
                         enum nvn_tex_transcode_dst dst_fmt);
