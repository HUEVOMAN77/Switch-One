// KYVREN 1.2 "MOTOR ADAPTATIVO", Fase 2: asynchronous pipeline builds.
//
// What already existed (verified in gfx_vk_exec_pipelines.inc, not rebuilt
// here): DM_VK_ASYNC_PIPE (bool, default 1, live) already builds new
// graphics pipelines on two background threads and leaves the draw out
// until the pipeline lands -- a few frames of pop-in instead of a 20-35 ms
// driver compile on the replay thread. Its safety exclusions are the
// product of measured game breakage and stay exactly as they are:
// rasterizer-discard and transform-feedback draws (they write memory later
// draws read), passes into a linear render target (the CPU reads it back),
// and targets drawn in fewer than 3 presents (a target drawn once would
// keep its missing draws for the whole run) all build synchronously,
// unless a profile's DM_VK_SYNC_PIPE_MS budget is spent.
//
// This module is the Fase 2 layer on top (DM_ASYNC_PIPELINES, default 1):
// the pure decision table (so the exclusions are tested, not folklore),
// the counters run-summary.json reports, and the queue-growth rule that
// keeps a burst of new pipelines from falling back to synchronous builds
// just because the fixed 256-entry queue filled. With DM_ASYNC_PIPELINES=0
// the caller takes exactly the pre-Fase-2 path: fixed queue, two threads,
// no counters. DM_VK_ASYNC_PIPE=0 still turns background builds off
// entirely, as before.
//
// There is deliberately no substitute-pipeline draw while a pipeline is
// pending. The driver pipeline cache holds no enumerable "last valid
// pipeline" for a key, and another key's pipeline is not valid for this
// draw: different layout, attachment formats, depth/stencil/blend state or
// shader storage writes would corrupt the target (a wrong depth write
// occludes correct later draws). A no-op pipeline (colour mask 0, depth
// write off, rasterizer discard) draws nothing and still runs the vertex
// shader, so it is the left-out draw with extra cost and extra risk. The
// safe fallback is the one already in place: a redrawn target keeps its
// previous frame and the draw appears when the build lands (brief pop-in,
// documented in docs/MOTOR_ADAPTATIVO.md). Compute pipelines likewise stay
// synchronous on dispatch: a dispatch writes storage buffers/images later
// work reads, so skipping or substituting it changes results; the existing
// compute_warm builds them ahead instead.
#pragma once
#include <stdint.h>

// dm_ap_decide outcomes.
enum { DM_AP_SYNC = 0, DM_AP_ASYNC = 1 };
// Why a build stayed synchronous (telemetry and the log; DM_AP_WHY_NONE
// when the outcome is DM_AP_ASYNC).
enum {
    DM_AP_WHY_NONE = 0,
    DM_AP_WHY_OFF,        // DM_VK_ASYNC_PIPE=0: background builds off
    DM_AP_WHY_DISCARD,    // rasterizer discard: writes memory, never skipped
    DM_AP_WHY_XFB,        // transform feedback: writes memory
    DM_AP_WHY_LINEAR,     // linear render target: the CPU reads it back
    DM_AP_WHY_NO_ATTACH,  // no attachment to age: cannot prove it redraws
    DM_AP_WHY_YOUNG,      // target drawn in <3 presents: may be drawn once
    DM_AP_WHY_QUEUE_FULL  // queue full and growth not allowed/possible
};

typedef struct {
    int layer_on;      // DM_ASYNC_PIPELINES (Fase 2 layer: growth+counters)
    int legacy_on;     // DM_VK_ASYNC_PIPE (background builds at all)
    int raster_discard;
    int xfb;           // vertex or geometry stage captures transform feedback
    int linear_rt;     // any colour attachment is a linear render target
    int has_attachment;
    int young;         // any attachment drawn in fewer than 3 presents
    int budget_spent;  // DM_VK_SYNC_PIPE_MS budget spent: young may go async
    int queue_room;    // the queue can take one more key right now
} dm_ap_input;

