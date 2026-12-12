# The host's precompiled objects (jugar-sin-portear, Fase 1): the partition of
# the Android host build into per-game sources and generic ones, the fingerprint
# of the generic objects' inputs, and the manifest that travels with them.
#   build.py --prebuilt-objs (the producer); tests/test_host_objs_partition.py
#   (the partition test); packaging/android-apk/build_assets.py --host-objs
#   (the packer, which only copies what this manifest lists).
# The partition comes from Fase 0 (jugar-sin-portear/fase0/NOTAS.md §1.4-1.5),
# corrected in Fase 1 (tests/test_host_objs_partition.py): of the 87 sources
# of the --play build, 17 USE a profile macro (DM_GAME_* / DM_AOV_*) in their
# translation unit; the other 70 include the profile headers but use nothing
# from them, so their objects are identical for every game (release build: no
# -g, whose DWARF records the generated header's path). Fase 0 said 18: it
# missed android/gfx_vk_exec.c, whose .inc files use DM_GAME_TEX_DYN_SLOTS,
# DM_GAME_TBUF_2D_ROW, DM_GAME_ORDER_KEEP and DM_GAME_RENDER_COND -- and those
# four are on in real profiles, so the object differs per game. The universal
# layer's Fase 1 made the constants run-time reads (dm/host/dm_game_cfg.h) and
# added host/dm_game_cfg.c, which captures the compiled defaults: it is a
# per-game source. Three former per-game sources (hle_fpslock.c, hle_sdk16.c,
# hle_uemalloc.c) now read only dm_cfg, so the partition test moved them to
# the generic set. The other 16 stay per-game for now -- their objects may
# already be profile-independent, but moving them is its own change, proven
# by the partition test, not assumed here.
# The ~145 third-party sources (VPX, ZSTD, ETCPAK, ASTCENC) take their own
# flags without the profile headers at all, so they are generic too.
import hashlib
import json
from pathlib import Path

# The stub profile --prebuilt-objs generates the headers from is passed as
# --game (the CI game's; its values never reach a generic object:
# tests/test_host_objs_partition.py compiles the generic sources with two
# real profiles and compares the objects). There is no default game in this
# module: the repository has no default game (nxnative/AGENTS.md), and a
# title-ID literal here would break tests/arch_rules.py's "dm/android has
# no game-specific code" rule.
# The NDK the objects are built with (build_toolchain.py NDK_URL: the r27c zip;
# its source.properties says 27.2.12479018, not 27.1.12297006, which is the
# community ARM64 LLVM tar's version).
NDK_REVISION = '27.2.12479018'
MANIFEST_FORMAT = 1
MANIFEST_NAME = 'host-objs.json'

# The per-game sources, relative to nxnative/dm (posix paths): the 19 of
# Fase 0 §1.4 as corrected in Fase 1 (gfx_vk_exec.c added), plus
# host/dm_game_cfg.c (the compiled defaults), minus the three that now read
# only dm_cfg. Everything else in the --play build is generic.
PER_GAME_SOURCES = frozenset({
    'android/front_android.c',
    'android/gfx_vk_core.c',
    'android/gfx_vk_exec.c',
    'android/gfx_vk_present.c',
    'android/gfx_vk_tex.c',
    'android/jni_android.c',
    'android/overlay_theme.c',
    'gfx/nvn/hle_nvn.c',
    'host/dm_game_cfg.c',
    'host/dm_pacing.c',
    'host/hle_fs.c',
    'host/hle_oe.c',
    'host/hle_os.c',
    'host/hle_socket.c',
    'host/hle_svc.c',
    'host/hle_thread.c',
    'host/main.c',
})


def ndk_revision(ndk_dir):
    """The NDK's Pkg.Revision from source.properties (r27c: 27.2.12479018)."""
    props = Path(ndk_dir) / 'source.properties'
    if not props.is_file():
        raise ValueError(f'{ndk_dir}: no source.properties (not an NDK)')
    for line in props.read_text(encoding='utf-8').splitlines():
        if line.startswith('Pkg.Revision'):
            return line.split('=', 1)[1].strip()
    raise ValueError(f'{props}: no Pkg.Revision')


def fingerprint(sources, flag_groups, ndk_rev, api):
    """The inputs' fingerprint: the generic sources (relative path -> SHA-256
    of content), the flag groups (already canonicalised: no machine paths),
    the NDK revision and the API level. The objects' own hashes are NOT in
    it: the fingerprint says whether these objects match the current inputs,
    and the manifest lists the objects' hashes separately, for integrity.
    Two inputs are deliberately NOT in it (jugar-sin-portear, Fase 2): the
    stub game and its headers -- the stub never reaches a generic object
    (the partition test proves the objects are identical across stubs), and
    the phone cannot regenerate the stub headers (its profile is not in the
    tool tree); and CC_EXTRA -- the machine's sysroot wiring, empty on the
    producer and non-empty on the phone, while the NDK revision already pins
    its content. A fingerprint that carried either would fail on the phone
    every time, and the link would fall back to the full compile for good."""
    body = {
        'sources': dict(sorted(sources.items())),
        'flags': dict(sorted(flag_groups.items())),
        'ndk': ndk_rev,
        'api': str(api),
    }
    return hashlib.sha256(json.dumps(body, sort_keys=True, separators=(',', ':')).encode('utf-8')).hexdigest()


def read_manifest(path):
    """host-objs.json, parsed and validated (format, fingerprint, stub game,
    NDK, objects with source/object/sha256/size). Raises ValueError."""
    try:
        data = json.loads(Path(path).read_text(encoding='utf-8'))
    except (OSError, ValueError) as e:
        raise ValueError(f'{path}: not a readable manifest: {e}') from e
    if not isinstance(data, dict) or data.get('format') != MANIFEST_FORMAT:
        raise ValueError(f'{path}: not a host-objs manifest (format {MANIFEST_FORMAT})')
    for key in ('fingerprint', 'stub_game', 'ndk', 'objects'):
        if key not in data:
            raise ValueError(f'{path}: the manifest has no {key!r}')
    if not isinstance(data['objects'], list) or not data['objects']:
        raise ValueError(f'{path}: the manifest lists no objects')
    for o in data['objects']:
        if not isinstance(o, dict) or not {'source', 'object', 'sha256', 'size'} <= set(o):
            raise ValueError(f'{path}: an object entry has no source/object/sha256/size')
    for lib in data.get('adrenotools', []):
        if not isinstance(lib, dict) or not {'name', 'sha256', 'size'} <= set(lib):
            raise ValueError(f'{path}: an adrenotools entry has no name/sha256/size')
    return data


def check_manifest_files(manifest, root):
    """Every file the manifest lists exists under root with its recorded
    SHA-256 and size. Returns a list of problems (empty when it all holds)."""
    problems = []
    root = Path(root)
    for o in manifest['objects']:
        p = root / 'obj' / o['object']
        problems += _check_file(p, o['sha256'], o['size'])
    for lib in manifest.get('adrenotools', []):
        problems += _check_file(root / lib['name'], lib['sha256'], lib['size'])
    return problems


def _check_file(path, sha256, size):
    if not path.is_file():
        return [f'{path}: missing']
    data = path.read_bytes()
    if len(data) != size:
        return [f'{path}: {len(data)} bytes, the manifest says {size}']
    if hashlib.sha256(data).hexdigest() != sha256:
        return [f'{path}: the SHA-256 does not match the manifest']
    return []
