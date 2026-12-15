# Tests for porter/stream_pack.py (KYVREN 1.3 «CONTENEDOR VERIFICADO», Fases 1-2).
# Run from the repo root:  python -m pytest tests/test_stream_pack.py -q
# or without pytest:       python tests/test_stream_pack.py
# Needs zstd the same way romfs_pack/kvpk_pack do (compression.zstd on 3.14+, else
# backports.zstd); without it every test skips with that reason, nothing passes silently.
import hashlib
import os
import random
import shutil
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from porter import romfs_pack, stream_pack

ZSTD = romfs_pack.zstd_mod()


def _tree(root):
    """A synthetic RomFS: compressible, incompressible, small, empty, unicode, nested, empty dir."""
    files = {
        'big/compressible.bin': (b'KYVREN-' * 40000)[:300000],          # > MIN_SIZE, shrinks: NXZR
        'big/random.bin': random.Random(7).randbytes(200000),           # > MIN_SIZE, no shrink: raw
        'exact_block.bin': b'\x5a' * romfs_pack.BLOCK,                  # exactly one block
        'small.txt': b'hola KYVREN\n' * 10,                             # < MIN_SIZE: raw
        'empty.bin': b'',
        'ünïcode/ñandú.dat': bytes(range(256)) * 400,                   # 102400 B, shrinks: NXZR
    }
    for rel, data in files.items():
        p = root / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(data)
    (root / 'empty_dir').mkdir(parents=True, exist_ok=True)
    return files


def _disk_bytes(*roots):
    return sum(p.stat().st_size for r in roots if Path(r).is_dir()
               for p in Path(r).rglob('*') if p.is_file())


class _Case:
    def __enter__(self):
        self.dir = Path(tempfile.mkdtemp(prefix='stream_pack_test_'))
        self.src, self.dst = self.dir / 'RomFS', self.dir / 'romfs_zstd'
        self.files = _tree(self.src)
        return self

    def __exit__(self, *exc):
        shutil.rmtree(self.dir, ignore_errors=True)


def _require_zstd():
    if not ZSTD:
        raise _Skip('no compression.zstd (3.14+) nor backports.zstd in this Python')


class _Skip(Exception):
    pass


def test_round_trip_byte_a_byte():
    _require_zstd()
    with _Case() as c:
        stats = stream_pack.pack_stream_tree(c.src, c.dst)
        assert stats['files'] == len(c.files), stats
        assert stats['raw'] == sum(len(d) for d in c.files.values())
        assert stream_pack.verify_tree(c.dst) is True
        man = stream_pack.load_manifest(c.dst)
        assert man['state'] == 'complete'
        for rel, data in c.files.items():
            entry = man['files'][rel]
            assert entry['sha256'] == hashlib.sha256(data).hexdigest(), rel
            assert len(entry['blocks']) == (len(data) + romfs_pack.BLOCK - 1) // romfs_pack.BLOCK, rel
            stored = (c.dst / rel).read_bytes()
            if entry['packed']:
                # the existing NXZR reader, the same format hle_fs.c zf_* reads
                assert romfs_pack.is_packed(c.dst / rel), rel
                assert romfs_pack.unpack_bytes(stored, ZSTD) == data, rel
            else:
                assert stored == data, rel
        assert (c.dst / 'empty_dir').is_dir()
        assert man['files']['big/compressible.bin']['packed'] is True
        assert man['files']['big/random.bin']['packed'] is False
        assert man['files']['small.txt']['packed'] is False
        # classic-safe default: the source tree is untouched
        assert all((c.src / rel).read_bytes() == data for rel, data in c.files.items())
        print(f"round-trip ok: {stats['files']} files, {stats['packed']} NXZR, "
              f"raw {stats['raw']} -> stored {stats['stored']}")


