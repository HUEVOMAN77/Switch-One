// Modo Montaje (KYVREN), Fase 4: see dm_rom_provider.h. The provider owns
// one dm_mount for the process's life in the host (hle_fs.c never closes
// it, as the mount table is permanent); the test harness closes its own.
#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#include "dm_rom_provider.h"
#include "dm_kvpk.h"
#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

struct dm_rom_provider {
    dm_mount *mount;   // the mounted dump, or NULL when kvpk serves
    dm_kvpk *kvpk;     // the KVPK package (DM_ROMFS_KVPK), or NULL
    char *dump_path;
    int aoc_index;   // -1: rom; otherwise the DLC index served
    int shared;      // an aoc provider: the mount belongs to the rom provider
};

struct dm_rom_provider_file {
    dm_mount_file *mount_file;   // exactly one of the two is set
    dm_kvpk_file *kvpk_file;
};

static void say(char *reason, size_t reasonn, const char *text) {
    if (reason && reasonn) snprintf(reason, reasonn, "%s", text);
}

dm_rom_provider *dm_rom_provider_open(const char *dump_path, const char *keys_path,
                                      int fallback_exists, int *state,
                                      char *reason, size_t reasonn) {
    if (state) *state = DM_ROM_CLASSIC;
    say(reason, reasonn, "");
    // KVPK (paquete comprimido propio): DM_ROMFS_KVPK naming a package
    // wins over any dump list -- the pack was built to be served from the
    // package. A package that does not open falls back to the classic
    // folder exactly as a dump that does not mount, reason said; it never
    // silently tries the dump list instead.
    const char *kvpk_path = getenv("DM_ROMFS_KVPK");
    if (kvpk_path && *kvpk_path) {
        char err[512];
        dm_kvpk *k = dm_kvpk_open(kvpk_path, err, sizeof err);
        if (!k) {
            say(reason, reasonn, err);
            if (state) *state = fallback_exists ? DM_ROM_FALLBACK : DM_ROM_FAILED;
            return NULL;
        }
        dm_rom_provider *p = calloc(1, sizeof *p);
        if (!p || !(p->dump_path = strdup(kvpk_path))) {
            free(p);
            dm_kvpk_close(k);
            say(reason, reasonn, "kvpk: out of memory for the rom provider");
            if (state) *state = fallback_exists ? DM_ROM_FALLBACK : DM_ROM_FAILED;
            errno = ENOMEM;
            return NULL;
        }
        p->kvpk = k;
        p->aoc_index = -1;
        if (state) *state = DM_ROM_MOUNTED;
        return p;
    }
    if (!dump_path || !*dump_path) return NULL;   // classic: no mount requested
    char err[512];
    // ':'-separated dump list: base, newest update, DLC (Fase 6). A dump
    // path with a ':' in it cannot be named this way; shared storage on
    // Android (where dumps live) forbids ':' in file names anyway.
    char *list = strdup(dump_path);
    const char *paths[64];
    int npaths = 0;
    int too_many = 0;
    if (list) {
        char *save = NULL;
        for (char *tok = strtok_r(list, ":", &save); tok;
             tok = strtok_r(NULL, ":", &save))
            if (*tok) { if (npaths < 64) paths[npaths++] = tok; else too_many = 1; }
    }
    if (too_many) {   // never silently drop the update/DLC at the end of the list
        free(list);
        say(reason, reasonn, "mount: more than 64 dump files given");
        if (state) *state = fallback_exists ? DM_ROM_FALLBACK : DM_ROM_FAILED;
        errno = EINVAL;
        return NULL;
    }
    dm_mount *m = npaths ? dm_mount_open(paths, npaths, keys_path, err, sizeof err) : NULL;
    if (!npaths) snprintf(err, sizeof err, "mount: no dump file given");
    free(list);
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
    p->aoc_index = -1;
    if (state) *state = DM_ROM_MOUNTED;
    return p;
}

void dm_rom_provider_close(dm_rom_provider *p) {
    if (!p) return;
    if (!p->shared) { dm_mount_close(p->mount); dm_kvpk_close(p->kvpk); }
    free(p->dump_path);
    free(p);
}

const char *dm_rom_provider_dump_path(const dm_rom_provider *p) {
    return p ? p->dump_path : "";
}

void dm_rom_provider_info(const dm_rom_provider *p, char *buf, size_t n) {
    if (!p) { snprintf(buf, n, "mount: not open"); return; }
    if (p->kvpk) { dm_kvpk_info(p->kvpk, buf, n); return; }
    dm_mount_info(p->mount, buf, n);
}

