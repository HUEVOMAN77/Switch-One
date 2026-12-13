# KYVREN 1.2 Fase 1: the DRS decision logic (nxnative/dm/host/dm_drs.c),
# compiled with the host C compiler under ASan/UBSan where they link.
# Synthetic measurements only: no game, no phone, no claimed fps.
import subprocess
import tempfile
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
DM = REPO / 'nxnative/dm'

HARNESS = r'''
#include "dm_drs.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>

static int near(float a, float b) { float d = a - b; return d < 0.001f && d > -0.001f; }

int main(void) {
    dm_drs_cfg cfg; dm_drs_state st;
    // Default: AUTO, not explicit, conservative floor, ceiling 1.0.
    assert(dm_drs_parse(NULL, NULL, NULL, NULL, &cfg) == 1);
    assert(cfg.mode == DM_DRS_AUTO && !cfg.explicit_mode);
    assert(near(cfg.min_scale, 0.85f) && near(cfg.max_scale, 1.0f));
    // Off / fixed spellings, clamping, unknown -> safe AUTO.
    assert(dm_drs_parse("off", NULL, NULL, NULL, &cfg) && cfg.mode == DM_DRS_OFF && cfg.explicit_mode);
    assert(dm_drs_parse("fixed:0.75", "0.5", NULL, "30", &cfg) && cfg.mode == DM_DRS_FIXED);
    assert(near(dm_drs_fixed_scale(&cfg), 0.75f) && cfg.target_fps == 30);
    assert(dm_drs_parse("fijo:0.6", NULL, NULL, NULL, &cfg) && near(dm_drs_fixed_scale(&cfg), 0.85f)); // floor clamps
    assert(dm_drs_parse("0.9", NULL, NULL, NULL, &cfg) && cfg.mode == DM_DRS_FIXED);
    assert(dm_drs_parse("turbo", NULL, NULL, NULL, &cfg) == 0 && cfg.mode == DM_DRS_AUTO && !cfg.explicit_mode);
    assert(dm_drs_parse("auto", "0.2", "2", "999", &cfg) && near(cfg.min_scale, 0.85f) && cfg.target_fps == 0);

    // AUTO governor at 30 fps (budget 33.3 ms): GPU-bound and over budget lowers by 0.05.
    dm_drs_parse("auto", "0.5", NULL, "30", &cfg); dm_drs_init(&st, &cfg);
    assert(near(st.scale, 1.0f));
    int ev = dm_drs_tick(&st, &cfg, 32.0, 40.0, 30);
    assert((ev & DM_DRS_EV_CHANGED) && near(st.scale, 0.95f));
    // CPU-bound (GPU fills little of the frame): no lowering, ever.
    dm_drs_init(&st, &cfg);
    assert(dm_drs_tick(&st, &cfg, 10.0, 40.0, 30) == 0 && near(st.scale, 1.0f));
    // Inside the budget: no move. No measurement: no move.
    assert(dm_drs_tick(&st, &cfg, 20.0, 30.0, 30) == 0);
    assert(dm_drs_tick(&st, &cfg, -1.0, 40.0, 30) == 0);
    // Floor respected.
    dm_drs_parse("auto", NULL, NULL, "30", &cfg); dm_drs_init(&st, &cfg);
    for (int i = 0; i < 20; i++) dm_drs_tick(&st, &cfg, 32.0, 40.0, 30);
    assert(near(st.scale, 0.85f));
    // Headroom raises again, after the cooldown, up to the ceiling.
    dm_drs_parse("auto", "0.5", NULL, "30", &cfg); dm_drs_init(&st, &cfg);
    dm_drs_tick(&st, &cfg, 32.0, 40.0, 30);            // 0.95, cooldown 2
    assert(dm_drs_tick(&st, &cfg, 10.0, 16.0, 30) == 0);
    assert(dm_drs_tick(&st, &cfg, 10.0, 16.0, 30) == 0);
    ev = dm_drs_tick(&st, &cfg, 10.0, 16.0, 30);
    assert((ev & DM_DRS_EV_CHANGED) && near(st.scale, 1.0f));
    // Revert: p95 more than 15% worse than before lowering, twice -> 1.0 latched.
    dm_drs_init(&st, &cfg);
    dm_drs_tick(&st, &cfg, 32.0, 40.0, 30);            // baseline 40, scale 0.95
    dm_drs_tick(&st, &cfg, 20.0, 50.0, 30);            // worse once (cooldown window)
    ev = dm_drs_tick(&st, &cfg, 20.0, 50.0, 30);      // worse twice
    assert((ev & DM_DRS_EV_REVERTED) && near(st.scale, 1.0f) && st.latched_off);
    assert(dm_drs_tick(&st, &cfg, 32.0, 40.0, 30) == 0 && near(st.scale, 1.0f));
    // Crash / player revert: 1.0, latched.
    dm_drs_init(&st, &cfg); dm_drs_tick(&st, &cfg, 32.0, 40.0, 30);
    ev = dm_drs_revert(&st);
    assert((ev & DM_DRS_EV_LATCHED_OFF) && near(st.scale, 1.0f));
    // OFF and FIXED ticks.
    dm_drs_parse("off", NULL, NULL, NULL, &cfg); dm_drs_init(&st, &cfg); st.scale = 0.7f;
    assert(dm_drs_tick(&st, &cfg, 32.0, 40.0, 30) & DM_DRS_EV_CHANGED);
    assert(near(st.scale, 1.0f));
    dm_drs_parse("fixed:0.75", "0.5", NULL, NULL, &cfg); dm_drs_init(&st, &cfg);
    assert(near(st.scale, 0.75f) && dm_drs_tick(&st, &cfg, 1.0, 1.0, 60) == 0);
    // Eligibility gate and scaled geometry.
    assert(dm_drs_rt_eligible(1920, 1080, 1, 1, 1, 0, 0, 0, 0) == 1);
    assert(dm_drs_rt_eligible(1920, 1080, 1, 1, 1, 1, 0, 0, 0) == 0);   // linear: CPU may read it
    assert(dm_drs_rt_eligible(1920, 1080, 1, 1, 1, 0, 1, 0, 0) == 0);   // packaged
    assert(dm_drs_rt_eligible(1920, 1080, 1, 1, 1, 0, 0, 1, 0) == 0);   // CPU readback
    assert(dm_drs_rt_eligible(1920, 1080, 1, 1, 1, 0, 0, 0, 1) == 0);   // window texture
    assert(dm_drs_rt_eligible(128, 128, 1, 1, 1, 0, 0, 0, 0) == 0);     // too small to matter
    uint32_t ow, oh; dm_drs_scaled_extent(1920, 1080, 0.75f, &ow, &oh);
    assert(ow == 1440 && oh == 810);
    dm_drs_scaled_extent(3, 3, 0.5f, &ow, &oh); assert(ow >= 1 && oh >= 1 && ow <= 3);
    int32_t ox, oy; dm_drs_scaled_rect(100, 50, 1920, 1080, 0.5f, &ox, &oy, &ow, &oh);
    assert(ox == 50 && oy == 25 && ow == 960 && oh == 540);
    // Published live scale for the present pass.
    dm_drs_publish(0.8f, 1);
    assert(dm_drs_is_active() && near(dm_drs_current_scale(), 0.8f));
    dm_drs_publish(1.0f, 0);
    assert(!dm_drs_is_active() && near(dm_drs_current_scale(), 1.0f));
    puts("dm_drs ok");
    return 0;
}
'''


