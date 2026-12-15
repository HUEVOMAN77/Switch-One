# Streaming, resumable, verified RomFS packing (KYVREN 1.3 «CONTENEDOR VERIFICADO», Fases 1-2).
#
# What this is, against what already exists on the kyvren branch:
#   * porter/romfs_pack.py pack_tree: a tree of per-file NXZR files (the host reads them back
#     block by block, dm/host/hle_fs.c zf_*, DM_ROMFS_ZSTD=1), packed in parallel AFTER the whole
#     RomFS was extracted; files that do not shrink stay hard links to the extraction, and its
#     state file (<dst>.json) only remembers source size+mtime. Peak disk = extraction + packed
#     tree; nothing is deleted per file; a killed run redoes by size/mtime, with no content hash.
#   * porter/kvpk_pack.py: the whole RomFS in ONE verified file (romfs.kvpk, per-block sha256,
#     index sha256, atomic tmp+fsync+rename), also packed after the full extraction and verified
#     whole before the extraction is pruned. Not resumable: a kill restarts the pack, and the
#     extraction stays whole on disk until the very end.
#   * This module: the same NXZR tree the host already reads (no host change, no new format),
#     but packed ONE FILE AT A TIME, sequentially, each file hash-verified before it is committed,
#     optionally deleting the raw extracted file the instant its packed copy is committed and
#     journaled. Peak disk therefore falls as it goes instead of holding extraction + copy whole.
#     A kill resumes from the journal: committed files are re-verified by content hash and skipped,
#     never trusted by size/mtime alone (unless the caller opts out, see verify_resume).
#
# Why a tree and not one container file: the NXZR tree is what DM_ROMFS_ZSTD=1 already serves, so
# this route needs no host, env.txt or datapack change (env.txt carries DM_ROMFS=<dst> as the
# classic fallback folder plus DM_ROMFS_ZSTD=1, exactly as the romfs_zstd route does today).
# The single-file container already exists (KVPK); what it lacks is streaming deletion + resume,
# which is what is added here. If a later phase wants one file, the manifest/journal below is the
# index such a container would embed; nothing here precludes it.
#
# On-disk layout (dst is the packed tree, usable as DM_ROMFS as it stands):
#   <dst>/...                      packed (NXZR) or raw files, same relative paths as the RomFS
#   <dst>.stream.json              the manifest, BESIDE the tree (like romfs_pack's <dst>.json, so
#                                  the tree itself carries only game files): index of every file
#                                  {raw_size, stored_size, packed, sha256 of the raw bytes,
#                                  blocks: [sha256 of each raw BLOCK chunk]}, the directory list,
#                                  state, and a sha256 of the canonical index itself
#   <dst>.stream.journal           append-only JSON-lines journal while packing: one line per
#                                  committed file, fsynced BEFORE that file's raw source may be
#                                  deleted. Compacted into the manifest and removed on completion.
# Commit order per file (the atomicity contract): write <file>.partial -> fsync -> verify the
# partial by reading it back block by block against the raw hashes -> rename over <file> ->
# fsync the parent directory -> append+fsync the journal line -> only then delete the raw source
# (delete_raw mode). A kill at any point leaves either the old state or a committed, journaled
# file; a .partial is never trusted and is overwritten/removed on resume.
#
# Inherited limit, stated plainly: a raw-stored file whose bytes happen to start with a valid
# NXZR header would be misread by the host under DM_ROMFS_ZSTD=1. romfs_pack.pack_tree has the
# same property today; fixing it needs a format/host decision, not a silent change here.
import hashlib
import json
import os
import struct
from pathlib import Path

from porter import romfs_pack
from porter.romfs_pack import BLOCK, HDR, LEVEL, MAGIC, MIN_SIZE, VERSION, zstd_mod

MANIFEST_SUFFIX = '.stream.json'
JOURNAL_SUFFIX = '.stream.journal'
MANIFEST_VERSION = 1


class StreamPackError(ValueError):
    """A packed tree, manifest or journal that is damaged, truncated or inconsistent.
    The message names the file (and block, when known) and the reason."""


def manifest_path(dst):
    dst = Path(dst)
    return dst.with_name(dst.name + MANIFEST_SUFFIX)


def journal_path(dst):
    dst = Path(dst)
    return dst.with_name(dst.name + JOURNAL_SUFFIX)


