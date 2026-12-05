# R8 solo en release: el cableado de build.gradle.kts, las keep rules de
# android/app/proguard-rules.pro y la superficie JNI que guardan. Lee los archivos del
# repo; no compila nada (sin SDK/JDK aquí, la compilación release con R8 es del CI y de
# Manus). Si un test falla, la regla que falta se agrega con su evidencia, no adivinada.
import re
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
GRADLE = REPO / 'android/app/build.gradle.kts'
PROGUARD = REPO / 'android/app/proguard-rules.pro'
BUILD_ASSETS = REPO / 'packaging/android-apk/build_assets.py'
JAVA = REPO / 'android/app/src/main/java'

# JNI por nombre: cada función Java_<clase>_<método> del C mapea a la clase Java/Kotlin
# que R8 debe guardar por nombre. La clave es el prefijo JNI; el valor, la clase.
# ExternalActivity no tiene clase Java en la app: sus símbolos en front_android.c son
# muertos (bajo org/nx2a solo está GameFiles.java) y no llevan regla.
JNI_CLASSES = {
    'com_nx_android_game_Native': 'com.nx.android.game.Native',
    'org_nx2a_GameFiles': 'org.nx2a.GameFiles',
    'org_nx2a_ExternalActivity': None,  # muerto: sin clase Java en la app
}
JNI_SOURCES = [
    REPO / 'nxnative/dm/android/jni_android.c',
    REPO / 'android/app/src/main/cpp/jni_vkprobe.c',
    REPO / 'nxnative/dm/android/front_android.c',
]


def _block(text, marker):
    """El bloque { ... } que sigue a marker, con llaves anidadas contadas."""
    i = text.index(marker)
    i = text.index('{', i)
    depth = 0
    for j in range(i, len(text)):
        if text[j] == '{':
            depth += 1
        elif text[j] == '}':
            depth -= 1
            if depth == 0:
                return text[i:j + 1]
    raise AssertionError(f'bloque sin cerrar tras {marker!r}')


def _keep_block(proguard, fqcn):
    """El bloque -keep class <fqcn> { ... } del proguard, o None si no está."""
    m = re.search(
        r'-keep\s+class\s+' + re.escape(fqcn) + r'\s*\{(.*?)\}',
        proguard, re.DOTALL)
    return m.group(1) if m else None


def _java_source(fqcn):
    """El archivo fuente de una clase de la app, o None si no existe."""
    rel = Path(*fqcn.split('.'))
    for ext in ('.kt', '.java'):
        p = JAVA / rel.with_suffix(ext)
        if p.is_file():
            return p
    return None


class R8ReleaseWiring(unittest.TestCase):
    """build.gradle.kts: R8 y shrink solo en release, y los SDK intactos."""

    def test_release_has_minify_shrink_and_proguard_files(self):
        release = _block(GRADLE.read_text(encoding='utf-8'), 'release {')
        self.assertIn('isMinifyEnabled = true', release)
        self.assertIn('isShrinkResources = true', release)
        self.assertIn('proguardFiles(', release)
        self.assertIn('proguard-android-optimize.txt', release)
        self.assertIn('"proguard-rules.pro"', release)

    def test_debug_has_no_minify_or_shrink(self):
        debug = _block(GRADLE.read_text(encoding='utf-8'), 'getByName("debug")')
        self.assertNotIn('isMinifyEnabled = true', debug)
        self.assertNotIn('isShrinkResources = true', debug)
        self.assertNotIn('proguardFiles(', debug)

    def test_sdk_levels_unchanged(self):
        gradle = GRADLE.read_text(encoding='utf-8')
        self.assertIn('targetSdk = 28', gradle)  # deliberado: W^X en SDK 29+
        self.assertIn('minSdk = 26', gradle)


