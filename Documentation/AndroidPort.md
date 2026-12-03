# Ladybird on Android — port notes

Status: **in progress in the `drkai-lab/Ladybird-Android` fork.**
Upstream Ladybird (as of the fork point) supports Linux, macOS and
Windows via WSL2, with a Qt desktop UI only. There is no Android target,
preset, or UI in the upstream tree; the SerenityOS-era experimental
Qt-for-Android instructions no longer exist in this repository.

## What exists in this fork

- `UI/Android/` — a Gradle/Kotlin Android app with a working browser UI
  (address bar, back/forward/reload, progress), a JNI bridge stub
  (`app/src/main/cpp/`), and this document.
- `.github/workflows/android.yml` — builds the debug APK in CI.

## Direction (decided 2026-12-01)

The GeckoView build below is the interim, user-facing browser. The
main line of work is porting LibWeb itself to Android; when LibWeb can
render a page on Android, it replaces GeckoView behind the same UI.
A CI probe (`.github/workflows/libweb-android-probe.yml`) tracks how
far the library stack (AK, LibCore, ...) cross-compiles with the NDK
toolchain, so the port's blockers are measured, not guessed.

## LibWeb port log

Measured by the probe workflow (arm64-android, NDK 29 / clang 20,
API 35, vcpkg at the pinned baseline):

- Probe 1–2: configure blocked on vcpkg-provided dependencies
  (mimalloc first). Upstream CMake is already Android-aware in places
  (FFMPEG, Fontconfig skipped for Android; ffmpeg and Skia have
  Android manifest entries).
- Probe 3–4: libidn2 failed on missing host packages
  (autoconf-archive, libltdl-dev) — CI environment gap, fixed by
  installing them.
- Probe 5–7: Meson ports needed a build-machine toolchain. vcpkg's
  none.txt native file forces every build-machine binary to 'false';
  the overlay triplet in `Meta/CMake/vcpkg/android-triplets/` adds a
  native file overriding the full set. libpsl and dav1d then build.
  All 58 dependency packages install.
- Probe 7–8: `vcpkg.json` had no Android entry for harfbuzz while
  CMake requires it — added (freetype+icu). Configure then completes.
- Probe 8–9: AK requires Android API >= 30 (AK/Platform.h) and
  clang >= 19; NDK 29 + API 35 targets fix both.
- Probe 9: **AK builds completely for Android** (liblagom-ak.a).
- Probe 10: **LibCore builds completely** (liblagom-core.a) after a
  one-character fix to a latent bug in the never-compiled
  AK_OS_ANDROID branch of EventLoopImplementationUnix.cpp
  (post_event was passed a reference instead of a pointer).
- Probe 12: **LibUnicode and LibCrypto build.** Downloads are now
  cached (a flaky pdfjs distfile download had failed one run).
- Probe 13: **LibGfx and LibWeb build completely for Android**
  (liblagom-web.a, 2227 targets). GUI library targets require
  ENABLE_GUI_TARGETS=ON; the root CMakeLists now skips the desktop
  Qt UI and its Skia confinement check on Android. LibJS has no
  standalone target in this configuration — it is folded into
  LibWeb, Rust parts included.
- Probe 14: **the whole stack builds** — LibWebView and the
  WebContent, RequestServer and ImageDecoder service libraries all
  exit 0. Cross-compilation of the engine is done; what remains is
  runtime integration, not compilation.

## Runtime integration (next phase)

1. Host: run the WebContent service code inside Android app
   processes (the service libraries are static libraries with a
   main-shaped entry; the desktop executables are thin wrappers).
   Ladybird's headless platform layer is the closest model for the
   LibWebView platform interface.
2. IPC: LibIPC runs over Unix sockets; Android allows them inside
   an app's own processes (separate `android:process` services).
3. Pixels: present Skia output on an Android Surface
   (ANativeWindow); LibGfx built with Vulkan enabled.
4. Bridge: JNI from the Kotlin UI (replacing the stub in
   UI/Android/app/src/main/cpp/) — load URL, forward input, receive
   painted frames. First light: render one page offscreen in the
   app process and show the bitmap, before wiring live surfaces.

## Port log (continued)

- Probe 15–17: the service executables exposed that the Rust
  crates were built for the host triple (static archives hide the
  mismatch; executable links do not). Fixed by passing
  RUST_TARGET_TRIPLE=aarch64-linux-android. The Rust cross-build
  then surfaced two genuine Android gaps, both fixed in-tree:
  LibIPC's shared-memory code took the shm_open fallback on
  Android (Bionic has none) instead of the memfd path, and the
  LibWasm interpreter's fault handler had no instruction_pointer
  for Android aarch64.
- Probe 19 (rerun): **every target builds and links** — all
  libraries, all service libraries, and the WebContent,
  RequestServer and ImageDecoder executables. The probe now also
  uploads the executables for device testing.

## Interim engine: GeckoView (since v0.2.0)

The shell browses the web today using **GeckoView** (Mozilla's Gecko
engine as an embeddable library). This is an interim measure, chosen
because:

- LibWeb cannot be cross-compiled for Android yet (see blockers below);
  "no browsing at all" was the alternative.
- Gecko is a real, independent browser engine — unlike the Android
  system WebView (Chromium), which this project deliberately does not use.

When the LibWeb port reaches the point where it can render a page on
Android, GeckoView is swapped out behind the same UI. The UI, the
Antike extension and the test setup do not depend on Gecko internals
beyond the GeckoView session API.

