#!/usr/bin/env python3
# Android build of the host (the counterpart of dm/host/Makefile): the same host and graphics sources, the Darwin compatibility layer (dm/android/compat)
# and the Android front end / graphics backend (dm/android/*.c), built with the NDK's clang for arm64.
#   build.py --game <title ID> [--ndk <NDK dir>] [--out <dir>] [--jobs N] [--exe] [--lib] [--only-compile] [--release]
# --release: no debug information, the library stripped, DM_RELEASE defined (the app ignores DM_CTL), outputs in dm/android/out/<title ID>-release.
# Outputs in <out> (default dm/android/out/<title ID>): dmhost (an executable for adb shell runs: headless, no window) and libdmhost.so (the app's NativeActivity).
# The front end depends on the shape: --play (the app's :play process) and --exe link the player's front, --lib links the upstream's APK front
# (a standalone APK: a NativeActivity of its own). One front per build, never both.
# Objects are rebuilt when a source or a header it includes changed (clang -MMD dependency files).
import argparse, concurrent.futures as cf, os, platform, re, subprocess, sys
from pathlib import Path
import host_objs   # the precompiled host objects (jugar-sin-portear, Fase 1): the partition, the fingerprint, the manifest

DM = Path(__file__).resolve().parent.parent          # dm/
ap = argparse.ArgumentParser()
ap.add_argument('--game', default='')
ap.add_argument('--universal', action='store_true', help='the universal host: one libdmhost.so for every game, built with neutral profile defaults (dm/host/dm_game_cfg.h); each pack\'s game.cfg states its game\'s constants at run time. No --game: there is no profile')
ap.add_argument('--prebuilt-objs', default='', help='compile only the profile-independent objects (the host the phone links per game) into <dir>/<fingerprint>/obj/*.o with host-objs.json; --game is the stub profile the headers are generated from')
ap.add_argument('--use-prebuilt-objs', default='', help='link with the prebuilt objects in <dir> (built by --prebuilt-objs): compile only the 17 per-game sources and link them with the objects; when the objects do not match the current inputs, fall back to the full build instead of failing')
ap.add_argument('--ndk', default=os.environ.get('ANDROID_NDK_HOME') or str(DM.parent.parent / 'tools/android-ndk-r27c'))
ap.add_argument('--out')
ap.add_argument('--api', default='31')
ap.add_argument('--jobs', type=int, default=os.cpu_count() or 8)
ap.add_argument('--exe', action='store_true'); ap.add_argument('--lib', action='store_true')
ap.add_argument('--play', action='store_true', help="also libdmhost.so: the host statically linked with the app's JNI adapter (jni_android.c), one per game, for the app's :play process")
ap.add_argument('--only-compile', action='store_true', help='compile every source and report errors, no link')
ap.add_argument('--keep-going', action='store_true')
ap.add_argument('-O', default='2')
ap.add_argument('--gfx', default='vk', choices=('vk', 'null'), help='graphics backend: Vulkan or the null device')
ap.add_argument('--os', default='android', choices=('android', 'linux'), help='target system: Android (the NDK\'s bionic) or Linux (this machine\'s own compiler and libc: the launcher\'s ELF, dm/linux/\'s front)')
ap.add_argument('--release', action='store_true', help='a build to keep installed: no debug information, stripped, no DM_CTL')
ap.add_argument('--adrenotools', action='store_true', help='also libadrenotools.so and its hooks (third_party/libadrenotools), which the APK carries with a custom Vulkan driver')
a = ap.parse_args()
if a.prebuilt_objs:
    # the precompiled objects are the Android Vulkan host only: the null form
    # has its own per-game set (gfx_null.c uses DM_GAME_FPS_TARGET), and the
    # Linux line is another build entirely
    if a.gfx != 'vk': sys.exit('--prebuilt-objs covers the Vulkan form only (the null form has its own per-game set)')
    if a.os != 'android': sys.exit('--prebuilt-objs is the Android host only')
    a.release = True   # no -g: debug info records the generated header's path, so the objects would differ per game
    if not a.game and not a.universal: ap.error('--prebuilt-objs needs --game <title ID> (the stub profile the headers are generated from) or --universal (the neutral defaults)')
if a.use_prebuilt_objs:
    # the consumer of --prebuilt-objs: one builds the objects, the other
    # links them -- never both in one run
    if a.prebuilt_objs: ap.error('--use-prebuilt-objs and --prebuilt-objs are exclusive: one builds the objects, the other links them')
    if a.gfx != 'vk': sys.exit('--use-prebuilt-objs covers the Vulkan form only (the null form has its own per-game set)')
    if a.os != 'android': sys.exit('--use-prebuilt-objs is the Android host only')
if a.universal:
    if a.game and a.game != 'universal': ap.error('--universal builds the one host for every game: no --game with it')
    a.game = 'universal'   # the neutral profile synthesized below; gen/universal/ holds its headers, as a game's folder does
if not a.game: ap.error('--game <title ID> is required (or --universal: the one host for every game)')
if not (a.exe or a.lib or a.play): a.exe = a.lib = True

import platform as _pf, shutil as _sh, stat as _st0

DM_LINUX = a.os == 'linux'   # DM_TARGET=apple（环境变量）：宿主 TLS 走 apple 模式（loader.c 的 DM_TSD_APPLE define）
DM_TSD_APPLE = DM_LINUX and os.environ.get('DM_TARGET') == 'apple'
DM_TSD_LINUX = DM_LINUX and os.environ.get('DM_TARGET') == 'linux'   # the launcher's ELF: cross-built with this machine's clang and a Debian arm64 sysroot, no NDK anywhere

def host_dir(base, tool):
    """The NDK's host folder for a tool under base. On arm64 Linux the NDK ships x86-64 host tools only, so a folder named linux-aarch64 with an arm64 build of the tool beside the NDK's sysroot
    (see docs/DEVELOPMENT_GUIDE.md) is used when it holds the tool; otherwise linux-x86_64, as before (an x86_64 machine, or arm64 with qemu-user / box64), so a missing folder fails as it did"""
    if os.name == 'nt': return 'windows-x86_64'
    if not sys.platform.startswith('linux'): return 'darwin-x86_64'
    if _pf.machine().lower() in ('aarch64', 'arm64') and (Path(a.ndk) / base / 'linux-aarch64' / tool).exists(): return 'linux-aarch64'
    return 'linux-x86_64'

