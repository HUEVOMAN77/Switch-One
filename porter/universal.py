"""The universal pack's game.cfg: a game's constants deduced from its own files, stated for the one universal host.

Universal compatibility layer, Fase 1: any game loads without a profile. The survey already deduces the modules, the memory
partition and the engine presets from the game files (dm/games/profile_guess.py, through the provisional profile the porter
synthesizes in the build folder); this module turns those deductions into the pack's game.cfg, which the host reads at launch
(nxnative/dm/host/dm_game_cfg.c) over its neutral compiled defaults. No profile travels in the pack, and the host is the same
libdmhost.so for every game (build.py --universal).

The keys are game.tsv's own names, and only the ones the host reads at run time: CFG_KEYS below is dm_game_cfg.c's table,
held together by tests/test_universal.py. A key the deductions do not state is left out: the host keeps its neutral default
and logs every key it applied, so the run log says exactly what the layer was told and what it was not.

Fase 3 (graphics without a shader table): the shaders are discovered in the game's own files by the split's general
readers (shader_split.py, the same readers an experimental port uses) and translated on the phone by dmsh_xlate
(shader_vk.py) into the pack's shaders.dmsv -- no profile table travels, and the tables the split writes live only in
the scratch profile the deductions already use. A shader no game file holds (compiled by the game at run time) is
captured by the host at its first use (gfx_vk_shader.c vk_shader_missing, into the pack's captured_shaders/);
merge_captures() below brings those captures into the build folder before the next universal pack is made, so that
pack's bundle translates them too, and the bundle cache (product_cache, keyed on the split package, the translator
and the captures) makes every later pack reuse the translation instead of repeating it. Translating inside the host
at the very draw that first needs a shader is not done: the translator is a .NET program (dmsh_xlate.dll) the porter
runs as its own process, and the host has no .NET runtime to run it in-process; the capture-then-translate path is
the same mechanism the bundle already used for captured shaders, moved to the universal pack.

Fase 4 (sound and video): nothing new is built -- the host already recreates the whole route generally (nn::audio
AudioOut on AAudio, the AudioRenderer run in-process on the SDK's own CPU renderer, movie::Decoder with VP8/VP9 in
libvpx, H.264 and AAC on MediaCodec, Vorbis in stb_vorbis, hardware Opus swapped for the SDK's software decoder), and
Celeste's FMOD-through-AudioOut route needs no profile row. What a profile used to add is the movie frame's fast path:
DM_MOVIE_FAST (bit-exact NEON NV12->RGBA and whole-GOB block-linear copies, settings.tsv) travelled only in the two
profiles that measured it, so a universal pack's movies took the scalar path (9.9 ms a 1080p frame on an Odin 2's mid
cores). ENV_ROWS below states it for every universal pack; the app's own switch reads the row as on and the player can
still turn it off per game. The other profile rows stay out on purpose: DM_MOVIE_AUDIO_SLOTS fewer than the maximum
breaks players that hold half a second of audio, DM_MOVIE_TRUST_FRAME_BUFFER writes past a stated capacity, and
DM_AUDREN_CATCHUP_FRAMES is one game's update pattern -- each is a Fase 5 exception if a game proves it needs one.

Fase 5 (robustness): the layer holds many games without growing profiles back. A game that proves it needs one
switch a profile used to state gets one line in porter/universal_exceptions.tsv (env row, game.cfg key or its own
online SDK, with the evidence in the reason; at most MAX_EXCEPTION_LINES lines a game, identity and memory keys
refused, so an exception cannot become a profile). A failed run is recorded and recovered from instead of closing
the story: when the next universal pack is made, the previous pack's log.txt is matched against the known failure
signatures (porter/auto_profile.py FAILURE_SIGNS, the positive-signature rows only) and the adjustment is written
to <build folder>/universal-recovery.tsv and applied to that pack and every later one (alias headroom for the heap
signature, the online SDK for its refusal line; the shaders-missing line needs no adjustment, the captures are
already translated). The same log never adjusts twice (its hash is recorded), a new failure after an adjustment
escalates one step, and nothing is applied silently: every exception and recovery line is said in the port log and
written as a comment in the pack's game.cfg. The shader cache is shared: run-time captures also live in a pool
beside the build folders (<work root>/universal-shader-cache/captured/<title ID>, content-addressed names, so a
capture can only ever be the shader its name hashes to) and a translated bundle is published under its input key
(the same content fingerprint the per-folder cache uses) for the next universal pack of the same game, from any
folder, to reuse after the bundle check. Compatibility is annotable in porter/universal_compat.tsv: one row a
tested game (device, driver, mode -- classic package or Modo Montaje --, status, fps, sound, movie, exception
used), validated here; no row is written for a game nobody ran without a profile, so the list starts empty and
grows only with evidence.

Fase 2 (base services): the one partition the survey cannot finish on the phone is a game with virtual address memory
(sys_resource) that also sets a heap. profile_guess leaves it a 128 MB heap region and the Mac heap check grows it once it
sees the heap request (profile_guess.heap_signals); a universal pack has no heap check, so SetHeapSize would be refused
for any heap over 128 MB. game_cfg() grows mem_reserve instead -- the alias region keeps its deduced size, the heap region
gets the 3.25 GB a game without virtual address memory gets, and the extra is address space only (the host reserves it
PROT_NONE / NORESERVE and commits what the game maps). A game that never sets a heap keeps the deduced partition as is.
"""

