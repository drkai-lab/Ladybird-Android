/*
 * Copyright (c) 2026-present, the Ladybird developers.
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

#include <VideoDecoderServer/Sandbox.h>

namespace VideoDecoderServer {

ErrorOr<void> apply_sandbox(StringView)
{
    return {};
}

#if defined(AK_OS_LINUX)
// Sandbox.h declares this on Linux-family systems (AK_OS_LINUX is
// set on Android too), but SandboxLinux.cpp is only compiled when
// CMake's LINUX variable is set, which excludes Android. Android
// has no Landlock, so the unimplemented variant is a no-op.
ErrorOr<void> restrict_filesystem(bool)
{
    return {};
}
#endif

}
