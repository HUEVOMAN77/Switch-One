"""The double build: auto texture-transcode on no-BC phones + comfortable import.

Kotlin is not compiled or run in this environment (no JDK), so these tests
read the Kotlin sources and the string tables and check the wiring the two
features need. The behaviour itself is covered by the JVM tests
(ConfigSelectorPortTest, GameFolderScannerTest); these tests catch the
wiring mistakes that break a feature without touching its logic: a missing
field, an apply that forgets the new switch, a picker that still starts at
/storage, a string that exists in one locale and not the others.

Feature 1 — auto transcode: the auto-profile (ConfigSelector.portProfile)
decides the transcode from the measured caps (TextureTranscodePolicy) and
BuildsViewModel applies it on the first port (or with "Aplicar
recomendación"). It never overrides an explicit user OFF: both apply paths
only run when there is nothing saved, or when the player taps apply.

Feature 2 — comfortable import: the game file pickers start at the last
game folder (PrefsStore.LAST_GAME_FOLDER, remembered in
BuildsViewModel.setTarget), Builds offers "Escanear carpeta", which
lists the dumps of a folder grouped by title ID (GameFolderScanner) so the
player taps the game instead of the file, and the page shows the last 5
game files picked (RecentGameFiles) for one tap.
"""
import re
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
ANDROID = REPO / 'android' / 'app' / 'src' / 'main'
KT = ANDROID / 'java' / 'com' / 'nx' / 'android'
RES = ANDROID / 'res'


def kt(rel):
    return (KT / rel).read_text(encoding='utf-8')


def strings(locale):
    return (RES / locale / 'strings.xml').read_text(encoding='utf-8')


LOCALES = ('values', 'values-es', 'values-zh')


class AutoTranscodeWiringTest(unittest.TestCase):
    def test_policy_has_a_caps_free_overload_for_the_auto_profile(self):
        src = kt('domain/TextureTranscodePolicy.kt')
        self.assertIn('fun decide(\n        bcCompression: Boolean?,', src)
        self.assertIn('decide(caps.bcCompression, caps.astcCompression, caps.etc2Compression, gameGraphics)', src)

    def test_port_input_carries_the_measured_caps_and_the_decision_carries_the_switch(self):
        src = kt('domain/ConfigSelector.kt')
        for field in ('val bcCompression: Boolean? = null,',
                      'val astcCompression: Boolean? = null,',
                      'val etc2Compression: Boolean? = null,'):
            self.assertIn(field, src)
        self.assertIn('val textureTranscode: Boolean = false,', src)
        for reason in ('TEX_AUTO_ON,', 'TEX_OFF_UNKNOWN,', 'TEX_OFF_NO_TARGET,'):
            self.assertIn(reason, src)

    def test_port_profile_decides_the_transcode_from_the_policy(self):
        src = kt('domain/ConfigSelector.kt')
        self.assertIn('TextureTranscodePolicy.decide(\n            input.bcCompression, input.astcCompression, input.etc2Compression,',
                      src)
        self.assertIn('val textureTranscode = texDecision.target != TextureTranscodePolicy.Target.OFF', src)
        self.assertIn('textureTranscode = textureTranscode,', src)

    def test_builds_view_model_feeds_the_measured_caps_into_the_auto_profile(self):
        src = kt('feature/builds/BuildsViewModel.kt')
        self.assertIn('bcCompression = caps.bcCompression,', src)
        self.assertIn('astcCompression = caps.astcCompression,', src)
        self.assertIn('etc2Compression = caps.etc2Compression,', src)

    def test_both_apply_paths_copy_the_transcode_switch(self):
        src = kt('feature/builds/BuildsViewModel.kt')
        self.assertEqual(src.count('textureTranscode = decision.textureTranscode,'), 2,
                         'first-port apply and "Aplicar recomendación" must both copy it')

    def test_auto_profile_card_shows_the_transcode_and_counts_it_as_applied(self):
        src = kt('feature/builds/BuildsScreen.kt')
        self.assertIn('cfg.textureTranscode == decision.textureTranscode', src)
        self.assertIn('if (decision.textureTranscode) R.string.autoprofile_tex_on else R.string.autoprofile_tex_off', src)
        for reason in ('TEX_AUTO_ON -> R.string.autoprofile_reason_tex_on',
                       'TEX_OFF_UNKNOWN -> R.string.autoprofile_reason_tex_unknown',
                       'TEX_OFF_NO_TARGET -> R.string.autoprofile_reason_tex_none'):
            self.assertIn(reason, src)

    def test_transcode_strings_exist_in_all_three_locales(self):
        for key in ('autoprofile_tex_on', 'autoprofile_tex_off',
                    'autoprofile_reason_tex_on', 'autoprofile_reason_tex_unknown',
                    'autoprofile_reason_tex_none'):
            for locale in LOCALES:
                self.assertIn(f'name="{key}"', strings(locale), f'{key} missing in {locale}')


