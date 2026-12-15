"""Rebuild only a game's player runtime. The fresh components go into the app's private runtimes folder
(NX2A_RUNTIMES, one folder per title ID, with a build.json marker beside them) — or, when that is not
set, back into the pack's own places as before (the desktop tool and the upstream engine keep that
layout)."""
import hashlib
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
from pathlib import Path

from porter import config, profiles_layer, toolchain
from porter.paths import DM

HOOKS = ('libhook_impl.so', 'libmain_hook.so', 'libfile_redirect_hook.so', 'libgsl_alloc_hook.so')

# Where the runtime lives in a pack: the host in its own folder, the managed hooks beside the drivers.
HOST = 'host/libdmhost.so'
HOOK_DIR = 'drivers'

# The files a runtime update owns and replaces in place.
RUNTIME_FILES = (HOST,) + tuple(f'{HOOK_DIR}/{name}' for name in HOOKS)


def install(source: Path, target: Path):
    """Put a staged component in its place. The rename is one atomic step: the file is never half there."""
    target.parent.mkdir(parents=True, exist_ok=True)
    try:
        os.replace(source, target)
    except OSError:
        # Another filesystem (a drivers folder on another volume): copy it in and rename it over.
        pending = target.with_name(target.name + '.part')
        with source.open('rb') as src, pending.open('wb') as dst:
            shutil.copyfileobj(src, dst)
            dst.flush()
            os.fsync(dst.fileno())
        os.replace(pending, target)


def runtimes_root():
    """The app's private runtimes folder (NX2A_RUNTIMES), or None when the caller did not give one:
    without it the runtime goes back into the pack, as the desktop tool's layout has it."""
    given = os.environ.get('NX2A_RUNTIMES', '').strip()
    return Path(given) if given else None


def build_marker(profile_h, romfs='', env_stamp=None):
    """The build fingerprint the runtime was made with: the profile it was built from (the game_profile.h's
    hash — the alias headroom is in there) and where the game's files live (the RomFS is not in the pack: the
    host reads it from there). The marker goes in last, so its presence says the runtime is whole; the app
    loads a runtime that has one and never rebuilds it for a version difference (an app update leaves every
    pack's runtime alone: a rebuild happens only when the runtime is missing or the player asks for it)."""
    if env_stamp is None:
        env_stamp = os.environ.get('NX2A_ENV_STAMP', '')
    return {'profile_h': profile_h or '', 'romfs': romfs or '',
            'env_stamp': env_stamp or ''}


def embed_profile(pack: Path, title_id: str, profile_dir: Path) -> bool:
    """Copy the profile a runtime was built from into the pack's own profile/<title ID>/ (the two tsv files,
    each one atomic rename; the source copy stays where it is - this is a copy, not a move). Best-effort: True
    when the pack carries them, False when they were already there or the write failed (an unmounted card, say)
    - the next rebuild simply falls back again."""
    target = pack / 'profile' / title_id
    if target == profile_dir: return False
    try:
        target.mkdir(parents=True, exist_ok=True)
        for src in sorted(profile_dir.iterdir()):
            if not src.is_file(): continue   # 子目录不属于档案本身
            pending = target / (src.name + '.part')
            with src.open('rb') as f, pending.open('wb') as dst:
                shutil.copyfileobj(f, dst)
                dst.flush()
                os.fsync(dst.fileno())
            os.replace(pending, target / src.name)
        return True
    except OSError:
        return False


def read_marker(target: Path) -> dict:
    """The build marker a runtime folder carries, or an empty dict without one"""
    try:
        return json.loads(target.read_text(encoding='utf-8'))
    except (OSError, ValueError):
        return {}


def write_marker(target: Path, marker: dict):
    """The build marker goes in last: a runtime without its marker is rebuilt, never loaded half-known."""
    target.parent.mkdir(parents=True, exist_ok=True)
    pending = target.with_name(target.name + '.part')
    with pending.open('w', encoding='utf-8') as stream:
        json.dump(marker, stream, indent=2)
        stream.flush()
        os.fsync(stream.fileno())
    os.replace(pending, target)


