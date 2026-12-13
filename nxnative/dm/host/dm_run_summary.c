// Per-run telemetry (KYVREN 1.1 "Sistema Dual", Fase 0): see dm_run_summary.h. The summary is the
// evidence later phases read (FPSLocker by build ID, driver rules, the diagnostic card), so every
// number here is measured in this process or left null: no fps, temperature or GPU is ever guessed.
//
// Definitions, so two runs compare honestly:
//   fps_mean      presented frames over the span first->last present (the boot before the first
//                 frame is not counted against the game)
//   fps_min       1000 / worst frame interval in ms, pauses excluded (an interval over 2 s is a
//                 background/load pause, counted in "pauses", not a frame drop)
//   frametime_p95 the 95th percentile interval from a 1 ms histogram (buckets 0..250 ms, then one
//                 overflow bucket reported as 251): accurate to the bucket, by design
//   ram_peak_mb   the process's peak RSS (getrusage ru_maxrss) at write time
//   thermal_peak  hottest SoC/battery reading sampled every 600 frames through dm_counter_temps
//                 (the frame counter's own source; -1000 = the phone would not say, reported null)
#include "dm_run_summary.h"
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <dirent.h>
#include <sys/resource.h>
#if defined(__ANDROID__)
#include <sys/system_properties.h>
#endif

// Providers other files may define (weak: absent provider, absent fact). hle.c owns the stub table,
// gfx_vk_core.c the GPU/driver names, front_android.c the temperatures, dm_game_cfg.c the build.
__attribute__((weak)) unsigned dm_stub_count(void);
__attribute__((weak)) const char *dm_stub_name(unsigned i);
__attribute__((weak)) unsigned dm_stub_calls(unsigned i);
__attribute__((weak)) const char *dm_run_gpu_name(void);
__attribute__((weak)) const char *dm_run_driver_name(void);
__attribute__((weak)) void dm_counter_temps(int *soc, int *bat);
__attribute__((weak)) const char *dm_run_main_build(void);
__attribute__((weak)) const char *dm_run_game_version(void);
__attribute__((weak)) const char *dm_run_title_id(void);
#include "dm_async_pipe.h"   // KYVREN 1.2 Fase 2: async pipeline counters (weak provider in the Vulkan backend)
__attribute__((weak)) int dm_async_pipe_stats(dm_ap_stats *out);

#define RS_HIST 251            // 1 ms buckets 0..250, bucket 250 also catches everything slower
#define RS_LIST_CAP 256        // stub/import names listed; the rest is a count, not a longer file
#define RS_REFRESH_FRAMES 600  // periodic rewrite cadence (~10 s at 60 fps, ~20 s at 30)

static _Atomic uint64_t g_frames, g_first_ns, g_last_ns, g_prev_ns, g_worst_ns, g_pauses;
static _Atomic uint64_t g_hist[RS_HIST];
static _Atomic int g_thermal_soc = -1000, g_thermal_bat = -1000;
static _Atomic int g_rotated, g_writing;

static uint64_t rs_now_ns(void) {
    struct timespec ts; clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000000000ull + (uint64_t)ts.tv_nsec;
}

static int rs_enabled(void) {
    const char *e = getenv("DM_RUN_SUMMARY");
    return !(e && *e && !strcmp(e, "0"));
}

void dm_run_frame(void) {
    if (!rs_enabled()) return;
    uint64_t now = rs_now_ns(), prev = atomic_exchange(&g_prev_ns, now);
    uint64_t n = atomic_fetch_add(&g_frames, 1) + 1;
    if (n == 1) atomic_store(&g_first_ns, now);
    atomic_store(&g_last_ns, now);
    if (prev && now > prev) {
        uint64_t d = now - prev;
        if (d > 2000000000ull) atomic_fetch_add(&g_pauses, 1);   // background/load: not a frame drop
        else {
            uint64_t ms = d / 1000000ull;
            atomic_fetch_add(&g_hist[ms < RS_HIST - 1 ? ms : RS_HIST - 1], 1);
            uint64_t w = atomic_load(&g_worst_ns);
            while (d > w && !atomic_compare_exchange_weak(&g_worst_ns, &w, d)) { }
        }
    }
    if (n % RS_REFRESH_FRAMES == 0) {
        if (dm_counter_temps) {   // sample the peaks the counter would show; -1000 = not readable
            int soc = -1000, bat = -1000; dm_counter_temps(&soc, &bat);
            if (soc > atomic_load(&g_thermal_soc)) atomic_store(&g_thermal_soc, soc);
            if (bat > atomic_load(&g_thermal_bat)) atomic_store(&g_thermal_bat, bat);
        }
        dm_run_summary_write("running");
    }
}

