"""Fallback recognizers for br x18 sites no older form resolves, on synthetic AArch64 without game files.

Ori and the Will of the Wisps (Unity 2018.4 IL2CPP) stopped its rewrite at main+0x32f28e0 with
`jump table 32f28e0`: a site none of jump_offsets / jump_adr_offsets / tail_call / jump_bytes_far /
the copy_first+far_base retry could prove. These forms are tried only after all of those, so a site
that resolved before keeps its result; the fixtures below pin both halves of that (the new forms
accept what the old chain rejects, and the classic table and the older tail call come out the same).
"""
import ast
from pathlib import Path
import re
import struct
import sys
import unittest

from capstone import Cs, CS_ARCH_ARM64, CS_MODE_ARM
from capstone.arm64 import ARM64_OP_IMM

TOOLS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TOOLS))
from nso_asm import ADRP, ADDI, LDP, NOP, STP, STP_PRE, SUBI

# patch_nso.py is a command-line program whose top level loads and rewrites an image.
# Compile its actual recognition functions without executing that driver.
NAMES = {'num', 'check_before_copy', 'jump_offsets', 'table_base', 'copied_base', 'jump_zero_extended',
         'jump_guarded_paths', 'jump_masked_not', 'jump_adr_offsets', 'table_cands', 'jump_masked_pred',
         'tail_call', 'tail_call_at_end', 'tail_call_padded', 'tail_call_expanded', 'jump_bytes_far', 'half_count'}
tree = ast.parse((TOOLS / 'patch_nso.py').read_text())
scope = {'re': re, 'struct': struct, 'ARM64_OP_IMM': ARM64_OP_IMM, 'IMG': bytearray(0x3000), 'tabjumps': {}, 'jumps': {}}
exec(compile(ast.Module(body=[n for n in tree.body if isinstance(n, ast.FunctionDef) and n.name in NAMES],
                        type_ignores=[]), str(TOOLS / 'patch_nso.py'), 'exec'), scope)

AT, TABLE = 0x1000, 0x2080