def universal_build_args(output: Path, jobs=None) -> list[str]:
    """build.py's command line for the universal host (build.py --universal): the same shapes as build_args, with no game:
    one libdmhost.so for every universal pack, its constants in each pack's game.cfg."""
    jobs = jobs or os.cpu_count() or 8
    if os.environ.get('NX2A_HOST_OS') == 'linux':
        return [sys.executable, str(DM / 'android/build.py'), '--universal', '--out', str(output), '--jobs', str(jobs),
                '--os', 'linux', '--gfx', 'vk', '--exe', '--release']
    ndk, _ = toolchain.find_ndk(config.load())
    if ndk is None:
        raise ValueError('The Android compiler is unavailable. Prepare the environment and retry.')
    args = [sys.executable, str(DM / 'android/build.py'), '--universal',
            '--ndk', str(ndk), '--out', str(output), '--play', '--release', '--jobs', str(jobs)]
    host_objs = DM.parent.parent / 'host-objs'
    if host_objs.is_dir():
        args += ['--use-prebuilt-objs', str(host_objs)]
    if not all((DM.parent.parent / 'tools' / 'adrenotools' / name).is_file() for name in HOOKS):
        args.append('--adrenotools')
    return args


def build_args(title_id: str, output: Path, jobs=None) -> list[str]:
    """build.py's command line for the rebuilt runtime. The launcher's line (NX2A_HOST_OS=linux)
    builds the pack's Linux ELF — the very same command a full port builds its host with
    (phone_port.linux_host_args), no NDK and no loader hooks, for Linux runs the system's
    Vulkan driver. The app's line builds libdmhost.so with the NDK, statically linked with the
    app's JNI adapter."""
    jobs = jobs or os.cpu_count() or 8
    if os.environ.get('NX2A_HOST_OS') == 'linux':
        from porter.phone_port import linux_host_args
        return linux_host_args(title_id, output, jobs)
    ndk, _ = toolchain.find_ndk(config.load())
    if ndk is None:
        raise ValueError('The Android compiler is unavailable. Prepare the environment and retry.')
    args = [sys.executable, str(DM / 'android/build.py'), '--game', title_id,
            '--ndk', str(ndk), '--out', str(output), '--play', '--release', '--jobs', str(jobs)]
    if not all((DM.parent.parent / 'tools' / 'adrenotools' / name).is_file() for name in HOOKS):
        args.append('--adrenotools')
    return args


def profile_candidates(pack, title_id):
    """Where the profile this pack was built with may live: the pack's own copy first (the two tsv files travel
    with the pack, so a rebuild on another device - or after the workspace is gone - finds them), then the build
    workspace's own copies (the headroom copy, the derived one, the provisional one - older packs rely on them
    until their first successful rebuild writes the pack's copy), then the player's imported profiles."""
    yield Path(pack) / 'profile' / title_id
    build = Path(os.environ.get('NX2A_WORK') or tempfile.gettempdir()) / f'{title_id}_build'
    for name in ('profile-mem', 'profile-derived', 'profile'):
        yield build / name / title_id
    yield profiles_layer.layer_dir() / title_id


def profile_fingerprint(directory):
    """sha256 of the game_profile.h the profile in this folder makes (as the host build makes it), or None when the
    folder holds no usable profile"""
    if not (directory / 'game.tsv').is_file() or not (directory / 'android.tsv').is_file(): return None
    with tempfile.TemporaryDirectory(prefix='nx2a_profile_') as t:
        header = Path(t) / 'game_profile.h'
        env = dict(os.environ, DM_GAMES_DIR=str(directory.parent), DM_GAMES_FIRST='1')
        run = subprocess.run([sys.executable, str(DM / 'games/game.py'), 'header', str(directory), str(header)],
                             capture_output=True, text=True, errors='replace', env=env)
        if run.returncode or not header.is_file(): return None
        return hashlib.sha256(header.read_bytes()).hexdigest()


def find_profile(pack, title_id):
    """(the profile to rebuild with, whether any candidate was there at all)

    The pack carries the profile it was built with (embed_profile), so the first usable candidate
    wins: the pack's own copy, then the build workspace's, then the player's imported layer. There
    is no fingerprint check — the profile the pack carries is the truth by decision."""
    for candidate in profile_candidates(pack, title_id):
        if profile_fingerprint(candidate) is not None: return candidate, True
    return None, False


# The per-build tables a profile header reads (the source of truth is BUILD_TABLES in
# nxnative/dm/games/game.py). Packs ported before those rows moved out of the host's hardcoded
# table (aa063adb, 2026-11-19) carry none of them in any copy of their profile: a rebuild has to
# fill them from the build workspace or the player's imported profiles layer, or the rebuilt UE
# runtime would install no allocator and the game would crash at boot.
BUILD_TABLE_FILES = ('ue_malloc.tsv', 'fps_locks.tsv')


