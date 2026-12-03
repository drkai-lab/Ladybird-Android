# Copyright (c) 2026 AppWizz Kai
#
# SPDX-License-Identifier: BSD-2-Clause

# The Android app's browser host: the process the app starts to show live
# LibWeb pages. It is the Hub's UI (see UI/Qt for the desktop equivalent),
# so it links the IPC client side of the Hub protocol, not the Hub itself.
add_executable(AndroidHost
    main.cpp
    HostConnection.cpp
    ViewHost.cpp
    FrameBridge.cpp
    ControlChannel.cpp
)

target_include_directories(AndroidHost PRIVATE
    ${CMAKE_CURRENT_BINARY_DIR}/../..
    ${LADYBIRD_SOURCE_DIR}/Services/
)

target_link_libraries(AndroidHost PRIVATE
    hubipc
    LibIPC
    LibCore
    LibGfx
    LibMain
    LibWebView
    LibURL
)

set_target_properties(AndroidHost PROPERTIES OUTPUT_NAME ladybird-viewhost)
ladybird_sign_helper_process(AndroidHost)
