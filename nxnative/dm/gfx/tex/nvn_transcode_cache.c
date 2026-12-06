// BC transcode cache (Fase 4): see nvn_transcode_cache.h.
#include "nvn_transcode_cache.h"
#include "nvn_bc.h"
#include <CommonCrypto/CommonDigest.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>
#ifdef _WIN32
#include <io.h>   // _commit (MinGW has no fsync; mkdir takes one argument)
#endif

// Create one directory level. MinGW's mkdir() takes one argument (no
// mode), so the mode is POSIX-only.
static int make_dir(const char *path) {
#ifdef _WIN32
    return mkdir(path);
#else
    return mkdir(path, 0755);
#endif
}

// Flush a file's buffers to disk: fsync on POSIX, _commit on Windows.
static int flush_file(FILE *f) {
#ifdef _WIN32
    return _commit(fileno(f));
#else
    return fsync(fileno(f));
#endif
}

#define NVN_TEX_CACHE_MAX_EVICT_PER_STORE 128
#define NVN_TEX_CACHE_DIR_NAME "tex_transcode_cache"

static pthread_mutex_t g_cache_lock = PTHREAD_MUTEX_INITIALIZER;
static char g_cache_dir[1024];
static int g_cache_dir_done;      // the directory was resolved (usable or not)
static char g_test_dir[1024];     // set by nvn_tex_cache_set_dir(); empty = unset
static size_t g_cache_max_bytes = NVN_TEX_CACHE_MAX_BYTES;
static size_t g_cache_total;      // bytes of entries on disk (one lazy scan, then incremental)
static int g_cache_scanned;       // the total was scanned once
static unsigned long g_hits, g_misses, g_stores;

void nvn_tex_cache_set_dir(const char *dir) {
    pthread_mutex_lock(&g_cache_lock);
    if (dir && dir[0]) {
        snprintf(g_test_dir, sizeof g_test_dir, "%s", dir);
    } else {
        g_test_dir[0] = 0;
    }
    g_cache_dir_done = 0;   // resolve again on the next use
    g_cache_scanned = 0;
    g_cache_total = 0;
    pthread_mutex_unlock(&g_cache_lock);
}

void nvn_tex_cache_set_max_bytes(size_t max_bytes) {
    pthread_mutex_lock(&g_cache_lock);
    g_cache_max_bytes = max_bytes ? max_bytes : NVN_TEX_CACHE_MAX_BYTES;
    pthread_mutex_unlock(&g_cache_lock);
}

void nvn_tex_cache_stats(unsigned long *hits, unsigned long *misses, unsigned long *stores) {
    pthread_mutex_lock(&g_cache_lock);
    if (hits) *hits = g_hits;
    if (misses) *misses = g_misses;
    if (stores) *stores = g_stores;
    pthread_mutex_unlock(&g_cache_lock);
}

// Geometry in the same terms as nvn_bc_transcode(): pitches are bytes,
// slices hold ceil(height/4) block rows, buffers hold the blocks.
static int geom_ok(int format, unsigned width, unsigned height, unsigned depth,
                   size_t src_size, size_t src_row, size_t src_slice,
                   size_t dst_size, size_t dst_row, size_t dst_slice,
                   enum nvn_tex_transcode_dst dst_fmt,
                   unsigned *src_bpb, int *dst_bpb, unsigned *cols, unsigned *rows) {
    unsigned sb = nvn_bc_block_size(format);
    int db = nvn_tex_transcode_dst_bpb(dst_fmt);
    if (!sb || !db) return 0;
    if (!width || !height || !depth) return 0;
    unsigned c = (width + 3) / 4, r = (height + 3) / 4;
    if (!c || !r) return 0;
    if (c > SIZE_MAX / r || (size_t)c * r > SIZE_MAX / depth) return 0;   // the block count itself must fit
    if (src_row < sb || dst_row < (size_t)db) return 0;
    if (r > SIZE_MAX / src_row || src_slice < src_row * r) return 0;
    if (r > SIZE_MAX / dst_row || dst_slice < dst_row * r) return 0;
    if (depth > SIZE_MAX / src_slice || src_size < src_slice * depth) return 0;
    if (depth > SIZE_MAX / dst_slice || dst_size < dst_slice * depth) return 0;
    *src_bpb = sb; *dst_bpb = db; *cols = c; *rows = r;
    return 1;
}