class DmDrs(unittest.TestCase):
    def test_governor_revert_and_geometry(self):
        with tempfile.TemporaryDirectory() as d:
            src = Path(d) / 'harness.c'
            src.write_text(HARNESS, encoding='utf-8')
            exe = Path(d) / 'harness'
            base = ['cc', '-std=c11', '-Wall', '-Wextra', '-Werror',
                    '-I', str(DM / 'host'), str(src), str(DM / 'host/dm_drs.c'),
                    '-o', str(exe)]
            built = subprocess.run(   # sanitizers where they link, plain where they do not
                base[:5] + ['-fsanitize=address,undefined', '-fno-sanitize-recover=all'] + base[5:],
                capture_output=True, text=True, timeout=120)
            if built.returncode != 0:
                built = subprocess.run(base, capture_output=True, text=True, timeout=120)
            self.assertEqual(built.returncode, 0, built.stderr)
            run = subprocess.run([str(exe)], capture_output=True, text=True, timeout=60)
            self.assertEqual(run.returncode, 0, run.stderr)
            self.assertIn('dm_drs ok', run.stdout)

    def test_switches_registered_with_auto_default(self):
        rows = {}
        for line in (DM / 'settings.tsv').read_text(encoding='utf-8').splitlines():
            if line.startswith('DM_DRS'):
                f = line.split('\t')
                rows[f[0]] = f
        self.assertEqual(sorted(rows), ['DM_DRS', 'DM_DRS_MAX', 'DM_DRS_MIN', 'DM_DRS_TARGET_FPS'])
        self.assertEqual(rows['DM_DRS'][2], 'auto')       # the default, documented
        self.assertEqual(rows['DM_DRS'][3], 'profile')    # per game, reversible
        for f in rows.values():
            self.assertTrue(f[6], f'{f[0]} has a doc')


if __name__ == '__main__':
    unittest.main()
