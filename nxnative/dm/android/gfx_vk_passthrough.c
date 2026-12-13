// KYVREN 1.2 Fase 4: native Vulkan on Android, experimental and isolated
// (DM_VK_PASSTHROUGH, bool, default 0, per game). A game that renders with
// Vulkan itself (main imports vk* functions, no nvnBootstrapLoader: Hades
// and both Galaxies in the survey's evidence, 99-100 functions) hands its
// calls to the device's Vulkan driver, the way gl_android.c hands a GLES
// game's calls to the device's EGL/GLES. The pure decision/adaptation table
// is host/dm_vk_passthrough.c; this file is only the Android binding.
//
// Isolation, by construction:
//   · dm_vk_import() is the one entry (hle.c resolve_import, beside the GL
//     hook). With the switch off it returns NULL before touching anything,
//     so vk* imports keep their unimplemented stubs and the porter keeps
//     refusing the game with its reason: exactly the pre-Fase-4 behaviour.
//   · Nothing here calls vk_init, the NVN replay or its present path, and
//     no NVN/GLES game can reach it (their imports are not vk* names, and
//     the decision table never diverts them). The game's own instance,
//     device and swapchain are the driver's, on the app's ANativeWindow.
//   · Every driver call runs on the calling thread's big host stack (the
//     gl_android.c trampoline shape): a game thread's stack can be 8 KB.
//     Vulkan entry points take at most 8 register arguments in the shapes
//     a Switch game imports; a name the loader does not offer stays a stub
//     and logs UNIMPL, it is not invented here.
//
// What the probe adapts, and only this: VK_NN_vi_surface becomes
// VK_KHR_android_surface over dm_front_window() (and the extension list the
// game enumerates says VK_NN_vi_surface back), layers the game asks for are
// dropped with a log line (Switch layers do not exist on Android), the
// requested apiVersion is clamped to 1.1 (the Switch device's shape in
// hle_vk.m), a pipeline cache's initial data is dropped (it is NVIDIA's
// binary cache), and the swapchain request is adapted to the Android
// surface's capabilities by the pure table (extent, INHERIT transform,
// present mode, image count, composite alpha; an unoffered format is
// refused with its reason, never substituted).
//
// Known limits of the probe, stated instead of hidden (docs/
// MOTOR_ADAPTATIVO.md Fase 4): the system driver only -- DM_VK_DRIVER /
// Turnip selection lives inside gfx_vk_core.c's vk_init, which also creates
// the NVN backend's instance and device, so reusing it would break the
// isolation; no overlay, pause menu or frame pacing (those live in the NVN
// present path this file must not touch); the physical device is the real
// Adreno/Mali, not the Tegra-X1 shape hle_vk.m presents, so limits, memory
// types and format features are the phone's and a game that assumes the
// Switch's may fail with the driver's own result, logged in Spanish.
#ifdef __ANDROID__
#define VK_NO_PROTOTYPES
#define VK_USE_PLATFORM_ANDROID_KHR
#include "../host/hle.h"
#include "../host/dm_vk_passthrough.h"
#include <vulkan/vulkan.h>
#include <vulkan/vulkan_vi.h>
#include <android/native_window.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>

#define PTLOG(...) LOG("[vkpt] " __VA_ARGS__)
static void pt_fail(const char *what, int result) {
    dm_vkpt_note(DM_VKPT_EV_FAILURE);
    PTLOG("[RED] %s falló (VkResult %d): el passthrough experimental no "
          "puede seguir por este camino; apagá DM_VK_PASSTHROUGH en este "
          "juego para volver al rechazo con motivo.", what, result);
}

// ---------- the device loader ----------
static void *g_lib;
static PFN_vkGetInstanceProcAddr g_gipa;
static int loader_open(void) {
    if (g_gipa) return 1;
    g_lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (g_lib) g_gipa = (PFN_vkGetInstanceProcAddr)dlsym(g_lib, "vkGetInstanceProcAddr");
    if (!g_gipa) {
        static int said;
        if (!said++) pt_fail("cargar libvulkan.so del teléfono", 0);
        return 0;
    }
    return 1;
}
static void *real_sym(const char *name) {  // a loader export, or NULL
    return loader_open() ? (void *)g_gipa(NULL, name) : NULL;
}