def test_delete_raw_peak_disk():
    _require_zstd()
    with _Case() as c:
        raw_total = _disk_bytes(c.src)
        samples = []

        def progress(done, total, done_raw, total_raw, rel):
            # measured at every file boundary: raw still on disk + packed tree so far
            assert not (c.src / rel).exists(), f'raw not deleted right after commit: {rel}'
            samples.append(_disk_bytes(c.src, c.dst))

        stats = stream_pack.pack_stream_tree(c.src, c.dst, delete_raw=True, progress=progress)
        peak = max(samples)
        classic_peak = raw_total + stats['stored']   # extract whole + pack whole, delete after
        print(f'disk: raw {raw_total}, stored {stats["stored"]}, streaming peak {peak}, '
              f'classic peak {classic_peak}')
        assert peak < classic_peak, (peak, classic_peak)
        assert _disk_bytes(c.src) == 0
        assert stream_pack.verify_tree(c.dst) is True


def test_resume_after_interrupt():
    _require_zstd()
    with _Case() as c:
        class Kill(Exception):
            pass

        seen = []

        def progress(done, total, done_raw, total_raw, rel):
            seen.append(rel)
            if done == 2:
                raise Kill()

        try:
            stream_pack.pack_stream_tree(c.src, c.dst, delete_raw=True, progress=progress)
            raise AssertionError('the simulated kill did not abort the pack')
        except Kill:
            pass
        # committed files: packed + journaled + raw gone; the rest: raw intact, not packed
        assert len(seen) == 2
        for rel in seen:
            assert (c.dst / rel).is_file() and not (c.src / rel).exists(), rel
        man = stream_pack.load_manifest(c.dst)
        assert man['state'] == 'in_progress' and len(man['files']) == 2
        stats = stream_pack.pack_stream_tree(c.src, c.dst, delete_raw=True)
        assert stats['resumed'] == 2, stats
        assert stats['files'] == len(c.files)
        assert stream_pack.verify_tree(c.dst) is True
        for rel, data in c.files.items():
            entry = stream_pack.load_manifest(c.dst)['files'][rel]
            stored = (c.dst / rel).read_bytes()
            got = romfs_pack.unpack_bytes(stored, ZSTD) if entry['packed'] else stored
            assert got == data, rel
        print(f"resume ok: 2 committed before the kill, resumed={stats['resumed']}, "
              f"files={stats['files']}")


def test_corruption_detected_with_reason():
    _require_zstd()
    with _Case() as c:
        stream_pack.pack_stream_tree(c.src, c.dst, delete_raw=True)
        # flip one byte inside the first NXZR block's stored bytes
        target = c.dst / 'big/compressible.bin'
        data = bytearray(target.read_bytes())
        data[-1] ^= 0xFF
        target.write_bytes(bytes(data))
        try:
            stream_pack.verify_tree(c.dst)
            raise AssertionError('corrupt NXZR block was not detected')
        except stream_pack.StreamPackError as e:
            msg = str(e)
            assert 'big/compressible.bin' in msg and 'block' in msg, msg
            print(f'corruption detected: {msg}')
        # and resume refuses to silently drop it: raw is gone, so it must say so
        try:
            stream_pack.pack_stream_tree(c.src, c.dst, delete_raw=True)
            raise AssertionError('resume accepted a corrupt committed file with no raw source')
        except stream_pack.StreamPackError as e:
            assert 'raw source is gone' in str(e), e
            print(f'resume refusal: {e}')


def test_corrupt_raw_stored_and_manifest():
    _require_zstd()
    with _Case() as c:
        stream_pack.pack_stream_tree(c.src, c.dst)
        p = c.dst / 'small.txt'
        b = bytearray(p.read_bytes())
        b[0] ^= 0xFF
        p.write_bytes(bytes(b))
        try:
            stream_pack.verify_tree(c.dst)
            raise AssertionError('corrupt raw-stored file was not detected')
        except stream_pack.StreamPackError as e:
            assert 'small.txt' in str(e) and 'block 0' in str(e), e
            print(f'raw corruption detected: {e}')
        # a tampered manifest index is rejected by its own sha256
        mp = stream_pack.manifest_path(c.dst)
        mp.write_text(mp.read_text(encoding='utf-8').replace('"raw_size": 120', '"raw_size": 121'),
                      encoding='utf-8')
        try:
            stream_pack.load_manifest(c.dst)
            raise AssertionError('tampered manifest was believed')
        except stream_pack.StreamPackError as e:
            assert 'index sha256' in str(e), e
            print(f'manifest tamper detected: {e}')


