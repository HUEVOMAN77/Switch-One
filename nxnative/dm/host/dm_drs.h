// KYVREN 1.2 "MOTOR ADAPTATIVO", Fase 1: dynamic resolution scaling (DRS).
//
// Pure decision logic only: no Vulkan, no NVN, no file or environment access
// here, so it compiles and is tested on any host (tests/test_dm_drs.py,
// gcc + ASan/UBSan). The caller (hle_nvn.c) reads the switches, feeds live
// measurements and applies the scale through an actuator that already exists
// and is safe for that game (the render-scale stub's state page, or the
// engine GPU-clock steering). This module never scales a render target by
// itself: docs/MOTOR_ADAPTATIVO.md records why a generic host-side target
// scale would break copies, CPU readback, aliasing and pixel-fixed post.
//
// Default (Edward, 2026-12-12): AUTO, connected where a safe actuator
// exists, with the full safety net -- conservative start at 1.0, a
// conservative floor, automatic revert to 1.0 when the frame p95 worsens
// after lowering or on a crash, and the player's "Se ve mal" button in
// diagnosis (DM_DRS=off for that game). Fixed aggressive scaling is never
// the default. Where no safe actuator exists the scale stays 1.0.
#pragma once
#include <stdint.h>

enum { DM_DRS_OFF = 0, DM_DRS_AUTO = 1, DM_DRS_FIXED = 2 };
// dm_drs_tick events (bitmask).
enum { DM_DRS_EV_CHANGED = 1, DM_DRS_EV_REVERTED = 2, DM_DRS_EV_LATCHED_OFF = 4 };

typedef struct {
    int mode;            // DM_DRS_OFF / AUTO / FIXED
    int explicit_mode;   // 1: DM_DRS was set for this game; 0: the AUTO default
    float min_scale;     // floor, 0.5..1.0 (default 0.85: conservative)
    float max_scale;     // ceiling, min..1.0 (default 1.0)
    float fixed_scale;   // DM_DRS_FIXED: the scale, clamped to min..max
    int target_fps;      // 0: the caller decides (the game's own rate)
} dm_drs_cfg;

typedef struct {
    float scale;         // current scale, starts at the ceiling (1.0 by default)
    float baseline_p95;  // frame p95 (ms) before the last lowering; 0: none
    int bad_windows;     // consecutive windows worse than the baseline
    int cooldown;        // windows to wait before raising again
    int latched_off;     // reverted: stays at 1.0 for the rest of the run
    int started;
} dm_drs_state;

// Parse the four switches (any may be NULL). DM_DRS: unset/"" = AUTO (the
// default, explicit_mode 0), "off"/"0" = off, "auto"/"1" = auto,
// "fixed"/"fijo" = fixed at DM_DRS_MAX, "fixed:0.75"/"fijo:0.75"/"0.75" =
// fixed at that scale. DM_DRS_MIN/MAX: numbers in 0.5..1.0, else the
// defaults. DM_DRS_TARGET_FPS: 20..120, else 0. Returns 1 when the values
// were understood, 0 when DM_DRS held something unknown (cfg then holds the
// safe AUTO default, so a typo never turns scaling aggressive or off the
// safety net; the caller logs it).
int dm_drs_parse(const char *drs, const char *min_s, const char *max_s,
                 const char *target_s, dm_drs_cfg *cfg);

void dm_drs_init(dm_drs_state *st, const dm_drs_cfg *cfg);

// One governor window (the caller aggregates ~30 presents: GPU p90 and
// frame-interval p95 in ms, target fps resolved). Heuristic, documented as
// such: the game is treated as GPU-bound when the GPU p90 fills at least
// 70% of the frame p95 -- lowering resolution only helps then; a CPU-bound
// game keeps its scale. Lowering needs the p95 over the target budget and
// a GPU p90 over 85% of it; raising needs real headroom (p95 under 80% of
// budget and GPU p90 under 70%), after a cooldown, so it does not oscillate.
// Revert: if the p95 is more than 15% worse than before a lowering for two
// consecutive windows, the scale returns to 1.0 and latches off for the run.
// Returns DM_DRS_EV_* bits; st->scale is the scale to apply.
int dm_drs_tick(dm_drs_state *st, const dm_drs_cfg *cfg,
                double gpu_p90_ms, double frame_p95_ms, int target_fps);

// A crash (or the player saying it looks wrong, live): back to 1.0, latched
// off for the run. Returns the event bits.
int dm_drs_revert(dm_drs_state *st);

// The scale a fixed configuration applies, clamped; AUTO/OFF give the ceiling.
float dm_drs_fixed_scale(const dm_drs_cfg *cfg);

// Eligibility of a render target for a future generic host-side scale
// (docs/MOTOR_ADAPTATIVO.md, sondeo): 1 only for a plain 2D colour/depth
// target with no CPU readback, no packaged contents, one layer, one level
// and at least 256x256. Nothing scales targets generically yet; this is the
// tested gate such a phase must pass, per game and opt-in.
int dm_drs_rt_eligible(uint32_t w, uint32_t h, uint32_t samples, uint32_t layers,
                       uint32_t levels, int linear, int packaged, int cpu_read,
                       int window_texture);

// The scaled extent of w x h at scale (0.5..1.0): rounded, at least 1, never
// larger than the original. Viewport/scissor of a scaled pass must use the
// same factor (dm_drs_scaled_rect).
void dm_drs_scaled_extent(uint32_t w, uint32_t h, float scale, uint32_t *ow, uint32_t *oh);
void dm_drs_scaled_rect(int32_t x, int32_t y, uint32_t w, uint32_t h, float scale,
                        int32_t *ox, int32_t *oy, uint32_t *ow, uint32_t *oh);

// The live scale, published by the governor's caller for the present pass
// (FSR1 upscale when DRS lowered the picture). Weakly referenced by callers.
void dm_drs_publish(float scale, int active);
float dm_drs_current_scale(void);
int dm_drs_is_active(void);
