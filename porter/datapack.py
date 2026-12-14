# The data pack: everything the app reads from its files folder on the device (/sdcard/Android/data/<package>/files, front_player.c), as a folder beside the APK:
#   mods/          the rewritten code modules (patch_nso.py's outputs)
#   RomFS/         the game's files (the packed version's merged RomFS); the app's mode leaves it out: the pack points at the build folder's own RomFS (the manifest's romfs_at)
#   aoc/<index>/   the DLC the player has
#   sysdata/<title ID>/  system data from the player's firmware dump that the game reads (android.tsv sysdata, porter --firmware; env.txt's DM_SYSDATA)
#   shaders.dmsv   the Vulkan shaders (dm/android/tools/shader_vk.py)
#   nintendo_ext.ttf  the button-icon font, the stand-in for the Nintendo extension shared font (dm/tools/make_ext_font.py; env.txt's DM_SHARED_FONT_EXT)
#   standard.ttf   the player's font for the system's shared fonts, with --shared-font (env.txt's DM_SHARED_FONT)
#   game.cfg       a universal pack only: the constants deduced from the game files (porter/universal.py), which the one universal host applies at launch (dm/host/dm_game_cfg.c)
#   env.txt        host switches: the game language, the DLC folder, the profile's env rows, then the port's (--fps60, --mt-replay, --no-menu-button); a mounted pack (Modo Montaje Fase 4) also carries
#                  DM_ROMFS_MOUNT=<the original dump> and DM_MOUNT_KEYS=<the player's prod.keys>: the host serves rom from the dump; a Fase 5
#                  modules-in-cache pack carries no DM_ROMFS row at all (the extracted RomFS was pruned, there is no fallback folder);
#                  on the device the installer adds its
#                  DM_ROMFS row after them when the app reads its RomFS from another folder (porter/install.py, --romfs-at): that is a fact of one device, not of the pack
#   settings.txt   the pause menu's first-launch defaults (the profile's setting rows, then the port's: --touch); the installer never replaces the player's own
#   nx2a-data.json what the pack is: the game, the package, the version, the device features the profile requires (android.tsv requires), which the installer checks
# Big trees are hard links into the extraction when the volume allows, so the pack takes no extra space; the pack is rebuilt whole when anything in it changes.
import json, os, shutil, time
from pathlib import Path

from porter.upstream import settings_registry

MANIFEST = 'nx2a-data.json'
KEEP_ON_DEVICE = ('settings.txt',)          # the player's choices win over the pack's defaults
OWNED = ('mods', 'RomFS', 'aoc', 'sysdata')            # folders the pack owns on the device: files there that the pack lacks are stale (an older version's) and removed
ROMFS = 'RomFS'


def link_or_copy(src, dst, progress=None):
    """A link where the filesystem allows it, else a copy; progress: called with each chunk of bytes
    written (the 1.2 GB shader bundle is one file, and a copy on the shared storage runs for a while
    with nothing else to report). The caller adds the chunks up."""
    dst.parent.mkdir(parents=True, exist_ok=True)
    try:
        os.link(src, dst)
        if progress: progress(src.stat().st_size)
    except OSError:
        if progress is None:
            shutil.copy2(src, dst); return
        with src.open('rb') as fi, dst.open('wb') as fo:
            while chunk := fi.read(8 << 20):
                fo.write(chunk); progress(len(chunk))
        shutil.copystat(src, dst)


def link_tree(src, dst, progress=None):   # (files, bytes)
    n = b = 0
    for root, _, files in os.walk(src):
        for f in files:
            s = Path(root) / f
            link_or_copy(s, dst / s.relative_to(src), progress); n += 1; b += s.stat().st_size
    return n, b


def tree_files(src):   # every file under a tree: the pack asks for their sizes before the copy, to report its own progress
    return (Path(root) / f for root, _, files in os.walk(src) for f in files)


def files_folder(package): return f'/sdcard/Android/data/{package}/files'