def movx(d, s): return 0xAA0003E0 | s << 16 | d
def movw(d, s): return 0x2A0003E0 | s << 16 | d
def cmpw(r, imm): return 0x7100001F | imm << 10 | r << 5
def bcond(frm, to, cond): return 0x54000000 | (((to - frm) // 4 & 0x7FFFF) << 5) | cond
def b(frm, to): return 0x14000000 | ((to - frm) // 4 & 0x3FFFFFF)
def bl(frm, to): return 0x94000000 | ((to - frm) // 4 & 0x3FFFFFF)
def cbzw(t, frm, to): return 0x34000000 | (((to - frm) // 4 & 0x7FFFF) << 5) | t
def ldrsw(d, base, idx): return 0xB8A07800 | idx << 16 | base << 5 | d   # ldrsw xd, [xbase, xidx, lsl #2]
def addx(d, n, m): return 0x8B000000 | m << 16 | n << 5 | d
def andx(d, n, imms): return 0x92400000 | imms << 10 | n << 5 | d       # and xd, xn, #mask (imms = ones - 1)
BR18 = 0xD61F0240
LDR18 = 0xF9400812   # ldr x18, [x0, #0x10]
UDF0 = 0x00000000


class Fallbacks(unittest.TestCase):
    def setUp(self):
        scope['tabjumps'], scope['jumps'] = {}, {}
        scope['IMG'] = bytearray(0x3000)

    def dis(self, words):
        md = Cs(CS_ARCH_ARM64, CS_MODE_ARM); md.detail = True
        ins = list(md.disasm(struct.pack('<' + 'I' * len(words), *words), AT))
        self.assertEqual(len(ins), len(words), [f'{i.mnemonic} {i.op_str}' for i in ins])
        return ins

    def table(self, targets):
        struct.pack_into(f'<{len(targets)}i', scope['IMG'], TABLE, *[t - TABLE for t in targets])
        return targets

    def old_chain(self, ins, j):
        """What the rewriter tried before these fallbacks, in its order."""
        tgt = scope['jump_offsets'](ins, j) or scope['jump_adr_offsets'](ins, j)
        if not tgt and scope['tail_call'](ins, j): return 'tail'
        if not tgt and scope['jump_bytes_far'](ins, j): return 'bytes'
        if not tgt: tgt = scope['jump_offsets'](ins, j, copy_first=True, far_base=True)
        return tgt

    def new_chain(self, ins, j):
        got = self.old_chain(ins, j)
        if got: return got
        for name in ('jump_masked_pred', 'jump_masked_not', 'jump_zero_extended', 'jump_guarded_paths'):
            tgt = scope[name](ins, j)
            if tgt: return tgt
        return 'tail' if scope['tail_call_expanded'](ins, j) else None

    def test_fallbacks_run_only_after_every_older_form(self):
        src = (TOOLS / 'patch_nso.py').read_text()
        site = src[src.index('tgt = jump_offsets(insl, j) or jump_adr_offsets(insl, j)'):]
        order = ['tail_call(insl, j)', 'jump_bytes_far(insl, j)', 'copy_first=True, far_base=True',
                 'jump_masked_pred(insl, j)', 'jump_masked_not(insl, j)', 'jump_zero_extended(insl, j)',
                 'jump_guarded_paths(insl, j)', 'tail_call_expanded(insl, j)', "assert tgt, f'jump table"]
        at = [site.index(x) for x in order]
        self.assertEqual(at, sorted(at))

    def test_ori_thunk_with_pair_load(self):
        # stp x29,x30,[sp,#-0x10]!; mov x29,sp; guard; move; ldp x18,x17,[x0,#0x10];
        # ldp x29,x30,[sp],#0x10; br x18; error block: bl out; udf #0.
        # The older tail_call wants a plain ldr as x18's last write, so the pair load defeats it.
        err = AT + 7 * 4
        ins = self.dis([STP_PRE(29, 30, 31, -0x10), ADDI(29, 31, 0), cbzw(0, AT + 8, err), movx(1, 2),
                        LDP(18, 17, 0, 0x10), 0xA8C17BFD, BR18, bl(err, 0x9000), UDF0])
        self.assertEqual(ins[0].op_str, 'x29, x30, [sp, #-0x10]!')
        self.assertIsNone(self.old_chain(ins, 6))
        self.assertEqual(self.new_chain(ins, 6), 'tail')

    def test_ordinary_function_frame_restored_before_br(self):
        # sub sp,sp,#0x30; stp x29,x30,[sp,#0x20]; add x29,sp,#0x20; guard; ldr x18,[x0,#0x10];
        # ldp x29,x30,[sp,#0x20]; add sp,sp,#0x30; br x18; error block. No post-index pop for the
        # older tail_call to see, and the br does not end the function.
        err = AT + 8 * 4
        ins = self.dis([SUBI(31, 31, 0x30), STP(29, 30, 31, 0x20), ADDI(29, 31, 0x20), cbzw(0, AT + 12, err),
                        LDR18, LDP(29, 30, 31, 0x20), ADDI(31, 31, 0x30), BR18, bl(err, 0x9000), UDF0])
        self.assertIsNone(self.old_chain(ins, 7))
        self.assertEqual(self.new_chain(ins, 7), 'tail')

    def test_padded_thunk(self):
        ins = self.dis([0xF9400012, movx(1, 2), BR18, NOP, UDF0])   # ldr x18,[x0]; mov x1,x2; br x18; nop; udf #0
        self.assertIsNone(self.old_chain(ins, 2))
        self.assertEqual(self.new_chain(ins, 2), 'tail')

    def test_older_tail_call_form_is_kept(self):
        # Blasphemous 2's shape: popped frame, code after the br, no thunk/ordinary prologue.
        # The expanded form does not accept it, which is why it is a fallback, not a replacement.
        ins = self.dis([movx(1, 2), LDR18, 0xA8C17BFD, BR18, bl(AT + 16, 0x9000), UDF0])
        self.assertTrue(scope['tail_call'](ins, 3))
        self.assertFalse(scope['tail_call_expanded'](ins, 3))
        self.assertEqual(self.new_chain(ins, 3), 'tail')

    def test_classic_table_resolves_the_same(self):
        words = [ADRP(15, AT, TABLE), ADDI(15, 15, TABLE & 0xFFF), cmpw(9, 2), bcond(AT + 12, AT + 7 * 4, 8),
                 ldrsw(18, 15, 9), addx(18, 18, 15), BR18] + [NOP] * 8
        ins = self.dis(words)
        want = self.table([AT + 7 * 4, AT + 8 * 4, AT + 9 * 4])
        self.assertEqual(self.old_chain(ins, 6), want)
        self.assertEqual(self.new_chain(ins, 6), want)

    def test_unproven_br_is_still_rejected(self):
        for words, j in (([movx(18, 0), BR18, NOP], 1),                 # a copy, no frame proof
                         ([0xF9400012, BR18, 0xD65F03C0], 1),           # ldr x18,[x0]; br x18; ret
                         ([movx(1, 2), LDR18, BR18, bl(AT + 12, 0x9000), UDF0], 2)):   # load, frame never popped
            ins = self.dis(words)
            self.assertIsNone(self.old_chain(ins, j))
            self.assertIsNone(self.new_chain(ins, j))   # the assert in the rewriter still fires

    def test_zero_extended_index(self):
        words = [ADRP(15, AT, TABLE), ADDI(15, 15, TABLE & 0xFFF), cmpw(9, 2), bcond(AT + 12, AT + 8 * 4, 8),
                 andx(10, 9, 31), ldrsw(18, 15, 10), addx(18, 18, 15), BR18] + [NOP] * 8
        ins = self.dis(words)
        want = self.table([AT + 8 * 4, AT + 9 * 4, AT + 10 * 4])
        self.assertEqual(scope['jump_zero_extended'](ins, 7), want)
        self.assertEqual(self.new_chain(ins, 7), want)

    def test_masked_not_index(self):
        # tst w9,#7; b.eq exit; mvn w9,w9; and x10,x9,#7; ldrsw x18,[x15,x10,lsl #2]; add; br: 7 entries
        words = [ADRP(15, AT, TABLE), ADDI(15, 15, TABLE & 0xFFF), 0x7200093F, bcond(AT + 12, AT + 9 * 4, 0),
                 0x2A2903E9, andx(10, 9, 2), ldrsw(18, 15, 10), addx(18, 18, 15), BR18] + [NOP] * 10
        ins = self.dis(words)
        want = self.table([AT + (9 + i) * 4 for i in range(7)])
        self.assertIsNone(self.old_chain(ins, 8))
        self.assertEqual(self.new_chain(ins, 8), want)

    def test_masked_pred_index(self):
        # and x6,x17,#0x7ff in the predecessor; the block re-masks into w18, checks it, then loads on x6
        words = [andx(6, 17, 10), b(AT + 4, AT + 8),
                 0x12002A32, cmpw(18, 3), bcond(AT + 16, AT + 10 * 4, 8),
                 ADRP(27, AT + 20, TABLE), ADDI(27, 27, TABLE & 0xFFF),
                 ldrsw(18, 27, 6), addx(18, 18, 27), BR18] + [NOP] * 8
        ins = self.dis(words)
        self.assertEqual(ins[2].op_str, 'w18, w17, #0x7ff')
        want = self.table([AT + (10 + i) * 4 for i in range(4)])
        self.assertIsNone(self.old_chain(ins, 9))
        self.assertEqual(self.new_chain(ins, 9), want)

    def test_guarded_paths_index(self):
        # mov w0,w18, then the same cmp w18,#2 guarding the load on both paths into it; a dead block
        # writing w18 in address order defeats check_before_copy, but no path to a guard runs through it
        load, exit_ = AT + 10 * 4, AT + 13 * 4
        words = [movw(0, 18), ADRP(15, AT + 4, TABLE), ADDI(15, 15, TABLE & 0xFFF), b(AT + 12, AT + 24),
                 movw(18, 1), b(AT + 20, exit_),
                 cmpw(18, 2), bcond(AT + 28, load, 9), cmpw(18, 2), bcond(AT + 36, exit_, 8),
                 ldrsw(18, 15, 0), addx(18, 18, 15), BR18] + [NOP] * 8
        ins = self.dis(words)
        want = self.table([AT + (13 + i) * 4 for i in range(3)])
        self.assertIsNone(self.old_chain(ins, 12))
        self.assertEqual(self.new_chain(ins, 12), want)


if __name__ == '__main__': unittest.main()
