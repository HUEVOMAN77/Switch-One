#!/usr/bin/env python3
"""The parts of the READMEs and docs/PORT_CHECKLIST.md that come from the game profiles, made from them (pull requests that add a game edit only its profile):
  README.md / README.zh.md, the games gallery: the table of games, one cell for each profile whose android.tsv has readme_* rows (readme_image, readme_tag,
                    readme_note; readme_name when the table names the game otherwise than game.tsv), in name order, two to a row. A cell shows the name and
                    its facts; the picture is not shown (the screenshot still decides which games the gallery lists).
  README.md, the playable table ("Juegos 100% funcionales"): one row per profile with status playable, plus Paper Mario: The Thousand-Year Door (wip
                    upstream, but it plays through), in name order, with the Spanish headers. The name, the version and the fps come from the profile; the
                    Spanish note comes from docs/readme_playable_es.tsv (the profiles carry no Spanish); the credit ("por @handle") comes from
                    docs/PORT_CHECKLIST.md, the same credits the list keeps.
  README.md / README.zh.md, the counts: the numbers in the table at the top of the page (the ports and their states, the games in the gallery). Each one is a slot
                    (<!-- count:ported --> … <!-- /count -->) in the page's own table; the words around it are the page's own, the numbers are made here.
                    The README.md intro above the playable table slots its own numbers the same way (playable, total, other_ported, unported, playable_rows).
  README.md, the universal compatibility table ("Jugar sin portear"): one row per game actually run without a profile, from porter/universal_compat.tsv
                    (porter.universal.compat_rows checks every row). The list starts empty and the table says so until a real phone run fills it; no row is
                    ever written by hand in the README.
  docs/PORT_CHECKLIST.md: the list of the games the porter knows: a row for every profile in the tree, checked when the profile has an android.tsv, and the count with it.
                    The list was written by hand and drifted from the tree (the profiles grew: upstream's synced in bulk, ports added), so it is made from the profiles now.
    python docs/gen_tables.py           write the files
    python docs/gen_tables.py --check   exit 1 when a file is not what the profiles make (tests/test_docs_tables.py runs it)
"""
import json, re, subprocess, sys, textwrap
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO / 'nxnative/dm/android/tools'))
import android_profile   # noqa: E402

BEGIN = '<!-- games table: made by docs/gen_tables.py from the readme_* rows of each android.tsv; edit those, not this table -->'
END = '<!-- end of the games table -->'

PLAYABLE_BEGIN = '<!-- playable table: made by docs/gen_tables.py from the profiles and docs/readme_playable_es.tsv; edit those, not this table -->'
PLAYABLE_END = '<!-- end of the playable table -->'
PLAYABLE_NOTES = REPO / 'docs/readme_playable_es.tsv'

UNIVERSAL_BEGIN = '<!-- universal compat table: made by docs/gen_tables.py from porter/universal_compat.tsv; edit that, not this table -->'
UNIVERSAL_END = '<!-- end of the universal compat table -->'

# Paper Mario: The Thousand-Year Door is wip upstream (the lighting flickers) but it plays through, so the README lists it with the playable games; the intro above the table says so.
PLAYABLE_EXTRA = ('0100ECD018EBE000',)

# The readme_note's own version word, and the fps of its fps segment.
VERSION_WORD = re.compile(r'^(update|base game|version)\s+(\S+)')
FPS_SEG = re.compile(r'^(\d+)\s+fps\b')
# A `tested` row starts with the build that was tested (vNNNNN): v0 is the base game, any other build is an update.
TESTED_BUILD = re.compile(r'^v(\d+)\b')
VERSION_PREFIX = {'update': 'actualización', 'base game': 'juego base', 'version': 'versión'}

# The counts in the READMEs' own tables: the number is made from the profiles, the words around it are the page's own.
COUNT_SLOT = re.compile(r'(<!-- count:([a-z_]+) -->)(.*?)(<!-- /count -->)', re.S)

# The slots every README must carry; the other numbers are filled where a page shows them.
REQUIRED_SLOTS = ('ported',)

GH_REPO = 'zFitness/nx2androidX'
CREDITS_CACHE = REPO / '.cache' / 'gen_tables_credits.json'
HANDLE = re.compile(r'^[A-Za-z0-9][\w-]*$')

