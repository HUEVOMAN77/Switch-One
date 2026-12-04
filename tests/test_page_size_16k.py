"""16 KB page size: every .so the Android linker loads is built with
-Wl,-z,max-page-size=16384, and the APK writers align uncompressed .so
entries to 16 KB (zipalign -P 16).

Android 15 runs some devices with a 16 KB page size: a .so whose LOAD
segments are only 4 KB aligned cannot be mapped there. The rule is enforced
in three places, and this file guards all three:

* the link: nxnative/dm/android/build.py (the host, debug and release),
  packaging/android-apk/build_adrenotools.py (the Vulkan driver loader and
  its hooks) and android/app/src/main/cpp/CMakeLists.txt (libvkprobe.so, the
  only native library Gradle compiles) all link with
  -Wl,-z,max-page-size=16384;
* the APK writers: nxnative/dm/android/apk/mkapk.py, apkdriver.py and
  probes/app/mkapk.py write .so entries with align 16384, and apksign.py
  honours it with zipalign's 0xd935 extra field; sign_v2 only appends the
  v2 block after the entries, so it cannot move them;
* the parser below reads LOAD alignments out of an ELF in pure Python, so
  the check needs no llvm-readelf on the machine that runs the suite.
"""
import io
import shutil
import struct
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(REPO / 'tests'))
sys.path.insert(0, str(REPO / 'nxnative' / 'dm' / 'android' / 'apk'))
from cc_cache import compile_cached
import apksign
import apkdriver

PAGE_SIZE = 0x4000
FLAG = '-Wl,-z,max-page-size=16384'
PT_LOAD = 1


# ---------------- the ELF reader (pure Python, 64-bit little-endian) ----------------
def load_segments(data):
    """(file offset, virtual address, alignment) of every PT_LOAD segment."""
    if len(data) < 64 or data[:4] != b'\x7fELF':
        raise ValueError('not an ELF file')
    if data[4] != 2:
        raise ValueError('only 64-bit ELF is supported')
    if data[5] != 1:
        raise ValueError('only little-endian ELF is supported')
    e_phoff, = struct.unpack_from('<Q', data, 32)
    e_phentsize, e_phnum = struct.unpack_from('<HH', data, 54)
    segs = []
    for i in range(e_phnum):
        p_type, _flags, p_offset, p_vaddr, _paddr, _filesz, _memsz, p_align = struct.unpack_from(
            '<IIQQQQQQ', data, e_phoff + i * e_phentsize)
        if p_type == PT_LOAD:
            segs.append((p_offset, p_vaddr, p_align))
    if not segs:
        raise ValueError('no PT_LOAD segment')
    return segs


def elf_is_16k_aligned(data):
    """True when every LOAD segment is 16 KB aligned: its alignment is at
    least a page, and its address agrees with its file offset modulo that
    alignment (the ELF rule the loader relies on: p_vaddr == p_offset mod
    p_align). The offset itself need not be a multiple of the page size —
    the last, writable segment usually starts right after the previous
    segment's data, one page past it."""
    return all(a >= PAGE_SIZE and (v - o) % a == 0
               for o, v, a in load_segments(data))


def _fake_elf(segments):
    """A minimal ELF64 with one PT_LOAD per (offset, vaddr, align) triple."""
    ehsize, phentsize = 64, 56
    ph = b''.join(struct.pack('<IIQQQQQQ', PT_LOAD, 5, o, v, v, 0x100, 0x100, a)
                  for o, v, a in segments)
    eh = bytearray(ehsize)
    eh[0:4] = b'\x7fELF'
    eh[4] = 2  # 64-bit
    eh[5] = 1  # little-endian
    eh[6] = 1  # version
    struct.pack_into('<HHIQQQIHHHHHH', eh, 16, 3, 0x3e, 1, 0x1000, ehsize, 0, 0,
                     ehsize, phentsize, len(segments), 0, 0, 0)
    return bytes(eh) + ph + b'\0' * 0x1000