uint64_t dm_rom_provider_title_id(const dm_rom_provider *p) {
    return p && !p->kvpk ? dm_mount_title_id(p->mount) : 0;
}

uint64_t dm_rom_provider_work_size(const dm_rom_provider *p) {
    if (!p) return 0;
    if (p->kvpk) return dm_kvpk_work_size(p->kvpk);
    return p->aoc_index >= 0 ? dm_mount_aoc_work_size(p->mount, p->aoc_index)
                             : dm_mount_romfs_work_size(p->mount);
}
int dm_rom_provider_aoc_indices(dm_rom_provider *p, int *out, int max) {
    return p && !p->kvpk ? dm_mount_aoc_indices(p->mount, out, max) : 0;
}
dm_rom_provider *dm_rom_provider_aoc_open(dm_rom_provider *p, int index) {
    if (!p || p->kvpk) { errno = p ? ENOENT : EINVAL; return NULL; }
    int indices[256];
    int n = dm_mount_aoc_indices(p->mount, indices, 256);
    int found = 0;
    for (int i = 0; i < n && i < 256; i++) if (indices[i] == index) found = 1;
    if (!found) { errno = ENOENT; return NULL; }
    dm_rom_provider *a = calloc(1, sizeof *a);
    if (!a || !(a->dump_path = strdup(p->dump_path))) {
        free(a); errno = ENOMEM; return NULL;
    }
    a->mount = p->mount;
    a->aoc_index = index;
    a->shared = 1;
    return a;
}

int dm_rom_provider_stat(dm_rom_provider *p, const char *rest, dm_mount_entry *out) {
    if (!p || !rest || !out) { errno = EINVAL; return -1; }
    if (p->kvpk) return dm_kvpk_stat(p->kvpk, rest, out);
    return p->aoc_index >= 0 ? dm_mount_aoc_stat(p->mount, p->aoc_index, rest, out)
                             : dm_mount_stat(p->mount, rest, out);
}

int dm_rom_provider_list(dm_rom_provider *p, const char *rest,
                         int (*cb)(void *ctx, const char *name, int is_dir, uint64_t size),
                         void *ctx) {
    if (!p || !rest || !cb) { errno = EINVAL; return -1; }
    if (p->kvpk) return dm_kvpk_list(p->kvpk, rest, cb, ctx);
    return p->aoc_index >= 0 ? dm_mount_aoc_list(p->mount, p->aoc_index, rest, cb, ctx)
                             : dm_mount_list(p->mount, rest, cb, ctx);
}

dm_rom_provider_file *dm_rom_provider_open_file(dm_rom_provider *p, const char *rest,
                                                uint64_t *size_out) {
    if (!p || !rest) { errno = EINVAL; return NULL; }
    dm_rom_provider_file *f = calloc(1, sizeof *f);
    if (!f) { errno = ENOMEM; return NULL; }
    if (p->kvpk) f->kvpk_file = dm_kvpk_open_file(p->kvpk, rest, size_out);
    else f->mount_file = p->aoc_index >= 0
        ? dm_mount_aoc_open_file(p->mount, p->aoc_index, rest, size_out)
        : dm_mount_open_file(p->mount, rest, size_out);
    if (!f->mount_file && !f->kvpk_file) { int e = errno; free(f); errno = e; return NULL; }
    return f;
}

ssize_t dm_rom_provider_file_pread(dm_rom_provider_file *f, uint64_t off, void *buf, size_t n) {
    if (!f) { errno = EINVAL; return -1; }
    return f->kvpk_file ? dm_kvpk_file_pread(f->kvpk_file, off, buf, n)
                        : dm_mount_file_pread(f->mount_file, off, buf, n);
}

void dm_rom_provider_file_close(dm_rom_provider_file *f) {
    if (!f) return;
    dm_mount_file_close(f->mount_file);
    dm_kvpk_file_close(f->kvpk_file);
    free(f);
}

const char *dm_rom_provider_file_error(const dm_rom_provider_file *f) {
    if (f && f->kvpk_file) return dm_kvpk_file_error(f->kvpk_file);
    return "rom read failed";   // the mount reader logs its own reason
}

int dm_rom_provider_write_errno(dm_rom_provider *p, const char *rest, int create) {
    if (create && p && rest) {
        dm_mount_entry e;
        int found = p->kvpk ? !dm_kvpk_stat(p->kvpk, rest, &e)
            : p->aoc_index >= 0
            ? !dm_mount_aoc_stat_probe(p->mount, p->aoc_index, rest, &e)
            : !dm_mount_stat_probe(p->mount, rest, &e);
        if (found) return EEXIST;  // probe: a miss is not a failed rom read
    }
    return EROFS;
}
