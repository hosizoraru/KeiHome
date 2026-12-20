// SPDX-License-Identifier: Apache-2.0
#pragma once

#include <stddef.h>
#include <stdint.h>

#include "icon_highlight_profile.h"

// Resolved sites inside com.miui.home's libapp_launcher.so
// (TaskStackChangeListenerInner::on_task_changed -> TopTaskTracker overwrite).
//
// Guards against HyperOS 4 sparse onTaskDescriptionChanged callbacks
// (top_activity_type == 0, base_pkg == None, base_intent_action == None)
// clobbering populated TopTaskTracker entries (especially the Home task),
// which otherwise causes GestureInputMonitorImpl::try_before_handle_down_event
// to report is_visible=false and break Desktop Home->Recents gestures.
struct TopTaskGuardProfile {
    size_t overwrite_site = 0u;      // ldr w8, [x20, #0x3c] before old_entry drop/memmove
    size_t unlock_drop_target = 0u;  // not_found tail: unlock RwLockWriteGuard + drop new_entry
    uint32_t expected_word = 0u;     // Exact original word at overwrite_site

    explicit operator bool() const {
        return overwrite_site != 0u && unlock_drop_target != 0u && expected_word != 0u;
    }
};

bool ResolveTopTaskGuard(const IconHighlightImage& image,
                         TopTaskGuardProfile* out,
                         const char** rejection = nullptr);

// Installs the atomic 4-byte branch detour into libapp_launcher.so.
// Safe to call on both Phone and Pad launchers; fails closed on unsupported builds.
void InstallTopTaskGuard();
