// The game profile's constants at run time (universal compatibility layer, Fase 1): one host for every game.
//
// Until now the profile was compiled into the host: game.py generated game_profile.h from dm/games/<id>/game.tsv and every
// DM_GAME_* macro was a constant, so each game needed its own libdmhost.so (the 19 per-game sources of host_objs.py). Now the
// compiled header only supplies the defaults: dm.h includes it, then this header turns each DM_GAME_* macro into a read of the
// global dm_cfg, which dm_game_cfg.c initializes from those defaults. A data pack may carry game.cfg (key=value lines, the
// game.tsv key names: modules, mem_reserve, tex_flush_upload, ...) and dm_game_cfg_load() applies it before the modules load,
// so a host built once with neutral defaults runs any game whose constants the pack states. A ported pack without game.cfg
// behaves exactly as before: every value is the compiled one.
//
// What stays compiled: DM_GAME_ID / DM_GAME_NAME (string-literal concatenation on the Mac/iOS fronts; Android already gets the
// title ID from the shell through DM_GAME_ID in the environment, and dm_cfg.id / dm_cfg.name carry the pack's own for the log),
// the on-screen gamepad layout (android_profile.h: it dimensions static arrays; the universal host carries the default layout),
// and the per-build tables (fps_locks.tsv / ue_malloc.tsv / display versions: they travel as dm_cfg arrays initialized from the
// compiled tables, and game.cfg does not set them yet).
#pragma once
#include <stdint.h>

// One row of a profile's fps_locks.tsv (hle_fpslock.c) / ue_malloc.tsv (hle_uemalloc.c), as game.py writes them into
// game_profile.h (DM_GAME_FPS_LOCKS / DM_GAME_UE_MALLOC); the field order is the tables' column order.
typedef struct { const char *build, *what; uint64_t ptr_off; uint32_t field; uint8_t kind, copies; uint32_t ptr2; } dm_fps_lock;
typedef struct { const char *build, *what; int layout; uint64_t obj, vtable, cut; } dm_ue_malloc;
// The tables' kind / layout names, as game.py writes them into the rows (BUILD_TABLES): the fps field's kind
// (hle_fpslock.c) and the Unreal allocator's slot layout (hle_uemalloc.c).
enum { FPS_F32, VSYNCS_I32, MS_F32, SEC_F32, FPS_I32 };
enum { UE5, UE4_27, UE5_6 };
// A build of main and the display version it reports (hle_sdk16.c nn::oe::GetDisplayVersion).
typedef struct { const char *build, *ver; } dm_display_version;

struct dm_game_cfg {
    const char *id, *name;              // title ID / game name (the log; DM_GAME_ID / DM_GAME_NAME stay compiled, above)
    uint64_t program_id;                // DM_GAME_PROGRAM_ID
    const char *const *modules;         // DM_GAME_MODULES: the modules to load, in order
    int nmod;                           // DM_GAME_NMOD
    const char *romfs_marker;           // DM_GAME_ROMFS_MARKER
    uint64_t mem_reserve, mem_alias, mem_stack, app_pool, mem_used, sys_resource;
    const char *args, *env;             // DM_GAME_ARGS / DM_GAME_ENV (game_args / game_env)
    int mem_map_limit, sock_loopback, small_vpool_sparse;
    const dm_display_version *display_versions; int n_display_versions;
    int present_display, core_preempt, alloc_big_align;
    int fps_target, fps_ceiling, fps_hold;
    int shared_font_ttf;                // -1: the profile does not say, the host decides by the SDK version (hle_sdk16.c)
    int pad_layout, opmode, perf_boost;
    const char *feedback_snap, *alpha_from_red;
    int tex_flush_upload, render_cond, tex_dirty_upload, tex_dyn_slots, tex_cpu_uncached;
    int gpu_ts_segment; uint64_t gpu_tick_num;
    int vconv_range, order_keep, tbuf_2d_row;
    const dm_fps_lock *fps_locks; int n_fps_locks;
    const dm_ue_malloc *ue_malloc; int n_ue_malloc;
    int nvn_api_major, nvn_api_minor;   // -1: the profile does not say, by the SDK version (hle_nvn.c nvn_api)
    int from_pack;                      // game.cfg keys applied (0: the compiled defaults alone)
    int universal;                      // game.cfg says universal=on: a profile-free pack on the universal host (the log names it)
};
extern struct dm_game_cfg dm_cfg;

// Read <pack root>/game.cfg into dm_cfg (absent: one log line, the compiled defaults stand). Called once, before the modules
// load: dm_front_boot after env.txt on Android, host_preload after pack_env_apply on Linux. A bad key or value is a [RED] line
// and keeps its default: a wrong game.cfg must not stop the game from loading, the log says what was refused.
void dm_game_cfg_load(const char *pack_root);

