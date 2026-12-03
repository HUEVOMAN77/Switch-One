// jni_vkprobe.c — sonda Vulkan de Switch One (biblioteca JNI propia, libvkprobe.so).
//
// Destino en el repo: android/app/src/main/cpp/jni_vkprobe.c
// (se compila con android/app/src/main/cpp/CMakeLists.txt vía externalNativeBuild).
//
// Qué hace: Java_com_nx_android_game_Native_probeVulkanCaps() crea su propia
// instancia mínima de Vulkan en el proceso de la app (sin lanzar ningún juego,
// sin superficie, sin crear un VkDevice) y devuelve un JSON con lo que el
// chequeo de compatibilidad necesita, o NULL si la sonda no está o falló.
// Java_com_nx_android_game_Native_probeVulkanCapsForDriver(path) hace lo
// mismo, pero midiendo el Turnip instalado de esa ruta (vía adrenotools);
// el JSON es el mismo en los dos casos.
// La función nunca lanza una excepción JNI: cualquier fallo devuelve NULL.
//
// Por qué una biblioteca propia y no dentro de libdmhost.so: libdmhost.so es
// un .so por juego que solo existe en el proceso :play y solo se carga al
// lanzar un juego (GameActivity.startGame, System.load por ruta absoluta);
// la sonda tiene que correr en el proceso de la app, sin lanzar nada.
// Ver NOTAS.md en sonda-vulkan/nativa.
//
// Origen de la lógica (todo verificado en la rama arm @ 0f98ed16):
//   - probes/vkprobe.c: dlopen de libvulkan.so, instancia sin extensiones,
//     primer dispositivo físico, properties2/features2, enumerar todas las
//     extensiones. De vkprobe.c NO se trae la prueba de zero-copy (crea un
//     VkDevice, reserva 8 GB y copia 64 MB en GPU: demasiado para una sonda
//     de capacidades) ni la tabla de formatos (el contrato no la pide).
//   - nxnative/dm/android/gfx_vk_core.c (vk_init): la detección de funciones
//     se espeja tal cual — dynamic rendering / timeline / imageless valen por
//     núcleo 1.2/1.3 O por sus extensiones KHR en 1.1/1.2 (promo12[]/promo13[]),
//     BC/ASTC/ETC2 salen de features.textureCompressionBC /
//     textureCompressionASTC_LDR / textureCompressionETC2 (:333), y el die() de :306 es lo que la
//     sonda permite predecir sin lanzar el juego.
//   - nxnative/dm/android/gfx_vk_quirks.c (vk_driver_kind,
//     vk_quirks_init): la clase del controlador y la guarda de
//     VK_KHR_driver_properties en 1.1.
//
// Notas de seguridad / alcance:
//   - Sin estado global: todo es local a la llamada, así que llamar dos veces
//     vuelve a sondear (la caché vive en el lado Kotlin, no aquí).
//   - No se enlaza -lvulkan: el cargador se abre con dlopen en tiempo de
//     ejecución; si no hay libvulkan.so, la sonda devuelve NULL en vez de
//     impedir que la biblioteca cargue.
//   - No se crea VkDevice ni superficie: solo se leen propiedades, funciones
//     y extensiones del dispositivo físico, que no necesitan dispositivo.
//   - No se lee ningún archivo, ruta, clave ni dato personal: solo Vulkan.
//   - minSdk 26: dlopen y <vulkan/vulkan.h> del NDK (API 24+) bastan.
//   - Turnip: probeVulkanCapsForDriver(path) mide el Turnip instalado de
//     esa ruta con el mismo JSON, cargándolo por adrenotools — el mismo
//     camino del host (gfx_vk_core.c, DM_VK_DRIVER) — porque la .so de
//     Turnip es un ICD (exporta vk_icdGetInstanceProcAddr, no
//     vkGetInstanceProcAddr) y un dlopen directo no daría el símbolo.
//     probeVulkanCaps() sigue reportando solo el controlador del sistema.

#define VK_NO_PROTOTYPES
#include <jni.h>
#include <dlfcn.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <stdio.h>
#include <stdarg.h>
#include <android/log.h>
#include <vulkan/vulkan.h>

#define VKPROBE_LOG_TAG "vkprobe"
#define VKPROBE_LOGW(...) __android_log_print(ANDROID_LOG_WARN, VKPROBE_LOG_TAG, __VA_ARGS__)

