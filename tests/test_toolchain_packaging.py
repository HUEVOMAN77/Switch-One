# Ruta en el repo: tests/test_toolchain_packaging.py
# The phone's NDK lost the libc++ header `ios`: build_assets.copy_tree skipped any path with a component in
# SKIP_DIRS, and 'ios' is there for the upstream iOS directory (nxnative/dm/ios/) — so the file
# sysroot/usr/include/c++/v1/ios never reached the phone and the host build of astcenc failed on UNDER NIGHT
# (fatal error: 'ios' file not found). The skip names are directories: a file with the same name still travels.
# These tests need no NDK and no network: they copy synthetic trees (python -m unittest discover tests).
import importlib.util
from pathlib import Path
import tempfile
import unittest

HERE = Path(__file__).resolve().parent.parent / 'packaging' / 'android-apk' / 'build_assets.py'
spec = importlib.util.spec_from_file_location('build_assets', str(HERE))
build_assets = importlib.util.module_from_spec(spec)
spec.loader.exec_module(build_assets)


def write_toolchain(root: Path):
    """The toolchain cache as build_toolchain.py leaves it (NDK r27c sysroot, ARM64 clang, glslc)"""
    base = root / 'ndk' / 'toolchains' / 'llvm' / 'prebuilt' / 'linux-x86_64'
    v1 = base / 'sysroot' / 'usr' / 'include' / 'c++' / 'v1'
    for name in ('ios', 'vector', 'string', '__config'):
        (v1 / name).parent.mkdir(parents=True, exist_ok=True)
        (v1 / name).write_text(f'// {name}\n', encoding='utf-8')
    (base / 'sysroot' / 'usr' / 'include' / 'stdio.h').parent.mkdir(parents=True, exist_ok=True)
    (base / 'sysroot' / 'usr' / 'include' / 'stdio.h').write_text('// stdio\n', encoding='utf-8')
    (base / 'sysroot' / 'usr' / 'lib' / 'aarch64-linux-android' / '31' / 'libc.so').parent.mkdir(parents=True, exist_ok=True)
    (base / 'sysroot' / 'usr' / 'lib' / 'aarch64-linux-android' / '31' / 'libc.so').write_bytes(b'\x7fELF')
    (base / 'lib' / 'clang' / '18' / 'include' / 'arm_neon.h').parent.mkdir(parents=True, exist_ok=True)
    (base / 'lib' / 'clang' / '18' / 'include' / 'arm_neon.h').write_text('// neon\n', encoding='utf-8')
    (root / 'clang' / 'bin' / 'clang').parent.mkdir(parents=True, exist_ok=True)
    (root / 'clang' / 'bin' / 'clang').write_bytes(b'\x7fELF')
    (root / 'bin' / 'glslc').parent.mkdir(parents=True, exist_ok=True)
    (root / 'bin' / 'glslc').write_bytes(b'\x7fELF')
    (root / 'lib' / 'libshaderc.so.1').parent.mkdir(parents=True, exist_ok=True)
    (root / 'lib' / 'libshaderc.so.1').write_bytes(b'\x7fELF')


def write_tool_tree(root: Path):
    """The tool's tree as build_assets.py stages it (porter, nxnative, phone_tools)"""
    (root / 'nxnative' / 'dm' / 'ios' / 'Sources').mkdir(parents=True)
    (root / 'nxnative' / 'dm' / 'ios' / 'project.yml').write_text('# the Apple side\n', encoding='utf-8')
    (root / 'nxnative' / 'dm' / 'ios' / 'Sources' / 'foo.m').write_text('// foo\n', encoding='utf-8')
    (root / 'nxnative' / 'dm' / 'android' / 'tools' / 'tool.py').parent.mkdir(parents=True, exist_ok=True)
    (root / 'nxnative' / 'dm' / 'android' / 'tools' / 'tool.py').write_text('# tool\n', encoding='utf-8')
    (root / 'porter' / 'game.py').parent.mkdir(parents=True, exist_ok=True)
    (root / 'porter' / 'game.py').write_text('# game\n', encoding='utf-8')
    # a file called tests, and a directory called tests with a file inside it
    (root / 'porter' / 'tests').write_text('# a file called tests\n', encoding='utf-8')
    (root / 'nxnative' / 'dm' / 'tools' / 'tests' / 'test_z.py').parent.mkdir(parents=True, exist_ok=True)
    (root / 'nxnative' / 'dm' / 'tools' / 'tests' / 'test_z.py').write_text('# test\n', encoding='utf-8')


