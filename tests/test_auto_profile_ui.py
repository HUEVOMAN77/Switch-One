# Jugar sin portear, Fase 3: the app side of the automatic profile, read from the live files (like tests/test_transcode_wiring.py).
# Only reads files; the Kotlin is not compiled here (no JDK: Manus/Android Studio builds it). If a link in the chain breaks,
# this test says which one.
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
PORT_RUNNER = REPO / 'android/app/src/main/java/com/nx/android/data/PortRunner.kt'
BUILDS = REPO / 'android/app/src/main/java/com/nx/android/feature/builds/BuildsScreen.kt'
DETAIL = REPO / 'android/app/src/main/java/com/nx/android/feature/gamedetail/GameDetailScreen.kt'
DETAIL_VM = REPO / 'android/app/src/main/java/com/nx/android/feature/gamedetail/GameDetailViewModel.kt'
PHONE_CLI = REPO / 'porter/phone_cli.py'
STRINGS = {
    'en': REPO / 'android/app/src/main/res/values/strings.xml',
    'es': REPO / 'android/app/src/main/res/values-es/strings.xml',
    'zh': REPO / 'android/app/src/main/res/values-zh/strings.xml',
}

NEW_STRINGS = ('autoprofile_label', 'autoprofile_game_hint', 'autoprofile_guesses', 'autoprofile_guesses_modules',
               'autoprofile_guesses_sdk', 'autoprofile_guesses_graphics', 'autoprofile_graphics_unknown',
               'autoprofile_guesses_memory', 'autoprofile_first_boot', 'autoprofile_first_boot_hint',
               'autoprofile_started', 'autoprofile_black', 'autoprofile_closed', 'autoprofile_recorded',
               'autoprofile_retry', 'autoprofile_retry_failed', 'autoprofile_retry_error',
               'autoprofile_plan_title',
               'autoprofile_port_again', 'autoprofile_port_again_hint', 'autoprofile_export',
               'autoprofile_export_failed', 'autoprofile_export_saved', 'autoprofile_share',
               'autoprofile_share_title')


def _strings(path):
    root = ET.parse(path).getroot()
    return {e.get('name'): (e.text or '').strip() for e in root.iter('string')}


class PortRunnerMethods(unittest.TestCase):
    """The three porter calls (PortRunner) match the CLI (porter/phone_cli.py profiles attempt/retry/export) argument for argument."""

    def test_record_attempt(self):
        src = PORT_RUNNER.read_text(encoding='utf-8')
        for frag in ('fun recordAttempt(profileDir: String, result: String, logFile: String? = null,',
                     '"-m", "porter.phone_cli", "profiles", "attempt"',
                     '"--profile-dir", profileDir, "--result", result',
                     'if (!logFile.isNullOrBlank()) args += listOf("--log", logFile)',
                     'if (aliasHeadroom >= 0) args += listOf("--alias-headroom", aliasHeadroom.toString())'):
            self.assertIn(frag, src)
        cli = PHONE_CLI.read_text(encoding='utf-8')
        self.assertIn("--result', choices=('started', 'black', 'closed')", cli)

    def test_retry_profile(self):
        src = PORT_RUNNER.read_text(encoding='utf-8')
        for frag in ('fun retryProfile(profileDir: String, logFile: String? = null,',
                     '"-m", "porter.phone_cli", "profiles", "retry"',
                     '"--profile-dir", profileDir, "--json"'):
            self.assertIn(frag, src)

    def test_export_profile(self):
        src = PORT_RUNNER.read_text(encoding='utf-8')
        for frag in ('fun exportProfile(profileDir: String, outZip: String, onEnd: (Int) -> Unit): Thread',
                     '"-m", "porter.phone_cli", "profiles", "export"',
                     '"--profile-dir", profileDir, "--out", outZip'):
            self.assertIn(frag, src)


