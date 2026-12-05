# The READMEs' games gallery and counts, the README's playable table, and docs/PORT_CHECKLIST.md's marks and count, are made from the profiles
# (docs/gen_tables.py): a pull request that adds a game edits its android.tsv (and docs/readme_playable_es.tsv for the Spanish note) and runs the script;
# this test fails when the files are not what the profiles make.
import re, subprocess, sys, unittest
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
READMES = ('README.md', 'README.zh.md')


class DocsTables(unittest.TestCase):
    def test_tables_match_the_profiles(self):
        r = subprocess.run([sys.executable, str(REPO / 'docs/gen_tables.py'), '--check'], capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)

    def test_every_readme_image_exists(self):
        sys.path.insert(0, str(REPO / 'nxnative/dm/android/tools')); import android_profile
        for g, p in android_profile.all_profiles():
            if not p or not p.get('readme_image'): continue
            img = p.get('readme_image')
            self.assertTrue((REPO / img).is_file(), img)

    def test_the_counts_are_the_profiles(self):
        sys.path.insert(0, str(REPO / 'docs')); import gen_tables
        checklist = (REPO / 'docs/PORT_CHECKLIST.md').read_text(encoding='utf-8')
        m = re.search(r'\*\*(\d+) / (\d+) ported\*\*', checklist)
        self.assertIsNotNone(m, 'the count is not in the checklist')
        self.assertEqual(gen_tables.counts()['ported'], f'{m.group(1)} / {m.group(2)}')

    def test_the_count_slots_hold_the_counts(self):
        sys.path.insert(0, str(REPO / 'docs')); import gen_tables
        values = gen_tables.counts()
        for name in READMES:
            text = (REPO / name).read_text(encoding='utf-8')
            self.assertEqual(gen_tables.readme_gaps(text, values), [], name)
            for slot in gen_tables.REQUIRED_SLOTS:
                m = re.search(rf'<!-- count:{slot} -->(.*?)<!-- /count -->', text, re.S)
                self.assertIsNotNone(m, f'{name}: the count:{slot} slot')
                self.assertEqual(m.group(1), values[slot], f'{name}: the count:{slot} slot')
            for slot, value in values.items():
                m = re.search(rf'<!-- count:{slot} -->(.*?)<!-- /count -->', text, re.S)
                if m: self.assertEqual(m.group(1), value, f'{name}: the count:{slot} slot')

    def test_the_readme_playable_table_is_generated(self):
        sys.path.insert(0, str(REPO / 'docs')); import gen_tables
        readme = (REPO / 'README.md').read_text(encoding='utf-8')
        self.assertIn(gen_tables.PLAYABLE_BEGIN, readme, 'el README no trae el marcador de la tabla playable')
        self.assertIn(gen_tables.PLAYABLE_END, readme, 'el README no trae el cierre de la tabla playable')
        a = readme.index(gen_tables.PLAYABLE_BEGIN) + len(gen_tables.PLAYABLE_BEGIN)
        b = readme.index(gen_tables.PLAYABLE_END)
        block = readme[a:b].strip('\n')
        checklist = (REPO / 'docs/PORT_CHECKLIST.md').read_text(encoding='utf-8')
        self.assertEqual(block, gen_tables.playable_table(gen_tables.credits(checklist)),
                         'la tabla playable del README no es lo que hacen los perfiles')
        rows = [l for l in block.splitlines() if l.startswith('| ') and '`01' in l]
        self.assertEqual(len(rows), 70, 'la tabla playable no tiene 70 filas')
        ids = [re.search(r'`([0-9A-F]{16})`', l).group(1) for l in rows]
        self.assertIn('0100ECD018EBE000', ids, 'Paper Mario: The Thousand-Year Door falta en la tabla')

    def test_the_playable_notes_cover_the_table(self):
        sys.path.insert(0, str(REPO / 'docs')); import gen_tables
        notes = gen_tables.playable_notes()
        wanted = {r['id'] for r in gen_tables.playable_selection()}
        self.assertEqual(set(notes), wanted,
                         'docs/readme_playable_es.tsv no cubre justo las filas de la tabla')
        for tid, note in notes.items():
            self.assertNotIn('\t', note, f'{tid}: un tab dentro de la nota')
            self.assertEqual(note, note.strip(), f'{tid}: la nota tiene espacios de más')

    def test_the_playable_counts_match_the_table(self):
        sys.path.insert(0, str(REPO / 'docs')); import gen_tables
        values = gen_tables.counts()
        self.assertEqual(values['playable'], '69')
        self.assertEqual(values['total'], '205')
        self.assertEqual(values['playable_rows'], '70')
        self.assertEqual(values['other_ported'], '136')
        self.assertEqual(values['unported'], '0')

    def test_a_page_without_the_slots_is_a_gap(self):
        sys.path.insert(0, str(REPO / 'docs')); import gen_tables
        gaps = gen_tables.readme_gaps('a page with nothing in it', gen_tables.counts())
        self.assertIn('the count:ported slot', gaps)


if __name__ == '__main__':
    unittest.main()
