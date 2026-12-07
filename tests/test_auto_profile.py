# Jugar sin portear, Fase 3: the automatic profile's visible parts (porter/auto_profile.py) — the survey summary, the first-boot report in
# attempts/, the failure-signature table and the profile export — plus the wiring that calls them (porter/phone_port.py, porter/phone_cli.py).
# Everything runs on synthetic data (a fake survey, a fake provisional profile, fake run logs); no game files, no keys, no phone.
import json, re, shutil, tempfile, unittest, zipfile
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
PHONE_PORT = REPO / 'porter/phone_port.py'
PHONE_CLI = REPO / 'porter/phone_cli.py'
AUTO_PROFILE = REPO / 'porter/auto_profile.py'
PIPELINE = REPO / 'porter/pipeline.py'
GAME_PY = REPO / 'nxnative/dm/games/game.py'
SETTINGS_TSV = REPO / 'nxnative/dm/settings.tsv'
HLE_RO = REPO / 'nxnative/dm/host/hle_ro.c'
SURVEY_PY = REPO / 'nxnative/scripts/build_ipa_from_nsp.py'
SHADER_C = REPO / 'nxnative/dm/android/gfx_vk_shader.c'
TRIAGE = REPO / 'android/app/src/main/assets/nx2a/agent/dot-agents/skills/port-failures/references/runtime-symptoms.md'

from porter import auto_profile as ap

HEAP_LOG = '[RED] [mem] AllocateAddressRegion ... refused (0x1803)\nCRASH sig=11 addr=0x38\n'
SHADER_LOG = '[RED] shader 0123456789abcdef is not in the bundle: saved to /x, the next port translates it\n'
OTHER_CRASH = 'CRASH sig=11 addr=0x38 x1=0x25a1\n'
ONLINE_SDK_LOG = ('ro::LoadModule: refused EOSSDK-Switch-Shipping.nro (aabbccdd): an online SDK (Epic Online Services), not loaded; '
                  'the game plays offline\nCRASH sig=11 addr=0x10\n')


def _facts(name='Smoke Game'):
    F = {'mods': {'main': {'kind': 'the game', 'bid': 'aabbccddeeff0011', 'sizes': (1024, 2048, 512), 'bss': 0,
                           'imports': {'nvnBootstrapLoader'}, 'exports': set()},
                  'sdk': {'kind': 'nnSdk', 'bid': '0011223344556677', 'sizes': (512, 512, 128), 'bss': 0,
                          'imports': set(), 'exports': set()}},
         'sdkver': {'18_3_2'}, 'sdk': 18, 'markers': {'Unreal': {'Unreal 4'}}, 'unity': set(), 'sysres': 5 * 2**30,
         'romfs': {'root': [], 'dirs': {}, 'mags': {}, 'exts': {}}}
    return {'F': F, 'name': name, 'display': '1.0.0', 'version': 'v0'}


def _guessed():
    return {'modules': ('main sdk', 'load order'), 'mem_reserve': ('0x100000000', 'guessed'),
            'mem_alias': ('0x140000000', 'guessed'), 'mem_stack': ('0x1000000', 'guessed'),
            'app_pool': ('0x80000000', 'guessed'), 'sys_resource': ('0x140000000', 'guessed')}


