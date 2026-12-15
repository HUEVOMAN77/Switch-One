"""Persistencia: retomar lo ya porteado sin re-portear (porter/pack_reuse.py)."""
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from porter import pack_reuse

TID = '0100000000010000'


def make_pack(root, stamp=True, runtime=True):
    pack = root / 'juego-data'
    (pack / 'mods').mkdir(parents=True)
    (pack / 'mods' / 'main').write_bytes(b'modulo')
    romfs = root / 'romfs'
    romfs.mkdir()
    (romfs / 'archivo').write_bytes(b'rom')
    (pack / 'shaders.dmsv').write_bytes(b'bundle')
    (pack / 'game.cfg').write_text('heap=1\n', encoding='utf-8')
    (pack / 'env.txt').write_text(
        f'# porter\nDM_LANG=es\nDM_ROMFS={romfs}\nDM_ROMFS_ZSTD=1\n',
        encoding='utf-8')
    (pack / 'nx2a-data.json').write_text(json.dumps(
        {'title_id': TID, 'name': 'Juego', 'shaders': True,
         'universal': True}), encoding='utf-8')
    runtime_dir = root / 'runtimes' / TID.lower()
    if runtime:
        runtime_dir.mkdir(parents=True)
        (runtime_dir / 'libdmhost.so').write_bytes(b'host')
        for hook in pack_reuse.HOOKS:
            (runtime_dir / hook).write_bytes(b'hook')
        (runtime_dir / 'build.json').write_text(json.dumps(
            {'profile_h': '', 'romfs': str(romfs), 'env_stamp': 'env1'}),
            encoding='utf-8')
    if stamp:
        pack_reuse.stamp_pack(pack, TID, host_key='h1', shader_key='s1',
                              env_stamp='env1')
    return pack, runtime_dir


def test_paquete_valido_se_retoma(tmp_path):
    pack, runtime = make_pack(tmp_path)
    verdict, problems, _ = pack_reuse.verify(
        pack, TID, runtime, current_env_stamp='env1')
    assert verdict == pack_reuse.REUSE and problems == []


def test_filas_del_jugador_no_invalidan(tmp_path):
    pack, runtime = make_pack(tmp_path)
    env = pack / 'env.txt'
    env.write_text(env.read_text(encoding='utf-8')
                   + 'DM_VK_DRIVER=/drivers/turnip.so\nDM_MENU_BUTTON=0\n'
                   + 'DM_TURBO=1\nDM_DYN_SCALE=0.85\n',
                   encoding='utf-8')
    verdict, _, _ = pack_reuse.verify(pack, TID, runtime,
                                      current_env_stamp='env1')
    assert verdict == pack_reuse.REUSE


def test_paquete_viejo_sin_sello_se_retoma_por_estructura(tmp_path):
    pack, runtime = make_pack(tmp_path, stamp=False)
    verdict, _, notes = pack_reuse.verify(pack, TID, runtime)
    assert verdict == pack_reuse.REUSE and notes


def test_sin_runtime_solo_host(tmp_path):
    pack, runtime = make_pack(tmp_path, runtime=False)
    verdict, problems, _ = pack_reuse.verify(pack, TID, runtime)
    assert verdict == pack_reuse.HOST_ONLY and problems


def test_entorno_nuevo_solo_host(tmp_path):
    pack, runtime = make_pack(tmp_path)
    verdict, problems, _ = pack_reuse.verify(
        pack, TID, runtime, current_env_stamp='env2')
    assert verdict == pack_reuse.HOST_ONLY
    assert 'solo el host' in problems[0]


def test_game_cfg_tocado_reprepara(tmp_path):
    pack, runtime = make_pack(tmp_path)
    (pack / 'game.cfg').write_text('heap=2\n', encoding='utf-8')
    verdict, problems, _ = pack_reuse.verify(pack, TID, runtime)
    assert verdict == pack_reuse.REPREPARE and problems


