// SPDX-License-Identifier: Apache-2.0
#pragma once

#include "arm64_dart_entry_index.h"

struct MamlTickerIdleSites {
    size_t tickCall{}, paintExit{}, schedule{}, paintReturn{};
    size_t tickClosure{}, canvasClosure{}, markClosure{};
    uint32_t readyPoolOffset{}, renderCustomPaintCid{};

    explicit operator bool() const {
        return tickCall && paintExit && schedule && paintReturn && tickClosure &&
               canvasClosure && markClosure && readyPoolOffset && renderCustomPaintCid;
    }
};

MamlTickerIdleSites ResolveMamlTickerIdle(const Arm64DartEntryIndex& image);
void InstallMamlTickerIdle(const IconHighlightImage& image, MamlTickerIdleSites sites);