# dm/host/dm_game_cfg.c cfg_keys, in its order. 'universal' itself is written by game_cfg() below.
CFG_KEYS = (
    'universal', 'title_id', 'name', 'program_id', 'modules', 'romfs_marker',
    'mem_reserve', 'mem_alias', 'mem_stack', 'app_pool', 'mem_used', 'sys_resource',
    'game_args', 'game_env', 'mem_map_limit', 'sock_loopback', 'small_vpool_sparse',
    'present_interval', 'core_preempt', 'alloc_big_align', 'fps_target', 'fps_ceiling', 'fps_hold',
    'shared_font', 'pad_layout', 'op_mode', 'perf_mode', 'feedback_snap', 'alpha_from_red',
    'tex_flush_upload', 'render_cond', 'tex_dirty_upload', 'tex_dyn_slots', 'tex_cpu_uncached',
    'gpu_timestamps', 'gpu_tick_rate', 'vconv_range', 'order_keep', 'android_tbuf_2d_row', 'device_api',
)

# What the survey deduces and the pack must state (the rest keep the host's neutral defaults): identity and the memory
# partition. A deduction missing one of these is a porter bug, not a pack: game_cfg() refuses instead of shipping a guess.
REQUIRED = ('title_id', 'name', 'program_id', 'modules', 'mem_reserve', 'mem_alias', 'mem_stack', 'app_pool')


# The env.txt rows every universal pack carries (Fase 4): host switches a profile would have stated, whose general
# form is already proven bit-exact, so no profile is needed to ask for them. Held to settings.tsv by tests/test_universal.py.
ENV_ROWS = ('DM_MOVIE_FAST=1',)


def vk_passthrough_wanted(adjustments):
    """KYVREN 1.2 Fase 4: the player turned the experimental native-Vulkan passthrough on for this game
    (DM_VK_PASSTHROUGH=1 as an env exception/recovery/user line; a later line for the same switch wins, as in
    apply_adjustments). Default off: without the line a Vulkan game is refused with its reason, exactly as before.
    The switch is per game and spends one of the MAX_EXCEPTION_LINES lines, like every exception."""
    wanted = False
    for adj in adjustments or ():
        if getattr(adj, 'kind', None) == 'env':
            key, eq, val = str(adj.value).partition('=')
            if eq and key.strip() == 'DM_VK_PASSTHROUGH':
                wanted = val.strip() not in ('', '0')
    return wanted


HEAP_REGION = 0xd0000000   # 3.25 GB: the heap region profile_guess gives a game without virtual address memory that sets a heap


def _size(rows, key):
    try:
        return int(str(rows.get(key, '')).strip(), 0)
    except ValueError:
        return None


def game_cfg(rows, graphics=None, heap_api=False, notes=()):
    """The game.cfg text for a universal pack. rows: {game.tsv key: value} as deduced from the game files (the synthesized
    profile's rows); graphics: the API the survey proved ('nvn' | 'gl' | 'vulkan' | None), recorded as a comment for the log
    reader (the host decides by the imports it resolves, not by this file); heap_api: main imports
    nn::os::SetMemoryHeapSize (profile_guess.HEAP_API), so the game sets a heap of its own. Only CFG_KEYS travel; the
    profile's other keys (shader groups, versions, store lists) are porting knowledge and stay out."""
    missing = [k for k in REQUIRED if not str(rows.get(k, '')).strip()]
    if missing:
        raise ValueError(f'the survey deductions state no {", ".join(missing)}: a universal pack cannot be made from them')
    rows = dict(rows)
    note = None
    if heap_api and _size(rows, 'sys_resource'):
        reserve, alias, stack = (_size(rows, k) for k in ('mem_reserve', 'mem_alias', 'mem_stack'))
        if None not in (reserve, alias, stack):
            heap = reserve - 0x10000000 - alias - stack   # the partition: 256 MB in front, alias, stack, heap (hle_svc.c mem_init)
            if heap < HEAP_REGION:
                rows['mem_reserve'] = f'{reserve + HEAP_REGION - heap:#x}'
                note = (f'# mem_reserve grown by {(HEAP_REGION - heap) / 2**30:.2f} GB of address space: virtual address memory '
                        f'and a heap of its own, so the heap region is {HEAP_REGION / 2**30:.2f} GB instead of the deduced '
                        f'{heap / 2**30:.2f} GB (no heap check on the phone; porter/universal.py)')
    lines = ['# Universal pack: no profile. The constants below were deduced from the game files themselves',
             '# (porter survey + dm/games/profile_guess.py) and the universal host applies them at launch',
             '# (dm/host/dm_game_cfg.c); a key not stated here keeps the host\'s neutral default, and the',
             '# run log lists every key applied. Graphics API the survey proved: ' + (graphics or 'none proven')]
    if note:
        lines.append(note)
    lines += [f'# {n}' for n in notes]   # Fase 5: the exception / recovery lines applied, stated where the log reader sees them
    lines.append('universal=on')
    for key in CFG_KEYS:
        if key == 'universal':
            continue
        value = str(rows.get(key, '')).strip()
        if value:
            lines.append(f'{key}={value}')
    return '\n'.join(lines) + '\n'