def test_bundle_ausente_reprepara(tmp_path):
    pack, runtime = make_pack(tmp_path)
    (pack / 'shaders.dmsv').unlink()
    verdict, _, _ = pack_reuse.verify(pack, TID, runtime)
    assert verdict == pack_reuse.REPREPARE


def test_otro_juego_reprepara(tmp_path):
    pack, runtime = make_pack(tmp_path)
    verdict, _, _ = pack_reuse.verify(pack, '0100000000020000', runtime)
    assert verdict == pack_reuse.REPREPARE


def test_preservar_filas_del_jugador():
    old = ('DM_LANG=es\nDM_ROMFS=/viejo\nDM_VK_DRIVER=/d/turnip.so\n'
           'DM_VK_DRIVER=/d/otro.so\nNX2A_EXTERNAL_DISPLAY=1\n')
    new = '# porter\nDM_LANG=en-US\nDM_ROMFS=/nuevo\nDM_ROMFS_ZSTD=1\n'
    merged = pack_reuse.preserve_player_env(old, new)
    assert 'DM_ROMFS=/nuevo' in merged and '/viejo' not in merged
    assert 'DM_LANG=es' in merged and 'en-US' not in merged
    assert merged.count('DM_VK_DRIVER=') == 1
    assert 'DM_VK_DRIVER=/d/otro.so' in merged  # manda la última
    assert 'NX2A_EXTERNAL_DISPLAY=1' in merged


def test_sin_filas_del_jugador_no_toca():
    new = 'DM_LANG=en-US\nDM_ROMFS=/nuevo\n'
    assert pack_reuse.preserve_player_env('DM_ROMFS=/viejo\n', new) == new


# --- Adopción: paquete sin sello que verifica REUSE/HOST_ONLY se sella ---

def test_adoptar_paquete_sin_sello_lo_sella(tmp_path):
    pack, runtime = make_pack(tmp_path, stamp=False)
    verdict, problems, notes = pack_reuse.adopt_pack(
        pack, TID, runtime, current_env_stamp='env1')
    assert verdict == pack_reuse.REUSE and problems == []
    assert any('adoptado' in note for note in notes)
    stamp = pack_reuse.read_stamp(pack)
    assert stamp is not None and stamp['title_id'] == TID
    # Y desde ahí verifica como sellado, sin la nota de paquete viejo.
    verdict, _, notes = pack_reuse.verify(pack, TID, runtime,
                                          current_env_stamp='env1')
    assert verdict == pack_reuse.REUSE
    assert not any('sin sello' in note for note in notes)


def test_adoptar_solo_host_tambien_sella(tmp_path):
    pack, runtime = make_pack(tmp_path, stamp=False, runtime=False)
    verdict, _, _ = pack_reuse.adopt_pack(pack, TID, runtime)
    assert verdict == pack_reuse.HOST_ONLY
    assert pack_reuse.read_stamp(pack) is not None


def test_adoptar_no_sella_un_paquete_roto(tmp_path):
    pack, runtime = make_pack(tmp_path, stamp=False)
    (pack / 'shaders.dmsv').unlink()
    verdict, problems, _ = pack_reuse.adopt_pack(pack, TID, runtime)
    assert verdict == pack_reuse.REPREPARE and problems
    assert pack_reuse.read_stamp(pack) is None


def test_adoptar_no_toca_un_sello_existente(tmp_path):
    pack, runtime = make_pack(tmp_path)   # sellado con host_key h1
    before = (pack / pack_reuse.STAMP_FILE).read_bytes()
    verdict, _, notes = pack_reuse.adopt_pack(pack, TID, runtime)
    assert verdict == pack_reuse.REUSE
    assert not any('adoptado' in note for note in notes)
    assert (pack / pack_reuse.STAMP_FILE).read_bytes() == before