// ---------------------------------------------------------------------------
// Búfer JSON dinámico (solo crece; el llamador lo libera con free()).
// ---------------------------------------------------------------------------
typedef struct { char *s; size_t len; size_t cap; } jbuf;

static int jbuf_reserve(jbuf *b, size_t need) {
    if (b->len + need + 1 <= b->cap) return 1;
    size_t cap = b->cap ? b->cap : 4096;
    while (cap < b->len + need + 1) cap *= 2;
    char *ns = (char *)realloc(b->s, cap);
    if (!ns) return 0;
    b->s = ns;
    b->cap = cap;
    return 1;
}

static int jbuf_putn(jbuf *b, const char *s, size_t n) {
    if (!jbuf_reserve(b, n)) return 0;
    memcpy(b->s + b->len, s, n);
    b->len += n;
    b->s[b->len] = '\0';
    return 1;
}

static int jbuf_puts(jbuf *b, const char *s) { return jbuf_putn(b, s, strlen(s)); }

static int jbuf_printf(jbuf *b, const char *fmt, ...) {
    char tmp[512];
    va_list ap;
    va_start(ap, fmt);
    int n = vsnprintf(tmp, sizeof tmp, fmt, ap);
    va_end(ap);
    if (n < 0) return 0;
    if ((size_t)n < sizeof tmp) return jbuf_putn(b, tmp, (size_t)n);
    // Raro (una cadena larga): segundo intento con el tamaño exacto.
    char *big = (char *)malloc((size_t)n + 1);
    if (!big) return 0;
    va_start(ap, fmt);
    vsnprintf(big, (size_t)n + 1, fmt, ap);
    va_end(ap);
    int ok = jbuf_putn(b, big, (size_t)n);
    free(big);
    return ok;
}

// Una cadena C como literal JSON entre comillas, con escape (", \, <0x20).
// Los bytes >= 0x80 pasan tal cual (UTF-8 del nombre del dispositivo).
static int jbuf_put_json_string(jbuf *b, const char *s) {
    if (!jbuf_puts(b, "\"")) return 0;
    for (const unsigned char *p = (const unsigned char *)s; *p; p++) {
        char esc[8];
        switch (*p) {
        case '"':  if (!jbuf_puts(b, "\\\"")) return 0; break;
        case '\\': if (!jbuf_puts(b, "\\\\")) return 0; break;
        case '\b': if (!jbuf_puts(b, "\\b")) return 0; break;
        case '\f': if (!jbuf_puts(b, "\\f")) return 0; break;
        case '\n': if (!jbuf_puts(b, "\\n")) return 0; break;
        case '\r': if (!jbuf_puts(b, "\\r")) return 0; break;
        case '\t': if (!jbuf_puts(b, "\\t")) return 0; break;
        default:
            if (*p < 0x20) {
                snprintf(esc, sizeof esc, "\\u%04x", *p);
                if (!jbuf_puts(b, esc)) return 0;
            } else {
                if (!jbuf_putn(b, (const char *)p, 1)) return 0;
            }
            break;
        }
    }
    return jbuf_puts(b, "\"");
}

// ---------------------------------------------------------------------------
// Ayudas Vulkan (espejo del host).
// ---------------------------------------------------------------------------
static int has_ext(const VkExtensionProperties *e, uint32_t n, const char *name) {
    for (uint32_t i = 0; i < n; i++)
        if (!strcmp(e[i].extensionName, name)) return 1;
    return 0;
}

