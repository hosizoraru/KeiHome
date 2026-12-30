// SPDX-License-Identifier: Apache-2.0
// Execute the actual installer orchestration with explicit mock boundaries.
// No library/image is hooked, no transport/thread is started.
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <initializer_list>

#include "monet_hooks.cpp"

extern "C" {
uint32_t kh_monet_tint_ever_enabled = 0;
uint64_t kh_monet_tint_revision = 0;
uint64_t kh_monet_tint_notified = 0;
uint64_t kh_monet_tint_emitted = 0;
#ifdef __APPLE__
#define KH_TEST_ASM_SYM(name) "_" #name
#else
#define KH_TEST_ASM_SYM(name) #name
#endif
asm(
    ".globl " KH_TEST_ASM_SYM(kh_monet_cache_start) ", " KH_TEST_ASM_SYM(kh_monet_cache_refresh)
    ", " KH_TEST_ASM_SYM(kh_monet_cache_skip) ", " KH_TEST_ASM_SYM(kh_monet_cache_clear_entry)
    ", " KH_TEST_ASM_SYM(kh_monet_cache_clear_next) ", " KH_TEST_ASM_SYM(kh_monet_cache_get_entry)
    ", " KH_TEST_ASM_SYM(kh_monet_cache_get_next) ", " KH_TEST_ASM_SYM(kh_monet_cache_rx_entry)
    ", " KH_TEST_ASM_SYM(kh_monet_cache_rx_same) ", " KH_TEST_ASM_SYM(kh_monet_cache_rx_emit)
    ", " KH_TEST_ASM_SYM(kh_monet_cache_ever_entry) ", " KH_TEST_ASM_SYM(kh_monet_cache_ever_stock)
    ", " KH_TEST_ASM_SYM(kh_monet_cache_ever_reload) ", " KH_TEST_ASM_SYM(kh_monet_cache_data)
    ", " KH_TEST_ASM_SYM(kh_monet_cache_end) "\n"
    ".p2align 3\n"
    KH_TEST_ASM_SYM(kh_monet_cache_start) ":\n"
    ".space 8\n"
    KH_TEST_ASM_SYM(kh_monet_cache_refresh) ":\n"
    ".space 8\n"
    KH_TEST_ASM_SYM(kh_monet_cache_skip) ":\n"
    ".space 8\n"
    KH_TEST_ASM_SYM(kh_monet_cache_clear_entry) ":\n"
    ".space 8\n"
    KH_TEST_ASM_SYM(kh_monet_cache_clear_next) ":\n"
    ".space 8\n"
    KH_TEST_ASM_SYM(kh_monet_cache_get_entry) ":\n"
    ".space 8\n"
    KH_TEST_ASM_SYM(kh_monet_cache_get_next) ":\n"
    ".space 8\n"
    KH_TEST_ASM_SYM(kh_monet_cache_rx_entry) ":\n"
    ".space 8\n"
    KH_TEST_ASM_SYM(kh_monet_cache_rx_same) ":\n"
    ".space 8\n"
    KH_TEST_ASM_SYM(kh_monet_cache_rx_emit) ":\n"
    ".space 8\n"
    KH_TEST_ASM_SYM(kh_monet_cache_ever_entry) ":\n"
    ".space 8\n"
    KH_TEST_ASM_SYM(kh_monet_cache_ever_stock) ":\n"
    ".space 8\n"
    KH_TEST_ASM_SYM(kh_monet_cache_ever_reload) ":\n"
    ".space 8\n"
    KH_TEST_ASM_SYM(kh_monet_cache_data) ":\n"
    ".space 40\n"
    KH_TEST_ASM_SYM(kh_monet_cache_end) ":\n");
#undef KH_TEST_ASM_SYM
uint32_t kh_monet_installed = 0;
uint32_t kh_theme_materials_installed = 0;
uint32_t kh_theme_materials_enabled = 0;
uint32_t kh_folder_blur_installed = 0;
uint32_t kh_drawer_blur_installed = 0;
uint32_t kh_drawer_idle_installed = 0;
uint32_t kh_carousel_idle_installed = 0;
uint32_t kh_maml_ticker_idle_installed = 0;
uint32_t kh_pad_dock_installed = 0;
uint32_t kh_pad_recents_installed = 0;
uint32_t kh_small_folder_scale_installed = 0;
uint32_t kh_drawer_bg_installed = 0;
uint32_t kh_maml_hd_scale_installed = 0;
uint32_t kh_search_capsule_installed = 0;
void kh_monet_tint_bridge() {}
void kh_monet_filter_equals_bridge() {}
void kh_monet_selection_bridge() {}
void kh_monet_enabled_equals_bridge() {}
int __android_log_print(int, const char*, const char*, ...) { return 0; }
}

