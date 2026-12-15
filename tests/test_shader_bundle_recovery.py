"""A finished shader bundle is never thrown away by a later stage failure.

FighterZ (2026-12-14): 10,691 of 10,691 shaders translated, a later step of the
stage failed, the universal best-effort handler shipped a shaderless pack, and
the game opened black and exited. The recovery links the whole bundle in, an
incomplete one fails the preparation, and no bundle keeps best-effort meaning.
"""
import json
from pathlib import Path
import sys
import tempfile
import types
import unittest
from unittest import mock

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from porter import phone_port


def fake_products(count, expected, complete):
    mod = types.ModuleType('shader_products')
    mod.check_bundle = lambda bundle, report: (count, expected, complete)
    return mod


class BundleRecovery(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory(prefix='kyvren_bundle_')
        self.addCleanup(self.tmp.cleanup)
        self.aw = Path(self.tmp.name) / 'android'
        self.aw.mkdir(parents=True)
        self.p = phone_port.PhonePort.__new__(phone_port.PhonePort)
        self.p.aw = self.aw
        self.p.dmsv = None

    def write(self, name, report=True):
        (self.aw / name).write_bytes(b'bundle')
        if report:
            (self.aw / (name + '.report.json')).write_text(json.dumps({'schema': 1}))

    def recover(self, count, expected, complete):
        with mock.patch.dict(sys.modules, {'shader_products': fake_products(count, expected, complete)}):
            return self.p._recover_shader_bundle(RuntimeError('stamp failed'))

    def test_whole_partial_bundle_is_linked_in(self):
        self.write('shaders.dmsv.partial')
        self.assertTrue(self.recover(10691, 10691, True))
        self.assertEqual(self.p.dmsv, self.aw / 'shaders.dmsv')
        self.assertTrue((self.aw / 'shaders.dmsv').is_file())
        self.assertTrue((self.aw / 'shaders.dmsv.report.json').is_file())

    def test_whole_swapped_bundle_is_used(self):
        # El bundle ya cambiado entra solo si su recibo dice que es de las
        # entradas de hoy (la clave que _shaders_translated calculó).
        self.write('shaders.dmsv')
        self.p._shader_input_key = 'clave-de-hoy'
        phone_port.product_cache.stamp(
            self.aw / 'shaders.dmsv.key', 'clave-de-hoy', self.aw / 'shaders.dmsv',
            '10 of 10 shaders', complete=True,
            companions=(self.aw / 'shaders.dmsv.report.json',))
        self.assertTrue(self.recover(10, 10, True))
        self.assertEqual(self.p.dmsv, self.aw / 'shaders.dmsv')

    def test_stale_swapped_bundle_is_not_linked_as_ready(self):
        # Sin recibo de las entradas de hoy, el bundle de una preparación
        # anterior no se enlaza como listo: best-effort sigue su camino.
        self.write('shaders.dmsv')
        self.assertFalse(self.recover(10, 10, True))
        self.assertIsNone(self.p.dmsv)

    def test_incomplete_bundle_fails_preparation_in_spanish(self):
        self.write('shaders.dmsv.partial')
        with self.assertRaisesRegex(phone_port.ShaderIncomplete, 'preparación incompleta'):
            self.recover(9, 10, False)

    def test_no_bundle_keeps_best_effort(self):
        self.assertFalse(self.recover(0, 0, False))
        self.assertIsNone(self.p.dmsv)


if __name__ == '__main__':
    unittest.main()
