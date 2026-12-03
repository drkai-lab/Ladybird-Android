/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

#pragma once

#include <AK/ByteBuffer.h>
#include <AK/Function.h>
#include <AK/JsonObject.h>
#include <AK/NonnullOwnPtr.h>
#include <AK/kmalloc.h>
#include <LibCore/Socket.h>

namespace AndroidHost {

// The host's side of the control channel to the Android app: newline-delimited
// JSON objects over a Unix stream socket in the abstract namespace, with file
// descriptors passed alongside individual messages (SCM_RIGHTS) for the shared
// frame buffers. The app listens; the host connects at startup.
//
// The channel knows nothing of views or frames: it moves JSON objects and,
// on request, one descriptor with one message.
class ControlChannel {
public:
    AK_ALLOC_WITH_KMALLOC;

    // The name is the app's abstract-namespace socket name, without the
    // leading NUL that marks the abstract namespace on the wire.
    static ErrorOr<NonnullOwnPtr<ControlChannel>> connect_to_app(StringView name);

    // Sends one JSON object as one line.
    void send_message(JsonObject const&);

    // Sends one JSON object as one line, with a file descriptor travelling
    // alongside it. The descriptor is sent once; the caller keeps ownership.
    void send_message_with_fd(JsonObject const&, int fd);

    // A complete command object arrived from the app.
    Function<void(JsonObject const&)> on_command;
    // The app closed the channel (or it broke). Called at most once.
    Function<void()> on_disconnect;

private:
    explicit ControlChannel(NonnullOwnPtr<Core::LocalSocket>);

    void on_ready_to_read();
    void did_disconnect();

    NonnullOwnPtr<Core::LocalSocket> m_socket;
    ByteBuffer m_receive_buffer;
    bool m_disconnected { false };
};

}
