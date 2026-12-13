# KYVREN 1.2 Fase 4: the native-Vulkan passthrough probe's pure table
# (nxnative/dm/host/dm_vk_passthrough.c), compiled with the host C compiler
# under ASan/UBSan where they link, plus the DM_VK_PASSTHROUGH registry row
# (default off) and the porter's per-game switch reader. Synthetic inputs
# only: no game, no phone, no claimed support or fps.
import importlib.util
import os
import subprocess
import tempfile
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
DM = REPO / 'nxnative/dm'

HARNESS = r'''
#include "dm_vk_passthrough.h"
#include <assert.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>

static dm_vkpt_facts facts_of(const char *const *names, int n) {
    dm_vkpt_facts f; memset(&f, 0, sizeof f);
    for (int i = 0; i < n; i++) dm_vkpt_note_import(&f, names[i]);
    return f;
}

static void *note_many(void *arg) {
    (void)arg;
    for (int i = 0; i < 10000; i++) dm_vkpt_note(DM_VKPT_EV_PRESENT);
    return NULL;
}

int main(void) {
    // Classification mirrors the survey (profile_guess.shader_sources).
    const char *vk_game[] = {"vkCreateInstance", "vkCreateDevice",
                             "vkQueuePresentKHR", "vkGetInstanceProcAddr"};
    dm_vkpt_facts f = facts_of(vk_game, 4);
    assert(f.vk_imports == 3);  // GIPA is not counted as proof
    assert(dm_vkpt_classify(&f) == DM_VKPT_GFX_VULKAN);

    const char *gipa_only[] = {"vkGetInstanceProcAddr"};  // Balatro's shape
    f = facts_of(gipa_only, 1);
    assert(dm_vkpt_classify(&f) == DM_VKPT_GFX_UNKNOWN);

    const char *nvn_game[] = {"nvnBootstrapLoader", "vkCreateInstance"};
    f = facts_of(nvn_game, 2);  // NVN wins over stray vk names, as surveyed
    assert(dm_vkpt_classify(&f) == DM_VKPT_GFX_NVN);

    const char *gl_game[] = {"eglCreateWindowSurface", "glShaderSource"};
    f = facts_of(gl_game, 2);
    assert(dm_vkpt_classify(&f) == DM_VKPT_GFX_GLES);

    const char *egl_only[] = {"eglCreateWindowSurface"};  // Absolum's shape
    f = facts_of(egl_only, 1);
    assert(dm_vkpt_classify(&f) == DM_VKPT_GFX_UNKNOWN);

    assert(dm_vkpt_classify(NULL) == DM_VKPT_GFX_UNKNOWN);
    assert(dm_vkpt_is_vk_name("vkCreateInstance"));
    assert(!dm_vkpt_is_vk_name("vk"));
    assert(!dm_vkpt_is_vk_name("vulkan"));
    assert(!dm_vkpt_is_vk_name(NULL));
    dm_vkpt_note_import(NULL, "vkCreateInstance");  // no crash

    // The decision table: off is today's refusal, on is the probe, and
    // NVN/GLES are never diverted whatever the switch says.
    assert(dm_vkpt_decide(0, DM_VKPT_GFX_VULKAN) == DM_VKPT_REJECT);
    assert(dm_vkpt_decide(1, DM_VKPT_GFX_VULKAN) == DM_VKPT_TRY);
    assert(dm_vkpt_decide(1, DM_VKPT_GFX_NVN) == DM_VKPT_NORMAL);
    assert(dm_vkpt_decide(1, DM_VKPT_GFX_GLES) == DM_VKPT_NORMAL);
    assert(dm_vkpt_decide(0, DM_VKPT_GFX_NVN) == DM_VKPT_NORMAL);
    assert(dm_vkpt_decide(1, DM_VKPT_GFX_UNKNOWN) == DM_VKPT_PROBE_ONLY);
    assert(dm_vkpt_decide(0, DM_VKPT_GFX_UNKNOWN) == DM_VKPT_NORMAL);
    for (int d = 0; d < 4; d++) assert(dm_vkpt_reason_es(d)[0]);
    assert(strstr(dm_vkpt_reason_es(DM_VKPT_REJECT), "DM_VK_PASSTHROUGH=0"));

    // Instance extensions: vi surface becomes the Android one, surface is
    // ensured, duplicates collapse, anything else passes through as asked.
    const char *in1[] = {"VK_KHR_surface", "VK_NN_vi_surface"};
    const char *out[8]; int flags = -1;
    int n = dm_vkpt_translate_instance_exts(in1, 2, out, 8, &flags);
    assert(n == 2 && !strcmp(out[0], "VK_KHR_surface"));
    assert(!strcmp(out[1], "VK_KHR_android_surface"));
    assert(flags == DM_VKPT_EXT_REPLACED_VI);

    const char *in2[] = {"VK_NN_vi_surface", "VK_NN_vi_surface",
                         "VK_EXT_debug_utils"};
    n = dm_vkpt_translate_instance_exts(in2, 3, out, 8, &flags);
    assert(n == 3 && !strcmp(out[0], "VK_KHR_android_surface"));
    assert(!strcmp(out[2], "VK_KHR_surface"));
    assert(flags == (DM_VKPT_EXT_REPLACED_VI | DM_VKPT_EXT_ADDED_SURFACE));

    const char *in3[] = {"VK_KHR_get_physical_device_properties2"};
    n = dm_vkpt_translate_instance_exts(in3, 1, out, 8, &flags);
    assert(n == 1 && flags == 0);
    assert(dm_vkpt_translate_instance_exts(in1, 2, out, 1, NULL) == -1);
    assert(dm_vkpt_translate_instance_exts(NULL, 0, out, 8, NULL) == 0);
    assert(dm_vkpt_translate_instance_exts(NULL, 1, out, 8, NULL) == -1);

    // Swapchain adaptation against a synthetic Android surface.
    uint32_t fmts[] = {44, 50};       // B8G8R8A8_UNORM, R8G8B8A8_UNORM
    uint32_t modes[] = {2, 1};        // FIFO, MAILBOX
    dm_vkpt_surface_caps caps; memset(&caps, 0, sizeof caps);
    caps.has_window = 1;
    caps.cur_width = caps.cur_height = 0xFFFFFFFFu;  // app chooses
    caps.min_width = caps.min_height = 1;
    caps.max_width = 2400; caps.max_height = 1080;
    caps.min_images = 2; caps.max_images = 4;
    caps.supported_transforms = DM_VKPT_TRANSFORM_IDENTITY;
    caps.current_transform = DM_VKPT_TRANSFORM_IDENTITY;
    caps.supported_alpha = 1;         // opaque only
    caps.formats = fmts; caps.n_formats = 2;
    caps.present_modes = modes; caps.n_present_modes = 2;

    dm_vkpt_swap_req req = {1920, 1080, 44, 3, DM_VKPT_PRESENT_FIFO,
                            DM_VKPT_TRANSFORM_INHERIT, 2};
    assert(dm_vkpt_adapt_swapchain(&req, &caps) == DM_VKPT_SWAP_OK);
    assert(req.width == 1920 && req.height == 1080 && req.image_count == 3);
    assert(req.pre_transform == DM_VKPT_TRANSFORM_IDENTITY);  // INHERIT fixed
    assert(req.composite_alpha == 1);

    req = (dm_vkpt_swap_req){4000, 2000, 50, 9, DM_VKPT_PRESENT_IMMEDIATE,
                             DM_VKPT_TRANSFORM_ROTATE_90, 1};
    assert(dm_vkpt_adapt_swapchain(&req, &caps) == DM_VKPT_SWAP_OK);
    assert(req.width == 2400 && req.height == 1080);   // clamped to caps
    assert(req.image_count == 4);                       // clamped to max
    assert(req.present_mode == DM_VKPT_PRESENT_FIFO);   // unlisted -> FIFO
    assert(req.pre_transform == DM_VKPT_TRANSFORM_IDENTITY);

    // A fixed currentExtent wins over the request (window-sized swapchain).
    caps.cur_width = 2340; caps.cur_height = 1080;
    req = (dm_vkpt_swap_req){1280, 720, 44, 2, 2, 1, 1};
    assert(dm_vkpt_adapt_swapchain(&req, &caps) == DM_VKPT_SWAP_OK);
    assert(req.width == 2340 && req.height == 1080);
    caps.cur_width = caps.cur_height = 0xFFFFFFFFu;

    // Refusals leave the request as asked, with a Spanish reason.
    req = (dm_vkpt_swap_req){1920, 1080, 999, 2, 2, 1, 1};
    assert(dm_vkpt_adapt_swapchain(&req, &caps) == DM_VKPT_SWAP_BAD_FORMAT);
    assert(req.format == 999 && req.width == 1920);
    caps.has_window = 0;
    req = (dm_vkpt_swap_req){1920, 1080, 44, 2, 2, 1, 1};
    assert(dm_vkpt_adapt_swapchain(&req, &caps) == DM_VKPT_SWAP_NO_WINDOW);
    caps.has_window = 1; caps.min_width = caps.min_height = 0;
    req = (dm_vkpt_swap_req){0, 0, 44, 2, 2, 1, 1};
    assert(dm_vkpt_adapt_swapchain(&req, &caps) == DM_VKPT_SWAP_BAD_EXTENT);
    for (int o = 0; o < 4; o++) assert(dm_vkpt_swap_reason_es(o)[0]);

    // Counters: exact under contention, zero for a bogus event.
    pthread_t th[4];
    for (int i = 0; i < 4; i++) pthread_create(&th[i], NULL, note_many, NULL);
    for (int i = 0; i < 4; i++) pthread_join(th[i], NULL);
    assert(dm_vkpt_count(DM_VKPT_EV_PRESENT) == 40000);
    assert(dm_vkpt_count(-1) == 0 && dm_vkpt_count(999) == 0);
    dm_vkpt_note(-1); dm_vkpt_note(999);

    puts("ok");
    return 0;
}
'''


