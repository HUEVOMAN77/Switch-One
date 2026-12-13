// Test harness for the KVPK reader (tests/test_kvpk.py drives it against
// a synthetic package built in Python; no real games anywhere).
//   t_kvpk info  <pkg>                  open verdict + one-line info
//   t_kvpk stat  <pkg> <path>           "dir" / "file <size>", errno name on failure
//   t_kvpk list  <pkg> [dir]            recursive "d <path>" / "f <path> <size>"
//   t_kvpk cat   <pkg> <path>           file bytes to stdout (odd chunks)
//   t_kvpk range <pkg> <path> <off> <len>
//   t_kvpk prov-info <fallback 0|1>     the provider decision (DM_ROMFS_KVPK env)
//   t_kvpk prov-list [dir] / prov-cat <path> / prov-stat <path>
//   t_kvpk prov-write <path> <create 0|1>
// A failed read prints the exact reason (dm_kvpk_file_error) to stderr.
#include "../dm_kvpk.h"
#include "../dm_rom_provider.h"
#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static const char *errno_name(int e) {
    switch (e) {
    case ENOENT: return "ENOENT";
    case ENOTDIR: return "ENOTDIR";
    case EISDIR: return "EISDIR";
    case EEXIST: return "EEXIST";
    case EROFS: return "EROFS";
    case EINVAL: return "EINVAL";
    case EIO: return "EIO";
    case ENOMEM: return "ENOMEM";
    case ENAMETOOLONG: return "ENAMETOOLONG";
    default: return "EOTHER";
    }
}

static dm_kvpk *open_or_report(const char *pkg) {
    char err[512];
    dm_kvpk *k = dm_kvpk_open(pkg, err, sizeof err);
    if (!k) fprintf(stderr, "open failed: %s\n", err);
    return k;
}

typedef struct { dm_kvpk *k; char prefix[1024]; int bad; } walk_ctx;
static int walk_cb(void *vctx, const char *name, int is_dir, uint64_t size) {
    walk_ctx *ctx = vctx;
    char path[1024];
    snprintf(path, sizeof path, "%s/%s", ctx->prefix, name);
    if (is_dir) {
        printf("d %s\n", path);
        walk_ctx sub = {ctx->k, "", 0};
        snprintf(sub.prefix, sizeof sub.prefix, "%s", path);
        if (dm_kvpk_list(ctx->k, path, walk_cb, &sub)) ctx->bad = 1;
    } else printf("f %s %llu\n", path, (unsigned long long)size);
    return 0;
}

static int cat_kvpk(dm_kvpk *k, const char *path, uint64_t off, uint64_t len, int whole) {
    uint64_t size = 0;
    dm_kvpk_file *f = dm_kvpk_open_file(k, path, &size);
    if (!f) { fprintf(stderr, "cat %s: %s\n", path, errno_name(errno)); return 1; }
    if (whole) len = size;
    uint8_t buf[65537];   // odd: reads cross block boundaries unaligned
    int rc = 0;
    while (len) {
        size_t take = len > sizeof buf ? sizeof buf : (size_t)len;
        ssize_t r = dm_kvpk_file_pread(f, off, buf, take);
        if (r < 0) { fprintf(stderr, "read %s: %s (%s)\n", path, errno_name(errno),
                             dm_kvpk_file_error(f)); rc = 1; break; }
        if (!r) break;
        fwrite(buf, 1, (size_t)r, stdout);
        off += (uint64_t)r; len -= (uint64_t)r;
    }
    dm_kvpk_file_close(f);
    return rc;
}

typedef struct { dm_rom_provider *p; char prefix[1024]; int bad; } prov_ctx;
static int prov_cb(void *vctx, const char *name, int is_dir, uint64_t size) {
    prov_ctx *ctx = vctx;
    char path[1024];
    snprintf(path, sizeof path, "%s/%s", ctx->prefix, name);
    if (is_dir) {
        printf("d %s\n", path);
        prov_ctx sub = {ctx->p, "", 0};
        snprintf(sub.prefix, sizeof sub.prefix, "%s", path);
        if (dm_rom_provider_list(ctx->p, path, prov_cb, &sub)) ctx->bad = 1;
    } else printf("f %s %llu\n", path, (unsigned long long)size);
    return 0;
}

