# Ruta en el repo: tests/test_contenedor_nxzr.py
"""KYVREN 1.3 «CONTENEDOR VERIFICADO», Fase 3 (integración de la preparación):

- la raíz del fallo app_name: PhonePort nace con identidad y estado, así
  ningún camino (check_env_early tras inputs(), fps_wanted en módulos en
  caché, data_dir antes de extract()) llega a un atributo que todavía no
  existe;
- el default de la preparación universal es el contenedor NXZR
  (porter/stream_pack.py, una sola llamada desde phone_port.pack_container),
  el clásico es el respaldo/opción y el KVPK legado ya no es camino visible
  ni default (un --romfs-kvpk viejo se redirige al contenedor);
- el paquete resultante nombra el árbol con DM_ROMFS + DM_ROMFS_ZSTD=1 y el
  manifiesto registra el contenedor (datapack.build romfs_container=)."""
import io, json, os, sys, tempfile, types, unittest
from contextlib import redirect_stdout
from pathlib import Path
from types import SimpleNamespace
from unittest import mock

REPO = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO))
os.environ.setdefault('NX2A_HOME', tempfile.mkdtemp(prefix='nx2a_test_home_'))

from porter import datapack, phone_cli, phone_port   # noqa: E402


def make_port(tmp, **over):
    opts = phone_port.Options(Path(tmp), **over)
    return phone_port.PhonePort(opts)


class IdentidadDesdeElNacimiento(unittest.TestCase):
    def test_ningun_atributo_temprano_falta(self):
        with tempfile.TemporaryDirectory() as t:
            port = make_port(t, app=True, universal=True, romfs_kvpk=True)
            # el fallo del teléfono: check_env_early/data_dir antes de extract()
            self.assertEqual(port.app_name, '')
            self.assertTrue(str(port.data_dir()).endswith('-data'))
            port.check_env_early()   # sin ap, sin aw, sin app_name: no revienta
            for attr in ('display', 'lang', 'languages', 'package', 'pkg_ver',
                         'fps_env', 'fps_files', 'gl', 'derived', 'lost',
                         'universal_adjustments', 'learned', 'aoc', 'sysdata'):
                self.assertTrue(hasattr(port, attr), attr)
            self.assertEqual(port.shown_name(), 'el juego')

    def test_el_nombre_del_jugador_ya_esta(self):
        with tempfile.TemporaryDirectory() as t:
            port = make_port(t, app_name='Mi Juego')
            self.assertEqual(port.app_name, 'Mi Juego')
            self.assertEqual(port.shown_name(), 'Mi Juego')


class QueCaminoManda(unittest.TestCase):
    def wanted(self, **over):
        with tempfile.TemporaryDirectory() as t:
            return make_port(t, **over).container_wanted()

    def test_default_universal_es_contenedor(self):
        self.assertTrue(self.wanted(universal=True))

    def test_perfil_clasico_queda_como_estaba(self):
        self.assertFalse(self.wanted(universal=False))

    def test_clasico_explicito_siempre_gana(self):
        self.assertFalse(self.wanted(universal=True, romfs_container=False))
        self.assertFalse(self.wanted(universal=True, romfs_zstd=False))
        self.assertFalse(self.wanted(romfs_kvpk=True, romfs_container=False))

    def test_pedido_explicito_y_kvpk_legado_redirigido(self):
        self.assertTrue(self.wanted(universal=False, romfs_container=True))
        self.assertTrue(self.wanted(universal=False, romfs_kvpk=True))   # app vieja: contenedor, no KVPK

    def test_montaje_explicito_gana_sobre_el_default_no_sobre_el_pedido(self):
        self.assertFalse(self.wanted(universal=True, mount_romfs='/x/base.nsp'))
        self.assertTrue(self.wanted(universal=True, mount_romfs='/x/base.nsp', romfs_container=True))