def _fsync_dir(path):
    try:
        fd = os.open(path, os.O_RDONLY)
    except OSError:
        return
    try:
        os.fsync(fd)
    except OSError:
        pass            # some filesystems refuse directory fsync; the rename is still atomic
    finally:
        os.close(fd)


def _atomic_write(path, data):
    tmp = path.with_name(path.name + '.partial')
    with open(tmp, 'wb') as f:
        f.write(data)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp, path)
    _fsync_dir(path.parent)


def _index_sha(files, dirs):
    canonical = json.dumps({'files': files, 'dirs': dirs}, sort_keys=True,
                           separators=(',', ':')).encode('utf-8')
    return hashlib.sha256(canonical).hexdigest()


def _check_rel(rel, where):
    """A relative path inside the tree, or StreamPackError. Manifest/journal
    paths are joined onto dst (and, in delete_raw mode, onto src): a '..' or
    absolute entry would write or delete outside the tree."""
    if not isinstance(rel, str) or not rel or rel.startswith('/') \
            or any(part in ('', '.', '..') for part in rel.split('/')):
        raise StreamPackError(f'{where}: {rel!r} is not a path inside the packed tree')
    return rel


def _check_entry(rel, entry, where):
    if not isinstance(entry, dict) \
            or not all(isinstance(entry.get(k), int) and entry[k] >= 0
                       for k in ('raw_size', 'stored_size')) \
            or not isinstance(entry.get('packed'), bool) \
            or not isinstance(entry.get('sha256'), str) or len(entry['sha256']) != 64 \
            or not isinstance(entry.get('blocks'), list) \
            or not all(isinstance(b, str) and len(b) == 64 for b in entry['blocks']):
        raise StreamPackError(f'{where}: the entry for {rel} is damaged')
    return entry


def _load_state(dst):
    """(files dict, dirs list, complete bool, inventory dict|None) from manifest + journal.
    A manifest whose index sha256 does not match is rejected, not believed; a torn last
    journal line (kill mid-append) is dropped, because that file's raw source was not yet
    deleted (journal precedes deletion), so resume simply redoes it. The inventory is the
    {rel: raw size} list journaled before the first file was packed: what the finished
    tree must hold, so a source file that vanishes mid-pack is an error, never a smaller
    tree marked complete. None for a journal written before inventories existed."""
    files, dirs, complete, inventory = {}, [], False, None
    mp = manifest_path(dst)
    if mp.is_file():
        try:
            man = json.loads(mp.read_text(encoding='utf-8'))
        except (OSError, ValueError) as e:
            raise StreamPackError(f'stream manifest {mp} is unreadable: {e}') from None
        if not isinstance(man, dict) or man.get('version') != MANIFEST_VERSION:
            raise StreamPackError(f'stream manifest version '
                                  f'{man.get("version") if isinstance(man, dict) else None}, '
                                  f'this reader knows version {MANIFEST_VERSION}')
        files, dirs = man.get('files', {}), man.get('dirs', [])
        if not isinstance(files, dict) or not isinstance(dirs, list):
            raise StreamPackError(f'stream manifest {mp} is damaged: files/dirs have the wrong shape')
        if man.get('index_sha256') != _index_sha(files, dirs):
            raise StreamPackError(f'stream manifest {mp} is damaged: its index sha256 does not match')
        for rel, entry in files.items():
            _check_rel(rel, f'stream manifest {mp}')
            _check_entry(rel, entry, f'stream manifest {mp}')
        for rel in dirs:
            _check_rel(rel, f'stream manifest {mp}')
        complete = man.get('state') == 'complete'
        if complete:
            inventory = {rel: entry['raw_size'] for rel, entry in files.items()}
    jp = journal_path(dst)
    if jp.is_file():
        lines = jp.read_bytes().split(b'\n')
        for i, line in enumerate(lines):
            if not line.strip():
                continue
            try:
                rec = json.loads(line)
            except ValueError:
                if i == len(lines) - 1 or all(not rest.strip() for rest in lines[i + 1:]):
                    break       # torn tail from a kill mid-append: that file is redone
                raise StreamPackError(f'stream journal {jp} line {i + 1} is damaged') from None
            if not isinstance(rec, dict):
                raise StreamPackError(f'stream journal {jp} line {i + 1} is damaged')
            if 'inventory' in rec:
                inv = rec['inventory']
                if not isinstance(inv, dict) or not all(
                        isinstance(v, int) and v >= 0 for v in inv.values()):
                    raise StreamPackError(f'stream journal {jp} line {i + 1} is damaged')
                for rel in inv:
                    _check_rel(rel, f'stream journal {jp}')
                inventory = inv
                complete = False
            if 'file' in rec:
                rel = _check_rel(rec['file'], f'stream journal {jp}')
                files[rel] = _check_entry(rel, rec.get('entry'), f'stream journal {jp}')
                complete = False
            if 'dirs' in rec:
                if not isinstance(rec['dirs'], list):
                    raise StreamPackError(f'stream journal {jp} line {i + 1} is damaged')
                dirs = [_check_rel(rel, f'stream journal {jp}') for rel in rec['dirs']]
    return files, dirs, complete, inventory


