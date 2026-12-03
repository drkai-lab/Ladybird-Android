/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

#pragma once

#include <AK/Function.h>
#include <AK/HashMap.h>
#include <AK/JsonObject.h>
#include <AK/NonnullOwnPtr.h>
#include <AK/kmalloc.h>
#include <AK/StringView.h>
#include <AK/Utf16String.h>
#include <Hub/HubClientEndpoint.h>
#include <Hub/HubServerEndpoint.h>
#include <LibWebView/PageBackingStores.h>

namespace AndroidHost {

class ControlChannel;
class FrameBridge;
class HostConnection;

// The host's side of one view in the Hub: the view itself lives in the Hub,
// this holds what the host needs to show it and to speak for it. Modeled on
// the Qt UI's Ladybird::RemoteView, minus everything Qt- or chrome-specific.
class ViewHost {
public:
    AK_ALLOC_WITH_KMALLOC;

    // Makes a new view in the Hub and adopts the Hub's answer as the state.
    static ErrorOr<NonnullOwnPtr<ViewHost>> create(HostConnection&, Hub::NewViewRequest, ControlChannel&, FrameBridge&);
    // Adopts a view the Hub made of its own accord (view_open_new_view).
    static NonnullOwnPtr<ViewHost> adopt(HostConnection&, u64 view_id, Hub::ViewState, ControlChannel&, FrameBridge&);
    ~ViewHost();

    static ViewHost* find(u64 view_id);
    static void for_each(Function<void(ViewHost&)> const&);

    u64 view_id() const { return m_view_id; }
    Hub::ViewState const& state() const { return m_state; }

    // The calls that make a freshly created view presentable and load a page
    // in it: CPU-memory presentation, viewport, visibility, then the load.
    void start(Web::DevicePixelSize viewport_size, double device_pixel_ratio, URL::URL const& initial_url);
    // The lighter setup for an adopted view, which the Hub made already
    // knowing its viewport: CPU-memory presentation is all it still needs.
    void start_adopted(Web::DevicePixelSize viewport_size, double device_pixel_ratio);

    void set_state(Hub::ViewState);
    void did_crash();
    void did_close_from_hub();

    // ^HubClient backing-store messages, routed here by HostConnection.
    void did_install_backing_stores(u64 page_id, Vector<i32> bitmap_ids, Vector<Gfx::SharedImage> backing_stores);
    void did_add_backing_stores(Vector<i32> bitmap_ids, Vector<Gfx::SharedImage> backing_stores);
    void did_retire_backing_stores(ReadonlySpan<i32> bitmap_ids);
    void did_present_backing_store(u64 page_id, i32 bitmap_id, Gfx::IntSize size, double device_pixel_ratio);
    void did_keep_front_backing_store_as_backup();
    void did_clear_backup_backing_store();
    void did_clear_backing_stores();

    // Commands from the app, dispatched by main.
    void load(URL::URL const&);
    void traverse_history_by_delta(i32 delta);
    void reload();
    void stop_loading();
    void set_viewport(Web::DevicePixelSize, double device_pixel_ratio);
    void set_visible(bool);
    void enqueue_touch(StringView action, Web::DevicePixelPoint position);
    void enqueue_scroll(Web::DevicePixelPoint position, double delta_x, double delta_y, Web::ScrollGesturePhase);
    void enqueue_key(StringView key_name, u32 code_point, bool is_down, bool repeat);
    void enqueue_pinch(Web::DevicePixelPoint position, double scale_delta, bool continues_gesture);
    void set_marked_text(Utf16String const&);
    void commit_text(Utf16String const&, i32 replacement_start, i32 replacement_length);
    void destroy_view();

private:
    ViewHost(HostConnection&, u64 view_id, Hub::ViewState, ControlChannel&, FrameBridge&);

    void send_state_event();
    void send_event(JsonObject const&);
    void release_backing_store(u64 page_id, i32 bitmap_id);

    HostConnection& m_connection;
    ControlChannel& m_channel;
    FrameBridge& m_frame_bridge;
    u64 m_view_id { 0 };
    Hub::ViewState m_state;
    WebView::PageBackingStores m_backing_stores;
    u64 m_backing_stores_page_id { 0 };
    u64 m_next_input_id { 1 };
    bool m_destroyed { false };
};

}
