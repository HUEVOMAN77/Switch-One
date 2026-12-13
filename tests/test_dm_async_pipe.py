# KYVREN 1.2 Fase 2: the async-pipeline decision logic and counters
# (nxnative/dm/host/dm_async_pipe.c), compiled with the host C compiler
# under ASan/UBSan where they link, plus the run-summary JSON shape and
# the DM_ASYNC_PIPELINES registry row. Synthetic inputs only: no game, no
# phone, no claimed fps or pop-in duration.
import json
import os
import subprocess
import tempfile
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
DM = REPO / 'nxnative/dm'

HARNESS = r'''
#include "dm_async_pipe.h"
#include <assert.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>

static dm_ap_input base(void) {
    dm_ap_input in; memset(&in, 0, sizeof in);
    in.layer_on = 1; in.legacy_on = 1; in.has_attachment = 1; in.queue_room = 1;
    return in;
}

static void *note_many(void *arg) {
    (void)arg;
    for (int i = 0; i < 10000; i++) {
        dm_ap_note(DM_AP_EV_QUEUED, (uint64_t)(i % 300));
        dm_ap_note(DM_AP_EV_STARTED, 0);
        dm_ap_note(DM_AP_EV_COMPLETED, i % 10 != 0);
        dm_ap_note(DM_AP_EV_DRAW_LEFT_OUT, 0);
    }
    return NULL;
}

int main(void) {
    dm_ap_input in; int why = -1;
    // The happy path: aged target, room in the queue -> background build.
    in = base(); assert(dm_ap_decide(&in, &why) == DM_AP_ASYNC && why == DM_AP_WHY_NONE);
    // Layer off changes nothing in the decision (the pre-Fase-2 path): the
    // same inputs decide the same; only queue growth/workers/counters differ.
    in = base(); in.layer_on = 0; assert(dm_ap_decide(&in, &why) == DM_AP_ASYNC);
    // Every safety exclusion stays synchronous, with its reason, layer on or off.
    in = base(); in.legacy_on = 0;
    assert(dm_ap_decide(&in, &why) == DM_AP_SYNC && why == DM_AP_WHY_OFF);
    in = base(); in.raster_discard = 1;
    assert(dm_ap_decide(&in, &why) == DM_AP_SYNC && why == DM_AP_WHY_DISCARD);
    in = base(); in.xfb = 1;
    assert(dm_ap_decide(&in, &why) == DM_AP_SYNC && why == DM_AP_WHY_XFB);
    in = base(); in.linear_rt = 1;
    assert(dm_ap_decide(&in, &why) == DM_AP_SYNC && why == DM_AP_WHY_LINEAR);
    in = base(); in.has_attachment = 0;
    assert(dm_ap_decide(&in, &why) == DM_AP_SYNC && why == DM_AP_WHY_NO_ATTACH);
    // Young target: synchronous (it may be drawn once); with the profile's
    // sync budget spent it goes async and still reports YOUNG, so the caller
    // marks the target left-out exactly as before Fase 2.
    in = base(); in.young = 1;
    assert(dm_ap_decide(&in, &why) == DM_AP_SYNC && why == DM_AP_WHY_YOUNG);
    in.budget_spent = 1;
    assert(dm_ap_decide(&in, &why) == DM_AP_ASYNC && why == DM_AP_WHY_YOUNG);
    // Queue full: synchronous, the burst case Fase 2 growth exists to avoid.
    in = base(); in.queue_room = 0;
    assert(dm_ap_decide(&in, &why) == DM_AP_SYNC && why == DM_AP_WHY_QUEUE_FULL);
    // Exclusions win over a spent budget and over queue room, in legacy order.
    in = base(); in.young = 1; in.budget_spent = 1; in.linear_rt = 1;
    assert(dm_ap_decide(&in, &why) == DM_AP_SYNC && why == DM_AP_WHY_LINEAR);
    in = base(); in.legacy_on = 0; in.raster_discard = 1;
    assert(dm_ap_decide(&in, &why) == DM_AP_SYNC && why == DM_AP_WHY_OFF);
    assert(dm_ap_decide(&in, NULL) == DM_AP_SYNC);   // why may be NULL

    // Queue growth: fixed 256 with the layer off; doubling to the cap with it on.
    assert(dm_ap_queue_next_cap(256, 0) == 0);
    assert(dm_ap_queue_next_cap(256, 1) == 512);
    assert(dm_ap_queue_next_cap(4096, 1) == DM_AP_QUEUE_MAX);
    assert(dm_ap_queue_next_cap(DM_AP_QUEUE_MAX, 1) == 0);
    assert(dm_ap_queue_next_cap(0, 1) == DM_AP_QUEUE_BASE);
    // Workers: two as before; three only on 8+ cores with the layer on.
    assert(dm_ap_workers(8, 0) == 2 && dm_ap_workers(4, 1) == 2);
    assert(dm_ap_workers(8, 1) == 3 && dm_ap_workers(16, 1) == 3);
    assert(dm_ap_workers(0, 1) == 2 && dm_ap_workers(-1, 1) == 2);

    // Counters under concurrency: 4 threads x 10000 queued/started/completed.
    pthread_t th[4];
    for (int i = 0; i < 4; i++) assert(!pthread_create(&th[i], NULL, note_many, NULL));
    for (int i = 0; i < 4; i++) assert(!pthread_join(th[i], NULL));
    dm_ap_note(DM_AP_EV_SYNC_BUILT, DM_AP_WHY_YOUNG);
    dm_ap_note(DM_AP_EV_SYNC_BUILT, DM_AP_WHY_DISCARD);
    dm_ap_note(DM_AP_EV_SYNC_BUILT, DM_AP_WHY_QUEUE_FULL);
    dm_ap_note(DM_AP_EV_SYNC_BUILT, DM_AP_WHY_OFF);
    dm_ap_note(DM_AP_EV_COMPUTE_SYNC, 0);
    dm_ap_note(DM_AP_EV_COMPUTE_WARM, 0);
    dm_ap_note(DM_AP_EV_COMPLETED, 1);   // unmatched completion (live toggle): no wrap
    dm_ap_stats st; dm_ap_snapshot(&st);
    assert(st.queued == 40000 && st.completed == 36001 && st.failed == 4000);
    assert(st.pending == 0 && st.in_flight == 0);   // pending clamps, never wraps
    assert(st.draws_left_out == 40000 && st.queue_peak == 299);
    assert(st.sync_built == 4 && st.sync_young == 1 && st.sync_unsafe == 1);
    assert(st.sync_queue_full == 1 && st.sync_off == 1);
    assert(st.compute_sync_built == 1 && st.compute_warm_built == 1);
    assert(st.prewarm_done == 0 && st.prewarm_total == 0);   // caller's to fill
    dm_ap_snapshot(NULL);   // tolerated
    printf("dm_async_pipe harness ok\n");
    return 0;
}
'''

