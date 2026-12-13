#version 450
// KYVREN 1.2 Fase 1: FSR1-style upscale for the present pass when DRS
// (DM_DRS) lowered the game's picture: an edge-adaptive Lanczos-2
// reconstruction (AMD FidelityFX Super Resolution 1.0's EASU idea: 12+ taps
// weighted by a kernel stretched along the local edge direction) followed
// by RCAS sharpening (contrast-adaptive: the sharpening lobe is limited by
// the neighbourhood's own min/max, so it does not ring past real edges).
// Written for this tree in one fragment pass -- the present pass has no
// intermediate image to hold an EASU result for a second RCAS pass, so RCAS
// evaluates the reconstruction at the four destination neighbours. That is
// more taps than AMD's two compute passes, paid only while DRS has lowered
// the scale and the picture grows into the window; any failure in the
// present pass falls back to SGSR 1.0 and then to the bilinear blit, never
// to black (gfx_vk_present.c). build.py compiles this file with the NDK's
// glslc like every shader in this folder; it reuses sr.vert and its push
// constant block (vp: source texel size and size; dst/uv/flip are the
// vertex stage's; sharp: 0..1, the RCAS strength).
layout(push_constant) uniform S { vec4 vp; vec4 dst; vec4 uv; float flip; float sharp; } s;
layout(set = 0, binding = 0) uniform sampler2D ps0;
layout(location = 0) in vec4 vTex;
layout(location = 0) out vec4 outColor;

vec3 srcTap(vec2 texel) {   // one source texel, clamped to the picture by the sampler
    return texture(ps0, (texel + 0.5) * s.vp.xy).rgb;
}

float lanczos2(float x) {   // the EASU kernel shape: (sin pi x / pi x) windowed to |x| < 2
    if (x <= -2.0 || x >= 2.0) return 0.0;
    if (abs(x) < 1e-4) return 1.0;
    float px = 3.14159265 * x;
    return (sin(px) / px) * (sin(px * 0.5) / (px * 0.5));
}

// Edge-adaptive reconstruction at a source position in texels (pixel
// centres at integers). The gradient of the central 2x2 votes for an edge
// direction; taps along the edge keep their weight, taps across it are
// squeezed, which is what keeps a diagonal from stair-stepping.
vec3 easu(vec2 pos) {
    vec2 base = floor(pos - 0.5);
    vec2 f = pos - 0.5 - base;              // 0..1 between the central texels
    vec3 g = srcTap(base + vec2(0.0, 0.0));
    vec3 h = srcTap(base + vec2(1.0, 0.0));
    vec3 j = srcTap(base + vec2(0.0, 1.0));
    vec3 k = srcTap(base + vec2(1.0, 1.0));
    float lg = dot(g, vec3(0.299, 0.587, 0.114));
    float lh = dot(h, vec3(0.299, 0.587, 0.114));
    float lj = dot(j, vec3(0.299, 0.587, 0.114));
    float lk = dot(k, vec3(0.299, 0.587, 0.114));
    vec2 grad = vec2((lh + lk) - (lg + lj), (lj + lk) - (lg + lh));
    float glen = length(grad);
    vec2 edgeDir = glen > 1e-5 ? vec2(-grad.y, grad.x) / glen : vec2(1.0, 0.0);  // along the edge
    float squeeze = clamp(glen * 2.0, 0.0, 1.0);   // flat area: plain Lanczos; strong edge: stretch
    vec3 sum = vec3(0.0);
    float wsum = 0.0;
    for (int y = -1; y <= 2; y++) {
        for (int x = -1; x <= 2; x++) {
            vec2 d = vec2(float(x), float(y)) - f;         // tap offset from the sample point
            float along = dot(d, edgeDir);
            float across = dot(d, vec2(-edgeDir.y, edgeDir.x));
            float dist = sqrt(along * along + across * across * (1.0 + squeeze * 2.0));
            float w = lanczos2(dist);
            sum += srcTap(base + vec2(float(x), float(y))) * w;
            wsum += w;
        }
    }
    return wsum > 1e-5 ? sum / wsum : mix(mix(g, h, f.x), mix(j, k, f.x), f.y);
}

void main() {
    vec2 pos = vTex.xy * s.vp.zw;   // source position in texels
    // Destination neighbours in source texels, from the screen-space
    // derivative of the texture coordinate (the present quad is axis-aligned).
    vec2 dstStep = vec2(abs(dFdx(vTex.x)) * s.vp.z, abs(dFdy(vTex.y)) * s.vp.w);
    dstStep = clamp(dstStep, vec2(0.25), vec2(2.0));
    vec3 c = easu(pos);
    vec3 n = easu(pos - vec2(0.0, dstStep.y));
    vec3 so = easu(pos + vec2(0.0, dstStep.y));
    vec3 e = easu(pos + vec2(dstStep.x, 0.0));
    vec3 w = easu(pos - vec2(dstStep.x, 0.0));
    // RCAS: sharpen with a negative lobe on the cross neighbours, limited
    // so the result stays inside the neighbourhood's range (no halo).
    vec3 mn = min(c, min(min(n, so), min(e, w)));
    vec3 mx = max(c, max(max(n, so), max(e, w)));
    float lobe = -(0.05 + s.sharp * 0.15);   // sharp 0: gentle; 1: stronger; |lobe| < 0.25 keeps the denominator positive
    vec3 sharpened = (lobe * (n + so + e + w) + c) / (4.0 * lobe + 1.0);
    sharpened = clamp(sharpened, mn, mx);   // contrast-adaptive limit: never past the neighbourhood's own range
    outColor = vec4(clamp(sharpened, 0.0, 1.0), texture(ps0, vTex.xy).a);
}