// ---- JSON writing (fixed schema, escaped strings, no allocation beyond the file buffer) ----
static void rs_str(FILE *f, const char *s) {
    if (!s || !*s) { fputs("null", f); return; }
    fputc('"', f);
    for (const unsigned char *p = (const unsigned char *)s; *p; p++) {
        if (*p == '"' || *p == '\\') fprintf(f, "\\%c", *p);
        else if (*p < 0x20) fprintf(f, "\\u%04x", *p);
        else fputc(*p, f);
    }
    fputc('"', f);
}

static const char *rs_prop(const char *name, char *buf, size_t cap) {
#if defined(__ANDROID__)
    if (__system_property_get(name, buf) > 0) return buf;
#else
    (void)name;
#endif
    snprintf(buf, cap, "%s", "");
    return buf;
}

// The driver the run used, by short name only: DM_VK_DRIVER's library basename (a Turnip the pack
// carries), or "system" for the device's own. The full path names the player's folders: never logged.
static const char *rs_driver_lib(char *buf, size_t cap) {
    const char *e = getenv("DM_VK_DRIVER");
    if (!e || !*e) return "system";
    const char *base = strrchr(e, '/');
    snprintf(buf, cap, "%s", base ? base + 1 : e);
    return buf;
}

static long rs_captured_shaders(const char *root) {
    char path[1024]; snprintf(path, sizeof path, "%s/captured_shaders", root);
    DIR *d = opendir(path);
    if (!d) return 0;
    long n = 0; struct dirent *e;
    while ((e = readdir(d))) if (e->d_name[0] != '.') n++;
    closedir(d);
    return n;
}

