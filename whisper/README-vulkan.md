# Optional Vulkan backend (`libwhisper_vulkan.so`)

A third native library next to `libwhisper.so` and `libwhisper_v8fp16_va.so`: the same sources plus ggml's Vulkan
backend (CPU + Vulkan). It is built by the same CMake project (`src/main/cpp/CMakeLists.txt`) and is only used
when `WhisperContext.create(path, useGpu = true)` is called; if it cannot be built or loaded, the CPU libraries
are unaffected.

## Build requirements
- NDK 27.2.12479018 (`shader-tools/<host>/glslc`, Vulkan C headers, `libvulkan.so`, SPIR-V headers under
  `sources/third_party/shaderc/.../spirv-headers`).
- A host C++ compiler (`g++`/`clang++` on PATH): ggml's `vulkan-shaders-gen` is a host tool, compiled by CMake at
  build time; it drives glslc to produce the SPIR-V arrays (hundreds of shader variants, so the first native build
  is slow).
- If any prerequisite is missing, CMake prints `whisper_vulkan skipped: ...` and builds only the CPU libraries.
  `-DWHISPER_VULKAN=OFF` disables the variant explicitly.

## Vulkan-Hpp headers (`third_party/vulkan-headers`)
ggml-vulkan needs `vulkan/vulkan.hpp`, which the NDK does not ship. The NDK's `vulkan_core.h` is
`VK_HEADER_VERSION 275`, so the matching Khronos release is vendored:

- Source: https://github.com/KhronosGroup/Vulkan-Headers, tag `v1.3.275`
- Commit: `217e93c664ec6704ec2d8c36fa116c1a4a1e2d40`
- Copied: every `include/vulkan/*.hpp` except `vulkan_raii.hpp`, plus `LICENSE.md`. Per-file SHA-256 in
  `third_party/vulkan-headers/SHA256SUMS`.
- `include/vulkan/vulkan_core.h` of that tag is byte-identical to the NDK sysroot copy (verified with `diff`), so the C
  headers still come from the NDK.
- Vulkan is resolved at runtime (`VULKAN_HPP_DISPATCH_LOADER_DYNAMIC`), so the header version does not constrain the
  devices that can run it.

## Runtime selection and fallback
- `WhisperGpu.availableInBuild`: loads `libwhisper_vulkan.so` only (no Vulkan calls).
- `WhisperContext.create(path, useGpu = true)` loads the model through `WhisperNativeVk`; whisper.cpp itself silently
  falls back to CPU when no GPU device exists, so native code reads its backend-selection log line and fails unless the
  Vulkan device was actually selected. Any failure throws `GpuUnavailableException`; `backendName` is
  `Vulkan0: <device>`.
- `WhisperContext.selfTest()` decodes 1.5 s of noise and returns false on any exception.
- The CPU and Vulkan libraries bind to different Kotlin holder classes (`WhisperNative`, `WhisperNativeVk`; selected by
  the `WHISPER_JNI_CLASS` compile definition), so both may be loaded in one process.
- Driver crashes (SIGSEGV) cannot be caught in-process; callers must guard GPU use (e.g. remember a failed attempt).
