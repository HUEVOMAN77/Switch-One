// Paquete comprimido propio KVPK v1 (KYVREN): see dm_kvpk.h. The reader
// validates the whole index at open (bounds, overflow, the index sha256)
// and verifies each block's sha256 as it decompresses it, so a damaged
// package fails with the exact reason instead of feeding the game corrupt
// bytes. SHA-256 is a minimal implementation of its own here: the one in
// dm_mount.c is static to that file and not reachable from mount/.
#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#include "dm_kvpk.h"
#include "zstd.h"
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

enum {
    KVPK_HDR = 128,
    KVPK_BLOCK = 262144,
    KVPK_CACHE_DEFAULT = 32,     // blocks; 32 * 256 KB = 8 MB
    KVPK_CACHE_MAX = 1024,
};

// ---- SHA-256 (FIPS 180-4), minimal, one-shot ------------------------------
typedef struct { uint32_t h[8]; uint64_t len; uint8_t buf[64]; size_t n; } sha256_t;
static const uint32_t SHA_K[64] = {
    0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,
    0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,
    0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,
    0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,
    0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,
    0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,
    0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,
    0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2};
#define ROR(x, n) (((x) >> (n)) | ((x) << (32 - (n))))
static void sha_block(sha256_t *s, const uint8_t *p) {
    uint32_t w[64];
    for (int i = 0; i < 16; i++)
        w[i] = (uint32_t)p[i * 4] << 24 | (uint32_t)p[i * 4 + 1] << 16 |
               (uint32_t)p[i * 4 + 2] << 8 | p[i * 4 + 3];
    for (int i = 16; i < 64; i++) {
        uint32_t a = ROR(w[i - 15], 7) ^ ROR(w[i - 15], 18) ^ (w[i - 15] >> 3);
        uint32_t b = ROR(w[i - 2], 17) ^ ROR(w[i - 2], 19) ^ (w[i - 2] >> 10);
        w[i] = w[i - 16] + a + w[i - 7] + b;
    }
    uint32_t a=s->h[0],b=s->h[1],c=s->h[2],d=s->h[3],e=s->h[4],f=s->h[5],g=s->h[6],h=s->h[7];
    for (int i = 0; i < 64; i++) {
        uint32_t t1 = h + (ROR(e,6) ^ ROR(e,11) ^ ROR(e,25)) + ((e & f) ^ (~e & g)) + SHA_K[i] + w[i];
        uint32_t t2 = (ROR(a,2) ^ ROR(a,13) ^ ROR(a,22)) + ((a & b) ^ (a & c) ^ (b & c));
        h=g; g=f; f=e; e=d+t1; d=c; c=b; b=a; a=t1+t2;
    }
    s->h[0]+=a; s->h[1]+=b; s->h[2]+=c; s->h[3]+=d;
    s->h[4]+=e; s->h[5]+=f; s->h[6]+=g; s->h[7]+=h;
}
static void sha256(const void *data, size_t n, uint8_t out[32]) {
    sha256_t s = {{0x6a09e667,0xbb67ae85,0x3c6ef372,0xa54ff53a,
                   0x510e527f,0x9b05688c,0x1f83d9ab,0x5be0cd19}, n, {0}, 0};
    const uint8_t *p = data;
    while (n >= 64) { sha_block(&s, p); p += 64; n -= 64; }
    memcpy(s.buf, p, n); s.n = n;
    uint64_t bits = s.len * 8;
    s.buf[s.n++] = 0x80;
    if (s.n > 56) { memset(s.buf + s.n, 0, 64 - s.n); sha_block(&s, s.buf); s.n = 0; }
    memset(s.buf + s.n, 0, 56 - s.n);
    for (int i = 0; i < 8; i++) s.buf[56 + i] = (uint8_t)(bits >> (56 - 8 * i));
    sha_block(&s, s.buf);
    for (int i = 0; i < 8; i++)
        for (int j = 0; j < 4; j++) out[i * 4 + j] = (uint8_t)(s.h[i] >> (24 - 8 * j));
}