# The games with an official Android release of their own: there is nothing to port here. The tree holds a few of them (upstream brought the profile up on the Mac),
# and the list says so, so a player does not read "no port" as "the game is missing on Android".
ON_ANDROID = (
    'Unpacking', 'Balatro', 'Raging Loop', 'Baba Is You', 'BALL x PIT', 'Blasphemous',
    'FINAL FANTASY CRYSTAL CHRONICLES Remastered Edition', 'Ghost Trick: Phantom Detective',
    'Sea of Stars', 'Stardew Valley', 'Absolum',
)
ON_ANDROID_LOWER = {name.strip().lower() for name in ON_ANDROID}


def cells():
    """The gallery's cells: one per profile that has a screenshot in the repository, in name order. The cell shows
    the name and its facts only — the page carries no game pictures; the screenshot still decides who is listed."""
    out = []
    for g, p in android_profile.all_profiles():
        if not p or not p.get('readme_tag'): continue
        img = p.get('readme_image')
        if not img or not (REPO / img).is_file(): continue   # membership: the gallery lists the games a screenshot exists for, though the page shows none
        name = p.get('readme_name') or g.get('name', g.id)
        out.append((name, f"{name}<br><sub>`{p.get('readme_tag')}` · {p.get('readme_note')}</sub>"))
    out.sort(key=lambda c: c[0].casefold())
    return [c for _, c in out]


def readme_table():
    cs = cells(); rows = ['| | |', '|:---:|:---:|']
    for i in range(0, len(cs), 2):
        pair = cs[i:i + 2]
        rows.append('| ' + ' | '.join(pair) + (' |' if len(pair) == 2 else ' | |'))
    return '\n'.join(rows)


# ---- README.md, the playable table ("Juegos 100% funcionales") ----


def playable_notes():
    """The Spanish notes of the README's playable table, by title ID (docs/readme_playable_es.tsv). A row is the title ID and the note, exactly as it
    stands in the Notas column before " · por @handle"; a game with no note is the bare title ID, with no tab after it. The profiles carry no Spanish,
    so this file is the Spanish source of truth for the notes (tests/test_docs_tables.py checks it covers exactly the table's rows)."""
    out = {}
    for line in PLAYABLE_NOTES.read_text(encoding='utf-8').splitlines():
        if not line or line.startswith('#'): continue
        parts = line.split('\t', 1)
        if len(parts) == 2 and '\t' in parts[1]:
            raise ValueError(f'{PLAYABLE_NOTES.name}: a tab inside the note of {parts[0]}')
        tid, note = parts[0], parts[1] if len(parts) == 2 else ''
        if tid in out: raise ValueError(f'{PLAYABLE_NOTES.name}: {tid} twice')
        out[tid] = note
    return out


def playable_version(g, p):
    """The version cell, in Spanish. The readme_note's own version word decides (update/base game/version); when the row has no readme_note, the note
    is `tested` and its build id says whether the newest build is the base game (v0) or an update. A readme_note without a version word means the
    version is not shown (—): the game.tsv build is not used there, so a game whose note never names a version shows — even when it has builds."""
    note = p.get('readme_note') if p else ''
    if note:
        m = VERSION_WORD.match(note.strip())
        return f"{VERSION_PREFIX[m.group(1)]} {m.group(2)}" if m else '—'
    tested = p.tested if p else ''
    m = TESTED_BUILD.match(tested.strip())
    v = version_of(g)
    if m and v:
        return f"{'juego base' if m.group(1) == '0' else 'actualización'} {v}"
    return '—'


def playable_fps(note):
    """The fps cell: the first "NN fps" of the note (readme_note, or `tested` when there is none), or — when the note names no frame rate. Anything
    after the number (", held", "(30 on Switch)", "in the opening scene") is not the fps: it belongs to the Spanish note, in docs/readme_playable_es.tsv."""
    for seg in (note or '').split('·'):
        m = FPS_SEG.match(seg.strip())
        if m: return f"{m.group(1)} fps"
    return '—'


