// SPDX-License-Identifier: Apache-2.0
#include "monet_hooks.h"
#include "lsposed_hook_backend.h"
#include "launcher_glass_patch.h"
#include "monet_image_recovery.h"
#include "monet_policy_server.h"
#include "monet_tint_profile.h"
#include "selection_profile.h"
#include "icon_highlight_hooks.h"
#include "small_folder_material.h"
#include "transition_blur.h"
#include "carousel_idle.h"
#include "maml_ticker_idle.h"
#include "maml_icon_update.h"
#include "icon_dimming_hooks.h"
#include "recents_white_backing_hooks.h"
#include "recents_white_backing_profile.h"
#include "launcher_label_hooks.h"
#include "launcher_glass_material_hooks.h"
#include "dock_glass_hooks.h"
#include "dock_glass_refresh.h"
#include "pad_dock.h"
#include "pad_recents.h"
#include "small_folder_scale.h"
#include "drawer_background.h"
#include "maml_hd_scale.h"
#include "search_capsule.h"
#include "launcher_form_factor.h"
#include "verified_elf_image.h"

#include <android/log.h>
#include <atomic>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

extern "C" {
extern uint64_t kh_monet_tint_notified;
extern uint64_t kh_monet_tint_emitted;
extern const uint8_t kh_monet_cache_start[], kh_monet_cache_refresh[],
                     kh_monet_cache_skip[], kh_monet_cache_clear_entry[],
                     kh_monet_cache_clear_next[], kh_monet_cache_get_entry[],
                     kh_monet_cache_get_next[], kh_monet_cache_rx_entry[],
                     kh_monet_cache_rx_same[], kh_monet_cache_rx_emit[],
                     kh_monet_cache_ever_entry[], kh_monet_cache_ever_stock[],
                     kh_monet_cache_ever_reload[], kh_monet_cache_data[],
                     kh_monet_cache_end[];
void* kh_tint_original = nullptr;
void* kh_filter_equals_original = nullptr;
void* kh_monet_enabled_equals_original = nullptr;
void* kh_selection_original = nullptr;
}

