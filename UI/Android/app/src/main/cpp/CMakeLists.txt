# JNI bridge stub for the Ladybird engine.
#
# This only builds libladybird_jni.so, which reports the engine as
# unavailable. Linking the real engine additionally needs:
#   * vcpkg dependencies cross-compiled for an Android triplet
#     (arm64-android): Skia, ICU, harfbuzz, libjpeg-turbo, ... — upstream
#     vcpkg.json has no Android triplet configured yet.
#   * The Lagom libraries (AK, LibCore, LibWeb, LibJS, ...) built with the
#     NDK clang (C++23) and the Rust parts for aarch64-linux-android.
# See Documentation/AndroidPort.md.
cmake_minimum_required(VERSION 3.22.1)
project(ladybird_jni CXX)

add_library(ladybird_jni SHARED ladybird_jni.cpp)
target_compile_features(ladybird_jni PRIVATE cxx_std_23)
find_library(log-lib log)
target_link_libraries(ladybird_jni ${log-lib})
