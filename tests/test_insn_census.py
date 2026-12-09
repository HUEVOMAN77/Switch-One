"""The bulk census (nso_code.iter_decoded) must match the old per-word census.

The survey stalls on huge Unity mains because insn_census.py disassembled one
instruction at a time. The fix decodes in bulk, 16 KB at a time. These tests
keep the old per-word algorithm as a reference and require the new one to give
the same sites and counts on synthetic NSOs: every site kind, undecodable
words, a data block, and undecodable words on 16 KB chunk boundaries.
"""
import collections
import io
import re
import struct
import subprocess
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'nxnative' / 'dm' / 'tools'))

import nso_code
import insn_census
from capstone import Cs, CS_ARCH_ARM64, CS_MODE_ARM

TOOLS = Path(__file__).resolve().parents[1] / 'nxnative' / 'dm' / 'tools'

NOP = 0xd503201f
BAD = 0xffffffff


class _CountingCs:
    """A capstone disassembler that counts disasm_lite calls (bulk guard).

    Wraps the real Cs bound at import time, so patching capstone.Cs does not
    make it wrap itself."""

    def __init__(self, *args, **kwargs):
        self._cs = Cs(*args, **kwargs)
        self.calls = 0

    def disasm_lite(self, *args, **kwargs):
        self.calls += 1
        return self._cs.disasm_lite(*args, **kwargs)

    def __getattr__(self, name):
        return getattr(self._cs, name)


def _old_census(text, base, data):
    """The per-word loop insn_census.py main used before the bulk fix."""
    X18 = re.compile(r'\b[xw]18\b')
    md = Cs(CS_ARCH_ARM64, CS_MODE_ARM)
    c = collections.Counter(); svcs = collections.Counter(); sites = []
    total = 0; undecoded = 0
    skip = set()
    for s, e in data:
        skip.update(range(s - base, e - base, 4))
    for off in range(0, len(text) - 3, 4):
        if off in skip:
            continue
        r = next(md.disasm_lite(text[off:off + 4], base + off), None)
        if r is None:
            undecoded += 1
            continue
        total += 1; addr, _, mn, ops = r; kind = None
        if mn == 'svc':
            kind = 'svc'; svcs[ops] += 1
        elif mn in ('mrs', 'msr'):
            for reg in ('tpidrro_el0', 'tpidr_el0', 'cntpct_el0', 'cntvct_el0',
                        'cntfrq_el0', 'cntpctss_el0', 'cntvctss_el0'):
                if reg in ops:
                    kind = '%s %s' % (mn, reg)
                    break
        if kind is None and X18.search(ops):
            kind = 'x18 use'
        if kind is None and mn == 'sub' and re.fullmatch(r'sp, sp, x\d+', ops):
            kind = 'sub sp, sp, xN'
        if kind:
            c[kind] += 1
            sites.append((addr, kind, mn, ops))
    return total, undecoded, c, svcs, sites


def _old_data_blocks(img, text_end, md):
    """The per-word gap scan nso_code.data_blocks used before the bulk fix."""
    gaps, last = [], 0
    for s, e in nso_code.fde_ranges(img):
        if s >= text_end: break
        if s > last: gaps.append((last, s))
        last = max(last, e)
    if last < text_end: gaps.append((last, text_end))
    out = []
    for s, e in gaps:
        s, e = (s + 3) & ~3, e & ~3
        if e - s < nso_code.DATA_MIN: continue
        undecodable = sum(1 for a in range(s, e, 4)
                          if next(md.disasm_lite(bytes(img[a:a + 4]), a), None) is None)
        if undecodable * 4 > (e - s) // 4: out.append((s, e))
    return out


def _make_nso(path, text):
    """Minimal uncompressed NSO0 whose .text is text (bytes).

    MOD0 + an eh_frame_hdr with zero FDEs, as the repo's other fixtures do, so
    fde_ranges() is empty and the whole text is one gap.
    """
    image = bytearray(text)
    struct.pack_into('<II', image, 0, 0x14000004, 0x60)
    image[0x60:0x64] = b'MOD0'
    struct.pack_into('<i', image, 0x64, 0x40)
    struct.pack_into('<ii', image, 0x70, 0x20, 0x2c)
    image[0x80:0x84] = bytes((1, 3, 3, 3))
    image[0x84:0x90] = bytes(12)  # eh_frame_ptr + FDE count 0 -> no FDEs
    ro, data = bytes(0x100), bytes(0x100)
    full = bytes(image) + ro + data
    T = len(text)
    header = bytearray(0x100)
    header[:4] = b'NSO0'
    struct.pack_into('<III4xIII4xIII', header, 0x10,
                     0x100, 0, T,
                     0x100 + T, T, 0x100,
                     0x100 + T + 0x100, T + 0x100, 0x100)
    struct.pack_into('<III', header, 0x60, T, 0x100, 0x100)
    Path(path).write_bytes(header + full)