class SurveySummary(unittest.TestCase):
    def setUp(self):
        self.t = Path(tempfile.mkdtemp(prefix='fase3-auto-'))
        self.work = self.t / 'work'; self.work.mkdir()
        self.tid = '0100FFFFFFFF0000'
        self.sdir = self.work / f'{self.tid}_survey'; self.sdir.mkdir()
        (self.sdir / 'survey.md').write_text('# Survey: Smoke Game\n', encoding='utf-8')
        self.facts = _facts(); self.facts['survey'] = str(self.sdir / 'survey.md')

    def tearDown(self):
        shutil.rmtree(self.t, ignore_errors=True)

    def test_summary_shape(self):
        s = ap.survey_summary(self.tid, self.facts, 'nvn', _guessed())
        self.assertEqual(s['title_id'], self.tid)
        self.assertEqual(s['name'], 'Smoke Game')
        self.assertEqual(s['graphics'], 'nvn')
        self.assertIsNone(s['graphics_reason'])
        self.assertEqual(s['sdk_versions'], ['18_3_2'])
        self.assertEqual(s['sys_resource_mb'], 5 * 1024)
        self.assertEqual([m['name'] for m in s['modules']], ['main', 'sdk'])
        self.assertEqual([m['name'] for m in s['modules'] if m['loaded']], ['main', 'sdk'])
        self.assertEqual(s['guessed_memory']['mem_alias'], '0x140000000')
        json.dumps(s)   # the app reads it as JSON: it must serialize

    def test_summary_no_graphics(self):
        s = ap.survey_summary(self.tid, self.facts, None, _guessed())
        self.assertIsNone(s['graphics'])
        self.assertEqual(s['graphics_reason'], ap.NO_GRAPHICS_REASON)

    def test_write_and_read_round_trip(self):
        s = ap.survey_summary(self.tid, self.facts, 'vulkan', _guessed())
        p = ap.write_survey_summary(self.tid, self.facts, s)
        self.assertEqual(p, self.sdir / 'survey_summary.json')
        self.assertEqual(ap.read_survey_summary(self.sdir)['graphics'], 'vulkan')
        self.assertIsNone(ap.read_survey_summary(self.t / 'no-such-dir'))

    def test_summary_lines(self):
        lines = ap.summary_lines(ap.survey_summary(self.tid, self.facts, 'nvn', _guessed()))
        self.assertEqual(lines[0], 'survey: 2 modules (main, sdk), SDK 18_3_2, graphics nvn')
        self.assertTrue(lines[1].startswith('survey: guessed memory: mem_reserve 0x100000000'))

    def test_no_graphics_reason(self):
        self.assertEqual(ap.no_graphics_reason(None), ap.NO_GRAPHICS_REASON)
        for proven in ('vulkan', 'gl', 'nvn'):
            self.assertIsNone(ap.no_graphics_reason(proven))

    def test_no_graphics_sentence_is_the_surveys_own(self):
        # The reason is the survey's sentence, not a paraphrase: if the survey ever rewords it, this test says the two drifted apart.
        self.assertIn(ap.NO_GRAPHICS_REASON, SURVEY_PY.read_text(encoding='utf-8'))


class FailureTable(unittest.TestCase):
    """The table's rows are pinned to their sources: if a source moves, the test fails and the table must be revisited, not silently kept."""

    def test_heap_signature_is_the_alias_hint(self):
        hint = PIPELINE.read_text(encoding='utf-8')
        for frag in ap.FAILURE_SIGNS[0]['signature']:
            self.assertIn(frag, hint)

    def test_shaders_signature_is_a_real_host_log_line(self):
        # gfx_vk_shader.c logs '[RED] shader %016llx is not in the bundle ...' in all four of its branches.
        self.assertGreaterEqual(SHADER_C.read_text(encoding='utf-8').count('is not in the bundle'), 4)

    def test_texture_keys_are_validated_on_off(self):
        header = GAME_PY.read_text(encoding='utf-8')
        for key in ap.RETRY_KEYS:
            self.assertIn(f"g.get('{key}', 'off')", header)
        self.assertIn("tex_dirty_upload must be on or off, and needs tex_flush_upload on", header)

    def test_heap_row(self):
        m = ap.match_failure('closed', HEAP_LOG)
        self.assertEqual(m['row'], 'heap_refused')
        self.assertEqual(m['step'], {'alias_headroom_gb': 16})   # the provisional default is 8 GB, one step is +8
        self.assertEqual(ap.match_failure('closed', HEAP_LOG, previous_headroom_gb=40)['step'], {'alias_headroom_gb': 48})
        m = ap.match_failure('closed', HEAP_LOG, previous_headroom_gb=48)
        self.assertTrue(m['exhausted'])
        self.assertIsNone(m['step'])

    def test_crash_without_the_heap_line_matches_nothing(self):
        self.assertIsNone(ap.match_failure('closed', OTHER_CRASH))
        self.assertIsNone(ap.match_failure('closed', ''))   # no log: the table does not guess at a crash

    def test_shaders_row(self):
        m = ap.match_failure('black', SHADER_LOG)
        self.assertEqual(m['row'], 'shaders_missing')
        self.assertEqual(m['step'], {'re-port': True})

    def test_online_sdk_signature_is_a_real_host_log_line(self):
        # hle_ro.c logs the refusal in both of its branches (the NRO refusal and the EOS_Platform_Create export).
        self.assertIn(ap.FAILURE_SIGNS[3]['signature'][0], HLE_RO.read_text(encoding='utf-8'))

    def test_env_switches_are_profile_scope_bools(self):
        settings = SETTINGS_TSV.read_text(encoding='utf-8')
        for key in ap.RETRY_ENVS:
            self.assertIn(f'{key}\tbool\t0\tprofile', settings)

    def test_online_sdk_row(self):
        m = ap.match_failure('closed', ONLINE_SDK_LOG)
        self.assertEqual(m['row'], 'online_sdk')
        self.assertEqual(m['step'], {'online_sdk': True, 're-port': True})

    def test_closed_rows_are_tried_in_table_order(self):
        # Both signatures in one log: the heap row comes first in the table, so it wins.
        m = ap.match_failure('closed', HEAP_LOG + ONLINE_SDK_LOG)
        self.assertEqual(m['row'], 'heap_refused')

    def test_started_matches_nothing(self):
        self.assertIsNone(ap.match_failure('started', HEAP_LOG))
        self.assertIsNone(ap.match_failure('started', SHADER_LOG))

    def test_bad_result(self):
        with self.assertRaises(ValueError):
            ap.match_failure('frozen', '')