// ---- little-endian readers -------------------------------------------------
static uint16_t rd16(const uint8_t *p) { return (uint16_t)(p[0] | p[1] << 8); }
static uint32_t rd32(const uint8_t *p) { return (uint32_t)rd16(p) | (uint32_t)rd16(p + 2) << 16; }
static uint64_t rd64(const uint8_t *p) { return (uint64_t)rd32(p) | (uint64_t)rd32(p + 4) << 32; }

typedef struct { char *path; uint64_t stream_off, size; int is_dir; } kvpk_entry;
typedef struct { uint64_t comp_off; uint32_t comp_len, raw_len; int codec; uint8_t sha[32]; } kvpk_block;
typedef struct { uint32_t block; uint64_t used; uint8_t *data; int valid; } kvpk_slot;

struct dm_kvpk {
    int fd;
    char *path;
    uint32_t file_count, block_count;
    uint64_t total_raw, index_len;
    kvpk_entry *entries;      // sorted by path (sorted here, not trusted)
    kvpk_block *blocks;
    kvpk_slot *cache;
    int cache_blocks;
    uint64_t tick;
    pthread_mutex_t mu;       // the cache and tick
};

struct dm_kvpk_file {
    dm_kvpk *k;
    uint64_t stream_off, size;
    char error[256];
};

static int fail(char *err, size_t errn, int e, const char *fmt, const char *arg) {
    if (err && errn) snprintf(err, errn, fmt, arg);
    errno = e;
    return -1;
}

static int pread_full(int fd, void *buf, size_t n, uint64_t off) {
    uint8_t *p = buf;
    while (n) {
        ssize_t r = pread(fd, p, n, (off_t)off);
        if (r < 0 && errno == EINTR) continue;
        if (r <= 0) return -1;
        p += r; off += (uint64_t)r; n -= (size_t)r;
    }
    return 0;
}

static int entry_cmp(const void *a, const void *b) {
    return strcmp(((const kvpk_entry *)a)->path, ((const kvpk_entry *)b)->path);
}

// A stored path: posix, no leading '/', no empty, '.' or '..' component,
// no backslash or control byte -- exactly what the porter packs.
static int path_ok(const char *p, size_t n) {
    if (!n || p[0] == '/' || p[n - 1] == '/') return 0;
    size_t start = 0;
    for (size_t i = 0; i <= n; i++) {
        if (i < n && ((uint8_t)p[i] < 0x20 || p[i] == '\\')) return 0;
        if (i == n || p[i] == '/') {
            size_t len = i - start;
            if (!len) return 0;
            if (len == 1 && p[start] == '.') return 0;
            if (len == 2 && p[start] == '.' && p[start + 1] == '.') return 0;
            start = i + 1;
        }
    }
    return 1;
}

