# KYVREN Sistema Dual Fase 4: la decisión pura del fallback CPU de vídeo
# (nxnative/dm/host/dm_movie_fallback.h), compilada y corrida en el host con
# fixtures sintéticos. El mecanismo (AMediaCodec por tipo y por nombre) corre
# en el teléfono; aquí se prueba el orden de candidatos y el OFF. Ningún
# resultado de teléfono se afirma: eso es el guion de docs/SISTEMA_DUAL.md.
import subprocess, tempfile, unittest
from pathlib import Path
import sys
REPO = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO / 'tests'))
import host_cc  # noqa: E402

HARNESS = r'''
#include <stdio.h>
#include <string.h>
#include "dm_movie_fallback.h"
static int fails;
#define CHECK(cond) do { if (!(cond)) { printf("FAIL %s:%d %s\n", __FILE__, __LINE__, #cond); fails++; } } while (0)
int main(void) {
    // default on; only an explicit 0/off turns it off
    CHECK(dm_movie_cpu_fallback_on(NULL) == 1);
    CHECK(dm_movie_cpu_fallback_on("1") == 1);
    CHECK(dm_movie_cpu_fallback_on("0") == 0);
    CHECK(dm_movie_cpu_fallback_on("off") == 0);
    CHECK(dm_movie_cpu_fallback_on("yes") == 1);
    // hardware by type first, then the AOSP software decoders by name
    const char *const *names = NULL;
    CHECK(dm_movie_avc_candidates(1, &names) == 3);
    CHECK(names[0] == NULL);
    CHECK(!strcmp(names[1], "c2.android.avc.decoder"));
    CHECK(!strcmp(names[2], "OMX.google.h264.decoder"));
    // OFF is exactly the old behaviour: by type or black frames
    CHECK(dm_movie_avc_candidates(0, &names) == 1);
    CHECK(names[0] == NULL);
    // the log can name the path a cutscene took
    CHECK(dm_movie_avc_is_software("c2.android.avc.decoder") == 1);
    CHECK(dm_movie_avc_is_software("OMX.google.h264.decoder") == 1);
    CHECK(dm_movie_avc_is_software("c2.qti.avc.decoder") == 0);
    CHECK(dm_movie_avc_is_software(NULL) == 0);
    printf(fails ? "%d FAILURES\n" : "ALL OK\n", fails);
    return fails != 0;
}
'''

@unittest.skipUnless(host_cc.posix(), 'needs a POSIX cc')
class MovieFallback(unittest.TestCase):
    def test_candidates(self):
        with tempfile.TemporaryDirectory() as d:
            src = Path(d) / 'harness.c'; src.write_text(HARNESS)
            exe = Path(d) / 'harness'
            r = subprocess.run(['cc', '-O2', '-std=gnu11', '-Wall', '-Wextra', '-Werror',
                                '-I', str(REPO / 'nxnative/dm/host'), str(src), '-o', str(exe)],
                               capture_output=True, text=True, timeout=120)
            self.assertEqual(r.returncode, 0, r.stderr)
            r = subprocess.run([str(exe)], capture_output=True, text=True, timeout=60)
            self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
            self.assertIn('ALL OK', r.stdout)

if __name__ == '__main__':
    unittest.main()
