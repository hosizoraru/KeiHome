// SPDX-License-Identifier: Apache-2.0
#pragma once
#include "arm64_dart_entry_index.h"
struct VerifiedDartImage;
bool InstallLauncherLabelsAtLibraryLoad(void* handle);
bool InstallLauncherLabelsForVerifiedImage(const VerifiedDartImage& verified,
        const Arm64DartEntryIndex* index = nullptr);
