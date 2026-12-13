// Modo Montaje (KYVREN), Fase 4: the mounted dump as the provider of the
// guest `rom` mount. dm_mount.c (Fase 3) is the random-access reader; this
// layer is the decision and the guest-path semantics hle_fs.c serves from:
// open the dump named by DM_ROMFS_MOUNT, and either serve `rom` from its
// RomFS index or say plainly why not and let the classic extracted folder
// serve instead (the fallback). It lives beside the reader, not inside
// hle_fs.c, so the semantics are testable with a host cc against synthetic
// dumps (tests/test_mount.py); hle_fs.c only maps these answers onto the
// nn::fs results and handles it already has.
//
// The same provider also serves the KVPK compressed package
// (dm_kvpk.h): when DM_ROMFS_KVPK names a romfs.kvpk, rom comes from the
// package instead of a dump list, with the same semantics, the same
// fallback to the classic folder when it does not open, and the same
// failure state when there is no folder either -- so the JNI pre-check
// (dm_rom_provider_open) covers a damaged package exactly as it covers a
// damaged dump. DM_ROMFS_KVPK unset and no dump named is the classic
// route, untouched. A KVPK carries no DLC: aoc answers as classic.
//
// Guest paths here are the part after the mount name ("rom:/data/x" arrives
// as "/data/x"); names match exactly, "." and ".." walk the RomFS tree as
// the real filesystem's do, and going above the root is ENOENT -- the same
// answers the folder path gives. Writes never land: the mount is read-only,
// a create over an existing entry is EEXIST (the one failure a game
// understands on a read-only mount, as hle_fs.c's RW_CREATE), everything
// else is EROFS.
#pragma once
#include "dm_mount.h"
#include <stddef.h>
#include <stdint.h>
#include <sys/types.h>

typedef struct dm_rom_provider dm_rom_provider;
typedef struct dm_rom_provider_file dm_rom_provider_file;

// What opening the provider decided; hle_fs.c logs it and serves accordingly.
enum {
    DM_ROM_CLASSIC = 0,   // no dump or package named: the folder serves, as always
    DM_ROM_MOUNTED = 1,   // the dump or KVPK opened: it serves `rom`
    DM_ROM_FALLBACK = 2,  // it did not open; the folder serves, reason said
    DM_ROM_FAILED = 3,    // it did not open and there is no folder either
};

// Open the provider for a dump path list (NULL/empty = classic, no mount
// requested): the base dump, then the newest update and the DLC dumps,
// ':'-separated as DM_ROMFS_MOUNT carries them (Fase 6 overlay; one merged
// dump is a list of one). keys_path is the player's prod.keys (NULL reads
// DM_MOUNT_KEYS,
// as dm_mount_open does). fallback_exists says whether the classic RomFS
// folder is there to fall back to. Returns the provider only when mounted;
// *state says which case it was and reason (when given) carries the plain
// words for the log -- a missing prod.keys entry is named, never valued.
dm_rom_provider *dm_rom_provider_open(const char *dump_path, const char *keys_path,
                                      int fallback_exists, int *state,
                                      char *reason, size_t reasonn);
void dm_rom_provider_close(dm_rom_provider *p);

// The dump this provider serves from, and the reader's one-line summary.
const char *dm_rom_provider_dump_path(const dm_rom_provider *p);
void dm_rom_provider_info(const dm_rom_provider *p, char *buf, size_t n);
uint64_t dm_rom_provider_title_id(const dm_rom_provider *p);
// The RomFS file-table size a QueryMountRomCacheSize should answer for this
// mount (the real cache a game sizes its heap for; the host needs none).
uint64_t dm_rom_provider_work_size(const dm_rom_provider *p);

// Guest-path operations against the mounted index. 0 on success, -1 with
// errno (ENOENT missing, ENOTDIR a file where a directory was asked).
int dm_rom_provider_stat(dm_rom_provider *p, const char *rest, dm_mount_entry *out);
int dm_rom_provider_list(dm_rom_provider *p, const char *rest,
                         int (*cb)(void *ctx, const char *name, int is_dir, uint64_t size),
                         void *ctx);
// A file for range reads, whichever backend serves rom (the mounted
// dump or the KVPK package); thread-safe, short only at end of file.
// NULL with errno: ENOENT missing, EISDIR the path is a directory. A
// failed read's exact reason is dm_rom_provider_file_error's.
dm_rom_provider_file *dm_rom_provider_open_file(dm_rom_provider *p, const char *rest,
                                                uint64_t *size_out);
ssize_t dm_rom_provider_file_pread(dm_rom_provider_file *f, uint64_t off, void *buf, size_t n);
void dm_rom_provider_file_close(dm_rom_provider_file *f);
const char *dm_rom_provider_file_error(const dm_rom_provider_file *f);
// The errno a write to this path answers: EEXIST for a create over an
// existing entry, EROFS for every other write. Never 0.
int dm_rom_provider_write_errno(dm_rom_provider *p, const char *rest, int create);

// DLC mounted beside rom (Fase 6): the aoc indices the dumps carry, and a
// provider serving one index's RomFS (same stat/list/open/write answers).
// The aoc provider shares the rom provider's mount: closing it does not
// close the mount, and it must not outlive the rom provider. NULL when the
// index is not mounted (the classic aoc folder then serves, or not found).
int dm_rom_provider_aoc_indices(dm_rom_provider *p, int *out, int max);
dm_rom_provider *dm_rom_provider_aoc_open(dm_rom_provider *p, int index);
