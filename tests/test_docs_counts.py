# The numbers the docs state in prose about the game catalogue, against the
# checklist they come from (docs/PORT_CHECKLIST.md) and the profiles that make it
# (docs/gen_tables.py): a pull request that adds a game edits its android.tsv and
# runs the generator; this test fails when the prose still states the old numbers.
# It covers what tests/test_docs_tables.py does not: docs/UPSTREAM_PROFILES.md
# states its counts in a sentence (no count: slot, no generator writes it), and
# README.md states its playable numbers in a sentence (with count: slots, which
# the generator fills) above a generated table, so this test reads the sentence
# with the slot markup stripped and still checks its numbers against the
# checklist. Before Fase 7 both drifted silently: no slots, no markers.
import re, sys, unittest
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent

# Paper Mario: The Thousand-Year Door is wip in the checklist but playable in
# practice, so README.md lists it with the other playable games and says so in
# the sentence above the table (README.md, "Juegos 100% funcionales"). The table
# is the playable set plus this one game, and no other wip game.
README_TABLE_EXTRA = '0100ECD018EBE000'


def parse_checklist(text):
    """The checklist's own numbers, counted from its rows: a row is a line that
    starts with '- [', checked when it starts with '- [x]'; the status is the
    third '·' field of a checked row (an unchecked row's third field is its
    version, not a status)."""
    rows = [line for line in text.splitlines() if line.startswith('- [')]
    ported = [r for r in rows if r.startswith('- [x]')]
    states = {}
    for r in ported:
        parts = [p.strip() for p in r.split('·')]
        assert len(parts) >= 3, r
        states[parts[2]] = states.get(parts[2], 0) + 1
    return {
        'total': len(rows),
        'ported': len(ported),
        'unported': len(rows) - len(ported),
        'playable': states.get('playable', 0),
        'wip': states.get('wip', 0),
        'boots': states.get('boots', 0),
        'experimental': states.get('experimental', 0),
    }


def parse_upstream_counts(text):
    """The ported games as docs/UPSTREAM_PROFILES.md states them: the sentence
    'the ported games (73 now: 61 playable, 2 wip, 3 boots, 7 experimental)'."""
    m = re.search(
        r'the ported games \((\d+) now: (\d+) playable, (\d+) wip, '
        r'(\d+) boots, (\d+) experimental\)', text)
    assert m is not None, 'the ported-games sentence is not in UPSTREAM_PROFILES.md'
    total, playable, wip, boots, experimental = (int(g) for g in m.groups())
    return {'ported': total, 'playable': playable, 'wip': wip,
            'boots': boots, 'experimental': experimental}


def parse_readme_prose(text):
    """README.md's sentence above the playable table: '69 de 205 juegos están
    marcados como playable … Los otros 29 portados están en wip, experimental o
    boots … y 107 perfiles todavía no tienen port para Android. La tabla trae
    esos 69 más Paper Mario: The Thousand-Year Door … por eso la tabla tiene
    70 filas.' The numbers sit inside count: slots now, so the markup is
    stripped before the sentence is read; the numbers themselves are what this
    test checks."""
    text = re.sub(r'<!--.*?-->', '', text)
    m = re.search(r'(\d+) de (\d+) juegos\*\* están marcados como `playable`', text)
    assert m is not None, 'the playable sentence is not in README.md'
    playable, total = (int(g) for g in m.groups())
    m = re.search(r'Los otros (\d+) portados están en `wip`, `experimental` o `boots`', text)
    assert m is not None, 'the other-ported sentence is not in README.md'
    others = int(m.group(1))
    m = re.search(r'(\d+) perfiles todavía no tienen port para Android', text)
    assert m is not None, 'the unported sentence is not in README.md'
    unported = int(m.group(1))
    m = re.search(r'la tabla tiene (\d+) filas', text)
    assert m is not None, 'the table-rows sentence is not in README.md'
    table_rows = int(m.group(1))
    return {'playable': playable, 'total': total, 'others': others,
            'unported': unported, 'table_rows': table_rows}


