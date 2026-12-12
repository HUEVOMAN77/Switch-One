# Per-run telemetry (KYVREN Sistema Dual, Fase 0): dm_run_summary.c compiled on its own with a
# harness that stands in for the weak providers (stubs, GPU/driver, temperatures, build), fed
# frames at a known cadence, and the run-summary.json it leaves parsed back. The schema asserted
# here is the one domain/RunSummary.kt parses (schema 1): if one side changes, this fails.
import json, os, subprocess, tempfile, textwrap, unittest
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
SRC = REPO / 'nxnative/dm/host/dm_run_summary.c'
HDR = REPO / 'nxnative/dm/host/dm_run_summary.h'

HARNESS = r'''
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include "dm_run_summary.h"
// Weak-provider stand-ins: three stubs (one called, one called a lot, one never), a GPU/driver,
// temperatures, and the game's identity -- the shapes hle.c / gfx_vk_core.c / front_android.c /
// loader.c provide in the real host.
static const char *names[] = {"_ZN2nn2fs8MountRomEPKc", "nnProfilerRecordHeartbeat", "neverCalled"};
static unsigned calls[] = {2, 5000, 0};
unsigned dm_stub_count(void) { return 3; }
const char *dm_stub_name(unsigned i) { return names[i]; }
unsigned dm_stub_calls(unsigned i) { return calls[i]; }
const char *dm_run_gpu_name(void) { return "Adreno (TM) 642L"; }
const char *dm_run_driver_name(void) { return "QCOM 512.530.0"; }
void dm_counter_temps(int *soc, int *bat) { *soc = 71; *bat = 39; }
const char *dm_run_main_build(void) { return "0123456789abcdef0123456789abcdef"; }
const char *dm_run_game_version(void) { return "1.2.1"; }
const char *dm_run_title_id(void) { return "0100000000000000"; }
int main(int argc, char **argv) { (void)argc;
    // argv[1]: frames to present, paced by argv[2] microseconds of sleep between them.
    // A real cadence, because the writer measures real intervals (that is the point).
    int frames = atoi(argv[1]); useconds_t pace = (useconds_t)atoi(argv[2]);
    dm_run_summary_write("running");
    for (int i = 0; i < frames; i++) { dm_run_frame(); if (pace) usleep(pace); }
    dm_run_summary_write("exited");
    return 0;
}
'''


class RunSummary(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        root = Path(cls.tmp.name)
        (root / 'harness.c').write_text(HARNESS)
        cls.exe = root / 'harness'
        cc = os.environ.get('CC', 'cc')
        r = subprocess.run([cc, '-O1', '-Wall', '-Wextra', '-Werror', f'-I{HDR.parent}',
                            str(root / 'harness.c'), str(SRC), '-o', str(cls.exe)],
                           capture_output=True, text=True)
        if r.returncode:
            raise AssertionError(f'dm_run_summary.c does not compile clean: {r.stderr.strip()[-2000:]}')

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def run_harness(self, frames, pace_us, extra_env=None):
        pack = Path(tempfile.mkdtemp(dir=self.tmp.name))
        env = dict(os.environ, DM_ROOT=str(pack), DM_GAME_ID='0100000000000000')
        env.pop('DM_ROMFS_MOUNT', None)
        env.pop('DM_VK_DRIVER', None)
        env.update(extra_env or {})
        subprocess.run([str(self.exe), str(frames), str(pace_us)], env=env, check=True)
        return pack

    def test_summary_schema_and_measured_fields(self):
        pack = self.run_harness(650, 1000)   # >600: the periodic refresh also fired
        s = json.loads((pack / 'run-summary.json').read_text())
        self.assertEqual(s['schema'], 1)
        self.assertEqual(s['outcome'], 'exited')
        self.assertEqual(s['title_id'], '0100000000000000')
        self.assertEqual(s['mode'], 'package')
        self.assertEqual(s['main_build_id'], '0123456789abcdef0123456789abcdef')
        self.assertEqual(s['game_version'], '1.2.1')
        self.assertEqual(s['device']['gpu'], 'Adreno (TM) 642L')
        self.assertEqual(s['driver'], {'library': 'system', 'name': 'QCOM 512.530.0'})
        self.assertEqual(s['frames'], 650)
        self.assertGreater(s['fps_mean'], 0)
        self.assertGreater(s['fps_min'], 0)
        self.assertIsNotNone(s['frametime_p95_ms'])
        self.assertGreater(s['ram_peak_mb'], 0)
        self.assertEqual(s['thermal_peak_c'], {'soc': 71, 'battery': 39})
        self.assertEqual(s['captured_shaders_pending'], 0)
        self.assertEqual([x['name'] for x in s['stubs_called']],
                         ['_ZN2nn2fs8MountRomEPKc', 'nnProfilerRecordHeartbeat'])
        self.assertEqual(s['stubs_called_total'], 2)
        self.assertEqual(s['imports_missing_total'], 3)
        self.assertIn('neverCalled', s['imports_missing'])
        # No path of the player's ever lands in the summary.
        self.assertNotIn(str(pack), (pack / 'run-summary.json').read_text())

    def test_mount_mode_and_driver_basename_only(self):
        pack = self.run_harness(5, 0, {'DM_ROMFS_MOUNT': '/player/games/base.nsp',
                                       'DM_VK_DRIVER': '/player/drivers/libturnip.so'})
        s = json.loads((pack / 'run-summary.json').read_text())
        self.assertEqual(s['mode'], 'mount')
        self.assertEqual(s['driver']['library'], 'libturnip.so')
        self.assertNotIn('/player/', (pack / 'run-summary.json').read_text())

    def test_no_frames_means_null_fps_not_invented(self):
        pack = self.run_harness(0, 0)
        s = json.loads((pack / 'run-summary.json').read_text())
        self.assertEqual(s['frames'], 0)
        self.assertIsNone(s['fps_mean'])
        self.assertIsNone(s['fps_min'])
        self.assertIsNone(s['frametime_p95_ms'])

    def test_switch_off_writes_nothing(self):
        pack = self.run_harness(5, 0, {'DM_RUN_SUMMARY': '0'})
        self.assertFalse((pack / 'run-summary.json').exists())

    def test_previous_run_rotates(self):
        pack = self.run_harness(5, 0)
        first = (pack / 'run-summary.json').read_text()
        env = dict(os.environ, DM_ROOT=str(pack))
        subprocess.run([str(self.exe), '5', '0'], env=env, check=True)
        self.assertEqual((pack / 'run-summary.prev.json').read_text(), first)


if __name__ == '__main__':
    unittest.main()