def playable_selection():
    """The rows of the README's playable table: every profile with status playable, plus PLAYABLE_EXTRA, in name order. Each row carries what the
    profiles say (name, version, fps); the Spanish note and the credit come from elsewhere (playable_notes, the checklist's credits)."""
    out = []
    for g, p in android_profile.all_profiles():
        if not p or (p.status != 'playable' and g.id not in PLAYABLE_EXTRA): continue
        note = (p.get('readme_note') if p else '') or (p.tested if p else '')
        out.append({
            'id': g.id,
            'name': (p.get('readme_name') if p else '') or g.get('name', g.id),
            'version': playable_version(g, p),
            'fps': playable_fps(note),
        })
    out.sort(key=lambda r: (r['name'].casefold(), r['id']))
    return out


def playable_table(known, notes=None):
    """The README's playable table, in Spanish: one row per selected profile, the Spanish note from docs/readme_playable_es.tsv, the credit from the
    checklist ("por @handle"). A row whose credit is unknown yet (a new port, before its commit is resolved) shows no credit rather than a wrong one."""
    if notes is None: notes = playable_notes()
    lines = ['| Juego | Title ID | Versión | FPS | Notas |', '|---|---|---|---|---|']
    for r in playable_selection():
        note = notes.get(r['id'], '')
        cell = (note + ' · ' if note else '') + (f"por {known[r['id']]}" if r['id'] in known else '')
        lines.append(f"| {r['name']} | `{r['id']}` | {r['version']} | {r['fps']} | {cell} |")
    return '\n'.join(lines)


# ---- README.md, the universal compatibility table ("Jugar sin portear", Fase 6) ----

UNIVERSAL_STATUS_ES = {'playable': 'jugable', 'boots': 'llega al menú', 'black': 'pantalla negra', 'closed': 'se cierra'}
UNIVERSAL_ROUTE_ES = {'yes': 'sí', 'no': 'no', 'untested': 'sin probar', 'none': 'no trae'}
UNIVERSAL_DRIVER_ES = {'system': 'sistema', 'turnip': 'Turnip'}


def universal_compat_table(rows=None):
    """The README's universal compatibility table, in Spanish, from porter/universal_compat.tsv: a game appears only
    when a real run without a profile was recorded there (phone, driver, fps, sound, movie). Empty is stated as
    empty: the beta promises no game until this table has a row for it."""
    if rows is None:
        sys.path.insert(0, str(REPO))
        from porter import universal
        rows = universal.compat_rows()
    if not rows:
        return ('_Todavía ningún juego probado sin perfil en un teléfono: la lista está vacía a propósito y se '
                'llena solo con corridas reales, con su teléfono, su controlador y sus fps._')
    def cell(v): return str(v).replace('|', '\\|').replace('\n', ' ')
    lines = ['| Juego | Versión | Teléfono | Controlador | Estado | FPS | Sonido | Película | Fecha | Notas |',
             '|---|---|---|---|---|---|---|---|---|---|']
    for r in sorted(rows, key=lambda r: (r['name'].casefold(), r['device'].casefold())):
        lines.append('| ' + ' | '.join(cell(x) for x in (
            r['name'], r['version'], r['device'], UNIVERSAL_DRIVER_ES[r['driver']],
            UNIVERSAL_STATUS_ES[r['status']], r['fps'] if r['fps'] != '-' else '—',
            UNIVERSAL_ROUTE_ES[r['sound']], UNIVERSAL_ROUTE_ES[r['movie']], r['date'], r['notes'])) + ' |')
    return '\n'.join(lines)


def counts():
    """The numbers the READMEs show: the ports and their states, and the games with a screenshot."""
    rs = rows()
    ported = [r for r in rs if r['status']]
    states = {}
    for r in ported:
        states[r['status']] = states.get(r['status'], 0) + 1
    out = {'ported': f"{len(ported)} / {len(rs)}", 'gallery': str(len(cells())),
           'total': str(len(rs)),
           'other_ported': str(len(ported) - states.get('playable', 0)),
           'unported': str(len(rs) - len(ported)),
           'playable_rows': str(len(playable_selection()))}
    out.update({s: str(n) for s, n in sorted(states.items())})
    return out


def fill_counts(text, values):
    """The numbers in the slots: the ones the profiles make, the rest left as they are."""
    return COUNT_SLOT.sub(lambda m: m.group(1) + values.get(m.group(2), m.group(3)) + m.group(4), text)