void dm_run_summary_write(const char *outcome) {
    if (!rs_enabled()) return;
    const char *root = getenv("DM_ROOT");
    if (!root || !*root) return;
    if (atomic_exchange(&g_writing, 1)) return;   // one writer: a crash inside a periodic write keeps the older copy
    char path[1024], tmp[1040], prev[1040];
    snprintf(path, sizeof path, "%s/run-summary.json", root);
    snprintf(tmp, sizeof tmp, "%s.part", path);
    snprintf(prev, sizeof prev, "%s/run-summary.prev.json", root);
    if (!atomic_exchange(&g_rotated, 1)) rename(path, prev);   // the run before this one, like log.prev.txt
    FILE *f = fopen(tmp, "w");
    if (!f) { atomic_store(&g_writing, 0); return; }

    uint64_t frames = atomic_load(&g_frames), first = atomic_load(&g_first_ns), last = atomic_load(&g_last_ns);
    double span_s = frames > 1 && last > first ? (double)(last - first) / 1e9 : 0;
    double fps_mean = span_s > 0 ? (double)(frames - 1) / span_s : 0;
    uint64_t worst = atomic_load(&g_worst_ns);
    double fps_min = worst ? 1e9 / (double)worst : 0;
    uint64_t intervals = 0;
    for (int i = 0; i < RS_HIST; i++) intervals += atomic_load(&g_hist[i]);
    long p95_ms = -1;
    if (intervals) {
        uint64_t want = (intervals * 95 + 99) / 100, seen = 0;
        for (int i = 0; i < RS_HIST; i++) { seen += atomic_load(&g_hist[i]); if (seen >= want) { p95_ms = i == RS_HIST - 1 ? 251 : i; break; } }
    }
    struct rusage ru; double ram_peak_mb = 0;
    if (!getrusage(RUSAGE_SELF, &ru)) {
#if defined(__APPLE__)
        ram_peak_mb = (double)ru.ru_maxrss / 1048576.0;   // macOS reports bytes
#else
        ram_peak_mb = (double)ru.ru_maxrss / 1024.0;      // Linux/Android report KiB
#endif
    }
    long pages = sysconf(_SC_PHYS_PAGES), psz = sysconf(_SC_PAGESIZE);
    double ram_total_gb = pages > 0 && psz > 0 ? (double)pages * (double)psz / 1073741824.0 : 0;
    char model[96], soc[96], platform[96], android[96], driver_lib[128];
    const char *mount = getenv("DM_ROMFS_MOUNT");
    int soc_c = atomic_load(&g_thermal_soc), bat_c = atomic_load(&g_thermal_bat);

    fprintf(f, "{\n  \"schema\": 1,\n  \"outcome\": "); rs_str(f, outcome);
    fprintf(f, ",\n  \"title_id\": "); rs_str(f, dm_run_title_id ? dm_run_title_id() : getenv("DM_GAME_ID"));
    fprintf(f, ",\n  \"mode\": \"%s\"", mount && *mount ? "mount" : "package");
    fprintf(f, ",\n  \"main_build_id\": "); rs_str(f, dm_run_main_build ? dm_run_main_build() : NULL);
    fprintf(f, ",\n  \"game_version\": "); rs_str(f, dm_run_game_version ? dm_run_game_version() : NULL);
    fprintf(f, ",\n  \"device\": {\"model\": "); rs_str(f, rs_prop("ro.product.model", model, sizeof model));
    fprintf(f, ", \"soc\": "); rs_str(f, rs_prop("ro.soc.model", soc, sizeof soc));
    fprintf(f, ", \"platform\": "); rs_str(f, rs_prop("ro.board.platform", platform, sizeof platform));
    fprintf(f, ", \"android\": "); rs_str(f, rs_prop("ro.build.version.release", android, sizeof android));
    fprintf(f, ", \"ram_total_gb\": %.2f, \"gpu\": ", ram_total_gb);
    rs_str(f, dm_run_gpu_name ? dm_run_gpu_name() : NULL);
    fprintf(f, "},\n  \"driver\": {\"library\": "); rs_str(f, rs_driver_lib(driver_lib, sizeof driver_lib));
    fprintf(f, ", \"name\": "); rs_str(f, dm_run_driver_name ? dm_run_driver_name() : NULL);
    fprintf(f, "},\n  \"frames\": %llu, \"span_s\": %.3f", (unsigned long long)frames, span_s);
    if (frames > 1) fprintf(f, ",\n  \"fps_mean\": %.2f, \"fps_min\": %.2f, \"frametime_p95_ms\": %ld, \"pauses\": %llu",
                            fps_mean, fps_min, p95_ms, (unsigned long long)atomic_load(&g_pauses));
    else fprintf(f, ",\n  \"fps_mean\": null, \"fps_min\": null, \"frametime_p95_ms\": null, \"pauses\": %llu",
                 (unsigned long long)atomic_load(&g_pauses));
    fprintf(f, ",\n  \"ram_peak_mb\": %.1f", ram_peak_mb);
    fprintf(f, ",\n  \"thermal_peak_c\": {\"soc\": %s, \"battery\": %s}",
            soc_c > -1000 ? (snprintf(model, sizeof model, "%d", soc_c), model) : "null",
            bat_c > -1000 ? (snprintf(soc, sizeof soc, "%d", bat_c), soc) : "null");
    fprintf(f, ",\n  \"captured_shaders_pending\": %ld", rs_captured_shaders(root));
    {   // Fase 2, additive: background pipeline progress (pending = waiting + in flight).
        // Null where no Vulkan backend provides it -- never invented.
        dm_ap_stats ap;
        if (dm_async_pipe_stats && dm_async_pipe_stats(&ap))
            fprintf(f, ",\n  \"async_pipelines\": {\"queued\": %llu, \"pending\": %llu, \"in_flight\": %llu, "
                       "\"completed\": %llu, \"failed\": %llu, \"draws_left_out\": %llu, \"sync_built\": %llu, "
                       "\"sync_young\": %llu, \"sync_unsafe\": %llu, \"sync_queue_full\": %llu, \"sync_off\": %llu, "
                       "\"queue_peak\": %llu, \"compute_sync_built\": %llu, \"compute_warm_built\": %llu, "
                       "\"prewarm_done\": %llu, \"prewarm_total\": %llu}",
                    (unsigned long long)ap.queued, (unsigned long long)ap.pending, (unsigned long long)ap.in_flight,
                    (unsigned long long)ap.completed, (unsigned long long)ap.failed, (unsigned long long)ap.draws_left_out,
                    (unsigned long long)ap.sync_built, (unsigned long long)ap.sync_young, (unsigned long long)ap.sync_unsafe,
                    (unsigned long long)ap.sync_queue_full, (unsigned long long)ap.sync_off, (unsigned long long)ap.queue_peak,
                    (unsigned long long)ap.compute_sync_built, (unsigned long long)ap.compute_warm_built,
                    (unsigned long long)ap.prewarm_done, (unsigned long long)ap.prewarm_total);
        else fprintf(f, ",\n  \"async_pipelines\": null");
    }

    unsigned nstub = dm_stub_count ? dm_stub_count() : 0, called = 0, shown = 0;
    for (unsigned i = 0; i < nstub; i++) if (dm_stub_calls(i)) called++;
    fprintf(f, ",\n  \"stubs_called\": [");
    for (unsigned i = 0; i < nstub && shown < RS_LIST_CAP; i++) {
        unsigned c = dm_stub_calls(i);
        if (!c) continue;
        fprintf(f, "%s{\"name\": ", shown ? ", " : ""); rs_str(f, dm_stub_name(i));
        fprintf(f, ", \"calls\": %u}", c); shown++;
    }
    fprintf(f, "],\n  \"stubs_called_total\": %u, \"stubs_called_truncated\": %u", called, called - shown);
    shown = 0;
    fprintf(f, ",\n  \"imports_missing\": [");
    for (unsigned i = 0; i < nstub && shown < RS_LIST_CAP; i++) {
        fprintf(f, "%s", shown ? ", " : ""); rs_str(f, dm_stub_name(i)); shown++;
    }
    fprintf(f, "],\n  \"imports_missing_total\": %u, \"imports_missing_truncated\": %u\n}\n",
            nstub, nstub - shown);
    int ok = fclose(f) == 0;
    if (ok) rename(tmp, path); else unlink(tmp);
    atomic_store(&g_writing, 0);
}
