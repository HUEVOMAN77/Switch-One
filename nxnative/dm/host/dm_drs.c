// KYVREN 1.2 Fase 1: DRS decision logic (see dm_drs.h). Pure C, no platform.
#include "dm_drs.h"
#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>

static float clamp_scale(float s) { return s < 0.5f ? 0.5f : s > 1.0f ? 1.0f : s; }

static int parse_scale(const char *s, float *out) {
    if (!s || !*s) return 0;
    char *e; float v = strtof(s, &e);
    if (e == s || *e || !(v >= 0.5f && v <= 1.0f)) return 0;
    *out = v; return 1;
}

int dm_drs_parse(const char *drs, const char *min_s, const char *max_s,
                 const char *target_s, dm_drs_cfg *cfg) {
    cfg->mode = DM_DRS_AUTO; cfg->explicit_mode = 0;
    cfg->min_scale = 0.85f; cfg->max_scale = 1.0f; cfg->fixed_scale = 1.0f;
    cfg->target_fps = 0;
    float v;
    if (parse_scale(min_s, &v)) cfg->min_scale = v;
    if (parse_scale(max_s, &v)) cfg->max_scale = v;
    if (cfg->max_scale < cfg->min_scale) cfg->max_scale = cfg->min_scale;
    if (target_s && *target_s) {
        char *e; long t = strtol(target_s, &e, 10);
        if (e != target_s && !*e && t >= 20 && t <= 120) cfg->target_fps = (int)t;
    }
    if (!drs || !*drs) return 1;   // unset: AUTO by default (Edward, 2026-12-12)
    cfg->explicit_mode = 1;
    if (!strcmp(drs, "off") || !strcmp(drs, "0")) { cfg->mode = DM_DRS_OFF; return 1; }
    if (!strcmp(drs, "auto") || !strcmp(drs, "1")) { cfg->mode = DM_DRS_AUTO; return 1; }
    if (!strcmp(drs, "fixed") || !strcmp(drs, "fijo")) {
        cfg->mode = DM_DRS_FIXED; cfg->fixed_scale = cfg->max_scale; return 1;
    }
    const char *num = NULL;
    if (!strncmp(drs, "fixed:", 6)) num = drs + 6;
    else if (!strncmp(drs, "fijo:", 5)) num = drs + 5;
    else num = drs;
    if (parse_scale(num, &v)) {
        cfg->mode = DM_DRS_FIXED;
        cfg->fixed_scale = v < cfg->min_scale ? cfg->min_scale
                         : v > cfg->max_scale ? cfg->max_scale : v;
        return 1;
    }
    cfg->mode = DM_DRS_AUTO; cfg->explicit_mode = 0;   // unknown: safe AUTO default
    return 0;
}

void dm_drs_init(dm_drs_state *st, const dm_drs_cfg *cfg) {
    st->scale = cfg->mode == DM_DRS_FIXED ? dm_drs_fixed_scale(cfg) : cfg->max_scale;
    st->baseline_p95 = 0; st->bad_windows = 0; st->cooldown = 0;
    st->latched_off = 0; st->started = 1;
}

float dm_drs_fixed_scale(const dm_drs_cfg *cfg) {
    float s = clamp_scale(cfg->fixed_scale);
    return s < cfg->min_scale ? cfg->min_scale : s > cfg->max_scale ? cfg->max_scale : s;
}

int dm_drs_revert(dm_drs_state *st) {
    int ev = DM_DRS_EV_REVERTED | DM_DRS_EV_LATCHED_OFF;
    if (st->scale != 1.0f) ev |= DM_DRS_EV_CHANGED;
    st->scale = 1.0f; st->latched_off = 1; st->bad_windows = 0; st->baseline_p95 = 0;
    return ev;
}

