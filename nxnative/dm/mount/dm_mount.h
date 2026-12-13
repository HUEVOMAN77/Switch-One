// Modo Montaje (KYVREN), Fase 3: a random-access reader for the player's own
// dumps (NSP/XCI/NSZ/XCZ) in the host, so a game can be read from the original
// file with only a block cache in RAM instead of an extracted RomFS folder.
// Design and phase plan: docs/MOUNT_MODE.md. The chain is the one
// porter/mount_meta.py already walks in Python for the control NCA, extended
// to the program NCA: PFS0/HFS0 container -> NCA header (AES-XTS with the
// header_key from the player's prod.keys) -> sections (AES-CTR; key from the
// key area or a common ticket's title key) -> RomFS (IVFC) and ExeFS
// (partition FS) indexes parsed in memory. Reads decrypt (and, for a
// block-compressed NCZ, decompress) only the blocks they cover; decrypted
// blocks sit in an LRU cache sized by DM_MOUNT_BLOCK_CACHE_MB.
//
// Fase 6 adds the layered overlay: given the base dump plus its update
// dump (or one merged dump carrying both), rom is the update's RomFS --
// Base/update selection is CNMT-first with a BKTR-section fallback: a
// real update program NCA carries the BASE title ID in its header (only
// the patch CNMT is titled base|0x800), as nx_extract/LibHac select.
// Every catalogued NCA is logged with title, content type, distribution,
// sections and role/reason, and failed rom operations are logged with
// path and reason (first failures in full, then summaries).
// BKTR (AesCtrEx + indirect bucket trees) virtual section over the base,
// patch ranges winning, original ranges read from the base dump, the same
// precedence the porter's merged extraction packs -- and ExeFS is the
// update's. DLC data NCAs serve their aoc index. A plain full-RomFS update
// (no BKTR) serves as its own layer.
//
// Honest limits (errors say so, nothing is faked):
//   - sparse/compressed sections (FsHeader sparse/compression info) and
//     AesCtrSkipLayerHash variants are refused; a DLC title with several
//     data NCAs mounts only the first for its aoc index (logged).
//   - a stream-compressed NCZ (no NCZBLOCK table) has no random access and is
//     refused; block-compressed NCZ (what nsz writes now) is read by block.
//   - XTS (AesCtrOld) sections are refused.
// Keys live only in this process's memory, are wiped on close, and are never
// logged: an error names the prod.keys entry that is missing, never a value.
#pragma once
#include <stddef.h>
#include <stdint.h>
#include <sys/types.h>

typedef struct dm_mount dm_mount;
typedef struct dm_mount_file dm_mount_file;

typedef struct { int is_dir; uint64_t size; } dm_mount_entry;

// Open a mount over one or more dump files (base first; the newest update
// and the DLC dumps follow, or one merged dump carries them all). keys_path
// is the player's prod.keys; NULL reads
// DM_MOUNT_KEYS. On failure returns NULL and err holds the reason in plain
// words (also logged); errno is set.
dm_mount *dm_mount_open(const char *const *dump_paths, int ndumps, const char *keys_path,
                        char *err, size_t errn);
void dm_mount_close(dm_mount *m);

// The base program title ID whose RomFS/ExeFS this mount serves.
uint64_t dm_mount_title_id(const dm_mount *m);
// Whether the program NCA brought a RomFS section at all (a mount can open
// on its ExeFS alone; that cannot serve the guest `rom` mount).
int dm_mount_has_romfs(const dm_mount *m);
// Whether an update program layer was mounted over the base.
int dm_mount_has_update(const dm_mount *m);
// The RomFS file-table working size (hash tables + directory/file entries),
// as RomFsFileSystem::GetRequiredWorkingMemorySize sizes the cache a game
// hands MountRom; 0 without a RomFS. The host reads through its own index
// and needs no cache, but games size heaps for the real answer.
uint64_t dm_mount_romfs_work_size(const dm_mount *m);
// One line for the log: title, RomFS file/dir counts, ExeFS modules, cache.
void dm_mount_info(const dm_mount *m, char *buf, size_t n);

// RomFS paths are guest paths without the mount name: "/data/x.bin" or
// "data/x.bin"; "/" is the root. Names match exactly (case-sensitive).
// Return 0 on success, -1 with errno (ENOENT for a missing entry).
int dm_mount_stat(dm_mount *m, const char *path, dm_mount_entry *out);
// Existence probe without spending the rom-failure log budget on a miss.
int dm_mount_stat_probe(dm_mount *m, const char *path, dm_mount_entry *out);
// List a directory's children (subdirectories first, then files, each in the
// RomFS table's own order). The callback returns nonzero to stop early.
int dm_mount_list(dm_mount *m, const char *dir,
                  int (*cb)(void *ctx, const char *name, int is_dir, uint64_t size), void *ctx);

// A RomFS file opened for repeated range reads. Thread-safe: several threads
// may pread the same file (and the same mount) at once.
dm_mount_file *dm_mount_open_file(dm_mount *m, const char *path, uint64_t *size_out);
ssize_t dm_mount_file_pread(dm_mount_file *f, uint64_t off, void *buf, size_t n);
void dm_mount_file_close(dm_mount_file *f);
// One-shot range read of a RomFS file by path; short only at end of file.
ssize_t dm_mount_pread(dm_mount *m, const char *path, uint64_t off, void *buf, size_t n);

// DLC (add-on content) layers by aoc index (title ID = base + 0x1000 +
// index): the indices mounted, and the same stat/list/open/work-size
// operations against that DLC's RomFS. ENOENT for an index not mounted.
int dm_mount_aoc_indices(const dm_mount *m, int *out, int max);
uint64_t dm_mount_aoc_work_size(const dm_mount *m, int index);
int dm_mount_aoc_stat(dm_mount *m, int index, const char *path, dm_mount_entry *out);
int dm_mount_aoc_stat_probe(dm_mount *m, int index, const char *path, dm_mount_entry *out);
int dm_mount_aoc_list(dm_mount *m, int index, const char *dir,
                      int (*cb)(void *ctx, const char *name, int is_dir, uint64_t size), void *ctx);
dm_mount_file *dm_mount_aoc_open_file(dm_mount *m, int index, const char *path, uint64_t *size_out);

// The ExeFS as a virtual directory of module files (main, sdk, rtld, ...):
// list them, and read ranges of one by name. This is what the runtime NSO
// phase will load from; nothing here executes them.
int dm_mount_exefs_list(dm_mount *m,
                        int (*cb)(void *ctx, const char *name, int is_dir, uint64_t size), void *ctx);
ssize_t dm_mount_exefs_pread(dm_mount *m, const char *name, uint64_t off, void *buf, size_t n,
                             uint64_t *size_out);

// AES-128 and SHA-256 known-answer checks (FIPS-197 / FIPS-180-4 vectors),
// for the test harness and a phone-side sanity log. 0 = all pass.
int dm_mount_selftest(char *err, size_t errn);