def readme_playable_table(text):
    """The title IDs of README.md's playable table: the rows between the
    'Juegos 100% funcionales' heading and the 'Fuente:' line, each carrying one
    backticked 16-hex title ID."""
    a = text.index('## Juegos 100% funcionales')
    b = text.index('Fuente:', a)
    ids = re.findall(r'^\| .*?`([0-9A-F]{16})`', text[a:b], re.M)
    assert ids, 'no rows in the playable table'
    assert len(ids) == len(set(ids)), 'a title ID repeats in the playable table'
    return ids


class DocsCounts(unittest.TestCase):
    def test_checklist_counts_are_the_profiles(self):
        sys.path.insert(0, str(REPO / 'docs')); import gen_tables
        counted = parse_checklist((REPO / 'docs/PORT_CHECKLIST.md').read_text(encoding='utf-8'))
        values = gen_tables.counts()
        self.assertEqual(counted['ported'], int(values['ported'].split(' / ')[0]))
        self.assertEqual(counted['total'], int(values['ported'].split(' / ')[1]))
        for status in ('playable', 'wip', 'boots', 'experimental'):
            self.assertEqual(counted[status], int(values[status]), status)
        self.assertEqual(counted['playable'] + counted['wip'] + counted['boots']
                         + counted['experimental'], counted['ported'])

    def test_checklist_header_states_its_counts(self):
        checklist = (REPO / 'docs/PORT_CHECKLIST.md').read_text(encoding='utf-8')
        counted = parse_checklist(checklist)
        m = re.search(r'\*\*(\d+) / (\d+) ported\*\*', checklist)
        self.assertIsNotNone(m, 'the count is not in the checklist')
        self.assertEqual((int(m.group(1)), int(m.group(2))),
                         (counted['ported'], counted['total']))

    def test_upstream_profiles_states_the_current_counts(self):
        counted = parse_checklist((REPO / 'docs/PORT_CHECKLIST.md').read_text(encoding='utf-8'))
        stated = parse_upstream_counts((REPO / 'docs/UPSTREAM_PROFILES.md').read_text(encoding='utf-8'))
        for key in ('ported', 'playable', 'wip', 'boots', 'experimental'):
            self.assertEqual(stated[key], counted[key],
                             f'UPSTREAM_PROFILES.md: {key} states {stated[key]}, the checklist has {counted[key]}')
        self.assertEqual(stated['playable'] + stated['wip'] + stated['boots']
                         + stated['experimental'], stated['ported'])

    def test_readme_playable_prose_matches_the_checklist(self):
        counted = parse_checklist((REPO / 'docs/PORT_CHECKLIST.md').read_text(encoding='utf-8'))
        prose = parse_readme_prose((REPO / 'README.md').read_text(encoding='utf-8'))
        self.assertEqual(prose['playable'], counted['playable'], 'playable')
        self.assertEqual(prose['total'], counted['total'], 'total')
        self.assertEqual(prose['others'], counted['wip'] + counted['boots']
                         + counted['experimental'], 'other ported games')
        self.assertEqual(prose['unported'], counted['unported'], 'unported')
        self.assertEqual(prose['playable'] + prose['others'], counted['ported'])
        self.assertEqual(prose['playable'] + prose['others'] + prose['unported'],
                         counted['total'])

    def test_readme_playable_table_is_the_playable_set(self):
        counted = parse_checklist((REPO / 'docs/PORT_CHECKLIST.md').read_text(encoding='utf-8'))
        prose = parse_readme_prose((REPO / 'README.md').read_text(encoding='utf-8'))
        table = readme_playable_table((REPO / 'README.md').read_text(encoding='utf-8'))
        self.assertEqual(len(table), prose['table_rows'], 'the table has the rows the prose claims')
        checklist = (REPO / 'docs/PORT_CHECKLIST.md').read_text(encoding='utf-8')
        playable = set(re.findall(r'- \[x\] .*?`([0-9A-F]{16})` · playable', checklist))
        self.assertEqual(set(table), playable | {README_TABLE_EXTRA},
                         'the table is the playable set plus Paper Mario: The Thousand-Year Door')


if __name__ == '__main__':
    unittest.main()