static int provider_main(const char *mode, int argc, char **argv) {
    int fallback = !strcmp(mode, "prov-info") && argc > 2 ? atoi(argv[2]) : 1;
    int state; char reason[512];
    dm_rom_provider *p = dm_rom_provider_open("", NULL, fallback, &state, reason, sizeof reason);
    if (!strcmp(mode, "prov-info")) {
        printf("state %d\nreason %s\n", state, reason);
        if (p) {
            char info[1024]; dm_rom_provider_info(p, info, sizeof info);
            printf("info %s\nwork %llu\ndump %s\n", info,
                   (unsigned long long)dm_rom_provider_work_size(p),
                   dm_rom_provider_dump_path(p));
        }
        dm_rom_provider_close(p);
        return 0;
    }
    if (!p) { fprintf(stderr, "provider not mounted (state %d): %s\n", state, reason); return 1; }
    int rc = 0;
    if (!strcmp(mode, "prov-list")) {
        prov_ctx ctx = {p, "", 0};
        const char *dir = argc > 2 ? argv[2] : "/";
        if (strcmp(dir, "/")) snprintf(ctx.prefix, sizeof ctx.prefix, "%s", dir);
        if (dm_rom_provider_list(p, dir, prov_cb, &ctx) || ctx.bad) rc = 1;
    } else if (!strcmp(mode, "prov-cat") && argc > 2) {
        uint64_t size = 0;
        dm_rom_provider_file *f = dm_rom_provider_open_file(p, argv[2], &size);
        if (!f) { fprintf(stderr, "prov-cat %s: %s\n", argv[2], errno_name(errno)); rc = 1; }
        else {
            uint8_t buf[65537]; uint64_t off = 0;
            while (off < size) {
                size_t take = size - off > sizeof buf ? sizeof buf : (size_t)(size - off);
                ssize_t r = dm_rom_provider_file_pread(f, off, buf, take);
                if (r <= 0) {
                    fprintf(stderr, "prov-cat read: %s (%s)\n", errno_name(errno),
                            dm_rom_provider_file_error(f));
                    rc = 1; break;
                }
                fwrite(buf, 1, (size_t)r, stdout);
                off += (uint64_t)r;
            }
            dm_rom_provider_file_close(f);
        }
    } else if (!strcmp(mode, "prov-stat") && argc > 2) {
        dm_mount_entry e;
        if (dm_rom_provider_stat(p, argv[2], &e)) { printf("%s\n", errno_name(errno)); rc = 1; }
        else if (e.is_dir) printf("dir\n");
        else printf("file %llu\n", (unsigned long long)e.size);
    } else if (!strcmp(mode, "prov-write") && argc > 3) {
        printf("%s\n", errno_name(dm_rom_provider_write_errno(p, argv[2], atoi(argv[3]))));
    } else { fprintf(stderr, "unknown mode %s\n", mode); rc = 2; }
    dm_rom_provider_close(p);
    return rc;
}

int main(int argc, char **argv) {
    if (argc < 2) { fprintf(stderr, "usage: t_kvpk <mode> ...\n"); return 2; }
    const char *mode = argv[1];
    if (!strncmp(mode, "prov-", 5)) return provider_main(mode, argc, argv);
    if (argc < 3) { fprintf(stderr, "usage: t_kvpk %s <pkg> ...\n", mode); return 2; }
    dm_kvpk *k = open_or_report(argv[2]);
    if (!k) return 1;
    int rc = 0;
    if (!strcmp(mode, "info")) {
        char info[1024]; dm_kvpk_info(k, info, sizeof info);
        printf("%s\n", info);
    } else if (!strcmp(mode, "stat") && argc > 3) {
        dm_mount_entry e;
        if (dm_kvpk_stat(k, argv[3], &e)) { printf("%s\n", errno_name(errno)); rc = 1; }
        else if (e.is_dir) printf("dir\n");
        else printf("file %llu\n", (unsigned long long)e.size);
    } else if (!strcmp(mode, "list")) {
        walk_ctx ctx = {k, "", 0};
        const char *dir = argc > 3 ? argv[3] : "/";
        if (strcmp(dir, "/")) snprintf(ctx.prefix, sizeof ctx.prefix, "%s", dir);
        if (dm_kvpk_list(k, dir, walk_cb, &ctx) || ctx.bad) rc = 1;
    } else if (!strcmp(mode, "cat") && argc > 3) {
        rc = cat_kvpk(k, argv[3], 0, 0, 1);
    } else if (!strcmp(mode, "range") && argc > 5) {
        rc = cat_kvpk(k, argv[3], strtoull(argv[4], NULL, 0),
                      strtoull(argv[5], NULL, 0), 0);
    } else { fprintf(stderr, "unknown mode %s\n", mode); rc = 2; }
    dm_kvpk_close(k);
    return rc;
}
