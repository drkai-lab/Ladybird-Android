/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

#include <AK/JsonObject.h>
#include <AndroidHost/ControlChannel.h>
#include <AndroidHost/FrameBridge.h>
#include <LibCore/System.h>

#include <fcntl.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

namespace AndroidHost {

FrameBridge::FrameBridge(ControlChannel& channel)
    : m_channel(channel)
{
}

FrameBridge::~FrameBridge()
{
    if (m_mapping)
        (void)::munmap(m_mapping, m_mapping_size);
    if (m_fd >= 0)
        (void)::close(m_fd);
}

ErrorOr<void> FrameBridge::recreate_slots(Gfx::IntSize size)
{
    if (m_mapping) {
        (void)::munmap(m_mapping, m_mapping_size);
        m_mapping = nullptr;
        m_mapping_size = 0;
    }
    if (m_fd >= 0) {
        (void)::close(m_fd);
        m_fd = -1;
    }

    // Slots are tightly packed RGBA8888 (publish_frame swaps the store's
    // BGRA into this order): stride is exactly the width in pixels.
    size_t stride = static_cast<size_t>(size.width()) * sizeof(u32);
    m_slot_bytes = stride * static_cast<size_t>(size.height());
    size_t total_size = m_slot_bytes * slot_count;

    m_fd = TRY(Core::System::anon_create(total_size, O_CLOEXEC, Core::System::AllowSealing::No));
    auto* mapping = ::mmap(nullptr, total_size, PROT_READ | PROT_WRITE, MAP_SHARED, m_fd, 0);
    if (mapping == MAP_FAILED) {
        auto error = Error::from_errno(errno);
        (void)::close(m_fd);
        m_fd = -1;
        return error;
    }
    m_mapping = static_cast<u8*>(mapping);
    m_mapping_size = total_size;
    m_slot_size = size;
    m_next_slot = 0;

    // The app mmaps this descriptor and reads the slots out of it. It is
    // sent again whenever the geometry changes and the buffer is recreated.
    JsonObject frames;
    frames.set("event"sv, "frames"sv);
    frames.set("slots"sv, slot_count);
    frames.set("w"sv, size.width());
    frames.set("h"sv, size.height());
    frames.set("stride"sv, static_cast<i64>(stride));
    m_channel.send_message_with_fd(frames, m_fd);
    return {};
}

void FrameBridge::publish_frame(Gfx::Bitmap const& bitmap, Gfx::IntSize size, double device_pixel_ratio)
{
    if (size.is_empty() || bitmap.size().is_empty())
        return;

    if (!m_warned_about_format && bitmap.format() != Gfx::BitmapFormat::BGRA8888 && bitmap.format() != Gfx::BitmapFormat::BGRx8888) {
        // The copy below assumes a BGRA/BGRx source. Anything else would
        // come out with the wrong channels entirely.
        warnln("AndroidHost: backing store bitmap format {} is not BGRA; colors will be wrong", static_cast<int>(bitmap.format()));
        m_warned_about_format = true;
    }

    if (size != m_slot_size) {
        if (auto result = recreate_slots(size); result.is_error()) {
            warnln("AndroidHost: could not create frame slots for {}: {}", size, result.error());
            return;
        }
    }

    int width = min(size.width(), bitmap.width());
    int height = min(size.height(), bitmap.height());
    size_t stride = static_cast<size_t>(m_slot_size.width()) * sizeof(u32);
    u8* slot = m_mapping + static_cast<size_t>(m_next_slot) * m_slot_bytes;
    // The store is BGRA in memory; the app reads the slots into an
    // ARGB_8888 bitmap, which comes out with red and blue exchanged
    // (verified on a phone: DuckDuckGo's red circle painted blue).
    // Swap the two channels here so the app sees RGBA order.
    for (int y = 0; y < height; ++y) {
        auto const* source = bitmap.scanline_u8(y);
        u8* destination = slot + static_cast<size_t>(y) * stride;
        for (int x = 0; x < width; ++x) {
            destination[0] = source[2];
            destination[1] = source[1];
            destination[2] = source[0];
            destination[3] = source[3];
            source += sizeof(u32);
            destination += sizeof(u32);
        }
    }

    JsonObject frame;
    frame.set("event"sv, "frame"sv);
    frame.set("seq"sv, static_cast<i64>(m_next_sequence++));
    frame.set("slot"sv, m_next_slot);
    frame.set("w"sv, size.width());
    frame.set("h"sv, size.height());
    frame.set("dpr"sv, device_pixel_ratio);
    m_channel.send_message(frame);

    m_next_slot = (m_next_slot + 1) % slot_count;
}

}