class ElfParserTest(unittest.TestCase):
    def test_a_16k_load_segment_reads_as_16k(self):
        segs = load_segments(_fake_elf([(0x4000, 0x4000, 0x4000)]))
        self.assertEqual(segs, [(0x4000, 0x4000, 0x4000)])
        self.assertTrue(elf_is_16k_aligned(_fake_elf([(0x4000, 0x4000, 0x4000)])))

    def test_a_4k_load_segment_reads_as_4k_not_16k(self):
        # The parser must tell the two apart: a 4 KB build is not a pass.
        segs = load_segments(_fake_elf([(0x1000, 0x1000, 0x1000)]))
        self.assertEqual(segs, [(0x1000, 0x1000, 0x1000)])
        self.assertFalse(elf_is_16k_aligned(_fake_elf([(0x1000, 0x1000, 0x1000)])))

    def test_a_segment_whose_address_disagrees_with_its_offset_fails(self):
        self.assertFalse(elf_is_16k_aligned(_fake_elf([(0x4000, 0x1000, 0x4000)])))

    def test_a_file_that_is_not_an_elf_is_refused(self):
        with self.assertRaises(ValueError):
            load_segments(b'not an ELF file' + b'\0' * 64)

    def test_a_32_bit_elf_is_refused(self):
        data = bytearray(_fake_elf([(0x4000, 0x4000, 0x4000)]))
        data[4] = 1
        with self.assertRaises(ValueError):
            load_segments(bytes(data))


# ---------------- a real .so, built with the flag ----------------
PROBE_C = 'int nx2a_page_size_probe(void) { return 42; }\n'


def _find_cc():
    for cc in ('cc', 'gcc', 'clang'):
        if shutil.which(cc):
            return cc
    return None


class CompiledSoAlignmentTest(unittest.TestCase):
    def test_a_library_built_with_the_flag_is_16k_aligned(self):
        cc = _find_cc()
        if cc is None:
            raise unittest.SkipTest('no C compiler on PATH')
        with tempfile.TemporaryDirectory(prefix='nx2a_pagesize_') as tmp:
            src = Path(tmp) / 'probe.c'
            src.write_text(PROBE_C, encoding='utf-8')
            out = Path(tmp) / 'probe.so'
            r = compile_cached(cc, ['-shared', '-fPIC', FLAG], src, out)
            if r.returncode != 0:
                raise unittest.SkipTest(
                    f'this toolchain does not take {FLAG}: {r.stderr.strip()[:200]}')
            self.assertTrue(elf_is_16k_aligned(out.read_bytes()),
                            'a .so linked with -Wl,-z,max-page-size=16384 must '
                            'have every LOAD segment 16 KB aligned')


# ---------------- the wiring: the flag and the alignment in the tree ----------------
class BuildFlagsTest(unittest.TestCase):
    def test_the_host_build_links_with_16k_pages(self):
        text = (REPO / 'nxnative' / 'dm' / 'android' / 'build.py').read_text(encoding='utf-8')
        self.assertIn(FLAG, text, 'build.py: LDFLAGS and the adrenotools link need ' + FLAG)

    def test_the_driver_loader_build_links_with_16k_pages(self):
        text = (REPO / 'packaging' / 'android-apk' / 'build_adrenotools.py').read_text(encoding='utf-8')
        self.assertIn(FLAG, text, 'build_adrenotools.py: the loader and hook link needs ' + FLAG)

    def test_the_probe_library_links_with_16k_pages(self):
        text = (REPO / 'android' / 'app' / 'src' / 'main' / 'cpp' / 'CMakeLists.txt').read_text(encoding='utf-8')
        self.assertIn(FLAG, text, 'CMakeLists.txt: libvkprobe.so needs ' + FLAG)

    def test_the_apk_writers_align_libraries_to_16k(self):
        for path in (REPO / 'nxnative' / 'dm' / 'android' / 'apk' / 'mkapk.py',
                     REPO / 'nxnative' / 'dm' / 'android' / 'apk' / 'apkdriver.py',
                     REPO / 'probes' / 'app' / 'mkapk.py'):
            self.assertIn('16384', path.read_text(encoding='utf-8'),
                          f'{path.relative_to(REPO)}: .so entries need align 16384')
        self.assertIn('0xd935', (REPO / 'nxnative' / 'dm' / 'android' / 'apk' / 'apksign.py').read_text(encoding='utf-8'),
                      'apksign.py: build_zip needs zipalign\'s 0xd935 extra field')