def test_repack_when_raw_still_present():
    _require_zstd()
    with _Case() as c:
        stream_pack.pack_stream_tree(c.src, c.dst)      # delete_raw=False: raw survives
        target = c.dst / 'big/compressible.bin'
        data = bytearray(target.read_bytes())
        data[-1] ^= 0xFF
        target.write_bytes(bytes(data))
        stats = stream_pack.pack_stream_tree(c.src, c.dst)
        assert stats['resumed'] == len(c.files) - 1, stats   # only the corrupt one redone
        assert stream_pack.verify_tree(c.dst) is True
        print(f"repack ok: resumed={stats['resumed']} of {stats['files']}")


def _small_case():
    """Archivos chicos (ruta raw): no necesita zstd de verdad, solo que el
    módulo exista; el packer lo exige antes de tocar nada."""
    stream_pack.zstd_mod = lambda: object()
    root = Path(tempfile.mkdtemp(prefix='stream_pack_small_'))
    src, dst = root / 'src', root / 'dst'
    src.mkdir()
    (src / 'a.txt').write_bytes(b'a' * 10)
    (src / 'b.txt').write_bytes(b'b' * 10)
    return root, src, dst


def test_missing_source_never_completes_a_subset():
    root, src, dst = _small_case()
    try:
        def kill(done, total, done_raw, total_raw, rel):
            if done == 1:
                raise RuntimeError('kill')
        try:
            stream_pack.pack_stream_tree(src, dst, delete_raw=True, progress=kill)
        except RuntimeError:
            pass
        # El árbol a medias no verifica como listo...
        try:
            stream_pack.verify_tree(dst)
            raise AssertionError('un árbol incompleto verificó como listo')
        except stream_pack.StreamPackError as e:
            assert 'incomplete' in str(e), e
        # ...y si el crudo que faltaba desaparece, reanudar es un error con
        # el motivo, nunca un manifiesto complete con un subconjunto.
        (src / 'b.txt').unlink()
        try:
            stream_pack.pack_stream_tree(src, dst, delete_raw=True)
            raise AssertionError('completó un subconjunto sin b.txt')
        except stream_pack.StreamPackError as e:
            assert 'b.txt' in str(e), e
        assert stream_pack.load_manifest(dst)['state'] == 'in_progress'
        # Con el crudo de vuelta, reanuda y completa entero.
        (src / 'b.txt').write_bytes(b'b' * 10)
        stats = stream_pack.pack_stream_tree(src, dst, delete_raw=True)
        assert stats['files'] == 2, stats
        assert stream_pack.verify_tree(dst) is True
    finally:
        shutil.rmtree(root, ignore_errors=True)


def test_empty_and_nested_trees_are_refused():
    root, src, dst = _small_case()
    try:
        empty = root / 'empty'
        empty.mkdir()
        for args in ((empty, root / 'dst2'), (src, src / 'inside'), (src / 'inside', src)):
            try:
                stream_pack.pack_stream_tree(*args)
                raise AssertionError(f'aceptó {args}')
            except stream_pack.StreamPackError:
                pass
    finally:
        shutil.rmtree(root, ignore_errors=True)


if __name__ == '__main__':
    tests = [(n, f) for n, f in sorted(globals().items())
             if n.startswith('test_') and callable(f)]
    failed = skipped = 0
    for name, fn in tests:
        try:
            fn()
            print(f'PASS {name}')
        except _Skip as e:
            skipped += 1
            print(f'SKIP {name}: {e}')
        except Exception as e:
            failed += 1
            print(f'FAIL {name}: {type(e).__name__}: {e}')
    print(f'{len(tests) - failed - skipped} passed, {failed} failed, {skipped} skipped')
    sys.exit(1 if failed else 0)
