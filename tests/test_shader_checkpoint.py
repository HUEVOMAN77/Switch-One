# Bounded shader batches and the resumable checkpoint (nxnative/dm/android/tools/shader_products.py, used by
# shader_vk.py; the checkpoint folder and the death reason live in porter/phone_port.py).
# Ori on an 8 GB phone: 52,638 shaders were cut into one share per worker -- thousands per .NET process -- so the
# system killed the stage at ~50%, the phone's screen restarted, and a retry retranslated from zero into the
# same kill. Now a batch is at most BATCH_SHADERS however large the game, each finished batch is checkpointed
# atomically, and a retry reuses the valid entries and retranslates only the rest.
import json
import shutil
import struct
import sys
import tempfile
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO))
sys.path.insert(0, str(REPO / 'nxnative/dm/android/tools'))
import shader_products   # noqa: E402
from porter.phone_port import prune_shader_checkpoints, shader_checkpoint, shader_death_reason   # noqa: E402

KEY = '0123456789abcdef'


def spirv(model=0):
    # A minimal module shader_products.validate_spirv accepts: header + OpEntryPoint for the stage's model
    return struct.pack('<5I', 0x07230203, 0x10000, 0, 100, 0) + struct.pack('<4I', 4 << 16 | 15, model, 1, 0)


def reflection(key=KEY, stage='vs'):
    return json.dumps({'key': key, 'stage': stage, 'cbufs': [], 'sbufs': [], 'textures': [], 'images': []})


