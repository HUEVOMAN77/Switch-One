# Ruta en el repo: tests/test_universal.py
"""The universal layer: a game loads without a profile (Fase 1), its base services answer (Fase 2), its
shaders are discovered in its own files and translated with no profile table (Fase 3), it sounds and
plays its movies with no profile row (Fase 4), and it holds many games: one-line exceptions, failure
recovery from the previous run's log, a shared shader cache and the compatibility list (Fase 5), and the product finish: honest beta
wording in the app and the README, and the compatibility table shown from its TSV (Fase 6).

What is held together here, without a phone or a game file: the pack's game.cfg keys are exactly the host's table
(dm/host/dm_game_cfg.c cfg_keys), the deductions a pack must state are refused when missing, only run-time keys travel,
the data pack carries game.cfg and says universal in its manifest (and no profile), the CLI's --universal reaches the
port's options, and a universal pack's runtime rebuild builds the universal host instead of looking for a profile.
The host side itself (the accessors, the safe service answers, the missing-shader log) is C: build.py --universal
--only-compile covers its compilation, and the Nova 10 run is the phase's proof.
"""
import hashlib, json, os, re, struct, tempfile, unittest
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
            self.assertFalse((dst / 'shaders.dmsv').exists(), 'no bundle passed, none written (Fase 3 passes the translated one)')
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



class UniversalShaders(unittest.TestCase):
    """Fase 3: graphics without a shader table."""

    def test_captures_merge_into_the_build_folder(self):
        # A shader no game file holds is captured in the pack at its first use; the pack is rebuilt whole, so the
        # captures must move into the build folder or the rebuild that would translate them deletes them.
        with tempfile.TemporaryDirectory() as t:
            root = Path(t)
            pack, build = root / 'pack' / 'captured_shaders', root / 'build' / 'captured_shaders'
            pack.mkdir(parents=True); build.mkdir(parents=True)

            def capture(body):
                # Una captura real: DMSC + largos + control/código, y el
                # nombre es el hash de ese cuerpo (shader_vk.py captured()).
                name = hashlib.sha256(body).hexdigest()[:16] + '.bin'
                data = b'DMSC' + struct.pack('<2I', len(body), 0) + body
                return name, data

            new_name, new_data = capture(b'control-new')
            kept_name, kept_data = capture(b'control-kept')
            (pack / new_name).write_bytes(new_data)
            (pack / kept_name).write_bytes(kept_data)
            (build / kept_name).write_bytes(kept_data)
            (pack / 'notes.txt').write_bytes(b'not a capture')
            (pack / (new_name + '.part')).write_bytes(b'half a capture')
            got = universal.merge_captures(pack, build)
            self.assertEqual(got, [new_name])
            self.assertEqual((build / new_name).read_bytes(), new_data)
            self.assertEqual((build / kept_name).read_bytes(), kept_data,
                             'a capture already in the build folder stays as it is')
            self.assertFalse((build / 'notes.txt').exists())
            self.assertEqual(universal.merge_captures(root / 'missing', build), [], 'no pack captures is not an error')
            self.assertEqual(universal.merge_captures(pack, build), [], 'merging again brings nothing new')
            # Una copia corrupta en destino no se queda para siempre por
            # tener el nombre: la entera la reemplaza. Y una captura que no
            # hashea a su nombre no entra al pool.
            (build / new_name).write_bytes(b'DMSC-corrupt')
            self.assertEqual(universal.merge_captures(pack, build), [new_name])
            self.assertEqual((build / new_name).read_bytes(), new_data)
            (pack / '0123456789abcdef.bin').write_bytes(b'DMSC-not-its-hash')
            self.assertEqual(universal.merge_captures(pack, build), [])
            self.assertFalse((build / '0123456789abcdef.bin').exists())

    def _port(self):
        from porter.phone_port import Options, PhonePort
        port = PhonePort.__new__(PhonePort)
        port.o = Options(folder=Path('/game'), universal=True)
        port.gl = False
        return port

    def test_universal_shaders_translate_without_a_table(self):
        port = self._port()
        port._shaders_translated = lambda: setattr(port, 'dmsv', Path('/pack/shaders.dmsv'))
        port.shaders()
        self.assertEqual(port.dmsv, Path('/pack/shaders.dmsv'))

    def test_universal_shaders_best_effort(self):
        # A game whose shaders cannot be discovered or translated still gets its pack (no bundle): it loads, the
        # host captures each missing shader at its first use, and the next universal pack translates the captures.
        from porter.upstream import BuildError
        port = self._port()
        def fail():
            raise BuildError('the shader split found no shaders in main or the RomFS')
        port._shaders_translated = fail
        port.shaders()   # must not raise
        self.assertIsNone(port.dmsv)

    def test_pull_captures_merges_the_pack_first(self):
        from porter import pipeline
        from porter.phone_port import PhonePort
        with tempfile.TemporaryDirectory() as t:
            root = Path(t)
            pack = root / 'pack'; (pack / 'captured_shaders').mkdir(parents=True)
            body = b'control-captured'
            name = hashlib.sha256(body).hexdigest()[:16] + '.bin'
            data = b'DMSC' + struct.pack('<2I', len(body), 0) + body
            (pack / 'captured_shaders' / name).write_bytes(data)
            port = self._port()
            port.aw = root / 'build' / 'android'; port.aw.mkdir(parents=True)
            port.data_dir = lambda: pack
            with mock.patch.object(pipeline.Port, 'pull_captures', lambda self: None):
                PhonePort.pull_captures(port)
            self.assertEqual((port.aw / 'captured_shaders' / name).read_bytes(), data)