class VkPassthrough(unittest.TestCase):
    def test_pure_table(self):
        cc = os.environ.get('CC', 'cc')
        with tempfile.TemporaryDirectory() as td:
            src = Path(td) / 'harness.c'
            src.write_text(HARNESS)
            exe = Path(td) / 'harness'
            base = [cc, '-std=c11', '-Wall', '-Wextra', '-Werror',
                    '-I', str(DM / 'host'), str(src),
                    str(DM / 'host/dm_vk_passthrough.c'), '-pthread', '-o', str(exe)]
            for extra in (['-fsanitize=address,undefined'], []):
                r = subprocess.run(base[:1] + extra + base[1:],
                                   capture_output=True, text=True)
                if r.returncode == 0:
                    break
            self.assertEqual(r.returncode, 0, r.stderr)
            env = dict(os.environ, DM_VK_PASSTHROUGH='0')
            r = subprocess.run([str(exe)], capture_output=True, text=True, env=env)
            self.assertEqual(r.returncode, 0, r.stderr)
            self.assertIn('ok', r.stdout)

    def test_registry_row_default_off(self):
        rows = [l.split('\t') for l in
                (DM / 'settings.tsv').read_text(encoding='utf-8').splitlines()
                if l.startswith('DM_')]
        names = [r[0] for r in rows]
        self.assertEqual(names, sorted(names))
        row = next(r for r in rows if r[0] == 'DM_VK_PASSTHROUGH')
        # name, type, default, scope, when, where, doc
        self.assertEqual(row[1:5], ['bool', '0', 'profile', 'start'])
        self.assertIn('default off', row[6])

    def test_porter_switch_reader(self):
        spec = importlib.util.spec_from_file_location(
            'universal', REPO / 'porter/universal.py')
        universal = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(universal)

        class Adj:
            def __init__(self, kind, value):
                self.kind, self.value = kind, value

        self.assertFalse(universal.vk_passthrough_wanted([]))
        self.assertFalse(universal.vk_passthrough_wanted(None))
        self.assertTrue(universal.vk_passthrough_wanted(
            [Adj('env', 'DM_VK_PASSTHROUGH=1')]))
        self.assertFalse(universal.vk_passthrough_wanted(
            [Adj('env', 'DM_VK_PASSTHROUGH=1'),
             Adj('env', 'DM_VK_PASSTHROUGH=0')]))  # a later line wins
        self.assertFalse(universal.vk_passthrough_wanted(
            [Adj('cfg', 'DM_VK_PASSTHROUGH=1')]))
        self.assertFalse(universal.vk_passthrough_wanted(
            [Adj('env', 'DM_MOVIE_FAST=1')]))


if __name__ == '__main__':
    unittest.main()
