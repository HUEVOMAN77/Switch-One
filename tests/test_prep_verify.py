# Ruta en el repo: tests/test_prep_verify.py
"""Preparación rápida: verificación final, ETA honesto y excepciones aprendidas.

Sin teléfono ni juego: la evidencia son las líneas que el host ya escribe
(frame probe, replay, audren) y el paquete armado en una carpeta temporal.
Lo que esto sostiene: ningún listo a medias ni mudo, ningún ETA inventado,
tex_*/driver seguro aprendidos sin gastar el tope de excepciones, y
FighterZ (que ya trae su trío en la tabla) sin duplicados.
"""
import json
import sys
import tempfile
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO))
from porter import prep_verify, universal  # noqa: E402

TID = '0100A250097F0000'   # FighterZ: su trío tex_* ya vive en la tabla
BLACK = (
    'frame probe 600: crop readback 1280x720 at 0,0 format 44, non-black 0.6%, brightest 255, '
    'alpha min 0 max 255 mean 12, centre rgba 0 0 0 255\n'
    'replay up to present 1200: draws 40210, skipped (no program 12, no target 0, no pipeline 0), '
    'passes 900, clears folded 0, dispatches 0, pipelines 300; presents shown 1180, no image 0, '
    'never drawn 0; uniform updates landed 1\n'
    'audren: rendered 12000 frames, 9000 of them not silent\n')
GOOD = (
    'frame probe 600: crop readback 1280x720 at 0,0 format 44, non-black 87.5%, brightest 255, '
    'alpha min 255 max 255 mean 200, centre rgba 10 20 30 255\n'
    'audren: rendered 12000 frames, 9000 of them not silent\n')


class EtaHonesto(unittest.TestCase):
    def test_sin_tasa_medida_no_hay_eta(self):
        self.assertEqual(prep_verify.eta_text(0, 1000, 60), '')
        self.assertEqual(prep_verify.eta_text(10, 1000, 60), '')      # <5 %
        self.assertEqual(prep_verify.eta_text(500, 1000, 5), '')      # <10 s medidos
        self.assertEqual(prep_verify.eta_text(1000, 1000, 60), '')

    def test_eta_a_la_tasa_medida_redondea_para_arriba(self):
        self.assertIn('~5 min', prep_verify.eta_text(500, 1000, 270))  # quedan 270 s
        self.assertIn('quedan', prep_verify.eta_text(900, 1000, 600))

    def test_eta_con_numeros_no_finitos_no_explota_ni_inventa(self):
        for bad in (float('nan'), float('inf')):
            self.assertEqual(prep_verify.eta_text(500, 1000, bad), '')
            self.assertEqual(prep_verify.eta_text(bad, 1000, 60), '')


class VeredictoDeCorrida(unittest.TestCase):
    def test_escena_negra_con_draws_es_problema_y_audio_ok(self):
        v = prep_verify.run_log_verdict(BLACK)
        self.assertEqual(v['image'], 'problema')
        self.assertEqual(v['audio'], 'ok')
        self.assertEqual(v['alpha'], 'ok')

    def test_corrida_buena(self):
        v = prep_verify.run_log_verdict(GOOD)
        self.assertEqual((v['image'], v['audio']), ('ok', 'ok'))

    def test_sin_registro_no_se_inventa(self):
        v = prep_verify.run_log_verdict('')
        self.assertEqual((v['image'], v['audio']), ('sin-datos', 'sin-datos'))

    def test_alfa_cero_con_rgb_es_problema(self):
        log = GOOD.replace('alpha min 255 max 255', 'alpha min 0 max 0')
        self.assertEqual(prep_verify.run_log_verdict(log)['alpha'], 'problema')


