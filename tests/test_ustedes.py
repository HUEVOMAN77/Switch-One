# values-es en ustedes: ningún texto visible tutea (Fase 6 de la misión).
# Escanea values-es/strings.xml y el dict ES del lanzador (launcher/ui/text.py)
# buscando formas de segunda persona del singular. Las excepciones legítimas
# van en ALLOW_ENCLITICS: sustantivos con acento que terminan en -la/-lo/
# -te/-nos (límite, título, módulos...) y los enclíticos de ustedes
# (pórtenlo, inténtenlo...). Una palabra nueva que encaje en el patrón tiene
# que clasificarse antes de entrar en la lista. Los imperativos homógrafos
# con la tercera persona (usa, lee, ejecuta, decide, cambia, toca...) no se
# pueden cazar con regex sin falsos positivos: los que se arreglaron en esta
# fase quedan fijados por sus frases exactas en FIXED_PHRASES.
import ast
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
VALUES_ES = REPO / 'android/app/src/main/res/values-es/strings.xml'
LAUNCHER_TEXT = REPO / 'launcher/ui/text.py'

# Pronombres y posesivos de tú (ninguno puede quedar en un texto visible).
PRONOUNS = ('tu', 'tus', 'tú', 'tuyo', 'tuya', 'tuyos', 'tuyas',
            'te', 'ti', 'contigo')

# Verbos en segunda persona del singular, presente y subjuntivo. Son formas
# sin homógrafo en tercera persona; "pruebas", "preguntas" y "descargas" no
# están porque en este archivo son sustantivos ("Pruebas de compatibilidad",
# "Preguntas frecuentes", "la carpeta de descargas"), igual que "toques"
# ("para que sus toques vayan al juego").
VERBS_PRESENT = (
    'puedes', 'quieres', 'debes', 'tienes', 'juegas', 'confirmas', 'eres',
    'haces', 'sabes', 'ves', 'necesitas', 'prefieres', 'eliges', 'usas',
    'miras', 'oyes', 'conoces', 'recuerdas', 'olvidas', 'encuentras',
    'buscas', 'esperas', 'sigues', 'vienes', 'sales', 'entras', 'llegas',
    'empiezas', 'terminas', 'cambias', 'instalas', 'borras', 'creas',
    'editas', 'compartes', 'exportas', 'importas', 'guardas', 'abres',
    'cierras', 'seleccionas', 'tocas', 'pulsas', 'conectas', 'desconectas',
    'revisas', 'compruebas', 'verificas', 'actualizas', 'reinicias',
    'aceptas', 'cancelas', 'reintentas', 'estás', 'dices', 'pones', 'tomas',
    'dejas', 'llevas', 'traes', 'sientes', 'piensas', 'crees', 'vives',
    'duermes', 'sueñas', 'trabajas', 'estudias', 'comes', 'bebes',
    'escribes', 'lees', 'hablas', 'escuchas', 'respondes', 'llamas',
    'pierdes', 'ganas', 'odias', 'amas', 'temes', 'deseas', 'subes',
    'bajas', 'corres', 'caminas', 'saltas', 'cantas', 'bailas', 'ríes',
    'lloras', 'despiertas', 'cocinas', 'limpias', 'lavas', 'vistes',
    'manejas', 'conduces', 'viajas', 'compras', 'vendes', 'pagas', 'cobras',
    'ahorras', 'gastas', 'inviertes', 'descansas',
)
VERBS_SUBJUNCTIVE = (
    'puedas', 'quieras', 'debas', 'tengas', 'vayas', 'seas', 'hagas',
    'sepas', 'veas', 'necesites', 'prefieras', 'elijas', 'mires', 'oigas',
    'conozcas', 'recuerdes', 'olvides', 'encuentres', 'busques', 'esperes',
    'sigas', 'vengas', 'salgas', 'entres', 'llegues', 'empieces',
    'termines', 'cambies', 'pruebes', 'descargues', 'instales', 'borres',
    'crees', 'edites', 'compartas', 'exportes', 'importes', 'guardes',
    'abras', 'cierres', 'selecciones', 'pulses', 'conectes', 'desconectes',
    'revises', 'compruebes', 'verifiques', 'actualices', 'reinicies',
    'aceptes', 'canceles', 'confirmes', 'reintentes', 'estés', 'digas',
    'pongas', 'tomes', 'dejes', 'lleves', 'traigas', 'sientas', 'pienses',
    'vivas', 'duermas', 'sueñes', 'trabajes', 'estudies', 'comas', 'bebas',
    'escribas', 'leas', 'hables', 'escuches', 'preguntes', 'respondas',
    'llames', 'pierdas', 'ganes', 'odies', 'ames', 'temas', 'desees',
    'subas', 'bajes', 'corras', 'camines', 'saltes', 'cantes', 'bailes',
    'rías', 'llores', 'despiertes', 'cocines', 'limpies', 'laves',
    'vistas', 'manejes', 'conduzcas', 'viajes', 'compres', 'vendas',
    'pagues', 'cobres', 'ahorres', 'gastes', 'inviertas', 'descanses',
)

