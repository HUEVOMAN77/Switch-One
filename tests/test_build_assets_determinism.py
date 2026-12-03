# Ruta en el repo: tests/test_build_assets_determinism.py
# The environment's parts have to be the same bytes for the same trees: the
# stamp is the parts' hash, so a stamp that moves with the checkout makes the
# phone download the same environment again (python -m unittest discover tests).
# They need no payload, toolchain or network: only add_tree and add_tarball.
import gzip, hashlib, importlib.util, io, os, tarfile, tempfile, unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent / 'packaging' / 'android-apk' / 'build_assets.py'
spec = importlib.util.spec_from_file_location('build_assets', str(HERE))
build_assets = importlib.util.module_from_spec(spec)
spec.loader.exec_module(build_assets)


def pack_tree(root: Path) -> bytes:
    """A tree packed the way environment_parts packs one"""
    buf = io.BytesIO()
    with gzip.GzipFile(filename='', mode='wb', fileobj=buf, compresslevel=6, mtime=0) as gz, \
            tarfile.open(fileobj=gz, mode='w') as tar:
        build_assets.add_tree(tar, root, 'tool')
    return buf.getvalue()


def pack_tarball(source: Path) -> bytes:
    """A tarball packed the way environment_parts packs the rootfs"""
    buf = io.BytesIO()
    with gzip.GzipFile(filename='', mode='wb', fileobj=buf, compresslevel=6, mtime=0) as gz, \
            tarfile.open(fileobj=gz, mode='w') as tar:
        build_assets.add_tarball(tar, source, 'rootfs')
    return buf.getvalue()


def write_tree(root: Path, mtime: float):
    """The same tree twice: the same files, the same modes, another mtime"""
    (root / 'porter').mkdir(parents=True)
    (root / 'porter' / 'game.py').write_text("print('hi')\n", encoding='utf-8')
    (root / 'porter' / 'tool.bin').write_bytes(b'\x7fELF' + bytes(64))
    os.chmod(root / 'porter' / 'tool.bin', 0o755)
    for p in sorted(root.rglob('*')):
        if p.is_file():
            os.utime(p, (mtime, mtime))
    os.utime(root / 'porter', (mtime, mtime))


class Determinism(unittest.TestCase):
    def test_same_tree_other_mtime_same_bytes(self):
        with tempfile.TemporaryDirectory() as d:
            a = Path(d) / 'a'
            b = Path(d) / 'b'
            write_tree(a, 1_000_000_000.0)
            write_tree(b, 1_700_000_000.0)
            self.assertEqual(
                hashlib.sha256(pack_tree(a)).hexdigest(),
                hashlib.sha256(pack_tree(b)).hexdigest(),
            )

    def test_same_tarball_other_mtime_and_owner_same_bytes(self):
        with tempfile.TemporaryDirectory() as d:
            d = Path(d)
            first = d / 'first.tar.gz'
            with tarfile.open(first, 'w:gz') as tar:
                info = tarfile.TarInfo('usr/bin')
                info.mtime = 1_000_000_000
                info.size = 1
                tar.addfile(info, io.BytesIO(b'x'))
                folder = tarfile.TarInfo('usr')
                folder.type = tarfile.DIRTYPE
                folder.mtime = 1_000_000_000
                tar.addfile(folder)
            # the same members, another mtime and another owner
            second = d / 'second.tar.gz'
            with tarfile.open(first, 'r:gz') as src, tarfile.open(second, 'w:gz') as dst:
                for member in src:
                    member.mtime = 1_700_000_000
                    member.uid = 1234
                    member.uname = 'someone'
                    data = src.extractfile(member) if member.isreg() else None
                    dst.addfile(member, data)
            self.assertEqual(
                hashlib.sha256(pack_tarball(first)).hexdigest(),
                hashlib.sha256(pack_tarball(second)).hexdigest(),
            )


if __name__ == '__main__':
    unittest.main()
