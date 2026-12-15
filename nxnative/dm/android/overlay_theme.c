// Android port: the on-screen gamepad's theme (overlay_layout.h ov_theme), read from the APK's assets/overlay: theme.tsv (devtools/theme_render.py writes it,
// dm/android/themes/README.md) and one atlas per layout, <layout>.png. porter packs only the game's pack (dm/android/themes/themes.tsv, the ergo pack for a
// game with no row), so the app never chooses. No asset (an APK made without one, the adb shell executable): the gamepad is drawn without a theme.
// The atlases are 8-bit PNGs, RGBA or 256 colours with their alphas (what theme_render.py saves), decoded here with the system's zlib.
#include "dm.h"
#include "overlay_layout.h"
#include "pixel_font_latin1.h"
#include <android/asset_manager.h>
#include <math.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <zlib.h>

__attribute__((weak)) AAssetManager *dm_front_assets(void) { return NULL; }
__attribute__((weak)) const char *dm_front_root(void);   // front_player.c: the pack (the player's path has no APK assets, the theme comes from its overlay/)

static uint8_t *file_asset(const char *path, size_t *n) {
    FILE *f = fopen(path, "rb"); if (!f) return NULL;
    fseek(f, 0, SEEK_END); long len = ftell(f); fseek(f, 0, SEEK_SET);
    if (len < 0 || len > 32 << 20) { fclose(f); return NULL; }
    uint8_t *b = malloc((size_t)len + 1);
    if (b && fread(b, 1, (size_t)len, f) != (size_t)len) { free(b); b = NULL; }
    fclose(f); if (b) { b[len] = 0; *n = (size_t)len; }
    return b;
}

static uint8_t *asset(const char *name, size_t *n) {   // the whole asset, NUL-terminated (malloc), NULL when there is none
    *n = 0;
    AAssetManager *am = dm_front_assets(); AAsset *a = am ? AAssetManager_open(am, name, AASSET_MODE_BUFFER) : NULL;
    if (a) {
        off_t len = AAsset_getLength(a); if (len < 0 || len > 32 << 20) { AAsset_close(a); return NULL; }
        uint8_t *b = malloc((size_t)len + 1);
        if (b && AAsset_read(a, b, (size_t)len) != len) { free(b); b = NULL; }
        AAsset_close(a); if (b) { b[len] = 0; *n = (size_t)len; }
        return b;
    }
    const char *root = dm_front_root();   // the player's pack carries the theme as plain files (overlay/ beside the data)
    char p[800];
    if (root && root[0] && snprintf(p, sizeof p, "%s/%s", root, name) < (int)sizeof p) return file_asset(p, n);
    return NULL;
}

// The overlay's font (pixel_font.h): read once, kept for good. Without it the overlay draws Latin-1 only, with the font built in (pixel_font_latin1.h)
const uint8_t *dm_overlay_font(void) {
    static int tried; static const uint8_t *f; if (tried) return f;
    tried = 1; size_t n = 0; uint8_t *b = asset("font/ui.bin", &n);
    if (b && n >= 8 && !memcmp(b, "NXPF", 4)) f = b;
    else { free(b); f = PF_LATIN1; LOG("[RED] the APK has no overlay font (assets/font/ui.bin): the overlay draws Latin-1 only, Chinese, Japanese and Korean as boxes"); }
    return f;
}