def test_buscar_paquete_por_manifiesto(tmp_path):
    pack, _runtime = make_pack(tmp_path)
    (tmp_path / 'otro-data').mkdir()
    (tmp_path / 'otro-data' / 'nx2a-data.json').write_text(
        json.dumps({'title_id': '0100000000020000'}), encoding='utf-8')
    (tmp_path / 'juego-data.partial').mkdir()   # un parcial no es paquete
    assert pack_reuse.find_pack_dir(tmp_path, TID) == pack
    assert pack_reuse.find_pack_dir(tmp_path, '0100000000090000') is None
    assert pack_reuse.find_pack_dir(tmp_path / 'no-esta', TID) is None


# --- Extracción fresca vs esqueleto podado ---

def make_extract(work, version='v0', main=b'modulo', romfs_files=('juego.pak',)):
    version_dir = work / 'extract' / version
    (version_dir / 'ExeFS').mkdir(parents=True)
    if main is not None:
        (version_dir / 'ExeFS' / 'main').write_bytes(main)
    (version_dir / 'RomFS').mkdir()
    for name in romfs_files:
        target = version_dir / 'RomFS' / name
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(b'rom' * 100)
    return version_dir


def test_extraccion_fresca_completa(tmp_path):
    version_dir = make_extract(tmp_path)
    assert pack_reuse.extraction_fresh(version_dir, 'juego.pak')
    assert pack_reuse.extraction_fresh(version_dir, '', any_romfs_file=True)


def test_esqueleto_sin_marcador_no_es_fresco(tmp_path):
    # Kimetsu: extract/v0 existe, ExeFS/main quedó, el RomFS crudo se podó
    # y solo quedan las carpetas vacías del esqueleto.
    version_dir = make_extract(tmp_path, romfs_files=())
    (version_dir / 'RomFS' / 'datos' / 'niveles').mkdir(parents=True)
    assert version_dir.exists()
    assert not pack_reuse.extraction_fresh(version_dir, 'juego.pak')
    assert not pack_reuse.extraction_fresh(version_dir, '',
                                           any_romfs_file=True)


def test_sin_main_o_main_vacio_no_es_fresco(tmp_path):
    sin_main = make_extract(tmp_path / 'a', main=None)
    assert not pack_reuse.extraction_fresh(sin_main, 'juego.pak')
    main_vacio = make_extract(tmp_path / 'b', main=b'')
    assert not pack_reuse.extraction_fresh(main_vacio, 'juego.pak')


def test_credito_solo_extraccion_fresca_y_caches(tmp_path):
    work = tmp_path / 'juego_build'
    fresca = make_extract(work)
    # Contenedor NXZR y su primo romfs_zstd: quedan en disco durante la
    # re-extracción, no la reemplazan: no descuentan.
    container = work / 'android' / 'romfs_nxzr' / 'v0'
    container.mkdir(parents=True)
    (container / 'juego.pak').write_bytes(b'x' * 5000)
    zstd = work / 'android' / 'romfs_zstd' / 'v0'
    zstd.mkdir(parents=True)
    (zstd / 'juego.pak').write_bytes(b'x' * 4000)
    # Cachés reutilizables reales: módulos reescritos y bundle de shaders.
    patched = work / 'android' / 'patched_v0_android'
    patched.mkdir(parents=True)
    (patched / 'main.patched.bin').write_bytes(b'x' * 700)
    (work / 'android' / 'shaders.dmsv').write_bytes(b'x' * 900)
    # Ruido que no descuenta: logs, tmp y un parcial de extracción.
    (work / 'logs').mkdir()
    (work / 'logs' / 'android.log').write_bytes(b'x' * 3000)
    parcial = work / 'extract' / 'v0.partial'
    parcial.mkdir()
    (parcial / 'mitad').write_bytes(b'x' * 2000)

    credit, fresh, skeletons = pack_reuse.reusable_credit(work)
    assert fresh == [fresca] and skeletons == []
    esperado = sum(p.stat().st_size for p in fresca.rglob('*') if p.is_file())
    assert credit == esperado + 700 + 900
    assert pack_reuse.container_present(work)


