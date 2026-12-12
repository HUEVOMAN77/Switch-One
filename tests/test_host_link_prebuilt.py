# Ruta en el repo: tests/test_host_link_prebuilt.py
# The phone links the host from the prebuilt objects (jugar-sin-portear,
# Fase 2): build.py --use-prebuilt-objs compiles only the 17 per-game sources
# and links them with the objects --prebuilt-objs built, with the same
# LDFLAGS and strip as the full build; when the objects do not match the
# current inputs (or there are none), it falls back to the full compile
# instead of failing the port. The guards run everywhere (no NDK); the link
# and the fallbacks need NDK r27c and skip without it
# (python -m unittest discover tests).
import hashlib, importlib.util, os, subprocess, sys, tempfile, unittest
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
DM = REPO / 'nxnative' / 'dm'
BUILD_PY = DM / 'android' / 'build.py'
HOST_OBJS = DM / 'android' / 'host_objs.py'

spec = importlib.util.spec_from_file_location('host_objs', str(HOST_OBJS))
host_objs = importlib.util.module_from_spec(spec)
spec.loader.exec_module(host_objs)

GAME_A = '0100F43008C44000'              # Pokémon Legends: Z-A (the stub profile)
GAME_B = '010015100B514000'             # Super Mario Bros. Wonder


def find_ndk():
    """NDK r27c, the pinned revision of the prebuilt job: ANDROID_NDK_HOME,
    else the repo's tool copy (tests.yml installs it there)."""
    for cand in (os.environ.get('ANDROID_NDK_HOME'), str(REPO / 'tools' / 'android-ndk-r27c')):
        if not cand:
            continue
        p = Path(cand)
        if (p / 'source.properties').is_file() and host_objs.ndk_revision(p) == host_objs.NDK_REVISION:
            return p
    return None


def run_build(ndk, args, timeout=3600):
    """build.py with the given arguments (the NDK when it is not None):
    returns the finished process."""
    cmd = [sys.executable, str(BUILD_PY)] + args
    if ndk is not None:
        cmd += ['--ndk', str(ndk)]
    return subprocess.run(cmd, cwd=REPO, capture_output=True, text=True, errors='replace', timeout=timeout)


def run_prebuilt(ndk, game, dest):
    """build.py --prebuilt-objs for one game: returns the fingerprint dir."""
    r = run_build(ndk, ['--prebuilt-objs', str(dest), '--game', game, '--adrenotools', '--jobs', '4'])
    if r.returncode:
        raise AssertionError(f'--prebuilt-objs failed for {game}:\n{r.stdout}\n{r.stderr}')
    dirs = [d for d in Path(dest).iterdir() if d.is_dir()]
    if len(dirs) != 1:
        raise AssertionError(f'expected one fingerprint dir in {dest}, got {[d.name for d in dirs]}')
    return dirs[0]


def link(ndk, game, out, prebuilt=None):
    """The --play --release --adrenotools host build for one game, with the
    prebuilt objects when given: returns the finished process."""
    args = ['--game', game, '--play', '--release', '--adrenotools', '--jobs', '4', '--out', str(out)]
    if prebuilt is not None:
        args = ['--use-prebuilt-objs', str(prebuilt)] + args
    return run_build(ndk, args)


def dynamic_symbols(ndk, so):
    """The defined dynamic symbols of a .so, sorted (the link's public face:
    the consumer link must export exactly the full build's)."""
    nm = ndk / 'toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-nm'
    r = subprocess.run([str(nm), '-D', '--defined-only', str(so)], capture_output=True, text=True, errors='replace')
    if r.returncode:
        raise AssertionError(f'llvm-nm failed on {so}:\n{r.stderr}')
    return sorted(line.split()[-1] for line in r.stdout.splitlines() if line.split())


class LinkPrebuiltGuardsTests(unittest.TestCase):
    """--use-prebuilt-objs is the Android Vulkan host only, and it never
    shares a run with the producer flag (one builds the objects, the other
    links them). No NDK: the guards fire before any compile."""

    def test_gfx_null_is_rejected(self):
        r = run_build(None, ['--use-prebuilt-objs', '/tmp/no-such-dir', '--game', GAME_A, '--gfx', 'null'])
        self.assertNotEqual(r.returncode, 0)
        self.assertIn('Vulkan form only', r.stdout + r.stderr)

    def test_linux_is_rejected(self):
        r = run_build(None, ['--use-prebuilt-objs', '/tmp/no-such-dir', '--game', GAME_A, '--os', 'linux'])
        self.assertNotEqual(r.returncode, 0)
        self.assertIn('Android host only', r.stdout + r.stderr)

    def test_producer_and_consumer_are_exclusive(self):
        r = run_build(None, ['--use-prebuilt-objs', '/tmp/no-such-dir', '--prebuilt-objs', '/tmp/other-dir', '--game', GAME_A])
        self.assertNotEqual(r.returncode, 0)
        self.assertIn('exclusive', r.stdout + r.stderr)