// Clase del controlador, como vk_driver_kind() en gfx_vk_quirks.c, pero con
// los valores que el contrato admite: "qualcomm" | "turnip" | "mali" |
// "panvk" | "xclipse" | "powervr" | "unknown". El host devuelve además
// "adreno (driver not named)" cuando el fabricante es Qualcomm y el
// driverID no se conoce; aquí eso es "unknown" (el contrato no tiene más).
static const char *driver_kind(VkDriverId id, const char *driver_name, const char *device_name) {
    switch ((int)id) {
#ifdef VK_DRIVER_ID_QUALCOMM_PROPRIETARY
    case VK_DRIVER_ID_QUALCOMM_PROPRIETARY: return "qualcomm";
#endif
#ifdef VK_DRIVER_ID_MESA_TURNIP
    case VK_DRIVER_ID_MESA_TURNIP: return "turnip";
#endif
#ifdef VK_DRIVER_ID_ARM_PROPRIETARY
    case VK_DRIVER_ID_ARM_PROPRIETARY: return "mali";
#endif
#ifdef VK_DRIVER_ID_MESA_PANVK
    case VK_DRIVER_ID_MESA_PANVK: return "panvk";
#endif
#ifdef VK_DRIVER_ID_SAMSUNG_PROPRIETARY
    case VK_DRIVER_ID_SAMSUNG_PROPRIETARY: return "xclipse";
#endif
#ifdef VK_DRIVER_ID_IMAGINATION_PROPRIETARY
    case VK_DRIVER_ID_IMAGINATION_PROPRIETARY: return "powervr";
#endif
    default: break;
    }
    // Un Turnip que no da su driverID: por el nombre del controlador o del
    // dispositivo (gfx_vk_quirks.c, vk_quirks_init). Solo cuando no hay ID:
    // con ID conocido manda el ID.
    if (id == 0) {
        if (driver_name && strncmp(driver_name, "turnip", 6) == 0) return "turnip";
        if (device_name && strncmp(device_name, "Turnip", 6) == 0) return "turnip";
    }
    return "unknown";
}

// Versión del controlador como cadena. Turnip: la primera "M.N.P" de
// driverInfo ("Mesa 27.0.0-devel (git-...)"), como driver_row() en
// gfx_vk_core.c. El resto: la decodificación del host (d >> 22,
// (d >> 12) & 0x3ff, d & 0xfff), que el host aplica a todos los fabricantes.
static void fmt_driver_version(char *out, size_t n, const char *kind, uint32_t raw, const char *info) {
    if (!strcmp(kind, "turnip") && info && *info) {
        for (const char *c = info; *c; c++) {
            unsigned mj, mn, pt;
            if (*c >= '0' && *c <= '9' && (c == info || c[-1] < '0' || c[-1] > '9') &&
                sscanf(c, "%u.%u.%u", &mj, &mn, &pt) == 3) {
                snprintf(out, n, "%u.%u.%u", mj, mn, pt);
                return;
            }
        }
    }
    snprintf(out, n, "%u.%u.%u", raw >> 22, (raw >> 12) & 0x3ff, raw & 0xfff);
}

// Encadena un struct de funciones en la pNext (todos empiezan con
// sType + pNext, como VkBaseOutStructure).
static VkBaseOutStructure *chain_push(VkBaseOutStructure *head, VkBaseOutStructure *s) {
    s->pNext = head;
    return s;
}

