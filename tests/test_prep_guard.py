# Guarda anti-congelamiento (Kimetsu 2026-12-15): piso de espacio
# vigilado durante la preparación y workers de shaders según calor.
import sys, tempfile, time, unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
from porter import prep_guard


class WorkerCapTest(unittest.TestCase):
    def test_sin_calor_ni_falta_de_memoria_no_recorta(self):
        self.assertEqual(prep_guard.worker_cap(5, 3954, 45.0), 5)
        self.assertEqual(prep_guard.worker_cap(5, None, None), 5)

    def test_calor_recorta(self):
        self.assertEqual(prep_guard.worker_cap(5, 3954, 62.0), 3)
        self.assertEqual(prep_guard.worker_cap(5, 3954, 68.0), 2)
        self.assertEqual(prep_guard.worker_cap(5, 3954, 75.0), 1)
        self.assertEqual(prep_guard.worker_cap(5, 3954, 84.0), 1)

    def test_memoria_baja_recorta_y_nunca_cero(self):
        self.assertEqual(prep_guard.worker_cap(5, 1200, 40.0), 2)
        self.assertEqual(prep_guard.worker_cap(1, 800, 90.0), 1)
        self.assertEqual(prep_guard.worker_cap(0, None, None), 1)


class ThermalTest(unittest.TestCase):
    def test_zonas_en_miligrados_y_bateria_fuera(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            for i, (kind, temp) in enumerate(
                    [('cpu', '72000'), ('battery', '99000'), ('gpu', '61')]):
                zone = root / f'thermal_zone{i}'
                zone.mkdir()
                (zone / 'type').write_text(kind)
                (zone / 'temp').write_text(temp)
            self.assertEqual(prep_guard.thermal_celsius(root), 72.0)

    def test_sin_zonas_es_none(self):
        with tempfile.TemporaryDirectory() as d:
            self.assertIsNone(prep_guard.thermal_celsius(d))


class WatchdogTest(unittest.TestCase):
    def test_cruzar_el_piso_avisa_una_vez(self):
        calls = []
        readings = iter([3 * 2**30, 2**30, 2**30, 2**30])
        guard = prep_guard.DiskWatchdog(
            '.', calls.append, poll=0.01,
            free_fn=lambda _p: next(readings, 2**30))
        guard.start()
        deadline = time.time() + 2
        while not calls and time.time() < deadline:
            time.sleep(0.01)
        guard.stop()
        self.assertEqual(calls, [2**30])

    def test_un_pico_solo_no_frena(self):
        calls = []
        readings = iter([2**30, 3 * 2**30, 3 * 2**30])
        guard = prep_guard.DiskWatchdog(
            '.', calls.append, poll=0.01,
            free_fn=lambda _p: next(readings, 3 * 2**30))
        guard.start()
        time.sleep(0.1)
        guard.stop()
        self.assertEqual(calls, [])

    def test_piso_es_uno_y_medio_gb(self):
        self.assertEqual(prep_guard.FLOOR_FREE_BYTES, 1536 * 2**20)


if __name__ == '__main__':
    unittest.main()