def rows_of(game):
    """{key: value} of a synthesized profile (dm/games/game.py Game): the first row of each key, tab-joined as written."""
    out = {}
    for key, values in game.rows:
        out.setdefault(key, '\t'.join(values).strip())
    return out


def merge_captures(src, dst):
    """The run-time shader captures a pack holds (src: <pack>/captured_shaders, written by the host at a shader's
    first use) brought into the build folder's capture folder (dst: <build folder>/android/captured_shaders), where
    shader_vk.py --capture translates them into the next pack's bundle. The pack is rebuilt whole, so a capture left
    only in the pack would be deleted with it; the build folder keeps captures from pack to pack. Only a capture's
    own name travels (<16 hex>.bin, the key its content hashes to; shader_vk.py checks the hash), a capture already
    in dst stays as it is, and each copy lands by rename so a killed merge leaves no half capture. Returns the
    names brought over. A missing src is no captures, not an error."""
    import hashlib, os, re, shutil
    from pathlib import Path
    src, dst = Path(src), Path(dst)
    if not src.is_dir():
        return []

    def hashes_to_name(path):
        # The name is the content's key (shader_vk.py captured()): a capture
        # whose bytes do not hash to its name is not that shader, wherever
        # it sits. The DMSC header carries control+code after 12 bytes.
        try:
            data = path.read_bytes()
        except OSError:
            return False
        if len(data) < 12 or data[:4] != b'DMSC':
            return False
        nctl, ncode = int.from_bytes(data[4:8], 'little'), int.from_bytes(data[8:12], 'little')
        body = data[12:12 + nctl + ncode]
        return len(body) == nctl + ncode and \
            hashlib.sha256(body).hexdigest()[:16] == path.name[:16]

    got = []
    for f in sorted(src.iterdir()):
        if not f.is_file() or not re.fullmatch(r'[0-9a-f]{16}\.bin', f.name):
            continue
        out = dst / f.name
        if out.is_file() and hashes_to_name(out):
            continue
        if not hashes_to_name(f):
            continue   # a corrupt capture never enters (or poisons) the pool
        # A corrupt copy already in dst is replaced by the whole one: keeping
        # it because the name exists would lose that shader for good, since
        # every later merge would skip it the same way.
        dst.mkdir(parents=True, exist_ok=True)
        tmp = dst / (f.name + f'.part{os.getpid()}')
        shutil.copyfile(f, tmp)
        os.replace(tmp, out)
        got.append(f.name)
    return got


# ---- Fase 5: one-line exceptions, failure recovery, the shared shader cache, the compatibility list ----

# An adjustment line: title ID, kind, value, reason (tab-separated; '#' comments and blank lines ignored).
# kind env: value is an env.txt row (KEY=VALUE, a settings.tsv switch); kind cfg: value is a game.cfg key=value;
# kind sdk: value is online_sdk=1 (the game needs its own online SDK kept and loaded: the scratch profile's
# online_sdk row plus DM_ONLINE_SDK=1, porter/auto_profile.py set_online_sdk); kind heap (recovery only): value is
# the alias headroom in GB the heap signature earned. The reason is the evidence and is required: a line without
# one is refused, so the table stays a record of what was proven, not a pile of guesses.
EXCEPTION_KINDS = ('env', 'cfg', 'sdk')
MAX_EXCEPTION_LINES = 3   # a game needing more than three lines needs a layer fix, not a fourth line: exceptions must not become profiles
# The game.cfg keys an exception may state: behaviour switches only. Identity, modules and the memory partition are
# deduced from the game files (or earned by the heap recovery); an exception stating them would be a profile again.
CFG_EXCEPTION_KEYS = tuple(k for k in CFG_KEYS if k not in (
    'universal', 'title_id', 'name', 'program_id', 'modules', 'romfs_marker',
    'mem_reserve', 'mem_alias', 'mem_stack', 'app_pool', 'mem_used', 'sys_resource',
    'game_args', 'game_env', 'mem_map_limit'))
HEAP_STEP_GB, HEAP_MAX_GB = 8, 48   # porter/pipeline.py ALIAS_HEADROOM / ALIAS_HEADROOM_MAX, the failure table's step and cap


class Adjustment:
    """One exception or recovery line, parsed and checked."""

    def __init__(self, title_id, kind, value, reason, source):
        self.title_id, self.kind, self.value, self.reason, self.source = title_id, kind, value, reason, source

    @property
    def key(self):
        """What the line sets, for duplicate and conflict checks: the env switch, the cfg key, the SDK, the heap."""
        if self.kind in ('env', 'cfg'):
            return self.value.split('=', 1)[0]
        return self.kind

    def line(self):
        return f'{self.title_id}\t{self.kind}\t{self.value}\t{self.reason}'

    def describe(self):
        return f'{self.source}: {self.kind} {self.value} ({self.reason})'

    def __eq__(self, other):
        return isinstance(other, Adjustment) and self.line() == other.line() and self.source == other.source

    def __repr__(self):
        return f'Adjustment({self.line()!r}, {self.source!r})'


