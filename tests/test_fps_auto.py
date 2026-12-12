# Automatic FPSLocker on the universal route (KYVREN Sistema Dual, Fase 1):
# the decision (the player's explicit off always wins), the pack's fps_target
# reading, the env row naming the pack's own folder, and the conversion the
# automatic route reuses (porter/fpslocker.py: ALL_FPS rows evaluated for 30
# and 60, MASTER_WRITE bytes as cuts, a config the host cannot apply refused
# whole). No phone result is claimed here: 30 -> 60 on the Nova 10 is Edward's
# run, documented in docs/SISTEMA_DUAL.md.
import struct
import tempfile
import unittest
from pathlib import Path

from porter import fps_auto, fpslocker


class DecideTest(unittest.TestCase):
    def test_universal_is_automatic_when_nothing_was_said(self):
        apply, _ = fps_auto.decide(universal=True, fps60=False, fps_auto=None, pack_target=None)
        self.assertTrue(apply)

    def test_classic_route_is_unchanged(self):
        apply, _ = fps_auto.decide(universal=False, fps60=False, fps_auto=None, pack_target=None)
        self.assertFalse(apply)
        apply, _ = fps_auto.decide(universal=False, fps60=True, fps_auto=None, pack_target=None)
        self.assertTrue(apply)

    def test_explicit_off_always_wins(self):
        for universal in (True, False):
            apply, why = fps_auto.decide(universal=universal, fps60=True, fps_auto=False, pack_target=60)
            self.assertFalse(apply, why)

    def test_pack_off_and_30_win_over_the_automatic_choice(self):
        for target in (0, 30):
            apply, why = fps_auto.decide(universal=True, fps60=False, fps_auto=None, pack_target=target)
            self.assertFalse(apply, why)
            self.assertIn(f'fps_target={target}', why)

    def test_pack_60_and_explicit_ask_apply(self):
        self.assertTrue(fps_auto.decide(True, False, None, 60)[0])
        self.assertTrue(fps_auto.decide(True, True, None, 0)[0])   # asked now beats the old pack row
        self.assertTrue(fps_auto.decide(False, False, True, None)[0])


class PackTargetTest(unittest.TestCase):
    def pack(self, text):
        d = tempfile.mkdtemp()
        if text is not None:
            Path(d, 'settings.txt').write_text(text, encoding='utf-8')
        return Path(d)

    def test_reads_the_players_choice(self):
        self.assertEqual(fps_auto.pack_fps_target(self.pack('overlay=0\nfps_target=0\n')), 0)
        self.assertEqual(fps_auto.pack_fps_target(self.pack('fps_target=30\n')), 30)
        self.assertEqual(fps_auto.pack_fps_target(self.pack('fps_target=60\n')), 60)

    def test_absent_or_unreadable_is_no_choice(self):
        self.assertIsNone(fps_auto.pack_fps_target(self.pack(None)))
        self.assertIsNone(fps_auto.pack_fps_target(self.pack('overlay=0\n')))
        self.assertIsNone(fps_auto.pack_fps_target(self.pack('fps_target=45\n')))
        self.assertIsNone(fps_auto.pack_fps_target(self.pack('fps_target=fast\n')))

    def test_last_row_wins(self):
        self.assertEqual(fps_auto.pack_fps_target(self.pack('fps_target=60\nfps_target=0\n')), 0)


class EnvRowsTest(unittest.TestCase):
    def test_locks_row_names_the_packs_own_folder(self):
        rows = ['DM_FPS_TARGET=60',
                'DM_FPS_LOCKS=/sdcard/Android/data/org.nx2a.t0100/files/fpslock.tsv',
                'DM_PRESENT_INTERVAL=display']
        out = fps_auto.env_rows_for_pack(rows, Path('/ports/Game-data'))
        self.assertEqual(out[1], 'DM_FPS_LOCKS=/ports/Game-data/fpslock.tsv')
        self.assertEqual(out[0], rows[0])
        self.assertEqual(out[2], rows[2])


class BuildIdTest(unittest.TestCase):
    def test_header_build_id(self):
        with tempfile.TemporaryDirectory() as d:
            main = Path(d, 'main')
            head = bytearray(0x50)
            head[:4] = b'NSO0'
            head[0x40:0x50] = bytes.fromhex('0123456789abcdef' * 2)
            main.write_bytes(bytes(head))
            self.assertEqual(fps_auto.main_build_id(main), '0123456789abcdef' * 2)
            self.assertEqual(fps_auto.main_build_id(Path(d, 'missing')), '')
            main.write_bytes(b'not an nso')
            self.assertEqual(fps_auto.main_build_id(main), '')


CONFIG = """
ALL_FPS:
  - type: evaluate_write
    address: [MAIN, 0x1000]
    value_type: float
    value: FRAMETIME_TARGET
  - type: write
    address: [MAIN, 0x2000, 0x10]
    value_type: int32
    value: [1, 1]
MASTER_WRITE:
  - type: bytes
    main_offset: 0x300
    value_type: int32
    value: 60
"""


class ConvertTest(unittest.TestCase):
    def image(self):
        img = bytearray(0x4000)
        struct.pack_into('<i', img, 0x300, 30)
        return bytes(img)

    def test_all_fps_rows_and_master_write_cuts(self):
        tsv, cuts = fpslocker.convert(CONFIG, self.image(), 'ab' * 16, 'test')
        self.assertIn('build\t' + 'ab' * 16, tsv)
        # FRAMETIME_TARGET evaluated for both targets, as the host reads them
        self.assertIn('33.333333333333336', tsv)
        self.assertIn('16.666666666666668', tsv)
        self.assertEqual(len(cuts), 1)
        off, old, new, _why = cuts[0]
        self.assertEqual((off, old, new), (0x300, struct.pack('<i', 30).hex(), struct.pack('<i', 60).hex()))

    def test_config_the_host_cannot_apply_is_refused_whole(self):
        for bad in (
            'ALL_FPS:\n  - type: asm_a64\n    address: [MAIN, 0x1000]\n',
            'DECLARATIONS:\n  - type: variable\nALL_FPS:\n  - type: write\n    address: [MAIN, 0x1000]\n    value_type: int32\n    value: 1\n',
            'ALL_FPS:\n  - type: write\n    address: [HEAP, 0x1000]\n    value_type: int32\n    value: 1\n',
            'ALL_FPS:\n  - type: write\n    address: [MAIN, 0x1000]\n    value_type: refresh_rate\n    value: 60\n',
        ):
            with self.assertRaises(fpslocker.Refused, msg=bad):
                fpslocker.convert(bad, self.image(), 'ab' * 16, 'test')


if __name__ == '__main__':
    unittest.main()
