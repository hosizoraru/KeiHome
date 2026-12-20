// SPDX-License-Identifier: Apache-2.0
#pragma once

#include "arm64_dart_entry_index.h"

struct SearchCapsuleSites {
    size_t entry = 0;  // OverlayGetxController.startGlobalSearchByWindow + 0x00: stp x29, x30, [x15, #-0x10]!

    explicit operator bool() const {
        return entry != 0u;
    }
};

SearchCapsuleSites ResolveSearchCapsule(const Arm64DartEntryIndex& index,
                                        const char** why = nullptr);
bool InstallSearchCapsule(const IconHighlightImage& image, const SearchCapsuleSites& sites);