class Aprendizaje(unittest.TestCase):
    def test_tex_trio_aprendido_sin_gastar_el_tope(self):
        new, meta, notes = universal.recovery_from_log('01002B30028F6000', BLACK, [], set())
        self.assertEqual([(a.kind, a.value) for a in new],
                         [('cfg', 'tex_flush_upload=on'), ('cfg', 'tex_dirty_upload=on'),
                          ('cfg', 'tex_cpu_uncached=on')])
        self.assertTrue(all(a.source == 'recovery' for a in new))
        # El tope de la tabla de excepciones sigue intacto: recovery no lo usa.
        self.assertEqual(universal.MAX_EXCEPTION_LINES, 3)
        recorded, seen = universal.parse_recovery('\n'.join(meta + [a.line() for a in new]))
        self.assertEqual(len(recorded), 3)
        rows, env, _, _ = universal.apply_adjustments({}, recorded)
        self.assertEqual(rows['tex_cpu_uncached'], 'on')

    def test_fighterz_no_duplica_su_trio(self):
        existing = universal.exceptions_for(TID)
        self.assertEqual(len(existing), 3)   # el tope, ya gastado por evidencia
        new, _, notes = universal.recovery_from_log(TID, BLACK, [], set(), existing=existing)
        self.assertEqual(new, [])
        self.assertTrue(any('no se duplica' in n for n in notes))

    def test_pantalla_de_carga_no_aprende(self):
        loading = ('frame probe 120: crop readback 1280x720 at 0,0 format 44, non-black 0.0%, '
                   'brightest 0, alpha min 255 max 255 mean 0, centre rgba 0 0 0 255\n')
        new, _, _ = universal.recovery_from_log('01002B30028F6000', loading, [], set())
        self.assertEqual(new, [])

    def test_crash_antes_de_presentar_aprende_driver_seguro(self):
        log = 'driver turnip selected\nCRASH signal 11\n'
        new, meta, _ = universal.recovery_from_log('01002B30028F6000', log, [], set())
        self.assertEqual([(a.kind, a.value) for a in new], [('driver', 'system')])
        recorded, _ = universal.parse_recovery('\n'.join(meta + [a.line() for a in new]))
        _, env, _, _ = universal.apply_adjustments({}, recorded)
        self.assertEqual(env, ['NX2A_DRIVER_AUTO=system'])

    def test_alfa_y_audio_son_nota_no_excepcion(self):
        log = GOOD.replace('alpha min 255 max 255', 'alpha min 0 max 0') + \
            '[RED] audren: no DeviceSink in the command list: the game will have no sound\n'
        new, _, notes = universal.recovery_from_log('01002B30028F6000', log, [], set())
        self.assertEqual(new, [])
        self.assertTrue(any('alfa 1' in n for n in notes))
        self.assertTrue(any('SDK 4' in n for n in notes))


