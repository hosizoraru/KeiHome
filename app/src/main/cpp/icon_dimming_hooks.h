// SPDX-License-Identifier: Apache-2.0
#pragma once
#include "icon_dimming_profile.h"

struct VerifiedDartImage;

bool InstallIconDimmingForVerifiedImage(const VerifiedDartImage& verified,
        const IconDimmingProfile* pristine = nullptr);
