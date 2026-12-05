/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

// ladybird-viewhost: the Android app's half of the browser.
//
// The app starts this process once and speaks to it over the control
// channel (see ControlChannel.h). This process starts the Hub the way the
// Qt UI does — a socketpair handed over with SOCKET_TAKEOVER, its identity
// as a UI passed in --ui-info/--ui-pid — and from then on it is the Hub's
// UI: it makes views, forwards the app's input to them, and copies their
// presented frames into the shared buffers the app displays (FrameBridge).
//
// Command line: the host's own options come first, then "--", then whatever
// the app wants passed on to the Hub (profile paths and the like).

#include <AK/ByteString.h>
#include <AK/Hex.h>
#include <AK/JsonObject.h>
#include <cstdio>
#include <cstdlib>
#include <AndroidHost/ControlChannel.h>
#include <AndroidHost/FrameBridge.h>
#include <AndroidHost/HostConnection.h>
#include <AndroidHost/ViewHost.h>
#include <LibCore/Environment.h>
#include <LibCore/EventLoop.h>
#include <LibCore/Process.h>
#include <LibCore/System.h>
#include <LibIPC/Encoder.h>
#include <LibIPC/Transport.h>
#include <LibMain/Main.h>
#include <LibURL/Parser.h>
#include <LibWebCommon/WebView/Utilities.h>

#include <signal.h>

namespace {

struct HostOptions {
    StringView control_socket_name;
    StringView initial_url { "about:blank"sv };
    i32 width { 1080 };
    i32 height { 2400 };
    double device_pixel_ratio { 3.0 };
    Vector<String> preferred_languages;
    bool prefers_dark { false };
    Vector<ByteString> hub_arguments;
};

Web::DevicePixelSize device_pixel_size(i32 width, i32 height)
{
    return { Web::DevicePixels(width), Web::DevicePixels(height) };
}

Web::DevicePixelPoint device_pixel_point(i32 x, i32 y)
{
    return { Web::DevicePixels(x), Web::DevicePixels(y) };
}

// Diagnostic (input path): append a marker line straight to the app's
// log file, whose path arrives in the environment. The engine
// processes' stderr is not reaching that file on Android, so the
// markers take the direct route instead.
static void input_debug_log(ByteString const& message)
{
    auto* path = getenv("LADYBIRD_INPUT_DEBUG_LOG");
    if (!path || !*path)
        return;
    if (auto* file = fopen(path, "a")) {
        fputs(message.characters(), file);
        fputc('\n', file);
        fclose(file);
    }
}

ErrorOr<HostOptions> parse_options(Main::Arguments const& arguments)
{
    HostOptions options;
    bool hub_arguments_follow = false;
    for (size_t i = 1; i < arguments.strings.size(); ++i) {
        auto argument = arguments.strings[i];
        if (hub_arguments_follow) {
            options.hub_arguments.append(argument);
            continue;
        }
        if (argument == "--"sv) {
            hub_arguments_follow = true;
            continue;
        }
        auto parameter = [&](StringView prefix) -> Optional<StringView> {
            if (argument.starts_with(prefix))
                return argument.substring_view(prefix.length());
            return {};
        };
        if (auto value = parameter("--control-socket="sv); value.has_value()) {
            options.control_socket_name = *value;
        } else if (auto value = parameter("--url="sv); value.has_value()) {
            options.initial_url = *value;
        } else if (auto value = parameter("--width="sv); value.has_value()) {
            options.width = value->to_number<i32>().value_or(options.width);
        } else if (auto value = parameter("--height="sv); value.has_value()) {
            options.height = value->to_number<i32>().value_or(options.height);
        } else if (auto value = parameter("--dpr="sv); value.has_value()) {
            options.device_pixel_ratio = value->to_number<double>().value_or(options.device_pixel_ratio);
        } else if (auto value = parameter("--languages="sv); value.has_value()) {
            for (auto language : value->split_view(',')) {
                if (!language.is_empty())
                    TRY(options.preferred_languages.try_append(TRY(String::from_utf8(language))));
            }
        } else if (auto value = parameter("--color-scheme="sv); value.has_value()) {
            options.prefers_dark = *value == "dark"sv;
        } else {
            return Error::from_string_literal("Unknown host option; the Hub's options belong after --");
        }
    }
    if (options.control_socket_name.is_empty())
        return Error::from_string_literal("--control-socket is required");
    return options;
}

URL::URL parse_url(StringView text)
{
    if (auto url = URL::Parser::basic_parse(text); url.has_value())
        return url.release_value();
    return URL::Parser::basic_parse("about:blank"sv).release_value();
}

}

