/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

#include <AK/JsonObject.h>
#include <AndroidHost/ControlChannel.h>
#include <AndroidHost/FrameBridge.h>
#include <AndroidHost/HostConnection.h>
#include <AndroidHost/ViewHost.h>
#include <LibWebCommon/HTML/VisibilityState.h>

namespace AndroidHost {

static HashMap<u64, ViewHost*>& view_registry()
{
    static HashMap<u64, ViewHost*> registry;
    return registry;
}

ViewHost::ViewHost(HostConnection& connection, u64 view_id, Hub::ViewState state, ControlChannel& channel, FrameBridge& frame_bridge)
    : m_connection(connection)
    , m_channel(channel)
    , m_frame_bridge(frame_bridge)
    , m_view_id(view_id)
    , m_state(move(state))
{
    view_registry().set(m_view_id, this);
}

ViewHost::~ViewHost()
{
    view_registry().remove(m_view_id);
}

ErrorOr<NonnullOwnPtr<ViewHost>> ViewHost::create(HostConnection& connection, Hub::NewViewRequest request, ControlChannel& channel, FrameBridge& frame_bridge)
{
    auto response = connection.create_view(move(request));
    auto view_id = response.view_id();
    auto state = response.take_state();
    return adopt_own(*new ViewHost(connection, view_id, move(state), channel, frame_bridge));
}

NonnullOwnPtr<ViewHost> ViewHost::adopt(HostConnection& connection, u64 view_id, Hub::ViewState state, ControlChannel& channel, FrameBridge& frame_bridge)
{
    return adopt_own(*new ViewHost(connection, view_id, move(state), channel, frame_bridge));
}

ViewHost* ViewHost::find(u64 view_id)
{
    return view_registry().get(view_id).value_or(nullptr);
}

void ViewHost::for_each(Function<void(ViewHost&)> const& callback)
{
    for (auto& entry : view_registry())
        callback(*entry.value);
}

void ViewHost::start(Web::DevicePixelSize viewport_size, double device_pixel_ratio, URL::URL const& initial_url)
{
    // NB: Never view_set_hosts_remote_layer: on this platform there is no
    //     remote layer to host, and the view then presents through backing
    //     stores. CPU-memory presentation is what makes those stores the
    //     CPU-readable kind.
    m_connection.async_view_set_presents_from_cpu_memory(m_view_id, true);
    set_viewport(viewport_size, device_pixel_ratio);
    set_visible(true);
    load(initial_url);
}

void ViewHost::start_adopted(Web::DevicePixelSize viewport_size, double device_pixel_ratio)
{
    m_connection.async_view_set_presents_from_cpu_memory(m_view_id, true);
    set_viewport(viewport_size, device_pixel_ratio);
}

void ViewHost::send_event(JsonObject const& event)
{
    m_channel.send_message(event);
}

void ViewHost::send_state_event()
{
    JsonObject event;
    event.set("event"sv, "state"sv);
    event.set("view"sv, static_cast<i64>(m_view_id));
    event.set("url"sv, m_state.url.serialize());
    event.set("title"sv, m_state.title.to_well_formed_utf8());
    event.set("loading"sv, m_state.is_loading);
    event.set("back"sv, m_state.can_navigate_back);
    event.set("forward"sv, m_state.can_navigate_forward);
    send_event(event);
}

void ViewHost::set_state(Hub::ViewState state)
{
    m_state = move(state);
    send_state_event();
}

void ViewHost::did_crash()
{
    JsonObject event;
    event.set("event"sv, "crashed"sv);
    event.set("view"sv, static_cast<i64>(m_view_id));
    send_event(event);
}

void ViewHost::did_close_from_hub()
{
    JsonObject event;
    event.set("event"sv, "view_closed"sv);
    event.set("view"sv, static_cast<i64>(m_view_id));
    send_event(event);
}

void ViewHost::release_backing_store(u64 page_id, i32 bitmap_id)
{
    m_connection.async_release_backing_store(page_id, bitmap_id);
}

void ViewHost::did_install_backing_stores(u64 page_id, Vector<i32> bitmap_ids, Vector<Gfx::SharedImage> backing_stores)
{
    if (bitmap_ids.is_empty())
        return;
    // A publication that can't be imported is refused, so the backing
    // stores, and the page they're from, stay as they were. Its front
    // backing store goes straight back, since nothing here will ever
    // present from it. (Mirrors RemoteView::did_install_backing_stores.)
    auto front_bitmap_id = bitmap_ids.first();
    if (auto result = m_backing_stores.install(move(bitmap_ids), move(backing_stores)); result.is_error()) {
        warnln("AndroidHost: could not install backing stores for page {}: {}", page_id, result.error());
        release_backing_store(page_id, front_bitmap_id);
        return;
    }
    m_backing_stores_page_id = page_id;
}

void ViewHost::did_add_backing_stores(Vector<i32> bitmap_ids, Vector<Gfx::SharedImage> backing_stores)
{
    if (auto result = m_backing_stores.add(move(bitmap_ids), move(backing_stores)); result.is_error())
        warnln("AndroidHost: could not add backing stores: {}", result.error());
}

void ViewHost::did_retire_backing_stores(ReadonlySpan<i32> bitmap_ids)
{
    m_backing_stores.retire(bitmap_ids);
}

void ViewHost::did_present_backing_store(u64 page_id, i32 bitmap_id, Gfx::IntSize size, double device_pixel_ratio)
{
    auto result = m_backing_stores.present(bitmap_id, size, device_pixel_ratio);
    if (result.did_swap) {
        // The frame is copied out before the replaced store is released:
        // the Compositor repaints into a store as soon as it gets it back.
        if (auto frame = m_backing_stores.displayed_frame(); frame.has_value() && frame->shared_image_buffer)
            m_frame_bridge.publish_frame(frame->shared_image_buffer->bitmap(), frame->size, frame->device_pixel_ratio);
    }
    release_backing_store(page_id, result.bitmap_id_to_release);
}

void ViewHost::did_keep_front_backing_store_as_backup()
{
    m_backing_stores.keep_front_as_backup();
}

void ViewHost::did_clear_backup_backing_store()
{
    m_backing_stores.clear_backup();
}

void ViewHost::did_clear_backing_stores()
{
    m_backing_stores.clear();
}

void ViewHost::load(URL::URL const& url)
{
    m_connection.async_view_load(m_view_id, url, Web::Bindings::NavigationHistoryBehavior::Auto);
}

void ViewHost::traverse_history_by_delta(i32 delta)
{
    m_connection.async_view_traverse_the_history_by_delta(m_view_id, delta);
}

void ViewHost::reload()
{
    m_connection.async_view_reload(m_view_id, WebView::BypassCache::No);
}

void ViewHost::stop_loading()
{
    m_connection.async_view_stop_loading(m_view_id);
}

void ViewHost::set_viewport(Web::DevicePixelSize size, double device_pixel_ratio)
{
    m_connection.async_view_set_viewport(m_view_id, size, device_pixel_ratio);
}

void ViewHost::set_visible(bool visible)
{
    m_connection.async_view_set_system_visibility_state(m_view_id, visible ? Web::HTML::VisibilityState::Visible : Web::HTML::VisibilityState::Hidden);
    m_connection.async_view_set_has_system_focus(m_view_id, visible);
    if (visible)
        m_connection.async_active_view_changed(m_view_id);
}

void ViewHost::enqueue_touch(StringView action, Web::DevicePixelPoint position)
{
    Web::MouseEvent::Type type;
    Web::UIEvents::MouseButton button = Web::UIEvents::MouseButton::None;
    Web::UIEvents::MouseButton buttons = Web::UIEvents::MouseButton::None;
    int click_count = 0;
    if (action == "down"sv) {
        type = Web::MouseEvent::Type::MouseDown;
        button = Web::UIEvents::MouseButton::Primary;
        buttons = Web::UIEvents::MouseButton::Primary;
        click_count = 1;
    } else if (action == "move"sv) {
        type = Web::MouseEvent::Type::MouseMove;
        buttons = Web::UIEvents::MouseButton::Primary;
    } else if (action == "up"sv) {
        type = Web::MouseEvent::Type::MouseUp;
        button = Web::UIEvents::MouseButton::Primary;
        click_count = 1;
    } else if (action == "cancel"sv) {
        type = Web::MouseEvent::Type::MouseCancel;
    } else {
        return;
    }

    // Touch input is a mouse event whose pointer is a finger; the page tells
    // the difference from the pointer type alone.
    Web::PointerProperties properties;
    properties.pointer_id = 0;
    properties.pointer_type = Web::PointerType::Touch;
    properties.pressure = (type == Web::MouseEvent::Type::MouseDown || type == Web::MouseEvent::Type::MouseMove) ? 1.0 : 0.0;

    Web::MouseEvent event {
        type,
        position,
        position,
        button,
        buttons,
        Web::UIEvents::KeyModifier::Mod_None,
        0, 0, 0, 0,
        Web::WheelDeltaPrecision::Discrete,
        Web::ScrollGesturePhase::None,
        click_count,
        nullptr,
    };
    event.pointer_data = Web::PointerInputData { properties };
    m_connection.async_view_enqueue_mouse_event(m_view_id, m_next_input_id++, event);
}

void ViewHost::enqueue_scroll(Web::DevicePixelPoint position, double delta_x, double delta_y, Web::ScrollGesturePhase phase)
{
    // Scrolling is a wheel event with precise (pixel) deltas; the host never
    // scrolls content itself, it only forwards.
    Web::MouseEvent event {
        Web::MouseEvent::Type::MouseWheel,
        position,
        position,
        Web::UIEvents::MouseButton::None,
        Web::UIEvents::MouseButton::None,
        Web::UIEvents::KeyModifier::Mod_None,
        delta_x,
        delta_y,
        Web::wheel_tick_120ths_from_pixel_delta(delta_x, Web::WheelDeltaPrecision::Precise),
        Web::wheel_tick_120ths_from_pixel_delta(delta_y, Web::WheelDeltaPrecision::Precise),
        Web::WheelDeltaPrecision::Precise,
        phase,
        0,
        nullptr,
    };
    m_connection.async_view_enqueue_mouse_event(m_view_id, m_next_input_id++, event);
}

static Web::UIEvents::KeyCode key_code_from_name(StringView name, u32 code_point)
{
    using Web::UIEvents::KeyCode;
    if (name == "Backspace"sv)
        return KeyCode::Key_Backspace;
    if (name == "Delete"sv)
        return KeyCode::Key_Delete;
    if (name == "Enter"sv)
        return KeyCode::Key_Return;
    if (name == "Tab"sv)
        return KeyCode::Key_Tab;
    if (name == "Escape"sv)
        return KeyCode::Key_Escape;
    if (name == "Space"sv)
        return KeyCode::Key_Space;
    if (name == "ArrowLeft"sv)
        return KeyCode::Key_Left;
    if (name == "ArrowRight"sv)
        return KeyCode::Key_Right;
    if (name == "ArrowUp"sv)
        return KeyCode::Key_Up;
    if (name == "ArrowDown"sv)
        return KeyCode::Key_Down;
    if (name == "Home"sv)
        return KeyCode::Key_Home;
    if (name == "End"sv)
        return KeyCode::Key_End;
    if (name == "PageUp"sv)
        return KeyCode::Key_PageUp;
    if (name == "PageDown"sv)
        return KeyCode::Key_PageDown;
    // The letter and digit codes are the ASCII codes of their characters.
    if (code_point >= '0' && code_point <= '9')
        return static_cast<KeyCode>(to_underlying(KeyCode::Key_0) + (code_point - '0'));
    if (code_point >= 'a' && code_point <= 'z')
        return static_cast<KeyCode>(to_underlying(KeyCode::Key_A) + (code_point - 'a'));
    if (code_point >= 'A' && code_point <= 'Z')
        return static_cast<KeyCode>(to_underlying(KeyCode::Key_A) + (code_point - 'A'));
    return KeyCode::Key_Invalid;
}

void ViewHost::enqueue_key(StringView key_name, u32 code_point, bool is_down, bool repeat)
{
    Web::KeyEvent event {};
    event.type = is_down ? Web::KeyEvent::Type::KeyDown : Web::KeyEvent::Type::KeyUp;
    event.key = key_code_from_name(key_name, code_point);
    event.code_point = code_point;
    event.repeat = repeat;
    // A key event inserts its character when it carries one that is not a
    // control character; named editing and navigation keys never do.
    event.should_insert_text = code_point >= 0x20 && key_name.is_empty();
    m_connection.async_view_enqueue_key_event(m_view_id, m_next_input_id++, event);
}

void ViewHost::enqueue_pinch(Web::DevicePixelPoint position, double scale_delta, bool continues_gesture)
{
    Web::PinchEvent event {};
    event.position = position;
    event.scale_delta = scale_delta;
    event.continues_gesture = continues_gesture;
    m_connection.async_view_enqueue_pinch_event(m_view_id, event);
}

void ViewHost::set_marked_text(Utf16String const& text)
{
    m_connection.async_view_set_marked_text_from_input_method(m_view_id, text);
}

void ViewHost::commit_text(Utf16String const& text, i32 replacement_start, i32 replacement_length)
{
    m_connection.async_view_commit_text_from_input_method(m_view_id, text, replacement_start, replacement_length);
}

void ViewHost::destroy_view()
{
    if (m_destroyed)
        return;
    m_destroyed = true;
    m_connection.async_destroy_view(m_view_id);
}

}