host = host_dir('toolchains/llvm/prebuilt', 'bin/clang')
# An ARM64 phone (Linux, aarch64): Google's NDK ships host tools for x86-64 only, so the compiler is the
# phone's own clang (on PATH) and the NDK gives the Android sysroot and the compiler-rt runtime libs.
NX2A_ARM_HOST = sys.platform.startswith('linux') and _pf.machine().lower() in ('aarch64', 'arm64')
bin_ = Path(a.ndk) / 'toolchains/llvm/prebuilt' / host / 'bin'
CC = str(bin_ / ('clang.exe' if os.name == 'nt' else 'clang'))
if DM_LINUX:
    # The Linux build runs on the machine that hosts the game (the launcher's line): the
    # fat package's own compiler first (NX2A_TOOLCHAIN: the phone payload's clang plus a
    # glibc prefix -- headers, crt, builtins -- from one distro suite), and the machine's
    # clang or gcc only in a checkout that has no package, targeting its own aarch64
    # Linux. No NDK anywhere.
    #
    # The package's clang is preferred even over a system compiler: it is the compiler this
    # line is built and tested with, and it is the one a machine without a clang needs. A
    # checkout with no package falls back to the machine's own clang, then gcc.
    tc = os.environ.get('NX2A_TOOLCHAIN', '')
    _pkg_clang = Path(tc) / 'clang/bin/clang' if tc else None
    if _pkg_clang and _pkg_clang.is_file():
        _cc = str(_pkg_clang)
    else:
        _cc = _sh.which('clang') or _sh.which('gcc')
    if not _cc:
        sys.exit('linux build: no clang or gcc on PATH (a --with-toolchain package brings one)')
    CC, bin_ = _cc, Path(_cc).parent
    _pkg_cc = _pkg_clang is not None and Path(CC) == _pkg_clang
    CC_EXTRA = []
    _glibc = Path(tc) / 'glibc' if tc else None
    if _pkg_cc and _glibc:
        # The package's clang keeps its builtin headers (stddef.h and friends) inside the
        # glibc prefix rather than beside the binary, so without the resource dir it fails
        # on the first include. -resource-dir is clang's own flag, so it only ever goes to
        # clang: gcc rejects it outright.
        _res = sorted(_glibc.glob('usr/lib/llvm-*/lib/clang/*'))
        if _res: CC_EXTRA.append(f'-resource-dir={_res[-1]}')
    if _glibc and (_glibc / 'usr/include/stdio.h').is_file():
        # The prefix is one distro suite's libc, not necessarily this machine's, and the host
        # it links runs here: a dmhost bound to a newer glibc asks this machine for symbol
        # versions it may not have. So link against the machine's own headers and crt when it
        # has them -- the compiler itself says where its crt is -- and keep the prefix for a
        # machine that has nothing to link against.
        _crt = subprocess.run([CC, '-print-file-name=crtbegin.o'],
                              capture_output=True, text=True).stdout.strip()
        if not (Path('/usr/include/stdio.h').is_file() and _crt and Path(_crt).is_file()):
            CC_EXTRA.append(f'--sysroot={_glibc}')
    if tc:
        os.environ['LD_LIBRARY_PATH'] = str(Path(tc) / 'lib') + os.pathsep + os.environ.get('LD_LIBRARY_PATH', '')
elif NX2A_ARM_HOST:
    _sysroot = next(Path(a.ndk).glob('toolchains/llvm/prebuilt/*/sysroot'), None)
    _res = next(iter(sorted(Path(a.ndk).glob('toolchains/llvm/prebuilt/*/lib/clang/*'))), None)   # the NDK's resource dir: the builtin headers and the compiler-rt
    _sys_clang = _sh.which('clang')
    if not (_sysroot and _res and _sys_clang):
        sys.exit('aarch64 host: need the NDK (its sysroot and runtime libs) and clang on PATH')
    # The flags go on the command line, not into a wrapper script: the wrapper's #!/bin/sh is the phone's own shell, which
    # cannot load the rootfs's libraries (the guest's LD_LIBRARY_PATH names them) and dies before the compiler runs
    CC = _sys_clang
    CC_EXTRA = [f'--sysroot={_sysroot}', f'-resource-dir={_res}', '-rtlib=compiler-rt']
else:
    CC_EXTRA = []
# The target as flags (a list, since gcc targets the machine it runs on and takes no --target)
TARGET = (['--target=aarch64-linux-gnu'] if Path(CC).name.startswith('clang') else []) if DM_LINUX \
    else [f'--target=aarch64-linux-android{a.api}']

# The static C++ runtime the link needs (the -lc++_static -lc++abi in LIBS): it comes from the NDK's sysroot, so a
# toolchain without it links a .so that cannot load on the phone. Fail here, before compiling, with the cause,
# instead of after a minute of compiling and a dlopen failure on the phone. Only when a link will happen: the
# Linux build has no NDK sysroot, --only-compile and the --prebuilt-objs producer link nothing.
def require_static_cxx():
    if DM_LINUX or a.only_compile or a.prebuilt_objs or not (a.play or a.exe or a.lib): return
    if NX2A_ARM_HOST:
        sysroot = next(Path(a.ndk).glob('toolchains/llvm/prebuilt/*/sysroot'), None)
    else:
        sysroot = Path(a.ndk) / 'toolchains/llvm/prebuilt' / host / 'sysroot'
    missing = [n for n in ('libc++_static.a', 'libc++abi.a')
               if not (sysroot and (sysroot / 'usr/lib/aarch64-linux-android' / n).is_file())]
    if missing:
        sys.exit(f'[RED] the NDK at {a.ndk} has no static C++ runtime ({", ".join(missing)} missing from '
                 f'sysroot/usr/lib/aarch64-linux-android/): the host would link with the C++ runtime undefined '
                 f'and fail to load on the phone (dlopen: cannot locate symbol _ZSt7nothrow). Rebuild the '
                 f'environment so the toolchain carries it (build_toolchain.py).')
require_static_cxx()

out = Path(a.out) if a.out else DM / 'android/out' / (a.game + ('-release' if a.release else ''))
DBG = [] if a.release else ['-g']
obj = out / 'obj'; gen = out / 'gen'; obj.mkdir(parents=True, exist_ok=True); (gen / a.game).mkdir(parents=True, exist_ok=True)

# the game profile header, as the Makefile makes it. The universal host's profile is synthesized here, neutral: only the keys
# game.py requires, at the values a typical game takes (main + sdk, the 5 GB partition of the profiles' Mario), every other
# key at game.py's own default -- a pack's game.cfg overrides them at run time (dm/host/dm_game_cfg.c), so these are the
# fallbacks a key the pack does not state keeps, never a game's own constants.
_hdr_env = None
if a.universal:
    _prof = gen / 'universal-profile' / 'universal'; _prof.mkdir(parents=True, exist_ok=True)
    (_prof / 'game.tsv').write_text(
        '# The universal host\'s neutral defaults (build.py --universal): no game, no profile. A pack\'s game.cfg states the\n'
        '# game\'s constants at run time; these are only what a key the pack does not state keeps.\n'
        'title_id\t0000000000000000\nprogram_id\t0000000000000000\nname\tUniversal\n'
        'build\tv0\t1.0.0\tmain=' + '0' * 40 + '\n'
        'modules\tmain sdk\nromfs_marker\t\n'
        'mem_reserve\t0x140000000\nmem_alias\t0xb8000000\nmem_stack\t0x10000000\napp_pool\t0xcd500000\n', encoding='utf-8')
    (_prof / 'android.tsv').write_text('status\texperimental\n', encoding='utf-8')   # the default gamepad layout, no moves
    _hdr_env = dict(os.environ, DM_GAMES_DIR=str(gen / 'universal-profile'), DM_GAMES_FIRST='1')
