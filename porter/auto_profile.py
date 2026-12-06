"""The automatic profile's visible parts: the survey summary, the first-boot report, the failure-signature table and the profile export.

Fork-owned (porter/): the survey and the provisional profile come from upstream (nxnative/scripts/build_ipa_from_nsp.py survey/write_profile,
nxnative/dm/games/profile_guess.py); this module only reads their results and writes the app-facing records next to them: <work>/<id>_survey/survey_summary.json,
<profile dir>/attempts/ and the export zip (which porter.phone_cli profiles import reads back).

Language: English, like the rest of the repository (repo AGENTS.md).
"""

import json, re, shutil, time, zipfile
from datetime import datetime, timezone
from pathlib import Path

from porter.pipeline import ALIAS_HEADROOM, ALIAS_HEADROOM_MAX

# The survey's own sentence for a game whose main proves no graphics API (nxnative/scripts/build_ipa_from_nsp.py survey()): the host implements only
# NVN, Vulkan and OpenGL, so a main importing none of the three entry points has no rendering path the host can drive.
NO_GRAPHICS_REASON = ('main imports neither nvnBootstrapLoader nor Vulkan functions nor OpenGL through EGL: '
                      'the host implements only NVN, Vulkan and OpenGL')

RESULTS = ('started', 'black', 'closed')   # the first-boot report's answers: it started / black screen / it closed

# The profile keys the retry table ever sets (nxnative/dm/games/game.py header(): tex_dirty_upload needs tex_flush_upload on).
RETRY_KEYS = ('tex_flush_upload', 'tex_dirty_upload', 'tex_cpu_uncached')

# Failure signature -> adjustment, grown from the repo's port-failures index (android/app/src/main/assets/nx2a/agent/dot-agents/skills/port-failures/):
# a lookup table from documented cases, not a guess. Each row names its cases; a row matches only on its signature in the run log (or, for the last
# row, on the player's word when no other row matched — the triage distinguishes that cause by passdump, which a first-boot report cannot see).
FAILURE_SIGNS = (
    {'id': 'heap_refused', 'result': 'closed',
     'signature': ('[mem] AllocateAddressRegion', 'refused'),
     'source': 'port-failures runtime-symptoms.md "Crash at boot, 1-3 s" cause 4 (#451 #535 #303); porter/pipeline.py ALIAS_HINT',
     'adjustment': 'alias_headroom', 'step_gb': 8},
    {'id': 'shaders_missing', 'result': 'black',
     'signature': ('is not in the bundle',),
     'source': 'port-failures runtime-symptoms.md "The whole screen is black" cause 1 (#286 #505); nxnative/dm/android/gfx_vk_shader.c:121-132',
     'adjustment': 're-port'},
    {'id': 'black_cpu_texture', 'result': 'black',
     'signature': None,   # ordered fallback: black, and no shaders-missing line in the log
     'source': 'port-failures runtime-symptoms.md "The whole screen is black" cause 4 (#231 #314 #531); "Black textures" cause 1 (#314 #531 #303 #456); nxnative/AGENTS.md (FINAL FANTASY TACTICS, The Great Ace Attorney Chronicles)',
     'adjustment': 'tex_keys', 'steps': RETRY_KEYS},
)


def profile_dir(work, tid):
    """The provisional profile's folder: <work>/profile/<id>/ (porter/phone_port.py experimental_profile)."""
    return Path(work) / 'profile' / tid


def survey_dir(work, tid):
    """The survey's folder: <work>/<id>_survey/ (nxnative/scripts/build_ipa_from_nsp.py survey)."""
    return Path(work) / f'{tid}_survey'


def _jsonable(v):
    if isinstance(v, (str, int, float, bool)) or v is None: return v
    if isinstance(v, (set, frozenset, tuple, list)): return [_jsonable(x) for x in sorted(v, key=str)] if isinstance(v, (set, frozenset)) else [_jsonable(x) for x in v]
    if isinstance(v, dict): return {str(k): _jsonable(x) for k, x in v.items()}
    return str(v)