class LinkPrebuiltTests(unittest.TestCase):
    """The link with real objects, and the fallbacks. Needs NDK r27c."""

    @classmethod
    def setUpClass(cls):
        cls.ndk = find_ndk()
        if cls.ndk is None:
            raise unittest.SkipTest('no NDK r27c (ANDROID_NDK_HOME or tools/android-ndk-r27c)')
        cls.tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.tmp.cleanup)
        cls.prebuilt = run_prebuilt(cls.ndk, GAME_A, Path(cls.tmp.name) / 'pb')

    def test_link_with_prebuilt_objects_matches_the_full_build(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        out_use = Path(tmp.name) / 'use'
        r = link(self.ndk, GAME_B, out_use, prebuilt=self.prebuilt.parent)
        self.assertEqual(r.returncode, 0, f'the consumer link failed:\n{r.stdout}\n{r.stderr}')
        self.assertIn('using prebuilt host objects', r.stdout)
        self.assertIn('compiled 17 per-game sources', r.stdout)
        self.assertIn('prebuilt', r.stdout)   # the adrenotools libs are copied, not rebuilt
        so_use = out_use / 'libdmhost.so'
        self.assertTrue(so_use.is_file(), 'the consumer link made no libdmhost.so')
        out_full = Path(tmp.name) / 'full'
        r = link(self.ndk, GAME_B, out_full)
        self.assertEqual(r.returncode, 0, f'the full build failed:\n{r.stdout}\n{r.stderr}')
        so_full = out_full / 'libdmhost.so'
        self.assertTrue(so_full.is_file(), 'the full build made no libdmhost.so')
        self.assertEqual(so_use.stat().st_size, so_full.stat().st_size)
        self.assertEqual(hashlib.sha256(so_use.read_bytes()).hexdigest(),
                         hashlib.sha256(so_full.read_bytes()).hexdigest(),
                         'the consumer link and the full build must produce the same libdmhost.so')
        self.assertEqual(dynamic_symbols(self.ndk, so_use), dynamic_symbols(self.ndk, so_full),
                         'the consumer link must export exactly the full build\'s dynamic symbols')
        ph_use = (out_use / 'gen' / GAME_B / 'game_profile.h').read_bytes()
        ph_full = (out_full / 'gen' / GAME_B / 'game_profile.h').read_bytes()
        self.assertEqual(hashlib.sha256(ph_use).hexdigest(), hashlib.sha256(ph_full).hexdigest(),
                         'profile_h must be identical in both routes: the pack is the same either way')

    def test_fallback_when_the_objects_are_tampered(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        import shutil
        bad = Path(tmp.name) / 'pb-bad'
        shutil.copytree(self.prebuilt.parent, bad)
        fp_dir = next(d for d in bad.iterdir() if d.is_dir())
        manifest = host_objs.read_manifest(fp_dir / host_objs.MANIFEST_NAME)
        victim = fp_dir / 'obj' / manifest['objects'][0]['object']
        data = bytearray(victim.read_bytes())
        data[0] ^= 0xFF
        victim.write_bytes(bytes(data))   # the manifest's SHA-256 no longer matches
        out = Path(tmp.name) / 'out'
        r = link(self.ndk, GAME_B, out, prebuilt=bad)
        self.assertEqual(r.returncode, 0, f'the fallback build failed:\n{r.stdout}\n{r.stderr}')
        self.assertIn('prebuilt objects not usable', r.stdout)
        self.assertIn('compiled 231 sources', r.stdout)
        self.assertTrue((out / 'libdmhost.so').is_file(), 'the fallback build made no libdmhost.so')

    def test_fallback_when_there_are_no_objects(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        out = Path(tmp.name) / 'out'
        r = link(self.ndk, GAME_B, out, prebuilt=Path(tmp.name) / 'no-such-dir')
        self.assertEqual(r.returncode, 0, f'the build without objects failed:\n{r.stdout}\n{r.stderr}')
        self.assertIn('prebuilt objects not usable', r.stdout)
        self.assertIn('compiled 231 sources', r.stdout)
        self.assertTrue((out / 'libdmhost.so').is_file(), 'the build without objects made no libdmhost.so')


if __name__ == '__main__':
    unittest.main()
