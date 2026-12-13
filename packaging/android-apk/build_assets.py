#!/usr/bin/env python3
"""Assemble the phone app's payload: the rootfs, the toolchain, the tool's tree and the Python modules.

The app unpacks this on its first start. The rootfs comes from the nixport payload (the supply channel's release:
the patched glibc, Python and the rest of the runtime), the toolchain from Google's NDK and an ARM64 LLVM, and the
tool's own tree from this repository.

    python3 build_assets.py --out <dir> --apk-out <dir> [--payload <file>] [--toolchain <dir>] [--wheels <dir>]

--out is the working tree: the tool's tree is staged there, and the scripts that build the C# tools and the
driver's hooks add their own files to it afterwards (--finalize packs it again). --apk-out is what the Gradle
build takes as the app's assets:

    <apk>/payload.tar.gz   the environment in one archive: rootfs/ and tool/ (the tool's tree, the compiler, the
                           .NET runtime) and agent/ (the assistant's engine). The permissions travel with the
                           files: the APK's assets carry none.
    <apk>/payload-stamp    the archive's SHA-256: the app compares it with the one the environment was built with
    <apk>/drivers/         the Vulkan driver the app ships (Mesa's Turnip), unpacked by the app itself
    <apk>/manifest.json    what is in there and what it is for

--env-out <dir> packs the environment as three separate parts instead (the APK stays small): one archive per
tree the environment is made of — environment-rootfs.pkg, environment-tool.pkg, environment-agent.pkg — plus
environment.json, the manifest that says what they are (each part's SHA-256 and size, and the stamp of the
whole environment). The APK then carries only environment.json (a few hundred bytes), and the app downloads
the parts from the project's own releases on its first start, checks each one and unpacks it. The parts are
only packed again when the environment changed: a fingerprint of the inputs (the payload, the tool's tree,
the C# tools' and the loader's sources, the toolchain) is recorded in the manifest, and a build whose
fingerprint matches the one on disk reuses the parts — so rebuilding the app is a Gradle build, not a
repack of the environment. --force-env packs them again whatever the fingerprint says. --finalize packs
the parts after the C# tools and the loader's hooks joined the tree, as it packs the single archive.
"""
import argparse, gzip, hashlib, importlib.util, json, os, re, shutil, subprocess, sys, tarfile, urllib.request
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent.parent
# What the app needs from the repository: the pipeline and the engine. The desktop app's GUI (PySide6), the probes,
# the tests and the documentation are not on the phone.
KEEP = ['porter', 'nxnative']
# The names are directories, not files: copy_tree skips a directory with one of these names (and everything under
# it) but still copies a file with the same name. The 'ios' entry is for the upstream iOS directory
# (nxnative/dm/ios/); the libc++ header `ios` (sysroot/usr/include/c++/v1/ios) shares the name and must travel.
SKIP_DIRS = {'__pycache__', '.git', '.github', '.githooks', '.claude', '.idea', '.vscode', 'probes', 'tests', 'devtools',
             'packaging', 'docs', 'gui', 'ios', 'out', 'build', '.pytest_cache'}
# The tool's own tree holds what a local build left behind (nx_extract's bin/ and obj/): the phone does not need it.
# The build tools have bin directories of their own (the toolchain's clang/bin, its bin/glslc): they are part of the
# tools, so only the tool's tree is stripped of them.
TOOL_SKIP = SKIP_DIRS | {'bin', 'obj'}
SKIP_FILES = {'.DS_Store'}
# The two fonts the shared font is built from (dm/tools/cjk_font.py): the phone never rebuilds it, so the built font
# and the license texts travel and the sources do not (4.25 MB of sources for 3.16 MB of built font).
SKIP_SOURCES = {'DroidSansFallbackFull.ttf', 'OpenSans-Regular.ttf'}
# The Python modules the porter needs on the phone (the desktop GUI's PySide6 is not among them).
MODULES = ['lz4', 'capstone', 'pillow', 'fonttools', 'pyyaml', 'pycryptodome', 'backports.zstd']
# The NuGet packages the C# tools need (nx_extract reads the NCAs): the phone restores them from its own folder.
NUGET = [('LibHac', '0.19.0')]
# A game profile folder (dm/games/<title ID>): the app does not carry the profiles (the player imports them)
PROFILE_DIR = re.compile(r'^[0-9A-F]{16}$')


def _skipped(rel: Path, skip, is_dir: bool) -> bool:
    """Whether the path is inside a skipped directory, or is one itself.

    The skip names are directories: only a directory's own name (and the
    directories above it) counts. A file with a skipped name is still copied —
    the libc++ header `ios` (sysroot/usr/include/c++/v1/ios) was lost because
    the name was meant for the upstream iOS directory (nxnative/dm/ios/) and
    the old rule skipped any path with that component."""
    parts = rel.parts if is_dir else rel.parts[:-1]
    return any(part in skip for part in parts)


def copy_tree(src: Path, dst: Path, skip=SKIP_DIRS):
    """Copies a tree, leaving out what the phone does not need"""
    for p in sorted(src.rglob('*')):
        rel = p.relative_to(src)
        if _skipped(rel, skip, p.is_dir()): continue
        if in_profile_dir(rel): continue   # the game profiles: the player imports them (porter profiles import), the app does not carry them
        if p.name in SKIP_FILES or p.name in SKIP_SOURCES or p.name.endswith(('.pyc', '.apk', '.dmsv', '.spv', '.pdb')): continue   # the debug symbols carry the build machine's paths
        target = dst / rel
        if p.is_dir():
            target.mkdir(parents=True, exist_ok=True)
        elif p.is_file():
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(p, target)
            if p.suffix == '.py': target.chmod(0o644)
        elif p.is_symlink():
            target.parent.mkdir(parents=True, exist_ok=True)
            link = os.readlink(p)
            if not target.exists(): target.symlink_to(link)


def in_profile_dir(rel: Path):
    """The path is inside a game profile folder (dm/games/<title ID>/): the profiles are not carried by the app.

    The player imports them instead (porter profiles import): the profile folders are half a gigabyte of shader tables, and the app's
    update would copy them again with every release. The tools that read a profile (game.py, the shader tools, the host build) find the
    imported ones through DM_GAMES_DIR.
    """
    parts = rel.parts
    if 'games' not in parts: return False
    return bool(PROFILE_DIR.match(parts[parts.index('games') + 1])) if parts.index('games') + 1 < len(parts) else False


def profiles_out(cache: Path):
    """Where the game profiles package goes: beside the assets, not in them"""
    d = cache / 'profiles'
    d.mkdir(parents=True, exist_ok=True)
    return d


def profiles_fingerprint(games: Path) -> str:
    """Whether the game profiles changed: the revision that counts them, and each profile
    file's path, size and mtime. The package is reproducible (the same profiles give the
    same bytes), so an unchanged fingerprint means the package on disk is still the one
    this build would cut — it is reused, not cut again (half a gigabyte of shader tables,
    re-zipped on every build otherwise)."""
    h = hashlib.sha256()
    rev = REPO / 'porter' / 'revision.py'
    if rev.is_file():
        h.update(rev.read_bytes())
    if games.is_dir():
        for p in sorted(games.rglob('*')):
            if p.is_file() and '__pycache__' not in p.parts:
                st = p.stat()
                h.update(f'{p.relative_to(games).as_posix()}|{st.st_size}|{st.st_mtime_ns}\n'.encode())
    return h.hexdigest()