namespace {
unsigned checks = 0, hook_calls = 0, server_calls = 0, last_capabilities = 0;
unsigned fail_hook = 0;
bool anchors = true, hash_ok = true, tint_ok = true, selection_ok = true;
bool publication_ok = true, highlight_ok = true, server_ok = true;
bool tablet = false, shared_state_ok = false, last_glass_include_search = true;
bool tint_has_cache_branch = false, cache_patch_ok = true;
bool ticker_pair = false;
unsigned cache_patch_calls = 0;
unsigned other_profile_calls = 0, dock_prepare_calls = 0, dock_install_calls = 0, glass_prepare_calls = 0;
unsigned pad_dock_resolve_calls = 0, pad_recents_resolve_calls = 0;
uint8_t fake_image[256] = {};
void Check(bool success, const char* name) {
    ++checks;
    if (!success) { std::fprintf(stderr, "FAIL %s\n", name); std::exit(1); }
}
void Reset() {
    g_install_state = 0; // Test cases represent independent process lifetimes.
    g_shared_discovery_attempted = 0;
    kh_monet_installed = kh_theme_materials_installed = kh_theme_materials_enabled = 0;
    kh_pad_dock_installed = kh_pad_recents_installed = 0;
    kh_small_folder_scale_installed = kh_drawer_bg_installed = 0;
    kh_maml_hd_scale_installed = kh_search_capsule_installed = 0;
    kh_maml_ticker_idle_installed = 0;
    ticker_pair = false;
    hook_calls = server_calls = last_capabilities = fail_hook = 0;
    anchors = hash_ok = tint_ok = selection_ok = publication_ok = true;
    highlight_ok = server_ok = true;
    tablet = false;
    shared_state_ok = false;
    last_glass_include_search = true;
    tint_has_cache_branch = false;
    cache_patch_ok = true;
    cache_patch_calls = 0;
    other_profile_calls = dock_prepare_calls = dock_install_calls = glass_prepare_calls = 0;
    pad_dock_resolve_calls = pad_recents_resolve_calls = 0;
}
}
bool HashMonetLibrary(const char*, uint8_t hash[32]) {
    std::memset(hash, 1, 32); return hash_ok;
}
bool ResolveMonetTintProfile(const MonetTintImageView&, MonetTintProfile* p, const char**) {
    *p = {};
    if (tint_has_cache_branch) {
        const uintptr_t base = reinterpret_cast<uintptr_t>(fake_image);
        p->cache_branch = base;
        p->cache_clear_entry = base + 4;
        p->cache_get_entry = base + 8;
        p->color_setter_branch = base + 12;
        p->color_setter_caller = base + 16;
        p->ever_call = base + 20;
        p->ever_call_expected = 0x94000001u;
        p->ever_compose_entry = base + 24;
        p->ever_load_entry = base + 28;
    }
    return tint_ok;
}
void* AllocateLauncherGlassCode(const uintptr_t*, size_t, size_t bytes) {
    const auto page = static_cast<size_t>(sysconf(_SC_PAGESIZE));
    if (bytes == 0 || (bytes & (page - 1u)) != 0u) return nullptr;
    return mmap(nullptr, bytes, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
}
bool LauncherGlassBranch(uintptr_t, uintptr_t, uint32_t* word) {
    *word = 0x14000000u;
    return true;
}
bool SealLauncherGlassCode(void*, size_t bytes) {
    const auto page = static_cast<size_t>(sysconf(_SC_PAGESIZE));
    return bytes != 0 && (bytes & (page - 1u)) == 0u;
}
int PatchArm64InstructionsBatch(const uintptr_t*, const uint32_t*, const uint32_t* repl, size_t count) {
    Check(count == 5, "baked cache refresh patches all 5 sites in one batch");
    Check((repl[4] & 0xfc000000u) == 0x94000000u, "ever_call patch keeps BL link bit");
    ++cache_patch_calls;
    return cache_patch_ok ? kHookSuccess : kHookFailed;
}
bool ResolveMonetSelection(const MonetSelectionImageView&, MonetSelectionProfile* p, const char**) {
    *p = {}; return selection_ok;
}
bool PublishMonetSelectionProfile(const MonetSelectionProfile&, const uint8_t[32]) {
    return publication_ok;
}
void PublishMonetTintCallers(const MonetTintProfile&) {}
bool ResolveMonochromeGate(const MonochromeGateImageView&, MonochromeGatePatch*, const char**,
        const IndexedArm64Image*) {
    return false;
}
int InstallInlineHook(void*, void*, void** original) {
    Check(kh_monet_installed == 0, "not ready before the final hook returns");
    ++hook_calls;
    *original = fake_image;
    return hook_calls == fail_hook ? kHookFailed : kHookSuccess;
}
bool BuildVerifiedDartImage(void*, VerifiedDartImage* out, bool compute_sha256) {
    *out = {};
    if (!anchors) return false;
    const uintptr_t base = reinterpret_cast<uintptr_t>(fake_image);
    out->base = base;
    out->snapshot_instructions = base;
    out->snapshot_build_id = base;
    out->span = sizeof(fake_image);
    out->count = 1;
    out->relative_ranges[0] = {0, sizeof(fake_image), true};
    out->absolute_tint_ranges[0] = {base, sizeof(fake_image), true};
    out->absolute_selection_ranges[0] = {base, sizeof(fake_image), true};
    if (compute_sha256 && HashMonetLibrary("synthetic-host-fixture", out->sha256)) {
        out->has_sha256 = true;
    }
    out->valid = true;
    return true;
}
TransitionBlurSites ResolveTransitionBlur(const Arm64DartEntryIndex&) { return {}; }
void InstallTransitionBlur(const IconHighlightImage&, TransitionBlurSites) {}
MamlIconUpdate ResolveMamlIconUpdate(const Arm64DartEntryIndex&) { return {}; }
void InstallMamlIconUpdate(const IconHighlightImage&, MamlIconUpdate) {}
CarouselIdleSites ResolveCarouselIdle(const Arm64DartEntryIndex&) { return {}; }
void InstallCarouselIdle(const IconHighlightImage&, CarouselIdleSites) {}
MamlTickerIdleSites ResolveMamlTickerIdle(const Arm64DartEntryIndex&) {
    Check(hook_calls == 0 && cache_patch_calls == 0, "ticker discovery sees stock image");
    return ticker_pair ? MamlTickerIdleSites{4, 8, 12, 16, 20, 24, 28, 32, 1} : MamlTickerIdleSites{};
}
void InstallMamlTickerIdle(const IconHighlightImage&, MamlTickerIdleSites sites) {
    if (sites) kh_maml_ticker_idle_installed = 1u;
}
SmallFolderScaleSites ResolveSmallFolderScale(const Arm64DartEntryIndex&, const char**) { return {}; }
bool InstallSmallFolderScale(const IconHighlightImage&, const SmallFolderScaleSites&) { return false; }
DrawerBackgroundSites ResolveDrawerBackground(const Arm64DartEntryIndex&, const char**) { return {}; }
bool InstallDrawerBackground(const IconHighlightImage&, const DrawerBackgroundSites&) { return false; }
MamlHdScaleSites ResolveMamlHdScale(const Arm64DartEntryIndex&, const char**) { return {}; }
bool InstallMamlHdScale(const IconHighlightImage&, const MamlHdScaleSites&) { return false; }
SearchCapsuleSites ResolveSearchCapsule(const Arm64DartEntryIndex&, const char**) { return {}; }
bool InstallSearchCapsule(const IconHighlightImage&, const SearchCapsuleSites&) { return false; }
PadDockSites ResolvePadDock(const Arm64DartEntryIndex&, const char**, const char**) {
    ++pad_dock_resolve_calls;
    return {};
}
bool InstallPadDock(const IconHighlightImage&, const PadDockSites&, uint32_t, uint32_t) { return false; }
uint32_t kh_pad_dock_tablet_installed = 0;
int tablet_resolves = 0, tablet_installs = 0;
PadDockRecentMaxSites ResolvePadDockRecentMax(const Arm64DartEntryIndex&, const char**) {
    ++tablet_resolves;
    return {4u};
}
bool FetchPadDockBootstrapConfig(uint32_t* options, uint32_t*) { *options = 0x2004u; return true; }
bool InstallPadDockRecentMax(const IconHighlightImage&, const PadDockRecentMaxSites& sites,
                             uint32_t options, bool fetched) {
    Check(sites && fetched && options == 0x2004u, "tablet receives authenticated recent count");
    ++tablet_installs;
    return true;
}
PadRecentsSites ResolvePadRecents(const Arm64DartEntryIndex&, const char**) {
    ++pad_recents_resolve_calls;
    return {};
}
bool InstallPadRecents(const IconHighlightImage&, const PadRecentsSites&) { return false; }
bool ResolveSmallFolderMaterial(const Arm64DartEntryIndex&, SmallFolderMaterial*) { return false; }
bool InstallSmallFolderMaterial(const IconHighlightImage&, const SmallFolderMaterial&) { return false; }
bool ResolveIconHighlight(const IconHighlightImage&, IconHighlightProfile*, const char** why,
        const IndexedArm64Image*) {
    if (why) *why = "stubbed in readiness test";
    return false;
}
bool InstallIconHighlightForVerifiedImage(const VerifiedDartImage&, const IconHighlightProfile*) {
    ++other_profile_calls;
    kh_theme_materials_installed = highlight_ok ? 1u : 0u;
    return highlight_ok;
}
bool IsTabletLauncherDevice() { return tablet; }
bool ResolveLauncherLabelState(const IconHighlightImage&, LauncherLabelProfile*, const char** why,
        const Arm64DartEntryIndex*) {
    if (why) *why = "stubbed in readiness test";
    return shared_state_ok;
}
bool ResolveDockGlassRefresh(const IconHighlightImage&, const LauncherLabelProfile&,
        DockGlassRefreshProfile*, const char** why, const Arm64DartEntryIndex*) {
    if (why) *why = "stubbed in readiness test";
    return shared_state_ok;
}
bool ResolveIconDimming(const IconHighlightImage&, IconDimmingProfile*, const char** why,
        const Arm64DartEntryIndex*) {
    if (why) *why = "stubbed in readiness test";
    return false;
}
bool ResolveRecentsWhiteBacking(const IconHighlightImage&, RecentsWhiteBackingProfile*,
        const char** why, const IndexedArm64Image*) {
    if (why) *why = "stubbed in readiness test";
    return false;
}
bool PrepareDockGlassForVerifiedImage(const VerifiedDartImage&, const Arm64DartEntryIndex*,
        const LauncherLabelProfile*, const DockGlassRefreshProfile*) {
    ++other_profile_calls;
    ++dock_prepare_calls;
    return true;
}
bool InstallPreparedDockGlass() {
    ++dock_install_calls;
    return true;
}
bool PrepareLauncherGlassMaterialForVerifiedImage(const VerifiedDartImage&, const Arm64DartEntryIndex*,
        const LauncherLabelProfile*, const DockGlassRefreshProfile*, bool include_search_capsule) {
    ++other_profile_calls;
    ++glass_prepare_calls;
    last_glass_include_search = include_search_capsule;
    return true;
}
bool InstallPreparedLauncherGlassMaterial() { return true; }
bool InstallLauncherLabelsForVerifiedImage(const VerifiedDartImage&, const Arm64DartEntryIndex*) {
    ++other_profile_calls;
    return false;
}
bool InstallIconDimmingForVerifiedImage(const VerifiedDartImage&, const IconDimmingProfile*) {
    ++other_profile_calls;
    return false;
}
bool InstallRecentsWhiteBackingForVerifiedImage(const VerifiedDartImage&,
        const RecentsWhiteBackingProfile*) {
    ++other_profile_calls;
    return false;
}
bool StartNativeMonetPolicyServer() {
    ++server_calls;
    last_capabilities = (kh_monet_installed == 1 ? 1u : 0u) |
                        (kh_theme_materials_installed == 1 ? 2u : 0u) |
                        (kh_maml_ticker_idle_installed == 1 ? kNativeMamlTickerIdleCapability : 0u);
    return server_ok;
}
void InstallMonetImageRecoveryAtLibraryLoad(const MonetSelectionImageView&) {}

int main() {
    void* handle = fake_image;
    for (const char* value : {"tablet", "tablet,nosdcard", "default, tablet ", "tablet,foldable"})
        Check(HasTabletCharacteristic(value), "exact tablet characteristic token");
    for (const char* value : {"", "phone", "default", "notablet", "tabletish", "TABLET"})
        Check(!HasTabletCharacteristic(value), "do not guess tablet from substrings or width");
    Reset(); tablet = true; shared_state_ok = true;
    Check(InstallMonetHooksAtLibraryLoad(handle), "unified tablet admits verified shared Monet contracts");
    Check(dock_prepare_calls == 0 && dock_install_calls == 0,
          "tablet preserves native floating Dock and never installs phone Dock injection");
    Check(tablet_resolves == 1 && tablet_installs == 1, "tablet resolves and installs recent count");
    Check(pad_dock_resolve_calls == 0 && pad_recents_resolve_calls == 0,
          "tablet never resolves phone-only Pad Dock or Pad Recents overrides");
    Check(glass_prepare_calls == 1 && !last_glass_include_search,
          "tablet prepares shared glass material without phone search capsule");
    Check(server_calls == 1 && last_capabilities == 3,
          "unified tablet advertises verified shared capabilities");
    Reset(); tablet = true; shared_state_ok = false; tint_ok = false; selection_ok = false; highlight_ok = false;
    Check(!InstallMonetHooksAtLibraryLoad(handle), "legacy unverified tablet image stays fail-closed");
    Check(!hook_calls && dock_prepare_calls == 0 && server_calls == 1 && last_capabilities == 0,
          "legacy unverified tablet image reports zero capabilities");
    for (unsigned failed = 0; failed <= 4; ++failed) {
        for (bool highlight : {false, true}) {
            Reset(); fail_hook = failed; highlight_ok = highlight;
            const bool success = InstallMonetHooksAtLibraryLoad(handle);
            Check(success == (failed == 0), "Monet result is actual four-hook installation");
            Check(kh_monet_installed == (failed == 0 ? 1u : 0u), "partial failure cannot advertise Monet");
            Check(server_calls == 1u, "one diagnostic-capable start after completed attempts");
            if (server_calls)
                Check(last_capabilities == ((failed == 0 ? 1u : 0u) | (highlight ? 2u : 0u)),
                      "greeting sees only installed capabilities");
        }
    }
    for (bool* dependency : {&anchors, &hash_ok, &tint_ok, &selection_ok, &publication_ok}) {
        Reset(); *dependency = false;
        Check(!InstallMonetHooksAtLibraryLoad(handle), "dependency failure");
        Check(!hook_calls && kh_monet_installed == 0 && last_capabilities == 2,
              "resolver failure preserves independent highlight-only endpoint");
    }
    Reset(); tint_ok = false; highlight_ok = false; ticker_pair = true;
    Check(!InstallMonetHooksAtLibraryLoad(handle) && server_calls == 1 &&
          last_capabilities == kNativeMamlTickerIdleCapability,
          "paired ticker readiness is independent of Monet and visible in the first greeting");
    Reset(); anchors = false; highlight_ok = false;
    Check(!InstallMonetHooksAtLibraryLoad(handle), "unsupported image stays unsupported");
    Check(server_calls == 1 && last_capabilities == 0 && !hook_calls,
          "zero-capability endpoint reports rejection without installing feature hooks");
    Reset(); server_ok = false;
    Check(InstallMonetHooksAtLibraryLoad(handle), "transport failure does not un-install hooks");
    Check(kh_monet_installed == 1 && hook_calls == 4 && server_calls == 1,
          "actual readiness published before failed transport");
    server_ok = true;
    Check(InstallMonetHooksAtLibraryLoad(handle), "idempotent retry");
    Check(kh_monet_installed == 1 && hook_calls == 4 && server_calls == 2,
          "readiness stays monotonic without duplicate hook installation");
    Reset(); tint_has_cache_branch = true; cache_patch_ok = false;
    Check(!InstallMonetHooksAtLibraryLoad(handle) && cache_patch_calls == 1 && !hook_calls &&
          kh_monet_installed == 0, "cache branch failure keeps Monet inactive");
    Reset(); tint_has_cache_branch = true; cache_patch_ok = true;
    Check(InstallMonetHooksAtLibraryLoad(handle) && cache_patch_calls == 1 && hook_calls == 4 &&
          kh_monet_installed == 1, "cache branch succeeds before inline hooks");
    Reset(); fail_hook = 2;
    Check(!InstallMonetHooksAtLibraryLoad(handle), "partial failure first call");
    fail_hook = 0;
    Check(!InstallMonetHooksAtLibraryLoad(handle) && kh_monet_installed == 0 && hook_calls == 2,
          "failed partial image is not repatched or later declared ready");
    std::printf("%u actual Monet installer readiness assertions passed\n", checks);
}