class UniversalSoundVideo(unittest.TestCase):
    """Fase 4: sound and video with no profile."""

    def test_env_rows_are_the_movie_fast_path_and_pass_the_registry(self):
        # The one host switch a profile used to state for movies (bit-exact NEON NV12->RGBA + whole-GOB copies):
        # a universal pack states it itself, and settings.tsv owns the row at a scope the porter may set.
        self.assertEqual(universal.ENV_ROWS, ('DM_MOVIE_FAST=1',))
        import sys
        sys.path.insert(0, str(REPO / 'nxnative' / 'dm' / 'android' / 'tools'))
        import settings_registry
        self.assertFalse(settings_registry.check_env(list(universal.ENV_ROWS), ('profile', 'porter'), 'env.txt '))
        phone_port = (REPO / 'porter' / 'phone_port.py').read_text(encoding='utf-8')
        self.assertEqual(phone_port.count('self.universal_env()'), 2,
                         'the rows are checked early and written into the pack (check_env_early + data, Fase 5 helper)')

    def test_pack_carries_the_env_rows(self):
        class Profile:
            id = ROWS['title_id']; name = ROWS['name']; package = 'org.nx2a.t01002b30028f6000'
            env = []; settings = {}; requires = []
        with tempfile.TemporaryDirectory() as t:
            root = Path(t)
            patched = root / 'patched'; patched.mkdir()
            (patched / 'main').write_bytes(b'main')
            dst = root / 'pack'
            datapack.build(dst, profile=Profile(), version='v0', display='1.4.1.1',
                           patched=patched, romfs=None, shaders=None,
                           game_cfg=universal.game_cfg(ROWS, 'nvn'), env=list(universal.ENV_ROWS))
            self.assertIn('DM_MOVIE_FAST=1', (dst / 'env.txt').read_text(encoding='utf-8').splitlines())

    def test_audio_out_refuses_or_falls_back_instead_of_dying(self):
        # Celeste's FMOD opens the default out; an unknown game probing another rate, too many channels, a ninth
        # output or a device unit that will not set up must get a refusal or the silent sink, not a dead app.
        audio = (REPO / 'nxnative' / 'dm' / 'host' / 'hle_audio.c').read_text(encoding='utf-8')
        for gone in ('die("AudioOut sample rate', 'die("more than %d AudioOuts', 'die("AudioUnit setup'):
            self.assertNotIn(gone, audio)
        self.assertIn('outside the host\'s 1-8 channels / 8-192 kHz', audio)
        self.assertIn('this output plays to the silent sink', audio)
        self.assertIn('return ao(g)->rate', audio, 'the rate as opened is the rate reported and paced at')


