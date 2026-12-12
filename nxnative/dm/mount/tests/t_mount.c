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
#include "../dm_mount.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

static dm_mount *open_or_die(const char *keys, const char *dump) {
    char err[512];
    const char *paths[1] = {dump};
    dm_mount *m = dm_mount_open(paths, 1, keys, err, sizeof err);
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
    dm_mount *m = open_or_die(argv[2], argv[3]);
    int rc = 0;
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
