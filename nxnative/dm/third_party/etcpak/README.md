# etcpak

The ETC2/EAC encoder used by the BC → ETC2 transcoder (`dm/gfx/tex/nvn_transcode.c`
calls it through `dm/gfx/tex/nvn_etc2.cpp`).

Upstream: [wolfpld/etcpak](https://github.com/wolfpld/etcpak), commit `3d716e1`
(README v2.1). BSD-3-Clause, license in `LICENSE.txt` — copied verbatim, including the
literal `<organization>` / `<COPYRIGHT HOLDER>` placeholders it ships with (the
upstream license file carries those placeholders as-is; do not "fix" them).

Vendored files (10, ~195 KB, unmodified): the per-block encoder `ProcessRGB.cpp` /
`ProcessRGB.hpp` (`CompressEtc2Rgb` / `CompressEtc2Rgba` / `CompressEacR` /
`CompressEacRg`, called one block at a time with `blocks=1, width=4`), the tables and
helpers it needs (`ProcessCommon.hpp`, `Tables.cpp` / `Tables.hpp`, `Vector.hpp`,
`Math.hpp`, `ForceInline.hpp`), and `Dither.cpp` / `Dither.hpp` (mandatory:
`CompressEtc1RgbDither` references `Dither()` and the host links whole `.o` files).

Notes:

- etcpak has real NEON on ARM64 (`__ARM_NEON` in `ProcessRGB.cpp`), which is why it
  was chosen over Basis Universal for this phase: Basis has no 8-byte ETC2 RGB target
  in its public API, no NEON in its transcoder, and needs a whole DDS file per texture.
  Basis is re-evaluated in Fase 3 for ASTC.
- etcpak wants each texel as BGRA bytes (its `FindBestFit` reads b, g, r, then skips the alpha byte); the host's RGBA is
  R, G, B, A. The swap lives in `nvn_etc2.cpp`, so the `nvn_transcode.h` contract (RGBA in) stays encoder-agnostic.
- etcpak has NO ETC2 RGB8A1 (punch-through) encoder: `CompressEtc2Rgba` emits 16-byte
  RGBA8. So BC1 RGBA stays on the CPU decode in Fase 1 — ETC2 RGBA8 would break the
  bpb-preserving rule, ETC2 RGB would drop the 1-bit alpha. RGB8A1 is a Fase 2 item.
- No C++20 constructs were found in the vendored files (CMake asks for C++20, but the
  host compiles them with `-std=c++17`); if a future upstream update needs C++20, the
  flag in `dm/android/build.py` (`ETCPAK_FLAGS`) is the place to change it.
- The transcode itself is per block, but not endpoint-to-endpoint: each BC block is
  decoded to 16 RGBA texels on the stack and then encoded to ETC2. There is no
  full-image RGBA decode — the staging buffer never holds a decoded image.