// The decision the replay thread makes for a pipeline that does not exist
// yet. Order matters and mirrors the pre-Fase-2 async_pipe() exactly:
// off/discard/xfb/linear first, then young (unless the sync budget is
// spent), then no-attachment, then queue room. *why (may be NULL) gets
// the DM_AP_WHY_* reason; a young target sent async by the budget reports
// DM_AP_WHY_YOUNG with a DM_AP_ASYNC outcome, so the caller can mark the
// target left-out and log the budget line as before.
int dm_ap_decide(const dm_ap_input *in, int *why);

// Queue capacity rule: the fixed 256 of the pre-Fase-2 queue, doubling
// while the Fase 2 layer is on, capped at DM_AP_QUEUE_MAX keys. Returns
// the next capacity, or 0 when the queue may not grow (layer off, or cap
// reached): the caller then builds synchronously, as before. Growth is
// what keeps a scene-load burst (hundreds of new pipelines at once) off
// the replay thread; the cap bounds the key memory (one key is ~1 KB, so
// the cap is ~8 MB worst case, allocated only if a burst ever needs it).
enum { DM_AP_QUEUE_BASE = 256, DM_AP_QUEUE_MAX = 8192 };
int dm_ap_queue_next_cap(int cap, int layer_on);

// Worker threads for background builds: two, as before; three on an
// 8+-core phone while the layer is on (the same rule prewarm uses), so a
// burst drains faster without taking the game's cores. Decided once, when
// the first pipeline is queued; toggling the switch live does not respawn.
int dm_ap_workers(int online_cores, int layer_on);

// Counters for run-summary.json (additive "async_pipelines" object).
// queued = keys accepted for background build; in_flight = builds running
// now; pending = queued - completed - failed (waiting + in flight);
// completed/failed = background builds that landed (failed = the driver
// refused: the draw stays skipped, as a synchronous failure would);
// draws_left_out = draws skipped because their pipeline was pending
// (the pop-in, counted); sync_built = graphics pipelines built on the
// replay thread, split by reason (sync_young, sync_unsafe = discard/xfb/
// linear/no-attachment, sync_queue_full, sync_off); queue_peak = deepest
// the queue got; compute_sync_built / compute_warm_built = compute
// pipelines built on dispatch (synchronous by design, see above) and
// ahead by compute_warm; prewarm_done/prewarm_total = the recorded-set
// prewarm's progress (filled by the caller, which owns those numbers).
typedef struct {
    uint64_t queued, in_flight, pending, completed, failed;
    uint64_t draws_left_out, sync_built, sync_young, sync_unsafe;
    uint64_t sync_queue_full, sync_off, queue_peak;
    uint64_t compute_sync_built, compute_warm_built;
    uint64_t prewarm_done, prewarm_total;
} dm_ap_stats;

// Note one event. Safe from any thread (atomics); cheap enough for the
// replay thread (one atomic add). The caller notes only while the layer
// is on, so DM_ASYNC_PIPELINES=0 is exactly the pre-Fase-2 path.
enum {
    DM_AP_EV_QUEUED = 0,   // arg: queue depth after accepting the key
    DM_AP_EV_STARTED,      // a worker took a key
    DM_AP_EV_COMPLETED,    // arg: 1 built, 0 failed
    DM_AP_EV_DRAW_LEFT_OUT,
    DM_AP_EV_SYNC_BUILT,   // arg: DM_AP_WHY_* reason
    DM_AP_EV_COMPUTE_SYNC,
    DM_AP_EV_COMPUTE_WARM
};
void dm_ap_note(int event, uint64_t arg);

// Snapshot the counters (pending derived, never negative). The Vulkan
// backend adds prewarm_done/total itself before handing this to
// dm_run_summary.c through the weak provider below.
void dm_ap_snapshot(dm_ap_stats *out);

// Weak provider the Vulkan backend defines (gfx_vk_exec_pipelines.inc):
// fills *out and returns 1, or returns 0/absent where there is no Vulkan
// backend (the Mac host), and run-summary.json then reports null --
// never invented numbers.
int dm_async_pipe_stats(dm_ap_stats *out);
