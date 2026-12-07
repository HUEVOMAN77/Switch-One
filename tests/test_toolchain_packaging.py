# Ruta en el repo: tests/test_toolchain_packaging.py
# The phone's NDK lost the libc++ header `ios`: build_assets.copy_tree skipped any path with a component in
# SKIP_DIRS, and 'ios' is there for the upstream iOS directory (nxnative/dm/ios/) — so the file
# sysroot/usr/include/c++/v1/ios never reached the phone and the host build of astcenc failed on UNDER NIGHT
# (fatal error: 'ios' file not found). The skip names are directories: a file with the same name still travels.
# The packaged NDK also lost the static C++ runtime (libc++_static.a, libc++abi.a): build_toolchain kept only
# the API directory of the sysroot libs, and build.py never linked the runtime at all (-static-libstdc++ does
# nothing for the C driver), so the .so kept _ZSt7nothrow undefined and failed to load on the phone
# (dlopen: cannot locate symbol _ZSt7nothrow). The packaging test and the guard test need no NDK and no
# network; the link test needs NDK r27c and skips without it (python -m unittest discover tests).
import importlib.util
import os
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
HERE = REPO / 'packaging' / 'android-apk' / 'build_assets.py'
spec = importlib.util.spec_from_file_location('build_assets', str(HERE))
build_assets = importlib.util.module_from_spec(spec)
spec.loader.exec_module(build_assets)

TC = REPO / 'packaging' / 'android-apk' / 'build_toolchain.py'
spec_tc = importlib.util.spec_from_file_location('build_toolchain', str(TC))
build_toolchain = importlib.util.module_from_spec(spec_tc)
spec_tc.loader.exec_module(build_toolchain)

BUILD_PY = REPO / 'nxnative' / 'dm' / 'android' / 'build.py'
GAME_UNDERNIGHT = '0100BD401D18A000'   # UNDER NIGHT IN-BIRTH II Sys:Celes: the game that failed at dlopen
# The C++ runtime symbols the host's astcenc needs (operator new with std::nothrow, operator delete,
# std::mutex / condition_variable, exceptions): none of them may stay undefined in the linked .so.
RUNTIME_SYMBOLS = ('_ZSt7nothrow', '_ZnwmSt11align_val_tRKSt9nothrow_t', '_Znwm', '_ZdlPv', '_ZdaPv',
                   '_ZdlPvSt11align_val_t', '__cxa_throw', '__cxa_allocate_exception',
                   '_ZNSt6__ndk15mutex4lockEv', '_ZNSt6__ndk118condition_variable4waitERNS_11unique_lockINS_5mutexEEE')


def find_ndk():
    """NDK r27c, the pinned revision of the prebuilt job: ANDROID_NDK_HOME,
    else the repo's tool copy (tests.yml installs it there)."""
    for cand in (os.environ.get('ANDROID_NDK_HOME'), str(REPO / 'tools' / 'android-ndk-r27c')):
        if not cand:
            continue
        p = Path(cand)
        props = p / 'source.properties'
        if props.is_file() and 'Pkg.Revision = 27.2.12479018' in props.read_text(encoding='utf-8', errors='replace'):
            return p
    return None


