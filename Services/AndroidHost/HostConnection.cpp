/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

#include <AndroidHost/HostConnection.h>
#include <AndroidHost/ViewHost.h>
#include <LibCore/EventLoop.h>
#include <LibWebCommon/Clipboard/SystemClipboard.h>
#include <LibWebCommon/HTML/ColorPickerUpdateState.h>
#include <LibWebCommon/Permissions/Permissions.h>
#include <LibWebView/MicrophoneAuthorizer.h>

namespace AndroidHost {

HostConnection::HostConnection(NonnullOwnPtr<IPC::Transport> transport)
    : IPC::ConnectionToServer<HubClientEndpoint, HubServerEndpoint>(*this, move(transport))
{
}

HostConnection::~HostConnection() = default;

void HostConnection::did_initialize()
{
    m_did_initialize = true;
    set_peer_owns_this_process(true);
}

void HostConnection::die()
{
    // NB: A Hub that ends before answering initialize() has just found that
    //     there is nothing for us to do, as when another process has this
    //     profile and takes our URLs. try_initialize() reports that itself.
    if (!m_did_initialize)
        return;

    // The host has nothing left to show without the Hub.
    if (on_hub_death)
        on_hub_death();
    Core::EventLoop::current().quit(1);
}

void HostConnection::crash_reports_changed()
{
}

void HostConnection::request_finished(u64, bool, Optional<u32> response_code, Vector<HTTP::Header> response_headers, ByteString)
{
}

void HostConnection::app_open_new_tab(Vector<URL::URL> urls)
{
    if (on_open_url_in_new_tab) {
        for (auto const& url : urls)
            on_open_url_in_new_tab(url);
    }
}

void HostConnection::app_open_new_window(Vector<URL::URL> urls)
{
    // There are no windows on Android; a tab is the closest thing.
    if (on_open_url_in_new_tab) {
        for (auto const& url : urls)
            on_open_url_in_new_tab(url);
    }
}

void HostConnection::view_selected_text(u64, u64, Optional<ByteString> text)
{
}

void HostConnection::view_close_preflight_finished(u64, u64, bool)
{
}

void HostConnection::view_page_dumps(u64, u64, Optional<String> dumps)
{
}

void HostConnection::platform_features_description(u64, ByteString)
{
}

void HostConnection::pip_open(u64, u64, Gfx::IntSize)
{
}

void HostConnection::pip_hide(u64)
{
}

void HostConnection::pip_set_video_size(u64, Gfx::IntSize)
{
}

void HostConnection::pip_close(u64)
{
}

void HostConnection::notification_show(u64 id, u64, Optional<u64>, Web::NotificationsAPI::NotificationData, String, Optional<Gfx::ShareableBitmap>)
{
    // The host posts no notifications; report the failure so nothing in
    // the Hub waits on one.
    async_notification_failed(id);
}

void HostConnection::notification_close(u64)
{
}

void HostConnection::media_session_update(Optional<Web::MediaSession::MediaSessionState> state)
{
}

void HostConnection::geolocation_start()
{
}

void HostConnection::geolocation_request_position(u64)
{
}

void HostConnection::geolocation_cancel_position_request(u64)
{
}

void HostConnection::geolocation_start_watching(u64)
{
}

void HostConnection::geolocation_stop_watching(u64)
{
}

void HostConnection::translator_detect_language(u64, Web::TranslationLanguageSample)
{
}

void HostConnection::translator_target_languages(u64, String, Vector<String> candidates)
{
}

void HostConnection::translator_create_session(u64, String, String, bool)
{
}

void HostConnection::translator_choose_session_model_again(u64, bool)
{
}

void HostConnection::translator_close_session(u64)
{
}

void HostConnection::translator_translate(u64, u64, Web::TranslationUnit)
{
}

void HostConnection::translator_open_language_download_settings()
{
}

void HostConnection::microphone_request_authorization()
{
    async_microphone_authorization_changed(WebView::MicrophoneAuthorization::Denied);
}

void HostConnection::default_browser_make_default()
{
    async_default_browser_make_default_finished(true, {});
}

void HostConnection::gamepad_start(bool)
{
}

void HostConnection::gamepad_set_polling(bool)
{
}

void HostConnection::gamepad_rumble(u32, u16, u16, u32)
{
}

void HostConnection::gamepad_rumble_triggers(u32, u16, u16, u32)
{
}

void HostConnection::spell_checker_close_document(i64)
{
}

void HostConnection::spell_checker_check(u64, i64, Utf16String)
{
}

void HostConnection::spell_checker_guesses(u64, i64, Utf16String)
{
}

void HostConnection::spell_checker_ignore(i64, Utf16String)
{
}

void HostConnection::spell_checker_learn(i64, Utf16String)
{
}

void HostConnection::spell_checker_suggest(u64, i64, Utf16String, u32)
{
}

void HostConnection::spell_checker_find_text_replacement(u64, i64, Utf16String)
{
}

void HostConnection::app_focus_view_from_notification(u64)
{
}

void HostConnection::app_open_url_in_new_tab_from_notification(URL::URL url, Optional<u64>, WebView::IsPrivate)
{
    if (on_open_url_in_new_tab)
        on_open_url_in_new_tab(url);
}

void HostConnection::external_url_resolve_handler(u64 request_id, URL::URL)
{
    // No handler to offer: the page hears that nothing can open the URL.
    async_external_url_handler_resolved(request_id, {}, String {}, false);
}

void HostConnection::external_url_launch(u64, u64, URL::URL)
{
}

void HostConnection::external_url_release_handler(u64)
{
}

void HostConnection::download_added(Hub::DownloadState)
{
}

void HostConnection::download_updated(Hub::DownloadState)
{
}

void HostConnection::download_removed(u64, WebView::IsPrivate)
{
}

void HostConnection::app_open_url_in_new_tab(URL::URL url, Web::HTML::ActivateTab, Optional<u64>, WebView::IsPrivate)
{
    if (on_open_url_in_new_tab)
        on_open_url_in_new_tab(url);
}

void HostConnection::app_open_url_in_new_window(URL::URL url, WebView::IsPrivate)
{
    if (on_open_url_in_new_tab)
        on_open_url_in_new_tab(url);
}

void HostConnection::app_open_navigation_in_new_tab(Web::HTML::PreparedNavigationDescriptor navigation, Web::HTML::ActivateTab, Optional<u64>, WebView::IsPrivate)
{
    if (on_open_url_in_new_tab)
        on_open_url_in_new_tab(navigation.url);
}

void HostConnection::app_open_navigation_in_new_window(Web::HTML::PreparedNavigationDescriptor navigation, WebView::IsPrivate)
{
    if (on_open_url_in_new_tab)
        on_open_url_in_new_tab(navigation.url);
}

void HostConnection::app_set_clipboard_text(String, WebView::Application::ClipboardType)
{
}

void HostConnection::app_insert_clipboard_item(Web::Clipboard::SystemClipboardItem)
{
}

void HostConnection::app_update_tabs_display()
{
}

void HostConnection::app_did_clear_history_since(UnixDateTime)
{
}

void HostConnection::app_quit_for_signal()
{
    // The Hub is ending; the host ends with it (see die()).
    if (on_hub_death)
        on_hub_death();
}

void HostConnection::app_did_enable_devtools(u16)
{
}

void HostConnection::app_did_disable_devtools()
{
}

void HostConnection::app_gpu_painting_changed(bool)
{
}

void HostConnection::app_open_urls_in_new_tabs(Vector<URL::URL> urls)
{
    if (on_open_url_in_new_tab) {
        for (auto const& url : urls)
            on_open_url_in_new_tab(url);
    }
}

void HostConnection::app_activate_or_open_tab_with_url(URL::URL url)
{
    if (on_open_url_in_new_tab)
        on_open_url_in_new_tab(url);
}

void HostConnection::app_open_view_in_new_tab(u64 view_id, Optional<u64>, WebView::IsPrivate, Web::HTML::ActivateTab activate_tab)
{
    if (!ViewHost::find(view_id) && on_new_view)
        on_new_view(view_id, view_description(view_id), activate_tab);
}

void HostConnection::app_display_error_dialog(String)
{
}

void HostConnection::app_display_openssl_mismatch(String, String)
{
}

void HostConnection::app_display_update_check_result(WebView::UpdateCheckResult::Kind, Optional<String> version, WebView::InstallMethod, WebView::UpdateCheckTrigger)
{
}

void HostConnection::app_display_download_confirmation_dialog(String, ByteString)
{
}

void HostConnection::app_read_clipboard_text(u64 request_id, WebView::Application::ClipboardType)
{
    // The host has no clipboard of its own yet; answer empty rather than
    // leave the page's clipboard read hanging.
    async_answer_clipboard_text(request_id, Utf16String {});
}

void HostConnection::app_read_clipboard_item(u64 request_id)
{
    async_answer_clipboard_item(request_id, Web::Clipboard::SystemClipboardItem {});
}

void HostConnection::app_ask_user_for_download_path(u64 request_id, ByteString)
{
    async_answer_download_path(request_id, {});
}

void HostConnection::settings_changed(ByteString, u64)
{
}

void HostConnection::web_ui_opened(u64, String, WebView::IsPrivate)
{
}

void HostConnection::web_ui_message(u64, String, JsonValue)
{
}

void HostConnection::web_ui_closed(u64)
{
}

void HostConnection::view_request_context_menu(u64, WebView::ContextMenuRequest)
{
}

void HostConnection::view_session_history_changed(u64, WebView::SessionHistorySnapshot, URL::URL)
{
}

void HostConnection::view_visited_page(u64, URL::URL, Optional<String> title, WebView::HistoryVisitTransition)
{
}

void HostConnection::view_visited_page_title_change(u64, URL::URL, String)
{
}

void HostConnection::view_did_make_link_to_highlight(u64, Optional<URL::URL> url)
{
}

void HostConnection::view_favicon_change(u64, Optional<Gfx::ShareableBitmap> favicon)
{
}

void HostConnection::view_request_before_unload(u64 view_id, u64 answer_id, String)
{
    async_view_answer(view_id, answer_id, true);
}

void HostConnection::view_request_external_url_confirmation(u64 view_id, u64 answer_id, URL::URL, URL::Origin, String)
{
    async_view_answer(view_id, answer_id, false);
}

void HostConnection::view_request_permission(u64 view_id, u64 answer_id, WebView::PermissionPromptRequest)
{
    async_view_answer_permission_request(view_id, answer_id, Web::Permissions::PromptOutcome::Dismissed);
}

void HostConnection::view_request_passkey_choice(u64 view_id, u64 answer_id, WebView::PasskeyChoiceKind, String, Vector<Utf16String>)
{
    async_view_answer_passkey_choice(view_id, answer_id, {});
}

void HostConnection::view_request_security_key_prompt(u64, u64, WebView::SecurityKeyPromptKind, String, ByteBuffer)
{
}

void HostConnection::view_update_phone_prompt(u64, WebView::PhonePromptState)
{
}

void HostConnection::view_dismiss_passkey_prompt(u64)
{
}

void HostConnection::view_request_pin(u64 view_id, u64 answer_id, WebView::PinPromptReason, String)
{
    async_view_answer_pin(view_id, answer_id, {});
}

void HostConnection::view_show_passkey_message(u64, WebView::PasskeyMessage, String)
{
}

void HostConnection::view_request_date_picker(u64 view_id, Utf16String, Utf16String, Utf16String, Utf16String)
{
    async_view_date_picker_closed(view_id, {});
}

void HostConnection::view_request_dictionary_lookup(u64, WebView::DictionaryLookup, Gfx::IntPoint)
{
}

void HostConnection::view_open_new_view(u64, u64 new_view_id, Hub::ViewState new_view_state, Web::HTML::ActivateTab activate_tab, Web::HTML::WebViewHints)
{
    if (on_new_view)
        on_new_view(new_view_id, move(new_view_state), activate_tab);
}

void HostConnection::view_update_zoom(u64)
{
}

void HostConnection::view_navigation_load_start(u64, URL::URL)
{
}

void HostConnection::view_navigation_load_finish(u64, URL::URL)
{
}

void HostConnection::view_install_backing_stores(u64 view_id, u64 page_id, Vector<i32> bitmap_ids, Vector<Gfx::SharedImage> backing_stores)
{
    if (auto* view = ViewHost::find(view_id))
        view->did_install_backing_stores(page_id, move(bitmap_ids), move(backing_stores));
    else if (!bitmap_ids.is_empty())
        async_release_backing_store(page_id, bitmap_ids[0]);
}

void HostConnection::view_add_backing_stores(u64 view_id, Vector<i32> bitmap_ids, Vector<Gfx::SharedImage> backing_stores)
{
    if (auto* view = ViewHost::find(view_id))
        view->did_add_backing_stores(move(bitmap_ids), move(backing_stores));
}

void HostConnection::view_retire_backing_stores(u64 view_id, Vector<i32> bitmap_ids)
{
    if (auto* view = ViewHost::find(view_id))
        view->did_retire_backing_stores(bitmap_ids);
}

void HostConnection::view_present_backing_store(u64 view_id, u64 page_id, i32 bitmap_id, Gfx::IntSize size, double device_pixel_ratio)
{
    if (auto* view = ViewHost::find(view_id))
        view->did_present_backing_store(page_id, bitmap_id, size, device_pixel_ratio);
    else
        async_release_backing_store(page_id, bitmap_id);
}

void HostConnection::view_accept_presented_backing_store(u64, i32, Gfx::IntRect)
{
}

void HostConnection::view_keep_front_backing_store_as_backup(u64 view_id)
{
    if (auto* view = ViewHost::find(view_id))
        view->did_keep_front_backing_store_as_backup();
}

void HostConnection::view_clear_backup_backing_store(u64 view_id)
{
    if (auto* view = ViewHost::find(view_id))
        view->did_clear_backup_backing_store();
}

void HostConnection::view_clear_backing_stores(u64 view_id)
{
    if (auto* view = ViewHost::find(view_id))
        view->did_clear_backing_stores();
}

void HostConnection::view_set_remote_layer(u64, Compositing::RemoteLayerHostHandle)
{
}

void HostConnection::view_did_present_frame_in_remote_layer(u64, Gfx::IntSize, double)
{
}

void HostConnection::view_did_take_frame_snapshot(u64, u64, Optional<Gfx::ShareableBitmap> snapshot)
{
}

void HostConnection::view_did_hold_synchronized_resize_frame(u64, u64)
{
}

void HostConnection::view_did_commit_synchronized_resize(u64, u64)
{
}

void HostConnection::view_finish_handling_key_event(u64, u64, Web::KeyEvent)
{
}

void HostConnection::view_finish_handling_mouse_event(u64, u64, Web::MouseEvent, Web::EventResult)
{
}

void HostConnection::view_finish_handling_drag_event(u64, u64, Web::DragEvent)
{
}

void HostConnection::view_release_input(u64, u64)
{
}

void HostConnection::view_state_changed(u64 view_id, Hub::ViewState state)
{
    if (auto* view = ViewHost::find(view_id))
        view->set_state(move(state));
}

void HostConnection::view_load_start(u64)
{
}

void HostConnection::view_load_finish(u64, URL::URL)
{
}

void HostConnection::view_activate_tab(u64)
{
}

void HostConnection::view_close(u64 view_id)
{
    if (auto* view = ViewHost::find(view_id))
        view->did_close_from_hub();
    if (on_view_closed)
        on_view_closed(view_id);
}

void HostConnection::view_discard(u64)
{
}

void HostConnection::view_link_hover(u64, URL::URL)
{
}

void HostConnection::view_link_unhover(u64)
{
}

void HostConnection::view_title_change(u64, Utf16String)
{
}

void HostConnection::view_url_change(u64, URL::URL)
{
}

void HostConnection::view_loading_state_change(u64, bool)
{
}

void HostConnection::view_top_level_navigation_commit(u64)
{
}

void HostConnection::view_browser_history_traversal_complete(u64)
{
}

void HostConnection::view_cursor_change(u64, Gfx::Cursor)
{
}

void HostConnection::view_input_method_state_change(u64)
{
}

void HostConnection::view_enter_tooltip_area(u64, ByteString)
{
}

void HostConnection::view_leave_tooltip_area(u64)
{
}

void HostConnection::view_content_blocking_change(u64, WebView::ContentBlockingSnapshot)
{
}

void HostConnection::view_request_alert(u64 view_id, Utf16String)
{
    // The host shows no dialogs in this milestone; an unanswered request
    // would hang the page, so every dialog is answered as dismissed.
    async_view_alert_closed(view_id);
}

void HostConnection::view_request_confirm(u64 view_id, Utf16String)
{
    async_view_confirm_closed(view_id, false);
}

void HostConnection::view_request_prompt(u64 view_id, Utf16String, Utf16String)
{
    async_view_prompt_closed(view_id, {});
}

void HostConnection::view_request_set_prompt_text(u64, Utf16String)
{
}

void HostConnection::view_before_browser_initiated_navigation(u64)
{
}

void HostConnection::view_request_accept_dialog(u64)
{
}

void HostConnection::view_request_dismiss_dialog(u64)
{
}

void HostConnection::view_request_website_issue_report(u64)
{
}

void HostConnection::view_request_screenshot(u64)
{
}

void HostConnection::view_accessibility_tree_received(u64, u64, WebView::EncodedAccessibilityTree)
{
}

void HostConnection::view_accessibility_tree_changed(u64, u64, u64, WebView::EncodedAccessibilityTreeDelta)
{
}

void HostConnection::view_accessibility_focus_changed(u64, i64)
{
}

void HostConnection::view_restore_window(u64)
{
}

void HostConnection::view_reposition_window(u64, Gfx::IntPoint)
{
}

void HostConnection::view_resize_window(u64, Gfx::IntSize)
{
}

void HostConnection::view_maximize_window(u64)
{
}

void HostConnection::view_minimize_window(u64)
{
}

void HostConnection::view_fullscreen_window(u64)
{
}

void HostConnection::view_exit_fullscreen_window(u64)
{
}

void HostConnection::view_request_color_picker(u64 view_id, Color)
{
    async_view_color_picker_update(view_id, {}, Web::HTML::ColorPickerUpdateState::Closed);
}

void HostConnection::view_cancel_permission_prompt(u64, WebView::PermissionPromptRequest)
{
}

void HostConnection::view_tab_indicator_change(u64, WebView::TabIndicator, bool)
{
}

void HostConnection::view_request_file_picker(u64 view_id, Web::HTML::FileFilter, Web::HTML::AllowMultipleFiles)
{
    async_view_file_picker_closed(view_id, {});
}

void HostConnection::view_show_validation_message(u64, Gfx::IntPoint, Utf16String)
{
}

void HostConnection::view_request_select_dropdown(u64 view_id, Gfx::IntPoint, i32, Vector<Web::HTML::SelectItem>)
{
    async_view_select_dropdown_closed(view_id, {});
}

void HostConnection::view_picture_in_picture_control_activated(u64, Compositing::PictureInPictureControl)
{
}

void HostConnection::view_find_in_page(u64, size_t, Optional<size_t> total_match_count)
{
}

void HostConnection::view_page_background_color_change(u64, Gfx::Color)
{
}

void HostConnection::view_screen_wake_lock_state_changed(u64, Web::ScreenWakeLockState)
{
}

void HostConnection::view_web_content_crashed(u64 view_id, WebView::ViewImplementation::WebContentCrashReason)
{
    if (auto* view = ViewHost::find(view_id))
        view->did_crash();
}

void HostConnection::view_crash_overlay_state_change(u64, bool)
{
}

void HostConnection::view_crash_report_saved(u64)
{
}

void HostConnection::view_performance_stats(u64, WebView::TabPerformanceStats)
{
}

void HostConnection::view_compositor_layers_change(u64, Compositing::CompositorLayersDescription)
{
}

}
