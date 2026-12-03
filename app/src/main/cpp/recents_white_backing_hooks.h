// SPDX-License-Identifier: Apache-2.0
#pragma once

struct RecentsWhiteBackingProfile;
struct VerifiedDartImage;

bool IsRecentsWhiteBackingInstalled();
bool InstallRecentsWhiteBackingForVerifiedImage(
    const VerifiedDartImage& verified,
    const RecentsWhiteBackingProfile* pre_resolved = nullptr);
bool InstallRecentsWhiteBackingAtLibraryLoad(void* handle);
