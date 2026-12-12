// dm_cfg: the game profile's constants at run time (dm_game_cfg.h). The defaults are the compiled game_profile.h of the game
// this host was built for (a ported game), or the neutral defaults of the universal host (build.py --universal); a pack's
// game.cfg overrides them key by key before the modules load. The key names and the values each key takes are game.tsv's own
// (dm/games/game.py header() validates the same sets at build time; here a bad value is refused with a [RED] line and the
// default stands, so a wrong game.cfg never stops the load -- the log says exactly what was refused and why).
#define DM_CFG_RAW   // the types and the compiled constants, not the accessors (dm_game_cfg.h)
#include "game_profile.h"
#include "dm_game_cfg.h"
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static const char *const def_modules[] = DM_GAME_MODULES;
static const dm_display_version def_display_versions[] = { DM_GAME_DISPLAY_VERSIONS };
#ifdef DM_GAME_FPS_LOCKS
static const dm_fps_lock def_fps_locks[] = { DM_GAME_FPS_LOCKS };
#endif
#ifdef DM_GAME_UE_MALLOC
static const dm_ue_malloc def_ue_malloc[] = { DM_GAME_UE_MALLOC };
#endif

struct dm_game_cfg dm_cfg = {
    .id = DM_GAME_ID, .name = DM_GAME_NAME, .program_id = DM_GAME_PROGRAM_ID,
    .modules = def_modules, .nmod = DM_GAME_NMOD, .romfs_marker = DM_GAME_ROMFS_MARKER,
    .mem_reserve = DM_GAME_MEM_RESERVE, .mem_alias = DM_GAME_MEM_ALIAS, .mem_stack = DM_GAME_MEM_STACK,
    .app_pool = DM_GAME_APP_POOL, .mem_used = DM_GAME_MEM_USED, .sys_resource = DM_GAME_SYS_RESOURCE,
    .args = DM_GAME_ARGS, .env = DM_GAME_ENV,
    .mem_map_limit = DM_GAME_MEM_MAP_LIMIT, .sock_loopback = DM_GAME_SOCK_LOOPBACK,
    .small_vpool_sparse = DM_GAME_SMALL_VPOOL_SPARSE,
    .display_versions = def_display_versions,
    .n_display_versions = (int)(sizeof def_display_versions / sizeof *def_display_versions),
    .present_display = DM_GAME_PRESENT_DISPLAY, .core_preempt = DM_GAME_CORE_PREEMPT,
    .alloc_big_align = DM_GAME_ALLOC_BIG_ALIGN,
    .fps_target = DM_GAME_FPS_TARGET, .fps_ceiling = DM_GAME_FPS_CEILING, .fps_hold = DM_GAME_FPS_HOLD,
#ifdef DM_GAME_SHARED_FONT_TTF
    .shared_font_ttf = DM_GAME_SHARED_FONT_TTF,
#else
    .shared_font_ttf = -1,
#endif
    .pad_layout = DM_GAME_PAD_LAYOUT, .opmode = DM_GAME_OPMODE, .perf_boost = DM_GAME_PERF_BOOST,
    .feedback_snap = DM_GAME_FEEDBACK_SNAP, .alpha_from_red = DM_GAME_ALPHA_FROM_RED,
    .tex_flush_upload = DM_GAME_TEX_FLUSH_UPLOAD, .render_cond = DM_GAME_RENDER_COND,
    .tex_dirty_upload = DM_GAME_TEX_DIRTY_UPLOAD, .tex_dyn_slots = DM_GAME_TEX_DYN_SLOTS,
    .tex_cpu_uncached = DM_GAME_TEX_CPU_UNCACHED,
    .gpu_ts_segment = DM_GAME_GPU_TS_SEGMENT, .gpu_tick_num = DM_GAME_GPU_TICK_NUM,
    .vconv_range = DM_GAME_VCONV_RANGE, .order_keep = DM_GAME_ORDER_KEEP, .tbuf_2d_row = DM_GAME_TBUF_2D_ROW,
#ifdef DM_GAME_FPS_LOCKS
    .fps_locks = def_fps_locks, .n_fps_locks = DM_GAME_FPS_LOCKS_N,
#endif
#ifdef DM_GAME_UE_MALLOC
    .ue_malloc = def_ue_malloc, .n_ue_malloc = DM_GAME_UE_MALLOC_N,
#endif
#ifdef DM_GAME_NVN_API_MAJOR
    .nvn_api_major = DM_GAME_NVN_API_MAJOR, .nvn_api_minor = DM_GAME_NVN_API_MINOR,
#else
    .nvn_api_major = -1, .nvn_api_minor = -1,
#endif
};

