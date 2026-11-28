# Bloody Roar: Extreme (USA) — Native Android ARM64 Port
# Modular Architecture: engine/{core,video,audio,input,entry} + XboxXBE-Recomp SDK (XDK 5233) + generated/game
cmake_minimum_required(VERSION 3.22)
project(brextreme_port LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(REPO ${CMAKE_CURRENT_SOURCE_DIR})
set(SDK ${REPO}/sdk)
set(XBE_GENERATED ${REPO}/generated/game CACHE PATH "Statically recompiled default.xbe output")

if(NOT EXISTS "${XBE_GENERATED}/x86_func_mapping.cpp")
    message(FATAL_ERROR "Missing recompiled code in ${XBE_GENERATED}. Run xbe_recomp config/bloodyroar.toml --xdk sdk/xdk first.")
endif()

file(STRINGS "${REPO}/config/bloodyroar.toml" PART_LINE REGEX "^partitions *=")
string(REGEX MATCH "[0-9]+" PART_COUNT "${PART_LINE}")
math(EXPR LAST_PART "${PART_COUNT} - 1")

set(RECOMP_SOURCES "${XBE_GENERATED}/x86_func_mapping.cpp")
foreach(idx RANGE ${LAST_PART})
    list(APPEND RECOMP_SOURCES "${XBE_GENERATED}/x86_recomp.${idx}.cpp")
endforeach()

include(FetchContent)

# SDL3 (windowing, Vulkan surface, audio stream, physical gamepad)
set(SDL_DIR "${REPO}/third_party/SDL")
set(SDL_SHARED ON CACHE BOOL "" FORCE)
set(SDL_STATIC OFF CACHE BOOL "" FORCE)
set(SDL_TEST_LIBRARY OFF CACHE BOOL "" FORCE)
add_subdirectory("${SDL_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/SDL" EXCLUDE_FROM_ALL)

# glslang (HLSL -> SPIR-V runtime shader translation)
set(ENABLE_GLSLANG_BINARIES OFF CACHE BOOL "" FORCE)
set(ENABLE_OPT OFF CACHE BOOL "" FORCE)
set(ENABLE_CTEST OFF CACHE BOOL "" FORCE)
set(BUILD_EXTERNAL OFF CACHE BOOL "" FORCE)
set(SKIP_GLSLANG_INSTALL ON CACHE BOOL "" FORCE)
set(ALLOW_EXTERNAL_SPIRV_TOOLS OFF CACHE BOOL "" FORCE)
FetchContent_Declare(
    glslang
    GIT_REPOSITORY https://github.com/KhronosGroup/glslang.git
    GIT_TAG 15.1.0
    GIT_SHALLOW TRUE
)
FetchContent_MakeAvailable(glslang)

# SDK portable runtime (excluding Windows-only D3D12/XAudio2/Win32 app shell, SDK input & logger which engine/ replaces)
file(GLOB SDK_RUNTIME_SOURCES "${SDK}/runtime/*/*.cpp")
list(FILTER SDK_RUNTIME_SOURCES EXCLUDE REGEX
    "/runtime/app/|/core/input\\.cpp$|/core/log\\.cpp$|/gpu/(d3d12|render_thread)\\.cpp$|/audio/xaudio2\\.cpp$"
)

# Modular Bloody Roar: Extreme host engine
set(ENGINE_SOURCES
    ${REPO}/engine/core/config.cpp
    ${REPO}/engine/core/logger.cpp
    ${REPO}/engine/core/storage.cpp
    ${REPO}/engine/core/runtime_host.cpp
    ${REPO}/engine/core/jni_bridge.cpp
    ${REPO}/engine/core/perf_tuner.cpp
    ${REPO}/engine/video/d3d_5233_ext.cpp
    ${REPO}/engine/video/gpu_queue.cpp
    ${REPO}/engine/video/shader_compiler.cpp
    ${REPO}/engine/video/vk_backend.cpp
    ${REPO}/engine/audio/sdl_audio.cpp
    ${REPO}/engine/input/pad_hub.cpp
    ${REPO}/engine/input/game_hooks.cpp
    ${REPO}/engine/entry/main.cpp
)

add_library(brextreme SHARED
    ${SDK_RUNTIME_SOURCES}
    ${ENGINE_SOURCES}
    ${RECOMP_SOURCES}
)

target_include_directories(brextreme PRIVATE
    ${REPO}/engine
    ${REPO}/engine/compat
    ${SDK}/runtime
    ${SDK}/harness/compat
    ${XBE_GENERATED}
)

target_compile_definitions(brextreme PRIVATE
    XBE_VERBOSE_LOG=1
    XBE_RENDER_THREAD=1
    ENABLE_HLSL=1   # glslang exposes TShader::setHlslIoMapping only when this is defined (not propagated by glslang)
)

target_compile_options(brextreme PRIVATE
    -fno-strict-aliasing
    -fsigned-char
)

# Force-include bionic/memfd shim on host & SDK sources (not generated partitions) with -O3 for ARM64 perf
set_source_files_properties(${SDK_RUNTIME_SOURCES} ${ENGINE_SOURCES}
    PROPERTIES COMPILE_OPTIONS "-include;${REPO}/engine/compat/crt_shim.h;-O3"
)

# Recompiled guest code: hidden visibility turns the ~10k guest->guest calls per frame from PLT/GOT indirect
# branches into direct BL calls (nothing dlsym()s guest functions; SDL_main and JNI live in engine/)
set_source_files_properties(${RECOMP_SOURCES}
    PROPERTIES COMPILE_OPTIONS "-O2;-w;-fno-strict-aliasing;-fsigned-char;-fvisibility=hidden;-fno-semantic-interposition"
)

target_link_libraries(brextreme PRIVATE
    SDL3::SDL3
    glslang
    glslang-default-resource-limits
    SPIRV
    vulkan
    android
    log
)

# -Bsymbolic-functions: calls between functions of this library bind locally (direct calls, no PLT hops);
# --gc-sections trims dead code for a smaller, cache-friendlier .text on low-end cores
target_compile_options(brextreme PRIVATE -ffunction-sections -fdata-sections)
target_link_options(brextreme PRIVATE -Wl,-z,max-page-size=16384 -Wl,-Bsymbolic-functions -Wl,--gc-sections)