def stage_profile(profile: Path, staged: Path, title_id: str, pack: Path, emit) -> list[str]:
    """Copy the whole profile into the build's scratch folder — the fingerprint then hashes exactly
    what the build compiles — and fill any per-build table the profile copy lacks from the other
    candidates: the pack's copy, the build workspace, the player's imported profiles layer. Emits
    the staged file list and returns it; a table that exists nowhere is reported and the rebuild
    carries on (the wide existing semantics: no new hard failure)."""
    staged.mkdir(parents=True)
    names = []
    for src in sorted(profile.iterdir()):
        if not src.is_file(): continue
        shutil.copyfile(src, staged / src.name)
        names.append(src.name)
    missing = []
    for name in BUILD_TABLE_FILES:
        if (staged / name).is_file(): continue
        source = next((c for c in profile_candidates(pack, title_id)
                       if c.resolve() != profile.resolve() and (c / name).is_file()), None)
        if source is None:
            missing.append(name); continue
        shutil.copyfile(source / name, staged / name)
        names.append(name)
        emit(f'Filled {name} into the staged profile from {source}.')
    if missing:
        # A UE game without ue_malloc.tsv loses its allocator in the rebuild (the crash this fixes);
        # a game that never had the table compiles fine without it, so only the UE case is [RED].
        unreal = 'unreal' in (staged / 'game.tsv').read_text(encoding='utf-8', errors='replace').lower()
        what = ' or '.join(missing)
        if 'ue_malloc.tsv' in missing and unreal:
            emit(f'[RED] The profile has no {what} anywhere (pack copy, build workspace, imported profiles): '
                 f'a rebuilt UE runtime would run without its allocator and crash at boot. Import a current profiles pack or port the game again.')
        else:
            emit(f'Note: the staged profile has no {what} (no pack copy, workspace or imported profile has it); '
                 f'the runtime compiles without those rows.')
    emit('Profile staged: ' + ', '.join(names))
    return names