// ---------------------------------------------------------------------------
// La sonda. Devuelve el JSON con malloc() o NULL ante cualquier fallo.
// ---------------------------------------------------------------------------
// ---------------------------------------------------------------------------
// La sonda. Devuelve el JSON con malloc() o NULL ante cualquier fallo.
//
// probe_with_gipa() es el cuerpo común: con el vkGetInstanceProcAddr que se
// le pase (del cargador del sistema o del Turnip vía adrenotools) crea la
// instancia mínima, enumera el primer dispositivo físico y devuelve el JSON
// del contrato. No abre ni cierra ninguna biblioteca: eso es del llamador.
// ---------------------------------------------------------------------------
static char *probe_with_gipa(PFN_vkGetInstanceProcAddr gipa) {
    if (!gipa) return NULL;

    PFN_vkCreateInstance vkCreateInstance =
        (PFN_vkCreateInstance)gipa(NULL, "vkCreateInstance");
    PFN_vkEnumerateInstanceVersion vkEnumerateInstanceVersion =
        (PFN_vkEnumerateInstanceVersion)gipa(NULL, "vkEnumerateInstanceVersion");
    if (!vkCreateInstance) { VKPROBE_LOGW("no vkCreateInstance"); return NULL; }

    // La API que se pide a la instancia: la del cargador, topada a 1.3
    // (probes/vkprobe.c). La "api" del JSON es la DEL DISPOSITIVO, no esta.
    uint32_t iver = VK_API_VERSION_1_0;
    if (vkEnumerateInstanceVersion) vkEnumerateInstanceVersion(&iver);
    uint32_t want_api = iver >= VK_API_VERSION_1_3 ? VK_API_VERSION_1_3 : iver;

    VkApplicationInfo app = {VK_STRUCTURE_TYPE_APPLICATION_INFO, NULL,
                             "vkprobe", 1, "switchone", 1, want_api};
    // Sin extensiones de instancia y sin capas: la sonda no crea superficie
    // ni dispositivo; no necesita VK_KHR_surface ni nada más.
    VkInstanceCreateInfo ici = {VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, NULL, 0,
                                &app, 0, NULL, 0, NULL};
    VkInstance inst = VK_NULL_HANDLE;
    VkResult r = vkCreateInstance(&ici, NULL, &inst);
    if (r != VK_SUCCESS) { VKPROBE_LOGW("vkCreateInstance failed: %d", (int)r); return NULL; }

    // Funciones de instancia (cargadas por vkGetInstanceProcAddr, como el host).
    PFN_vkDestroyInstance vkDestroyInstance =
        (PFN_vkDestroyInstance)gipa(inst, "vkDestroyInstance");
    PFN_vkEnumeratePhysicalDevices vkEnumeratePhysicalDevices =
        (PFN_vkEnumeratePhysicalDevices)gipa(inst, "vkEnumeratePhysicalDevices");
    PFN_vkGetPhysicalDeviceProperties2 vkGetPhysicalDeviceProperties2 =
        (PFN_vkGetPhysicalDeviceProperties2)gipa(inst, "vkGetPhysicalDeviceProperties2");
    PFN_vkGetPhysicalDeviceFeatures2 vkGetPhysicalDeviceFeatures2 =
        (PFN_vkGetPhysicalDeviceFeatures2)gipa(inst, "vkGetPhysicalDeviceFeatures2");
    PFN_vkEnumerateDeviceExtensionProperties vkEnumerateDeviceExtensionProperties =
        (PFN_vkEnumerateDeviceExtensionProperties)gipa(inst, "vkEnumerateDeviceExtensionProperties");
    if (!vkEnumeratePhysicalDevices || !vkGetPhysicalDeviceProperties2 ||
        !vkGetPhysicalDeviceFeatures2 || !vkEnumerateDeviceExtensionProperties) {
        // vkGetPhysicalDeviceProperties2 es núcleo desde Vulkan 1.1: un
        // cargador 1.0 no la tiene y la sonda no puede medir nada.
        VKPROBE_LOGW("loader without Vulkan 1.1 entry points");
        if (vkDestroyInstance) vkDestroyInstance(inst, NULL);
        return NULL;
    }

    char *json = NULL;
    VkExtensionProperties *ext = NULL;
    uint32_t ne = 0;

    // Primer dispositivo físico, como el host (vk_init) y vkprobe.c: un
    // teléfono tiene una GPU; el host también toma la primera.
    uint32_t npd = 0;
    if (vkEnumeratePhysicalDevices(inst, &npd, NULL) != VK_SUCCESS || npd == 0) {
        VKPROBE_LOGW("no physical device");
        goto out;
    }
    VkPhysicalDevice pd = VK_NULL_HANDLE;
    {   uint32_t one = 1;
        if (vkEnumeratePhysicalDevices(inst, &one, &pd) != VK_SUCCESS || one == 0) {
            VKPROBE_LOGW("no physical device");
            goto out;
        }
    }

    // Todas las extensiones del dispositivo (el contrato las pide todas).
    if (vkEnumerateDeviceExtensionProperties(pd, NULL, &ne, NULL) != VK_SUCCESS) {
        VKPROBE_LOGW("vkEnumerateDeviceExtensionProperties count failed");
        goto out;
    }
    ext = (VkExtensionProperties *)calloc(ne ? ne : 1, sizeof *ext);
    if (!ext) goto out;
    if (vkEnumerateDeviceExtensionProperties(pd, NULL, &ne, ext) != VK_SUCCESS) {
        VKPROBE_LOGW("vkEnumerateDeviceExtensionProperties failed");
        goto out;
    }

    // ---- identidad y límites ----
    // VkPhysicalDeviceDriverProperties es núcleo desde 1.2; en 1.1 solo con
    // VK_KHR_driver_properties (gfx_vk_quirks.c, vk_quirks_init). Encadenarla
    // sin esa guarda sería un error de uso válido en 1.1.
    uint32_t api = 0;
    VkPhysicalDeviceDriverProperties drv;
    memset(&drv, 0, sizeof drv);
    drv.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES;
    VkPhysicalDeviceProperties2 props;
    memset(&props, 0, sizeof props);
    props.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2;
    {
        // Primero una lectura sin cadena para saber la API exacta; la
        // decisión has_dp necesita la lista de extensiones, que ya tenemos.
        VkPhysicalDeviceProperties2 probe_props;
        memset(&probe_props, 0, sizeof probe_props);
        probe_props.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2;
        vkGetPhysicalDeviceProperties2(pd, &probe_props);
        api = probe_props.properties.apiVersion;
    }
    int has_dp = api >= VK_API_VERSION_1_2;
    if (!has_dp && api >= VK_API_VERSION_1_1)
        has_dp = has_ext(ext, ne, "VK_KHR_driver_properties");
    props.pNext = has_dp ? (void *)&drv : NULL;
    vkGetPhysicalDeviceProperties2(pd, &props);
    api = props.properties.apiVersion;   // la versión exacta del dispositivo
    const VkPhysicalDeviceLimits *lim = &props.properties.limits;

    // ---- funciones (espejo exacto de gfx_vk_core.c :298-304, :332) ----
    // En 1.2/1.3 valen los structs núcleo; en 1.1/1.2 valen los structs de
    // cada extensión KHR, encadenados SOLO si la extensión está presente
    // (el host hace lo mismo con su lista XF: si no está, el bit es 0).
    int v12 = api >= VK_API_VERSION_1_2;
    int v13 = api >= VK_API_VERSION_1_3;

    VkPhysicalDeviceVulkan13Features f13;
    memset(&f13, 0, sizeof f13);
    f13.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES;
    VkPhysicalDeviceVulkan12Features f12;
    memset(&f12, 0, sizeof f12);
    f12.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES;
    VkPhysicalDeviceVulkan11Features f11;
    memset(&f11, 0, sizeof f11);
    f11.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_1_FEATURES;
    VkPhysicalDeviceTimelineSemaphoreFeatures ftl;
    memset(&ftl, 0, sizeof ftl);
    ftl.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_TIMELINE_SEMAPHORE_FEATURES;
    VkPhysicalDeviceDynamicRenderingFeatures fdr;
    memset(&fdr, 0, sizeof fdr);
    fdr.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DYNAMIC_RENDERING_FEATURES;
    VkPhysicalDeviceImagelessFramebufferFeatures fif;
    memset(&fif, 0, sizeof fif);
    fif.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_IMAGELESS_FRAMEBUFFER_FEATURES;

    VkBaseOutStructure *xs = NULL;
    if (!v12 && has_ext(ext, ne, "VK_KHR_timeline_semaphore"))
        xs = chain_push(xs, (VkBaseOutStructure *)&ftl);
    if (!v13 && has_ext(ext, ne, "VK_KHR_dynamic_rendering"))
        xs = chain_push(xs, (VkBaseOutStructure *)&fdr);
    if (!v12 && has_ext(ext, ne, "VK_KHR_imageless_framebuffer"))
        xs = chain_push(xs, (VkBaseOutStructure *)&fif);
    f13.pNext = xs;
    f12.pNext = v13 ? (void *)&f13 : (void *)xs;
    f11.pNext = &f12;
    VkPhysicalDeviceFeatures2 ff;
    memset(&ff, 0, sizeof ff);
    ff.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2;
    ff.pNext = v12 ? (void *)&f11 : (void *)xs;
    vkGetPhysicalDeviceFeatures2(pd, &ff);

    int timeline = v12 ? (f12.timelineSemaphore != 0) : (ftl.timelineSemaphore != 0);
    int dynrender = v13 ? (f13.dynamicRendering != 0) : (fdr.dynamicRendering != 0);
    // Imageless exige además render pass 2 (gfx_vk_core.c :304): en 1.2 es
    // núcleo; en 1.1 vale la extensión VK_KHR_create_renderpass2.
    int imageless = v12 ? (f12.imagelessFramebuffer != 0)
                        : (fif.imagelessFramebuffer != 0 &&
                           has_ext(ext, ne, "VK_KHR_create_renderpass2"));
    int bc = ff.features.textureCompressionBC != 0;
    int astc = ff.features.textureCompressionASTC_LDR != 0;
    int etc2 = ff.features.textureCompressionETC2 != 0;

    const char *kind = has_dp
        ? driver_kind(drv.driverID, drv.driverName, props.properties.deviceName)
        : "unknown";
    char drv_ver[64];
    if (has_dp)
        fmt_driver_version(drv_ver, sizeof drv_ver, kind,
                           props.properties.driverVersion, drv.driverInfo);
    else
        drv_ver[0] = '\0';

    // ---- JSON (claves del contrato; lo que falte se omite) ----
    jbuf b;
    memset(&b, 0, sizeof b);
    int ok = 1;
    ok &= jbuf_printf(&b, "{\"probed\":true,\"api\":%u,", (unsigned)api);
    ok &= jbuf_puts(&b, "\"driver\":");
    ok &= jbuf_put_json_string(&b, kind);
    if (drv_ver[0]) {
        ok &= jbuf_puts(&b, ",\"driverVersion\":");
        ok &= jbuf_put_json_string(&b, drv_ver);
    }
    if (props.properties.deviceName[0]) {
        ok &= jbuf_puts(&b, ",\"deviceName\":");
        ok &= jbuf_put_json_string(&b, props.properties.deviceName);
    }
    ok &= jbuf_puts(&b, ",\"extensions\":[");
    for (uint32_t i = 0; ok && i < ne; i++) {
        if (i) ok &= jbuf_puts(&b, ",");
        ok &= jbuf_put_json_string(&b, ext[i].extensionName);
    }
    ok &= jbuf_puts(&b, "],");
    ok &= jbuf_printf(&b,
        "\"dynamicRendering\":%s,\"timelineSemaphore\":%s,"
        "\"imagelessFramebuffer\":%s,\"bcCompression\":%s,\"astcCompression\":%s,\"etc2Compression\":%s,"
        "\"maxImageDimension2D\":%u,\"maxMemoryAllocationCount\":%u}",
        dynrender ? "true" : "false", timeline ? "true" : "false",
        imageless ? "true" : "false", bc ? "true" : "false",
        astc ? "true" : "false", etc2 ? "true" : "false",
        (unsigned)lim->maxImageDimension2D,
        (unsigned)lim->maxMemoryAllocationCount);
    if (!ok) {
        VKPROBE_LOGW("out of memory building JSON");
        free(b.s);
        goto out;
    }
    json = b.s;

out:
    free(ext);
    if (vkDestroyInstance) vkDestroyInstance(inst, NULL);
    return json;
}

