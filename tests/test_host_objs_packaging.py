# Ruta en el repo: tests/test_host_objs_packaging.py
# The host's precompiled objects in the environment (jugar-sin-portear,
# Fase 1): build_assets.py --host-objs stages them under tool/host-objs/
# <fingerprint>/, validated against their own manifest, and the environment's
# fingerprint covers them, so a build that stages them packs a different
# environment from one that does not. No NDK, no network, no payload: the
# objects here are fake bytes with a hand-built manifest (python -m unittest
# discover tests).
import hashlib, importlib.util, json, tempfile, unittest
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
BUILD_ASSETS = REPO / 'packaging' / 'android-apk' / 'build_assets.py'
HOST_OBJS = REPO / 'nxnative' / 'dm' / 'android' / 'host_objs.py'

spec = importlib.util.spec_from_file_location('build_assets', str(BUILD_ASSETS))
build_assets = importlib.util.module_from_spec(spec)
spec.loader.exec_module(build_assets)

spec = importlib.util.spec_from_file_location('host_objs', str(HOST_OBJS))
host_objs = importlib.util.module_from_spec(spec)
spec.loader.exec_module(host_objs)


def make_host_objs(root, fingerprint='a' * 64):
    """A minimal host-objs directory: two fake objects and their manifest."""
    fp_dir = root / fingerprint
    (fp_dir / 'obj').mkdir(parents=True)
    objects = []
    for name, source, data in (('android_gfx_vk_dq.c.o', 'android/gfx_vk_dq.c', b'\x7fELFfake1'),
                               ('host_hle.c.o', 'host/hle.c', b'\x7fELFfake2')):
        (fp_dir / 'obj' / name).write_bytes(data)
        objects.append({'source': source, 'object': name,
                        'sha256': hashlib.sha256(data).hexdigest(), 'size': len(data)})
    manifest = {'format': host_objs.MANIFEST_FORMAT, 'fingerprint': fingerprint,
                'stub_game': '0100F43008C44000',
                'ndk': {'revision': host_objs.NDK_REVISION, 'api': '31'},
                'objects': objects}
    (fp_dir / host_objs.MANIFEST_NAME).write_text(json.dumps(manifest, indent=2) + '\n', encoding='utf-8')
    return fp_dir, manifest


class StageHostObjsTests(unittest.TestCase):
    def test_stage_copies_the_fingerprint_directory(self):
        """The objects land under tool/host-objs/<fingerprint>/ with the
        manifest, byte for byte."""
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            fp_dir, manifest = make_host_objs(tmp / 'host-objs')
            tool = tmp / 'tool'
            tool.mkdir()
            build_assets.stage_host_objs(tmp / 'host-objs', tool)
            dst = tool / 'host-objs' / manifest['fingerprint']
            self.assertTrue((dst / host_objs.MANIFEST_NAME).is_file())
            for o in manifest['objects']:
                self.assertEqual((dst / 'obj' / o['object']).read_bytes(),
                                 (fp_dir / 'obj' / o['object']).read_bytes())

    def test_stage_rejects_two_fingerprint_directories(self):
        """Two builds' outputs in one directory stop the pack: the staging
        must not guess which one the phone gets."""
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            make_host_objs(tmp / 'host-objs', 'a' * 64)
            make_host_objs(tmp / 'host-objs', 'b' * 64)
            with self.assertRaises(SystemExit):
                build_assets.stage_host_objs(tmp / 'host-objs', tmp / 'tool')

    def test_stage_rejects_a_tampered_object(self):
        """An object whose bytes do not match the manifest stops the pack
        here, not on the phone."""
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            fp_dir, _ = make_host_objs(tmp / 'host-objs')
            (fp_dir / 'obj' / 'host_hle.c.o').write_bytes(b'\x7fELFtampered')
            with self.assertRaises(SystemExit):
                build_assets.stage_host_objs(tmp / 'host-objs', tmp / 'tool')

    def test_stage_rejects_a_directory_name_that_is_not_the_fingerprint(self):
        """The directory's name must be the fingerprint its manifest says."""
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            fp_dir, manifest = make_host_objs(tmp / 'host-objs', 'b' * 64)
            manifest['fingerprint'] = 'a' * 64
            (fp_dir / host_objs.MANIFEST_NAME).write_text(json.dumps(manifest, indent=2) + '\n', encoding='utf-8')
            with self.assertRaises(SystemExit):
                build_assets.stage_host_objs(tmp / 'host-objs', tmp / 'tool')

    def test_stage_replaces_a_previous_staging(self):
        """A second staging of the same fingerprint replaces the old files
        instead of merging with them."""
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            fp_dir, manifest = make_host_objs(tmp / 'host-objs')
            tool = tmp / 'tool'
            tool.mkdir()
            build_assets.stage_host_objs(tmp / 'host-objs', tool)
            (tool / 'host-objs' / manifest['fingerprint'] / 'stale.txt').write_text('stale', encoding='utf-8')
            build_assets.stage_host_objs(tmp / 'host-objs', tool)
            self.assertFalse((tool / 'host-objs' / manifest['fingerprint'] / 'stale.txt').exists())


class EnvFingerprintTests(unittest.TestCase):
    def test_fingerprint_covers_the_host_objects(self):
        """The environment's fingerprint changes when the host objects are
        staged, and again when a file inside them changes: a stale
        environment is never reused for a build with different objects."""
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            payload = tmp / 'payload.tar.gz'
            payload.write_bytes(b'fake payload')
            cache = tmp / 'cache'
            cache.mkdir()
            base = build_assets.env_fingerprint(payload, cache)
            fp_dir, _ = make_host_objs(tmp / 'host-objs')
            staged = build_assets.env_fingerprint(payload, cache, tmp / 'host-objs')
            self.assertNotEqual(base, staged)
            (fp_dir / 'obj' / 'host_hle.c.o').write_bytes(b'\x7fELFchanged')
            changed = build_assets.env_fingerprint(payload, cache, tmp / 'host-objs')
            self.assertNotEqual(staged, changed)


if __name__ == '__main__':
    unittest.main()