dm_kvpk *dm_kvpk_open(const char *path, char *err, size_t errn) {
    if (err && errn) err[0] = 0;
    if (!path || !*path) { fail(err, errn, EINVAL, "kvpk: no package path given%s", ""); return NULL; }
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) {
        int e = errno;
        if (err && errn) snprintf(err, errn, "kvpk: cannot open %s: %s", path, strerror(e));
        errno = e;
        return NULL;
    }
    dm_kvpk *k = calloc(1, sizeof *k);
    uint8_t *index = NULL;
    struct stat st;
    uint8_t hdr[KVPK_HDR];
    if (!k) { close(fd); fail(err, errn, ENOMEM, "kvpk: out of memory opening %s", path); return NULL; }
    k->fd = fd;
    pthread_mutex_init(&k->mu, NULL);
    if (fstat(fd, &st) || !S_ISREG(st.st_mode) || st.st_size < KVPK_HDR) {
        fail(err, errn, EINVAL, "kvpk: %s is not a regular file of at least a header", path);
        goto bad;
    }
    if (pread_full(fd, hdr, sizeof hdr, 0)) {
        fail(err, errn, EIO, "kvpk: cannot read the header of %s", path);
        goto bad;
    }
    if (memcmp(hdr, "KVPK", 4)) { fail(err, errn, EINVAL, "kvpk: %s has no KVPK magic (not a KVPK package)", path); goto bad; }
    uint32_t version = rd32(hdr + 4), block_size = rd32(hdr + 8);
    k->file_count = rd32(hdr + 12);
    k->block_count = rd32(hdr + 16);
    k->total_raw = rd64(hdr + 20);
    uint64_t index_off = rd64(hdr + 28);
    k->index_len = rd64(hdr + 36);
    if (version != 1) {
        if (err && errn) snprintf(err, errn, "kvpk: %s is version %u, this reader takes version 1", path, version);
        errno = EINVAL; goto bad;
    }
    if (block_size != KVPK_BLOCK) {
        if (err && errn) snprintf(err, errn, "kvpk: %s has block_size %u, version 1 fixes %d", path, block_size, KVPK_BLOCK);
        errno = EINVAL; goto bad;
    }
    for (int i = 76; i < KVPK_HDR; i++)
        if (hdr[i]) { fail(err, errn, EINVAL, "kvpk: %s header reserved bytes are not zero", path); goto bad; }
    uint64_t want_blocks = k->total_raw ? (k->total_raw + KVPK_BLOCK - 1) / KVPK_BLOCK : 0;
    if (want_blocks != k->block_count) {
        if (err && errn) snprintf(err, errn, "kvpk: %s block_count %u does not match total_raw %llu",
                                  path, k->block_count, (unsigned long long)k->total_raw);
        errno = EINVAL; goto bad;
    }
    uint64_t fsize = (uint64_t)st.st_size;
    // Index bounds, overflow-safe, and at least the smallest possible
    // entries: 20 bytes a file entry (1-byte path) and 49 a block entry.
    if (index_off < KVPK_HDR || index_off > fsize || k->index_len > fsize - index_off ||
        k->index_len < (uint64_t)k->file_count * 20 + (uint64_t)k->block_count * 49 ||
        k->index_len > (uint64_t)512 * 1024 * 1024) {
        fail(err, errn, EINVAL, "kvpk: %s index range is outside the file or impossibly sized", path);
        goto bad;
    }
    index = malloc(k->index_len ? (size_t)k->index_len : 1);
    k->entries = calloc(k->file_count ? k->file_count : 1, sizeof *k->entries);
    k->blocks = calloc(k->block_count ? k->block_count : 1, sizeof *k->blocks);
    k->path = strdup(path);
    if (!index || !k->entries || !k->blocks || !k->path) {
        fail(err, errn, ENOMEM, "kvpk: out of memory opening %s", path);
        goto bad;
    }
    if (pread_full(fd, index, (size_t)k->index_len, index_off)) {
        fail(err, errn, EIO, "kvpk: cannot read the index of %s", path);
        goto bad;
    }
    uint8_t digest[32];
    sha256(index, (size_t)k->index_len, digest);
    if (memcmp(digest, hdr + 44, 32)) {
        fail(err, errn, EINVAL, "kvpk: %s index sha256 mismatch (damaged package)", path);
        goto bad;
    }
    const uint8_t *p = index, *end = index + k->index_len;
    for (uint32_t i = 0; i < k->file_count; i++) {
        if (end - p < 2) goto index_short;
        uint16_t plen = rd16(p); p += 2;
        if (end - p < (ptrdiff_t)plen + 17) goto index_short;
        if (!path_ok((const char *)p, plen)) {
            fail(err, errn, EINVAL, "kvpk: %s index holds an invalid path", path);
            goto bad;
        }
        kvpk_entry *e = &k->entries[i];
        e->path = malloc((size_t)plen + 1);
        if (!e->path) { fail(err, errn, ENOMEM, "kvpk: out of memory opening %s", path); goto bad; }
        memcpy(e->path, p, plen); e->path[plen] = 0; p += plen;
        e->stream_off = rd64(p); e->size = rd64(p + 8);
        uint8_t kind = p[16]; p += 17;
        if (kind > 1) { fail(err, errn, EINVAL, "kvpk: %s index holds an unknown entry kind", path); goto bad; }
        e->is_dir = kind == 1;
        if (e->stream_off > k->total_raw || e->size > k->total_raw - e->stream_off ||
            (e->is_dir && e->size)) {
            if (err && errn) snprintf(err, errn, "kvpk: %s entry %s lies outside the stream", path, e->path);
            errno = EINVAL; goto bad;
        }
    }
    for (uint32_t i = 0; i < k->block_count; i++) {
        if (end - p < 49) goto index_short;
        kvpk_block *b = &k->blocks[i];
        b->comp_off = rd64(p); b->comp_len = rd32(p + 8); b->raw_len = rd32(p + 12);
        b->codec = p[16]; memcpy(b->sha, p + 17, 32); p += 49;
        uint64_t want_raw = i + 1 < k->block_count ? KVPK_BLOCK
                                                   : k->total_raw - (uint64_t)i * KVPK_BLOCK;
        if (b->codec > 1 || b->raw_len != want_raw || !b->comp_len ||
            b->comp_len > KVPK_BLOCK + 4096 ||
            (b->codec == 0 && b->comp_len != b->raw_len) ||
            b->comp_off < KVPK_HDR || b->comp_off > fsize || b->comp_len > fsize - b->comp_off ||
            (b->comp_off < index_off + k->index_len && index_off < b->comp_off + b->comp_len)) {
            if (err && errn) snprintf(err, errn, "kvpk: %s block %u range or codec is invalid", path, i);
            errno = EINVAL; goto bad;
        }
    }
    if (p != end) { fail(err, errn, EINVAL, "kvpk: %s index has trailing bytes", path); goto bad; }
    free(index); index = NULL;
    qsort(k->entries, k->file_count, sizeof *k->entries, entry_cmp);
    for (uint32_t i = 1; i < k->file_count; i++)
        if (!strcmp(k->entries[i - 1].path, k->entries[i].path)) {
            if (err && errn) snprintf(err, errn, "kvpk: %s index holds %s twice", path, k->entries[i].path);
            errno = EINVAL; goto bad;
        }
    const char *ce = getenv("DM_KVPK_CACHE_BLOCKS");
    k->cache_blocks = KVPK_CACHE_DEFAULT;
    if (ce && *ce) {
        long v = strtol(ce, NULL, 10);
        if (v >= 1) k->cache_blocks = v > KVPK_CACHE_MAX ? KVPK_CACHE_MAX : (int)v;
    }
    k->cache = calloc((size_t)k->cache_blocks, sizeof *k->cache);
    if (!k->cache) { fail(err, errn, ENOMEM, "kvpk: out of memory opening %s", path); goto bad; }
    return k;
