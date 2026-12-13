// Paquete comprimido propio KVPK v1 (KYVREN): the proven classic package
// (the extracted RomFS folder a game already runs from) stored compressed
// as one file, romfs.kvpk, instead of thousands of loose files. It is not
// a Nintendo container and nothing here parses one: the porter packs the
// classic RomFS tree it already produced, the host serves `rom` from the
// package through dm_rom_provider (DM_ROMFS_KVPK=<path>), and the classic
// folder stays the fallback when the package does not open.
//
// Format v1 (all integers little-endian, no padding):
//   header, 128 bytes: magic 'KVPK', u32 version=1, u32 block_size=262144,
//     u32 file_count, u32 block_count, u64 total_raw, u64 index_off,
//     u64 index_len, sha256(index)[32] at offset 44, zeroes to 128.
//   The virtual stream is the files concatenated in posix path order (no
//     leading '/'), cut into block_size blocks; each block is stored raw
//     or as one zstd frame.
//   index: file_count entries {u16 path_len, path, u64 stream_off,
//     u64 size, u8 kind 0=file 1=directory}, then block_count entries
//     {u64 comp_off, u32 comp_len, u32 raw_len, u8 codec 0=raw 1=zstd,
//     sha256(raw block)[32]}. comp_off is absolute in the package file.
//
// Every block's sha256 is verified when it is decompressed: a damaged
// block is an EIO with the exact reason (dm_kvpk_file_error), never
// silently corrupt bytes handed to the game. Decompressed blocks sit in
// a bounded LRU cache (32 blocks = 8 MB; DM_KVPK_CACHE_BLOCKS overrides,
// clamped 1..1024). Reads are thread-safe.
#pragma once
#include "dm_mount.h"   // dm_mount_entry: the same stat answer the mount gives
#include <stddef.h>
#include <stdint.h>
#include <sys/types.h>

typedef struct dm_kvpk dm_kvpk;
typedef struct dm_kvpk_file dm_kvpk_file;

// Open and validate a package: header, index bounds and sha256, every
// entry's ranges. On failure returns NULL, errno is set and err holds the
// plain reason for the log.
dm_kvpk *dm_kvpk_open(const char *path, char *err, size_t errn);
void dm_kvpk_close(dm_kvpk *k);

// One line for the log: files, blocks, raw size, cache.
void dm_kvpk_info(const dm_kvpk *k, char *buf, size_t n);
// The index size a QueryMountRomCacheSize should answer for this package.
uint64_t dm_kvpk_work_size(const dm_kvpk *k);

// Guest paths as dm_mount takes them: "/data/x.bin" or "data/x.bin", "/"
// is the root, "." and ".." walk, above the root is ENOENT. 0 on success,
// -1 with errno (ENOENT missing, ENOTDIR a file where a directory was
// asked, EISDIR opening a directory as a file).
int dm_kvpk_stat(dm_kvpk *k, const char *path, dm_mount_entry *out);
// List a directory's direct children, subdirectories first, then files,
// each in path order. The callback returns nonzero to stop early.
int dm_kvpk_list(dm_kvpk *k, const char *dir,
                 int (*cb)(void *ctx, const char *name, int is_dir, uint64_t size),
                 void *ctx);

// A file for range reads; several threads may pread the same file at once.
// Short only at end of file; -1 with errno=EIO on a damaged block, and
// dm_kvpk_file_error then carries the exact reason.
dm_kvpk_file *dm_kvpk_open_file(dm_kvpk *k, const char *path, uint64_t *size_out);
ssize_t dm_kvpk_file_pread(dm_kvpk_file *f, uint64_t off, void *buf, size_t n);
void dm_kvpk_file_close(dm_kvpk_file *f);
const char *dm_kvpk_file_error(const dm_kvpk_file *f);