def cut_profiles(games: Path, out: Path):
    """Cuts the game profiles package and returns (its manifest, the package's path).

    The package is the app's second artifact: the app carries only the manifest (the package's name, its digest
    and its revision), so the player can tell whether the package they imported is the one this build made.
    A package whose fingerprint matches the one on disk is reused: cutting it again would give the same bytes.
    """
    spec = importlib.util.spec_from_file_location('profiles_zip', REPO / 'devtools/profiles_zip.py')
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    name = f'nx2arm-profiles-r{mod.PROFILES_REVISION}-{mod.PROFILES_COMMIT[:8]}.zip'
    fingerprint = profiles_fingerprint(games)
    sidecar = out / '.profiles-fingerprint'
    existing = out / 'profiles.json'
    if (sidecar.is_file() and sidecar.read_text(encoding='utf-8').strip() == fingerprint
            and existing.is_file()):
        manifest = json.loads(existing.read_text(encoding='utf-8'))
        path = out / manifest.get('name', name)
        if path.is_file() and manifest.get('sha256') == file_sha256(path):
            print(f'   {manifest["count"]} game profile(s), unchanged, sha256 {manifest["sha256"][:16]}')
            return manifest, path
    manifest, path = mod.cut(games, out / name)
    mod.write_manifest(manifest, out / 'profiles.json')
    sidecar.write_text(fingerprint + '\n', encoding='utf-8')
    print(f'   {manifest["count"]} game profile(s), {manifest["size"] / 2**20:.1f} MB, sha256 {manifest["sha256"][:16]}')
    return manifest, path


def nuget_packages(target: Path, cache: Path = None):
    """The NuGet packages the tools need, as a local source: the phone has no network, and a restore that
    waits for a name server that never answers looks like a build that never ends.
    A copy in the cache is used when there is one: the download needs the network."""
    print('>> the NuGet packages (the phone builds offline)')
    packages = target / 'packages'
    packages.mkdir(parents=True, exist_ok=True)
    for name, version in NUGET:
        f = packages / f'{name.lower()}.{version}.nupkg'
        if not f.exists():
            local = (cache / f.name) if cache else None
            if local and local.exists():
                shutil.copy2(local, f)
            else:
                url = f'https://www.nuget.org/api/v2/package/{name}/{version}'
                with urllib.request.urlopen(url) as r, open(f, 'wb') as out:
                    shutil.copyfileobj(r, out, 1 << 20)
        print(f'   {f.name}')
    # the restore looks here and nowhere else: no name server, no timeout
    (target / 'NuGet.config').write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n<configuration>\n  <packageSources>\n    <clear />\n'
        '    <add key="local" value="packages" />\n  </packageSources>\n</configuration>\n', encoding='utf-8')
    return target


def wheels(target: Path, cache: Path = None):
    """The Python modules, as the aarch64 wheels for the rootfs's Python (3.13).
    A copy in the cache is used when there is one: the download needs the network.
    The cache records which modules it holds (.modules): a cache whose marker says other
    modules is not used — the download below runs instead, and the cache is replaced with
    what was fetched, so the next build reuses it. A cache with no marker is used as it
    is (the old behaviour) and marked with the modules it is taken to hold."""
    if target.exists(): return target
    if cache and cache.exists():
        marker = cache / '.modules'
        if marker.is_file() and marker.read_text(encoding='utf-8').strip() != '\n'.join(MODULES):
            print(f'>> the Python modules (the cache is stale: the modules changed)')
            shutil.rmtree(cache, ignore_errors=True)
        else:
            print(f'>> the Python modules (from {cache})')
            shutil.copytree(cache, target, ignore=shutil.ignore_patterns('.modules'))
            marker.write_text('\n'.join(MODULES) + '\n', encoding='utf-8')
            return target
    print('>> the Python modules (aarch64 wheels for Python 3.13)')
    tmp = Path(str(target) + '.tmp')
    shutil.rmtree(tmp, ignore_errors=True); tmp.mkdir(parents=True)
    names = []
    for m in MODULES:
        r = subprocess.run([sys.executable, '-m', 'pip', 'download', '--only-binary=:all:', '--no-deps',
                            '--platform', 'manylinux2014_aarch64', '--python-version', '3.13', '--implementation', 'cp',
                            '-d', str(tmp), m], capture_output=True, text=True)
        if r.returncode: raise SystemExit(f'pip download {m} failed:\n{r.stdout}\n{r.stderr}')
        names.append(m)
    for wheel in tmp.glob('*.whl'):
        import zipfile
        with zipfile.ZipFile(wheel) as z: z.extractall(target)
        print(f'   {wheel.name}')
    shutil.rmtree(tmp, ignore_errors=True)
    if cache:
        # the cache holds what was just fetched, so the next build reuses it
        shutil.copytree(target, cache, ignore=shutil.ignore_patterns('.modules'))
        (cache / '.modules').write_text('\n'.join(MODULES) + '\n', encoding='utf-8')
    return target


# The programs outside the rootfs that the closure needs: the build tools and the C# tools. They are Linux
# binaries too, and the libraries they want are the rootfs's.
ROOTFS_EXT = ['toolchain/clang/bin/clang', 'toolchain/clang/bin/ld.lld', 'toolchain/clang/bin/llvm-strip',
              'toolchain/bin/glslc', 'tool/nxnative/dm/gfx/tools/dmsh_xlate_bin/dmsh_xlate',
              'tool/tools/nx_extract/nx_extract', 'tool/tools/dmsh_xlate/dmsh_xlate']


def payload_rootfs(payload: Path, out: Path, assets: Path):
    """The rootfs out of the payload: the release gives a tarball with the rootfs inside.

    The rootfs is a whole Debian userland (a gigabyte unpacked) and the porter runs a small part of it: the
    software renderer, the video codecs, the X11 stack and the locales are never loaded. It is trimmed to the
    closure of the programs that are started (rootfs_trim.py) before it goes into the app."""
    print(f'>> the rootfs out of {payload.name}')
    # the name matters: the build expands an asset called *.tar.gz, and the app wants the stream as it is
    target = out / 'rootfs.pkg'
    # what the cached rootfs was trimmed from: a new payload has to be trimmed again, or the
    # environment would keep the old rootfs while claiming to be the new one
    src_mark = out / 'rootfs.src'
    src_id = f'{payload.stat().st_size}|{file_sha256(payload)}' if payload.is_file() else ''
    if target.exists() and src_mark.is_file() and src_mark.read_text(encoding='utf-8').strip() == src_id:
        return target
    trimmed = out / 'rootfs-trim.tar'
    cmd = [sys.executable, str(Path(__file__).resolve().parent / 'rootfs_trim.py'),
           '--rootfs', str(payload), '--out', str(trimmed), '--ext-dir', str(assets),
           '--ext-search', 'toolchain/lib']
    for e in ROOTFS_EXT:
        cmd += ['--ext', e]
    subprocess.run(cmd, check=True)
    import gzip
    with trimmed.open('rb') as src, gzip.open(target, 'wb', compresslevel=6) as f:
        shutil.copyfileobj(src, f, 1 << 20)
    trimmed.unlink()
    src_mark.write_text(src_id + '\n', encoding='utf-8')
    return target