// The compiled memory partition, kept for the sanity check's fallback (after dm.h the macros read dm_cfg, not the constants).
static const uint64_t def_mem_reserve = DM_GAME_MEM_RESERVE, def_mem_alias = DM_GAME_MEM_ALIAS,
                      def_mem_stack = DM_GAME_MEM_STACK;

#include "dm.h"   // LOG (game_profile.h and dm_game_cfg.h are already in, by their #pragma once)

// The game.cfg keys: game.tsv's key names, each with the values game.py header() accepts for it. porter/universal.py writes
// exactly these keys (tests/test_universal.py holds the two lists together). Kinds: STR (kept as written), SIZE (a byte count,
// decimal or 0x hex, page-aligned; SIZE0 also takes 0), HEX (a 64-bit ID in hex), ONOFF, CHOICE (the index of the value in choices), CHOICE_INV
// (1 - index: op_mode console is 1), INT_SET (one of the integers in choices), MODULES (space-separated module names), API
// (device_api major.minor), TICK (gpu_tick_rate: 19.2 or 614.4 MHz, stored as ticks per 625 ns).
enum { K_STR, K_SIZE, K_SIZE0, K_HEX, K_ONOFF, K_CHOICE, K_CHOICE_INV, K_INT_SET, K_MODULES, K_API, K_TICK };
#define F(field) offsetof(struct dm_game_cfg, field)
static const struct { const char *name; int kind; size_t off; const char *choices; } cfg_keys[] = {
    { "universal", K_ONOFF, F(universal), NULL },
    { "title_id", K_STR, F(id), NULL },
    { "name", K_STR, F(name), NULL },
    { "program_id", K_HEX, F(program_id), NULL },
    { "modules", K_MODULES, 0, NULL },
    { "romfs_marker", K_STR, F(romfs_marker), NULL },
    { "mem_reserve", K_SIZE, F(mem_reserve), NULL },
    { "mem_alias", K_SIZE, F(mem_alias), NULL },
    { "mem_stack", K_SIZE, F(mem_stack), NULL },
    { "app_pool", K_SIZE, F(app_pool), NULL },
    { "mem_used", K_SIZE, F(mem_used), NULL },
    { "sys_resource", K_SIZE0, F(sys_resource), NULL },   // 0 is a real value: no system resource, no virtual address memory (Celeste; the neutral default is 32 MB, so refusing 0 left it on)
    { "game_args", K_STR, F(args), NULL },
    { "game_env", K_STR, F(env), NULL },
    { "mem_map_limit", K_ONOFF, F(mem_map_limit), NULL },
    { "sock_loopback", K_ONOFF, F(sock_loopback), NULL },
    { "small_vpool_sparse", K_ONOFF, F(small_vpool_sparse), NULL },
    { "present_interval", K_CHOICE, F(present_display), "game display" },
    { "core_preempt", K_ONOFF, F(core_preempt), NULL },
    { "alloc_big_align", K_ONOFF, F(alloc_big_align), NULL },
    { "fps_target", K_INT_SET, F(fps_target), "0 30 60" },
    { "fps_ceiling", K_INT_SET, F(fps_ceiling), "0 30" },
    { "fps_hold", K_ONOFF, F(fps_hold), NULL },
    { "shared_font", K_CHOICE, F(shared_font_ttf), "bfttf ttf" },
    { "pad_layout", K_CHOICE, F(pad_layout), "simple full touch" },
    { "op_mode", K_CHOICE_INV, F(opmode), "console handheld" },
    { "perf_mode", K_CHOICE, F(perf_boost), "follow boost" },
    { "feedback_snap", K_STR, F(feedback_snap), NULL },
    { "alpha_from_red", K_STR, F(alpha_from_red), NULL },
    { "tex_flush_upload", K_ONOFF, F(tex_flush_upload), NULL },
    { "render_cond", K_ONOFF, F(render_cond), NULL },
    { "tex_dirty_upload", K_ONOFF, F(tex_dirty_upload), NULL },
    { "tex_dyn_slots", K_ONOFF, F(tex_dyn_slots), NULL },
    { "tex_cpu_uncached", K_ONOFF, F(tex_cpu_uncached), NULL },
    { "gpu_timestamps", K_CHOICE, F(gpu_ts_segment), "submission segment" },
    { "gpu_tick_rate", K_TICK, F(gpu_tick_num), "19.2 614.4" },
    { "vconv_range", K_ONOFF, F(vconv_range), NULL },
    { "order_keep", K_ONOFF, F(order_keep), NULL },
    { "android_tbuf_2d_row", K_ONOFF, F(tbuf_2d_row), NULL },
    { "device_api", K_API, 0, NULL },
};
#undef F

