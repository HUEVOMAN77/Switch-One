# astcenc: the ASTC encoder (ARM)

The ASTC encoder from ARM, vendored for the BC -> ASTC transcode (Fase 3 of
the BC transcode mission): BC7 blocks go to ASTC 4x4 LDR (UNORM / sRGB) and
BC6H blocks to ASTC 4x4 HDR (SFLOAT), through the wrapper `nvn_astc.cpp` in
this directory. The wrapper is the only file here that knows the host's
contract (RGBA texels in, one 16-byte block out); the encoder itself is
unmodified upstream code.

## Version and provenance

- **Version 6.0.0**, upstream commit `a16dfe157b1bd1a11c126203314764d10a136a47`
  (https://github.com/ARM-software/astc-encoder), verified 2026-12-05.
- License: **Apache License 2.0** (`LICENSE.txt`, copied verbatim).
- What is vendored: the 23 `.cpp` files of the encoder core
  (`Source/cmake_core.cmake`, the library target) and the 17 headers they
  include (`astcenc.h`, `astcenc_internal.h`, `astcenc_internal_entry.h`,
  `astcenc_diagnostic_trace.h`, `astcenc_mathlib.h`, `astcenc_preset_configs.h`,
  `astcenc_vecmathlib.h` and the `astcenc_vecmathlib_*` backends).
- What is NOT vendored: the command-line tool (`astcenccli/`), the tests,
  the fuzzers, the CMake build, the documentation. Nothing else is needed:
  the core is self-contained (no third-party dependency).

## Why astcenc

- It is the reference ASTC encoder, written by ARM, and the only encoder in
  the vendored set with serious HDR support: BC6H (float endpoints) has no
  LDR target, so only an HDR-capable encoder can hold it.
- Its API is image-level with a persistent context (`astcenc_config_init` /
  `astcenc_context_alloc` / `astcenc_compress_image`), so the wrapper keeps
  one context per profile (LDR, LDR_SRGB, HDR) and encodes one 4x4 block at
  a time through a 4x4 scratch image. Context allocation is expensive; it
  happens once, lazily, and is amortised over every block after that.
- NEON: `astcenc_vecmathlib_neon_4.h` is selected by `astcenc_vecmathlib.h`
  on AArch64; on x86 the AVX2/SSE backends are used. The wrapper uses a
  single thread (`thread_count=1`), as the upload path does.
- Preset: `ASTCENC_PRE_FASTEST` (the fastest preset). The benchmark in
  `tests/bench_bc_astc.py` measures it; see the design note
  (`docs/BC_TRANSCODE_DESIGN.md` section 8) for the numbers and what they
  mean on a phone (the host numbers are a bound, not the phone's number).

## Build

`nxnative/dm/android/build.py` compiles these files with `ASTCENC_FLAGS`
(`-std=c++20`: astcenc 6.0.0 requires C++20, its `CMakeLists.txt` fixes
`CMAKE_CXX_STANDARD 20`; etcpak stays on C++17 with `ETCPAK_FLAGS`) and
links the C++ runtime as it does for etcpak (`-static-libstdc++` off
Linux). The wrapper `nvn_astc.cpp` is compiled with the same flags because
it lives in this directory (build.py dispatches flags by path).