def survey_summary(tid, facts, graphics, guessed):
    """The survey's compact, machine-readable summary (what the app lists): modules, SDK, engine markers, the proven graphics API and the guessed
    memory keys. facts is nsp.survey()'s return ({'F', 'name', 'display', 'version', 'survey'}); guessed is profile_guess.guess(facts['F']) — the same
    guess write_profile wrote into game.tsv. graphics is the proven API ('vulkan' | 'gl' | 'nvn') or None."""
    F = facts['F']
    loaded = (guessed.get('modules', ('', ''))[0] or '').split()
    modules = [{'name': n, 'kind': m.get('kind', ''), 'build_id': m.get('bid', ''), 'loaded': n in loaded}
               for n, m in sorted(F.get('mods', {}).items())]
    return {'title_id': tid, 'name': facts.get('name', ''), 'display': facts.get('display', ''), 'version': facts.get('version', ''),
            'sdk_major': F.get('sdk') or None, 'sdk_versions': sorted(F.get('sdkver') or []),
            'modules': modules, 'engine_markers': {k: sorted(v) for k, v in (F.get('markers') or {}).items()},
            'unity': sorted(F.get('unity') or []), 'sys_resource_mb': (F.get('sysres') or 0) // 2**20,
            'graphics': graphics, 'graphics_reason': no_graphics_reason(graphics),
            'guessed_memory': {k: guessed[k][0] for k in ('mem_reserve', 'mem_alias', 'mem_stack', 'app_pool', 'sys_resource') if k in guessed},
            'guessed': {k: {'value': _jsonable(v), 'reason': w} for k, (v, w) in guessed.items()},
            'survey': facts.get('survey', '')}


def summary_lines(summary):
    """The survey summary as progress lines (the app reads them in the port log): one compact line, plus the guessed memory when the survey guessed any.
    The no-graphics reason is not repeated here: the survey itself already says it."""
    mods = summary['modules']; loaded = [m['name'] for m in mods if m['loaded']]
    lines = [f"survey: {len(mods)} modules ({', '.join(loaded) or 'none loaded'}), SDK {', '.join(summary['sdk_versions']) or '?'}"
             f", graphics {summary['graphics'] or 'not proven'}"]
    if summary['guessed_memory']:
        lines.append('survey: guessed memory: ' + ' '.join(f'{k} {v}' for k, v in summary['guessed_memory'].items()))
    return lines


def write_survey_summary(tid, facts, summary):
    """Write a survey summary (survey_summary()) next to survey.md (<work>/<id>_survey/survey_summary.json); the path it wrote."""
    p = Path(facts['survey']).parent / 'survey_summary.json'
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(json.dumps(summary, indent=2) + '\n', encoding='utf-8')
    return p


def read_survey_summary(sdir):
    """The survey summary a previous run wrote, or None."""
    p = Path(sdir) / 'survey_summary.json'
    if not p.is_file(): return None
    try: return json.loads(p.read_text(encoding='utf-8'))
    except Exception: return None


def no_graphics_reason(graphics):
    """The survey's reason when no graphics API was proven, else None. The caller (porter/phone_port.py experimental_profile) already computed
    graphics with survey_graphics(); this only turns the None into the sentence the survey itself writes."""
    return None if graphics else NO_GRAPHICS_REASON


# ---- First-boot report (attempts/) ----

def _attempt_name(result):
    # Microsecond stamp: two reports in the same second never share a name, and the names still sort chronologically (fixed width).
    return datetime.now(timezone.utc).strftime('%Y%m%d-%H%M%S-%f') + f'-{result}.json'


def _read_game_keys(pdir):
    """The provisional game.tsv's current key values ({} when there is no profile yet)."""
    p = Path(pdir) / 'game.tsv'
    out = {}
    if p.is_file():
        for line in p.read_text(encoding='utf-8', errors='replace').splitlines():
            if '\t' in line and not line.startswith('#'):
                k, v = line.split('\t', 1); out[k.strip()] = v.strip()
    return out