subprocess.run([sys.executable, str(DM / 'games/game.py'), 'header', a.game, str(gen / a.game / 'game_profile.h')], check=True, env=_hdr_env)
# and its Android keys (android.tsv): the on-screen gamepad's layout
subprocess.run([sys.executable, str(DM / 'android/tools/android_profile.py'), 'header', a.game, str(gen / a.game / 'android_profile.h')], check=True, env=_hdr_env)
# the settings registry's names (nxnative/dm/settings.tsv) for dm_settings.c: a setting outside it is logged as a typo
def _settings_names():
    names = sorted(l.split('\t', 1)[0] for l in (DM / 'settings.tsv').read_text(encoding='utf-8').splitlines() if l.startswith('DM_'))
    text = '// generated by build.py from nxnative/dm/settings.tsv\nstatic const char *const dm_settings_names[] = {\n' + ''.join(f'    "{n}",\n' for n in names) + '};\n'
    p = gen / a.game / 'dm_settings_names.h'
    if not p.exists() or p.read_text(encoding='utf-8') != text: p.write_text(text, encoding='utf-8', newline='\n')
_settings_names()
# which nx2android built this library, for the first line of log.txt (front_android.c log_build_line): porter's version and `git describe --always --dirty` of
# the checkout, or, in a packaged tree (no .git), the VERSION file the packaging wrote from the same command. A header of its own, written only
# when it changes: a new commit recompiles front_android.c alone (in CFLAGS it would change flags.stamp and rebuild every object)
def _build_info():
    root = DM.parent.parent
    m = re.search(r"__version__\s*=\s*'([^']+)'", (root / 'porter/__init__.py').read_text(encoding='utf-8')) if (root / 'porter/__init__.py').exists() else None
    desc, src = '', 'none'
    if (root / 'VERSION').exists(): desc, src = (root / 'VERSION').read_text(encoding='utf-8').strip(), 'bundle'   # first: a bundle unpacked in another git folder is not that folder's commit
    if not desc and (root / '.git').exists():
        try: desc, src = subprocess.run(['git', '-C', str(root), 'describe', '--always', '--dirty'], capture_output=True, text=True, timeout=30).stdout.strip(), 'git'
        except (OSError, subprocess.SubprocessError): desc = ''
    if not desc: desc, src = 'unknown', 'none'
    q = lambda s: '"' + re.sub(r'[^0-9A-Za-z._+-]', '?', s)[:80] + '"'
    text = (f'// generated by build.py: the nx2android build, logged as the first line of log.txt\n#define DM_BUILD_VERSION {q(m.group(1) if m else "unknown")}\n'
            f'#define DM_BUILD_DESCRIBE {q(desc)}\n#define DM_BUILD_FROM {q(src)}\n')
    p = gen / a.game / 'dm_build_info.h'
    if not p.exists() or p.read_text(encoding='utf-8') != text: p.write_text(text, encoding='utf-8', newline='\n')
_build_info()

# the backend's own small shaders (dm/android/shaders): compiled with the NDK's glslc, embedded as gen/<name>_<stage>.spv.h
GL_SRC = sorted(p for p in (DM / 'android/shaders').iterdir() if p.suffix in ('.vert', '.frag', '.comp'))   # (the folder also keeps a third-party shader's license)
GLSLC = Path(a.ndk) / 'shader-tools' / host_dir('shader-tools', 'glslc') / ('glslc.exe' if os.name == 'nt' else 'glslc')
if DM_LINUX or (NX2A_ARM_HOST and host_dir('shader-tools', 'glslc') != 'linux-aarch64'):   # no NDK (Linux), or the NDK's shader-tools are x86-64 host binaries: the system's glslc
    _glslc = _sh.which('glslc') or (str(Path(tc) / 'bin/glslc') if tc and (Path(tc) / 'bin/glslc').is_file() else '')
    if not _glslc: sys.exit('glslc not found (apt install glslc, or a --with-toolchain package)')
    GLSLC = Path(_glslc)
for sh in GL_SRC:
    hdr = gen / a.game / f'{sh.stem}_{sh.suffix[1:]}.spv.h'
    if hdr.exists() and hdr.stat().st_mtime >= sh.stat().st_mtime: continue
    spv = gen / f'{sh.name}.spv'
    subprocess.run([str(GLSLC), '--target-env=vulkan1.1', '-O', str(sh), '-o', str(spv)], check=True)
    words = spv.read_bytes(); n = len(words) // 4
    import struct as _st
    body = ', '.join(f'{w:#010x}' for w in _st.unpack(f'<{n}I', words))
    hdr.write_text(f'// generated from dm/android/shaders/{sh.name} by build.py (glslc)\nstatic const uint32_t {sh.stem}_{sh.suffix[1:]}_spv[] = {{{body}}};\n')

def srcs(*globs): return [p for g in globs for p in sorted(DM.glob(g))]
# VideoToolbox: dm/android/movie_avc.c instead (Apple only). The libc passthrough table is Apple
# libc's too: on ELF its Mach-O section name ("__DATA,swhle") never matches the "swhle" lookup
# darwin_compat.c makes, so its entries are dead weight -- and taking the address of sqrtf, acosf,
# atan2f, asinf and log10f binds them to whichever glibc version the build machine has, which a
# dmhost carried to another machine cannot satisfy.
HOST_SKIP = ('hle_movie_avc.c',) + (('hle_table.c',) if DM_LINUX else ())
HOST = [p for p in srcs('host/*.c') if p.name not in HOST_SKIP]
MOUNT = srcs('mount/*.c')   # Modo Montaje: the random-access dump reader and the rom provider (dm/mount/dm_mount.c, dm_rom_provider.c), generic like the rest of the non-profile host
GFX = srcs('gfx/*.c', 'gfx/nvn/*.c', 'gfx/tex/*.c')
ASM = srcs('host/entry.S', 'gfx/nvn/nvn_entry.S', 'gfx/nvn/nvn_thunks.S')
VPX = srcs('third_party/libvpx/**/*.c')
ZSTD = srcs('third_party/zstd/zstddeclib.c')   # zstd's decompressor: the shader bundle's SPIR-V (gfx_vk_shader.c bundle_spv)
ETCPAK = srcs('third_party/etcpak/*.cpp')   # the ETC2 encoder (etcpak) + its C wrapper nvn_etc2.cpp: the BC -> ETC2 transcode (gfx/tex/nvn_transcode.c)
ASTCENC = srcs('third_party/astcenc/*.cpp')   # the ASTC encoder (astcenc) + its C wrapper nvn_astc.cpp: the BC -> ASTC transcode (gfx/tex/nvn_transcode.c)

