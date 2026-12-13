"""porter/kvpk_pack.py: el paquete comprimido propio KVPK v1 (docs/PAQUETE_COMPRIMIDO.md) — todo el RomFS
en un romfs.kvpk que el host lee por bloques (DM_ROMFS_KVPK), verificado byte a byte antes de podar la
extracción."""
import hashlib
import os
import random
import struct
import tempfile
import unittest
from pathlib import Path

from porter import kvpk_pack as K
from porter.romfs_pack import zstd_mod

Z = zstd_mod()


def make_tree(root):
    """Un árbol sintético con todo lo que un RomFS trae: vacío, chico, más de un bloque, incompresible,
    directorio vacío y nombres unicode. Devuelve {ruta posix: bytes} de los archivos."""
    rnd = random.Random(7)
    files = {
        'vacio.bin': b'',
        'chico.txt': b'hola KYVREN\n',
        'grande/texturas.tpc': b''.join(b'textura %d ' % i + bytes([i % 251]) * 97
                                         for i in range(9000)),          # > 1 bloque, comprime
        'grande/aleatorio.bin': rnd.randbytes(3 * K.BLOCK + 12345),     # incompresible: bloques crudos
        'música/ñandú ♪.ogg': b'OggS' + bytes(range(256)) * 40,         # nombres unicode
        'a/b/c/profundo.dat': b'profundo' * 100,
    }
    for rel, data in files.items():
        p = Path(root) / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(data)
    (Path(root) / 'directorio_vacio').mkdir()
    (Path(root) / 'grande' / 'otro_vacio').mkdir()
    return files


@unittest.skipUnless(Z, 'no compression.zstd (Python 3.14+) or backports.zstd')
class KvpkPack(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.src = Path(self.tmp.name) / 'RomFS'
        self.src.mkdir()
        self.files = make_tree(self.src)
        self.dst = Path(self.tmp.name) / 'romfs.kvpk'

    def test_round_trip_byte_a_byte(self):
        stats = K.pack_tree(self.src, self.dst, jobs=4)
        self.assertTrue(K.verify(self.dst, self.src))
        self.assertEqual(stats['files'], len(self.files))
        self.assertEqual(stats['dirs'], 7)          # grande, grande/otro_vacio, a, a/b, a/b/c, directorio_vacio, música
        self.assertEqual(sorted(K.list_files(self.dst)), sorted(self.files))
        for rel, data in self.files.items():
            self.assertEqual(K.unpack_file(self.dst, rel), data, rel)
        entries = {e['path']: e for e in K.list_entries(self.dst)}
        self.assertEqual(entries['directorio_vacio']['kind'], K.KIND_DIR)
        self.assertEqual(entries['directorio_vacio']['size'], 0)
        self.assertEqual(entries['vacio.bin']['size'], 0)
        self.assertFalse(Path(str(self.dst) + '.tmp').exists(), 'la escritura atómica no deja el .tmp')

    def test_header_e_indice_segun_el_formato(self):
        K.pack_tree(self.src, self.dst, jobs=2)
        raw = self.dst.read_bytes()
        magic, version, block, file_count, block_count, total, index_off, index_len, sha = K.HDR.unpack_from(raw)
        self.assertEqual((magic, version, block), (b'KVPK', 1, 262144))
        self.assertEqual(total, sum(len(d) for d in self.files.values()))
        self.assertEqual(block_count, (total + block - 1) // block)
        self.assertEqual(file_count, len(K.list_entries(self.dst)))
        self.assertEqual(index_off + index_len, len(raw))
        self.assertEqual(hashlib.sha256(raw[index_off:]).digest(), sha)
        self.assertEqual(sha, raw[44:76])           # sha256(index) en offset 44, como dice el formato
        self.assertEqual(raw[76:128], bytes(52))    # resto ceros hasta 128
        # el stream es la concatenación por ruta: el primer archivo ordenado abre el primer bloque
        first = sorted(self.files)[0]
        self.assertTrue(K.unpack_file(self.dst, first) == self.files[first])

    def test_arbol_vacio(self):
        empty = Path(self.tmp.name) / 'vacio'
        empty.mkdir()
        stats = K.pack_tree(empty, self.dst)
        self.assertEqual((stats['files'], stats['blocks'], stats['raw']), (0, 0, 0))
        self.assertTrue(K.verify(self.dst, empty))
        self.assertEqual(K.list_entries(self.dst), [])

    def test_bloque_danado_detectado(self):
        K.pack_tree(self.src, self.dst, jobs=2)
        raw = bytearray(self.dst.read_bytes())
        raw[K.HEADER_SIZE + 10] ^= 0xFF             # un byte del primer bloque guardado
        self.dst.write_bytes(bytes(raw))
        with self.assertRaises(K.KvpkError):
            K.verify(self.dst, self.src)

    def test_indice_danado_rechazado(self):
        K.pack_tree(self.src, self.dst, jobs=2)
        raw = bytearray(self.dst.read_bytes())
        raw[-5] ^= 0xFF                             # un byte del índice: su sha256 ya no coincide
        self.dst.write_bytes(bytes(raw))
        with self.assertRaises(K.KvpkError):
            K.list_entries(self.dst)
        with self.assertRaises(K.KvpkError):
            K.verify(self.dst, self.src)

    def test_verify_contra_otro_arbol(self):
        K.pack_tree(self.src, self.dst, jobs=2)
        (self.src / 'chico.txt').write_bytes(b'cambiado\n')
        with self.assertRaises(K.KvpkError):
            K.verify(self.dst, self.src)

    def test_fallo_no_deja_paquete_a_medias(self):
        self.dst.write_bytes(b'paquete anterior')
        with self.assertRaises(K.KvpkError):
            K.pack_tree(Path(self.tmp.name) / 'no-existe', self.dst)
        self.assertEqual(self.dst.read_bytes(), b'paquete anterior')
        self.assertFalse(Path(str(self.dst) + '.tmp').exists())

    def test_ruta_ausente(self):
        K.pack_tree(self.src, self.dst, jobs=2)
        with self.assertRaises(KeyError):
            K.unpack_file(self.dst, 'no/esta.bin')
        with self.assertRaises(KeyError):
            K.unpack_file(self.dst, 'directorio_vacio')


if __name__ == '__main__':
    unittest.main()