DOTNET_MAJOR = 10
DOTNET_INDEX = f'https://builds.dotnet.microsoft.com/dotnet/release-metadata/{DOTNET_MAJOR}.0/releases.json'


# The Vulkan driver the app ships, so that a player has one without a network: Mesa's Turnip for the Adreno 8xx,
# from the release v39 of StevenMXZ's Adreno-Tools-Drivers. An archive and not the library: the library is 8.4 MB and
# the APK does not compress a .so, while the archive is 2.5 MB (a zip of a zip does not shrink either, but it is a
# quarter of the size). The app unpacks it into its own folder when it starts.
DRIVER_NAME = 'Turnip_Gen8_V39.zip'
DRIVER_URL = f'https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/download/v39/{DRIVER_NAME}'
DRIVER_SHA256 = '572e415c11b636ea2a4c4968c60a9b24e459302549c8ea38e814dbd07e40654d'


def driver_archive(cache: Path, out: Path):
    """The Vulkan driver the app ships, fetched once and kept in the cache (the download needs the network).
    The checksum is pinned: the archive is a binary the app hands to the phone's graphics driver."""
    target = out / DRIVER_NAME
    local = cache / DRIVER_NAME
    if not (local.exists() and hashlib.sha256(local.read_bytes()).hexdigest() == DRIVER_SHA256):
        print(f'>> the Vulkan driver ({DRIVER_NAME})')
        req = urllib.request.Request(DRIVER_URL, headers={'User-Agent': 'nx2android-android-apk'})
        part = local.with_suffix('.part')
        with urllib.request.urlopen(req, timeout=120) as r, open(part, 'wb') as f:
            shutil.copyfileobj(r, f, 1 << 20)
        part.replace(local)
    got = hashlib.sha256(local.read_bytes()).hexdigest()
    if got != DRIVER_SHA256:
        local.unlink(missing_ok=True)
        raise SystemExit(f'android-apk: the driver archive is not the one we pinned ({got})')
    out.mkdir(parents=True, exist_ok=True)
    shutil.copy2(local, target)
    print(f'   {DRIVER_NAME} ({target.stat().st_size / 2**20:.1f} MB)')
    return target


# The assistant's engine (Pi): it travels inside the environment, so a player has the assistant without
# downloading anything. The packages live in the pi-respack repository's releases; the newest one goes in.
ENGINE_REPO = 'https://github.com/NixPort/pi-respack'
ENGINE_FEED = f'{ENGINE_REPO}/releases.atom'
ENGINE_PACKAGE = re.compile(r'(pi-agent-r[A-Za-z0-9._-]+\.zip)')


def fetch_body(url: str) -> str:
    """A page's body (the release feed and the asset list are small ones)"""
    req = urllib.request.Request(url, headers={'User-Agent': 'nx2android-android-apk'})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read().decode('utf-8', 'replace')


def engine_release():
    """The newest release's tag and the engine package it carries (None when the repository did not answer)"""
    feed = fetch_body(ENGINE_FEED)
    tag = None
    for body in re.findall(r'<entry>(.*?)</entry>', feed, re.S):
        m = re.search(r'/releases/tag/([^"<>/]+)', body)
        if m:
            tag = m.group(1)
            break
    if not tag: return None
    html = fetch_body(f'{ENGINE_REPO}/releases/expanded_assets/{tag}')
    names = ENGINE_PACKAGE.findall(html)
    return (tag, names[0]) if names else None


def engine_package(cache: Path) -> Path:
    """The engine package the app ships: the newest one the repository carries, fetched once and kept in the
    cache (the download needs the network)."""
    folder = cache / 'pi-respack'
    folder.mkdir(parents=True, exist_ok=True)
    try:
        latest = engine_release()
    except Exception as e:
        latest = None
        print(f'   the engine repository did not answer: {e}')
    if latest is None:
        # the repository did not answer: the cached package goes in (the build does not stop for it)
        cached = sorted(folder.glob('pi-agent-r*.zip'))
        if not cached:
            raise SystemExit('the engine package is missing (the repository did not answer and the cache is empty)')
        print(f'>> the assistant\'s engine (from the cache: {cached[-1].name})')
        return cached[-1]
    tag, name = latest
    target = folder / name
    if not target.exists():
        print(f'>> the assistant\'s engine ({name})')
        url = f'{ENGINE_REPO}/releases/download/{tag}/{name}'
        req = urllib.request.Request(url, headers={'User-Agent': 'nx2android-android-apk'})
        part = target.with_suffix('.part')
        with urllib.request.urlopen(req, timeout=300) as r, open(part, 'wb') as f:
            shutil.copyfileobj(r, f, 1 << 20)
        part.replace(target)
    return target


# The app's own version (the built module's build.gradle.kts) and the one an engine package asks for: the shape the
# app reads (0.4.0-alpha03). Numbers, not strings: "0.10" is newer than "0.9".
VERSION = re.compile(r'^v?(\d+)\.(\d+)\.(\d+)(?:-([a-z]+)(\d+))?$', re.IGNORECASE)
LEGACY_VERSION = re.compile(r'^v?(\d+)\.(\d+)-android(?:\.\d+)?$', re.IGNORECASE)
STAGES = {'alpha': 0, 'beta': 1, 'rc': 2, '': 3}


def parse_version(text: str):
    """A version as the app reads it: the base, the stage's place, the stage's number. None when it is unreadable."""
    t = text.strip()
    m = VERSION.match(t)
    if m:
        stage = (m.group(4) or '').lower()
        if stage not in STAGES: return None
        return (int(m.group(1)), int(m.group(2)), int(m.group(3)), STAGES[stage], int(m.group(5) or 0))
    m = LEGACY_VERSION.match(t)
    if m:
        return (int(m.group(1)), int(m.group(2)), 0, STAGES['alpha'], 1)
    return None


def app_version() -> str:
    """The version of the app this build makes.

    build_apk.sh names the module it builds in NX2A_APP_MODULE (app or kyvren);
    the version comes from that module's own build file. Without it, the first
    module that exists wins: on the kyvren branch the Switch One module is gone
    on purpose, and reading its build file used to stop the packager outright.
    """
    module = os.environ.get('NX2A_APP_MODULE', '').strip()
    candidates = [module] if module else []
    candidates += [m for m in ('app', 'kyvren') if m not in candidates]
    for name in candidates:
        gradle = REPO / 'android' / name / 'build.gradle.kts'
        if not gradle.is_file():
            continue
        m = re.search(r'versionName\s*=\s*"([^"]+)"', gradle.read_text(encoding='utf-8'))
        if m:
            return m.group(1)
    return ''