index_short:
    fail(err, errn, EINVAL, "kvpk: %s index ends inside an entry", path);
bad:;
    int e = errno;
    free(index);
    dm_kvpk_close(k);
    errno = e;
    return NULL;
}

void dm_kvpk_close(dm_kvpk *k) {
    if (!k) return;
    if (k->entries) for (uint32_t i = 0; i < k->file_count; i++) free(k->entries[i].path);
    free(k->entries);
    free(k->blocks);
    if (k->cache) for (int i = 0; i < k->cache_blocks; i++) free(k->cache[i].data);
    free(k->cache);
    free(k->path);
    if (k->fd >= 0) close(k->fd);
    pthread_mutex_destroy(&k->mu);
    free(k);
}

void dm_kvpk_info(const dm_kvpk *k, char *buf, size_t n) {
    if (!buf || !n) return;
    if (!k) { snprintf(buf, n, "kvpk: not open"); return; }
    snprintf(buf, n, "kvpk %s: %u entries, %u blocks, %llu raw bytes, cache %d blocks",
             k->path, k->file_count, k->block_count,
             (unsigned long long)k->total_raw, k->cache_blocks);
}

uint64_t dm_kvpk_work_size(const dm_kvpk *k) { return k ? k->index_len : 0; }

// Normalize a guest path to the stored form ("" = root). -1 with errno:
// ENOENT above the root or an overlong path, as the folder answers.
static int normalize(const char *path, char *out, size_t outn) {
    if (!path) { errno = EINVAL; return -1; }
    size_t olen = 0;
    out[0] = 0;
    const char *p = path;
    while (*p) {
        while (*p == '/') p++;
        if (!*p) break;
        const char *s = p;
        while (*p && *p != '/') p++;
        size_t len = (size_t)(p - s);
        if (len == 1 && s[0] == '.') continue;
        if (len == 2 && s[0] == '.' && s[1] == '.') {
            if (!olen) { errno = ENOENT; return -1; }
            while (olen && out[olen - 1] != '/') olen--;
            if (olen) olen--;
            out[olen] = 0;
            continue;
        }
        if (olen + (olen ? 1 : 0) + len + 1 > outn) { errno = ENAMETOOLONG; return -1; }
        if (olen) out[olen++] = '/';
        memcpy(out + olen, s, len); olen += len; out[olen] = 0;
    }
    return 0;
}

