"""Modo Montaje Fase 4, porter side: --mount-romfs turns into the pack's
DM_ROMFS_MOUNT / DM_MOUNT_KEYS env rows and the manifest's romfs_mount, the
extracted folder stays named as the fallback, and a port that packs an
update (or names a dump that is not its base) stays classic with the reason
said. No keys or games: the dump is an empty file, the pack a stub profile.
"""
import json
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace

from porter import datapack
from porter.phone_port import mount_request


def stub_profile():
    return SimpleNamespace(name='Stub', id='0100ABCD12340000', package='com.example.stub',
                           env=[], settings={}, requires=[])


class MountRequest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        d = Path(self.tmp.name)
        self.base = d / 'game.nsp'
        self.base.write_bytes(b'base')
        self.update = d / 'update.nsp'
        self.update.write_bytes(b'update')
        self.dlc = d / 'dlc.nsp'
        self.dlc.write_bytes(b'dlc')

    def tearDown(self):
        self.tmp.cleanup()

    def test_no_request_is_classic_without_a_reason(self):
        self.assertEqual(mount_request('', {'base': self.base, 'updates': [], 'dlc': []}),
                         (None, ''))

    def test_base_dump_mounts_and_dlc_is_fine(self):
        fam = {'base': self.base, 'updates': [], 'dlc': [(0x0100ABCD12341001, 0, self.dlc)]}
        dump, why = mount_request(str(self.base), fam)
        self.assertEqual(dump, self.base.resolve())
        self.assertEqual(why, '')

    def test_an_update_keeps_the_pack_classic(self):
        fam = {'base': self.base, 'updates': [(65536, self.update)], 'dlc': []}
        dump, why = mount_request(str(self.base), fam)
        self.assertIsNone(dump)
        self.assertIn('update', why)
        self.assertIn('base', why)

    def test_a_merged_base_plus_update_stays_classic(self):
        fam = {'base': self.base, 'updates': [(65536, self.base)], 'dlc': []}
        dump, why = mount_request(str(self.base), fam)
        self.assertIsNone(dump)
        self.assertIn('update', why)

    def test_missing_or_foreign_dump_is_refused_with_the_reason(self):
        fam = {'base': self.base, 'updates': [], 'dlc': []}
        dump, why = mount_request(str(self.base) + '.gone', fam)
        self.assertIsNone(dump)
        self.assertIn('not there', why)
        dump, why = mount_request(str(self.update), fam)
        self.assertIsNone(dump)
        self.assertIn('not the base file', why)


class MountedPack(unittest.TestCase):
    def build_pack(self, **kw):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        d = Path(tmp.name)
        patched = d / 'patched'
        patched.mkdir()
        (patched / 'main').write_bytes(b'module')
        romfs_at = d / 'build' / 'RomFS'
        romfs_at.mkdir(parents=True)
        (romfs_at / 'data.bin').write_bytes(b'x' * 100)
        dst = d / 'pack'
        man = datapack.build(dst, profile=stub_profile(), version='v0', display='1.0',
                             patched=patched, romfs=None, romfs_at=str(romfs_at),
                             shaders=None, **kw)
        env = (dst / 'env.txt').read_text(encoding='utf-8')
        return dst, man, env

    def test_mounted_pack_env_and_manifest(self):
        dst, man, env = self.build_pack(romfs_mount='/games/game.nsp',
                                        mount_keys='/switch/prod.keys')
        self.assertIn('DM_ROMFS_MOUNT=/games/game.nsp\n', env)
        self.assertIn('DM_MOUNT_KEYS=/switch/prod.keys\n', env)
        # The extracted folder stays named: it is the mount's fallback.
        self.assertIn('DM_ROMFS=', env)
        self.assertEqual(man['romfs_mount'], '/games/game.nsp')
        self.assertEqual(json.loads((dst / datapack.MANIFEST).read_text())['romfs_mount'],
                         '/games/game.nsp')
        # The pack itself carries no RomFS copy.
        self.assertFalse((dst / 'RomFS').exists())

    def test_classic_pack_has_no_mount_rows(self):
        dst, man, env = self.build_pack()
        self.assertNotIn('DM_ROMFS_MOUNT', env)
        self.assertNotIn('DM_MOUNT_KEYS', env)
        self.assertNotIn('romfs_mount', man)


if __name__ == '__main__':
    unittest.main()