def load_manifest(dst):
    """The manifest dict for a packed tree (index + state), merging any live journal.
    Raises StreamPackError when there is none or it is damaged."""
    files, dirs, complete, inventory = _load_state(dst)
    if not files and not dirs and not manifest_path(dst).is_file():
        raise StreamPackError(f'no stream manifest beside {dst}')
    return {'version': MANIFEST_VERSION, 'state': 'complete' if complete else 'in_progress',
            'files': files, 'dirs': dirs, 'inventory': inventory,
            'index_sha256': _index_sha(files, dirs)}


class _HashingReader:
    """Wraps the source file pack_stream reads: sha256 of the whole raw file plus one sha256
    per BLOCK chunk. pack_stream reads exactly one block per read() (the last may be short),
    so chunks land on block boundaries; any other read pattern is re-chunked here anyway."""

    def __init__(self, f, block):
        self._f, self._block = f, block
        self.sha = hashlib.sha256()
        self.blocks = []
        self._pending = bytearray()
        self.total = 0

    def read(self, n=-1):
        data = self._f.read(n)
        if data:
            self.sha.update(data)
            self.total += len(data)
            self._pending += data
            while len(self._pending) >= self._block:
                self.blocks.append(hashlib.sha256(bytes(self._pending[:self._block])).hexdigest())
                del self._pending[:self._block]
        return data

    def finish(self):
        if self._pending:
            self.blocks.append(hashlib.sha256(bytes(self._pending)).hexdigest())
            self._pending.clear()
        return self.sha.hexdigest(), self.blocks


def _verify_stored(path, entry, zstd, block=BLOCK):
    """Read a stored file back and check it against its manifest entry, block by block.
    Raises StreamPackError naming the file, the block and the reason. This is the check that
    makes a corrupt block detectable instead of a silent bad read in game."""
    rel = entry.get('_rel', str(path))
    try:
        size = path.stat().st_size
    except OSError as e:
        raise StreamPackError(f'{rel}: stored file is missing ({e.strerror or e})') from None
    if size != entry['stored_size']:
        raise StreamPackError(f'{rel}: stored size {size}, manifest says {entry["stored_size"]} '
                              '(truncated or replaced)')
    sha = hashlib.sha256()
    with open(path, 'rb') as f:
        if entry['packed']:
            head = f.read(HDR.size)
            if len(head) != HDR.size:
                raise StreamPackError(f'{rel}: packed file shorter than its NXZR header')
            magic, ver, raw, bs, n, _ = HDR.unpack(head)
            if magic != MAGIC or ver != VERSION:
                raise StreamPackError(f'{rel}: not an NXZR packed file (bad magic/version)')
            if raw != entry['raw_size'] or bs != block or n != len(entry['blocks']):
                raise StreamPackError(f'{rel}: NXZR header (raw {raw}, block {bs}, blocks {n}) '
                                      f'does not match the manifest (raw {entry["raw_size"]}, '
                                      f'blocks {len(entry["blocks"])})')
            table = f.read(8 * (n + 1))
            if len(table) != 8 * (n + 1):
                raise StreamPackError(f'{rel}: NXZR block table is truncated')
            offs = struct.unpack(f'<{n + 1}Q', table)
            if offs[0] != HDR.size + 8 * (n + 1) or offs[-1] != size or \
                    any(offs[i + 1] < offs[i] for i in range(n)):
                raise StreamPackError(f'{rel}: NXZR block offsets are inconsistent with the file size')
            for i in range(n):
                f.seek(offs[i])
                stored = f.read(offs[i + 1] - offs[i])
                want = min(block, raw - i * block)
                if len(stored) == want:
                    chunk = stored
                else:
                    if not zstd:
                        raise StreamPackError(f'{rel} block {i}: zstd block but Python has no '
                                              'compression.zstd (3.14+): pip install backports.zstd')
                    try:
                        chunk = zstd.decompress(stored)
                    except Exception as e:
                        raise StreamPackError(f'{rel} block {i}: does not decompress ({e})') from None
                if len(chunk) != want:
                    raise StreamPackError(f'{rel} block {i}: {len(chunk)} raw bytes, expected {want}')
                if hashlib.sha256(chunk).hexdigest() != entry['blocks'][i]:
                    raise StreamPackError(f'{rel} block {i}: sha256 does not match the manifest '
                                          '(corrupt block)')
                sha.update(chunk)
        else:
            i = 0
            while True:
                chunk = f.read(block)
                if not chunk:
                    break
                if i >= len(entry['blocks']) or \
                        hashlib.sha256(chunk).hexdigest() != entry['blocks'][i]:
                    raise StreamPackError(f'{rel} block {i}: sha256 does not match the manifest '
                                          '(corrupt block)')
                sha.update(chunk)
                i += 1
            if i != len(entry['blocks']):
                raise StreamPackError(f'{rel}: {i} raw blocks, manifest says {len(entry["blocks"])}')
    if sha.hexdigest() != entry['sha256']:
        raise StreamPackError(f'{rel}: whole-file sha256 does not match the manifest')
    return True


