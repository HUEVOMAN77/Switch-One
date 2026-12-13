# Ruta en el repo: tests/test_host_objs_partition.py
# The host's precompiled objects (jugar-sin-portear, Fase 1): the partition of
# the Android --play build into 17 per-game sources and 215 generic ones.
# A source is per-game when it, or anything it includes, USES a profile macro
# (DM_GAME_* / DM_AOV_*); a #define or #undef of one is not a use (dm_game_cfg.h
# undefines each macro and redefines it as a dm_cfg read, in every TU), and the generated
# headers (game_profile.h, android_profile.h) only define them. The text
# analysis runs everywhere (no NDK, no network); the object comparison needs
# NDK r27c and skips without it (python -m unittest discover tests).
import importlib.util, os, re, subprocess, sys, tempfile, unittest
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
DM = REPO / 'nxnative' / 'dm'
BUILD_PY = DM / 'android' / 'build.py'
HOST_OBJS = DM / 'android' / 'host_objs.py'
GAME_PY = DM / 'games' / 'game.py'

spec = importlib.util.spec_from_file_location('host_objs', str(HOST_OBJS))
host_objs = importlib.util.module_from_spec(spec)
spec.loader.exec_module(host_objs)

# the two real profiles the object comparison uses; their generated headers
# differ in 9 lines (game_profile.h), so the comparison is only meaningful
# when they do. GAME_A is the stub profile --prebuilt-objs generates the
# headers from in CI and in build_apk.sh (the CI game's).
GAME_A = '0100F43008C44000'              # Pokémon Legends: Z-A
GAME_B = '010015100B514000'             # Super Mario Bros. Wonder

# the expected per-game set (Fase 0 §1.4, corrected in Fase 1: gfx_vk_exec.c
# was missed there -- its .inc files use four DM_GAME_* macros, and those vary
# across profiles, so its object differs per game): the analysis must find
# exactly these
EXPECTED_PER_GAME = frozenset({
    'android/front_android.c', 'android/gfx_vk_core.c', 'android/gfx_vk_exec.c',
    'android/gfx_vk_present.c', 'android/gfx_vk_tex.c', 'android/jni_android.c',
    'android/overlay_theme.c', 'gfx/nvn/hle_nvn.c', 'host/dm_game_cfg.c', 'host/dm_pacing.c',
    'host/hle_fs.c', 'host/hle_oe.c', 'host/hle_os.c',
    'host/hle_socket.c', 'host/hle_svc.c', 'host/hle_thread.c',
    'host/main.c',
})

# the -I dirs build.py passes (INC), in order; the generated headers' dir is
# handled separately (they only define the macros, so a missing one is a skip)
INCLUDE_DIRS = [DM / 'android' / 'compat' / 'include', DM / 'host', DM / 'gfx' / 'nvn',
                DM / 'gfx' / 'tex', DM / 'gfx' / 'nvn' / 'include', DM / 'menu',
                DM / 'third_party' / 'vulkan-headers' / 'include', DM / 'third_party' / 'libvpx',
                DM / 'third_party' / 'stb_vorbis', DM / 'third_party' / 'zstd', DM / 'android']
# the -include flags build.py forces into every translation unit
FORCED_INCLUDES = ['android/compat/include/darwin_compat.h', 'android/dm_settings.h']
# third-party dirs a vendor source's own headers live in
VENDOR_DIRS = [DM / 'third_party' / 'etcpak', DM / 'third_party' / 'astcenc',
               DM / 'third_party' / 'libvpx', DM / 'third_party' / 'zstd']

_INCLUDE = re.compile(r'^\s*#\s*include\s*"([^"]+)"', re.M)
_MACRO = re.compile(r'\b(?:DM_GAME_[A-Z0-9_]+|DM_AOV_[A-Z0-9_]+)\b')
_DEFINE = re.compile(r'^\s*#\s*(?:define|undef)\s+(?:DM_GAME_[A-Z0-9_]+|DM_AOV_[A-Z0-9_]+)\b', re.M)
_SDL3_INCLUDE = re.compile(r'#\s*include\s*<SDL3/')
_SPV_INCLUDE = re.compile(r'#\s*include\s*"([^"]+\.spv\.h)"')
_GENERATED = {'game_profile.h', 'android_profile.h'}   # only define the macros


def _strip_comments(text):
    """C comments and string literals out: a macro named in a comment or in a
    string is not a use (getenv("DM_GAME_ID") reads the environment, it does
    not bake a profile into the object)."""
    text = re.sub(r'/\*.*?\*/', '', text, flags=re.S)
    text = re.sub(r'//[^\n]*', '', text)
    return re.sub(r'"(?:\\.|[^"\\])*"', '""', text)


