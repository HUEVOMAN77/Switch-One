# Congelamiento Kimetsu ~50% con 29 GB libres (2026-12-15): no era espacio.
# 1) shader_plan se llamaba a sí mismo (recursión infinita) en vez de memory.plan, y había
#    perdido el tope --jobs; en la app los workers quedan en 4 como máximo.
# 2) La sonda UE4 releía el .ucas entero en cada llamada, sin caché de bloques ni progreso.
# 3) io_archive acumulaba todos los shaders en RAM y el join final los duplicaba.
# 4) Host/contenedor corrían con jobs=8 en el teléfono.
import io, os, struct, sys, tempfile, types, unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
sys.path.insert(0, str(Path(__file__).resolve().parent))
from porter import phone_port            # noqa: E402
from porter.upstream import uepak        # noqa: E402
from test_kimetsu_ue_universal import write_toc   # noqa: E402


def port(jobs=8, app=True, low_mem=False):
    p = phone_port.PhonePort.__new__(phone_port.PhonePort)
    p.o = types.SimpleNamespace(jobs=jobs, app=app, low_mem=low_mem)
    return p


class ShaderPlanTest(unittest.TestCase):
    def test_no_recursion_and_memory_plan(self):
        with mock.patch.object(phone_port.prep_guard, 'thermal_celsius', return_value=None):
            start, cap, batch = port().shader_plan(3954)   # memoria del log de Edward
        self.assertEqual(batch, 256)
        self.assertGreaterEqual(start, 1)
        self.assertLessEqual(start, cap)

    def test_app_cap_four_and_jobs_cap_restored(self):
        with mock.patch.object(phone_port.prep_guard, 'thermal_celsius', return_value=None):
            # mucha memoria: el plan daría un worker por núcleo; en la app, 4
            self.assertLessEqual(port(jobs=8, app=True).shader_plan(60000)[1], 4)
            # --jobs vuelve a ser techo
            self.assertLessEqual(port(jobs=2, app=True).shader_plan(60000)[1], 2)
            self.assertLessEqual(port(jobs=2, app=False).shader_plan(60000)[1], 2)

    def test_thermal_still_cuts(self):
        with mock.patch.object(phone_port.prep_guard, 'thermal_celsius', return_value=80.0):
            start, cap, _ = port().shader_plan(60000)
        self.assertEqual((start, cap), (1, 1))

    def test_app_jobs_host_container(self):
        self.assertEqual(phone_port.app_jobs(8, True), 4)
        self.assertEqual(phone_port.app_jobs(8, False), 8)
        self.assertEqual(phone_port.app_jobs(0, True), 4)
        self.assertEqual(phone_port.app_jobs(2, True), 2)
        self.assertEqual(port(jobs=8, app=True).effective_jobs(), 4)
        self.assertEqual(port(jobs=8, app=False).effective_jobs(), 8)

    def test_translation_workers_app_cap(self):
        p = port(jobs=8, app=True)
        with mock.patch.object(phone_port.memory, 'available_mb', return_value=60000), \
             mock.patch.object(phone_port.prep_guard, 'thermal_celsius', return_value=None):
            n, _ = p.translation_workers()
        self.assertLessEqual(n, 4)


class UeProbeMemoTest(unittest.TestCase):
    def setUp(self):
        uepak._LIBRARY_MEMO.clear()
        uepak._MEMO_DISK_LOADED = False

    def test_probe_memoized_between_calls(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td); toc_path = write_toc(root)
            calls = []
            orig = uepak.Toc._chunk_prefix
            def counting(self, i, n=4):
                calls.append(i); return orig(self, i, n)
            with mock.patch.object(uepak.Toc, '_chunk_prefix', counting):
                self.assertEqual(uepak.Toc(str(toc_path)).shader_library_chunks(), [0])
                first = len(calls)
                self.assertGreater(first, 0)
                # segunda llamada (otro Toc, como job/build_sources): sin releer el .ucas
                self.assertEqual(uepak.Toc(str(toc_path)).shader_library_chunks(), [0])
                self.assertEqual(uepak.io_shader_tocs(str(root)), [str(toc_path)])
                self.assertEqual(len(calls), first)

    def test_probe_progress_and_disk_memo(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td); toc_path = write_toc(root)
            cache = root / 'ue_probe_cache.json'
            seen = []
            with mock.patch.dict(os.environ, {'KYVREN_UE_PROBE_CACHE': str(cache)}):
                out = uepak.io_shader_tocs(str(root), progress=lambda s, d, t: seen.append((s, d, t)))
                self.assertEqual(out, [str(toc_path)])
                self.assertTrue(cache.is_file())
                self.assertTrue(seen and seen[-1][1] == seen[-1][2])   # llega al total
                # proceso nuevo: memo en memoria vacía, la de disco responde sin sondear
                uepak._LIBRARY_MEMO.clear(); uepak._MEMO_DISK_LOADED = False
                with mock.patch.object(uepak.Toc, '_chunk_prefix',
                                       side_effect=AssertionError('no debe releer el .ucas')):
                    self.assertEqual(uepak.io_shader_tocs(str(root)), [str(toc_path)])


class IoArchiveStreamingTest(unittest.TestCase):
    def setUp(self):
        uepak._LIBRARY_MEMO.clear()
        uepak._MEMO_DISK_LOADED = False

    def test_streaming_matches_bytes_and_reports_groups(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td); toc_path = write_toc(root)
            toc = uepak.Toc(str(toc_path))
            progress = []
            buf = io.BytesIO()
            n = uepak.io_archive_to(toc, 0, None, buf,
                                    progress=lambda d, t: progress.append((d, t)))
            self.assertEqual(n, 1)
            self.assertEqual(buf.getvalue(), uepak.io_archive(toc, 0, decode=None))
            a = uepak.archive(buf.getvalue())
            off, size, raw, fr = a['shaders'][0]
            self.assertEqual(buf.getvalue()[a['code'] + off:a['code'] + off + size][:4], b'LSLG')
            self.assertEqual(progress[-1], (1, 1))

    def test_job_writes_archive_and_progress(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td); write_toc(root)
            (root / 'main').write_bytes(b'\0' * 8192)
            seen = []
            listing, recs = uepak.job(str(root), str(root / 'main'), str(root / 'work'),
                                      progress=lambda s, d, t: seen.append(s))
            self.assertEqual(recs, 0)
            self.assertEqual(len(listing), 1)
            self.assertEqual(listing[0]['shaders'], 1)
            self.assertTrue(any('buscando shaders Unreal' in s for s in seen))
            self.assertTrue(any('decodificando shaders Unreal' in s for s in seen))
            dest = root / 'work' / 'archives' / listing[0]['name']
            self.assertTrue(dest.is_file())
            self.assertFalse(Path(str(dest) + '.partial').exists())


if __name__ == '__main__':
    unittest.main()