def rebuild(pack, *, jobs=None, emit=print):
    pack = Path(pack).resolve()
    manifest_path = pack / 'nx2a-data.json'
    manifest = json.loads(manifest_path.read_text(encoding='utf-8'))
    title_id = manifest.get('title_id', '')
    if not isinstance(title_id, str) or not re.fullmatch(r'[0-9A-Fa-f]{16}', title_id):
        raise ValueError('Invalid game identity. Port the game again from its original files.')
    universal = bool(manifest.get('universal'))   # a universal pack: no profile anywhere, the runtime is the universal host
    profile, _found = (None, False) if universal else find_profile(pack, title_id)
    if profile is None and not universal:
        raise ValueError('No game profile for this game. Port the game again from its original files.')
    root = Path(os.environ.get('NX2A_WORK') or tempfile.gettempdir()) / 'runtime'
    root.mkdir(parents=True, exist_ok=True)
    stage = None
    activated = False
    try:
        with tempfile.TemporaryDirectory(prefix=title_id + '-', dir=root) as scratch:
            scratch = Path(scratch)
            # Snapshot the whole profile (game.tsv, android.tsv and every table the header reads,
            # such as ue_malloc.tsv): the fingerprint then hashes exactly what the build compiles.
            # A two-file snapshot dropped the per-build rows and every rebuilt UE game lost its
            # allocator (the game crashed in nninitStartup on the zeroed FMallocBinned3 its cut
            # constructor had left). Old packs carry the tables in no copy of their own:
            # stage_profile fills them from the build workspace or the imported profiles layer.
            profile_root = scratch / 'profile'
            staged_profile = profile_root / title_id
            if universal:
                emit('Universal pack: rebuilding the one universal host (no profile; the constants are the pack\'s game.cfg)')
                chosen = None
            else:
                stage_profile(profile, staged_profile, title_id, pack, emit)
                chosen = profile_fingerprint(staged_profile)
            output = scratch / 'host'
            android = os.environ.get('NX2A_HOST_OS') != 'linux'   # the launcher's line builds the pack's own Linux ELF
            args = universal_build_args(output, jobs) if universal else build_args(title_id, output, jobs)
            env = dict(os.environ) if universal else dict(os.environ, DM_GAME=title_id, DM_GAMES_DIR=str(profile_root), DM_GAMES_FIRST='1')
            tc_lib = toolchain.toolchain_lib_dirs()
            if tc_lib: env['LD_LIBRARY_PATH'] = str(tc_lib[0]) + os.pathsep + env.get('LD_LIBRARY_PATH', '')
            emit('Building the player runtime')
            with subprocess.Popen(args, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors='replace') as process:
                for line in process.stdout: emit(line.rstrip())
                if process.wait(): raise RuntimeError('Runtime compilation failed. Retry, or port the game again from its original files.')
            host = output / ('libdmhost.so' if android else 'dmhost')
            with host.open('rb') as stream: header = stream.read(20)
            if len(header) < 20 or header[:5] != b'\x7fELF\x02' or struct.unpack_from('<H', header, 18)[0] != 183:
                raise ValueError('The compiler did not produce a' + ('n Android' if android else '') + ' ARM64 runtime.')
            stage = Path(tempfile.mkdtemp(prefix='.runtime-', dir=pack))
            components = [host]
            if android:
                prebuilt = DM.parent.parent / 'tools' / 'adrenotools'
                hooks = prebuilt if all((prebuilt / name).is_file() for name in HOOKS) else output
                for name in HOOKS:
                    if not (hooks / name).is_file(): raise ValueError(f'Missing runtime component: {name}')
                components += [hooks / name for name in HOOKS]
            for source in components:
                with source.open('rb') as src, (stage / source.name).open('wb') as dst:
                    shutil.copyfileobj(src, dst)
                    dst.flush()
                    os.fsync(dst.fileno())
            target_root = runtimes_root() if android else None   # the managed runtimes folder is the app's layout
            if target_root is not None:
                # The runtime goes to the app's private folder, one folder per title ID, with its build
                # marker beside it (the marker is written last: a runtime without one is rebuilt, never
                # loaded half-known). The pack keeps only its game data; the manifest's 'host' key goes
                # (a pack without it reads as the new layout — the runtime is the folder's, not the pack's).
                # The manifest's own management fields (the profile this was built from, the interface
                # revision) still come back, so the pairing check keeps working the way it always has.
                target = target_root / title_id.lower()
                for name in HOOKS:
                    install(stage / name, target / name)
                install(stage / 'libdmhost.so', target / 'libdmhost.so')
                # where the game's files live moves from the manifest into the runtime's marker (the RomFS is
                # not in the pack): a rebuild keeps the folder it had, a first migration takes it from the manifest
                previous = read_marker(target / 'build.json') if (target / 'build.json').is_file() else None
                romfs = manifest.pop('romfs_at', '') or (previous.get('romfs') if previous else '')
                write_marker(target / 'build.json', build_marker(chosen, romfs))
                manifest.pop('host', None)
                manifest.pop('host_front', None)
                if universal: manifest.pop('profile_h', None)
                else: manifest['profile_h'] = chosen; embed_profile(pack, title_id, staged_profile)
            elif android:
                # No runtimes folder given (the desktop tool, the upstream engine): the runtime lives in
                # the pack's own places, the way it always has. The hooks go in first and the host last
                # (the host is the one that loads them); each one is a single rename, so a file is never
                # half in place.
                for name in HOOKS:
                    install(stage / name, pack / HOOK_DIR / name)
                install(stage / 'libdmhost.so', pack / HOST)
                manifest['host'] = HOST
                if universal: manifest.pop('profile_h', None)
                else: manifest['profile_h'] = chosen   # the profile this runtime was built from (a pack without one gets it now)
                manifest.pop('host_front', None)
                if not universal: embed_profile(pack, title_id, staged_profile)
            else:
                # The launcher's line: the runtime is the pack's own executable (the manifest's 'exe',
                # the file the launcher looks for with its exec bit) and nothing else — Linux runs the
                # system's Vulkan driver, so there are no loader hooks to refresh. The game data,
                # env.txt and saves are not touched; the profile a full re-port would use goes into
                # the pack for the next rebuild, as on the app's line.
                install(stage / 'dmhost', pack / 'host/dmhost')
                os.chmod(pack / 'host/dmhost', 0o755)   # the launcher runs it: a plain copy carries no exec bit
                manifest.pop('host', None)
                manifest.pop('host_front', None)
                manifest['exe'] = 'host/dmhost'
                if universal: manifest.pop('profile_h', None)
                else: manifest['profile_h'] = chosen; embed_profile(pack, title_id, staged_profile)
            pending = stage / 'manifest.json'
            with pending.open('w', encoding='utf-8') as stream:
                json.dump(manifest, stream, indent=2)
                stream.flush()
                os.fsync(stream.fileno())
            os.replace(pending, manifest_path)
            activated = True
            # The staged copy and the folders older packs kept their runtime in are dead now: only the
            # manifest (or, in the new layout, the runtimes folder's marker) activates a runtime.
            for old in pack.glob('.runtime-*'):
                if old.is_dir(): shutil.rmtree(old, ignore_errors=True)
                else: old.unlink(missing_ok=True)
        return {'data': str(pack), 'title_id': title_id, 'name': manifest.get('name', title_id)}
    finally:
        if stage is not None and not activated:
            shutil.rmtree(stage, ignore_errors=True)
