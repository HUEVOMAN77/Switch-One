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
