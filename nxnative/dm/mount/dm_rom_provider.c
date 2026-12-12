// Modo Montaje (KYVREN), Fase 4: see dm_rom_provider.h. The provider owns
// one dm_mount for the process's life in the host (hle_fs.c never closes
// it, as the mount table is permanent); the test harness closes its own.
#include "dm_rom_provider.h"
#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

struct dm_rom_provider {
    dm_mount *mount;
    char *dump_path;
};

static void say(char *reason, size_t reasonn, const char *text) {
    if (reason && reasonn) snprintf(reason, reasonn, "%s", text);
}

dm_rom_provider *dm_rom_provider_open(const char *dump_path, const char *keys_path,
                                      int fallback_exists, int *state,
                                      char *reason, size_t reasonn) {
    if (state) *state = DM_ROM_CLASSIC;
    say(reason, reasonn, "");
    if (!dump_path || !*dump_path) return NULL;   // classic: no mount requested
    char err[512];
    const char *paths[1] = {dump_path};
    dm_mount *m = dm_mount_open(paths, 1, keys_path, err, sizeof err);
    if (m && !dm_mount_has_romfs(m)) {
        // A program NCA with only an ExeFS section opens in the reader (the
        // NSO phase will want it), but it cannot serve `rom`: say so and
        // fall back instead of serving an empty filesystem.
        snprintf(err, sizeof err,
                 "mount: %s has no RomFS section to serve rom from", dump_path);
        dm_mount_close(m);
        m = NULL;
        errno = EINVAL;
    }
    if (!m) {
        say(reason, reasonn, err);
        if (state) *state = fallback_exists ? DM_ROM_FALLBACK : DM_ROM_FAILED;
        return NULL;
    }
    dm_rom_provider *p = calloc(1, sizeof *p);
    if (!p || !(p->dump_path = strdup(dump_path))) {
        free(p);
        dm_mount_close(m);
        say(reason, reasonn, "mount: out of memory for the rom provider");
        if (state) *state = fallback_exists ? DM_ROM_FALLBACK : DM_ROM_FAILED;
        errno = ENOMEM;
        return NULL;
    }
    p->mount = m;
    if (state) *state = DM_ROM_MOUNTED;
    return p;
}

void dm_rom_provider_close(dm_rom_provider *p) {
    if (!p) return;
    dm_mount_close(p->mount);
    free(p->dump_path);
    free(p);
}

const char *dm_rom_provider_dump_path(const dm_rom_provider *p) {
    return p ? p->dump_path : "";
}

void dm_rom_provider_info(const dm_rom_provider *p, char *buf, size_t n) {
    if (!p) { snprintf(buf, n, "mount: not open"); return; }
    dm_mount_info(p->mount, buf, n);
}

uint64_t dm_rom_provider_title_id(const dm_rom_provider *p) {
    return p ? dm_mount_title_id(p->mount) : 0;
}

uint64_t dm_rom_provider_work_size(const dm_rom_provider *p) {
    return p ? dm_mount_romfs_work_size(p->mount) : 0;
}

int dm_rom_provider_stat(dm_rom_provider *p, const char *rest, dm_mount_entry *out) {
    if (!p || !rest || !out) { errno = EINVAL; return -1; }
    return dm_mount_stat(p->mount, rest, out);
}

int dm_rom_provider_list(dm_rom_provider *p, const char *rest,
                         int (*cb)(void *ctx, const char *name, int is_dir, uint64_t size),
                         void *ctx) {
    if (!p || !rest || !cb) { errno = EINVAL; return -1; }
    return dm_mount_list(p->mount, rest, cb, ctx);
}

dm_mount_file *dm_rom_provider_open_file(dm_rom_provider *p, const char *rest,
                                         uint64_t *size_out) {
    if (!p || !rest) { errno = EINVAL; return NULL; }
    return dm_mount_open_file(p->mount, rest, size_out);
}

int dm_rom_provider_write_errno(dm_rom_provider *p, const char *rest, int create) {
    if (create && p && rest) {
        dm_mount_entry e;
        if (!dm_mount_stat(p->mount, rest, &e)) return EEXIST;
    }
    return EROFS;
}