static const kvpk_entry *find_entry(const dm_kvpk *k, const char *norm) {
    uint32_t lo = 0, hi = k->file_count;
    while (lo < hi) {
        uint32_t mid = lo + (hi - lo) / 2;
        int c = strcmp(norm, k->entries[mid].path);
        if (!c) return &k->entries[mid];
        if (c < 0) hi = mid; else lo = mid + 1;
    }
    return NULL;
}

// Whether any entry lives under norm + '/' (an implicit directory the
// porter did not list as its own entry).
static int has_children(const dm_kvpk *k, const char *norm) {
    size_t n = strlen(norm);
    uint32_t lo = 0, hi = k->file_count;
    while (lo < hi) {   // first entry >= norm
        uint32_t mid = lo + (hi - lo) / 2;
        if (strcmp(k->entries[mid].path, norm) < 0) lo = mid + 1; else hi = mid;
    }
    for (uint32_t i = lo; i < k->file_count; i++) {
        const char *e = k->entries[i].path;
        if (strncmp(e, norm, n)) break;
        if (e[n] == '/') return 1;
        if (e[n]) break;
    }
    return 0;
}

// Resolve norm to an entry, the root, or an implicit directory.
// 1 = entry in *out, 0 = directory with no entry (root/implicit), -1 errno.
static int resolve(dm_kvpk *k, const char *norm, const kvpk_entry **out) {
    *out = NULL;
    if (!*norm) return 0;
    const kvpk_entry *e = find_entry(k, norm);
    if (e) { *out = e; return 1; }
    // A file as a path component is ENOTDIR, as the folder answers.
    char probe[1024];
    size_t n = strlen(norm);
    if (n >= sizeof probe) { errno = ENAMETOOLONG; return -1; }
    memcpy(probe, norm, n + 1);
    for (char *s = strchr(probe, '/'); s; s = strchr(s + 1, '/')) {
        *s = 0;
        const kvpk_entry *c = find_entry(k, probe);
        *s = '/';
        if (c && !c->is_dir) { errno = ENOTDIR; return -1; }
    }
    if (has_children(k, norm)) return 0;
    errno = ENOENT;
    return -1;
}

int dm_kvpk_stat(dm_kvpk *k, const char *path, dm_mount_entry *out) {
    if (!k || !out) { errno = EINVAL; return -1; }
    char norm[1024];
    if (normalize(path, norm, sizeof norm)) return -1;
    const kvpk_entry *e;
    int r = resolve(k, norm, &e);
    if (r < 0) return -1;
    out->is_dir = r == 0 || e->is_dir;
    out->size = out->is_dir ? 0 : e->size;
    return 0;
}