# The engine's sub-agent extension (@tintinweb/pi-subagents) and the wait path of its get_subagent_result
# tool: that wait has no end, and the tool's own answer tells the model to use it ("Use wait: true or check
# back later"). A session that asks for the result of a running agent is then held for as long as that agent
# runs: the player cannot talk to the assistant meanwhile, and every step the agent takes shows up as a tool
# call of that session. A session that started at 22:03 on 2026-11-25 sat in that wait for 38 minutes.
#
# The wait goes, and the tool answers at once: the agent keeps running, and its summary is posted into the
# conversation when it is done - the flow the engine was built for (the completion notification), with the
# wait as the alternative. The tool serves top-level agents only (the engine's own guard above the wait says
# so); a nested agent's own tools are a different implementation, in another file, and are left alone.
#
# The patch is an edit of the engine's own file, so it has to stop the build when the file does not look the
# way this expects: an engine that changed under it would ship the old behaviour silently.
SUBAGENT_PATCHES = (
    (
        '            wait: Type.Optional(Type.Boolean({\n'
        '                description: "If true, wait for the agent to complete before returning. Default: false.",\n'
        '            })),\n',
        '',
    ),
    (
        '            // Wait for completion if requested. Cancellation stops only this tool\n'
        '            // call; the background agent keeps running and remains unconsumed so its\n'
        '            // completion notification can still be delivered.\n'
        '            // Queued agents have no promise yet (it\'s created when the queue starts\n'
        '            // them), so poll until they leave the queue, then await like a running one.\n'
        '            if (params.wait && (record.status === "running" || record.status === "queued")) {\n'
        '                while (record.status === "queued") {\n'
        '                    await abortable(new Promise((resolve) => setTimeout(resolve, QUEUE_WAIT_POLL_MS)), signal);\n'
        '                }\n'
        '                if (record.promise)\n'
        '                    await abortable(record.promise, signal);\n'
        '            }\n',
        '            // nx2a: there is no wait here. This tool answers at once, so a session that asks\n'
        '            // for the result of a running agent gets its status instead of being held until the\n'
        '            // agent is done - the player could not talk to the assistant meanwhile, and every step\n'
        '            // the agent took showed up as a tool call of that session. The agent keeps running,\n'
        '            // and its summary is posted into the conversation when it is done.\n',
    ),
    (
        '                output += "Agent is still running. Use wait: true or check back later.";',
        '                output += "Agent is still running. Do not wait for it: answer with what you have and end your turn - its summary is posted into this conversation when it is done.";',
    ),
)


def patch_engine_subagents(runtime: Path) -> None:
    """The engine's sub-agent extension: get_subagent_result must not hold a session.

    See SUBAGENT_PATCHES for what the wait does and why it goes. Every patch has to match exactly
    once: a file that moved under this stops the build instead of shipping the old behaviour."""
    path = runtime / 'extensions' / 'pi-subagents' / 'dist' / 'index.js'
    if not path.is_file():
        raise SystemExit('android-apk: the engine carries no sub-agent extension (pi-subagents is missing)')
    text = path.read_text(encoding='utf-8')
    for old, new in SUBAGENT_PATCHES:
        found = text.count(old)
        if found != 1:
            raise SystemExit(
                'android-apk: the engine\'s sub-agent extension does not look the way the patch expects '
                f'({found} matches for "{old.strip()[:70]}") - the engine changed: the patch has to be read again')
        text = text.replace(old, new)
    path.write_text(text, encoding='utf-8')


def stage_engine(package: Path, out: Path) -> dict:
    """The engine out of its package: checked against the package's own manifest, then unpacked where the
    environment's archive takes it (agent/runtime).

    The checks are the build's own: the manifest says which binary the package carries and which app it
    needs. A package that does not hold up to its manifest, or that needs a newer app than this build is,
    stops the build here - not on the player's phone."""
    import zipfile
    with zipfile.ZipFile(package) as z:
        try:
            manifest = json.loads(z.read('manifest.json'))
        except KeyError:
            raise SystemExit(f'android-apk: the engine package {package.name} carries no manifest')
        name = str(manifest.get('name', '')).strip()
        version = str(manifest.get('version', '')).strip()
        sha = str(manifest.get('sha256', '')).strip().lower()
        need = str(manifest.get('minAppVersion', '')).strip()
        if not (name and version and sha):
            raise SystemExit(f'android-apk: the engine package {package.name} says too little about itself')
        digest = hashlib.sha256()
        with z.open('pi') as f:
            for chunk in iter(lambda: f.read(1 << 20), b''):
                digest.update(chunk)
        if digest.hexdigest() != sha:
            raise SystemExit(f'android-apk: the engine package {package.name} is not the one its manifest describes')
        mine = app_version()
        need_v, mine_v = parse_version(need), parse_version(mine)
        if need_v and mine_v and need_v > mine_v:
            raise SystemExit(
                f'android-apk: the engine {version} needs the app {need} or newer (this build is {mine})')
        target = out / 'agent' / 'runtime'
        if target.exists(): shutil.rmtree(target)
        target.mkdir(parents=True)
        for member in z.infolist():
            if member.is_dir(): continue
            parts = Path(member.filename).parts
            if not member.filename or member.filename.startswith('/') or '..' in parts: continue
            path = target / member.filename
            path.parent.mkdir(parents=True, exist_ok=True)
            with z.open(member) as src, path.open('wb') as dst:
                shutil.copyfileobj(src, dst, 1 << 20)
    binary = target / 'pi'
    if not binary.is_file():
        raise SystemExit('android-apk: the engine package carries no pi binary')
    # the archive carries the permissions, the package does not: the engine is a program
    binary.chmod(0o755)
    if not os.access(binary, os.X_OK):
        raise SystemExit('android-apk: the engine binary is not executable')
    patch_engine_subagents(target)
    print(f'   the engine {version} ({package.stat().st_size / 2**20:.1f} MB packed, '
          f'{sum(m.file_size for m in zipfile.ZipFile(package).infolist()) / 2**20:.0f} MB unpacked)')
    return manifest


def dotnet_runtime(cache):
    """The .NET runtime for an ARM64 Linux host: the newest one of the major the port builds with, checked against the
    SHA-512 in Microsoft's release list. The runtime, not the SDK: the phone only runs the two C# tools (nx_extract and
    the shader translator), which are built on the computer and shipped with the app — the phone cannot build them (its
    SDK crashes without ICU and a restore needs the network), so the SDK's compilers and MSBuild would be dead weight
    there (221 MB against the runtime's 50)"""
    req = urllib.request.Request(DOTNET_INDEX, headers={'User-Agent': 'nx2android-android-apk'})
    with urllib.request.urlopen(req, timeout=120) as r: rel = json.loads(r.read())
    item = None
    for release in rel['releases']:   # newest first
        runtime = release.get('runtime')   # the runtime's own files (the SDK's list holds the SDK's tarball)
        for f in (runtime or {}).get('files', []):
            if f.get('rid') == 'linux-arm64' and f['name'] == 'dotnet-runtime-linux-arm64.tar.gz':
                item = {'url': f['url'], 'hash': f['hash'], 'version': runtime['version']}
                break
        if item: break
    if not item: raise SystemExit(f'no .NET runtime {DOTNET_MAJOR} for linux-arm64 in {DOTNET_INDEX}')
    target = cache / Path(item['url']).name
    if target.exists() and hashlib.sha512(target.read_bytes()).hexdigest().lower() != item['hash'].lower():
        print(f'>> the cached .NET runtime is not the one Microsoft\'s list gives ({item["version"]}): fetching it again')
        target.unlink()
    if not target.exists():
        print(f'>> the .NET runtime ({item["version"]})')
        req = urllib.request.Request(item['url'], headers={'User-Agent': 'nx2android-android-apk'})
        with urllib.request.urlopen(req, timeout=120) as r, open(target.with_suffix('.part'), 'wb') as f:
            shutil.copyfileobj(r, f, 1 << 20)
        part = target.with_suffix('.part')
        got = hashlib.sha512(part.read_bytes()).hexdigest()
        if got.lower() != item['hash'].lower():
            part.unlink(missing_ok=True)
            raise SystemExit("the .NET runtime's SHA-512 is not the one Microsoft's list gives")
        part.replace(target)
    item['file'] = target
    return item