# One front (front_android.c: the upstream's, abstracted into a neutral core and an Android shell — a shell's
FF_LIBS, FF_CFLAGS = [], []   # linux only, filled by port_files() when libavcodec is there: the movie decoder's libraries and headers
# entry is what a NativeActivity APK runs; the app's :play process drives the core's plain-data inputs through
# the adapter jni_android.c instead). The player's own front is gone with this line's convergence, along with
# its lsfg/ chain; the frame-generation pass now comes from the shared dm/android sources (gfx_vk_lsfg.c).
def port_files():
    if DM_LINUX:
        # The Linux front (dm/linux/: the headless front, the audio and movie stand-ins),
        # the portable compat shims (the Android audio stack's two files excluded), and the
        # Android folder's platform-neutral pieces the core shares (the settings registry,
        # the common gfx helpers, and the null device the tools build with).
        out = list(srcs('linux/*.c'))
        # The movie decoder: FFmpeg's software H.264 (linux/movie_ffmpeg.c) when this machine has libavcodec, the stand-in movie_null.c
        # (every access unit dropped, no picture) otherwise. Which one went in is on record in the build's last line.
        FF_LIBS.clear()
        _ff = _sh.which('pkg-config') and subprocess.run(['pkg-config', '--exists', 'libavcodec'], capture_output=True).returncode == 0
        # The two stand-ins are both in the glob: exactly one goes into the build
        out = [x for x in out if x.name not in ('movie_null.c', 'movie_ffmpeg.c')]
        out.append(DM / ('linux/movie_ffmpeg.c' if _ff else 'linux/movie_null.c'))
        if _ff:
            # Debian puts ffmpeg's headers in the multiarch include folder (/usr/include/<triplet>/libavcodec/), not /usr/include
            FF_CFLAGS.extend(subprocess.run(['pkg-config', '--cflags', 'libavcodec', 'libavutil', 'libswscale'], capture_output=True, text=True).stdout.split())
            FF_LIBS.extend(subprocess.run(['pkg-config', '--libs', 'libavcodec', 'libavutil', 'libswscale'], capture_output=True, text=True).stdout.split())
            INC.extend(FF_CFLAGS)   # INC is a global from before; the compiles read it here
            INC.append('-DHAVE_LIBAV=1')   # audio_null.c: the movie's AAC decoded by libavcodec too (same libs)
        else:
            print('[build] linux: no libavcodec via pkg-config: movie_null.c stands in for the movie decoder (no pictures)')
        out += [p for p in srcs('android/compat/*.c')
                if p.name not in ('audiotoolbox_aaudio.c', 'audioconverter_mediacodec.c')]
        out += [DM / 'android/dm_settings.c', DM / 'android/gfx_common.c']
        out += [DM / 'menu/dm_menu.c', DM / 'menu/dm_settings_store.c']   # the pause menu's shared functionality (hold/quit, the settings store); the ImGui UI module (dmui.c) stays in the tree, unused (its Turnip draw bug is unresolved)
        if a.gfx == 'null': out.append(DM / 'android/gfx_null.c')
        else: out += srcs('android/gfx_vk*.c')   # --gfx vk: the Vulkan backend the Android app runs (the NVN HLE's mtl_* interface), on SDL3's Wayland window
        return out
    out = []
    for p in srcs('android/compat/*.c', 'android/*.c'):
        if p.name == 'gfx_null.c' and a.gfx != 'null': continue   # one graphics backend
        if (p.name.startswith('gfx_vk') or p.name == 'gl_android.c') and a.gfx != 'vk': continue   # GLES presents through Vulkan and is not part of a null NVN tool
        if p.name in ('jni_android.c',): continue   # jni_android.c goes into --play's link (its list below)
        out.append(p)
    return out

INC = ['-include', str(DM / 'android/compat/include/darwin_compat.h'), '-include', str(DM / 'android/dm_settings.h'), f'-I{DM / "android/compat/include"}', f'-I{DM / "host"}', f'-I{DM / "gfx/nvn"}', f'-I{DM / "gfx/tex"}', f'-I{DM / "gfx/nvn/include"}', f'-I{DM / "menu"}',
       f'-I{DM / "third_party/vulkan-headers/include"}', f'-I{gen / a.game}', '-I/usr/include/SDL3', f'-I{DM / "third_party/libvpx"}', f'-I{DM / "third_party/stb_vorbis"}', f'-I{DM / "third_party/zstd"}', f'-I{DM / "android"}', f'-I{DM / "mount"}']
if DM_LINUX: INC.insert(0, f'-I{DM / "linux/include"}')   # the Linux stand-ins for the Android headers (linux/include/android): first, and for Linux builds only -- Android keeps its own
_sdl_from_pkg = False
if DM_LINUX:
    # SDL3's headers: the machine's own first; a --with-toolchain package carries libsdl3-dev in its
    # glibc prefix for a machine that has none (the DroidDeck rootfs has the runtime library, not the headers).
    _sdl = Path('/usr/include/SDL3')
    if not _sdl.is_dir() and _glibc is not None and (_glibc / 'usr/include/SDL3').is_dir():
        _sdl = _glibc / 'usr/include/SDL3'; _sdl_from_pkg = True
if DM_LINUX and _sdl.is_dir():
    # SDL3's headers include each other as <SDL3/...>, which needs their parent folder on the search path; under the glibc sysroot the system's
    # /usr/include is not (and must not be: another libc's headers). A folder holding SDL3 alone, linked to the system's or the package's
    _sdl_inc = gen / 'sdl-inc'; _sdl_inc.mkdir(parents=True, exist_ok=True)
    _sdl_link = _sdl_inc / 'SDL3'
    if _sdl_link.is_symlink() and not _sdl_link.exists(): _sdl_link.unlink()   # a stale link from a build whose SDL3 source is gone
    if not _sdl_link.exists(): os.symlink(_sdl, _sdl_link)
    INC.insert(0, f'-I{_sdl_inc}')