def verify_tree(dst, zstd=None):
    """Verify a whole packed tree against its manifest+journal, file by file, block by block.
    Returns True when every entry checks out; raises StreamPackError with the file/block/reason
    at the first problem. Also rejects stored files the manifest does not know (a half-committed
    .partial is reported, not ignored)."""
    dst = Path(dst)
    zstd = zstd if zstd is not None else zstd_mod()
    files, dirs, complete, inventory = _load_state(dst)
    if not files and not manifest_path(dst).is_file() and not journal_path(dst).is_file():
        raise StreamPackError(f'no stream manifest beside {dst}: nothing to verify against')
    if not complete:
        # Every committed file may verify and the tree still be a subset of
        # the game: an interrupted pack is resumable, never verified-ready.
        missing = sorted(set(inventory or ()) - set(files))
        raise StreamPackError(
            f'packed tree {dst} is incomplete (interrupted pack'
            + (f'; {len(missing)} of {len(inventory)} files not packed yet, first {missing[0]}'
               if missing else '')
            + '): resume the pack, do not play from it')
    for rel in sorted(files):
        _verify_stored(dst / rel, dict(files[rel], _rel=rel), zstd)
    known = set(files)
    if dst.is_dir():
        for p in sorted(dst.rglob('*')):
            if p.is_file() and p.relative_to(dst).as_posix() not in known:
                raise StreamPackError(f'{p.relative_to(dst).as_posix()}: stored file the manifest '
                                      'does not know (interrupted or foreign file)')
    return True


def _scan_src(src):
    """{rel: (size, Path)} and [rel dirs] of the extracted tree still on disk. Symlinks and
    non-files are rejected with a reason, as in kvpk_pack._scan: following a link could pack
    (and in delete_raw mode, delete) outside the tree."""
    files, dirs = {}, []
    if not src.is_dir():
        return files, dirs
    for root, dirnames, filenames in os.walk(src):
        for name in dirnames + filenames:
            p = Path(root) / name
            rel = p.relative_to(src).as_posix()
            if p.is_symlink():
                raise StreamPackError(f'symbolic link in the tree to pack, not packed: {rel}')
            if p.is_dir():
                dirs.append(rel)
            elif p.is_file():
                files[rel] = (p.stat().st_size, p)
            else:
                raise StreamPackError(f'not a file or folder in the tree to pack: {rel}')
    return files, sorted(dirs)