def add_tree(out: tarfile.TarFile, source: Path, prefix: str) -> int:
    """Adds a folder to the archive, under [prefix]. The bytes it holds are returned."""
    if not source.exists(): return 0
    size = 0
    for path in sorted(source.rglob('*')):
        rel = path.relative_to(source).as_posix()
        member = out.gettarinfo(str(path), arcname=f'{prefix}/{rel}')
        # the same trees have to give the same bytes: the file's own mtime
        # and owner change with the checkout and the machine, and the stamp
        # is the archive's hash — a stamp that moves with the checkout makes
        # the phone download the same environment again. The permissions stay:
        # the guest's programs have to be executable.
        member.mtime = 0
        member.uid = 0
        member.gid = 0
        member.uname = ''
        member.gname = ''
        for key in ('mtime', 'atime', 'ctime'):
            member.pax_headers.pop(key, None)
        if member.isreg():
            with path.open('rb') as f:
                out.addfile(member, f)
            size += member.size
        else:
            out.addfile(member)
    return size


def add_tarball(out: tarfile.TarFile, source: Path, prefix: str) -> int:
    """Adds the members of a tarball to the archive, under [prefix].

    The members are copied one by one: the tarball's own folder is not written to the disk again (the rootfs is
    close to a gigabyte). A hard link's target is renamed with it, or the app would not find the file it points
    at."""
    if not source.exists(): return 0
    size = 0
    with tarfile.open(source, 'r:gz') as src:
        for member in src:
            name = member.name
            if name in ('.', './'): continue
            if name.startswith('./'): name = name[2:]
            member.name = f'{prefix}/{name}'
            if member.islnk():
                link = member.linkname
                if link.startswith('./'): link = link[2:]
                member.linkname = f'{prefix}/{link}'
            # as above: the members carry the payload's own mtimes and owners,
            # and the part's bytes have to depend on the trees, not on them
            member.mtime = 0
            member.uid = 0
            member.gid = 0
            member.uname = ''
            member.gname = ''
            for key in ('mtime', 'atime', 'ctime'):
                member.pax_headers.pop(key, None)
            if member.isreg():
                data = src.extractfile(member)
                if data is None: continue
                out.addfile(member, data)
                size += member.size
            else:
                out.addfile(member)
    return size


def payload_archive(assets: Path, apk: Path) -> int:
    """Packs the environment into one archive and stamps it. The bytes it holds unpacked are returned.

    The archive's first path segment says where a file goes (rootfs/, tool/ or agent/), so the app puts the
    trees where they belong in one pass. The permissions travel with the files: the APK's assets carry none, a tar does."""
    apk.mkdir(parents=True, exist_ok=True)
    # The name is not .gz on purpose: the build's asset pipeline takes a .gz asset for a compressed one, takes it
    # apart and stores it again. The .pkg name leaves the archive alone (the app reads the gzip stream itself).
    archive = apk / 'payload.pkg'
    size = 0
    # as the parts: the gzip header carries no timestamp, or the same trees
    # would stamp a different archive on every build
    with archive.open('wb') as raw, \
            gzip.GzipFile(filename='', mode='wb', fileobj=raw, compresslevel=6, mtime=0) as gz, \
            tarfile.open(fileobj=gz, mode='w') as out:
        size += add_tarball(out, assets / 'rootfs.pkg', 'rootfs')
        size += add_tree(out, assets / 'tool', 'tool')
        # the toolchain: the compiler and the .NET runtime, the one folder the porter's own tools live in
        size += add_tree(out, assets / 'toolchain', 'tool/toolchain')
        size += add_tarball(out, assets / 'dotnet.pkg', 'tool/toolchain/dotnet')
        # the assistant's engine: it lives in the assistant's own folder (agent/runtime), and the environment's
        # rebuild puts it there - the player never installs it
        size += add_tree(out, assets / 'agent', 'agent')
    digest = hashlib.sha256()
    with archive.open('rb') as f:
        for chunk in iter(lambda: f.read(1 << 20), b''):
            digest.update(chunk)
    (apk / 'payload-stamp').write_text(digest.hexdigest() + '\n')
    print(f'>> the environment in one archive: {archive.stat().st_size / 2**20:.0f} MB '
          f'({size / 2**20:.0f} MB unpacked), stamp {digest.hexdigest()[:16]}')
    return size


def payload_manifest(apk: Path, size: int, modules) -> None:
    """What is in the app's assets: the archive, its size (the app checks the space before it unpacks it) and
    the driver's folder."""
    manifest = {'schema': 'nx2a.phone-assets.v2',
                'payload': 'payload.pkg',
                'payload_bytes': size,
                'modules': modules,
                'drivers': 'drivers'}
    (apk / 'manifest.json').write_text(json.dumps(manifest, indent=2) + '\n')


# ---- the environment in parts (the APK stays small) ------------------------------------------------------

# The manifest's schema: the app reads it, and a manifest of another schema is not this manifest.
ENV_SCHEMA = 'nx2a.phone-env.v1'
# The parts, one per tree the environment is made of, in the order they are downloaded and unpacked.
ENV_PARTS = ('rootfs', 'tool', 'agent')
# The marker that says the parts on disk were reused (written by the reuse path, removed by a pack).
ENV_REUSED_MARKER = '.env-reused'


def env_part_name(root: str) -> str:
    """The release asset a part travels as (a stable name: the SHA-256 in the manifest is the guard)"""
    return f'environment-{root}.pkg'


def file_sha256(path: Path) -> str:
    """A file's SHA-256, read by chunks (a part weighs what it weighs)"""
    digest = hashlib.sha256()
    with path.open('rb') as f:
        for chunk in iter(lambda: f.read(1 << 20), b''):
            digest.update(chunk)
    return digest.hexdigest()


def combined_stamp(parts) -> str:
    """The environment's version: the SHA-256 of the parts' own hashes and sizes, in canonical form
    (`root=sha256=size`, one per part, sorted by root, joined by `;`) — the same canonical-hash idea the
    profile updates use for their index. Any change to any part changes it; the same parts give the same
    stamp. The app compares it with the stamp the phone's environment was built with; it never recomputes
    it, so this form only has to agree with itself, build after build."""
    body = ';'.join(f'{p["root"]}={p["sha256"]}={p["sizeBytes"]}' for p in sorted(parts, key=lambda p: p['root']))
    return hashlib.sha256(body.encode('utf-8')).hexdigest()