def match_failure(result, log_text=None, profile_dir=None, previous_headroom_gb=None):
    """The failure-signature table's match for a first-boot report: {'row', 'step', 'reason'} or None when no row matches.

    result is the player's answer ('started' | 'black' | 'closed'); log_text is the run log ('' when the app has none); profile_dir is the provisional
    profile (its game.tsv decides the next step of the black-texture escalation); previous_headroom_gb is the alias headroom the failed port used
    (None: the provisional default, ALIAS_HEADROOM). A crash with no heap line matches nothing: a crash without its signature could be anything, and
    the table does not guess. A black screen with no log still takes the black-texture row's next step: the player's word is the evidence, and the step
    is one reversible profile key at a time."""
    if result not in RESULTS: raise ValueError(f'unknown first-boot result {result!r} (started | black | closed)')
    log = log_text or ''
    if result == 'started': return None
    if result == 'closed':
        row = FAILURE_SIGNS[0]
        if all(s in log for s in row['signature']):
            prev = ALIAS_HEADROOM >> 30 if previous_headroom_gb is None else previous_headroom_gb   # ALIAS_HEADROOM is bytes, ALIAS_HEADROOM_MAX is GB
            nxt = prev + row['step_gb']
            if nxt > ALIAS_HEADROOM_MAX:
                return {'row': row['id'], 'step': None, 'exhausted': True,
                        'reason': f"alias headroom is already {prev} GB (max {ALIAS_HEADROOM_MAX} GB): no larger headroom left to try"}
            return {'row': row['id'], 'step': {'alias_headroom_gb': nxt}, 'exhausted': False,
                    'reason': f"the log has the heap signature ({row['signature'][0]} … refused): port again with {nxt} GB of alias headroom"}
        return None
    # black: the shaders-missing line first (a positive log signature), then the CPU-texture escalation, one key per retry
    row = FAILURE_SIGNS[1]
    if all(s in log for s in row['signature']):
        return {'row': row['id'], 'step': {'re-port': True}, 'exhausted': False,
                'reason': 'the log has the shaders-missing line: the host saved the missing shaders, and the next port translates them — port again with no profile change'}
    row = FAILURE_SIGNS[2]
    keys = _read_game_keys(profile_dir) if profile_dir else {}
    for key in row['steps']:
        if keys.get(key, 'off') != 'on':
            return {'row': row['id'], 'step': {'game_key': (key, 'on')}, 'exhausted': False,
                    'reason': f"black screen with no shaders-missing line: next step is {key} on ({row['source'].split(';')[0]})"}
    return {'row': row['id'], 'step': None, 'exhausted': True,
            'reason': 'black screen, and the three texture keys are already on: no further step in the table'}


def set_game_key(pdir, key, value):
    """Set a retry-table key in the provisional game.tsv (replace its row, or append it with a comment saying why). True when the file changed.
    Only the table's keys, only on/off: game.py header() rejects anything else."""
    if key not in RETRY_KEYS: raise ValueError(f'{key} is not a retry-table key ({", ".join(RETRY_KEYS)})')
    if value not in ('on', 'off'): raise ValueError(f'{key} must be on or off: {value}')
    p = Path(pdir) / 'game.tsv'
    if not p.is_file(): raise ValueError(f'{p} does not exist: no provisional profile to retry with')
    lines = p.read_text(encoding='utf-8').splitlines()
    for i, line in enumerate(lines):
        if line.startswith(key + '\t'):
            if line.split('\t', 1)[1].strip() == value: return False
            lines[i] = f'{key}\t{value}'
            p.write_text('\n'.join(lines) + '\n', encoding='utf-8')
            return True
    lines += [f'# automatic-profile retry (failure table): {key} on', f'{key}\t{value}']
    p.write_text('\n'.join(lines) + '\n', encoding='utf-8')
    return True


