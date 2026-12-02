/*
 * Copyright (c) 2026-present, the Ladybird developers.
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

#include <LibWebView/PlatformAuthenticatorBackend.h>

namespace WebView {

OwnPtr<PlatformAuthenticatorBackend> PlatformAuthenticatorBackend::create()
{
    // No platform authenticator backend on Android yet.
    return {};
}

}