def _pack_one(src_path, size, tmp, zstd, level, block):
    """Write one file to tmp (NXZR via romfs_pack.pack_stream when it shrinks enough, else a raw
    copy), fsync it, and return its manifest entry. The entry is only returned after the written
    bytes read back hash-identical to the source: a file is never committed unverified."""
    packed = False
    entry = None
    if size >= MIN_SIZE:
        with open(src_path, 'rb') as f, open(tmp, 'wb') as out:
            reader = _HashingReader(f, block)
            packed = romfs_pack.pack_stream(reader, size, out, zstd, level, block)
            if packed:
                if reader.total != size:
                    raise StreamPackError(f'{src_path}: read {reader.total} of {size} bytes while packing')
                sha, blocks = reader.finish()
                out.flush()
                os.fsync(out.fileno())
        if packed:
            entry = {'raw_size': size, 'stored_size': tmp.stat().st_size, 'packed': True,
                     'sha256': sha, 'blocks': blocks}
    if not packed:
        # Small, or did not shrink to romfs_pack.KEEP: stored raw. A copy, never a hard link:
        # in delete_raw mode the source is deleted right after commit, and a link would keep
        # the inode (and the disk) alive under the packed name.
        sha = hashlib.sha256()
        blocks = []
        with open(src_path, 'rb') as f, open(tmp, 'wb') as out:
            while True:
                chunk = f.read(block)
                if not chunk:
                    break
                sha.update(chunk)
                blocks.append(hashlib.sha256(chunk).hexdigest())
                out.write(chunk)
            out.flush()
            os.fsync(out.fileno())
        if tmp.stat().st_size != size:
            raise StreamPackError(f'{src_path}: copied {tmp.stat().st_size} of {size} bytes')
        entry = {'raw_size': size, 'stored_size': size, 'packed': False,
                 'sha256': sha.hexdigest(), 'blocks': blocks}
    _verify_stored(tmp, dict(entry, _rel=src_path.name), zstd, block)
    return entry