def _resolve(name, including):
    """Where the compiler finds a quoted include: the including file's dir,
    then the -I dirs, then the vendor dirs (a generated header that does not
    exist yet is None: it only defines the macros)."""
    candidates = [including.parent / name] + [d / name for d in INCLUDE_DIRS + VENDOR_DIRS]
    for cand in candidates:
        p = Path(os.path.normpath(cand))
        if p.is_file():
            return p
    return None


def _closure(source):
    """The source plus every header it reaches (quoted includes only: the
    angle ones are the NDK's, and cannot use a profile macro)."""
    seen, stack = set(), [source]
    for forced in FORCED_INCLUDES:
        p = DM / forced
        if p.is_file():
            stack.append(p)
    while stack:
        p = stack.pop()
        if p in seen or p.name in _GENERATED:
            continue
        seen.add(p)
        if not p.is_file() or p.suffix == '.S':
            continue
        for inc in _INCLUDE.findall(p.read_text(encoding='utf-8', errors='replace')):
            q = _resolve(inc, p)
            if q is not None and q not in seen:
                stack.append(q)
    return seen


def _uses_profile(source):
    """The macro use of a translation unit: every token outside a #define
    line, in the source and in its whole include closure."""
    for p in _closure(source):
        if p.name in _GENERATED:
            continue
        text = _strip_comments(p.read_text(encoding='utf-8', errors='replace'))
        text = '\n'.join(line for line in text.splitlines() if not _DEFINE.match(line))
        if _MACRO.search(text):
            return True
    return False


def core_sources():
    """The 94 sources of the Android --play build, as build.py lists them
    (host, mount, gfx, the three .S files, the Android port files, jni_android.c)."""
    host = [p for p in sorted(DM.glob('host/*.c')) if p.name != 'hle_movie_avc.c']
    mount = sorted(DM.glob('mount/*.c'))   # Modo Montaje: dm_mount.c + dm_rom_provider.c, generic (no profile macro)
    gfx = sorted(DM.glob('gfx/*.c')) + sorted(DM.glob('gfx/nvn/*.c')) + sorted(DM.glob('gfx/tex/*.c'))
    asm = [DM / 'host' / 'entry.S', DM / 'gfx' / 'nvn' / 'nvn_entry.S', DM / 'gfx' / 'nvn' / 'nvn_thunks.S']
    android = [p for p in sorted(DM.glob('android/compat/*.c')) + sorted(DM.glob('android/*.c'))
               if p.name not in ('gfx_null.c', 'jni_android.c')]
    return host + mount + gfx + asm + android + [DM / 'android' / 'jni_android.c']


def vendor_sources():
    """The ~145 third-party sources (VPX, ZSTD, ETCPAK, ASTCENC)."""
    return (sorted(DM.glob('third_party/libvpx/**/*.c'))
            + [DM / 'third_party' / 'zstd' / 'zstddeclib.c']
            + sorted(DM.glob('third_party/etcpak/*.cpp'))
            + sorted(DM.glob('third_party/astcenc/*.cpp')))


def _macro_use_in(text):
    return _MACRO.search(_strip_comments(text)) is not None


