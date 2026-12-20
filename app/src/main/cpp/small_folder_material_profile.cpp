// SPDX-License-Identifier: Apache-2.0
#include "small_folder_material.h"
#include "arm64_aot_analyzer.h"

using kh::arm64::DecodeBranch26;
using kh::arm64::ReadWord;

bool ResolveSmallFolderMaterial(const Arm64DartEntryIndex& image, SmallFolderMaterial* out) {
    if (!out) return false;
    *out = {};
    SmallFolderMaterial p{};
    size_t buildFind = 0, backgroundFind = 0;
    unsigned builds = 0, backgrounds = 0;
    image.VisitCandidates(true, [&](size_t entry, uint32_t first) {
        if (first != 0xa9bf79fd) return true;
        const auto word = [&](size_t delta) { return ReadWord(image, entry + delta); };
        const auto call = [&](size_t delta) { return DecodeBranch26(image, entry + delta); };
        // FolderBackgroundWidget.build splits on is1x1 before the DeviceConfig
        // lookup. The large-folder arm calls _itemType and isUseDefaultFolderIcon.
        if (word(48) == 0xb840b022 && word(56) == 0x372002a2 &&
                word(132) == 0x8b1c8021 && word(136) == 0x14000017 &&
                call(116) && call(116) == call(196) && call(208) &&
                word(216) == 0xaa0003e2 && word(224) == 0xaa0003e1 && call(236)) {
            const size_t getter = call(220);
            const auto get = [&](size_t delta) { return ReadWord(image, getter + delta); };
            // Item type 2 returns true for default icons, otherwise it returns
            // the launcher's own "use default 1x1 background" compressed bool.
            if (getter && get(0) == 0xf100085f && get(4) == 0x54000161 &&
                    (get(8) & 0xffe00fff) == 0xb8400023 && get(12) == 0x8b1c8063 &&
                    get(16) == 0x37200063 && get(20) == 0x910082c0 && get(24) == 0x14000005 &&
                    (get(28) & 0xffe0001f) == 0xd2800011 && get(32) == 0xb8716823 &&
                    get(36) == 0x8b1c8063 && get(40) == 0xaa0303e0 && get(44) == 0xd65f03c0 &&
                    word(128) == ((get(8) & ~0x3ffu) | 1u)) {
                ++builds;
                p.build = entry + 128;
                p.defaultIconLoad = word(128);
                p.folderField = (get(28) >> 5) & 0xffff;
                buildFind = call(116);
            }
        }
        // _build1x1Background has a color-only return and a second call to
        // the same color builder for the theme drawable's fallback.
        const bool classic1x1 =
                word(120) == 0x37200261 &&
                call(128) && call(128) == call(268) && call(180) && call(180) == call(320) &&
                word(192) == 0xd65f03c0 && call(204) && call(256) && call(340);
        const bool poco1x1 =
                word(120) == 0x37200281 &&
                call(128) && call(128) == call(272) && call(184) && call(184) == call(328) &&
                word(196) == 0xd65f03c0 && call(208) && call(260) &&
                call(392) == call(100) && call(412) && word(424) == 0xd65f03c0;
        if (word(12) == 0xaa0303e0 && word(40) == 0xf81e03a5 && word(108) == 0xaa0403e0 &&
                word(116) == 0x8b1c8021 && (classic1x1 || poco1x1)) {
            ++backgrounds;
            p.background = entry + 112;
            backgroundFind = call(100);
        }
        return builds <= 1 && backgrounds <= 1;
    });
    if (builds != 1 || backgrounds != 1 || buildFind != backgroundFind ||
            ReadWord(image, p.background) != p.defaultIconLoad) return false;
    *out = p;
    return true;
}