def parse_adjustments(text, source, allow_heap=False, allow_driver=False):
    """The adjustment lines of a table (porter/universal_exceptions.tsv, or a build folder's universal-recovery.tsv),
    checked whole: a bad line raises ValueError naming it, never a half-applied table. One line per thing a game
    sets (a second line for the same switch is a conflict to resolve in the table, not a later-wins), and at most
    MAX_EXCEPTION_LINES a game in the exceptions table."""
    import re
    kinds = EXCEPTION_KINDS + (('heap',) if allow_heap else ()) + (('driver',) if allow_driver else ())
    out, seen, per_game = [], set(), {}
    for n, raw in enumerate(text.splitlines(), 1):
        line = raw.strip()
        if not line or line.startswith('#'):
            continue
        parts = [p.strip() for p in raw.split('\t')]
        if len(parts) != 4:
            raise ValueError(f'{source} line {n}: four tab-separated fields (title ID, kind, value, reason), got {len(parts)}: {raw!r}')
        tid, kind, value, reason = parts
        if not re.fullmatch(r'[0-9A-F]{16}', tid):
            raise ValueError(f'{source} line {n}: {tid!r} is not a title ID (16 uppercase hex digits)')
        if kind not in kinds:
            raise ValueError(f'{source} line {n}: kind {kind!r} is not one of {", ".join(kinds)}')
        if not reason:
            raise ValueError(f'{source} line {n}: no reason: an exception without its evidence is refused')
        if kind == 'env' and not re.fullmatch(r'DM_[A-Z0-9_]+=[^\s]+', value):
            raise ValueError(f'{source} line {n}: env value {value!r} is not a KEY=VALUE host switch')
        if kind == 'cfg':
            key, eq, val = value.partition('=')
            if not eq or not val or key not in CFG_EXCEPTION_KEYS:
                raise ValueError(f'{source} line {n}: cfg value {value!r} does not state an exception key '
                                 f'({", ".join(CFG_EXCEPTION_KEYS)})')
        if kind == 'sdk' and value != 'online_sdk=1':
            raise ValueError(f'{source} line {n}: sdk value {value!r} is not online_sdk=1')
        if kind == 'driver' and value != 'system':
            raise ValueError(f'{source} line {n}: driver value {value!r} is not system (the only safe driver a recovery may earn)')
        if kind == 'heap' and not (value.isdigit() and HEAP_STEP_GB <= int(value) <= HEAP_MAX_GB and int(value) % HEAP_STEP_GB == 0):
            raise ValueError(f'{source} line {n}: heap value {value!r} is not a headroom of {HEAP_STEP_GB}..{HEAP_MAX_GB} GB in {HEAP_STEP_GB} GB steps')
        adj = Adjustment(tid, kind, value, reason, source)
        if (tid, kind, adj.key) in seen:
            if kind != 'heap':
                raise ValueError(f'{source} line {n}: {tid} already has a {kind} line for {adj.key}: one line per switch')
            out = [a for a in out if not (a.title_id == tid and a.kind == 'heap')]   # an escalated headroom replaces the earned one
        seen.add((tid, kind, adj.key))
        per_game[tid] = per_game.get(tid, 0) + 1
        if source == 'exception' and per_game[tid] > MAX_EXCEPTION_LINES:
            raise ValueError(f'{source} line {n}: {tid} has more than {MAX_EXCEPTION_LINES} exception lines: '
                             f'fix the layer instead of growing a profile')
        out.append(adj)
    return out


def _shipped(name):
    from pathlib import Path
    return (Path(__file__).resolve().parent / name).read_text(encoding='utf-8')


def exceptions_for(title_id, text=None):
    """The shipped exceptions table's lines for one game (porter/universal_exceptions.tsv beside this module, so it
    travels in the app's porter tree; text overrides it in tests)."""
    return [a for a in parse_adjustments(_shipped('universal_exceptions.tsv') if text is None else text, 'exception')
            if a.title_id == title_id]


# Sistema Dual Fase 5: the lines the player approved in KYVREN's diagnostic card (proposed by the
# assistant, by a known rule, or written by the player; validated in the app before saving, and
# validated again here). They live in the pack as universal-user.tsv, so a repreparation reads them
# from the previous pack, applies them last (usuario > excepción > perfil > default) and writes them
# back into the new pack. The cap counts the shipped table's lines plus the player's together: the
# assistant proposing does not grow the layer a fourth line.
USER_EXCEPTIONS_FILE = 'universal-user.tsv'


