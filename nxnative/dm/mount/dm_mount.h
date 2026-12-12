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
// Honest limits of this phase (errors say so, nothing is faked):
//   - a BKTR (AesCtrEx) section of a plain NCA -- an update's program RomFS --
//     is not read yet: that is the update overlay of a later phase. The same
//     content inside an NCZ reads fine, because nsz stores it as plain CTR
//     parts with their keys in the clear and the plaintext is what we read.
//   - a stream-compressed NCZ (no NCZBLOCK table) has no random access and is
//     refused; block-compressed NCZ (what nsz writes now) is read by block.
//   - sparse/compressed sections and XTS (AesCtrOld) sections are refused.
//   - only the base program NCA's RomFS/ExeFS are served. Update/DLC NCAs in
//     the dumps given are catalogued (and counted in the log) for the overlay
//     phase; they are not merged yet.
// Keys live only in this process's memory, are wiped on close, and are never
// logged: an error names the prod.keys entry that is missing, never a value.
#pragma once
#include <stddef.h>
#include <stdint.h>
#include <sys/types.h>

typedef struct dm_mount dm_mount;
typedef struct dm_mount_file dm_mount_file;

typedef struct { int is_dir; uint64_t size; } dm_mount_entry;

// Open a mount over one or more dump files (base first; update/DLC dumps may
// follow and are catalogued). keys_path is the player's prod.keys; NULL reads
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
