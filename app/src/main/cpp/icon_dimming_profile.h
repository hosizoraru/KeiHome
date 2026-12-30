// SPDX-License-Identifier: Apache-2.0
#pragma once

#include "arm64_dart_entry_index.h"

#include <stddef.h>
#include <stdint.h>

struct IconDimmingProfile {
    uint64_t color_tag;
    uint64_t filter_tag;
    uint64_t widget_tag;
    uint32_t color_space_pp;
    uint32_t blend_mode_pp;
    size_t shortcut_branch_at;
    size_t shortcut_disabled_resume;
    size_t shortcut_store_resume;
    size_t shortcut_return_resume;
    uint32_t shortcut_branch_expected;
    int32_t shortcut_this_slot;
    uint32_t shortcut_icon_field;
    size_t big_return_at;
    uint32_t big_return_expected;
    size_t folder_load_at;
    uint32_t folder_load_expected;
    int32_t folder_widget_slot;
    uint32_t icon_id_pp;
    size_t refresh_loop1_at;
    size_t refresh_loop1_body;
    size_t refresh_loop1_notify;
    size_t refresh_loop1_exit;
    size_t refresh_loop2_at;
    size_t refresh_loop2_body;
    size_t refresh_loop2_notify;
    size_t refresh_loop2_exit;
    uint32_t refresh_loop_expected;
    size_t label_color_store;
    size_t badge_text_store;
    size_t badge_background_store;
    size_t pair_return_at;
    size_t stacked_return_at;
    size_t asset_return_at;
    size_t refresh_loop_back_at;
    size_t refresh_phase1_done_at;
    uint32_t active_tags_ft;
    bool stateful_badge;
};

// Symbols/debugdata are test oracles only. Resolution reads executable code,
// verifies linked call targets, object allocation tags, and pool offsets.
bool ResolveIconDimming(const IconHighlightImage& image,
                        IconDimmingProfile* out,
                        const char** rejection = nullptr, const Arm64DartEntryIndex* index = nullptr);
