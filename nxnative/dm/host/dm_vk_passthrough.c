// KYVREN 1.2 Fase 4: the pure half of the native-Vulkan passthrough probe
// (dm_vk_passthrough.h says what exists today and why this is isolated).
// No driver, no window, no allocation: classification, decision, extension
// translation, swapchain adaptation, counters and Spanish reasons, so the
// whole table is tested on x86_64 under ASan/UBSan (tests/
// test_dm_vk_passthrough.py) before any phone runs it.
#include "dm_vk_passthrough.h"
#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>

int dm_vkpt_is_vk_name(const char *name) {
    // vk followed by an upper-case letter, as the survey's vk[A-Z] count.
    // "vk" alone and vk-prefixed non-entry-points stay ordinary imports.
    return name && name[0] == 'v' && name[1] == 'k' && name[2] >= 'A' && name[2] <= 'Z';
}

void dm_vkpt_note_import(dm_vkpt_facts *f, const char *name) {
    if (!f || !name) return;
    if (!strcmp(name, "nvnBootstrapLoader")) f->has_nvn_bootstrap = 1;
    else if (!strcmp(name, "eglCreateWindowSurface")) f->has_egl_window = 1;
    else if (!strcmp(name, "glShaderSource")) f->gl_names++;
    else if (dm_vkpt_is_vk_name(name) && strcmp(name, "vkGetInstanceProcAddr"))
        f->vk_imports++;  // GIPA alone is SDL's loader, never used (Balatro)
}

int dm_vkpt_classify(const dm_vkpt_facts *f) {
    if (!f) return DM_VKPT_GFX_UNKNOWN;
    if (f->vk_imports > 0 && !f->has_nvn_bootstrap) return DM_VKPT_GFX_VULKAN;
    if (f->has_egl_window && f->gl_names > 0)  // the survey's precedence: gl before nvn
        return DM_VKPT_GFX_GLES;
    if (f->has_nvn_bootstrap) return DM_VKPT_GFX_NVN;
    return DM_VKPT_GFX_UNKNOWN;
}

int dm_vkpt_decide(int switch_on, int graphics) {
    if (graphics == DM_VKPT_GFX_VULKAN)
        return switch_on ? DM_VKPT_TRY : DM_VKPT_REJECT;
    if (graphics == DM_VKPT_GFX_UNKNOWN)
        return switch_on ? DM_VKPT_PROBE_ONLY : DM_VKPT_NORMAL;
    return DM_VKPT_NORMAL;  // NVN/GLES already have their path; never diverted
}

const char *dm_vkpt_reason_es(int decision) {
    switch (decision) {
    case DM_VKPT_REJECT:
        return "Este juego dibuja con Vulkan nativo y KYVREN todavía no lo "
               "soporta: el passthrough experimental está apagado "
               "(DM_VK_PASSTHROUGH=0, el valor por defecto).";
    case DM_VKPT_TRY:
        return "Vulkan nativo con el passthrough experimental prendido "
               "(DM_VK_PASSTHROUGH=1): las llamadas Vulkan del juego van al "
               "driver del teléfono. Es una sonda, no soporte completo.";
    case DM_VKPT_PROBE_ONLY:
        return "No se probó qué API gráfica usa este juego: sigue por el "
               "camino normal y el registro dirá qué pide.";
    default:
        return "Este juego no usa Vulkan nativo: sigue por su camino normal "
               "(NVN u OpenGL ES) y el passthrough no se toca.";
    }
}

int dm_vkpt_enabled(void) {
    const char *e = getenv("DM_VK_PASSTHROUGH");
    return e && atoi(e) != 0;
}

static int ext_seen(const char **out, int n, const char *name) {
    for (int i = 0; i < n; i++) if (!strcmp(out[i], name)) return 1;
    return 0;
}

int dm_vkpt_translate_instance_exts(const char *const *in, int n_in,
                                    const char **out, int out_cap, int *flags) {
    int fl = 0, n = 0, wants_surface = 0;
    if (flags) *flags = 0;
    if (!out || out_cap < 0 || n_in < 0 || (n_in > 0 && !in)) return -1;
    for (int i = 0; i < n_in; i++) {
        const char *name = in[i];
        if (!name) continue;
        if (!strcmp(name, "VK_NN_vi_surface")) {
            name = "VK_KHR_android_surface";
            fl |= DM_VKPT_EXT_REPLACED_VI;
        }
        if (!strcmp(name, "VK_KHR_surface") || !strcmp(name, "VK_KHR_android_surface"))
            wants_surface = 1;
        if (ext_seen(out, n, name)) continue;
        if (n >= out_cap) return -1;
        out[n++] = name;
    }
    // VK_KHR_android_surface depends on VK_KHR_surface; a game that asked
    // only for the vi extension still needs both on Android.
    if (wants_surface && !ext_seen(out, n, "VK_KHR_surface")) {
        if (n >= out_cap) return -1;
        out[n++] = "VK_KHR_surface";
        fl |= DM_VKPT_EXT_ADDED_SURFACE;
    }
    if (flags) *flags = fl;
    return n;
}