def record_attempt(pdir, result, log_text=None, alias_headroom_gb=None):
    """Record a first-boot report in <profile dir>/attempts/<timestamp>-<result>.json; the path it wrote. The matched signature (when the log was
    given) is stored with it, so the retry knows what the run showed."""
    if result not in RESULTS: raise ValueError(f'unknown first-boot result {result!r} (started | black | closed)')
    d = Path(pdir) / 'attempts'; d.mkdir(parents=True, exist_ok=True)
    match = match_failure(result, log_text, pdir) if log_text else None
    name = _attempt_name(result)
    i = 2
    while (d / name).exists():
        name = _attempt_name(result).replace('.json', f'-{i}.json'); i += 1
    rec = {'result': result, 'at': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
           'log_signature': match['row'] if match else None, 'alias_headroom_gb': alias_headroom_gb}
    (d / name).write_text(json.dumps(rec, indent=2) + '\n', encoding='utf-8')
    return d / name


def last_attempt(pdir):
    """The newest first-boot report, or None. The names sort chronologically (YYYYMMDD-HHMMSS-ffffff-result.json)."""
    d = Path(pdir) / 'attempts'
    if not d.is_dir(): return None
    names = sorted(p.name for p in d.iterdir() if p.name.endswith('.json') and '-retry' not in p.name)
    if not names: return None
    try: return json.loads((d / names[-1]).read_text(encoding='utf-8'))
    except Exception: return None


def last_retry(pdir):
    """The newest retry record, or None."""
    d = Path(pdir) / 'attempts'
    if not d.is_dir(): return None
    names = sorted(p.name for p in d.iterdir() if p.name.endswith('-retry.json'))
    if not names: return None
    try: return json.loads((d / names[-1]).read_text(encoding='utf-8'))
    except Exception: return None


def apply_retry(pdir, result=None, log_text=None, previous_headroom_gb=None):
    """'Reintentar con otro perfil': match the last first-boot report (or the given result + log) against the failure table, apply the next step
    (a game.tsv key for the texture rows; nothing to edit for the heap row — the headroom travels with the next port command), and record the
    decision in attempts/<timestamp>-retry.json. Returns the plan: {'matched', 'row', 'step', 'exhausted', 'reason'}."""
    if result is None:
        last = last_attempt(pdir)
        if last is None: return {'matched': None, 'row': None, 'step': None, 'exhausted': False,
                                 'reason': 'no first-boot report yet: play the game once and answer whether it worked'}
        result, prev = last['result'], last.get('alias_headroom_gb')
        if previous_headroom_gb is None: previous_headroom_gb = prev
    match = match_failure(result, log_text, pdir, previous_headroom_gb)
    plan = {'matched': match['row'] if match else None, 'row': match['row'] if match else None,
            'step': match['step'] if match else None, 'exhausted': bool(match and match.get('exhausted')),
            'reason': match['reason'] if match else f'no row of the failure table matches a {result!r} report'
                                                    + (' (no log was given)' if not log_text else '')}
    if match and match['step'] and 'game_key' in match['step']:
        key, value = match['step']['game_key']
        plan['changed'] = set_game_key(pdir, key, value)
    d = Path(pdir) / 'attempts'; d.mkdir(parents=True, exist_ok=True)
    name = _attempt_name('retry')
    i = 2
    while (d / name).exists():
        name = _attempt_name('retry').replace('.json', f'-{i}.json'); i += 1
    (d / name).write_text(json.dumps(plan, indent=2) + '\n', encoding='utf-8')
    return plan


# ---- Profile export ----

def export_profile(pdir, out, sdir=None):
    """Zip the profile folder for porter.phone_cli profiles import: entries <title ID>/<file> (import_zip requires every top folder to hold a
    game.tsv). The survey report and its summary travel with it when the survey folder is given. Returns the zip's path."""
    pdir = Path(pdir)
    if not (pdir / 'game.tsv').is_file(): raise ValueError(f'{pdir} holds no game.tsv: nothing to export')
    out = Path(out); out.parent.mkdir(parents=True, exist_ok=True)
    tid = pdir.name
    with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as zf:
        for p in sorted(pdir.rglob('*')):
            if p.is_file() and '__pycache__' not in p.parts:
                zf.write(p, f'{tid}/{p.relative_to(pdir)}')
        if sdir is not None:
            for name in ('survey.md', 'survey_summary.json'):
                p = Path(sdir) / name
                if p.is_file(): zf.write(p, f'{tid}/{name}')
    return out