namespace {
uint32_t g_install_state = 0;

bool InstallCacheBranches(const MonetTintProfile& tint) {
    if (!tint.cache_branch || !tint.cache_clear_entry || !tint.cache_get_entry ||
        !tint.color_setter_branch || !tint.color_setter_caller ||
        !tint.ever_call || !tint.ever_call_expected ||
        !tint.ever_compose_entry || !tint.ever_load_entry) {
        return false;
    }
    const long raw_page = sysconf(_SC_PAGESIZE);
    if (raw_page < 4096 || (raw_page & (raw_page - 1)) != 0) return false;
    const auto page = static_cast<size_t>(raw_page);
    const uintptr_t start = reinterpret_cast<uintptr_t>(kh_monet_cache_start);
    const size_t bytes = reinterpret_cast<uintptr_t>(kh_monet_cache_end) - start;
    const size_t refresh = reinterpret_cast<uintptr_t>(kh_monet_cache_refresh) - start;
    const size_t skip = reinterpret_cast<uintptr_t>(kh_monet_cache_skip) - start;
    const size_t clear_entry = reinterpret_cast<uintptr_t>(kh_monet_cache_clear_entry) - start;
    const size_t clear_next = reinterpret_cast<uintptr_t>(kh_monet_cache_clear_next) - start;
    const size_t get_entry = reinterpret_cast<uintptr_t>(kh_monet_cache_get_entry) - start;
    const size_t get_next = reinterpret_cast<uintptr_t>(kh_monet_cache_get_next) - start;
    const size_t rx_entry = reinterpret_cast<uintptr_t>(kh_monet_cache_rx_entry) - start;
    const size_t rx_same = reinterpret_cast<uintptr_t>(kh_monet_cache_rx_same) - start;
    const size_t rx_emit = reinterpret_cast<uintptr_t>(kh_monet_cache_rx_emit) - start;
    const size_t ever_entry = reinterpret_cast<uintptr_t>(kh_monet_cache_ever_entry) - start;
    const size_t ever_stock = reinterpret_cast<uintptr_t>(kh_monet_cache_ever_stock) - start;
    const size_t ever_reload = reinterpret_cast<uintptr_t>(kh_monet_cache_ever_reload) - start;
    const size_t data = reinterpret_cast<uintptr_t>(kh_monet_cache_data) - start;
    if (bytes > page || data > bytes || bytes - data != 40 ||
        !(refresh < skip && skip < clear_entry && clear_entry < clear_next &&
          clear_next < get_entry && get_entry < get_next && get_next < rx_entry &&
          rx_entry < rx_same && rx_same < rx_emit && rx_emit < ever_entry &&
          ever_entry < ever_stock && ever_stock < ever_reload && ever_reload < data)) {
        return false;
    }
    const uintptr_t sites[5] = {
        tint.cache_branch,
        tint.cache_clear_entry,
        tint.cache_get_entry,
        tint.color_setter_branch,
        tint.ever_call,
    };
    const uintptr_t near_anchors[7] = {
        sites[0], sites[1], sites[2], sites[3], sites[4],
        tint.ever_compose_entry, tint.ever_load_entry,
    };
    auto* code = static_cast<uint8_t*>(AllocateLauncherGlassCode(near_anchors, 7, page));
    if (!code) return false;
    memcpy(code, kh_monet_cache_start, bytes);
    const uintptr_t base = reinterpret_cast<uintptr_t>(code);
    const uint64_t tail[5] = {
        reinterpret_cast<uintptr_t>(&kh_monet_tint_revision),
        reinterpret_cast<uintptr_t>(&kh_monet_tint_notified),
        reinterpret_cast<uintptr_t>(&kh_monet_tint_emitted),
        static_cast<uint64_t>(tint.color_setter_caller),
        reinterpret_cast<uintptr_t>(&kh_monet_tint_ever_enabled),
    };
    memcpy(code + data, tail, sizeof(tail));
    uint32_t replacements[5]{};
    const uint32_t expected[5] = {
        0x540002e0u, 0xa9bf79fdu, 0xa9bf79fdu, 0x37200120u, tint.ever_call_expected,
    };
    bool linked =
        LauncherGlassBranch(sites[0], base, &replacements[0]) &&
        LauncherGlassBranch(sites[1], base + clear_entry, &replacements[1]) &&
        LauncherGlassBranch(sites[2], base + get_entry, &replacements[2]) &&
        LauncherGlassBranch(sites[3], base + rx_entry, &replacements[3]) &&
        LauncherGlassBranch(sites[4], base + ever_entry, &replacements[4]) &&
        LauncherGlassBranch(base + refresh, sites[0] + 4, reinterpret_cast<uint32_t*>(code + refresh)) &&
        LauncherGlassBranch(base + skip, sites[0] + 0x5c, reinterpret_cast<uint32_t*>(code + skip)) &&
        LauncherGlassBranch(base + clear_next, sites[1] + 4, reinterpret_cast<uint32_t*>(code + clear_next)) &&
        LauncherGlassBranch(base + get_next, sites[2] + 4, reinterpret_cast<uint32_t*>(code + get_next)) &&
        LauncherGlassBranch(base + rx_same, sites[3] + 4, reinterpret_cast<uint32_t*>(code + rx_same)) &&
        LauncherGlassBranch(base + rx_emit, sites[3] + 0x24, reinterpret_cast<uint32_t*>(code + rx_emit)) &&
        LauncherGlassBranch(base + ever_stock, tint.ever_compose_entry,
                            reinterpret_cast<uint32_t*>(code + ever_stock)) &&
        LauncherGlassBranch(base + ever_reload, tint.ever_load_entry,
                            reinterpret_cast<uint32_t*>(code + ever_reload));
    // Site 4 replaces a BL; keep link bit set so x30 = ever_call + 4 (real stack map).
    replacements[4] |= 0x80000000u;
    linked = linked && SealLauncherGlassCode(code, page);
    if (!linked) {
        munmap(code, page);
        return false;
    }
    // Keep the sealed RX page mapped even if batch patching fails mid-page so
    // any already-written site never branches into unmapped memory.
    return PatchArm64InstructionsBatch(sites, expected, replacements, 5) == kHookSuccess;
}

bool Reject(const char* reason) {
    __atomic_store_n(&g_install_state, 3u, __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_WARN, "KeiHomeMonet", "Two-tone hooks inactive: %s", reason);
    return false;
}
} // namespace

