"""KYVREN universal recompilation: one method, complete or resumable."""
import json
from pathlib import Path
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from porter import recompiler


class Plan(unittest.TestCase):
    def test_memory_and_heat_bound_the_plan(self):
        self.assertEqual(recompiler.plan_for(4096, 40, app=True), recompiler.Plan(4, 256))
        self.assertEqual(recompiler.plan_for(4096, 70, app=True), recompiler.Plan(2, 128))
        self.assertEqual(recompiler.plan_for(4096, 80, app=True), recompiler.Plan(1, 64))
        self.assertEqual(recompiler.plan_for(1200, 40), recompiler.Plan(1, 64))
        self.assertEqual(recompiler.plan_for(4096, 40, jobs_cap=2), recompiler.Plan(2, 256))

    def test_no_safe_memory_fails_in_spanish(self):
        with self.assertRaisesRegex(ValueError, 'memoria libre'):
            recompiler.plan_for(500, 40)


class Supervisor(unittest.TestCase):
    def test_system_kill_degrades_and_resumes(self):
        seen = []
        def run(plan):
            seen.append(plan)
            if plan.attempt == 1:
                raise RuntimeError('exit code -9')
            return 'ok'
        self.assertEqual(recompiler.run_supervised(run, recompiler.Plan(4, 256)), 'ok')
        self.assertEqual(seen, [recompiler.Plan(4, 256), recompiler.Plan(2, 128, 2)])

    def test_ordinary_error_is_not_retried(self):
        calls = []
        def run(plan):
            calls.append(plan)
            raise RuntimeError('bad shader')
        with self.assertRaisesRegex(RuntimeError, 'bad shader'):
            recompiler.run_supervised(run, recompiler.Plan(2, 128))
        self.assertEqual(len(calls), 1)

    def test_death_after_last_attempt_raises(self):
        def run(plan):
            raise RuntimeError('OutOfMemory')
        with self.assertRaisesRegex(RuntimeError, 'OutOfMemory'):
            recompiler.run_supervised(run, recompiler.Plan(1, 64, 3))


class InventoryAndGate(unittest.TestCase):
    def test_inventory_seals_package_and_captures(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            pkg = root / 'pkg'; pkg.mkdir()
            (pkg / 'a.bin').write_bytes(b'1234')
            cap = root / 'cap'; cap.mkdir()
            (cap / '0123456789abcdef.bin').write_bytes(b'x')
            inv = recompiler.inventory(pkg, cap)
            self.assertEqual(inv['package_files'], 1)
            self.assertEqual(inv['package_bytes'], 4)
            self.assertEqual(inv['captures'], 1)
            self.assertEqual(len(inv['seal']), 64)
            self.assertEqual(inv, recompiler.inventory(pkg, cap))

    def test_manifest_is_atomic_and_named(self):
        with tempfile.TemporaryDirectory() as td:
            data = recompiler.write_manifest(Path(td), 'sealed', count=3)
            saved = json.loads((Path(td) / recompiler.MANIFEST_NAME).read_text())
            self.assertEqual(saved, data)
            self.assertEqual(saved['method'], recompiler.METHOD)

    def test_only_complete_bundle_is_ready(self):
        self.assertEqual(recompiler.verify_complete(10, 10, True), 10)
        for args in ((0, 0, True), (9, 10, False), (10, 10, False)):
            with self.assertRaises(ValueError):
                recompiler.verify_complete(*args)


if __name__ == '__main__':
    unittest.main()
