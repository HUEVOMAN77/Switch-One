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


HEAP_REGION = 0xd0000000   # 3.25 GB: the heap region profile_guess gives a game without virtual address memory that sets a heap


def _size(rows, key):
    try:
        return int(str(rows.get(key, '')).strip(), 0)
    except ValueError:
        return None


def game_cfg(rows, graphics=None, heap_api=False):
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
    import os, re, shutil
    from pathlib import Path
    src, dst = Path(src), Path(dst)
    if not src.is_dir():
        return []
    got = []
    for f in sorted(src.iterdir()):
        if not f.is_file() or not re.fullmatch(r'[0-9a-f]{16}\.bin', f.name):
            continue
        out = dst / f.name
        if out.is_file():
            continue
        dst.mkdir(parents=True, exist_ok=True)
        tmp = dst / (f.name + '.part')
        shutil.copyfile(f, tmp)
        os.replace(tmp, out)
        got.append(f.name)
    return got
