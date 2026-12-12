# KYVREN Sistema Dual Fase 3: the persistent VkPipelineCache envelope
# (nxnative/dm/android/gfx_vk_pipeline_cache.inc) compiled on the host with a
# stub driver: what one run saves, the next run loads and reuses; a corrupt or
# foreign (other GPU/driver) cache is ignored, never handed to the driver.
# The real driver merge (vkCreatePipelineCache with initial data, then new
# pipelines joining the same cache object) is Vulkan's; this tests our
# envelope around it: identity, SHA-256, atomic publish, reuse.
import subprocess, tempfile, unittest
from pathlib import Path
import sys
REPO = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO / 'tests'))
import host_cc  # noqa: E402

HARNESS = r'''
#define _GNU_SOURCE
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <stdatomic.h>
#include <pthread.h>
#include <unistd.h>
// --- stub Vulkan + driver -------------------------------------------------
#define VK_UUID_SIZE 16
#define VK_SUCCESS 0
#define VK_NULL_HANDLE NULL
#define VK_PIPELINE_CACHE_HEADER_VERSION_ONE 1
enum { VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ID_PROPERTIES = 1,
       VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2 = 2,
       VK_STRUCTURE_TYPE_PIPELINE_CACHE_CREATE_INFO = 3 };
typedef int VkResult;
typedef void *VkPipelineCache;
typedef struct { int sType; void *pNext; uint8_t deviceUUID[16], driverUUID[16]; } VkPhysicalDeviceIDProperties;
typedef struct { int sType; void *pNext; struct { uint32_t vendorID, deviceID, driverVersion, apiVersion; uint8_t pipelineCacheUUID[16]; } properties; } VkPhysicalDeviceProperties2;
typedef struct { int sType; const void *pNext; int flags; size_t initialDataSize; const void *pInitialData; } VkPipelineCacheCreateInfo;
// the stub driver's cache blob: Vulkan header (32 bytes) + payload the "driver" grew
static uint8_t g_driver[512]; static size_t g_driver_n;
static void driver_reset(uint32_t vendor, uint32_t device, const uint8_t uuid[16], size_t payload) {
    memset(g_driver, 0xA5, sizeof g_driver);
    uint32_t hdr[4] = {32, VK_PIPELINE_CACHE_HEADER_VERSION_ONE, vendor, device};
    memcpy(g_driver, hdr, 16); memcpy(g_driver + 16, uuid, 16);
    g_driver_n = 32 + payload;
}
static struct { void *pd, *dev; VkPipelineCache pcache;
    struct { uint32_t vendorID, deviceID, driverVersion, apiVersion; uint8_t pipelineCacheUUID[16]; } props; } V;
static size_t g_loaded_n;   // initialDataSize the driver was handed
void vkGetPhysicalDeviceProperties2(void *pd, VkPhysicalDeviceProperties2 *p) {
    (void)pd; VkPhysicalDeviceIDProperties *id = p->pNext;
    memset(id->deviceUUID, 0x11, 16); memset(id->driverUUID, 0x22, 16);
}
VkResult vkCreatePipelineCache(void *dev, const VkPipelineCacheCreateInfo *info, const void *alloc, VkPipelineCache *out) {
    (void)dev; (void)alloc; g_loaded_n = info->initialDataSize;
    if (info->initialDataSize) { memcpy(g_driver, info->pInitialData, info->initialDataSize); g_driver_n = info->initialDataSize; }
    *out = (void *)1; return VK_SUCCESS;
}
VkResult vkGetPipelineCacheData(void *dev, VkPipelineCache cache, size_t *n, void *data) {
    (void)dev; (void)cache;
    if (!data) { *n = g_driver_n; return VK_SUCCESS; }
    if (*n < g_driver_n) return -1;
    memcpy(data, g_driver, g_driver_n); *n = g_driver_n; return VK_SUCCESS;
}
#define LOG(...) do { fprintf(stderr, __VA_ARGS__); fputc('\n', stderr); } while (0)
#define VKLOG(...) LOG(__VA_ARGS__)
// --- the real envelope ------------------------------------------------------
#include "gfx_vk_pipeline_cache.inc"
static int fails;
#define CHECK(cond) do { if (!(cond)) { printf("FAIL %s:%d %s\n", __FILE__, __LINE__, #cond); fails++; } } while (0)
static void fresh_process(void) {   // what a new :play process starts with
    V.pcache = NULL; g_pcache_path[0] = 0; g_pcache_saved = 0; g_pcache_bytes = 0;
    g_pcache_digest_valid = 0; g_pcache_migrate = 0;
    atomic_store(&g_pcache_generation, 0); atomic_store(&g_pcache_size, 0);
    atomic_store(&g_pcache_kick_gen, 0); atomic_store(&g_pcache_kick_ns, 0);
}
int main(int argc, char **argv) {
    if (argc < 2) return 2;
    setenv("DM_ROOT", argv[1], 1);
    memset(V.props.pipelineCacheUUID, 0x33, 16);
    V.props.vendorID = 0x5143; V.props.deviceID = 0x642; V.props.driverVersion = 7; V.props.apiVersion = 0x401000;
    // run 1: no cache on disk; the driver builds pipelines (blob grows); save persists it
    fresh_process(); driver_reset(V.props.vendorID, V.props.deviceID, V.props.pipelineCacheUUID, 100);
    CHECK(pcache_load() == 0); CHECK(g_loaded_n == 0); CHECK(V.pcache != NULL);
    vk_pipeline_cache_changed(); vk_pipeline_cache_save();
    char path[1100]; snprintf(path, sizeof path, "%s/vk_pipeline_cache.bin", argv[1]);
    CHECK(access(path, F_OK) == 0);
    // run 2: the saved cache is loaded and handed back to the driver (reuse)
    fresh_process(); driver_reset(V.props.vendorID, V.props.deviceID, V.props.pipelineCacheUUID, 0);
    CHECK(pcache_load() == 132); CHECK(g_loaded_n == 132);
    // run 2 grows it further (merge: loaded + new); the next save publishes the union
    g_driver_n = 200; vk_pipeline_cache_changed(); vk_pipeline_cache_save();
    fresh_process(); CHECK(pcache_load() == 200);
    // a corrupt file (digest mismatch) is ignored, an empty cache is created
    FILE *f = fopen(path, "r+b"); fseek(f, 200, SEEK_SET); fputc(0xFF, f); fclose(f);
    fresh_process(); CHECK(pcache_load() == 0); CHECK(V.pcache != NULL);
    // another GPU/driver identity is ignored the same way
    fresh_process(); driver_reset(V.props.vendorID, V.props.deviceID, V.props.pipelineCacheUUID, 100);
    pcache_load(); vk_pipeline_cache_changed(); vk_pipeline_cache_save();
    V.props.deviceID = 0x999;
    fresh_process(); CHECK(pcache_load() == 0);
    printf(fails ? "%d FAILURES\n" : "ALL OK\n", fails);
    return fails != 0;
}
'''

@unittest.skipUnless(host_cc.posix(), 'needs a POSIX cc')
class PipelineCacheEnvelope(unittest.TestCase):
    def test_persists_and_reuses(self):
        with tempfile.TemporaryDirectory() as d:
            src = Path(d) / 'harness.c'; src.write_text(HARNESS)
            exe = Path(d) / 'harness'
            r = subprocess.run(['cc', '-O2', '-std=gnu11', '-Wall', '-Wextra',
                                '-I', str(REPO / 'nxnative/dm/android'),
                                '-I', str(REPO / 'nxnative/dm/android/compat/include'),
                                str(src), str(REPO / 'nxnative/dm/android/compat/sha256.c'),
                                '-lpthread', '-o', str(exe)],
                               capture_output=True, text=True, timeout=120)
            self.assertEqual(r.returncode, 0, r.stderr)
            pack = Path(d) / 'pack'; pack.mkdir()
            r = subprocess.run([str(exe), str(pack)], capture_output=True, text=True, timeout=60)
            self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
            self.assertIn('ALL OK', r.stdout)

if __name__ == '__main__':
    unittest.main()
