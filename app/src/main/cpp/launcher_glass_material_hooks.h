// SPDX-License-Identifier: Apache-2.0
#pragma once
#include "launcher_label_profile.h"
struct DockGlassRefreshProfile;
struct VerifiedDartImage;
// Resolve pristine code before the existing label/Dock installations.
bool PrepareLauncherGlassMaterialAtLibraryLoad(void* handle);
bool PrepareLauncherGlassMaterialForVerifiedImage(const VerifiedDartImage& verified,
        const Arm64DartEntryIndex* index = nullptr, const LauncherLabelProfile* pristine_labels = nullptr,
        const DockGlassRefreshProfile* pristine_refresh = nullptr,
        bool include_search_capsule = true);
bool InstallPreparedLauncherGlassMaterial();
bool IsLauncherGlassInstalled();