SEEDABLE = ('RomFS', 'aoc')   # parts another port of the same game version on the device can give a new install (porter/install.py seed_from_sibling)


def part_key(d, part):
    """{'files', 'bytes', 'key'} of a pack part (RomFS, aoc): the key is a hash of its paths and sizes. Two packs of one game version have the same key for the same
    files (a RomFS is the game's own, the same in every port of that version; a packed RomFS has other sizes), which lets an install copy the part on the device
    from another port of the game instead of pushing it again. None when the part is not in the pack"""
    import hashlib
    r = Path(d) / part
    if not r.is_dir(): return None
    files = sorted((p.relative_to(r).as_posix(), p.stat().st_size) for p in r.rglob('*') if p.is_file())
    h = hashlib.sha256(''.join(f'{rel}\t{size}\n' for rel, size in files).encode('utf-8')).hexdigest()
    return {'files': len(files), 'bytes': sum(s for _, s in files), 'key': h}


def romfs_sizes(d):   # {path in the RomFS: size} of the pack in d, '/'-separated as the device lists them (install --romfs-at compares a folder on the device with it)
    r = Path(d) / ROMFS
    return {p.relative_to(r).as_posix(): p.stat().st_size for p in r.rglob('*') if p.is_file()} if r.is_dir() else {}