class TextureEscalation(unittest.TestCase):
    def setUp(self):
        self.t = Path(tempfile.mkdtemp(prefix='fase3-auto-'))
        self.pdir = self.t / 'profile' / '0100FFFFFFFF0000'; self.pdir.mkdir(parents=True)
        (self.pdir / 'game.tsv').write_text('# Provisional game profile\ntitle_id\t0100FFFFFFFF0000\nmem_alias\t0x140000000\n',
                                            encoding='utf-8')
        (self.pdir / 'android.tsv').write_text('status\texperimental\n', encoding='utf-8')

    def tearDown(self):
        shutil.rmtree(self.t, ignore_errors=True)

    def test_one_key_per_retry_in_order(self):
        steps = []
        for _ in range(3):
            plan = ap.apply_retry(self.pdir, 'black', '')
            self.assertEqual(plan['matched'], 'black_cpu_texture')
            steps.append(plan['step']['game_key'])
        self.assertEqual(steps, [('tex_flush_upload', 'on'), ('tex_dirty_upload', 'on'), ('tex_cpu_uncached', 'on')])
        plan = ap.apply_retry(self.pdir, 'black', '')
        self.assertEqual(plan['matched'], 'black_cpu_tex2d_first_use')
        self.assertEqual(plan['step'], {'env': {'DM_NVN_CPU_TEX2D_FIRST_USE': '1'}})
        plan = ap.apply_retry(self.pdir, 'black', '')
        self.assertTrue(plan['exhausted'])
        self.assertIsNone(plan['step'])
        text = (self.pdir / 'game.tsv').read_text(encoding='utf-8')
        for key in ap.RETRY_KEYS:
            self.assertIn(f'{key}\ton', text)
        self.assertIn('env\tDM_NVN_CPU_TEX2D_FIRST_USE=1', (self.pdir / 'android.tsv').read_text(encoding='utf-8'))

    def test_set_game_key_refuses_other_keys_and_values(self):
        with self.assertRaises(ValueError):
            ap.set_game_key(self.pdir, 'mem_alias', 'on')
        with self.assertRaises(ValueError):
            ap.set_game_key(self.pdir, 'tex_flush_upload', 'maybe')
        self.assertTrue(ap.set_game_key(self.pdir, 'tex_flush_upload', 'on'))
        self.assertFalse(ap.set_game_key(self.pdir, 'tex_flush_upload', 'on'))   # already on: no change

    def test_retry_record_is_written(self):
        ap.apply_retry(self.pdir, 'black', '')
        rec = ap.last_retry(self.pdir)
        self.assertEqual(rec['matched'], 'black_cpu_texture')
        self.assertEqual(rec['step'], {'game_key': ['tex_flush_upload', 'on']})