static int blocks_fit(size_t blocks, size_t bpb, size_t *bytes) {
    if (bpb && blocks > SIZE_MAX / bpb) return 0;
    *bytes = blocks * bpb;
    return 1;
}

// Resolve the directory (lazy, cached): the test hook wins; otherwise
// $DM_ROOT/tex_transcode_cache (created on first use). Empty when off.
// Caller must hold g_cache_lock.
static const char *cache_dir_locked(void) {
    if (g_cache_dir_done) return g_cache_dir[0] ? g_cache_dir : NULL;
    g_cache_dir_done = 1;
    g_cache_dir[0] = 0;
    if (getenv("DM_VK_NOPCACHE")) return NULL;   // the kill-switch (settings.tsv)
    if (g_test_dir[0]) {
        snprintf(g_cache_dir, sizeof g_cache_dir, "%s", g_test_dir);
    } else {
        const char *root = getenv("DM_ROOT");
        if (!root || !root[0]) return NULL;
        if (snprintf(g_cache_dir, sizeof g_cache_dir, "%s/%s", root, NVN_TEX_CACHE_DIR_NAME)
            >= (int)sizeof g_cache_dir) return NULL;
    }
    // One process owns DM_ROOT; a missing directory is created once here.
    // mkdir failing for any other reason than "already there" leaves the
    // cache off for this process (the upload still works, uncached).
    if (make_dir(g_cache_dir) != 0 && errno != EEXIST) {
        struct stat st;
        if (stat(g_cache_dir, &st) != 0 || !S_ISDIR(st.st_mode)) {
            g_cache_dir[0] = 0;
            return NULL;
        }
    }
    return g_cache_dir;
}

// The key digest: SHA-256 over (format, destination, width, height,
// depth) + the source blocks in z/y/x order, compact (no pitches).
static void key_digest(int format, enum nvn_tex_transcode_dst dst_fmt,
                       unsigned width, unsigned height, unsigned depth,
                       const uint8_t *src, size_t src_row, size_t src_slice,
                       unsigned src_bpb, unsigned cols, unsigned rows,
                       uint8_t digest[32]) {
    CC_SHA256_CTX c;
    CC_SHA256_Init(&c);
    uint32_t head[5] = {(uint32_t)format, (uint32_t)dst_fmt, width, height, depth};
    CC_SHA256_Update(&c, head, sizeof head);
    for (unsigned z = 0; z < depth; z++)
        for (unsigned y = 0; y < rows; y++)
            for (unsigned x = 0; x < cols; x++)
                CC_SHA256_Update(&c, src + (size_t)z * src_slice + (size_t)y * src_row + (size_t)x * src_bpb, src_bpb);
    CC_SHA256_Final(digest, &c);
}

static void entry_path(char *out, size_t out_size, const uint8_t digest[32], int format,
                       enum nvn_tex_transcode_dst dst_fmt) {
    // The first 8 digest bytes as 16 hex digits name the file; the header
    // inside carries the full digest, so a name collision is only a miss.
    snprintf(out, out_size, "%s/%02x%02x%02x%02x%02x%02x%02x%02x-%02x-%d.bin", g_cache_dir,
             digest[0], digest[1], digest[2], digest[3], digest[4], digest[5], digest[6], digest[7],
             (unsigned)format & 0xff, (int)dst_fmt);
}