def build(dst, *, profile, version, display, patched, romfs, shaders, aoc=None, aoc_mounted=(), sysdata=None, language='en-US', languages=(), package=None, env=(), settings=None, files=None, text=None,
          icon=None, drivers=None, profile_h=None, pack_base=None, romfs_at=None, exe=None, progress=None, game_cfg=None, romfs_mount=None, mount_keys=None, romfs_container=None):
    """Write the pack to dst (replacing it). profile: the AndroidProfile; package: the app's, when not the profile's; env: more env.txt rows, after the profile's; settings: settings.txt values over the profile's;
    languages: supported Switch language codes from the NACP when language is 'system';
    files: {name in the pack: source} (the 60 fps memory writes, fpslock.tsv; the button-icon font; subfolders for the app's mode: host/, drivers/, overlay/, icon.png);
    text: {name in the pack: its text} (the launcher's lists: languages.txt, drivers.txt); icon/drivers: the app's artifacts, named in the manifest;
    pack_base: where the pack lives on the device (the app's mode carries it in its own folder; else the app's files folder); profile_h: sha256 of the game_profile.h the host was built with (porter host);
    romfs_at: a folder on the device that holds the game's RomFS (the app's mode: the build folder's own RomFS). The pack does not carry the RomFS then: its env.txt says where the host reads it from,
    and the manifest says the same, so the app knows the pack needs that folder.
    game_cfg: a universal pack's game.cfg text (porter/universal.py); the manifest then says universal, and no profile travels.
    romfs_container: el contenedor NXZR verificado (KYVREN 1.3): el dict de porter/stream_pack.py vía
    phone_port.pack_container ({'tree', 'manifest', 'files', 'packed', 'raw', 'bytes'}); el árbol NXZR entra
    como romfs (o romfs_at en el modo app) con DM_ROMFS_ZSTD=1 en env, y el manifiesto del paquete lo registra
    en 'romfs_container' para que la app sepa que rom vive en ese árbol y no en una extracción. Sin NCA ni
    BKTR en runtime. None = el clásico de siempre, sin cambios;
    romfs_mount: the original dumps the host mounts rom from (Modo Montaje Fases 4-6, DM_ROMFS_MOUNT in env.txt as a
    ':'-separated base+update+DLC list, the manifest's romfs_mount); aoc_mounted: DLC indices served from those dumps
    (DM_AOC_OWNED in env.txt, no aoc folder in the pack);
    mount_keys: the player's prod.keys for that mount (DM_MOUNT_KEYS). The extracted RomFS folder (romfs_at), when given, stays in
    env.txt as the fallback the host reads when the dump cannot be mounted; a modules-in-cache pack (Fase 5) gives none, the
    extracted RomFS having been pruned. The pack itself carries no RomFS copy either way.
    Returns the manifest"""
    package = package or profile.package
    if romfs_at: romfs = None   # the RomFS is read from that folder, not from the pack
    tmp = dst.with_name(dst.name + '.partial')
    shutil.rmtree(tmp, ignore_errors=True)   # the half-made pack of a killed port: it may be gone already, and one that vanishes while it is removed must not stop the port
    tmp.mkdir(parents=True)
    n = b = 0
    trees = (('the rewritten modules', patched, 'mods'), ('the RomFS', romfs, ROMFS), ('the DLC', aoc, 'aoc'), ('the system data', sysdata, 'sysdata'))
    # The pack's own count: progress(what, bytes_done, bytes_total), so the bar moves while the bytes are written.
    total = sum(p.stat().st_size for _, src, _ in trees if src for p in tree_files(src))
    total += shaders.stat().st_size if shaders else 0
    total += sum(Path(src).stat().st_size for src in (files or {}).values())
    total += sum(len(body.encode('utf-8')) for body in (text or {}).values())
    written = 0

    def tick(k, what):
        nonlocal written
        written += k
        if progress: progress(what, written, total)

    for what, src, sub in trees:
        if not src: continue
        if progress: progress(what, written, total)
        dn, db = link_tree(src, tmp / sub, progress=lambda k, w=what: tick(k, w)); n += dn; b += db
    if shaders:
        if progress: progress('the shaders', written, total)
        link_or_copy(shaders, tmp / 'shaders.dmsv', progress=lambda k: tick(k, 'the shaders')); n += 1; b += shaders.stat().st_size   # none for an OpenGL ES game
    for name, src in (files or {}).items():
        f = tmp / name
        f.parent.mkdir(parents=True, exist_ok=True)   # the app's files live in subfolders (host/, drivers/, overlay/)
        shutil.copyfile(src, f); n += 1; b += Path(src).stat().st_size; tick(Path(src).stat().st_size, 'the runtime files')
    for name, body in (text or {}).items():
        (tmp / name).write_text(body, encoding='utf-8', newline='\n'); n += 1
        b += len(body.encode('utf-8')); tick(len(body.encode('utf-8')), 'the lists')
    if exe and (tmp / exe).is_file():
        (tmp / exe).chmod(0o755)   # the launcher runs it: copyfile above copies the bytes only, so the mode is set here
    base = pack_base or str(dst)   # where the pack lives on the device: its own folder (the app's mode); the PC tool's install puts it in the app's files folder
    rows = [f'# Written by nx2android\'s porter for {profile.name} ({profile.id}); KEY=VALUE per line, read by the app at launch',
            f'DM_LANG={language}']
    if language == 'system' and languages:
        rows.append('DM_LANG_SUPPORTED=' + ' '.join(languages))
    if romfs_at: rows.append(f'DM_ROMFS={romfs_at}')   # the game's RomFS is read from there, not from the pack (the app's mode: the build folder's own); with a mount it is the fallback folder
    if romfs_mount: rows.append(f'DM_ROMFS_MOUNT={romfs_mount}')   # Modo Montaje: rom is served from the original dump (hle_fs.c's provider)
    if romfs_mount and mount_keys: rows.append(f'DM_MOUNT_KEYS={mount_keys}')   # the player's prod.keys, read by the host at launch; never copied into the pack
    if aoc: rows.append(f'DM_AOC_DIR={base}/aoc')   # the pack's own folder
    if aoc_mounted: rows.append('DM_AOC_OWNED=' + ','.join(str(i) for i in aoc_mounted))   # Modo Montaje Fase 6: DLC read from the original dumps, no extracted folder to list
    if sysdata: rows.append(f'DM_SYSDATA={base}/sysdata')
    rows += profile.env + list(env)
    if bad := settings_registry.check_env(rows, ('profile', 'porter'), 'env.txt '): raise ValueError('; '.join(bad))   # nxnative/dm/settings.tsv
    (tmp / 'env.txt').write_text('\n'.join(rows) + '\n', encoding='utf-8', newline='\n')
    if sets := {**profile.settings, **(settings or {})}: (tmp / 'settings.txt').write_text(''.join(f'{k}={v}\n' for k, v in sets.items()), encoding='utf-8', newline='\n')
    if game_cfg: (tmp / 'game.cfg').write_text(game_cfg, encoding='utf-8', newline='\n')
    # The manifest says what the pack is: the game's identity, its version, what it needs. The rest is read where it
    # belongs: the profile (status / graphics / lan — the pack carries it in profile/<title id>/), the runtime's own
    # folder (the host: runtimes/<title id>/libdmhost.so, or host/libdmhost.so inside the pack), and the runtime's
    # marker (where the game's files live: the RomFS is not in the pack).
    man = dict(title_id=profile.id, name=profile.name, package=package, version=version, display=display, language=language, requires=profile.requires,
               files=n, bytes=b, dlc=sorted(int(p.name) for p in aoc.iterdir() if p.is_dir() and p.name.isdigit()) if aoc else sorted(aoc_mounted),
               sysdata=sorted(p.name for p in sysdata.iterdir() if p.is_dir()) if sysdata else [], made=time.strftime('%Y-%m-%d %H:%M:%S'))
    if icon: man['icon'] = icon
    if drivers: man['drivers'] = list(drivers)
    if exe: man['exe'] = exe   # the Linux line's own executable in the pack (host/dmhost), which the launcher runs
    if profile_h: man['profile_h'] = profile_h
    man['shaders'] = bool(shaders)   # the app can warn before launch instead of a black screen
    if game_cfg: man['universal'] = True   # no profile, no profile_h: the host is the universal one, the constants are game.cfg
    if romfs_mount: man['romfs_mount'] = romfs_mount   # Modo Montaje: the dump rom is read from, so the app can say so (and warn before it is moved)
    if romfs_container: man['romfs_container'] = dict(romfs_container)   # contenedor NXZR: árbol + manifiesto + cuentas, para la app y para volver al clásico sabiendo qué podar
    if parts := {p: k for p in SEEDABLE if (k := part_key(tmp, p))}: man['parts'] = parts   # the content keys install's seeding compares
    (tmp / MANIFEST).write_text(json.dumps(man, indent=2), encoding='utf-8')
    # the exported saves (the player's backups) are not the build's own: the pack is rebuilt whole, so they are put aside and put back
    keep = dst.with_name(dst.name + '.saves-keep')
    shutil.rmtree(keep, ignore_errors=True)
    exported = dst / 'saves'
    if exported.is_dir(): shutil.move(str(exported), str(keep))
    shutil.rmtree(dst, ignore_errors=True)   # the pack of the last port: it may be gone already (the player deleted it), and the files it holds are the build's own (hard links)
    try:
        for i in range(20):   # Windows: a folder just removed can stay delete-pending while another process (an indexer, a virus scan) holds it, and the rename is refused meanwhile
            try: tmp.rename(dst); break
            except PermissionError:
                if i == 19: raise
                time.sleep(0.5)
    except BaseException:
        if keep.is_dir() and not (dst / 'saves').is_dir():   # the old pack is gone and the new one did not land: the player's saves go back where they were
            dst.mkdir(parents=True, exist_ok=True)
            shutil.move(str(keep), str(dst / 'saves'))
        raise
    if keep.is_dir():
        shutil.move(str(keep), str(dst / 'saves'))   # the backups are back where the save manager looks for them
    shutil.rmtree(keep, ignore_errors=True)
    return man


def read_manifest(d):
    try: return json.loads((Path(d) / MANIFEST).read_text(encoding='utf-8'))
    except (OSError, ValueError): return None
