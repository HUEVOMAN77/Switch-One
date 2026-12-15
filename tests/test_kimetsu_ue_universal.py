# Ruta en el repo: tests/test_kimetsu_ue_universal.py
"""KYVREN Kimetsu (0100309016E7A000): shaders Unreal en IoStore UE4 sin arrancar el juego, y el bundle
solo-capturados cuando el descubrimiento no encuentra ninguno.

Lo que se sostiene sin teléfono ni archivos del juego: una biblioteca IoStore de TOC viejo (v3, tipos de
chunk UE4) se descubre por la estructura de su tabla y se decodifica entera si sus bloques/grupos están
guardados o en LZ4; un chunk que no es biblioteca no se reclama; el interruptor apaga la sonda; en el
porter universal, un stream Oodle aborta el decode UE sin llamar al decodificador del juego; y los
capturados válidos se traducen solos (sin stamp, sin publicar a la caché compartida) mientras que sin
capturados o con el interruptor apagado no se toca nada.
"""
import hashlib, json, os, struct, sys, tempfile, types, unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
from porter import phone_port            # noqa: E402
from porter.upstream import uepak        # noqa: E402


def library_table(group_id, shaders):
    """Una tabla de biblioteca v1 (la que io_archive parsea) con un grupo: shaders = [(offset, frecuencia)]"""
    out = struct.pack('<I', 1)
    out += struct.pack('<I', 1) + b'M' * 20                    # shader map hashes
    out += struct.pack('<I', len(shaders)) + b'S' * 20 * len(shaders)
    out += struct.pack('<I', 1) + group_id                     # group chunk IDs
    out += struct.pack('<I', 1) + struct.pack('<II', 0, len(shaders))   # map entries
    ents = [(off << 34) | (0 << 4) | fr for off, fr in shaders]
    out += struct.pack('<I', len(ents)) + struct.pack(f'<{len(ents)}Q', *ents)
    return out


def write_toc(root, version=3, group=b'LSLG' + b'x' * 60, group_raw=None, group_stored=None,
              extra_chunk=b'not a shader library at all, just bytes........'):
    """Un contenedor IoStore sintético: chunk biblioteca (tipo UE4 desconocido, 12), chunk grupo y un
    chunk cualquiera. Bloques guardados (método 0), un bloque por chunk."""
    group_id = bytes(range(12)); group_id = group_id[:11] + bytes([13])
    lib_id = bytes(range(12, 24)); lib_id = lib_id[:11] + bytes([12])
    other_id = bytes(range(24, 36)); other_id = other_id[:11] + bytes([2])
    raw = group_raw if group_raw is not None else len(group)
    stored = group_stored if group_stored is not None else len(group)
    table = library_table(group_id, [(0, 0)])
    table += struct.pack('<I', 1) + struct.pack('<IIII', 0, 1, raw, stored)   # group entries
    table += struct.pack('<I', 1) + struct.pack('<I', 0)                       # shader indices
    chunks = [(lib_id, table), (group_id, group), (other_id, extra_chunk)]
    block_size = 4096
    # stream lógico: cada chunk en su propio bloque
    ranges, blocks, ucas = [], [], bytearray()
    for cid, data in chunks:
        off = len(blocks) * block_size
        ranges.append((off, len(data)))
        blocks.append((len(ucas), len(data), len(data), 0))
        ucas += data
    header = bytearray(144)
    header[:16] = uepak.TOC_MAGIC
    header[16] = version
    struct.pack_into('<9I', header, 20, 144, len(chunks), len(blocks), 12, 0, 0, block_size, 0, 1)
    toc = bytes(header)
    toc += b''.join(cid for cid, _ in chunks)
    for off, ln in ranges:
        toc += off.to_bytes(5, 'big') + ln.to_bytes(5, 'big')
    for at, size, rawb, meth in blocks:
        toc += at.to_bytes(5, 'little') + size.to_bytes(3, 'little') + rawb.to_bytes(3, 'little') + bytes([meth])
    (root / 'pakchunk0-Switch.utoc').write_bytes(toc)
    (root / 'pakchunk0-Switch.ucas').write_bytes(bytes(ucas))
    return root / 'pakchunk0-Switch.utoc'


class Ue4IoStoreDiscovery(unittest.TestCase):
    def test_old_toc_library_found_by_structure_and_decoded_stored(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td); toc_path = write_toc(root)
            toc = uepak.Toc(str(toc_path))
            self.assertEqual(toc.version, 3)
            self.assertEqual(toc.of_type(uepak.IO_SHADER_LIBRARY), [])   # el hueco de hoy
            self.assertEqual(toc.shader_library_chunks(), [0])
            self.assertEqual(uepak.io_shader_tocs(str(root)), [str(toc_path)])
            archive = uepak.io_archive(toc, 0, decode=None)              # sin decodificador del juego
            a = uepak.archive(archive)
            self.assertEqual(len(a['shaders']), 1)
            off, size, raw, fr = a['shaders'][0]
            self.assertEqual(archive[a['code'] + off:a['code'] + off + size][:4], b'LSLG')

    def test_lz4_group_needs_no_game_decoder(self):
        import lz4.block
        plain = b'LSLG' + bytes(range(256)) * 4
        comp = lz4.block.compress(plain, store_size=False)
        self.assertLess(len(comp), len(plain))
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            toc_path = write_toc(root, group=comp, group_raw=len(plain), group_stored=len(comp))
            toc = uepak.Toc(str(toc_path))
            archive = uepak.io_archive(toc, 0, decode=None)
            a = uepak.archive(archive)
            off, size, raw, fr = a['shaders'][0]
            self.assertEqual(archive[a['code'] + off:a['code'] + off + size], plain)

    def test_non_library_chunk_is_not_claimed_and_switch_disables_probe(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td); toc_path = write_toc(root, extra_chunk=b'\x01\x00\x00\x00' + b'z' * 200)
            toc = uepak.Toc(str(toc_path))
            self.assertEqual(toc.shader_library_chunks(), [0])   # solo la biblioteca, no el chunk falso
            with mock.patch.dict(os.environ, {'KYVREN_UE4_IOSTORE': '0'}):
                self.assertEqual(toc.shader_library_chunks(), [])
                self.assertEqual(uepak.io_shader_tocs(str(root)), [])


