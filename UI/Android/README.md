# Ladybird for Android (port in progress)

This directory is the Android port of Ladybird, developed in the
`drkai-lab/Ladybird-Android` fork. Upstream Ladybird has no Android UI —
its only frontend is the desktop Qt UI — so this is new work, not a
re-packaging of an existing target.

## What builds today

A debug APK of the Android **shell**: a native Kotlin activity that will
host the engine, plus build plumbing (Gradle, CI) and an opt-in JNI stub.
The browser engine (LibWeb / LibJS) is **not** linked yet, and the shell
says so on screen. There is intentionally no WebView fallback.

## Build

Requirements: JDK 17, Android SDK (platform 35, build-tools 35).

```sh
cd UI/Android
gradle :app:assembleDebug        # or ./gradlew once the wrapper jar is added
# APK: app/build/outputs/apk/debug/app-debug.apk
```

With the JNI stub (requires the Android NDK):

```sh
gradle :app:assembleDebug -Pladybird.native=true
```

GitHub Actions (`.github/workflows/android.yml`) builds the debug APK on
every change under `UI/Android/` and uploads it as a workflow artifact.

## Status and roadmap

See [Documentation/AndroidPort.md](../../Documentation/AndroidPort.md) for
what blocks the engine itself (vcpkg Android triplets, multi-process
architecture vs. the Android sandbox, compositing on Android surfaces)
and the step-by-step plan.
