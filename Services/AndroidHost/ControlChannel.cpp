/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

#include <AK/BitCast.h>
#include <AK/JsonParser.h>
#include <AK/ScopeGuard.h>
#include <AndroidHost/ControlChannel.h>
#include <LibCore/System.h>

#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

namespace AndroidHost {

ControlChannel::ControlChannel(NonnullOwnPtr<Core::LocalSocket> socket)
    : m_socket(move(socket))
{
    m_socket->on_ready_to_read = [this] {
        on_ready_to_read();
    };
}

ErrorOr<NonnullOwnPtr<ControlChannel>> ControlChannel::connect_to_app(StringView name)
{
    // NB: Core::LocalSocket::connect() cannot address an abstract-namespace
    //     socket: it always passes sizeof(sockaddr_un) as the address length,
    //     which would make the trailing NULs part of the name, while the app
    //     bound exactly the name it was given. Build the address by hand, and
    //     hand the connected descriptor to a LocalSocket afterwards.
    if (name.length() + 1 >= sizeof(sockaddr_un::sun_path))
        return Error::from_string_literal("Control socket name is too long");

    int fd = ::socket(AF_LOCAL, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0)
        return Error::from_errno(errno);
    ScopeGuard close_fd { [&] {
        if (fd >= 0)
            (void)::close(fd);
    } };

    sockaddr_un address {};
    address.sun_family = AF_LOCAL;
    address.sun_path[0] = '\0';
    if (!name.copy_characters_to_buffer(address.sun_path + 1, sizeof(address.sun_path) - 1))
        return Error::from_string_literal("Socket name does not fit the address buffer");
    auto address_length = static_cast<socklen_t>(offsetof(sockaddr_un, sun_path) + 1 + name.length());
    if (::connect(fd, bit_cast<sockaddr const*>(&address), address_length) < 0)
        return Error::from_errno(errno);

    auto socket = TRY(Core::LocalSocket::adopt_fd(fd));
    fd = -1;
    return adopt_own(*new ControlChannel(move(socket)));
}

void ControlChannel::send_message(JsonObject const& message)
{
    auto line = ByteString::formatted("{}\n", message.serialized());
    auto result = m_socket->write_until_depleted(line.bytes());
    if (result.is_error())
        dbgln("AndroidHost: could not send control message: {}", result.error());
}

void ControlChannel::send_message_with_fd(JsonObject const& message, int fd)
{
    auto line = ByteString::formatted("{}\n", message.serialized());
    auto result = m_socket->send_message(line.bytes(), 0, { fd });
    if (result.is_error())
        dbgln("AndroidHost: could not send control message with fd: {}", result.error());
}

void ControlChannel::did_disconnect()
{
    if (m_disconnected)
        return;
    m_disconnected = true;
    if (on_disconnect)
        on_disconnect();
}

void ControlChannel::on_ready_to_read()
{
    // Drain what has arrived, then dispatch every complete line. The stream
    // has no message boundaries of its own, so a line may span reads and a
    // read may hold several lines.
    for (;;) {
        u8 buffer[16384];
        auto read = m_socket->read_without_waiting(Bytes { buffer, sizeof(buffer) });
        if (read.is_error()) {
            if (read.error().code() != EAGAIN)
                dbgln("AndroidHost: control channel read failed: {}", read.error());
            break;
        }
        if (read.value().is_empty()) {
            // An empty read on a stream socket is the end of the stream.
            if (m_socket->is_eof()) {
                did_disconnect();
                return;
            }
            break;
        }
        if (auto result = m_receive_buffer.try_append(read.value()); result.is_error()) {
            dbgln("AndroidHost: control channel buffer grew too large");
            did_disconnect();
            return;
        }
    }

    while (true) {
        auto bytes = m_receive_buffer.bytes();
        auto* newline_pointer = static_cast<u8 const*>(memchr(bytes.data(), '\n', bytes.size()));
        if (!newline_pointer)
            break;
        size_t newline = newline_pointer - bytes.data();
        auto line = StringView { bytes.slice(0, newline) };
        auto rest = bytes.slice(newline + 1);
        auto remaining = MUST(ByteBuffer::copy(rest));
        m_receive_buffer = move(remaining);
        if (line.is_empty())
            continue;
        auto value = JsonParser::parse(line);
        if (value.is_error() || !value.value().is_object()) {
            dbgln("AndroidHost: ignoring malformed control message: {}", line);
            continue;
        }
        if (on_command)
            on_command(value.value().as_object());
        if (m_disconnected)
            return;
    }
}

}
