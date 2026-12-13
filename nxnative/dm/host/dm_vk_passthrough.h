// KYVREN 1.2 "MOTOR ADAPTATIVO", Fase 4: native-Vulkan passthrough probe.
//
// What exists today (verified in the live kyvren code, docs/MOTOR_ADAPTATIVO.md
// Fase 4): a game whose main imports vk* functions and not nvnBootstrapLoader
// renders with native Vulkan. The survey proves it that way
// (dm/games/profile_guess.py shader_sources: vk[A-Z]* imports, minus
// vkGetInstanceProcAddr alone, which is SDL's loader in a game that never
// uses it). On the Apple hosts dm/gfx/vk/hle_vk.m answers those calls with a
// Vulkan -> Metal layer (VK_NN_vi_surface, a Tegra-X1-shaped device, SPIR-V
// translated offline). On Android that file is not built (build.py takes
// gfx/*.c, gfx/nvn/*.c, gfx/tex/*.c, host/*.c and android/*.c), so the porter
// refuses the game with its reason (porter/phone_port.py universal_profile
// and check_graphics) and a vk* import that somehow loads binds to an
// unimplemented stub returning 0.
//
// This module is the pure, portable half of the Fase 4 probe: the same
// classification the survey makes, the decision table, the instance-extension
// translation (VK_NN_vi_surface -> VK_KHR_android_surface), the swapchain
// adaptation against the Android surface's capabilities, the counters and the
// Spanish reason for every outcome. The Android half
// (dm/android/gfx_vk_passthrough.c) is the only caller that touches a driver,
// and only when DM_VK_PASSTHROUGH=1 for that game (bool, default 0, profile,
// start: import binding happens at load, so the switch is read once there).
// With the switch off nothing here runs: the porter keeps refusing with its
// reason and vk* imports keep their stubs, exactly as before Fase 4.
//
// It is a probe, not support. What it deliberately does not do is in
// docs/MOTOR_ADAPTATIVO.md (system driver only, no overlay/pause menu, no
// Turnip selection, no Tegra-shaped device). Every failure path returns a
// real VkResult-shaped error and a Spanish reason, never a black screen with
// no explanation.
#pragma once
#include <stdint.h>

// Graphics API a game's imports prove. The values mirror the survey's
// strings ('vulkan' | 'gl' | 'nvn' | None) so the porter and the host decide
// from the same evidence.
enum {
    DM_VKPT_GFX_UNKNOWN = 0,  // no API proven: probe only, normal path
    DM_VKPT_GFX_VULKAN = 1,   // vk* imports and no nvnBootstrapLoader
    DM_VKPT_GFX_GLES = 2,     // eglCreateWindowSurface + glShaderSource named
    DM_VKPT_GFX_NVN = 3       // nvnBootstrapLoader imported
};

// What to do with a game, from the switch and the proven API.
enum {
    DM_VKPT_REJECT = 0,       // Vulkan game, switch off: today's refusal
    DM_VKPT_TRY = 1,          // Vulkan game, switch on: the probe path
    DM_VKPT_NORMAL = 2,       // NVN/GLES game: passthrough never applies
    DM_VKPT_PROBE_ONLY = 3    // unknown API, switch on: log, normal path
};

typedef struct {
    int vk_imports;        // vk[A-Z]* imports, vkGetInstanceProcAddr excluded
    int has_nvn_bootstrap; // main imports nvnBootstrapLoader
    int has_egl_window;    // main imports eglCreateWindowSurface
    int gl_names;          // how often main names glShaderSource (survey fact)
} dm_vkpt_facts;

// One import name's contribution to the facts (the survey counts the same
// way). NULL and non-vk names count nothing. Returns 1 when the name is a
// Vulkan entry point the probe would bind (vk[A-Z]*, including
// vkGetInstanceProcAddr), else 0.
int dm_vkpt_is_vk_name(const char *name);
void dm_vkpt_note_import(dm_vkpt_facts *f, const char *name);
// The proven API, with the survey's precedence: Vulkan first (vk imports and
// no NVN bootstrap), then GLES, then NVN, else unknown. A main importing
// only vkGetInstanceProcAddr proves nothing (SDL's loader, unused).
int dm_vkpt_classify(const dm_vkpt_facts *f);
// The decision table. switch_on is DM_VK_PASSTHROUGH for this game.
int dm_vkpt_decide(int switch_on, int graphics);
// The Spanish reason for a decision, for the log and the diagnosis card.
// Never NULL; DM_VKPT_NORMAL and DM_VKPT_TRY say what happens instead.
const char *dm_vkpt_reason_es(int decision);
// DM_VK_PASSTHROUGH as this process read it (the registry row's default is
// 0). Read through getenv with the literal name, as every DM_* switch is.
int dm_vkpt_enabled(void);

