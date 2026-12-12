"""Modo Montaje Fases 4-5, porter side: --mount-romfs turns into the pack's
DM_ROMFS_MOUNT / DM_MOUNT_KEYS env rows and the manifest's romfs_mount, a
port that packs an update (or names a dump that is not its base) stays
classic with the reason said, and Fase 5's modules-in-cache stamp/prune
(porter/mount_cache.py) keeps only the modules. No keys or games: the dump
is an empty file, the pack a stub profile.
"""
import json
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace

from porter import datapack, mount_cache
from porter.phone_port import mount_light_stamp, mount_request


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
        kw.setdefault('romfs_at', str(romfs_at))
        man = datapack.build(dst, profile=stub_profile(), version='v0', display='1.0',
                             patched=patched, romfs=None,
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

    def test_modules_in_cache_pack_has_no_fallback_row(self):
        # Fase 5: the extracted RomFS was pruned, so env.txt names no
        # DM_ROMFS fallback folder; the dump is the only rom there is.
        dst, man, env = self.build_pack(romfs_at=None, romfs_mount='/games/game.nsp',
                                        mount_keys='/switch/prod.keys')
        self.assertIn('DM_ROMFS_MOUNT=/games/game.nsp\n', env)
        self.assertNotIn('DM_ROMFS=', env)
        self.assertEqual(man['romfs_mount'], '/games/game.nsp')

    def test_classic_pack_has_no_mount_rows(self):
        dst, man, env = self.build_pack()
        self.assertNotIn('DM_ROMFS_MOUNT', env)
        self.assertNotIn('DM_MOUNT_KEYS', env)
        self.assertNotIn('romfs_mount', man)


class ModulesInCache(unittest.TestCase):
    """Fase 5: the stamp a mounted preparation leaves, the prune that frees
    the extracted RomFS, and when a later preparation may reuse them."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        d = Path(self.tmp.name)
        self.work = d / '0100ABCD12340000_build'
        self.dump = d / 'game.nsp'
        self.dump.write_bytes(b'dump')
        game = self.work / 'extract' / 'v0'
        (game / 'ExeFS').mkdir(parents=True)
        (game / 'ExeFS' / 'main').write_bytes(b'module')
        (game / 'control.nacp').write_bytes(b'nacp')
        (game / 'RomFS').mkdir()
        (game / 'RomFS' / 'data.bin').write_bytes(b'x' * 1000)
        patched = self.work / 'android' / 'patched_v0_android'
        patched.mkdir(parents=True)
        (patched / 'main.patched.bin').write_bytes(b'patched')
        pkg = self.work / 'shader' / 'pkg'
        pkg.mkdir(parents=True)
        (pkg / 'shaders.bin').write_bytes(b'shaders')
        fp = mount_cache.dump_fingerprint(self.dump)
        mount_cache.write_stamp(self.work, {
            'title_id': '0100ABCD12340000', 'version': 'v0',
            'dump': str(self.dump), 'dump_size': fp['size'],
            'dump_mtime_ns': fp['mtime_ns'], 'gl': False,
            'modules': ['main'], 'nros': [], 'aoc': False, 'sysdata': False})

    def test_prune_frees_romfs_and_keeps_modules(self):
        freed = mount_cache.prune_extracted_romfs(self.work)
        self.assertEqual(freed, 1000)
        game = self.work / 'extract' / 'v0'
        self.assertFalse((game / 'RomFS').exists())
        self.assertTrue((game / 'ExeFS' / 'main').is_file())
        self.assertTrue((game / 'control.nacp').is_file())

    def test_stamp_reuse_needs_same_dump_and_whole_cache(self):
        stamp = mount_light_stamp(self.work, self.dump, '0100ABCD12340000', 'v0')
        self.assertIsNotNone(stamp)
        # Another version, another game: no reuse.
        self.assertIsNone(mount_light_stamp(self.work, self.dump, '0100ABCD12340000', 'v1'))
        self.assertIsNone(mount_light_stamp(self.work, self.dump, '0100ABCD12348000', 'v0'))
        # The dump changed: no reuse, the preparation extracts again.
        self.dump.write_bytes(b'dump, but different')
        self.assertIsNone(mount_light_stamp(self.work, self.dump, '0100ABCD12340000', 'v0'))

    def test_missing_cache_piece_means_full_preparation(self):
        (self.work / 'android' / 'patched_v0_android' / 'main.patched.bin').unlink()
        self.assertIsNone(mount_light_stamp(self.work, self.dump, '0100ABCD12340000', 'v0'))

    def test_broken_stamp_is_no_stamp(self):
        (self.work / mount_cache.STAMP).write_text('{broken', encoding='utf-8')
        self.assertIsNone(mount_cache.read_stamp(self.work))
        self.assertIsNone(mount_light_stamp(self.work, self.dump, '0100ABCD12340000', 'v0'))


if __name__ == '__main__':
    unittest.main()