Antike (YouTube ad fast-forward, ported from the Antike extension by
AppWizz Kai) is active in this build as a built-in WebExtension under
`UI/Android/app/src/main/assets/extensions/antike/`, installed into the
Gecko runtime at startup.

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
3. ✅ Cross-compile the non-UI Lagom libraries (AK, LibCore, LibUnicode,
   LibJS) for `arm64-android` in CI; fix toolchain fallout.
4. ✅ Add vcpkg Android triplet support for the LibWeb dependency set.
5. ✅ Build LibWeb + a headless WebContent service for Android; render a
   static page to an off-screen Skia surface in a test.
6. ⬜ Wire the JNI bridge: URL loading, input, painted frames on a
   `SurfaceView` in the shell.
7. ⬜ Split helper processes into Android services; redo sandboxing.
8. ⬜ Daily-driver polish: tabs UI, downloads, settings, crash reports.

## Verification notes (2026-12-03)

Steps 3–5 are done. The probe workflow
(`.github/workflows/libweb-android-probe.yml`) builds all 20 targets for
arm64 Android, including LibWeb and every service binary. The last
blocker was not code: `vcpkg.json` requested Skia for Android with only
the `vulkan` feature, so vcpkg configured Skia with
`skia_use_freetype=false` and libskia shipped without any font manager.
Adding `freetype`, `harfbuzz` and `icu` to the Android Skia entry fixed
the Compositor link.

The stripped binaries (229 MB total) depend only on Android system
libraries, so they can ship inside the APK as `lib*.so` entries in
`jniLibs/arm64-v8a` and be executed from `nativeLibraryDir`.

On a Pixel 10a, with the binaries in `/data/local/tmp` and `HOME` /
`XDG_*` pointed at a writable directory (including `XDG_RUNTIME_DIR`,
without which profile creation fails):

- `ladybird-hub --headless` runs to completion (exit 0) and spawns the
  full service set.
- A local test page renders exactly: layout, Skia paint and text.
- `http://example.org/` renders the real multilingual page.
- `https://example.org/` renders once `SSL_CERT_FILE` points at a
  Mozilla CA bundle — Android has no CA store path the TLS layer can
  find, so the app must ship a bundle. Without it, HTTPS pages stay
  blank.
- The hub's default `--screenshot-delay` is 1 s, which captures a blank
  frame before first paint; 5 s captures the rendered page. A blank
  screenshot is a timing artifact, not a rendering failure.
- Known gap: Arabic-script text renders as tofu boxes. The resource
  fonts lack Arabic coverage; bundling Noto fonts is part of step 6.

Remaining integration design for steps 6–7: package the service
binaries in the APK, spawn them from the app with the environment
above (plus `SSL_CERT_FILE` for the bundled CA), and host the view
through the JNI bridge (`UI/Android/app/src/main/cpp/ladybird_jni.cpp`,
currently a stub) backed by LibWebView, presenting compositor frames
on a `SurfaceView`.

## Stage 1 shipped: in-app headless preview (2026-12-03)

Step 6 landed in app v0.5.17–v0.5.20:

- The engine binaries ship in the APK (`jniLibs/arm64-v8a/libladybird-*.so`,
  fetched at build time from the `engine-arm64-v1` release asset) and run
  from `nativeLibraryDir`. The app is split into `phone` (arm64-v8a) and
  `emu` (x86_64) ABI flavors so phones do not carry the emulator's
  GeckoView.
- Helper processes are found through a small Android case in
  `LibWebCommon`'s `get_paths_for_helper_process`, which also tries
  `<app path>/lib<name>.so`; `EngineRunner` additionally builds a
  plain-name symlink farm so name-based lookups keep working.
- The app spawns `ladybird-hub --headless --screenshot-path ...` with
  `HOME`/`XDG_*`/`TMPDIR` under the app files directory and
  `SSL_CERT_FILE` pointing at a CA bundle shipped in assets, and shows
  the resulting PNG (menu: "Open with LibWeb (experimental)").
- Verified on a Pixel 10a (2026-12-03, v0.5.20): the preview rendered
  YouTube's mobile page layout in-app. Caveats: the screenshot is a
  still frame (6 s delay), images may not have arrived yet, and one
  heavier page tripped the Rust zone allocator's address-space
  reservation (`AK/Rust/src/region.rs`: "mapping address space for a
  column failed") — the app process context appears to matter, the
  failure is page-dependent, and it is not yet root-caused. The failure
  dialog now includes the app's `/proc/self/limits` address-space line.

## Stage 2 plan: live view

The hub's UI side is `Services/Hub/View` (a `WebView::ViewImplementation`)
which receives presented frames from the service processes
(`did_accept_presented_backing_store`, `did_present_frame_in_remote_layer`)
over the HubServer IPC. Stage 2 therefore needs a native UI host:

1. A `libladybird-ui.so` executable that plays the UI-process role:
   creates a Hub view at the view size, and exports each presented
   backing store to the app (shared memory the Kotlin side maps into a
   `Bitmap` shown in an `ImageView`).
2. Input: forward taps/scrolls/keys from the Kotlin view to the UI host.
   The hub also speaks WebDriver and exposes a DevTools port, which is
   the fallback control channel for navigation and synthetic input
   while the direct IPC input path is built.
3. Replace the `GeckoView` in the main screen with this view once it is
   usable; keep GeckoView reachable from the menu until then.
