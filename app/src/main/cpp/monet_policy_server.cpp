// SPDX-License-Identifier: Apache-2.0
// Independently authored for KeiHome, following MiuiBackGestureHook's exact
// process/sender authentication and explicit native lifetime ownership principles.
#include "monet_policy_server.h"
#include "dock_glass_options.h"
#include "launcher_glass_policy.h"
#include "pad_dock_options.h"
#include "pad_recents_options.h"
#include "small_folder_scale.h"
#include "drawer_background.h"
#include "maml_hd_scale.h"

#include <errno.h>
#include <limits.h>
#include <stdlib.h>
#include <string.h>

#if defined(__ANDROID__)
#include "bg_thread_priority_hooks.h"
#include "monet_image_recovery.h"
#include "maml_zip_release_hooks.h"
#include "maml_zip_share.h"
#include <android/binder_ibinder.h>
#include <android/binder_parcel.h>
#include <android/log.h>
#include <dlfcn.h>
#endif

#if defined(__linux__) || defined(__APPLE__)
#include <poll.h>
#include <pthread.h>
#include <stdio.h>
#if defined(__linux__)
#include <sys/eventfd.h>
#include <sys/utsname.h>
#endif
#include <stddef.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>
#endif

extern "C" {
NativeMonetPolicy* kh_monet_policy = nullptr;
uint32_t kh_monet_readers = 0u;
#if defined(__ANDROID__)
extern uint32_t kh_selection_policy_disabled;
#else
uint32_t kh_selection_policy_disabled = 0u;
#endif
uint32_t kh_monet_tint_ever_enabled = 0u;
uint64_t kh_monet_tint_revision = 0u;
uint64_t kh_monet_selection_revision = 0u;
uint64_t kh_monet_selection_notified = 0u;
uint32_t kh_monet_installed = 0u;
uint32_t kh_theme_materials_installed = 0u;
uint32_t kh_theme_materials_enabled = 0u;
uint32_t kh_launcher_labels_installed = 0u;
uint32_t kh_launcher_label_mode = 0u;
uint32_t kh_appearance_installed = 0u, kh_appearance_options = 0u;
uint64_t kh_launcher_label_revision = 0u;
uint64_t kh_launcher_label_notified = 0u;
uint32_t kh_dock_glass_installed = 0u;
uint32_t kh_dock_glass_enabled = 0u;
uint32_t kh_dock_glass_corner_q8 = 0u;
uint32_t kh_dock_glass_corner_style = kNativeDockGlassRecentsStyle;
uint64_t kh_dock_glass_revision = 0u;
uint64_t kh_dock_glass_notified = 0u;
uint32_t kh_wallpaper_reconnect_installed = 0u;
uint32_t kh_label_badge_dimming_installed = 0u;
uint32_t kh_label_badge_dimming_enabled = 0u;
uint32_t kh_icon_dimming_installed = 0u;
uint32_t kh_icon_dimming_enabled = 0u;
uint32_t kh_icon_dimming_brightness = kNativeIconDimmingMaxBrightness;
uint64_t kh_icon_dimming_alpha_bits = 0u;
uint32_t kh_maml_zip_share_installed = 0u;
uint32_t kh_maml_zip_share_enabled = 0u;
uint32_t kh_maml_zip_release_installed = 0u;
uint32_t kh_maml_zip_release_enabled = 0u;
uint32_t kh_bg_thread_priority_installed = 0u;
uint32_t kh_folder_blur_installed = 0u;
uint32_t kh_drawer_blur_installed = 0u;
uint32_t kh_drawer_idle_installed = 0u;
uint32_t kh_carousel_idle_installed = 0u;
uint32_t kh_maml_ticker_idle_installed = 0u;
uint32_t kh_bg_thread_priority_enabled = 0u;
uint32_t kh_folder_blur_enabled = 0u;
uint32_t kh_drawer_blur_enabled = 0u;
uint32_t kh_drawer_idle_enabled = 0u;
uint32_t kh_carousel_idle_enabled = 0u;
uint32_t kh_maml_ticker_idle_enabled = 0u;
uint32_t kh_pad_dock_installed = 0u;
uint32_t kh_pad_dock_boot_active = 0u;
uint32_t kh_pad_dock_floating_installed = 0u;
uint32_t kh_pad_dock_floating_trigger_zone = 0u;
uint32_t kh_pad_dock_floating_boot_active = 0u;
uint32_t kh_pad_dock_tablet_installed = 0u;
uint32_t kh_pad_dock_tablet_recent_active = 0u;
uint32_t kh_pad_dock_options = kNativePadDockDefaultOptions;
uint32_t kh_pad_recents_installed = 0u;
uint32_t kh_pad_recents_enabled = 0u;
uint32_t kh_pad_recents_revision = 0u;
uint32_t kh_pad_recents_applied = 0u;
uint32_t kh_recents_white_backing_installed = 0u;
uint32_t kh_small_folder_scale_installed = 0u;
uint32_t kh_small_folder_scale_pct = kNativeSmallFolderScaleDefaultPct;
uint32_t kh_drawer_bg_installed = 0u;
uint32_t kh_drawer_bg_options = 0u;
uint32_t kh_maml_hd_scale_installed = 0u;
uint32_t kh_maml_hd_scale_mode = kNativeMamlHdScaleSystem;
uint32_t kh_search_capsule_installed = 0u;
uint32_t kh_search_capsule_enabled = 0u;
int32_t kh_search_capsule_eventfd = -1;
}

