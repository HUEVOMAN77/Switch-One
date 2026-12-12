# Controles inertes (Fase 5 de la misión): el chip "Próximamente" en
# los 3 idiomas, la decisión InertControls, y el cableado de la UI —
# cada control inerte pasa enabled = false (vía InertControls) y muestra
# el chip, sin borrar la preferencia ni su valor. Solo lee archivos del
# repo; no compila nada (los tests JVM no se pueden correr aquí, sin
# SDK/JDK: los valida el CI).
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
STRINGS = {
    'en': REPO / 'android/app/src/main/res/values/strings.xml',
    'es': REPO / 'android/app/src/main/res/values-es/strings.xml',
    'zh': REPO / 'android/app/src/main/res/values-zh/strings.xml',
}
README = REPO / 'README.md'
INERT = REPO / 'android/app/src/main/java/com/nx/android/domain/InertControls.kt'
DETAIL = REPO / 'android/app/src/main/java/com/nx/android/feature/gamedetail/GameDetailScreen.kt'
BUILDS = REPO / 'android/app/src/main/java/com/nx/android/feature/builds/BuildsScreen.kt'
COMPONENTS = REPO / 'android/app/src/main/java/com/nx/android/core/ui/components/Components.kt'
ROWS = REPO / 'android/app/src/main/java/com/nx/android/core/ui/components/SettingsRows.kt'
PROFILE = REPO / 'android/app/src/main/java/com/nx/android/domain/GameTechnicalProfile.kt'
BRANDING_TEST = REPO / 'tests/test_docs_branding.py'

EXPECTED_COUNTS = {'en': 1608, 'es': 1608, 'zh': 1606}


def _keys(path):
    root = ET.parse(path).getroot()
    return [e.get('name') for e in root.iter('string')]


def _string(path, name):
    root = ET.parse(path).getroot()
    for e in root.iter('string'):
        if e.get('name') == name:
            return (e.text or '').strip()
    return None


class ComingSoonString(unittest.TestCase):
    """La clave common_coming_soon existe en los 3 idiomas."""

    def test_key_in_all_three_locales(self):
        for loc, path in STRINGS.items():
            keys = _keys(path)
            self.assertIn('common_coming_soon', keys,
                          f'falta common_coming_soon en {loc}')
            self.assertEqual(len(keys), len(set(keys)),
                             f'claves duplicadas en {loc}')
            self.assertTrue(_string(path, 'common_coming_soon'),
                            f'common_coming_soon vacío en {loc}')

    def test_values(self):
        self.assertEqual(_string(STRINGS['en'], 'common_coming_soon'),
                         'Coming soon')
        self.assertEqual(_string(STRINGS['es'], 'common_coming_soon'),
                         'Próximamente')
        self.assertEqual(_string(STRINGS['zh'], 'common_coming_soon'),
                         '即将推出')

    def test_counts_and_header(self):
        for loc, path in STRINGS.items():
            self.assertEqual(len(_keys(path)), EXPECTED_COUNTS[loc],
                             f'el conteo de {loc} cambió: actualizá el encabezado y este test')
        header = STRINGS['es'].read_text(encoding='utf-8')
        m = re.search(r'Total: (\d+) cadenas', header)
        self.assertIsNotNone(m, 'el encabezado de values-es perdió el Total')
        self.assertEqual(int(m.group(1)), EXPECTED_COUNTS['es'])
        readme = README.read_text(encoding='utf-8')
        self.assertIn('1608 cadenas', readme)
        self.assertNotIn('1594 cadenas', readme)
        branding = BRANDING_TEST.read_text(encoding='utf-8')
        self.assertIn('1608,', branding,
                      'test_docs_branding.py todavía espera 1594')


class InertDecision(unittest.TestCase):
    """InertControls lista los dos controles que quedan, y solo esos.

    La transcodificación de texturas salió de la lista en la Fase 5 de la
    misión del transcodificador (el host ya transcodifica): su clave no
    está en InertControls y su interruptor está vivo.
    """

    def test_all_two_keys_listed(self):
        text = INERT.read_text(encoding='utf-8')
        for key in ('AUDIO_VOLUME = "audio_volume"',
                    'GAMEPAD = "controls_gamepad"'):
            self.assertIn(key, text, f'InertControls perdió {key}')
        self.assertNotIn('const val TEX_TRANSCODE', text,
                         'la transcodificación ya no es inerte (Fase 5)')
        self.assertIn('fun isEnabled(control: String): Boolean = control !in ALL',
                      text)

    def test_no_other_key_in_all(self):
        text = INERT.read_text(encoding='utf-8')
        m = re.search(r'val ALL: Set<String> = setOf\((.*?)\)', text, re.DOTALL)
        self.assertIsNotNone(m, 'InertControls perdió el conjunto ALL')
        self.assertEqual(
            sorted(n.strip() for n in m.group(1).split(',') if n.strip()),
            ['AUDIO_VOLUME', 'GAMEPAD'])