def parse_user_exceptions(text, title_id, already=0, already_keys=()):
    """The player's approved lines for one game, checked line by line: (adjustments, errors).

    Local state must not block a pack (like the recovery file), so a bad, duplicate or over-cap line
    is dropped with its error named and the rest still apply; the shipped table, by contrast, is a
    porter bug and stops the pack whole. `already` is how many exception lines the game already has
    from the shipped table: the MAX_EXCEPTION_LINES cap is shared.
    `already_keys` names those lines' (kind, key) pairs: a player line that
    replaces a shipped switch (usuario > excepción) does not grow the count,
    so it is not dropped by a cap it does not spend."""
    out, errors, seen = [], [], set()
    shipped_keys = set(already_keys or ())
    spent = already
    for n, raw in enumerate((text or '').splitlines(), 1):
        line = raw.strip()
        if not line or line.startswith('#'):
            continue
        try:
            parsed = parse_adjustments(raw, 'user')
        except ValueError as e:
            errors.append(str(e))
            continue
        adj = parsed[0]
        if adj.title_id != title_id:
            errors.append(f'user line {n}: {adj.title_id} is not this game ({title_id}): dropped')
            continue
        if (adj.kind, adj.key) in seen:
            errors.append(f'user line {n}: {title_id} already has a {adj.kind} line for {adj.key}: dropped')
            continue
        replaces = (adj.kind, adj.key) in shipped_keys
        if not replaces and spent >= MAX_EXCEPTION_LINES:
            errors.append(f'user line {n}: {title_id} already has {MAX_EXCEPTION_LINES} exception lines '
                          f'(shipped table plus the player\'s): dropped, fix the layer instead')
            continue
        seen.add((adj.kind, adj.key))
        if not replaces:
            spent += 1
        out.append(adj)
    return out, errors


def find_user_exceptions(pack_root, title_id):
    """The player's lines from the previous pack, found by its manifest (the pack's name comes from
    the NACP and is not known when the preparation decides, as with universal_learn.find_pack_choice).
    No pack or no file: ('', None). Returns (text, pack folder)."""
    import json
    from pathlib import Path
    root = Path(pack_root) if pack_root else None
    if root is None or not root.is_dir():
        return '', None
    tid = str(title_id).upper()
    for manifest in sorted(root.glob('*-data/manifest.json')):
        try:
            data = json.loads(manifest.read_text(encoding='utf-8'))
        except (OSError, ValueError):
            continue
        if str(data.get('title_id', '')).upper() == tid:
            try:
                return (manifest.parent / USER_EXCEPTIONS_FILE).read_text(encoding='utf-8'), manifest.parent
            except OSError:
                return '', manifest.parent
    return '', None


def user_exceptions_text(adjustments):
    """The player's lines as the pack file carries them, written back on every repreparation."""
    lines = ['# Excepciones de una línea aprobadas por el jugador en KYVREN (Sistema Dual Fase 5).',
             '# Formato: title ID, tipo (env/cfg/sdk), valor, motivo. Máximo 3 por juego',
             '# contando la tabla con evidencia; el porter las valida y las aplica al repreparar.']
    lines += [a.line() for a in adjustments]
    return '\n'.join(lines) + '\n'


def user_exceptions_fingerprint(adjustments):
    """The mount stamp's record of the player's lines: a changed set makes the next mounted
    preparation a full one once (an sdk line keeps its NRO only when the modules are rewritten)."""
    import hashlib
    body = '\n'.join(a.line() for a in adjustments)
    return hashlib.sha256(body.encode('utf-8')).hexdigest()[:16] if body else ''


def apply_adjustments(rows, adjustments):
    """The exception and recovery lines applied over the deduced rows: (rows, env rows, notes, online SDK wanted).
    A cfg line states its key over the deduction, an env line is an env.txt row, an sdk line wants the game's own
    online SDK (and states DM_ONLINE_SDK=1), a heap line grows mem_alias and mem_reserve by its headroom (address
    space only, as porter/pipeline.py alias_headroom does for a profile) when the game declares virtual address
    memory. Every line leaves a note for the port log and the pack's game.cfg: nothing is applied silently. A
    later line for the same env switch replaces the earlier row (recovery over exception), never two rows."""
    rows = dict(rows)
    env, notes, sdk = [], [], False
    heap_max = max((int(a.value) for a in adjustments if a.kind == 'heap'), default=0)
    for adj in adjustments:
        if adj.kind == 'heap' and int(adj.value) != heap_max:
            continue   # an escalated headroom replaces the earned one, never adds to it
        if adj.kind == 'cfg':
            key, _, value = adj.value.partition('=')
            rows[key] = value
        elif adj.kind == 'env':
            env = [r for r in env if r.split('=', 1)[0] != adj.key] + [adj.value]
        elif adj.kind == 'driver':
            # Driver seguro aprendido: apaga la selección automática (Turnip)
            # y deja el del sistema; el manual del jugador sigue ganando en la
            # app (AutoDriver.kt). No es un switch DM_: es la fila de la app.
            env = [r for r in env if not r.startswith('NX2A_DRIVER_AUTO=')] + ['NX2A_DRIVER_AUTO=system']
        elif adj.kind == 'sdk':
            sdk = True
            env = [r for r in env if not r.startswith('DM_ONLINE_SDK=')] + ['DM_ONLINE_SDK=1']
        elif adj.kind == 'heap':
            gb = int(adj.value)
            alias, reserve = _size(rows, 'mem_alias'), _size(rows, 'mem_reserve')
            if _size(rows, 'sys_resource') and alias is not None and reserve is not None:
                rows['mem_alias'] = f'{alias + (gb << 30):#x}'
                rows['mem_reserve'] = f'{reserve + (gb << 30):#x}'
                notes.append(f'{adj.describe()}: mem_alias and mem_reserve grown by {gb} GB of address space')
                continue
            notes.append(f'{adj.describe()}: not applied, the game declares no virtual address memory (sys_resource)')
            continue
        notes.append(adj.describe())
    return rows, env, notes, sdk


