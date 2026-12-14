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
