# Ruta en el repo: porter/phone_port.py
# The phone app's porter: the port runs on the phone itself — this machine IS the device. Every step that
# upstream's pipeline does over adb (the game's own Oodle decoder, the shader capture, the UE decode) runs here
# directly, the host is built with the phone's own clang (NX2A_ARM_HOST), the pack carries the host, the drivers and
# the icon instead of an APK, and the app runs the game. The base flow is upstream's pipeline.Port verbatim
# (porter/pipeline.py carries no fork code): the app mode's behaviour lives in the overrides below, so upstream's
# file stays untouched and every upstream improvement lands here with a plain sync.
#
# The CLI is phone_cli.py (the app calls `python -m porter.phone_cli`): port (the app mode), rebuild-runtime (the
# app's rebuild button), profiles (list/import — the imported profiles layer is this fork's), inspect (the app's card).
import collections, hashlib, importlib.util, json, mmap, os, re, shlex, shutil, socket, struct, subprocess, sys, time, traceback
from dataclasses import dataclass, field
from pathlib import Path

from porter import pipeline
from porter import auto_profile, config, datapack, driver_rules, dumps, fps_auto, fpslocker, install, kvpk_pack, memory, mount_cache, pack_reuse, paths, prep_guard, prep_verify, product_cache, profiles, profiles_layer, romfs_pack, toolchain, universal, universal_learn
from porter.pipeline import *   # deliberate: pipeline.py stays identical to upstream, so the fork imports it wholesale; the app mode's own constants shadow theirs below
from porter.adb import NO_ADB, Adb, AdbError
from porter.paths import DM, NXNATIVE
from porter.upstream import BuildError, PROG, android_profile, game, nacp, nsp, profile_guess, say, settings_registry, trinity, uepak

PY = sys.executable
# The shared font the tools ship: the game's Chinese and Korean text (the console's own shared fonts 1-4; dm/tools/cjk_font.py builds it)
SHARED_CJK = DM / 'tools/shared_cjk.ttf'

# A progress line of the shader export (shader_vk.py): "progress: <step>: <done>/<total> shaders (<tail>)". The step is the name of the pass (translating, compressing),
# the tail is what the tool has to add (the batch and the time). The porter turns it into the stage's own count, so the build shows how far the export has come.
SHADER_PROGRESS_RX = re.compile(r'^progress: (.+): (\d+)/(\d+) shaders(?: \((.*)\))?$')

def kyvren_switch(name):
    """A KYVREN porter switch from the environment, on unless turned off by name (0/off/no): the rollback for
    an additive step, without touching a profile. KYVREN_UE_UNIVERSAL (the universal UE decode that needs no
    game decoder), KYVREN_CAPTURE_BUNDLE (the captures-only bundle when discovery found nothing) and
    KYVREN_SHADER_ONTHEFLY (the principal shader method since 2026-12-15: only the shaders a game
    actually asked for are translated, from run-time captures and the shared cache; the old
    discover-and-translate-everything preparation is the rollback, KYVREN_SHADER_ONTHEFLY=0)."""
    return os.environ.get(name, '1').strip().lower() not in ('0', 'off', 'no', 'false')


# Tope de procesos en el teléfono (app): 4. El Nova 10 tiene 8 núcleos pero 4 grandes; con 8
# workers de traducción/host/contenedor a la vez se pelean por memoria, swap y calor y la
# preparación parece congelada (Kimetsu 2026-12-15, con 29 GB libres: no era espacio). El plan
# por memoria de porter/memory.py ya probó que 4 terminan y 8 cuelgan (Ori); el mismo tope vale
# para compilar el host y comprimir el contenedor en la app. En escritorio no se recorta nada.
APP_JOBS_CAP = 4

def app_jobs(jobs, app):
    """Los jobs efectivos: en la app, como máximo APP_JOBS_CAP (y al menos 1); fuera, los pedidos."""
    try:
        n = int(jobs)
    except (TypeError, ValueError):
        n = 0
    if not app:
        return n
    return max(1, min(n or APP_JOBS_CAP, APP_JOBS_CAP))


def shader_progress(line):
    """A shader export's progress line → (step, done, total, note), or None for any other line.
    The note carries the count (the app shows the fraction of the stage, not the numbers) and the tool's own tail"""
    m = SHADER_PROGRESS_RX.match(line)
    if not m: return None
    step, done, total, tail = m.group(1), int(m.group(2)), int(m.group(3)), m.group(4)
    note = f'{done:,} of {total:,} shaders' + (f' ({tail})' if tail else '')
    # Progreso honesto: si la cola trae los segundos medidos de la pasada y
    # todavía no dice cuánto queda, el ETA sale de esa tasa medida (o no
    # sale: con poco avance prep_verify.eta_text devuelve '' y queda el
    # conteo solo, sin inventar un tiempo).
    if tail and 'quedan' not in tail:
        secs = re.findall(r'(\d+)s\b', tail)
        if secs and (eta := prep_verify.eta_text(done, total, int(secs[-1]))):
            note += f' · {eta}'
    return step, done, total, note


def shader_checkpoint(shader_dir, key=None):
    """The shader translation's checkpoint folder: one stable folder per game, whatever the bundle's
    input key. An entry's stem already hashes the whole job and the code area
    (shader_products.checkpoint_stem), so an entry a changed input invalidates is simply not
    restored -- it never needed a new folder. Keying the folder on the input key (the old
    checkpoint-<key>) meant every app update that touched the export's sources pruned the old
    folder first: for Ori that is up to ~146,000 small files deleted synchronously before
    translation even started, on the phone's flash, with no progress and no log yet (2026-12-13
    night: over an hour, frozen, out, and the shared log had no android_shaders.log because the
    stage had not reached the translator). A legacy checkpoint-<key> folder is adopted by rename
    -- the entries Edward already paid for keep counting -- and any other legacy folder goes to
    the background trash, never a synchronous delete in the preparation's path"""
    shader_dir = Path(shader_dir)
    stable = shader_dir / 'checkpoint'
    try:
        legacy = sorted(shader_dir.glob('checkpoint-*'))
    except OSError:
        legacy = []
    if not stable.exists() and legacy:
        # Adopt the legacy folder with the most finished entries: that is the run that got furthest.
        def entries(d):
            try: return sum(1 for _ in d.glob('*.ok'))
            except OSError: return 0
        best = max(legacy, key=entries)
        try:
            best.rename(stable)
            legacy.remove(best)
        except OSError:
            pass
    for d in legacy:
        _trash_checkpoint(d)
    return stable


def shader_checkpoint_salt(checkpoint, translator_key):
    """La sal de los stems del checkpoint local: el traductor que hizo las
    entradas guardadas. La carpeta es estable por juego y el stem hashea el
    job y el código, pero no el traductor: sin esto, actualizar el traductor
    reusaría en silencio las salidas del viejo. El marcador guarda
    {translator, salt}: sin marcador (checkpoint anterior a la sal) se asume
    el traductor de hoy y la sal queda vacía, para no tirar lo ya pagado;
    si el traductor cambia, la sal pasa a ser su huella y las entradas
    viejas dejan de calzar (quedan en la carpeta, no se borran)."""
    checkpoint = Path(checkpoint)
    marker = checkpoint / 'translator.json'
    current = str(translator_key)[:16]
    try:
        recorded = json.loads(marker.read_text(encoding='utf-8'))
    except (OSError, ValueError):
        recorded = {}
    if not isinstance(recorded, dict):
        recorded = {}
    if recorded.get('translator') == current:
        return str(recorded.get('salt') or '')
    salt = current if recorded.get('translator') else ''
    try:
        checkpoint.mkdir(parents=True, exist_ok=True)
        tmp = marker.with_name(marker.name + f'.part{os.getpid()}')
        tmp.write_text(json.dumps({'translator': current, 'salt': salt}) + '\n', encoding='utf-8')
        tmp.replace(marker)
    except OSError:
        pass   # sin marcador, la próxima preparación decide igual; no frena esta
    return salt


