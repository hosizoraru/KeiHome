// SPDX-License-Identifier: Apache-2.0
#include "small_folder_material.h"
#include "arm64_aot_analyzer.h"

using kh::arm64::DecodeBranch26;
using kh::arm64::ReadWord;

static bool MatchesScaleHelper(const Arm64DartEntryIndex& image, size_t scale,
                               size_t allocate, size_t transform) {
    return scale && allocate && transform && ReadWord(image, scale) == 0xa9bf79fd &&
           ReadWord(image, scale + 12) == 0xaa0103e2 &&
           DecodeBranch26(image, scale + 20) == allocate &&
           (ReadWord(image, scale + 36) & 0xffc003ff) == 0xfd400220 &&
           DecodeBranch26(image, scale + 48) == transform &&
           ReadWord(image, scale + 64) == 0xd65f03c0;
}

// POCO 1383 wraps only stock theme layers. Both arms call the same widget
// builder, and the scale helper repeats the allocation and transform calls.
static bool MatchesPocoScaling(const Arm64DartEntryIndex& image, size_t entry,
                               size_t find, const SmallFolderMaterial& p) {
    const auto word = [&](size_t pc) { return ReadWord(image, pc); };
    const auto call = [&](size_t pc) { return DecodeBranch26(image, pc); };
    const size_t scale = entry + 312, poco = scale + 68, theme = call(entry + 224);
    return p.folderField != 0 && word(entry + 204) == 0x36200120 &&
           call(entry + 200) == poco && call(entry + 296) == scale &&
           theme && theme == call(entry + 288) && word(entry + 236) == 0xd65f03c0 &&
           word(entry + 308) == 0xd65f03c0 &&
           word(theme) == 0xa9bf79fd && word(theme + 12) == 0xf81f83a2 &&
           call(theme + 76) && word(theme + 92) == 0xd65f03c0 &&
           word(poco) == 0xa9bf79fd && call(poco + 68) == find &&
           word(poco + 84) == ((p.defaultIconLoad & ~0x3ffu) | 0x22u) &&
           word(poco + 88) == 0x8b1c8042 && word(poco + 92) == 0x37200062 &&
           word(poco + 116) == 0xd65f03c0 &&
           MatchesScaleHelper(image, scale, call(entry + 240), call(entry + 268));
}

bool ResolveSmallFolderMaterial(const Arm64DartEntryIndex& image, SmallFolderMaterial* out) {
    if (!out) return false;
    *out = {};
    SmallFolderMaterial p{};
    size_t buildFind = 0, backgroundFind = 0;
    unsigned builds = 0, backgrounds = 0;
    struct PocoShortCandidate { size_t entry; size_t find; };
    PocoShortCandidate pocoShort[8]{};
    unsigned pocoShortCount = 0;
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
                call(392) == call(100) &&
                ((call(412) && word(424) == 0xd65f03c0) ||
                 // Inline POCO scaling: both arms build the same theme widget.
                 (word(396) == 0x14000002 && word(400) == 0xaa0103e0 &&
                  (word(404) & 0xffe0001f) == 0xd2800011 && word(408) == 0xb8716801 &&
                  word(412) == 0x8b1c8021 && word(416) == 0x36200121 &&
                  call(436) && word(448) == 0xd65f03c0 &&
                  call(500) == call(436) && word(504) == 0xaa0003e1 &&
                  word(520) == 0xd65f03c0 &&
                  MatchesScaleHelper(image, call(508), call(452), call(480))));
        // Check short POCO delegates against build's DeviceConfig lookup after the scan.
        const bool shortPoco =
                word(12) == 0xaa0303e0 && word(40) == 0xf81e03a5 &&
                word(104) == 0xf85f83a1 && word(108) == 0xf85e03a2 &&
                call(100) && call(164) && call(176) &&
                ((call(112) == entry + 264 && call(228) && call(248) && word(260) == 0xd65f03c0) ||
                 (call(112) == entry + 500 && call(192)));
        if (shortPoco) {
            if (pocoShortCount < 8) pocoShort[pocoShortCount] = {entry, call(100)};
            ++pocoShortCount;
        } else if (word(12) == 0xaa0303e0 && word(40) == 0xf81e03a5 && word(108) == 0xaa0403e0 &&
                word(116) == 0x8b1c8021 && (classic1x1 || poco1x1)) {
            ++backgrounds;
            p.background = entry + 112;
            backgroundFind = call(100);
        }
        return builds <= 1 && backgrounds <= 1;
    });
    if (builds == 1 && backgrounds == 0 && p.build && pocoShortCount > 0 && pocoShortCount <= 8) {
        unsigned matchedShort = 0;
        for (unsigned i = 0; i < pocoShortCount; ++i) {
            const size_t entry = pocoShort[i].entry;
            const size_t delegate = DecodeBranch26(image, entry + 112);
            const bool scaled = delegate == entry + 500;
            if (pocoShort[i].find != buildFind) continue;
            const uint32_t fieldMov = ReadWord(image, delegate + 76);
            if (ReadWord(image, delegate) != 0xa9bf79fd ||
                    DecodeBranch26(image, delegate + 72) != buildFind ||
                    (fieldMov & 0xffe0001f) != 0xd2800011 ||
                    ReadWord(image, delegate + 80) != 0xb8716801 ||
                    ReadWord(image, delegate + 84) != 0x8b1c8021) continue;
            const uint32_t resourceField = (fieldMov >> 5) & 0xffffu;
            const uint32_t defaultIconField = (p.defaultIconLoad >> 12) & 0x1ffu;
            // _getResourceName inspects a separate resource flag, never defaultIconLoad.
            if (scaled && (ReadWord(image, delegate + 4) != 0xaa0f03fd ||
                    ReadWord(image, delegate + 8) != 0xd10041ef ||
                    ReadWord(image, delegate + 12) != 0xf81f83a2 ||
                    resourceField == defaultIconField ||
                    ReadWord(image, delegate + 88) != 0x37200441 ||
                    ReadWord(image, delegate + 264) != 0xd65f03c0 ||
                    !MatchesPocoScaling(image, entry, buildFind, p))) continue;
            const size_t bgSize = scaled ? 312u : 264u;
            bool hasDefaultLoad = false;
            for (size_t off = 0; off < bgSize && !hasDefaultLoad; off += 4)
                hasDefaultLoad = ReadWord(image, entry + off) == p.defaultIconLoad;
            for (size_t off = 0; off < 268u && !hasDefaultLoad; off += 4)
                hasDefaultLoad = ReadWord(image, delegate + off) == p.defaultIconLoad;
            if (hasDefaultLoad) continue;
            ++matchedShort;
            p.background = 0;
            backgroundFind = buildFind;
        }
        backgrounds = matchedShort;
    }
    if (!p.build || builds != 1 || backgrounds != 1 || buildFind != backgroundFind ||
            (p.background && ReadWord(image, p.background) != p.defaultIconLoad)) return false;
    *out = p;
    return true;
}
