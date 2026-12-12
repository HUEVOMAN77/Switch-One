// Per-run telemetry (KYVREN 1.1 "Sistema Dual", Fase 0): one JSON summary per run in the data pack
// (run-summary.json beside log.txt), so later phases decide from measured runs instead of guesses.
// The writer lives in dm_run_summary.c with no dm.h dependency; every fact it cannot know itself
// comes through a weak provider another file may define (stubs from hle.c, GPU/driver from the
// Vulkan backend, temperatures from the Android front, build/version from dm_game_cfg.c). A build
// that does not link a provider leaves that field empty/null in the summary -- never invented.
#pragma once

// One presented frame (gfx_vk_present.c, beside the frame-rate counter's own count). Cheap: a clock
// read and atomic adds; every 600 frames it also refreshes run-summary.json on disk, because exiting
// from the pause menu kills the :play process with no chance to say goodbye (GameActivity.endProcess)
// and the last periodic copy is what survives. Safe from any thread; one presenter thread in practice.
void dm_run_frame(void);

// Write run-summary.json now with this outcome: "running" (at start and periodically), "exited"
// (nnMain returned), "crashed" (the crash dump hook) or "shutdown" (graceful SIGTERM exit). The
// previous run's summary rotates to run-summary.prev.json on the first write of a run, like the log.
// No-op when DM_RUN_SUMMARY=0 or DM_ROOT is unset. Never allocates unboundedly, never logs paths:
// the driver is named by library basename (or "system"), the dumps of a mounted game are not named.
void dm_run_summary_write(const char *outcome);
