// KYVREN Sistema Dual Fase 3 (docs/SISTEMA_DUAL.md): the pure decisions behind
// Modo Turbo, the thermal governor, the adaptive mount block cache, its
// sequential prefetch and the pipeline prewarm. Header-only and free of
// platform calls (the switches arrive as values), so the Python suite compiles
// and tests it on the host and every consumer -- perf_android.c, the Vulkan
// prewarm, dm/mount -- decides the same way. The mechanisms stay where they
// run: sched_setaffinity and APerformanceHint in perf_android.c, the pipeline
// builds in gfx_vk_exec_pipelines.inc, the block fills in dm_mount.c.
#pragma once
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

// ---- Modo Turbo (DM_TURBO, written by KYVREN's toggle; default on) ----------
// One product switch over the pieces that already existed: ADPF hints
// (perf_android.c), DM_GPU_TURBO (the Adreno clock) and DM_PIN_REPLAY (the
// replay thread on the fast cores). On: a piece the pack/profile did not set
// runs in its "need" form (only while the game is held below its target or
// the replay is slow -- never pinned at the top clock for nothing); a piece
// set explicitly keeps its value. Off: every piece is off, whatever the pack
// says -- the player's OFF is respected, it is not a default the profile can
// outvote. Unset DM_TURBO is on (the toggle's default); only an explicit 0
// (or "off") turns it off, so a typo cannot silently disable the product.
static inline int dm_turbo_on(const char *dm_turbo) {
    return !(dm_turbo && (!strcmp(dm_turbo, "0") || !strcmp(dm_turbo, "off")));
}
// DM_GPU_TURBO's effective mode, dm_pacing_turbo's scale: 0 off, 1 on,
// 2 auto, 3 need. explicit_mode is dm_pacing_turbo's reading of the switch
// itself (-1 when DM_GPU_TURBO is unset: no choice was made).
static inline int dm_turbo_gpu_mode(int turbo_on, int explicit_mode) {
    if (!turbo_on) return 0;
    return explicit_mode >= 0 ? explicit_mode : 3;   // need
}
// DM_PIN_REPLAY's effective form: 0 none, 1 prime, 2 big, 3 need (the prime
// tier while the replay is slow -- the form profiles measured), 4 need-big
// (the same need rule over every big core). explicit_form is the switch's
// own reading (0 "0", 1 "prime", 2 any other value, 3 "need"); unset under
// Turbo is need-big -- the render/main work spreads over the big cores
// instead of queueing on the single prime core of a phone like the Nova 10
// (778G: one prime A78, three more A78, four A55) -- and an explicit "0"
// stays off even with Turbo on (that choice was made for this game).
static inline int dm_turbo_pin_form(int turbo_on, int pin_set, int explicit_form) {
    if (!turbo_on) return 0;
    if (pin_set) return explicit_form;
    return 4;   // need-big
}
// ADPF: on unless the player turned Turbo off or DM_NO_ADPF says no.
static inline int dm_turbo_adpf(int turbo_on, const char *dm_no_adpf) {
    return turbo_on && !dm_no_adpf;
}

// ---- the thermal governor ---------------------------------------------------
// Android's thermal status (AThermal, API 30+): 0 NONE, 1 LIGHT, 2 MODERATE,
// 3 SEVERE, 4 CRITICAL, 5 EMERGENCY, 6 SHUTDOWN; -1 unknown (no AThermal on
// API 26-29, or the manager refused). At SEVERE and above, background work
// stops -- pipeline prewarm, mount prefetch, speculative cache fills -- and
// nothing else changes: the game's own frames, its fps target and its
// pipelines on demand are never the governor's to cut. Unknown allows the
// work: a phone that cannot report heat behaves as it did before Fase 3.
enum { DM_THERMAL_SEVERE = 3 };
static inline int dm_background_allowed(int thermal_status) {
    return thermal_status < DM_THERMAL_SEVERE;
}

