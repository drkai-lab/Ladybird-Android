/*
 * Copyright (c) 2026-present, the Ladybird developers.
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

#include <LibWebView/FidoHIDDevice.h>

namespace WebView {

Vector<NonnullOwnPtr<FidoHIDDevice>> FidoHIDDevice::open_new_devices(HashTable<u64> const&)
{
    // No USB HID access for security keys on Android yet.
    return {};
}

bool FidoHIDDevice::is_any_connected()
{
    return false;
}

}
