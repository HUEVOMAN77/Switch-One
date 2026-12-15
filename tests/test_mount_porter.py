"""Modo Montaje Fases 4-6, porter side: --mount-romfs turns into the pack's
DM_ROMFS_MOUNT / DM_MOUNT_KEYS env rows and the manifest's romfs_mount
(Fase 6: the base + newest update + DLC dump list, DLC owned indices with
no aoc folder), a dump that is not the packed base (or a missing layer)
stays classic with the reason said, and Fase 5's modules-in-cache
stamp/prune (porter/mount_cache.py) keeps only the modules. No keys or
games: the dumps are empty files, the pack a stub profile.
"""
import json
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace

from porter import datapack, mount_cache
from porter.phone_port import Options, mount_env_value, mount_light_stamp, mount_request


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

    def test_base_dump_mounts_and_dlc_joins_the_list(self):
        fam = {'base': self.base, 'updates': [], 'dlc': [(0x0100ABCD12341003, 0, self.dlc)]}
        dumps, why = mount_request(str(self.base), fam)
        self.assertEqual(dumps, [self.base.resolve(), self.dlc.resolve()])
        self.assertEqual(why, '')

    def test_an_update_joins_the_list_newest_only(self):
        older = Path(self.tmp.name) / 'update-old.nsp'
        older.write_bytes(b'old')
        fam = {'base': self.base,
               'updates': [(65536, older), (131072, self.update)], 'dlc': []}
        dumps, why = mount_request(str(self.base), fam)
        self.assertEqual(dumps, [self.base.resolve(), self.update.resolve()])
        self.assertEqual(mount_env_value(dumps),
                         f'{self.base.resolve()}:{self.update.resolve()}')

    def test_a_merged_base_plus_update_is_named_once(self):
        fam = {'base': self.base, 'updates': [(65536, self.base)],
               'dlc': [(0x0100ABCD12341003, 0, self.base)]}
        dumps, why = mount_request(str(self.base), fam)
        self.assertEqual(dumps, [self.base.resolve()])

    def test_a_missing_layer_stays_classic_with_the_reason(self):
        fam = {'base': self.base, 'updates': [(65536, self.update)], 'dlc': []}
        self.update.unlink()
        dumps, why = mount_request(str(self.base), fam)
        self.assertIsNone(dumps)
        self.assertIn('not there', why)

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

    def test_mounted_dlc_pack_names_owned_indices_without_aoc_folder(self):
        # Fase 6: DLC read from the original dumps; env.txt names the owned
        # indices (no extracted folder to list) and the manifest agrees.
        dst, man, env = self.build_pack(
            romfs_at=None,
            romfs_mount='/games/game.nsp:/games/update.nsp:/games/dlc.nsp',
            mount_keys='/switch/prod.keys', aoc_mounted=[3])
        self.assertIn('DM_ROMFS_MOUNT=/games/game.nsp:/games/update.nsp:/games/dlc.nsp\n', env)
        self.assertIn('DM_AOC_OWNED=3\n', env)
        self.assertNotIn('DM_AOC_DIR', env)
        self.assertEqual(man['dlc'], [3])
        self.assertFalse((dst / 'aoc').exists())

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

    def test_prune_mounted_dlc_frees_aoc_too(self):
        aoc = self.work / 'aoc' / '3'
        aoc.mkdir(parents=True)
        (aoc / 'extra.bin').write_bytes(b'y' * 500)
        freed = mount_cache.prune_extracted_romfs(self.work, prune_aoc=True)
        self.assertEqual(freed, 1500)
        self.assertFalse((self.work / 'aoc').exists())

    def test_stamp_matches_the_whole_dump_list(self):
        update = Path(self.tmp.name) / 'update.nsp'
        update.write_bytes(b'update')
        stamp = mount_cache.read_stamp(self.work)
        # The Fase 5 stamp (base only) does not match a layered list...
        self.assertFalse(mount_cache.stamp_matches(
            stamp, [self.dump, update], '0100ABCD12340000'))
        # ...and a layered stamp stops matching when any layer changes.
        stamp['dumps'] = [{'path': str(d), **mount_cache.dump_fingerprint(d)}
                          for d in (self.dump, update)]
        self.assertTrue(mount_cache.stamp_matches(
            stamp, [self.dump, update], '0100ABCD12340000'))
        update.write_bytes(b'update, changed')
        self.assertFalse(mount_cache.stamp_matches(
            stamp, [self.dump, update], '0100ABCD12340000'))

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

    def test_keep_extracted_prunes_only_mounted_dlc(self):
        # Polish: converting a prepared classic pack keeps its extracted
        # RomFS as the visible fallback until the mount is verified in
        # play; mounted DLC alone still prunes.
        aoc = self.work / 'aoc' / '3'
        aoc.mkdir(parents=True)
        (aoc / 'extra.bin').write_bytes(b'y' * 500)
        freed = mount_cache.prune_extracted_aoc(self.work)
        self.assertEqual(freed, 500)
        self.assertFalse((self.work / 'aoc').exists())
        self.assertTrue((self.work / 'extract' / 'v0' / 'RomFS' / 'data.bin').is_file())
        self.assertEqual(mount_cache.prune_extracted_aoc(self.work), 0)

    def test_keep_extracted_is_off_by_default(self):
        # The classic and plain mounted paths are unchanged without the
        # explicit flag: the extracted RomFS still prunes at pack time.
        self.assertFalse(Options(folder=self.work).mount_keep_extracted)


if __name__ == '__main__':
    unittest.main()