class EnvFallback(unittest.TestCase):
    def setUp(self):
        self.t = Path(tempfile.mkdtemp(prefix='fase3-auto-'))
        self.pdir = self.t / 'profile' / '0100FFFFFFFF0000'; self.pdir.mkdir(parents=True)
        (self.pdir / 'game.tsv').write_text('# Provisional game profile\ntitle_id\t0100FFFFFFFF0000\nmem_alias\t0x140000000\n',
                                            encoding='utf-8')
        (self.pdir / 'android.tsv').write_text('status\texperimental\n', encoding='utf-8')

    def tearDown(self):
        shutil.rmtree(self.t, ignore_errors=True)

    def test_env_fallback_after_the_texture_keys(self):
        for key in ap.RETRY_KEYS:
            ap.set_game_key(self.pdir, key, 'on')
        m = ap.match_failure('black', '', self.pdir)
        self.assertEqual(m['row'], 'black_cpu_tex2d_first_use')
        self.assertEqual(m['step'], {'env': {'DM_NVN_CPU_TEX2D_FIRST_USE': '1'}})

    def test_env_fallback_exhausted_when_already_set(self):
        for key in ap.RETRY_KEYS:
            ap.set_game_key(self.pdir, key, 'on')
        ap.set_env(self.pdir, 'DM_NVN_CPU_TEX2D_FIRST_USE', '1')
        m = ap.match_failure('black', '', self.pdir)
        self.assertTrue(m['exhausted'])
        self.assertIsNone(m['step'])

    def test_set_env_refuses_other_keys_and_values(self):
        with self.assertRaises(ValueError):
            ap.set_env(self.pdir, 'DM_VK_FRONT', '1')
        with self.assertRaises(ValueError):
            ap.set_env(self.pdir, 'DM_ONLINE_SDK', 'maybe')
        self.assertTrue(ap.set_env(self.pdir, 'DM_ONLINE_SDK', '1'))
        self.assertFalse(ap.set_env(self.pdir, 'DM_ONLINE_SDK', '1'))   # already set: no change

    def test_set_env_replaces_an_existing_row(self):
        (self.pdir / 'android.tsv').write_text('status\texperimental\nenv\tDM_ONLINE_SDK=0\n', encoding='utf-8')
        self.assertTrue(ap.set_env(self.pdir, 'DM_ONLINE_SDK', '1'))
        text = (self.pdir / 'android.tsv').read_text(encoding='utf-8')
        self.assertIn('env\tDM_ONLINE_SDK=1', text)
        self.assertNotIn('DM_ONLINE_SDK=0', text)

    def test_set_env_needs_an_android_tsv(self):
        (self.pdir / 'android.tsv').unlink()
        with self.assertRaises(ValueError):
            ap.set_env(self.pdir, 'DM_ONLINE_SDK', '1')


class OnlineSdk(unittest.TestCase):
    def setUp(self):
        self.t = Path(tempfile.mkdtemp(prefix='fase3-auto-'))
        self.pdir = self.t / 'profile' / '0100FFFFFFFF0000'; self.pdir.mkdir(parents=True)
        (self.pdir / 'game.tsv').write_text('# Provisional game profile\ntitle_id\t0100FFFFFFFF0000\n',
                                            encoding='utf-8')
        (self.pdir / 'android.tsv').write_text('status\texperimental\n', encoding='utf-8')

    def tearDown(self):
        shutil.rmtree(self.t, ignore_errors=True)

    def test_retry_opts_in_and_re_ports(self):
        plan = ap.apply_retry(self.pdir, 'closed', ONLINE_SDK_LOG)
        self.assertEqual(plan['matched'], 'online_sdk')
        self.assertEqual(plan['step'], {'online_sdk': True, 're-port': True})
        self.assertIn('online_sdk\t1', (self.pdir / 'game.tsv').read_text(encoding='utf-8'))
        self.assertIn('env\tDM_ONLINE_SDK=1', (self.pdir / 'android.tsv').read_text(encoding='utf-8'))
        plan = ap.apply_retry(self.pdir, 'closed', ONLINE_SDK_LOG)
        self.assertTrue(plan['exhausted'])
        self.assertIsNone(plan['step'])

    def test_retry_fills_in_only_the_missing_half(self):
        (self.pdir / 'game.tsv').write_text('title_id\t0100FFFFFFFF0000\nonline_sdk\t1\n', encoding='utf-8')
        plan = ap.apply_retry(self.pdir, 'closed', ONLINE_SDK_LOG)
        self.assertEqual(plan['matched'], 'online_sdk')
        self.assertIn('env\tDM_ONLINE_SDK=1', (self.pdir / 'android.tsv').read_text(encoding='utf-8'))

    def test_set_online_sdk_needs_a_game_tsv(self):
        (self.pdir / 'game.tsv').unlink()
        with self.assertRaises(ValueError):
            ap.set_online_sdk(self.pdir)


