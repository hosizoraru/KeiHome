#!/usr/bin/env python3
"""Preview or run a deliberately selected check group; never build/install device APKs."""

import argparse
import importlib.util
from pathlib import Path
import re
import shlex
import shutil
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]
UI = "os.kei.hyper.home.ui.main."
GROUPS = {
    "navigation-backdrop": ("jvm", "Opt-in native policy delivery, bounds, glass profile, configuration identity and Bilibili footer", (
        "NavigationRuleOverlayTest", "HyperOsGlassProfileTest", "BilibiliFooterTest")),
    "wallpaper-dimming": ("jvm", "Dark-mode wallpaper dimming strengths, multi-display AOD state machine and SystemUI depth effects", (
        "WallpaperAppearancePolicyTest", "WallpaperDimStateMachineTest", "KeyguardDepthDimmingPolicyTest",
        "WallpaperPreviewCacheTest", "WallpaperPresetSyncPolicyTest")),
    "navigation-backdrop-device": ("device", "Native rules, footer sampling, gesture glass and conditional OEM UID fixture", (
        "os.kei.hyper.home.xposed.NavigationBackdropDeviceTest",
        "os.kei.hyper.home.xposed.GestureGlassDeviceTest",)),
    "apple-matching": ("jvm", "Conservative matching, explicit retry eligibility and browser selection", (
        "AppleAutoMatchPolicyTest", "AppleMappingSelectionTest", "AppleMappingBrowserTest",
        "AppleRequestSchedulingTest", "AppleSystemMappingsTest", "AppleMappingTransferTest")),
    "apple-matching-device": ("device", "Persisted matching history and cached retries", (
        "os.kei.hyper.home.iconpack.apple.AppleBatchMatchingDeviceTest",)),
    "hook-initialization": ("jvm", "Independent startup stages, coalesced work, host loader, reflection and DexKit session", (
        "HostDescriptorReflectorTest", "SystemUiDexKitSessionTest", "SystemUiAppIconProfilesCacheTest",
        "SystemUiInitializationTest", "CoalescingInitializationWorkTest",
        "SystemUiThemeCompatibilityTest")),
    "perfect-night": ("jvm", "Perfect dark resource roles, wordmark lifting, selectors, caches and local date-frame admission", (
        "PerfectDynamicNightTest", "PerfectDynamicNightSwitchTest", "PerfectIconRepositoryTest",
        "PerfectWordmarkPixelsTest", "PerfectNightEngineTest", "PerfectCompositeTextCoverageTest",
        "PerfectModuleContractTest",
        "LocalLayerTimeVisualValidatorTest", "LocalWeatherLayerProgramTest", "LocalNativeIconValidatorTest")),
    "perfect-night-device": ("device", "Static/dynamic dark pixels and masked cross-surface snapshots", (
        "os.kei.hyper.home.iconpack.perfect.PerfectStaticNightRendererDeviceTest",
        "os.kei.hyper.home.iconpack.perfect.PerfectDynamicNightRendererDeviceTest",
        "os.kei.hyper.home.xposed.SurfaceIconSnapshotRendererDeviceTest")),
    "statusbar-icons": ("jvm", "Status-bar descriptor roles, owner priority, content identity and cache rejection", (
        "SystemUiStatusBarIconProfileTest",)),
    "statusbar-icons-device": ("device", "App-only masking, native branches, cached view replay and retirement", (
        "os.kei.hyper.home.xposed.SystemUiStatusBarIconRuntimeDeviceTest",)),
    "native-default-aliases": ("jvm", "Native default-entry resource identity, explicit art and export invalidation", (
        "NativeDefaultAliasCompletionTest",)),
    "native-default-aliases-device": ("device", "Real package-manager proof and isolated native alias exports", (
        "os.kei.hyper.home.iconpack.NativeDefaultAliasCompletionDeviceTest",)),
    "native-artwork-import": ("jvm", "Raster headers, archive bounds, raw ZIP rewrites, Perfect resources, idle layer rates and local native admission", (
        "IconPackArchiveTest", "RawIconArchiveTest", "PerfectIconFormatTest", "PerfectLayeredIconTest",
        "PerfectDynamicIconValidatorTest", "IconPackIdentityAndLimitsTest",
        "IconPackImportParsersTest", "NativeMamlPairTest",
        "LocalNativeIconValidatorTest", "LocalLayerKeyframeValidatorTest", "LocalLayerTimeVisualValidatorTest",
        "LocalLottieIconValidatorTest", "ConvertedIconArchiveTest", "LayerProgramIdleRateTest")),
    "native-artwork-import-device": ("device", "Local publication, mixed image previews and native layer rendering", (
        "os.kei.hyper.home.iconpack.PerfectPublicationDeviceTest",
        "os.kei.hyper.home.iconpack.ArchiveLayerRendererTest",
        "os.kei.hyper.home.status.IconImportLocalStoreTest", UI + "PerfectPackRecoveryDeviceTest")),
    "recommended-mappings": ("jvm", "Mapping choices, legacy defaults, alias ownership and update identity", (
        "RecommendedIconMappingsTest", "PhoneCompanionIconsTest", "TelegramChannelIconsTest", "BuiltinColorOsMappingsTest",
        "IconGenerationManifestTest", "IconPackUpdateNoticeTest", "SettingsSearchTest")),
    "ui-recommended-mappings": ("device", "Recommended mapping navigation, OS4 controls and actual generation", (
        UI + "RecommendedMappingsUiTest", "os.kei.hyper.home.iconpack.RecommendedMappingPipelineDeviceTest",
        "os.kei.hyper.home.iconpack.PhoneCompanionCompletionDeviceTest")),
    "icon-publication": ("jvm", "Adaptive edits, single-icon refresh, applied icon identity and Home rebuilds across sleep", (
        "AdaptivePublicationTest", "AppIconProvenanceTest", "IconMappingResolverTest",
        "LauncherRebuildScheduleTest", "SharedDirectoryObserverTest")),
    "icon-preservation": ("jvm", "Preserved packages, Telegram channels and applied generation notices", (
        "PreservedIconsTest", "TelegramChannelIconsTest", "PreservedIconResourcesTest",
        "IconGenerationManifestTest", "IconPackUpdateNoticeTest")),
    "icon-precedence": ("jvm", "Shared resolver precedence, entry ownership, viewport geometry and dynamic artwork identity", (
        "IconMappingPrecedenceContractTest", "IconMappingResolverTest", "IconPackResolutionAndCacheTest",
        "IconPackIdentityAndLimitsTest", "AppIconProvenanceTest", "ColorOsPackProfileTest",
        "DrawableViewportTest", "ColorOsFlatArtworkGeometryTest", "ForeignTelegramAliasesTest",
        "NativeDayNightIconTest", "CustomIconResourcesTest", "PreservedIconResourcesTest")),
    "list-menus": ("jvm", "Pack filters and stable Perfect resource/preview ordering", (
        "IconPackCatalogTest", "PerfectListOrderingTest")),
    "ui-preserved-icons": ("device", "OS4 filters, sorting, search and original icon identity", (
        UI + "PreservedIconsUiTest",)),
    "icon-preview-device": ("device", "Original and published shapes, cache identity and Monet rendering", (
        "os.kei.hyper.home.data.IconPreviewRepositoryTest",
        UI + "CurrentIconPreviewRepositoryTest", UI + "PackPreviewUiTest")),
    "telegram-icons-device": ("device", "APK/native Telegram channel export and preservation", (
        "os.kei.hyper.home.iconpack.TelegramChannelCompletionDeviceTest",)),
    "ui-i18n": ("device", "Localized input semantics, clear behavior and search callbacks", (UI + "LocalizedInputFieldTest",)),
    "i18n": ("python", "Resource XML, locale coverage and formatter compatibility (stdlib only)", (
        "scripts/i18n/check_resources.py",)),
    "release-notes-catalog": ("python", "ReleaseNotesCatalog.kt git tag targets and three-locale parity (stdlib only)", (
        "scripts/tests/release-notes/check_catalog.py",)),
    "native-host": ("python", "Zero-fixture host C++ unit and negative resolver suites under ASan + UBSan", (
        "scripts/tests/run_host_cpp_tests.py",)),
    "native-arm64-bridges": ("python", "Standalone ARM64 .S bridge Unicorn tests (requires NDK + unicorn)", (
        "scripts/tests/run_arm64_bridge_tests.py",)),
    "coloros-tools": ("python", "ColorOS sync/import and Apple artwork unit tests (Pillow)", (
        "-m", "unittest", "scripts/tests/test_sync_coloros_resources.py",
        "scripts/tests/test_import_coloros_icons.py", "scripts/tests/test_apple_icon_artwork.py")),
    "scripts-stdlib": ("python", "Stdlib-only Python tooling, CI classifier, AVD/device inspect, and curation unit tests", (
        "-m", "unittest",
        "scripts/i18n/test_check_resources.py",
        "scripts/tests/release-iconpacks/test_gate.py",
        "scripts/tests/test_avd_health.py",
        "scripts/tests/test_ci_build_required.py",
        "scripts/tests/test_coloros_curations.py",
        "scripts/tests/test_deploy_hyperos_avd.py",
        "scripts/tests/test_deploy_hyperos_reload_capture.py",
        "scripts/tests/test_device_inspect.py",
        "scripts/tests/test_gesture_nav_backdrop.py",
        "scripts/tests/test_launcher_cold_boot.py",
        "scripts/tests/test_launcher_dock_fixture.py",
        "scripts/tests/test_launcher_remote_fixture.py",
        "scripts/tests/test_lsposed_reload_parser.py",
        "scripts/tests/test_maml_idle.py",
        "scripts/tests/test_pack_builtin_icons.py",
        "scripts/tests/test_repair_native_calendar_weekdays.py",
        "scripts/tests/test_retirement_acceptance.py")),
    "release-notes": ("jvm", "Fresh installs, real upgrades, skipped releases, update checks and acknowledgment", (
        "ReleaseNotesPolicyTest", "ReleaseNotesMarkdownTest", "AppUpdateCheckerTest")),
    "ui-release-notes": ("device", "Changelog navigation, persistence, disclosures and large text", (
        "os.kei.hyper.home.data.LocalStoragePersistenceDeviceTest",
        "os.kei.hyper.home.ui.main.ReleaseNotesNavigationTest")),
    "ui-upgrade-restart": ("device", "Monotonic countdown and once-only native upgrade advice", (
        UI + "ReleaseNotesNavigationTest",)),
    "notice-categories": ("jvm", "Exhaustive categories, stable routes and attribution identities", (
        "ThirdPartyCategoryTest",)),
    "ui-notices": ("device", "Category navigation, global search, source and license readers", (
        UI + "NoticesUiTest",)),
    "ui-actions": ("device", "FABs, disclosures, links and metadata pills", (
        UI + "UiActionPolishDeviceTest",)),
    "ui-navigation": ("device", "Both navbar styles, release/cancel gestures, spring offsets, themes and large text", (
        UI + "Os4ChromeDeviceTest", UI + "Os4ScrollInteractionTest", UI + "MainTabNavigationDeviceTest")),
    "ui-miuix-migration": ("device", "Collapsed title groups, toolbar actions, navigation and pack help", (
        UI + "MiuixTopBarMigrationTest", UI + "Os4ChromeDeviceTest",
        UI + "Os4ScrollInteractionTest", UI + "PackGuidanceDeviceTest")),
    "ui-menus": ("device", "Native Glass/opaque menus, preferences, coordinates and Back", (
        UI + "Os4DropdownMenuDeviceTest",)),
    "ui-os4-controls": ("device", "Glass selectors, disabled options, dialog actions and menus", (
        UI + "Os4SelectorPreferenceUiTest", UI + "Os4DialogDeviceTest",
        UI + "Os4DropdownMenuDeviceTest")),
    "ui-os4-context": ("device", "Search editing, joined view modes, anchored help and Gaussian pipeline reuse", (
        UI + "Os4SearchInteractionTest", UI + "Os4SegmentedTabsDeviceTest", UI + "Os4InfoPopupDeviceTest",
        "os.kei.hyper.home.ui.components.KeiHomeBackdropPipelineDeviceTest", UI + "SettingsSearchUiTest",
        UI + "CacheStorageUiTest", UI + "PackGuidanceDeviceTest", UI + "PreservedIconsUiTest")),
    "ui-glass-interactions": ("device", "Disclosure geometry, press cancellation, sheet tabs and Apple selection", (
        UI + "GlassInteractionsUiTest", UI + "ApplePackUiTest",
        UI + "MonetColorEditorTest", UI + "CacheStorageUiTest", UI + "IconMaskSettingsUiTest")),
    "ui-status": ("device", "Status cards, readiness and detail navigation", (
        UI + "MonetStatusContentTest",)),
    "startup-status": ("jvm", "Pending startup, stale binder refresh, bounded binding, theme cards and genuine status failures", (
        "FrameworkBinderRefreshTest", "StartupDesktopFeatureStatusTest",
        "RuntimeStatusDashboardTest", "RuntimeStatusProtocolTest", "RuntimeProbeCoordinatorTest",
        "DesktopConnectionCardTest", "DesktopFeatureStatusTest",
        "StaticScopeRequestsTest", "StatusDashboardTest", "SystemIconThemeCardTest",
        "OptionalScopeControllerTest", "DesktopAppearanceTest")),
    "ui-startup-status": ("device", "Pending status transitions, scope reads and genuine failures", (
        UI + "StatusDashboardUiTest", UI + "ScopeAuthorizationUiTest")),
    "ui-theme-effects": ("device", "Theme-effect controls and scope availability", (
        UI + "ThemeEffectsCardTest",)),
    "ui-color-editor": ("device", "Color input, confirmation and draft recreation", (
        UI + "MonetColorEditorTest",)),
    "ui-pack-settings": ("device", "Pack preferences, navigation, and manual Themes fallback", (
        UI + "PackSettingsUiTest",)),
    "status-pack-shortcut": ("jvm", "Default-on preference and applied-source navigation", (
        "AppDisplayPreferencesTest", "StatusIconPackDestinationTest")),
    "icon-pack-read": ("jvm", "Archive validation receipts, bounded metadata reuse and progressive loading", (
        "IconPackArchiveTest", "IconPackValidationCacheTest", "ResourceOverlayCacheTest",
        "ProgressiveIconPackCatalogTest", "ApplePackLoadGateTest", "AppsBrowserDisplayTest")),
    "ui-pack-read": ("device", "Apple entry reuse, invalidation and asynchronous rows", (
        UI + "ApplePackUiTest",)),
    "ui-pack-previews": ("device", "Compact actions, artwork alpha, published masks and preview invalidation", (
        UI + "PackPreviewUiTest", UI + "PackGuidanceDeviceTest",
        "os.kei.hyper.home.iconpack.IconMaskPreviewPipelineDeviceTest")),
    "pack-guidance-retention": ("jvm", "Versioned help, generated archive ownership and cover routing", (
        "AppDisplayPreferencesTest", "SystemFallbackPreferencesTest", "GeneratedPackRetentionTest",
        "IconPackArchiveTest", "PerfectIconRepositoryTest", "PerfectCompositeTextCoverageTest")),
    "ui-pack-guidance-retention": ("device", "First-visit sheets, shared retention setting and manual help", (
        UI + "PackGuidanceDeviceTest", UI + "PackSettingsUiTest",
        "os.kei.hyper.home.data.LocalStoragePersistenceDeviceTest")),
    "generated-pack-retention": ("device", "Perfect publication copies and Apple generation retention", (
        "os.kei.hyper.home.iconpack.PerfectPublicationDeviceTest",
        "os.kei.hyper.home.iconpack.AppleIconRepositoryDeviceTest")),
    "icon-mask": ("jvm", "4-mode IconMaskMode, imported XML, schema 33, shape preservation and generation identity", (
        "NativeIconMaskImportTest", "NativeIconShapeConfigTest", "IconGenerationManifestTest",
        "IconPackUpdateNoticeTest", "SystemFallbackPreferencesTest", "IconMaskCacheTest",
        "MaskEdgeStencilTest")),
    "icon-mask-device": ("device", "Private mask import, alpha-only rendering, ColorOS fallback and preview parity", (
        "os.kei.hyper.home.iconpack.CustomIconMaskStoreDeviceTest",
        "os.kei.hyper.home.iconpack.IconMaskPreviewPipelineDeviceTest",
        "os.kei.hyper.home.iconpack.NativeIconShapeCompletionDeviceTest",
        "os.kei.hyper.home.iconpack.ColorOsFallbackRendererTest",
        "os.kei.hyper.home.status.PublishedIconCompositeMaskDeviceTest")),
    "ui-icon-mask": ("device", "4-mode mask selector, dynamic real comparison and custom mask import/restore", (
        UI + "IconMaskSettingsUiTest",)),
    "builtin-icon-store": ("jvm", "Schema 2 lossless WebP builtin store, ColorOS profiles and mappings", (
        "BuiltinIconPackStoreTest", "ColorOsPackProfileTest", "ColorOsGenerationProgressTest",
        "BuiltinColorOsMappingsTest")),
    "builtin-icon-store-device": ("device", "On-device schema 2 builtin store, ColorOS fallback and monochrome geometry", (
        "os.kei.hyper.home.iconpack.BuiltinIconPackStoreDeviceTest",
        "os.kei.hyper.home.iconpack.ColorOsFallbackRendererTest",
        "os.kei.hyper.home.iconpack.ColorOsMonochromeGeometryDeviceTest")),
    "coloros-dark": ("jvm", "ColorOS native dark policy, icon dimming, superseded pack pruning and static appearance lifecycle", (
        "DarkIconDimmingPolicyTest", "LauncherVisualTogglePreferencesTest", "NativeAppearanceVariantsTest",
        "ThemeAppearanceVariantsTest", "ConvertedAppearanceVariantsTest",
        "ActiveIconThemeTest", "SystemIconThemeReportTest", "ThemeImportBridgeTest",
        "ThemeSupersededIconPrunerTest", "PublishedArchiveOverlayTest",
        "NativeThemeApplyRoutingTest", "ThemeDetailAndGlobalImportTest",
        "NativeImportReceiptRetriesTest")),
    "ai-hd-icon": ("jvm", "AI HD icon eligibility, upscaler runtime contracts and published pack enhancement", (
        "AiHdIconModelTest",
        "PublishedAiHdPackEnhancementTest", "ThemeAiIconUpscalerTest")),
    "ui-about": ("device", "Fixed About copy action, scrolling and hero semantics", (
        UI + "AboutCopyUiTest",)),
    "ui-settings-search": ("device", "Settings search, preview placement and persistence", (
        UI + "SettingsSearchUiTest",)),
    "ui-cache": ("device", "Cache pills, equal chart columns, reminder editor and resource links", (
        UI + "CacheStorageUiTest",)),
    "ui-log-export": ("device", "App log warning, twenty-second export gate, cancellation and reopening", (
        UI + "LogExportConfirmationTest",)),
    "ui-pack-file-import": ("device", "Floating APK/archive import guides, cancellation and picker handoff", (
        UI + "PackFileImportUiTest",)),
    "ui-status-sheets": ("device", "Dashboard sheets, freshness, failure recovery and navigation handoff", (
        UI + "StatusDashboardUiTest", UI + "MonetStatusContentTest",)),
    "ui-local-packs": ("device", "Pack counts, confirmed local-copy removal and storage links", (
        UI + "LocalPackRemovalDeviceTest", UI + "CacheStorageUiTest")),
    "ui-scope": ("device", "OS4 scope page, component versions, authorization states and large text", (
        UI + "ScopeAuthorizationUiTest",)),
    "ui-onboarding": ("device", "OS4 first use, resume, replay, optional routes and large text", (
        UI + "OnboardingNavigationTest",)),
    "initial-activation": ("jvm", "Initial scope activation, boot identity and persisted completion", (
        "InitialActivationPolicyTest",)),
    "ui-initial-activation": ("device", "Independent reboot reminder, skipped guide and restart persistence", (
        "os.kei.hyper.home.data.LocalStoragePersistenceDeviceTest", UI + "StatusDashboardUiTest")),
    "cache-budget": ("jvm", "Fixed reminder, log accounting and protected resource storage", (
        "CacheBudgetAndUsageTest", "AppLogExportCacheTest", "PerfectIconRepositoryTest")),
    "hook-hot-paths": ("jvm", "Reusable request keys and live authenticated connection contracts", (
        "SurfaceIconPipelineTest", "NativeMonetClientTest", "NativeMonetSocketBrokerTest",
        "NativeRuntimeIdentitySelectionTest", "StatusEnrichmentTest")),
    "ui-desktop": ("device", "Desktop categories, scope viewer and wizard back stack", (
        UI + "DesktopNavigationTest", UI + "NavigationBackdropScreenTest")),
    "desktop-state": ("jvm", "Desktop acknowledgement, capability states and launcher build version parsing", (
        "DesktopFeatureStatusTest", "DesktopConnectionCardTest", "LauncherBuildVersionsTest",
        "SupportedLaunchersTest", "LauncherIdentityAndReturnTest")),
    "desktop-materials": ("jvm", "Material preferences, Pad Dock/Recents, Home 1383 waves, dock glass, performance toggles, leases and acknowledgements", (
        "LauncherGlassPreferencesTest", "LauncherGlassControllerTest", "LauncherGlassLeaseTest",
        "DockGlassPreferencesTest", "PadLauncherPreferencesTest", "LauncherVisualTogglePreferencesTest",
        "LauncherPerformancePreferencesTest", "ThemeMaterialLeaseTest",
        "NativeMonetClientTest", "RuntimeStatusReportTest", "RuntimeSearchGlassAckTest")),
    "ui-settings": ("jvm", "Appearance preferences and recovery", (
        "ThemeEffectsPreferencesTest", "ThemeEffectsStateTest")),
    "pack-time": ("jvm", "Compact dates, locales, time zones and year boundaries", (
        "PackEventTimeTest",)),
    "perfect-sync": ("jvm", "Sync history, health, cached source and cancellation", (
        "PerfectIconSyncHealthTest", "PerfectIconRepositoryTest", "PerfectGitRepositoryTest",
        "PerfectIconGitTest", "PerfectPackStateTest", "PerfectIconStyleMetadataTest",
        "PerfectPackPreviewCoordinatorTest", "PerfectInstalledIconsTest")),
    "ui-perfect": ("device", "Perfect page options, style actions, transfer status and OS4 confirmations", (
        UI + "PerfectPackUiTest",)),
    "perfect-network": ("jvm", "Git route, proxy policy, cancellation and direct-entry catalog recovery", (
        "PerfectIconGitHttpTest", "PerfectCatalogBootstrapTest")),
    "icon-completion": ("jvm", "Perfect completion, source sessions, native choice restoration and update detection", (
        "SystemFallbackPreferencesTest", "SystemIconFallbackManifestTest", "SystemFallbackChoicesTest",
        "PerfectFallbackSessionTest", "PerfectPackPreviewCoordinatorTest", "PerfectIconRepositoryTest",
        "PerfectGitRepositoryTest", "CompletionProbeCoordinatorTest", "IconPackUpdateNoticeTest")),
    "icon-completion-device": ("device", "Perfect/ColorOS export priority and local resource enable checks", (
        "os.kei.hyper.home.iconpack.PerfectCompletionExportDeviceTest",
        "os.kei.hyper.home.ui.main.PerfectCompletionUiTest")),
    "scope": ("jvm", "Scope authorization requests and missing targets", (
        "StaticScopeRequestsTest", "SupportedLaunchersTest")),
    "icon-shape": ("jvm", "Native config completion, generation flags and converted archive boundaries", (
        "NativeIconShapeConfigTest", "IconGenerationManifestTest", "ConvertedIconArchiveTest",
        "IconPackUpdateNoticeTest", "SystemFallbackPreferencesTest")),
    "icon-shape-device": ("device", "Native archive preservation, completion policy and fallback alpha edges", (
        "os.kei.hyper.home.iconpack.NativeIconShapeCompletionDeviceTest",
        "os.kei.hyper.home.iconpack.SystemIconFallbackEdgeTest")),
    "hook-lifecycle": ("jvm", "API 102 hot reload, generation retirement and Bilibili cold-start state", (
        "ModuleReloadStateTest", "ModuleGenerationTest",
        "ReloadableRuntimeTest", "RetiredGenerationLedgerTest", "RetiredDexQueueTest", "RestartableMonitorTest",
        "RetiringDisplayListenerExecutorTest", "IconRefreshHotReloadTest", "ConvertedIconReloadTest")),
    "monet": ("jvm", "Monet state machine, schemes, custom colors, palette JSON, masks, pipelines and transport", (
        "MonetActionTest", "MonetSchemesTest", "MonetCustomizationTest",
        "MonetColorPolicyTest", "MonetRuntimePolicyTest", "MonetPreservedSelectionTest",
        "GeneratedPalettePublicationTest",
        "LauncherGlassLeaseTest", "MonetMonitorSchedulingTest", "NativeMonetClientTest", "NativeMonetSocketBrokerTest",
        "GenericMonetMaskTest", "MonetPackPipelineTest")),
    "release-jvm": ("jvm", "Full JVM suite; opt in for broad changes or releases", ()),
}


