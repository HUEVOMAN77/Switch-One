// KYVREN Sistema Dual Fase 4 (docs/SISTEMA_DUAL.md): which AVC decoder the
// movie layer tries, in order. MediaCodec by type is the hardware path that
// already existed (movie_avc.c); what is new is the explicit CPU fallback:
// when there is no decoder by type or it refuses its configuration, the
// AOSP software decoders are tried by name before any black frame. That is
// real CPU decoding (c2.android.avc.decoder / OMX.google.h264.decoder ship
// with Android), not a vendored H.264 decoder: this repo carries none, and
// writing one is not Fase 4. Header-only and platform-free so the Python
// suite compiles and tests the decision on the host; the mechanism
// (AMediaCodec_createDecoderByType / createCodecByName) stays in
// dm/android/movie_avc.c, and the colour/SPS work in probes/avc_color.md is
// untouched: whichever decoder opens, its pictures go through the same
// format reader and conversion.
#pragma once
#include <stddef.h>
#include <string.h>

// DM_MOVIE_CPU_FALLBACK (settings.tsv, default on): only an explicit 0/off
// turns the software fallback off, so a typo cannot silently bring back
// black frames. Off means exactly the old behaviour: by type or black.
static inline int dm_movie_cpu_fallback_on(const char *value) {
    return !(value && (!strcmp(value, "0") || !strcmp(value, "off")));
}

// The candidates in order: NULL = createDecoderByType("video/avc") (the
// hardware decoder Android picks), then the software decoders by name.
// Returns how many candidates there are; *names points at the table.
static inline int dm_movie_avc_candidates(int fallback_on, const char *const **names) {
    static const char *const all[] = {
        NULL,                        // by type: hardware first, as before
        "c2.android.avc.decoder",    // AOSP software AVC (Codec2)
        "OMX.google.h264.decoder",   // AOSP software AVC (OMX, older stacks)
    };
    *names = all;
    return fallback_on ? 3 : 1;
}

// Is this decoder name one of the software (CPU) ones? For the log line
// that says which path a cutscene actually took.
static inline int dm_movie_avc_is_software(const char *name) {
    return name && (!strcmp(name, "c2.android.avc.decoder") ||
                    !strcmp(name, "OMX.google.h264.decoder"));
}