CFLAGS = TARGET + [f'-O{a.O}'] + DBG + ['-fPIC', '-fno-omit-frame-pointer', '-ffixed-x18', '-Wall', '-Wno-unused-function', '-Wno-unused-variable', '-Wno-unused-but-set-variable',
          '-Wno-format', '-Wno-deprecated-declarations', '-Wno-gnu-folding-constant', '-Werror=implicit-function-declaration', '-Werror=return-type',
          '-Werror=incompatible-pointer-types', '-Werror=int-conversion', '-D_GNU_SOURCE', '-DDM_LINUX=1' if DM_LINUX else '-DDM_ANDROID=1', *(['-DDM_TSD_APPLE=1'] if DM_TSD_APPLE else []), *(['-DDM_TSD_LINUX=1'] if DM_TSD_LINUX else []), '-fno-strict-aliasing', '-fvisibility=hidden'] + (['-DDM_RELEASE=1'] if a.release else [])
VPX_FLAGS = TARGET + ['-O2'] + DBG + ['-fPIC', f'-I{DM / "third_party/libvpx"}', f'-I{DM / "third_party/libvpx/config"}', '-w']
# The menu UI's vendor C++ (third_party/cimgui: imgui core + cimgui + the Vulkan backend, openspec
# overlay-menu D2): no core forced includes, no core warnings; NO_PROTOTYPES (the host loads every
# Vulkan entry point itself and hands the loader over); the dynamic-flags stamp below covers these.
CIMGUI_FLAGS = TARGET + ['-O2'] + DBG + ['-fPIC', '-std=c++17', '-w',
              '-DIMGUI_IMPL_VULKAN_NO_PROTOTYPES', '-DIMGUI_DISABLE_DEMO_WINDOWS',
              # imgui_demo.cpp is not vendored (openspec overlay-menu D2); the shim stubs the four
              # demo windows imgui's debug-tools hooks name (unreachable from the menu)
              f'-I{DM / "third_party/cimgui"}', f'-I{DM / "third_party/cimgui/imgui"}', f'-I{DM / "third_party/vulkan-headers/include"}']
# cimgui.cpp wraps the full API surface and must not take the release disables above
CIMGUI_BASE_FLAGS = TARGET + ['-O2'] + DBG + ['-fPIC', '-std=c++17', '-w',
              '-DIMGUI_IMPL_VULKAN_NO_PROTOTYPES',
              f'-I{DM / "third_party/cimgui"}', f'-I{DM / "third_party/cimgui/imgui"}', f'-I{DM / "third_party/vulkan-headers/include"}']
# (cimgui.cpp includes imgui.h itself: no CIMGUI_DEFINE_ENUMS_AND_STRUCTS here — the C consumers
# (menu/dmui.c) define it in their own source before including cimgui.h)
ZSTD_FLAGS = TARGET + ['-O2'] + DBG + ['-fPIC', '-fvisibility=hidden', '-DZSTDLIB_VISIBLE=', '-DZSTDERRORLIB_VISIBLE=', '-w']   # its API stays inside libdmhost.so
# The ETC2 encoder (third_party/etcpak) + its C wrapper: C++17 (no C++20 constructs in the vendored files; if a future
# upstream update needs it, this is the flag to change), -w for the third-party code, the encoder's own dir and gfx/tex
# for the wrapper's nvn_transcode.h. No core forced includes: the encoder is standalone.
ETCPAK_FLAGS = TARGET + ['-O2'] + DBG + ['-fPIC', '-std=c++17', '-w', f'-I{DM / "third_party/etcpak"}', f'-I{DM / "gfx/tex"}']
# The ASTC encoder (third_party/astcenc) + its C wrapper: C++20 (astcenc 6.0.0 requires it, its CMakeLists.txt fixes
# CMAKE_CXX_STANDARD 20; etcpak stays on C++17), -w for the third-party code, the encoder's own dir and gfx/tex
# for the wrapper's nvn_transcode.h. No core forced includes: the encoder is standalone.
ASTCENC_FLAGS = TARGET + ['-O2'] + DBG + ['-fPIC', '-std=c++20', '-w', f'-I{DM / "third_party/astcenc"}', f'-I{DM / "gfx/tex"}']

import hashlib, json, shutil
_stamp = obj / 'flags.stamp'; _flags = hashlib.sha256(repr((CFLAGS, INC, VPX_FLAGS, ZSTD_FLAGS, ETCPAK_FLAGS, ASTCENC_FLAGS, CIMGUI_FLAGS, CC)).encode()).hexdigest()
if not _stamp.exists() or _stamp.read_text() != _flags:   # compiler flags changed: every object is rebuilt
    shutil.rmtree(obj, ignore_errors=True); obj.mkdir(parents=True, exist_ok=True); _stamp.write_text(_flags)

def dep_stale(o, d, s):
    if not o.exists() or o.stat().st_mtime < s.stat().st_mtime: return True
    if not d.exists(): return True
    t = o.stat().st_mtime
    txt = d.read_text(errors='replace').replace('\\\n', ' ')
    for f in re.split(r'(?<!\\)\s+', txt.split(':', 1)[1] if ':' in txt else ''):
        f = f.replace('\\ ', ' ').strip()
        if f and Path(f).exists() and Path(f).stat().st_mtime > t: return True
    return False

def compile_one(s):
    rel = s.relative_to(DM); o = obj / (str(rel).replace(os.sep, '_').replace('/', '_') + '.o'); d = o.with_suffix('.d')
    src = s
    if s.suffix == '.S':   # Mach-O assembly → ELF
        src = gen / (s.stem + '.elf.S')
        if not src.exists() or src.stat().st_mtime < s.stat().st_mtime:
            subprocess.run([sys.executable, str(DM / 'android/tools/darwin2elf.py'), str(s), str(src)], check=True)
    if not dep_stale(o, d, src): return s, o, 0, ''
    flags = VPX_FLAGS if 'third_party/libvpx' in str(rel).replace(os.sep, '/') else ZSTD_FLAGS if 'third_party/zstd' in str(rel).replace(os.sep, '/') else ETCPAK_FLAGS if 'third_party/etcpak' in str(rel).replace(os.sep, '/') else ASTCENC_FLAGS if 'third_party/astcenc' in str(rel).replace(os.sep, '/') else CIMGUI_BASE_FLAGS if str(rel).replace(os.sep, '/') == 'third_party/cimgui/cimgui.cpp' else CIMGUI_FLAGS if 'third_party/cimgui' in str(rel).replace(os.sep, '/') else TARGET + DBG if s.suffix == '.S' else CFLAGS + INC
    r = subprocess.run([CC] + CC_EXTRA + flags + ['-MMD', '-MF', str(d), '-c', str(src), '-o', str(o)], capture_output=True, text=True, errors='replace')
    return s, o, r.returncode, r.stderr

def build(files):
    objs, failed = [], []
    with cf.ThreadPoolExecutor(a.jobs) as ex:
        for s, o, rc, err in ex.map(compile_one, files):
            objs.append(o)
            if rc: failed.append(s); print(f'--- {s.relative_to(DM)}\n{err.strip()}\n', file=sys.stderr)
            elif err.strip() and '--verbose' in sys.argv: print(err, file=sys.stderr)
    return objs, failed

