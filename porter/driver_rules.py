"""Auto-driver rules for the universal route (KYVREN Sistema Dual, Fase 1).

porter/driver_rules.tsv says, per title (and optionally per main build), which
Vulkan driver a universal pack asks the app to select on its own, with the
evidence in the row. The universal route ignores the game's profile on purpose,
so a profile's vulkan_driver turnip row never reached a universal pack; this
table is that knowledge in the form the universal route may use, one evidenced
line a game, never a guess.

The porter only states the request in the pack (NX2A_DRIVER_AUTO=turnip in
env.txt, the app's own namespace like NX2A_EXTERNAL_DISPLAY: no DM_ switch, the
core reads nothing of it). The app decides at launch (domain/drivers/
AutoDriver.kt): the player's manual DM_VK_DRIVER row always wins, Turnip is
selected only on Adreno, the build of Turnip that matches the Adreno generation
is downloaded when it is not installed, and one line in Spanish says so.
"""
import re
from dataclasses import dataclass
from pathlib import Path

TABLE = Path(__file__).with_name('driver_rules.tsv')
DRIVERS = ('turnip',)   # Mesa's Turnip through adrenotools; the only auto driver today
GPUS = ('adreno',)      # Turnip runs on Adreno only
ENV_ROW = 'NX2A_DRIVER_AUTO'   # the pack's request to the app; not a DM_ switch


@dataclass(frozen=True)
class Rule:
    title_id: str
    build: str     # '*' or a main build ID prefix (lowercase hex)
    driver: str
    gpu: str
    reason: str

    def matches(self, title_id, build_id=''):
        if self.title_id != str(title_id).upper():
            return False
        return self.build == '*' or str(build_id).lower().startswith(self.build)


def parse(text):
    """The table's rows, validated whole: a broken row is a porter bug and stops
    the pack early with the line named (tests/test_driver_rules.py holds the
    shipped table to the same rules), never a silently skipped rule."""
    rules, seen = [], set()
    for n, line in enumerate(text.splitlines(), 1):
        if not line.strip() or line.startswith('#'):
            continue
        cols = line.split('\t')
        if len(cols) != 5:
            raise ValueError(f'driver_rules.tsv line {n}: {len(cols)} columns, want 5 (title ID, build, driver, gpu, reason)')
        tid, build, driver, gpu, reason = (c.strip() for c in cols)
        if not re.fullmatch(r'[0-9A-Fa-f]{16}', tid):
            raise ValueError(f'driver_rules.tsv line {n}: title ID {tid!r} is not 16 hex digits')
        tid = tid.upper()
        if build != '*' and not re.fullmatch(r'[0-9A-Fa-f]{8,32}', build):
            raise ValueError(f'driver_rules.tsv line {n}: build {build!r} is not * or a build ID prefix of at least 8 hex digits')
        build = build.lower() if build != '*' else build
        if driver not in DRIVERS:
            raise ValueError(f'driver_rules.tsv line {n}: driver {driver!r} is not one of {", ".join(DRIVERS)}')
        if gpu not in GPUS:
            raise ValueError(f'driver_rules.tsv line {n}: gpu {gpu!r} is not one of {", ".join(GPUS)}')
        if not reason:
            raise ValueError(f'driver_rules.tsv line {n}: no reason (the evidence is required)')
        if (tid, build) in seen:
            raise ValueError(f'driver_rules.tsv line {n}: a second rule for {tid} build {build}')
        seen.add((tid, build))
        rules.append(Rule(tid, build, driver, gpu, reason))
    return rules


def load(path=TABLE):
    return parse(Path(path).read_text(encoding='utf-8'))


def rule_for(title_id, build_id='', rules=None):
    """The rule for this title and main build, or None. A build-specific row
    wins over the title's '*' row, so one build can be excepted without
    dropping the evidence for the rest."""
    rules = load() if rules is None else rules
    hits = [r for r in rules if r.matches(title_id, build_id)]
    if not hits:
        return None
    return max(hits, key=lambda r: 0 if r.build == '*' else len(r.build))


def env_row(rule):
    """The pack's request row for a rule (the app acts on it at launch)."""
    return f'{ENV_ROW}={rule.driver}'
