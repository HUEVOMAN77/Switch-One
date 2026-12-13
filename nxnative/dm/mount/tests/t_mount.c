// Test harness for the mount reader (tests/test_mount.py drives it against
// synthetic dumps built in Python; no real keys or games anywhere).
//   t_mount selftest
//   t_mount info   <keys> <dump...>
//   t_mount list   <keys> <dump> [dir]        recursive "d <path>" / "f <path> <size>"
//   t_mount cat    <keys> <dump> <path>       file bytes to stdout
//   t_mount range  <keys> <dump> <path> <off> <len>
//   t_mount exefs-list <keys> <dump>
//   t_mount exefs-cat  <keys> <dump> <name>
//   t_mount bench  <keys> <dump> <iters>      mean open+close time, ms
//   t_mount fail-probe <keys> <dump> <n>      stat a missing rom path n times (failure-log bound)
//   t_mount prov-info  <keys> <dump|-> <fallback 0|1>   the Fase 4 provider decision
//   t_mount prov-list  <keys> <dump> [dir]    recursive listing via the provider
//   t_mount prov-cat   <keys> <dump> <path>   file bytes via the provider
//   t_mount prov-range <keys> <dump> <path> <off> <len>
//   t_mount prov-stat  <keys> <dump> <path>   "dir" / "file <size>", errno name on failure
//   t_mount prov-write <keys> <dump> <path> <create 0|1>   the write errno, by name
//   <dump> may be a ':'-separated list (base:update:dlc, Fase 6 layers)
//   t_mount prov-aoc-indices <keys> <dumps>   mounted DLC indices, one per line
//   t_mount prov-aoc-list <keys> <dumps> <index>
//   t_mount prov-aoc-cat  <keys> <dumps> <index> <path>
#include "../dm_mount.h"
#include "../dm_rom_provider.h"
#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

static dm_mount *open_or_die(const char *keys, const char *dump) {
    char err[512];
    // ':'-separated dump list, as DM_ROMFS_MOUNT carries it (Fase 6 layers).
    char *list = strdup(dump);
    const char *paths[64]; int npaths = 0;
    char *save = NULL;
    for (char *tok = strtok_r(list, ":", &save); tok && npaths < 64; tok = strtok_r(NULL, ":", &save))
        if (*tok) paths[npaths++] = tok;
    dm_mount *m = dm_mount_open(paths, npaths, keys, err, sizeof err);
    free(list);
    if (!m) { fprintf(stderr, "open failed: %s\n", err); exit(1); }
    return m;
}
typedef struct { dm_mount *m; char prefix[1024]; int bad; } walk_ctx;
static int walk_cb(void *vctx, const char *name, int is_dir, uint64_t size) {
    walk_ctx *ctx = vctx;
    char path[1024];
    snprintf(path, sizeof path, "%s/%s", ctx->prefix, name);
    if (is_dir) {
        printf("d %s\n", path);
        walk_ctx sub = {ctx->m, "", 0};
        snprintf(sub.prefix, sizeof sub.prefix, "%s", path);
        if (dm_mount_list(ctx->m, path, walk_cb, &sub)) ctx->bad = 1;
    } else printf("f %s %llu\n", path, (unsigned long long)size);
    return 0;
}
static int print_cb(void *ctx, const char *name, int is_dir, uint64_t size) {
    (void)ctx; (void)is_dir;
    printf("%s %llu\n", name, (unsigned long long)size);
    return 0;
}
static int dump_range(dm_mount *m, const char *path, uint64_t off, uint64_t len, int exefs) {
    uint8_t buf[65536];
    while (len) {
        size_t take = len > sizeof buf ? sizeof buf : (size_t)len;
        ssize_t r = exefs ? dm_mount_exefs_pread(m, path, off, buf, take, NULL)
                          : dm_mount_pread(m, path, off, buf, take);
        if (r < 0) { perror("read"); return 1; }
        if (r == 0) break;
        fwrite(buf, 1, (size_t)r, stdout);
        off += (uint64_t)r; len -= (uint64_t)r;
    }
    return 0;
}