# the sources of every shape: the host, the graphics, the one front. The old fork-owned lsfg/ chain is gone;
# the shared gfx_vk_lsfg.c needs no build flag and stays disabled without a player-supplied DLL.
def shape_files():
    """The sources of one shape: the host, the graphics, the front."""
    return HOST + MOUNT + GFX + port_files() + ASM
FILES = shape_files()
PLAYS = srcs('android/jni_android.c')   # the app's JNI adapter: compiled always (the errors surface here too), linked only for --play
VENDOR = []   # the menu UI's vendor C++ (third_party/cimgui) stays in the tree, unused: the Linux front drives the overlay menu now (its Turnip draw bug is unresolved)

def build_adrenotools(out_dir):
    """libadrenotools.so (gfx_vk_core.c vk_init loads a custom Vulkan driver through it, DM_VK_DRIVER) and the hooks it loads from the APK's library folder,
    as its CMake files build them: linkernsbypass inside libadrenotools and libhook_impl, the three small hooks over libhook_impl with -z global.
    The sources are profile-independent (no game_profile.h, no DM_GAME_*), so the same libs serve the prebuilt objects. Returns the library names."""
    AT = DM / 'third_party/libadrenotools'; LN = AT / 'lib/linkernsbypass'
    ATF = TARGET + ['-O2'] + DBG + ['-fPIC', '-w', f'-I{AT / "include"}', f'-I{AT}', f'-I{LN}']
    ATL = ['-fuse-ld=lld', '-shared', '-Wl,-z,max-page-size=16384', '-static-libstdc++', '-landroid', '-llog', '-ldl']
    CXX = str(bin_ / ('clang++.exe' if os.name == 'nt' else 'clang++'))
    libs = [('libadrenotools.so', [AT / 'src/driver.cpp', AT / 'src/bcenabler.cpp', LN / 'android_linker_ns.cpp', LN / 'elf_soname_patcher.cpp'], []),
            ('libhook_impl.so', [AT / 'src/hook/hook_impl.cpp', LN / 'android_linker_ns.cpp', LN / 'elf_soname_patcher.cpp'], ['-fvisibility=hidden'])]
    libs += [(f'lib{h}.so', [AT / f'src/hook/{h}.c'], ['-Wl,-z,global', f'-L{out_dir}', '-lhook_impl']) for h in ('main_hook', 'file_redirect_hook', 'gsl_alloc_hook')]
    newest = max(p.stat().st_mtime for p in AT.rglob('*') if p.is_file())
    for name, files, extra in libs:
        o = out_dir / name
        if o.exists() and o.stat().st_mtime >= newest: continue
        r = subprocess.run([CXX if any(f.suffix == '.cpp' for f in files) else CC] + CC_EXTRA + ATF + [str(f) for f in files] + ['-o', str(o), f'-Wl,-soname,{name}'] + ATL + extra,
                           capture_output=True, text=True, errors='replace')
        print(r.stderr.strip() if r.returncode else f'linked {o}', file=sys.stderr if r.returncode else sys.stdout)
        if r.returncode: sys.exit(1)
    return [name for name, _, _ in libs]

def _canon_flags(flags):
    """Flags with the machine's paths replaced, so the fingerprint does not depend on where the checkout or the NDK live. The most specific path
    goes first: the generated headers' dir contains the game, and replacing
    DM first would hide it (the -I flag would keep the game in it and the
    fingerprint would move with the stub -- that is how Fase 1's fingerprints
    differed across stubs, and the phone could never reproduce them)."""
    return [f.replace(str(gen / a.game), '$GEN').replace(str(DM), '$DM').replace(str(Path(a.ndk)), '$NDK') for f in flags]

def _fingerprint_inputs(generic):
    """The fingerprint's inputs for a generic source list: the sources' hashes
    and the portable flag groups. CC_EXTRA is deliberately NOT among them:
    it is the machine's sysroot wiring (empty on the producer, the phone's
    --sysroot/-resource-dir/-rtlib on the device), while the NDK revision
    already pins its content -- carrying it would make the phone's check fail
    every time. The stub game and its headers are not inputs either: the stub
    never reaches a generic object (the partition test proves it)."""
    sources = {s.relative_to(DM).as_posix(): hashlib.sha256(s.read_bytes()).hexdigest() for s in generic}
    flag_groups = {k: _canon_flags(v) for k, v in (('CFLAGS', CFLAGS), ('INC', INC),
                                                  ('VPX_FLAGS', VPX_FLAGS), ('ZSTD_FLAGS', ZSTD_FLAGS),
                                                  ('ETCPAK_FLAGS', ETCPAK_FLAGS), ('ASTCENC_FLAGS', ASTCENC_FLAGS))}
    return sources, flag_groups

def _try_use_prebuilt(prebuilt_dir):
    """The prebuilt objects at <dir> (<fingerprint>/obj/*.o + host-objs.json),
    checked against the current inputs: ((manifest, dir), '') when they match,
    (None, reason) when they do not -- the caller then falls back to the full
    build instead of failing the port. The check recomputes the fingerprint
    from the local tool tree (sources, portable flags, NDK, API); the stub
    part of the manifest is metadata, never recomputed (the phone has no stub
    profile, and the stub never reaches a generic object)."""
    root = Path(prebuilt_dir)
    try:
        dirs = [d for d in root.iterdir() if d.is_dir()] if root.is_dir() else []
    except OSError as e:
        return None, f'{root}: cannot list it ({e})'
    if len(dirs) != 1:
        return None, f'{root}: expected exactly one <fingerprint> directory, got {len(dirs)}'
    fp_dir = dirs[0]
    try:
        manifest = host_objs.read_manifest(fp_dir / host_objs.MANIFEST_NAME)
    except ValueError as e:
        return None, str(e)
    if fp_dir.name != manifest['fingerprint']:
        return None, f'the directory {fp_dir.name} is not the fingerprint its manifest says ({manifest["fingerprint"][:16]})'
    problems = host_objs.check_manifest_files(manifest, fp_dir)
    if problems:
        return None, 'the objects do not match their manifest: ' + '; '.join(problems)
    generic = [s for s in FILES if s.relative_to(DM).as_posix() not in host_objs.PER_GAME_SOURCES] + VPX + ZSTD + ETCPAK + ASTCENC
    expected = {s.relative_to(DM).as_posix() for s in generic}
    listed = {o['source'] for o in manifest['objects']}
    if listed != expected:
        return None, (f'the manifest lists {len(listed)} generic sources, the build has {len(expected)} '
                      f'(missing {sorted(expected - listed)[:3]}, extra {sorted(listed - expected)[:3]})')
    sources, flag_groups = _fingerprint_inputs(generic)
    try:
        ndk_rev = host_objs.ndk_revision(a.ndk)
    except ValueError as e:
        return None, str(e)
    fp = host_objs.fingerprint(sources, flag_groups, ndk_rev, a.api)
    if fp != manifest['fingerprint']:
        return None, 'the fingerprint does not match the current sources/flags/NDK (the objects are stale: rebuild them)'
    return (manifest, fp_dir), ''

