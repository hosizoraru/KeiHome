// SPDX-License-Identifier: Apache-2.0
#pragma once
#include "arm64_dart_entry_index.h"

struct SmallFolderMaterial {
    size_t build = 0;
    size_t background = 0;
    uint32_t defaultIconLoad = 0;
    uint32_t folderField = 0;
};

bool ResolveSmallFolderMaterial(const Arm64DartEntryIndex& image, SmallFolderMaterial* out);
bool InstallSmallFolderMaterial(const IconHighlightImage& image, const SmallFolderMaterial& profile);