class PuntoDeConexionStreamPack(unittest.TestCase):
    def port_listo(self, t):
        port = make_port(t, app=True, universal=True, keys=Path(t) / 'prod.keys')
        port.aw = Path(t) / 'android'; port.aw.mkdir()
        port.pkg_ver = 'v196608'
        port.fam = {'base': Path(t) / 'base.nsp', 'updates': [], 'dlc': []}
        return port

    def test_exito_deja_arbol_y_manifiesto(self):
        with tempfile.TemporaryDirectory() as t:
            port = self.port_listo(t)
            seen = {}
            src = Path(t) / 'RomFS'; src.mkdir(); (src / 'a.bin').write_bytes(b'x' * 100)
            def pack(src_, dst, *, delete_raw=False, progress=None):
                seen.update(src=src_, dst=dst, delete_raw=delete_raw)
                dst.mkdir(parents=True)
                (dst / 'a.bin').write_bytes(b'NXZR....')
                man = dst.parent / (dst.name + '.stream.json')
                man.write_text('{}', encoding='utf-8')
                if progress: progress(1, 1, 100, 100, 'a.bin')
                return {'files': 1, 'packed': 1, 'dirs': 0, 'raw': 100, 'stored': 8, 'resumed': 0, 'manifest': str(man)}
            fake = types.SimpleNamespace(pack_stream_tree=pack)
            with mock.patch.dict(sys.modules, {'porter.stream_pack': fake}), redirect_stdout(io.StringIO()):
                stats = port.pack_container(src)
            self.assertEqual(seen['src'], src)
            self.assertTrue(seen['delete_raw'])   # crudo borrado por archivo: pico sin doble
            self.assertEqual(seen['dst'], port.container_tree())
            self.assertEqual(stats['bytes'], 8)    # alias de stored para el manifiesto
            self.assertEqual(stats['tree'], str(port.container_tree()))
            self.assertTrue(Path(stats['manifest']).is_file())
            json.dumps(stats)   # el manifiesto del paquete lo lleva tal cual

    def test_fallo_reintenta_y_para_con_motivo(self):
        with tempfile.TemporaryDirectory() as t:
            port = self.port_listo(t)
            src = Path(t) / 'RomFS'; src.mkdir()
            def pack(src_, dst, *, delete_raw=False, progress=None):
                dst.mkdir(parents=True); (dst / 'a.bin').write_bytes(b'x')
                raise ValueError('hash no cierra')
            fake = types.SimpleNamespace(pack_stream_tree=pack)
            out = io.StringIO()
            with mock.patch.dict(sys.modules, {'porter.stream_pack': fake}), redirect_stdout(out):
                with self.assertRaises(RuntimeError):   # con delete_raw no se sigue por un clásico incompleto
                    port.pack_container(src)
            self.assertTrue(port.container_tree().exists())   # parcial + journal: reanuda la próxima
            self.assertIn('reintento una vez reanudando', out.getvalue())

    def test_sin_packer_todavia_cae_al_clasico(self):
        with tempfile.TemporaryDirectory() as t:
            port = self.port_listo(t)
            out = io.StringIO()
            with mock.patch.dict(sys.modules, {'porter.stream_pack': None}), redirect_stdout(out):
                src = Path(t) / 'RomFS'; src.mkdir()
                self.assertIsNone(port.pack_container(src))
            self.assertIn('clásico, intacto', out.getvalue())