// La sonda del sistema: el cargador (libvulkan.so) con dlopen, como antes.
static char *probe_json(void) {
    void *lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (!lib) lib = dlopen("libvulkan.so.1", RTLD_NOW | RTLD_LOCAL);
    if (!lib) { VKPROBE_LOGW("no libvulkan.so: %s", dlerror()); return NULL; }

    PFN_vkGetInstanceProcAddr gipa =
        (PFN_vkGetInstanceProcAddr)dlsym(lib, "vkGetInstanceProcAddr");
    if (!gipa) { VKPROBE_LOGW("no vkGetInstanceProcAddr"); dlclose(lib); return NULL; }

    char *json = probe_with_gipa(gipa);
    dlclose(lib);
    return json;
}

// La sonda de un Turnip instalado (mejoras mejores, ítem 2): lo mismo que
// la del sistema, pero midiendo el controlador de la ruta que se le pase
// (la .so de un Turnip instalado: filesDir/drivers/<id>/libvulkan_freedreno.so).
//
// Por qué por adrenotools y no con dlopen directo sobre la .so: la .so de
// Turnip es un ICD de Vulkan — exporta vk_icdGetInstanceProcAddr, no
// vkGetInstanceProcAddr — así que un dlsym de vkGetInstanceProcAddr sobre
// ella devuelve NULL. El host lo resuelve igual: carga el controlador con
// adrenotools_open_libvulkan (libadrenotools.so, que la APK lleva al lado)
// y el vkGetInstanceProcAddr sale del manejador que adrenotools devuelve
// (nxnative/dm/android/gfx_vk_core.c, vk_init, DM_VK_DRIVER). Esta sonda
// espeja ese camino, con los mismos argumentos, para medir exactamente lo
// que el juego usaría. Sin libadrenotools.so no hay medida: el juego
// tampoco podría usar ese Turnip, así que devolver NULL es lo honesto.
//
// Diferencia deliberada con el host: el host exige además una GPU Vulkan
// 1.3 (drv_has_gpu) y si no la hay vuelve al controlador del sistema sin
// decir nada; la sonda NO filtra: devuelve lo medido aunque el Turnip no
// ofrezca GPU 1.3 (por ejemplo, un Turnip de otra generación de Adreno,
// que carga y luego no tiene GPU) — ese es justo el diagnóstico que se
// quiere ver en la pantalla.
//
// La biblioteca del controlador se deja cargada, como hace el host: un
// controlador no siempre se descarga limpio.
static char *probe_json_for_driver(const char *path) {
    if (!path || !*path) return NULL;
    const char *slash = strrchr(path, '/');
    if (!slash || !slash[1]) return NULL;   // la app siempre pasa una ruta absoluta
    if ((size_t)(slash - path) + 1 >= 512) return NULL;
    char drvdir[512], drvname[256];
    snprintf(drvdir, sizeof drvdir, "%.*s/", (int)(slash - path), path);
    snprintf(drvname, sizeof drvname, "%s", slash + 1);

    // La carpeta de bibliotecas del APK (donde adrenotools busca sus hooks):
    // la misma que la del host (la de libdmhost.so), aquí la de libvkprobe.so.
    Dl_info di; char dir[512] = "";
    if (!dladdr((void *)probe_with_gipa, &di) || !di.dli_fname ||
        !strrchr(di.dli_fname, '/')) {
        VKPROBE_LOGW("no apk lib dir for adrenotools");
        return NULL;
    }
    snprintf(dir, sizeof dir, "%.*s",
             (int)(strrchr(di.dli_fname, '/') - di.dli_fname), di.dli_fname);

    void *at = dlopen("libadrenotools.so", RTLD_NOW | RTLD_LOCAL);
    void *(*open_vk)(int, int, const char *, const char *, const char *, const char *, const char *, void **) =
        at ? (void *(*)(int, int, const char *, const char *, const char *, const char *, const char *, void **))dlsym(at, "adrenotools_open_libvulkan") : NULL;
    if (!open_vk) {
        VKPROBE_LOGW("no adrenotools_open_libvulkan (%s)",
                     at ? "no symbol" : dlerror());
        return NULL;
    }
    void *lib = open_vk(RTLD_NOW | RTLD_LOCAL, 1 /* ADRENOTOOLS_DRIVER_CUSTOM */,
                        NULL, dir, drvdir, drvname, NULL, NULL);
    if (!lib) {
        VKPROBE_LOGW("adrenotools could not load driver from %s", drvdir);
        return NULL;
    }
    PFN_vkGetInstanceProcAddr gipa =
        (PFN_vkGetInstanceProcAddr)dlsym(lib, "vkGetInstanceProcAddr");
    if (!gipa) {
        VKPROBE_LOGW("no vkGetInstanceProcAddr through adrenotools");
        return NULL;   // lib se deja cargada, como el host
    }
    return probe_with_gipa(gipa);   // lib se deja cargada (ver arriba)
}