// Instance-extension translation for vkCreateInstance: the game asks for the
// Switch's WSI (VK_NN_vi_surface, usually with VK_KHR_surface); Android's
// loader offers VK_KHR_android_surface instead. Writes the translated list
// into out (pointers to the input strings or to string literals; nothing is
// allocated or freed), deduplicated, VK_KHR_surface ensured when a surface
// extension is present. Returns the count written, or -1 when out_cap is too
// small (nothing written past the cap). *flags (when given) gets the bits
// below. Any other extension passes through as asked: if the driver does not
// offer it, vkCreateInstance fails with its own result and the caller logs
// the list, instead of this layer silently dropping what the game needs.
enum {
    DM_VKPT_EXT_REPLACED_VI = 1,  // VK_NN_vi_surface -> VK_KHR_android_surface
    DM_VKPT_EXT_ADDED_SURFACE = 2 // VK_KHR_surface was missing and was added
};
int dm_vkpt_translate_instance_exts(const char *const *in, int n_in,
                                    const char **out, int out_cap, int *flags);

// Swapchain adaptation: what the game asked for against what the Android
// surface offers. Plain values, no Vulkan headers, so the table is tested
// on any host. Present modes and transforms keep their Vulkan values.
enum {  // VkPresentModeKHR values the adaptation reasons about
    DM_VKPT_PRESENT_IMMEDIATE = 0,
    DM_VKPT_PRESENT_MAILBOX = 1,
    DM_VKPT_PRESENT_FIFO = 2,
    DM_VKPT_PRESENT_FIFO_RELAXED = 3
};
enum {  // VkSurfaceTransformFlagBitsKHR values
    DM_VKPT_TRANSFORM_IDENTITY = 0x00000001,
    DM_VKPT_TRANSFORM_ROTATE_90 = 0x00000002,
    DM_VKPT_TRANSFORM_ROTATE_180 = 0x00000004,
    DM_VKPT_TRANSFORM_ROTATE_270 = 0x00000008,
    DM_VKPT_TRANSFORM_INHERIT = 0x00000100
};
enum {  // dm_vkpt_adapt_swapchain outcomes; 0 is usable, the rest are reasons
    DM_VKPT_SWAP_OK = 0,
    DM_VKPT_SWAP_NO_WINDOW = 1,   // no ANativeWindow to present to
    DM_VKPT_SWAP_BAD_EXTENT = 2,  // zero extent the caps cannot fix
    DM_VKPT_SWAP_BAD_FORMAT = 3   // format the surface does not offer
};

typedef struct {
    uint32_t width, height;      // requested image extent
    uint32_t format;             // requested VkFormat
    uint32_t image_count;        // requested minImageCount
    uint32_t present_mode;       // requested VkPresentModeKHR
    uint32_t pre_transform;      // requested VkSurfaceTransformFlagBitsKHR
    uint32_t composite_alpha;    // requested VkCompositeAlphaFlagBitsKHR
} dm_vkpt_swap_req;

typedef struct {
    int has_window;
    uint32_t cur_width, cur_height;    // caps.currentExtent; 0xFFFFFFFF = the
                                       // window system lets the app choose
    uint32_t min_width, min_height;    // caps.minImageExtent
    uint32_t max_width, max_height;    // caps.maxImageExtent
    uint32_t min_images, max_images;   // caps.min/maxImageCount (max 0 = none)
    uint32_t supported_transforms;     // caps.supportedTransforms
    uint32_t current_transform;        // caps.currentTransform
    uint32_t supported_alpha;          // caps.supportedCompositeAlpha
    const uint32_t *formats;           // surface formats offered (VkFormat)
    int n_formats;                     // 0 = unknown: the format is trusted
    const uint32_t *present_modes;     // present modes offered
    int n_present_modes;               // 0 = unknown: FIFO is still forced
                                       // only when the request is unlisted
} dm_vkpt_surface_caps;

// Adapt req in place. Returns DM_VKPT_SWAP_OK or a reason above; on a reason
// req is left as asked, so the caller logs what the game wanted. Rules, each
// from a measured shape of the Switch layer (hle_vk.m) or the Android WSI:
// a fixed currentExtent wins over the request (the swapchain must match the
// window); otherwise the request is clamped to the caps. INHERIT (Super
// Mario Galaxy asks for it and asserts when it is not listed) and any
// unsupported transform become currentTransform. An unlisted present mode
// becomes FIFO, the one mode every Android surface offers. An unsupported
// composite alpha becomes opaque when offered, else the lowest offered bit.
// The image count is clamped into [min, max]. A format the surface does not
// offer is refused, not substituted: rendering RGBA8 into a BGRA8 image (or
// the reverse) would swap channels silently.
int dm_vkpt_adapt_swapchain(dm_vkpt_swap_req *req, const dm_vkpt_surface_caps *caps);
const char *dm_vkpt_swap_reason_es(int outcome);

// Probe counters: what the game actually asked for, for the log and for a
// future run-summary field. Atomic, note-only, no allocation; reading them
// never invents a number (all zero until the probe runs).
enum {
    DM_VKPT_EV_IMPORT = 0,      // a vk* import bound by the probe
    DM_VKPT_EV_INSTANCE,        // vkCreateInstance succeeded
    DM_VKPT_EV_DEVICE,          // vkCreateDevice succeeded
    DM_VKPT_EV_SURFACE,         // a vi surface became an Android surface
    DM_VKPT_EV_SWAPCHAIN,       // vkCreateSwapchainKHR succeeded
    DM_VKPT_EV_PRESENT,         // vkQueuePresentKHR called
    DM_VKPT_EV_FAILURE,         // a probe call failed with a logged reason
    DM_VKPT_EV__COUNT
};
void dm_vkpt_note(int event);
uint64_t dm_vkpt_count(int event);
