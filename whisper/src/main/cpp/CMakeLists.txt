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

# jni_class: Kotlin holder class the library's JNI functions bind to (see WJ() in jni.cpp).
function(add_whisper_variant target jni_class)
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
        WHISPER_JNI_CLASS=${jni_class}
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
add_whisper_variant(whisper WhisperNative)

# ARMv8.2-A with FP16 vector arithmetic and dot product; selected at runtime by WhisperContext.create.
add_whisper_variant(whisper_v8fp16_va WhisperNative -march=armv8.2-a+fp16+dotprod)

# ---------------------------------------------------------------------------------------------------------
# Optional Vulkan variant (whisper_vulkan): CPU + Vulkan backends. Skipped with a warning when its build
# prerequisites are missing, so the two CPU libraries always build.
#
# ggml-vulkan needs SPIR-V shaders generated at build time by `vulkan-shaders-gen`, a HOST tool: it is
# compiled here with the host C++ compiler (g++/clang++ on PATH) and drives glslc from the NDK.
# ---------------------------------------------------------------------------------------------------------
option(WHISPER_VULKAN "Build the optional Vulkan variant (whisper_vulkan)" ON)

function(whisper_try_add_vulkan_variant)
    set(vk_dir ${GGML_SRC}/ggml-vulkan)
    set(shaders_dir ${vk_dir}/vulkan-shaders)
    get_filename_component(vk_hpp_dir "${WHISPER_CPP_DIR}/../vulkan-headers/include" ABSOLUTE)

    if (NOT DEFINED ANDROID_NDK)
        message(WARNING "whisper_vulkan skipped: ANDROID_NDK is not defined")
        return()
    endif ()
    if (NOT EXISTS "${vk_hpp_dir}/vulkan/vulkan.hpp")
        message(WARNING "whisper_vulkan skipped: Vulkan-Hpp headers missing at ${vk_hpp_dir}")
        return()
    endif ()

    set(spirv_headers_dir "${ANDROID_NDK}/sources/third_party/shaderc/third_party/spirv-tools/external/spirv-headers/include")
    if (NOT EXISTS "${spirv_headers_dir}/spirv/unified1/spirv.hpp")
        message(WARNING "whisper_vulkan skipped: SPIR-V headers not found in the NDK (${spirv_headers_dir})")
        return()
    endif ()

    find_program(WHISPER_GLSLC glslc
        HINTS "${ANDROID_NDK}/shader-tools/${ANDROID_HOST_TAG}"
        NO_CMAKE_FIND_ROOT_PATH)
    if (NOT WHISPER_GLSLC)
        message(WARNING "whisper_vulkan skipped: glslc not found (expected in the NDK shader-tools)")
        return()
    endif ()

    find_program(WHISPER_HOST_CXX NAMES g++ clang++ c++ NO_CMAKE_FIND_ROOT_PATH)
    if (NOT WHISPER_HOST_CXX)
        message(WARNING "whisper_vulkan skipped: no host C++ compiler (g++/clang++) for vulkan-shaders-gen")
        return()
    endif ()

    # Same glslc feature probing as ggml-vulkan/CMakeLists.txt; unsupported extensions just disable those shaders.
    set(feature_tests
        "coopmat.comp|GGML_VULKAN_COOPMAT_GLSLC_SUPPORT"
        "coopmat2.comp|GGML_VULKAN_COOPMAT2_GLSLC_SUPPORT"
        "coopmat2_decode_vector.comp|GGML_VULKAN_COOPMAT2_DECODE_VECTOR_GLSLC_SUPPORT"
        "integer_dot.comp|GGML_VULKAN_INTEGER_DOT_GLSLC_SUPPORT"
        "bfloat16.comp|GGML_VULKAN_BFLOAT16_GLSLC_SUPPORT"
        "float_e2m1.comp|GGML_VULKAN_FLOAT_E2M1_GLSLC_SUPPORT"
        "float_e4m3.comp|GGML_VULKAN_FLOAT_E4M3_GLSLC_SUPPORT")
    set(feature_defs "")
    foreach (entry IN LISTS feature_tests)
        string(REPLACE "|" ";" parts "${entry}")
        list(GET parts 0 test_file)
        list(GET parts 1 define)
        execute_process(
            COMMAND ${WHISPER_GLSLC} -o - -fshader-stage=compute --target-env=vulkan1.3 "${shaders_dir}/feature-tests/${test_file}"
            RESULT_VARIABLE glslc_result OUTPUT_QUIET ERROR_QUIET)
        if (glslc_result EQUAL 0)
            message(STATUS "glslc supports ${define}")
            list(APPEND feature_defs ${define})
        else ()
            message(STATUS "glslc does not support ${define}")
        endif ()
    endforeach ()

    set(gen_dir ${CMAKE_CURRENT_BINARY_DIR}/vulkan-gen)
    set(gen_tool ${gen_dir}/vulkan-shaders-gen)
    set(gen_header ${gen_dir}/ggml-vulkan-shaders.hpp)
    set(gen_spv_dir ${gen_dir}/spv)

    set(gen_define_flags "")
    foreach (define IN LISTS feature_defs)
        list(APPEND gen_define_flags -D${define})
    endforeach ()

    add_custom_command(
        OUTPUT ${gen_tool}
        COMMAND ${CMAKE_COMMAND} -E make_directory ${gen_dir}
        COMMAND ${WHISPER_HOST_CXX} -O2 -std=c++17 ${gen_define_flags} -o ${gen_tool} ${shaders_dir}/vulkan-shaders-gen.cpp -pthread
        DEPENDS ${shaders_dir}/vulkan-shaders-gen.cpp
        COMMENT "Building host tool vulkan-shaders-gen"
        VERBATIM)

    add_custom_command(
        OUTPUT ${gen_header}
        COMMAND ${gen_tool} --output-dir ${gen_spv_dir} --target-hpp ${gen_header}
        DEPENDS ${gen_tool}
        COMMENT "Generating Vulkan shader header"
        VERBATIM)

    file(GLOB shader_files CONFIGURE_DEPENDS "${shaders_dir}/*.comp")
    set(generated_sources ${gen_header})
    foreach (shader IN LISTS shader_files)
        get_filename_component(shader_name ${shader} NAME)
        set(shader_cpp ${gen_dir}/${shader_name}.cpp)
        add_custom_command(
            OUTPUT ${shader_cpp}
            DEPFILE ${shader_cpp}.d
            COMMAND ${gen_tool}
                --glslc ${WHISPER_GLSLC}
                --source ${shader}
                --output-dir ${gen_spv_dir}
                --target-hpp ${gen_header}
                --target-cpp ${shader_cpp}
            DEPENDS ${shader} ${gen_tool}
            COMMENT "Generating Vulkan shaders for ${shader_name}"
            VERBATIM)
        list(APPEND generated_sources ${shader_cpp})
    endforeach ()

    add_whisper_variant(whisper_vulkan WhisperNativeVk)
    target_sources(whisper_vulkan PRIVATE
        ${vk_dir}/ggml-vulkan.cpp
        ${vk_dir}/ggml-vulkan-buffers.cpp
        ${vk_dir}/ggml-vulkan-comm.cpp
        ${vk_dir}/ggml-vulkan-debug.cpp
        ${generated_sources})
    target_include_directories(whisper_vulkan PRIVATE
        ${gen_dir}
        ${vk_dir}
        ${vk_hpp_dir}
        ${spirv_headers_dir})
    target_compile_definitions(whisper_vulkan PRIVATE GGML_USE_VULKAN ${feature_defs})
    target_link_libraries(whisper_vulkan PRIVATE vulkan)
endfunction()

if (WHISPER_VULKAN)
    whisper_try_add_vulkan_variant()
endif ()
