# Universal aprende de los perfiles (KYVREN Sistema Dual, Fase 2): la
# decisión (el OFF del jugador gana siempre), lo que un perfil enseña
# (parches contados por build presente + reglas MATCH, filas env, constantes
# de comportamiento, online_sdk), la precedencia usuario > excepción >
# perfil > default a través de apply_adjustments, y la huella que invalida
# los módulos en caché del Modo Montaje cuando el perfil cambia. Ningún
# resultado de teléfono se afirma aquí: eso es el guion de
# docs/SISTEMA_DUAL.md.
import json
import tempfile
import unittest
from pathlib import Path

from porter import universal, universal_learn

TID = '0100000000001000'
MAIN = 'a' * 32
SDK = 'b' * 32


def profile(root, game_extra='', android_extra='', patches='', build_main=MAIN):
    d = Path(root) / TID
    d.mkdir(parents=True)
    (d / 'game.tsv').write_text(
        f'title_id\t{TID}\nname\tJuego de prueba\n'
        f'build\tv0\t1.0.0\tmain={build_main}\tsdk={SDK}\n'
        'modules\tmain sdk\nmem_reserve\t0x100000000\n' + game_extra, encoding='utf-8')
    (d / 'android.tsv').write_text(
        'status\tplayable\npackage\torg.example.game\n' + android_extra, encoding='utf-8')
    if patches:
        (d / 'patches.py').write_text(patches, encoding='utf-8')
    return d


PATCHES = f"""
CUTS = {{'{MAIN}': [(0x10, 'aa', 'bb', 'uno'), (0x20, 'cc', 'dd', 'dos')],
        '{'c' * 32}': [(0x30, 'ee', 'ff', 'otro build')]}}
STUBS = {{'{MAIN}': lambda ctx: None}}
MATCH_CUTS = {{'main': [{{'name': 'regla'}}, {{'name': 'otra'}}]}}
MATCH_FRAME_STEP = {{'main': [{{'name': 'paso'}}]}}
"""