def test_credito_esqueleto_no_descuenta(tmp_path):
    work = tmp_path / 'juego_build'
    esqueleto = make_extract(work, romfs_files=())
    container = work / 'android' / 'romfs_nxzr' / 'v0'
    container.mkdir(parents=True)
    (container / 'juego.pak').write_bytes(b'x' * 5000)
    credit, fresh, skeletons = pack_reuse.reusable_credit(work)
    # Sin extracción fresca el crédito no incluye ni el esqueleto ni el
    # contenedor: check_space exige la re-extracción entera + margen.
    assert fresh == [] and skeletons == [esqueleto]
    assert credit == 0


# --- Limpieza de temporales seguros ---

def test_limpiar_parciales_seguros(tmp_path):
    work = tmp_path / 'juego_build'
    parcial = work / 'extract' / 'v0.partial'
    parcial.mkdir(parents=True)
    (parcial / 'mitad').write_bytes(b'x' * 100)
    fresca = make_extract(work)   # la extracción buena no se toca
    shaders_parcial = work / 'android' / 'shaders.dmsv.partial'
    shaders_parcial.parent.mkdir(parents=True)
    shaders_parcial.write_bytes(b'x' * 50)
    manifiesto_parcial = work / 'android' / 'romfs_nxzr' / 'v0.stream.json.partial'
    manifiesto_parcial.parent.mkdir(parents=True)
    manifiesto_parcial.write_bytes(b'x' * 10)
    container = work / 'android' / 'romfs_nxzr' / 'v0'
    container.mkdir()
    (container / 'juego.pak').write_bytes(b'contenedor')
    (container / 'archivo.partial').write_bytes(b'del juego, comprometido')
    checkpoint = work / 'shader' / 'checkpoint'
    checkpoint.mkdir(parents=True)
    (checkpoint / 'entrada.ok').write_bytes(b'checkpoint')

    packs = tmp_path / 'ports'
    pack_parcial = packs / 'juego-data.partial'
    pack_parcial.mkdir(parents=True)
    (pack_parcial / 'mods').mkdir()
    (pack_parcial / 'mods' / 'main').write_bytes(b'x' * 200)
    pack_bueno = packs / 'juego-data'
    (pack_bueno / 'saves').mkdir(parents=True)
    (pack_bueno / 'saves' / 'partida').write_bytes(b'guardado')
    saves_keep = packs / 'juego-data.saves-keep'
    saves_keep.mkdir()
    (saves_keep / 'partida').write_bytes(b'guardado')

    freed, removed = pack_reuse.clean_safe_partials(work, packs)
    assert set(removed) == {parcial, shaders_parcial, manifiesto_parcial,
                            pack_parcial}
    assert freed == 100 + 50 + 10 + 200
    assert (fresca / 'ExeFS' / 'main').is_file()
    assert (container / 'juego.pak').is_file()
    assert (container / 'archivo.partial').is_file()   # adentro no se entra
    assert (checkpoint / 'entrada.ok').is_file()
    assert (pack_bueno / 'saves' / 'partida').is_file()
    assert (saves_keep / 'partida').is_file()


def test_limpiar_no_toca_parcial_con_guardados(tmp_path):
    packs = tmp_path / 'ports'
    pack_parcial = packs / 'juego-data.partial'
    (pack_parcial / 'saves').mkdir(parents=True)
    (pack_parcial / 'saves' / 'partida').write_bytes(b'guardado')
    freed, removed = pack_reuse.clean_safe_partials(tmp_path / 'build', packs)
    assert removed == [] and freed == 0
    assert (pack_parcial / 'saves' / 'partida').is_file()


def test_limpiar_sin_nada_no_falla(tmp_path):
    assert pack_reuse.clean_safe_partials(tmp_path / 'no-esta') == (0, [])
    assert pack_reuse.clean_safe_partials(tmp_path, tmp_path / 'tampoco') == (0, [])