class UniversalRobustness(unittest.TestCase):
    """Fase 5: exceptions of one line, recovery, the shared cache, the compatibility list."""

    def test_shipped_exceptions_are_one_line_each_and_pass_the_registry(self):
        text = (REPO / 'porter' / 'universal_exceptions.tsv').read_text(encoding='utf-8')
        adjustments = universal.parse_adjustments(text, 'exception')
        self.assertTrue(adjustments, 'the Fase 4 profile rows seed the table')
        import sys
        sys.path.insert(0, str(REPO / 'nxnative' / 'dm' / 'android' / 'tools'))
        import settings_registry
        env = [a.value for a in adjustments if a.kind == 'env'] + ['DM_ONLINE_SDK=1']
        self.assertFalse(settings_registry.check_env(env, ('profile', 'porter'), 'env.txt '))
        for adj in adjustments:
            self.assertEqual(universal.exceptions_for(adj.title_id), [a for a in adjustments if a.title_id == adj.title_id])
        self.assertEqual(universal.exceptions_for(ROWS['title_id']), [], 'Celeste needs no exception line')

    def test_exception_table_refuses_profiles_by_another_name(self):
        tid = ROWS['title_id']
        bad = [
            f'{tid}\tcfg\tmem_alias=0x1000\tevidence',                    # memory is deduced, never excepted
            f'{tid}\tcfg\ttitle_id={tid}\tevidence',                      # identity likewise
            f'{tid}\tenv\tDM_MOVIE_FAST=1\t',                             # no evidence, no line
            f'{tid}\tenv\tDM_MOVIE_FAST=1\tevidence\n{tid}\tenv\tDM_MOVIE_FAST=0\tother',   # one line per switch
            f'{tid.lower()}\tenv\tDM_MOVIE_FAST=1\tevidence',             # title IDs are uppercase hex
            '\n'.join(f'{tid}\tenv\tDM_X{i}=1\tevidence' for i in range(universal.MAX_EXCEPTION_LINES + 1)),
        ]
        for text in bad:
            with self.assertRaises(ValueError, msg=text):
                universal.parse_adjustments(text, 'exception')

    def test_adjustments_apply_over_the_deductions_with_notes(self):
        adjustments = universal.parse_adjustments(
            f"{ROWS['title_id']}\tcfg\ttex_flush_upload=on\tblack textures in the run log\n"
            f"{ROWS['title_id']}\tenv\tDM_MOVIE_AUDIO_SLOTS=32\tthe movie ring overflows\n"
            f"{ROWS['title_id']}\tsdk\tonline_sdk=1\tnull online object at start-up", 'exception')
        rows, env, notes, sdk = universal.apply_adjustments(ROWS, adjustments)
        self.assertEqual(rows['tex_flush_upload'], 'on')
        self.assertEqual(env, ['DM_MOVIE_AUDIO_SLOTS=32', 'DM_ONLINE_SDK=1'])
        self.assertTrue(sdk)
        self.assertEqual(len(notes), 3)
        cfg = universal.game_cfg(rows, 'nvn', notes=notes)
        self.assertIn('# exception: cfg tex_flush_upload=on', cfg)
        self.assertIn('tex_flush_upload=on', cfg)

    def test_recovery_from_the_previous_log(self):
        tid = ROWS['title_id']
        log = '[mem] AllocateAddressRegion 0x0 refused\nan online SDK (Epic Online Services), not loaded\n'
        new, meta, notes = universal.recovery_from_log(tid, log, [], set())
        self.assertEqual([(a.kind, a.value) for a in new], [('heap', '8'), ('sdk', 'online_sdk=1')])
        self.assertEqual(len(meta), 2)
        # The same log again adjusts nothing; a new failed log escalates the headroom one step, the SDK once.
        recorded, seen = universal.parse_recovery('\n'.join(meta + [a.line() for a in new]))
        self.assertEqual(universal.recovery_from_log(tid, log, recorded, seen)[0], [])
        new2, _, _ = universal.recovery_from_log(tid, log + 'again\n', recorded, seen)
        self.assertEqual([(a.kind, a.value) for a in new2], [('heap', '16')])
        rows, env, notes, sdk = universal.apply_adjustments(
            {**ROWS, 'sys_resource': '0x1000000'}, recorded + new2)
        self.assertEqual(int(rows['mem_alias'], 16), int(ROWS['mem_alias'], 16) + (16 << 30),
                         'the escalated headroom replaces the earned one, never adds to it')
        self.assertTrue(sdk)
        # No known signature, no adjustment: the table does not guess.
        self.assertEqual(universal.recovery_from_log(tid, 'a quiet log\n', [], set()), ([], [], []))
        # Shaders missing earns a note, not a line: the captures are translated by this pack.
        new3, meta3, notes3 = universal.recovery_from_log(tid, 'shader abc is not in the bundle\n', [], set())
        self.assertEqual(new3, [])
        self.assertIn('captured', notes3[0])

    def test_shared_bundle_cache_round_trip(self):
        with tempfile.TemporaryDirectory() as t:
            root = Path(t)
            cache = universal.shared_cache_dir(root)
            key = 'a' * 64
            dmsv, report = root / 'shaders.dmsv', root / 'shaders.dmsv.report.json'
            dmsv.write_bytes(b'DMSV'); report.write_text('{}', encoding='utf-8')
            self.assertTrue(universal.publish_bundle(cache, key, dmsv, report, '14 of 14 shaders'))
            self.assertFalse(universal.publish_bundle(cache, key, dmsv, report, 'again'), 'a slot already there stays')
            other, oreport = root / 'other' / 'shaders.dmsv', root / 'other' / 'shaders.dmsv.report.json'
            self.assertEqual(universal.fetch_bundle(cache, key, other, oreport), '14 of 14 shaders')
            self.assertEqual(other.read_bytes(), b'DMSV')
            self.assertIsNone(universal.fetch_bundle(cache, 'b' * 64, other, oreport))
            self.assertIsNone(universal.fetch_bundle(cache, 'not-a-key', other, oreport))
            self.assertFalse(universal.publish_bundle(cache, '../escape', dmsv, report, 'x'))
            # Un slot incompleto no bloquea la clave para siempre: publicar
            # de nuevo lo reemplaza entero.
            slot = cache / 'bundles' / 'bb' / ('b' * 64)
            slot.mkdir(parents=True)
            (slot / 'shaders.dmsv').write_bytes(b'half')
            self.assertTrue(universal.publish_bundle(cache, 'b' * 64, dmsv, report, 'whole again'))
            self.assertEqual(universal.fetch_bundle(cache, 'b' * 64, other, oreport), 'whole again')

    def test_compat_list_is_checked_evidence(self):
        self.assertEqual(universal.compat_rows(), [], 'no game run without a profile yet: the list starts empty')
        row = ('01002B30028F6000\tCeleste\t1.4.1.1\tHuawei Nova 10\tsystem\tpackage\tplayable\t60\tyes\tnone\t-\t'
               '2026-12-12\tprologue played, save kept')
        rows = universal.compat_rows(row + '\n')
        self.assertEqual(rows[0]['status'], 'playable')
        self.assertEqual(rows[0]['sound'], 'yes')
        for bad in (row.replace('playable', 'perfect'), row.replace('\t60\t', '\tfast\t'),
                    row.replace('2026-12-12', 'yesterday'), row + '\n' + row):
            with self.assertRaises(ValueError, msg=bad):
                universal.compat_rows(bad + '\n')

    def test_compat_table_shows_empty_until_a_real_run(self):
        # Fase 6: the README table is made from the TSV by docs/gen_tables.py, so a row appears only when a
        # real phone run was recorded; until then the table itself says the list is empty on purpose.
        import importlib.util
        spec = importlib.util.spec_from_file_location('gen_tables', REPO / 'docs/gen_tables.py')
        gen = importlib.util.module_from_spec(spec); spec.loader.exec_module(gen)
        self.assertIn('lista está vacía', gen.universal_compat_table())
        row = universal.compat_rows(
            '01002B30028F6000\tCeleste\t1.4.1.1\tHuawei Nova 10\tsystem\tpackage\tplayable\t60\tyes\tnone\t-\t'
            '2026-12-12\tprologue played, save kept\n')
        table = gen.universal_compat_table(row)
        for cell in ('Celeste', 'Huawei Nova 10', 'sistema', 'jugable', '60', 'no trae'):
            self.assertIn(cell, table)
        readme = (REPO / 'README.md').read_text(encoding='utf-8')
        self.assertIn(gen.UNIVERSAL_BEGIN, readme)
        self.assertIn(gen.universal_compat_table(), readme,
                      'README universal table is not what the TSV makes (run python docs/gen_tables.py)')

    def test_product_wording_is_honest_beta(self):
        # Fase 6: no surface promises a game proven without a profile, and every surface that offers the
        # route says what to do when it fails (rebuild once, then share the log).
        readme = (REPO / 'README.md').read_text(encoding='utf-8')
        for phrase in ('ningún juego está probado así en un teléfono', 'rehacé el paquete una vez',
                       'compartí el registro', 'dibujan con **Vulkan** no entran'):
            self.assertIn(phrase, readme)
        self.assertNotIn('carga cualquier juego sin perfil', readme)
        res = REPO / 'android/app/src/main/res'
        hints = {loc: (res / loc / 'strings.xml').read_text(encoding='utf-8')
                 for loc in ('values', 'values-es', 'values-zh')}
        for loc, text in hints.items():
            hint = re.search(r'name="builds_universal_hint">([^<]+)<', text).group(1)
            self.assertIn('Vulkan', hint, loc)
            guide = re.search(r'name="onb_guide_4_body">([^<]+)<', text).group(1)
            self.assertTrue(any(w in guide for w in ('sin portear', 'without porting', '无需移植')), loc)

    def test_phone_port_wires_exceptions_recovery_and_the_shared_cache(self):
        phone_port = (REPO / 'porter' / 'phone_port.py').read_text(encoding='utf-8')
        for needle in ('universal.exceptions_for(tid)', 'universal-recovery.tsv', 'universal_recovery_from_log',
                       'universal_shared_captures', 'universal.fetch_bundle', 'universal.publish_bundle',
                       'universal.apply_adjustments'):
            self.assertIn(needle, phone_port)


if __name__ == '__main__':
    unittest.main()