class PaqueteResultante(unittest.TestCase):
    def test_env_y_manifiesto_del_contenedor(self):
        with tempfile.TemporaryDirectory() as t:
            t = Path(t)
            (t / 'patched').mkdir(); (t / 'patched/main.patched.bin').write_bytes(b'x' * 10)
            tree = t / 'romfs_nxzr/v196608'; tree.mkdir(parents=True)
            (tree / 'a.bin').write_bytes(b'NXZR....')
            profile = SimpleNamespace(name='Juego', id='0100000000AAA000', package='org.nx2a.test',
                                      env=[], settings={}, requires=[])
            stats = {'tree': str(tree), 'manifest': str(tree.with_suffix('.json')),
                     'files': 1, 'packed': 1, 'raw': 100, 'bytes': 8}
            man = datapack.build(t / 'out-data', profile=profile, version='v196608', display='1.0',
                                 patched=t / 'patched', romfs=None, romfs_at=str(tree), shaders=None,
                                 env=['DM_ROMFS_ZSTD=1'], romfs_container=stats,
                                 pack_base=str(t / 'out-data'))
            env = (t / 'out-data/env.txt').read_text(encoding='utf-8')
            self.assertIn(f'DM_ROMFS={tree}', env)
            self.assertIn('DM_ROMFS_ZSTD=1', env)
            self.assertNotIn('DM_ROMFS_MOUNT', env)
            self.assertNotIn('DM_ROMFS_KVPK', env)
            self.assertEqual(man['romfs_container'], stats)
            self.assertEqual(json.loads((t / 'out-data' / datapack.MANIFEST).read_text())['romfs_container'], stats)

    def test_sin_contenedor_el_clasico_no_cambia(self):
        with tempfile.TemporaryDirectory() as t:
            t = Path(t)
            (t / 'patched').mkdir(); (t / 'patched/main.patched.bin').write_bytes(b'x')
            (t / 'romfs').mkdir(); (t / 'romfs/a.bin').write_bytes(b'y')
            profile = SimpleNamespace(name='Juego', id='0100000000AAA000', package='org.nx2a.test',
                                      env=[], settings={}, requires=[])
            man = datapack.build(t / 'out-data', profile=profile, version='v1', display='1.0',
                                 patched=t / 'patched', romfs=t / 'romfs', shaders=None)
            self.assertNotIn('romfs_container', man)
            self.assertTrue((t / 'out-data/RomFS/a.bin').is_file())


class CliVisible(unittest.TestCase):
    def test_kvpk_no_es_metodo_visible(self):
        help_text = phone_cli._parser().format_help()
        sub = [a for a in phone_cli._parser()._subparsers._group_actions[0].choices['port']._actions]
        port_help = phone_cli._parser()._subparsers._group_actions[0].choices['port'].format_help()
        self.assertIn('--romfs-container', port_help)
        self.assertIn('--romfs-classic', port_help)
        self.assertNotIn('--romfs-kvpk', port_help)
        self.assertNotIn('--romfs-kvpk', help_text)

    def test_flags(self):
        parse = lambda *a: phone_cli._parser().parse_args(['port', '/juego', *a])
        self.assertIsNone(parse().romfs_container)
        self.assertTrue(parse('--romfs-container').romfs_container)
        self.assertFalse(parse('--romfs-classic').romfs_container)
        self.assertTrue(parse('--romfs-kvpk').romfs_kvpk)   # oculto, compatibilidad


