# Ruta en el repo: tests/test_universal.py
"""The universal layer, Fase 1: a game loads without a profile.

What is held together here, without a phone or a game file: the pack's game.cfg keys are exactly the host's table
(dm/host/dm_game_cfg.c cfg_keys), the deductions a pack must state are refused when missing, only run-time keys travel,
the data pack carries game.cfg and says universal in its manifest (and no profile), the CLI's --universal reaches the
port's options, and a universal pack's runtime rebuild builds the universal host instead of looking for a profile.
The host side itself (the accessors, the safe service answers, the missing-shader log) is C: build.py --universal
--only-compile covers its compilation, and the Nova 10 run is the phase's proof.
"""
import json, os, re, tempfile, unittest
from unittest import mock
from pathlib import Path

from porter import datapack, universal

REPO = Path(__file__).resolve().parents[1]
CFG_C = REPO / 'nxnative' / 'dm' / 'host' / 'dm_game_cfg.c'

ROWS = {
    'title_id': '01002B30028F6000', 'name': 'Celeste', 'program_id': '01002B30028F6000',
    'modules': 'main sdk', 'romfs_marker': 'Content/Celeste.exe',
    'mem_reserve': '0x140000000', 'mem_alias': '0xb8000000', 'mem_stack': '0x10000000',
    'app_pool': '0xcd500000', 'sys_resource': '0x2000000',
    # porting knowledge that must not travel:
    'shader_groups': '/Content/=content', 'package': 'v0', 'zip_store': '.bank',
}


class GameCfgKeys(unittest.TestCase):
    def test_python_keys_are_the_host_table(self):
        text = CFG_C.read_text(encoding='utf-8')
        table = text.split('cfg_keys[] = {', 1)[1].split('};', 1)[0]
        host_keys = re.findall(r'\{\s*"([a-z0-9_]+)",\s*K_', table)
        self.assertEqual(host_keys, list(universal.CFG_KEYS),
                         'porter/universal.py CFG_KEYS and dm_game_cfg.c cfg_keys moved apart')

    def test_only_runtime_keys_travel(self):
        cfg = universal.game_cfg(ROWS, 'nvn')
        keys = [line.split('=', 1)[0] for line in cfg.splitlines() if line and not line.startswith('#')]
        self.assertEqual(keys[0], 'universal')
        self.assertIn('universal=on', cfg)
        for key in keys:
            self.assertIn(key, universal.CFG_KEYS)
        self.assertNotIn('shader_groups', cfg)
        self.assertIn('modules=main sdk', cfg)
        self.assertIn('Graphics API the survey proved: nvn', cfg)

    def test_missing_deduction_is_refused(self):
        for missing in universal.REQUIRED:
            rows = {k: v for k, v in ROWS.items() if k != missing}
            with self.assertRaises(ValueError, msg=missing):
                universal.game_cfg(rows)

    def test_unproven_graphics_is_stated_not_guessed(self):
        cfg = universal.game_cfg(ROWS, None)
        self.assertIn('none proven', cfg)

    def test_no_system_resource_travels_as_zero(self):
        # Celeste: sys_resource 0x0 is the deduction (no virtual address memory), and the host must apply it over its
        # 32 MB neutral default -- K_SIZE0 in dm_game_cfg.c, since a plain size refuses 0 (Fase 2).
        cfg = universal.game_cfg({**ROWS, 'sys_resource': '0x0'}, 'nvn')
        self.assertIn('sys_resource=0x0', cfg)
        self.assertIn('"sys_resource", K_SIZE0', CFG_C.read_text(encoding='utf-8'))

    def test_virtual_memory_with_a_heap_gets_a_heap_region(self):
        # The survey's partition for virtual address memory leaves a 128 MB heap region for the Mac heap check to
        # grow; a universal pack has no heap check, so game.cfg grows mem_reserve (address space only) and keeps the
        # deduced alias region. Without a heap of its own, or without virtual address memory, nothing changes.
        rows = {**ROWS, 'mem_reserve': '0x140000000', 'mem_alias': '0x118000000', 'sys_resource': '0x1000000'}
        cfg = universal.game_cfg(rows, 'nvn', heap_api=True)
        self.assertIn('mem_alias=0x118000000', cfg)
        reserve = int(re.search(r'mem_reserve=(0x[0-9a-f]+)', cfg).group(1), 16)
        heap = reserve - 0x10000000 - 0x118000000 - 0x10000000
        self.assertEqual(heap, universal.HEAP_REGION)
        self.assertIn('mem_reserve grown', cfg)
        self.assertIn('mem_reserve=0x140000000', universal.game_cfg(rows, 'nvn'))
        self.assertIn('mem_reserve=0x140000000',
                      universal.game_cfg({**rows, 'sys_resource': '0x0'}, 'nvn', heap_api=True))


class UniversalPack(unittest.TestCase):
    def test_pack_carries_game_cfg_and_says_universal(self):
        class Profile:   # datapack.build's profile: the AndroidProfile's face it reads
            id = ROWS['title_id']; name = ROWS['name']; package = 'org.nx2a.t01002b30028f6000'
            env = []; settings = {}; requires = []
        with tempfile.TemporaryDirectory() as t:
            root = Path(t)
            patched = root / 'patched'; patched.mkdir()
            (patched / 'main').write_bytes(b'main')
            dst = root / 'pack'
            man = datapack.build(dst, profile=Profile(), version='v0', display='1.4.1.1',
                                 patched=patched, romfs=None, shaders=None,
                                 game_cfg=universal.game_cfg(ROWS, 'nvn'))
            self.assertTrue(man['universal'])
            self.assertNotIn('profile_h', man)
            self.assertIn('universal=on', (dst / 'game.cfg').read_text(encoding='utf-8'))
            self.assertFalse((dst / 'profile').exists(), 'a universal pack carries no profile')
            self.assertFalse((dst / 'shaders.dmsv').exists(), 'no shader bundle yet (Fase 3)')
            on_disk = json.loads((dst / 'nx2a-data.json').read_text(encoding='utf-8'))
            self.assertTrue(on_disk['universal'])


class UniversalCli(unittest.TestCase):
    def test_universal_flag_reaches_the_options(self):
        from porter import phone_cli
        from porter.phone_port import Options
        args = phone_cli._parser().parse_args(['port', '/game.nsp', '-k', '/prod.keys', '--app', '--universal'])
        opts = Options.from_args(args)
        self.assertTrue(opts.universal)

    def test_rebuild_builds_the_universal_host(self):
        from porter import runtime_update
        with mock.patch.dict(os.environ, {'NX2A_HOST_OS': 'linux'}):
            args = runtime_update.universal_build_args(Path('/tmp/out'), jobs=2)
        self.assertIn('--universal', args)
        self.assertNotIn('--game', args)


if __name__ == '__main__':
    unittest.main()