# Frases exactas de tuteo que se arreglaron en esta fase: si alguna vuelve,
# el test lo dice por su nombre. No se meten los imperativos sueltos porque
# son homógrafos de la tercera persona ("Usa la conversión" sí es tuteo;
# "el port usa el controlador" no).
FIXED_PHRASES = (
    'Toca un proveedor', 'Toca un botón', 'Conecta un mando',
    'Guarda el diseño', 'Importa un archivo', 'Inclina el teléfono',
    'Elige qué botón', 'Elige tú', 'Busca en las fuentes',
    'Traduce los shaders', 'Límpiala', 'Vuelve a comprobar', 'Vuelve a entrar',
    'Limita la velocidad', 'Oculta el botón', 'Usa la conversión',
    'Libera %1$s', 'revisa el diseño', 'Libéralo',
    'muévelo', 'inténtalo', 'reconstruye su runtime',
)
# NOTA (corrección del padre, 2026-12-04): tres frases salieron de esta
# lista porque NO eran tuteo, sino tercera persona — el texto en inglés lo
# prueba: 'Graba los comandos' (EN "Records..."), 'Limpia la caché'
# (EN "Clears the cache and starts the game...") y 'Amplía la imagen'
# (EN "Upscales the picture..."). Esas tres claves quedaron como estaban
# (en shadercache_rebuild_hint solo cambió "mientras juegas" → "mientras
# juegan", que sí era segunda persona). No volver a meterlas aquí.

# Usted singular: la app habla de ustedes en plural, así que estas tres
# formas también se pasaron a plural (ver NOTAS.md de la Fase 6).
USTED_SINGULAR_PHRASES = (
    'Cambie lo que quiera', 'Instale Turnip', 'apáguela si',
)

# Palabras con acento + enclítico (-la/-lo/-las/-los/-me/-te/-se/-nos)
# que SÍ pueden aparecer: sustantivos y enclíticos de ustedes. En minúscula.
ALLOW_ENCLITICS = {
    'actívenlo', 'apáguenla', 'apáguenlo', 'automáticamente', 'bájenlo',
    'cámbienlo', 'ciérrenlo', 'conéctense', 'configúrenlo', 'descárguenlo',
    'deténganlo', 'ejecútenlo', 'elíjanlo', 'explíquenlo', 'fíjenla',
    'fíjenlo', 'impórtenlo', 'instálenlo', 'inténtenlo', 'intérprete',
    'inícienlo', 'libérenlo', 'límite', 'límpienla', 'manténganlo',
    'muévanlo', 'módulos', 'permítanla', 'pónganlo', 'pórtenlo',
    'próximamente', 'públicamente', 'repórtenlo', 'revísenla', 'revísenlo',
    'súbanla', 'términos', 'título', 'tóquenlo', 'verifíquenla',
}

_ENCLITIC = re.compile(r'\b\w+[áéíóú]\w*(la|lo|las|los|me|te|se|nos)\b', re.I)


def _values_es():
    tree = ET.parse(VALUES_ES)
    return {e.get('name'): ''.join(e.itertext())
            for e in tree.getroot().iter('string')}


def _launcher_es():
    src = LAUNCHER_TEXT.read_text(encoding='utf-8')
    body = re.search(r'\nES = \{(.*?)\n\}\n', src, re.S).group(1)
    return ast.literal_eval('{' + body + '}')


def _find(text, words):
    pat = re.compile(r'\b(' + '|'.join(map(re.escape, words)) + r')\b', re.I)
    return sorted({m.group(0) for m in pat.finditer(text)})


class UstedesStrings(unittest.TestCase):
    """values-es: sin tuteo y sin usted singular."""

    def test_no_second_person_pronouns(self):
        bad = {}
        for key, value in _values_es().items():
            hits = _find(value, PRONOUNS)
            if hits:
                bad[key] = hits
        self.assertEqual(bad, {}, 'pronombres de tú en values-es')

    def test_no_second_person_singular_verbs(self):
        bad = {}
        for key, value in _values_es().items():
            hits = _find(value, VERBS_PRESENT + VERBS_SUBJUNCTIVE)
            if hits:
                bad[key] = hits
        self.assertEqual(bad, {}, 'verbos en segunda persona del singular')

    def test_no_fixed_tuteo_phrases(self):
        bad = {}
        for key, value in _values_es().items():
            hits = [p for p in FIXED_PHRASES if p in value]
            if hits:
                bad[key] = hits
        self.assertEqual(bad, {}, 'frases de tuteo que ya se habían arreglado')

    def test_no_tuteo_enclitics(self):
        bad = {}
        for key, value in _values_es().items():
            hits = {m.group(0).lower() for m in _ENCLITIC.finditer(value)}
            hits -= ALLOW_ENCLITICS
            if hits:
                bad[key] = sorted(hits)
        self.assertEqual(
            bad, {},
            'imperativo con enclítico que no está en la whitelist '
            '(clasifíquenlo antes de agregarlo a ALLOW_ENCLITICS)')

    def test_no_usted_singular(self):
        bad = {}
        for key, value in _values_es().items():
            hits = [p for p in USTED_SINGULAR_PHRASES if p in value]
            if hits:
                bad[key] = hits
        self.assertEqual(bad, {}, 'usted singular: la app habla de ustedes')

    def test_counts_unchanged(self):
        values = _values_es()
        self.assertEqual(len(values), 1570, 'el barrido no agrega ni borra claves')
        self.assertEqual(len(values), len(set(values)), 'sin claves duplicadas')

    def test_launcher_spanish_has_no_tuteo(self):
        bad = {}
        for key, value in _launcher_es().items():
            hits = _find(value, PRONOUNS + VERBS_PRESENT + VERBS_SUBJUNCTIVE)
            if hits:
                bad[key] = hits
        self.assertEqual(bad, {}, 'tuteo en el dict ES del lanzador')


if __name__ == '__main__':
    unittest.main()