# ---------------- the APK writer really aligns ----------------
def _so_bytes(size=200 * 1024):
    return (b'NX2A' * (size // 4 + 1))[:size]


def _data_offset(info):
    """Where an entry's data starts in the file (local header + name + extra)."""
    return info.header_offset + 30 + len(info.filename.encode()) + len(info.extra)


class ApkWriterAlignmentTest(unittest.TestCase):
    def _apk_entries(self):
        return [('AndroidManifest.xml', b'<manifest/>', 4),
                ('lib/arm64-v8a/libdmhost.so', _so_bytes(), 16384),
                ('assets/env.txt', b'DM_LANG=es\n', 4)]

    def test_a_library_entry_lands_on_a_16k_boundary(self):
        z, cd, eocd = apksign.build_zip(self._apk_entries())
        with zipfile.ZipFile(io.BytesIO(z + cd + eocd)) as f:
            info = f.getinfo('lib/arm64-v8a/libdmhost.so')
            self.assertEqual(_data_offset(info) % PAGE_SIZE, 0,
                             'the .so data must start on a 16 KB boundary')
            self.assertTrue(info.extra.startswith(b'\x35\xd9'),
                            'the alignment rides in zipalign\'s 0xd935 extra field')
            self.assertEqual(f.read('lib/arm64-v8a/libdmhost.so'), _so_bytes())

    def test_signing_keeps_the_library_where_it_was(self):
        z, cd, eocd = apksign.build_zip(self._apk_entries())
        # A small key on purpose: gen_key() makes 1024-bit primes (slow); the
        # signature math does not depend on the key size, and the test is
        # about the offsets, not the cryptography.
        p, q = apksign.gen_prime(256), apksign.gen_prime(256)
        k = {'n': p * q, 'e': 65537, 'd': pow(65537, -1, (p - 1) * (q - 1))}
        signed = apksign.sign_v2(z, cd, eocd, k, apksign.cert(k))
        with zipfile.ZipFile(io.BytesIO(z + cd + eocd)) as before, \
                zipfile.ZipFile(io.BytesIO(signed)) as after:
            b, a = before.getinfo('lib/arm64-v8a/libdmhost.so'), after.getinfo('lib/arm64-v8a/libdmhost.so')
            self.assertEqual(_data_offset(a), _data_offset(b),
                             'sign_v2 only appends the v2 block; it must not move an entry')
            self.assertEqual(_data_offset(a) % PAGE_SIZE, 0)
            self.assertEqual(after.read('lib/arm64-v8a/libdmhost.so'), _so_bytes())

    def test_apkdriver_keeps_library_alignment_when_it_rewrites_an_apk(self):
        libs = ['libdmhost.so', 'libadrenotools.so', 'libhook_impl.so', 'libmain_hook.so',
                'libfile_redirect_hook.so', 'libgsl_alloc_hook.so', 'libvulkan_freedreno.so']
        entries = [('AndroidManifest.xml', b'<manifest/>', 4)]
        entries += [(f'lib/arm64-v8a/{n}', _so_bytes(64 * 1024), 16384) for n in libs]
        entries += [('assets/env.txt', b'DM_LANG=es\n', 4)]
        with tempfile.TemporaryDirectory(prefix='nx2a_pagesize_') as tmp:
            src = Path(tmp) / 'port.apk'
            z, cd, eocd = apksign.build_zip(entries)
            src.write_bytes(z + cd + eocd)
            kept, _dropped, _kept_driver = apkdriver.rebuild(src)
            for name, _data, align in kept:
                self.assertEqual(align, 16384 if name.startswith('lib/arm64-v8a/') else 4,
                                 f'{name}: libraries stay 16 KB aligned, the rest 4')
            driver = Path(tmp) / 'libvulkan_new.so'
            driver.write_bytes(_so_bytes(64 * 1024))
            swapped, dropped, added = apkdriver.rebuild(src, driver=driver)
            self.assertEqual(added, 'libvulkan_new.so')
            self.assertIn('libvulkan_freedreno.so', dropped)
            names = [n for n, _d, _a in swapped]
            self.assertEqual(names[names.index('lib/arm64-v8a/libdmhost.so') + 1],
                             'lib/arm64-v8a/libvulkan_new.so')
            self.assertEqual(dict((n, a) for n, _d, a in swapped)['lib/arm64-v8a/libvulkan_new.so'], 16384)
            system, _dropped, _added = apkdriver.rebuild(src, driver=None)
            self.assertNotIn('lib/arm64-v8a/libvulkan_freedreno.so', [n for n, _d, _a in system])


if __name__ == '__main__':
    unittest.main()
