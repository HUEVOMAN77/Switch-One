"""BufferInitialize with a null / storage-less pool must not crash the host.

Super Mario Bros. Wonder on the Nova 10 (2026-12-12) reached its title
screen, then the host logged "BufferInitialize: pool has no storage
(pool 0x0 ... size 0x280)" and died with SIGSEGV at NULL+4: the failed
initialize left the buffer object untouched, so the game's next
BufferMap / BufferGetAddress / MemoryPoolGetFlags dereferenced a null
pool. The production functions are extracted and exercised with the
real ABI types, like test_nvn_api_semantics.
"""
from pathlib import Path
import os, shutil, subprocess, tempfile, unittest

ROOT = Path(__file__).resolve().parents[1]
NVN = ROOT / 'nxnative/dm/gfx/nvn'
NAMES = ('BufferBuilderSetDefaults', 'BufferBuilderSetDevice',
         'BufferBuilderSetStorage', 'BufferInitialize', 'BufferFinalize',
         'BufferGetAddress', 'BufferMap', 'BufferGetSize',
         'BufferGetMemoryPool', 'BufferGetMemoryOffset',
         'MemoryPoolGetFlags', 'MemoryPoolMap', 'MemoryPoolGetSize',
         'MemoryPoolGetBufferAddress')

def production():
    source = (NVN / 'hle_nvn.c').read_text(encoding='utf-8')
    obj = (NVN / 'nvn_obj.h').read_text(encoding='utf-8')
    types = '\n'.join(
        line for line in obj.splitlines()
        if any('} ' + name + ';' in line for name in ('pool_builder_t', 'pool_t')))
    types += '\n' + '\n'.join(
        line for line in source.splitlines()
        if '} buf_builder_t;' in line or '} buf_t;' in line)
    functions = []
    for name in NAMES:
        start = source.index('NVN(nvn' + name + ',')
        end = source.index('{', start)
        depth = 1
        end += 1
        while depth:
            depth += (source[end] == '{') - (source[end] == '}')
            end += 1
        functions.append(source[start:end])
    return '''#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <assert.h>
#include "nvn_protos.h"
#define MAGIC(a,b,c,d) ((uint32_t)(a)|(uint32_t)(b)<<8|(uint32_t)(c)<<16|(uint32_t)(d)<<24)
#define FITS(T,H) _Static_assert(sizeof(T)<=sizeof(H), "object exceeds NVN ABI")
#define BB(b) ((buf_builder_t *)(b))
#define BF(b) ((const buf_t *)(b))
#define OLOG(...) ((void)0)
#define LOG(...) ((void)0)
#define NVN(name,ret,...) static ret h_##name(__VA_ARGS__); static NVNT_##name entry_##name=h_##name; static ret h_##name(__VA_ARGS__)
''' + types + '\n' + '\n'.join(functions) + '''
int main(void) {
    NVNdevice d = {0};
    /* The Wonder case: builder storage names a null pool, size 0x280. */
    NVNbufferBuilder bb = {0};
    entry_nvnBufferBuilderSetDevice(&bb, &d);
    entry_nvnBufferBuilderSetDefaults(&bb);
    entry_nvnBufferBuilderSetStorage(&bb, NULL, 0, 0x280);
    NVNbuffer buf = {0};
    assert(entry_nvnBufferInitialize(&buf, &bb) == 1);
    void *mapped = entry_nvnBufferMap(&buf);
    assert(mapped != NULL);
    memset(mapped, 0x5a, 0x280);                 /* writable scratch */
    assert(entry_nvnBufferGetAddress(&buf) == (NVNbufferAddress)mapped);
    assert(entry_nvnBufferGetSize(&buf) == 0x280);
    assert(entry_nvnBufferGetMemoryOffset(&buf) == 0);
    NVNmemoryPool *pool = entry_nvnBufferGetMemoryPool(&buf);
    assert(pool != NULL);
    assert(entry_nvnMemoryPoolGetFlags(pool) == 0);
    assert(entry_nvnMemoryPoolMap(pool) == mapped);
    assert(entry_nvnMemoryPoolGetSize(pool) == 0x280);
    assert(entry_nvnMemoryPoolGetBufferAddress(pool) == (NVNbufferAddress)mapped);
    entry_nvnBufferFinalize(&buf);
    assert(entry_nvnBufferMap(&buf) == NULL);    /* finalized: safe answers */
    assert(entry_nvnBufferGetAddress(&buf) == 0);

    /* A pool object with no storage behind it behaves the same. */
    NVNmemoryPool empty = {0};
    entry_nvnBufferBuilderSetStorage(&bb, &empty, 0, 0x40);
    NVNbuffer buf2 = {0};
    assert(entry_nvnBufferInitialize(&buf2, &bb) == 1);
    assert(entry_nvnBufferMap(&buf2) != NULL);
    entry_nvnBufferFinalize(&buf2);

    /* Null pool queries answer safely instead of dereferencing NULL+4. */
    assert(entry_nvnMemoryPoolGetFlags(NULL) == 0);
    assert(entry_nvnMemoryPoolMap(NULL) == NULL);
    assert(entry_nvnMemoryPoolGetSize(NULL) == 0);
    assert(entry_nvnMemoryPoolGetBufferAddress(NULL) == 0);

    /* The normal path is unchanged: real pool memory, offset honored. */
    static uint8_t storage[0x1000];
    NVNmemoryPool real = {0};
    ((pool_t *)&real)->mem = storage;
    ((pool_t *)&real)->size = sizeof storage;
    entry_nvnBufferBuilderSetStorage(&bb, &real, 0x100, 0x80);
    NVNbuffer buf3 = {0};
    assert(entry_nvnBufferInitialize(&buf3, &bb) == 1);
    assert(entry_nvnBufferMap(&buf3) == storage + 0x100);
    assert(entry_nvnBufferGetMemoryPool(&buf3) == &real);
    entry_nvnBufferFinalize(&buf3);

    puts("NVN buffer without storage: PASS");
    return 0;
}
'''

@unittest.skipUnless(shutil.which('cc'),
                     'host C compiler required; the same fixture can run on Android with the NDK')
class BufferWithoutStorage(unittest.TestCase):
    def test_null_pool_buffer_never_crashes(self):
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / 'fixture.c'
            src.write_text(production(), encoding='utf-8')
            exe = Path(tmp) / 'fixture'
            subprocess.run(
                ['cc', '-std=gnu11', '-fno-strict-aliasing', '-Wall', '-Wextra',
                 '-Werror', '-fsanitize=address,undefined',
                 '-I', str(NVN), '-I', str(NVN / 'include'),
                 str(src), '-o', str(exe)],
                check=True, capture_output=True, text=True)
            # The scratch pool is leaked on purpose (buffer objects may be
            # copied by value; freeing through one copy would double-free
            # through another), so LeakSanitizer stays off for this fixture.
            env = dict(os.environ, ASAN_OPTIONS='detect_leaks=0')
            out = subprocess.run([str(exe)], check=True, env=env,
                                 capture_output=True, text=True)
            self.assertIn('PASS', out.stdout)

if __name__ == '__main__':
    unittest.main()