namespace {

constexpr uint64_t kNanosecondsPerMs = 1000000u;
constexpr char kLauncherProcess[] = "com.miui.home";
constexpr char kPocoProcess[] = "com.mi.android.globallauncher";
constexpr uint32_t kMinPolicyRetryMs = 250u;
constexpr uint32_t kMaxPolicyRetryMs = 1000u;
constexpr int32_t kBrokerStatusBusy = kPadDockBrokerStatusBusy;
constexpr char kSystemServerContext[] = "u:r:system_server:s0";
constexpr uint32_t kSystemUid = 1000u;
// A reader that fails to leave cannot cause unbounded allocation. Updates are
// rejected under pressure; one preallocated expiry publication is still allowed.
constexpr uint32_t kMaxRetiredPolicies = 4u;

// Matches a single argv[0] slice (with optional single trailing NUL); callers
// reading raw NUL-padded /proc/self/cmdline must extract argv[0] first via
// LauncherProcessNameFromCmdline().
const char* MatchLauncherName(const char* data, size_t length) {
    if (!data) return nullptr;
    if (length && data[length - 1] == '\0') --length;
    if (length == sizeof(kLauncherProcess) - 1 && !memcmp(data, kLauncherProcess, length)) {
        return kLauncherProcess;
    }
    if (length == sizeof(kPocoProcess) - 1 && !memcmp(data, kPocoProcess, length)) {
        return kPocoProcess;
    }
    return nullptr;
}

[[maybe_unused]] bool IsLauncherCmdline(const char* data, size_t length) {
    return MatchLauncherName(data, length) != nullptr;
}

const char* LauncherProcessNameFromCmdline(const char* data, size_t length) {
    if (!data || length == 0u) return nullptr;
    // Only argv[0] identifies the process. Android may pad the argument area with NULs.
    const size_t size = strnlen(data, length);
    return MatchLauncherName(data, size);
}

uint32_t NextPolicyRetryMs(uint32_t current_ms, int32_t broker_status) {
    if (broker_status == kBrokerStatusBusy) return kMinPolicyRetryMs;
    return current_ms >= kMaxPolicyRetryMs / 2u ? kMaxPolicyRetryMs : current_ms * 2u;
}

struct PolicyAllocation {
    NativeMonetPolicy policy;
    PolicyAllocation* retired_next;
};
static_assert(offsetof(PolicyAllocation, policy) == 0u);

struct PolicyState {
    bool connection_scoped;
    bool needs_resync;
    uint32_t active_feature_mask;
    uint64_t disconnect_grace_deadline;  // CLOCK_MONOTONIC, unlike v1 passive expiry.
    PolicyAllocation* retired;
    uint32_t retired_count;
    PolicyAllocation* expiration;
    uint64_t expires_at;
    uint64_t materials_expires_at;
    uint64_t labels_expires_at;
    uint64_t dock_glass_expires_at;
    uint64_t launcher_glass_expires_at;
    uint64_t icon_dimming_expires_at;
    uint64_t maml_zip_share_expires_at;
    uint64_t maml_zip_release_expires_at;
    uint64_t bg_thread_priority_expires_at;
    uint64_t folder_blur_expires_at;
    uint64_t drawer_blur_expires_at;
    uint64_t drawer_idle_expires_at;
    uint64_t carousel_idle_expires_at;
    uint64_t maml_ticker_idle_expires_at;
    uint64_t pad_recents_expires_at;
    uint64_t small_folder_scale_expires_at;
    uint64_t drawer_bg_expires_at;
    uint64_t maml_hd_scale_expires_at;
    uint64_t search_capsule_expires_at;
};

struct RequestHeader {
    uint32_t flags;
    uint32_t foreground;
    uint32_t background;
    uint32_t count;
};

struct CommandSpec {
    uint32_t opcode;
    uint32_t capability;
    bool (*validate)(const RequestHeader& header);
    bool (*commit)(PolicyState* state, const RequestHeader& header, uint64_t now);
};

uint32_t InstalledCapabilities() {
    const uint32_t monet = __atomic_load_n(&kh_monet_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeMonetCapability : 0u;
    const uint32_t materials = __atomic_load_n(&kh_theme_materials_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeThemeMaterialsCapability : 0u;
    const uint32_t labels = __atomic_load_n(&kh_launcher_labels_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeLauncherLabelsCapability : 0u;
    const uint32_t dock = __atomic_load_n(&kh_dock_glass_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeDockGlassCapability | kNativeDockLayoutCapability |
              kNativeDockHorizontalPaddingCapability : 0u;
    uint32_t glass = 0u;
    if (__atomic_load_n(&kh_launcher_glass_installed, __ATOMIC_ACQUIRE) == 1u) {
        glass = kNativeLauncherGlassCapability;
        if (__atomic_load_n(&kh_launcher_search_glass_installed, __ATOMIC_RELAXED) == 1u)
            glass |= kNativeLauncherGlassPairCapability;
    }
    const uint32_t wallpaper_reconnect =
        __atomic_load_n(&kh_wallpaper_reconnect_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeWallpaperReconnectCapability : 0u;
    const uint32_t icon_dimming =
        __atomic_load_n(&kh_icon_dimming_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeIconDimmingCapability : 0u;
    const uint32_t maml_zip_share =
        __atomic_load_n(&kh_maml_zip_share_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeMamlZipShareCapability : 0u;
    const uint32_t maml_zip_release =
        __atomic_load_n(&kh_maml_zip_release_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeMamlZipReleaseCapability : 0u;
    const uint32_t bg_thread_priority =
        __atomic_load_n(&kh_bg_thread_priority_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeBgThreadPriorityCapability : 0u;
    const uint32_t folder_blur =
        __atomic_load_n(&kh_folder_blur_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeFolderBlurCapability : 0u;
    const uint32_t drawer_blur =
        __atomic_load_n(&kh_drawer_blur_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeDrawerBlurCapability : 0u;
    const uint32_t drawer_idle =
        __atomic_load_n(&kh_drawer_idle_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeDrawerIdleCapability : 0u;
    const uint32_t carousel_idle =
        __atomic_load_n(&kh_carousel_idle_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeCarouselIdleCapability : 0u;
    const uint32_t maml_ticker_idle =
        __atomic_load_n(&kh_maml_ticker_idle_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeMamlTickerIdleCapability : 0u;
    const bool pad_dock_installed =
        __atomic_load_n(&kh_pad_dock_installed, __ATOMIC_ACQUIRE) == 1u;
    const bool pad_dock_boot_active =
        pad_dock_installed && __atomic_load_n(&kh_pad_dock_boot_active, __ATOMIC_ACQUIRE) == 1u;
    const bool pad_dock_floating_installed =
        pad_dock_installed && __atomic_load_n(&kh_pad_dock_floating_installed, __ATOMIC_ACQUIRE) == 1u;
    const bool pad_dock_floating_boot_active =
        pad_dock_floating_installed && pad_dock_boot_active &&
        __atomic_load_n(&kh_pad_dock_floating_boot_active, __ATOMIC_ACQUIRE) == 1u;
    const uint32_t pad_dock =
        ((pad_dock_installed || __atomic_load_n(&kh_pad_dock_tablet_installed, __ATOMIC_ACQUIRE) == 1u)
            ? kNativePadDockCapability : 0u) |
        (pad_dock_boot_active ? kNativePadDockActiveCapability : 0u) |
        (pad_dock_floating_installed ? kNativePadDockFloatingCapability : 0u) |
        (pad_dock_floating_boot_active ? kNativePadDockFloatingActiveCapability : 0u);
    const uint32_t pad_recents =
        __atomic_load_n(&kh_pad_recents_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativePadRecentsCapability : 0u;
    const uint32_t recents_white_backing =
        __atomic_load_n(&kh_recents_white_backing_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeRecentsWhiteBackingCapability : 0u;
    const uint32_t small_folder_scale =
        __atomic_load_n(&kh_small_folder_scale_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeSmallFolderScaleCapability : 0u;
    const uint32_t drawer_bg =
        __atomic_load_n(&kh_drawer_bg_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeDrawerBackgroundCapability : 0u;
    const uint32_t maml_hd_scale =
        __atomic_load_n(&kh_maml_hd_scale_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeMamlHdScaleCapability : 0u;
    const uint32_t search_capsule =
        __atomic_load_n(&kh_search_capsule_installed, __ATOMIC_ACQUIRE) == 1u
            ? kNativeSearchCapsuleCapability : 0u;
    const uint32_t label_badge_dimming = __atomic_load_n(&kh_label_badge_dimming_installed, __ATOMIC_ACQUIRE)
            ? kNativeLabelBadgeDimmingCapability : 0u;
    const uint32_t groups = labels ? __atomic_load_n(&kh_appearance_installed, __ATOMIC_ACQUIRE) : 0u;
    const uint32_t appearance = groups == 2u ? kAppearanceCapability | kIndependentTitlesCapability :
            groups == 1u ? kAppearanceCapability : 0u;
    return appearance | label_badge_dimming | monet | materials | labels | dock | glass | wallpaper_reconnect |
            icon_dimming | maml_zip_share | maml_zip_release | bg_thread_priority | folder_blur | drawer_blur | drawer_idle | carousel_idle |
            pad_dock | pad_recents | recents_white_backing | small_folder_scale | drawer_bg |
            maml_hd_scale | search_capsule | maml_ticker_idle;
}

uint32_t GreetingCapabilities() {
    const uint32_t installed = InstalledCapabilities();
    return installed == 0u ? 0u : installed | kNativePersistentChannelCapability;
}

uint32_t ReadLe32(const uint8_t* bytes) {
    return uint32_t{bytes[0]} | (uint32_t{bytes[1]} << 8u) |
            (uint32_t{bytes[2]} << 16u) | (uint32_t{bytes[3]} << 24u);
}

void WriteLe32(uint8_t* bytes, uint32_t value) {
    for (uint32_t i = 0u; i < 4u; ++i) {
        bytes[i] = static_cast<uint8_t>(value >> (i * 8u));
    }
}

enum class PeerOrigin { Unverified, PackageBinderReply };
enum class PeerSec { SystemServer, Unlabeled, NoProtoOpt, Other };

bool IsLegacySocketpairPeersecKernel(const char* release) {
    if (!release) return false;
    auto number = [&release](unsigned* value) {
        if (*release < '0' || *release > '9') return false;
        do {
            const unsigned digit = *release++ - '0';
            if (*value > (UINT_MAX - digit) / 10u) return false;
            *value = *value * 10u + digit;
        } while (*release >= '0' && *release <= '9');
        return true;
    };
    unsigned major_version = 0, minor_version = 0;
    return number(&major_version) && *release++ == '.' && number(&minor_version) &&
            (*release == '.' || *release == '-' || *release == '\0') &&
            major_version == 4 && minor_version >= 14 && minor_version <= 17;
}

PeerSec ClassifyPeerSec(int rc, int err, const char* context, size_t length) {
    if (rc != 0) return err == ENOPROTOOPT ? PeerSec::NoProtoOpt : PeerSec::Other;
    if (!context || !length || length > 128u) return PeerSec::Other;
    if (context[length - 1] == '\0') --length;
    constexpr char unlabeled[] = "u:object_r:unlabeled:s0";
    if (length == sizeof(kSystemServerContext) - 1 &&
            !memcmp(context, kSystemServerContext, length)) return PeerSec::SystemServer;
    if (length == sizeof(unlabeled) - 1 && !memcmp(context, unlabeled, length)) return PeerSec::Unlabeled;
    return PeerSec::Other;
}

bool HasLabeledSelfContext(const char* label) {
    if (!label || strncmp(label, "u:r:", 4) || label[4] == ':' || strstr(label, ":unlabeled:")) {
        return false;
    }
    const char* level = strchr(label + 4, ':');
    return level && level[1] == 's' && level[2] >= '0' && level[2] <= '9';
}

bool ValidPeerCredentials(bool exact, unsigned uid, unsigned gid, int pid, int self) {
    return exact && uid == kSystemUid && gid == kSystemUid && pid > 1 && pid != self;
}

bool ValidPeerSocket(int domain, int type, int family, size_t length) {
    return domain == AF_UNIX && type == SOCK_STREAM && family == AF_UNIX &&
            length == offsetof(sockaddr_un, sun_path);
}

bool DecidePeerAuthentication(bool socket_ok, bool credentials_ok, PeerSec peer, bool legacy,
                              PeerOrigin origin, PeerSec probe, bool selinux_active) {
    if (!socket_ok || !credentials_ok) return false;
    if (peer == PeerSec::SystemServer) return true;
    if (!legacy || origin != PeerOrigin::PackageBinderReply || peer != probe) return false;
    return peer == PeerSec::Unlabeled || (peer == PeerSec::NoProtoOpt && selinux_active);
}

uint32_t NextPeerAuthRetryMs(uint32_t current) {
    return current >= 7500u ? 15000u : current * 2u;
}

bool IsSafePackageName(const char* name, uint32_t length) {
    if (length == 0u || length > kNativeMonetMaxPackageLength) return false;
    bool segment_start = true;
    for (uint32_t i = 0u; i < length; ++i) {
        const unsigned char c = static_cast<unsigned char>(name[i]);
        const bool letter = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
        if (letter) {
            segment_start = false;
        } else if (!segment_start && (c == '_' || (c >= '0' && c <= '9'))) {
            continue;
        } else if (!segment_start && c == '.') {
            segment_start = true;
        } else {
            return false;
        }
    }
    return !segment_start;
}

bool ValidateMonetDisable(const RequestHeader& h) { return h.count == 0u; }
bool ValidateMonetPublish(const RequestHeader& h) {
    return h.count <= kNativeMonetMaxPackages &&
            (h.foreground >> 24u) == 0xffu && (h.background >> 24u) == 0xffu;
}
bool ValidateThemeMaterials(const RequestHeader& h) {
    return h.foreground <= 1u && h.background == 0u && h.count == 0u;
}
bool ValidateLauncherLabels(const RequestHeader& h) {
    if (h.foreground > 2u || h.count || h.background > 255u ||
            (h.background & 3u) == 3u || (h.background & 48u) == 48u) return false;
    if (!h.background) return true;
    return InstalledCapabilities() & (h.background > 15u ? kIndependentTitlesCapability : kAppearanceCapability);
}
bool ValidateDockGlass(const RequestHeader& h) {
    return h.foreground <= 1u && h.background <= kNativeDockGlassMaxCornerQ8 &&
            ValidDockGlassOptions(h.count);
}
bool ValidateLauncherGlass(const RequestHeader& h) {
    return h.foreground <= kLauncherGlassDark && h.background == 0u && h.count == 0u;
}
bool ValidateLauncherGlassPair(const RequestHeader& h) {
    return ValidLauncherGlassPolicy(h.foreground) && h.background == 0u && h.count == 0u;
}
bool ValidateIconDimming(const RequestHeader& h) {
    return h.foreground <= 1u && h.count <= 1u &&
           (h.foreground == 0u
                ? h.background <= kNativeIconDimmingMaxBrightness
                : (h.background >= kNativeIconDimmingMinBrightness &&
                   h.background <= kNativeIconDimmingMaxBrightness));
}
bool ValidatePadDock(const RequestHeader& h) {
    return ValidPadDockOptions(h.foreground) && ValidPadDockTriggerZone(h.background) && h.count == 0u;
}
bool ValidatePadRecents(const RequestHeader& h) {
    return ValidPadRecentsOptions(h.foreground) && h.background == 0u && h.count == 0u;
}
bool ValidateSmallFolderScale(const RequestHeader& h) {
    return ValidSmallFolderScalePct(h.foreground) && h.background == 0u && h.count == 0u;
}
bool ValidateDrawerBackground(const RequestHeader& h) {
    return ValidDrawerBackgroundOptions(h.foreground) && h.background == 0u && h.count == 0u;
}
bool ValidateMamlHdScale(const RequestHeader& h) {
    return ValidMamlHdScaleMode(h.foreground) && h.background == 0u && h.count == 0u;
}

const CommandSpec* FindCommandSpec(uint32_t opcode);

// The same streaming decoder serves the authenticated socket and in-memory
// host tests. No network/authentication bypass is compiled for tests.
template <typename Reader>
bool ReadRequestHeader(Reader read_exactly, RequestHeader* output) {
    uint8_t header[24];
    if (output == nullptr || !read_exactly(header, sizeof(header))) return false;
    if (ReadLe32(header) != kNativeMonetMagic ||
            ReadLe32(header + 4u) != kNativeMonetProtocolVersion) {
        return false;
    }
    const RequestHeader candidate{
        ReadLe32(header + 8u),
        ReadLe32(header + 12u),
        ReadLe32(header + 16u),
        ReadLe32(header + 20u),
    };
    const CommandSpec* spec = FindCommandSpec(candidate.flags);
    if (spec == nullptr || !spec->validate(candidate)) return false;
    *output = candidate;
    return true;
}

template <typename Reader>
bool ReadPolicyBody(Reader read_exactly, const RequestHeader& header, NativeMonetPolicy* output) {
    if (output == nullptr || header.flags > 1u) return false;
    output->flags = header.flags;
    output->foreground = header.foreground;
    output->background = header.background;
    output->count = header.count;
    for (uint32_t i = 0u; i < header.count; ++i) {
        uint8_t length_bytes[4];
        if (!read_exactly(length_bytes, sizeof(length_bytes))) return false;
        const uint32_t length = ReadLe32(length_bytes);
        if (length == 0u || length > kNativeMonetMaxPackageLength) return false;
        NativeMonetPolicyEntry& entry = output->entries[i];
        if (!read_exactly(entry.name, length) ||
                !IsSafePackageName(entry.name, length)) return false;
        entry.len = length;
        entry.name[length] = '\0';
    }
    return true;
}

template <typename Reader>
bool ReadPolicyRequest(Reader read_exactly, NativeMonetPolicy* output) {
    RequestHeader header{};
    return ReadRequestHeader(read_exactly, &header) &&
            ReadPolicyBody(read_exactly, header, output);
}

PolicyAllocation* AllocatePolicy() {
    return static_cast<PolicyAllocation*>(calloc(1u, sizeof(PolicyAllocation)));
}

bool EntriesEqual(const NativeMonetPolicy* a, const NativeMonetPolicy* b) {
    if (a->count != b->count) return false;
    for (uint32_t i = 0; i < a->count; ++i) {
        const auto& left = a->entries[i];
        const auto& right = b->entries[i];
        if (left.len != right.len || memcmp(left.name, right.name, left.len) != 0) return false;
    }
    return true;
}

bool PolicyEqual(const NativeMonetPolicy* a, const NativeMonetPolicy* b) {
    return a->flags == b->flags && a->foreground == b->foreground &&
            a->background == b->background && EntriesEqual(a, b);
}

// Called only by the worker. The exchange + full fence pairs with the reader's
// increment + full fence. A reader that could have obtained an old pointer must
// be counted before we observe zero. New readers can only acquire the successor.
void ReclaimDrainedPolicies(PolicyState* state) {
    if (__atomic_load_n(&kh_monet_readers, __ATOMIC_ACQUIRE) != 0u) return;
    while (state->retired != nullptr) {
        PolicyAllocation* old = state->retired;
        state->retired = old->retired_next;
        free(old);
    }
    state->retired_count = 0u;
}

void PublishPolicy(PolicyState* state, PolicyAllocation* next) {
    if (next != nullptr && next->policy.flags == 1u) {
        // Arm invalidation before any reader can apply this tint. Never clear
        // it: retained layers may outlive withdrawal and API-102 Java reloads.
        __atomic_store_n(&kh_monet_tint_ever_enabled, uint32_t{1}, __ATOMIC_RELEASE);
    }
    const bool selection_disabled = next == nullptr || (next->policy.flags & 1u) == 0;
    if (!selection_disabled) __atomic_store_n(&kh_selection_policy_disabled, 0u, __ATOMIC_RELEASE);
    NativeMonetPolicy* old = __atomic_exchange_n(
            &kh_monet_policy, next != nullptr ? &next->policy : nullptr,
            __ATOMIC_SEQ_CST);
    if (selection_disabled) __atomic_store_n(&kh_selection_policy_disabled, 1u, __ATOMIC_RELEASE);
    __atomic_thread_fence(__ATOMIC_SEQ_CST);
    if (old == nullptr ? next != nullptr :
        !next || old->flags != next->policy.flags || old->foreground != next->policy.foreground ||
        old->background != next->policy.background) {
        __atomic_fetch_add(&kh_monet_tint_revision, uint64_t{1}, __ATOMIC_RELEASE);
    }
    const uint32_t before = old != nullptr && old->flags == 1u ? old->count : 0u;
    const uint32_t after = next != nullptr && next->policy.flags == 1u ? next->policy.count : 0u;
    if (before != after || (before != 0u && !EntriesEqual(old, &next->policy))) {
        // The Dart equality bridge consumes only this primitive generation.
        // Original Rx/stream code owns recomputation of all live icon controllers.
        __atomic_fetch_add(&kh_monet_selection_revision, uint64_t{1}, __ATOMIC_RELEASE);
    }
    if (old != nullptr) {
        auto* allocation = reinterpret_cast<PolicyAllocation*>(old);
        allocation->retired_next = state->retired;
        state->retired = allocation;
        ++state->retired_count;
    }
    // Wait for drain by retaining, never by reusing/mutating a published slot.
    // The worker polls again while readers are present, keeping I/O bounded.
    ReclaimDrainedPolicies(state);
}

void SetLauncherLabelMode(uint32_t mode, uint32_t options = 0) {
    const auto previous = __atomic_exchange_n(&kh_appearance_options, options, __ATOMIC_ACQ_REL);
    if (__atomic_exchange_n(&kh_launcher_label_mode, mode, __ATOMIC_ACQ_REL) != mode || previous != options)
        __atomic_fetch_add(&kh_launcher_label_revision, uint64_t{1}, __ATOMIC_ACQ_REL);
}

void SetDockGlassEnabled(uint32_t enabled, uint32_t corner_q8, uint32_t corner_style) {
    // Publish geometry before enabling, then one revision for the entire command.
    // Style changes count even while off; off-state radius updates need no repaint.
    const uint32_t old_corner = __atomic_exchange_n(
            &kh_dock_glass_corner_q8, corner_q8, __ATOMIC_ACQ_REL);
    const uint32_t old_style = __atomic_exchange_n(
            &kh_dock_glass_corner_style, corner_style, __ATOMIC_ACQ_REL);
    const uint32_t old_enabled = __atomic_exchange_n(
            &kh_dock_glass_enabled, enabled, __ATOMIC_ACQ_REL);
    if (old_enabled != enabled || old_style != corner_style ||
            (enabled != 0u && old_corner != corner_q8))
        __atomic_fetch_add(&kh_dock_glass_revision, uint64_t{1}, __ATOMIC_ACQ_REL);
}

void DisableDockGlass() {
    // Expiry and worker failure revoke the lease without changing the saved geometry.
    SetDockGlassEnabled(0u,
            __atomic_load_n(&kh_dock_glass_corner_q8, __ATOMIC_ACQUIRE),
            __atomic_load_n(&kh_dock_glass_corner_style, __ATOMIC_ACQUIRE));
}

void DisableThemeMaterials() {
    __atomic_store_n(&kh_theme_materials_enabled, uint32_t{0}, __ATOMIC_RELEASE);
}

void DisableLauncherLabels() { SetLauncherLabelMode(0u); }

void DisableLauncherGlass() { RequestLauncherGlassStyle(kLauncherGlassSystem); }

void RefreshDimming() {
    if (__atomic_load_n(&kh_launcher_labels_installed, __ATOMIC_ACQUIRE) == 1u) {
        __atomic_fetch_add(&kh_launcher_label_revision, uint64_t{1}, __ATOMIC_ACQ_REL);
    }
    if (__atomic_load_n(&kh_dock_glass_installed, __ATOMIC_ACQUIRE) == 1u) {
        __atomic_fetch_add(&kh_dock_glass_revision, uint64_t{1}, __ATOMIC_ACQ_REL);
    }
}

void SetIconDimming(uint32_t enabled, uint32_t brightness, uint32_t labels = 0u) {
    const uint32_t effective_brightness =
            enabled != 0u ? brightness : kNativeIconDimmingMaxBrightness;
    const double alpha = effective_brightness < kNativeIconDimmingMaxBrightness
            ? static_cast<double>(kNativeIconDimmingMaxBrightness - effective_brightness) /
              static_cast<double>(kNativeIconDimmingMaxBrightness)
            : 0.0;
    uint64_t alpha_bits = 0u;
    memcpy(&alpha_bits, &alpha, sizeof(alpha_bits));
    __atomic_store_n(&kh_icon_dimming_alpha_bits, alpha_bits, __ATOMIC_RELEASE);
    const uint32_t old_brightness = __atomic_exchange_n(
            &kh_icon_dimming_brightness, effective_brightness, __ATOMIC_ACQ_REL);
    const uint32_t old_enabled = __atomic_exchange_n(
            &kh_icon_dimming_enabled, enabled != 0u ? 1u : 0u, __ATOMIC_ACQ_REL);
    const uint32_t old_labels = __atomic_exchange_n(&kh_label_badge_dimming_enabled, labels, __ATOMIC_ACQ_REL);
    if (old_labels != labels || old_enabled != (enabled != 0u ? 1u : 0u) ||
            (enabled != 0u && old_brightness != effective_brightness)) {
        RefreshDimming();
    }
}

void DisableIconDimming() { SetIconDimming(0u, kNativeIconDimmingMaxBrightness); }

void DisableMamlZipShare() {
    if (!__atomic_exchange_n(&kh_maml_zip_share_enabled, uint32_t{0}, __ATOMIC_ACQ_REL)) return;
#if defined(__ANDROID__)
    ClearMamlZipShareCache();
#endif
}

void DisableMamlZipRelease() {
    __atomic_store_n(&kh_maml_zip_release_enabled, uint32_t{0}, __ATOMIC_RELEASE);
}

void DisableFolderBlur() {
    __atomic_store_n(&kh_folder_blur_enabled, uint32_t{0}, __ATOMIC_RELEASE);
}

void DisableDrawerBlur() {
    __atomic_store_n(&kh_drawer_blur_enabled, uint32_t{0}, __ATOMIC_RELEASE);
}
void DisableDrawerIdle() {
    __atomic_store_n(&kh_drawer_idle_enabled, uint32_t{0}, __ATOMIC_RELEASE);
}
void DisableCarouselIdle() {
    __atomic_store_n(&kh_carousel_idle_enabled, uint32_t{0}, __ATOMIC_RELEASE);
}
void DisableMamlTickerIdle() {
    __atomic_store_n(&kh_maml_ticker_idle_enabled, uint32_t{0}, __ATOMIC_RELEASE);
}
void SetPadRecentsEnabled(uint32_t enabled) {
    const uint32_t next = enabled != 0u ? 1u : 0u;
    if (__atomic_exchange_n(&kh_pad_recents_enabled, next, __ATOMIC_ACQ_REL) != next) {
        __atomic_fetch_add(&kh_pad_recents_revision, uint32_t{1}, __ATOMIC_ACQ_REL);
    }
}
void DisablePadRecents() { SetPadRecentsEnabled(0u); }
void DisableSmallFolderScale() {
    if (__atomic_exchange_n(&kh_small_folder_scale_pct, kNativeSmallFolderScaleDefaultPct, __ATOMIC_ACQ_REL) !=
            kNativeSmallFolderScaleDefaultPct &&
        __atomic_load_n(&kh_launcher_labels_installed, __ATOMIC_ACQUIRE) == 1u) {
        __atomic_fetch_add(&kh_launcher_label_revision, uint64_t{1}, __ATOMIC_ACQ_REL);
    }
}
void DisableDrawerBackground() {
    __atomic_store_n(&kh_drawer_bg_options, uint32_t{0}, __ATOMIC_RELEASE);
}
void DisableMamlHdScale() {
    __atomic_store_n(&kh_maml_hd_scale_mode, kNativeMamlHdScaleSystem, __ATOMIC_RELEASE);
}
void DisableSearchCapsule() {
    __atomic_store_n(&kh_search_capsule_enabled, uint32_t{0}, __ATOMIC_RELEASE);
}

void DisableBgThreadPriority() {
#if defined(__ANDROID__)
    SetBgThreadPriorityEnabled(false);
#else
    __atomic_store_n(&kh_bg_thread_priority_enabled, uint32_t{0}, __ATOMIC_RELEASE);
#endif
}

struct PolicyFeatureSlot {
    uint64_t PolicyState::* expires_at;
    const uint32_t* installed_flag;
    void (*revoke)();
};

constexpr PolicyFeatureSlot kPolicyFeatureSlots[] = {
    {&PolicyState::launcher_glass_expires_at, &kh_launcher_glass_installed, DisableLauncherGlass},
    {&PolicyState::dock_glass_expires_at, &kh_dock_glass_installed, DisableDockGlass},
    {&PolicyState::labels_expires_at, &kh_launcher_labels_installed, DisableLauncherLabels},
    {&PolicyState::materials_expires_at, &kh_theme_materials_installed, DisableThemeMaterials},
    {&PolicyState::icon_dimming_expires_at, &kh_icon_dimming_installed, DisableIconDimming},
    {&PolicyState::maml_zip_share_expires_at, &kh_maml_zip_share_installed, DisableMamlZipShare},
    {&PolicyState::maml_zip_release_expires_at, &kh_maml_zip_release_installed, DisableMamlZipRelease},
    {&PolicyState::bg_thread_priority_expires_at, &kh_bg_thread_priority_installed, DisableBgThreadPriority},
    {&PolicyState::folder_blur_expires_at, &kh_folder_blur_installed, DisableFolderBlur},
    {&PolicyState::drawer_blur_expires_at, &kh_drawer_blur_installed, DisableDrawerBlur},
    {&PolicyState::drawer_idle_expires_at, &kh_drawer_idle_installed, DisableDrawerIdle},
    {&PolicyState::carousel_idle_expires_at, &kh_carousel_idle_installed, DisableCarouselIdle},
    {&PolicyState::maml_ticker_idle_expires_at, &kh_maml_ticker_idle_installed, DisableMamlTickerIdle},
    {&PolicyState::pad_recents_expires_at, &kh_pad_recents_installed, DisablePadRecents},
    {&PolicyState::small_folder_scale_expires_at, &kh_small_folder_scale_installed, DisableSmallFolderScale},
    {&PolicyState::drawer_bg_expires_at, &kh_drawer_bg_installed, DisableDrawerBackground},
    {&PolicyState::maml_hd_scale_expires_at, &kh_maml_hd_scale_installed, DisableMamlHdScale},
    {&PolicyState::search_capsule_expires_at, &kh_search_capsule_installed, DisableSearchCapsule},
};
static_assert(sizeof(kPolicyFeatureSlots) / sizeof(kPolicyFeatureSlots[0]) <= 32u);

uint32_t FeatureBit(const PolicyFeatureSlot& slot) {
    return 1u << (&slot - kPolicyFeatureSlots);
}

void SetFeatureLease(PolicyState* state, uint64_t PolicyState::* field, bool active, uint64_t now) {
    for (const auto& slot : kPolicyFeatureSlots) {
        if (slot.expires_at != field) continue;
        if (active) state->active_feature_mask |= FeatureBit(slot);
        else state->active_feature_mask &= ~FeatureBit(slot);
        state->*field = active && !state->connection_scoped
                ? now + uint64_t{kNativeMonetExpiryMs} * kNanosecondsPerMs : 0u;
        return;
    }
}

bool HasActivePolicy(const PolicyState* state) {
    return state->active_feature_mask != 0u || state->expiration != nullptr;
}

void RevokeAll(PolicyState* state) {
    for (const auto& slot : kPolicyFeatureSlots) {
        slot.revoke();
        state->*(slot.expires_at) = 0u;
    }
    state->active_feature_mask = 0u;
    state->expires_at = 0u;
    if (state->expiration != nullptr) {
        PublishPolicy(state, state->expiration);
        state->expiration = nullptr;
    }
    state->disconnect_grace_deadline = 0u;
    state->needs_resync = true;
}

void ArmDisconnectGrace(PolicyState* state, uint64_t now_monotonic) {
    if (state->connection_scoped && !state->disconnect_grace_deadline && HasActivePolicy(state)) {
        state->disconnect_grace_deadline = now_monotonic +
                uint64_t{kNativeDisconnectGraceMs} * kNanosecondsPerMs;
    }
}

bool MaintainDisconnectGrace(PolicyState* state, uint64_t now_monotonic) {
    if (!state->disconnect_grace_deadline || now_monotonic < state->disconnect_grace_deadline) return false;
    RevokeAll(state);
    return true;
}

void AcceptChannel(PolicyState* state) {
    if (!state->connection_scoped) return;
    state->disconnect_grace_deadline = 0u;
    state->needs_resync = false;
}

void ConfigureChannelMode(PolicyState* state, uint32_t profile, uint64_t now_boottime) {
    if (profile == kNativeMonetProfileVersion) {
        state->disconnect_grace_deadline = 0u;
        if (!state->connection_scoped) return;
        state->connection_scoped = false;
    } else if (profile == kNativeMonetProfileV2Clean || profile == kNativeMonetProfileV2NeedsResync) {
        state->connection_scoped = true;
    } else return;
    const uint64_t expiry = state->connection_scoped ? 0u :
            now_boottime + uint64_t{kNativeMonetExpiryMs} * kNanosecondsPerMs;
    for (const auto& slot : kPolicyFeatureSlots) {
        state->*(slot.expires_at) = (state->active_feature_mask & FeatureBit(slot)) ? expiry : 0u;
    }
    state->expires_at = state->expiration ? expiry : 0u;
}

bool BeginPolicyChannel(PolicyState* state, bool authenticated, uint32_t profile, uint64_t now) {
    if (!authenticated || !now) return false;
    ConfigureChannelMode(state, profile, now);
    return true;
}

uint32_t NextChannelProfile(uint32_t current_profile, int32_t reply_status) {
    return current_profile != kNativeMonetProfileVersion && reply_status == 1
            ? kNativeMonetProfileVersion : 0u;
}

void MaintainPolicy(PolicyState* state, uint64_t now) {
#if defined(__ANDROID__)
    ReportMonetImageRecovery(now);
#endif
    for (const auto& slot : kPolicyFeatureSlots) {
        uint64_t& expires = state->*(slot.expires_at);
        if ((expires != 0u && now >= expires) ||
                ((state->active_feature_mask & FeatureBit(slot)) &&
                 __atomic_load_n(slot.installed_flag, __ATOMIC_ACQUIRE) != 1u)) {
            slot.revoke();
            expires = 0u;
            state->active_feature_mask &= ~FeatureBit(slot);
        }
    }
    if (state->expiration != nullptr && state->expires_at != 0u && now >= state->expires_at) {
        PolicyAllocation* expired = state->expiration;
        state->expiration = nullptr;
        state->expires_at = 0u;
        PublishPolicy(state, expired);
    }
    ReclaimDrainedPolicies(state);
}

// Takes ownership only on success. Expiry is allocated before committing so
// memory pressure at the lease boundary cannot leave an old deny list enabled.
bool CommitPolicy(PolicyState* state, PolicyAllocation* next, uint64_t now) {
    // Defense in depth: flags 2 must never reach the ABI consumed by Dart bridges.
    if (next == nullptr || next->policy.flags > 1u ||
            __atomic_load_n(&kh_monet_installed, __ATOMIC_ACQUIRE) != 1u) return false;
    MaintainPolicy(state, now);
    if (state->retired_count >= kMaxRetiredPolicies) return false;
    PolicyAllocation* expiration = nullptr;
    if (next->policy.flags == 1u && next->policy.count != 0u) {
        expiration = state->expiration != nullptr ? state->expiration : AllocatePolicy();
        if (expiration == nullptr) return false;
        expiration->policy.flags = next->policy.flags;
        expiration->policy.foreground = next->policy.foreground;
        expiration->policy.background = next->policy.background;
        expiration->policy.count = 0u;
    } else {
        free(state->expiration);  // This allocation has never been published.
    }
    state->expiration = expiration;
    state->expires_at = !state->connection_scoped && expiration != nullptr
            ? now + uint64_t{kNativeMonetExpiryMs} * kNanosecondsPerMs : 0u;
    PublishPolicy(state, next);
    return true;
}

bool CommitThemeMaterials(PolicyState* state, bool enabled, uint64_t now) {
    MaintainPolicy(state, now);
    if (__atomic_load_n(&kh_theme_materials_installed, __ATOMIC_ACQUIRE) != 1u) return false;
    SetFeatureLease(state, &PolicyState::materials_expires_at, enabled, now);
    __atomic_store_n(&kh_theme_materials_enabled, enabled ? uint32_t{1} : uint32_t{0},
                     __ATOMIC_RELEASE);
    return true;
}

bool CommitThemeMaterialsCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    return CommitThemeMaterials(state, header.foreground == 1u, now);
}

bool CommitLauncherLabelsCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    SetFeatureLease(state, &PolicyState::labels_expires_at, (header.foreground || header.background), now);
    SetLauncherLabelMode(header.foreground, header.background);
    return true;
}

bool CommitDockGlassCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    SetFeatureLease(state, &PolicyState::dock_glass_expires_at, header.foreground, now);
    SetDockGlassEnabled(header.foreground, header.background, header.count);
    return true;
}

bool CommitLauncherGlassCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    const bool accepted = header.flags == kNativeLauncherGlassPairCommand
            ? RequestLauncherGlassPolicy(header.foreground)
            : RequestLauncherGlassStyle(header.foreground);
    if (!accepted) return false;
    SetFeatureLease(state, &PolicyState::launcher_glass_expires_at, header.foreground, now);
    return true;
}

bool CommitIconDimmingCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    if (header.count && !__atomic_load_n(&kh_label_badge_dimming_installed, __ATOMIC_ACQUIRE)) return false;
    SetFeatureLease(state, &PolicyState::icon_dimming_expires_at, (header.foreground || header.count), now);
    SetIconDimming(header.foreground, header.background, header.count);
    return true;
}

bool CommitMamlZipShareCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    const bool enabled = header.foreground == 1u;
    SetFeatureLease(state, &PolicyState::maml_zip_share_expires_at, enabled, now);
    if (enabled) __atomic_store_n(&kh_maml_zip_share_enabled, uint32_t{1}, __ATOMIC_RELEASE);
    else DisableMamlZipShare();
    return true;
}

bool CommitMamlZipReleaseCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    const bool enabled = header.foreground == 1u;
#if defined(__ANDROID__)
    if (enabled && !EnsureMamlZipReleaseWorkerStarted()) return false;
#endif
    SetFeatureLease(state, &PolicyState::maml_zip_release_expires_at, enabled, now);
    __atomic_store_n(&kh_maml_zip_release_enabled, enabled ? uint32_t{1} : uint32_t{0},
                     __ATOMIC_RELEASE);
    return true;
}

bool CommitFolderBlurCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    SetFeatureLease(state, &PolicyState::folder_blur_expires_at, header.foreground, now);
    __atomic_store_n(&kh_folder_blur_enabled, header.foreground, __ATOMIC_RELEASE);
    return true;
}

bool CommitDrawerBlurCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    SetFeatureLease(state, &PolicyState::drawer_blur_expires_at, header.foreground, now);
    __atomic_store_n(&kh_drawer_blur_enabled, header.foreground, __ATOMIC_RELEASE);
    return true;
}
bool CommitDrawerIdleCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    SetFeatureLease(state, &PolicyState::drawer_idle_expires_at, header.foreground, now);
    __atomic_store_n(&kh_drawer_idle_enabled, header.foreground, __ATOMIC_RELEASE);
    return true;
}
bool CommitCarouselIdleCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    SetFeatureLease(state, &PolicyState::carousel_idle_expires_at, header.foreground, now);
    __atomic_store_n(&kh_carousel_idle_enabled, header.foreground, __ATOMIC_RELEASE);
    return true;
}
bool CommitMamlTickerIdleCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    SetFeatureLease(state, &PolicyState::maml_ticker_idle_expires_at, header.foreground, now);
    __atomic_store_n(&kh_maml_ticker_idle_enabled, header.foreground, __ATOMIC_RELEASE);
    return true;
}
bool CommitPadDockCommand(PolicyState*, const RequestHeader& header, uint64_t) {
    if (header.background != 0u &&
        __atomic_load_n(&kh_pad_dock_floating_installed, __ATOMIC_ACQUIRE) != 1u) return false;
    // ValidPadDockTriggerZone guarantees bits 20..31 are 0, atomically clearing bit 20 (blocked).
    __atomic_store_n(&kh_pad_dock_floating_trigger_zone, header.background, __ATOMIC_RELEASE);
    // Live sub-options (bits 1..7, 9..14) update atomically without flipping boot_active mid-process;
    // ignore boot-latched bits (bit 0 enabled / bit 8 floating) so toggling them does not churn Dock glass.
    const uint32_t previous = __atomic_exchange_n(&kh_pad_dock_options, header.foreground, __ATOMIC_ACQ_REL);
    if (((previous ^ header.foreground) & kNativePadDockLiveMask) != 0u &&
            __atomic_load_n(&kh_pad_dock_boot_active, __ATOMIC_ACQUIRE) == 1u &&
            __atomic_load_n(&kh_dock_glass_installed, __ATOMIC_ACQUIRE) == 1u) {
        __atomic_fetch_add(&kh_dock_glass_revision, uint64_t{1}, __ATOMIC_ACQ_REL);
    }
    if (__atomic_load_n(&kh_pad_dock_tablet_installed, __ATOMIC_ACQUIRE) == 1u) {
        const uint32_t next_recent = DecodePadDockRecentCount(header.foreground);
        const uint32_t prev_recent = DecodePadDockRecentCount(previous);
        const bool was_active =
                __atomic_exchange_n(&kh_pad_dock_tablet_recent_active, 1u, __ATOMIC_ACQ_REL) != 0u;
        const bool effective_changed = was_active
                ? (prev_recent != next_recent)
                : (next_recent != kNativePadDockRecentDefault);
        if (effective_changed &&
                __atomic_load_n(&kh_launcher_labels_installed, __ATOMIC_ACQUIRE) == 1u) {
            __atomic_fetch_add(&kh_launcher_label_revision, uint64_t{1}, __ATOMIC_ACQ_REL);
        }
    }
    return true;
}
bool CommitPadRecentsCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    const bool enabled = (header.foreground & kNativePadRecentsEnabledBit) != 0u;
    SetFeatureLease(state, &PolicyState::pad_recents_expires_at, enabled, now);
    SetPadRecentsEnabled(enabled ? 1u : 0u);
    return true;
}
bool CommitSmallFolderScaleCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    const uint32_t pct = header.foreground;
    SetFeatureLease(state, &PolicyState::small_folder_scale_expires_at, pct != kNativeSmallFolderScaleDefaultPct, now);
    const uint32_t prev = __atomic_exchange_n(&kh_small_folder_scale_pct, pct, __ATOMIC_ACQ_REL);
    if (prev != pct && __atomic_load_n(&kh_launcher_labels_installed, __ATOMIC_ACQUIRE) == 1u) {
        __atomic_fetch_add(&kh_launcher_label_revision, uint64_t{1}, __ATOMIC_ACQ_REL);
    }
    return true;
}
bool CommitDrawerBackgroundCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    SetFeatureLease(state, &PolicyState::drawer_bg_expires_at, header.foreground != 0u, now);
    __atomic_store_n(&kh_drawer_bg_options, header.foreground, __ATOMIC_RELEASE);
    return true;
}
bool CommitMamlHdScaleCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    SetFeatureLease(state, &PolicyState::maml_hd_scale_expires_at, header.foreground != kNativeMamlHdScaleSystem, now);
    __atomic_store_n(&kh_maml_hd_scale_mode, header.foreground, __ATOMIC_RELEASE);
    return true;
}
bool CommitSearchCapsuleCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    const uint32_t enabled = header.foreground == 1u ? 1u : 0u;
    SetFeatureLease(state, &PolicyState::search_capsule_expires_at, enabled != 0u, now);
    __atomic_store_n(&kh_search_capsule_enabled, enabled, __ATOMIC_RELEASE);
    return true;
}

bool CommitBgThreadPriorityCommand(PolicyState* state, const RequestHeader& header, uint64_t now) {
    const bool enabled = header.foreground == 1u;
    SetFeatureLease(state, &PolicyState::bg_thread_priority_expires_at, enabled, now);
#if defined(__ANDROID__)
    SetBgThreadPriorityEnabled(enabled);
#else
    __atomic_store_n(&kh_bg_thread_priority_enabled, enabled ? uint32_t{1} : uint32_t{0},
                     __ATOMIC_RELEASE);
#endif
    return true;
}

// A status probe on an authenticated persistent lease. This does not publish
// policy, allocate decode scratch, or renew any deadline.
constexpr uint32_t kConfirmCapabilities = 0x50494e47u;
bool ValidateConfirmation(const RequestHeader& h) {
    return h.background == 0u && h.count == 0u &&
           (h.foreground & kNativePersistentChannelCapability) != 0u;
}

constexpr CommandSpec kCommandSpecs[] = {
    {kConfirmCapabilities, kNativePersistentChannelCapability, ValidateConfirmation, nullptr},
    {0u, kNativeMonetCapability, ValidateMonetDisable, nullptr},
    {1u, kNativeMonetCapability, ValidateMonetPublish, nullptr},
    {kNativeThemeMaterialsCommand, kNativeThemeMaterialsCapability, ValidateThemeMaterials,
     CommitThemeMaterialsCommand},
    {kNativeLauncherLabelsCommand, kNativeLauncherLabelsCapability, ValidateLauncherLabels,
     CommitLauncherLabelsCommand},
    {kNativeDockGlassCommand, kNativeDockGlassCapability, ValidateDockGlass,
     CommitDockGlassCommand},
    {kNativeLauncherGlassCommand, kNativeLauncherGlassCapability, ValidateLauncherGlass,
     CommitLauncherGlassCommand},
    {kNativeLauncherGlassPairCommand, kNativeLauncherGlassPairCapability, ValidateLauncherGlassPair,
     CommitLauncherGlassCommand},
    {kNativeIconDimmingCommand, kNativeIconDimmingCapability, ValidateIconDimming,
     CommitIconDimmingCommand},
    {kNativeMamlZipShareCommand, kNativeMamlZipShareCapability, ValidateThemeMaterials,
     CommitMamlZipShareCommand},
    {kNativeMamlZipReleaseCommand, kNativeMamlZipReleaseCapability, ValidateThemeMaterials,
     CommitMamlZipReleaseCommand},
    {kNativeBgThreadPriorityCommand, kNativeBgThreadPriorityCapability, ValidateThemeMaterials,
     CommitBgThreadPriorityCommand},
    {kNativeFolderBlurCommand, kNativeFolderBlurCapability, ValidateThemeMaterials,
     CommitFolderBlurCommand},
    {kNativeDrawerBlurCommand, kNativeDrawerBlurCapability, ValidateThemeMaterials,
     CommitDrawerBlurCommand},
    {kNativeDrawerIdleCommand, kNativeDrawerIdleCapability, ValidateThemeMaterials,
     CommitDrawerIdleCommand},
    {kNativeCarouselIdleCommand, kNativeCarouselIdleCapability, ValidateThemeMaterials,
     CommitCarouselIdleCommand},
    {kNativePadDockCommand, kNativePadDockCapability, ValidatePadDock,
     CommitPadDockCommand},
    {kNativePadRecentsCommand, kNativePadRecentsCapability, ValidatePadRecents,
     CommitPadRecentsCommand},
    {kNativeSmallFolderScaleCommand, kNativeSmallFolderScaleCapability, ValidateSmallFolderScale,
     CommitSmallFolderScaleCommand},
    {kNativeDrawerBackgroundCommand, kNativeDrawerBackgroundCapability, ValidateDrawerBackground,
     CommitDrawerBackgroundCommand},
    {kNativeMamlHdScaleCommand, kNativeMamlHdScaleCapability, ValidateMamlHdScale,
     CommitMamlHdScaleCommand},
    {kNativeSearchCapsuleCommand, kNativeSearchCapsuleCapability, ValidateThemeMaterials,
     CommitSearchCapsuleCommand},
    {kNativeMamlTickerIdleCommand, kNativeMamlTickerIdleCapability, ValidateThemeMaterials,
     CommitMamlTickerIdleCommand},

};

const CommandSpec* FindCommandSpec(uint32_t opcode) {
    for (const auto& spec : kCommandSpecs) {
        if (spec.opcode == opcode) return &spec;
    }
    return nullptr;
}

// Decode/dispatch is shared with host tests. Material commands allocate no policy
// and cannot reach CommitPolicy/PublishPolicy, including on missing capability.
template <typename Reader, typename Clock, typename Scratch>
bool DispatchRequest(PolicyState* state, Reader read_exactly, Clock now_before_deadline, Scratch get_scratch) {
    RequestHeader header{};
    if (!ReadRequestHeader(read_exactly, &header)) return false;
    const CommandSpec* spec = FindCommandSpec(header.flags);
    if (spec == nullptr) return false;
    if (header.flags == kConfirmCapabilities) {
        const uint64_t now = now_before_deadline();
        if (!now) return false;
        MaintainPolicy(state, now);
        if (header.foreground != GreetingCapabilities()) return false;
#if defined(__ANDROID__)
        // Single channel worker. Record the first reuse only, never a line per probe.
        static bool confirmed = false;
        if (!confirmed) {
            __android_log_print(ANDROID_LOG_INFO, "KeiHomeMonet",
                    "persistent capability confirmation accepted");
            confirmed = true;
        }
#endif
        return true;
    }
    if (spec->commit != nullptr) {
        const uint64_t now = now_before_deadline();
        if (now == 0u) return false;
        MaintainPolicy(state, now);
        if ((InstalledCapabilities() & spec->capability) == 0u) return false;
        return spec->commit(state, header, now);
    }
    if ((InstalledCapabilities() & spec->capability) == 0u) return false;
    NativeMonetPolicy* decoded = get_scratch();
    if (!ReadPolicyBody(read_exactly, header, decoded)) return false;
    const uint64_t now = now_before_deadline();
    if (now == 0u) return false;
    MaintainPolicy(state, now);
    if (__atomic_load_n(&kh_monet_installed, __ATOMIC_ACQUIRE) != 1u) return false;
    const NativeMonetPolicy* current = __atomic_load_n(&kh_monet_policy, __ATOMIC_RELAXED);
    if (current != nullptr && PolicyEqual(current, decoded)) {
        if (decoded->flags == 1u && decoded->count != 0u) {
            if (state->expiration != nullptr) {
                state->expires_at = state->connection_scoped ? 0u : now + uint64_t{kNativeMonetExpiryMs} * kNanosecondsPerMs;
                return true;
            }
        } else if (state->expiration == nullptr && state->expires_at == 0u) {
            return true;
        }
    }
    PolicyAllocation* next = AllocatePolicy();
    if (next == nullptr) return false;
    next->policy.flags = decoded->flags;
    next->policy.foreground = decoded->foreground;
    next->policy.background = decoded->background;
    next->policy.count = decoded->count;
    for (uint32_t i = 0u; i < decoded->count; ++i) {
        const uint32_t len = decoded->entries[i].len;
        next->policy.entries[i].len = len;
        memcpy(next->policy.entries[i].name, decoded->entries[i].name, len + 1u);
    }
    if (CommitPolicy(state, next, now)) return true;
    free(next);
    return false;
}

template <typename Reader, typename Clock>
bool ReadAndCommitRequest(PolicyState* state, Reader read_exactly, Clock now_before_deadline,
                          NativeMonetPolicy* scratch = nullptr) {
    PolicyAllocation* temporary = nullptr;
    const bool accepted = DispatchRequest(state, read_exactly, now_before_deadline, [&] {
        if (scratch != nullptr) return scratch;
        temporary = AllocatePolicy();
        return temporary != nullptr ? &temporary->policy : nullptr;
    });
    free(temporary);
    return accepted;
}

uint64_t NextMaintenanceWake(const PolicyState* state, uint64_t deadline) {
    for (const auto& slot : kPolicyFeatureSlots) {
        const uint64_t expires = state->*(slot.expires_at);
        if (expires != 0u && (!deadline || expires < deadline)) deadline = expires;
    }
    if (state->expires_at && (!deadline || state->expires_at < deadline)) {
        deadline = state->expires_at;
    }
    return deadline;
}

#if defined(__linux__)

constexpr uint32_t kServerStopped = 0u;
constexpr uint32_t kServerRunning = 1u;
pthread_mutex_t g_start_lock = PTHREAD_MUTEX_INITIALIZER;
uint32_t g_server_state = kServerStopped;
pid_t g_server_pid = 0;
int g_capability_wake_fd = -1;

struct ServerState {
    PolicyState policies;
    NativeMonetPolicy* decode_scratch;
    pid_t pid;
    uid_t uid;
};

enum ChannelStage {
    kChannelOk, kChannelNoService, kChannelAssociateFailed, kChannelTransactFailed,
    kChannelReplyRejected, kChannelNoFd, kChannelGreetingFailed, kChannelPeerAuthFailed,
};

struct ChannelAttempt {
    ChannelStage stage = kChannelNoService;
    int32_t code = 0;
    int32_t reply_status = 0;
    PeerOrigin origin = PeerOrigin::Unverified;
};

#if defined(__ANDROID__)
pthread_mutex_t g_package_binder_lock = PTHREAD_MUTEX_INITIALIZER;

AIBinder* AcquireAssociatedPackageBinder(ChannelStage* stage_out) {
    constexpr char kDescriptor[] = "android.content.pm.IPackageManager";
    using CheckService = AIBinder* (*)(const char*);
    using GetDescriptor = const char* (*)(const AIBinder_Class*);
    static CheckService check_service = nullptr;
    static GetDescriptor get_descriptor = nullptr;
    static AIBinder_Class* channel_class = nullptr;
    pthread_mutex_lock(&g_package_binder_lock);
    if (check_service == nullptr) {
        void* library = dlopen("libbinder_ndk.so", RTLD_NOW | RTLD_NOLOAD);
        if (library != nullptr) {
            check_service = reinterpret_cast<CheckService>(
                    dlsym(library, "AServiceManager_checkService"));
            get_descriptor = reinterpret_cast<GetDescriptor>(
                    dlsym(library, "AIBinder_Class_getDescriptor"));
            // DT_NEEDED retains this library for the resident payload lifetime.
            dlclose(library);
        }
    }
    if (channel_class == nullptr) {
        channel_class = AIBinder_Class_define(kDescriptor,
                [](void* data) -> void* { return data; }, [](void*) {},
                [](AIBinder*, transaction_code_t, const AParcel*, AParcel*) {
                    return static_cast<binder_status_t>(STATUS_UNKNOWN_TRANSACTION);
                });
    }
    CheckService fn_check = check_service;
    GetDescriptor fn_desc = get_descriptor;
    AIBinder_Class* cls = channel_class;
    pthread_mutex_unlock(&g_package_binder_lock);

    AIBinder* service = fn_check != nullptr ? fn_check("package") : nullptr;
    if (service == nullptr) {
        if (stage_out) *stage_out = kChannelNoService;
        return nullptr;
    }
    if (!AIBinder_isRemote(service)) {
        AIBinder_decStrong(service);
        if (stage_out) *stage_out = kChannelAssociateFailed;
        return nullptr;
    }
    const AIBinder_Class* existing = AIBinder_getClass(service);
    const char* descriptor = existing != nullptr && fn_desc != nullptr
            ? fn_desc(existing) : nullptr;
    const bool already_associated = descriptor != nullptr && strcmp(descriptor, kDescriptor) == 0;
    if (!already_associated && (cls == nullptr || !AIBinder_associateClass(service, cls))) {
        AIBinder_decStrong(service);
        if (stage_out) *stage_out = kChannelAssociateFailed;
        return nullptr;
    }
    return service;
}
#endif

// The platform forbids new system_server <-> app socket connections. Binder
// may transfer an already connected pair instead. The private transaction is
// authenticated by the Java hook before allocation; ordinary PackageManager
// calls retain their original behavior. No service or SELinux rule is added.
int OpenPolicyChannel(uint32_t profile, ChannelAttempt* out) {
#if defined(__ANDROID__)
    constexpr transaction_code_t kOpenChannel = 0x4b484du;
    AIBinder* service = AcquireAssociatedPackageBinder(&out->stage);
    if (service == nullptr) return -1;

    int result = -1;
    AParcel* request = nullptr;
    AParcel* reply = nullptr;
    out->stage = kChannelTransactFailed;
    auto& code = out->code;
    if ((code = AIBinder_prepareTransaction(service, &request)) == STATUS_OK &&
            (code = AParcel_writeInt32(request, kNativeMonetMagic)) == STATUS_OK &&
            (code = AParcel_writeInt32(request, kNativeMonetProtocolVersion)) == STATUS_OK &&
            (code = AParcel_writeInt32(request, static_cast<int32_t>(getuid()))) == STATUS_OK &&
            (code = AParcel_writeInt32(request, profile)) == STATUS_OK &&
            (code = AIBinder_transact(service, kOpenChannel, &request, &reply, 0)) == STATUS_OK) {
        out->stage = kChannelReplyRejected;
        int32_t exception = -1, magic = 0, version = 0;
        if ((code = AParcel_readInt32(reply, &exception)) == STATUS_OK && exception != 0) {
            code = exception;
        } else if (code == STATUS_OK &&
                (code = AParcel_readInt32(reply, &magic)) == STATUS_OK &&
                static_cast<uint32_t>(magic) == kNativeMonetMagic &&
                (code = AParcel_readInt32(reply, &version)) == STATUS_OK &&
                version == kNativeMonetProtocolVersion &&
                (code = AParcel_readInt32(reply, &out->reply_status)) == STATUS_OK &&
                out->reply_status == 0) {
            code = AParcel_readParcelFileDescriptor(reply, &result);
            if (code != STATUS_OK || result < 0) {
                if (result >= 0) close(result);
                result = -1;
                out->stage = kChannelNoFd;
            } else if (AParcel_getDataPosition(reply) != AParcel_getDataSize(reply)) {
                close(result);
                result = -1;
                out->stage = kChannelReplyRejected;
            } else {
                out->origin = PeerOrigin::PackageBinderReply;
                out->stage = kChannelOk;
            }
        }
    }
    if (request != nullptr) AParcel_delete(request);
    if (reply != nullptr) AParcel_delete(reply);
    AIBinder_decStrong(service);
    return result;
#else
    (void)profile;
    (void)out;
    return -1;
#endif
}

int RequestPolicyChannel(uint32_t profile, uint32_t* negotiated_profile, ChannelAttempt* out) {
    do {
        *out = ChannelAttempt{};
        const int fd = OpenPolicyChannel(profile, out);
        if (fd >= 0) {
            *negotiated_profile = profile;
            return fd;
        }
        profile = NextChannelProfile(profile, out->reply_status);
    } while (profile != 0u);
    return -1;
}

struct PeerSecurity {
    char context[128]{};
    socklen_t length = sizeof(context);
    int error = 0;
};

PeerSec ReadPeerSec(int fd, PeerSecurity* security) {
    const int rc = getsockopt(fd, SOL_SOCKET, SO_PEERSEC, security->context, &security->length);
    security->error = rc == 0 ? 0 : errno;
    return ClassifyPeerSec(rc, security->error, security->context, security->length);
}

bool SelfHasSelinuxContext() {
    FILE* file = fopen("/proc/self/attr/current", "re");
    if (!file) return false;
    char label[256]{};
    const bool read = fgets(label, sizeof(label), file) != nullptr;
    fclose(file);
    return read && HasLabeledSelfContext(label);
}

struct SelfProbe {
    PeerSec security = PeerSec::Other;
    bool selinux_active = false;
};

SelfProbe ProbeSocketpair() {
    int pair[2];
    if (socketpair(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0, pair) != 0) return {};
    PeerSecurity info;
    const PeerSec security = ReadPeerSec(pair[0], &info);
    close(pair[0]);
    close(pair[1]);
    return {security, security == PeerSec::NoProtoOpt && SelfHasSelinuxContext()};
}

// Only the specialized launcher's single policy worker calls this function.
bool AuthenticatePeer(int fd, PeerOrigin origin) {
    static utsname kernel{};
    static const bool legacy = uname(&kernel) == 0 && IsLegacySocketpairPeersecKernel(kernel.release);
    int domain = 0, type = 0;
    auto option = [fd](int key, int* value) {
        socklen_t n = sizeof(*value);
        return getsockopt(fd, SOL_SOCKET, key, value, &n) == 0 && n == sizeof(*value);
    };
    sockaddr_un address{};
    socklen_t size = sizeof(address);
    const bool socket_ok = option(SO_DOMAIN, &domain) && option(SO_TYPE, &type) &&
            getpeername(fd, reinterpret_cast<sockaddr*>(&address), &size) == 0 &&
            ValidPeerSocket(domain, type, address.sun_family, size);
    ucred cred{};
    socklen_t length = sizeof(cred);
    const bool exact = getsockopt(fd, SOL_SOCKET, SO_PEERCRED, &cred, &length) == 0 &&
            length == sizeof(cred);
    const bool credentials_ok = ValidPeerCredentials(exact, cred.uid, cred.gid, cred.pid, getpid());
    PeerSecurity info;
    const PeerSec peer = ReadPeerSec(fd, &info);
    SelfProbe probe;
    if (socket_ok && credentials_ok && legacy && origin == PeerOrigin::PackageBinderReply &&
            (peer == PeerSec::Unlabeled || peer == PeerSec::NoProtoOpt)) {
        static const SelfProbe cached = ProbeSocketpair();
        probe = cached;
    }
    const bool accepted = DecidePeerAuthentication(socket_ok, credentials_ok, peer, legacy,
            origin, probe.security, probe.selinux_active);
#if defined(__ANDROID__)
    static bool warned = false, audited = false;
    if ((!accepted && !warned) || (accepted && peer != PeerSec::SystemServer && !audited)) {
        (accepted ? audited : warned) = true;
        unsigned count = info.length < sizeof(info.context) ? info.length : sizeof(info.context);
        if (info.error == 0 && count > 0 && info.context[count - 1] == '\0') --count;
        for (unsigned i = 0; i < count; ++i) {
            char& c = info.context[i];
            if (c < 32 || c > 126) c = '?';
        }
        __android_log_print(accepted ? ANDROID_LOG_INFO : ANDROID_LOG_WARN, "KeiHomeMonet",
                "policy peer %s kernel=%s pid=%d uid=%u gid=%u errno=%d len=%u context=%.*s",
                accepted ? "legacy fallback" : "rejected", kernel.release, cred.pid, cred.uid,
                cred.gid, info.error, info.length, info.error ? 0 : static_cast<int>(count), info.context);
    }
#endif
    return accepted;
}

#endif  // defined(__linux__)

#if defined(__linux__) || defined(__APPLE__)
uint64_t NowNs() {
    timespec now{};
    // Include device suspend in lease age; Android supplies CLOCK_BOOTTIME.
#if defined(__linux__)
    constexpr auto clock = CLOCK_BOOTTIME;
#else
    constexpr auto clock = CLOCK_MONOTONIC;
#endif
    if (clock_gettime(clock, &now) != 0) return 0u;
    return static_cast<uint64_t>(now.tv_sec) * 1000000000u +
            static_cast<uint64_t>(now.tv_nsec);
}

uint64_t NowMonotonicNs() {
    timespec now{};
    if (clock_gettime(CLOCK_MONOTONIC, &now) != 0) return 0u;
    return static_cast<uint64_t>(now.tv_sec) * 1000000000u + static_cast<uint64_t>(now.tv_nsec);
}

uint64_t ClampToGrace(const PolicyState* state, uint64_t delay, uint64_t monotonic) {
    const uint64_t end = state->disconnect_grace_deadline;
    if (!end) return delay;
    const uint64_t remaining = end > monotonic ? end - monotonic : 0u;
    return !delay || remaining < delay ? remaining : delay;
}

int PollTimeoutMs(const PolicyState* state, uint64_t now, uint64_t monotonic,
                  bool has_deadline, uint64_t deadline) {
    const uint64_t wake = NextMaintenanceWake(state, has_deadline ? deadline : 0u);
    if (wake && wake <= now) return 0;
    uint64_t delay = wake ? wake - now : 0u;
    if (state->retired && (!delay || delay > 10u * kNanosecondsPerMs)) delay = 10u * kNanosecondsPerMs;
    if (!delay && !state->disconnect_grace_deadline) return -1;
    delay = ClampToGrace(state, delay, monotonic);
    const uint64_t max_ms = static_cast<uint64_t>(INT_MAX);
    const uint64_t ms = delay / kNanosecondsPerMs + ((delay % kNanosecondsPerMs) != 0u ? 1u : 0u);
    return ms > max_ms ? INT_MAX : static_cast<int>(ms);
}

enum class WaitResult { Ready, Timeout, Failed, CapabilityChanged };

void DispatchSearchCapsuleLaunch() {
#if defined(__ANDROID__)
    constexpr transaction_code_t kSearchCapsuleAction = 0x4b484fu;
    constexpr int32_t kSearchCapsuleRequestKind = 3;
    ChannelStage stage = kChannelNoService;
    AIBinder* service = AcquireAssociatedPackageBinder(&stage);
    if (service == nullptr) return;
    AParcel* request = nullptr;
    AParcel* reply = nullptr;
    if (AIBinder_prepareTransaction(service, &request) == STATUS_OK &&
            AParcel_writeInt32(request, kNativeMonetMagic) == STATUS_OK &&
            AParcel_writeInt32(request, kNativeMonetProtocolVersion) == STATUS_OK &&
            AParcel_writeInt32(request, static_cast<int32_t>(getuid())) == STATUS_OK &&
            AParcel_writeInt32(request, kSearchCapsuleRequestKind) == STATUS_OK) {
        AIBinder_transact(service, kSearchCapsuleAction, &request, &reply, 0);
    }
    if (request != nullptr) AParcel_delete(request);
    if (reply != nullptr) AParcel_delete(reply);
    AIBinder_decStrong(service);
#endif
}

void DrainSearchCapsuleEventfd(int efd) {
    if (efd < 0) return;
    uint64_t count = 0u;
    const ssize_t n = read(efd, &count, sizeof(count));
    if (n == static_cast<ssize_t>(sizeof(count)) && count > 0u) {
        DispatchSearchCapsuleLaunch();
    }
}

WaitResult WaitForFd(int fd, short events, bool has_deadline, uint64_t deadline,
                     PolicyState* policies, uint32_t expected_capabilities = 0u,
                     bool check_capabilities = false) {
    for (;;) {
#if defined(__ANDROID__)
        PrepareMamlZipReleaseWorker();
#endif
        const uint64_t now = NowNs();
        if (now == 0u) return WaitResult::Failed;
        MaintainPolicy(policies, now);
        const uint64_t monotonic = NowMonotonicNs();
        if (monotonic == 0u) return WaitResult::Failed;
        // A clean greeting cannot represent policies revoked while waiting for adoption.
        if (MaintainDisconnectGrace(policies, monotonic)) return WaitResult::Failed;
        if (check_capabilities && GreetingCapabilities() != expected_capabilities) {
            return WaitResult::CapabilityChanged;
        }
        if (has_deadline && now >= deadline) return WaitResult::Timeout;
        const int timeout = PollTimeoutMs(policies, now, monotonic, has_deadline, deadline);
        const int efd = __atomic_load_n(&kh_search_capsule_eventfd, __ATOMIC_ACQUIRE);
#if defined(__linux__)
        const int wake_fd = check_capabilities
                ? __atomic_load_n(&g_capability_wake_fd, __ATOMIC_ACQUIRE) : -1;
#else
        const int wake_fd = -1;
#endif
        pollfd fds[3] = {{fd, events, 0}, {-1, POLLIN, 0}, {-1, POLLIN, 0}};
        nfds_t nfds = 1u;
        int sc_index = -1;
        int wake_index = -1;
        if (efd >= 0) {
            sc_index = static_cast<int>(nfds);
            fds[nfds++] = {efd, POLLIN, 0};
        }
        if (wake_fd >= 0) {
            wake_index = static_cast<int>(nfds);
            fds[nfds++] = {wake_fd, POLLIN, 0};
        }
        const int result = poll(fds, nfds, timeout);
        if (result < 0 && errno == EINTR) continue;
        if (result < 0) return WaitResult::Failed;
        if (result == 0) continue;
        if (sc_index >= 0 && (fds[sc_index].revents & POLLIN) != 0) {
            DrainSearchCapsuleEventfd(efd);
        }
        if (wake_index >= 0 && (fds[wake_index].revents & POLLIN) != 0) {
            uint64_t ignored = 0u;
            const ssize_t drained = read(wake_fd, &ignored, sizeof(ignored));
            (void)drained;
            if (check_capabilities && GreetingCapabilities() != expected_capabilities) {
                return WaitResult::CapabilityChanged;
            }
        }
        // A peer can close after sending its request: drain readable bytes even
        // when POLLHUP is also set, then let recv report EOF on an incomplete one.
        if ((fds[0].revents & events) != 0) return WaitResult::Ready;
        if ((fds[0].revents & (POLLERR | POLLHUP | POLLNVAL)) != 0) {
            return WaitResult::Failed;
        }
    }
}

bool BeforeIoDeadline(uint64_t deadline, PolicyState* policies) {
    const uint64_t now = NowNs();
    if (now == 0u || now >= deadline) return false;
    MaintainPolicy(policies, now);
    return true;
}

class BufferedSocketReader {
public:
    BufferedSocketReader(int fd, PolicyState* policies) : fd_(fd), policies_(policies) {}

    bool HasBuffered() const { return offset_ < size_; }

    bool EnsureBuffered(uint64_t deadline) {
        while (!HasBuffered()) {
            if (!BeforeIoDeadline(deadline, policies_)) return false;
            const ssize_t n = recv(fd_, buffer_, sizeof(buffer_), MSG_DONTWAIT);
            if (n < 0 && errno == EINTR) continue;
            if (n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
                if (WaitForFd(fd_, POLLIN, true, deadline, policies_) != WaitResult::Ready) return false;
                continue;
            }
            if (n <= 0) return false;
            size_ = static_cast<size_t>(n);
            offset_ = 0u;
        }
        return true;
    }

    bool ReadExactly(void* output, size_t length, uint64_t deadline) {
        auto* bytes = static_cast<uint8_t*>(output);
        while (length != 0u) {
            if (!EnsureBuffered(deadline)) return false;
            const size_t available = size_ - offset_;
            const size_t copied = length < available ? length : available;
            memcpy(bytes, buffer_ + offset_, copied);
            bytes += copied;
            offset_ += copied;
            length -= copied;
        }
        return true;
    }

private:
    int fd_;
    PolicyState* policies_;
    uint8_t buffer_[4096];
    size_t offset_ = 0u;
    size_t size_ = 0u;
};

bool Transfer(int fd, const uint8_t* bytes, size_t length, uint64_t deadline, PolicyState* policies) {
#if defined(MSG_NOSIGNAL)
    constexpr int kSendFlags = MSG_NOSIGNAL | MSG_DONTWAIT;
#else
    constexpr int kSendFlags = MSG_DONTWAIT;
#endif
    while (length != 0u) {
        if (!BeforeIoDeadline(deadline, policies)) return false;
        const ssize_t n = send(fd, bytes, length, kSendFlags);
        if (n < 0 && errno == EINTR) continue;
        if (n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
            if (WaitForFd(fd, POLLOUT, true, deadline, policies) != WaitResult::Ready) return false;
            continue;
        }
        if (n <= 0) return false;
        bytes += n;
        length -= static_cast<size_t>(n);
    }
    return true;
}
#endif

#if defined(__linux__)
bool HandleConnection(ServerState* server, int fd, uint64_t accepted_at,
                      bool* rejected_out = nullptr, bool* empty_out = nullptr) {
    if (rejected_out) *rejected_out = false;
    if (empty_out) *empty_out = false;
    const timeval timeout{1, 0};
    if (setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &timeout, sizeof(timeout)) != 0 ||
            setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &timeout, sizeof(timeout)) != 0) {
        return false;
    }
    const uint64_t greeting_deadline = accepted_at +
            uint64_t{kNativeMonetIoTimeoutMs} * kNanosecondsPerMs;
    const uint32_t advertised_capabilities = GreetingCapabilities();
    uint8_t greeting[16];
    WriteLe32(greeting, kNativeMonetMagic);
    WriteLe32(greeting + 4u, kNativeMonetProtocolVersion);
    WriteLe32(greeting + 8u, server->uid);
    WriteLe32(greeting + 12u, advertised_capabilities);
    if (!Transfer(fd, greeting, sizeof(greeting), greeting_deadline, &server->policies)) {
        return false;
    }
#if defined(__ANDROID__)
    static bool logged_greeting = false;
    if (!logged_greeting) {
        __android_log_print(ANDROID_LOG_INFO, "KeiHomeMonet",
                "policy greeting sent: pid=%d capabilities=0x%x", server->pid, advertised_capabilities);
        logged_greeting = true;
    }
#endif
    BufferedSocketReader reader(fd, &server->policies);
    bool accepted_any = false;
    bool rejected = false;
    bool capability_changed = false;
    for (;;) {
        const uint64_t idle_start = NowNs();
        if (idle_start == 0u) break;
        if (!reader.HasBuffered()) {
            const WaitResult waited = WaitForFd(fd, POLLIN, !server->policies.connection_scoped,
                    idle_start + 60000u * kNanosecondsPerMs, &server->policies,
                    advertised_capabilities, true);
            if (waited == WaitResult::CapabilityChanged) {
                capability_changed = true;
                break;
            }
            if (waited != WaitResult::Ready) break;
        }
        const uint64_t request_start = NowNs();
        if (request_start == 0u) break;
        const uint64_t deadline = request_start + uint64_t{kNativeMonetIoTimeoutMs} * kNanosecondsPerMs;
        if (!reader.EnsureBuffered(deadline)) break;  // EOF between requests is a clean disconnect.
        bool grace_revoked = false;
        const bool accepted = DispatchRequest(&server->policies,
                [&](void* bytes, size_t length) { return reader.ReadExactly(bytes, length, deadline); },
                [&] {
                    const uint64_t now = NowNs();
                    const uint64_t mono = NowMonotonicNs();
                    if (mono == 0u || MaintainDisconnectGrace(&server->policies, mono)) {
                        grace_revoked = true;
                        return uint64_t{0};
                    }
                    return now < deadline ? now : uint64_t{0};
                }, [&] {
                    if (server->decode_scratch == nullptr) {
                        server->decode_scratch = static_cast<NativeMonetPolicy*>(calloc(1u, sizeof(NativeMonetPolicy)));
                    }
                    return server->decode_scratch;
                });
        // Never send ACK=1 after disconnect-grace revocation (would trigger SetPadDock legacy strip).
        if (grace_revoked) break;
        uint8_t ack[12];
        WriteLe32(ack, kNativeMonetMagic);
        WriteLe32(ack + 4u, kNativeMonetProtocolVersion);
        WriteLe32(ack + 8u, accepted ? 0u : 1u);
        if (!accepted) rejected = true;
        else if (!accepted_any) {
            AcceptChannel(&server->policies);
            accepted_any = true;
        }
        if (!Transfer(fd, ack, sizeof(ack), deadline, &server->policies) || !accepted) break;
        // Close after ACK if a lazy library (e.g. librust_maml_sdk) installed new hooks so the
        // next connection advertises the updated capability bitmask immediately.
        if (GreetingCapabilities() != advertised_capabilities) {
            capability_changed = true;
            break;
        }
    }
    if (rejected_out) *rejected_out = rejected;
    if (empty_out) {
        if (server->policies.connection_scoped) {
            *empty_out = !accepted_any && !rejected && !capability_changed;
        } else {
            const uint64_t ended_at = NowNs();
            *empty_out = !accepted_any && !rejected && !capability_changed &&
                    (ended_at <= accepted_at || (ended_at - accepted_at) < 250u * kNanosecondsPerMs);
        }
    }
    return true;
}

void* PolicyWorker(void* data) {
    auto* server = static_cast<ServerState*>(data);
    if (getpid() == server->pid && getuid() == server->uid && IsLauncherProcess()) {
        uint32_t retry_ms = kMinPolicyRetryMs;
        uint32_t auth_retry_ms = 1000u;
        uint32_t consecutive_empty = 0u;
#if defined(__ANDROID__)
        ChannelAttempt last_attempt{kChannelOk};
#endif
        for (;;) {
#if defined(__ANDROID__)
            // This worker exists only after launcher specialization. Starting
            // ZIP cleanup here avoids thread/TLS setup on a Dart UI release.
            PrepareMamlZipReleaseWorker();
            PrepareBgThreadPriorityOwner();
#endif
            const uint64_t now = NowNs();
            if (now == 0u) break;
            MaintainPolicy(&server->policies, now);
            auto& policies = server->policies;
            MaintainDisconnectGrace(&policies, NowMonotonicNs());
            ChannelAttempt attempt;
            // Status-only launchers (GreetingCapabilities() == 0) cannot persist or confirm a v2
            // session; keep them on v1 so they never spin resyncEpoch on every probe.
            const uint32_t profile = (GreetingCapabilities() & kNativePersistentChannelCapability) == 0u
                    ? kNativeMonetProfileVersion
                    : (policies.needs_resync ? kNativeMonetProfileV2NeedsResync : kNativeMonetProfileV2Clean);
            uint32_t negotiated = 0u;
            const int connection = RequestPolicyChannel(profile, &negotiated, &attempt);
            const uint64_t accepted_at = NowNs();
            MaintainPolicy(&policies, accepted_at);
            const uint64_t accepted_mono = NowMonotonicNs();
            const bool revoked = accepted_mono == 0u || MaintainDisconnectGrace(&policies, accepted_mono);
            bool rejected = false;
            bool empty = false;
            if (connection >= 0) {
                const bool authenticated = AuthenticatePeer(connection, attempt.origin);
                if (!authenticated) {
                    attempt.stage = kChannelPeerAuthFailed;
                } else {
                    auth_retry_ms = 1000u;
                    attempt.stage = kChannelGreetingFailed;
                }
                if (BeginPolicyChannel(&policies, authenticated && !revoked, negotiated, accepted_at)) {
                    if (HandleConnection(server, connection, accepted_at, &rejected, &empty)) {
                        attempt.stage = kChannelOk;
                    }
                    MaintainPolicy(&policies, NowNs());
                    const uint64_t disconnected = NowMonotonicNs();
                    MaintainDisconnectGrace(&policies, disconnected);
                    ArmDisconnectGrace(&policies, disconnected);
                }
                close(connection);  // Only the worker owns accepted descriptors.
            }
#if defined(__ANDROID__)
            if (attempt.stage != kChannelOk && attempt.stage != kChannelPeerAuthFailed &&
                    (attempt.stage != last_attempt.stage ||
                    attempt.code != last_attempt.code || attempt.reply_status != last_attempt.reply_status)) {
                constexpr const char* stages[] = {
                    "ok", "package service unavailable", "class association failed", "transaction failed",
                    "reply rejected", "missing FD", "greeting failed",
                };
                __android_log_print(ANDROID_LOG_WARN, "KeiHomeMonet",
                        "policy channel: %s code=%d broker_status=%d",
                        stages[attempt.stage], attempt.code, attempt.reply_status);
            }
            last_attempt = attempt;
#endif
            if (attempt.stage == kChannelOk) {
                consecutive_empty = empty ? (consecutive_empty + 1u) : 0u;
                // Allow normal greeting-only probes to reconnect immediately, but back off
                // if a peer repeatedly disconnects empty or sends rejected requests.
                if (!rejected && consecutive_empty < 4u) {
                    retry_ms = kMinPolicyRetryMs;
                    continue;
                }
            } else {
                consecutive_empty = 0u;
            }
            // A retiring Java owner closes its pair and temporarily rejects acquisition.
            const uint64_t after_request = NowNs();
            if (after_request == 0u) break;
            MaintainPolicy(&server->policies, after_request);
            if (attempt.reply_status == kBrokerStatusBusy) retry_ms = kMinPolicyRetryMs;
            const bool auth_failure = attempt.stage == kChannelPeerAuthFailed;
            const uint32_t retry_delay_ms = auth_failure ? auth_retry_ms : retry_ms;
            const uint64_t delay_ns = ClampToGrace(&policies, NextMaintenanceWake(&policies,
                    after_request + retry_delay_ms * kNanosecondsPerMs) - after_request, NowMonotonicNs());
            const int efd = __atomic_load_n(&kh_search_capsule_eventfd, __ATOMIC_ACQUIRE);
            if (efd >= 0) {
                pollfd wake_fd{efd, POLLIN, 0};
                const int wait_ms = static_cast<int>((delay_ns + kNanosecondsPerMs - 1u) / kNanosecondsPerMs);
                if (poll(&wake_fd, 1u, wait_ms) > 0 && (wake_fd.revents & POLLIN) != 0) {
                    DrainSearchCapsuleEventfd(efd);
                }
            } else {
                timespec delay{static_cast<time_t>(delay_ns / 1000000000u),
                               static_cast<long>(delay_ns % 1000000000u)};
                nanosleep(&delay, nullptr);
            }
            if (auth_failure) auth_retry_ms = NextPeerAuthRetryMs(auth_retry_ms);
            else retry_ms = NextPolicyRetryMs(retry_ms, attempt.reply_status);
        }
    }
    free(server->decode_scratch);
    free(server->policies.expiration);
    server->policies.expiration = nullptr;
    for (const auto& slot : kPolicyFeatureSlots) {
        slot.revoke();
        server->policies.*(slot.expires_at) = 0u;
    }
    PublishPolicy(&server->policies, nullptr);
    // With the public pointer null, new readers cannot prolong access to an old
    // snapshot. Wait without holding any socket; process exit needs no action.
    while (server->policies.retired != nullptr) {
        timespec delay{0, 1000000};
        nanosleep(&delay, nullptr);
        ReclaimDrainedPolicies(&server->policies);
    }
    free(server);
    __atomic_store_n(&g_server_state, kServerStopped, __ATOMIC_RELEASE);
    return nullptr;
}

bool StartLocked() {
    const uint32_t state = __atomic_load_n(&g_server_state, __ATOMIC_ACQUIRE);
    if (state != kServerStopped) {
        if (state == kServerRunning && g_server_pid == getpid()) {
            const int wake_fd = __atomic_load_n(&g_capability_wake_fd, __ATOMIC_ACQUIRE);
            if (wake_fd >= 0) {
                const uint64_t one = 1u;
                const ssize_t written = write(wake_fd, &one, sizeof(one));
                (void)written;
            }
            return true;
        }
        return false;
    }
    if (NowNs() == 0u) return false;
    if (__atomic_load_n(&g_capability_wake_fd, __ATOMIC_ACQUIRE) < 0) {
        const int wake_fd = eventfd(0u, EFD_NONBLOCK | EFD_CLOEXEC);
        if (wake_fd >= 0) __atomic_store_n(&g_capability_wake_fd, wake_fd, __ATOMIC_RELEASE);
    }
    auto* server = static_cast<ServerState*>(calloc(1u, sizeof(ServerState)));
    if (server == nullptr) return false;
    server->policies.needs_resync = true;
    server->pid = getpid();
    server->uid = getuid();
    pthread_attr_t attributes{};
    const bool attributes_ready = pthread_attr_init(&attributes) == 0;
    const bool detached = attributes_ready &&
            pthread_attr_setdetachstate(&attributes, PTHREAD_CREATE_DETACHED) == 0;
    pthread_t thread{};
    g_server_pid = server->pid;
    // The start mutex prevents another caller observing running before create
    // returns. Do not overwrite a failure already reported by a fast worker.
    __atomic_store_n(&g_server_state, kServerRunning, __ATOMIC_RELEASE);
    const int result = detached ? pthread_create(&thread, &attributes, PolicyWorker, server)
                                : EINVAL;
    if (attributes_ready) pthread_attr_destroy(&attributes);
    if (result != 0) {
        free(server);
        __atomic_store_n(&g_server_state, kServerStopped, __ATOMIC_RELEASE);
        return false;
    }
    return __atomic_load_n(&g_server_state, __ATOMIC_ACQUIRE) == kServerRunning;
}

#endif  // defined(__linux__)
}  // namespace