class VerificacionFinal(unittest.TestCase):
    def pack(self, root, env='DM_MOVIE_FAST=1\n', cfg='universal=on\ntex_flush_upload=on\n'):
        pack = Path(root)
        (pack / 'nx2a-data.json').write_text(json.dumps({'title_id': TID}), encoding='utf-8')
        (pack / 'env.txt').write_text(env, encoding='utf-8')
        (pack / 'game.cfg').write_text(cfg, encoding='utf-8')
        return pack

    def test_paquete_sano_lista_con_notas_honestas(self):
        with tempfile.TemporaryDirectory() as t:
            problems, notes = prep_verify.verify_pack(self.pack(t))
            self.assertEqual(problems, [])
            self.assertTrue(any('sin verificar en el teléfono' in n for n in notes))

    def test_bundle_incompleto_no_lista(self):
        with tempfile.TemporaryDirectory() as t:
            report = {'expected': [['a' * 16, 0], ['b' * 16, 0]],
                      'failed': [['b' * 16, 'boom']]}
            problems, _ = prep_verify.verify_pack(self.pack(t), bundle_report=report)
            self.assertTrue(any('incompleto' in p for p in problems))

    def test_mudo_o_driver_contradictorio_no_lista(self):
        with tempfile.TemporaryDirectory() as t:
            problems, _ = prep_verify.verify_pack(
                self.pack(t, env='DM_AUDIO_MUTE=1\nNX2A_DRIVER_AUTO=turnip\nNX2A_DRIVER_AUTO=system\n'))
            self.assertEqual(len(problems), 2)

    def test_excepcion_que_no_llego_a_game_cfg_no_lista(self):
        with tempfile.TemporaryDirectory() as t:
            adj = universal.Adjustment(TID, 'cfg', 'tex_dirty_upload=on', 'evidencia', 'recovery')
            problems, _ = prep_verify.verify_pack(self.pack(t), adjustments=[adj])
            self.assertTrue(any('tex_dirty_upload' in p for p in problems))

    def test_manifiesto_corrupto_no_lista(self):
        with tempfile.TemporaryDirectory() as t:
            pack = self.pack(t)
            (pack / 'nx2a-data.json').write_text('{"title_id": ', encoding='utf-8')
            problems, _ = prep_verify.verify_pack(pack)
            self.assertTrue(any('manifiesto' in p for p in problems))

    def test_bundle_vacio_o_con_fallados_ajenos_no_lista(self):
        with tempfile.TemporaryDirectory() as t:
            for report in ({'expected': [], 'failed': []},
                           {'expected': [['a' * 16, 0]], 'failed': [['b' * 16, 'boom']]},
                           {'expected': [['a' * 16, 0], ['a' * 16, 1]], 'failed': []}):
                problems, _ = prep_verify.verify_pack(self.pack(t), bundle_report=report)
                self.assertTrue(problems, report)

    def test_bundle_al_vuelo_vacio_o_parcial_lista_con_nota(self):
        # Método principal 2026-12-15: el bundle crece con capturas de
        # juego; vacío o parcial marcado on_the_fly es el diseño, no una
        # preparación a medias. Sin la marca, vacío sigue sin listar
        # (test_bundle_vacio_o_con_fallados_ajenos_no_lista).
        with tempfile.TemporaryDirectory() as t:
            for report in ({'schema': 1, 'expected': [], 'failed': [], 'on_the_fly': True},
                           {'schema': 1, 'expected': [['a' * 16, 0], ['b' * 16, 1]],
                            'failed': [['b' * 16, 'boom']], 'on_the_fly': True}):
                problems, notes = prep_verify.verify_pack(self.pack(t), bundle_report=report)
                self.assertEqual(problems, [], report)
                self.assertTrue(any('al vuelo' in n for n in notes), notes)

    def test_cfg_se_compara_por_linea_entera_no_substring(self):
        with tempfile.TemporaryDirectory() as t:
            pack = self.pack(t, cfg='# tex_flush_upload=on\nfps_target=300\n')
            adj = [universal.Adjustment(TID, 'cfg', 'tex_flush_upload=on', 'evidencia', 'recovery'),
                   universal.Adjustment(TID, 'cfg', 'fps_target=30', 'evidencia', 'user')]
            problems, _ = prep_verify.verify_pack(pack, adjustments=adj)
            self.assertEqual(len(problems), 2, problems)

    def test_sdk_ya_presente_no_se_gana_de_nuevo(self):
        # TMNT ya trae sdk en la tabla: ganarlo otra vez duplicaba la línea
        # en universal-recovery.tsv y parse_recovery perdía todo lo aprendido.
        tid = '0100BB8017F24000'
        existing = universal.exceptions_for(tid)
        new, meta, _ = universal.recovery_from_log(
            tid, 'an online SDK (Epic Online Services), not loaded\n', [], set(), existing=existing)
        self.assertEqual(new, [])
        recorded, _ = universal.parse_recovery('\n'.join(meta + [a.line() for a in new]))
        self.assertEqual(recorded, [])

    def test_registro_dice_meta_medida_no_promesa(self):
        text = prep_verify.record_text(TID, [], ['imagen: sin verificar'], elapsed_s=240,
                                       reused=['bundle de la caché compartida'])
        self.assertIn('medida en el teléfono', text)
        self.assertIn('240 s medidos', text)
        self.assertIn('Reutilizado de caché', text)


if __name__ == '__main__':
    unittest.main()