ErrorOr<int> ladybird_main(Main::Arguments arguments)
{
    // Writes to a control channel whose reader went away must not end us.
    signal(SIGPIPE, SIG_IGN);

    auto options = TRY(parse_options(arguments));
    Core::EventLoop::initialize_for_current_thread();

    auto channel = TRY(AndroidHost::ControlChannel::connect_to_app(options.control_socket_name));
    AndroidHost::FrameBridge frame_bridge { *channel };

    // Find the Hub next to us, the way every Ladybird helper is found.
    auto hub_paths = TRY(WebView::get_paths_for_helper_process("ladybird-hub"sv));
    ByteString hub_path;
    for (auto const& candidate : hub_paths) {
        if (!Core::System::access(candidate, X_OK).is_error()) {
            hub_path = candidate;
            break;
        }
    }
    if (hub_path.is_empty())
        return Error::from_string_literal("Could not find the ladybird-hub executable");

    // What this UI can do, as far as the Hub is concerned: nothing beyond
    // showing pages. Every capability flag stays at its default (off), so
    // the Hub never asks us for spell checking, geolocation, translation,
    // gamepads, or any of the other things a phone host does not have yet.
    Hub::UIInfo ui_info;
    ui_info.preferred_languages = options.preferred_languages;
    ui_info.interface_color_scheme = options.prefers_dark ? Web::CSS::PreferredColorScheme::Dark : Web::CSS::PreferredColorScheme::Light;

    IPC::MessageBuffer ui_info_buffer;
    IPC::Encoder encoder { ui_info_buffer };
    TRY(encoder.encode(ui_info));

    Vector<ByteString> hub_arguments = options.hub_arguments;
    hub_arguments.append(ByteString::formatted("--ui-info={}", encode_hex(ui_info_buffer.data().span())));
    hub_arguments.append(ByteString::formatted("--ui-pid={}", Core::System::getpid()));

    // Start the Hub with our end of a socketpair as its UI connection.
    int socket_fds[2] {};
    TRY(Core::System::socketpair(AF_LOCAL, SOCK_STREAM | SOCK_CLOEXEC, 0, socket_fds));
    Core::ProcessSpawnOptions spawn_options {
        .name = "ladybird-hub"sv,
        .executable = hub_path,
        .arguments = hub_arguments,
    };
    spawn_options.file_actions.append(Core::FileAction::DupFd { .write_fd = socket_fds[1], .fd = socket_fds[1] });
    TRY(Core::Environment::set("SOCKET_TAKEOVER"sv, ByteString::formatted("ipc:{}", socket_fds[1]), Core::Environment::Overwrite::Yes));
    auto hub_process = TRY(Core::Process::spawn(spawn_options));
    TRY(Core::Environment::unset("SOCKET_TAKEOVER"sv));
    TRY(Core::System::close(socket_fds[1]));

    auto transport = TRY(IPC::Transport::adopt_fd(socket_fds[0]));
    auto connection = adopt_ref(*new AndroidHost::HostConnection(move(transport)));

    // The Hub can find that there is nothing for us to do, as when another
    // process has this profile and takes our URLs. It ends right away then,
    // and how it ended is how we end.
    auto initial_state_or_error = connection->try_initialize();
    if (initial_state_or_error.is_error())
        return TRY(hub_process.wait_for_termination());
    connection->did_initialize();

    Vector<NonnullOwnPtr<AndroidHost::ViewHost>> views;
    u64 active_view_id = 0;
    auto viewport_size = device_pixel_size(options.width, options.height);
    auto device_pixel_ratio = options.device_pixel_ratio;

    auto send_event = [&](JsonObject const& event) {
        channel->send_message(event);
    };
    auto announce_new_view = [&](AndroidHost::ViewHost& view) {
        JsonObject event;
        event.set("event"sv, "new_view"sv);
        event.set("view"sv, static_cast<i64>(view.view_id()));
        send_event(event);
        view.set_state(view.state());
    };
    auto make_view = [&](URL::URL const& url) -> ErrorOr<AndroidHost::ViewHost*> {
        Hub::NewViewRequest request;
        request.is_private = WebView::IsPrivate::No;
        request.device_pixel_ratio = device_pixel_ratio;
        request.maximum_frames_per_second = 60;
        request.websites_prefer_dark = options.prefers_dark;
        request.is_tab = true;
        auto view = TRY(AndroidHost::ViewHost::create(*connection, move(request), *channel, frame_bridge));
        auto* view_pointer = view.ptr();
        views.append(move(view));
        view_pointer->start(viewport_size, device_pixel_ratio, url);
        active_view_id = view_pointer->view_id();
        return view_pointer;
    };

    connection->on_hub_death = [&] {
        JsonObject event;
        event.set("event"sv, "hub_died"sv);
        send_event(event);
    };
    connection->on_open_url_in_new_tab = [&](URL::URL const& url) {
        JsonObject event;
        event.set("event"sv, "open_tab"sv);
        event.set("url"sv, url.serialize());
        send_event(event);
    };
    connection->on_new_view = [&](u64 view_id, Hub::ViewState state, Web::HTML::ActivateTab) {
        auto view = AndroidHost::ViewHost::adopt(*connection, view_id, move(state), *channel, frame_bridge);
        auto* view_pointer = view.ptr();
        views.append(move(view));
        view_pointer->start_adopted(viewport_size, device_pixel_ratio);
        active_view_id = view_id;
        announce_new_view(*view_pointer);
    };
    connection->on_view_closed = [&](u64 view_id) {
        views.remove_all_matching([&](NonnullOwnPtr<AndroidHost::ViewHost> const& view) {
            return view->view_id() == view_id;
        });
        if (active_view_id == view_id)
            active_view_id = views.is_empty() ? 0 : views.first()->view_id();
    };

    auto* first_view = TRY(make_view(parse_url(options.initial_url)));
    announce_new_view(*first_view);
    connection->async_ui_did_start();
    connection->async_ui_info_changed(ui_info);

    channel->on_disconnect = [] {
        Core::EventLoop::current().quit(0);
    };
    channel->on_command = [&](JsonObject const& command) {
        auto string_field = [&](StringView key) -> StringView {
            if (auto value = command.get_string(key); value.has_value())
                return *value;
            return {};
        };
        auto command_name = string_field("cmd"sv);
        auto target_view_id = command.get_u64("view"sv).value_or(active_view_id);
        auto* view = AndroidHost::ViewHost::find(target_view_id);

        if (command_name == "quit"sv) {
            for (auto& owned_view : views)
                owned_view->destroy_view();
            Core::EventLoop::current().quit(0);
            return;
        }
        if (command_name == "new_view"sv) {
            auto url = parse_url(string_field("url"sv));
            if (auto new_view = make_view(url); new_view.is_error())
                warnln("AndroidHost: could not create a view: {}", new_view.error());
            else
                announce_new_view(*new_view.value());
            return;
        }
        if (!view)
            return;
        if (command_name == "load"sv) {
            view->load(parse_url(string_field("url"sv)));
        } else if (command_name == "back"sv) {
            view->traverse_history_by_delta(-1);
        } else if (command_name == "forward"sv) {
            view->traverse_history_by_delta(1);
        } else if (command_name == "reload"sv) {
            view->reload();
        } else if (command_name == "stop"sv) {
            view->stop_loading();
        } else if (command_name == "close_view"sv) {
            auto view_id = view->view_id();
            view->destroy_view();
            connection->on_view_closed(view_id);
        } else if (command_name == "resize"sv) {
            auto width = command.get_i32("w"sv).value_or(0);
            auto height = command.get_i32("h"sv).value_or(0);
            auto ratio = command.get_double_with_precision_loss("dpr"sv).value_or(device_pixel_ratio);
            if (width > 0 && height > 0) {
                viewport_size = device_pixel_size(width, height);
                device_pixel_ratio = ratio;
                AndroidHost::ViewHost::for_each([&](AndroidHost::ViewHost& any_view) {
                    any_view.set_viewport(viewport_size, device_pixel_ratio);
                });
            }
        } else if (command_name == "set_visible"sv) {
            bool visible = command.get_bool("visible"sv).value_or(true);
            view->set_visible(visible);
            if (visible)
                active_view_id = view->view_id();
        } else if (command_name == "touch"sv) {
            auto action = string_field("action"sv);
            auto x = command.get_i32("x"sv).value_or(0);
            auto y = command.get_i32("y"sv).value_or(0);
            input_debug_log(ByteString::formatted("host: touch {} at {},{} on view {}", action, x, y, target_view_id));
            view->enqueue_touch(action, device_pixel_point(x, y));
        } else if (command_name == "scroll"sv) {
            auto x = command.get_i32("x"sv).value_or(0);
            auto y = command.get_i32("y"sv).value_or(0);
            auto delta_x = command.get_double_with_precision_loss("dx"sv).value_or(0);
            auto delta_y = command.get_double_with_precision_loss("dy"sv).value_or(0);
            static int logged_scrolls = 0;
            if (logged_scrolls++ < 10)
                input_debug_log(ByteString::formatted("host: scroll dy={} on view {}", delta_y, target_view_id));
            auto phase_text = string_field("phase"sv);
            auto phase = Web::ScrollGesturePhase::None;
            if (phase_text == "began"sv || phase_text == "changed"sv)
                phase = Web::ScrollGesturePhase::Ongoing;
            else if (phase_text == "momentum"sv)
                phase = Web::ScrollGesturePhase::Momentum;
            else if (phase_text == "ended"sv || phase_text == "cancelled"sv)
                phase = Web::ScrollGesturePhase::Ended;
            view->enqueue_scroll(device_pixel_point(x, y), delta_x, delta_y, phase);
        } else if (command_name == "pinch"sv) {
            auto x = command.get_i32("x"sv).value_or(0);
            auto y = command.get_i32("y"sv).value_or(0);
            auto scale_delta = command.get_double_with_precision_loss("scale_delta"sv).value_or(1.0);
            auto continues = command.get_bool("continues"sv).value_or(false);
            view->enqueue_pinch(device_pixel_point(x, y), scale_delta, continues);
        } else if (command_name == "key"sv) {
            auto name = string_field("name"sv);
            auto code_point = static_cast<u32>(command.get_u64("code_point"sv).value_or(0));
            auto down = command.get_bool("down"sv).value_or(true);
            auto repeat = command.get_bool("repeat"sv).value_or(false);
            view->enqueue_key(name, code_point, down, repeat);
        } else if (command_name == "commit_text"sv) {
            auto text = string_field("text"sv);
            auto replacement_start = command.get_i32("replacement_start"sv).value_or(-1);
            auto replacement_length = command.get_i32("replacement_length"sv).value_or(-1);
            view->commit_text(Utf16String::from_utf8(text), replacement_start, replacement_length);
        } else if (command_name == "set_marked_text"sv) {
            view->set_marked_text(Utf16String::from_utf8(string_field("text"sv)));
        }
    };

    return Core::EventLoop::current().exec();
}