def write_ndk_zip(path: Path):
    """A synthetic NDK r27c zip with the entries ndk_parts() must keep and the ones it must drop."""
    prebuilt = 'android-ndk-r27c/toolchains/llvm/prebuilt/linux-x86_64'
    lib = f'{prebuilt}/sysroot/usr/lib/aarch64-linux-android'
    entries = {
        f'{prebuilt}/sysroot/usr/include/c++/v1/ios': b'// ios\n',
        f'{lib}/libc++_static.a': b'!<arch>\n',
        f'{lib}/libc++abi.a': b'!<arch>\n',
        f'{lib}/libstdc++.a': b'!<arch>\n',
        f'{lib}/libc++experimental.a': b'!<arch>\n',
        f'{lib}/libc++_shared.so': b'\x7fELF',
        f'{lib}/31/libc++.a': b'INPUT(-lc++_static -lc++abi)\n',
        f'{lib}/31/libc.so': b'\x7fELF',
        f'{lib}/21/libc.so': b'\x7fELF',
        f'{prebuilt}/lib/clang/18/include/arm_neon.h': b'// neon\n',
        f'{prebuilt}/lib/clang/18/lib/linux/aarch64/libclang_rt.builtins-aarch64-android.a': b'!<arch>\n',
        f'{prebuilt}/lib/clang/18/lib/linux/x86_64/libclang_rt.builtins-x86_64-android.a': b'!<arch>\n',
        'android-ndk-r27c/source.properties': b'Pkg.Revision = 27.2.12479018\n',
    }
    with zipfile.ZipFile(path, 'w') as z:
        for name, data in entries.items():
            z.writestr(name, data)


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

    def test_packaged_sysroot_keeps_the_static_cxx_runtime(self):
        # build_toolchain kept only the API directory of the sysroot libs, so the triple-level static
        # C++ runtime never reached the phone: the link had nothing static to take.
        with tempfile.TemporaryDirectory() as d:
            zip_path = Path(d) / 'android-ndk-r27c-linux.zip'
            write_ndk_zip(zip_path)
            out = Path(d) / 'toolchain'
            build_toolchain.ndk_parts(zip_path, out)
            lib = (out / 'ndk' / 'toolchains' / 'llvm' / 'prebuilt' / 'linux-x86_64'
                   / 'sysroot' / 'usr' / 'lib' / 'aarch64-linux-android')
            self.assertTrue((lib / 'libc++_static.a').is_file())   # build.py names -lc++_static
            self.assertTrue((lib / 'libc++abi.a').is_file())       # build.py names -lc++abi
            self.assertTrue((lib / 'libstdc++.a').is_file())       # what -static-libstdc++ names
            self.assertTrue((lib / '31' / 'libc++.a').is_file())   # the API directory still travels
            self.assertFalse((lib / '21' / 'libc.so').exists())    # another API level does not
            self.assertFalse((lib / 'libc++experimental.a').exists())   # unneeded: nothing links it
            self.assertFalse((lib / 'libc++_shared.so').exists())       # the dynamic runtime is not linked
            clang_lib = out / 'ndk' / 'toolchains' / 'llvm' / 'prebuilt' / 'linux-x86_64' / 'lib' / 'clang' / '18' / 'lib' / 'linux'
            self.assertTrue((clang_lib / 'aarch64' / 'libclang_rt.builtins-aarch64-android.a').is_file())
            self.assertFalse((clang_lib / 'x86_64').exists())      # the other ABIs' runtime libs are not ours

    def test_linked_host_defines_nothrow(self):
        # Needs NDK r27c: the full host build of UNDER NIGHT, then the linked .so must define the C++
        # runtime symbols astcenc needs instead of leaving them undefined (the phone's dlopen failure).
        ndk = find_ndk()
        if ndk is None:
            raise unittest.SkipTest('no NDK r27c (ANDROID_NDK_HOME or tools/android-ndk-r27c)')
        with tempfile.TemporaryDirectory() as d:
            out = Path(d) / 'out'
            r = subprocess.run([sys.executable, str(BUILD_PY), '--ndk', str(ndk), '--game', GAME_UNDERNIGHT,
                                '--play', '--release', '--jobs', '4', '--out', str(out)],
                               cwd=REPO, capture_output=True, text=True, errors='replace', timeout=3600)
            self.assertEqual(r.returncode, 0, f'the host build failed:\n{r.stdout}\n{r.stderr}')
            so = out / 'libdmhost.so'
            self.assertTrue(so.is_file(), 'the host build made no libdmhost.so')
            nm = ndk / 'toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-nm'
            r = subprocess.run([str(nm), '-D', '--undefined-only', str(so)],
                               capture_output=True, text=True, errors='replace')
            self.assertEqual(r.returncode, 0, f'llvm-nm failed on {so}:\n{r.stderr}')
            undefined = {line.split()[-1] for line in r.stdout.splitlines() if line.split()}
            for sym in RUNTIME_SYMBOLS:
                self.assertNotIn(sym, undefined, f'{sym} is still undefined in the linked libdmhost.so')
            self.assertNotIn('libc++_shared.so', r.stdout)   # the runtime is static: no dynamic C++ lib
            self.assertNotIn('libstdc++.so', r.stdout)

    def test_link_fails_clearly_without_the_static_runtime(self):
        # A toolchain without the static runtime (a fake NDK with only the API directory): build.py must
        # fail at once with the cause, not after a minute of compiling and a broken .so.
        with tempfile.TemporaryDirectory() as d:
            ndk = Path(d) / 'ndk'
            lib = ndk / 'toolchains' / 'llvm' / 'prebuilt' / 'linux-x86_64' / 'sysroot' / 'usr' / 'lib' / 'aarch64-linux-android'
            (lib / '31').mkdir(parents=True)
            (lib / '31' / 'libc.so').write_bytes(b'\x7fELF')
            r = subprocess.run([sys.executable, str(BUILD_PY), '--ndk', str(ndk), '--game', GAME_UNDERNIGHT,
                                '--play', '--release', '--jobs', '4', '--out', str(Path(d) / 'out')],
                               cwd=REPO, capture_output=True, text=True, errors='replace', timeout=300)
            output = r.stdout + r.stderr
            self.assertNotEqual(r.returncode, 0, 'the build must fail without the static C++ runtime')
            self.assertIn('[RED]', output)
            self.assertIn('libc++_static.a', output)
            self.assertIn('nothrow', output)
            self.assertNotIn('compiled 231 sources', output)   # it fails before compiling


if __name__ == '__main__':
    unittest.main()