class Attempts(unittest.TestCase):
    def setUp(self):
        self.t = Path(tempfile.mkdtemp(prefix='fase3-auto-'))
        self.pdir = self.t / 'profile' / '0100FFFFFFFF0000'; self.pdir.mkdir(parents=True)
        (self.pdir / 'game.tsv').write_text('title_id\t0100FFFFFFFF0000\n', encoding='utf-8')

    def tearDown(self):
        shutil.rmtree(self.t, ignore_errors=True)

    def test_record_and_last(self):
        self.assertIsNone(ap.last_attempt(self.pdir))
        rec = ap.record_attempt(self.pdir, 'closed', HEAP_LOG, alias_headroom_gb=8)
        data = json.loads(rec.read_text(encoding='utf-8'))
        self.assertEqual(data['result'], 'closed')
        self.assertEqual(data['log_signature'], 'heap_refused')
        self.assertEqual(data['alias_headroom_gb'], 8)
        self.assertEqual(ap.last_attempt(self.pdir)['result'], 'closed')

    def test_retry_uses_the_last_attempt(self):
        ap.record_attempt(self.pdir, 'closed', HEAP_LOG, alias_headroom_gb=8)
        plan = ap.apply_retry(self.pdir, log_text=HEAP_LOG)
        self.assertEqual(plan['step'], {'alias_headroom_gb': 16})

    def test_retry_without_any_attempt(self):
        plan = ap.apply_retry(self.pdir)
        self.assertIsNone(plan['matched'])
        self.assertIn('no first-boot report', plan['reason'])


class Export(unittest.TestCase):
    def setUp(self):
        self.t = Path(tempfile.mkdtemp(prefix='fase3-auto-'))
        self.tid = '0100FFFFFFFF0000'
        self.pdir = self.t / 'profile' / self.tid; self.pdir.mkdir(parents=True)
        (self.pdir / 'game.tsv').write_text('title_id\t0100FFFFFFFF0000\n', encoding='utf-8')
        (self.pdir / 'android.tsv').write_text('status\texperimental\n', encoding='utf-8')
        self.sdir = self.t / f'{self.tid}_survey'; self.sdir.mkdir()
        (self.sdir / 'survey.md').write_text('# Survey\n', encoding='utf-8')
        (self.sdir / 'survey_summary.json').write_text('{}', encoding='utf-8')

    def tearDown(self):
        shutil.rmtree(self.t, ignore_errors=True)

    def test_zip_layout_is_import_compatible(self):
        # profiles import requires every top-level folder to hold a game.tsv: the export has exactly one such folder.
        out = ap.export_profile(self.pdir, self.t / 'profile.zip', self.sdir)
        names = zipfile.ZipFile(out).namelist()
        self.assertIn(f'{self.tid}/game.tsv', names)
        self.assertIn(f'{self.tid}/android.tsv', names)
        self.assertIn(f'{self.tid}/survey.md', names)
        self.assertIn(f'{self.tid}/survey_summary.json', names)
        self.assertTrue(all(n.startswith(self.tid + '/') for n in names))

    def test_export_without_game_tsv(self):
        (self.pdir / 'game.tsv').unlink()
        with self.assertRaises(ValueError):
            ap.export_profile(self.pdir, self.t / 'profile.zip')


class Wiring(unittest.TestCase):
    """The calls that wire the module in, read from the live files (like tests/test_transcode_wiring.py): the porter side of Fase 3."""

    def test_experimental_profile_writes_the_summary_and_stops_without_an_api(self):
        src = PHONE_PORT.read_text(encoding='utf-8')
        for frag in ('auto_profile.survey_summary(tid, facts, graphics, profile_guess.guess(facts',
                     'auto_profile.write_survey_summary(tid, facts, summary)',
                     'auto_profile.summary_lines(summary)',
                     'auto_profile.no_graphics_reason(graphics)',
                     'raise BuildError(f"{facts[\'name\'] or tid}: {reason} (survey: {facts[\'survey\']})")'):
            self.assertIn(frag, src)
        # The stop is only for a fresh survey: reusing a provisional profile never raises here (its extraction may be gone).
        self.assertIn('old = auto_profile.read_survey_summary(auto_profile.survey_dir(self.work, tid))', src)

    def test_host_stage_names_the_prebuilt_path(self):
        src = PHONE_PORT.read_text(encoding='utf-8')
        self.assertIn("PROG.stage('host', step='linking the prebuilt objects' if host_objs.is_dir() else f'NDK {self.tools[\"ndk\"].name}')", src)

    def test_phone_cli_profiles_actions(self):
        src = PHONE_CLI.read_text(encoding='utf-8')
        for frag in ("choices=('list', 'import', 'attempt', 'retry', 'export')",
                     "--profile-dir", "--result", "--alias-headroom", "--out",
                     'auto_profile.record_attempt(pdir, a.result, log_text, a.alias_headroom)',
                     'auto_profile.apply_retry(pdir, log_text=log_text, previous_headroom_gb=a.alias_headroom)',
                     'auto_profile.export_profile(pdir, a.out, sdir if sdir.is_dir() else None)'):
            self.assertIn(frag, src)


if __name__ == '__main__':
    unittest.main()