// The profile constants as run-time reads. dm.h includes game_profile.h first (the defaults dm_game_cfg.c captures), then this
// header replaces each macro; a later direct include of game_profile.h (dm_pacing.c, gfx_vk_exec.c) is a no-op by its
// #pragma once, so the accessors stand everywhere. dm_game_cfg.c alone defines DM_CFG_RAW before including this header: it
// needs the types and the compiled constants themselves, not the accessors.
#ifndef DM_CFG_RAW
#undef DM_GAME_PROGRAM_ID
#define DM_GAME_PROGRAM_ID (dm_cfg.program_id)
#undef DM_GAME_ROMFS_MARKER
#define DM_GAME_ROMFS_MARKER (dm_cfg.romfs_marker)
#undef DM_GAME_MEM_RESERVE
#define DM_GAME_MEM_RESERVE (dm_cfg.mem_reserve)
#undef DM_GAME_MEM_ALIAS
#define DM_GAME_MEM_ALIAS (dm_cfg.mem_alias)
#undef DM_GAME_MEM_STACK
#define DM_GAME_MEM_STACK (dm_cfg.mem_stack)
#undef DM_GAME_APP_POOL
#define DM_GAME_APP_POOL (dm_cfg.app_pool)
#undef DM_GAME_MEM_USED
#define DM_GAME_MEM_USED (dm_cfg.mem_used)
#undef DM_GAME_SYS_RESOURCE
#define DM_GAME_SYS_RESOURCE (dm_cfg.sys_resource)
#undef DM_GAME_ARGS
#define DM_GAME_ARGS (dm_cfg.args)
#undef DM_GAME_ENV
#define DM_GAME_ENV (dm_cfg.env)
#undef DM_GAME_MEM_MAP_LIMIT
#define DM_GAME_MEM_MAP_LIMIT (dm_cfg.mem_map_limit)
#undef DM_GAME_SOCK_LOOPBACK
#define DM_GAME_SOCK_LOOPBACK (dm_cfg.sock_loopback)
#undef DM_GAME_SMALL_VPOOL_SPARSE
#define DM_GAME_SMALL_VPOOL_SPARSE (dm_cfg.small_vpool_sparse)
#undef DM_GAME_PRESENT_DISPLAY
#define DM_GAME_PRESENT_DISPLAY (dm_cfg.present_display)
#undef DM_GAME_CORE_PREEMPT
#define DM_GAME_CORE_PREEMPT (dm_cfg.core_preempt)
#undef DM_GAME_ALLOC_BIG_ALIGN
#define DM_GAME_ALLOC_BIG_ALIGN (dm_cfg.alloc_big_align)
#undef DM_GAME_FPS_TARGET
#define DM_GAME_FPS_TARGET (dm_cfg.fps_target)
#undef DM_GAME_FPS_CEILING
#define DM_GAME_FPS_CEILING (dm_cfg.fps_ceiling)
#undef DM_GAME_FPS_HOLD
#define DM_GAME_FPS_HOLD (dm_cfg.fps_hold)
#undef DM_GAME_PAD_LAYOUT
#define DM_GAME_PAD_LAYOUT (dm_cfg.pad_layout)
#undef DM_GAME_OPMODE
#define DM_GAME_OPMODE (dm_cfg.opmode)
#undef DM_GAME_PERF_BOOST
#define DM_GAME_PERF_BOOST (dm_cfg.perf_boost)
#undef DM_GAME_FEEDBACK_SNAP
#define DM_GAME_FEEDBACK_SNAP (dm_cfg.feedback_snap)
#undef DM_GAME_ALPHA_FROM_RED
#define DM_GAME_ALPHA_FROM_RED (dm_cfg.alpha_from_red)
#undef DM_GAME_TEX_FLUSH_UPLOAD
#define DM_GAME_TEX_FLUSH_UPLOAD (dm_cfg.tex_flush_upload)
#undef DM_GAME_RENDER_COND
#define DM_GAME_RENDER_COND (dm_cfg.render_cond)
#undef DM_GAME_TEX_DIRTY_UPLOAD
#define DM_GAME_TEX_DIRTY_UPLOAD (dm_cfg.tex_dirty_upload)
#undef DM_GAME_TEX_DYN_SLOTS
#define DM_GAME_TEX_DYN_SLOTS (dm_cfg.tex_dyn_slots)
#undef DM_GAME_TEX_CPU_UNCACHED
#define DM_GAME_TEX_CPU_UNCACHED (dm_cfg.tex_cpu_uncached)
#undef DM_GAME_GPU_TS_SEGMENT
#define DM_GAME_GPU_TS_SEGMENT (dm_cfg.gpu_ts_segment)
#undef DM_GAME_GPU_TICK_NUM
#define DM_GAME_GPU_TICK_NUM (dm_cfg.gpu_tick_num)
#undef DM_GAME_VCONV_RANGE
#define DM_GAME_VCONV_RANGE (dm_cfg.vconv_range)
#undef DM_GAME_ORDER_KEEP
#define DM_GAME_ORDER_KEEP (dm_cfg.order_keep)
#undef DM_GAME_TBUF_2D_ROW
#define DM_GAME_TBUF_2D_ROW (dm_cfg.tbuf_2d_row)

#endif   // DM_CFG_RAW