class PartitionAnalysisTests(unittest.TestCase):
    def test_partition_matches_fase0(self):
        """The text analysis finds exactly the 17 per-game sources of Fase 0
        §1.4 as corrected in Fase 1, and build.py's PER_GAME_SOURCES says the same."""
        per_game, generic = set(), []
        for source in core_sources():
            if source.suffix == '.S':
                generic.append(source)   # assembly uses no profile macro
            elif _uses_profile(source):
                per_game.add(source.relative_to(DM).as_posix())
            else:
                generic.append(source)
        self.assertEqual(len(core_sources()), 94, 'the --play build must stay 94 sources')   # the KYVREN generic sources (DRS, passthrough, LSFG, DQ, UBO, subgroup) over Fase 0's 89; none of them per-game
        # jni_android.c only names DM_GAME_ID in a string (setenv from the shell's
        # title ID): the analysis finds it generic, and PER_GAME_SOURCES keeps it
        # per-game conservatively (its object is the --play link's own anyway)
        analysed = EXPECTED_PER_GAME - {'android/jni_android.c'}
        self.assertEqual(per_game, analysed,
                         f'per-game set moved: extra {sorted(per_game - analysed)}, missing {sorted(analysed - per_game)}')
        self.assertEqual(len(generic), 78)
        self.assertEqual(host_objs.PER_GAME_SOURCES, EXPECTED_PER_GAME,
                         'build.py must compile exactly the analysed per-game set on the phone')

    def test_gfx_vk_exec_is_per_game_because_its_macros_vary(self):
        """The reason gfx_vk_exec.c is per-game, grounded in the profiles:
        the four macros its .inc files use (render_cond, tex_dyn_slots,
        order_keep, android_tbuf_2d_row) are on in some real profiles and off
        in others, so its object differs per game -- the two-profile object
        comparison alone cannot see this (Z-A and Wonder have all four off)."""
        fields = ('render_cond', 'tex_dyn_slots', 'order_keep', 'android_tbuf_2d_row')
        # game.py's header(): every one of these defaults to 'off' when the
        # profile does not set it, so 'off' is a real value, not an absence
        values = {f: {'off'} for f in fields}
        for tsv in (DM / 'games').glob('*/game.tsv'):
            for line in tsv.read_text(encoding='utf-8', errors='replace').splitlines():
                if line.startswith('#') or '\t' not in line:
                    continue
                key, value = line.split('\t', 1)
                if key in values:
                    values[key].add(value.strip())
        for field in fields:
            self.assertEqual(values[field], {'on', 'off'},
                             f'{field} must take both values across profiles, or the per-game call for gfx_vk_exec.c is ungrounded: {values[field]}')

    def test_vendor_sources_use_no_profile_macro(self):
        """The 145 third-party sources are generic: no profile macro anywhere
        in their own text or in their include closure."""
        sources = vendor_sources()
        self.assertEqual(len(sources), 145, 'the vendor set must stay 145 sources')
        bad = [s.relative_to(DM).as_posix() for s in sources if _uses_profile(s)]
        self.assertEqual(bad, [])

    def test_generic_needs_no_sdl3(self):
        """No generic source includes <SDL3/...>: the prebuilt job needs no
        SDL3 headers (only gfx_vk_core.c and gfx_vk_present.c include them,
        and both are per-game)."""
        bad = []
        for source in core_sources():
            if source.relative_to(DM).as_posix() in EXPECTED_PER_GAME:
                continue
            for p in _closure(source):
                if p.is_file() and _SDL3_INCLUDE.search(p.read_text(encoding='utf-8', errors='replace')):
                    bad.append(f'{source.relative_to(DM).as_posix()} (via {p.relative_to(DM).as_posix()})')
                    break
        self.assertEqual(bad, [])

    def test_spv_headers_come_from_the_shader_sources(self):
        """Every .spv.h a generic source includes is generated from a shader
        in dm/android/shaders/ (its content depends on that file + glslc,
        never on the profile): the prebuilt job generates them with the stub.
        The header name is <shader stem>_<stage>.spv.h, e.g. maskclear.vert
        becomes maskclear_vert.spv.h."""
        shaders = {p.name for p in (DM / 'android' / 'shaders').glob('*')}
        missing = []
        for source in core_sources():
            if source.relative_to(DM).as_posix() in EXPECTED_PER_GAME:
                continue
            for p in _closure(source):
                if not p.is_file():
                    continue
                for inc in _SPV_INCLUDE.findall(p.read_text(encoding='utf-8', errors='replace')):
                    stem, _, stage = inc[:-len('.spv.h')].rpartition('_')
                    if f'{stem}.{stage}' not in shaders:
                        missing.append(f'{inc} (from {source.relative_to(DM).as_posix()})')
        self.assertEqual(missing, [])

    def test_adrenotools_is_profile_independent(self):
        """libadrenotools (built once with --adrenotools, linked with the
        prebuilt objects) uses no profile macro and includes no profile
        header: the same .so files serve every game."""
        at = DM / 'third_party' / 'libadrenotools'
        bad = []
        for p in sorted(at.rglob('*')):
            if not p.is_file() or p.suffix not in ('.c', '.cpp', '.h', '.hpp'):
                continue
            text = p.read_text(encoding='utf-8', errors='replace')
            if _macro_use_in(text) or 'game_profile.h' in text or 'android_profile.h' in text or '"dm.h"' in text:
                bad.append(p.relative_to(DM).as_posix())
        self.assertEqual(bad, [])

    def test_stub_headers_differ_between_the_two_profiles(self):
        """The object comparison is only meaningful if the two profiles'
        generated headers differ: game.py's header for Z-A and for Wonder
        must not be the same bytes (no NDK needed)."""
        sys.path.insert(0, str(GAME_PY.parent))
        import game as game_mod
        headers = []
        for game_id in (GAME_A, GAME_B):
            headers.append(game_mod.header(game_mod.load(game_id)))
        self.assertNotEqual(headers[0], headers[1], 'the two profiles must differ, or the .o comparison proves nothing')
        diff = sum(1 for a, b in zip(headers[0].splitlines(), headers[1].splitlines()) if a != b)
        self.assertGreater(diff, 0)
        print(f'\nstub headers differ in {diff} lines (Z-A vs Wonder)')

    def test_fingerprint_is_the_portable_inputs_only(self):
        """The fingerprint identifies the generic objects' inputs and nothing
        else (Fase 2): the same sources/flags/NDK/API give the same
        fingerprint whatever stub the objects were built with, and a changed
        source or NDK moves it. The stub game and its headers are manifest
        metadata, not fingerprint inputs -- the phone cannot regenerate them,
        and the objects do not depend on them (the two-profile object
        comparison proves it). CC_EXTRA is not an input either: it is the
        machine's sysroot wiring, empty on the producer and non-empty on the
        phone, while the NDK revision already pins its content."""
        flags = {'CFLAGS': ['--target=aarch64-linux-android31', '-O2'], 'INC': ['-I$GEN']}
        sources = {'host/hle_svc.c': 'a' * 64, 'gfx/gfx_common.c': 'b' * 64}
        base = host_objs.fingerprint(sources, flags, host_objs.NDK_REVISION, '31')
        self.assertEqual(base, host_objs.fingerprint(dict(sources), dict(flags), host_objs.NDK_REVISION, '31'))
        changed = dict(sources)
        changed['host/hle_svc.c'] = 'c' * 64
        self.assertNotEqual(base, host_objs.fingerprint(changed, flags, host_objs.NDK_REVISION, '31'),
                            'a changed source must move the fingerprint, or stale objects would pass the check')
        self.assertNotEqual(base, host_objs.fingerprint(sources, flags, '27.1.12297006', '31'),
                            'a changed NDK must move the fingerprint')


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


