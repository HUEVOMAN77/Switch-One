"""Forged-build-ID proof for the function-matched rules (MATCH_CUTS / MATCH_STUBS / STUBS).

Rewrite a copy of a registered build's main with another build ID and compare byte for byte
with the registered build's rewrite. This is the proof the profiles' READMEs describe
("A forged-build-ID copy of 1.0.1 rewritten through the matcher is byte-identical").

Needs the game's own main NSO files, dumped from your own Switch — never in the repository.
Set DM_MATCH_TEST_DIR to a folder holding:
    xcx-1.0.1-main.nso   (Xenoblade Chronicles X: Definitive Edition 1.0.1, build 3f2425864cf226844511065f77aa3e36)
    d2r-1.0.34.0-main.nso (Diablo II: Resurrected 1.0.34.0, build db0507f36b84200ac05f75d76ed5026f)
    ori-1.2.1-main.nso   (Ori and the Will of the Wisps 1.2.1, build 11c33c7c2dbd3c5491841f67495c7ee8)
Skipped when the folder or a file is absent. Run from the repository root:
    python3 -m unittest discover -s nxnative/dm/tools/tests -p 'test_match_forged.py'
or: python3 nxnative/dm/tools/tests/test_match_forged.py

Each case runs patch_nso.py twice as a subprocess (the rewriter reads its arguments at
import time, so a subprocess is the only way to run it twice): once with the registered
build ID, once with a forged one (0x40 in the NSO header set to 0123456789abcdef...,
a build ID no patch file registers — the same one tests/test_patches.py uses). DM_GAME is
set to the profile's title ID, so the profile's MATCH_* rules participate; DM_TARGET and
the rest of the environment pass through unchanged, so both runs share them.

What is compared (fixups.tsv and build_src.sha256 are not: they name the build ID):
- <name>.patched.bin: byte for byte (XCX, D2R).
- <name>.cuts.tsv: the data rows, byte for byte (the first line names the build ID).
- <name>.match.tsv: present in the forged run, naming the rule and its cut offsets.
Ori is the negative case: it has only STUBS by build ID and no function-matched form
(its BINDING says so), so the forged copy must NOT match — its cuts.tsv has no stub
rows while the registered run's does.
"""
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

REPO = Path(__file__).resolve().parents[3]   # the nxnative/ directory
TOOLS = REPO / 'dm/tools'
FORGED = '0123456789abcdef0123456789abcdef'

CASES = {
    'xcx': ('xcx-1.0.1-main.nso', '0100453019AA8000', '3f2425864cf226844511065f77aa3e36',
            ['Monolith malloc region and first arena', 'camera angular integration uses elapsed time']),
    'd2r': ('d2r-1.0.34.0-main.nso', '0100726014352000', 'db0507f36b84200ac05f75d76ed5026f',
            ['offline allowed without a recent Battle.net login']),
}


def rewrite(nso, outdir, profile):
    env = dict(os.environ, DM_GAME=profile)
    r = subprocess.run([sys.executable, 'patch_nso.py', str(nso), str(outdir), 'main'],
                       cwd=TOOLS, env=env, capture_output=True, text=True, timeout=3600)
    if r.returncode:
        raise AssertionError(f'patch_nso.py failed for {nso} (DM_GAME={profile}):\n{r.stdout}\n{r.stderr}')
    return outdir


def cuts_rows(outdir):
    lines = (outdir / 'main.cuts.tsv').read_text(encoding='utf-8').splitlines()
    assert lines and lines[0].startswith('# BUILD_ID\t'), f'{outdir}/main.cuts.tsv has no BUILD_ID header'
    return lines[1:]


class ForgedBuild(unittest.TestCase):
    def setUp(self):
        d = os.environ.get('DM_MATCH_TEST_DIR')
        if not d:
            self.skipTest('DM_MATCH_TEST_DIR is not set (folder with the three main NSO files)')
        self.dir = Path(d)
        if not self.dir.is_dir():
            self.skipTest(f'DM_MATCH_TEST_DIR {d} is not a folder')
        self.tmp = Path(tempfile.mkdtemp()); self.addCleanup(shutil.rmtree, self.tmp)

    def forged_copy(self, nso, registered):
        data = bytearray(nso.read_bytes())
        self.assertEqual(data[0x40:0x50].hex(), registered, f'{nso}: build ID is not the registered one')
        data[0x40:0x50] = bytes.fromhex(FORGED)
        out = self.tmp / ('forged-' + nso.name); out.write_bytes(data)
        return out

    def check_matched(self, key):
        name, profile, registered, rules = CASES[key]
        nso = self.dir / name
        if not nso.is_file():
            self.skipTest(f'{nso} is absent')
        real = rewrite(nso, self.tmp / (key + '-real'), profile)
        forged = rewrite(self.forged_copy(nso, registered), self.tmp / (key + '-forged'), profile)
        self.assertEqual((real / 'main.patched.bin').read_bytes(), (forged / 'main.patched.bin').read_bytes(),
                         f'{key}: forged rewrite is not byte-identical to the registered build')
        self.assertEqual(cuts_rows(real), cuts_rows(forged), f'{key}: cuts.tsv rows differ')
        match = (forged / 'main.match.tsv').read_text(encoding='utf-8')
        for rule in rules:
            self.assertIn(rule, match, f'{key}: match.tsv does not name {rule!r}')

    def test_xcx_1_0_1(self):
        """XCX 1.0.1: MATCH_CUTS (malloc region + first arena, two functions) and MATCH_STUBS (camera step, fps_required) reproduce the registered build."""
        self.check_matched('xcx')

    def test_d2r_1_0_34_0(self):
        """D2R 1.0.34.0: MATCH_CUTS (offline allowed) reproduces the registered build."""
        self.check_matched('d2r')

    def test_ori_1_2_1_has_no_matched_form(self):
        """Ori 1.2.1: only STUBS by build ID, no MATCH_* form — the forged copy must differ (no stub rows), the registered run must have them."""
        nso = self.dir / 'ori-1.2.1-main.nso'
        if not nso.is_file():
            self.skipTest(f'{nso} is absent')
        profile, registered = '01008DD013200000', '11c33c7c2dbd3c5491841f67495c7ee8'
        real = rewrite(nso, self.tmp / 'ori-real', profile)
        forged = rewrite(self.forged_copy(nso, registered), self.tmp / 'ori-forged', profile)
        real_rows = cuts_rows(real); forged_rows = cuts_rows(forged)
        self.assertTrue(any('registry mutex' in r for r in real_rows),
                        'Ori 1.2.1 registered run has no stub rows (registry mutex)')
        self.assertFalse(any('registry mutex' in r for r in forged_rows),
                         'Ori forged run installed the stubs: it should not (no function-matched form)')
        self.assertNotEqual((real / 'main.patched.bin').read_bytes(), (forged / 'main.patched.bin').read_bytes(),
                            'Ori forged rewrite is byte-identical: expected to differ (STUBS are per build ID)')


if __name__ == '__main__':
    unittest.main()
