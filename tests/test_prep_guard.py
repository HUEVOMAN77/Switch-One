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


class CoolPauseTest(unittest.TestCase):
    """Ritmo térmico tras «Ignorar y seguir» (Kimetsu 2026-12-15): la
    preparación espera a que el SoC enfríe en vez de seguir a máxima carga
    hasta que el teléfono se reinicia solo; nunca cancela ni cuelga."""

    def _run(self, temps, max_wait=10.0):
        readings = iter(temps)
        clock = [0.0]
        waited = prep_guard.cool_pause(
            temp_fn=lambda: next(readings, temps[-1]),
            max_wait=max_wait, poll=2.0,
            sleep_fn=lambda s: clock.__setitem__(0, clock[0] + s),
            clock=lambda: clock[0])
        return waited

    def test_frio_no_espera(self):
        self.assertEqual(self._run([50.0]), 0.0)

    def test_sin_medicion_no_espera(self):
        self.assertEqual(self._run([None]), 0.0)

    def test_caliente_espera_a_enfriar(self):
        # 80 -> (poll) 74 -> (poll) 67 <= RESUME_AT: dos esperas de 2 s.
        self.assertEqual(self._run([80.0, 74.0, 67.0]), 4.0)

    def test_si_no_enfria_sigue_tras_el_tope(self):
        self.assertEqual(self._run([90.0] * 20, max_wait=6.0), 6.0)


class ThermalPacerTest(unittest.TestCase):
    def test_frena_y_reanuda_hijos(self):
        import signal as _signal
        temps = iter([85.0, 85.0, 65.0, 65.0])
        sent = []
        pacer = prep_guard.ThermalPacer(
            temp_fn=lambda: next(temps, 65.0), poll=0.01,
            signal_fn=lambda sig: sent.append(sig))
        pacer.start()
        deadline = time.time() + 2
        while _signal.SIGCONT not in sent and time.time() < deadline:
            time.sleep(0.01)
        pacer.stop()
        self.assertEqual(sent[0], _signal.SIGSTOP)
        self.assertIn(_signal.SIGCONT, sent)

    def test_frio_no_frena_nada(self):
        sent = []
        pacer = prep_guard.ThermalPacer(
            temp_fn=lambda: 50.0, poll=0.01,
            signal_fn=lambda sig: sent.append(sig))
        pacer.start()
        time.sleep(0.1)
        pacer.stop()
        self.assertEqual(sent, [])