int dm_kvpk_list(dm_kvpk *k, const char *dir,
                 int (*cb)(void *ctx, const char *name, int is_dir, uint64_t size),
                 void *ctx) {
    if (!k || !cb) { errno = EINVAL; return -1; }
    char norm[1024];
    if (normalize(dir, norm, sizeof norm)) return -1;
    const kvpk_entry *e;
    int r = resolve(k, norm, &e);
    if (r < 0) return -1;
    if (r == 1 && !e->is_dir) { errno = ENOTDIR; return -1; }
    size_t plen = strlen(norm);
    // Direct children, deduplicated (an implicit subdir is named once, by
    // its first entry under it), subdirectories first then files, each in
    // path order -- the mounted RomFS listing's shape. Two passes over the
    // sorted index; a child already emitted in a pass is the previous name.
    uint32_t start = 0;
    if (plen) {   // first entry >= norm; children follow it in path order
        uint32_t lo = 0, hi = k->file_count;
        while (lo < hi) {
            uint32_t mid = lo + (hi - lo) / 2;
            if (strcmp(k->entries[mid].path, norm) < 0) lo = mid + 1; else hi = mid;
        }
        start = lo;
    }
    for (int pass = 0; pass < 2; pass++) {
        char prev[1024] = "";
        for (uint32_t i = start; i < k->file_count; i++) {
            const char *p = k->entries[i].path;
            const char *rest;
            if (!plen) rest = p;
            else {
                int c = strncmp(p, norm, plen);
                if (c > 0) break;   // past this directory's range, sorted
                if (c || p[plen] != '/') continue;
                rest = p + plen + 1;
            }
            const char *slash = strchr(rest, '/');
            size_t nlen = slash ? (size_t)(slash - rest) : strlen(rest);
            if (!nlen || nlen >= sizeof prev) continue;
            int is_dir = slash != NULL || k->entries[i].is_dir;
            if (is_dir != (pass == 0)) continue;
            if (!strncmp(prev, rest, nlen) && !prev[nlen]) continue;
            memcpy(prev, rest, nlen); prev[nlen] = 0;
            char name[1024];
            memcpy(name, rest, nlen); name[nlen] = 0;
            uint64_t size = is_dir ? 0 : k->entries[i].size;
            // An explicit file entry shadowed by a same-named directory
            // entry (or the reverse) cannot happen: paths are unique and
            // a file with children was refused only by the porter; if it
            // is packed anyway the directory pass names it as a directory.
            if (cb(ctx, name, is_dir, size)) return 0;
        }
    }
    return 0;
}

dm_kvpk_file *dm_kvpk_open_file(dm_kvpk *k, const char *path, uint64_t *size_out) {
    if (!k) { errno = EINVAL; return NULL; }
    char norm[1024];
    if (normalize(path, norm, sizeof norm)) return NULL;
    const kvpk_entry *e;
    int r = resolve(k, norm, &e);
    if (r < 0) return NULL;
    if (r == 0 || e->is_dir) { errno = EISDIR; return NULL; }
    dm_kvpk_file *f = calloc(1, sizeof *f);
    if (!f) { errno = ENOMEM; return NULL; }
    f->k = k;
    f->stream_off = e->stream_off;
    f->size = e->size;
    if (size_out) *size_out = e->size;
    return f;
}