// ---------------------------------------------------------------------------
// Entrada JNI (registro por nombre; jni_android.c tampoco usa JNI_OnLoad ni
// RegisterNatives). Nunca lanza: ante cualquier fallo devuelve NULL.
// ---------------------------------------------------------------------------
JNIEXPORT jstring JNICALL
Java_com_nx_android_game_Native_probeVulkanCaps(JNIEnv *env, jclass clazz) {
    (void)clazz;
    char *json = probe_json();
    if (!json) return NULL;
    jstring out = (*env)->NewStringUTF(env, json);
    free(json);
    // NewStringUTF devuelve NULL (con excepción pendiente) solo si no hay
    // memoria: se devuelve tal cual y el lado Kotlin lo trata como null.
    return out;
}

// La sonda del Turnip instalado: el mismo JSON que probeVulkanCaps, pero
// midiendo el controlador de la ruta que se le pase (vía adrenotools).
// Nunca lanza: ante cualquier fallo devuelve NULL.
JNIEXPORT jstring JNICALL
Java_com_nx_android_game_Native_probeVulkanCapsForDriver(JNIEnv *env, jclass clazz, jstring path) {
    (void)clazz;
    if (!path) return NULL;
    const char *cpath = (*env)->GetStringUTFChars(env, path, NULL);
    if (!cpath) return NULL;   // sin memoria: excepción pendiente, como NewStringUTF
    char *json = probe_json_for_driver(cpath);
    (*env)->ReleaseStringUTFChars(env, path, cpath);
    if (!json) return NULL;
    jstring out = (*env)->NewStringUTF(env, json);
    free(json);
    return out;
}