int dm_drs_tick(dm_drs_state *st, const dm_drs_cfg *cfg,
                double gpu_p90_ms, double frame_p95_ms, int target_fps) {
    if (!st->started) dm_drs_init(st, cfg);
    if (cfg->mode == DM_DRS_OFF || st->latched_off) {
        if (st->scale != 1.0f) { st->scale = 1.0f; return DM_DRS_EV_CHANGED; }
        return 0;
    }
    if (cfg->mode == DM_DRS_FIXED) {
        float s = dm_drs_fixed_scale(cfg);
        if (s != st->scale) { st->scale = s; return DM_DRS_EV_CHANGED; }
        return 0;
    }
    // AUTO. No measurement, no move: never guess.
    if (target_fps < 20 || target_fps > 120 || gpu_p90_ms < 0 || frame_p95_ms <= 0)
        return 0;
    double budget = 1000.0 / target_fps;
    // Revert check first: lowering made it worse, twice in a row.
    if (st->baseline_p95 > 0 && st->scale < cfg->max_scale) {
        if (frame_p95_ms > st->baseline_p95 * 1.15) {
            if (++st->bad_windows >= 2) return dm_drs_revert(st);
        } else st->bad_windows = 0;
    }
    int gpu_bound = gpu_p90_ms >= 0.70 * frame_p95_ms;   // heuristic (dm_drs.h)
    if (frame_p95_ms > budget * 1.05 && gpu_bound && gpu_p90_ms > budget * 0.85
            && st->scale > cfg->min_scale) {
        if (st->baseline_p95 <= 0) st->baseline_p95 = (float)frame_p95_ms;
        float s = st->scale - 0.05f;
        if (s < cfg->min_scale) s = cfg->min_scale;
        st->scale = s; st->cooldown = 2; st->bad_windows = 0;
        return DM_DRS_EV_CHANGED;
    }
    if (st->cooldown > 0) { st->cooldown--; return 0; }
    if (frame_p95_ms < budget * 0.80 && gpu_p90_ms < budget * 0.70
            && st->scale < cfg->max_scale) {
        float s = st->scale + 0.05f;
        if (s > cfg->max_scale) s = cfg->max_scale;
        st->scale = s;
        if (s >= cfg->max_scale) st->baseline_p95 = 0;
        return DM_DRS_EV_CHANGED;
    }
    return 0;
}

int dm_drs_rt_eligible(uint32_t w, uint32_t h, uint32_t samples, uint32_t layers,
                       uint32_t levels, int linear, int packaged, int cpu_read,
                       int window_texture) {
    (void)samples;   // MSAA resolves are the caller's problem to prove, not a gate here
    return w >= 256 && h >= 256 && layers == 1 && levels == 1
        && !linear && !packaged && !cpu_read && !window_texture;
}

void dm_drs_scaled_extent(uint32_t w, uint32_t h, float scale, uint32_t *ow, uint32_t *oh) {
    float s = clamp_scale(scale);
    uint32_t a = (uint32_t)(w * s + 0.5f), b = (uint32_t)(h * s + 0.5f);
    *ow = a < 1 ? 1 : a > w ? w : a;
    *oh = b < 1 ? 1 : b > h ? h : b;
}

void dm_drs_scaled_rect(int32_t x, int32_t y, uint32_t w, uint32_t h, float scale,
                        int32_t *ox, int32_t *oy, uint32_t *ow, uint32_t *oh) {
    float s = clamp_scale(scale);
    *ox = (int32_t)(x * s); *oy = (int32_t)(y * s);
    dm_drs_scaled_extent(w, h, s, ow, oh);
}

static _Atomic float g_scale = 1.0f;
static _Atomic int g_active;
void dm_drs_publish(float scale, int active) {
    atomic_store(&g_scale, clamp_scale(scale));
    atomic_store(&g_active, active ? 1 : 0);
}
float dm_drs_current_scale(void) { return atomic_load(&g_scale); }
int dm_drs_is_active(void) { return atomic_load(&g_active); }
