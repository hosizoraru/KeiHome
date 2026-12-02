// SPDX-License-Identifier: Apache-2.0
#pragma once
#include "launcher_label_profile.h"
struct DockGlassRefreshProfile;
struct VerifiedDartImage;
// Preparation authenticates the pristine mapped image, before label hooks.
bool PrepareDockGlassAtLibraryLoad(void* handle);
bool PrepareDockGlassForVerifiedImage(const VerifiedDartImage& verified,
        const Arm64DartEntryIndex* index = nullptr, const LauncherLabelProfile* pristine_labels = nullptr,
        const DockGlassRefreshProfile* pristine_refresh = nullptr);
bool InstallPreparedDockGlass();
