// SPDX-License-Identifier: Apache-2.0
#pragma once

#include "arm64_dart_entry_index.h"

struct MamlIconUpdate {
    size_t proxyCall = 0;
    size_t clockCall = 0;
    uint32_t proxyBranch = 0;
    uint32_t clockBranch = 0;
    uint32_t timerLoad = 0;
    uint32_t clockFlagLoad = 0;
    size_t cover = 0;
    uint32_t replacement = 0;
    bool copiesWidgetFields = false;
    explicit operator bool() const { return proxyCall && clockCall && timerLoad && clockFlagLoad; }
};

MamlIconUpdate ResolveMamlIconUpdate(const Arm64DartEntryIndex& image);
void InstallMamlIconUpdate(const IconHighlightImage& image, MamlIconUpdate update);