class ComfortableImportWiringTest(unittest.TestCase):
    def test_last_game_folder_key_exists(self):
        src = kt('data/PrefsStore.kt')
        self.assertIn('const val LAST_GAME_FOLDER = "lib.last_game_folder"', src)

    def test_scanner_groups_by_title_id_and_orders_base_first(self):
        src = kt('domain/GameFolderScanner.kt')
        self.assertIn('GameIdentity.titleIdIn(f.name)', src)
        self.assertIn('GAME_FILE_EXTENSIONS', src)
        self.assertIn('fun scan(folder: File, maxDepth: Int = 2)', src)
        self.assertIn('fun versionOf(name: String)', src)
        self.assertIn('data class ScannedGame(', src)

    def test_builds_view_model_remembers_the_folder_and_starts_the_picker_there(self):
        src = kt('feature/builds/BuildsViewModel.kt')
        self.assertIn('fun gamePickerStart(): File', src)
        self.assertIn('fun rememberGameFolder(file: File)', src)
        self.assertIn('fun rememberGameFolderDir(dir: File)', src)
        self.assertIn('prefs.put(PrefsStore.LAST_GAME_FOLDER, dir.absolutePath)', src)
        self.assertIn('rememberGameFolder(file)', src)
        self.assertIn('rememberGameFile(file)', src)

    def test_builds_pickers_start_at_the_remembered_folder(self):
        src = kt('feature/builds/BuildsScreen.kt')
        self.assertIn('PickerMode.FILE, GAME_FILE_EXTENSIONS, viewModel.gamePickerStart(),', src)
        self.assertNotIn('GAME_FILE_EXTENSIONS, File("/storage")', src)

    def test_scan_folder_button_scans_and_shows_the_dialog(self):
        src = kt('feature/builds/BuildsScreen.kt')
        self.assertIn('R.string.builds_scan_folder', src)
        self.assertIn('PickerMode.DIR, emptySet(), viewModel.gamePickerStart(),', src)
        self.assertIn('GameFolderScanner.scan(dir)', src)
        self.assertIn('GameFolderScanDialog(', src)
        self.assertIn('onPick = { f -> scanResults = null; viewModel.setTarget(f) }', src)

    def test_crash_dialog_repick_starts_at_the_remembered_folder(self):
        src = kt('app/AppRoot.kt')
        self.assertIn('GAME_FILE_EXTENSIONS, buildsViewModel.gamePickerStart(),', src)

    def test_recent_files_key_and_view_model_logic(self):
        src = kt('data/PrefsStore.kt')
        self.assertIn('const val LAST_GAME_FILES = "lib.last_game_files"', src)
        vm = kt('feature/builds/BuildsViewModel.kt')
        self.assertIn('fun recentGameFiles(): List<File>', vm)
        self.assertIn('fun rememberGameFile(file: File)', vm)
        self.assertIn('RecentGameFiles.push(paths, file.absolutePath)', vm)
        self.assertIn('RecentGameFiles.existing(paths)', vm)
        self.assertIn('rememberGameFile(file)', vm)
        scanner = kt('domain/RecentGameFiles.kt')
        self.assertIn('const val MAX = 5', scanner)
        self.assertIn('fun push(paths: List<String>, path: String, max: Int = MAX)', scanner)
        self.assertIn('fun existing(paths: List<String>): List<File>', scanner)

    def test_builds_screen_shows_recent_files_and_tapping_one_sets_the_target(self):
        src = kt('feature/builds/BuildsScreen.kt')
        self.assertIn('val recentFiles = viewModel.recentGameFiles()', src)
        self.assertIn('R.string.builds_recent_files', src)
        self.assertIn('onClick = { viewModel.setTarget(f) }', src)

    def test_scan_strings_exist_in_all_three_locales(self):
        for key in ('builds_scan_folder', 'builds_scan_folder_pick', 'builds_scan_title',
                    'builds_scan_empty', 'builds_scan_unknown', 'builds_recent_files'):
            for locale in LOCALES:
                self.assertIn(f'name="{key}"', strings(locale), f'{key} missing in {locale}')


if __name__ == '__main__':
    unittest.main()