def readme_gaps(text, values):
    """What a README still lacks: a slot for every required number."""
    gaps = []
    names = set(re.findall(r'<!-- count:([a-z_]+) -->', text))
    for name in REQUIRED_SLOTS:
        if name not in names: gaps.append(f'the count:{name} slot')
    return gaps


def readme(text, resolve=False, known=None):
    """The README's own generated parts: the games gallery, the playable table and the counts. The playable table takes its credits from the checklist
    (the caller passes them, so both files agree); without them it reads the checklist itself."""
    out = text
    if BEGIN in out and END in out:
        a = out.index(BEGIN) + len(BEGIN); b = out.index(END)
        out = out[:a] + '\n' + readme_table() + '\n' + out[b:]
    if PLAYABLE_BEGIN in out and PLAYABLE_END in out:
        if known is None:
            known = credits((REPO / 'docs/PORT_CHECKLIST.md').read_text(encoding='utf-8'))
        a = out.index(PLAYABLE_BEGIN) + len(PLAYABLE_BEGIN); b = out.index(PLAYABLE_END)
        out = out[:a] + '\n' + playable_table(known) + '\n' + out[b:]
    if UNIVERSAL_BEGIN in out and UNIVERSAL_END in out:
        a = out.index(UNIVERSAL_BEGIN) + len(UNIVERSAL_BEGIN); b = out.index(UNIVERSAL_END)
        out = out[:a] + '\n' + universal_compat_table() + '\n' + out[b:]
    return fill_counts(out, counts())


# ---- docs/PORT_CHECKLIST.md: the list of the games, made from the profiles ----


def version_of(g):
    """The version the profile was made for: the newest build row's own version.

    A profile may name several builds (the game was brought up on more than one update): the rows are in version order, and the last one is the newest.
    """
    rows = g.values('build')
    if not rows: return ''
    row = rows[-1]
    return row[1] if len(row) > 1 and '=' not in row[1] else ''


def rows():
    """One row per profile of the tree: the game's name, its version, and what its Android profile says."""
    out = []
    for g, p in android_profile.all_profiles():
        name = (p.get('readme_name') if p else '') or g.get('name', g.id)
        out.append({
            'id': g.id,
            'name': name,
            'version': version_of(g),
            'fps60': g.get('fps_target', '') == '60',
            'status': p.status if p else '',
            'note': p.get('readme_note') if p else '',
            'tested': p.tested if p else '',
        })
    out.sort(key=lambda r: (r['name'].casefold(), r['id']))
    return out


def credits(text):
    """The credits the list carries, by title ID: the file is where they are kept."""
    out = {}
    for line in text.splitlines():
        m = re.match(r'- \[[ x]\] .*?`([0-9A-F]{16})`', line)
        c = re.search(r'ported by (@[\w-]+)', line)
        if m and c: out[m.group(1)] = c.group(1)
    return out


def credit_of(title_id):
    """The GitHub account of the commit that added the profile's android.tsv: who brought the port up.

    GitHub knows the account of the commit when the author's email is linked to one. A commit made from a machine that never linked its email has no account on the
    commit, but its author name is the handle the author writes commits under (DPR, rospec14, C1oudust) — that one is taken as it is, when it looks like a handle.
    """
    sha = subprocess.run(['git', '-C', str(REPO), 'log', '--diff-filter=A', '--format=%H', '--',
                          f'nxnative/dm/games/{title_id}/android.tsv'], capture_output=True, text=True)
    if sha.returncode != 0: return ''
    commits = [l.strip() for l in sha.stdout.splitlines() if l.strip()]
    if not commits: return ''
    sha = commits[-1]
    cache = {}
    if CREDITS_CACHE.is_file():
        try: cache = json.loads(CREDITS_CACHE.read_text())
        except ValueError: cache = {}
    if sha in cache: return cache[sha]
    done = subprocess.run(['gh', 'api', f'repos/{GH_REPO}/commits/{sha}', '--jq',
                           '.author.login + "\\t" + .commit.author.name'], capture_output=True, text=True)
    login, _, name = (done.stdout.strip() if done.returncode == 0 else '').partition('\t')
    out = login or (name.strip() if HANDLE.fullmatch(name.strip()) else '')
    cache[sha] = out
    try:
        CREDITS_CACHE.parent.mkdir(parents=True, exist_ok=True)
        CREDITS_CACHE.write_text(json.dumps(cache, indent=2, sort_keys=True) + '\n')
    except OSError: pass
    return out