// ---- the adaptive mount block cache (DM_MOUNT_BLOCK_CACHE_MB) ---------------
// An explicit value wins (clamped to the reader's 1..512 MB). Unset, the cap
// scales with the free RAM the host can see at open: little free keeps the
// historical 32 MB, plenty free takes 96 MB so a mounted game's sequential
// reads stop evicting the blocks they are about to revisit. free_mb < 0 is
// "could not read it": the historical 32 MB, never a guess upward.
static inline long dm_mount_cache_mb(long explicit_mb, long free_mb) {
    if (explicit_mb > 0) return explicit_mb < 1 ? 1 : explicit_mb > 512 ? 512 : explicit_mb;
    if (free_mb < 512) return 32;
    if (free_mb < 1536) return 64;
    return 96;
}

// ---- sequential prefetch ----------------------------------------------------
// How many blocks ahead of a sequential read the mount reader may fill in the
// background: a bounded window (4 blocks = 1 MiB of 256 KiB plain blocks),
// only once the reads have proven sequential (a run of at least 2 blocks in
// order), and never under the thermal governor or DM_MOUNT_PREFETCH=0. The
// window is a cap on speculation, not a promise: a prefetched block is an
// ordinary cache entry and the LRU may evict it before use.
enum { DM_PREFETCH_WINDOW = 4 };
static inline int dm_prefetch_blocks(int thermal_status, int prefetch_on, long sequential_run) {
    if (!prefetch_on || !dm_background_allowed(thermal_status)) return 0;
    if (sequential_run < 2) return 0;
    return DM_PREFETCH_WINDOW;
}

// ---- fast cores for affinity ------------------------------------------------
// The big cores of a phone from each core's maximum clock (sysfs
// cpuinfo_max_freq, MHz; 0 = unknown): every core above the slowest known
// clock, as a bitmask (bit c = cpu c, at most 32 cores). Returns 0 when the
// clocks are unknown or all alike -- pinning then would be a guess, and the
// caller leaves the thread to the scheduler. This is DM_PIN_REPLAY's "big"
// form and the set Modo Turbo's need form pins to when it engages (prime,
// the single fastest tier, stays the profile's explicit choice).
static inline uint32_t dm_big_core_mask(const long *mhz, int n) {
    long top = 0, lo = 0;
    if (n > 32) n = 32;
    for (int c = 0; c < n; c++) {
        if (mhz[c] > top) top = mhz[c];
        if (mhz[c] && (!lo || mhz[c] < lo)) lo = mhz[c];
    }
    if (!top || top == lo) return 0;
    uint32_t mask = 0;
    for (int c = 0; c < n; c++) if (mhz[c] > lo) mask |= 1u << c;
    return mask;
}
static inline uint32_t dm_prime_core_mask(const long *mhz, int n) {
    long top = 0, lo = 0;
    if (n > 32) n = 32;
    for (int c = 0; c < n; c++) {
        if (mhz[c] > top) top = mhz[c];
        if (mhz[c] && (!lo || mhz[c] < lo)) lo = mhz[c];
    }
    if (!top || top == lo) return 0;
    uint32_t mask = 0;
    for (int c = 0; c < n; c++) if (mhz[c] == top) mask |= 1u << c;
    return mask;
}

// ---- prewarm records --------------------------------------------------------
// vk_pipelines.bin can carry the same pipeline key twice (a run records what
// it built; a later run appends what it met again). Prewarming a duplicate
// is wasted driver compiles, so the records are sorted and deduplicated in
// place before the threads start; the file is rewritten with the unique set,
// which is also the merge between runs: what any earlier run recorded and
// this one has not met yet stays recorded. Returns the unique count.
static size_t dm_record_size;   // qsort's comparator takes no context portably; set once before the sort (start-up, one thread)
static inline int dm_record_cmp(const void *a, const void *b) {
    return memcmp(a, b, dm_record_size);
}
static inline size_t dm_dedup_records(void *records, size_t n, size_t size) {
    if (n < 2 || !size) return n;
    uint8_t *base = records;
    dm_record_size = size;
    qsort(base, n, size, dm_record_cmp);
    size_t w = 1;
    for (size_t r = 1; r < n; r++)
        if (memcmp(base + r * size, base + (w - 1) * size, size)) {
            if (w != r) memcpy(base + w * size, base + r * size, size);
            w++;
        }
    return w;
}