class LoadTest(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.mkdtemp()

    def test_learns_patches_rows_and_constants_of_the_present_build(self):
        d = profile(self.root, game_extra='fps_target\t30\npresent_interval\tdisplay\nonline_sdk\t1\n',
                    android_extra='env\tDM_AUDREN_CATCHUP_FRAMES=200\n', patches=PATCHES)
        learned = universal_learn.load(d, TID, {'main': MAIN, 'sdk': SDK})
        self.assertIsNotNone(learned)
        self.assertEqual(learned.patch_count, 3)    # 2 cuts + 1 stub del build presente, no el otro build
        self.assertEqual(learned.match_count, 3)
        self.assertEqual(learned.fps_target, 30)
        values = {(a.kind, a.value) for a in learned.adjustments}
        self.assertIn(('cfg', 'fps_target=30'), values)
        self.assertIn(('cfg', 'present_interval=display'), values)
        self.assertIn(('env', 'DM_AUDREN_CATCHUP_FRAMES=200'), values)
        self.assertIn(('sdk', 'online_sdk=1'), values)
        self.assertIn('aprendí del perfil Juego de prueba', learned.describe())
        self.assertIn('6 parches', learned.describe())

    def test_identity_and_memory_are_not_learned(self):
        d = profile(self.root, game_extra='fps_hold\t1\n')
        learned = universal_learn.load(d, TID, {'main': MAIN})
        keys = {a.key for a in learned.adjustments}
        self.assertNotIn('mem_reserve', keys)
        self.assertNotIn('modules', keys)
        self.assertIn('fps_hold', keys)

    def test_no_profile_changes_nothing(self):
        self.assertIsNone(universal_learn.load(None, TID, {'main': MAIN}))
        self.assertIsNone(universal_learn.load(Path(self.root) / 'nada', TID, {'main': MAIN}))
        applies, why = universal_learn.decide(None, None, None)
        self.assertFalse(applies)
        self.assertIn('sin perfil', why)

    def test_other_build_without_match_teaches_nothing(self):
        d = profile(self.root, game_extra='fps_target\t30\n',
                    patches=f"CUTS = {{'{MAIN}': [(0x10, 'aa', 'bb', 'uno')]}}\n")
        self.assertIsNone(universal_learn.load(d, TID, {'main': 'd' * 32}))

    def test_other_build_with_match_rules_still_learns(self):
        d = profile(self.root, patches="MATCH_CUTS = {'main': [{'name': 'regla'}]}\n")
        learned = universal_learn.load(d, TID, {'main': 'd' * 32})
        self.assertIsNotNone(learned)
        self.assertEqual(learned.match_count, 1)
        self.assertEqual(learned.patch_count, 0)

    def test_profile_of_another_title_teaches_nothing(self):
        d = profile(self.root)
        (d / 'game.tsv').write_text((d / 'game.tsv').read_text().replace(TID, '0100000000002000'))
        self.assertIsNone(universal_learn.load(d, TID, {'main': MAIN}))

    def test_broken_patches_count_zero_and_do_not_raise(self):
        d = profile(self.root, patches='CUTS = {roto\n')
        learned = universal_learn.load(d, TID, {'main': MAIN})
        self.assertEqual((learned.patch_count, learned.match_count), (0, 0))


class DecideTest(unittest.TestCase):
    def setUp(self):
        self.learned = universal_learn.load(
            profile(tempfile.mkdtemp(), patches=PATCHES), TID, {'main': MAIN})

    def test_default_on_with_a_profile(self):
        applies, why = universal_learn.decide(None, None, self.learned)
        self.assertTrue(applies)
        self.assertIn('aprendí del perfil', why)

    def test_explicit_off_always_wins(self):
        for choice, pack in ((False, None), (False, True), (None, False)):
            applies, why = universal_learn.decide(choice, pack, self.learned)
            self.assertFalse(applies, why)

    def test_asking_by_name_beats_the_pack_off(self):
        applies, _ = universal_learn.decide(True, False, self.learned)
        self.assertTrue(applies)


class PrecedenceTest(unittest.TestCase):
    """usuario > excepción > perfil > default, por apply_adjustments: lo
    aprendido va primero y la excepción de una línea después gana."""

    def setUp(self):
        d = profile(tempfile.mkdtemp(),
                    game_extra='fps_target\t30\n',
                    android_extra='env\tDM_AUDREN_CATCHUP_FRAMES=200\n')
        self.learned = universal_learn.load(d, TID, {'main': MAIN})

    def test_exception_beats_profile(self):
        exception = universal.parse_adjustments(
            f'{TID}\tenv\tDM_AUDREN_CATCHUP_FRAMES=0\tprobado en universal\n'
            f'{TID}\tcfg\tfps_target=0\tprobado en universal\n', 'exception')
        rows, env, notes, _ = universal.apply_adjustments(
            {'fps_target': '60'}, list(self.learned.adjustments) + exception)
        self.assertEqual(rows['fps_target'], '0')          # excepción sobre perfil
        self.assertEqual(env, ['DM_AUDREN_CATCHUP_FRAMES=0'])
        self.assertTrue(any('perfil' in n for n in notes))  # nada silencioso

    def test_profile_beats_the_universal_default(self):
        rows, env, _, _ = universal.apply_adjustments({}, list(self.learned.adjustments))
        self.assertEqual(rows['fps_target'], '30')
        self.assertEqual(env, ['DM_AUDREN_CATCHUP_FRAMES=200'])


class PackChoiceTest(unittest.TestCase):
    def test_reads_the_players_off_by_manifest(self):
        root = Path(tempfile.mkdtemp())
        pack = root / 'Juego-data'
        pack.mkdir()
        (pack / 'manifest.json').write_text(json.dumps({'title_id': TID}), encoding='utf-8')
        (pack / 'settings.txt').write_text('fps_target=0\nuniversal_learn=0\n', encoding='utf-8')
        self.assertIs(universal_learn.find_pack_choice(root, TID), False)
        self.assertIsNone(universal_learn.find_pack_choice(root, '0100000000009999'))
        (pack / 'settings.txt').write_text('universal_learn=1\n', encoding='utf-8')
        self.assertIs(universal_learn.find_pack_choice(root, TID), True)
        (pack / 'settings.txt').write_text('universal_learn=quizas\n', encoding='utf-8')
        self.assertIsNone(universal_learn.find_pack_choice(root, TID))


class StampTest(unittest.TestCase):
    def test_fingerprint_changes_with_the_profile_and_invalidates(self):
        root = tempfile.mkdtemp()
        d = profile(root, patches=PATCHES)
        before = universal_learn.load(d, TID, {'main': MAIN})
        stamp = {'learn_fingerprint': universal_learn.stamp_fingerprint(before, True)}
        (d / 'patches.py').write_text(PATCHES + "\n# un parche más\n", encoding='utf-8')
        after = universal_learn.load(d, TID, {'main': MAIN})
        self.assertNotEqual(stamp['learn_fingerprint'],
                            universal_learn.stamp_fingerprint(after, True))
        # Apagarlo también invalida: los módulos en caché llevan los parches.
        self.assertEqual(universal_learn.stamp_fingerprint(after, False), '')
        self.assertNotEqual(stamp['learn_fingerprint'], '')
        # Sin perfil, la huella es la de un sello viejo sin la clave: nada cambia.
        self.assertEqual(universal_learn.stamp_fingerprint(None, False),
                         {}.get('learn_fingerprint', ''))


class SysdataTest(unittest.TestCase):
    """Fase 4: las fuentes del sistema salen del firmware propio; sin
    firmware no se extrae nada y ningún caso se inventa."""

    def test_profile_sysdata_is_learned_and_validated(self):
        root = tempfile.mkdtemp()
        d = profile(root, android_extra=(
            'sysdata\t0100000000000811 0100000000000810 0100000000000811\n'
            'sysdata\tno-es-un-titulo 123\n'))
        learned = universal_learn.load(d, TID, {'main': MAIN})
        self.assertEqual(learned.sysdata, (0x0100000000000811, 0x0100000000000810))
        self.assertIn('2 datos del sistema', learned.describe())

    def test_known_cases_only_with_firmware(self):
        link = '01006BB00C6F0000'
        self.assertEqual(len(universal_learn.KNOWN_SYSDATA[link]), 5)
        self.assertEqual(universal_learn.sysdata_wanted(link, None, False, False), ())
        self.assertEqual(universal_learn.sysdata_wanted(link.lower(), None, False, True),
                         universal_learn.KNOWN_SYSDATA[link])
        # Un juego sin evidencia en el repo no pide nada, ni con firmware.
        self.assertEqual(universal_learn.sysdata_wanted(TID, None, False, True), ())

    def test_learned_profile_beats_the_known_table(self):
        root = tempfile.mkdtemp()
        d = profile(root, android_extra='sysdata\t0100000000000802\n')
        learned = universal_learn.load(d, TID, {'main': MAIN})
        self.assertEqual(universal_learn.sysdata_wanted(TID, learned, True, True),
                         (0x0100000000000802,))
        # Apagado el aprendizaje, el perfil no enseña; sin caso conocido, nada.
        self.assertEqual(universal_learn.sysdata_wanted(TID, learned, False, True), ())

    def test_stamp_invalidates_when_firmware_appears_or_goes(self):
        wanted = universal_learn.KNOWN_SYSDATA['01006B601380E000']
        old = {'sysdata': False}                      # sello anterior a la Fase 4
        self.assertTrue(universal_learn.sysdata_stamp_matches(old, ()))
        self.assertFalse(universal_learn.sysdata_stamp_matches(old, wanted))
        new = {'sysdata': True, 'sysdata_ids': [f'{t:016x}' for t in wanted]}
        self.assertTrue(universal_learn.sysdata_stamp_matches(new, wanted))
        self.assertFalse(universal_learn.sysdata_stamp_matches(new, ()))


if __name__ == '__main__':
    unittest.main()


class MissingMainPatchWarningTest(unittest.TestCase):
    # Ori base 1.0.0: el perfil registra la actualización y sus stubs son
    # para ese main; la base trae otro main y ningún arreglo se aplica.
    def setUp(self):
        self.root = tempfile.mkdtemp()
        self.build_only = f"STUBS = {{'{MAIN}': lambda ctx: None}}\n"

    def test_other_main_with_build_patches_warns_in_spanish(self):
        d = profile(self.root, patches=self.build_only)
        warning = universal_learn.missing_main_patch_warning(
            d, TID, {'main': 'd' * 32, 'sdk': SDK})
        self.assertIsNotNone(warning)
        self.assertIn('no es la probada (1.0.0)', warning)
        self.assertIn('misma carpeta', warning)
        self.assertIn('asocia sola', warning)

    def test_present_main_match_rules_and_no_patches_do_not_warn(self):
        d = profile(self.root, patches=self.build_only)
        self.assertIsNone(universal_learn.missing_main_patch_warning(
            d, TID, {'main': MAIN, 'sdk': SDK}))
        # Con MATCH_* el matcher verifica huellas y puede aplicar igual.
        d_match = profile(tempfile.mkdtemp(), patches=PATCHES)
        self.assertIsNone(universal_learn.missing_main_patch_warning(
            d_match, TID, {'main': 'd' * 32, 'sdk': SDK}))
        d_none = profile(tempfile.mkdtemp())
        self.assertIsNone(universal_learn.missing_main_patch_warning(
            d_none, TID, {'main': 'd' * 32}))