// ---- Fase 4 provider modes -------------------------------------------------
typedef struct { dm_rom_provider *p; char prefix[1024]; int bad; } prov_walk_ctx;
static int prov_walk_cb(void *vctx, const char *name, int is_dir, uint64_t size) {
    prov_walk_ctx *ctx = vctx;
    char path[1024];
    snprintf(path, sizeof path, "%s/%s", ctx->prefix, name);
    if (is_dir) {
        printf("d %s\n", path);
        prov_walk_ctx sub = {ctx->p, "", 0};
        snprintf(sub.prefix, sizeof sub.prefix, "%s", path);
        if (dm_rom_provider_list(ctx->p, path, prov_walk_cb, &sub)) ctx->bad = 1;
    } else printf("f %s %llu\n", path, (unsigned long long)size);
    return 0;
}
static const char *errno_name(int e) {
    switch (e) {
        case ENOENT: return "ENOENT";
        case ENOTDIR: return "ENOTDIR";
        case EISDIR: return "EISDIR";
        case EEXIST: return "EEXIST";
        case EROFS: return "EROFS";
        case EINVAL: return "EINVAL";
        default: return "EOTHER";
    }
}
static int provider_main(const char *mode, int argc, char **argv) {
    const char *keys = argv[2];
    const char *dump = !strcmp(argv[3], "-") ? "" : argv[3];
    int fallback = argc > 4 && !strcmp(mode, "prov-info") ? atoi(argv[4]) : 1;
    int state; char reason[512];
    dm_rom_provider *p = dm_rom_provider_open(dump, keys, fallback, &state, reason, sizeof reason);
    if (!strcmp(mode, "prov-info")) {
        printf("state %d\nreason %s\n", state, reason);
        if (p) printf("title %016llX\nwork %llu\ndump %s\n",
                      (unsigned long long)dm_rom_provider_title_id(p),
                      (unsigned long long)dm_rom_provider_work_size(p),
                      dm_rom_provider_dump_path(p));
        dm_rom_provider_close(p);
        return 0;
    }
    if (!p) { fprintf(stderr, "provider not mounted (state %d): %s\n", state, reason); return 1; }
    int rc = 0;
    if (!strcmp(mode, "prov-aoc-indices")) {
        int indices[256]; int n = dm_rom_provider_aoc_indices(p, indices, 256);
        for (int i = 0; i < n && i < 256; i++) printf("%d\n", indices[i]);
        dm_rom_provider_close(p);
        return 0;
    }
    if (!strncmp(mode, "prov-aoc-", 9) && argc > 4) {
        // prov-aoc-cat <keys> <dumps> <index> <path>; prov-aoc-list likewise
        dm_rom_provider *a = dm_rom_provider_aoc_open(p, atoi(argv[4]));
        if (!a) { fprintf(stderr, "aoc %s: %s\n", argv[4], errno_name(errno)); dm_rom_provider_close(p); return 1; }
        if (!strcmp(mode, "prov-aoc-list")) {
            prov_walk_ctx ctx = {a, "", 0};
            if (dm_rom_provider_list(a, "/", prov_walk_cb, &ctx) || ctx.bad) rc = 1;
        } else if (!strcmp(mode, "prov-aoc-cat") && argc > 5) {
            uint64_t size = 0;
            dm_rom_provider_file *f = dm_rom_provider_open_file(a, argv[5], &size);
            if (!f) { fprintf(stderr, "prov-aoc-cat %s: %s\n", argv[5], errno_name(errno)); rc = 1; }
            else {
                uint8_t buf[65536]; uint64_t off = 0;
                while (off < size) {
                    size_t take = size - off > sizeof buf ? sizeof buf : (size_t)(size - off);
                    ssize_t r = dm_rom_provider_file_pread(f, off, buf, take);
                    if (r <= 0) { rc = 1; break; }
                    fwrite(buf, 1, (size_t)r, stdout);
                    off += (uint64_t)r;
                }
                dm_rom_provider_file_close(f);
            }
        } else rc = 2;
        dm_rom_provider_close(a);
        dm_rom_provider_close(p);
        return rc;
    }
    if (!strcmp(mode, "prov-list")) {
        prov_walk_ctx ctx = {p, "", 0};
        const char *dir = argc > 4 ? argv[4] : "/";
        if (strcmp(dir, "/")) snprintf(ctx.prefix, sizeof ctx.prefix, "%s", dir);
        if (dm_rom_provider_list(p, dir, prov_walk_cb, &ctx) || ctx.bad) { perror("prov-list"); rc = 1; }
    } else if (!strcmp(mode, "prov-cat") && argc > 4) {
        uint64_t size = 0;
        dm_rom_provider_file *f = dm_rom_provider_open_file(p, argv[4], &size);
        if (!f) { fprintf(stderr, "prov-cat %s: %s\n", argv[4], errno_name(errno)); rc = 1; }
        else {
            uint8_t buf[65536]; uint64_t off = 0;
            while (off < size) {
                size_t take = size - off > sizeof buf ? sizeof buf : (size_t)(size - off);
                ssize_t r = dm_rom_provider_file_pread(f, off, buf, take);
                if (r <= 0) { rc = 1; break; }
                fwrite(buf, 1, (size_t)r, stdout);
                off += (uint64_t)r;
            }
            dm_rom_provider_file_close(f);
        }
    } else if (!strcmp(mode, "prov-range") && argc > 6) {
        dm_rom_provider_file *f = dm_rom_provider_open_file(p, argv[4], NULL);
        if (!f) { fprintf(stderr, "prov-range %s: %s\n", argv[4], errno_name(errno)); rc = 1; }
        else {
            uint64_t off = strtoull(argv[5], NULL, 0), len = strtoull(argv[6], NULL, 0);
            uint8_t buf[65536];
            while (len) {
                size_t take = len > sizeof buf ? sizeof buf : (size_t)len;
                ssize_t r = dm_rom_provider_file_pread(f, off, buf, take);
                if (r < 0) { rc = 1; break; }
                if (!r) break;
                fwrite(buf, 1, (size_t)r, stdout);
                off += (uint64_t)r; len -= (uint64_t)r;
            }
            dm_rom_provider_file_close(f);
        }
    } else if (!strcmp(mode, "prov-stat") && argc > 4) {
        dm_mount_entry e;
        if (dm_rom_provider_stat(p, argv[4], &e)) { printf("%s\n", errno_name(errno)); rc = 1; }
        else if (e.is_dir) printf("dir\n");
        else printf("file %llu\n", (unsigned long long)e.size);
    } else if (!strcmp(mode, "prov-write") && argc > 5) {
        printf("%s\n", errno_name(dm_rom_provider_write_errno(p, argv[4], atoi(argv[5]))));
    } else { fprintf(stderr, "unknown mode %s\n", mode); rc = 2; }
    dm_rom_provider_close(p);
    return rc;
}
int main(int argc, char **argv) {
    if (argc < 2) { fprintf(stderr, "usage: t_mount <mode> ...\n"); return 2; }
    const char *mode = argv[1];
    char err[512];
    if (!strcmp(mode, "selftest")) {
        if (dm_mount_selftest(err, sizeof err)) { fprintf(stderr, "%s\n", err); return 1; }
        printf("selftest ok\n");
        return 0;
    }
    if (!strcmp(mode, "info") && argc >= 4) {
        dm_mount *m = dm_mount_open((const char *const *)argv + 3, argc - 3, argv[2], err, sizeof err);
        if (!m) { fprintf(stderr, "open failed: %s\n", err); return 1; }
        char info[1024];
        dm_mount_info(m, info, sizeof info);
        printf("%s\ntitle %016llX\n", info, (unsigned long long)dm_mount_title_id(m));
        dm_mount_close(m);
        return 0;
    }
    if (argc < 4) { fprintf(stderr, "usage: t_mount %s <keys> <dump> ...\n", mode); return 2; }
    if (!strncmp(mode, "prov-", 5)) return provider_main(mode, argc, argv);
    dm_mount *m = open_or_die(argv[2], argv[3]);
    int rc = 0;
    if (!strcmp(mode, "fail-probe") && argc > 4) {
        int n = atoi(argv[4]);
        for (int i = 0; i < n; i++) {
            dm_mount_entry e;
            char path[64];
            snprintf(path, sizeof path, "/missing/probe-%d.bin", i);
            if (!dm_mount_stat(m, path, &e)) rc = 1;
        }
        printf("probed %d\n", n);
        dm_mount_close(m);
        return rc;
    }
    if (!strcmp(mode, "list")) {
        walk_ctx ctx = {m, "", 0};
        const char *dir = argc > 4 ? argv[4] : "/";
        if (strcmp(dir, "/")) snprintf(ctx.prefix, sizeof ctx.prefix, "%s", dir);
        if (dm_mount_list(m, dir, walk_cb, &ctx) || ctx.bad) { perror("list"); rc = 1; }
    } else if (!strcmp(mode, "cat") && argc > 4) {
        dm_mount_entry st;
        if (dm_mount_stat(m, argv[4], &st) || st.is_dir) { fprintf(stderr, "stat %s failed\n", argv[4]); rc = 1; }
        else rc = dump_range(m, argv[4], 0, st.size, 0);
    } else if (!strcmp(mode, "range") && argc > 6) {
        rc = dump_range(m, argv[4], strtoull(argv[5], NULL, 0), strtoull(argv[6], NULL, 0), 0);
    } else if (!strcmp(mode, "exefs-list")) {
        if (dm_mount_exefs_list(m, print_cb, NULL)) { perror("exefs-list"); rc = 1; }
    } else if (!strcmp(mode, "exefs-cat") && argc > 4) {
        uint64_t size = 0;
        if (dm_mount_exefs_pread(m, argv[4], 0, NULL, 0, &size) < 0) { perror("exefs-cat"); rc = 1; }
        else rc = dump_range(m, argv[4], 0, size, 1);
    } else if (!strcmp(mode, "bench") && argc > 4) {
        int iters = atoi(argv[4]);
        dm_mount_close(m);
        struct timespec t0, t1;
        clock_gettime(CLOCK_MONOTONIC, &t0);
        for (int i = 0; i < iters; i++) {
            dm_mount *mm = open_or_die(argv[2], argv[3]);
            dm_mount_close(mm);
        }
        clock_gettime(CLOCK_MONOTONIC, &t1);
        double ms = ((t1.tv_sec - t0.tv_sec) * 1000.0 + (t1.tv_nsec - t0.tv_nsec) / 1e6) / iters;
        printf("open+close %.2f ms mean over %d\n", ms, iters);
        return 0;
    } else { fprintf(stderr, "unknown mode %s\n", mode); rc = 2; }
    dm_mount_close(m);
    return rc;
}
