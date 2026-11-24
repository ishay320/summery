cmake_minimum_required(VERSION 3.22.1)

# Debug-speed whisper is unusable: always build optimized, whatever the Gradle variant asks for.
set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)

project(summery_whisper C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

get_filename_component(WHISPER_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/whisper.cpp" ABSOLUTE)
if (NOT EXISTS "${WHISPER_CPP_DIR}/src/whisper.cpp")
    message(FATAL_ERROR "whisper.cpp sources not found at ${WHISPER_CPP_DIR}")
endif ()

set(GGML_SRC ${WHISPER_CPP_DIR}/ggml/src)

# ggml.c includes a generated ggml-version.h (normally produced by ggml's own CMake build).
set(GGML_VERSION "1.0.0")
set(GGML_BUILD_COMMIT "vendored")
set(GENERATED_DIR ${CMAKE_CURRENT_BINARY_DIR}/generated)
configure_file(${GGML_SRC}/ggml-version.h.in ${GENERATED_DIR}/ggml-version.h @ONLY)

# ggml's own CMake cannot be instantiated twice (fixed target names), and the two CPU variants need
# different -march flags, so the CPU-only ggml sources are compiled directly into each variant.
set(GGML_SOURCES
    ${GGML_SRC}/ggml.c
    ${GGML_SRC}/ggml.cpp
    ${GGML_SRC}/ggml-alloc.c
    ${GGML_SRC}/ggml-backend.cpp
    ${GGML_SRC}/ggml-backend-meta.cpp
    ${GGML_SRC}/ggml-backend-dl.cpp
    ${GGML_SRC}/ggml-backend-reg.cpp
    ${GGML_SRC}/ggml-opt.cpp
    ${GGML_SRC}/ggml-threading.cpp
    ${GGML_SRC}/ggml-quants.c
    ${GGML_SRC}/gguf.cpp
    ${GGML_SRC}/ggml-cpu/ggml-cpu.c
    ${GGML_SRC}/ggml-cpu/ggml-cpu.cpp
    ${GGML_SRC}/ggml-cpu/repack.cpp
    ${GGML_SRC}/ggml-cpu/hbm.cpp
    ${GGML_SRC}/ggml-cpu/quants.c
    ${GGML_SRC}/ggml-cpu/traits.cpp
    ${GGML_SRC}/ggml-cpu/amx/amx.cpp
    ${GGML_SRC}/ggml-cpu/amx/mmq.cpp
    ${GGML_SRC}/ggml-cpu/tiled/tiled.cpp
    ${GGML_SRC}/ggml-cpu/tiled/tiled-kernel.cpp
    ${GGML_SRC}/ggml-cpu/binary-ops.cpp
    ${GGML_SRC}/ggml-cpu/unary-ops.cpp
    ${GGML_SRC}/ggml-cpu/vec.cpp
    ${GGML_SRC}/ggml-cpu/ops.cpp
    ${GGML_SRC}/ggml-cpu/arch/arm/quants.c
    ${GGML_SRC}/ggml-cpu/arch/arm/repack.cpp
)

set(WHISPER_SOURCES
    ${WHISPER_CPP_DIR}/src/whisper.cpp
    ${WHISPER_CPP_DIR}/src/aneforge/whisper-aneforge.cpp
)

find_library(LOG_LIB log)

function(add_whisper_variant target)
    add_library(${target} SHARED ${GGML_SOURCES} ${WHISPER_SOURCES} ${CMAKE_CURRENT_SOURCE_DIR}/jni.cpp)

    target_include_directories(${target} PRIVATE
        ${GENERATED_DIR}
        ${WHISPER_CPP_DIR}/include
        ${WHISPER_CPP_DIR}/src
        ${WHISPER_CPP_DIR}/ggml/include
        ${GGML_SRC}
        ${GGML_SRC}/ggml-cpu
    )

    target_compile_definitions(${target} PRIVATE
        GGML_USE_CPU
        GGML_USE_CPU_REPACK
        _XOPEN_SOURCE=600
        _GNU_SOURCE
        NDEBUG
        WHISPER_VERSION="vendored"
    )

    target_compile_options(${target} PRIVATE
        -O3
        -ffunction-sections
        -fdata-sections
        -fvisibility=hidden
        -fvisibility-inlines-hidden
        ${ARGN}
    )

    target_link_options(${target} PRIVATE
        -Wl,--gc-sections
        -Wl,--exclude-libs,ALL
        -Wl,-z,max-page-size=16384
    )

    target_link_libraries(${target} PRIVATE ${LOG_LIB} dl)
endfunction()

# Baseline ARMv8-A (NEON). Used on devices without half-precision / dot-product support.
add_whisper_variant(whisper)

# ARMv8.2-A with FP16 vector arithmetic and dot product; selected at runtime by WhisperContext.create.
add_whisper_variant(whisper_v8fp16_va -march=armv8.2-a+fp16+dotprod)