static int choice_index(const char *choices, const char *v) {
    int i = 0;
    for (const char *p = choices; *p; p++) {
        const char *sp = strchr(p, ' ');
        size_t n = sp ? (size_t)(sp - p) : strlen(p);
        if (strlen(v) == n && !strncmp(p, v, n)) return i;
        if (!sp) break;
        p = sp; i++;
    }
    return -1;
}

// Apply one key=value row. 1: applied; 0: refused (the [RED] line says why, the default stands).
static int cfg_apply(const char *key, const char *v) {
    for (size_t k = 0; k < sizeof cfg_keys / sizeof *cfg_keys; k++) {
        if (strcmp(key, cfg_keys[k].name)) continue;
        char *dst = (char *)&dm_cfg + cfg_keys[k].off;
        char *end;
        switch (cfg_keys[k].kind) {
        case K_STR: *(const char **)dst = strdup(v); return 1;
        case K_SIZE: case K_SIZE0: {
            uint64_t n = strtoull(v, &end, 0);
            if (*end || (!n && cfg_keys[k].kind == K_SIZE) || (n & 0xfff)) break;
            *(uint64_t *)dst = n; return 1;
        }
        case K_HEX: {
            uint64_t n = strtoull(v, &end, 16);
            if (*end || !n) break;
            *(uint64_t *)dst = n; return 1;
        }
        case K_ONOFF:
            if (!strcmp(v, "on")) { *(int *)dst = 1; return 1; }
            if (!strcmp(v, "off")) { *(int *)dst = 0; return 1; }
            break;
        case K_CHOICE: case K_CHOICE_INV: {
            int i = choice_index(cfg_keys[k].choices, v);
            if (i < 0) break;
            *(int *)dst = cfg_keys[k].kind == K_CHOICE ? i : 1 - i; return 1;
        }
        case K_INT_SET: {
            long n = strtol(v, &end, 10);
            if (*end || choice_index(cfg_keys[k].choices, v) < 0) break;
            *(int *)dst = (int)n; return 1;
        }
        case K_TICK: {
            int i = choice_index(cfg_keys[k].choices, v);
            if (i < 0) break;
            *(uint64_t *)dst = i ? 384 : 12; return 1;
        }
        case K_API: {
            long maj = strtol(v, &end, 10);
            if (*end != '.' || maj < 0) break;
            long min = strtol(end + 1, &end, 10);
            if (*end || min < 0) break;
            dm_cfg.nvn_api_major = (int)maj; dm_cfg.nvn_api_minor = (int)min; return 1;
        }
        case K_MODULES: {
            static const char *mods[32];
            char *s = strdup(v), *save = NULL;
            int n = 0;
            for (char *t = strtok_r(s, " \t", &save); t && n < 32; t = strtok_r(NULL, " \t", &save)) mods[n++] = t;
            if (!n) { free(s); break; }
            dm_cfg.modules = mods; dm_cfg.nmod = n; return 1;   // s stays: the names point into it
        }
        }
        if (cfg_keys[k].choices)
            LOG("[RED] game.cfg: %s=%s refused (%s takes one of: %s); the compiled default stands",
                key, v, key, cfg_keys[k].choices);
        else
            LOG("[RED] game.cfg: %s=%s refused (not a value this key takes); the compiled default stands", key, v);
        return 0;
    }
    LOG("[RED] game.cfg: unknown key %s=%s ignored (the keys are game.tsv's; dm/host/dm_game_cfg.c lists them)", key, v);
    return 0;
}