def run_prebuilt(ndk, game, dest):
    """build.py --prebuilt-objs for one game: returns the fingerprint dir."""
    r = subprocess.run([sys.executable, str(BUILD_PY), '--prebuilt-objs', str(dest), '--game', game,
                        '--ndk', str(ndk), '--adrenotools', '--jobs', '4'],
                       cwd=REPO, capture_output=True, text=True, errors='replace', timeout=3600)
    if r.returncode:
        raise AssertionError(f'--prebuilt-objs failed for {game}:\n{r.stdout}\n{r.stderr}')
    dirs = [d for d in Path(dest).iterdir() if d.is_dir()]
    if len(dirs) != 1:
        raise AssertionError(f'expected one fingerprint dir in {dest}, got {[d.name for d in dirs]}')
    return dirs[0]


class PartitionObjectsTests(unittest.TestCase):
    """The 70 core objects compiled with two real profiles are byte-identical:
    the same .o serves both games (the partition is real, not just text)."""

    @classmethod
    def setUpClass(cls):
        cls.ndk = find_ndk()
        if cls.ndk is None:
            raise unittest.SkipTest('no NDK r27c (ANDROID_NDK_HOME or tools/android-ndk-r27c)')

    def test_objects_identical_across_profiles(self):
        dirs = {}
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        for game in (GAME_A, GAME_B):
            out = Path(os.environ['HOST_OBJS_OUT']) if game == GAME_A and 'HOST_OBJS_OUT' in os.environ else Path(tmp.name) / game
            dirs[game] = run_prebuilt(self.ndk, game, out)
        manifests = {g: host_objs.read_manifest(d / host_objs.MANIFEST_NAME) for g, d in dirs.items()}
        for g, m in manifests.items():
            self.assertEqual(host_objs.check_manifest_files(m, dirs[g]), [],
                             f'{g}: the manifest must cover exactly the files on disk')
        self.assertEqual(manifests[GAME_A]['fingerprint'], manifests[GAME_B]['fingerprint'],
                            'the fingerprints must be the same across stubs: the stub never reaches a generic object, and the phone cannot regenerate the stub headers (Fase 2)')
        a = {o['source']: o['sha256'] for o in manifests[GAME_A]['objects']}
        b = {o['source']: o['sha256'] for o in manifests[GAME_B]['objects']}
        self.assertEqual(set(a), set(b))
        differing = sorted(s for s in a if a[s] != b[s])
        self.assertEqual(differing, [],
                         'these objects differ between the two profiles and must move to the per-game set: ' + ', '.join(differing))
        total = sum(o['size'] for o in manifests[GAME_A]['objects'])
        print(f'\n{len(a)} generic objects identical across {GAME_A} and {GAME_B}: '
              f'{total / 2**20:.1f} MB total, largest {max(o["size"] for o in manifests[GAME_A]["objects"]) / 1024:.0f} KB '
              f'({max(manifests[GAME_A]["objects"], key=lambda o: o["size"])["source"]})')


if __name__ == '__main__':
    unittest.main()
