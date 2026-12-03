// SPDX-License-Identifier: Apache-2.0
#pragma once

#include "icon_highlight_profile.h"

#include <stddef.h>
#include <stdint.h>

class IndexedArm64Image;

struct RecentsWhiteBackingProfile {
    uintptr_t apply_style;
    uintptr_t recents_entry;
    uintptr_t recents_return;
    uintptr_t render_with_path_mask;
    uintptr_t init_async;
    uintptr_t patch;
    int32_t white_backing_slot;
    uint32_t expected[4];
};

constexpr size_t kRecentsWhiteBackingBridgeSize = 80;

// Bounded, read-only structural resolution across Phone and Pad Dart AOT
// images. Disables IconComposer's whiteBacking ONLY when entered directly from
// RecentsTaskLoader._getAndUpdateTaskIcon, preserving squircle masking for
// raw TaskDescription bitmaps and leaving every other applyStyle caller intact.
bool ResolveRecentsWhiteBacking(const IconHighlightImage& image,
                                RecentsWhiteBackingProfile* out,
                                const char** rejection = nullptr,
                                const IndexedArm64Image* index = nullptr);

// O(1) pre-publication check that the resolved call site and patch window in
// image still hold the exact expected instructions.
bool VerifyRecentsWhiteBackingTarget(const IconHighlightImage& image,
                                     const RecentsWhiteBackingProfile& profile);

// Builds private bridge bytes from kh_recents_white_backing_template without
// modifying target memory or allocating executable pages.
bool BuildRecentsWhiteBackingBridge(const RecentsWhiteBackingProfile& profile,
                                    const uint8_t* bridge_template, size_t size,
                                    uint8_t out[kRecentsWhiteBackingBridgeSize]);

// Exact 16-byte x16 absolute detour for [patch, patch + 16).
bool BuildRecentsWhiteBackingDetour(uintptr_t bridge, uint32_t out[4]);