bool ResolveLoadedMonochromeGate(void* handle, MonochromeGatePatch* out,
                                const char** rejection) {
    VerifiedDartImage image{};
    if (!BuildVerifiedDartImage(handle, &image, /*compute_sha256=*/false)) {
        if (rejection) *rejection = "missing gate snapshot anchor or mapped ranges";
        return false;
    }
    MonochromeGateExecutableRange ranges[16];
    size_t count = 0;
    for (size_t i = 0; i < image.count; ++i) {
        const auto& r = image.relative_ranges[i];
        if (r.executable) ranges[count++] = {r.begin, r.end};
    }
    return ResolveMonochromeGate({reinterpret_cast<const uint8_t*>(image.base), image.span,
        ranges, count}, out, rejection);
}

static bool InstallMonetFeatureForVerifiedImage(const VerifiedDartImage& image) {
    uint32_t expected = 0;
    if (!__atomic_compare_exchange_n(&g_install_state, &expected, 1u, false,
            __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) return expected == 2;
    if (!image.valid || !image.snapshot_instructions || !image.snapshot_build_id) {
        return Reject("missing live snapshot anchors");
    }
    if (!image.has_sha256) {
        return Reject("backing library identity unavailable");
    }
    MonetTintProfile tint{};
    MonetSelectionProfile selection{};
    const char* failure = nullptr;
    if (!ResolveMonetTintProfile({image.base, image.snapshot_instructions,
            image.snapshot_build_id, image.absolute_tint_ranges, image.count, image.sha256},
            &tint, &failure)) return Reject(failure ? failure : "tint ABI");
    if (!ResolveMonetSelection({image.base, image.absolute_selection_ranges, image.count},
            &selection, &failure)) return Reject(failure ? failure : "selection ABI");
    if (tint.cache_branch && !InstallCacheBranches(tint))
        return Reject("tint cache branch");
    if (!PublishMonetSelectionProfile(selection, image.sha256)) return Reject("selection identity");
    PublishMonetTintCallers(tint);
    // Called only by the framework's first libapp load notification. No Dart
    // isolate is running this newly loaded image yet. All trampolines are set
    // before the socket can publish a policy; partial installation stays inert.
    if (InstallInlineHook(tint.tint_entry, reinterpret_cast<void*>(kh_monet_tint_bridge),
            &kh_tint_original) != kHookSuccess ||
        InstallInlineHook(tint.filter_equals_entry, reinterpret_cast<void*>(kh_monet_filter_equals_bridge),
            &kh_filter_equals_original) != kHookSuccess ||
        InstallInlineHook(selection.entry, reinterpret_cast<void*>(kh_monet_selection_bridge),
            &kh_selection_original) != kHookSuccess ||
        InstallInlineHook(tint.enabled_equals_entry, reinterpret_cast<void*>(kh_monet_enabled_equals_bridge),
            &kh_monet_enabled_equals_original) != kHookSuccess) return Reject("framework hook installation");
    // Process-lifetime capability, not transport liveness. A resolver or partial
    // hook failure cannot advertise Monet; later socket failure cannot undo
    // hooks that are already installed. The server independently gates flags 0/1.
    __atomic_store_n(&kh_monet_installed, 1u, __ATOMIC_RELEASE);
    __atomic_store_n(&g_install_state, 2u, __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_INFO, "KeiHomeMonet",
            "Two-tone native profile ready: dynamic tint=%p selection=%p "
            "filter_pool=0x%zx controller_slot=0x%zx cids=%u/%u/%u",
            tint.tint_entry, selection.entry, size_t(tint.filter_pool_offset),
            size_t(tint.controller_field_offset), tint.controller_cid, tint.rx_int_cid, tint.rx_bool_cid);
    InstallMonetImageRecoveryAtLibraryLoad({image.base, image.absolute_selection_ranges, image.count});
    return true;
}

std::atomic<int> g_shared_discovery_attempted{0};

bool InstallMonetHooksAtLibraryLoad(void* handle) {
    const bool tablet = IsTabletLauncherDevice();
    VerifiedDartImage verified{};
    BuildVerifiedDartImage(handle, &verified, /*compute_sha256=*/true);
    bool glass_ready = false, dock_ready = false, labels = false;
    IconDimmingProfile dimming{};
    bool dimming_ready = false;
    RecentsWhiteBackingProfile recents_wb{};
    bool recents_wb_ready = false;
    IconHighlightProfile highlight_profile{};
    bool highlight_ready = false;
    SmallFolderMaterial folder{};
    TransitionBlurSites blur{};
    CarouselIdleSites carousel{};
    MamlTickerIdleSites mamlTickerIdle{};
    MamlIconUpdate iconUpdate{};
    PadDockSites pad_dock{};
    PadDockRecentMaxSites tablet_recent{};
    PadRecentsSites pad_recents{};
    SmallFolderScaleSites small_folder_scale{};
    DrawerBackgroundSites drawer_bg{};
    MamlHdScaleSites maml_hd_scale{};
    SearchCapsuleSites search_capsule{};
    const bool first_discovery =
            verified.valid && g_shared_discovery_attempted.exchange(1, std::memory_order_acq_rel) == 0;
    if (first_discovery) {
        const auto image = verified.HighlightView();
        const Arm64DartEntryIndex index(image);
        ResolveSmallFolderMaterial(index, &folder);
        blur = ResolveTransitionBlur(index);
        carousel = ResolveCarouselIdle(index);
        mamlTickerIdle = ResolveMamlTickerIdle(index);
        iconUpdate = ResolveMamlIconUpdate(index);
        small_folder_scale = ResolveSmallFolderScale(index);
        drawer_bg = ResolveDrawerBackground(index);
        maml_hd_scale = ResolveMamlHdScale(index);
        search_capsule = ResolveSearchCapsule(index);
        LauncherLabelProfile state{};
        DockGlassRefreshProfile refresh{};
        const char* why = nullptr;
        if (ResolveLauncherLabelState(image, &state, &why, &index) &&
                ResolveDockGlassRefresh(image, state, &refresh, &why, &index)) {
            // Unified HyperOS 4 Pad builds share _DockGlassWidgetState (floating Dock glass)
            // while keeping a native Pad Hotseat and no floating phone Search capsule.
            glass_ready = PrepareLauncherGlassMaterialForVerifiedImage(
                    verified, &index, &state, &refresh, /*include_search_capsule=*/!tablet);
            if (!tablet) {
                dock_ready = PrepareDockGlassForVerifiedImage(verified, &index, &state, &refresh);
            }
        } else {
            __android_log_print(ANDROID_LOG_WARN, "KeiHomeGlass", "Shared Dock/material proof: %s",
                    why ? why : "incomplete image");
        }
        dimming_ready = ResolveIconDimming(image, &dimming, &why, &index);
        const char* recents_why = nullptr;
        recents_wb_ready = ResolveRecentsWhiteBacking(image, &recents_wb, &recents_why, &index);
        if (!recents_wb_ready) {
            __android_log_print(ANDROID_LOG_WARN, "KeiHomeRecents",
                    "Recents white-backing fix inactive: %s",
                    recents_why ? recents_why : "recents white-backing contract");
        }
        const char* highlight_why = nullptr;
        highlight_ready = ResolveIconHighlight(image, &highlight_profile, &highlight_why, &index);
        if (!tablet) {
            const char* pad_dock_why = nullptr;
            const char* floating_why = nullptr;
            pad_dock = ResolvePadDock(index, &pad_dock_why, &floating_why);
            if (!pad_dock) {
                __android_log_print(ANDROID_LOG_WARN, "KeiHomeDock",
                        "Pad Dock contract unavailable: %s",
                        pad_dock_why ? pad_dock_why : "incomplete profile");
            } else if (!pad_dock.floating) {
                __android_log_print(ANDROID_LOG_WARN, "KeiHomeDock",
                        "Pad Dock Floating contract unavailable: %s",
                        floating_why ? floating_why : "incomplete profile");
            }
            const char* pad_recents_why = nullptr;
            pad_recents = ResolvePadRecents(index, &pad_recents_why);
            if (!pad_recents) {
                __android_log_print(ANDROID_LOG_WARN, "KeiHomeRecents",
                        "Pad Recents contract unavailable: %s",
                        pad_recents_why ? pad_recents_why : "incomplete profile");
            }
        } else {
            const char* tablet_recent_why = nullptr;
            tablet_recent = ResolvePadDockRecentMax(index, &tablet_recent_why);
            if (!tablet_recent) {
                __android_log_print(ANDROID_LOG_WARN, "KeiHomeDock",
                        "Tablet Dock recent-count unavailable: %s",
                        tablet_recent_why ? tablet_recent_why : "incomplete profile");
            }
        }
        labels = InstallLauncherLabelsForVerifiedImage(verified, &index);
    } else if (verified.valid) {
        // Idempotent retry after patches were already installed: avoid rescanning patched code
        // and let each feature's atomic state machine report its settled readiness directly.
        glass_ready = PrepareLauncherGlassMaterialForVerifiedImage(
                verified, nullptr, nullptr, nullptr, /*include_search_capsule=*/!tablet);
        if (!tablet) {
            dock_ready = PrepareDockGlassForVerifiedImage(verified);
        }
        labels = InstallLauncherLabelsForVerifiedImage(verified);
    }
    const bool highlight = InstallIconHighlightForVerifiedImage(
            verified, highlight_ready ? &highlight_profile : nullptr);
    if (first_discovery) {
        InstallTransitionBlur(verified.HighlightView(), blur);
        InstallCarouselIdle(verified.HighlightView(), carousel);
        InstallMamlTickerIdle(verified.HighlightView(), mamlTickerIdle);
        InstallMamlIconUpdate(verified.HighlightView(), iconUpdate);
        if (small_folder_scale && !InstallSmallFolderScale(verified.HighlightView(), small_folder_scale)) {
            __android_log_print(ANDROID_LOG_WARN, "KeiHomeMaterial",
                    "1x1 small folder scale installation failed");
        }
        if (drawer_bg && !InstallDrawerBackground(verified.HighlightView(), drawer_bg)) {
            __android_log_print(ANDROID_LOG_WARN, "KeiHomeMaterial",
                    "Drawer background installation failed");
        }
        if (maml_hd_scale && !InstallMamlHdScale(verified.HighlightView(), maml_hd_scale)) {
            __android_log_print(ANDROID_LOG_WARN, "KeiHomeMaml",
                    "MAML HD scale installation failed");
        }
        if (search_capsule && !InstallSearchCapsule(verified.HighlightView(), search_capsule)) {
            __android_log_print(ANDROID_LOG_WARN, "KeiHomeSearch",
                    "Search capsule installation failed");
        }
        if (!tablet && pad_dock) {
            uint32_t bootstrap;
            uint32_t bootstrap_trigger_zone = 0u;
            if (!FetchPadDockBootstrapConfig(&bootstrap, &bootstrap_trigger_zone)) bootstrap = 0u;
            if (!InstallPadDock(verified.HighlightView(), pad_dock, bootstrap, bootstrap_trigger_zone)) {
                __android_log_print(ANDROID_LOG_WARN, "KeiHomeDock",
                        "Pad Dock bridge installation failed");
            }
        } else if (tablet && tablet_recent) {
            uint32_t bootstrap;
            const bool has_bootstrap = FetchPadDockBootstrapConfig(&bootstrap);
            if (!InstallPadDockRecentMax(verified.HighlightView(), tablet_recent, bootstrap, has_bootstrap)) {
                __android_log_print(ANDROID_LOG_WARN, "KeiHomeDock", "Tablet Dock recent-count installation failed");
            }
        }
        if (!tablet && pad_recents && !InstallPadRecents(verified.HighlightView(), pad_recents)) {
            __android_log_print(ANDROID_LOG_WARN, "KeiHomeRecents",
                    "Pad Recents bridge installation failed");
        }
    }
    if (highlight && folder.build) {
        const bool installed = InstallSmallFolderMaterial(verified.HighlightView(), folder);
        __android_log_print(installed ? ANDROID_LOG_INFO : ANDROID_LOG_WARN, "KeiHomeMaterial",
                "1x1 folder background %s", installed ? "installed" : "inactive");
    }
    const bool monet = InstallMonetFeatureForVerifiedImage(verified);
    const bool dock = !tablet && dock_ready && InstallPreparedDockGlass();
    const bool glass = glass_ready && InstallPreparedLauncherGlassMaterial();
    const bool icon_dimming = InstallIconDimmingForVerifiedImage(verified, dimming_ready ? &dimming : nullptr);
    // Install AFTER Monet so MonetSelection verifies untouched IconComposer.applyStyle bytes first.
    const bool recents_wb_installed = recents_wb_ready &&
            InstallRecentsWhiteBackingForVerifiedImage(verified, &recents_wb);
    // Both attempts and their capability stores finish before any greeting.
    // Request admission uses the server's matching capability bit, so partial
    // Monet hooks cannot receive policy through a highlight-only endpoint.
    // A verified launcher with no admitted feature still needs to report its
    // zero capability mask. Command handlers independently reject absent hooks.
    const bool folder_blur = __atomic_load_n(&kh_folder_blur_installed, __ATOMIC_ACQUIRE) != 0u;
    const bool drawer_blur = __atomic_load_n(&kh_drawer_blur_installed, __ATOMIC_ACQUIRE) != 0u;
    const bool drawer_idle = __atomic_load_n(&kh_drawer_idle_installed, __ATOMIC_ACQUIRE) != 0u;
    const bool carousel_idle = __atomic_load_n(&kh_carousel_idle_installed, __ATOMIC_ACQUIRE) != 0u;
    const bool maml_ticker_idle = __atomic_load_n(&kh_maml_ticker_idle_installed, __ATOMIC_ACQUIRE) != 0u;
    const bool pad_dock_installed = __atomic_load_n(&kh_pad_dock_installed, __ATOMIC_ACQUIRE) != 0u ||
            __atomic_load_n(&kh_pad_dock_tablet_installed, __ATOMIC_ACQUIRE) != 0u;
    const bool pad_recents_installed = __atomic_load_n(&kh_pad_recents_installed, __ATOMIC_ACQUIRE) != 0u;
    const bool sfs_installed = __atomic_load_n(&kh_small_folder_scale_installed, __ATOMIC_ACQUIRE) != 0u;
    const bool dbg_installed = __atomic_load_n(&kh_drawer_bg_installed, __ATOMIC_ACQUIRE) != 0u;
    const bool mhd_installed = __atomic_load_n(&kh_maml_hd_scale_installed, __ATOMIC_ACQUIRE) != 0u;
    const bool sc_installed = __atomic_load_n(&kh_search_capsule_installed, __ATOMIC_ACQUIRE) != 0u;
    if (!(monet || highlight || labels || dock || glass || icon_dimming || recents_wb_installed ||
            folder_blur || drawer_blur || drawer_idle || carousel_idle || maml_ticker_idle ||
            pad_dock_installed || pad_recents_installed || sfs_installed || dbg_installed ||
            mhd_installed || sc_installed)) {
        __android_log_print(ANDROID_LOG_INFO, "KeiHomeMonet",
                "No native feature contract admitted; status-only transport requested");
    }
    if (!StartNativeMonetPolicyServer()) {
        __android_log_print(ANDROID_LOG_WARN, "KeiHomeMonet",
                "Authenticated status transport unavailable "
                "(Monet=%u highlight=%u labels=%u dock=%u glass=%u iconDimming=%u recentsWb=%u "
                "folderBlur=%u drawerBlur=%u drawerIdle=%u carouselIdle=%u mamlTickerIdle=%u padDock=%u padRecents=%u)",
                monet ? 1u : 0u, highlight ? 1u : 0u, labels ? 1u : 0u,
                dock ? 1u : 0u, glass ? 1u : 0u, icon_dimming ? 1u : 0u,
                recents_wb_installed ? 1u : 0u, folder_blur ? 1u : 0u, drawer_blur ? 1u : 0u,
                drawer_idle ? 1u : 0u, carousel_idle ? 1u : 0u, maml_ticker_idle ? 1u : 0u,
                pad_dock_installed ? 1u : 0u, pad_recents_installed ? 1u : 0u);
    }
    return monet;
}
