# El cableado toggle -> env.txt -> host -> transcode (Fase 5): cada
# eslabón de la cadena, leído de los archivos vivos del repo. Solo lee
# archivos; no compila nada (los tests JVM no se pueden correr aquí, sin
# SDK/JDK: los valida el CI). Si un eslabón se rompe, este test dice cuál.
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
BUILDS = REPO / 'android/app/src/main/java/com/nx/android/feature/builds/BuildsScreen.kt'
MAIN = REPO / 'android/app/src/main/java/com/nx/android/MainActivity.kt'
PORT_SERVICE = REPO / 'android/app/src/main/java/com/nx/android/PortService.kt'
PORT_RUNNER = REPO / 'android/app/src/main/java/com/nx/android/data/PortRunner.kt'
PHONE_CLI = REPO / 'porter/phone_cli.py'
PHONE_PORT = REPO / 'porter/phone_port.py'
SETTINGS = REPO / 'nxnative/dm/settings.tsv'
FRONT = REPO / 'nxnative/dm/android/front_android.c'
JNI = REPO / 'nxnative/dm/android/jni_android.c'
GFX_TEX = REPO / 'nxnative/dm/android/gfx_vk_tex.c'
TRANSCODE_H = REPO / 'nxnative/dm/gfx/tex/nvn_transcode.h'
POLICY = REPO / 'android/app/src/main/java/com/nx/android/domain/TextureTranscodePolicy.kt'
DETAIL = REPO / 'android/app/src/main/java/com/nx/android/feature/gamedetail/GameDetailScreen.kt'
STRINGS = {
    'en': REPO / 'android/app/src/main/res/values/strings.xml',
    'es': REPO / 'android/app/src/main/res/values-es/strings.xml',
    'zh': REPO / 'android/app/src/main/res/values-zh/strings.xml',
}

STALE = ('todavía no cambia nada', 'changes nothing yet', 'no tiene transcodificador',
         'has no transcoder', 'once its transcoder lands', 'hasta que llegue',
         'ASTC primero', 'ASTC first')


def _string(path, name):
    root = ET.parse(path).getroot()
    for e in root.iter('string'):
        if e.get('name') == name:
            return (e.text or '').strip()
    return None


class ToggleToCli(unittest.TestCase):
    """El interruptor vivo de Builds llega al porter como --texture-transcode."""

    def test_builds_toggle_is_live(self):
        text = BUILDS.read_text(encoding='utf-8')
        self.assertNotIn('InertControls.TEX_TRANSCODE', text,
                         'el interruptor volvió a ser inerte')
        self.assertRegex(
            text,
            r'ConfigRow\(stringResource\(R\.string\.tex_transcode_allow\),\s*'
            r'cfg\.textureTranscode,\s*onChange\s*=')
        self.assertIn('lib.setConfig(f, cfg)', text)

    def test_main_activity_passes_the_flag(self):
        text = MAIN.read_text(encoding='utf-8')
        self.assertIn('cfg.textureTranscode', text,
                      'MainActivity no pasa el ajuste al porteo')

    def test_port_service_carries_it(self):
        text = PORT_SERVICE.read_text(encoding='utf-8')
        self.assertIn('TEX', text)
        self.assertIn('textureTranscode', text)

    def test_port_runner_adds_the_cli_flag(self):
        text = PORT_RUNNER.read_text(encoding='utf-8')
        self.assertIn('if (textureTranscode) args += "--texture-transcode"', text)

    def test_phone_cli_defines_the_flag(self):
        text = PHONE_CLI.read_text(encoding='utf-8')
        self.assertIn("po.add_argument('--texture-transcode'", text)


class PorterToEnvTxt(unittest.TestCase):
    """El porter escribe DM_VK_TEX_TRANSCODE=1 solo para juegos NVN."""

    def test_texture_env_writes_the_row(self):
        text = PHONE_PORT.read_text(encoding='utf-8')
        self.assertIn('def texture_env(self)', text)
        self.assertIn("'DM_VK_TEX_TRANSCODE=1'", text)
        self.assertIn('if getattr(self, \'gl\', False):', text,
                      'la puerta NVN vive en texture_env')

    def test_no_stale_text_in_porter(self):
        for path in (PHONE_CLI, PHONE_PORT):
            text = path.read_text(encoding='utf-8')
            for stale in STALE:
                self.assertNotIn(stale, text, f'{path.name} todavía dice "{stale}"')