def command_for(group, serial, method):
    kind, _, classes = GROUPS[group]
    if kind == "python":
        if method:
            raise ValueError(f"--method is not supported for Python check group '{group}'")
        if (group == "native-arm64-bridges" and
                importlib.util.find_spec("unicorn") is None and
                shutil.which("uv")):
            return [
                "uv", "run", "--with-requirements",
                "scripts/tests/requirements-emulation.txt",
                "python3", *classes,
            ]
        return [sys.executable, *classes]
    # Keep the original scope method target when running a single test.
    if method and group == "scope":
        classes = ("StaticScopeRequestsTest",)
    if method and len(classes) != 1:
        raise ValueError("--method requires a group containing exactly one test class")
    if kind == "device":
        target = ",".join(classes) + (f"#{method}" if method else "")
        return ["adb", "-s", serial or "DEVICE_SERIAL", "shell", "am", "instrument", "-w", "-r",
                "-e", "class", target,
                "os.kei.hyper.home.test/androidx.test.runner.AndroidJUnitRunner"]
    command = ["./gradlew", ":app:testDebugUnitTest"]
    for name in classes:
        command += ["--tests", f"*.{name}" + (f".{method}" if method else "")]
    return command + ["--console=plain"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("group", nargs="?", choices=GROUPS)
    parser.add_argument("--list", action="store_true", help="list the available groups")
    parser.add_argument("--run", action="store_true", help="execute; default is preview only")
    parser.add_argument("--serial", help="explicit adb target, required for device execution")
    parser.add_argument("--method", help="one test method in a single-class group")
    args = parser.parse_args()
    if args.list or args.group is None:
        for name, (kind, description, _) in GROUPS.items():
            print(f"{name:18} {kind:6} {description}")
        return 0
    try:
        command = command_for(args.group, args.serial, args.method)
    except ValueError as error:
        parser.error(str(error))
    print(shlex.join(command), flush=True)
    if not args.run:
        return 0
    if GROUPS[args.group][0] == "device" and not args.serial:
        parser.error("device execution requires --serial; no target is selected automatically")
    if GROUPS[args.group][0] in ("jvm", "python"):
        return subprocess.run(command, cwd=ROOT).returncode
    result = subprocess.run(command, cwd=ROOT, stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT, text=True)
    print(result.stdout, end="", flush=True)
    # adb itself can exit zero even when the instrumentation runner reports failure.
    passed = re.search(r"^OK \(([1-9][0-9]*) tests?\)\s*$", result.stdout, re.MULTILINE)
    return 0 if result.returncode == 0 and passed and "FAILURES!!!" not in result.stdout else 1


if __name__ == "__main__":
    sys.exit(main())