def _text(nwords, placed):
    """nwords of NOPs with {word offset: word} placed (offsets past 0x90, where
    the NSO fixture header lives, so the header does not overwrite them)."""
    words = [NOP] * nwords
    for off, w in placed.items():
        words[off] = w
    return b''.join(struct.pack('<I', w) for w in words)


class BulkCensusMatchesPerWord(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix='nx2a_insn_census_')
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.md = Cs(CS_ARCH_ARM64, CS_MODE_ARM)

    def _expected(self, path):
        """(stdout, sites TSV, Counter) the old reference gives for an NSO."""
        base, tsz, img = insn_census.image_of(str(path))
        text = bytes(img[base:base + tsz])
        data = _old_data_blocks(img, base + tsz, self.md)
        total, undecoded, c, svcs, sites = _old_census(text, base, data)
        lines = [f'{path}: {total} instructions decoded ({undecoded} undecodable words)']
        if data:
            lines.append('  data blocks left out: ' + ', '.join('%#x..%#x' % b for b in data))
        for k, v in c.most_common():
            lines.append('  %-22s %d' % (k, v))
        if svcs:
            lines.append('  svc numbers: ' + ', '.join(
                '%s x%d' % (k, v) for k, v in sorted(svcs.items(), key=lambda kv: int(kv[0].lstrip('#'), 0))))
        tsv = ''.join('%#x\t%s\t%s %s\n' % (a, k, mn, ops) for a, k, mn, ops in sites)
        return '\n'.join(lines) + '\n', tsv, c

    def _run_new_subprocess(self, path):
        sites = self.root / 'sites.tsv'
        proc = subprocess.run([sys.executable, str(TOOLS / 'insn_census.py'), str(path),
                               '--sites', str(sites)], capture_output=True, text=True)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        return proc.stdout, sites.read_text()

    def _run_new_in_process(self, path):
        sites = self.root / 'sites.tsv'
        argv = ['insn_census.py', str(path), '--sites', str(sites)]
        out = io.StringIO()
        with patch.object(sys, 'argv', argv), redirect_stdout(out):
            insn_census.main()
        return out.getvalue(), sites.read_text()

    def test_small_nso_every_site_kind(self):
        # site words past 0x90 (the fixture header); capstone names every one
        # of these (an MSR cntpct prints the raw s3_3_c14_c0_1 name, so the
        # msr kinds here are the ones capstone names).
        placed = {
            0x100 // 4: 0xd4000021,  # svc #1
            0x104 // 4: 0xd4000041,  # svc #2
            0x108 // 4: 0xd53bd040,  # mrs x0, tpidr_el0
            0x10c // 4: 0xd53bd060,  # mrs x0, tpidrro_el0
            0x110 // 4: 0xd53be020,  # mrs x0, cntpct_el0
            0x114 // 4: 0xd53be040,  # mrs x0, cntvct_el0
            0x118 // 4: 0xd53be000,  # mrs x0, cntfrq_el0
            0x11c // 4: 0xd53be0a0,  # mrs x0, cntpctss_el0
            0x120 // 4: 0xd53be0c0,  # mrs x0, cntvctss_el0
            0x124 // 4: 0xd51bd040,  # msr tpidr_el0, x0
            0x128 // 4: 0xd51bd060,  # msr tpidrro_el0, x0
            0x12c // 4: 0xaa0003f2,  # mov x18, x0 (x18 use)
            0x130 // 4: 0xcb2063ff,  # sub sp, sp, x0
            0x134 // 4: 0xffffffff,  # undecodable
            0x138 // 4: 0xdeadbeef,  # undecodable
            0x13c // 4: 0x00000000,  # udf #0: decodes, not a site
        }
        path = self.root / 'main'
        _make_nso(path, _text(0x300, placed))  # 3 KB text: no data blocks
        stdout, tsv = self._run_new_subprocess(path)
        expected, expected_tsv, c = self._expected(path)
        self.assertEqual(stdout, expected)
        self.assertEqual(tsv, expected_tsv)
        # the fixture really exercises every kind (not a vacuous match)
        for kind in ('svc', 'mrs tpidr_el0', 'mrs tpidrro_el0', 'mrs cntpct_el0',
                     'mrs cntvct_el0', 'mrs cntfrq_el0', 'mrs cntpctss_el0',
                     'mrs cntvctss_el0', 'msr tpidr_el0', 'msr tpidrro_el0',
                     'x18 use', 'sub sp, sp, xN'):
            self.assertIn(kind, c, kind)

    def test_undecodable_on_chunk_boundaries(self):
        # 20 KB text (> one 16 KB chunk): bad words at the first word past
        # the fixture header, two in a row, either side of the 16 KB
        # boundary, and the last two words.
        nwords = 0x1400
        placed = {
            0x100 // 4: 0xd4000021,   # svc #1, must be found
            0x4008 // 4: 0xaa0003f2,  # x18 use just past the 16 KB boundary
        }
        for off in (0x90 // 4, 0x3ffc // 4, 0x4000 // 4, 0x4004 // 4, nwords - 2, nwords - 1):
            placed[off] = BAD
        path = self.root / 'main'
        _make_nso(path, _text(nwords, placed))
        stdout, tsv = self._run_new_subprocess(path)
        expected, expected_tsv, _ = self._expected(path)
        self.assertEqual(stdout, expected)
        self.assertEqual(tsv, expected_tsv)

    def test_data_block_is_left_out(self):
        # FDE ranges [0, 0x800) and [0x2800, 0x3000): the gap [0x800, 0x2800)
        # is all undecodable words, so it is a data block; the gap
        # [0x3000, 0x8000) is code. A site inside the block must not be
        # reported, sites on either side must be.
        nwords = 0x2000  # 32 KB text
        placed = {
            0x100 // 4: 0xd4000021,   # svc #1, before the block
            0x1000 // 4: 0xd4000041,  # svc #2, inside the block: not reported
            0x4000 // 4: 0xaa0003f2,  # x18 use, after the block
        }
        words = [NOP] * nwords
        for off, w in placed.items():
            words[off] = w
        for off in range(0x800 // 4, 0x2800 // 4):
            words[off] = BAD
        path = self.root / 'main'
        _make_nso(path, b''.join(struct.pack('<I', w) for w in words))
        with patch.object(nso_code, 'fde_ranges', return_value=[(0, 0x800), (0x2800, 0x3000)]):
            stdout, tsv = self._run_new_in_process(path)
            expected, expected_tsv, c = self._expected(path)
        self.assertEqual(stdout, expected)
        self.assertEqual(tsv, expected_tsv)
        self.assertEqual(c['svc'], 1)
        self.assertEqual(c['x18 use'], 1)

    def test_data_blocks_matches_old(self):
        # one gap that is a block, one that is code, one too small to count.
        img = bytearray(0x8000)
        for a in range(0, 0x8000, 4):
            struct.pack_into('<I', img, a, NOP)
        for a in range(0x800, 0x2800, 4):
            struct.pack_into('<I', img, a, BAD)
        for a in range(0x3000, 0x3400, 4):
            struct.pack_into('<I', img, a, BAD)
        fdes = [(0, 0x800), (0x2800, 0x3000), (0x3400, 0x8000)]
        with patch.object(nso_code, 'fde_ranges', return_value=fdes):
            new = nso_code.data_blocks(img, 0x8000, self.md)
            old = _old_data_blocks(img, 0x8000, self.md)
        self.assertEqual(new, old)
        self.assertEqual(new, [(0x800, 0x2800)])

    def test_disasm_lite_is_called_in_bulk(self):
        # a 20 KB text is a handful of 16 KB chunks, not one call per word.
        # This is the guard against regressing to the per-word loop: the old
        # code made ~10,000 disasm_lite calls for this fixture.
        nwords = 0x1400
        placed = {0x100 // 4: 0xd4000021, 0x4008 // 4: 0xaa0003f2}
        for off in (0x90 // 4, 0x3ffc // 4, 0x4000 // 4, 0x4004 // 4, nwords - 2, nwords - 1):
            placed[off] = BAD
        path = self.root / 'main'
        _make_nso(path, _text(nwords, placed))
        made = []

        def factory(*args, **kwargs):
            cs = _CountingCs(*args, **kwargs)
            made.append(cs)
            return cs

        with patch('capstone.Cs', factory):
            self._run_new_in_process(path)
        self.assertEqual(len(made), 1)
        self.assertLess(made[0].calls, 100, 'disasm_lite calls: %d' % made[0].calls)


if __name__ == '__main__':
    unittest.main()