static uint32_t be32(const uint8_t *p) { return (uint32_t)p[0] << 24 | p[1] << 16 | p[2] << 8 | p[3]; }
static uint8_t *png_rgba(const uint8_t *f, size_t n, int *pw, int *ph) {   // RGBA texels (malloc), NULL for a PNG of another kind
    if (n < 8 || memcmp(f, "\x89PNG\r\n\x1a\n", 8)) return NULL;
    uint32_t w = 0, h = 0; int type = -1; uint8_t pal[256][4]; memset(pal, 255, sizeof pal);
    uint8_t *z = NULL; size_t zn = 0;
    for (size_t i = 8; i + 12 <= n;) {
        uint32_t len = be32(f + i); const uint8_t *d = f + i + 8, *t = f + i + 4;
        if (i + 12 + len > n) break;
        if (!memcmp(t, "IHDR", 4) && len >= 13) {
            w = be32(d); h = be32(d + 4); type = d[9];
            if (d[8] != 8 || (type != 6 && type != 3) || d[12] || !w || !h || w > 8192 || h > 8192 || (uint64_t)w * h > 16u << 20) { free(z); return NULL; }   // 8 bits, RGBA or palette, not interlaced, at most 16 Mpx (a theme atlas, not a zip bomb)
        } else if (!memcmp(t, "PLTE", 4)) { for (uint32_t k = 0; k < len / 3 && k < 256; k++) { pal[k][0] = d[3 * k]; pal[k][1] = d[3 * k + 1]; pal[k][2] = d[3 * k + 2]; } }
        else if (!memcmp(t, "tRNS", 4)) { for (uint32_t k = 0; k < len && k < 256; k++) pal[k][3] = d[k]; }
        else if (!memcmp(t, "IDAT", 4)) { uint8_t *nz = realloc(z, zn + len); if (!nz) { free(z); return NULL; } z = nz; memcpy(z + zn, d, len); zn += len; }
        else if (!memcmp(t, "IEND", 4)) break;
        i += 12 + len;
    }
    if (type < 0 || !w || !h || !z) { free(z); return NULL; }
    size_t bpp = type == 6 ? 4 : 1, stride = w * bpp; uLongf rn = (uLongf)((stride + 1) * h);
    uint8_t *raw = malloc(rn), *out = malloc((size_t)w * h * 4);
    if (!raw || !out || uncompress(raw, &rn, z, (uLong)zn) != Z_OK || rn != (stride + 1) * h) { free(z); free(raw); free(out); return NULL; }
    free(z);
    for (uint32_t y = 0; y < h; y++) {   // the filters (PNG 9.2), in place, each row against the one above it
        uint8_t *r = raw + y * (stride + 1) + 1, *u = y ? r - (stride + 1) : NULL; int ft = r[-1];
        if (ft > 4) { free(raw); free(out); return NULL; }
        for (size_t x = 0; x < stride; x++) {
            int a = x >= bpp ? r[x - bpp] : 0, b = u ? u[x] : 0, c = u && x >= bpp ? u[x - bpp] : 0;
            int p = a + b - c, pa = abs(p - a), pb = abs(p - b), pc = abs(p - c);
            r[x] += ft == 1 ? a : ft == 2 ? b : ft == 3 ? (a + b) / 2 : ft == 4 ? (pa <= pb && pa <= pc ? a : pb <= pc ? b : c) : 0;
        }
        uint8_t *o = out + (size_t)y * w * 4;
        if (type == 6) memcpy(o, r, stride); else for (uint32_t x = 0; x < w; x++) memcpy(o + 4 * x, pal[r[x]], 4);
    }
    free(raw); *pw = (int)w; *ph = (int)h;
    return out;
}

static int ctl_index(const char *name) {   // theme.tsv's name of a control (overlay_default.tsv's) → its index in the layouts
    for (int i = 0; i < OV_N; i++) if (!strcmp(name, OV_LAYOUTS[0][i].name)) return i;
    return -1;
}

