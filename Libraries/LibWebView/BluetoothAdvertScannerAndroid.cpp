/*
 * Copyright (c) 2026-present, the Ladybird developers.
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

#include <LibWebView/BluetoothAdvertScanner.h>

namespace WebView {

bool BluetoothAdvertScanner::is_supported()
{
    // Android has no system D-Bus / BlueZ for the passkey ceremony to reach.
    return false;
}

OwnPtr<BluetoothAdvertScanner> BluetoothAdvertScanner::create()
{
    return {};
}

}