// Load block b raw into out (raw_len bytes), verifying its sha256.
// 0 done, -1 with the exact reason in error.
static int load_block(dm_kvpk *k, uint32_t b, uint8_t *out, char *error, size_t errorn) {
    const kvpk_block *blk = &k->blocks[b];
    uint8_t *comp = malloc(blk->comp_len);
    if (!comp) { snprintf(error, errorn, "kvpk: out of memory reading block %u", b); errno = ENOMEM; return -1; }
    int bad = pread_full(k->fd, comp, blk->comp_len, blk->comp_off);
    if (bad) {
        snprintf(error, errorn, "kvpk: cannot read block %u of %s: %s", b, k->path, strerror(errno));
        free(comp); errno = EIO; return -1;
    }
    if (blk->codec == 0) {
        memcpy(out, comp, blk->raw_len);
    } else {
        size_t r = ZSTD_decompress(out, blk->raw_len, comp, blk->comp_len);
        if (ZSTD_isError(r) || r != blk->raw_len) {
            snprintf(error, errorn, "kvpk: block %u of %s does not decompress (%s): damaged package",
                     b, k->path, ZSTD_isError(r) ? ZSTD_getErrorName(r) : "short output");
            free(comp); errno = EIO; return -1;
        }
    }
    free(comp);
    uint8_t digest[32];
    sha256(out, blk->raw_len, digest);
    if (memcmp(digest, blk->sha, 32)) {
        snprintf(error, errorn, "kvpk: block %u of %s sha256 mismatch: damaged package", b, k->path);
        errno = EIO; return -1;
    }
    return 0;
}

// Copy [off, off+n) of block b into dst. Cache hit copies under the lock;
// a miss loads outside it (a duplicate concurrent load is harmless) and
// inserts into the LRU slot. A damaged block is never cached.
static int block_read(dm_kvpk_file *f, uint32_t b, size_t off, uint8_t *dst, size_t n) {
    dm_kvpk *k = f->k;
    pthread_mutex_lock(&k->mu);
    for (int i = 0; i < k->cache_blocks; i++)
        if (k->cache[i].valid && k->cache[i].block == b) {
            k->cache[i].used = ++k->tick;
            memcpy(dst, k->cache[i].data + off, n);
            pthread_mutex_unlock(&k->mu);
            return 0;
        }
    pthread_mutex_unlock(&k->mu);
    uint8_t *raw = malloc(KVPK_BLOCK);
    if (!raw) { snprintf(f->error, sizeof f->error, "kvpk: out of memory reading block %u", b); errno = ENOMEM; return -1; }
    if (load_block(k, b, raw, f->error, sizeof f->error)) { free(raw); return -1; }
    memcpy(dst, raw + off, n);
    pthread_mutex_lock(&k->mu);
    int slot = 0;
    for (int i = 0; i < k->cache_blocks; i++) {
        if (!k->cache[i].valid) { slot = i; break; }
        if (k->cache[i].used < k->cache[slot].used) slot = i;
    }
    if (k->cache[slot].valid && k->cache[slot].block == b) {
        k->cache[slot].used = ++k->tick;   // another thread cached it first
        pthread_mutex_unlock(&k->mu);
        free(raw);
        return 0;
    }
    if (!k->cache[slot].data) k->cache[slot].data = raw;
    else { memcpy(k->cache[slot].data, raw, KVPK_BLOCK); free(raw); }
    k->cache[slot].block = b;
    k->cache[slot].valid = 1;
    k->cache[slot].used = ++k->tick;
    pthread_mutex_unlock(&k->mu);
    return 0;
}

ssize_t dm_kvpk_file_pread(dm_kvpk_file *f, uint64_t off, void *buf, size_t n) {
    if (!f || (!buf && n)) { errno = EINVAL; return -1; }
    if (off >= f->size) return 0;
    if (n > f->size - off) n = (size_t)(f->size - off);
    uint8_t *dst = buf;
    size_t got = 0;
    while (got < n) {
        uint64_t pos = f->stream_off + off + got;
        uint32_t b = (uint32_t)(pos / KVPK_BLOCK);
        size_t bo = (size_t)(pos % KVPK_BLOCK);
        size_t take = KVPK_BLOCK - bo;
        if (take > n - got) take = n - got;
        if (block_read(f, b, bo, dst + got, take)) return -1;
        got += take;
    }
    return (ssize_t)got;
}

void dm_kvpk_file_close(dm_kvpk_file *f) { free(f); }

const char *dm_kvpk_file_error(const dm_kvpk_file *f) {
    return f && f->error[0] ? f->error : "kvpk: read failed";
}
