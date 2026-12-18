// SPDX-License-Identifier: Apache-2.0
#include "launcher_glass_material_hooks.h"
#include "launcher_glass_material_bridge.h"
#include "launcher_glass_material_profile.h"
#include "launcher_glass_patch.h"
#include "launcher_glass_policy.h"
#include "lsposed_hook_backend.h"
#include "verified_elf_image.h"
#include <android/log.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

namespace {
uint32_t gPhase = 0;
VerifiedDartImage gImage{};
LauncherGlassMaterialProfile gProfile{};
LauncherGlassMaterialChooseSites gExtra{};
bool Reject(const char* why) {
    __atomic_store_n(&gPhase, 4u, __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_WARN, "KeiHomeGlass", "Material policy inactive: %s",
            why ? why : "source proof");
    return false;
}
uint32_t ReadWord(size_t relative) {
    uint32_t word;
    memcpy(&word, reinterpret_cast<const void*>(gImage.base + relative), 4);
    return word;
}
size_t Offset(const uint8_t* entry) {
    return size_t(entry - kh_glass_material_begin);
}
}
bool IsLauncherGlassInstalled() {
    return __atomic_load_n(&gPhase, __ATOMIC_ACQUIRE) == 3u &&
            __atomic_load_n(&kh_launcher_glass_installed, __ATOMIC_ACQUIRE) == 1u;
}
bool PrepareLauncherGlassMaterialForVerifiedImage(const VerifiedDartImage& verified,
        const Arm64DartEntryIndex* index, const LauncherLabelProfile* pristine_labels,
        const DockGlassRefreshProfile* pristine_refresh, bool include_search_capsule) {
    uint32_t expected = 0;
    if (!__atomic_compare_exchange_n(&gPhase, &expected, 1u, false,
            __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) return expected == 2u || expected == 3u;
    if (!verified.valid) return Reject("Dart instructions identity");
    gImage = verified;
    const IconHighlightImage image = verified.HighlightView();
    LauncherLabelProfile labels{};
    const char* why = nullptr;
    if (pristine_labels) labels = *pristine_labels;
    else if (!ResolveLauncherLabelState(image, &labels, &why, index)) return Reject(why);
    if (!ResolveLauncherGlassMaterial(image, labels, &gProfile, &why, pristine_refresh, index))
        return Reject(why);
    gExtra = {};
    if (include_search_capsule &&
            !ResolveLauncherGlassSearchCapsule(image, gProfile, &gExtra, &why))
        return Reject(why);
    __atomic_store_n(&gPhase, 2u, __ATOMIC_RELEASE);
    return true;
}
bool PrepareLauncherGlassMaterialAtLibraryLoad(void* handle) {
    VerifiedDartImage verified{};
    if (!BuildVerifiedDartImage(handle, &verified, /*compute_sha256=*/false))
        return Reject("Dart instructions identity");
    return PrepareLauncherGlassMaterialForVerifiedImage(verified);
}
bool InstallPreparedLauncherGlassMaterial() {
    uint32_t expected = 2u;
    if (!__atomic_compare_exchange_n(&gPhase, &expected, 5u, false,
            __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) return IsLauncherGlassInstalled();
    const auto& p = gProfile;
    struct Choice {
        size_t branch;
        uint32_t word;
        size_t lightScheme, darkScheme;
        uint64_t policyShift;
    };
    Choice choices[2 + kLauncherGlassMaterialExtraChooseCapacity]{};
    choices[0] = {p.branch, p.branchWord, p.darkTarget, p.lightTarget, 0u};
    const size_t dockCount = p.sharedBranch ? 2 : 1;
    if (p.sharedBranch) choices[1] = {p.sharedBranch, p.sharedBranchWord,
        p.sharedBranch + 4, p.sharedLightTarget, 0u};
    const size_t count = dockCount + gExtra.count;
    if (count > 2 + kLauncherGlassMaterialExtraChooseCapacity)
        return Reject("native material scope capacity");
    for (size_t i = 0; i < gExtra.count; ++i) {
        const auto& site = gExtra.sites[i];
        if (!site.lightSchemeTarget || !site.darkSchemeTarget)
            return Reject("native material scheme polarity");
        uint64_t shift;
        switch (site.kind) {
            case kLauncherGlassMaterialSearchCapsule: shift = 2u; break;
            case kLauncherGlassMaterialFolder:
            case kLauncherGlassMaterialFolderDefaultColors: shift = 0u; break;
            default: return Reject("native material policy role");
        }
        choices[i + dockCount] = {site.branch, site.word,
            site.lightSchemeTarget, site.darkSchemeTarget, shift};
    }
    const size_t length = size_t(kh_glass_material_end - kh_glass_material_begin);
    const long page = sysconf(_SC_PAGESIZE);
    if (page <= 0 || !length || (length & 7u) || length > size_t(page))
        return Reject("material template ABI");
    uintptr_t sites[4 + kLauncherGlassMaterialExtraChooseCapacity]{};
    for (size_t i = 0; i < count; ++i) sites[i] = gImage.base + choices[i].branch;
    sites[count] = gImage.base + p.returnPc;
    size_t siteCount = count + 1;
    const size_t bytes = (length * count + size_t(page) - 1u) & ~(size_t(page) - 1u);
    auto* arena = static_cast<uint8_t*>(AllocateLauncherGlassCode(sites, siteCount, bytes));
    if (!arena) return Reject("near executable space");
    const auto fail = [&](const char* why) {
        munmap(arena, bytes);
        return Reject(why);
    };
    uint32_t entryBranches[2 + kLauncherGlassMaterialExtraChooseCapacity]{};
    const auto local = int64_t(Offset(kh_glass_material_taken)) -
                       int64_t(Offset(kh_glass_material_original));
    LauncherGlassMaterialConfig config{
        reinterpret_cast<uintptr_t>(&kh_launcher_glass_installed),
        reinterpret_cast<uintptr_t>(&kh_launcher_glass_control),
        reinterpret_cast<uintptr_t>(&kh_glass_material_revision),
        reinterpret_cast<uintptr_t>(&kh_glass_material_notified),
        p.controllerSlot, uint64_t(p.wallpaperRxField), p.rxSubjectField, p.rxValueField,
        p.observerSlot, gImage.base + p.refreshEntry, gImage.base + p.returnPc,
        p.nativeTrueOffset, p.nativeFalseOffset,
        p.subjectListenersField, p.subjectBusyField, p.subjectListenerLengthField, 0u};
    for (size_t i = 0; i < count; ++i) {
        const auto& choice = choices[i];
        const bool testBit = (choice.word & 0x7e000000u) == 0x36000000u;
        const bool condition = (choice.word & 0xff000010u) == 0x54000000u;
        const bool compareZero = (choice.word & 0x7e000000u) == 0x34000000u;
        if (!testBit && !condition && !compareZero)
            return fail("native material conditional");
        const unsigned immediateBits = testBit ? 14u : 19u;
        const uint32_t immediateMask = (1u << immediateBits) - 1u;
        const int64_t limit = int64_t{1} << (immediateBits + 1u);
        if ((local & 3) || local < -limit || local >= limit)
            return fail("native conditional relocation");
        auto* code = arena + length * i;
        memcpy(code, kh_glass_material_begin, length);
        const auto patch = [&](const uint8_t* at, uint32_t word) {
            memcpy(code + Offset(at), &word, 4);
        };
        const auto jump = [&](const uint8_t* at, size_t native) {
            uint32_t word;
            if (!LauncherGlassBranch(reinterpret_cast<uintptr_t>(code + Offset(at)),
                    gImage.base + native, &word)) return false;
            patch(at, word);
            return true;
        };
        int64_t taken = int64_t((choice.word >> 5u) & immediateMask);
        if (taken & (1u << (immediateBits - 1u))) taken -= int64_t{1} << immediateBits;
        const size_t nativeTaken = size_t(int64_t(choice.branch) + taken * 4);
        patch(kh_glass_material_original, (choice.word & ~(immediateMask << 5u)) |
                ((uint32_t(local / 4) & immediateMask) << 5u));
        patch(kh_glass_material_event_original, p.replayWord);
        if (!jump(kh_glass_material_light, choice.lightScheme) ||
                !jump(kh_glass_material_dark, choice.darkScheme) ||
                !jump(kh_glass_material_taken, nativeTaken) ||
                !jump(kh_glass_material_fall, choice.branch + 4) ||
                !jump(kh_glass_material_event_resume, p.resume))
            return fail("native continuations");
        config.policyShift = choice.policyShift;
        memcpy(code + Offset(kh_glass_material_config), &config, sizeof(config));
        if (!LauncherGlassBranch(sites[i], reinterpret_cast<uintptr_t>(
                code + Offset(kh_glass_material_choose)), &entryBranches[i]) ||
                ReadWord(choice.branch) != choice.word)
            return fail("live native conditional");
    }
    uint32_t refresh;
    if (!LauncherGlassBranch(sites[count], reinterpret_cast<uintptr_t>(
            arena + Offset(kh_glass_material_refresh)), &refresh) ||
            ReadWord(p.returnPc) != p.replayWord || !SealLauncherGlassCode(arena, bytes))
        return fail("live checkpoint/RX publication");
    // Before installed=1 every leaf replays native. A partial publication must
    // retain its reachable RX arena; no live code is unmapped or rolled back.
    if (PatchArm64Instruction(reinterpret_cast<void*>(sites[count]), p.replayWord, refresh))
        return Reject("native material checkpoint");
    for (size_t i = 0; i < count; ++i) {
        if (PatchArm64Instruction(reinterpret_cast<void*>(sites[i]),
                choices[i].word, entryBranches[i]))
            return Reject("native material branch");
    }
    __atomic_store_n(&kh_launcher_search_glass_installed,
            uint32_t{(gExtra.admittedMask & kLauncherGlassMaterialSearchCapsule) != 0u},
            __ATOMIC_RELAXED);
    __atomic_store_n(&kh_launcher_glass_installed, 1u, __ATOMIC_RELEASE);
    __atomic_store_n(&gPhase, 3u, __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_INFO, "KeiHomeGlass",
            "Native material installed: sites=%zu extraScopes=%u ambiguous=%u",
            count, gExtra.admittedMask, gExtra.ambiguousMask);
    return true;
}
