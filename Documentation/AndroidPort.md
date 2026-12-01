# Ladybird on Android — port notes

Status: **in progress in the `drkai-lab/Ladybird-Android` fork.**
Upstream Ladybird (as of the fork point) supports Linux, macOS and
Windows via WSL2, with a Qt desktop UI only. There is no Android target,
preset, or UI in the upstream tree; the SerenityOS-era experimental
Qt-for-Android instructions no longer exist in this repository.

## What exists in this fork

- `UI/Android/` — a Gradle/Kotlin Android app (the shell), a JNI bridge
  stub (`app/src/main/cpp/`), and this document.
- `.github/workflows/android.yml` — builds the shell's debug APK in CI.

The shell does not render web pages yet and does not use Android WebView;
Ladybird's point is its own engine (LibWeb/LibJS).

## What blocks the engine on Android

1. **Dependencies.** Ladybird builds its third-party dependencies with
   vcpkg (Skia, ICU, harfbuzz, ffmpeg, ...). No Android triplet is
   configured in `vcpkg.json` / `Meta/CMake/vcpkg/` today; each dependency
   needs an `arm64-android` build, and Skia in particular needs its
   Android GPU configuration.
2. **Toolchain.** The code requires a C++23 compiler (CI uses gcc-16 /
   clang-22). The NDK's clang is the natural fit, but feature gaps vs.
   desktop clang-22 need to be found and worked around. The Rust parts
   need the `aarch64-linux-android` target and NDK linker setup.
3. **UI.** The Qt frontend is desktop-only (Qt Widgets, Wayland/X11/macOS
   assumptions). Android needs a new frontend — the `UI/Android` shell —
   talking to LibWeb through the same LibWebView layer the Qt UI uses.
4. **Multi-process architecture.** Ladybird runs WebContent,
   RequestServer, ImageDecoder and other helpers as separate processes
   with IPC and sandboxing (pledge/unveil-style on Serenity, seccomp /
   sandbox helpers elsewhere). On Android these map to separate
   `android:process` services (possibly `isolatedProcess`), and the
   sandbox story has to be re-done with Android's app sandbox + seccomp
   filter instead of the desktop mechanisms.
5. **Compositing and input.** Painted frames must land on an Android
   `Surface`/`ANativeWindow` (Skia Ganesh/Vulkan), and touch, IME,
   scrolling and accessibility events need bridging to LibWeb's event
   model.

## Plan

1. ✅ Fork upstream as `Ladybird-Android`; keep upstream code untouched so
   syncing with upstream stays a merge, not a rewrite.
2. ✅ Android shell app + CI producing a debug APK.
3. ⬜ Cross-compile the non-UI Lagom libraries (AK, LibCore, LibUnicode,
   LibJS) for `arm64-android` in CI; fix toolchain fallout.
4. ⬜ Add vcpkg Android triplet support for the LibWeb dependency set.
5. ⬜ Build LibWeb + a headless WebContent service for Android; render a
   static page to an off-screen Skia surface in a test.
6. ⬜ Wire the JNI bridge: URL loading, input, painted frames on a
   `SurfaceView` in the shell.
7. ⬜ Split helper processes into Android services; redo sandboxing.
8. ⬜ Daily-driver polish: tabs UI, downloads, settings, crash reports.

Steps 3–5 are the long pole: they are engine work, measured in weeks, not
a packaging change. Progress and verification notes belong in this file.