# The failure signatures a universal pack recovers from: the positive-signature rows of porter/auto_profile.py
# FAILURE_SIGNS (a signature in the run log, never a guess from a black screen the porter cannot see). The
# adjustment each earns is the failure table's own: alias headroom, the online SDK, or no adjustment (the missing
# shaders were captured and this pack translates them, Fase 3).
RECOVERY_SIGNS = (
    ('heap_refused', ('[mem] AllocateAddressRegion', 'refused')),
    ('online_sdk', ('an online SDK (Epic Online Services), not loaded',)),
    ('shaders_missing', ('is not in the bundle',)),
)


def parse_recovery(text):
    """A build folder's universal-recovery.tsv: (adjustments, seen) where seen is {(signature, log hash)} from the
    '# recovery <signature> <hash>' lines, so the same failed log never adjusts twice."""
    seen = set()
    for raw in text.splitlines():
        parts = raw.strip().split()
        if len(parts) == 4 and parts[0] == '#' and parts[1] == 'recovery':
            seen.add((parts[2], parts[3]))
    return parse_adjustments(text, 'recovery', allow_heap=True, allow_driver=True), seen


def recovery_from_log(title_id, log_text, recorded, seen, existing=()):
    """The new recovery lines a previous run's log earns: (new adjustments, meta lines to append, notes). recorded
    is the recovery file's adjustments so far, seen its (signature, log hash) pairs, existing every adjustment
    already applied to this pack (shipped exceptions, learned profile, player's lines) so a game that already
    carries a switch -- FighterZ's three tex_* exception lines, say -- never earns a duplicate. A signature
    already adjusted for this same log does nothing; a new log with the heap signature after a headroom was
    applied escalates one step (to the cap, then says so); the online SDK is earned once; shaders missing
    earns no line, only the note that this pack translates the captures.

    Preparación rápida (2026-12-14): the failures of that day are learned the same evidenced way, never from a
    black screen alone. A black 3D scene with real draws and presents shown and a late frame probe near zero
    (FighterZ: lobby black, text visible, intro movie in colour) earns the tex_* trio as recovery lines --
    recovery, not exceptions, so the MAX_EXCEPTION_LINES cap of the shipped table is untouched and a game
    already at the cap still learns. A crash before any present was shown earns the safe driver
    (NX2A_DRIVER_AUTO=system: no automatic Turnip for this game; the player's manual driver still wins).
    Present alpha and the SDK 4 audio route are already universal in the host (alpha forced to 1 with
    composite OPAQUE, gfx_vk_present.c; SDK 4 rendered directly, hle_audren.c), so a log still showing them
    earns a note naming that, not a per-game line that would pretend to fix what the host already does.
    A log with no known signature earns nothing: the table does not guess."""
    import hashlib
    log_hash = hashlib.sha256(log_text.encode('utf-8', 'replace')).hexdigest()[:16]
    new, meta, notes = [], [], []
    heap_gb = max((int(a.value) for a in recorded if a.kind == 'heap'), default=0)
    # El SDK ya puede venir de la tabla, del perfil o del jugador: ganarlo
    # otra vez dejaría una línea sdk duplicada en universal-recovery.tsv y
    # parse_recovery rechazaría el archivo entero en la próxima preparación,
    # perdiendo toda la recuperación aprendida.
    sdk = any(a.kind == 'sdk' for a in list(recorded) + list(existing or ()))
    have = {(a.kind, a.key) for a in list(recorded) + list(existing or ())}
    for sign, signature in RECOVERY_SIGNS:
        if not all(s in log_text for s in signature) or (sign, log_hash) in seen:
            continue
        meta.append(f'# recovery {sign} {log_hash}')
        if sign == 'heap_refused':
            if heap_gb >= HEAP_MAX_GB:
                notes.append(f'recovery: the log has the heap signature again, but the alias headroom is already '
                             f'{heap_gb} GB (max {HEAP_MAX_GB} GB): no larger headroom left to try')
                continue
            heap_gb += HEAP_STEP_GB
            new.append(Adjustment(title_id, 'heap', str(heap_gb),
                                  f'the previous run log has the heap signature ({signature[0]} … refused)', 'recovery'))
            notes.append(f'recovery: the previous run was refused address space: this pack grows the alias region '
                         f'by {heap_gb} GB of headroom')
        elif sign == 'online_sdk':
            if sdk:
                notes.append('recovery: the log has the online-SDK refusal line, but the pack already loads the '
                             "game's own online SDK: no further step in the table")
                continue
            sdk = True
            new.append(Adjustment(title_id, 'sdk', 'online_sdk=1',
                                  'the previous run log has the online-SDK refusal line', 'recovery'))
            notes.append("recovery: the previous run needed the game's own online SDK: this pack keeps and loads it")
        else:
            notes.append('recovery: the previous run asked for shaders no game file holds: they were captured and '
                         "this pack's bundle translates them")
    # Lo aprendido de imagen/audio/driver se lee con el mismo lector de la
    # verificación final (porter/prep_verify.py): una sola definición de la
    # evidencia, para que aprender y verificar nunca se contradigan.
    try:
        from porter import prep_verify
    except ImportError:   # imported as a loose module (tests/tools beside it)
        import prep_verify
    verdict = prep_verify.run_log_verdict(log_text)
    if verdict['image'] == 'problema' and verdict['shown'] > 0 and verdict['draws'] > 0 \
            and ('tex_black_scene', log_hash) not in seen:
        meta.append(f'# recovery tex_black_scene {log_hash}')
        trio = ('tex_flush_upload', 'tex_dirty_upload', 'tex_cpu_uncached')
        missing = [k for k in trio if ('cfg', k) not in have]
        for key in missing:
            new.append(Adjustment(title_id, 'cfg', f'{key}=on',
                                  f"previous run black scene ({verdict['image_why']}); CPU-filled 2D textures "
                                  'never uploaded (FighterZ 2026-12-14)', 'recovery'))
        if missing:
            notes.append('recovery: la corrida anterior presentó una escena negra con draws reales: '
                         f"este paquete enciende {', '.join(missing)} (texturas CPU que nunca se subían), "
                         'sin gastar líneas de la tabla de excepciones')
        else:
            notes.append('recovery: la escena negra ya tenía tex_flush_upload/tex_dirty_upload/'
                         'tex_cpu_uncached encendidos: no se duplica nada; si sigue negra, compartí el registro')
    if verdict['driver'] == 'problema' and ('driver_crash', log_hash) not in seen:
        meta.append(f'# recovery driver_crash {log_hash}')
        if ('driver', 'driver') not in have:
            new.append(Adjustment(title_id, 'driver', 'system',
                                  'previous run crashed before any present was shown; automatic Turnip '
                                  'off for this game, system driver instead', 'recovery'))
            notes.append('recovery: la corrida anterior crasheó antes de mostrar imagen: este paquete '
                         'apaga el driver automático y usa el del sistema (el manual tuyo sigue ganando)')
        else:
            notes.append('recovery: ya estaba el driver seguro (sistema) y aun así crasheó antes de '
                         'presentar: no hay otro paso en la tabla, compartí el registro')
    if verdict['alpha'] == 'problema' and ('present_alpha', log_hash) not in seen:
        meta.append(f'# recovery present_alpha {log_hash}')
        notes.append('recovery: el registro muestra alfa de present en 0 con imagen presente; el host '
                     'actual ya fuerza alfa 1 y composite OPAQUE para todos los juegos, así que esta '
                     'preparación con el host nuevo es la corrección, sin excepción por juego')
    if verdict['audio'] == 'problema' and ('audio_route', log_hash) not in seen:
        meta.append(f'# recovery audio_route {log_hash}')
        notes.append(f"recovery: el audio de la corrida anterior tuvo problema ({verdict['audio_why']}); "
                     'la ruta SDK 4 ya va directa en el host para todos los juegos, sin excepción por '
                     'juego; si sigue sin sonido, compartí el registro')
    return new, meta, notes