// The one lazy scan of the directory: the total of the entries on disk.
// Caller must hold g_cache_lock and the directory must be resolved.
static void scan_total_locked(void) {
    if (g_cache_scanned) return;
    g_cache_scanned = 1;
    g_cache_total = 0;
    DIR *d = opendir(g_cache_dir);
    if (!d) return;
    struct dirent *e;
    while ((e = readdir(d)) != NULL) {
        size_t n = strlen(e->d_name);
        if (n < 4 || strcmp(e->d_name + n - 4, ".bin") != 0) continue;
        char path[1100];
        if (snprintf(path, sizeof path, "%s/%s", g_cache_dir, e->d_name) >= (int)sizeof path) continue;
        struct stat st;
        if (stat(path, &st) == 0 && S_ISREG(st.st_mode)) g_cache_total += (size_t)st.st_size;
    }
    closedir(d);
}

typedef struct { char name[64]; time_t sec; long nsec; size_t size; } cache_entry_t;

// File modification time, finest granularity the platform offers
// (seconds alone cannot order entries stored within one second of each
// other, which a game load does constantly).
static void file_mtime(const struct stat *st, time_t *sec, long *nsec) {
#if defined(__APPLE__)
    *sec = st->st_mtimespec.tv_sec;
    *nsec = (long)st->st_mtimespec.tv_nsec;
#elif defined(_WIN32)
    // MinGW's struct stat has no st_mtim (seconds only), so on Windows
    // the eviction order is second-granular; the eviction test spaces its
    // stores out on Windows for that reason.
    *sec = st->st_mtime;
    *nsec = 0;
#else
    *sec = st->st_mtim.tv_sec;
    *nsec = (long)st->st_mtim.tv_nsec;
#endif
}

static int by_mtime(const void *a, const void *b) {
    const cache_entry_t *ea = (const cache_entry_t *)a, *eb = (const cache_entry_t *)b;
    if (ea->sec != eb->sec) return ea->sec < eb->sec ? -1 : 1;
    return ea->nsec < eb->nsec ? -1 : ea->nsec > eb->nsec ? 1 : 0;
}

// Evict the oldest entries until the total fits the cap (bounded work:
// at most NVN_TEX_CACHE_MAX_EVICT_PER_STORE deletions per store). The
// entry just written is never evicted by the store that wrote it.
// Caller must hold g_cache_lock; the directory must be resolved.
static void evict_locked(const char *keep_name) {
    if (g_cache_total <= g_cache_max_bytes) return;
    DIR *d = opendir(g_cache_dir);
    if (!d) return;
    cache_entry_t *entries = NULL;
    size_t count = 0, capacity = 0;
    struct dirent *e;
    while ((e = readdir(d)) != NULL) {
        size_t n = strlen(e->d_name);
        if (n < 4 || strcmp(e->d_name + n - 4, ".bin") != 0) continue;
        if (keep_name && strcmp(e->d_name, keep_name) == 0) continue;
        char path[1100];
        if (snprintf(path, sizeof path, "%s/%s", g_cache_dir, e->d_name) >= (int)sizeof path) continue;
        struct stat st;
        if (stat(path, &st) != 0 || !S_ISREG(st.st_mode)) continue;
        if (count == capacity) {
            size_t next = capacity ? capacity * 2 : 64;
            cache_entry_t *grown = (cache_entry_t *)realloc(entries, next * sizeof *entries);
            if (!grown) break;
            entries = grown;
            capacity = next;
        }
        snprintf(entries[count].name, sizeof entries[count].name, "%s", e->d_name);
        file_mtime(&st, &entries[count].sec, &entries[count].nsec);
        entries[count].size = (size_t)st.st_size;
        count++;
    }
    closedir(d);
    if (!entries) return;
    qsort(entries, count, sizeof *entries, by_mtime);
    size_t removed = 0;
    for (size_t i = 0; i < count && g_cache_total > g_cache_max_bytes
                      && removed < NVN_TEX_CACHE_MAX_EVICT_PER_STORE; i++) {
        char path[1100];
        if (snprintf(path, sizeof path, "%s/%s", g_cache_dir, entries[i].name) >= (int)sizeof path) continue;
        if (unlink(path) == 0) {
            g_cache_total -= entries[i].size <= g_cache_total ? entries[i].size : g_cache_total;
            removed++;
        }
    }
    free(entries);
}