class UniversalUeNoGameDecoder(unittest.TestCase):
    def port(self, root):
        p = phone_port.PhonePort.__new__(phone_port.PhonePort)
        d = root / 'v1'; (d / 'RomFS').mkdir(parents=True); (d / 'ExeFS').mkdir()
        p.dirs, p.versions, p.work, p.logs = {'v1': d}, ['v1'], root / 'work', root / 'logs'
        p.ue_no_game_decoder, p.oodle_where = True, ''
        p.oodle_job = mock.Mock(side_effect=AssertionError('el decodificador del juego no debe correr'))
        return p

    def test_oodle_stream_aborts_cleanly_without_game_decoder(self):
        with tempfile.TemporaryDirectory() as td:
            p = self.port(Path(td))
            def job(romfs, main, work, decode=None, progress=None):
                decode(b'oodle-stream', 64)          # uepak pide un stream: eso ya es Oodle
                return [{'name': 'x', 'shaders': 1, 'compression': 'IoStore, decoded'}], 0
            with mock.patch.object(phone_port.uepak, 'job', job), \
                 mock.patch.object(phone_port.nsp, 'ue_stamp', return_value='stamp'), \
                 mock.patch.object(phone_port.PROG, 'add'), \
                 mock.patch.object(phone_port.PROG, 'stage'), \
                 mock.patch.object(phone_port.PROG, 'set'), \
                 mock.patch.object(phone_port.PROG, 'end'):
                p.device_ue()                        # no levanta, no escribe ue_shaders
            self.assertFalse((p.dirs['v1'] / 'ue_shaders').exists())
            p.oodle_job.assert_not_called()

    def test_switches_default_on_and_off_by_name(self):
        with mock.patch.dict(os.environ, {}, clear=True):
            self.assertTrue(phone_port.kyvren_switch('KYVREN_UE_UNIVERSAL'))
            self.assertTrue(phone_port.kyvren_switch('KYVREN_CAPTURE_BUNDLE'))
        with mock.patch.dict(os.environ, {'KYVREN_UE_UNIVERSAL': '0'}):
            self.assertFalse(phone_port.kyvren_switch('KYVREN_UE_UNIVERSAL'))


class CaptureOnlyBundle(unittest.TestCase):
    def capture(self, cap, body=b'control+code'):
        cap.mkdir(parents=True, exist_ok=True)
        name = hashlib.sha256(body).hexdigest()[:16] + '.bin'
        (cap / name).write_bytes(b'DMSC' + struct.pack('<2I', 7, len(body) - 7) + body)
        return name[:16]

    def port(self, root):
        p = phone_port.PhonePort.__new__(phone_port.PhonePort)
        p.aw, p.work, p.logs, p.env, p.work_root = root / 'aw', root / 'work', root / 'logs', {}, None
        p.o = types.SimpleNamespace(low_mem=False, jobs=0)
        p.tools = {'dotnet': 'dotnet'}
        p.translator = lambda: (Path('dmsh_xlate.dll'), 'xkey')
        p.translation_workers = lambda: (2, 4096)
        return p

    def test_no_captures_or_switch_off_touches_nothing(self):
        with tempfile.TemporaryDirectory() as td:
            p = self.port(Path(td))
            self.assertFalse(p._capture_only_bundle(RuntimeError('split: shaders 0')))
            self.capture(p.aw / 'captured_shaders')
            with mock.patch.dict(os.environ, {'KYVREN_CAPTURE_BUNDLE': '0'}):
                self.assertFalse(p._capture_only_bundle(RuntimeError('split: shaders 0')))
            self.assertFalse((p.aw / 'shaders.dmsv').exists())

    def test_captures_translate_alone_without_stamp(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td); p = self.port(root)
            key = self.capture(p.aw / 'captured_shaders')
            (p.aw / 'shaders.dmsv.key').parent.mkdir(parents=True, exist_ok=True)
            (p.aw / 'shaders.dmsv.key').write_text('old receipt')
            fake_products = types.SimpleNamespace(check_bundle=lambda path, report: (1, 1, True))
            def run(cmd, log, env=None, on_line=None):
                self.assertIn('--keys', cmd); self.assertIn(key, cmd[cmd.index('--keys') + 1])
                out = Path(cmd[3]); out.write_bytes(b'bundle')
                Path(str(out) + '.report.json').write_text(json.dumps({'schema': 1}))
            with mock.patch.dict(sys.modules, {'shader_products': fake_products}), \
                 mock.patch.object(phone_port.nsp, 'run', run), \
                 mock.patch.object(phone_port.PROG, 'set'), \
                 mock.patch.object(phone_port.PROG, 'end'):
                self.assertTrue(p._capture_only_bundle(RuntimeError('split: shaders 0')))
            self.assertEqual(p.dmsv, p.aw / 'shaders.dmsv')
            self.assertEqual((p.aw / 'shaders.dmsv').read_bytes(), b'bundle')
            self.assertFalse((p.aw / 'shaders.dmsv.key').exists())   # sin stamp: reintenta descubrir


if __name__ == '__main__':
    unittest.main()