def _tree_listing(root: Path, skip):
    """A tree's listing for the fingerprint: each file's path, size and mtime, in order.
    The content is not read: a file that changed size or mtime is a changed tree, and a file
    that changed neither is the same file for this purpose (the same rule make uses)."""
    out = []
    if not root.is_dir():
        return out
    for p in sorted(root.rglob('*')):
        rel = p.relative_to(root)
        if _skipped(rel, skip, p.is_dir()):
            continue
        if in_profile_dir(rel):
            continue
        if p.is_file():
            st = p.stat()
            out.append(f'{rel.as_posix()}|{st.st_size}|{st.st_mtime_ns}')
    return out


def env_fingerprint(payload: Path, cache: Path, host_objs: Path = None) -> str:
    """Whether the environment's inputs changed: the payload, the scripts, the tool's tree, the C# tools'
    and the loader's sources (all inside the tree), the toolchain, the Python modules, the engine package,
    the .NET runtime and the driver archive -- and the host's precompiled objects, when the build stages
    them (a build that stages them packs a different environment from one that does not).
    A fingerprint that matches the one the last pack recorded means the parts on disk are still the
    environment this build would pack — so they are reused, not packed again. It is a build-time check,
    not a security one: the parts themselves are checked by SHA-256 on the phone."""
    h = hashlib.sha256()
    # the rootfs' own tarball (a gigabyte: hashed, not read into memory)
    h.update(b'payload|' + (file_sha256(payload).encode('ascii') if payload.is_file() else b'missing') + b'\n')
    # the scripts that shape the environment
    here = Path(__file__).resolve().parent
    for name in ('build_assets.py', 'rootfs_trim.py', 'patch_interp.py', 'fix_globalization.py', 'build_nx_extract.py', 'build_adrenotools.py'):
        p = here / name
        h.update(f'script|{name}|'.encode() + (file_sha256(p).encode('ascii') if p.is_file() else b'missing') + b'\n')
    # the tool's tree, as the app stages it (the profiles are not in it: they travel on their own)
    for name in ('porter', 'nxnative', 'phone_tools'):
        for line in _tree_listing(REPO / name, TOOL_SKIP):
            h.update(f'tree|{name}|{line}\n'.encode())
    # the build tools, as build_toolchain.py left them (built before this script runs)
    for line in _tree_listing(cache / 'toolchain', set()):
        h.update(f'toolchain|{line}\n'.encode())
    # the Python modules and the engine package: their names say which ones they are
    for folder, prefix in ((cache / 'pylibs', 'pylibs'), (cache / 'pi-respack', 'engine')):
        names = sorted(p.name for p in folder.iterdir()) if folder.is_dir() else []
        for n in names:
            h.update(f'{prefix}|{n}\n'.encode())
    dotnet = sorted(cache.glob('dotnet-runtime-*-linux-arm64.tar.gz'))   # the file's name carries its version
    if not dotnet: h.update(b'dotnet|missing\n')
    for p in dotnet:
        h.update(f'dotnet|{p.name}|'.encode() + file_sha256(p).encode('ascii') + b'\n')
    # the embedding model and the license texts ride in the environment too (stage_tree): a change
    # to either repacks, it does not reuse parts that hold the old one
    for rel in ('.memembed/memory-embed', 'LICENSE', 'NOTICE.md', 'THIRD_PARTY_NOTICES.md', 'android/NOTICE.md'):
        p = REPO / rel
        h.update(f'extra|{rel}|'.encode() + (file_sha256(p).encode('ascii') if p.is_file() else b'missing') + b'\n')
    driver = cache / DRIVER_NAME
    h.update(b'driver|' + (file_sha256(driver).encode('ascii') if driver.is_file() else b'missing') + b'\n')
    # the host's precompiled objects (jugar-sin-portear, Fase 1): their files'
    # paths, sizes and mtimes, when the build stages them
    if host_objs is not None:
        for line in _tree_listing(Path(host_objs), set()):
            h.update(f'host-objs|{line}\n'.encode())
    return h.hexdigest()


def env_reusable(env_out: Path, fingerprint: str):
    """The manifest the last pack recorded, when its fingerprint matches and every part is still
    there with the hash the manifest promises (checked, not trusted). None otherwise."""
    manifest_path = env_out / 'environment.json'
    if not manifest_path.is_file():
        return None
    try:
        manifest = json.loads(manifest_path.read_text(encoding='utf-8'))
    except (OSError, ValueError):
        return None
    if manifest.get('schema') != ENV_SCHEMA or manifest.get('fingerprint') != fingerprint:
        return None
    parts = manifest.get('parts') or []
    if {p.get('root') for p in parts} != set(ENV_PARTS):
        return None
    for p in parts:
        f = env_out / p.get('name', '')
        if not f.is_file() or f.stat().st_size != p.get('sizeBytes') or file_sha256(f) != p.get('sha256'):
            return None
    return manifest


def _pack_one(tar: tarfile.TarFile, root: str, out: Path) -> int:
    """One part's trees into the archive (the same layout the single archive has, so the app
    unpacks a part with the same roots map). The bytes it holds unpacked are returned."""
    if root == 'rootfs':
        return add_tarball(tar, out / 'rootfs.pkg', 'rootfs')
    if root == 'tool':
        size = add_tree(tar, out / 'tool', 'tool')
        # the toolchain: the compiler and the .NET runtime, the one folder the porter's own tools live in
        size += add_tree(tar, out / 'toolchain', 'tool/toolchain')
        size += add_tarball(tar, out / 'dotnet.pkg', 'tool/toolchain/dotnet')
        return size
    if root == 'agent':
        return add_tree(tar, out / 'agent', 'agent')
    raise SystemExit(f'android-apk: no such environment part: {root}')