def shared_cache_dir(work_root):
    """The shared shader cache beside the build folders: captured/<title ID>/ (the run-time capture pool) and
    bundles/ (translated bundles by input key). Beside, not inside, a build folder: deleting a build folder or
    making the pack from another folder keeps the cache."""
    from pathlib import Path
    return Path(work_root) / 'universal-shader-cache'


def _bundle_slot(cache_dir, key):
    import re
    from pathlib import Path
    if not key or not re.fullmatch(r'[0-9a-f]{64}', key):
        return None
    return Path(cache_dir) / 'bundles' / key[:2] / key


def publish_bundle(cache_dir, key, dmsv, report, note):
    """A translated bundle into the shared cache under its input key (the content fingerprint of everything the
    translation read: split package, translator, captures), so the next universal pack of the same game reuses it
    from any folder. The copy lands whole or not at all (a temp folder renamed into place; a slot already there
    stays), and a failure to publish is not a failure to pack: False, and the pack keeps its own bundle."""
    import os, shutil, tempfile
    from pathlib import Path
    slot = _bundle_slot(cache_dir, key)
    if slot is None:
        return False
    if slot.is_dir() and all((slot / name).is_file() and (slot / name).stat().st_size > 0
                             for name in ('shaders.dmsv', 'shaders.dmsv.report.json', 'note.txt')):
        return False   # a whole slot already there stays
    try:
        slot.parent.mkdir(parents=True, exist_ok=True)
        # A unique staging folder: two preparations publishing the same key
        # must not delete each other's half-copied bundle. An incomplete
        # slot (an older publish killed outside the rename, a pruned file)
        # is replaced whole instead of blocking this key for good.
        tmp = Path(tempfile.mkdtemp(prefix=slot.name + '.part-', dir=slot.parent))
        try:
            shutil.copyfile(dmsv, tmp / 'shaders.dmsv')
            shutil.copyfile(report, tmp / 'shaders.dmsv.report.json')
            (tmp / 'note.txt').write_text(note + '\n', encoding='utf-8')
            if slot.is_dir():
                shutil.rmtree(slot)
            os.replace(tmp, slot)
        finally:
            shutil.rmtree(tmp, ignore_errors=True)
        return True
    except OSError:
        return False