void dm_game_cfg_load(const char *pack_root) {
    static int done;
    if (done) return;
    done = 1;
    char path[1024];
    snprintf(path, sizeof path, "%s/game.cfg", pack_root);
    FILE *f = fopen(path, "r");
    if (!f) { LOG("game.cfg: none in the pack; the compiled profile constants apply (game %s)", dm_cfg.id); return; }
    char line[2048];
    int applied = 0, refused = 0;
    while (fgets(line, sizeof line, f)) {
        char *e = line + strlen(line);
        while (e > line && (e[-1] == '\n' || e[-1] == '\r' || e[-1] == ' ' || e[-1] == '\t')) *--e = 0;
        char *p = line;
        while (*p == ' ' || *p == '\t') p++;
        if (!*p || *p == '#') continue;
        char *eq = strchr(p, '=');
        if (!eq) { LOG("[RED] game.cfg: row without '=' ignored: %s", p); refused++; continue; }
        *eq = 0;
        char *v = eq + 1;
        while (*v == ' ' || *v == '\t') v++;
        char *ke = p + strlen(p);
        while (ke > p && (ke[-1] == ' ' || ke[-1] == '\t')) *--ke = 0;
        if (cfg_apply(p, v)) { applied++; LOG("game.cfg: %s=%s", p, v); }
        else refused++;
    }
    fclose(f);
    dm_cfg.from_pack = applied;
    // The memory partition (hle_svc.c mem_init): alias at +256 MB, then stack, the heap takes the rest of mem_reserve. A
    // partition with no heap left cannot load anything: refuse the memory keys together, keep the compiled partition, say so.
    if (dm_cfg.mem_reserve <= 0x10000000ull + dm_cfg.mem_alias + dm_cfg.mem_stack) {
        LOG("[RED] game.cfg: mem_reserve %#llx leaves no heap beside alias %#llx and stack %#llx; the compiled memory partition stands",
            (unsigned long long)dm_cfg.mem_reserve, (unsigned long long)dm_cfg.mem_alias,
            (unsigned long long)dm_cfg.mem_stack);
        dm_cfg.mem_reserve = def_mem_reserve; dm_cfg.mem_alias = def_mem_alias; dm_cfg.mem_stack = def_mem_stack;
    }
    if (dm_cfg.tex_dirty_upload && !dm_cfg.tex_flush_upload) {   // game.py's rule for the pair
        LOG("[RED] game.cfg: tex_dirty_upload needs tex_flush_upload on; tex_dirty_upload stands off");
        dm_cfg.tex_dirty_upload = 0;
    }
    if (dm_cfg.pad_layout == 2 && dm_cfg.opmode) {   // game.py: touch needs handheld (the touch screen reaches the game only there)
        LOG("[RED] game.cfg: pad_layout touch needs op_mode handheld; op_mode stands handheld");
        dm_cfg.opmode = 0;
    }
    LOG("game.cfg: %d keys applied%s, %d refused; the rest keep the compiled defaults", applied,
        dm_cfg.universal ? " (universal pack: no profile, the constants come from this file)" : "", refused);
    if (dm_cfg.universal) {
        // Sistema Dual Fase 2: el pack dice si la preparación aprendió del perfil probado; apagarlo vale desde la
        // próxima preparación (los parches ya están en los módulos), aquí solo se nombra en el registro.
        const char *learn = getenv("DM_UNIVERSAL_LEARN");
        if (learn) LOG("game.cfg: universal learn %s (DM_UNIVERSAL_LEARN=%s)", learn[0] == '0' ? "off" : "on", learn);
    }
    LOG("game.cfg: game %s (%s), program %016llx, modules", dm_cfg.id, dm_cfg.name,
        (unsigned long long)dm_cfg.program_id);
    for (int i = 0; i < dm_cfg.nmod; i++) LOG("game.cfg:   module %s", dm_cfg.modules[i]);
}