int nvn_tex_cache_lookup(int format, unsigned width, unsigned height, unsigned depth,
                         const void *src, size_t src_size, size_t src_row, size_t src_slice,
                         void *dst, size_t dst_size, size_t dst_row, size_t dst_slice,
                         enum nvn_tex_transcode_dst dst_fmt) {
    unsigned src_bpb = 0, cols = 0, rows = 0;
    int dst_bpb = 0;
    if (!geom_ok(format, width, height, depth, src_size, src_row, src_slice,
                 dst_size, dst_row, dst_slice, dst_fmt, &src_bpb, &dst_bpb, &cols, &rows)) return 0;
    size_t blocks = (size_t)cols * rows * depth;
    size_t payload_bytes = 0;
    if (!blocks_fit(blocks, (size_t)dst_bpb, &payload_bytes) || payload_bytes > NVN_TEX_CACHE_MAX_ENTRY_BYTES) return 0;
    pthread_mutex_lock(&g_cache_lock);
    const char *dir = cache_dir_locked();
    if (!dir) { pthread_mutex_unlock(&g_cache_lock); return 0; }
    uint8_t digest[32];
    key_digest(format, dst_fmt, width, height, depth, (const uint8_t *)src, src_row, src_slice,
               src_bpb, cols, rows, digest);
    char path[1100];
    entry_path(path, sizeof path, digest, format, dst_fmt);
    FILE *file = fopen(path, "rb");
    if (!file) { g_misses++; pthread_mutex_unlock(&g_cache_lock); return 0; }
    nvn_tex_cache_header_t header;
    int ok = fread(&header, 1, sizeof header, file) == sizeof header;
    if (ok) {
        ok = memcmp(header.magic, NVN_TEX_CACHE_MAGIC, 8) == 0
             && header.schema == NVN_TEX_CACHE_SCHEMA && header.enc_ver == NVN_TEX_CACHE_ENC_VER
             && header.format == (uint32_t)format && header.dst_fmt == (uint32_t)dst_fmt
             && header.width == width && header.height == height && header.depth == depth
             && header.payload_bytes == payload_bytes
             && memcmp(header.origin_digest, digest, sizeof digest) == 0;
    }
    uint8_t *payload = NULL;
    if (ok) {
        payload = (uint8_t *)malloc(payload_bytes ? payload_bytes : 1);
        ok = payload != NULL && fread(payload, 1, payload_bytes, file) == payload_bytes;
    }
    if (ok) {
        uint8_t check[32];
        CC_SHA256(payload, (CC_LONG)payload_bytes, check);
        ok = memcmp(check, header.payload_digest, sizeof check) == 0
             && fgetc(file) == EOF;   // no trailing bytes: the file is exactly header + payload
    }
    if (ok) {
        // Validated: scatter the compact payload into dst with its pitches.
        const uint8_t *p = payload;
        uint8_t *d = (uint8_t *)dst;
        for (unsigned z = 0; z < depth; z++)
            for (unsigned y = 0; y < rows; y++)
                for (unsigned x = 0; x < cols; x++) {
                    memcpy(d + (size_t)z * dst_slice + (size_t)y * dst_row + (size_t)x * (size_t)dst_bpb,
                           p, (size_t)dst_bpb);
                    p += dst_bpb;
                }
        g_hits++;
    } else {
        g_misses++;
    }
    free(payload);
    fclose(file);
    if (!ok) unlink(path);   // corrupt, truncated or stale: a miss, and the entry is gone for the next store
    pthread_mutex_unlock(&g_cache_lock);
    return ok ? 1 : 0;
}