def _trash_checkpoint(folder):
    """Move a checkpoint folder aside and delete it in a detached process: deleting ~146,000
    small files is minutes of flash work that must never sit in the preparation's path or freeze
    the phone at the end of a successful one. The rename is instant; the deletion is best effort
    and survives this process where the system lets it"""
    folder = Path(folder)
    if not folder.exists(): return
    trash = folder.with_name(f'.checkpoint-trash-{int(time.time() * 1000)}')
    try:
        folder.rename(trash)
    except OSError:
        return
    try:
        subprocess.Popen([sys.executable, '-c',
                          'import shutil,sys; shutil.rmtree(sys.argv[1], ignore_errors=True)', str(trash)],
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
    except OSError:
        pass   # left as trash: the next preparation renames nothing over it, and space is reclaimed later


def prune_shader_checkpoints(shader_dir, keep=None):
    """Retire checkpoint folders that are not `keep` (a finished bundle needs none): renamed to
    the background trash, never deleted synchronously -- see _trash_checkpoint. Best effort"""
    try: folders = list(Path(shader_dir).glob('checkpoint*'))
    except OSError: return
    for d in folders:
        if keep is not None and d == Path(keep): continue
        if d.is_dir(): _trash_checkpoint(d)


def shader_death_reason(error):
    """Why the shader stage died, in clear Spanish, when it died by a signal or out of memory -- the system
    closing it, not a translation error. nsp.run reports a signal death as a negative exit code (Python's
    subprocess: -9 for SIGKILL, the low-memory killer) or 137 where a shell relayed it; an OOM inside the
    translator names itself. None for an ordinary failure, whose own message stands"""
    text = str(error)
    m = re.search(r'exit code (-\d+|137)\b', text)
    if m or re.search(r'MemoryError|OutOfMemory|Cannot allocate memory|Killed', text):
        return ('el sistema cerró la preparación de shaders (probablemente por falta de memoria); '
                'reintentá y retoma donde quedó, sin empezar de cero')
    return None


def shader_stage_log(logs, phase, workers=None, batch=None):
    """La línea de etapa de shaders en logs/shaders-etapa.log, escrita y
    sincronizada ANTES de que la etapa pesada arranque: si el sistema mata
    la preparación en el split o en la traducción, el registro compartido
    lleva igual qué fase corría, con cuántos workers, qué lote, cuánta
    memoria libre y qué temperatura -- la etapa reciente que no dejó log
    (2026-12-15) no se repite por falta de archivo. Best effort: el
    marcador nunca tumba la preparación."""
    try:
        logs = Path(logs)
        logs.mkdir(parents=True, exist_ok=True)
        avail = memory.available_mb()
        temp = prep_guard.thermal_celsius()
        mem = f'{avail:.0f}MB' if avail is not None else 'unknown'
        tmp = f'{temp:.0f}C' if temp is not None else 'unknown'
        line = (f'shaders-stage: phase={phase} workers={workers if workers is not None else "unknown"} '
                f'batch={batch if batch is not None else "unknown"} MemAvailable={mem} temp={tmp}\n')
        with open(logs / 'shaders-etapa.log', 'a', encoding='utf-8') as f:
            f.write(line)
            f.flush()
            os.fsync(f.fileno())
    except OSError:
        pass


class ShaderIncomplete(BuildError):
    """The translation finished with shaders missing. The pack is NOT ready and must not be
    marked so (Ori 2026-12-13: 48,751 of 52,682 shaders were swapped in, stamped and the
    checkpoint pruned, so the game loaded to a black screen with music and no way to resume
    the missing 3,931). The checkpoint stays, so preparing again resumes where it stopped.
    Raised through the universal best-effort path too: a pack without its shaders is not a
    pack, however the game was found."""


# The Vulkan driver loader and its four hooks: the host loads a driver through libadrenotools (dm/android/gfx_vk_core.c,
# DM_VK_DRIVER). The loader is the app's own: the host dlopens it by name, and the Android linker looks a bare name up in
# LD_LIBRARY_PATH, in the caller's DT_RUNPATH and in the namespace's default library paths — the app's native library
# folder is the only one of those the app controls (the app's private host folder, where the host itself lives, is none
# of them, so a loader copied there is never found). The hooks travel with the host: it hands the loader the folder it
# sits in, and the loader looks the hooks up there.
# The phone has no C++ compiler, so the loader is built for it here (packaging/android-apk/build_adrenotools.py) and
# shipped in the app's assets; on a computer the host builds it (dm/android/build.py --adrenotools).
ADRENOTOOLS_LOADER = 'libadrenotools.so'
ADRENOTOOLS_HOOKS = ('libhook_impl.so', 'libmain_hook.so', 'libfile_redirect_hook.so', 'libgsl_alloc_hook.so')
ADRENOTOOLS_LIBS = (ADRENOTOOLS_LOADER,) + ADRENOTOOLS_HOOKS
LETTER_FONTS = [f'{os.environ.get("WINDIR", "C:/Windows")}/Fonts/{f}' for f in ('ARLRDBD.TTF', 'arialbd.ttf')] + [
    '/System/Library/Fonts/Supplemental/Arial Rounded Bold.ttf', '/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf', '/usr/share/fonts/TTF/DejaVuSans-Bold.ttf',
    # Android's own bold fonts (a phone has no Arial): the letters are knocked out of a solid plate, so any bold font does
    '/system/fonts/Roboto-Bold.ttf', '/system/fonts/DroidSans-Bold.ttf', '/system/fonts/SourceSansPro-Bold.ttf',
    '/usr/share/fonts/liberation/LiberationSans-Bold.ttf', '/usr/share/fonts/noto/NotoSans-Bold.ttf']   # after DejaVu: a machine that has both keeps the font (and its cache key) it had
# Android's own bold fonts (a phone has no Arial): the letters are knocked out of a solid plate, so any bold font does
_LETTER_FONTS_ANDROID = ['/system/fonts/Roboto-Bold.ttf', '/system/fonts/DroidSans-Bold.ttf', '/system/fonts/SourceSansPro-Bold.ttf']


def prebuilt_loader():
    """The driver loader built for the phone (the tool tree's tools/adrenotools), when it is there"""
    d = DM.parent.parent / 'tools' / 'adrenotools'
    return sorted(d.glob('*.so')) if d.is_dir() else []

def launcher_dex():
    """The launcher's dex (the APK's launcher activity, the page the player picks the language and the driver on): built on the computer
    (packaging/android-apk/build_launcher.py) and shipped in the tool tree; None when it was not built (the APK's game is then the entry)"""
    for p in (DM.parent.parent / 'tools' / 'launcher.dex',                                    # the tool tree (the phone, the bundle)
              NXNATIVE.parent / 'packaging/android-apk/.cache/launcher.dex',                 # a developer's checkout
              NXNATIVE.parent / 'packaging/android-apk/.cache/assets/tool/tools/launcher.dex'):  # the built assets
        if p.is_file(): return p
    return None

def _has_network(host='api.nuget.org', port=443, timeout=3):
    """Whether the packages can be fetched: a restore that waits for a name server that never answers looks like
    a build that never ends"""
    try:
        with socket.create_connection((host, port), timeout=timeout):
            return True
    except OSError:
        return False

def _packages_cached():
    """The NuGet packages the shader translator needs, already in the cache: the restore does not need the network
    then"""
    root = Path(os.environ.get('NUGET_PACKAGES', str(Path.home() / '.nuget' / 'packages')))
    return all((root / p).is_dir() for p in
               ('humanizer', 'msgpack.cli', 'gommon', 'microsoft.io.recyclablememorystream'))

def on_android():
    """The porter running on an Android phone (the phone app's own port): the device is this machine, so the game's own code runs here, with no adb and no second device.
    NX2A_ON_DEVICE forces the answer (1 yes, 0 no), to try the other path on a computer"""
    v = os.environ.get('NX2A_ON_DEVICE')
    if v is not None: return v not in ('0', '', 'no', 'false')
    return Path('/system/build.prop').is_file() or os.environ.get('ANDROID_ROOT') == '/system'


def on_linux():
    """NX2A_HOST_OS=linux: the launcher's line — the host builds as a Linux ELF with the machine's own compiler (build.py --os linux), no NDK, and the pack carries it (the manifest's exe)."""
    return os.environ.get('NX2A_HOST_OS') == 'linux'

def volume_of(path):
    """The filesystem a path is on, as the device number of its nearest existing folder (None when it cannot be told: Windows).
    Two paths on the same volume can be written in place (a rename), two on different ones cannot"""
    p = Path(path)
    while not p.exists() and p.parent != p: p = p.parent
    try: dev = os.stat(p).st_dev
    except OSError: return None
    return dev or None

def oodle_where(tools):
    """Where the game's own Oodle decoder runs: 'local' when the porter is on the phone app (the device is this machine), 'device' when adb and a device are there, else None"""
    if on_android(): return 'local'
    return 'device' if tools.get('adb') else None

def oodle_job(roms, tmp):
    """Every Oodle entry of the GFPAKs and of the Trinity packs in one job file (DMOJ: u32 count, then per record u32 compressed length, u32 raw length and the compressed bytes).
    → the records (label, archive size, entry index) in order, and the job file. A Trinity file's index is (pack offset, index in the pack)"""
    recs, job = [], tmp / 'job.bin'
    with open(job, 'wb') as jf:
        jf.write(b'DMOJ' + struct.pack('<I', 0))
        for rom in roms:
            for p in sorted(rom.rglob('*.gfpak')):
                d = p.read_bytes()
                if d[:8] != b'GFLXPACK': continue
                n, _, fo = struct.unpack_from('<IIQ', d, 0x10); label = '/' + p.relative_to(rom).as_posix()
                for i in range(n):
                    ct, usz, csz, off = struct.unpack_from('<2xHII4xQ', d, fo + 0x18 * i)
                    if ct == 3: jf.write(struct.pack('<II', csz, usz) + d[off:off + csz]); recs.append((label, len(d), i))
            for p in sorted(rom.rglob('*.trpfs')):
                if (packs := trinity.packs(str(p))) is None: continue
                label = '/' + p.relative_to(rom).as_posix()
                with open(p, 'rb') as f, mmap.mmap(f.fileno(), 0, access=mmap.ACCESS_READ) as d:
                    for off, _, _ in packs:
                        for k, _, comp, n, st, sz in trinity.pack_files(d, off):
                            if comp == 3: jf.write(struct.pack('<II', sz, n)); jf.write(d[st:st + sz]); recs.append((label, len(d), (off, k)))
        jf.seek(4); jf.write(struct.pack('<I', len(recs)))
    return recs, job

def oodle_result(tmp, recs, why='', where=''):
    """The decoder's answer (DMOR: u32 count, then per record u32 decoded length — 0 failed, 0xffffffff left out, no BNSH in it — and the decoded bytes): the entries that hold a
    BNSH shader, written back as the split's decoded folders (shader_split.py gfpak_decoded, trpfs_decoded) → the folder. The answer is read in ranges, not as one buffer: a
    4.4 GB job's decoded payloads never all sit in RAM"""
    by = {}   # label → (archive size, {index: (offset in job.out, length)})
    with (tmp / 'job.out').open('rb') as result:
        total = os.fstat(result.fileno()).st_size; head = result.read(8)
        if len(head) != 8 or head[:4] != b'DMOR' or struct.unpack_from('<I', head, 4)[0] != len(recs):
            raise BuildError(f"the game's Oodle decoder {where} answered for other entries than it was given")
        for label, size, i in recs:
            word = result.read(4)
            if len(word) != 4: raise BuildError(f"the game's Oodle decoder {where} returned a truncated result for {label} entry {i}")
            n = struct.unpack('<I', word)[0]
            ent = by.setdefault(label, (size, {}))[1]
            if n == 0xffffffff: continue
            if n == 0: raise BuildError(f"the game's Oodle decoder {where} failed on {label} entry {i}")
            off = result.tell()
            if n > total - off: raise BuildError(f"the game's Oodle decoder {where} returned a truncated result for {label} entry {i}")
            ent[i] = (off, n); result.seek(n, os.SEEK_CUR)
        dec = tmp / 'decoded'; dec.mkdir()
        for label, (size, ent) in by.items():
            trpfs = label.endswith('.trpfs')
            with (dec / (label.lstrip('/').replace('/', '__') + '.dec')).open('wb') as out:
                out.write((b'DTPD' if trpfs else b'DGFD') + struct.pack('<QI', size, len(ent)))
                for i, (off, n) in sorted(ent.items()):
                    out.write(struct.pack('<QII', *i, n) if trpfs else struct.pack('<II', i, n))
                    result.seek(off)
                    while n:
                        chunk = result.read(min(n, 1 << 20))
                        if not chunk: raise BuildError(f"the game's Oodle decoder {where} returned a truncated result for {label} entry {i}")
                        out.write(chunk); n -= len(chunk)
    nsp.rmtree(tmp / 'job.out')
    say(f"shaders in Oodle-compressed archives ({why}): {len(recs):,} entries decoded by the game's own decoder {where}, "
        f"{sum(len(e) for _, e in by.values()):,} of them hold shaders")
    return dec

def _android(g):
    return android_profile.AndroidProfile(g) if (g.dir / 'android.tsv').is_file() else None


def entry(g, p):
    if p: return profiles.Entry(g.id, g.get('name', g.id), True, p.status, p.tested, p.package)
    return profiles.Entry(g.id, g.get('name', g.id), False, 'not ported', '', f'org.nx2a.t{g.id.lower()}')


def by_title(tid):
    """(game profile, Android profile or None) of a title id: the tree's profiles first (upstream's by_title), then the
    player's imported ones (the layer) — the app's game card and the profiles list answer for imported games too"""
    if isinstance(tid, str) and re.fullmatch(r'[0-9A-Fa-f]{16}', tid): tid = int(tid, 16)
    g, p = profiles.by_title(tid)
    if g: return g, p
    d = profiles_layer.layer_profile(tid)
    g = game.Game(d) if d else None
    return (g, _android(g)) if g else (None, None)


def all_profiles():
    """(game profile, Android profile or None) of every game the tool knows: the repository's own profiles first, then the ones the player imported"""
    out, seen = [], set()
    for g in list(game.all_games()) + [game.Game(d) for d in profiles_layer.layer_profiles()]:
        if g.id in seen: continue
        seen.add(g.id); out.append((g, _android(g)))
    return out


def all_entries(android_only=True):
    rows = [entry(g, p) for g, p in all_profiles()]
    return [r for r in rows if r.android or not android_only]




def inspect(folder, keys=None):
    """What a game folder holds, without extracting anything: the GUI's game card and `porter inspect`. keys: prod.keys (default: the configured one), which reads the title ID
    of a dump with neither a ticket nor a [title ID] tag (an untagged cartridge dump) from its NCA headers"""
    p = Path(folder).expanduser()
    base = p if p.is_file() else None
    if base is not None: p = p.parent
    app, fam = nsp.scan_nsps(p, dumps.EXTS, keys or config.load().get('keys'), base)
    g, ap = by_title(app)
    files = [fam['base'], *(p for _, p in fam['updates']), *(p for _, _, p in fam['dlc'])]

    def where(f):   # the subfolder it was found in ('' when it sits next to the picked file): the GUI's card and the app say where each file came from
        return f.parent.name if f.parent != p else ''

    info = dict(title_id=f'{app:016X}', base=fam['base'].name, updates=[{'version': f'v{v}' if v is not None else None, 'file': f.name, 'folder': where(f)} for v, f in fam['updates']],
                dlc=[{'title_id': f'{t:016X}', 'version': f'v{v}' if v is not None else None, 'file': f.name, 'folder': where(f)} for t, v, f in fam['dlc']], profile=None, android=None, versions=[], pack=None, supported=False, reason='',
                compressed=[p.name for p in files if dumps.compressed(p)])   # NSZ / XCZ: decompressed during the port into the build folder's tmp/, deleted once extracted
    info['experimental'] = not (g and ap)   # a port can still be tried: porter port --experimental
    if not g:
        info['reason'] = f'no game profile for {app:016X}: this game is not supported yet (an experimental port surveys it and guesses a profile; it may not start)'
        return info
    builds = g.builds()
    have = nsp.nsp_versions(fam, builds)
    pack = max(have, key=nsp.vnum)
    info.update(profile=g.id, name=g.get('name', g.id), versions=sorted(have, key=nsp.vnum), pack=pack,
                registered={v: b.get('display', '') for v, b in builds.items()}, derived=pack not in builds)
    if not ap:
        info['reason'] = f'{g.get("name", g.id)} has a game profile (iOS) but is not ported to Android yet (an experimental port tries it with that profile)'
        return info
    info.update(android=entry(g, ap).as_dict(), supported=True)
    if ap.status == 'wip': info['reason'] = f'{g.get("name", g.id)} is a work in progress: it plays, but parts of it are missing (its row in docs/PORT_CHECKLIST.md says which)'
    if pack not in builds:
        info['reason'] = (info['reason'] + '; ' if info['reason'] else '') + f'{pack} is not a version the profile was brought up on ({", ".join(builds)}): it is packed from a derived profile, without that version\'s fixes'
    return info


@dataclass
class Options(pipeline.Options):
    app: bool = False                  # the nx2android app's mode: no APK and no install — the pack carries the host, the drivers and the icon; the app runs the game itself
    low_mem: bool = False               # a phone with little memory free: the shader translation runs with at most two workers (the number follows the memory the device has free anyway; this caps it): slower, but a phone with little memory free survives the build
    allow_damaged: bool = False         # a damaged NSP (files failing the NCA's hash check): nx_extract writes those files as read instead of stopping (it does not repair them; the game may fail when played)
    texture_transcode: bool = False    # transcode BC textures instead of decoding them on the CPU: the pack asks the host (DM_VK_TEX_TRANSCODE=1 in env.txt) and the host picks the destination per format from the ACTIVE driver's features at run time (BC7 and BC6H to ASTC, BC1-BC5 to ETC2 or EAC; BC1 with alpha and signed BC4/BC5 still decode on the CPU). Only a game that renders with NVN can use it; an OpenGL game uses the device's own driver for its textures. The host transcodes since the transcode mission (Fases 1-4), with an on-disk cache since Fase 4
    vulkan_driver_dir: Path = None     # a folder of arm64 Vulkan drivers: the pack carries them all and the game's configuration panel lets the player pick one
    romfs_zstd: bool = None            # pack the RomFS with zstd (porter/romfs_pack.py): None = the route's default (on for the universal route, the profile's android.tsv romfs row otherwise); True/False is the player's explicit choice and always wins
    mount_romfs: str = ''              # Modo Montaje Fases 4-6: the original base dump the host mounts rom from (DM_ROMFS_MOUNT + DM_MOUNT_KEYS in the pack's env.txt; Fase 6 adds the newest update and the DLC dumps of the same family to that list, the update's BKTR overlay over the base and DLC by aoc index); '' = the classic extracted folder. The first preparation still extracts once (modules, shaders, game.cfg come from it), then the extracted RomFS (and the extracted DLC, when mounted) is pruned and only the modules stay in cache (porter/mount_cache.py): no zstd RomFS copy, no RomFS in the pack, no extracted fallback folder
    mount_keep_extracted: bool = False # Modo Montaje polish: with mount_romfs, keep the extracted RomFS + zstd copy as the visible classic fallback (DM_ROMFS in env.txt) instead of pruning at pack time; the app offers deleting it only after the mount is verified in play (the host mount check's OK marker) and the player taps delete. Converting a prepared classic pack must not destroy the only working copy before the host reader has proven it mounts. Mounted DLC still prunes (read from its dumps)
    romfs_container: bool = None       # contenedor NXZR verificado (KYVREN 1.3, porter/stream_pack.py): el RomFS extraído se empaqueta en streaming, archivo por archivo y verificado por hash, a un árbol NXZR + manifiesto reanudable, y el paquete lo lee con DM_ROMFS=<árbol> + DM_ROMFS_ZSTD=1, sin NCA ni BKTR en runtime. None = el default de la ruta (universal: sí; perfil clásico: no, su preparación queda como estaba); True = pedirlo por nombre; False = clásico explícito (--romfs-classic), que siempre gana. Sin packer, sin zstd o sin RomFS extraído, la preparación cae al clásico intacto (extraído o romfs_zstd de siempre) y el motivo se dice en español; si empaquetar/verificar falla tras un reintento reanudando desde el journal, la preparación se detiene con el motivo y la próxima reanuda (con delete_raw no se sigue por un clásico al que ya le faltan crudos comprometidos)
    romfs_kvpk: bool = False           # legado oculto, ya no es método ni default (el default es el contenedor NXZR): paquete comprimido propio KVPK (porter/kvpk_pack.py, docs/PAQUETE_COMPRIMIDO.md): tras la preparación clásica, el RomFS extraído se empaqueta en romfs.kvpk dentro de la carpeta del paquete, se verifica byte a byte contra el original y solo con ese OK se poda la extracción (y su copia romfs_zstd); env.txt lleva DM_ROMFS_KVPK=<ruta> y nunca DM_ROMFS_MOUNT (si también se pidió montaje, KVPK gana: el montaje desde el dump falló 5 veces en real y se abandona como ahorro). Sin zstd, sin RomFS o si empaquetar/verificar falla, el paquete clásico queda intacto y el motivo se dice. Guardados, módulos, shaders y DLC no se tocan
    fps_auto: bool = None              # Sistema Dual Fase 1: the automatic FPSLocker lift on the universal route (porter/fps_auto.py): None = automatic there, True = the player asked, False = the player said no and it always wins; the pack's own fps_target=0/30 also wins over the automatic choice
    universal_learn: bool = None       # Sistema Dual Fase 2: learn from a tested profile on the universal route (porter/universal_learn.py): None = on when a profile for this title+build exists, False = the player said no and it always wins (universal_learn=0 in the pack's settings.txt says the same per game)
    universal: bool = False            # the universal layer: no profile, no porting stage -- the survey's deductions go into the pack's game.cfg, the host is the one universal libdmhost.so (build.py --universal), and the shaders are discovered in the game's own files and translated into the pack's bundle with no profile table (Fase 3; shaders() below). A profile in the repository is ignored on purpose: this path proves the game loads without it


def linux_host_args(game, out, jobs, release=True):
    """build.py's line for the launcher's host: the Linux ELF with the machine's own compiler
    and dm/linux's front (SDL3's window, the Vulkan backend — the shape the machine runs the
    games in). One command for a port's host and a runtime rebuild, so the two cannot build
    different shapes; the headless tools pass their own --gfx null through build_cmd."""
    return [PY, DM / 'android/build.py', '--game', game, '--out', out, '--jobs', str(jobs),
            '--os', 'linux', '--gfx', 'vk', '--exe'] + (['--release'] if release else [])


def survey_graphics(F):
    """The graphics API a survey proves, from the survey's facts (dm/games/profile_guess.py facts_of): 'vulkan' when main imports Vulkan
    functions and not nvnBootstrapLoader, 'gl' when it imports eglCreateWindowSurface and names glShaderSource, 'nvn' only when main imports
    nvnBootstrapLoader. None when nothing is proven: shader_sources calls anything else nvn too, but a main that imports neither
    nvnBootstrapLoader nor Vulkan functions nor OpenGL through EGL proves no API (the survey says so itself in its report), so that case stays
    unknown instead of being written as nvn. Only the 'graphics' key of shader_sources is read: its other arguments feed the capture and
    decoder keys, not the API, so they are zero here. Never raises: anything unreadable means not proven."""
    try:
        imports = F['mods']['main']['imports']
        graphics = profile_guess.shader_sources(imports, 0, [], 0, 0, gl_names=F.get('gl_names', 0))['graphics'][0]
        if graphics == 'nvn' and 'nvnBootstrapLoader' not in imports: return None
        return graphics if graphics in android_profile.GRAPHICS else None
    except Exception:
        return None


def mount_request(dump, fam):
    """Modo Montaje Fases 4-6: whether this port may mount rom from `dump`,
    as (dump list or None, reason). The list is the base dump first, then
    the newest update and the DLC dumps of the same family (Fase 6: the
    host serves the update's BKTR overlay over the base and each DLC by
    its aoc index, the same precedence the merged extraction packs). A
    merged dump is one file in several places and is named once. The dump
    named must be the very base file this port packed from, and every
    layer file must still be there; anything else stays classic and the
    reason says why, in the preparation log and (through the pack's
    env.txt having no mount row) on screen."""
    if not dump:
        return None, ''
    dump = Path(dump).expanduser()
    if not dump.is_file():
        return None, f'the dump to mount is not there: {dump}'
    base = fam.get('base')
    if base is None or Path(base).resolve() != dump.resolve():
        return None, f'the dump to mount is not the base file this port packed from ({base})'
    layers = [dump.resolve()]
    updates = sorted(fam.get('updates') or [], key=lambda u: u[0] or 0)
    if updates:
        layers.append(Path(updates[-1][1]))   # only the newest update mounts, as only it is packed
    layers += [Path(p) for _t, _v, p in fam.get('dlc') or []]
    out = []
    for layer in layers:
        if not layer.is_file():
            return None, f'a dump of this game is not there to mount: {layer}'
        resolved = layer.resolve()
        if resolved not in out:
            out.append(resolved)
    return out, ''


def mount_env_value(dumps):
    """The DM_ROMFS_MOUNT value for a dump list (':'-separated, as the host
    provider splits it)."""
    return ':'.join(str(d) for d in dumps)


def mount_light_stamp(work, dumps, title_id, version):
    """Modo Montaje Fase 5: the mount-cache stamp of a previous mounted
    preparation, when this preparation may reuse it instead of extracting
    again -- same dump (size+mtime), same game and version, the modules in
    cache whole (ExeFS + rewritten), and the shader package the split made
    (or an OpenGL game, which has none). Anything missing means the full
    preparation runs, extraction included: the stamp only ever saves work,
    it never decides correctness."""
    stamp = mount_cache.read_stamp(work)
    if not mount_cache.stamp_matches(stamp, dumps, title_id):
        return None
    if stamp.get('version') != version:
        return None
    work = Path(work)
    game = work / 'extract' / version
    if not (game / 'ExeFS' / 'main').is_file():
        return None
    patched = work / 'android' / f'patched_{version}_android'
    modules = stamp.get('modules') or []
    if not modules or not all((patched / f'{m}.patched.bin').is_file() for m in modules):
        return None
    if stamp.get('nros') and not (work / 'android' / f'nro_{version}_android' / 'nro.tsv').is_file():
        return None
    if not stamp.get('gl') and not any((work / 'shader' / 'pkg').rglob('*')):
        return None
    if stamp.get('aoc') and not stamp.get('aoc_mounted') and not (work / 'aoc').is_dir():
        return None   # Fase 6: mounted DLC was pruned with the RomFS; its dumps are the stamp's
    if stamp.get('sysdata') and not (work / 'sysdata').is_dir():
        return None
    return stamp


class PhonePort(pipeline.Port):
    def __init__(self, opts):
        super().__init__(opts)
        # Identidad y estado de la preparación, desde el nacimiento del
        # objeto. Antes app_name/display/lang solo nacían en extract()
        # (del NACP o del sello de módulos en caché), pero check_env_early()
        # corre justo después de inputs() —antes de extract()— y con KVPK
        # construía su fila desde data_dir(), que lee app_name: en el
        # teléfono eso fue AttributeError y la preparación murió en el
        # survey. Lo mismo valía para fps_wanted() en la rama de módulos
        # en caché (antes de que extract() pusiera el nombre) y para todo
        # lector temprano de display/lang/package/pkg_ver/fps_env/gl.
        # Ahora ningún camino llega a esos lectores sin atributo: inputs()
        # pone el nombre provisional (el del jugador, el que el survey leyó
        # del NACP o el del perfil) apenas resuelve el perfil, y extract()
        # lo reemplaza por el definitivo del NACP/sello, como siempre.
        self.app_name = getattr(opts, 'app_name', '') or ''
        self.survey_name = ''            # el nombre que el survey leyó (NACP), cuando lo hubo
        self.display, self.lang, self.languages = '1.0', 'en-US', ()
        self.package, self.pkg_ver = '', ''
        self.g = self.ap = None
        self.app, self.fam = None, {}
        self.work_root = self.work = self.aw = self.logs = None
        self.env, self.tools = {}, {}
        self.provisional, self.mount_light = False, None
        self.derived, self.derived_mem, self.lost = '', '', []
        self.versions, self.have, self.dirs = [], [], {}
        self.game = self.base = self.aoc = self.sysdata = None
        self.gl, self.vk_passthrough = None, False
        self.oodle_why = self.ue_why = self.uel_why = self.glslc_why = ''; self.ue_no_game_decoder = False
        self.fps_env, self.fps_files = [], {}
        self.driver_auto, self.pack_fps_target = None, None
        self.universal_adjustments, self.universal_user = [], []
        self.learned, self.learn_applies, self.sysdata_ids = None, False, ()
        self.patched = self.dmsv = self.so = self.data_path = None
        self.profile_h, self.synced_profile = None, None
        self.romfs_container_stats = None   # el contenedor NXZR de data(), cuando se hizo
        # El resto del estado que otros métodos asignan antes de leerlo,
        # también desde el nacimiento (misma clase de fallo que app_name):
        # ningún lector temprano llega a un atributo que todavía no existe.
        self.apk_path, self.driver_system = None, False
        self.oodle_run, self.oodle_local, self.oodle_where = None, False, ''
        self.oodle_adb, self.oodle_host_path = None, None
        self.universal_recovery_file, self.universal_recovery_seen = None, set()
        self.universal_graphics, self.universal_heap_api, self.universal_user_fp = None, False, ''
        self.learn_choice, self.learn_stamp_fp = None, ''
        self.fps_build, self.fps_cuts = '', False

    def shown_name(self):
        """El nombre para decir en el registro, en cualquier etapa: el
        definitivo cuando extract() ya lo puso, el provisional de inputs()
        antes, y el title ID si ni el perfil se resolvió todavía."""
        if getattr(self, 'app_name', ''): return self.app_name
        g = getattr(self, 'g', None)
        if g is not None: return g.get('name', g.id)
        app = getattr(self, 'app', None)
        return f'{app:016X}' if app else 'el juego'

    def container_wanted(self):
        """Si esta preparación empaqueta el RomFS como contenedor NXZR
        (porter/stream_pack.py). El default de la preparación universal es
        el contenedor; la ruta de perfil clásico queda como estaba salvo
        pedido explícito. El clásico explícito (--romfs-classic, o
        --no-romfs-zstd: el contenedor es NXZR/zstd) siempre gana, y un
        pedido explícito de montaje también gana sobre el default —pero no
        sobre un --romfs-container explícito: en runtime no se lee ningún
        NCA/BKTR—. El KVPK legado ya no es camino: Edward lo descartó, así
        que un --romfs-kvpk de una app vieja se redirige al contenedor (el
        código KVPK queda en data() por compatibilidad, inalcanzable por
        opciones; si el contenedor no puede empezar (sin packer, sin zstd o sin RomFS) se cae al clásico, no al KVPK, y si empaquetar falla tras el reintento la preparación se detiene y reanuda la próxima)."""
        o = self.o
        explicit = getattr(o, 'romfs_container', None)
        if explicit is False: return False
        if getattr(o, 'romfs_zstd', None) is False: return False
        if explicit is True or getattr(o, 'romfs_kvpk', False): return True
        if getattr(o, 'mount_romfs', ''): return False
        return bool(getattr(o, 'universal', False))

    def container_tree(self):
        """Dónde vive el árbol NXZR del contenedor: junto al romfs_zstd de
        siempre, en la carpeta de construcción (el paquete lo nombra con
        DM_ROMFS y su manifiesto va al lado, <versión>.stream.json)."""
        return self.aw / 'romfs_nxzr' / self.pkg_ver

    def pack_container(self, romfs_src):
        """El punto de conexión con el packer streaming (Fase 3): una sola
        llamada, import perezoso. Sin packer, sin zstd o sin RomFS extraído
        devuelve None para que data() siga por el clásico intacto diciendo
        el motivo; un fallo empaquetando se reintenta una vez reanudando y,
        si persiste, levanta RuntimeError (ver abajo).

        Firma de porter/stream_pack.py (Fases 1-2; si cambia, este es el
        único sitio que hay que tocar):

            pack_stream_tree(src, dst, *, delete_raw=False, progress=None,
                             level=LEVEL, block=BLOCK, verify_resume=True)
                -> {'files', 'packed', 'dirs', 'raw', 'stored', 'resumed',
                    'manifest'}

        src: el RomFS extraído de la preparación clásica; dst: el árbol
        NXZR (container_tree()), con su manifiesto al lado
        (<dst>.stream.json) y journal reanudable. progress(done_files,
        total_files, done_raw_bytes, total_raw_bytes, rel). Cada archivo
        se verifica por hash al comprometerlo (contenedor verificado) y al
        reanudar. Se llama con delete_raw=True (la tesis de la misión):
        cada crudo se borra al comprometer su copia verificada, así el
        pico es la extracción inicial y baja archivo por archivo, nunca
        extracción + árbol. Si levanta, se reintenta una vez reanudando
        desde el journal; si aun así falla, la preparación se detiene con
        el motivo y la próxima reanuda (no se sigue por un clásico al que
        ya le faltan crudos comprometidos).
        """
        tree = self.container_tree()
        if not Path(romfs_src).is_dir():
            say('[RED] contenedor NXZR: no hay RomFS extraído para empaquetar; '
                'la preparación sigue por el clásico, intacto')
            return None
        try:
            from porter import stream_pack
        except ImportError as e:
            say(f'[RED] contenedor NXZR: el packer streaming todavía no está ({e}); '
                'la preparación sigue por el clásico, intacto')
            return None
        if not romfs_pack.zstd_mod():
            say(f'[RED] contenedor NXZR: este Python {sys.version_info[0]}.{sys.version_info[1]} no tiene '
                'compression.zstd (3.14+) ni backports.zstd; la preparación sigue por el clásico, intacto')
            return None
        try:
            PROG.set(step='empaquetando el RomFS (contenedor NXZR)', done=0, total=1, unit='B')
            stats = stream_pack.pack_stream_tree(
                romfs_src, tree, delete_raw=True,
                progress=lambda _df, _tf, done, total, _rel: PROG.set(
                    step='empaquetando el RomFS (contenedor NXZR)', done=done, total=total, unit='B'))
            manifest = Path(stats['manifest']) if stats.get('manifest') else tree.parent / (tree.name + '.stream.json')
            if not tree.is_dir() or not manifest.is_file():
                raise ValueError('el packer no dejó el árbol NXZR y su manifiesto donde dijo')
        except Exception as e:
            say(f'[RED] contenedor NXZR: empaquetar el RomFS en streaming falló '
                f'({type(e).__name__}: {e}); reintento una vez reanudando desde el journal')
            try:
                stats = stream_pack.pack_stream_tree(
                    romfs_src, tree, delete_raw=True,
                    progress=lambda _df, _tf, done, total, _rel: PROG.set(
                        step='empaquetando el RomFS (contenedor NXZR)', done=done, total=total, unit='B'))
                manifest = Path(stats['manifest']) if stats.get('manifest') else tree.parent / (tree.name + '.stream.json')
                if not tree.is_dir() or not manifest.is_file():
                    raise ValueError('el packer no dejó el árbol NXZR y su manifiesto donde dijo')
            except Exception as e2:
                raise RuntimeError(
                    f'contenedor NXZR: no se pudo empaquetar el RomFS '
                    f'({type(e2).__name__}: {e2}); lo ya empaquetado queda '
                    'verificado en el journal y la próxima preparación '
                    'reanuda donde quedó, sin empezar de cero') from e2
        stats = {k: (str(v) if isinstance(v, Path) else v)
                 for k, v in dict(stats, tree=tree, manifest=manifest,
                                  bytes=stats.get('stored', 0)).items()}
        say(f'contenedor NXZR: RomFS empaquetado y verificado en streaming, {stats.get("files", 0):,} archivos, '
            f'{stats.get("raw", 0) / 2**30:.1f} GB -> {stats.get("bytes", 0) / 2**30:.1f} GB en {tree}; '
            'el juego lo lee de ahí (DM_ROMFS + DM_ROMFS_ZSTD=1), sin NCA ni BKTR en runtime')
        return stats

    def sync_profile(self, tid):
        """The player's imported profile into the tool tree's dm/games (profiles_layer.copy_to_games): the rewriter's patches.py and the host's profile header are looked up
        there, and not in the folder the player imported them into. The copy goes when the port is done (drop_profile)"""
        try:
            dst = profiles_layer.copy_to_games(tid)
        except OSError as e:
            say(f'[RED] the imported profile of {tid} could not be copied into dm/games ({e}): the rewriter applies none of its patches'); return
        self.synced_profile = dst
        if dst: say(f'game profile {tid}: copied into dm/games ({dst}), so the rewriter applies its patches')

    def drop_profile(self):
        """The copy of the imported profile goes when the port is done: dm/games holds the tree's own profiles only"""
        dst = getattr(self, 'synced_profile', None)
        if not dst: return
        self.synced_profile = None
        nsp.rmtree(dst)

    def glslc_host(self):
        """The headless host with null graphics (dm/android/gfx_null.c): the game's own modules and the game's own compiler, run without a window"""
        out = self.aw / ('host-glslc-debug' if self.o.debug else 'host-glslc')
        PROG.set(step='building the headless host')
        nsp.run(self.build_cmd(out, ['--exe', '--gfx', 'null']) + ([] if self.o.debug else ['--release']),
                self.logs / 'android_glslc_host.log', env=self.env)
        return out / 'dmhost'

    def build_cmd(self, out, extra):
        """build.py's command line: --os linux on the launcher's line (the machine's own compiler, no NDK), the NDK's clang on Android"""
        cmd = [PY, DM / 'android/build.py', '--game', self.g.id, '--out', out, '--jobs', str(self.effective_jobs())]
        if on_linux():
            cmd += ['--os', 'linux']
            if '--gfx' not in extra: cmd += ['--gfx', 'null']   # the headless line: the tools' hosts (the shader capture, the Oodle decoder); the real host passes --gfx itself
            return cmd + extra
        return cmd + ['--ndk', str(self.tools['ndk'])] + extra

    def glslc_capture(self):
        """The run-time shader capture, where the game can boot: the phone app's porter IS the device (the game's own compiler runs here, with no adb and no second device),
        a porter on a desktop pushes the host to the Android device and boots the game there (device_glslc)"""
        if on_android(): return self.local_glslc()
        return self.device_glslc()

    def local_glslc(self):
        """The capture, run here: the phone app's porter IS the device (Android, arm64), so the game's own compiler runs on this machine — no adb, no second device. The host boots
        the game with DM_GLSLC_CAPTURE (dm/host/hle_glslc.c), which writes every output it compiles to a folder the split reads like any other GLSLC source. The outputs are the same on
        every run, so a capture that is already there is reused"""
        want, todo = self.glslc_todo()
        if not todo:
            say('reusing the captured run-time shaders'); return
        PROG.add(1); PROG.stage('GLSLC capture', step='building the headless host')
        dmhost = self.glslc_host()
        d = self.dirs[self.pkg_ver]
        cap, rd, log = d / 'glslc_capture.partial', self.work / 'tmp/glslc_run', self.logs / 'android_glslc.log'
        nsp.rmtree(cap); nsp.rmtree(rd)
        for s in ('save', 'temp'): (rd / s).mkdir(parents=True)
        os.chmod(dmhost, 0o755)   # a file the App unpacked is not executable: the phone's own exec bit
        env = dict(self.env, DM_ROOT=str(rd), DM_ROMFS=str(d / 'RomFS'), DM_SAVE=str(rd / 'save'), DM_TEMP=str(rd / 'temp'), DM_GLSLC_CAPTURE=str(cap))
        env.pop('LD_LIBRARY_PATH', None)   # the guest's glibc libraries are none of the bionic host's business: its own are in /system/lib64
        shmap = self.g.dir / 'shader_map.tsv'
        if shmap.is_file(): env['DM_NVN_SHMAP'] = str(shmap)
        say(f"booting {self.app_name} here to capture the shaders it compiles at run time (up to {self.GLSLC_SECS} s)")
        t0 = time.time()
        with open(log, 'w') as f:
            p = subprocess.Popen([str(dmhost), str(self.patched)], env=env, stdout=f, stderr=subprocess.STDOUT)
            try:
                while p.poll() is None and time.time() - t0 < self.GLSLC_SECS:
                    got = nsp.glslc_done(cap)
                    if want and got >= want: break
                    time.sleep(0.25)
            finally:
                if p.poll() is None:   # the host's graceful exit (SIGTERM), a kill 5 s later
                    p.terminate()
                    try: p.wait(5)
                    except subprocess.TimeoutExpired: p.kill(); p.wait()
        got = nsp.glslc_done(cap)
        if not got or (want and not got >= want):
            tail = ''.join(collections.deque(open(log, errors='replace'), maxlen=30)).rstrip('\n')
            PROG.end(ok=False)
            raise BuildError(f'captured only {len(got)} run-time shaders' + (f', the profile needs {len(want)}' if want else '') + f' (host output: {log})\n{tail}')
        dst = d / 'glslc_capture'
        old = d / 'glslc_capture.old'
        nsp.rmtree(old)
        if dst.exists(): dst.rename(old)
        cap.rename(dst); nsp.rmtree(old)
        PROG.end(f'{len(got)} run-time shader outputs in {time.time() - t0:.0f} s')

    def oodle_host(self):
        """The host built as a tool (build.py --exe): the game's own modules and the game's own OodleLZ_Decompress, run without a window. It lands in the host stage's own
        folder, so its objects serve both → the executable"""
        out = self.aw / ('host-debug' if self.o.debug else 'host')   # the host stage's own folder: its objects serve both
        PROG.set(step="building the host as a tool for the game's Oodle decoder")
        nsp.run(self.build_cmd(out, ['--exe']) + ([] if self.o.debug else ['--release'])
               ,
                self.logs / 'android_oodle_host.log', env=self.env)
        return out / 'dmhost'

    def oodle_job(self, job, out, bnsh=False):
        """One Oodle job file (hle_oodle.c: "DMOJ" records) decoded into out ("DMOR"); the job file is removed. On the device the host runs as an executable and the rewritten
        modules go there once a port (device_oodle_end removes them); here it runs on this machine (the phone app's porter IS the device).
        bnsh: only the entries that hold a BNSH shader come back (DM_OODLE_JOB_BNSH)"""
        if getattr(self, 'oodle_local', False): return self.local_oodle_job(job, out, bnsh)
        return self.device_oodle_job(job, out, bnsh)

    def local_oodle_job(self, job, out, bnsh=False):
        """The same job, decoded here: the phone app's porter IS the device (Android, arm64), so the game's own code runs on this machine — no adb, no second device. The host
        built as an executable (build.py --exe) takes the job file and the rewritten modules, decodes with the game's own OodleLZ_Decompress (the same ARM64 code the Switch
        runs) and writes the answer beside the job file → out"""
        dmhost = getattr(self, 'oodle_host_path', None)
        if not dmhost:
            dmhost = self.oodle_host(); self.oodle_host_path = dmhost
        os.chmod(dmhost, 0o755)   # a file the App unpacked is not executable: the phone's own exec bit
        env = dict(self.env, DM_OODLE_JOB=str(job))
        if bnsh: env['DM_OODLE_JOB_BNSH'] = '1'
        env.pop('LD_LIBRARY_PATH', None)   # the guest's glibc libraries are none of the bionic host's business: its own are in /system/lib64
        try:
            r = subprocess.run([str(dmhost), str(self.patched)], env=env, capture_output=True, text=True, errors='replace', timeout=3600)
        except subprocess.TimeoutExpired:
            raise BuildError(f"the game's Oodle decoder took more than an hour and was stopped (see {self.logs / 'android_oodle_job.log'})")
        (self.logs / 'android_oodle_job.log').write_text((r.stdout or '') + (r.stderr or ''), encoding='utf-8')
        if r.returncode != 0: raise BuildError(f"the game's Oodle decoder failed (see {self.logs / 'android_oodle_job.log'})")
        answer = job.with_name(job.name + '.out')   # the host writes the answer beside the job file
        if not answer.is_file(): raise BuildError(f"the game's Oodle decoder wrote no answer (see {self.logs / 'android_oodle_job.log'})")
        shutil.move(str(answer), str(out))
        nsp.rmtree(job)   # the job file is up to 4.4 GB: the phone has no room to keep it

    def theme_files(self):
        """The theme's files ({name in the pack: source}, overlay/ of the pack), or None without them. The APK carries them as assets/overlay/
        (theme()); the player's app has no APK assets, and its pack carries them as plain files (overlay_theme.c falls back to the pack)"""
        pack = android_profile.theme(self.g.id)
        files = [pack / 'theme.tsv'] + [pack / f'{lay}.png' for lay in android_profile.LAYOUTS]
        if missing := [f.name for f in files if not f.is_file()]:
            say(f'[RED] the gamepad theme {pack.name} has no {", ".join(missing)}: the app draws its gamepad without a theme'); return None
        return {f'overlay/{f.name}': f for f in files}

    def icon_png(self):   # the game's icon as a plain 256 px PNG (the app's data pack carries it); None without Pillow or an icon
        self.icon()   # it writes the plain PNG (and the adaptive icon's layers)
        p = self.aw / 'icon.png'
        return p if p.is_file() else None

    def drivers(self):
        """The Vulkan drivers the APK carries: --vulkan-driver first, then the folder's (the launcher's list)"""
        out = [self.o.vulkan_driver] if self.o.vulkan_driver else []
        if self.o.vulkan_driver_dir:
            out += sorted(f for f in self.o.vulkan_driver_dir.glob('*.so') if f.is_file())
        return out

    def loader_libs(self):
        """The hooks the data pack carries: the loader itself is the app's own (its native library folder, where the
        linker finds it by name), the hooks travel with the host (the host hands the loader the folder it sits in, and
        the loader looks the hooks up there). A pack with no driver of its own still carries them: the player may
        install one in the app and pick it for this game"""
        pre = [p for p in prebuilt_loader() if p.name in ADRENOTOOLS_HOOKS]
        if pre: return pre
        return [self.so.parent / n for n in ADRENOTOOLS_HOOKS]

    def loader_so(self):
        """The loader itself, for the per-game APK: its own lib folder is where the linker finds it by name"""
        pre = [p for p in prebuilt_loader() if p.name == ADRENOTOOLS_LOADER]
        if pre: return pre
        f = self.so.parent / ADRENOTOOLS_LOADER
        return [f] if f.is_file() else []

    def pack_dir_root(self):
        """The folder that will hold the data pack. The app may put it on the removable card (NX2A_PACK_DIR);
        without it the pack goes beside the build folders, on the phone's own storage"""
        given = os.environ.get('NX2A_PACK_DIR', '').strip()
        if given: return Path(given).expanduser()
        root = getattr(self, 'work_root', None) or getattr(self.o, 'folder', None) or Path('.')
        return Path(root).parent / 'ports'

    def data_dir(self):
        """Where the data pack goes (and where the game reads its files from): the pack's own name in the output folder.
        The app's mode: the pack goes to the app's own folder, beside the build folders (the same volume, so the pack is written next to the build's files).
        The shared storage cannot hard link them (another volume), so a pack there is a copy of the whole game: minutes, and it breaks.
        The app may put the pack on the removable card (NX2A_PACK_DIR): there it is a copy all the same (Android's SELinux never lets an app link),
        and the build's own folder stays on the phone's storage, where the programs that run during the build can live"""
        g = getattr(self, 'g', None)
        if g is not None:
            stem = f'{app_stem(g, self.shown_name())}-data'
        else:   # antes de inputs(): el title ID (o un genérico) alcanza para nombrar; el definitivo lo pone inputs()
            app = getattr(self, 'app', None)
            stem = f'{app:016X}-data' if app else 'juego-data'
        if self.o.app: return self.pack_dir_root() / stem
        return (self.o.out or self.o.folder or Path('.')) / stem

    def lists(self):
        """The launcher's lists: the languages the game supports (languages.txt) and the drivers the APK carries (drivers.txt).
        The device's own driver is the first choice: a driver in the folder is only used when the player picks it (the page)"""
        langs = []
        for code in self.languages:
            name = next((n for c, n in nacp.LANGUAGES if c == code), '')
            langs.append(f'{code}\t{name}')
        return {'languages.txt': '\n'.join(langs) + ('\n' if langs else ''),
                'drivers.txt': ''.join(f'{d.name}\n' for d in self.drivers())}

    def shared_font(self):
        """The font the game's shared font is: the player's own (--shared-font) or the one the tools ship
        (dm/tools/shared_cjk.ttf: the Latin base with the CJK glyphs merged in, the shape a game that parses the
        shared font expects, dm/tools/cjk_font.py builds it). The host has none of the console's own fonts, and
        the system's Latin one has no CJK glyphs, so a game in Chinese drew its menus as "?" (dm/host/hle_sdk16.c).
        The app's mode points at the shipped font where it lies (the payload), so the pack does not carry it and
        the path does not change when the pack moves; the desktop's mode puts it in the pack, which the install
        copies into the app's files folder on the device.
        Returns (env.txt rows, pack files); none without a font"""
        if self.o.shared_font:   # the player's own font: it goes in the pack, the install puts it where the host reads it
            dest = self.data_dir() if self.o.app else datapack.files_folder(self.package)
            return [f'DM_SHARED_FONT={dest}/standard.ttf'], {'standard.ttf': self.o.shared_font}
        if not SHARED_CJK.is_file():
            say('[RED] the shared font is missing (dm/tools/shared_cjk.ttf): the game\'s Chinese text will draw as "?"')
            return [], {}
        if self.o.app: return [f'DM_SHARED_FONT={SHARED_CJK}'], {}
        dest = datapack.files_folder(self.package)
        return [f'DM_SHARED_FONT={dest}/standard.ttf'], {'standard.ttf': SHARED_CJK}

    def texture_env(self):
        """The BC texture request for the pack's env.txt (DM_VK_TEX_TRANSCODE=1): only when the player asked for it, and only for a game that
        renders with NVN. The porter does NOT transcode here: the game's textures live inside its own RomFS archives (BNTX, GFPAK, Unreal
        paks, ...), which no generic step of the porter opens, so there is nothing to transcode at port time. What the pack records is the
        request, per title ID: the host reads it at run time and transcodes BC blocks to ASTC or ETC2/EAC blocks at upload instead of
        decoding them on the CPU (nxnative/dm/gfx/tex/nvn_transcode.h; the destination is per format: BC7 and BC6H to ASTC, BC1-BC5 to
        ETC2 or EAC). A game that renders with OpenGL uses the device's own driver for its textures, so the request does not apply there.
        Returns the env.txt rows (one or none)."""
        if not self.o.texture_transcode: return []
        if getattr(self, 'gl', False):
            say(f"{self.app_name} renders with OpenGL: the BC texture request does not apply (the device's own driver handles the textures)")
            return []
        say(f'{self.app_name} renders with NVN: the pack asks the host to transcode BC textures (DM_VK_TEX_TRANSCODE=1 in env.txt); the host transcodes them at upload (BC7/BC6H to ASTC, BC1-BC5 to ETC2 or EAC), with an on-disk cache from the second boot')
        return ['DM_VK_TEX_TRANSCODE=1']

    def check_env_early(self):
        """The env.txt rows this port will write that are known already, checked against
        nxnative/dm/settings.tsv now, before the slow steps (extract, rewrite, the
        shaders): a row no setting owns, with a value of the wrong type, or with a
        scope the port may not set fails here in seconds instead of at the data pack,
        after the shaders (Real Boxing 2: DM_VK_TEX_TRANSCODE, about 23 minutes in).
        The data pack checks the finished env.txt again (datapack.py), so a row the
        pack assembles only there is still caught. Rows: the profile's env rows, the
        port's own (--fps60, --mt-replay, --no-menu-button, --vulkan-driver, the BC
        texture request once the graphics check has said the game renders with NVN).
        Called twice: after inputs() and after fps_unlock(); the second call is a
        superset of the first, since the texture request needs the graphics check
        and the 60 fps rows need fps_unlock()."""
        rows = list(getattr(getattr(self, 'ap', None), 'env', ()) or ())
        mount_dumps, _ = mount_request(getattr(self.o, 'mount_romfs', ''), getattr(self, 'fam', {}))
        if self.container_wanted() and getattr(self, 'aw', None) and getattr(self, 'pkg_ver', ''):
            # Contenedor NXZR: las filas que data() va a escribir, chequeadas
            # ya (DM_ROMFS y DM_ROMFS_ZSTD ya están en settings.tsv, alcance
            # porter: no hace falta ningún DM_* nuevo). Si el contenedor no
            # puede empezar y se cae al clásico, el env.txt final es el
            # clásico; esto solo valida las filas temprano, como las demás.
            rows += [f'DM_ROMFS={self.container_tree()}', 'DM_ROMFS_ZSTD=1']
        elif getattr(self.o, 'romfs_kvpk', False) and not self.container_wanted():
            rows.append(f'DM_ROMFS_KVPK={self.data_dir() / "romfs.kvpk"}')   # KVPK legado: checked early like every other env row; and no DM_ROMFS_MOUNT beside it
        elif mount_dumps: rows += [f'DM_ROMFS_MOUNT={mount_env_value(mount_dumps)}', f'DM_MOUNT_KEYS={self.o.keys}']   # Modo Montaje: checked early like every other env row
        if getattr(self.o, 'universal', False): rows += self.universal_env()   # Fase 4 movie fast path + Fase 5 exception/recovery rows
        rows += getattr(self, 'fps_env', [])
        if self.o.texture_transcode and getattr(self, 'gl', None) is False: rows.append('DM_VK_TEX_TRANSCODE=1')
        if self.o.mt_replay: rows.append('DM_VK_MT_REPLAY=1')
        if self.o.no_menu_button: rows.append('DM_MENU_BUTTON=0')
        if self.o.vulkan_driver: rows.append(f'DM_VK_DRIVER={driver_lib_name(self.o.vulkan_driver)}')
        if bad := settings_registry.check_env(rows, ('profile', 'porter'), 'env.txt '):
            raise BuildError('bad env.txt row, found before the port\'s slow steps: ' + '; '.join(bad))

    def note_reused(self, what):
        """Lo reutilizado de caché en esta preparación, para el registro de
        verificación final: la meta de ~5 min se mide, y el registro dice qué
        trabajo no se repitió para acercarse."""
        reused = getattr(self, 'prep_reused', None)
        if reused is None:
            reused = self.prep_reused = []
        if what not in reused:
            reused.append(what)

    def _run(self):
        self._prep_t0 = time.time()
        o = self.o
        o.folder = Path(o.folder).expanduser().resolve()
        o.game = None
        if o.folder.is_file():    # the game file that was picked: its folder holds the updates and the DLC
            o.game = o.folder
            o.folder = o.folder.parent
        if not o.folder.is_dir(): raise BuildError(f'not a folder: {o.folder}')
        version_code('v0', o.vercode_offset); alias_headroom_gb(o.alias_headroom)   # an offset or headroom out of range fails now, not after the shaders
        self.driver_system = str(o.vulkan_driver) == 'system'   # --vulkan-driver system: the device's driver even when the profile asks for Turnip
        if self.driver_system: o.vulkan_driver = None
        if o.vulkan_driver:
            o.vulkan_driver = Path(o.vulkan_driver).expanduser().resolve()
            if not o.vulkan_driver.is_file() or o.vulkan_driver.suffix != '.so': raise BuildError(f'--vulkan-driver: not a .so library: {o.vulkan_driver}')
        if o.vulkan_driver_dir:
            o.vulkan_driver_dir = Path(o.vulkan_driver_dir).expanduser().resolve()
            if not o.vulkan_driver_dir.is_dir(): raise BuildError(f'--vulkan-driver-dir: not a folder: {o.vulkan_driver_dir}')
            if not self.drivers(): raise BuildError(f'--vulkan-driver-dir: no .so library in {o.vulkan_driver_dir}')
        if o.shared_font:
            o.shared_font = Path(o.shared_font).expanduser().resolve()
            if not o.shared_font.is_file() or o.shared_font.suffix.lower() != '.ttf': raise BuildError(f'--shared-font: not a .ttf font: {o.shared_font}')
        if fw := o.firmware or self.cfg.get('firmware'):
            o.firmware = Path(fw).expanduser().resolve()
            if not o.firmware.is_dir(): raise BuildError(f'--firmware: not a folder: {o.firmware}')
        keys = o.keys or self.cfg.get('keys')
        if not keys: raise BuildError('no prod.keys: give -k / --keys, or set it once with `porter config keys <path>`')
        o.keys = Path(keys).expanduser().resolve()
        try: self.tools = toolchain.require(self.cfg, str(o.keys), adb=o.install)
        except toolchain.ToolError as e: raise BuildError(str(e)) from e
        o.out = Path(o.out or self.cfg.get('out') or o.folder).expanduser().resolve()
        # the chosen dotnet first on PATH, in this process too: Windows finds a program by the parent's PATH, not the one passed to the child (upstream runs `dotnet` by name)
        os.environ['PATH'] = os.pathsep.join([str(self.tools['dotnet'].parent), os.environ.get('PATH', '')])
        os.environ['DOTNET_ROOT'] = str(toolchain.dotnet_root(self.tools['dotnet']))   # where nx_extract.exe's apphost looks for the runtime (else the system's, which may lack .NET 10)
        # PYTHONUTF8: the engine's tools write their tables with open() and no encoding, which is the ANSI code page on Windows (shader_split.py's "→" failed)
        self.env = dict(os.environ, J=str(app_jobs(o.jobs, getattr(o, 'app', False))), PYTHONIOENCODING='utf-8', PYTHONUTF8='1', DOTNET_CLI_TELEMETRY_OPTOUT='1')
        # The build tools' own libraries (the toolchain's libshaderc for glslc): the tools are run with the environment the
        # guest has, whose library path holds the rootfs's libraries only, and the tools' own RPATH may point elsewhere
        for lib in toolchain.toolchain_lib_dirs():
            self.env['LD_LIBRARY_PATH'] = os.pathsep.join([str(lib), self.env.get('LD_LIBRARY_PATH', '')]).rstrip(os.pathsep)
            break

        # A damaged NSP stops the extraction unless nx_extract gets --allow-damaged: that switch lives
        # on build_ipa_from_nsp's module global (ALLOW_DAMAGED), not on Options, so this port sets it
        # here for its own run and puts it back afterwards (the base and update extraction read it).
        was_allow_damaged = nsp.ALLOW_DAMAGED
        nsp.ALLOW_DAMAGED = bool(o.allow_damaged)
        try:
            try:
                self.inputs()
                self.check_env_early()   # the profile's env rows and the port's own option rows, before the slow steps
                PROG.plan(1 + len(self.versions) + bool(self.fam['dlc']) + bool(o.firmware and self.ap.sysdata) + bool(o.fps60 or o.universal) + (5 if o.app else 6) + bool(o.install))   # nx_extract, the versions, the DLC, the system data, 60 fps, rewrite / split / Vulkan shaders / host / data (the app's mode makes no APK), install (unpack adds its own)
                self.extract()
            finally: self.drop_unpacked()   # a failed run leaves no decompressed dumps behind either
            self.cool_checkpoint('check_graphics (sonda Unreal)')
            self.check_graphics()
            self.fps_unlock()
            self.check_env_early()   # now with the 60 fps rows and the BC texture request (the graphics check has run), still before the rewrite
            self.guard_check()
            self.cool_checkpoint('rewrite')
            self.rewrite()
            # captures are pulled whatever --install says: the app reads its own files folder, a PC pulls them over adb
            self.pull_captures()
            self.guard_check()
            self.cool_checkpoint('shaders (decode/split/traducción)')
            self.shaders()
            self.guard_check()
            self.cool_checkpoint('host')
            self.host()
            self.apk()
            self.cool_checkpoint('data (contenedor)')
            self.data()
            if o.install: self.install()
            nsp.rmtree(self.work / 'tmp')
            self.result.update(title_id=self.g.id, name=self.app_name, package=self.package, version=self.pkg_ver, display=self.display, language=self.lang,
                               status=self.ap.status, derived=bool(self.derived), installed=bool(o.install))
            say(f'done: {self.result.get("apk", "no APK (the app runs it)") + ", " if "apk" in self.result else ""}{self.result["data"]}')
            if self.derived: say(f'[RED] {self.derived}: the port is built from a derived profile and may not run as the profile\'s tested version does'
                                 + (f'; {self.derived_mem}' if self.derived_mem else ''))
            for x in self.lost: say(f'[RED] {x}')
            self.guard_check()
            return self.result
        except BuildError:
            self.guard_check()   # si el vigilante frenó, su motivo en español manda
            raise
        finally:
            self.stop_disk_guard()
            nsp.ALLOW_DAMAGED = was_allow_damaged
            self.drop_profile()   # the copy of the imported profile goes when the port is done

    def inputs(self):
        o = self.o
        say(f'game folder: {o.folder}' + (f' (game: {o.game.name})' if o.game else ''))
        self.app, self.fam = nsp.scan_nsps(o.folder, dumps.EXTS, o.keys, o.game)
        tid = f'{self.app:016X}'
        if not o.universal:
            self.sync_profile(tid)   # the player's imported profile into dm/games, before the profile is read (a copy of an older import would hide the newer one)
        # the build folder: where the port's own programs run and where the game is unpacked. On a phone it
        # cannot be next to the game (Android does not let an app run a program on the shared storage), so
        # NX2A_WORK points at the app's own folder.
        root = Path(os.environ.get('NX2A_WORK', '')).expanduser() if os.environ.get('NX2A_WORK') else o.folder
        self.work_root = root
        self.work = root / f'{tid}_build'
        self.start_disk_guard()   # piso de espacio vigilado desde el survey, no solo antes de extraer
        g, ap = (None, None) if o.universal else profiles.by_title(self.app)   # universal: the repository's profile is ignored on purpose
        self.provisional = False
        self.check_space()      # before the survey, which unpacks the game
        if o.universal:
            g, ap = self.universal_profile(tid)
        elif not (g and ap):
            what = f'no game profile for {tid}' if not g else f'{g.get("name", g.id)} ({g.id}) has a game profile but is not ported to Android yet (no android.tsv in {g.dir})'
            if not o.experimental: raise BuildError(f'{what}: --experimental tries it anyway (profiles: `porter profiles`)')
            g, ap = self.experimental_profile(g, tid)
        self.g, self.ap = g, ap
        # El nombre, ya: check_env_early() corre después de inputs() y antes
        # de extract() (que lee el NACP), y su fila del contenedor/KVPK sale
        # de data_dir(). Provisional: el del jugador, el que el survey leyó
        # del NACP (universal/experimental) o el del perfil; extract() lo
        # reemplaza por el definitivo, que es el que nombra la carpeta final.
        self.app_name = o.app_name or getattr(self, 'survey_name', '') or g.get('name', g.id)
        self.package = o.package or ap.package
        if not re.fullmatch(r'[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+', self.package): raise BuildError(f'not a package name: {self.package}')
        if o.universal:
            say(f'universal pack: {g.id} {g.get("name", "")} without a profile (constants deduced from the game files, in the pack\'s game.cfg; the one universal host)')
        else:
            say(f'game profile: {g.id} {g.get("name", "")} (Android: {ap.status}' + (f', tested on {ap.tested}' if ap.tested else '') + ')')
        if ap.vulkan_driver == 'turnip' and not o.vulkan_driver and not self.driver_system:   # android.tsv vulkan_driver turnip: the driver the profile was tested with
            lib = toolchain.find_turnip(self.cfg)
            if lib: o.vulkan_driver = lib.resolve(); say(f"the profile asks for Mesa's Turnip driver (vulkan_driver turnip): {lib} is packed (--vulkan-driver system: the device's driver)")
            else: say("[RED] the profile asks for Mesa's Turnip driver (vulkan_driver turnip), and none was found: the device's own driver is used. "
                      "Give one with --vulkan-driver <libvulkan_freedreno.so>, or porter config turnip <path>")
        builds, need = g.builds(), g.words('shader_versions')
        have = nsp.nsp_versions(self.fam, builds)
        self.derived, self.derived_mem, self.lost = '', '', []
        if self.provisional:   # the version the survey saw
            self.pkg_ver = o.version or g.get('package')
            if self.pkg_ver not in builds: raise BuildError(f'the version to pack must be one the provisional profile registers: {", ".join(builds)}')
        else:
            self.pkg_ver = o.version or max(have, key=nsp.vnum)
            if self.pkg_ver not in have: raise BuildError(f'the version to pack ({self.pkg_ver}) is not in the folder, which holds {", ".join(sorted(have, key=nsp.vnum))}')
            if self.pkg_ver not in builds: self.derived = f'{self.pkg_ver} is not a version game profile {g.id} registers ({", ".join(f"{v} {b["display"]}" for v, b in builds.items())})'
            elif not all(v in have for v in need): self.derived = f'the folder has no {", ".join(v for v in need if v not in have)}, whose files the profile\'s shader tables were made from'
            if self.derived: say(f'{self.derived}: packing {self.pkg_ver} from a profile derived from it')
        self.versions = [self.pkg_ver] if self.derived else need + ([self.pkg_ver] if self.pkg_ver not in need else [])
        self.have = have
        self.aw = self.work / 'android'; self.logs = self.work / 'logs'
        for d in (self.aw, self.logs, self.work / 'tmp'): d.mkdir(parents=True, exist_ok=True)
        # DM_GAME picks the profile for every tool; WORK keeps their temporary folders inside the build folder (the shader translator writes thousands of files)
        self.env.update(DM_GAME=g.id, DM_ROOT=str(self.work), WORK=str(self.work / 'tmp'))

    def _tidy_before_extract(self):
        """Antes de extraer (y antes de la cuenta de espacio): borrar los
        duplicados temporales seguros y adoptar el paquete anterior.

        La limpieza (pack_reuse.clean_safe_partials) libera lo que una
        corrida cortada dejó a medias —extract/*.partial, el paquete
        .partial, parciales de shaders/manifiesto— sin tocar guardados,
        contenedor ni checkpoint, así la cuenta de espacio juzga el disco
        real. La adopción sella el paquete anterior si verifica
        REUSE/HOST_ONLY y no tenía sello: si esta repreparación después
        falla (por espacio, por ejemplo), el juego sigue retomable sin
        re-portear. Todo best effort: nada de esto frena la preparación."""
        tid = self.g.id if getattr(self, 'g', None) is not None else \
            (f'{self.app:016X}' if getattr(self, 'app', None) else '')
        try:
            pack_root = self.pack_dir_root() if getattr(self.o, 'app', False) \
                else Path(self.o.out or self.o.folder or '.')
        except Exception:
            pack_root = None
        try:
            freed, removed = pack_reuse.clean_safe_partials(self.work, pack_root)
            if removed:
                say(f'limpieza: {len(removed)} temporal(es) seguro(s) borrado(s) antes de extraer '
                    f'({freed / 2**30:.2f} GB liberados); no se tocaron guardados, contenedor ni checkpoint')
        except Exception as e:
            say(f'[RED] limpieza de temporales no se pudo hacer ({e}); la preparación sigue')
        if not getattr(self.o, 'app', False) or not tid \
                or getattr(self, '_adopt_checked', False):
            return
        self._adopt_checked = True
        try:
            pack = pack_reuse.find_pack_dir(pack_root, tid)
            if pack is None:
                return
            runtimes = os.environ.get('NX2A_RUNTIMES', '').strip()
            runtime_dir = Path(runtimes) / tid.lower() if runtimes else None
            verdict, _problems, notes = pack_reuse.adopt_pack(
                pack, tid, runtime_dir,
                current_env_stamp=os.environ.get('NX2A_ENV_STAMP', ''))
            if any('paquete adoptado' in note for note in notes):
                say(f'persistencia: el paquete anterior ({pack.name}) verificaba sin sello y quedó '
                    'adoptado (preparacion.json); si esta repreparación falla, se retoma sin re-portear')
        except Exception as e:
            say(f'[RED] no se pudo adoptar el paquete anterior ({e}); la preparación sigue')

    def check_space(self):
        """Stop before extracting when the game folder's drive cannot hold the port: a build folder takes about 1 to 2 times the game files (NEO 7.0 GB of 6.8,
        Viractal 2.7 of 1.4), plus a 1 GB margin; an NSZ / XCZ counts as decompressed, and once more for its NSP while it is extracted.
        Only the picked game's files count (its base, its updates, its DLC): the folder may hold other games, which this port never reads.
        The pack is a copy of the game's files (Android's SELinux never lets an app link), so the port needs room for the build's files and for the pack.
        The app's mode copies no RomFS into the pack (the pack points at the build folder's own), so there the build's files are the only copy and the room is half.
        When the pack goes to another volume (the app may put it on the removable card), each volume is asked for its own share.
        What an earlier port left there discounts ONLY what replaces work of this preparation
        (pack_reuse.reusable_credit: a fresh complete extraction and the real reusable caches).
        The old account subtracted everything built, NXZR container included: with the raw
        extraction pruned, repreparing re-extracts the whole game ON TOP of the container that
        stays on disk, so crediting the container let the re-extraction eat the free space
        (Kimetsu: ~8.9 GB re-extracted over 6.25 GB free). With no fresh extraction the floor
        is the whole re-extraction plus the margin, whatever caches survive."""
        fam = self.fam
        self._tidy_before_extract()   # temporales seguros fuera y paquete anterior adoptado, antes de juzgar el disco
        # Modo Montaje Fase 5: a mounted game whose modules are already in cache (mount-cache.json
        # matching this dump) extracts nothing, so it must not demand a whole game's worth of free
        # disk to start; a gigabyte of margin for the pack and the caches is the honest ask.
        mount_dumps, _ = mount_request(getattr(self.o, 'mount_romfs', ''), fam)
        if mount_dumps and getattr(self.o, 'app', False) and getattr(self.o, 'universal', False) \
                and mount_cache.stamp_matches(mount_cache.read_stamp(self.work), mount_dumps, f'{self.app:016X}'):
            where = self.work
            while not where.exists() and where.parent != where: where = where.parent
            free = shutil.disk_usage(where).free
            if free < prep_guard.FLOOR_FREE_BYTES:
                raise BuildError(f'No hay espacio suficiente: la preparación montada reutiliza los módulos en caché '
                                 f'y necesita unos 1.5 GB libres; hay {free / 2**30:.1f} GB libres. '
                                 'Liberá espacio y volvé a preparar; no se borró nada de este juego.')
            say('Modo Montaje: modules in cache from the last mounted preparation; no extraction, no whole-game space check')
            return
        files = list(dict.fromkeys([fam['base'], *[p for _, p in fam['updates']], *[p for _, _, p in fam['dlc']]]))   # a merged dump is one file in several places: it counts once
        game, temp = sum(dumps.size(f) for f in files), sum(dumps.size(f) for f in files if dumps.compressed(f))
        dlc = sum(dumps.size(p) for _, _, p in fam['dlc'])
        # Crédito solo por lo reutilizable de verdad (extracción fresca
        # completa + cachés reales); el contenedor NXZR y el esqueleto de
        # la extracción podada no descuentan: quedan en disco durante la
        # re-extracción, no la reemplazan. La cuenta corre antes de
        # resolver el perfil, así que no conoce el marcador del RomFS ni
        # las versiones: una extracción cuenta fresca si ExeFS/main está y
        # el RomFS guarda algún archivo (un esqueleto podado, ninguno), y
        # la guarda precisa por versión y marcador es la de extract().
        credit, fresh, skeletons = pack_reuse.reusable_credit(self.work) \
            if self.work.is_dir() else (0, [], [])
        container = pack_reuse.container_present(self.work)
        # the work folder may not be there yet: the space is the one of the folder that will hold it
        where = self.work
        while not where.exists() and where.parent != where: where = where.parent
        margin = prep_guard.FLOOR_FREE_BYTES   # piso duro anti-congelamiento: nunca bajar de 1,5 GB libres
        copies = 1 if self.o.app else 2   # the app's pack holds no RomFS (it points at the build folder's own): one copy of the game's files, not two
        # Sin extracción fresca hay que re-extraer el juego entero encima
        # de lo que ya hay (contenedor y cachés incluidos): ese es el piso,
        # aunque las cachés reutilizables descuenten de la cuenta general.
        floor = 0 if fresh else game + temp
        if fresh:
            say(f'espacio: se descuentan {credit / 2**30:.1f} GB ya construidos y reutilizables '
                '(extracción completa y cachés); el contenedor NXZR no cuenta como extracción')
        elif skeletons or container:
            say('espacio: la extracción anterior fue podada y no cuenta como reutilizable '
                f'({"queda el contenedor NXZR" if container else "queda solo un esqueleto sin el marcador del RomFS"}); '
                'esta repreparación vuelve a extraer el juego entero')
        def space_error(need, free):
            if not fresh and (skeletons or container):
                queda = 'queda el contenedor NXZR, que no reemplaza la extracción' if container \
                    else 'queda solo un esqueleto sin el marcador del RomFS'
                return BuildError(
                    f'No hay espacio suficiente para repreparar este juego: la extracción anterior ya no está '
                    f'completa (fue podada y {queda}), así que hay que volver a extraer unos '
                    f'{(game + temp) / 2**30:.1f} GB y dejar 1.5 GB de margen: hacen falta unos '
                    f'{need / 2**30:.1f} GB libres y hay {free / 2**30:.1f} GB libres. '
                    'Liberá espacio (por ejemplo, borrá un juego preparado que ya no uses) y volvé a preparar; '
                    'no se borró nada de este juego ni tus guardados.')
            if not fresh:
                return BuildError(
                    f'No hay espacio suficiente para preparar este juego: hacen falta unos {need / 2**30:.1f} GB '
                    f'libres (extracción del juego + 1.5 GB de margen) y hay {free / 2**30:.1f} GB libres. '
                    'Liberá espacio y volvé a preparar.')
            return BuildError(
                f'No hay espacio suficiente: aunque lo ya construido y reutilizable se descuenta, hacen falta '
                f'unos {need / 2**30:.1f} GB libres y hay {free / 2**30:.1f} GB libres. '
                'Liberá espacio y volvé a preparar.')
        pack = None
        getter = getattr(self, 'pack_dir_root', None)   # the space check runs before the profile is known
        if getter is not None:
            try: pack = getter()
            except Exception: pack = None
        if pack is not None and volume_of(pack) not in (None, volume_of(where)):
            # the pack goes to another volume (the removable card): the build's files stay here, the pack's copy goes there
            need, free = max(0, game + temp - credit, floor) + margin, shutil.disk_usage(where).free
            if free < need: raise space_error(need, free)
            need, free = (dlc if self.o.app else game) + margin, shutil.disk_usage(pack).free
            if free < need: raise BuildError(f'No hay espacio suficiente para el paquete del juego en {pack}: '
                                             f'hacen falta unos {need / 2**30:.1f} GB libres y hay {free / 2**30:.1f} GB libres. '
                                             'Liberá espacio en esa memoria y volvé a preparar.')
            return
        need, free = max(0, copies * game + temp - credit, floor) + margin, shutil.disk_usage(where).free
        if free < need: raise space_error(need, free)

    def survey_graphics_on_disk(self, tid):
        """The survey's graphics API from the last run's extraction on disk (see survey_graphics): the survey folder the survey wrote, when it
        is still there — the build folder first (the phone runs the survey there), the game folder second (a desktop run). Best effort only:
        anything missing or unreadable means the API is not proven (None), never a guess and never a failure of the port."""
        for base in (self.work, self.o.folder):
            ex = base / f'{tid}_survey' / 'extract'
            if (ex / 'ExeFS' / 'main').is_file() and (ex / 'romfs_manifest.tsv').is_file():
                try: return survey_graphics(profile_guess.facts_of(ex / 'ExeFS', ex / 'romfs_manifest.tsv'))
                except Exception: return None
        return None

    def experimental_profile(self, g, tid):
        """A profile for a game not ported to Android, in <build folder>/profile/<id>/ (outside the repository): upstream's survey and provisional profile when the game has
        none (scripts/build_ipa_from_nsp.py survey / write_profile, dm/games/profile_guess.py), or a copy of its iOS profile; plus an android.tsv with status experimental.
        The automatic android.tsv also carries the graphics API when the survey proves it (vulkan | gl | nvn); without proof the row stays out and the file is otherwise
        exactly as before. A game brought up this way gets its profile into dm/games by hand (docs/ARCHITECTURE.md "Adding a game")"""
        pdir = self.work / 'profile'; d = pdir / tid
        graphics = None   # the survey's graphics API, when it proves one (written to the automatic android.tsv below)
        if g is None:
            if (d / 'game.tsv').is_file():
                nsp.require_64bit(self.o.folder / f'{tid}_survey/extract/ExeFS', f'{tid}')   # a provisional profile an older porter wrote for a 32-bit game (issue #161)
                say(f'no game profile for {tid}: reusing the provisional profile from the last run ({d}; delete it to survey again)')
                graphics = self.survey_graphics_on_disk(tid)
                # the last run's summary, when it wrote one: the player sees what the survey found without surveying again
                old = auto_profile.read_survey_summary(auto_profile.survey_dir(self.work, tid))
                if old is not None: say(auto_profile.summary_lines(old)[0] + ' (last run)')
            else:
                ups = [p for _, p in sorted(self.fam['updates'], key=lambda u: u[0] or 0)[-1:]]   # the survey reads the base game and the newest update
                m = self.unpack([self.fam['base'], *ups])
                fam = dict(self.fam, base=m[self.fam['base']], updates=[(v, m.get(p, p)) for v, p in self.fam['updates']])
                # the survey's scratch is in the port's own folder: the shared storage cannot run programs
                facts = nsp.survey(self.o.folder, self.app, fam, self.o.keys, NXNATIVE, PY, self.env, work_root=self.work)
                facts['survey'] = str(self.work / f'{tid}_survey/survey.md')
                self.survey_name = facts.get('name') or ''   # el nombre del NACP: el provisional de inputs(), antes de extract()
                nsp.write_profile(d, self.app, facts)
                graphics = survey_graphics(facts['F'])
                # Jugar sin portear (Fase 3): the survey's summary, visible in the progress the app reads and readable by the app
                # (survey_summary.json next to survey.md). The survey itself already says its notes; these lines only add the compact summary.
                summary = auto_profile.survey_summary(tid, facts, graphics, profile_guess.guess(facts['F']))
                auto_profile.write_survey_summary(tid, facts, summary)
                for line in auto_profile.summary_lines(summary): say(line)
                if (reason := auto_profile.no_graphics_reason(graphics)) is not None:
                    # No graphics API the host can drive: stop here, with the survey's reason and its report, instead of building a pack for a
                    # game that cannot run — a port that builds is not a port that plays. (The survey's own note says the same; the provisional
                    # profile and the summary stay on disk, so the app can show what the survey found.)
                    raise BuildError(f"{facts['name'] or tid}: {reason} (survey: {facts['survey']})")
            self.provisional = True
            say('[RED] provisional game profile: values guessed from the survey, the game may not start')
        elif not (d / 'game.tsv').is_file() or (g.dir / 'game.tsv').stat().st_mtime > (d / 'game.tsv').stat().st_mtime:   # the iOS profile as it is now
            nsp.rmtree(d); shutil.copytree(g.dir, d, ignore=shutil.ignore_patterns('patches.py', '__pycache__'))   # patches.py stays in dm/games, where patch_nso.py finds it (the imported profile's copy is there: sync_profile)
        if g is not None:
            # the copied iOS profile proves a graphics API only if it declares one in game.tsv (no repo profile does: game.tsv never carries one)
            graphics = g.get('graphics', '') or None
            if graphics not in android_profile.GRAPHICS: graphics = None
        if not (d / 'android.tsv').is_file():
            text = (f'# Written by porter for an experimental port: the game has not been brought up on Android\nstatus\texperimental\n'
                    f'package\torg.nx2a.t{tid.lower()}\norientation\tlandscape\n')
            if graphics: text += f'graphics\t{graphics}\n'   # the survey proved the game's own graphics API; without proof the row stays out, never a guess
            (d / 'android.tsv').write_text(text, encoding='utf-8')
        self.use_profile_dir(pdir, first=True)
        g = game.load(tid)
        return g, android_profile.AndroidProfile(g)

    def universal_profile(self, tid):
        """The universal layer's deductions (Fase 1): the survey reads the game files and profile_guess deduces the modules,
        the memory partition and the engine presets, exactly as the experimental port's provisional profile -- but nothing is
        kept or reused: the scratch profile under <build folder>/universal/ is made again from the files on every run, only
        so the extraction and rewrite tools have the deductions in the form they read. What travels is the pack's game.cfg
        (porter/universal.py, written in data()) and the one universal host (host()); no profile goes into the pack.
        A game whose main proves Vulkan stops here with the reason (the host replays NVN and OpenGL ES only), unless the
        player turned the Fase 4 passthrough probe on for it (DM_VK_PASSTHROUGH=1); a game that
        proves no graphics API goes on: loading it and reading in the log what it asks for is the point of this phase."""
        pdir = self.work / 'universal'; d = pdir / tid
        nsp.rmtree(pdir)   # deductions are made again from the files: a kept scratch would be a profile by another name
        ups = [p for _, p in sorted(self.fam['updates'], key=lambda u: u[0] or 0)[-1:]]   # the survey reads the base game and the newest update
        m = self.unpack([self.fam['base'], *ups])
        fam = dict(self.fam, base=m[self.fam['base']], updates=[(v, m.get(p, p)) for v, p in self.fam['updates']])
        facts = nsp.survey(self.o.folder, self.app, fam, self.o.keys, NXNATIVE, PY, self.env, work_root=self.work)
        facts['survey'] = str(self.work / f'{tid}_survey/survey.md')
        self.survey_name = facts.get('name') or ''   # el nombre del NACP: el provisional de inputs(), antes de extract()
        nsp.write_profile(d, self.app, facts)
        graphics = survey_graphics(facts['F'])
        summary = auto_profile.survey_summary(tid, facts, graphics, profile_guess.guess(facts['F']))
        auto_profile.write_survey_summary(tid, facts, summary)
        for line in auto_profile.summary_lines(summary): say(line)
        self.universal_graphics = graphics
        self.universal_heap_api = profile_guess.HEAP_API in facts['F'].get('mods', {}).get('main', {}).get('imports', ())   # the game sets a heap: game.cfg sizes its region (porter/universal.py, Fase 2)
        # KYVREN 1.2 Fase 4: the adjustments load before the Vulkan refusal, so a per-game DM_VK_PASSTHROUGH=1
        # exception line (default off, porter/universal.py vk_passthrough_wanted) can lift it for the experimental
        # probe. Without the line the refusal is word for word the one from before Fase 4.
        self.universal_learn_load(tid, facts)
        self.universal_adjustments_load(tid, d)
        self.vk_passthrough = graphics == 'vulkan' and universal.vk_passthrough_wanted(self.universal_adjustments)
        if graphics == 'vulkan' and not self.vk_passthrough:
            raise BuildError(f"{facts['name'] or tid} renders with Vulkan: the universal host replays NVN and OpenGL ES only so far "
                             f'(survey: {facts["survey"]})')
        if self.vk_passthrough:
            say('[RED] Vulkan nativo con el passthrough experimental prendido (DM_VK_PASSTHROUGH=1): el paquete se hace '
                'y las llamadas Vulkan del juego van al driver del teléfono. Es una sonda, no soporte: sin overlay ni '
                'menú de pausa, driver del sistema solamente, y cada fallo queda con su motivo en el registro')
        if graphics is None:
            say(f"[RED] {auto_profile.NO_GRAPHICS_REASON}: the universal pack is still made, so the run log shows how far the game "
                f'loads and what it asks for (survey: {facts["survey"]})')
        text = (f'# Written by porter for a universal pack: no profile, the constants are deduced from the game files\nstatus\texperimental\n'
                f'package\torg.nx2a.t{tid.lower()}\norientation\tlandscape\n')
        if graphics: text += f'graphics\t{graphics}\n'
        (d / 'android.tsv').write_text(text, encoding='utf-8')
        self.provisional = True   # the rewrite refines the deductions (provisional_prep), as the experimental port's
        self.use_profile_dir(pdir, first=True)
        g = game.load(tid)
        return g, android_profile.AndroidProfile(g)

    def universal_learn_load(self, tid, facts):
        """Sistema Dual Fase 2: el perfil probado de este título+build, si lo
        hay, enseña a la preparación universal (porter/universal_learn.py).
        El perfil sale del árbol (dm/games, escritorio) o de la capa que el
        jugador importó (teléfono: la app no lleva perfiles); si aprende, el
        importado se copia a dm/games como en la ruta clásica, para que el
        rewriter (patch_nso.py, DM_GAME ya nombra el título) aplique sus
        MATCH_* y sus parches por build ID por el camino de siempre. Si el
        jugador lo apagó, no se copia nada y el rewriter recibe
        DM_UNIVERSAL_LEARN=0 para saltar también los parches que el árbol
        tenga. Sin perfil no cambia nada."""
        self.learned = None
        self.learn_applies = False
        self.learn_stamp_fp = ''
        self.learn_choice = None
        module_builds = {m: f.get('bid', '') for m, f in facts['F'].get('mods', {}).items()}
        profile_dir = DM / 'games' / tid
        if not (profile_dir / 'game.tsv').is_file():
            profile_dir = profiles_layer.layer_profile(tid)
        try:
            learned = universal_learn.load(profile_dir, tid, module_builds)
        except OSError as e:
            say(f'[RED] no pude leer el perfil de {tid} para aprender de él ({e}): la preparación universal sigue sin perfil')
            learned = None
        pack_choice = universal_learn.find_pack_choice(
            self.pack_dir_root() if self.o.app else self.o.out, tid)
        choice = getattr(self.o, 'universal_learn', None)
        self.learn_choice = choice if choice is not None else pack_choice
        applies, why = universal_learn.decide(choice, pack_choice, learned)
        # Aviso de versión sin los arreglos del perfil (Ori base 1.0.0 sin
        # la actualización 1.2.1): en español y antes de preparar, no
        # pantalla negra después. La actualización en la misma carpeta se
        # asocia sola al repreparar (la familia ya se agrupa en scan_nsps).
        warning = universal_learn.missing_main_patch_warning(
            profile_dir, tid, module_builds)
        if warning:
            say(f'[RED] {warning}')
        self.learned, self.learn_applies = learned, applies
        self.learn_stamp_fp = universal_learn.stamp_fingerprint(learned, applies)
        if learned is not None:
            self.env['DM_UNIVERSAL_LEARN'] = '1' if applies else '0'
            say(f'universal: {why}' if applies else f'universal: no aprendo del perfil {learned.name} ({tid}): {why}')
        if applies:
            self.sync_profile(tid)   # el importado a dm/games: patch_nso.py solo busca patches.py ahí
        # Sistema Dual Fase 4: las fuentes/datos del sistema salen del
        # firmware que el jugador volcó de su propia consola (asistente en
        # KYVREN, --firmware): extract_sysdata los saca al paquete y el host
        # los monta (DM_SYSDATA). Nunca se descarga firmware. Sin firmware,
        # se dice qué falta y el juego sigue con el sustituto del host.
        self.sysdata_ids = universal_learn.sysdata_wanted(
            tid, learned, applies, bool(getattr(self.o, 'firmware', None)))
        known = universal_learn.KNOWN_SYSDATA.get(tid, ())
        wanted_any = (learned.sysdata if (applies and learned is not None
                                           and learned.sysdata) else known)
        if wanted_any and not self.sysdata_ids:
            say(f'[RED] {tid} necesita las fuentes del sistema de tu propia consola '
                f'({", ".join(f"{t:016x}" for t in wanted_any)}): importá el firmware '
                'volcado de tu consola en Configuración de KYVREN y volvé a preparar; '
                'sin eso el juego puede fallar al arrancar. KYVREN nunca descarga firmware')
        elif self.sysdata_ids:
            say(f'firmware propio: extraigo {len(self.sysdata_ids)} datos del sistema '
                f'({", ".join(f"{t:016x}" for t in self.sysdata_ids)}) de tu volcado')

    def universal_adjustments_load(self, tid, scratch):
        """Fase 5: the one-line exceptions this game proved it needs (porter/universal_exceptions.tsv) plus the
        recovery lines its earlier failed runs earned (<build folder>/universal-recovery.tsv, written by
        pull_captures from the previous pack's log). Loaded here, before the rewrite, so an online-SDK line keeps
        the game's SDK NRO in the pack; applied in data() over the deductions and said out loud, never silently.
        A broken exceptions table stops the pack early with the line named (a porter bug the tests also catch); a
        broken recovery file only loses the recovery ([RED] and the pack goes on: local state must not block)."""
        try:
            adjustments = universal.exceptions_for(tid)
        except (OSError, ValueError) as e:
            raise BuildError(f'the universal exceptions table is broken: {e}') from e
        shipped_count = len(adjustments)
        shipped_keys = [(a.kind, a.key) for a in adjustments]
        self.universal_recovery_file = self.work / 'universal-recovery.tsv'
        self.universal_recovery_seen = set()
        try:
            recorded, self.universal_recovery_seen = universal.parse_recovery(
                self.universal_recovery_file.read_text(encoding='utf-8'))
            adjustments += [a for a in recorded if a.title_id == tid]
        except FileNotFoundError:
            pass
        except (OSError, ValueError) as e:
            say(f'[RED] recovery lines not read ({self.universal_recovery_file}: {e}): this pack carries none of them')
        if getattr(self, 'learn_applies', False) and self.learned is not None:
            # Fase 2: lo aprendido va primero; excepción y recuperación van
            # después y ganan en apply_adjustments (usuario > excepción >
            # perfil > default universal).
            adjustments = list(self.learned.adjustments) + adjustments
        # Sistema Dual Fase 5: las líneas que el jugador aprobó en la
        # tarjeta de diagnóstico (propuesta del asistente, regla conocida
        # o su mano), guardadas en el paquete anterior. Van últimas: el
        # usuario gana. Se validan otra vez aquí —formato, tope compartido
        # con la tabla y, para env, alcance profile en settings.tsv— y
        # una línea mala se cae con su motivo, sin frenar el paquete: es
        # estado local, como la recuperación.
        self.universal_user = []
        user_text, _user_pack = universal.find_user_exceptions(
            self.pack_dir_root() if self.o.app else self.o.out, tid)
        if user_text:
            user_lines, user_errors = universal.parse_user_exceptions(
                user_text, tid, already=shipped_count, already_keys=shipped_keys)
            for error in user_errors:
                say(f'[RED] línea aprobada por el jugador no aplicada: {error}')
            for adj in user_lines:
                if adj.kind == 'env':
                    bad = settings_registry.check_env([adj.value], ('profile',), 'user exception ')
                    if bad:
                        say(f'[RED] línea aprobada por el jugador no aplicada: {"; ".join(bad)}')
                        continue
                self.universal_user.append(adj)
            adjustments = adjustments + self.universal_user
        self.universal_user_fp = universal.user_exceptions_fingerprint(self.universal_user)
        self.universal_adjustments = adjustments
        for adj in adjustments:
            say(f'universal {adj.describe()}')
        if any(a.kind == 'sdk' for a in adjustments):
            game_tsv = scratch / 'game.tsv'
            if not any(line.startswith('online_sdk\t') for line in game_tsv.read_text(encoding='utf-8').splitlines()):
                with game_tsv.open('a', encoding='utf-8') as f:
                    f.write('# universal exception/recovery: the game needs its own online SDK\nonline_sdk\t1\n')

    def universal_env(self):
        """The env.txt rows every universal pack carries: Fase 4's movie fast path plus the Fase 5 exception and
        recovery rows (a later row for the same switch replaces the earlier, never two rows)."""
        _, env, _, _ = universal.apply_adjustments({}, getattr(self, 'universal_adjustments', []))
        rows = list(universal.ENV_ROWS)
        if getattr(self, 'learned', None) is not None:
            # Fase 2: el pack dice si aprendió del perfil; el host lo nombra
            # en el registro y apagarlo aquí vale desde la próxima preparación.
            rows.append(f"DM_UNIVERSAL_LEARN={1 if self.learn_applies else 0}")
        for row in env:
            rows = [r for r in rows if r.split('=', 1)[0] != row.split('=', 1)[0]] + [row]
        return rows

    def extract(self):
        o, g = self.o, self.g
        self._tidy_before_extract()   # temporales seguros fuera antes de extraer (la adopción ya se hizo en check_space)
        # Modo Montaje Fase 5: with the modules in cache and the same dump, nothing is extracted
        # again -- the ExeFS, the rewritten modules and the shader package of the last mounted
        # preparation are reused (the survey already re-read the modules only, no RomFS files).
        self.mount_light = None
        mount_dumps, _ = mount_request(getattr(o, 'mount_romfs', ''), self.fam)
        if mount_dumps and o.app and o.universal and not o.alias_headroom:
            self.mount_light = mount_light_stamp(self.work, mount_dumps, g.id, self.pkg_ver)
            if self.mount_light and self.mount_light.get('learn_fingerprint', '') != getattr(self, 'learn_stamp_fp', ''):
                # Sistema Dual Fase 2: los módulos en caché se reescribieron
                # con otro aprendizaje (perfil cambiado, recién aprendido o
                # apagado): reusarlos dejaría parches viejos o perdería los
                # nuevos. Una preparación completa y el sello nuevo manda.
                say('Modo Montaje: el perfil del que aprende la preparación cambió desde los módulos en caché; esta preparación es completa, para reescribir los módulos con el aprendizaje de hoy')
                self.mount_light = None
            if self.mount_light and self.mount_light.get('user_fingerprint', '') != getattr(self, 'universal_user_fp', ''):
                # Sistema Dual Fase 5: las líneas aprobadas por el jugador
                # cambiaron desde los módulos en caché (una sdk conserva su
                # NRO solo si los módulos se reescriben): una preparación
                # completa y el sello nuevo manda.
                say('Modo Montaje: las excepciones aprobadas por el jugador cambiaron desde los módulos en caché; esta preparación es completa, para aplicarlas enteras')
                self.mount_light = None
            if self.mount_light and not universal_learn.sysdata_stamp_matches(
                    self.mount_light, getattr(self, 'sysdata_ids', ())):
                # Sistema Dual Fase 4: el firmware apareció, cambió o se
                # quitó desde los módulos en caché: una preparación completa
                # extrae (o deja de llevar) las fuentes del sistema.
                say('Modo Montaje: el firmware propio cambió desde los módulos en caché; esta preparación es completa, para extraer las fuentes del sistema de tu volcado')
                self.mount_light = None
            if self.mount_light and 'fps_build' not in self.mount_light and self.fps_wanted():
                # Sistema Dual Fase 1: the cached modules predate the automatic FPSLocker lift, so
                # nobody recorded whether they carry its MASTER_WRITE cuts. Reusing them could apply
                # half a config (the memory writes without the code cuts); one full preparation
                # applies it whole and stamps what it did, and light preparations resume after it.
                say('Modo Montaje: the modules in cache predate the automatic 60 fps lift; this preparation is a full one, so its code cuts are applied whole (later mounted preparations reuse the cache again)')
                self.mount_light = None
        if self.mount_light:
            stamp = self.mount_light
            game = self.work / 'extract' / self.pkg_ver
            self.dirs = {self.pkg_ver: game}
            self.game = self.base = game
            self.aoc = self.work / 'aoc' if stamp.get('aoc') and not stamp.get('aoc_mounted') else None
            self.sysdata = self.work / 'sysdata' if stamp.get('sysdata') else None
            self.app_name = o.app_name or stamp.get('app_name') or g.get('name', g.id)
            self.display = stamp.get('display') or '1.0'
            self.languages = stamp.get('languages') or ()
            self.lang = stamp.get('lang') or 'en-US'
            PROG.stage(f'extract {self.pkg_ver}')
            say(f'Modo Montaje: reusing the modules in cache ({game}); the RomFS is read from the original dump, nothing extracted')
            PROG.end('modules in cache, reused')
            say(f'app: {self.app_name} {self.display} ({self.package}), game language {self.lang}')
            return
        picks = nsp.pick_nsps(self.fam, self.have, self.versions)
        ex = self.work / 'extract'; ex.mkdir(parents=True, exist_ok=True)
        # La guarda de espacio juzga la frescura real de cada versión
        # (ExeFS/main + marcador del RomFS: la prueba de reuso de
        # nsp.extract), no que la carpeta extract/<v> exista: tras podar
        # la extracción cruda queda el esqueleto, la guarda vieja se
        # saltaba por existencia y la re-extracción entera se comía el
        # espacio libre sin haberlo exigido (Kimetsu). Solo las versiones
        # no frescas cuentan, más el DLC si no se reutiliza, más 1 GB de
        # margen: la misma cuenta que check_space, acá precisa por
        # versión y marcador, y después del survey que también ocupó.
        fresh = lambda v: pack_reuse.extraction_fresh(ex / v, g.get('romfs_marker'))
        missing = [v for v in self.versions if not fresh(v)]
        zdlc = [p for _, _, p in self.fam['dlc'] if dumps.compressed(p)]
        # extract_aoc keys its reuse on the names, sizes and times of the NSPs it reads, decompressed ones here: with NSZ / XCZ DLC, porter keys it on those files instead
        dkey = nsp.fingerprint(sorted((t, p.name, p.stat().st_size, p.stat().st_mtime_ns) for t, _, p in self.fam['dlc']),
                               ('files', [NXNATIVE / 'dm/tools/nx_extract' / f for f in ('Program.cs', 'nx_extract.csproj')]))
        dkf = self.work / 'aoc.dumps.key'
        dlc_reused = bool(zdlc) and (self.work / 'aoc').is_dir() and nsp.reused(dkf, dkey) is not None
        if missing:
            counted = {p for v in missing for p in picks[v] if p}
            need = sum(dumps.size(p) * (2 if dumps.compressed(p) else 1) for p in counted)
            try: aoc_present = (self.work / 'aoc').is_dir() and any((self.work / 'aoc').iterdir())
            except OSError: aoc_present = False
            if not dlc_reused and not (aoc_present and not zdlc):
                # El DLC también se extrae (salvo el volcado fusionado,
                # cuyo archivo ya contó como base, y salvo el aoc/ ya
                # extraído que extract_aoc reutiliza): su espacio se
                # exige acá.
                need += sum(dumps.size(p) * (2 if dumps.compressed(p) else 1)
                            for p in {p for _, _, p in self.fam['dlc']}
                            if p not in counted and p != self.fam['base'])
            need += prep_guard.FLOOR_FREE_BYTES   # margen de trabajo, el mismo piso de 1,5 GB de check_space
            free = shutil.disk_usage(self.work).free
            if free < need:
                skeleton = any((ex / v).exists() for v in missing)
                container = pack_reuse.container_present(self.work)
                porque = (' La carpeta de extracción anterior es solo un esqueleto sin el marcador del RomFS '
                          '(la extracción cruda fue podada), así que no cuenta como reutilizable'
                          + (' y el contenedor NXZR tampoco reemplaza la extracción.' if container else '.')
                          ) if skeleton else ''
                raise BuildError(
                    f'No hay espacio suficiente para extraer {", ".join(missing)}: hacen falta unos '
                    f'{need / 2**30:.1f} GB libres (re-extracción + 1.5 GB de margen) y hay '
                    f'{free / 2**30:.1f} GB libres.{porque} Liberá espacio (por ejemplo, borrá un juego '
                    'preparado que ya no uses) y volvé a preparar; no se borró el juego preparado ni tus guardados.')
        # NSZ / XCZ: only what a stage will read is decompressed, all in one stage before nx_extract runs (a version nsp.extract reuses reads nothing)
        m = self.unpack([p for v in self.versions if not fresh(v) for p in picks[v] if p] + ([] if dlc_reused else zdlc)
                        + ([self.fam['base']] if not dlc_reused and self.fam['base'] in zdlc else []))   # the merged dump is its DLC's source: extract_aoc compares its paths against the base's, so the base is decompressed too — even when every version's extraction is reused
        picks = {v: tuple(m.get(p, p) if p else None for p in bu) for v, bu in picks.items()}
        PROG.stage('build nx_extract')
        nx = nsp.build_nx_extract(NXNATIVE, self.work, self.logs, self.env)
        PROG.end()
        self.dirs = {ver: nsp.extract(nx, o.keys, ex, ver, *picks[ver], None, self.logs, g) for ver in self.versions}
        for d in self.dirs.values(): nsp.require_64bit(d / 'ExeFS', f'{g.get("name", g.id)} ({g.id})')
        bad = [] if self.derived else [f'{v}: {x}' for v in self.versions for x in nsp.build_mismatch(self.dirs[v], v, g)]
        if bad and self.provisional: raise BuildError(f'not the builds the provisional profile registers: {"; ".join(bad)}')
        if bad:
            self.derived = f'not the builds game profile {g.id} registers: {"; ".join(bad)}'
            say(f'{self.derived}: packing {self.pkg_ver} from a profile derived from it')
            self.versions, self.dirs = [self.pkg_ver], {self.pkg_ver: self.dirs[self.pkg_ver]}
        self.game = self.dirs[self.pkg_ver]
        nsp.rmtree(self.work / 'profile-mem')   # an earlier run's --alias-headroom copy (mem_profile)
        if self.derived:   # the derived profile (android.tsv included) goes into the build folder, and every tool takes it first
            pdir = self.work / 'profile-derived'   # not profile/: an experimental port's copy there is the profile it derives from
            disp = nsp.derive_profile(g, pdir / g.id, self.pkg_ver, self.game, g.words('modules'))
            # automatic headroom only for another build: a registered one, derived because the folder lacks a shader version, keeps the layout it was tested with
            other = self.pkg_ver not in g.builds() or bool(nsp.build_mismatch(self.game, self.pkg_ver, g))
            gb = self.o.alias_headroom if self.o.alias_headroom is not None else (ALIAS_HEADROOM >> 30 if other else 0)
            if grown := alias_headroom(pdir / g.id / 'game.tsv', gb):
                self.derived_mem = f'its alias region has {gb} GB of headroom over the tested build\'s (mem_alias {grown[0]:#x} → {grown[1]:#x}); {ALIAS_HINT}'
                say(f'derived game profile: {self.derived_mem}' + ('' if self.o.alias_headroom is None else ' (--alias-headroom)'))
            self.use_profile_dir(pdir, first=True)
            self.g = game.load(g.id); self.ap = android_profile.AndroidProfile(self.g)
            say(f'derived game profile for {self.pkg_ver} ({disp}): {self.g.dir}')
            self.lost = lost_patches(g.builds(), self.game / 'ExeFS', g.words('modules'))
            for x in self.lost:
                say(f'[RED] {x}: the port may fail where they are needed; register them for this build (dm/tools/nso_fnmap.py carries addresses over) or port a version the '
                    f'profile registers')
        else: self.mem_profile()
        if dlc_reused:
            PROG.stage('extract DLC'); self.aoc = self.work / 'aoc'; PROG.end(f'{len(self.fam["dlc"])} DLC, reused (inputs unchanged)')
        else:
            self.aoc = nsp.extract_aoc(nx, o.keys, NXNATIVE, self.work, self.app,
                                       dict(self.fam, base=m.get(self.fam['base'], self.fam['base']),   # with compressed DLC, extract_aoc tells a merged dump from a DLC NSP by comparing its paths against the base's: hand it the decompressed ones
                                           dlc=[(t, v, m.get(p, p)) for t, v, p in self.fam['dlc']]), self.logs)
            if zdlc: dkf.write_text(f'{dkey}\n')
            else: nsp.rmtree(dkf)
        self.sysdata = self.extract_sysdata(nx)
        self.drop_unpacked()   # everything that reads them has run, and the shader stages that follow need the room
        self.base = next((self.dirs[v] for v in self.versions if picks[v][1] is None), self.dirs[self.versions[0]])
        self.app_name = o.app_name or nacp.name(self.base / 'control.nacp') or self.g.get('name', self.g.id)
        self.display = nacp.version(self.game / 'control.nacp') or nacp.version(self.base / 'control.nacp') or '1.0'
        lang_in = o.language or self.cfg.get('language')
        self.languages = nacp.languages(self.game / 'control.nacp') or nacp.languages(self.base / 'control.nacp')
        if lang_in and lang_in.strip().lower() == 'system':
            self.lang = 'system'   # the pack lists the game's languages (DM_LANG_SUPPORTED) and the front picks one at launch (the device's locale)
        else:
            want = nsp.language_code(lang_in) if lang_in else 'en-US'
            if not want: raise BuildError(f'unknown game language {lang_in!r}')
            self.lang = nsp.game_language(want, bool(lang_in), self.languages)
        say(f'app: {self.app_name} {self.display} ({self.package}), game language {self.lang}')

    def mem_profile(self):
        """The player's --alias-headroom on a version the profile was brought up on (or a provisional or experimental profile): a copy of the profile in
        <build folder>/profile-mem/ with the bigger guest block, which every tool takes first. patches.py stays in dm/games, where patch_nso.py finds it (the imported
        profile's copy is there: sync_profile). extract() removes
        an earlier run's copy before it, so the build folder keeps none without the option"""
        pdir = self.work / 'profile-mem'
        if not self.o.alias_headroom: return
        d = pdir / self.g.id; shutil.copytree(self.g.dir, d, ignore=shutil.ignore_patterns('patches.py', '__pycache__'))
        grown = alias_headroom(d / 'game.tsv', self.o.alias_headroom)
        if not grown:
            nsp.rmtree(pdir); say(f'--alias-headroom {self.o.alias_headroom}: {self.g.get("name", self.g.id)} declares no virtual address memory (sys_resource): its layout stays as it is'); return
        self.use_profile_dir(pdir, first=True)
        self.g = game.load(self.g.id); self.ap = android_profile.AndroidProfile(self.g)
        say(f'alias region: mem_alias {grown[0]:#x} → {grown[1]:#x} (+{self.o.alias_headroom} GB, --alias-headroom): {self.g.dir}')

    def fps_wanted(self):
        """Whether this preparation lifts the frame limit (porter/fps_auto.py decide):
        the player's explicit off -- --no-fps-auto, or fps_target=0/30 in the
        previous pack's settings.txt -- always wins over the automatic choice."""
        pack_target = fps_auto.pack_fps_target(self.data_dir()) if getattr(self, 'app_name', None) else None
        apply, _why = fps_auto.decide(bool(getattr(self.o, 'universal', False)), bool(self.o.fps60),
                                      getattr(self.o, 'fps_auto', None), pack_target)
        return apply

    def driver_auto_row(self):
        """Sistema Dual Fase 1: the pack's auto-driver request (porter/driver_rules.tsv),
        or None. Universal packs only -- a classic pack's profile already states its
        driver, and a driver the player named (--vulkan-driver, system included) is
        theirs. The app acts on the row at launch and a manual DM_VK_DRIVER row in
        the pack always wins over it (domain/drivers/AutoDriver.kt)."""
        if not getattr(self.o, 'universal', False) or self.o.vulkan_driver or getattr(self, 'driver_system', False):
            return None
        if any(getattr(a, 'kind', None) == 'driver' for a in getattr(self, 'universal_adjustments', [])):
            say('auto-driver: apagado para este juego (driver seguro aprendido de un crash antes de '
                'presentar); manda el del sistema o el manual tuyo')
            return None
        try:
            rule = driver_rules.rule_for(self.g.id, fps_auto.main_build_id(self.game / 'ExeFS/main'))
        except (OSError, ValueError) as e:
            raise BuildError(f'the driver rules table is broken: {e}') from e
        if rule is None:
            return None
        say(f'auto-driver: {rule.driver} for this game ({rule.reason}); the app selects it on Adreno at launch, and a driver picked by hand always wins')
        return driver_rules.env_row(rule)

    def fps_unlock(self):
        # Sistema Dual Fase 1: a universal pack lifts the game's own frame limit
        # automatically, from the FPSLocker-Warehouse config of the exact main
        # build (the pipeline's fps_unlock: fetch, cache by build in
        # <build folder>/android/fpslock/, convert whole or refuse whole). The
        # scratch profile states no fps_ceiling/fps_target, so the pipeline goes
        # straight to the warehouse; the player's explicit off wins (fps_wanted).
        self.driver_auto = self.driver_auto_row()
        pack_target = fps_auto.pack_fps_target(self.data_dir()) if getattr(self, 'app_name', None) else None
        self.pack_fps_target = pack_target   # data() writes it back: the pack is rebuilt whole, the player's choice is not
        apply, why = fps_auto.decide(bool(getattr(self.o, 'universal', False)), bool(self.o.fps60),
                                     getattr(self.o, 'fps_auto', None), pack_target)
        if not apply:
            self.fps_env, self.fps_files = [], {}
            self.env.pop('DM_PATCHES_EXTRA', None)
            if self.o.universal or self.o.fps60:
                say(f'60 fps: not applied ({why}); the game runs at its own rate')
            return
        if self.o.universal:
            say(f'60 fps: {why}')
            learned = getattr(self, 'learned', None) if getattr(self, 'learn_applies', False) else None
            exception_cap = any(a.source != 'profile' and a.kind == 'cfg' and a.key == 'fps_target'
                                for a in getattr(self, 'universal_adjustments', []))
            if learned is not None and not exception_cap and (learned.fps_ceiling or learned.fps_target):
                # Fase 2: el cap que el perfil ya conoce manda sobre buscar
                # en el warehouse, como en la ruta clásica (pipeline
                # fps_unlock): techo de 30 levantado o fps_target a 60.
                self.fps_env = ['DM_FPS_CEILING=0'] if learned.fps_ceiling else ['DM_FPS_TARGET=60']
                self.fps_files = {}
                self.env.pop('DM_PATCHES_EXTRA', None)
                self.fps_build, self.fps_cuts = '', False
                say(f'60 fps: el cap del perfil {learned.name} ({"fps_ceiling" if learned.fps_ceiling else "fps_target"}), a 60; no busco en FPSLocker-Warehouse')
                return
        was_fps60 = self.o.fps60
        self.o.fps60 = True   # the pipeline's stage, reused whole; the choice was made above
        try:
            super().fps_unlock()
        finally:
            self.o.fps60 = was_fps60
        if self.o.app and self.fps_env:
            # The pipeline names the classic install's folder; the app's pack lives
            # in its own ports folder and the host fopen()s the row as written.
            self.fps_env = fps_auto.env_rows_for_pack(self.fps_env, self.data_dir())
        # What the mount stamp records (data()): the build whose config was applied
        # and whether it carried code cuts, so a later light preparation knows the
        # cached rewritten modules already hold them.
        self.fps_build = fps_auto.main_build_id(self.game / 'ExeFS/main') if self.fps_env else ''
        self.fps_cuts = bool(self.env.get('DM_PATCHES_EXTRA'))

    def check_graphics(self):
        """Check graphics support and device requirements for shader preparation before rewriting or compiling."""
        self._arm_ue_probe_cache()
        if getattr(self, 'mount_light', None):
            # Fase 5: the graphics verdict of the last mounted preparation (build_sources walked
            # the RomFS then; it is pruned now and the same dump cannot change the answer).
            self.gl = bool(self.mount_light.get('gl'))
            self.oodle_why = self.ue_why = self.uel_why = self.glslc_why = ''; self.ue_no_game_decoder = False
            say(f"Modo Montaje: graphics from the modules-in-cache stamp ({'OpenGL ES' if self.gl else 'NVN'}); the RomFS was not walked again")
            return
        if getattr(getattr(self, 'o', None), 'universal', False):
            # Fase 3: the shader stage follows (shaders() below), discovering the shaders in the game's own files with
            # the split's general readers and translating them with no profile table. The steps that boot the game to
            # decode or compile shaders (the game's own Oodle decoder, its own GLSLC) are not run for a universal pack:
            # they lean on the tested build's profile patches, which a universal pack does not have. Shaders kept only
            # in those forms are not discovered here; the host captures each one at its first use and the next
            # universal pack translates the captures (porter/universal.py merge_captures). None of that stops the pack:
            # a universal pack is made anyway and the run log says what is missing. Vulkan was already refused in
            # universal_profile, from the survey, unless the Fase 4 passthrough probe is on for this game.
            src = profile_guess.build_sources(self.game / 'ExeFS', self.game / 'RomFS', self.g.words('modules'), progress=self.ue_progress)
            gfx = src['graphics'][0]
            self.gl = gfx == 'gl'
            self.oodle_why = self.ue_why = self.uel_why = self.glslc_why = ''; self.ue_no_game_decoder = False
            if self.gl: say(f"{self.app_name} renders with OpenGL ({src['graphics'][1]}): the Android host hands its GL calls to the device's OpenGL ES driver")
            elif getattr(self, 'vk_passthrough', False): say(f'{self.app_name} renders with native Vulkan: the experimental passthrough hands its calls to the device driver (DM_VK_PASSTHROUGH=1); its SPIR-V needs no translation bundle')
            elif getattr(self, 'universal_graphics', None) == 'nvn': say(f'{self.app_name} renders with NVN: the universal host replays it, and its shaders are discovered in its own files and translated into the pack (no profile table)')
            else: say(f'[RED] {self.app_name}: the graphics API is not proven ({src["graphics"][1]}); the game loads anyway, its shaders are still discovered and translated if the split finds them, and the run log says what it asks for')
            if not self.gl and not getattr(self, 'vk_passthrough', False):
                # KYVREN (Kimetsu 0100309016E7A000): the UE decode is the one boot-the-game step that often
                # needs no game at all -- a UE4 IoStore/pak library whose blocks and shaders are stored, zlib
                # or LZ4 decodes whole in uepak.py. A universal pack now tries that decode with NO game
                # decoder (device_ue, ue_no_game_decoder): if a stream really is Oodle it stops there, in
                # Spanish, and the captures path below is exactly what it was. The other steps still boot
                # the game and stay off. KYVREN_UE_UNIVERSAL=0 restores the old behaviour whole.
                if src['ue_decode'][0] and kyvren_switch('KYVREN_UE_UNIVERSAL'):
                    self.ue_why = src['ue_decode'][1]
                    self.ue_no_game_decoder = True
                    say(f'[RED] shaders Unreal ({self.ue_why}): se intenta descubrirlos sin arrancar el juego '
                        f'(solo si están guardados, zlib o LZ4; si piden Oodle del juego, se capturan al usarlos)')
                for k in ('oodle_packs', 'ue_legacy', 'glslc_capture') + (() if self.ue_why else ('ue_decode',)):
                    if src[k][0]: say(f'[RED] shaders kept as {src[k][1]} are not discovered for a universal pack (that step boots the game with the tested build\'s profile patches): each such shader is captured at its first use and translated into the next universal pack')
            return
        src = profile_guess.build_sources(self.game / 'ExeFS', self.game / 'RomFS', self.g.words('modules'), progress=self.ue_progress)
        gfx = src['graphics'][0]
        # OpenGL ES: the device's own GL driver runs it (dm/android/gl_android.c); no shaders to translate, the game compiles its GLSL ES at run time
        self.gl = gfx == 'gl'
        if self.gl: say(f"{self.app_name} renders with OpenGL ({src['graphics'][1]}): the Android host hands its GL calls to the device's OpenGL ES driver"); return
        # KYVREN 1.2 Fase 4: a profile may turn the experimental native-Vulkan passthrough on for its game
        # (env DM_VK_PASSTHROUGH=1 in android.tsv; default off, and without it the refusal below is unchanged)
        self.vk_passthrough = gfx == 'vulkan' and any(
            row.replace(' ', '') == 'DM_VK_PASSTHROUGH=1' for row in getattr(getattr(self, 'ap', None), 'env', ()) or ())
        if self.vk_passthrough:
            say(f'[RED] {self.app_name} renders with native Vulkan and its profile turns the experimental passthrough on '
                '(DM_VK_PASSTHROUGH=1): its Vulkan calls go to the device driver; a probe, not support')
            return
        if gfx != 'nvn': raise BuildError(f'{self.app_name} renders with {gfx} ({src["graphics"][1]}): the Android host replays NVN or OpenGL ES only so far')
        # Game Freak's GFPAKs and Trinity packs with Oodle entries: decoded by the game's own decoder on the Android device (device_oodle), or on this machine when the porter
        # runs on the phone app (local_oodle); PKZ packs still need the Mac host
        self.oodle_why = src['oodle_packs'][1] if src['oodle_packs'][0] and ('GFPAK' in src['oodle_packs'][1] or 'Trinity' in src['oodle_packs'][1]) else ''
        # Unreal paks (version 11) and IoStore containers: their shader code archives are decoded with the game's own Oodle too (device_ue)
        self.ue_why = src['ue_decode'][1] if src['ue_decode'][0] else ''
        # Legacy Unreal paks with LZ5 blocks (DRAGON QUEST XI S): the files decoded by the game's own LZ5 on the device (device_ue_legacy), for a profile that opts in (ue_legacy_decode device)
        uld = self.g.get('ue_legacy_decode', '')
        if uld not in ('', 'device'): raise BuildError(f'{self.g.id}: ue_legacy_decode must be device or absent: {uld}')
        self.uel_why = src['ue_legacy'][1] if src['ue_legacy'][0] and uld == 'device' else ''
        uel_cached = self.uel_why and all(self.uel_stamp_ok(v) for v in self.versions)
        # Already decoded UE archives need no device: rebuilding an APK's keyboard or host must also work after the player disconnects adb.
        ue_cached = self.ue_why and all((self.dirs[v] / 'ue_shaders/stamp').is_file() and
                                      (self.dirs[v] / 'ue_shaders/stamp').read_text() == nsp.ue_stamp(self.dirs[v]) for v in self.versions)
        why = self.oodle_why or ('' if ue_cached else self.ue_why)
        # The game's own decoder runs the game's own code (it boots the game's modules): the patches the profile registers for the tested build are needed there, and the rewriter applies
        # them by build ID only. A dump of another build runs without them and the decoder crashes in the game's initialization, so the port stops here, before it starts.
        if why and getattr(self, 'lost', None):
            vers = ', '.join(b.get('display', v) for v, b in self.g.builds().items() if 'main' in b)
            raise BuildError(f"{self.app_name}: this dump is not the build the game profile registers, and the game's own decoder (its shaders are Oodle-compressed) needs the patches of "
                             f"the tested build: {'; '.join(self.lost)}. Port the version the profile registers ({vers}), or register the patches for this build "
                             f"(dm/tools/nso_fnmap.py carries the addresses over)")
        self.oodle_run, self.oodle_local, self.oodle_where = None, False, ''
        if why:
            where = oodle_where(self.tools)
            if where == 'local':   # the phone app's porter IS the device: the game's own decoder runs here, with no adb and no second device
                self.oodle_local, self.oodle_where = True, 'here'
            elif where == 'device':
                try: Adb(self.tools['adb'], self.o.device or self.cfg.get('device'), log=say).pick()
                except (AdbError, KeyError) as e: raise BuildError(f"{self.app_name}'s shaders are in Oodle-compressed archives ({why}): the port decodes them with the game's own decoder on "
                                                                   f'the Android device, so connect it (adb) and port again ({e})') from e
                self.oodle_where = 'on the device'
            else:
                raise BuildError(f"{self.app_name}'s shaders are in Oodle-compressed archives ({why}): the port decodes them with the game's own decoder on the Android "
                                 f'device, so it needs adb and the device even without installing. {NO_ADB}; then connect the device (USB debugging on) and port again')
            # The split needs the game's own decoder only for the Oodle entries of GFPAK / Trinity packs. A pure Unreal game's shader code archives are decoded by device_ue (its own
            # rounds), so the split gets no decoder: it would boot the game for a job of zero entries (and crash on a dump whose build the profile does not register).
            self.oodle_run = self.device_oodle if self.oodle_why else None
        # A game that compiles shaders with its own GLSLC at boot (Fire Emblem: Three Houses, Catherine: Full Body): the outputs are in no game file, so the port runs the game's own
        # compiler to get them, the way it runs the game's own decoder for the Oodle entries
        self.glslc_why = src['glslc_capture'][1] if src['glslc_capture'][0] else ''
        # The capture runs only when the profile's shader map still names an output that is not there yet: a complete capture is reused, with no device
        capture_needed = self.glslc_why and self.glslc_todo()[1]
        if capture_needed:
            # The capture runs where the game can boot: the phone app's porter IS the device (the game's own compiler runs here, with no adb and no second device), a porter on a
            # desktop pushes the host to the Android device and boots the game there
            if not on_android():
                if not self.tools.get('adb'):
                    raise BuildError(f"{self.app_name} compiles some shaders at run time ({self.glslc_why}): the port boots the game on the Android device to capture them, so it needs adb "
                                     f'and the device even without installing. {NO_ADB}; then connect the device (USB debugging on) and port again')
                try: Adb(self.tools['adb'], self.o.device or self.cfg.get('device'), log=say).pick()
                except (AdbError, KeyError) as e: raise BuildError(f"{self.app_name} compiles some shaders at run time ({self.glslc_why}): the port boots the game on the Android device to "
                                                                   f'capture them, so connect it (adb) and port again ({e})') from e
        for k in ('ue_legacy',) + (() if self.ue_why else ('ue_decode',)) + (() if self.oodle_why else ('oodle_packs',)):
            if src[k][0]: raise BuildError(f'{self.app_name} needs a step that boots the game in the Mac host ({src[k][1]}), which the Android port cannot run yet')

    def glslc_todo(self):
        """The run-time shader captures this port still needs: the profile's shader map names the capture files it was built from (column 5), a provisional profile names none"""
        want = nsp.glslc_wanted(self.g)
        todo = []
        for v in self.versions:
            got = nsp.glslc_done(self.dirs[v] / 'glslc_capture')
            if not (got >= want if want else got): todo.append(v)
        if todo and todo != [self.pkg_ver]:
            missing = ', '.join(v for v in todo if v != self.pkg_ver)
            raise BuildError(f"the run-time shader capture runs the packed version {self.pkg_ver}'s code; {missing} needs a capture of its own")
        return want, todo

    def device_oodle(self):
        """The game's own Oodle decoder decodes the Oodle entries of the GFPAKs and of the Trinity packs (Pokémon Legends: Arceus, Pokémon Legends: Z-A): on the Android device
        (adb), or on this machine when the porter runs on the phone app (the device is this machine). Every entry goes in one job file (1.6 GB for Pokémon Legends: Arceus,
        4.4 GB for Pokémon Legends: Z-A's 223,018 files), decoded in one run; only the entries that hold a BNSH shader come back (DM_OODLE_JOB_BNSH), written as the split's
        decoded folder (shader_split.py gfpak_decoded, trpfs_decoded). Streaming the entries through an adb forward instead reset the connection whenever both directions
        were busy.
        → the split's environment"""
        PROG.set(step="the game's Oodle entries in a job file")
        where = getattr(self, 'oodle_where', '') or 'on the device'
        tmp = self.work / 'tmp/oodle'; nsp.rmtree(tmp); tmp.mkdir(parents=True)
        recs, job = oodle_job([self.dirs[v] / 'RomFS' for v in self.versions], tmp)
        PROG.set(step=f"the game's Oodle decoder {where}: {len(recs):,} entries, {job.stat().st_size / 2**30:.1f} GB")
        self.oodle_job(job, tmp / 'job.out', bnsh=True)
        return {'DM_GFPAK_DECODED': str(oodle_result(tmp, recs, self.oodle_why, where))}

    def device_oodle_job(self, job, out, bnsh=False):
        """The job, decoded on the device: the host as an executable and the rewritten modules go to the device once a port (device_oodle_end removes them)"""
        adb = getattr(self, 'oodle_adb', None)
        if not adb:
            adb = Adb(self.tools['adb'], self.o.device or self.cfg.get('device'), log=say); adb.pick()
            host = self.aw / ('host-debug' if self.o.debug else 'host')   # the host stage's own folder: its objects serve both
            PROG.set(step="building the host as a tool for the game's Oodle decoder")
            nsp.run(self.build_cmd(host, ['--exe']) + ([] if self.o.debug else ['--release']),
                    self.logs / 'android_oodle_host.log', env=self.env)
            adb.shell(f'rm -rf {self.ODEV}; mkdir -p {self.ODEV}/mods', check=False)
            adb.push_file(host / 'dmhost', f'{self.ODEV}/dmhost'); adb.push_tree(self.patched, f'{self.ODEV}/mods')
            self.oodle_adb = adb
        adb.push_file(job, f'{self.ODEV}/job.bin'); nsp.rmtree(job)
        # (the device's timeout ends the decoder before adb gives up, so no decoder is left running and holding memory on the device)
        r = adb.shell(f'chmod 755 {self.ODEV}/dmhost; cd {self.ODEV} && rm -f job.bin.out && DM_OODLE_JOB={self.ODEV}/job.bin{" DM_OODLE_JOB_BNSH=1" if bnsh else ""} timeout 3300 ./dmhost mods '
                      f'> job.log 2>&1; echo "exit $?"; grep -a -e DM_OODLE_JOB -e RED job.log | tail -5', timeout=3600)
        (self.logs / 'android_oodle_job.log').write_text(r, encoding='utf-8')
        if 'exit 0' not in r: raise BuildError(f"the game's Oodle decoder on the device failed (see {self.logs / 'android_oodle_job.log'})")
        adb.run('pull', f'{self.ODEV}/job.bin.out', str(out), timeout=1800)
        adb.shell(f'rm -f {self.ODEV}/job.bin {self.ODEV}/job.bin.out', check=False)

    def _arm_ue_probe_cache(self):
        """La memo en disco de la sonda UE (uepak KYVREN_UE_PROBE_CACHE) en la carpeta de
        trabajo: porter y split comparten el resultado y el .ucas se sondea una sola vez por
        preparación, no una por proceso."""
        work = getattr(self, 'work', None)
        if work:
            path = str(Path(work) / 'ue_probe_cache.json')
            os.environ['KYVREN_UE_PROBE_CACHE'] = path
            if isinstance(getattr(self, 'env', None), dict):
                self.env['KYVREN_UE_PROBE_CACHE'] = path

    def ue_progress(self, step, done, total):
        """Progreso de la sonda/decode UE en la etapa: sin esto, revisar un .ucas de varios GB
        se veía como un congelamiento al ~50% (Kimetsu 2026-12-15).
        También es el punto cooperativo de enfriamiento de la sonda: cada
        ~10 s se mira el SoC y, si está caliente, la sonda espera a que
        baje en vez de seguir a máxima carga hasta el reinicio del equipo."""
        try:
            PROG.set(step=step, done=done, total=total)
        except Exception:
            pass   # el progreso nunca debe tumbar la preparación
        if getattr(self.o, 'app', False):
            now = time.monotonic()
            if now - getattr(self, '_ue_cool_checked', 0.0) >= 10.0:
                self._ue_cool_checked = now
                prep_guard.cool_pause(
                    say_fn=say,
                    progress_fn=lambda s: PROG.set(step=s))

    def device_ue(self):
        """Unreal Engine keeps its shaders in shader code archives that only the game's own Oodle decodes: in its paks (version 11; each shader Oodle-compressed, Octopath Traveler 0), or
        in IoStore containers (Unreal Engine 5.6, FINAL FANTASY RESONANCE: shader libraries whose shader groups are Oodle-compressed as wholes, 5,919 groups in 64 KB container blocks
        that are stored). uepak.job reads both through a decoder it calls one stream at a time; on the Mac that is the host over a pipe (OodleHost), which adb cannot carry (its stdin is
        not binary-safe on Windows, and a forward reset when both directions were busy). Here it runs in rounds instead: uepak.job runs with a decoder that answers from the
        streams decoded so far and notes the others (answering zeros, so a stream that depends on one noted is noted only in a later round, with its real bytes, and a read that
        fails on the zeros ends the round); the noted ones go to the device as one job (oodle_job), and the next round runs. A round that notes nothing has decoded everything;
        its per-shader Oodle job (paks) goes to the device as well, and the decoded archives land in <version dir>/ue_shaders, where the split reads them, with the NSP script's stamp.
        The streams a round decoded are written to <version dir>/ue_streams/<the paks' digest>, one file each, so a run that stops (the phone's memory, the app killed) continues with
        the streams it has and asks the decoder for the rest only"""
        import hashlib
        import struct
        # KYVREN universal (Kimetsu): no game decoder may run -- the noting decoder below still records every
        # stream uepak.job asks for, and the first recorded stream (or a per-shader Oodle job) ends the decode
        # cleanly instead of booting the game: no ue_shaders is written, the split finds what it finds, and
        # the run-time captures are translated by _capture_only_bundle. A library that is stored/zlib/LZ4
        # records nothing and decodes whole, which is the whole point.
        self._arm_ue_probe_cache()
        no_game = getattr(self, 'ue_no_game_decoder', False)
        todo = {v: self.dirs[v] for v in self.versions if not ((self.dirs[v] / 'ue_shaders/stamp').exists() and (self.dirs[v] / 'ue_shaders/stamp').read_text() == nsp.ue_stamp(self.dirs[v]))}
        if not todo: return
        PROG.add(1); PROG.stage('UE shader decode', step='the shader code archives')
        tmp = self.work / 'tmp/ue'; total = 0
        for v, d in todo.items():
            jd = tmp / f'job_{v}'
            sdir = d / 'ue_streams' / hashlib.sha1(nsp.ue_stamp(d).encode()).hexdigest()[:16]   # the streams decoded so far, on disk
            sdir.mkdir(parents=True, exist_ok=True)
            for old in (d / 'ue_streams').iterdir():
                if old != sdir: nsp.rmtree(old)   # another pak set's streams are of no use
            for rnd in range(self.UE_ROUNDS):
                want = {}
                def dec(comp, n):
                    k = (hashlib.sha1(comp).digest(), n)
                    f = sdir / f'{k[0].hex()}-{k[1]}'
                    if f.is_file():
                        b = f.read_bytes()
                        if len(b) == n: return b   # decoded in an earlier run
                    want.setdefault(k, bytes(comp)); return bytes(n)
                nsp.rmtree(jd); PROG.set(step=f'{v}: the shader code archives (round {rnd + 1})')
                try: listing, n = uepak.job(str(d / 'RomFS'), str(d / 'ExeFS/main'), str(jd), decode=dec, progress=self.ue_progress)
                except (ValueError, struct.error, IndexError) as e:
                    if not want:
                        if no_game:
                            say(f'[RED] shaders Unreal de {v}: no se pudieron leer sin el juego ({e}); '
                                f'se capturan al usarlos y se traducen en la próxima preparación')
                            nsp.rmtree(jd); nsp.rmtree(tmp); PROG.end('none: Unreal archives need the game decoder')
                            return
                        raise BuildError(f'{v}: the Unreal shader code archives do not read: {e}') from e
                if not want: break
                if no_game:
                    say(f'[RED] shaders Unreal de {v}: piden el decodificador Oodle del juego '
                        f'({len(want):,} bloque(s)) y un paquete universal no arranca el juego para eso; '
                        f'se capturan al usarlos y se traducen en la próxima preparación')
                    nsp.rmtree(jd); nsp.rmtree(tmp); PROG.end('none: Unreal archives need the game decoder')
                    return
                job, out = tmp / 'round.job', tmp / 'round.out'
                with open(job, 'wb') as f:
                    f.write(b'DMOJ' + struct.pack('<I', len(want)))
                    for (_, raw), comp in want.items(): f.write(struct.pack('<II', len(comp), raw) + comp)
                PROG.set(step=f"{v}: {len(want):,} Oodle streams with the game's decoder {self.oodle_where} (round {rnd + 1})")
                self.oodle_job(job, out)
                b = out.read_bytes(); nsp.rmtree(out)
                if b[:4] != b'DMOR' or struct.unpack_from('<I', b, 4)[0] != len(want): raise BuildError("the game's Oodle decoder answered for other streams than it was given")
                o, got = 8, 0
                for k in want:
                    ln = struct.unpack_from('<I', b, o)[0]; o += 4
                    if ln == k[1]: (sdir / f'{k[0].hex()}-{k[1]}').write_bytes(b[o:o + ln]); got += 1   # a stream decoded from zeros fails (0) and is asked for again with its real bytes
                    o += ln if ln != 0xffffffff else 0
                say(f'{v}: round {rnd + 1}: {got:,} of {len(want):,} Oodle streams decoded {self.oodle_where}')
                if not got: raise BuildError(f"{v}: the game's Oodle decoder decoded none of {len(want):,} streams (see {self.logs / 'android_oodle_job.log'})")
            else: raise BuildError(f'{v}: the Unreal shader code archives still need Oodle streams after {self.UE_ROUNDS} rounds')
            if not listing:
                if no_game:
                    say(f'[RED] shaders Unreal de {v}: ningún contenedor trae una biblioteca de shaders legible '
                        f'sin el juego; se capturan al usarlos y se traducen en la próxima preparación')
                    nsp.rmtree(jd); nsp.rmtree(tmp); PROG.end('none: no Unreal shader library read')
                    return
                raise BuildError(f'the RomFS has Unreal paks, but none under {d / "RomFS"} holds a shader code archive: where the shaders are has to be found first')
            if n and no_game:
                say(f'[RED] shaders Unreal de {v}: {n:,} shader(s) piden el decodificador Oodle del juego '
                    f'y un paquete universal no arranca el juego para eso; se capturan al usarlos '
                    f'y se traducen en la próxima preparación')
                nsp.rmtree(jd); nsp.rmtree(tmp); PROG.end('none: Unreal archives need the game decoder')
                return
            if n:   # Oodle-compressed shaders in the paks' archives (Octopath Traveler 0): uepak.job's own job file
                PROG.set(step=f"{v}: {n:,} shaders with the game's decoder {self.oodle_where}")
                self.oodle_job(jd / 'oodle.job', jd / 'oodle.job.out')   # (finish reads job.json and the output only)
            out = d / 'ue_shaders.partial'; nsp.rmtree(out)
            uepak.finish(str(jd), str(out)); (out / 'stamp').write_text(nsp.ue_stamp(d))
            nsp.swap_in(out, d / 'ue_shaders'); nsp.rmtree(jd)
            nsp.rmtree(d / 'ue_streams')   # the decode is done: the streams on disk are of no use
            say(f'{v}: ' + '; '.join(f'{x["name"]} {x["shaders"]:,} shaders' + (f' ({x["compression"]})' if x.get('compression') else '') for x in listing))
            total += sum(x['shaders'] for x in listing) if no_game else n + sum(x['shaders'] for x in listing if x['compression'] == 'IoStore, decoded')
        nsp.rmtree(tmp)
        PROG.end(f'{total:,} shaders decoded sin arrancar el juego' if no_game else f'{total:,} shaders decoded {self.oodle_where}')

    def device_oodle_end(self):
        adb = getattr(self, 'oodle_adb', None)
        if adb:
            self.oodle_adb = None
            try: adb.shell(f'rm -rf {self.ODEV}', check=False)
            except AdbError as e: say(f'the Oodle decoder left on the device ({e}): {self.ODEV}')
        if getattr(self, 'oodle_local', False): nsp.rmtree(self.work / 'tmp/oodle')

    def effective_jobs(self):
        """Jobs para host/contenedor/env J: en la app nunca más de APP_JOBS_CAP (ver arriba)."""
        return app_jobs(getattr(self.o, 'jobs', 0), getattr(self.o, 'app', False))

    def translation_workers(self):
        """The translation processes to run: as many as the device's free memory affords, capped by --jobs and by the low-memory mode.
        The memory is read again when the workers start: the split in front of them may have taken some.
        No room at all (0) raises: the stage stops with a clear error instead of being killed by the system.
        Guarda anti-congelamiento: el calor también recorta (prep_guard.worker_cap) -- con el SoC
        caliente, menos procesos .NET a la vez; el checkpoint hace que tardar más no pierda trabajo."""
        avail = memory.available_mb()
        n = memory.jobs(avail, os.cpu_count() or 8, forced=self.o.low_mem)
        if self.o.jobs > 0: n = min(n, self.o.jobs)   # --jobs (a maintenance knob) still caps it
        if getattr(self.o, 'app', False): n = min(n, APP_JOBS_CAP)   # en el teléfono, 4 como máximo
        if n <= 0:
            raise BuildError(f'the device has only {avail:.0f} MB of memory free: the shader translation has no room to run; close the other apps and start it again')
        temp = prep_guard.thermal_celsius()
        capped = prep_guard.worker_cap(n, avail, temp)
        if capped < n:
            say(f'shader translation: workers recortados de {n} a {capped} por '
                f'{"calor (" + format(temp, ".0f") + " °C)" if temp is not None else "memoria"}: '
                'más lento, sin congelar el teléfono; el checkpoint guarda cada lote')
        return capped, avail

    def shader_plan(self, avail):
        """(start, cap, batch) de memory.plan con los topes aplicados a los dos números: --jobs,
        el tope de la app (APP_JOBS_CAP) y el térmico/memoria de la guarda. El plan fijo por
        memoria no crece, y con calor arranca ya recortado. (Antes esto se llamaba a sí mismo:
        recursión infinita al llegar a traducir, Kimetsu 2026-12-15.)"""
        start, cap, batch = memory.plan(avail, os.cpu_count() or 8,
                                        forced=getattr(self.o, 'low_mem', False))
        jobs = getattr(self.o, 'jobs', 0) or 0
        if jobs > 0: cap = min(cap, jobs)   # --jobs sigue siendo techo, como en translation_workers
        if getattr(self.o, 'app', False): cap = min(cap, APP_JOBS_CAP)
        cap = prep_guard.worker_cap(cap, avail, prep_guard.thermal_celsius())
        start = max(1, min(start, cap))
        return start, cap, batch

    # ---- Guarda anti-congelamiento: piso de espacio libre durante toda la preparación ----
    def start_disk_guard(self):
        """Vigilante de disco: si el espacio libre baja del piso (1,5 GB) durante cualquier
        etapa -- extracción, shaders, contenedor -- frena a los hijos del porter antes de que
        el almacenamiento llegue a cero y Android congele el teléfono (Kimetsu 2026-12-15).
        El checkpoint de shaders y los parciales seguros quedan para reanudar; el motivo se
        dice en español al cerrar. Solo en el teléfono (o.app): en escritorio no se frena nada."""
        if not getattr(self.o, 'app', False) or getattr(self, '_disk_guard', None) is not None:
            return
        self._disk_guard_reason = None
        def breach(free):
            self._disk_guard_reason = (
                f'Preparación detenida para no congelar el teléfono: el espacio libre bajó a '
                f'{free / 2**30:.1f} GB (piso de seguridad 1.5 GB). Liberá espacio hasta tener '
                'el tamaño del juego + 1.5 GB libres y volvé a preparar: retoma del checkpoint, '
                'sin empezar de cero, y tus guardados quedan como están.')
            say('[RED] ' + self._disk_guard_reason)
            prep_guard.stop_descendants()
        self._disk_guard = prep_guard.DiskWatchdog(self.work, breach)
        self._disk_guard.start()
        # Ritmo térmico: «Ignorar y seguir» ya no deja la etapa pesada a
        # máxima carga hasta que el teléfono se reinicia solo (Kimetsu
        # 2026-12-15). El pacer frena/reanuda a los hijos según el calor;
        # nunca cancela la preparación.
        if getattr(self, '_thermal_pacer', None) is None:
            self._thermal_pacer = prep_guard.ThermalPacer(say_fn=say)
            self._thermal_pacer.start()

    def stop_disk_guard(self):
        guard = getattr(self, '_disk_guard', None)
        if guard is not None:
            guard.stop()
            self._disk_guard = None
        pacer = getattr(self, '_thermal_pacer', None)
        if pacer is not None:
            pacer.stop()   # reanuda cualquier hijo frenado, siempre
            self._thermal_pacer = None

    def cool_checkpoint(self, stage):
        """Entre etapas pesadas: marcador de etapa en disco (el próximo log
        dice exactamente dónde murió la preparación, no solo la última
        etapa que dejó log) y pausa de enfriamiento si el SoC está
        caliente. Solo en el teléfono; nunca cancela."""
        try:
            logs = getattr(self, 'logs', None)
            if logs is not None:
                Path(logs).mkdir(parents=True, exist_ok=True)
                (Path(logs) / 'etapa-actual.txt').write_text(
                    f'{stage}\n', encoding='utf-8')
        except OSError:
            pass   # el marcador nunca debe tumbar la preparación
        if getattr(self.o, 'app', False):
            prep_guard.cool_pause(
                say_fn=say,
                progress_fn=lambda step: PROG.set(step=step))

    def guard_check(self):
        """Entre etapas: si el vigilante frenó la preparación, el error que sale es el suyo
        en español, no el código de salida del hijo frenado."""
        reason = getattr(self, '_disk_guard_reason', None)
        if reason:
            raise BuildError(reason)

    def rewrite(self):
        if getattr(self, 'mount_light', None):
            # Modo Montaje Fase 5: the rewritten modules are in cache and whole (mount_light_stamp
            # checked them); patch_nso.py does not run again and collect_nros never sees the pruned
            # RomFS (it would delete the NRO collection it cannot rebuild). The provisional steps
            # that only read ExeFS + the rewritten modules still run, so game.cfg stays fresh.
            target = os.environ.get('DM_TARGET') or 'android'
            self.patched = self.aw / f'patched_{self.pkg_ver}_{target}'
            PROG.stage('rewrite')
            say(f'Modo Montaje: reusing the rewritten modules in cache ({self.patched})')
            if self.derived or self.provisional:
                nsp.provisional_prep(PY, NXNATIVE, self.env, self.logs, self.g)
                self.g = nsp.refine_after_rewrite(self.g, self.game, self.patched)
            PROG.end('modules in cache, reused')
            return
        super().rewrite()

    def pull_captures(self):
        # The captures in the pack itself first: in the app's mode the pack is a local folder and the host writes
        # captured_shaders/ into it (DM_ROOT), and the pack is rebuilt whole, so without this merge a rebuild would
        # delete the captures it exists to translate. Then the device pull (pipeline.py), for a pack installed on a
        # device over adb.
        try:
            got = universal.merge_captures(self.data_dir() / 'captured_shaders', self.aw / 'captured_shaders')
        except OSError as e:
            say(f'[RED] shaders captured in the pack not brought into the build folder ({e}): the next pack translates them')
            got = []
        if got: say(f'{len(got)} shader(s) captured at run time in the pack: {" ".join(n[:16] for n in got)} (translated into this pack\'s bundle)')
        # Preparación rápida: el pool compartido de capturas es de todos los
        # juegos y rutas (nombres por contenido, merge_captures), no solo del
        # universal: un clásico repreparado desde otra carpeta tampoco
        # retraduce lo que ya se capturó jugando. La recuperación aprendida
        # sí es del universal: el clásico ya dice lo suyo en su perfil.
        self.universal_shared_captures()
        if getattr(self.o, 'universal', False):
            self.universal_recovery_from_log()
        super().pull_captures()

    def universal_shared_captures(self):
        """Fase 5: the run-time captures also live in the shared pool beside the build folders
        (<work root>/universal-shader-cache/captured/<title ID>): this build folder's captures go in, the pool's
        come back, so deleting a build folder or making the pack from another folder keeps every capture the game
        earned. Names are content hashes (merge_captures), so the pool can only ever hold the shader a name says."""
        work_root, g = getattr(self, 'work_root', None), getattr(self, 'g', None)
        if work_root is None or g is None:
            return
        pool = universal.shared_cache_dir(work_root) / 'captured' / g.id
        try:
            universal.merge_captures(self.aw / 'captured_shaders', pool)
            got = universal.merge_captures(pool, self.aw / 'captured_shaders')
        except OSError as e:
            say(f'[RED] shared shader captures not merged ({e}): this pack uses the build folder\'s own')
            return
        if got:
            say(f'{len(got)} shader capture(s) from the shared cache (translated into this pack\'s bundle)')
            self.note_reused(f'{len(got)} captura(s) de shader del pool compartido')

    def universal_recovery_from_log(self):
        """Fase 5: the previous pack's run log, matched against the known failure signatures before the pack is
        rebuilt whole and the log with it. A new adjustment is recorded in <build folder>/universal-recovery.tsv
        and applied to this pack (data()) and every later one; the same log never adjusts twice. An online-SDK
        line earned here reaches this pack's env.txt, but its NRO is kept from the next pack on (the rewrite
        already ran): the note says so."""
        g = getattr(self, 'g', None)
        if g is None or not hasattr(self, 'universal_adjustments'):
            return
        if getattr(self, 'universal_recovery_file', None) is None:
            return   # universal_adjustments_load() todavía no corrió: nada que recuperar
        try:
            raw = (self.data_dir() / 'log.txt').read_bytes()
        except OSError:
            return   # no previous pack, or it never ran: nothing to recover from
        if len(raw) > 8 * 2**20:
            raw = raw[:2**20] + raw[-7 * 2**20:]   # the boot signatures are early, the shader ones anywhere
        recorded = [a for a in self.universal_adjustments if a.source == 'recovery']
        log_text = raw.decode('utf-8', 'replace')
        self.prev_log_verdict = prep_verify.run_log_verdict(log_text)
        new, meta, notes = universal.recovery_from_log(
            g.id, log_text, recorded, getattr(self, 'universal_recovery_seen', set()),
            existing=self.universal_adjustments)
        for note in notes:
            say(note)
        if not meta:
            return
        try:
            old = self.universal_recovery_file.read_text(encoding='utf-8') if self.universal_recovery_file.is_file() else ''
            tmp = self.universal_recovery_file.with_name(self.universal_recovery_file.name + '.part')
            tmp.write_text(old + ''.join(line + '\n' for line in meta + [a.line() for a in new]), encoding='utf-8')
            tmp.replace(self.universal_recovery_file)   # whole or not at all: a half line would lose every recovery line
        except OSError as e:
            say(f'[RED] recovery lines not recorded ({e}): they apply to this pack only')
        self.universal_adjustments += new
        if any(a.kind == 'driver' for a in new):
            # fps_unlock() ya corrió y pudo dejar la fila del auto-driver
            # (Turnip): con el driver seguro aprendido ahora, env.txt
            # llevaría las dos filas contradictorias y la verificación
            # final tumbaría esta repreparación en vez de aplicar lo
            # aprendido. La fila aprendida manda desde esta misma vez.
            self.driver_auto = None
        for line in meta:
            _, _, sign, log_hash = line.split()
            self.universal_recovery_seen.add((sign, log_hash))
        if any(a.kind == 'sdk' for a in new):
            say("[RED] the online SDK's NRO is kept from the next universal pack on (this pack already rewrote the modules)")

    def shaders(self):
        if self.o.universal and not getattr(self, 'gl', False) and not getattr(self, 'vk_passthrough', False) \
                and kyvren_switch('KYVREN_SHADER_ONTHEFLY'):
            # Método principal (Edward, 2026-12-15): shaders al vuelo. La
            # preparación ya NO descubre ni traduce el juego entero (la etapa
            # que saturaba y congelaba el teléfono): solo entran los shaders
            # que el juego ya pidió jugando (capturas, con la caché compartida
            # y el checkpoint incremental de _capture_only_bundle). Los que
            # falten se capturan en su primer uso, el host recarga el bundle
            # cuando crece (gfx_vk_shader.c) y la próxima preparación ligera
            # traduce solo los nuevos. El método viejo queda de respaldo con
            # KYVREN_SHADER_ONTHEFLY=0. Un bundle completo de una preparación
            # anterior nunca se destruye: se reutiliza tal cual.
            self._shaders_on_the_fly()
            return
        if self.o.universal and not getattr(self, 'gl', False) and not getattr(self, 'vk_passthrough', False):
            # Fase 3: no profile table. The split's general readers discover the shaders in the game's own files
            # (the tables they write live only in the scratch profile, as an experimental port's provisional tables
            # do) and dmsh_xlate translates them on the phone into the pack's shaders.dmsv, beside the run-time
            # captures pull_captures brought in. The bundle is cached on disk keyed on those inputs, so the next
            # universal pack reuses the translation. Best effort, unlike a profile port: a game whose shaders the
            # split cannot find, or a phone with no room to translate, still gets its pack -- it loads, the host
            # captures each missing shader at its first use, and the next universal pack translates the captures.
            try:
                self._shaders_translated()
            except ShaderIncomplete:
                raise   # never ready at half: the checkpoint resumes it, a shaderless pack does not ship
            except Exception as e:   # best effort means every failure of the stage, not only BuildError (a missing tool, a full disk, a bad capture)
                # FighterZ (2026-12-14): the translation finished whole (10,691 of 10,691)
                # and a later step of the stage still failed, so this handler shipped a
                # shaderless pack that opened black and exited. A bundle that exists on
                # disk is never thrown away by a bookkeeping failure after it: recover
                # it whole, or fail the preparation in Spanish -- never ready shaderless
                # when the shaders were in fact translated.
                if self._recover_shader_bundle(e):
                    return
                if self._capture_only_bundle(e):
                    return
                self.dmsv = None
                PROG.end('none: no shader bundle in this pack (see below)')
                say(f'[RED] shaders: none translated for this universal pack ({type(e).__name__}: {e}); the game still loads, each shader it asks for is captured at its first use, and making the universal pack again translates the captures')
            return
        self._shaders_translated()

    def _shaders_on_the_fly(self):
        """Shaders al vuelo: bundle de solo capturas/caché compartida, sin traducir el juego entero.

        Sin capturas todavía, el bundle nace vacío pero válido (DMSV v2, 0
        entradas) con su reporte marcado on_the_fly: el host lo abre, captura
        cada shader en su primer uso y recarga el bundle cuando la
        preparación ligera lo hace crecer. Nunca se pisa un bundle con
        shaders ya traducidos por un vacío."""
        aw = getattr(self, 'aw', None)
        if aw is None:
            self.dmsv = None
            PROG.end('none: shaders al vuelo, sin carpeta de paquete')
            return
        dest = aw / 'shaders.dmsv'
        report = Path(str(dest) + '.report.json')
        # Bundle anterior con shaders: se conserva (probado o de capturas);
        # solo se suman capturas nuevas si las hay.
        have = 0
        try:
            if dest.is_file() and dest.stat().st_size >= 12:
                head = dest.read_bytes()[:12]
                if head[:4] == b'DMSV':
                    have = struct.unpack_from('<I', head, 8)[0]
        except OSError:
            have = 0
        # Bundle completo de una preparación anterior (sin marca al vuelo y
        # sin fallados): jamás se pisa con uno de solo capturas.
        if have:
            try:
                rep = json.loads(report.read_text(encoding='utf-8'))
                if not rep.get('on_the_fly') and not rep.get('failed') \
                        and len(rep.get('expected') or []) == have:
                    self.dmsv = dest
                    say(f'[RED] shaders: método al vuelo; bundle completo anterior conservado '
                        f'({have:,} shader(s)), no se re-traduce nada')
                    PROG.end(f'{have:,} shaders (al vuelo, bundle completo conservado)')
                    return
            except (OSError, ValueError):
                pass
        if self._capture_only_bundle(ValueError('método al vuelo: solo capturas')):
            # Marcar el reporte: incompleto a propósito, no es un fallo.
            try:
                rep = json.loads(report.read_text(encoding='utf-8'))
                rep['on_the_fly'] = True
                report.write_text(json.dumps(rep), encoding='utf-8')
            except (OSError, ValueError):
                pass
            say('[RED] shaders: método al vuelo activo; los que falten se capturan jugando '
                'y entran solos en la próxima preparación ligera, sin traducir el juego entero')
            return
        if have:
            self.dmsv = dest
            say(f'[RED] shaders: método al vuelo; se conserva el bundle anterior ({have:,} shader(s)) '
                'y los nuevos se capturan jugando')
            PROG.end(f'{have:,} shaders (al vuelo, bundle conservado)')
            return
        # Primera vez, sin capturas: bundle vacío válido + reporte al vuelo.
        try:
            aw.mkdir(parents=True, exist_ok=True)
            tmp = dest.with_name('shaders.dmsv.onthefly-partial')
            tmp.write_bytes(b'DMSV' + struct.pack('<II', 2, 0))
            nsp.swap_in(tmp, dest)
            report.write_text(json.dumps(
                {'schema': 1, 'expected': [], 'failed': [], 'on_the_fly': True}), encoding='utf-8')
            nsp.rmtree(aw / 'shaders.dmsv.key')
            self.dmsv = dest
            say('[RED] shaders: método al vuelo; todavía ninguno capturado, el juego arranca ya '
                'y cada shader se captura en su primer uso para traducirse solo')
            PROG.end('0 shaders (al vuelo: se capturan jugando)')
        except OSError as e:
            self.dmsv = None
            say(f'[RED] shaders: no pude crear el bundle al vuelo ({e}); el juego carga igual y captura')

    def _recover_shader_bundle(self, cause):
        """A finished bundle beside a failed stage step: link it into the pack.

        Candidates, newest first: the partial the export just wrote and the bundle a
        previous preparation swapped in, each with its report. A whole bundle is
        swapped in and used; an incomplete one raises ShaderIncomplete (the
        checkpoint resumes it); no bundle at all returns False and the universal
        best-effort path keeps its meaning (shaders the split could not discover)."""
        aw = getattr(self, 'aw', None)
        if aw is None: return False
        import shader_products
        for bundle in (aw / 'shaders.dmsv.partial', aw / 'shaders.dmsv'):
            report = Path(str(bundle) + '.report.json')
            if not bundle.is_file() or not report.is_file(): continue
            if bundle.name == 'shaders.dmsv':
                # El bundle de una preparación anterior solo se recupera si
                # su recibo dice que es de las entradas de hoy: uno viejo
                # (otra versión, otras capturas, otro traductor) enlazado
                # como listo es el error que la clave de caché evita.
                key = getattr(self, '_shader_input_key', None)
                if not key or product_cache.reused(
                        aw / 'shaders.dmsv.key', key, bundle, companions=(report,)) is None:
                    continue
            try:
                count, expected, complete = shader_products.check_bundle(
                    bundle, json.loads(report.read_text(encoding='utf-8')))
            except (OSError, ValueError, TypeError, KeyError):
                continue   # not a readable bundle: not evidence of translated shaders
            if count == 0: continue
            if not complete:
                raise ShaderIncomplete(
                    f'preparación incompleta: faltan {expected - count:,} de {expected:,} shaders; '
                    f'el juego no quedó listo. Volvé a preparar: retoma del checkpoint y solo traduce '
                    f'los que faltan, sin empezar de cero')
            dest = aw / 'shaders.dmsv'
            if bundle != dest:
                nsp.swap_in(bundle, dest)
                report.replace(Path(str(dest) + '.report.json'))
            self.dmsv = dest
            say(f'[RED] shaders: un paso posterior a la traducción falló ({type(cause).__name__}: {cause}), '
                f'pero el paquete de shaders estaba completo ({count:,} de {expected:,}) y se enlazó al juego')
            PROG.end(f'{count:,} of {expected:,} shaders (recovered whole bundle)')
            return True
        return False

    def _capture_only_bundle(self, cause):
        """KYVREN (Kimetsu 0100309016E7A000): discovery found no shader (the split skipped the IoStore
        containers, or the UE archives need the game's Oodle), but the host already captured shaders at
        run time -- 160+ pending, and re-porting repeated the same discovery failure, so they never
        translated and every draw stayed skipped (no program). Translate ONLY the captures into the
        pack's bundle: shader_vk.py with an empty package and --keys naming the captures, so a stale
        shader_map row can never pull a missing package file in. Incremental by the stable checkpoint:
        captures already translated are restored, only new ones cost work, and each preparation adds
        what the last run captured -- no full re-port, no RomFS walk. The bundle is deliberately NOT
        stamped and NOT published to the shared cache: it is not the game's whole shader set, the next
        preparation must retry discovery, and a capture-only bundle must never be reused as complete.
        A capture that fails to translate does not sink the rest: what translated ships, the rest is
        captured again at its next use. KYVREN_CAPTURE_BUNDLE=0 restores the shaderless pack."""
        if not kyvren_switch('KYVREN_CAPTURE_BUNDLE'):
            return False
        aw = getattr(self, 'aw', None)
        if aw is None:
            return False
        cap = aw / 'captured_shaders'
        keys = []
        try:
            names = sorted(p.name for p in cap.glob('*.bin')) if cap.is_dir() else []
        except OSError:
            return False
        for nm in names:
            if not re.fullmatch(r'[0-9a-f]{16}\.bin', nm):
                continue
            try:
                b = (cap / nm).read_bytes()
            except OSError:
                continue
            if len(b) < 12 or b[:4] != b'DMSC':
                continue
            nctl, ncode = struct.unpack_from('<2I', b, 4)
            body = b[12:12 + nctl + ncode]
            if len(body) == nctl + ncode and hashlib.sha256(body).hexdigest()[:16] == nm[:16]:
                keys.append(nm[:16])
        if not keys:
            return False
        try:
            import shader_products
            xlate, xkey = self.translator()
            workers, _avail = self.translation_workers()
            start, cap_workers, batch = self.shader_plan(_avail)
            pkg = self.work / 'shader' / 'pkg-capture'
            pkg.mkdir(parents=True, exist_ok=True)
            dest = aw / 'shaders.dmsv'
            tmp = dest.with_name('shaders.dmsv.capture-partial'); nsp.rmtree(tmp)
            report = Path(str(tmp) + '.report.json'); nsp.rmtree(report)
            checkpoint = shader_checkpoint(self.work / 'shader')
            cmd = [PY, DM / 'android/tools/shader_vk.py', pkg, tmp, '--jobs', str(cap_workers),
                   '--initial-jobs', str(start), '--batch', str(batch),
                   '--batch-timeout-margin', str(120 if getattr(self.o, 'app', False) else 0),
                   '--reserve-mb', str(memory.RESERVE_MB), '--dotnet', self.tools['dotnet'],
                   '--xlate', xlate, '--capture', cap, '--keys', ','.join(keys),
                   '--report', report, '--checkpoint', checkpoint,
                   '--checkpoint-salt', shader_checkpoint_salt(checkpoint, xkey)]
            if getattr(self, 'work_root', None) is not None:
                cmd += ['--shared-checkpoint',
                        universal.shared_cache_dir(self.work_root) / 'shaders' / xkey[:16]]
            def line(s):
                if p := shader_progress(s):
                    PROG.set(step=p[0], done=p[1], total=p[2], note=p[3])
                elif s.startswith('[RED] '):
                    say(s)
            say(f'[RED] shaders: el descubrimiento no encontró ninguno ({type(cause).__name__}: {cause}), '
                f'pero hay {len(keys):,} capturado(s) jugando: se traducen solo esos, sin re-portear entero')
            shader_stage_log(self.logs, 'capture-translate', workers=start, batch=batch)
            nsp.run(cmd, self.logs / 'android_shaders_capture.log', env=self.env, on_line=line)
            count, expected, complete = shader_products.check_bundle(
                tmp, json.loads(report.read_text(encoding='utf-8')))
            if count == 0:
                raise ValueError('no captured shader translated')
            nsp.swap_in(tmp, dest)
            report.replace(Path(str(dest) + '.report.json'))
            nsp.rmtree(aw / 'shaders.dmsv.key')   # not stamped: discovery retries next preparation
            self.dmsv = dest
            note = (f'{count:,} de {expected:,} shader(s) capturado(s) traducido(s)'
                    + ('' if complete else f'; {expected - count:,} no se pudieron traducir y se capturan de nuevo al usarlos')
                    + '. Los que falten se capturan jugando y entran en la próxima preparación, sin re-portear entero')
            say('[RED] shaders: ' + note)
            PROG.end(f'{count:,} of {expected:,} captured shaders (captures-only bundle)')
            return True
        except Exception as e:
            say(f'[RED] shaders: tampoco se pudieron traducir los capturados ({type(e).__name__}: {e}); '
                f'el juego carga igual y sigue capturando')
            return False

    def _shaders_translated(self):
        if getattr(self, 'gl', False) or getattr(self, 'vk_passthrough', False):   # OpenGL ES: the driver compiles its shaders; native Vulkan: the game's SPIR-V goes to the driver as it is
            self.dmsv = None
            why = 'none: the game renders with OpenGL ES' if getattr(self, 'gl', False) else 'none: native Vulkan passthrough, the game SPIR-V needs no bundle'
            for st in ('shader split', 'Vulkan shaders'): PROG.stage(st); PROG.end(why)
            return
        self.translation_workers()   # no room to translate: say so now, not after the long split
        shader_stage_log(self.logs, 'split')
        sv = self.versions
        pkg = self.work / 'shader' / 'pkg'
        try:
            if getattr(self, 'mount_light', None):
                # Modo Montaje Fase 5: the shader package the split made from the extracted RomFS
                # is cache now (the RomFS is pruned and read from the dump at play time). The split
                # does not walk anything again; new run-time captures still translate below, with
                # this package, and the bundle cache key decides whether translation runs at all.
                PROG.stage('shader split')
                say(f'Modo Montaje: reusing the shader package in cache ({pkg}); only new captures translate')
                PROG.end('shader package in cache, reused')
            else:
                if getattr(self, 'glslc_why', ''): self.glslc_capture()   # shaders the game compiles at boot with its own GLSLC: the game's own compiler, here on the phone app or on the device
                if getattr(self, "ue_why", ""): self.device_ue()   # Unreal's shader code archives, decoded with the game's own Oodle (on the device, or here on the phone app) into <version dir>/ue_shaders before the split reads them
                nsp.split_shaders(PY, NXNATIVE, [self.dirs[v] / 'RomFS' for v in sv], [self.dirs[v] / 'ExeFS/main' for v in sv], pkg, self.env, self.logs, self.g, bool(self.derived or self.provisional),
                                   oodle=getattr(self, 'oodle_run', None),   # Oodle-compressed archives: the game's own decoder (on the device, or here on the phone app)
                                   aoc=self.aoc)   # DLC with shaders of its own (Xenoblade Chronicles 3's archives)
        finally: self.device_oodle_end()
        self.dmsv = self.aw / 'shaders.dmsv'; kf = self.aw / 'shaders.dmsv.key'; cap = self.aw / 'captured_shaders'
        PROG.stage('Vulkan shaders', step='building the translator')
        xlate, xkey = self.translator()
        PROG.set(step='checking the inputs')
        def input_key():
            # The translator's own inputs, found by following its imports (the bundle's readers are none of
            # them): a change to the split's readers must not cost a port the whole translation again.
            # The three helpers the export runs are named as well, so the key follows the tree this build
            # reads from (a checkout of another tree is a change of the tree). The numeric pass sources (the
            # SPIR-V helpers the translator imports) are named too: the walk finds them in the real tree, but a
            # tree that holds only them by name (the tests') must follow their changes as well.
            helpers = [DM / 'android/tools' / name for name in ('shader_vk.py', 'dmsv.py', 'shader_products.py',
                                                                 'spv_module.py', 'spv_builder.py', 'spv_half.py', 'spv_precise.py', 'spv_texture_offsets.py')]
            # patches.py queda fuera de profile_files (es del rewriter), pero
            # su tabla SPIRV la aplica shader_vk.py al bundle: cambiar un
            # parche SPIRV sin cambiar la clave reusaría el bundle viejo.
            profile_patches = self.g.dir / 'patches.py'
            extra = [profile_patches] if profile_patches.is_file() else []
            return nsp.fingerprint(nsp.package_key(pkg), ('files', sorted(set(nsp.vulkan_files(NXNATIVE) + helpers))),
                                   ('files', nsp.profile_files(self.g) + extra), xkey, product_cache.inventory(Path(xlate).parent),
                                   ('files', sorted(cap.glob('*.bin'))))
        key = input_key()
        self._shader_input_key = key   # _recover_shader_bundle: solo un bundle de ESTAS entradas se recupera
        published_report = Path(str(self.dmsv) + '.report.json')
        if (note := product_cache.reused(kf, key, self.dmsv, companions=(published_report,))) is not None:
            prune_shader_checkpoints(self.work / 'shader')
            self.note_reused(f'bundle de shaders de esta carpeta ({note})')
            PROG.end(f'{note}, reused (inputs unchanged)'); return
        if getattr(self, 'work_root', None) is not None:
            # Fase 5 + preparación rápida: the shared shader cache, también
            # para el clásico (la clave es el contenido de las entradas: el
            # mismo bundle sirve a cualquier ruta que pida lo mismo). The same input key in another build folder already translated this
            # bundle: fetch it and run the same bundle check a fresh translation passes before trusting it. A
            # bundle that fails the check is discarded and translated here, never shipped on the cache's word.
            # A un paso, no encima: si el bundle compartido no verifica, el
            # bundle bueno que ya había en esta carpeta queda intacto en vez
            # de borrarse con el malo.
            staged = self.dmsv.with_name('shaders.dmsv.shared-partial')
            staged_report = Path(str(staged) + '.report.json')
            note = universal.fetch_bundle(universal.shared_cache_dir(self.work_root), key, staged, staged_report)
            if note is not None:
                import shader_products
                try:
                    count, expected, complete = shader_products.check_bundle(
                        staged, json.loads(staged_report.read_text(encoding='utf-8')))
                    if count == 0: raise ValueError('no shader in the cached bundle')
                    if not complete: raise ValueError(f'cached bundle is incomplete ({count:,} of {expected:,} shaders)')
                except (OSError, ValueError, TypeError, KeyError) as e:
                    say(f'[RED] shared shader cache bundle for this key is not whole ({e}): translating here')
                    nsp.rmtree(staged); nsp.rmtree(staged_report)
                else:
                    nsp.swap_in(staged, self.dmsv)
                    staged_report.replace(published_report)
                    product_cache.stamp(kf, key, self.dmsv, note, complete=complete, companions=(published_report,))
                    prune_shader_checkpoints(self.work / 'shader')
                    self.note_reused(f'bundle de shaders completo de la caché compartida ({note})')
                    PROG.end(f'{note}, reused from the shared shader cache (inputs unchanged)'); return
        tmp = self.dmsv.with_name('shaders.dmsv.partial'); nsp.rmtree(tmp)
        report = Path(str(tmp) + '.report.json'); nsp.rmtree(report)
        def line(s):
            if p := shader_progress(s): PROG.set(step=p[0], done=p[1], total=p[2], note=p[3])   # the export's own count: the stage shows how far it has come
            elif m := re.match(r'(translating|compressing) (\d+) shaders', s): PROG.set(step=f'{m.group(1)} {int(m.group(2)):,} shaders')   # compressing: the bundle's SPIR-V (dmsv.py)
            elif s.startswith('[RED] '): say(s)
        workers, avail = self.translation_workers()   # read again: the split in front may have taken some memory
        # The speed plan (porter/memory.py plan): the proven worker count the free memory affords,
        # fixed for the whole stage -- growing toward one per core overshot on the Nova 10 (the
        # growth check read free memory while workers were between batches and a peak measured on
        # a finished child, then eight .NET processes contended for 4 big + 4 little cores, swap
        # and heat: slower than four, and the system closed it). --jobs still caps the ceiling.
        start, cap, batch = self.shader_plan(avail)
        free = 'the device reports no memory' if avail is None else f'{avail:.0f} MB free'
        temp = prep_guard.thermal_celsius()
        say(f'shader translation: {start} worker(s), batches of {batch} '
            f'({memory.basis(avail, self.o.low_mem)}; {free}'
            f'{"; SoC " + format(temp, ".0f") + " °C" if temp is not None else ""})')
        shader_stage_log(self.logs, 'translate', workers=start, batch=batch)
        # The checkpoint: one stable folder, entries keyed by their job's stem, so a system kill
        # loses only the batches in flight, a retry resumes, and an app update never throws the
        # paid-for entries away. The bundle itself is still only swapped in whole below -- a kill
        # never marks a half bundle ready.
        checkpoint = shader_checkpoint(self.work / 'shader', key)
        prune_shader_checkpoints(self.work / 'shader', keep=checkpoint)
        resumed = len(list(checkpoint.glob('*.ok'))) if checkpoint.is_dir() else 0
        if resumed: say(f'retomando la preparación de shaders: {resumed:,} entradas guardadas en el checkpoint, no se empieza de cero')
        try:
            # The shared checkpoint: one folder per translator build, beside the build folders,
            # so a shader another game (or this game in another folder) already translated under
            # the same job is reused instead of retranslated. The captures pull_captures brought
            # into cap translate into this bundle through --capture, as before.
            shared_ckpt = None
            if getattr(self, 'work_root', None) is not None:
                shared_ckpt = universal.shared_cache_dir(self.work_root) / 'shaders' / xkey[:16]
            cmd = [PY, DM / 'android/tools/shader_vk.py', pkg, tmp, '--jobs', str(cap), '--initial-jobs', str(start),
                   '--batch', str(batch),
                   # El pacer térmico de la app puede SIGSTOPear un lote hasta 120 s
                   # (prep_guard.COOL_MAX_WAIT_S) y el timeout del lote cuenta ese
                   # tiempo detenido: sin el margen, un lote pausado por calor se
                   # mata como colgado y su reintento calienta de nuevo.
                   '--batch-timeout-margin', str(120 if getattr(self.o, 'app', False) else 0),
                   '--reserve-mb', str(memory.RESERVE_MB),
                   '--dotnet', self.tools['dotnet'], '--xlate', xlate, '--capture', cap, '--report', report,
                   '--checkpoint', checkpoint,
                   '--checkpoint-salt', shader_checkpoint_salt(checkpoint, xkey)]
            if shared_ckpt is not None: cmd += ['--shared-checkpoint', shared_ckpt]
            nsp.run(cmd,
                    self.logs / 'android_shaders.log', env=self.env, on_line=line)
        except BuildError as e:
            if (reason := shader_death_reason(e)) is not None:
                raise BuildError(f'{reason} ({e})') from e
            raise
        import shader_products
        try:
            count, expected, complete = shader_products.check_bundle(tmp, json.loads(report.read_text(encoding='utf-8')))
            if input_key() != key: raise ValueError('shader inputs changed during export; port again')
        except (OSError, ValueError, TypeError, KeyError) as e:
            raise BuildError(f'invalid shader export: {e} (see {self.logs / "android_shaders.log"})') from e
        if count == 0: raise BuildError(f'no shader translated (see {self.logs / "android_shaders.log"})')
        note = f'{count:,} of {expected:,} shaders, {tmp.stat().st_size / 2**20:,.0f} MB'
        if not complete:
            # Never ready at half: no swap-in, no stamp, no checkpoint prune, no shared publish.
            # The partial bundle and its report stay beside the checkpoint for diagnosis, and
            # preparing again resumes from the checkpoint (only the missing shaders translate).
            say('[RED] ' + note + f', {expected - count:,} failed (see shaders.dmsv.report.json)')
            raise ShaderIncomplete(
                f'preparación incompleta: faltan {expected - count:,} de {expected:,} shaders; '
                f'el juego no quedó listo. Volvé a preparar: retoma del checkpoint y solo traduce '
                f'los que faltan, sin empezar de cero (detalle en {self.logs / "android_shaders.log"})')
        nsp.swap_in(tmp, self.dmsv)
        report.replace(published_report)
        product_cache.stamp(kf, key, self.dmsv, note, complete=complete, companions=(published_report,))
        prune_shader_checkpoints(self.work / 'shader')   # the bundle is whole and stamped: the checkpoint has done its work
        if getattr(self, 'work_root', None) is not None:
            universal.publish_bundle(universal.shared_cache_dir(self.work_root), key, self.dmsv, published_report, note)
        PROG.end(note)
        for d in (self.work / 'tmp').glob('shvk_*'): nsp.rmtree(d)   # the translator's work folders

    def translator(self):
        """The shader translator (dm/gfx/tools/dmsh_xlate over dm/third_party/ryujinx) built from the repository's source with the player's .NET SDK, once for every game,
        in <user dir>/tools/dmsh_xlate: (dmsh_xlate.dll, the source's key). Not the iOS chain's prebuilt dm/gfx/tools/dmsh_xlate_bin, which only a Mac can rebuild
        (its lock fingerprints Apple's Metal compiler): Android takes a translator fix as soon as it is in the source.
        A build made for the phone (NX2A_DMSH_XLATE) is used as it is: the phone has no SDK to restore the packages with (no network) and its NuGet settings
        read never ends, so the phone does not build the translator but runs one that was built for it"""
        pre = os.environ.get('NX2A_DMSH_XLATE') or (NXNATIVE.parent / 'tools' / 'dmsh_xlate')   # the build shipped with the phone
        if not Path(pre).is_dir() and not _has_network() and not _packages_cached():
            # without the prebuilt the translator has to be built here, and the restore needs the network: on the
            # phone that is a wait of minutes for a name server that never answers
            raise BuildError('the prebuilt shader translator is missing and the packages cannot be restored '
                             '(no network): the app was built without the C# tools (build_nx_extract.py needs '
                             'the .NET SDK)')
        if Path(pre).is_dir():
            src = Path(pre)
            if not (src / 'dmsh_xlate.dll').is_file(): raise BuildError(f'NX2A_DMSH_XLATE has no dmsh_xlate.dll: {src}')
            out = paths.user_dir() / 'tools/dmsh_xlate'
            # Preparación rápida: copiar el árbol del traductor en cada
            # preparación es flash sin sentido si ya está byte a byte; el
            # inventario por contenido decide, y solo se copia si cambió.
            try:
                same = out.is_dir() and product_cache.inventory(out) == product_cache.inventory(src)
            except (OSError, ValueError):
                same = False
            if same:
                self.note_reused('traductor de shaders ya instalado (sin recopia)')
            else:
                nsp.rmtree(out); shutil.copytree(src, out)
            # The bytes, not their times: installing a new APK re-extracts the shipped translator with fresh mtimes,
            # and a stat key would then translate every shader again (FINAL FANTASY RESONANCE: 73,512 shaders).
            key = nsp.fingerprint(product_cache.inventory(out), ('cmd', ['dmsh_xlate', 'prebuilt']), env=self.env)
            return out / 'dmsh_xlate.dll', key
        return build_translator(self.tools['dotnet'], self.env, self.logs)

    def host(self):
        if self.o.universal:
            return self.universal_host()
        out = self.aw / ('host-debug' if self.o.debug else 'host')
        if on_linux():   # the launcher's line: a Linux ELF the launcher runs itself (dm/linux/'s front, the machine's compiler), no NDK anywhere
            PROG.stage('host', step="the machine's own compiler")
            nsp.run(linux_host_args(self.g.id, out, self.effective_jobs(), release=not self.o.debug),
                    self.logs / 'linux_host.log', env=self.env)
            self.so = out / 'dmhost'
        else:
            # Jugar sin portear (Fase 2): the prebuilt host objects the CI packed in the tool tree (tool/host-objs/<fingerprint>/). When they are
            # there, build.py compiles only the 19 per-game sources and links them with the objects; when they are not there -- or they do not match
            # the current sources/flags/NDK -- it falls back to today's full compile (the port never breaks over this). Fase 3: the stage says which
            # path the port takes; the step uses the same condition as the --use-prebuilt-objs flag, so a fallback build.py prints its reason to
            # android_host.log (the stage cannot know the fingerprint verdict before the run).
            host_objs = DM.parent.parent / 'host-objs'
            PROG.stage('host', step='linking the prebuilt objects' if host_objs.is_dir() else f'NDK {self.tools["ndk"].name}')
            nsp.run(self.build_cmd(out, ['--play' if self.o.app else '--lib']
                                   + (['--adrenotools'] if not prebuilt_loader() else [])
                                   + (['--use-prebuilt-objs', str(host_objs)] if host_objs.is_dir() else []))
                    + ([] if self.o.debug else ['--release']), self.logs / 'android_host.log', env=self.env)
            self.so = out / 'libdmhost.so'   # --play (the app's :play runtime, with the app's JNI entry) and --lib (the APK's front) both produce this name
        if not self.so.is_file(): raise BuildError(f'build.py made no {self.so}')
        ph = out / 'gen' / self.g.id / 'game_profile.h'   # the profile the host was built from, for the data pack (porter host compares it with its checkout's)
        self.profile_h = hashlib.sha256(ph.read_bytes()).hexdigest() if ph.is_file() else None
        self.host_key = self.profile_h or ''
        PROG.end(f'{self.so.stat().st_size / 2**20:.1f} MB')

    def universal_host(self):
        """The one universal host (build.py --universal): built once with neutral defaults, then reused by every universal
        pack -- the game's constants travel in the pack's game.cfg, not in the library. The cache lives beside the build
        folders (<work root>/universal-host) and its stamp is the per-game sources' contents plus the prebuilt objects'
        fingerprint when they are there: a changed host source or a new environment rebuilds it, a new game does not."""
        out = self.work_root / ('universal-host-debug' if self.o.debug else 'universal-host')
        self.so = out / ('dmhost' if on_linux() else 'libdmhost.so')
        self.profile_h = None   # no profile header: porter host / rebuild-runtime read the manifest's universal mark instead
        host_objs = DM.parent.parent / 'host-objs'
        stamp = out / 'universal-host.stamp'
        key = hashlib.sha256()
        for rel in ('android/build.py', 'android/host_objs.py', 'host/dm_game_cfg.h', 'host/dm_game_cfg.c'):
            p = DM / rel
            key.update(p.read_bytes() if p.is_file() else b'missing')
        if host_objs.is_dir():
            for m in sorted(host_objs.glob('*/host-objs.json')): key.update(m.read_bytes())
        key = key.hexdigest()
        self.host_key = key   # persistencia: viaja en el sello del paquete
        if self.so.is_file() and stamp.is_file() and stamp.read_text().strip() == key:
            PROG.stage('host', step='the universal host, reused')
            PROG.end(f'{self.so.stat().st_size / 2**20:.1f} MB (one host for every game)')
            say('host: the universal host is reused (built once; this game\'s constants travel in the pack\'s game.cfg)')
            return
        if on_linux():
            PROG.stage('host', step="the universal host, the machine's own compiler")
            cmd = [PY, DM / 'android/build.py', '--universal', '--out', out, '--jobs', str(self.effective_jobs()),
                   '--os', 'linux', '--gfx', 'vk', '--exe'] + ([] if self.o.debug else ['--release'])
        else:
            PROG.stage('host', step='the universal host' + (' (linking the prebuilt objects)' if host_objs.is_dir() else f' (NDK {self.tools["ndk"].name})'))
            cmd = [PY, DM / 'android/build.py', '--universal', '--out', out, '--jobs', str(self.effective_jobs()),
                   '--ndk', str(self.tools['ndk']), '--play' if self.o.app else '--lib'] \
                + (['--adrenotools'] if not prebuilt_loader() else []) \
                + (['--use-prebuilt-objs', str(host_objs)] if host_objs.is_dir() else []) \
                + ([] if self.o.debug else ['--release'])
        nsp.run(cmd, self.logs / 'android_host.log', env=self.env)
        if not self.so.is_file(): raise BuildError(f'build.py --universal made no {self.so}')
        out.mkdir(parents=True, exist_ok=True); stamp.write_text(key + '\n')
        PROG.end(f'{self.so.stat().st_size / 2**20:.1f} MB (one host for every game)')

    def apk(self):
        if self.o.app:   # the app's mode: the pack is the only artifact, the app runs the game itself
            self.result['mode'] = 'app'
            return
        PROG.stage('APK')
        stem = app_stem(self.g, self.app_name)
        self.apk_path = self.o.out / f'{stem}.apk'; self.o.out.mkdir(parents=True, exist_ok=True)
        icon = self.icon()
        code = version_code(self.pkg_ver, self.o.vercode_offset)
        if self.o.vercode_offset: say(f'versionCode {code} ({self.pkg_ver} + 1 + offset {self.o.vercode_offset})')
        external = self.external_activity() if self.o.external_display or self.o.native_keyboard else []
        driver = self.o.vulkan_driver
        if driver and driver.name != driver_lib_name(driver):   # packed under a lib*.so name (driver_lib_name), copied beside the host library
            driver = self.so.parent / driver_lib_name(driver); shutil.copyfile(self.o.vulkan_driver, driver)
            say(f'--vulkan-driver: {self.o.vulkan_driver.name} is packed as {driver.name} (Android extracts only lib*.so libraries)')
        nsp.run([PY, DM / 'android/apk/mkapk.py', self.so, self.apk_path, paths.signing_key(), '--package', self.package, '--label', self.app_name, '--lib', 'dmhost',
                 '--version-code', str(code), '--version-name', self.display]
                + (['--landscape'] if self.ap.landscape else []) + icon + self.theme() + self.ui_font() + external + ([] if self.o.debug else ['--release'])
                + (['--game-mode-performance'] if getattr(self, 'gl', None) is False else [])   # only NVN implements the mode's pacing policy; GL keeps OEM interventions
                + [a for f in dict.fromkeys(str(f) for f in (self.drivers() + self.loader_libs() + self.loader_so()
                                                             + ([driver] + [self.so.parent / n for n in ADRENOTOOLS_LIBS] if driver else []))) for a in ('--extra-so', f)]
                + (['--dex', str(dex)] if (dex := launcher_dex()) else []),
                self.logs / 'android_apk.log', env=self.env)
        self.result['apk'] = str(self.apk_path)
        PROG.end(f'{self.apk_path.name}, {self.apk_path.stat().st_size / 2**20:.1f} MB')

    def theme(self):
        """The on-screen gamepad's theme: only the game's own pack goes in the APK (dm/android/themes/themes.tsv maps title IDs to packs; a game with no row
        gets the ergo pack), as assets/overlay/ (theme.tsv and an atlas per layout), which the app reads at its first frame (dm/android/overlay_theme.c)"""
        files = self.theme_files()
        if not files: return []
        self.result['theme'] = android_profile.theme(self.g.id).name; say(f'gamepad theme: {self.result["theme"]}')
        return [a for name, src in files.items() for a in ('--asset', f'{name}={src}')]

    def data(self):
        PROG.stage('data pack', step='button-icon font')
        font_env, font_files = self.button_font()
        shared_env, shared_files = self.shared_font()
        font_env, font_files = font_env + shared_env, {**font_files, **shared_files}
        dst = self.data_dir()
        # Persistencia: datapack.build regenera env.txt entero y borra el
        # paquete anterior (salvo saves). Las filas del jugador (idioma,
        # driver manual, interruptores) y su settings.txt se guardan acá y
        # vuelven al paquete nuevo: repreparar no le borra sus elecciones.
        old_env_text = ''
        old_settings_text = None
        try:
            if (dst / 'env.txt').is_file():
                old_env_text = (dst / 'env.txt').read_text(
                    encoding='utf-8', errors='replace')
            if (dst / 'settings.txt').is_file():
                old_settings_text = (dst / 'settings.txt').read_text(
                    encoding='utf-8', errors='replace')
        except OSError:
            pass
        files = {**self.fps_files, **font_files}
        host = icon = None; drivers = []
        romfs, romfs_at, zenv = self.game / 'RomFS', None, []
        # KVPK (docs/PAQUETE_COMPRIMIDO.md): el RomFS de la preparación clásica que ya funciona se empaqueta
        # y se verifica ANTES de armar el paquete, en un archivo de paso junto a él; recién con el paquete
        # armado entra como romfs.kvpk en su carpeta (env.txt ya lo nombra) y solo entonces se poda la
        # extracción. Si algo falla, el paquete que se arma es el clásico y la extracción queda intacta.
        kvpk_env, kvpk_staged, kvpk_final, kvpk_no_zstd = [], None, dst / 'romfs.kvpk', False
        if getattr(self.o, 'romfs_kvpk', False) and self.container_wanted():
            say('contenedor NXZR: gana sobre el KVPK legado; el RomFS va en el árbol NXZR, sin romfs.kvpk')
        if getattr(self.o, 'romfs_kvpk', False) and not self.container_wanted():
            if getattr(self.o, 'mount_romfs', ''):
                say('KVPK: --romfs-kvpk wins over --mount-romfs, the dump is not mounted and env.txt carries no DM_ROMFS_MOUNT')
            if not romfs.is_dir():
                say('[RED] KVPK: this game has no extracted RomFS folder to pack; the pack is the classic one')
            elif not romfs_pack.zstd_mod():
                kvpk_no_zstd = True
                say(f'[RED] KVPK: Python {sys.version_info[0]}.{sys.version_info[1]} has no compression.zstd (3.14+) and no backports.zstd (pip install backports.zstd); '
                    'the pack is the classic one and the extracted RomFS stays intact')
            else:
                staged = dst.with_name(dst.name + '.romfs.kvpk')
                try:
                    PROG.set(step='packing the RomFS (KVPK)', done=0, total=1, unit='B')
                    stats = kvpk_pack.pack_tree(romfs, staged, self.effective_jobs(),
                                                progress=lambda d, t: PROG.set(step='packing the RomFS (KVPK)', done=d, total=t, unit='B'))
                    PROG.set(step='verifying the KVPK package', done=0, total=1, unit='B')
                    kvpk_pack.verify(staged, romfs)
                except Exception as e:
                    say(f'[RED] KVPK: packing or verifying the RomFS failed ({type(e).__name__}: {e}); '
                        'the pack is the classic one and the extracted RomFS stays intact')
                    staged.unlink(missing_ok=True)
                else:
                    kvpk_staged, kvpk_env = staged, [f'DM_ROMFS_KVPK={kvpk_final}']
                    say(f'KVPK: RomFS packed and verified byte for byte, {stats["files"]:,} files, '
                        f'{stats["raw"] / 2**30:.1f} GB -> {stats["packed"] / 2**30:.1f} GB in romfs.kvpk; '
                        'the extracted RomFS is pruned once the pack is made')
        mount_dumps, mount_why = (None, '') if kvpk_staged else mount_request(getattr(self.o, 'mount_romfs', ''), self.fam)
        # Contenedor NXZR verificado (KYVREN 1.3 Fase 3): el default de la
        # preparación universal. El RomFS extraído se empaqueta en
        # streaming (pack_container, la única llamada a
        # porter/stream_pack.py, delete_raw=True) y el paquete lee el
        # árbol con DM_ROMFS + DM_ROMFS_ZSTD=1: cero NCA y cero BKTR en
        # runtime. Si el contenedor no puede empezar (pack_container
        # devuelve None), mount_dumps y el clásico de abajo quedan
        # exactamente como estaban; si empaquetar falla tras el reintento,
        # pack_container levanta y la preparación se detiene para reanudar.
        container_stats = None
        if self.container_wanted() and not kvpk_staged:
            container_stats = self.pack_container(romfs)
            if container_stats:
                romfs, zenv = Path(container_stats['tree']), ['DM_ROMFS_ZSTD=1']
                if mount_dumps:
                    say('contenedor NXZR: gana sobre el montaje; los dumps no se montan y env.txt no lleva DM_ROMFS_MOUNT')
                mount_dumps = None
        self.romfs_container_stats = container_stats
        if getattr(self.o, 'mount_romfs', '') and not mount_dumps and not kvpk_staged and not container_stats:
            say(f'[RED] Modo Montaje: rom will not be mounted: {mount_why}; the pack is the classic one (the extracted RomFS folder serves rom)')
        mount_cache_mode = bool(mount_dumps and self.o.app and self.o.universal)
        # Fase 6: DLC dumps in the mount list serve their aoc index from the
        # originals; in modules-in-cache mode the extracted aoc folder is
        # pruned with the RomFS and the pack names the owned indices.
        aoc_mounted = sorted({t & 0xFFF for t, _v, _p in self.fam.get('dlc') or []}) if mount_cache_mode else []
        if mount_dumps:
            layers = ' + '.join(str(d) for d in mount_dumps)
            say(f'Modo Montaje: rom will be read from the original dump(s) {layers} (DM_ROMFS_MOUNT in env.txt, with your prod.keys named in DM_MOUNT_KEYS); '
                'no zstd RomFS copy is made and the pack carries no RomFS. '
                + ('The extracted RomFS stays as the visible classic fallback (DM_ROMFS) until the mount is verified in play and the player deletes the classic pack from the game screen; do not delete or move the original dumps'
                   if mount_cache_mode and getattr(self.o, 'mount_keep_extracted', False) else
                   'The extracted RomFS is pruned once the pack is made and only the modules stay in cache (Fase 5), '
                   'so there is no extracted fallback folder: do not delete or move the original dumps'
                   if mount_cache_mode else
                   'The extracted folder stays as the fallback if the dumps cannot be mounted, '
                   'so do not delete or move the original dumps'))
            if aoc_mounted:
                say(f'Modo Montaje: DLC {aoc_mounted} will be read from the original dumps too; the extracted aoc folder is pruned with the RomFS')
        if not mount_dumps and not kvpk_staged and not container_stats and not kvpk_no_zstd and romfs_pack.wanted(getattr(self.o, 'romfs_zstd', None), getattr(self.o, 'universal', False), getattr(self.ap, 'romfs_zstd', False)) and romfs.is_dir():   # packed copies of the files that compress, made once into the build folder; the rest stay links to the extraction (mount mode Fase 1: the universal route packs by default, --no-romfs-zstd turns it off)
            PROG.set(step='compressing the RomFS', done=0, total=1, unit='B')
            nf, npk, raw, out = romfs_pack.pack_tree(romfs, self.aw / 'romfs_zstd' / self.pkg_ver, self.effective_jobs(), progress=lambda d, t: PROG.set(step='compressing the RomFS', done=d, total=t, unit='B'))
            say(f'RomFS compressed: {npk:,} of {nf:,} files packed, {raw / 2**30:.1f} GB -> {out / 2**30:.1f} GB on the device')
            romfs, zenv = self.aw / 'romfs_zstd' / self.pkg_ver, ['DM_ROMFS_ZSTD=1']
        if self.o.app:   # the app runs the game itself: the pack carries what the APK used to (the host with the player's entry, the drivers, the icon, the gamepad's theme)
            # the app's mode: the pack points at the build folder's own RomFS instead of copying it (the same game twice on the phone is too much).
            # The pack's env.txt says where the host reads it from, and the manifest says the same, so the app knows the pack needs that folder.
            # A game without a RomFS (an OpenGL ES one) has none to point at: the pack keeps no RomFS, as before.
            # With the RomFS compressed (android.tsv romfs zstd) it points at the packed folder in the build workspace, which is where the packer wrote it.
            if kvpk_staged:
                romfs_at, romfs = None, None   # KVPK: rom is read from romfs.kvpk (DM_ROMFS_KVPK), no RomFS folder in or beside the pack
            elif mount_cache_mode and getattr(self.o, 'mount_keep_extracted', False) and romfs.is_dir():
                romfs_at, romfs = str(romfs), None   # polish: DM_ROMFS names the kept classic fallback; the mount is preferred, this folder only serves if mounting fails
            elif mount_cache_mode:
                romfs_at, romfs = None, None   # Fase 5: no DM_ROMFS fallback row; the extracted RomFS is pruned below
            elif romfs is not None and romfs.is_dir():
                romfs_at, romfs = str(romfs), None
            # The runtime does not go into the pack when the app gave a runtimes folder (NX2A_RUNTIMES):
            # the host and the loader's hooks go to the app's private folder instead, one folder per title
            # ID (the build options are compiled into the host, so every game carries its own), with the
            # build marker (build.json) beside them. The pack keeps the game's data and the icon and the
            # gamepad's theme; a manifest without a 'host' key reads as this layout. Without the folder
            # (the desktop tool, the upstream engine) the runtime stays in the pack, as before.
            runtimes = os.environ.get('NX2A_RUNTIMES', '').strip()
            if runtimes:
                from porter.runtime_update import build_marker, write_marker
                target = Path(runtimes) / self.g.id.lower()

                def copy_into(src, name):
                    # 拷贝语义（原子写）：宿主、钩子与驱动在构建树/工具树里还有正本，
                    # 移走会让之后的移植与重建找不到它们。
                    target.mkdir(parents=True, exist_ok=True)
                    pending = target / (name + '.part')
                    with src.open('rb') as f, pending.open('wb') as dst:
                        shutil.copyfileobj(f, dst)
                        dst.flush()
                        os.fsync(dst.fileno())
                    os.replace(pending, target / name)

                copy_into(self.so, 'libdmhost.so')
                for lib in self.loader_libs():   # the loader's four hooks, the only managed parts beside the host
                    copy_into(lib, lib.name)
                if self.o.vulkan_driver:   # a driver the player picked for this port loads from the same folder
                    copy_into(self.o.vulkan_driver, driver_lib_name(self.o.vulkan_driver))
                write_marker(target / 'build.json', build_marker(getattr(self, 'profile_h', None), romfs_at or ''))   # the RomFS is not in the pack: the marker says where the host reads it from
            else:
                host = 'host/dmhost' if on_linux() else 'host/libdmhost.so'
                files[host] = self.so
                if not on_linux():   # the loader's four hooks travel with the host on Android; Linux runs the system's Vulkan driver
                    for d in self.loader_libs(): files[f'drivers/{d.name}'] = d
                drivers = sorted({f'drivers/{d.name}' for d in self.loader_libs()}) if not on_linux() else []
            # 档案随包走：构建这份宿主实际用的**整个档案目录**（实验性是派生/扩容后的副本，含
            # shader_map 等数据表——指纹按目录整体计算，缺文件会让重建误判漂移）写进包内
            # profile/<title ID>/，重建运行库时它是第一候选——导出、导入与 PC 的包因此自给自足。
            # A universal pack carries no profile: its constants are the pack's game.cfg (below).
            if not self.o.universal:
                for src in sorted(self.g.dir.iterdir()):
                    if src.is_file():
                        files[f'profile/{self.g.id}/{src.name}'] = src
            if theme := self.theme_files(): files.update(theme)
            if src := self.icon_png(): icon = 'icon.png'; files[icon] = src
            for d in self.drivers(): files[f'drivers/{d.name}'] = d
            if self.drivers(): drivers = sorted({f'drivers/{d.name}' for d in self.drivers()})
        if kvpk_staged: romfs = None   # KVPK outside the app mode too: the pack carries romfs.kvpk, not the RomFS tree
        game_cfg = None
        if self.o.universal:
            # The deductions, refined by the rewrite (provisional_prep / refine_after_rewrite updated the scratch profile),
            # stated for the universal host. A missing required deduction is a porter bug: say so instead of shipping it.
            rows, _, notes, _ = universal.apply_adjustments(
                universal.rows_of(self.g), getattr(self, 'universal_adjustments', []))
            try:
                game_cfg = universal.game_cfg(rows, getattr(self, 'universal_graphics', None),
                                              heap_api=getattr(self, 'universal_heap_api', False), notes=notes)
            except ValueError as e:
                raise BuildError(str(e)) from e
            say('game.cfg: the deduced constants travel in the pack (no profile); the host logs each one it applies')
        if getattr(self, 'dmsv', None) is not None and not Path(self.dmsv).is_file():
            raise BuildError('preparación incompleta: el paquete de shaders no está en su lugar; '
                             'el juego no quedó listo. Volvé a preparar: los shaders ya traducidos se reutilizan')
        man = datapack.build(dst, profile=self.ap, version=self.pkg_ver, display=self.display, patched=self.patched, romfs=romfs, romfs_at=romfs_at, shaders=self.dmsv,
                             romfs_mount=mount_env_value(mount_dumps) if mount_dumps else None, mount_keys=str(self.o.keys) if mount_dumps else None,
                             romfs_container=container_stats,
                             aoc_mounted=aoc_mounted,
                             game_cfg=game_cfg,
                             aoc=None if aoc_mounted else self.aoc, sysdata=self.sysdata, language=self.lang, languages=getattr(self, 'languages', ()), package=self.package, env=(self.universal_env() if self.o.universal else []) + self.fps_env + font_env + zenv + kvpk_env + self.texture_env() + (['DM_VK_MT_REPLAY=1'] if self.o.mt_replay else [])                             + (['DM_MENU_BUTTON=0'] if self.o.no_menu_button else [])
                             + ([f'DM_VK_DRIVER={driver_lib_name(self.o.vulkan_driver)}'] if self.o.vulkan_driver else [])
                             + ([self.driver_auto] if getattr(self, 'driver_auto', None) else []),   # Sistema Dual Fase 1: the auto-driver request; the app acts on it, a manual driver row wins
                             settings={**(TOUCH_SETTINGS if self.o.touch else {}),
                                       **({'fps_target': str(self.pack_fps_target)} if getattr(self, 'pack_fps_target', None) is not None else {}),
                                       **({'universal_learn': '1' if self.learn_applies else '0'}
                                          if getattr(self, 'o', None) is not None and getattr(self.o, 'universal', False)
                                          and getattr(self, 'learned', None) is not None else {})} or None,
                             files=files, text={**self.lists(), **({universal.USER_EXCEPTIONS_FILE: universal.user_exceptions_text(self.universal_user)} if getattr(self, 'universal_user', None) else {})}, icon=icon, drivers=drivers, profile_h=getattr(self, 'profile_h', None),
                             exe=host if on_linux() else None,   # the launcher's line: the manifest names the ELF the launcher runs
                             pack_base=str(dst) if self.o.app else None,   # the app's mode: the pack lives in the app's own folder, not in the app's files folder
                             progress=lambda what, done, total: PROG.set(step=f'linking {what}', done=done, total=total, unit='B'))
        self.data_path = dst; self.result['data'] = str(dst)
        if container_stats:
            self.result['romfs_container'] = container_stats['tree']
            # La extracción clásica NO se poda en esta fase: queda intacta
            # como respaldo (--romfs-classic vuelve a ella sin re-extraer)
            # hasta que el contenedor esté verificado jugando en el
            # teléfono, como el pulido del montaje. Podarla ahora además
            # obligaría a re-extraer el juego entero en cada repreparación
            # (extract() reusa por el marcador del RomFS); el ahorro de
            # espacio llega con la preparación liviana/sello del contenedor
            # o borrando el clásico desde la app tras verificarlo.
            if self.o.app:
                say('contenedor NXZR: el RomFS extraído clásico queda intacto como respaldo; '
                    'se puede borrar cuando el contenedor esté verificado jugando')
        if kvpk_staged:
            # el paquete está entero y env.txt ya nombra romfs.kvpk: el archivo verificado entra en su
            # carpeta y recién ahora se poda la extracción y su copia romfs_zstd (nunca el DLC, los
            # guardados, los módulos ni los shaders: prune_extracted_romfs sin prune_aoc)
            os.replace(kvpk_staged, kvpk_final)
            self.result['romfs_kvpk'] = str(kvpk_final)
            man_path = dst / datapack.MANIFEST   # el manifiesto cuenta el paquete entero: romfs.kvpk entró después de datapack.build
            try:
                man = json.loads(man_path.read_text(encoding='utf-8'))
                man['romfs_kvpk'] = kvpk_final.name
                man['files'] = man.get('files', 0) + 1
                man['bytes'] = man.get('bytes', 0) + kvpk_final.stat().st_size
                man_path.write_text(json.dumps(man, indent=2), encoding='utf-8')
            except (OSError, ValueError):
                pass   # env.txt ya nombra el paquete; un manifiesto sin contar no debe tumbar un port bueno
            freed = mount_cache.prune_extracted_romfs(self.work)
            say(f'KVPK: extracted RomFS and its romfs_zstd copy pruned, {freed / 2**30:.2f} GB freed; '
                f'rom is read from {kvpk_final} (DM_ROMFS_KVPK in env.txt)')
        if not kvpk_staged and kvpk_final.is_file():
            # Volver a clásico (o repreparar sin --romfs-kvpk): un romfs.kvpk
            # de una preparación anterior no debe resucitar el estado
            # comprimido por presencia; el paquete clásico recién armado
            # manda y el archivo viejo se va.
            kvpk_final.unlink()
            say('KVPK: stale romfs.kvpk removed; this pack is classic again')
        if mount_cache_mode:
            # Modo Montaje Fase 5, «módulos en caché»: the pack is whole, so the extracted RomFS
            # goes. What stays is cache the next preparation reuses without extracting (the stamp
            # says what it is and which dumps it belongs to); Fase 6 prunes the extracted DLC too
            # when its dumps are mounted, and sysdata keeps its own folder.
            keep_extracted = bool(getattr(self.o, 'mount_keep_extracted', False))
            if keep_extracted:
                # Polish: no RomFS prune here. The extracted RomFS (and
                # its zstd copy) is the player's working classic pack; it
                # goes only from the game screen, after the mount is
                # verified in play and the player taps delete. Mounted
                # DLC still prunes alone: it is read from its dumps.
                freed = mount_cache.prune_extracted_aoc(self.work) if aoc_mounted else 0
            else:
                freed = mount_cache.prune_extracted_romfs(self.work, prune_aoc=bool(aoc_mounted))
            fp = mount_cache.dump_fingerprint(mount_dumps[0])
            nro_tsv = self.patched / 'nro.tsv'
            mount_cache.write_stamp(self.work, {
                'title_id': self.g.id, 'version': self.pkg_ver,
                'dump': str(mount_dumps[0]), 'dump_size': fp['size'], 'dump_mtime_ns': fp['mtime_ns'],
                'dumps': [{'path': str(d), **mount_cache.dump_fingerprint(d)} for d in mount_dumps],
                'gl': bool(getattr(self, 'gl', False)),
                'graphics': getattr(self, 'universal_graphics', None),
                'app_name': self.app_name, 'display': self.display,
                'languages': list(getattr(self, 'languages', ())), 'lang': self.lang,
                'modules': list(self.g.words('modules')),
                'nros': [line.split('\t')[0] for line in nro_tsv.read_text(encoding='utf-8').splitlines()
                         if line and not line.startswith('#') and not line.startswith('refused\t')] if nro_tsv.is_file() else [],
                'aoc': bool(self.aoc) or bool(aoc_mounted), 'aoc_mounted': aoc_mounted,
                'sysdata': bool(self.sysdata),
                'sysdata_ids': [f'{t:016x}' for t in getattr(self, 'sysdata_ids', ())] if self.sysdata else [],
                # Sistema Dual Fase 1: whether the cached rewritten modules carry the
                # FPSLocker config's code cuts, and for which build ('' = none applied)
                'fps_build': getattr(self, 'fps_build', ''), 'fps_cuts': bool(getattr(self, 'fps_cuts', False)),
                # Sistema Dual Fase 2: la huella de lo aprendido del perfil;
                # si el perfil cambia, la próxima preparación montada es
                # completa (extract) en vez de reusar módulos viejos.
                'learn_fingerprint': getattr(self, 'learn_stamp_fp', ''),
                # Sistema Dual Fase 5: la huella de las líneas aprobadas
                # por el jugador; si cambia, la próxima preparación
                # montada es completa una vez.
                'user_fingerprint': getattr(self, 'universal_user_fp', ''),
            })
            if keep_extracted:
                say('Modo Montaje: the extracted RomFS stays as the visible classic fallback '
                    f'(DM_ROMFS in env.txt{", mounted DLC pruned" if aoc_mounted else ""}); '
                    'delete the classic pack from the game screen once the mount is verified in play')
            else:
                say(f'Modo Montaje: extracted RomFS{" and DLC" if aoc_mounted else ""} pruned, {freed / 2**30:.2f} GB freed; only the modules, '
                    f'game.cfg, the shader bundle and the caches stay on disk (mount-cache.json in {self.work})')
        # Verificación final antes de marcar listo (preparación rápida): el
        # paquete armado se revisa entero (manifiesto, env.txt sin driver
        # contradictorio ni audio silenciado, excepciones en game.cfg, bundle
        # completo según su reporte) y el registro honesto viaja en el
        # paquete. Imagen y audio reales solo los prueba jugarlo: si una
        # corrida anterior lo probó se dice, si no, «sin verificar en el
        # teléfono», nunca un 100 % inventado. Un problema estructural no
        # marca listo: la preparación falla con el motivo en español.
        report = Path(str(self.dmsv) + '.report.json') if getattr(self, 'dmsv', None) else None
        problems, notes = prep_verify.verify_pack(
            dst, adjustments=getattr(self, 'universal_adjustments', []),
            # Con bundle pero sin reporte, la verificación tiene que fallar,
            # no saltarse el bundle: pasar la ruta aunque no exista.
            bundle_report=report,
            prev_verdict=getattr(self, 'prev_log_verdict', None))
        elapsed = time.time() - self._prep_t0 if getattr(self, '_prep_t0', None) else None
        record = prep_verify.record_text(self.g.id, problems, notes, elapsed_s=elapsed,
                                         reused=getattr(self, 'prep_reused', []))
        try:
            (dst / prep_verify.RECORD_FILE).write_text(record, encoding='utf-8')
            man_path = dst / datapack.MANIFEST
            man_now = json.loads(man_path.read_text(encoding='utf-8'))
            man_now['files'] = man_now.get('files', 0) + 1
            man_now['bytes'] = man_now.get('bytes', 0) + len(record.encode('utf-8'))
            man_path.write_text(json.dumps(man_now, indent=2), encoding='utf-8')
            man = man_now
        except (OSError, ValueError) as e:
            say(f'[RED] no pude escribir el registro de verificación final ({e}); el paquete sigue, '
                'pero sin ese registro')
        for note in notes:
            say(f'verificación final: {note}')
        if elapsed is not None:
            say(f'verificación final: preparación medida en {elapsed:.0f} s '
                '(meta ~5 min en juegos que no son enormes; no es una promesa)')
        if problems:
            raise BuildError('verificación final: el juego no quedó listo: ' + '; '.join(problems))
        # Persistencia: vuelven las elecciones del jugador y el paquete
        # guarda su sello de integridad (preparacion.json). Con el sello, la
        # app retoma este paquete tal cual tras instalar otra versión
        # encima, sin re-portear; solo un problema estructural reprepara y
        # solo el host se reconstruye si el entorno cambió. Best-effort: un
        # sello que no se pudo escribir no tumba un port bueno (el paquete
        # viejo sin sello se juzga por estructura).
        try:
            if old_env_text:
                env_path = dst / 'env.txt'
                merged = pack_reuse.preserve_player_env(
                    old_env_text,
                    env_path.read_text(encoding='utf-8', errors='replace'))
                env_path.write_text(merged, encoding='utf-8', newline='\n')
            if old_settings_text is not None:
                (dst / 'settings.txt').write_text(
                    old_settings_text, encoding='utf-8', newline='\n')
            pack_reuse.stamp_pack(
                dst, self.g.id,
                host_key=getattr(self, 'host_key', ''),
                shader_key=getattr(self, '_shader_input_key', ''),
                env_stamp=os.environ.get('NX2A_ENV_STAMP', ''))
            say('persistencia: paquete sellado (preparacion.json); se retoma '
                'sin re-portear tras actualizar la app')
        except OSError as e:
            say(f'[RED] no pude sellar el paquete ni restaurar las filas del '
                f'jugador ({e}); el paquete sigue y se juzga por estructura')
        PROG.end(f'{man["files"]:,} files, {man["bytes"] / 2**30:.1f} GB')

    def button_font(self):
        """The stand-in for the system's Nintendo extension shared font: the controller-button icons in game text (U+E0E0 = A; Super Mario Bros. Wonder's menus showed '?' without it), which
        the host serves for shared-font type 5 (hle_sdk16.c, DM_SHARED_FONT_EXT). make_ext_font.py draws it, as the Mac and iOS builds do, made again when the tool or the letters change.
        Returns (env.txt rows, pack files); none without fontTools or a letter font, and the icons draw as '?'"""
        letters = next((Path(p) for p in LETTER_FONTS if Path(p).is_file()), None)
        try: import fontTools   # noqa: F401 (make_ext_font.py runs with this Python)
        except ImportError: letters, why = None, 'no fontTools (pip install fonttools)'
        else: why = 'no bold system font for the letters'
        if not letters: say(f'[RED] {why}: the button icons in the game\'s text draw as "?"'); return [], {}
        d = self.aw / 'font'; ttf, kf = d / 'nintendo_ext.ttf', d / 'nintendo_ext.key'
        key = nsp.fingerprint(('files', [DM / 'tools/make_ext_font.py', letters]))
        if not (ttf.is_file() and nsp.reused(kf, key) is not None):
            nsp.rmtree(kf); d.mkdir(parents=True, exist_ok=True)
            nsp.run([PY, DM / 'tools/make_ext_font.py', ttf, letters], self.logs / 'make_ext_font.log', env=self.env)
            kf.write_text(f'{key}\n')
        return [f'DM_SHARED_FONT_EXT={self.data_dir()}/nintendo_ext.ttf'], {'nintendo_ext.ttf': ttf}

    def install(self):
        if self.o.app: return   # the app's mode: no APK, the app runs the game itself
        install.install(self.apk_path, self.data_path, self.tools['adb'], self.o.device or self.cfg.get('device'), replace_signer=self.o.replace_signer,
                        romfs_at=self.o.romfs_at, romfs_push=self.o.romfs_push)