def environment_parts(out: Path, env_out: Path, apk: Path, fingerprint: str) -> dict:
    """Packs the environment in three parts and writes the manifest that says what they are.
    The manifest goes to the parts' own folder (what a release carries beside the parts) and to
    the app's assets (what the APK carries, so the app knows what to download). The stamp is
    made from the parts, so a part that changed changes the stamp and the phone rebuilds.
    The gzip header carries no timestamp (mtime=0), and the members carry neither a time nor an owner
    (add_tree and add_tarball normalise them): the same trees give the same bytes, so the
    same environment gives the same stamp on the next build too."""
    env_out.mkdir(parents=True, exist_ok=True)
    apk.mkdir(parents=True, exist_ok=True)
    parts = []
    for root in ENV_PARTS:
        archive = env_out / env_part_name(root)
        part_file = archive.with_name(archive.name + '.part')   # whole or not at all: a killed pack leaves the old part, never half of the new one
        with part_file.open('wb') as raw, \
                gzip.GzipFile(filename='', mode='wb', fileobj=raw, compresslevel=6, mtime=0) as gz, \
                tarfile.open(fileobj=gz, mode='w') as tar:
            unpacked = _pack_one(tar, root, out)
        part_file.replace(archive)
        part = {'root': root, 'name': archive.name, 'sha256': file_sha256(archive),
                'sizeBytes': archive.stat().st_size, 'unpackedBytes': unpacked}
        parts.append(part)
        print(f'   {archive.name} ({part["sizeBytes"] / 2**20:.0f} MB packed, '
              f'{unpacked / 2**20:.0f} MB unpacked), sha256 {part["sha256"][:16]}')
    manifest = {'schema': ENV_SCHEMA,
                'stamp': combined_stamp(parts),
                'appVersion': app_version(),
                'totalPackedBytes': sum(p['sizeBytes'] for p in parts),
                'totalUnpackedBytes': sum(p['unpackedBytes'] for p in parts),
                'parts': parts,
                'fingerprint': fingerprint}
    text = json.dumps(manifest, indent=2) + '\n'
    for folder in (env_out, apk):   # the manifest last and whole: it only ever names parts that are already in place
        tmp = folder / 'environment.json.part'
        tmp.write_text(text, encoding='utf-8')
        tmp.replace(folder / 'environment.json')
    (env_out / ENV_REUSED_MARKER).unlink(missing_ok=True)
    print(f'>> the environment in three parts: {manifest["totalPackedBytes"] / 2**20:.0f} MB '
          f'({manifest["totalUnpackedBytes"] / 2**20:.0f} MB unpacked), stamp {manifest["stamp"][:16]}')
    return manifest


def stage_font(apk: Path) -> None:
    """The overlay's pixel font (front_android.c asset('font/ui.bin'), upstream pipeline.ui_font_assets): without it
    the pause menu draws Latin-1 only and the Chinese/Japanese/Korean labels come out as boxes"""
    font_d = REPO / 'nxnative/dm/third_party/fusion-pixel-font'
    ui_font = font_d / 'fusion-pixel-12px-proportional-zh_tw.nxpf'
    if not ui_font.is_file(): raise SystemExit(f'{ui_font} is missing (the overlay menu would draw Chinese as boxes)')
    (apk / 'font').mkdir(parents=True)
    shutil.copyfile(ui_font, apk / 'font/ui.bin')
    for lic in sorted(p for p in font_d.rglob('*.txt')):
        dst = apk / 'font' / lic.relative_to(font_d).as_posix()
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(lic, dst)


def stage_host_objs(host_objs_dir: Path, tool: Path) -> None:
    """The host's precompiled objects into the tool tree (jugar-sin-portear,
    Fase 1): <dir>/<fingerprint>/obj/*.o, host-objs.json and the adrenotools
    libraries, as build.py --prebuilt-objs wrote them, under
    tool/host-objs/<fingerprint>/. The directory is validated against its own
    manifest first: a half-written build stops the pack here, not on the phone."""
    spec = importlib.util.spec_from_file_location('host_objs', str(REPO / 'nxnative/dm/android/host_objs.py'))
    host_objs = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(host_objs)
    root = Path(host_objs_dir)
    dirs = [d for d in root.iterdir() if d.is_dir()] if root.is_dir() else []
    if len(dirs) != 1:
        raise SystemExit(f'android-apk: --host-objs {root} must hold exactly one <fingerprint> directory (build.py --prebuilt-objs), got {len(dirs)}')
    src = dirs[0]
    try:
        manifest = host_objs.read_manifest(src / host_objs.MANIFEST_NAME)
    except ValueError as e:
        raise SystemExit(f'android-apk: {e}') from e
    if src.name != manifest['fingerprint']:
        raise SystemExit(f'android-apk: the host objects directory {src.name} is not the fingerprint its manifest says ({manifest["fingerprint"][:16]})')
    problems = host_objs.check_manifest_files(manifest, src)
    if problems:
        raise SystemExit('android-apk: the host objects do not match their manifest:\n' + '\n'.join(problems))
    dst = tool / 'host-objs' / manifest['fingerprint']
    if dst.exists():
        shutil.rmtree(dst)
    shutil.copytree(src, dst)
    size = sum(p.stat().st_size for p in dst.rglob('*') if p.is_file())
    print(f'>> the host\'s precompiled objects ({len(manifest["objects"])} objects, {size / 2**20:.1f} MB) at tool/host-objs/{manifest["fingerprint"][:16]}')


def refresh_slim_assets(apk: Path, env_out: Path, cache: Path) -> None:
    """The small build's assets, without staging the environment again: the manifest (copied from
    the parts' own folder), the profiles' manifest, the font and the drivers. The parts are
    reused, so nothing here needs the staged tree. The assets folder is cleared first: a
    payload.pkg a bundled build left there would otherwise ride along, silently, in the
    small APK."""
    shutil.rmtree(apk, ignore_errors=True)
    apk.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(env_out / 'environment.json', apk / 'environment.json')
    profiles_manifest, _ = cut_profiles(REPO / 'nxnative/dm/games', profiles_out(cache))
    (apk / 'profiles.json').write_text(json.dumps(profiles_manifest, indent=2) + '\n')
    stage_font(apk)
    driver_archive(cache, apk / 'drivers')