if a.prebuilt_objs:
    # the profile-independent objects only: the core minus the 17 per-game
    # sources, plus the third-party encoders (their own flags, no profile
    # headers at all). The phone links these with the 17 it compiles per
    # game (Fase 2); nothing is linked here, and a failure stops the run:
    # the objects must be complete, --keep-going does not apply.
    generic_core = [s for s in FILES if s.relative_to(DM).as_posix() not in host_objs.PER_GAME_SOURCES]
    generic = generic_core + VPX + ZSTD + ETCPAK + ASTCENC
    objs, failed = build(generic)
    print(f'compiled {len(generic)} sources, {len(failed)} failed' + (': ' + ', '.join(str(f.relative_to(DM)) for f in failed) if failed else ''))
    if failed: sys.exit(1)
    # the fingerprint: the portable inputs only (sources, flags, NDK, API) --
    # the objects' own hashes go in the manifest, for integrity, not in it.
    # The stub headers are recorded in the manifest as metadata (which stub
    # the objects were built with), not as fingerprint inputs: they never
    # reach a generic object, and the phone cannot regenerate them.
    sources, flag_groups = _fingerprint_inputs(generic)
    flags_hash = hashlib.sha256(json.dumps(flag_groups, sort_keys=True, separators=(',', ':')).encode()).hexdigest()
    ndk_rev = host_objs.ndk_revision(a.ndk)
    stub_headers = {n: hashlib.sha256((gen / a.game / n).read_bytes()).hexdigest() for n in ('game_profile.h', 'android_profile.h')}
    fp = host_objs.fingerprint(sources, flag_groups, ndk_rev, a.api)
    dest = Path(a.prebuilt_objs) / fp
    (dest / 'obj').mkdir(parents=True, exist_ok=True)
    entries = []
    total = 0
    for s, o in zip(generic, objs):
        data = o.read_bytes(); total += len(data)
        shutil.copy2(o, dest / 'obj' / o.name)
        entries.append({'source': s.relative_to(DM).as_posix(), 'object': o.name, 'sha256': hashlib.sha256(data).hexdigest(), 'size': len(data)})
    manifest = {'format': host_objs.MANIFEST_FORMAT, 'fingerprint': fp, 'stub_game': a.game,
                'ndk': {'revision': ndk_rev, 'api': str(a.api)}, 'flags': flags_hash, 'stub_headers': stub_headers,
                'per_game': sorted(host_objs.PER_GAME_SOURCES), 'objects': entries}
    if a.adrenotools:
        libs = build_adrenotools(dest)
        manifest['adrenotools'] = [{'name': name, 'sha256': hashlib.sha256((dest / name).read_bytes()).hexdigest(), 'size': (dest / name).stat().st_size} for name in libs]
    (dest / host_objs.MANIFEST_NAME).write_text(json.dumps(manifest, indent=2) + '\n', encoding='utf-8')
    print(f'prebuilt host objects: {len(entries)} objects, {total / 2**20:.1f} MB in {dest} (fingerprint {fp[:16]})')
    sys.exit(0)
_use = None
if a.use_prebuilt_objs:
    _use, _use_reason = _try_use_prebuilt(Path(a.use_prebuilt_objs))
    if _use is None:
        print(f'[build] prebuilt objects not usable ({_use_reason}); compiling the whole host instead')
    else:
        print(f'[build] using prebuilt host objects from {_use[1].name[:16]} ({len(_use[0]["objects"])} objects)')
if _use is None:
    objs, failed = build(FILES)
    if not DM_LINUX: pobjs, pfailed = build(PLAYS)   # jni_android.c: the app's adapter, Android only (the Linux link never takes it)
    else: pobjs, pfailed = [], []
    vobjs, vfailed = build(VPX + ZSTD + ETCPAK + ASTCENC)
    uobjs, ufailed = build(VENDOR) if VENDOR else ([], [])
    objs += uobjs
    failed += pfailed + vfailed + ufailed
    print(f'compiled {len(FILES) + len(PLAYS) + len(VPX) + len(ZSTD) + len(ETCPAK) + len(ASTCENC) + len(VENDOR)} sources, {len(failed)} failed' + (': ' + ', '.join(str(f.relative_to(DM)) for f in failed) if failed else ''))
    if failed and not a.keep_going: sys.exit(1)
    if a.only_compile: sys.exit(1 if failed else 0)
else:
    manifest, fp_dir = _use
    per_game = [s for s in FILES + PLAYS if s.relative_to(DM).as_posix() in host_objs.PER_GAME_SOURCES]
    pobjs_all, pfailed = build(per_game)
    prebuilt_by_source = {o['source']: fp_dir / 'obj' / o['object'] for o in manifest['objects']}
    per_game_objs = {s.relative_to(DM).as_posix(): o for s, o in zip(per_game, pobjs_all)}
    # the link order exactly as the full build: FILES in order (prebuilt or
    # per-game), then jni_android.c, then the vendor objects -- only where
    # each .o comes from changes, so the link section below runs unchanged.
    # (a plain .get(rel, prebuilt[rel]) would evaluate the default eagerly
    # and raise KeyError for the per-game sources, which are not prebuilt)
    objs = []
    for s in FILES:
        rel = s.relative_to(DM).as_posix()
        objs.append(per_game_objs[rel] if rel in per_game_objs else prebuilt_by_source[rel])
    pobjs = [per_game_objs['android/jni_android.c']] if not DM_LINUX else []
    vendor_sources = {s.relative_to(DM).as_posix() for s in VPX + ZSTD + ETCPAK + ASTCENC}
    vobjs = [fp_dir / 'obj' / o['object'] for o in manifest['objects'] if o['source'] in vendor_sources]
    uobjs = []
    failed = pfailed
    print(f'compiled {len(per_game)} per-game sources, {len(failed)} failed' + (': ' + ', '.join(str(f.relative_to(DM)) for f in pfailed) if failed else ''))
    if failed and not a.keep_going: sys.exit(1)
    if a.only_compile: sys.exit(1 if failed else 0)