class Batches(unittest.TestCase):
    def test_a_huge_game_is_cut_into_bounded_batches(self):
        selected = [f'{i:016x}' for i in range(52638)]   # Ori's count
        chunks = shader_products.batches(selected)
        self.assertTrue(all(0 < len(c) <= shader_products.BATCH_SHADERS for c in chunks))
        self.assertEqual(len(chunks), -(-len(selected) // shader_products.BATCH_SHADERS))
        self.assertEqual([k for c in chunks for k in c], selected)   # order kept, nothing lost or repeated

    def test_small_and_empty_selections(self):
        self.assertEqual(shader_products.batches([]), [])
        self.assertEqual(shader_products.batches(['a', 'b']), [['a', 'b']])
        self.assertEqual(shader_products.batches(['a', 'b', 'c'], size=2), [['a', 'b'], ['c']])

    def test_a_bad_size_is_refused(self):
        with self.assertRaises(ValueError):
            shader_products.batches(['a'], size=0)


class Checkpoint(unittest.TestCase):
    def setUp(self):
        self.d = Path(tempfile.mkdtemp(prefix='nx2a_test_checkpoint_'))
        self.work, self.ckpt = self.d / 'work', self.d / 'checkpoint'
        self.work.mkdir()
        self.job = {'key': KEY, 'stage': 'vs', 'code': '/tmp/somewhere/0123.bin', 'attr': {}}
        self.stem = shader_products.checkpoint_stem(KEY, self.job, b'code area')

    def tearDown(self):
        shutil.rmtree(self.d, ignore_errors=True)

    def write_output(self, spv=None, res=None):
        (self.work / f'{KEY}.spv').write_bytes(spirv() if spv is None else spv)
        (self.work / f'{KEY}.res.json').write_text(reflection() if res is None else res, encoding='utf-8')

    def test_a_valid_entry_is_reused_not_retranslated(self):
        self.write_output()
        self.assertTrue(shader_products.checkpoint_store(self.ckpt, self.work, KEY, self.stem))
        for suffix in ('.spv', '.res.json'):
            (self.work / f'{KEY}{suffix}').unlink()   # the next run's fresh work folder
        self.assertTrue(shader_products.checkpoint_restore(self.ckpt, self.work, KEY, 0, self.stem))
        self.assertEqual((self.work / f'{KEY}.spv').read_bytes(), spirv())
        self.assertEqual((self.work / f'{KEY}.res.json').read_text(encoding='utf-8'), reflection())

    def test_a_missing_entry_is_retranslated(self):
        self.assertFalse(shader_products.checkpoint_restore(self.ckpt, self.work, KEY, 0, self.stem))
        self.assertFalse((self.work / f'{KEY}.spv').exists())

    def test_a_kill_before_the_marker_is_retranslated(self):
        # The data files landed but the .ok commit marker did not: hashes cannot match, so no reuse
        self.write_output()
        self.assertTrue(shader_products.checkpoint_store(self.ckpt, self.work, KEY, self.stem))
        (self.ckpt / f'{self.stem}.ok').unlink()
        self.assertFalse(shader_products.checkpoint_restore(self.ckpt, self.work, KEY, 0, self.stem))

    def test_a_corrupted_entry_is_retranslated(self):
        self.write_output()
        self.assertTrue(shader_products.checkpoint_store(self.ckpt, self.work, KEY, self.stem))
        (self.ckpt / f'{self.stem}.spv').write_bytes(spirv()[:-4])   # truncated after the marker
        self.assertFalse(shader_products.checkpoint_restore(self.ckpt, self.work, KEY, 0, self.stem))
        self.assertFalse((self.work / f'{KEY}.spv').exists())

    def test_an_invalid_module_is_retranslated_even_with_a_matching_marker(self):
        # Stored whole (marker hashes match) but not a valid module for the stage: output() refuses it
        self.write_output(spv=spirv(model=4))   # a fragment entry point in a vertex shader's entry
        self.assertTrue(shader_products.checkpoint_store(self.ckpt, self.work, KEY, self.stem))
        self.assertFalse(shader_products.checkpoint_restore(self.ckpt, self.work, KEY, 0, self.stem))

    def test_a_wrong_reflection_identity_is_retranslated(self):
        self.write_output(res=reflection(key='fedcba9876543210'))
        self.assertTrue(shader_products.checkpoint_store(self.ckpt, self.work, KEY, self.stem))
        self.assertFalse(shader_products.checkpoint_restore(self.ckpt, self.work, KEY, 0, self.stem))

    def test_no_output_pair_stores_nothing(self):
        self.assertFalse(shader_products.checkpoint_store(self.ckpt, self.work, KEY, self.stem))
        (self.work / f'{KEY}.spv').write_bytes(spirv())   # the reflection never landed
        self.assertFalse(shader_products.checkpoint_store(self.ckpt, self.work, KEY, self.stem))

    def test_the_stem_follows_the_job_and_the_code_not_the_temp_path(self):
        same = shader_products.checkpoint_stem(KEY, {**self.job, 'code': '/elsewhere/x.bin'}, b'code area')
        self.assertEqual(same, self.stem)
        # A later pass retranslating the same key with a changed job must not reuse the earlier pass's output
        changed = shader_products.checkpoint_stem(KEY, {**self.job, 'attr': {'5': 'uint'}}, b'code area')
        self.assertNotEqual(changed, self.stem)
        self.assertNotEqual(shader_products.checkpoint_stem(KEY, self.job, b'other code'), self.stem)


class PorterSide(unittest.TestCase):
    def test_the_checkpoint_folder_is_keyed_on_the_inputs(self):
        d = Path('/build/shader')
        self.assertEqual(shader_checkpoint(d, 'a' * 64), d / 'checkpoint-aaaaaaaaaaaaaaaa')
        self.assertNotEqual(shader_checkpoint(d, 'a' * 64), shader_checkpoint(d, 'b' * 64))

    def test_stale_checkpoints_are_pruned_and_the_kept_one_survives(self):
        d = Path(tempfile.mkdtemp(prefix='nx2a_test_prune_'))
        try:
            keep = shader_checkpoint(d, 'a' * 64); keep.mkdir()
            stale = shader_checkpoint(d, 'b' * 64); stale.mkdir()
            (d / 'pkg').mkdir()
            prune_shader_checkpoints(d, keep=keep)
            self.assertTrue(keep.is_dir()); self.assertFalse(stale.exists()); self.assertTrue((d / 'pkg').is_dir())
            prune_shader_checkpoints(d)   # a finished bundle needs no checkpoint
            self.assertFalse(keep.exists())
        finally:
            shutil.rmtree(d, ignore_errors=True)

    def test_a_signal_death_says_so_in_spanish_and_promises_the_resume(self):
        for error in ('shader_vk.py exit code -9 (full output: android_shaders.log)',
                      'shader_vk.py exit code 137 (full output: android_shaders.log)',
                      'shader_vk.py exit code 1 (last red line: OutOfMemoryException)'):
            reason = shader_death_reason(error)
            self.assertIn('el sistema cerró la preparación de shaders', reason, error)
            self.assertIn('retoma donde quedó', reason, error)

    def test_an_ordinary_failure_keeps_its_own_message(self):
        self.assertIsNone(shader_death_reason('shader_vk.py exit code 1 (last red line: no shaders selected)'))
        self.assertIsNone(shader_death_reason('invalid shader export: no output'))


if __name__ == '__main__':
    unittest.main()
