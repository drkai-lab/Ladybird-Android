# Stock arm64-android triplet + a Meson native file for the build host.
#
# Why: libpsl (a curl dependency) is built with Meson and needs a
# build-machine C compiler while cross-compiling (it generates data
# with a host tool). vcpkg's generated Meson setup for Android defines
# only the host (Android) machine, so the build fails with:
#   "Compiler for language c for the build machine not found"
# VCPKG_MESON_NATIVE_FILE fixes that; see meson-native-host.ini.
set(VCPKG_TARGET_ARCHITECTURE arm64)
set(VCPKG_CRT_LINKAGE dynamic)
set(VCPKG_LIBRARY_LINKAGE static)
set(VCPKG_CMAKE_SYSTEM_NAME Android)
set(VCPKG_CMAKE_SYSTEM_VERSION 28)
set(VCPKG_MAKE_BUILD_TRIPLET "--host=aarch64-linux-android")
set(VCPKG_CMAKE_CONFIGURE_OPTIONS -DANDROID_ABI=arm64-v8a)
set(VCPKG_MESON_NATIVE_FILE "${CMAKE_CURRENT_LIST_DIR}/meson-native-host.ini")