class ProguardJniKeeps(unittest.TestCase):
    """proguard-rules.pro: cada clase JNI viva, guardada por nombre."""

    def test_native_classes_kept_by_name(self):
        proguard = PROGUARD.read_text(encoding='utf-8')
        for fqcn in ('com.nx.android.game.Native', 'org.nx2a.GameFiles'):
            block = _keep_block(proguard, fqcn)
            self.assertIsNotNone(block, f'falta -keep class {fqcn}')
            self.assertIn('native <methods>;', block)

    def test_every_live_jni_entry_point_is_kept(self):
        proguard = PROGUARD.read_text(encoding='utf-8')
        found = set()
        for src in JNI_SOURCES:
            found |= set(re.findall(r'\bJava_([A-Za-z0-9_]+)\s*\(', src.read_text(encoding='utf-8')))
        self.assertTrue(found, 'no se encontró ningún símbolo JNI en el C')
        for name in sorted(found):
            prefix = next((p for p in JNI_CLASSES if name.startswith(p + '_')), None)
            self.assertIsNotNone(
                prefix, f'símbolo JNI nuevo sin clasificar: Java_{name} — agregá su clase a JNI_CLASSES y su regla')
            fqcn = JNI_CLASSES[prefix]
            if fqcn is None:
                self.assertIsNone(
                    _java_source('org.nx2a.ExternalActivity'),
                    'org.nx2a.ExternalActivity existe ahora: ya no es un símbolo muerto, lleva regla')
                continue
            self.assertIsNotNone(
                _java_source(fqcn), f'la clase JNI {fqcn} no tiene fuente en la app')
            self.assertIsNotNone(
                _keep_block(proguard, fqcn),
                f'falta -keep class {fqcn} para Java_{name}')

    def test_game_activity_methods_called_by_name_are_kept(self):
        # El host busca estos métodos por nombre sobre el Activity con GetMethodID
        # (front_android.c): si R8 los renombra, el menú de audio no hace nada y salir
        # del juego termina en _exit(0) en vez de finish().
        front = (REPO / 'nxnative/dm/android/front_android.c').read_text(encoding='utf-8')
        names = set(re.findall(
            r'GetMethodID\s*\(\s*env\s*,\s*activity_class\s*,\s*"([A-Za-z]+)"', front))
        self.assertEqual(
            names, {'openAudioMenu', 'exitGame', 'importLosslessDll'},
            'el C busca otros métodos por nombre: actualizá la regla y este test')
        proguard = PROGUARD.read_text(encoding='utf-8')
        m = re.search(
            r'-keepclassmembers\s+class\s+com\.nx\.android\.game\.GameActivity\s*\{(.*?)\}',
            proguard, re.DOTALL)
        self.assertIsNotNone(m, 'falta la regla de GameActivity')
        for name in sorted(names):
            self.assertIn(f'public void {name}();', m.group(1))


class LicensesAndReflection(unittest.TestCase):
    """Lo que no necesita reglas: licencias que viajan fuera de Gradle y JSON manual."""

    def test_license_texts_still_shipped_by_build_assets(self):
        # Los textos de licencia no van en la APK: los copia build_assets.py al árbol de
        # la herramienta (la parte environment-tool.pkg), fuera del alcance de Gradle, así
        # que ni R8 ni shrinkResources pueden quitarlos. Si la lista cambia, este test
        # obliga a mirar dónde van ahora.
        assets = BUILD_ASSETS.read_text(encoding='utf-8')
        for name in ('LICENSE', 'NOTICE.md', 'THIRD_PARTY_NOTICES.md',
                     'android/NOTICE.md', 'gfx_vk_lsfg-LICENSE.txt'):
            self.assertIn(name, assets)

    def test_no_reflection_based_json_models(self):
        # Sin kotlinx.serialization, Gson ni Moshi, y sin Class.forName ni ServiceLoader:
        # el JSON se parsea a mano con org.json, así que ningún modelo necesita keep por
        # reflexión. Si el proyecto adopta una de estas bibliotecas, este test falla a
        # propósito: hay que agregar sus keep rules y actualizarlo.
        hits = []
        for p in JAVA.rglob('*'):
            if p.suffix not in ('.kt', '.java'):
                continue
            text = p.read_text(encoding='utf-8', errors='ignore')
            for pat in ('kotlinx.serialization', 'com.google.gson', 'Moshi',
                        'Class.forName', 'ServiceLoader'):
                if pat in text:
                    hits.append(f'{p.relative_to(REPO)}: {pat}')
        self.assertEqual(hits, [])


if __name__ == '__main__':
    unittest.main()
