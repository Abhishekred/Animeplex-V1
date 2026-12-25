cmake_minimum_required(VERSION 3.22.1)
project(zangetsu_discord LANGUAGES CXX)
# NO_DISCORD=ON (CI nightly without the proprietary SDK): no JNI lib. The
# Kotlin no-op stub never calls loadLibrary, so nothing references it.
if(NOT NO_DISCORD)
  find_package(discord_partner_sdk REQUIRED CONFIG)
  add_library(zangetsu_discord SHARED discord_presence.cpp)
  target_compile_features(zangetsu_discord PRIVATE cxx_std_17)
  target_link_libraries(zangetsu_discord discord_partner_sdk::discord_partner_sdk log)
endif()

# Optional pinned Hima native acceleration, staged by the experimental APK workflow.
if(ANDROID_ABI STREQUAL "arm64-v8a" AND EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/hima_upstream/src/hima.cpp")
  add_library(yuki_hima_native SHARED yuki_hima_jni.cpp hima_upstream/src/hima.cpp hima_upstream/src/normalize.cpp)
  target_include_directories(yuki_hima_native PRIVATE hima_upstream/src)
  target_compile_features(yuki_hima_native PRIVATE cxx_std_17)
  # ARMv8 baseline NEON: no mandatory dot-product or newer CPU instructions.
  # Android does not provide Apple's Accelerate framework; use the native NEON kernels.
  target_compile_definitions(yuki_hima_native PRIVATE HIMA_ACCELERATE=0)
  target_compile_options(yuki_hima_native PRIVATE -O3 -fexceptions -frtti)
  target_link_libraries(yuki_hima_native PRIVATE log)
endif()

# Optional Tiny Voca Hindi, distinct engine/model from Hima.
if(ANDROID_ABI STREQUAL "arm64-v8a" AND EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/tiny_voca_upstream/tts.cpp")
  enable_language(C)
  include(FetchContent)
  set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
  set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
  set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
  set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
  set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
  set(GGML_CPU_ARM_ARCH "armv8-a" CACHE STRING "" FORCE)
  set(CMAKE_POSITION_INDEPENDENT_CODE ON)
  FetchContent_Declare(ggml GIT_REPOSITORY https://github.com/ggml-org/ggml.git GIT_TAG 57e2c2ca2a7cae756b1c4dfafa0cdfef9051d234)
  FetchContent_MakeAvailable(ggml)
  add_library(yuki_tiny_voca SHARED yuki_tiny_voca_jni.cpp tiny_voca_upstream/tts.cpp tiny_voca_upstream/synth.cpp tiny_voca_upstream/g2p.cpp)
  target_include_directories(yuki_tiny_voca PRIVATE tiny_voca_upstream)
  target_compile_features(yuki_tiny_voca PRIVATE cxx_std_17)
  target_compile_options(yuki_tiny_voca PRIVATE -O3 -fexceptions -frtti)
  target_link_libraries(yuki_tiny_voca PRIVATE ggml log)
endif()

# Indic model uses a separate frontend and model cache; retain the original Hindi runtime.
if(ANDROID_ABI STREQUAL "arm64-v8a" AND TARGET ggml AND EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/indic_upstream/tts.cpp")
  add_library(yuki_indic SHARED yuki_indic_jni.cpp indic_upstream/tts.cpp indic_upstream/synth.cpp indic_upstream/m22_frontend.cpp indic_upstream/unicode.cpp indic_upstream/espeak.cpp)
  target_include_directories(yuki_indic PRIVATE indic_upstream)
  target_compile_features(yuki_indic PRIVATE cxx_std_17)
  target_compile_options(yuki_indic PRIVATE -O3 -fexceptions -frtti -fvisibility=hidden)
  target_link_options(yuki_indic PRIVATE -Wl,-Bsymbolic -Wl,--exclude-libs,ALL)
  target_link_libraries(yuki_indic PRIVATE ggml log dl)
endif()