SUMMARY_HARNESS = r'''
#include "dm_async_pipe.h"
#include <stdio.h>
#include <stdlib.h>
// The provider the Vulkan backend defines, with synthetic counters.
int dm_async_pipe_stats(dm_ap_stats *out) {
    dm_ap_snapshot(out);
    out->prewarm_done = 7; out->prewarm_total = 9;
    return 1;
}
void dm_run_summary_write(const char *outcome);
int main(void) {
    dm_ap_note(DM_AP_EV_QUEUED, 3);
    dm_ap_note(DM_AP_EV_STARTED, 0);
    dm_ap_note(DM_AP_EV_DRAW_LEFT_OUT, 2 - 2);
    dm_ap_note(DM_AP_EV_SYNC_BUILT, DM_AP_WHY_YOUNG);
    dm_run_summary_write("running");
    return 0;
}
'''


def compile_and_run(sources, harness, tmp, extra_env=None):
    src = Path(tmp) / 'harness.c'
    src.write_text(harness)
    exe = Path(tmp) / 'harness'
    cmd = ['cc', '-O1', '-g', '-Wall', '-Wextra', '-Werror',
           '-fsanitize=address,undefined', f'-I{DM / "host"}',
           str(src)] + [str(s) for s in sources] + ['-o', str(exe), '-pthread']
    r = subprocess.run(cmd, capture_output=True, text=True)
    if r.returncode and 'sanitize' in (r.stderr or ''):
        cmd = [c for c in cmd if not c.startswith('-fsanitize')]
        r = subprocess.run(cmd, capture_output=True, text=True)
    assert r.returncode == 0, r.stderr
    env = dict(os.environ, **(extra_env or {}))
    r = subprocess.run([str(exe)], capture_output=True, text=True, env=env)
    assert r.returncode == 0, r.stderr + r.stdout
    return r.stdout


class AsyncPipeLogic(unittest.TestCase):
    def test_decision_queue_workers_counters(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = compile_and_run([DM / 'host/dm_async_pipe.c'], HARNESS, tmp)
        self.assertIn('ok', out)

    def test_run_summary_json_is_additive(self):
        with tempfile.TemporaryDirectory() as tmp:
            compile_and_run(
                [DM / 'host/dm_async_pipe.c', DM / 'host/dm_run_summary.c'],
                SUMMARY_HARNESS, tmp, extra_env={'DM_ROOT': tmp})
            data = json.loads((Path(tmp) / 'run-summary.json').read_text())
        ap = data['async_pipelines']
        self.assertEqual(ap['queued'], 1)
        self.assertEqual(ap['pending'], 1)        # queued, not yet completed
        self.assertEqual(ap['in_flight'], 1)
        self.assertEqual(ap['draws_left_out'], 1)
        self.assertEqual(ap['sync_young'], 1)
        self.assertEqual(ap['prewarm_done'], 7)
        self.assertEqual(ap['prewarm_total'], 9)
        # The pre-existing fields are untouched.
        self.assertIn('captured_shaders_pending', data)
        self.assertEqual(data['schema'], 1)

    def test_switch_registered_default_on(self):
        rows = {}
        names = []
        for line in (DM / 'settings.tsv').read_text().splitlines():
            if line.startswith('DM_'):
                f = line.split('\t')
                rows[f[0]] = f
                names.append(f[0])
        self.assertEqual(names, sorted(names))
        row = rows['DM_ASYNC_PIPELINES']
        self.assertEqual(row[1:5], ['bool', '1', 'profile', 'live'])
        self.assertIn('DM_VK_ASYNC_PIPE', row[6])
        # The legacy switch keeps its default: background builds stay on.
        self.assertEqual(rows['DM_VK_ASYNC_PIPE'][2], '1')
        # And the code reads the new switch by its literal name.
        state = (DM / 'android/gfx_vk_exec_state.inc').read_text()
        self.assertIn('getenv("DM_ASYNC_PIPELINES")', state)


if __name__ == '__main__':
    unittest.main()