def pack_stream_tree(src, dst, *, delete_raw=False, progress=None, level=LEVEL, block=BLOCK,
                     verify_resume=True):
    """Pack the extracted RomFS tree src into the NXZR tree dst, one file at a time.

    delete_raw: delete each raw source file the instant its packed copy is committed and
        journaled (the fallback streaming mode: extraction already happened whole, so disk peak
        is bought back file by file). Empty source directories are pruned at the end; the src
        root itself is left. Without it, src is not touched at all (classic-safe).
    progress(done_files, total_files, done_raw_bytes, total_raw_bytes, rel): called after each
        file is committed (and its raw deleted, in delete_raw mode). Raising from progress
        aborts the pack cleanly at a file boundary; calling again resumes.
    verify_resume: on resume, re-verify every already-committed file by content hash before
        skipping it (default). False trusts stored size only — faster, and a corrupt committed
        file would pass; the caller owns that choice.
    Resumable: state lives in <dst>.stream.journal / <dst>.stream.json beside dst. Files already
    committed and verified are skipped (their raw source, if still present and delete_raw, is
    deleted then). A committed file that fails verification is repacked when its raw source
    still exists, and is a StreamPackError naming the reason when it does not (nothing is
    silently dropped).
    Returns {'files', 'packed', 'dirs', 'raw', 'stored', 'resumed', 'manifest'}: counts, raw and
    stored bytes, how many files were already done, and the manifest path (str).
    Raises RuntimeError before touching anything when Python has no zstd, like romfs_pack and
    kvpk_pack: the caller checks romfs_pack.zstd_mod() first and falls back to the classic pack.
    """
    zstd = zstd_mod()
    if not zstd:
        raise RuntimeError(f'Python {os.sys.version_info[0]}.{os.sys.version_info[1]} has no '
                           'compression.zstd (3.14+): pip install backports.zstd')
    src, dst = Path(src), Path(dst)
    src_r, dst_r = src.resolve(), dst.resolve()
    if src_r == dst_r or src_r.is_relative_to(dst_r) or dst_r.is_relative_to(src_r):
        raise StreamPackError('source and packed tree are the same folder or one inside the other')
    done_files, done_dirs, complete, inventory = _load_state(dst)
    src_files, src_dirs = _scan_src(src)
    if not src.is_dir() and not complete:
        # A partial journal with no source left cannot be finished: marking
        # the committed subset complete would ship half a game as ready.
        raise StreamPackError(f'not a folder to pack: {src} (the packed tree beside it is '
                              'incomplete and cannot be finished without its source)')
    if inventory is not None and src.is_dir():
        missing = sorted(rel for rel in inventory
                         if rel not in done_files and rel not in src_files)
        if missing:
            raise StreamPackError(
                f'{missing[0]}: in the pack inventory but its raw source is gone '
                f'({len(missing)} file(s) missing); re-extract this game or restore them: '
                'the tree is never marked complete without them')
        extra = {rel: size for rel, (size, _p) in src_files.items() if rel not in inventory}
        extra.update({rel: e['raw_size'] for rel, e in done_files.items() if rel not in inventory})
        if extra:
            inventory = {**inventory, **extra}   # the source grew: the new files join the inventory
    if inventory is None:
        # First pack, or a legacy journal from before inventories: what is
        # here now is the inventory, journaled before the first file below.
        inventory = {rel: done_files[rel]['raw_size'] if rel in done_files else src_files[rel][0]
                     for rel in set(done_files) | set(src_files)}
    if not inventory:
        raise StreamPackError(f'not a folder to pack: {src} (no files: an empty RomFS is not a game)')
    dirs = sorted(set(done_dirs) | set(src_dirs))
    all_rels = sorted(inventory)
    total_raw = sum(src_files[r][0] if r in src_files else inventory[r] for r in all_rels)
    dst.mkdir(parents=True, exist_ok=True)
    for rel in dirs:
        (dst / rel).mkdir(parents=True, exist_ok=True)
    jp = journal_path(dst)
    journal = open(jp, 'a', encoding='utf-8')

    def journal_rec(rec):
        journal.write(json.dumps(rec, sort_keys=True) + '\n')
        journal.flush()
        os.fsync(journal.fileno())

    resumed = 0
    done_count = 0
    done_raw = 0
    try:
        journal_rec({'inventory': inventory, 'dirs': dirs})
        for rel in all_rels:
            entry = done_files.get(rel)
            if entry is not None and rel in src_files and src_files[rel][0] != entry['raw_size']:
                entry = None        # the source changed size since it was committed: repack it
            if entry is not None:
                ok = True
                try:
                    if verify_resume:
                        _verify_stored(dst / rel, dict(entry, _rel=rel), zstd, block)
                    elif not (dst / rel).is_file() or (dst / rel).stat().st_size != entry['stored_size']:
                        raise StreamPackError(f'{rel}: stored file missing or wrong size')
                except StreamPackError:
                    ok = False
                    if rel not in src_files:
                        raise StreamPackError(
                            f'{rel}: committed copy does not verify and its raw source is gone; '
                            're-extract this game or restore the file') from None
                if ok:
                    resumed += 1
                    if delete_raw and rel in src_files:
                        src_files[rel][1].unlink()
                    done_count += 1
                    done_raw += entry['raw_size']
                    if progress:
                        progress(done_count, len(all_rels), done_raw, total_raw, rel)
                    continue
                entry = None        # corrupt committed copy, raw still here: repack below
            size, src_path = src_files[rel]
            out = dst / rel
            out.parent.mkdir(parents=True, exist_ok=True)
            tmp = out.with_name(out.name + '.partial')
            entry = _pack_one(src_path, size, tmp, zstd, level, block)
            os.replace(tmp, out)
            _fsync_dir(out.parent)
            done_files[rel] = entry
            journal_rec({'file': rel, 'entry': entry})
            if delete_raw:
                src_path.unlink()
                _fsync_dir(src_path.parent)
            done_count += 1
            done_raw += size
            if progress:
                progress(done_count, len(all_rels), done_raw, total_raw, rel)
    finally:
        journal.close()
    # Complete: compact journal into the manifest atomically, then drop the journal. A kill
    # between the two leaves both, which _load_state merges to the same state.
    man = {'version': MANIFEST_VERSION, 'state': 'complete', 'files': done_files, 'dirs': dirs,
           'index_sha256': _index_sha(done_files, dirs)}
    _atomic_write(manifest_path(dst),
                  (json.dumps(man, indent=2, sort_keys=True) + '\n').encode('utf-8'))
    jp.unlink(missing_ok=True)
    _fsync_dir(dst.parent)
    if delete_raw and src.is_dir():
        for root, dirnames, _filenames in os.walk(src, topdown=False):
            if Path(root) != src:
                try:
                    os.rmdir(root)      # only when empty: anything left stays, visibly
                except OSError:
                    pass
    return {'files': len(done_files),
            'packed': sum(1 for e in done_files.values() if e['packed']),
            'dirs': len(dirs),
            'raw': sum(e['raw_size'] for e in done_files.values()),
            'stored': sum(e['stored_size'] for e in done_files.values()),
            'resumed': resumed,
            'manifest': str(manifest_path(dst))}