def fetch_bundle(cache_dir, key, dmsv, report):
    """The shared cache's bundle for an input key, copied to dmsv/report (each by rename, so a killed fetch leaves
    no half bundle): its note, or None when the cache holds no whole bundle for the key. The caller still runs
    the bundle check before trusting it: the key says what it was translated from, the check says it is whole."""
    import os, shutil
    from pathlib import Path
    slot = _bundle_slot(cache_dir, key)
    if slot is None:
        return None
    src, srep, snote = slot / 'shaders.dmsv', slot / 'shaders.dmsv.report.json', slot / 'note.txt'
    if not (src.is_file() and src.stat().st_size > 0 and srep.is_file() and snote.is_file()):
        return None
    try:
        note = snote.read_text(encoding='utf-8').strip()   # read before swapping: a note that cannot be read must not leave a swapped-in bundle reported as no bundle
        staged = []
        for s, d in ((src, Path(dmsv)), (srep, Path(report))):   # both copied whole first: a failure on the report must not leave a new bundle beside the old report
            d.parent.mkdir(parents=True, exist_ok=True)
            tmp = d.with_name(d.name + f'.part{os.getpid()}')
            shutil.copyfile(s, tmp)
            staged.append((tmp, d))
        for tmp, d in staged: os.replace(tmp, d)
        return note
    except OSError:
        return None


# The compatibility list (porter/universal_compat.tsv): one row a game actually run without a profile, on a real
# phone. mode is how rom was served (Modo Montaje Fase 7): 'package' (the classic extracted pack) or 'mount'
# (read from the original dump, docs/MOUNT_MODE.md) -- the same game on the same phone may carry one row of
# each, because a mount run proves the dump reader as well as the engine. status is what the run showed; sound
# and movie say whether that route was heard/seen, not whether the game has them ('none': the game has no movie
# to play); exception is the one-line exception the run needed, or '-'. A row is evidence, so every field is
# checked and a duplicate (game, version, device, mode) is refused: update the row instead of stacking claims.
COMPAT_COLUMNS = ('title_id', 'name', 'version', 'device', 'driver', 'mode', 'status', 'fps', 'sound', 'movie',
                  'exception', 'date', 'notes')
COMPAT_MODE = ('package', 'mount')
COMPAT_STATUS = ('playable', 'boots', 'black', 'closed')
COMPAT_ROUTE = ('yes', 'no', 'untested', 'none')


def parse_compat(text):
    """The compatibility rows of a table, checked whole (ValueError naming the line)."""
    import datetime, re
    out, seen = [], set()
    for n, raw in enumerate(text.splitlines(), 1):
        line = raw.strip()
        if not line or line.startswith('#'):
            continue
        parts = [p.strip() for p in raw.split('\t')]
        if len(parts) != len(COMPAT_COLUMNS):
            raise ValueError(f'compat line {n}: {len(COMPAT_COLUMNS)} tab-separated fields '
                             f'({", ".join(COMPAT_COLUMNS)}), got {len(parts)}: {raw!r}')
        row = dict(zip(COMPAT_COLUMNS, parts))
        if not re.fullmatch(r'[0-9A-F]{16}', row['title_id']):
            raise ValueError(f'compat line {n}: {row["title_id"]!r} is not a title ID (16 uppercase hex digits)')
        for field in ('name', 'version', 'device'):
            if not row[field]:
                raise ValueError(f'compat line {n}: no {field}: a row without it is not evidence')
        if row['driver'] not in ('system', 'turnip'):
            raise ValueError(f'compat line {n}: driver {row["driver"]!r} is not system or turnip')
        if row['mode'] not in COMPAT_MODE:
            raise ValueError(f'compat line {n}: mode {row["mode"]!r} is not package (classic pack) '
                             f'or mount (Modo Montaje, read from the original dump)')
        if row['status'] not in COMPAT_STATUS:
            raise ValueError(f'compat line {n}: status {row["status"]!r} is not one of {", ".join(COMPAT_STATUS)}')
        if row['fps'] != '-' and not (row['fps'].isdigit() and 1 <= int(row['fps']) <= 240):
            raise ValueError(f'compat line {n}: fps {row["fps"]!r} is not a frame rate or -')
        for field in ('sound', 'movie'):
            if row[field] not in COMPAT_ROUTE:
                raise ValueError(f'compat line {n}: {field} {row[field]!r} is not one of {", ".join(COMPAT_ROUTE)}')
        try:
            datetime.date.fromisoformat(row['date'])
        except ValueError:
            raise ValueError(f'compat line {n}: date {row["date"]!r} is not YYYY-MM-DD') from None
        ident = (row['title_id'], row['version'], row['device'], row['mode'])
        if ident in seen:
            raise ValueError(f'compat line {n}: {row["title_id"]} {row["version"]} on {row["device"]} '
                             f'({row["mode"]}) already has a row: update it')
        seen.add(ident)
        out.append(row)
    return out


def compat_rows(text=None):
    """The shipped compatibility list's rows (porter/universal_compat.tsv; text overrides it in tests)."""
    return parse_compat(_shipped('universal_compat.tsv') if text is None else text)
