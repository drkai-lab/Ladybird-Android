/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

// JNI bridge stub between the Android UI (Kotlin) and the Ladybird engine.
//
// Browsing today runs on GeckoView (see MainActivity.kt); this stub is the
// future home of the LibWeb bridge. It intentionally exports no engine
// entry points yet — the symbol below only anchors the library so the
// opt-in native build (-Pladybird.native=true) has something to link.

#include <jni.h>

extern "C" JNIEXPORT jint JNICALL
Java_org_ladybird_android_MainActivity_nativeLibWebBridgeVersion(JNIEnv*, jobject)
{
    return 0;
}