class BuildsLabel(unittest.TestCase):
    """A game without a profile shows the automatic-profile label instead of the experimental checkbox (BuildsScreen)."""

    def test_label_replaces_the_checkbox(self):
        src = BUILDS.read_text(encoding='utf-8')
        self.assertIn('if (info?.experimental == true) {', src)
        self.assertIn('Text(stringResource(R.string.autoprofile_label),', src)
        self.assertIn('Hint(stringResource(R.string.autoprofile_game_hint), size = 11.sp)', src)
        # The checkbox stays for a game WITH a profile (the player can still ask for an experimental port there).
        self.assertIn('ConfigRow(stringResource(R.string.builds_experimental), cfg.experimental,', src)


class DetailViewModel(unittest.TestCase):
    """The detail screen's ViewModel runs the three porter calls (GameDetailViewModel) with the same runner the
    environment checks use, and parses the retry plan's JSON with the keys the porter emits."""

    def test_injected_runner(self):
        src = DETAIL_VM.read_text(encoding='utf-8')
        for frag in ('private val environmentSetup: EnvironmentSetup,',
                     'private val guestLauncher: GuestProcessLauncher,',
                     'private val locale: AppLocale,',
                     'PortRunner(environmentSetup, guestLauncher, locale::str)'):
            self.assertIn(frag, src)

    def test_methods_and_state(self):
        src = DETAIL_VM.read_text(encoding='utf-8')
        for frag in ('fun recordAttempt(profileDir: String, result: String, logFile: String?, aliasHeadroom: Int)',
                     'fun retryProfile(profileDir: String, logFile: String?, aliasHeadroom: Int)',
                     'fun exportProfile(profileDir: String, outZip: String)',
                     'fun dismissAutoProfileExport()',
                     'data class AutoProfilePlan(',
                     'val autoProfilePlan: AutoProfilePlan? = null,',
                     'val autoProfileLastAttempt: String? = null,',
                     'val autoProfileExportPath: String? = null,',
                     'val autoProfileExportFailed: Boolean = false,'):
            self.assertIn(frag, src)

    def test_plan_parsing_uses_the_porters_keys(self):
        src = DETAIL_VM.read_text(encoding='utf-8')
        for frag in ('optString("matched")', 'optString("reason")',
                     'optInt("alias_headroom_gb", -1)', 'optBoolean("re-port", false)',
                     'optJSONArray("game_key")'):
            self.assertIn(frag, src)


class RetryError(unittest.TestCase):
    """Un reintento fallido enseña el motivo del porter (no el genérico), y el botón de reintentar vuelve
    (GameDetailViewModel + GameDetailScreen)."""

    def test_state_field(self):
        src = DETAIL_VM.read_text(encoding='utf-8')
        self.assertIn('val autoProfileRetryError: String? = null,', src)

    def test_failure_keeps_the_porters_reason(self):
        src = DETAIL_VM.read_text(encoding='utf-8')
        # The [RED] lines the porter printed are the reason, verbatim (prefix stripped).
        self.assertIn('startsWith("[RED] ")', src)
        self.assertIn('removePrefix("[RED] ")', src)
        # On failure the plan is null again (the retry button comes back) and the error is stored.
        self.assertIn('autoProfilePlan = null, autoProfileRetryError =', src)

    def test_error_clears_on_a_new_retry(self):
        src = DETAIL_VM.read_text(encoding='utf-8')
        # A new retry clears the old error before the porter runs.
        retry = src[src.index('fun retryProfile('):]
        self.assertIn('autoProfileRetryError = null', retry[:retry.index('PortRunner(')])

    def test_error_clears_on_a_new_attempt(self):
        src = DETAIL_VM.read_text(encoding='utf-8')
        # A new first-boot report supersedes the failed retry: its error goes with it.
        rec = src[src.index('fun recordAttempt('):src.index('fun retryProfile(')]
        self.assertIn('autoProfileRetryError = null', rec)

    def test_section_shows_the_error(self):
        src = DETAIL.read_text(encoding='utf-8')
        self.assertIn('retryError: String?', src)
        self.assertIn('retryError = detailState.autoProfileRetryError,', src)
        self.assertIn('if (retryError != null) {', src)
        self.assertIn('Hint(locale.str(R.string.autoprofile_retry_error, retryError), size = 11.sp)', src)


