"""Modo Montaje Fase 7: porter/universal_compat.tsv distinguishes how rom
was served -- 'package' (classic extracted pack) or 'mount' (read from the
original dump) -- so a mount run is recorded as its own evidence. The
shipped table still has no rows: no game has run on a phone yet, in either
mode, and no row is invented here (the rows below are synthetic parser
fixtures, never shipped)."""
import unittest

from porter.universal import COMPAT_COLUMNS, compat_rows, parse_compat

ROW = ('0100ABCD12340000\tJuego Sintético\t1.0.0\tTeléfono Sintético\tsystem\t{mode}\t'
       'playable\t60\tyes\tnone\t-\t2026-12-12\tsynthetic parser fixture')


class UniversalCompatMode(unittest.TestCase):
    def test_shipped_table_has_no_rows_yet(self):
        self.assertEqual(compat_rows(), [])
        self.assertIn('mode', COMPAT_COLUMNS)

    def test_package_and_mount_rows_coexist_for_one_game_and_phone(self):
        rows = parse_compat(ROW.format(mode='package') + '\n' + ROW.format(mode='mount'))
        self.assertEqual([r['mode'] for r in rows], ['package', 'mount'])

    def test_duplicate_same_mode_is_refused(self):
        with self.assertRaisesRegex(ValueError, 'already has a row'):
            parse_compat(ROW.format(mode='mount') + '\n' + ROW.format(mode='mount'))

    def test_unknown_mode_is_refused(self):
        with self.assertRaisesRegex(ValueError, 'mode'):
            parse_compat(ROW.format(mode='streamed'))

    def test_a_row_without_the_mode_column_is_refused(self):
        old = ROW.format(mode='mount').replace('\tmount', '')
        with self.assertRaisesRegex(ValueError, 'tab-separated fields'):
            parse_compat(old)


if __name__ == '__main__':
    unittest.main()