class DetailWiring(unittest.TestCase):
    """El detalle del juego: volumen y mando deshabilitados, con chip."""

    def test_audio_volume_disabled_with_chip(self):
        text = DETAIL.read_text(encoding='utf-8')
        self.assertIn('val volumeEnabled = InertControls.isEnabled(InertControls.AUDIO_VOLUME)',
                      text)
        self.assertEqual(text.count('enabled = volumeEnabled'), 2,
                         'los dos botones −/+ del volumen llevan enabled = volumeEnabled')
        self.assertIn('if (!volumeEnabled) ComingSoonChip()', text)
        # La ayuda sigue diciendo que el host no tiene interruptor de volumen.
        self.assertIn('R.string.audio_volume_hint', text)

    def test_gamepad_section_disabled_with_chip(self):
        text = DETAIL.read_text(encoding='utf-8')
        self.assertIn('val gamepadEnabled = InertControls.isEnabled(InertControls.GAMEPAD)',
                      text)
        self.assertIn('if (!gamepadEnabled) ComingSoonChip()', text)
        for label in ('controls_gamepad_mapping_title',
                      'controls_gamepad_dead_zone',
                      'controls_gamepad_stick_scale',
                      'controls_gamepad_vibration',
                      'controls_gamepad_gyro',
                      'controls_gamepad_gyro_sensitivity'):
            self.assertIn(label, text)
        # Cada control de la sección pasa por el mismo interruptor.
        self.assertGreaterEqual(text.count('enabled = gamepadEnabled'), 7,
                                'mapeo, reset, zona muerta, sensibilidad, vibración, giro y su sensibilidad')


class BuildsWiring(unittest.TestCase):
    """Builds: la transcodificación es un interruptor vivo (Fase 5)."""

    def test_tex_transcode_live_without_chip(self):
        text = BUILDS.read_text(encoding='utf-8')
        # Sin puerta de InertControls y sin chip: un ConfigRow normal.
        self.assertNotIn('InertControls.TEX_TRANSCODE', text,
                         'el interruptor ya no pasa por InertControls')
        self.assertNotIn('texTranscodeEnabled', text)
        self.assertRegex(
            text,
            r'ConfigRow\(stringResource\(R\.string\.tex_transcode_allow\),\s*'
            r'cfg\.textureTranscode,\s*onChange\s*=')
        # La casilla sigue guardando: el onChange guarda
        # (lib.setConfig sigue ahí).
        self.assertIn('lib.setConfig(f, cfg)', text)

    def test_config_row_supports_disabled_and_chip(self):
        text = BUILDS.read_text(encoding='utf-8')
        self.assertIn('enabled: Boolean = true, showComingSoon: Boolean = false', text)
        self.assertIn('Checkbox(checked = checked, onCheckedChange = onChange, enabled = enabled)',
                      text)
        self.assertIn('if (showComingSoon) ComingSoonChip()', text)


class ComponentsSupport(unittest.TestCase):
    """Los componentes compartidos saben deshabilitarse y el chip existe."""

    def test_coming_soon_chip(self):
        text = COMPONENTS.read_text(encoding='utf-8')
        self.assertIn('fun ComingSoonChip(', text)
        self.assertIn('R.string.common_coming_soon', text)

    def test_pick_row_supports_enabled(self):
        text = COMPONENTS.read_text(encoding='utf-8')
        self.assertIn('hint: String? = null, enabled: Boolean = true', text)
        self.assertIn('enabled = enabled,', text)

    def test_switch_row_supports_enabled(self):
        text = ROWS.read_text(encoding='utf-8')
        self.assertIn('enabled: Boolean = true,', text)
        self.assertIn('if (enabled) Modifier.clickable', text)


class PrefsPreserved(unittest.TestCase):
    """Las preferencias y sus valores se conservan (nada se borra)."""

    def test_profile_still_saves_gamepad_and_audio(self):
        text = PROFILE.read_text(encoding='utf-8')
        self.assertIn('.put("pad", p.gamepad.encode())', text)
        self.assertIn('.put("audio", p.audio.encode())', text)
        self.assertIn('gamepad = GamepadSettings.decode(', text)
        self.assertIn('audio = AudioSettings.decode(', text)

    def test_tex_transcode_default_still_off(self):
        porter = REPO / 'porter/phone_port.py'
        self.assertIn('texture_transcode: bool = False',
                      porter.read_text(encoding='utf-8'))


if __name__ == '__main__':
    unittest.main()
