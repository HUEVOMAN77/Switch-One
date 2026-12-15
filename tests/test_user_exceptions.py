# Ruta en el repo: tests/test_user_exceptions.py
"""Sistema Dual Fase 5: las líneas que el jugador aprueba en la tarjeta de
diagnóstico de KYVREN (propuesta del asistente, regla conocida o su mano).

Lo que se sostiene aquí, sin teléfono ni proveedor: el formato es el de la
tabla de excepciones, el tope de 3 se comparte con la tabla, una línea
mala/duplicada/de otro juego se cae con su motivo sin frenar el paquete,
el archivo se encuentra en el paquete anterior por su manifest y se
escribe de vuelta, y la huella del sello de montaje cambia con las líneas.
La validación de alcance env (settings.tsv) vive en phone_port y la cubre
el registro; aquí no se llama a ningún asistente.
"""
import json
import tempfile
import unittest
from pathlib import Path

from porter import universal

TID = '01002B30028F6000'


def line(kind, value, reason='evidencia de la corrida', tid=TID):
    return f'{tid}\t{kind}\t{value}\t{reason}'


class ParseUserExceptions(unittest.TestCase):
    def test_valid_lines_apply_in_order(self):
        text = '\n'.join([
            '# comentario',
            line('env', 'DM_MOVIE_AUDIO_SLOTS=32'),
            line('cfg', 'fps_target=30'),
            line('sdk', 'online_sdk=1'),
        ])
        adjustments, errors = universal.parse_user_exceptions(text, TID)
        self.assertEqual(errors, [])
        self.assertEqual([a.source for a in adjustments], ['user'] * 3)
        self.assertEqual([a.value for a in adjustments],
                         ['DM_MOVIE_AUDIO_SLOTS=32', 'fps_target=30', 'online_sdk=1'])

    def test_cap_is_shared_with_the_shipped_table(self):
        text = '\n'.join([
            line('env', 'DM_MOVIE_AUDIO_SLOTS=32'),
            line('cfg', 'fps_target=30'),
        ])
        adjustments, errors = universal.parse_user_exceptions(text, TID, already=2)
        self.assertEqual(len(adjustments), 1)
        self.assertEqual(len(errors), 1)
        self.assertIn('already has 3 exception lines', errors[0])
        # Reemplazar un switch que la tabla ya gasta no gasta una cuarta
        # línea: con el tope lleno (FighterZ), el jugador igual puede pisar
        # una de las tres suyas.
        text = line('cfg', 'tex_flush_upload=off')
        adjustments, errors = universal.parse_user_exceptions(
            text, TID, already=3,
            already_keys=[('cfg', 'tex_flush_upload'), ('cfg', 'tex_dirty_upload'),
                          ('cfg', 'tex_cpu_uncached')])
        self.assertEqual(errors, [])
        self.assertEqual([a.value for a in adjustments], ['tex_flush_upload=off'])

    def test_bad_duplicate_and_foreign_lines_drop_with_the_reason(self):
        text = '\n'.join([
            line('env', 'DM_MOVIE_AUDIO_SLOTS=32'),
            line('env', 'DM_MOVIE_AUDIO_SLOTS=16'),          # duplicate switch
            line('cfg', 'title_id=0100000000000000'),        # identity key refused
            line('env', 'DM_X=1', tid='0100000000010000'),   # another game
            'esto no es una línea',
            line('sdk', 'online_sdk=0'),                     # only =1
        ])
        adjustments, errors = universal.parse_user_exceptions(text, TID)
        self.assertEqual([a.value for a in adjustments], ['DM_MOVIE_AUDIO_SLOTS=32'])
        self.assertEqual(len(errors), 5)

    def test_user_line_wins_over_exception_and_profile(self):
        rows = {'fps_target': '60'}
        adjustments = [
            universal.Adjustment(TID, 'cfg', 'fps_target=60', 'perfil', 'profile'),
            universal.Adjustment(TID, 'cfg', 'fps_target=45', 'tabla', 'exception'),
            universal.Adjustment(TID, 'cfg', 'fps_target=30', 'jugador', 'user'),
            universal.Adjustment(TID, 'env', 'DM_MOVIE_FAST=0', 'jugador', 'user'),
        ]
        out, env, notes, sdk = universal.apply_adjustments(rows, adjustments)
        self.assertEqual(out['fps_target'], '30')
        self.assertEqual(env, ['DM_MOVIE_FAST=0'])
        self.assertTrue(any(n.startswith('user:') for n in notes))


class FindAndWriteBack(unittest.TestCase):
    def test_found_in_the_previous_pack_by_manifest(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            pack = root / 'Celeste-data'
            pack.mkdir()
            (pack / 'manifest.json').write_text(
                json.dumps({'title_id': TID, 'name': 'Celeste'}), encoding='utf-8')
            (pack / universal.USER_EXCEPTIONS_FILE).write_text(
                line('env', 'DM_MOVIE_AUDIO_SLOTS=32') + '\n', encoding='utf-8')
            other = root / 'Otro-data'
            other.mkdir()
            (other / 'manifest.json').write_text(
                json.dumps({'title_id': '0100000000010000'}), encoding='utf-8')
            text, found = universal.find_user_exceptions(root, TID)
            self.assertEqual(found, pack)
            self.assertIn('DM_MOVIE_AUDIO_SLOTS=32', text)
            text, found = universal.find_user_exceptions(root, '0100999900000000')
            self.assertEqual((text, found), ('', None))

    def test_text_round_trips_and_fingerprint_moves(self):
        adjustments, errors = universal.parse_user_exceptions(
            line('env', 'DM_MOVIE_AUDIO_SLOTS=32'), TID)
        self.assertEqual(errors, [])
        text = universal.user_exceptions_text(adjustments)
        again, errors = universal.parse_user_exceptions(text, TID)
        self.assertEqual(errors, [])
        self.assertEqual([a.line() for a in again], [a.line() for a in adjustments])
        self.assertNotEqual(universal.user_exceptions_fingerprint(adjustments), '')
        self.assertEqual(universal.user_exceptions_fingerprint([]), '')
        other, _ = universal.parse_user_exceptions(line('cfg', 'fps_target=30'), TID)
        self.assertNotEqual(universal.user_exceptions_fingerprint(adjustments),
                            universal.user_exceptions_fingerprint(other))


class PhonePortWiring(unittest.TestCase):
    def test_phone_port_reads_validates_and_writes_back(self):
        repo = Path(__file__).resolve().parents[1]
        phone_port = (repo / 'porter' / 'phone_port.py').read_text(encoding='utf-8')
        for needle in ('universal.find_user_exceptions(', 'universal.parse_user_exceptions(',
                       "settings_registry.check_env([adj.value], ('profile',)",
                       'universal.user_exceptions_text(self.universal_user)',
                       "'user_fingerprint'"):
            self.assertIn(needle, phone_port)


if __name__ == '__main__':
    unittest.main()