def payload_file(a, cache: Path) -> Path:
    """The nixport payload tarball this build trims (the fingerprint reads it)"""
    return Path(a.payload) if a.payload else cache / 'payload-arm64.tar.gz'


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--out', required=True, help="the working tree: the tool's tree is staged there")
    ap.add_argument('--apk-out', required=True, help="what the Gradle build takes as the app's assets")
    ap.add_argument('--finalize', action='store_true', help='pack the environment again after the runtime tools have been staged')
    ap.add_argument('--env-out', default='', help='pack the environment as three separate parts into this folder (the APK stays small) instead of one archive into the APK')
    ap.add_argument('--force-env', action='store_true', help='pack the environment parts again whatever the fingerprint says')
    ap.add_argument('--host-objs', default='', help="the host's precompiled objects (build.py --prebuilt-objs): staged under tool/host-objs/<fingerprint>/; pass it on the --finalize run too, so the fingerprint matches")
    ap.add_argument('--payload', default='')
    ap.add_argument('--toolchain', default='')
    ap.add_argument('--cache', default='')
    ap.add_argument('--no-wheels', action='store_true')
    a = ap.parse_args()
    out = Path(a.out); apk = Path(a.apk_out)
    cache = Path(a.cache or (Path(__file__).resolve().parent / '.cache'))
    if a.finalize:
        if a.env_out:
            # the C# tools and the driver's hooks joined the tool's tree: the parts are packed
            # (with them in it), and the manifest says what they are
            if not (out / 'tool').is_dir():
                raise SystemExit('android-apk: nothing is staged (run build_assets.py --env-out without --finalize first)')
            environment_parts(out, Path(a.env_out), apk,
                              env_fingerprint(payload_file(a, cache), cache, Path(a.host_objs) if a.host_objs else None))
            return 0
        # the C# tools and the driver's hooks joined the tool's tree: the archive is packed again
        size = payload_archive(out, apk)
        payload_manifest(apk, size, MODULES if not a.no_wheels else [])
        return 0
    if a.env_out and not a.force_env:
        # the environment is unchanged since the last pack: the parts are reused, the APK
        # stays small, and nothing is staged (the C# tools and the hooks are already in them)
        fingerprint = env_fingerprint(payload_file(a, cache), cache, Path(a.host_objs) if a.host_objs else None)
        if env_reusable(Path(a.env_out), fingerprint) is not None:
            refresh_slim_assets(apk, Path(a.env_out), cache)
            (Path(a.env_out) / ENV_REUSED_MARKER).write_text(fingerprint + '\n', encoding='utf-8')
            print(f'>> the environment is unchanged ({fingerprint[:16]}): the parts are reused, the APK stays small')
            return 0
    if a.env_out:
        (Path(a.env_out) / ENV_REUSED_MARKER).unlink(missing_ok=True)
    shutil.rmtree(out, ignore_errors=True)
    out.mkdir(parents=True)
    shutil.rmtree(apk, ignore_errors=True)
    apk.mkdir(parents=True)

    stage_font(apk)

    payload = payload_file(a, cache)
    if not payload.exists(): raise SystemExit(f'{payload} is missing (fetch it from the nixport payload release)')

    tool = out / 'tool'
    (tool / 'tools').mkdir(parents=True, exist_ok=True)
    for name in KEEP:
        src = REPO / name
        if not src.exists(): continue
        copy_tree(src, tool / name, skip=TOOL_SKIP)
    # the phone's own tools (phone_tools/): they travel with the app, in the tool tree's tools folder, so the
    # assistant finds them at $NX2A_REPO/tools/<name>.py without looking for them
    if (REPO / 'phone_tools').is_dir():
        copy_tree(REPO / 'phone_tools', tool / 'tools', skip=TOOL_SKIP)
    # The static embedding model of the local search (phone_tools/memory_search.py): 5.6 MB, built on the
    # computer from the public corpus and published as a release of the public distribution
    # repository (zFitness/public-dist). Fetch it with devtools/fetch_memory_model.py before building.
    # It is optional - the search runs without it, on the lexical side alone - so a build that does
    # not have it is not a broken build.
    model = REPO / '.memembed/memory-embed'
    if (model / 'meta.json').is_file():
        copy_tree(model, tool / 'tools/memory-embed', skip=TOOL_SKIP)
        version = ''
        try:
            version = json.loads((model / 'meta.json').read_text(encoding='utf-8')).get('version', '')
        except (OSError, ValueError):
            pass
        print(f'>> the embedding model of the local search{f" ({version})" if version else ""}')
    else:
        print('>> no embedding model (.memembed/memory-embed): the search runs lexical only')
        print('   fetch it: python3 devtools/fetch_memory_model.py')
    # the tool's own patch script (the interpreter paths of the programs the porter starts) and the SDK's
    # globalization fix (the phone's .NET has no ICU): both are run by the app, so they travel with it
    shutil.copy2(REPO / 'packaging/android-apk/patch_interp.py', tool / 'tools/patch_interp.py')
    shutil.copy2(REPO / 'packaging/android-apk/fix_globalization.py', tool / 'tools/fix_globalization.py')
    # The license texts the app redistributes: its own (the tree's LICENSE carries the GPL-3.0-or-later text, and
    # NOTICE.md says what it covers and who holds the copyright), the index of the third-party components, and the
    # notice of the app's own license. The third-party licenses of the vendored code travel with it, in their own
    # directories.
    for src, dst in (('LICENSE', 'LICENSE'), ('NOTICE.md', 'NOTICE.md'), ('THIRD_PARTY_NOTICES.md', 'THIRD_PARTY_NOTICES.md'), ('android/NOTICE.md', 'android/NOTICE.md'),
                     ('nxnative/dm/android/gfx_vk_lsfg-LICENSE.txt', 'nxnative/dm/android/gfx_vk_lsfg-LICENSE.txt')):
        d = tool / dst; d.parent.mkdir(parents=True, exist_ok=True); shutil.copy2(REPO / src, d)
    # the host's precompiled objects (jugar-sin-portear, Fase 1): staged under
    # tool/host-objs/<fingerprint>/, so they travel in the tool part
    if a.host_objs:
        stage_host_objs(Path(a.host_objs), tool)
    # the C# tools are built on the phone: the NuGet packages they restore have to be there (no network)
    nuget_packages(tool / 'nxnative' / 'dm' / 'tools' / 'nx_extract', cache / 'nuget')
    # nx_extract itself: built here for linux-arm64, because the phone's .NET SDK cannot build it (its
    # globalization mode stops the SDK, and a restore needs the network)
    nx = tool / 'tools' / 'nx_extract'
    if not (nx / 'nx_extract').exists():
        print('>> nx_extract (linux-arm64): the .NET SDK is missing, the phone cannot build the tool')
    else:
        print(f'>> nx_extract (linux-arm64) at {nx}')
    if not a.no_wheels:
        wheels(tool / 'pylibs', cache / 'pylibs')

    toolchain = Path(a.toolchain) if a.toolchain else cache / 'toolchain'
    if not toolchain.exists(): raise SystemExit(f'{toolchain} is missing (run build_toolchain.py first)')
    print('>> the build tools')
    copy_tree(toolchain, out / 'toolchain')

    # the rootfs is trimmed against the tool tree and the build tools: they have to be there first
    payload_rootfs(payload, out, out)

    # The .NET runtime: the extractor and the shader translator are C# and run on it. They are built on the computer
    # and shipped with the app (the phone cannot build them), so the phone only needs a runtime. It travels in the
    # archive, next to the tools that run on it.
    dotnet = dotnet_runtime(cache)
    shutil.copy2(dotnet['file'], out / 'dotnet.pkg')

    # The Vulkan driver the app ships: a player has one without a network. The app unpacks it into its own folder
    # when it starts (the archive travels; the library does not). It is not part of the environment: the app puts
    # it in its own place and the player picks it there.
    driver_archive(cache, apk / 'drivers')

    # The assistant's engine: it travels in the environment, so the player has the assistant without downloading
    # anything. The newest package the engine repository carries goes in; a package that does not hold up to its
    # own manifest stops the build here.
    stage_engine(engine_package(cache), out)

    # The game profiles: the app does not carry them (half a gigabyte of shader tables), the player imports a
    # package into their own folder. The package is cut here, beside the app that does not carry it, and the
    # app carries only its manifest: the package's name, its digest and its revision. The player compares that
    # with the receipt of what they imported, so the app can say whether there is a newer package - no version
    # rule, no nagging.
    print('>> the game profiles package')
    profiles_manifest, profiles_zip = cut_profiles(REPO / 'nxnative/dm/games', profiles_out(cache))
    (apk / 'profiles.json').write_text(json.dumps(profiles_manifest, indent=2) + '\n')

    if a.env_out:
        # the parts are packed at --finalize (the C# tools and the driver's hooks join the
        # tree first); the APK's assets already hold the profiles' manifest, the font and
        # the drivers, and the manifest joins them at --finalize
        print(f'>> the environment is staged: run again with --finalize to pack the parts into {a.env_out}')
        print(f'>> the app\'s assets at {apk}')
        return 0
    size = payload_archive(out, apk)
    payload_manifest(apk, size, MODULES if not a.no_wheels else [])
    print(f'>> the app\'s assets at {apk}')
    return 0


if __name__ == '__main__':
    sys.exit(main())
