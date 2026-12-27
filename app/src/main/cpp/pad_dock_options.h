// SPDX-License-Identifier: Apache-2.0
#pragma once

#include <stdint.h>

constexpr uint32_t kNativePadDockOptionsMask = 0x7fffu;
constexpr uint32_t kNativePadDockEnabledBit = 1u << 0u;
constexpr uint32_t kNativePadDockRecentShift = 1u;
constexpr uint32_t kNativePadDockRecentMask = 0x3u;
constexpr uint32_t kNativePadDockCompactSpacingBit = 1u << 3u;
constexpr uint32_t kNativePadDockShowSearchBit = 1u << 4u;
constexpr uint32_t kNativePadDockShowXiaoaiBit = 1u << 5u;
// Bits 6..7: portrait Pad Dock pill padding floor (0=standard 11dp, 1=compact 8dp,
// 2=spacious 14dp, 3=system stock). Default 0 upgrades existing saved prefs cleanly.
constexpr uint32_t kNativePadDockPaddingShift = 6u;
constexpr uint32_t kNativePadDockPaddingMask = 0x3u;
// Bit 8: boot-latched in-app Floating Dock (type=2997 overlay + gesture deferral).
// Active only when bit 0 (enabled) is also set at launcher boot.
constexpr uint32_t kNativePadDockFloatingBit = 1u << 8u;
// Bits 9..11: live Pad Dock bottom margin offset (0=system 0dp, 1=-8dp, 2=-4dp,
// 3=+4dp, 4=+8dp, 5=+12dp, 6=+16dp, 7=+20dp). Default 0 preserves legacy prefs.
constexpr uint32_t kNativePadDockMarginBottomShift = 9u;
constexpr uint32_t kNativePadDockMarginBottomMask = 0x7u;
// Bit 14: live Phone Pad Dock fallback to full-width default Phone column spacing
// when no recent/relay apps are displayed. Default 0 preserves compact Pad spacing.
constexpr uint32_t kNativePadDockEmptyFallbackBit = 1u << 14u;

constexpr uint32_t kNativePadDockLiveMask =
    kNativePadDockOptionsMask & ~(kNativePadDockEnabledBit | kNativePadDockFloatingBit);
constexpr uint32_t kNativePadDockRecentHighShift = 12u;
constexpr uint32_t kNativePadDockRecentHighMask = 0x3u;
constexpr uint32_t kNativePadDockRecentMax = 10u;
constexpr uint32_t kNativePadDockRecentDefault = 3u;
constexpr uint32_t kNativePadDockDefaultOptions =
    (kNativePadDockRecentDefault << kNativePadDockRecentShift) | kNativePadDockCompactSpacingBit;

constexpr uint32_t DecodePadDockRecentCount(uint32_t options) {
    return ((options >> kNativePadDockRecentShift) & kNativePadDockRecentMask) |
           (((options >> kNativePadDockRecentHighShift) & kNativePadDockRecentHighMask) << 2u);
}

constexpr bool ValidPadDockOptions(uint32_t options) {
    return (options & ~kNativePadDockOptionsMask) == 0u &&
           DecodePadDockRecentCount(options) <= kNativePadDockRecentMax;
}

constexpr uint32_t kNativePadDockTriggerSegmentCount = 10u;
constexpr uint32_t kNativePadDockFullTriggerMask = 0x3ffu;
constexpr uint32_t kNativePadDockTriggerZoneMask = 0xfffffu;

constexpr bool ValidPadDockTriggerZone(uint32_t zone) {
    return (zone & ~kNativePadDockTriggerZoneMask) == 0u;
}

constexpr int32_t kPadDockBootstrapLegacyKind = 2;
constexpr int32_t kPadDockBootstrapExtendedKind = 4;
constexpr int32_t kPadDockBootstrapV3Kind = 5;
constexpr int32_t kPadDockBootstrapV4Kind = 6;
constexpr int32_t kPadDockBrokerStatusRejected = 1;
constexpr int32_t kPadDockBrokerStatusBusy = 2;
constexpr int32_t kPadDockBrokerStatusInactive = 3;

constexpr int32_t NextPadDockBootstrapKind(int32_t current_kind, int32_t broker_status) {
    if (broker_status != kPadDockBrokerStatusRejected) return 0;
    if (current_kind == kPadDockBootstrapV4Kind) return kPadDockBootstrapV3Kind;
    if (current_kind == kPadDockBootstrapV3Kind) return kPadDockBootstrapExtendedKind;
    if (current_kind == kPadDockBootstrapExtendedKind) return kPadDockBootstrapLegacyKind;
    return 0;
}