LIBS = (['-lz', '-lm', '-ldl', '-lpthread'] + (['-lvulkan'] if a.gfx == 'vk' else []) + (['-lSDL3'] if DM_LINUX else []) if DM_LINUX else
        ['-landroid', '-llog', '-lvulkan', '-laaudio', '-lnativewindow', '-lmediandk', '-lz', '-lm', '-ldl',
         '-lc++_static', '-lc++abi'])   # -lz: the gamepad theme's PNGs (overlay_theme.c); the static C++ runtime, after the objects (see below)
LDFLAGS = TARGET + ['-Wl,-z,max-page-size=16384', '-Wl,--build-id']
if not DM_LINUX: LDFLAGS += ['-fuse-ld=lld', '-Wl,--error-limit=0', '-Wl,-z,nostart-stop-gc']
elif _sh.which('ld.lld'): LDFLAGS += ['-fuse-ld=lld']   # brew llvm's linker; the system's default when there is none
if DM_LINUX: LDFLAGS += ['-L/usr/lib/aarch64-linux-gnu']   # 宿主 lib 目录：payload clang 驱动的搜索路径不含它（-lSDL3 等宿主库）
if DM_LINUX and _sdl_from_pkg and not any(f.startswith('--sysroot=') for f in CC_EXTRA):
    LDFLAGS += [f'-L{_glibc / "usr/lib/aarch64-linux-gnu"}']   # the package's SDL3, when the machine's own libc made the sysroot unnecessary (with the sysroot, -lSDL3 already resolves inside it)
if DM_LINUX:
    # The menu UI's vendor C++ (third_party/cimgui). This container ships the libstdc++ runtime
    # without the -dev symlink (-lstdc++ fails) and without clang++: link the versioned library
    # directly — the recorded DT_NEEDED is the same soname as -lstdc++ would give.
    _stdcpp = '/usr/lib/aarch64-linux-gnu/libstdc++.so.6'
    LDFLAGS += [_stdcpp] if Path(_stdcpp).is_file() else ['-lstdc++']
if not DM_LINUX:
    # The ETC2 encoder (third_party/etcpak) and the ASTC encoder (third_party/astcenc) are C++: their objects need the C++
    # runtime (astcenc's operator new with std::nothrow, std::mutex, exceptions). -static-libstdc++ alone does not link it:
    # this build links with clang, the C driver, which only adds the C++ runtime for a C++ link -- the final link line
    # carried no -lstdc++ at all, and the .so kept the runtime undefined and failed to load on the phone
    # (dlopen: cannot locate symbol _ZSt7nothrow). So the static archives are named explicitly in LIBS, after the
    # objects, and the linker pulls the members the objects need; the order is the NDK's own (its -lc++ script is
    # INPUT(-lc++_static -lc++abi)). The archives live in the packaged toolchain (build_toolchain.py keeps them);
    # a toolchain without them fails require_static_cxx() above instead of producing a .so that cannot load.
    LDFLAGS += ['-static-libstdc++']
if DM_LINUX and FF_LIBS: LIBS += FF_LIBS   # the movie decoder (linux/movie_ffmpeg.c)
def link(args, name):
    # The 192 object paths under a long checkout exceed Windows' command-line limit (WinError 206).
    # Clang reads Windows-quoted arguments from a UTF-8 response file, including paths with spaces.
    if os.name == 'nt':
        rsp = out / f'{name}.rsp'; rsp.write_text(subprocess.list2cmdline(args), encoding='utf-8')
        args = ['--rsp-quoting=windows', '@' + str(rsp)]
    return subprocess.run([CC] + CC_EXTRA + args, capture_output=True, text=True, errors='replace')   # CC_EXTRA: the on-device toolchain's sysroot and runtime

if a.play:   # libdmhost.so: the whole host + the app's JNI adapter, statically linked (jni_android.c) — the app's :play runtime, the same front the exported APK carries
    r = link(LDFLAGS + ['-shared', '-Wl,-soname,libdmhost.so', '-o', str(out / 'libdmhost.so')] + [str(o) for o in objs + pobjs + vobjs] + LIBS, 'libdmhost-play')
    print(r.stderr.strip() if r.returncode else f'linked {out / "libdmhost.so"}', file=sys.stderr if r.returncode else sys.stdout)
    if r.returncode: sys.exit(1)
    if a.release:   # the static symbol table goes too (the dynamic one stays: the JNI surface)
        _strip = (bin_ / ('llvm-strip.exe' if os.name == 'nt' else 'llvm-strip'))
        if NX2A_ARM_HOST:
            _strip = Path(_sh.which('llvm-strip') or _sh.which('llvm-strip-18') or _sh.which('strip') or _strip)
        subprocess.run([str(_strip), '--strip-unneeded', str(out / 'libdmhost.so')], check=True)
        print(f'stripped {out / "libdmhost.so"}: {(out / "libdmhost.so").stat().st_size // 1024} KB')
if a.exe:
    r = link(LDFLAGS + ['-pie', '-o', str(out / 'dmhost')] + [str(o) for o in objs + vobjs] + LIBS, 'dmhost')
    print(r.stderr.strip() if r.returncode else f'linked {out / "dmhost"}', file=sys.stderr if r.returncode else sys.stdout)
    if r.returncode: sys.exit(1)
if a.lib:
    r = link(LDFLAGS + ['-shared', '-Wl,-soname,libdmhost.so', '-o', str(out / 'libdmhost.so')] + [str(o) for o in objs + vobjs] + LIBS, 'libdmhost')
    print(r.stderr.strip() if r.returncode else f'linked {out / "libdmhost.so"}', file=sys.stderr if r.returncode else sys.stdout)
    if r.returncode: sys.exit(1)
    if a.release:   # the static symbol table goes too (the dynamic one stays: ANativeActivity_onCreate)
        _strip = (bin_ / ('llvm-strip.exe' if os.name == 'nt' else 'llvm-strip'))
        if NX2A_ARM_HOST:   # the NDK's llvm-strip is an x86-64 binary: the phone's own
            _strip = Path(_sh.which('llvm-strip') or _sh.which('llvm-strip-18') or _sh.which('strip') or _strip)
        subprocess.run([str(_strip), '--strip-unneeded', str(out / 'libdmhost.so')], check=True)
        print(f'stripped {out / "libdmhost.so"}: {(out / "libdmhost.so").stat().st_size // 1024} KB')

# --adrenotools: the driver loader and its hooks, built by build_adrenotools()
# above (the same build the prebuilt objects use, into their own directory).
# In --use-prebuilt-objs mode the manifest's own libs are copied instead,
# when the objects were built with them (their SHA-256 was already checked);
# otherwise they are built as today.
if a.adrenotools:
    if _use is not None and _use[0].get('adrenotools'):
        for lib in _use[0]['adrenotools']:
            shutil.copy2(_use[1] / lib['name'], out / lib['name'])
            print(f'prebuilt {out / lib["name"]}')
    else:
        build_adrenotools(out)