class DataIntegracion(unittest.TestCase):
    """data() entero, con el packer falso: el paquete que sale es el del
    contenedor; sin packer sale el clásico de siempre, y si empaquetar
    falla tras el reintento la preparación se detiene (con delete_raw no
    se sigue por un clásico al que ya le faltan crudos comprometidos)."""
    def port_para_data(self, t):
        t = Path(t)
        port = make_port(t, app=True, universal=True, keys=t / 'prod.keys', out=t)
        port.g = SimpleNamespace(id='0100000000AAA000', title_id='0100000000AAA000', get=lambda k, d=None: d)
        port.ap = SimpleNamespace(env=[], settings={}, name='Juego', id=port.g.id,
                                  package='org.nx2a.test', requires=[], romfs_zstd=False)
        port.app_name = 'Juego'; port.package = 'org.nx2a.test'; port.pkg_ver = 'v196608'
        port.display = '1.0'; port.lang = 'en-US'
        port.work = t / 'build'; port.work_root = t; port.aw = port.work / 'android'; port.aw.mkdir(parents=True)
        port.game = port.work / 'extract/v196608'
        (port.game / 'RomFS').mkdir(parents=True); (port.game / 'RomFS/a.bin').write_bytes(b'crudo' * 100)
        port.patched = t / 'patched'; port.patched.mkdir(); (port.patched / 'main.patched.bin').write_bytes(b'x')
        port.fam = {'base': t / 'base.nsp', 'updates': [], 'dlc': []}
        port.so = t / 'libdmhost.so'; port.so.write_bytes(b'ELF')
        return port

    def correr_data(self, port, fake_stream):
        os.environ.pop('NX2A_RUNTIMES', None)
        with mock.patch.dict(sys.modules, {'porter.stream_pack': fake_stream}), \
             mock.patch.object(port, 'button_font', return_value=([], {})), \
             mock.patch.object(port, 'shared_font', return_value=([], {})), \
             mock.patch.object(port, 'theme_files', return_value={}), \
             mock.patch.object(port, 'icon_png', return_value=None), \
             mock.patch.object(port, 'drivers', return_value=[]), \
             mock.patch.object(port, 'loader_libs', return_value=[]), \
             mock.patch.object(port, 'lists', return_value={}), \
             mock.patch.object(port, 'universal_env', return_value=[]), \
             mock.patch.object(phone_port.universal, 'rows_of', return_value={}), \
             mock.patch.object(phone_port.universal, 'apply_adjustments', return_value=({}, [], [], [])), \
             mock.patch.object(phone_port.universal, 'game_cfg', return_value='# cfg\n'), \
             redirect_stdout(io.StringIO()):
            port.data()
        return Path(port.result['data'])

    def test_contenedor_ok_env_manifiesto_y_clasico_intacto(self):
        with tempfile.TemporaryDirectory() as t:
            port = self.port_para_data(t)
            def pack(src, dst, *, delete_raw=False, progress=None):
                dst.mkdir(parents=True); (dst / 'a.bin').write_bytes(b'NXZR....')
                man = dst.parent / (dst.name + '.stream.json'); man.write_text('{}', encoding='utf-8')
                return {'files': 1, 'packed': 1, 'dirs': 0, 'raw': 500, 'stored': 8, 'resumed': 0, 'manifest': str(man)}
            dst = self.correr_data(port, types.SimpleNamespace(pack_stream_tree=pack))
            env = (dst / 'env.txt').read_text(encoding='utf-8')
            self.assertIn(f'DM_ROMFS={port.container_tree()}', env)
            self.assertIn('DM_ROMFS_ZSTD=1', env)
            self.assertNotIn('DM_ROMFS_MOUNT', env); self.assertNotIn('DM_ROMFS_KVPK', env)
            man = json.loads((dst / datapack.MANIFEST).read_text(encoding='utf-8'))
            self.assertEqual(man['romfs_container']['tree'], str(port.container_tree()))
            self.assertEqual(port.result['romfs_container'], str(port.container_tree()))
            self.assertTrue((port.game / 'RomFS/a.bin').is_file())   # clásico intacto como respaldo
            self.assertTrue((port.container_tree() / 'a.bin').is_file())

    def test_sin_packer_sale_el_clasico(self):
        with tempfile.TemporaryDirectory() as t:
            port = self.port_para_data(t)
            def pack_tree(src, dst, jobs=8, progress=None):
                dst.mkdir(parents=True, exist_ok=True); (dst / 'a.bin').write_bytes(b'NXZR....')
                return 1, 1, 500, 8
            with mock.patch.object(phone_port.romfs_pack, 'pack_tree', side_effect=pack_tree), \
                 mock.patch.object(phone_port.romfs_pack, 'zstd_mod', return_value=object()):
                dst = self.correr_data(port, None)   # sin packer: pack_container devuelve None
            env = (dst / 'env.txt').read_text(encoding='utf-8')
            self.assertIn(f"DM_ROMFS={port.aw / 'romfs_zstd' / 'v196608'}", env)   # el clásico de siempre
            man = json.loads((dst / datapack.MANIFEST).read_text(encoding='utf-8'))
            self.assertNotIn('romfs_container', man)
            self.assertTrue((port.game / 'RomFS/a.bin').is_file())   # extracción intacta

    def test_contenedor_falla_y_la_preparacion_se_detiene(self):
        with tempfile.TemporaryDirectory() as t:
            port = self.port_para_data(t)
            def pack(src, dst, *, delete_raw=False, progress=None):
                raise ValueError('no cierra')
            with self.assertRaises(RuntimeError):
                self.correr_data(port, types.SimpleNamespace(pack_stream_tree=pack))
            self.assertTrue((port.game / 'RomFS/a.bin').is_file())   # extracción intacta: la próxima reanuda


if __name__ == '__main__':
    unittest.main()