void nvn_tex_cache_store(int format, unsigned width, unsigned height, unsigned depth,
                         const void *src, size_t src_size, size_t src_row, size_t src_slice,
                         const void *dst, size_t dst_size, size_t dst_row, size_t dst_slice,
                         enum nvn_tex_transcode_dst dst_fmt) {
    unsigned src_bpb = 0, cols = 0, rows = 0;
    int dst_bpb = 0;
    if (!geom_ok(format, width, height, depth, src_size, src_row, src_slice,
                 dst_size, dst_row, dst_slice, dst_fmt, &src_bpb, &dst_bpb, &cols, &rows)) return;
    size_t blocks = (size_t)cols * rows * depth;
    size_t payload_bytes = 0;
    if (!blocks_fit(blocks, (size_t)dst_bpb, &payload_bytes) || payload_bytes > NVN_TEX_CACHE_MAX_ENTRY_BYTES) return;
    // Gather the compact payload from dst (the encode already succeeded).
    uint8_t *payload = (uint8_t *)malloc(payload_bytes ? payload_bytes : 1);
    if (!payload) return;
    const uint8_t *d = (const uint8_t *)dst;
    uint8_t *p = payload;
    for (unsigned z = 0; z < depth; z++)
        for (unsigned y = 0; y < rows; y++)
            for (unsigned x = 0; x < cols; x++) {
                memcpy(p, d + (size_t)z * dst_slice + (size_t)y * dst_row + (size_t)x * (size_t)dst_bpb, (size_t)dst_bpb);
                p += dst_bpb;
            }
    pthread_mutex_lock(&g_cache_lock);
    const char *dir = cache_dir_locked();
    if (!dir) { pthread_mutex_unlock(&g_cache_lock); free(payload); return; }
    scan_total_locked();   // before publishing: the scan must not count the new file yet
    uint8_t digest[32];
    key_digest(format, dst_fmt, width, height, depth, (const uint8_t *)src, src_row, src_slice,
               src_bpb, cols, rows, digest);
    nvn_tex_cache_header_t header;
    memset(&header, 0, sizeof header);
    memcpy(header.magic, NVN_TEX_CACHE_MAGIC, 8);
    header.schema = NVN_TEX_CACHE_SCHEMA;
    header.enc_ver = NVN_TEX_CACHE_ENC_VER;
    header.format = (uint32_t)format;
    header.dst_fmt = (uint32_t)dst_fmt;
    header.width = width;
    header.height = height;
    header.depth = depth;
    header.payload_bytes = (uint32_t)payload_bytes;
    memcpy(header.origin_digest, digest, sizeof digest);
    CC_SHA256(payload, (CC_LONG)payload_bytes, header.payload_digest);
    char path[1100], temporary[1100];
    entry_path(path, sizeof path, digest, format, dst_fmt);
    int published = 0;
    if (snprintf(temporary, sizeof temporary, "%s.tmp", path) < (int)sizeof temporary) {
        FILE *file = fopen(temporary, "wb");
        if (file) {
            int ok = fwrite(&header, 1, sizeof header, file) == sizeof header
                     && fwrite(payload, 1, payload_bytes, file) == payload_bytes;
            if (ok) ok = fflush(file) == 0 && flush_file(file) == 0;
            if (fclose(file) != 0) ok = 0;
            if (ok) {
                // rename() does not replace an existing file on every
                // platform: drop the old entry first (a concurrent reader
                // only ever sees a miss, never wrong bytes).
                unlink(path);
                published = rename(temporary, path) == 0;
            }
            if (!published) unlink(temporary);
        }
    }
    if (published) {
        g_cache_total += sizeof header + payload_bytes;
        g_stores++;
        // The entry's own name, for eviction to skip it.
        const char *slash = strrchr(path, '/');
        evict_locked(slash ? slash + 1 : path);
    }
    pthread_mutex_unlock(&g_cache_lock);
    free(payload);
}