static uint32_t clamp_u32(uint32_t v, uint32_t lo, uint32_t hi) {
    if (hi && v > hi) v = hi;
    if (v < lo) v = lo;
    return v;
}

int dm_vkpt_adapt_swapchain(dm_vkpt_swap_req *req, const dm_vkpt_surface_caps *caps) {
    if (!req || !caps || !caps->has_window) return DM_VKPT_SWAP_NO_WINDOW;
    dm_vkpt_swap_req r = *req;  // adapt a copy: a refusal leaves req as asked

    if (caps->n_formats > 0 && caps->formats) {
        int offered = 0;
        for (int i = 0; i < caps->n_formats; i++)
            if (caps->formats[i] == r.format) offered = 1;
        if (!offered) return DM_VKPT_SWAP_BAD_FORMAT;
    }

    if (caps->cur_width != 0xFFFFFFFFu && caps->cur_height != 0xFFFFFFFFu) {
        r.width = caps->cur_width;    // the window system fixed the extent:
        r.height = caps->cur_height;  // the swapchain must match the window
    } else {
        r.width = clamp_u32(r.width, caps->min_width, caps->max_width);
        r.height = clamp_u32(r.height, caps->min_height, caps->max_height);
    }
    if (!r.width || !r.height) return DM_VKPT_SWAP_BAD_EXTENT;

    if (caps->min_images && r.image_count < caps->min_images)
        r.image_count = caps->min_images;
    if (caps->max_images && r.image_count > caps->max_images)
        r.image_count = caps->max_images;
    if (!r.image_count) r.image_count = caps->min_images ? caps->min_images : 2;

    // INHERIT is never in Android's supportedTransforms; an unsupported
    // transform of any kind becomes the surface's current one, which is
    // what the compositor already applies to the window.
    if (!(caps->supported_transforms & r.pre_transform) ||
        r.pre_transform == DM_VKPT_TRANSFORM_INHERIT)
        r.pre_transform = caps->current_transform ? caps->current_transform
                                                  : DM_VKPT_TRANSFORM_IDENTITY;

    if (caps->n_present_modes > 0 && caps->present_modes) {
        int offered = 0;
        for (int i = 0; i < caps->n_present_modes; i++)
            if (caps->present_modes[i] == r.present_mode) offered = 1;
        if (!offered) r.present_mode = DM_VKPT_PRESENT_FIFO;
    }

    if (caps->supported_alpha && !(caps->supported_alpha & r.composite_alpha)) {
        // Opaque (bit 0) when offered, else the lowest offered bit: the
        // window is full-screen, so alpha only matters to the compositor.
        uint32_t a = caps->supported_alpha;
        r.composite_alpha = (a & 1u) ? 1u : (a & (~a + 1u));
    }

    *req = r;
    return DM_VKPT_SWAP_OK;
}

const char *dm_vkpt_swap_reason_es(int outcome) {
    switch (outcome) {
    case DM_VKPT_SWAP_OK:
        return "Swapchain adaptado a la ventana de la app.";
    case DM_VKPT_SWAP_NO_WINDOW:
        return "No hay ventana de la app para presentar el Vulkan nativo "
               "todavía: el juego pidió superficie sin ventana.";
    case DM_VKPT_SWAP_BAD_EXTENT:
        return "El juego pidió un swapchain de tamaño cero y la superficie "
               "de Android no lo puede corregir.";
    default:
        return "El formato de swapchain que pide el juego no lo ofrece la "
               "superficie de Android: no se sustituye, porque cambiaría "
               "los canales de color en silencio.";
    }
}

static _Atomic uint64_t g_counts[DM_VKPT_EV__COUNT];

void dm_vkpt_note(int event) {
    if (event >= 0 && event < DM_VKPT_EV__COUNT)
        atomic_fetch_add_explicit(&g_counts[event], 1, memory_order_relaxed);
}

uint64_t dm_vkpt_count(int event) {
    if (event < 0 || event >= DM_VKPT_EV__COUNT) return 0;
    return atomic_load_explicit(&g_counts[event], memory_order_relaxed);
}
