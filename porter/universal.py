"""The universal pack's game.cfg: a game's constants deduced from its own files, stated for the one universal host.

Universal compatibility layer, Fase 1: any game loads without a profile. The survey already deduces the modules, the memory
partition and the engine presets from the game files (dm/games/profile_guess.py, through the provisional profile the porter
synthesizes in the build folder); this module turns those deductions into the pack's game.cfg, which the host reads at launch
(nxnative/dm/host/dm_game_cfg.c) over its neutral compiled defaults. No profile travels in the pack, and the host is the same
libdmhost.so for every game (build.py --universal).

The keys are game.tsv's own names, and only the ones the host reads at run time: CFG_KEYS below is dm_game_cfg.c's table,
held together by tests/test_universal.py. A key the deductions do not state is left out: the host keeps its neutral default
and logs every key it applied, so the run log says exactly what the layer was told and what it was not.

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
