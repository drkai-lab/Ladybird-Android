// JNI bridge stub between the Android UI (Kotlin) and the Ladybird engine.
//
// For now the only entry point reports that the engine is not available.
// Real entry points (create/destroy a WebView-equivalent, load a URL,
// forward input, receive painted frames on an ANativeWindow) will be added
// here once LibWeb can be cross-compiled for Android; the design notes are
// in Documentation/AndroidPort.md.

#include <jni.h>

extern "C" JNIEXPORT jboolean JNICALL
Java_org_ladybird_android_LadybirdEngine_nativeIsEngineAvailable(JNIEnv*, jobject)
{
    return JNI_FALSE;
}
