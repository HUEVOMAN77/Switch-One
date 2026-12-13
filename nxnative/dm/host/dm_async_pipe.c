// KYVREN 1.2 "MOTOR ADAPTATIVO", Fase 2: see dm_async_pipe.h. Pure
// decision logic plus atomic counters; no Vulkan, no environment access,
// so it compiles and is tested on any host (tests/test_dm_async_pipe.py,
// gcc + ASan/UBSan). Enters Android through build.py's host/*.c glob and
// the Mac host through SRC in host/Makefile; callers use weak references,
// so a build without this file keeps the pre-Fase-2 path.
#include "dm_async_pipe.h"
#include <stdatomic.h>
#include <stddef.h>

int dm_ap_decide(const dm_ap_input *in, int *why) {
    int w = DM_AP_WHY_NONE, out = DM_AP_ASYNC;
    if (!in->legacy_on) { w = DM_AP_WHY_OFF; out = DM_AP_SYNC; }
    else if (in->raster_discard) { w = DM_AP_WHY_DISCARD; out = DM_AP_SYNC; }
    else if (in->xfb) { w = DM_AP_WHY_XFB; out = DM_AP_SYNC; }
    else if (in->linear_rt) { w = DM_AP_WHY_LINEAR; out = DM_AP_SYNC; }
    else if (in->young && !in->budget_spent) { w = DM_AP_WHY_YOUNG; out = DM_AP_SYNC; }
    else if (!in->has_attachment) { w = DM_AP_WHY_NO_ATTACH; out = DM_AP_SYNC; }
    else if (!in->queue_room) { w = DM_AP_WHY_QUEUE_FULL; out = DM_AP_SYNC; }
    else if (in->young) w = DM_AP_WHY_YOUNG;   // async by the spent budget
    if (why) *why = w;
    return out;
}

int dm_ap_queue_next_cap(int cap, int layer_on) {
    if (!layer_on || cap >= DM_AP_QUEUE_MAX) return 0;
    int next = cap > 0 ? cap * 2 : DM_AP_QUEUE_BASE;
    return next > DM_AP_QUEUE_MAX ? DM_AP_QUEUE_MAX : next;
}

int dm_ap_workers(int online_cores, int layer_on) {
    return layer_on && online_cores >= 8 ? 3 : 2;
}

static _Atomic uint64_t g_queued, g_in_flight, g_completed, g_failed;
static _Atomic uint64_t g_left_out, g_sync, g_sync_young, g_sync_unsafe;
static _Atomic uint64_t g_sync_full, g_sync_off, g_queue_peak;
static _Atomic uint64_t g_compute_sync, g_compute_warm;

static void bump(_Atomic uint64_t *p) {
    atomic_fetch_add_explicit(p, 1, memory_order_relaxed);
}

void dm_ap_note(int event, uint64_t arg) {
    switch (event) {
    case DM_AP_EV_QUEUED: {
        bump(&g_queued);
        uint64_t peak = atomic_load_explicit(&g_queue_peak, memory_order_relaxed);
        while (arg > peak &&
               !atomic_compare_exchange_weak_explicit(&g_queue_peak, &peak, arg,
                                                      memory_order_relaxed, memory_order_relaxed)) { }
        break;
    }
    case DM_AP_EV_STARTED: bump(&g_in_flight); break;
    case DM_AP_EV_COMPLETED: {
        // Toggling the layer live can note a completion whose start was not
        // noted (or the reverse): never let in_flight wrap.
        uint64_t cur = atomic_load_explicit(&g_in_flight, memory_order_relaxed);
        while (cur && !atomic_compare_exchange_weak_explicit(&g_in_flight, &cur, cur - 1,
                                                             memory_order_relaxed, memory_order_relaxed)) { }
        bump(arg ? &g_completed : &g_failed);
        break;
    }
    case DM_AP_EV_DRAW_LEFT_OUT: bump(&g_left_out); break;
    case DM_AP_EV_SYNC_BUILT:
        bump(&g_sync);
        if (arg == DM_AP_WHY_YOUNG) bump(&g_sync_young);
        else if (arg == DM_AP_WHY_QUEUE_FULL) bump(&g_sync_full);
        else if (arg == DM_AP_WHY_OFF) bump(&g_sync_off);
        else bump(&g_sync_unsafe);   // discard/xfb/linear/no-attachment
        break;
    case DM_AP_EV_COMPUTE_SYNC: bump(&g_compute_sync); break;
    case DM_AP_EV_COMPUTE_WARM: bump(&g_compute_warm); break;
    default: break;
    }
}

void dm_ap_snapshot(dm_ap_stats *out) {
    if (!out) return;
    out->queued = atomic_load_explicit(&g_queued, memory_order_relaxed);
    out->in_flight = atomic_load_explicit(&g_in_flight, memory_order_relaxed);
    out->completed = atomic_load_explicit(&g_completed, memory_order_relaxed);
    out->failed = atomic_load_explicit(&g_failed, memory_order_relaxed);
    uint64_t done = out->completed + out->failed;
    out->pending = out->queued > done ? out->queued - done : 0;
    out->draws_left_out = atomic_load_explicit(&g_left_out, memory_order_relaxed);
    out->sync_built = atomic_load_explicit(&g_sync, memory_order_relaxed);
    out->sync_young = atomic_load_explicit(&g_sync_young, memory_order_relaxed);
    out->sync_unsafe = atomic_load_explicit(&g_sync_unsafe, memory_order_relaxed);
    out->sync_queue_full = atomic_load_explicit(&g_sync_full, memory_order_relaxed);
    out->sync_off = atomic_load_explicit(&g_sync_off, memory_order_relaxed);
    out->queue_peak = atomic_load_explicit(&g_queue_peak, memory_order_relaxed);
    out->compute_sync_built = atomic_load_explicit(&g_compute_sync, memory_order_relaxed);
    out->compute_warm_built = atomic_load_explicit(&g_compute_warm, memory_order_relaxed);
    out->prewarm_done = 0;
    out->prewarm_total = 0;
}