def paragraph(text):
    return textwrap.fill(text, width=96)


def render(rs, known):
    """The list itself: the preamble, the count, and a row per profile."""
    ported = [r for r in rs if r['status']]
    official = sorted((r for r in rs if r['name'].strip().lower() in ON_ANDROID_LOWER), key=lambda r: r['name'].casefold())
    out = [
        '# Port checklist',
        '',
        paragraph(
            "The games the porter knows: every profile folder under `nxnative/dm/games/` is a row. A checked row has the game's own `android.tsv` — the game is ported to "
            "Android (the keys are in [ARCHITECTURE.md](ARCHITECTURE.md#game-profiles-on-android)). An unchecked row has the profile only: `porter build <folder> "
            "--experimental` copies it into the build folder, writes an experimental `android.tsv` and tries the build; the build may fail and the log says why "
            "([UPSTREAM_PROFILES.md](UPSTREAM_PROFILES.md))."),
        '',
    ]
    nowhere = [r['name'] for r in official if not r['status']]
    anyway = [r['name'] for r in official if r['status']]
    if nowhere:
        out += [paragraph(
            'Some games in the tree have an official Android release of their own, so there is nothing to port here: ' + ', '.join(nowhere) + '. Their rows are the '
            'profiles upstream brought them up with — the game is not missing on Android.'), '']
    if anyway:
        out += [paragraph('These have an official Android release too, and are ported here anyway: ' + ', '.join(anyway) + '.'), '']
    out += [
        f'**{len(ported)} / {len(rs)} ported**',
        '',
        paragraph(
            "This file is generated: `python3 docs/gen_tables.py` reads the profiles and writes it. The facts in a row are the profile's own — the name and the version "
            "from `game.tsv`, the status, the note and the device the port was tested on from `android.tsv`."),
        '',
        paragraph(
            '**Credit.** A ported game names the person who brought it up (`ported by @handle`), taken from the commit that added its profile. The ports from before '
            'this was written down are credited to the author of the commit that introduced them.'),
        '',
    ]
    for r in rs:
        parts = [r['name'], f"`{r['id']}`"]
        if r['status']:
            parts.append(r['status'])
            parts.append(r['note'] or r['tested'])
            if known.get(r['id']): parts.append(f"ported by {known[r['id']]}")
        else:
            if r['version']: parts.append(r['version'])
            if r['fps60']: parts.append('60 fps')
        out.append('- [' + ('x' if r['status'] else ' ') + '] ' + ' · '.join(p for p in parts if p))
    return '\n'.join(out) + '\n'


def checklist(text, resolve=False, known=None):
    """The whole list: the rows are the profiles, and the credits the list carries are kept (a ported game without one gets it from its commit)."""
    if known is None: known = credits(text)
    rs = rows()
    if resolve:
        for r in rs:
            if r['status'] and r['id'] not in known:
                c = credit_of(r['id'])
                if c: known[r['id']] = '@' + c
    return render(rs, known)


def main(argv):
    check = '--check' in argv; bad = []
    values = counts()
    known = credits((REPO / 'docs/PORT_CHECKLIST.md').read_text(encoding='utf-8'))
    if not check:
        # In write mode the missing credits are resolved once, for both the checklist and the README's playable table.
        for r in rows():
            if r['status'] and r['id'] not in known:
                c = credit_of(r['id'])
                if c: known[r['id']] = '@' + c
    for path, make in ((REPO / 'README.md', readme), (REPO / 'README.zh.md', readme), (REPO / 'docs/PORT_CHECKLIST.md', checklist)):
        old = path.read_text(encoding='utf-8'); new = make(old, not check, known)
        if path.name.startswith('README'):
            gaps = readme_gaps(old, values)
            if gaps: bad.append(f"{path.relative_to(REPO)} (missing {', '.join(gaps)})")
        if new is None or new == old: continue
        if check: bad.append(str(path.relative_to(REPO)))
        else: path.write_text(new, encoding='utf-8', newline='\n'); print(f'wrote {path.relative_to(REPO)}')
    if bad: print('not what the profiles make: ' + '; '.join(bad) + ' (run python docs/gen_tables.py)'); return 1
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
