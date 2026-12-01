package org.ladybird.android

/**
 * Bridge to the native Ladybird engine.
 *
 * The engine (LibWeb / LibJS and the WebContent/RequestServer/ImageDecoder
 * helper processes) is not ported to Android yet, so [isAvailable] is false
 * in every build produced today. When the JNI stub is built
 * (`-Pladybird.native=true`) the native side reports the same thing; see
 * src/main/cpp/ladybird_jni.cpp and Documentation/AndroidPort.md.
 */
object LadybirdEngine {
    private val nativeLoaded: Boolean = try {
        System.loadLibrary("ladybird_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    private external fun nativeIsEngineAvailable(): Boolean

    fun isAvailable(): Boolean =
        BuildConfig.ENGINE_LINKED && nativeLoaded && try {
            nativeIsEngineAvailable()
        } catch (_: UnsatisfiedLinkError) {
            false
        }
}
