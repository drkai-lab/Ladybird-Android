/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

#pragma once

#include <AK/Types.h>
#include <LibGfx/Bitmap.h>
#include <LibGfx/Size.h>

namespace AndroidHost {

class ControlChannel;

// The shared frame buffers between the host and the app: one memfd holding
// three frame slots, created by the host and passed to the app over the
// control channel. A presented frame is copied into the next slot, and the
// app is told which slot holds it. A slot is only rewritten after two newer
// frames have been published, so the app may read a slot at its leisure;
// the backing-store release protocol never leaves the host.
class FrameBridge {
public:
    explicit FrameBridge(ControlChannel&);
    ~FrameBridge();

    // Copies the frame into the next slot and tells the app. The shared
    // buffer is recreated (and its descriptor sent again) whenever the
    // frame geometry changes. Pixels are taken from the bitmap row by row;
    // only the given size is published, which may be smaller than the
    // bitmap while a resize is in flight.
    void publish_frame(Gfx::Bitmap const&, Gfx::IntSize size, double device_pixel_ratio);

private:
    ErrorOr<void> recreate_slots(Gfx::IntSize);

    static constexpr int slot_count = 3;

    ControlChannel& m_channel;
    int m_fd { -1 };
    u8* m_mapping { nullptr };
    size_t m_mapping_size { 0 };
    Gfx::IntSize m_slot_size {};
    size_t m_slot_bytes { 0 };
    int m_next_slot { 0 };
    u64 m_next_sequence { 0 };
    bool m_warned_about_format { false };
};

}