// Dragon Ball FighterZ (0100A250097F0000) only: its gamepad as Edward's reference -- every button black with an
// orange border and a white letter, the stick bases black with orange rings, each knob an orange sphere with four
// red stars -- but translucent, a watermark over the game, and with no logo buttons. There is no dbz pack in
// dm/android/themes (a pack's atlas is a PNG, made on a PC with devtools/theme_render.py); instead the pack
// FighterZ is packed with (ergo, themes.tsv has no row for it) is recoloured here, in memory, sprite by sprite,
// once per layout, before its atlas reaches the GPU. Every sprite keeps its place, size, shape and letter: in the
// ergo design the fill is grey and the border and letter ice-blue at a stronger alpha, so a pixel's own colour
// says which part it is (ice-blue is far bluer than the grey fill) and its alpha separates the letter from the
// border. Idle sprites are drawn at 80% of their alpha (the watermark); a held button keeps its full alpha and
// its own offset, and the design's held accent overlay makes its fill read as ink, so it fills orange under its
// white letter (the menu button's held overlay is opaque, so its whole pill goes orange). No other game
// is touched: the gate is the title ID the shell passes in DM_GAME_ID (the compiled DM_GAME_ID of a per-game build
// when the environment has none), and every other title's atlas goes to the GPU exactly as read.
static int dbz_game(void) {
    const char *id = getenv("DM_GAME_ID");
#ifdef DM_GAME_ID
    if (!id) id = DM_GAME_ID;   // only a per-game build whose shell gave no id at all: an empty DM_GAME_ID is the shell saying "no game", never FighterZ
#endif
    if (!id) return 0;
    const char *want = "0100A250097F0000";
    for (int i = 0; want[i]; i++) {
        char c = id[i]; if (c >= 'a' && c <= 'z') c = (char)(c - 'a' + 'A');
        if (c != want[i]) return 0;
    }
    return id[16] == 0;
}
static void dbz_star(ov_theme *t, float cx, float cy, float r, const uint8_t rgb[3], float alpha) {   // a flat five-pointed star, straight alpha over the atlas
    if (r < 2) return;
    float vx[10], vy[10];
    for (int i = 0; i < 10; i++) {
        float a = -1.5707963f + i * 0.6283185f, rr = i & 1 ? r * 0.382f : r;   // outer points and the valleys between them
        vx[i] = cx + rr * cosf(a); vy[i] = cy + rr * sinf(a);
    }
    int x0 = (int)(cx - r) - 1, x1 = (int)(cx + r) + 1, y0 = (int)(cy - r) - 1, y1 = (int)(cy + r) + 1;
    if (x0 < 0) x0 = 0; if (y0 < 0) y0 = 0; if (x1 >= t->w) x1 = t->w - 1; if (y1 >= t->h) y1 = t->h - 1;
    for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) {
        int cover = 0;
        for (int sy = 0; sy < 2; sy++) for (int sx = 0; sx < 2; sx++) {   // 2x2 samples: the atlas is drawn scaled, its own filtering does the rest
            float px = x + 0.25f + 0.5f * sx, py = y + 0.25f + 0.5f * sy; int in = 0;
            for (int i = 0, j = 9; i < 10; j = i++)
                if ((vy[i] > py) != (vy[j] > py) && px < (vx[j] - vx[i]) * (py - vy[i]) / (vy[j] - vy[i]) + vx[i]) in = !in;
            cover += in;
        }
        if (!cover) continue;
        uint8_t *p = t->px + 4 * ((size_t)y * t->w + x);
        float sa = alpha * cover / 4.0f / 255.0f, da = p[3] / 255.0f, oa = sa + da * (1 - sa);
        if (oa <= 0) continue;
        for (int k = 0; k < 3; k++) p[k] = (uint8_t)((rgb[k] * sa + p[k] * da * (1 - sa)) / oa + 0.5f);
        p[3] = (uint8_t)(oa * 255 + 0.5f);
    }
}
static void dbz_recolour(ov_theme *t) {
    static const uint8_t fill[3] = {12, 12, 14}, fill_held[3] = {64, 34, 10},
                         border[3] = {245, 130, 20}, border_held[3] = {255, 170, 60},
                         letter[3] = {245, 245, 245}, sphere[3] = {245, 140, 24}, shine[3] = {255, 196, 107},
                         star[3] = {217, 40, 30};
    for (int i = 0; i < t->n; i++) {
        const ov_tsprite *s = &t->sp[i];
        if (s->state == OVT_DECOR) continue;   // a decoration is not a button: left as it is (ergo has none)
        int held = s->state == OVT_HELD, knob = s->state == OVT_KNOB;
        int menu_held = held && !strcmp(OV_LAYOUTS[0][s->ctl].name, "menu");
        int x0 = (int)s->u, y0 = (int)s->v, x1 = x0 + (int)s->w, y1 = y0 + (int)s->h;
        if (x0 < 0) x0 = 0; if (y0 < 0) y0 = 0; if (x1 > t->w) x1 = t->w; if (y1 > t->h) y1 = t->h;
        float cx = s->u + s->w / 2, cy = s->v + s->h / 2, m = s->w < s->h ? s->w : s->h;
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
            uint8_t *p = t->px + 4 * ((size_t)y * t->w + x);
            if (!p[3]) continue;
            const uint8_t *c;
            if (knob) {   // the orange sphere: lighter towards its top left, as the reference's ball
                float dx = (x - cx) / (m / 2), dy = (y - cy) / (m / 2);
                float d = sqrtf((dx + 0.38f) * (dx + 0.38f) + (dy + 0.42f) * (dy + 0.42f));
                float f = d < 1.1f ? (1.1f - d) / 1.1f * 0.55f : 0;
                for (int k = 0; k < 3; k++) p[k] = (uint8_t)(sphere[k] + (shine[k] - sphere[k]) * f + 0.5f);
            } else {
                int ink = p[2] - p[0] >= 32;   // ice-blue (border, letter, rings) against the grey fill
                c = ink ? (p[3] >= 215 && !menu_held ? letter : held ? border_held : border) : held ? fill_held : fill;
                p[0] = c[0]; p[1] = c[1]; p[2] = c[2];
            }
            if (knob && p[3] < 160) p[3] = 160;   // the sphere reads as a ball, not as the button fill it was
            if (!held) p[3] = (uint8_t)(p[3] * 0.80f + 0.5f);   // the watermark: more transparent than the reference
        }
        if (knob)   // four red stars, two by two, as the reference's sphere
            for (int sy = -1; sy <= 1; sy += 2) for (int sx = -1; sx <= 1; sx += 2)
                dbz_star(t, cx + sx * m * 0.17f, cy + sy * m * 0.17f, m * 0.11f, star, 205);
    }
    LOG("[overlay] FighterZ gamepad: black, orange border, sphere knobs, watermark (dbz_recolour, %d sprites)", t->n);
}