class DetailScreen(unittest.TestCase):
    """The detail screen shows the automatic-profile section only for a provisional profile, with the survey summary,
    the three first-boot answers, the retry and the export (GameDetailScreen)."""

    def test_section_only_for_experimental(self):
        src = DETAIL.read_text(encoding='utf-8')
        self.assertIn('if (ported?.status == "experimental" && profileDirPath != null) {', src)
        self.assertIn('AutoProfileSection(', src)

    def test_profile_dir_and_log_come_from_the_entry(self):
        src = DETAIL.read_text(encoding='utf-8')
        self.assertIn('val profileDirPath: String? = e.work?.let { File(it, "profile/$titleId").absolutePath }', src)
        self.assertIn('val runLogPath: String? = testPack?.let { File(it, GameLog.FILE) }', src)

    def test_summary_is_read_from_the_survey_folder(self):
        src = DETAIL.read_text(encoding='utf-8')
        self.assertIn('File(work, "${titleId}_survey/survey_summary.json")', src)
        self.assertIn('parseAutoProfileSummary(JSONObject(it.readText()))', src)
        self.assertIn('optJSONArray("modules")', src)
        self.assertIn('optJSONObject("guessed_memory")', src)

    def test_first_boot_answers(self):
        src = DETAIL.read_text(encoding='utf-8')
        for frag in ('onRecordAttempt("started")', 'onRecordAttempt("black")', 'onRecordAttempt("closed")',
                     'R.string.autoprofile_started', 'R.string.autoprofile_black', 'R.string.autoprofile_closed'):
            self.assertIn(frag, src)

    def test_retry_and_port_again(self):
        src = DETAIL.read_text(encoding='utf-8')
        self.assertIn('QuietButton(locale.str(R.string.autoprofile_retry), onClick = onRetry,', src)
        self.assertIn('QuietButton(locale.str(R.string.autoprofile_port_again),', src)
        self.assertIn('if (headroomGb != null) lib.setConfig(e, lib.configOf(e).copy(aliasHeadroom = headroomGb))', src)
        self.assertIn('onGoBuilds()', src)

    def test_export_and_share(self):
        src = DETAIL.read_text(encoding='utf-8')
        self.assertIn('File(SaveShare.packagesDir(context), "$titleId-profile.zip").absolutePath', src)
        self.assertIn('fun shareAutoProfileExport(path: String)', src)
        self.assertIn('SaveShare.intent(context, file)', src)


class Strings(unittest.TestCase):
    def test_all_new_strings_in_all_locales(self):
        for lang, path in STRINGS.items():
            have = _strings(path)
            for name in NEW_STRINGS:
                self.assertIn(name, have, f'{name} missing in {lang}')
                self.assertTrue(have[name], f'{name} is empty in {lang}')

    def test_placeholders_match_across_locales(self):
        for name in NEW_STRINGS:
            sets = {tuple(re.findall(r'%\d+\$s', _strings(p).get(name, ''))) for p in STRINGS.values()}
            self.assertEqual(len(sets), 1, f'{name}: placeholder sets differ across locales: {sets}')

    def test_spanish_says_the_label(self):
        self.assertEqual(_strings(STRINGS['es'])['autoprofile_label'], 'Perfil automático (experimental)')
        self.assertEqual(_strings(STRINGS['es'])['autoprofile_first_boot'], '¿Funcionó?')
        self.assertEqual(_strings(STRINGS['es'])['autoprofile_retry_error'], 'El reintento falló: %1$s')


if __name__ == '__main__':
    unittest.main()
