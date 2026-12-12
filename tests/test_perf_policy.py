# KYVREN Sistema Dual Fase 3: the pure decisions in nxnative/dm/host/dm_perf_policy.h
# (Modo Turbo, the thermal governor, the adaptive mount cache, prefetch, fast-core
# masks, prewarm record dedup), compiled and run on the host. The mechanisms
# (sched_setaffinity, APerformanceHint/AThermal by dlsym, pipeline builds, block
# fills) run on the phone; what is decided here is what they obey.
import subprocess, tempfile, unittest
from pathlib import Path
import sys
REPO = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO / 'tests'))
import host_cc  # noqa: E402

HARNESS = r'''
#include <stdio.h>
#include <string.h>
#include "dm_perf_policy.h"
static int fails;
#define CHECK(cond) do { if (!(cond)) { printf("FAIL %s:%d %s\n", __FILE__, __LINE__, #cond); fails++; } } while (0)
int main(void) {
    // Modo Turbo: default on, only an explicit 0/off turns it off
    CHECK(dm_turbo_on(NULL) == 1); CHECK(dm_turbo_on("1") == 1);
    CHECK(dm_turbo_on("0") == 0); CHECK(dm_turbo_on("off") == 0);
    CHECK(dm_turbo_on("yes") == 1);
    // GPU: OFF wins over any explicit DM_GPU_TURBO; ON fills only the unset case with need (3)
    CHECK(dm_turbo_gpu_mode(0, 1) == 0); CHECK(dm_turbo_gpu_mode(0, 2) == 0);
    CHECK(dm_turbo_gpu_mode(1, -1) == 3); CHECK(dm_turbo_gpu_mode(1, 0) == 0);
    CHECK(dm_turbo_gpu_mode(1, 1) == 1); CHECK(dm_turbo_gpu_mode(1, 2) == 2);
    // pin: OFF wins; explicit forms keep theirs (incl. explicit 0); unset under Turbo is need-big (4)
    CHECK(dm_turbo_pin_form(0, 1, 1) == 0); CHECK(dm_turbo_pin_form(0, 0, 0) == 0);
    CHECK(dm_turbo_pin_form(1, 0, 0) == 4);
    CHECK(dm_turbo_pin_form(1, 1, 0) == 0); CHECK(dm_turbo_pin_form(1, 1, 1) == 1);
    CHECK(dm_turbo_pin_form(1, 1, 3) == 3);
    // ADPF: Turbo off or DM_NO_ADPF turns it off, nothing else
    CHECK(dm_turbo_adpf(1, NULL) == 1); CHECK(dm_turbo_adpf(0, NULL) == 0);
    CHECK(dm_turbo_adpf(1, "1") == 0);
    // thermal governor: SEVERE+ stops background work; unknown (-1) allows it
    CHECK(dm_background_allowed(-1) == 1); CHECK(dm_background_allowed(0) == 1);
    CHECK(dm_background_allowed(2) == 1); CHECK(dm_background_allowed(3) == 0);
    CHECK(dm_background_allowed(6) == 0);
    // adaptive mount cache: explicit wins (clamped); unset scales with free RAM
    CHECK(dm_mount_cache_mb(32, 4096) == 32); CHECK(dm_mount_cache_mb(9999, 0) == 512);
    CHECK(dm_mount_cache_mb(0, -1) == 32); CHECK(dm_mount_cache_mb(0, 100) == 32);
    CHECK(dm_mount_cache_mb(0, 512) == 64); CHECK(dm_mount_cache_mb(0, 1535) == 64);
    CHECK(dm_mount_cache_mb(0, 1536) == 96); CHECK(dm_mount_cache_mb(-5, 4096) == 96);
    // prefetch: bounded window, only proven-sequential, never hot or switched off
    CHECK(dm_prefetch_blocks(0, 1, 1) == 0); CHECK(dm_prefetch_blocks(0, 1, 2) == DM_PREFETCH_WINDOW);
    CHECK(dm_prefetch_blocks(3, 1, 99) == 0); CHECK(dm_prefetch_blocks(0, 0, 99) == 0);
    CHECK(dm_prefetch_blocks(-1, 1, 5) == DM_PREFETCH_WINDOW);
    // fast cores: the Nova 10's 778G shape (4x A55, 3x A78, 1 prime A78, order shuffled)
    long mhz[8] = {1800, 1800, 2200, 1800, 2400, 2200, 1800, 2200};
    CHECK(dm_big_core_mask(mhz, 8) == ((1u<<2)|(1u<<4)|(1u<<5)|(1u<<7)));
    CHECK(dm_prime_core_mask(mhz, 8) == (1u<<4));
    long flat[4] = {2000, 2000, 2000, 2000};
    CHECK(dm_big_core_mask(flat, 4) == 0); CHECK(dm_prime_core_mask(flat, 4) == 0);
    long unknown[4] = {0, 0, 0, 0};
    CHECK(dm_big_core_mask(unknown, 4) == 0);
    // prewarm records: duplicates merge away, order does not matter, uniques survive
    unsigned char recs[6][8] = {{3},{1},{3},{2},{1},{3}};
    CHECK(dm_dedup_records(recs, 6, 8) == 3);
    CHECK(recs[0][0] == 1 && recs[1][0] == 2 && recs[2][0] == 3);
    CHECK(dm_dedup_records(recs, 1, 8) == 1); CHECK(dm_dedup_records(recs, 0, 8) == 0);
    printf(fails ? "%d FAILURES\n" : "ALL OK\n", fails);
    return fails != 0;
}
'''

@unittest.skipUnless(host_cc.posix(), 'needs a POSIX cc')
class PerfPolicy(unittest.TestCase):
    def test_policy(self):
        with tempfile.TemporaryDirectory() as d:
            src = Path(d) / 'harness.c'; src.write_text(HARNESS)
            exe = Path(d) / 'harness'
            r = subprocess.run(['cc', '-O2', '-std=gnu11', '-Wall', '-Wextra', '-Werror',
                                '-I', str(REPO / 'nxnative/dm/host'), str(src), '-o', str(exe)],
                               capture_output=True, text=True, timeout=120)
            self.assertEqual(r.returncode, 0, r.stderr)
            r = subprocess.run([str(exe)], capture_output=True, text=True, timeout=60)
            self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
            self.assertIn('ALL OK', r.stdout)

if __name__ == '__main__':
    unittest.main()