// ---------- big-stack trampolines (the gl_android.c shape) ----------
#define NTRAMP 1024
void *g_vkpt_fn[NTRAMP];
static int g_ntramp;
extern const char vkpt_tramps[];
__asm__(".text\n.p2align 3\n.globl vkpt_tramps\n.hidden vkpt_tramps\nvkpt_tramps:\n.set vkpt_tk, 0\n.rept 1024\n"
        "    adrp x16, g_vkpt_fn\n    add x16, x16, :lo12:g_vkpt_fn\n    ldr x16, [x16, #(vkpt_tk * 8)]\n    b dm_bigstack_enter\n.set vkpt_tk, vkpt_tk + 1\n.endr\n");
static void *tramp(void *fn) {
    static pthread_mutex_t mu = PTHREAD_MUTEX_INITIALIZER;
    void *r = NULL;
    if (!fn) return NULL;
    pthread_mutex_lock(&mu);
    for (int i = 0; i < g_ntramp; i++)
        if (g_vkpt_fn[i] == fn) { r = (void *)(vkpt_tramps + 16 * i); break; }
    if (!r && g_ntramp < NTRAMP) {
        g_vkpt_fn[g_ntramp] = fn;
        r = (void *)(vkpt_tramps + 16 * g_ntramp++);
    }
    pthread_mutex_unlock(&mu);
    if (!r) {  // more names than stubs: the call runs on the game's stack
        static int said;
        if (!said++) PTLOG("[RED] más de %d funciones Vulkan: el resto corre "
                           "en la pila del juego.", NTRAMP);
        return fn;
    }
    return r;
}
// A wrapper below, run on the big stack like every driver call.
#define PTW(name, ret, ...)                                                        \
    static ret w_##name(__VA_ARGS__) __attribute__((used));                        \
    extern const char w_##name##_bs[];                                             \
    __asm__(".text\n.p2align 2\n.globl w_" #name "_bs\n.hidden w_" #name "_bs\n"   \
            "w_" #name "_bs:\n    adrp x16, w_" #name "\n"                         \
            "    add x16, x16, :lo12:w_" #name "\n    b dm_bigstack_enter\n");    \
    static ret w_##name(__VA_ARGS__)

// The instance/device the game made, so the swapchain wrapper can ask the
// surface's capabilities (it is handed a device, never a physical device).
static VkInstance g_inst;
static VkPhysicalDevice g_pd;
static VkDevice g_dev;
ANativeWindow *dm_front_window(void);  // gfx_vk_present.c: weak NULL there,
                                       // the app's window from the front
void dm_guest_frame_tick(void);        // host: the guest clock's present tick

static void *wrap_lookup(const char *name);  // below, after the wrappers

PTW(vkGetInstanceProcAddr, PFN_vkVoidFunction, VkInstance inst, const char *name) {
    if (!name) return NULL;
    void *w = wrap_lookup(name);
    if (w) return (PFN_vkVoidFunction)w;
    if (!loader_open()) return NULL;
    // Instance functions through the real loader with the game's instance;
    // global ones with NULL. A name the loader does not offer is NULL, so
    // the game takes its own "extension absent" branch.
    PFN_vkVoidFunction f = g_gipa(inst, name);
    return f ? (PFN_vkVoidFunction)tramp((void *)f) : NULL;
}

PTW(vkGetDeviceProcAddr, PFN_vkVoidFunction, VkDevice dev, const char *name) {
    if (!name) return NULL;
    void *w = wrap_lookup(name);
    if (w) return (PFN_vkVoidFunction)w;
    if (!loader_open() || !g_inst) return NULL;
    PFN_vkGetDeviceProcAddr gdpa =
        (PFN_vkGetDeviceProcAddr)g_gipa(g_inst, "vkGetDeviceProcAddr");
    PFN_vkVoidFunction f = gdpa ? gdpa(dev, name) : NULL;
    return f ? (PFN_vkVoidFunction)tramp((void *)f) : NULL;
}

PTW(vkCreateInstance, VkResult, const VkInstanceCreateInfo *ci,
    const VkAllocationCallbacks *alloc, VkInstance *out) {
    if (!loader_open() || !ci || !out) return VK_ERROR_INITIALIZATION_FAILED;
    const char *exts[64];
    int flags = 0;
    int n = dm_vkpt_translate_instance_exts(ci->ppEnabledExtensionNames,
                                            (int)ci->enabledExtensionCount,
                                            exts, 64, &flags);
    if (n < 0) {
        pt_fail("traducir las extensiones de instancia que pide el juego", 0);
        return VK_ERROR_EXTENSION_NOT_PRESENT;
    }
    VkApplicationInfo app;
    VkInstanceCreateInfo mine = *ci;
    if (ci->pApplicationInfo) {
        app = *ci->pApplicationInfo;
        if (app.apiVersion > VK_API_VERSION_1_1) {
            PTLOG("apiVersion pedida %u.%u: se limita a 1.1, la forma del "
                  "dispositivo de Switch.", VK_API_VERSION_MAJOR(app.apiVersion),
                  VK_API_VERSION_MINOR(app.apiVersion));
            app.apiVersion = VK_API_VERSION_1_1;
        }
        mine.pApplicationInfo = &app;
    }
    if (ci->enabledLayerCount) {
        PTLOG("capas pedidas (%u) descartadas: las capas de Switch no "
              "existen en Android.", ci->enabledLayerCount);
        mine.enabledLayerCount = 0;
        mine.ppEnabledLayerNames = NULL;
    }
    mine.enabledExtensionCount = (uint32_t)n;
    mine.ppEnabledExtensionNames = exts;
    PFN_vkCreateInstance real =
        (PFN_vkCreateInstance)g_gipa(NULL, "vkCreateInstance");
    VkResult r = real ? real(&mine, alloc, out) : VK_ERROR_INITIALIZATION_FAILED;
    if (r != VK_SUCCESS) {
        for (int i = 0; i < n; i++) PTLOG("extensión pedida: %s", exts[i]);
        pt_fail("vkCreateInstance en el driver del teléfono", r);
        return r;
    }
    g_inst = *out;
    dm_vkpt_note(DM_VKPT_EV_INSTANCE);
    PTLOG("%s Extensiones: %d%s.", dm_vkpt_reason_es(DM_VKPT_TRY), n,
          (flags & DM_VKPT_EXT_REPLACED_VI)
              ? " (VK_NN_vi_surface adaptada a VK_KHR_android_surface)" : "");
    return r;
}

PTW(vkEnumerateInstanceExtensionProperties, VkResult, const char *layer,
    uint32_t *count, VkExtensionProperties *props) {
    if (!loader_open() || !count) return VK_ERROR_INITIALIZATION_FAILED;
    PFN_vkEnumerateInstanceExtensionProperties real =
        (PFN_vkEnumerateInstanceExtensionProperties)g_gipa(
            NULL, "vkEnumerateInstanceExtensionProperties");
    if (!real) return VK_ERROR_INITIALIZATION_FAILED;
    VkResult r = real(layer, count, props);
    // The game looks for its own WSI by name: say VK_NN_vi_surface where the
    // loader said VK_KHR_android_surface (the surface wrapper adapts it).
    if (props && (r == VK_SUCCESS || r == VK_INCOMPLETE))
        for (uint32_t i = 0; i < *count; i++)
            if (!strcmp(props[i].extensionName, "VK_KHR_android_surface"))
                strcpy(props[i].extensionName, "VK_NN_vi_surface");
    return r;
}

PTW(vkCreateDevice, VkResult, VkPhysicalDevice pd,
    const VkDeviceCreateInfo *ci, const VkAllocationCallbacks *alloc,
    VkDevice *out) {
    if (!loader_open() || !g_inst || !ci || !out)
        return VK_ERROR_INITIALIZATION_FAILED;
    PFN_vkCreateDevice real =
        (PFN_vkCreateDevice)g_gipa(g_inst, "vkCreateDevice");
    VkResult r = real ? real(pd, ci, alloc, out) : VK_ERROR_INITIALIZATION_FAILED;
    if (r != VK_SUCCESS) {
        for (uint32_t i = 0; i < ci->enabledExtensionCount; i++)
            PTLOG("extensión de dispositivo pedida: %s",
                  ci->ppEnabledExtensionNames[i]);
        pt_fail("vkCreateDevice en el driver del teléfono", r);
        return r;
    }
    g_pd = pd;
    g_dev = *out;
    dm_vkpt_note(DM_VKPT_EV_DEVICE);
    PTLOG("dispositivo Vulkan del teléfono creado (%u extensiones).",
          ci->enabledExtensionCount);
    return r;
}

PTW(vkCreateViSurfaceNN, VkResult, VkInstance inst,
    const VkViSurfaceCreateInfoNN *ci, const VkAllocationCallbacks *alloc,
    VkSurfaceKHR *out) {
    (void)ci;  // the vi layer handle: the app has one window, it is the layer
    if (!loader_open() || !out) return VK_ERROR_INITIALIZATION_FAILED;
    ANativeWindow *win = dm_front_window();
    if (!win) {
        dm_vkpt_note(DM_VKPT_EV_FAILURE);
        PTLOG("[RED] %s", dm_vkpt_swap_reason_es(DM_VKPT_SWAP_NO_WINDOW));
        return VK_ERROR_SURFACE_LOST_KHR;
    }
    PFN_vkCreateAndroidSurfaceKHR real = (PFN_vkCreateAndroidSurfaceKHR)g_gipa(
        inst, "vkCreateAndroidSurfaceKHR");
    if (!real) {
        pt_fail("vkCreateAndroidSurfaceKHR en el loader del teléfono", 0);
        return VK_ERROR_EXTENSION_NOT_PRESENT;
    }
    VkAndroidSurfaceCreateInfoKHR ai = {
        VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR, NULL, 0, win};
    VkResult r = real(inst, &ai, alloc, out);
    if (r != VK_SUCCESS) { pt_fail("crear la superficie Android", r); return r; }
    dm_vkpt_note(DM_VKPT_EV_SURFACE);
    PTLOG("superficie vi adaptada a la ventana de la app (%dx%d).",
          ANativeWindow_getWidth(win), ANativeWindow_getHeight(win));
    return r;
}

PTW(vkCreateSwapchainKHR, VkResult, VkDevice dev,
    const VkSwapchainCreateInfoKHR *ci, const VkAllocationCallbacks *alloc,
    VkSwapchainKHR *out) {
    if (!loader_open() || !g_inst || !ci || !out)
        return VK_ERROR_INITIALIZATION_FAILED;
    VkSwapchainCreateInfoKHR mine = *ci;
    if (g_pd && ci->surface) {
        PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR caps_fn =
            (PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR)g_gipa(
                g_inst, "vkGetPhysicalDeviceSurfaceCapabilitiesKHR");
        PFN_vkGetPhysicalDeviceSurfaceFormatsKHR fmt_fn =
            (PFN_vkGetPhysicalDeviceSurfaceFormatsKHR)g_gipa(
                g_inst, "vkGetPhysicalDeviceSurfaceFormatsKHR");
        PFN_vkGetPhysicalDeviceSurfacePresentModesKHR mode_fn =
            (PFN_vkGetPhysicalDeviceSurfacePresentModesKHR)g_gipa(
                g_inst, "vkGetPhysicalDeviceSurfacePresentModesKHR");
        VkSurfaceCapabilitiesKHR caps;
        if (caps_fn && caps_fn(g_pd, ci->surface, &caps) == VK_SUCCESS) {
            uint32_t fmts[32], modes[16];
            int nfmt = 0, nmode = 0;
            if (fmt_fn) {
                uint32_t n = 32;
                VkSurfaceFormatKHR sf[32];
                if (fmt_fn(g_pd, ci->surface, &n, sf) >= 0) {
                    if (n > 32) n = 32;
                    for (uint32_t i = 0; i < n; i++) fmts[nfmt++] = (uint32_t)sf[i].format;
                }
            }
            if (mode_fn) {
                uint32_t n = 16;
                VkPresentModeKHR pm[16];
                if (mode_fn(g_pd, ci->surface, &n, pm) >= 0) {
                    if (n > 16) n = 16;
                    for (uint32_t i = 0; i < n; i++) modes[nmode++] = (uint32_t)pm[i];
                }
            }
            dm_vkpt_swap_req req = {ci->imageExtent.width, ci->imageExtent.height,
                                    (uint32_t)ci->imageFormat, ci->minImageCount,
                                    (uint32_t)ci->presentMode,
                                    (uint32_t)ci->preTransform,
                                    (uint32_t)ci->compositeAlpha};
            dm_vkpt_surface_caps sc = {
                .has_window = dm_front_window() != NULL,
                .cur_width = caps.currentExtent.width,
                .cur_height = caps.currentExtent.height,
                .min_width = caps.minImageExtent.width,
                .min_height = caps.minImageExtent.height,
                .max_width = caps.maxImageExtent.width,
                .max_height = caps.maxImageExtent.height,
                .min_images = caps.minImageCount,
                .max_images = caps.maxImageCount,
                .supported_transforms = (uint32_t)caps.supportedTransforms,
                .current_transform = (uint32_t)caps.currentTransform,
                .supported_alpha = (uint32_t)caps.supportedCompositeAlpha,
                .formats = fmts, .n_formats = nfmt,
                .present_modes = modes, .n_present_modes = nmode};
            int outcome = dm_vkpt_adapt_swapchain(&req, &sc);
            if (outcome != DM_VKPT_SWAP_OK) {
                dm_vkpt_note(DM_VKPT_EV_FAILURE);
                PTLOG("[RED] swapchain pedido %ux%u formato %d: %s",
                      ci->imageExtent.width, ci->imageExtent.height,
                      (int)ci->imageFormat, dm_vkpt_swap_reason_es(outcome));
                return outcome == DM_VKPT_SWAP_BAD_FORMAT
                           ? VK_ERROR_FORMAT_NOT_SUPPORTED
                           : VK_ERROR_SURFACE_LOST_KHR;
            }
            mine.imageExtent = (VkExtent2D){req.width, req.height};
            mine.minImageCount = req.image_count;
            mine.presentMode = (VkPresentModeKHR)req.present_mode;
            mine.preTransform = (VkSurfaceTransformFlagBitsKHR)req.pre_transform;
            mine.compositeAlpha = (VkCompositeAlphaFlagBitsKHR)req.composite_alpha;
            PTLOG("swapchain %ux%u (pedido %ux%u), %u imágenes, present %u, "
                  "transform %#x.", req.width, req.height,
                  ci->imageExtent.width, ci->imageExtent.height,
                  req.image_count, req.present_mode, req.pre_transform);
        }
    }
    PFN_vkGetDeviceProcAddr gdpa =
        (PFN_vkGetDeviceProcAddr)g_gipa(g_inst, "vkGetDeviceProcAddr");
    PFN_vkCreateSwapchainKHR real = gdpa
        ? (PFN_vkCreateSwapchainKHR)gdpa(dev, "vkCreateSwapchainKHR") : NULL;
    VkResult r = real ? real(dev, &mine, alloc, out)
                      : VK_ERROR_INITIALIZATION_FAILED;
    if (r != VK_SUCCESS) { pt_fail("vkCreateSwapchainKHR", r); return r; }
    dm_vkpt_note(DM_VKPT_EV_SWAPCHAIN);
    return r;
}

PTW(vkQueuePresentKHR, VkResult, VkQueue queue, const VkPresentInfoKHR *pi) {
    if (!loader_open() || !g_inst) return VK_ERROR_INITIALIZATION_FAILED;
    PFN_vkGetDeviceProcAddr gdpa =
        (PFN_vkGetDeviceProcAddr)g_gipa(g_inst, "vkGetDeviceProcAddr");
    PFN_vkQueuePresentKHR real = gdpa
        ? (PFN_vkQueuePresentKHR)gdpa(g_dev, "vkQueuePresentKHR") : NULL;
    if (!real) { pt_fail("vkQueuePresentKHR en el driver", 0);
                 return VK_ERROR_INITIALIZATION_FAILED; }
    VkResult r = real(queue, pi);
    uint64_t n = dm_vkpt_count(DM_VKPT_EV_PRESENT) + 1;
    dm_vkpt_note(DM_VKPT_EV_PRESENT);
    dm_guest_frame_tick();  // the guest clock advances per present, as NVN/GL
    if (n == 1 || n % 1800 == 0)
        PTLOG("present %llu del Vulkan nativo (VkResult %d).",
              (unsigned long long)n, r);
    if (r < 0) pt_fail("vkQueuePresentKHR", r);
    return r;
}

PTW(vkCreatePipelineCache, VkResult, VkDevice dev,
    const VkPipelineCacheCreateInfo *ci, const VkAllocationCallbacks *alloc,
    VkPipelineCache *out) {
    if (!loader_open() || !g_inst || !ci || !out)
        return VK_ERROR_INITIALIZATION_FAILED;
    VkPipelineCacheCreateInfo mine = *ci;
    if (mine.initialDataSize) {  // NVIDIA's binary cache: another driver's
        static int said;         // data, the phone's driver cannot read it
        if (!said++) PTLOG("caché de pipelines inicial descartada (%zu bytes "
                           "del driver de Switch).", mine.initialDataSize);
        mine.initialDataSize = 0;
        mine.pInitialData = NULL;
    }
    PFN_vkGetDeviceProcAddr gdpa =
        (PFN_vkGetDeviceProcAddr)g_gipa(g_inst, "vkGetDeviceProcAddr");
    PFN_vkCreatePipelineCache real = gdpa
        ? (PFN_vkCreatePipelineCache)gdpa(dev, "vkCreatePipelineCache") : NULL;
    VkResult r = real ? real(dev, &mine, alloc, out)
                      : VK_ERROR_INITIALIZATION_FAILED;
    if (r != VK_SUCCESS) pt_fail("vkCreatePipelineCache", r);
    return r;
}

static void *wrap_lookup(const char *name) {
    static const struct { const char *name; void *fn; } wraps[] = {
        {"vkGetInstanceProcAddr", (void *)w_vkGetInstanceProcAddr_bs},
        {"vkGetDeviceProcAddr", (void *)w_vkGetDeviceProcAddr_bs},
        {"vkCreateInstance", (void *)w_vkCreateInstance_bs},
        {"vkEnumerateInstanceExtensionProperties",
         (void *)w_vkEnumerateInstanceExtensionProperties_bs},
        {"vkCreateDevice", (void *)w_vkCreateDevice_bs},
        {"vkCreateViSurfaceNN", (void *)w_vkCreateViSurfaceNN_bs},
        {"vkCreateSwapchainKHR", (void *)w_vkCreateSwapchainKHR_bs},
        {"vkQueuePresentKHR", (void *)w_vkQueuePresentKHR_bs},
        {"vkCreatePipelineCache", (void *)w_vkCreatePipelineCache_bs},
    };
    for (unsigned i = 0; i < sizeof wraps / sizeof *wraps; i++)
        if (!strcmp(wraps[i].name, name)) return wraps[i].fn;
    return NULL;
}

// The one entry: hle.c resolve_import asks here for a vk* name the host's
// table does not implement, beside the GL hook. Switch off: NULL at once,
// the import keeps its unimplemented stub and nothing in this file has run.
// Switch on: a wrapper above, else the loader's own function behind a
// big-stack trampoline, else NULL (a stub, named in the UNIMPL log).
void *dm_vk_import(const char *name) {
    if (!dm_vkpt_is_vk_name(name) || !dm_vkpt_enabled()) return NULL;
    void *w = wrap_lookup(name);
    if (w) { dm_vkpt_note(DM_VKPT_EV_IMPORT); return w; }
    void *f = real_sym(name);
    if (!f) {
        PTLOG("[RED] el loader del teléfono no ofrece %s: queda como stub "
              "sin implementar y el registro lo nombra (UNIMPL).", name);
        return NULL;
    }
    dm_vkpt_note(DM_VKPT_EV_IMPORT);
    return tramp(f);
}
#endif  // __ANDROID__
