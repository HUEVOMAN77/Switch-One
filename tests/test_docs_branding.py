# Fase 4, docs y marca: el total de cadenas, el nombre Switch One en los
# textos visibles, la paleta real del README y la rama arm. Lee los archivos
# del repo; no compila nada. Si un test falla, el dato que protege cambió
# (un conteo, un nombre viejo, un color o una rama) y hay que corregirlo
# donde vive, no en el test.
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
README = REPO / 'README.md'
GRADLE = REPO / 'android/app/build.gradle.kts'
THEME = REPO / 'android/app/src/main/java/com/nx/android/core/ui/theme/Theme.kt'
STRINGS = {
    'en': REPO / 'android/app/src/main/res/values/strings.xml',
    'es': REPO / 'android/app/src/main/res/values-es/strings.xml',
    'zh': REPO / 'android/app/src/main/res/values-zh/strings.xml',
}
# La única aparición permitida de nx2android/nx2arm en un texto visible es
# la ruta de carpeta donde va el paquete de diagnóstico (Download/nx2android/).
ALLOWED_PATH_KEY = 'lib_export_fix_package_confirm'
OLD_NAME = re.compile(r'nx2android|nx2arm', re.IGNORECASE)
RELEASE_TAG_SUFFIX = '-es-latino'  # la forma del tag que lee el actualizador


def _string_keys(path):
    """(claves, {clave: texto}) de un strings.xml; los comentarios no cuentan."""
    root = ET.parse(path).getroot()
    out = {}
    for el in root.findall('string'):
        out[el.get('name')] = ''.join(el.itertext())
    return out


class StringTotals(unittest.TestCase):
    """El total del encabezado de values-es es el conteo real de claves."""

    def test_header_total_matches_real_key_count(self):
        counts = {loc: len(_string_keys(p)) for loc, p in STRINGS.items()
                  if loc in ('en', 'es')}
        self.assertEqual(counts['en'], counts['es'],
                         'inglés y español tienen que llevar las mismas claves')
        self.assertEqual(list(counts.values())[0], 1606,
                         'el conteo real cambió: actualizá el encabezado y este test')
        header = STRINGS['es'].read_text(encoding='utf-8')
        m = re.search(r'Total: (\d+) cadenas', header)
        self.assertIsNotNone(m, 'el encabezado de values-es perdió el Total')
        self.assertEqual(int(m.group(1)), counts['es'],
                         'el Total del encabezado no coincide con el conteo real')


class OldNameSweep(unittest.TestCase):
    """Ningún texto visible dice nx2android/nx2arm fuera de la ruta permitida."""

    def test_no_old_name_in_visible_strings(self):
        for loc, path in STRINGS.items():
            for name, text in _string_keys(path).items():
                if not OLD_NAME.search(text):
                    continue
                self.assertEqual(
                    name, ALLOWED_PATH_KEY,
                    f'{loc}:{name} todavía dice nx2android/nx2arm: {text[:80]!r}')
                self.assertIn('Download/nx2android/', text,
                              f'{loc}:{name} usa el nombre viejo fuera de la ruta')

    def test_phantom_notify_title_says_switch_one(self):
        for loc, path in STRINGS.items():
            title = _string_keys(path)['phantom_notify_title']
            self.assertTrue(title.startswith('Switch One:') or
                            title.startswith('Switch One：'),
                            f'{loc}: phantom_notify_title = {title!r}')


class ReadmePalette(unittest.TestCase):
    """La paleta del README es la real de Theme.kt (el código manda)."""

    def _theme_hex(self, name):
        text = THEME.read_text(encoding='utf-8')
        m = re.search(rf'val {name} = Color\(0xFF([0-9A-F]{{6}})\)', text)
        self.assertIsNotNone(m, f'Theme.kt perdió el color {name}')
        return '#' + m.group(1)

    def test_readme_shows_real_palette(self):
        readme = README.read_text(encoding='utf-8')
        for name in ('Background', 'Surface', 'AuroraCyan', 'AuroraViolet'):
            self.assertIn(self._theme_hex(name), readme,
                          f'el README no muestra el {name} real de Theme.kt')
        for stale in ('#04122E', '#0A2A5E'):
            self.assertNotIn(stale, readme,
                             f'el README todavía muestra el color viejo {stale}')

    def test_native_tagline_is_mint_not_gold(self):
        readme = README.read_text(encoding='utf-8')
        line = next(l for l in readme.splitlines() if 'eslogan NATIVE' in l)
        self.assertIn('en menta', line, 'el eslogan NATIVE es menta en el código')
        self.assertNotIn('en dorado', line)


class ReadmeBranchAndVersion(unittest.TestCase):
    """La rama de trabajo es arm y la versión del README es la del release."""

    def test_working_branch_is_arm(self):
        readme = README.read_text(encoding='utf-8')
        self.assertNotIn('rama `es-latino`', readme,
                         'el README todavía manda compilar desde es-latino')
        self.assertIn('rama `arm`', readme)

    def test_release_tag_stays(self):
        # El tag v...-es-latino es la forma que lee el actualizador: no se toca.
        readme = README.read_text(encoding='utf-8')
        self.assertIn('v0.4.1-alpha05-es-latino', readme)

    def test_readme_version_matches_version_name(self):
        gradle = GRADLE.read_text(encoding='utf-8')
        m = re.search(r'versionName = "([^"]+)"', gradle)
        self.assertIsNotNone(m, 'build.gradle.kts perdió el versionName')
        version = m.group(1)
        readme = README.read_text(encoding='utf-8')
        self.assertIn(f'v{version}{RELEASE_TAG_SUFFIX}', readme,
                      'el README no trae el tag del release actual')
        self.assertIn('1606 cadenas', readme)
        self.assertNotIn('1594 cadenas', readme,
                         'el README todavía dice el conteo viejo')


if __name__ == '__main__':
    unittest.main()