class SettingsRow(unittest.TestCase):
    """La fila DM_VK_TEX_TRANSCODE existe, es del porter y se lee al arrancar."""

    def test_row(self):
        rows = {}
        for line in SETTINGS.read_text(encoding='utf-8').splitlines():
            if not line.strip() or line.startswith('#'):
                continue
            parts = line.split('\t')
            rows[parts[0]] = parts
        row = rows.get('DM_VK_TEX_TRANSCODE')
        self.assertIsNotNone(row, 'settings.tsv perdió la fila')
        self.assertEqual(row[1], 'bool')
        self.assertEqual(row[2], '0', 'apagado por defecto')
        self.assertEqual(row[3], 'porter')
        self.assertEqual(row[4], 'start')
        self.assertIn('gfx_vk_tex.c', row[5])


class EnvTxtToHost(unittest.TestCase):
    """El host lee env.txt al arrancar y cada fila llega al entorno."""

    def test_front_reads_env_txt_at_boot(self):
        text = FRONT.read_text(encoding='utf-8')
        self.assertIn('snprintf(p, sizeof p, "%s/env.txt", g_root); env_file(p);', text)

    def test_env_file_sets_each_row(self):
        text = FRONT.read_text(encoding='utf-8')
        m = re.search(r'static void env_file\(const char \*path\) \{(.*?)\n\}', text, re.DOTALL)
        self.assertIsNotNone(m, 'front_android.c perdió env_file')
        self.assertIn('setenv(line, eq + 1, 1);', m.group(1),
                      'env_file no hace setenv de cada fila KEY=VALUE')

    def test_launcher_rows_go_in_first(self):
        text = JNI.read_text(encoding='utf-8')
        m = re.search(r'static void start_env\(JNIEnv \*E, jobjectArray rows\) \{(.*?)\n\}', text, re.DOTALL)
        self.assertIsNotNone(m, 'jni_android.c perdió start_env')
        self.assertIn('setenv(key, eq + 1, 1);', m.group(1))


class HostGate(unittest.TestCase):
    """El host solo transcodifica con el pedido, sin BC y con destino por formato."""

    def test_transcode_on_reads_the_env_row(self):
        text = GFX_TEX.read_text(encoding='utf-8')
        self.assertIn('getenv(NVN_TEX_TRANSCODE_ENV)', text)

    def test_gate_requires_setting_and_no_bc(self):
        text = GFX_TEX.read_text(encoding='utf-8')
        self.assertIn('if (!transcode_on() || V.has_bc) return NVN_TEX_DST_NONE;', text)

    def test_bc6h_gate_requires_astc_hdr(self):
        text = GFX_TEX.read_text(encoding='utf-8')
        self.assertIn("if (dst == NVN_TEX_DST_ASTC_RGBA && (f == 0x4f || f == 0x50) && !V.has_astc_hdr)", text)

    def test_upload_calls_the_transcoder(self):
        text = GFX_TEX.read_text(encoding='utf-8')
        self.assertIn('if (nvn_bc_transcode(t->d.format,', text)

    def test_mapping_is_per_format(self):
        text = TRANSCODE_H.read_text(encoding='utf-8')
        self.assertIn('case 0x4d: case 0x4e: return NVN_TEX_DST_ASTC_RGBA;', text)
        self.assertIn('case 0x41: case 0x45: return NVN_TEX_DST_ETC2_RGB;', text)
        self.assertNotIn('The host today has no transcoder', text)


class PredictorAndStrings(unittest.TestCase):
    """El predictor decide por familia y las cadenas lo dicen en 3 idiomas."""

    def test_mixed_exists_in_policy_and_detail(self):
        policy = POLICY.read_text(encoding='utf-8')
        self.assertIn('MIXED,', policy)
        self.assertIn('if (astcCompression == true && etc2Compression == true) return Decision(Target.MIXED, Reason.MIXED)',
                      policy)
        detail = DETAIL.read_text(encoding='utf-8')
        self.assertIn('TextureTranscodePolicy.Reason.MIXED -> R.string.tex_predict_mixed', detail)

    def test_no_astc_first_in_policy(self):
        policy = POLICY.read_text(encoding='utf-8')
        self.assertNotIn('ASTC va primero', policy)
        self.assertNotIn('no está en el host todavía', policy)

    def test_predict_strings_in_all_locales(self):
        for loc, path in STRINGS.items():
            for key in ('tex_predict_astc', 'tex_predict_etc2', 'tex_predict_mixed'):
                value = _string(path, key)
                self.assertTrue(value, f'{key} falta en {loc}')
            hint = _string(path, 'tex_transcode_allow_hint')
            self.assertTrue(hint, f'hint falta en {loc}')
            for stale in STALE:
                self.assertNotIn(stale, hint, f'el hint en {loc} todavía dice "{stale}"')
            self.assertIn('BC7', _string(path, 'tex_predict_mixed'),
                          f'la línea mixta en {loc} no nombra BC7')
            self.assertIn('BC1', _string(path, 'tex_predict_mixed'),
                          f'la línea mixta en {loc} no nombra BC1')


if __name__ == '__main__':
    unittest.main()