const char* LauncherProcessName() {
#if defined(__linux__)
    char name[64] = {};
    FILE* file = fopen("/proc/self/cmdline", "re");
    if (!file) return nullptr;
    const size_t length = fread(name, 1u, sizeof(name), file);
    fclose(file);
    return LauncherProcessNameFromCmdline(name, length);
#endif
    return nullptr;
}

bool IsLauncherProcess() {
    return LauncherProcessName() != nullptr;
}

bool FetchPadDockBootstrapConfig(uint32_t* out_options, uint32_t* out_trigger_zone) {
    if (out_trigger_zone) *out_trigger_zone = 0u;
    *out_options = kNativePadDockDefaultOptions;
#if defined(__ANDROID__)
    if (!IsLauncherProcess()) return false;
    constexpr transaction_code_t kPadDockBootstrap = 0x4b484eu;
    constexpr int kMaxAttempts = 4;
    constexpr int kMaxDowngrades = 3;
    constexpr long kBackoffNs[kMaxAttempts] = {
        50L * 1000000L, 100L * 1000000L, 200L * 1000000L, 0L,
    };
    int32_t request_kind = kPadDockBootstrapV4Kind;
    int downgrades = 0;

    for (int attempt = 0; attempt < kMaxAttempts; ++attempt) {
        ChannelStage stage = kChannelNoService;
        AIBinder* service = AcquireAssociatedPackageBinder(&stage);
        if (service == nullptr) {
            if (stage == kChannelNoService && attempt + 1 < kMaxAttempts) {
                timespec delay{0, kBackoffNs[attempt]};
                nanosleep(&delay, nullptr);
                continue;
            }
            __android_log_print(ANDROID_LOG_WARN, "KeiHomeDock",
                    "Pad Dock bootstrap unavailable (stage=%d attempt=%d); defaulting off",
                    int(stage), attempt + 1);
            return false;
        }
        bool result = false;
        bool retryable_transient = false;
        int32_t downgraded_kind = 0;
        AParcel* request = nullptr;
        AParcel* reply = nullptr;
        binder_status_t code = STATUS_UNKNOWN_ERROR;
        if ((code = AIBinder_prepareTransaction(service, &request)) == STATUS_OK &&
                (code = AParcel_writeInt32(request, kNativeMonetMagic)) == STATUS_OK &&
                (code = AParcel_writeInt32(request, kNativeMonetProtocolVersion)) == STATUS_OK &&
                (code = AParcel_writeInt32(request, static_cast<int32_t>(getuid()))) == STATUS_OK &&
                (code = AParcel_writeInt32(request, request_kind)) == STATUS_OK &&
                (code = AIBinder_transact(service, kPadDockBootstrap, &request, &reply, 0)) == STATUS_OK) {
            int32_t exception = -1, magic = 0, version = 0, status = -1, options = 0, zone = 0;
            if (AParcel_readInt32(reply, &exception) == STATUS_OK && exception == 0 &&
                    AParcel_readInt32(reply, &magic) == STATUS_OK &&
                    static_cast<uint32_t>(magic) == kNativeMonetMagic &&
                    AParcel_readInt32(reply, &version) == STATUS_OK &&
                    version == kNativeMonetProtocolVersion &&
                    AParcel_readInt32(reply, &status) == STATUS_OK) {
                if (status == 0 &&
                        AParcel_readInt32(reply, &options) == STATUS_OK &&
                        (request_kind != kPadDockBootstrapV4Kind || AParcel_readInt32(reply, &zone) == STATUS_OK) &&
                        ValidPadDockOptions(static_cast<uint32_t>(options)) &&
                        ValidPadDockTriggerZone(static_cast<uint32_t>(zone))) {
                    if (out_trigger_zone) *out_trigger_zone = static_cast<uint32_t>(zone);
                    *out_options = static_cast<uint32_t>(options);
                    result = true;
                } else if (const int32_t next_kind = NextPadDockBootstrapKind(request_kind, status);
                        next_kind != 0 && downgrades < kMaxDowngrades) {
                    // Only explicit rejection permits 6 -> 5 -> 4 -> 2.
                    downgraded_kind = next_kind;
                } else if ((status == kPadDockBrokerStatusBusy ||
                            status == kPadDockBrokerStatusInactive) &&
                        attempt + 1 < kMaxAttempts) {
                    // Transient broker busy / cold-boot or hot-reload inactive window.
                    retryable_transient = true;
                } else {
                    __android_log_print(ANDROID_LOG_WARN, "KeiHomeDock",
                            "Pad Dock bootstrap reply rejected (exc=%d status=%d kind=%d opts=0x%x attempt=%d)",
                            exception, status, request_kind, options, attempt + 1);
                }
            } else {
                __android_log_print(ANDROID_LOG_WARN, "KeiHomeDock",
                        "Pad Dock bootstrap reply rejected (exc=%d status=%d kind=%d opts=0x%x attempt=%d)",
                        exception, status, request_kind, options, attempt + 1);
            }
        } else {
            __android_log_print(ANDROID_LOG_WARN, "KeiHomeDock",
                    "Pad Dock bootstrap transact failed (code=%d kind=%d attempt=%d); defaulting off",
                    int(code), request_kind, attempt + 1);
        }
        if (request != nullptr) AParcel_delete(request);
        if (reply != nullptr) AParcel_delete(reply);
        AIBinder_decStrong(service);
        if (downgraded_kind != 0) {
            request_kind = downgraded_kind;
            ++downgrades;
            --attempt;
            continue;
        }
        if (retryable_transient) {
            timespec delay{0, kBackoffNs[attempt]};
            nanosleep(&delay, nullptr);
            continue;
        }
        return result;
    }
#endif
    return false;
}

bool StartNativeMonetPolicyServer() {
#if defined(__linux__)
    if (!IsLauncherProcess() || pthread_mutex_lock(&g_start_lock) != 0) return false;
    const bool result = StartLocked();
    pthread_mutex_unlock(&g_start_lock);
    return result;
#else
    // Abstract sockets and SELinux peer authentication are Linux requirements.
    return false;
#endif
}