class ToolchainPackaging(unittest.TestCase):
    def test_ios_header_survives_the_toolchain_copy(self):
        with tempfile.TemporaryDirectory() as d:
            src = Path(d) / 'toolchain'
            write_toolchain(src)
            out = Path(d) / 'out'
            build_assets.copy_tree(src, out)
            v1 = out / 'ndk' / 'toolchains' / 'llvm' / 'prebuilt' / 'linux-x86_64' / 'sysroot' / 'usr' / 'include' / 'c++' / 'v1'
            self.assertTrue((v1 / 'ios').is_file())       # the header the host build needs
            self.assertTrue((v1 / 'vector').is_file())
            self.assertTrue((v1 / 'string').is_file())
            self.assertTrue((v1 / '__config').is_file())
            self.assertTrue((out / 'clang' / 'bin' / 'clang').is_file())
            self.assertTrue((out / 'bin' / 'glslc').is_file())
            self.assertTrue((out / 'lib' / 'libshaderc.so.1').is_file())

    def test_the_ios_directory_stays_out_of_the_tool_tree(self):
        with tempfile.TemporaryDirectory() as d:
            src = Path(d) / 'tool'
            write_tool_tree(src)
            out = Path(d) / 'out'
            build_assets.copy_tree(src, out, skip=build_assets.TOOL_SKIP)
            self.assertFalse((out / 'nxnative' / 'dm' / 'ios').exists())   # the Apple directory does not travel
            self.assertFalse((out / 'nxnative' / 'dm' / 'tools' / 'tests').exists())   # the tests directory does not
            self.assertTrue((out / 'nxnative' / 'dm' / 'android' / 'tools' / 'tool.py').is_file())
            self.assertTrue((out / 'porter' / 'game.py').is_file())
            self.assertTrue((out / 'porter' / 'tests').is_file())   # a file called tests travels

    def test_a_file_named_like_a_skipped_directory_survives(self):
        with tempfile.TemporaryDirectory() as d:
            src = Path(d) / 'tool'
            (src / 'porter').mkdir(parents=True)
            (src / 'porter' / 'tests').write_text('# a file called tests\n', encoding='utf-8')
            (src / 'porter' / 'docs').mkdir(parents=True)
            (src / 'porter' / 'docs' / 'notes.md').write_text('# notes\n', encoding='utf-8')
            out = Path(d) / 'out'
            build_assets.copy_tree(src, out, skip=build_assets.TOOL_SKIP)
            self.assertTrue((out / 'porter' / 'tests').is_file())   # a file called tests travels
            self.assertFalse((out / 'porter' / 'docs').exists())    # the docs directory does not

    def test_tree_listing_matches_what_the_copy_keeps(self):
        with tempfile.TemporaryDirectory() as d:
            src = Path(d) / 'tool'
            write_toolchain(src)
            write_tool_tree(src)
            listed = {line.split('|')[0] for line in build_assets._tree_listing(src, build_assets.TOOL_SKIP)}
            v1 = 'ndk/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/include/c++/v1'
            self.assertIn(f'{v1}/ios', listed)                  # the header is fingerprinted, so its change repacks
            self.assertIn('porter/tests', listed)                # a file called tests is fingerprinted too
            self.assertNotIn('nxnative/dm/tools/tests/test_z.py', listed)
            self.assertFalse(any(p.startswith('nxnative/dm/ios/') for p in listed))

    def test_fingerprint_moves_with_the_packaging_script(self):
        # env_fingerprint hashes build_assets.py by content, so a fix to the packaging repacks the
        # environment on its own: no --force-env is needed for this fix to reach the phone.
        with tempfile.TemporaryDirectory() as d:
            cache = Path(d)
            real = build_assets.file_sha256
            try:
                build_assets.file_sha256 = lambda p: 'a' * 64
                first = build_assets.env_fingerprint(Path(d) / 'missing-payload.tar.gz', cache)
                build_assets.file_sha256 = lambda p: 'b' * 64
                second = build_assets.env_fingerprint(Path(d) / 'missing-payload.tar.gz', cache)
            finally:
                build_assets.file_sha256 = real
            self.assertNotEqual(first, second)


if __name__ == '__main__':
    unittest.main()