static pthread_mutex_t g_mu = PTHREAD_MUTEX_INITIALIZER;
static ov_theme g_th[2]; static int g_tried[2];
const ov_theme *dm_overlay_theme(int layout) {
    static const char *const LAYOUT[2] = {"tablet", "phone"};
    if (layout < 0 || layout > 1) return NULL;
    pthread_mutex_lock(&g_mu);
    ov_theme *t = &g_th[layout];
    if (!g_tried[layout]) {
        g_tried[layout] = 1;
        size_t n = 0; char *tsv = (char *)asset("overlay/theme.tsv", &n), png[64] = "";
        if (!tsv) { LOG("[overlay] the APK has no gamepad theme (assets/overlay/theme.tsv): the gamepad is drawn without one"); pthread_mutex_unlock(&g_mu); return NULL; }
        int cap = 0, bad = 0; t->alpha = 1;
        for (char *line = strtok(tsv, "\n"); line; line = strtok(NULL, "\n")) {
            char lay[16], ctl[16], dir[16], st[16]; float f[6]; int dw, dh;
            if (line[0] == '#') continue;
            if (sscanf(line, "alpha\t%f", &f[0]) == 1) { if (isfinite(f[0]) && f[0] >= 0 && f[0] <= 1) t->alpha = f[0]; }
            else if (sscanf(line, "layout\t%15s\t%d\t%d\t%63s\t%f\t%f", lay, &dw, &dh, png, &f[0], &f[1]) == 6) {
                if (strcmp(lay, LAYOUT[layout])) { png[0] = 0; continue; }
                if (dh <= 0 || dw <= 0 || !isfinite(f[0]) || !isfinite(f[1]) || f[0] <= 0 || f[1] < 0) { bad = 1; break; }
                t->dh = (float)dh; t->scale = f[0]; t->travel = f[1];
                char nm[80]; snprintf(nm, sizeof nm, "overlay/%s", png); size_t pn;
                uint8_t *pf = asset(nm, &pn); t->px = pf ? png_rgba(pf, pn, &t->w, &t->h) : NULL; free(pf);
                if (!t->px) { LOG("[RED] [overlay] the gamepad theme's %s is missing or not an 8-bit RGBA / palette PNG: the gamepad is drawn without a theme", nm); bad = 1; break; }
            } else if (sscanf(line, "sprite\t%15s\t%15s\t%15s\t%15s\t%f\t%f\t%f\t%f\t%f\t%f", lay, ctl, dir, st, &f[0], &f[1], &f[2], &f[3], &f[4], &f[5]) == 10) {
                if (strcmp(lay, LAYOUT[layout])) continue;
                int c = ctl_index(ctl), s = !strcmp(st, "idle") ? OVT_IDLE : !strcmp(st, "held") ? OVT_HELD : !strcmp(st, "knob") ? OVT_KNOB : !strcmp(st, "decor") ? OVT_DECOR : -1;
                // theme.tsv's part is "-" for every control but the d-pad (ov_tsprite's dir is -1, none, and the drawing
                // only reads it for the d-pad): rejecting it left every game with only the d-pad's 8 sprites drawn
                // (the touches still worked, the layout is separate). Only a part that is neither "-" nor a direction goes.
                int d = !strcmp(dir, "-") ? -1 : !strcmp(dir, "right") ? 0 : !strcmp(dir, "left") ? 1 : !strcmp(dir, "down") ? 2 : !strcmp(dir, "up") ? 3 : -2;
                int finite = 1; for (int j = 0; j < 6; j++) finite &= isfinite(f[j]) != 0;
                if (c < 0 || s < 0 || d < -1 || !finite || f[2] <= 0 || f[3] <= 0 || f[2] > 8192 || f[3] > 8192 || f[0] < -8192 || f[0] > 16384 || f[1] < -8192 || f[1] > 16384 || f[4] < -8192 || f[4] > 8192 || f[5] < -8192 || f[5] > 8192) { LOG("[RED] [overlay] gamepad theme: a sprite of an unknown control, direction or state, or with bad geometry (%s %s %s): left out", ctl, dir, st); continue; }
                if (t->n == cap) { cap = cap ? 2 * cap : 64; t->sp = realloc(t->sp, (size_t)cap * sizeof *t->sp); if (!t->sp) { LOG("[RED] [overlay] gamepad theme sprite table allocation failed: drawn without a theme"); bad = 1; break; } }
                t->sp[t->n++] = (ov_tsprite){c, d, s, f[0], f[1], f[2], f[3], f[4], f[5]};
            }
        }
        free(tsv);
        if (bad || !t->px || !t->n || t->dh <= 0 || t->scale <= 0) {
            if (!bad) LOG("[RED] [overlay] the gamepad theme has no %s layout: the gamepad is drawn without a theme", LAYOUT[layout]);
            free(t->px); free(t->sp); memset(t, 0, sizeof *t);
        } else { t->layout = layout; int dbz = dbz_game(); if (dbz) dbz_recolour(t);
                 const char *gid = getenv("DM_GAME_ID");
                 LOG("[overlay] gamepad theme, %s layout: %d sprites, atlas %dx%d, game %s, dbz %s", LAYOUT[layout], t->n, t->w, t->h, gid && *gid ? gid : "(none)", dbz ? "on" : "off"); }
    }
    pthread_mutex_unlock(&g_mu);
    return t->n ? t : NULL;
}
void dm_overlay_theme_done(const ov_theme *t) {
    pthread_mutex_lock(&g_mu);
    for (int i = 0; i < 2; i++) if (t == &g_th[i]) { free(g_th[i].px); g_th[i].px = NULL; }
    pthread_mutex_unlock(&g_mu);
}
