// SPDX-License-Identifier: Apache-2.0
#include "transition_blur.h"
#include "arm64_aot_analyzer.h"

using kh::arm64::ReadWord;
using kh::arm64::DecodeBranch26;

// Match only the reload of progress immediately before a dedicated blur consumer.
// The other progress consumers (scale, screen opacity, gestures) must see the original.
TransitionBlurSites ResolveTransitionBlur(const Arm64DartEntryIndex& im) {
    TransitionBlurSites sites;
    unsigned folders = 0, drawers = 0, initial = 0, tagReaders = 0;
    uint32_t tagLayout = 0, initialLayout = 0;
    im.VisitCandidates(true, [&](size_t e, uint32_t first) {
        if (first != 0xa9bf79fd || ReadWord(im, e + 4) != 0xaa0f03fd) return true;
        const auto w = [&](size_t i) { return ReadWord(im, i); };
        const auto call = [&](size_t i) { return DecodeBranch26(im, i); };
        // MamlIconWidgetState.build reads the fallback tag from the same widget
        // layout as the initial visibility callback. Reject ambiguous or mixed layouts.
        const bool layoutA = w(e+0x44) == 0xb845b022 && w(e+0xb4) == 0xb8463041;
        const bool layoutB = w(e+0x44) == 0xb8457022 && w(e+0xb4) == 0xb845f041;
        if (w(e+8) == 0xd10141ef && (layoutA || layoutB) &&
            w(e+0x5c) == 0xb840b002 && w(e+0xb0) == 0xf81f03a4 &&
            w(e+0xb8) == 0x8b1c8021 &&
            w(e+0xbc) == 0x6b16003f && w(e+0xc0) == 0x54000241) {
            // The preceding pool load may occupy one or two instructions.
            for (size_t at = e+0x484; at <= e+0x488; at += 4) {
                if (w(at) != 0x540000a1 || w(at+4) != 0xb8423041 ||
                    w(at+8) != 0x8b1c8021 || w(at+12) != 0xaa0103e9 ||
                    w(at+16) != 0x14000002 || w(at+20) != 0xaa0103e9) continue;
                tagLayout = layoutB ? 2u : 1u;
                ++tagReaders;
            }
        }
        const uint32_t cbField = w(e+0x64);
        if (w(e+8) == 0xd100a1ef && w(e+12) == 0xf9400fa0 &&
            w(e+0x54) == 0xb840b022 && w(e+0x58) == 0x8b1c8042 &&
            (cbField == 0xb845b043 || cbField == 0xb8457043) && w(e+0x6c) == 0x37200163) {
            const size_t p = e+0xa4;
            const size_t t = call(p+8);
            if (t && call(p-32) == t && w(p-4) == 0xf90001f0 &&
                w(p) == 0x910082c2 && w(p+4) == 0xf9409364 && w(p+12) == 0xf85f83a2 &&
                w(t) == first && w(t+8) == 0xd100a1ef && w(t+12) == 0xf81f03a1 &&
                w(t+16) == 0xf81e83a2 && w(t+0x14c) == 0xaa0203e0 && w(t+0x158) == 0xb8007040) {
                sites.drawerIdle = p;
                initialLayout = cbField == 0xb8457043 ? 2u : 1u;
                ++initial;
            }
        }
        // Folder progress callback calls setScreenContentAlpha first, then
        // _setFolderClingBlur -> getStyleWithProgress, cached lists and Rx setter.
        if (w(e+8) == 0xd10081ef && w(e+12) == 0xf9400ba0) {
            const size_t p = e + 0x198;
            const size_t t = call(p+4);
            if (t && w(p) == 0xfc5e83a0 && w(p-4) == 0x8b1c8042 &&
                w(p-8) == 0xb8413002 && w(p-12) == 0x8b1c8021 && w(p-16) == 0xb840f001 &&
                w(p-20) == 0xf85f83a0 && call(p-24) == p+36 && w(p-28) == 0xfc407000 &&
                w(p+8) == 0xaa1603e0 && w(p+12) == 0xaa1d03ef &&
                w(p+16) == 0xa8c179fd && w(p+20) == 0xd65f03c0 &&
                w(t) == first && w(t+12) == 0xaa0103e0 && w(t+16) == 0xaa0203e3 &&
                w(t+24) == 0xb8423002 && w(t+28) == 0x8b1c8042 &&
                w(t+32) == 0x6b16005f && w(t+36) == 0x54000200 &&
                call(t+44) && call(t+60) == t+104 && call(t+80) && w(t+96) == 0xd65f03c0) {
                sites.folder = p;
                ++folders;
            }
        }
        // _driveControllerListener -> DrawerViewBlurController.updateProgress.
        // Do not touch the fallback branch, reset, appearance or completion callers.
        if (w(e+8) == 0xd10061ef && w(e+12) == 0xaa0103e0) {
            const size_t p = e + 0x13c;
            const size_t t = call(p+4);
            if (t && w(p) == 0xfc5f03a0 && w(p-4) == 0xaa0003e1 && call(p-8) &&
                w(p-12) == 0xf9402b64 && w(p-16) == 0xf90001f0 &&
                w(p+8) == 0xf85f83a1 && call(p+12) && w(p+16) == 0xaa1603e0 &&
                w(t) == first && w(t+8) == 0xd10061ef && w(t+20) == 0xa9460b41 &&
                w(t+56) == 0xfc007020 && call(t+68) && w(t+84) == 0xb841f003 &&
                w(t+192) == 0xaa1603e0 && w(t+208) == 0xf85f03a1 && call(t+212)) {
                sites.drawer = p;
                ++drawers;
            }
        }
        return true;
    });
    if (initial != 1 || tagReaders != 1 || tagLayout != initialLayout) sites.drawerIdle = 0;
    if (folders != 1) sites.folder = 0;
    if (drawers != 1) sites.drawer = 0;
    return sites;
}
