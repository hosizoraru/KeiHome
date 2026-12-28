package os.kei.hyper.home.data

import org.junit.Assert.*
import org.junit.Test

class SystemFallbackPreferencesTest {
  @Test fun blurModesRestoreLegacyNamesAndPersistOpaqueModeWithoutChangingOtherPreferences() {
    for (mode in AppTopBarBlur.entries) {
      val store = FakeSharedPreferences(mapOf("top_bar_blur" to mode.name, "remember_menus" to false))
      val preferences = store.openAppPreferences()
      assertEquals(mode, preferences.state.value.topBarBlur)
      preferences.setTopBarBlur(AppTopBarBlur.OFF)
      assertEquals(AppTopBarBlur.OFF, store.openAppPreferences().state.value.topBarBlur)
      assertEquals(false, store.values["remember_menus"])
    }
    assertEquals(AppTopBarBlur.PROGRESSIVE, FakeSharedPreferences().openAppPreferences().state.value.topBarBlur)
    assertEquals(AppTopBarBlur.PROGRESSIVE,
      FakeSharedPreferences(mapOf("top_bar_blur" to "FUTURE_MODE")).openAppPreferences().state.value.topBarBlur)
  }

  @Test fun freshPreferencesDefaultSystemIconFallback() {
    val preferences = FakeSharedPreferences().openAppPreferences()
    assertEquals(SystemIconFallback.DEFAULT, preferences.state.value.systemIconFallback)
  }

  @Test fun iconMaskModeDefaultsToAutoWithoutWritingToLegacyPreferences() {
    val store = FakeSharedPreferences(mapOf("system_app_name_matching" to false, "remember_menus" to false))
    val before = store.values.toMap()
    assertEquals(IconMaskMode.AUTO, AppPreferencesState().iconMaskMode)
    assertTrue(AppPreferencesState().completeSystemIconConfig)
    val state = store.openAppPreferences().state.value
    assertEquals(IconMaskMode.AUTO, state.iconMaskMode)
    assertTrue(state.completeSystemIconConfig)
    assertEquals(before, store.values)
    assertEquals(0, store.commits)
    assertEquals(0, store.applies)
  }

  @Test fun iconMaskModePersistsAllModesAndLegacyCompleteToggle() {
    val store = FakeSharedPreferences(mapOf(
      "system_icon_fallback" to SystemIconFallback.CLASSIC.name,
      "system_app_name_matching" to false,
      "coloros_component_com.example.app" to true,
    ))
    val originalValues = store.values.toMap()
    val originalState = store.openAppPreferences().state.value
    var preferences = store.openAppPreferences()
    for (mode in listOf(IconMaskMode.OFF, IconMaskMode.HYPER_OS4, IconMaskMode.CUSTOM, IconMaskMode.AUTO)) {
      preferences.setIconMaskMode(mode)
      assertEquals(originalState.copy(iconMaskMode = mode), preferences.state.value)
      assertEquals(
        originalValues + mapOf(
          "icon_mask_mode" to mode.name,
          "complete_system_icon_config" to (mode != IconMaskMode.OFF),
        ),
        store.values,
      )
      preferences = store.openAppPreferences()
      assertEquals(originalState.copy(iconMaskMode = mode), preferences.state.value)
    }

    val legacyOffStore = FakeSharedPreferences(mapOf("complete_system_icon_config" to false))
    assertEquals(IconMaskMode.OFF, legacyOffStore.openAppPreferences().state.value.iconMaskMode)
    assertFalse(legacyOffStore.openAppPreferences().state.value.completeSystemIconConfig)
  }

  @Test fun generatedPackRetentionDefaultsOnAndIgnoresRetiredHintChoice() {
    for (legacy in listOf(false, true)) {
      val store = FakeSharedPreferences(mapOf("compact_pack_hints" to legacy))
      val before = store.values.toMap()
      assertTrue(AppPreferencesState().keepLatestGeneratedPacks)
      assertTrue(store.openAppPreferences().state.value.keepLatestGeneratedPacks)
      assertEquals(before, store.values)
      assertEquals(0, store.commits)
      assertEquals(0, store.applies)
    }
  }

  @Test fun generatedPackRetentionRestoresBothChoicesWithoutWriting() {
    for (enabled in listOf(false, true)) {
      val store = FakeSharedPreferences(mapOf("keep_latest_generated_packs" to enabled, "compact_pack_hints" to false))
      val before = store.values.toMap()
      assertEquals(enabled, store.openAppPreferences().state.value.keepLatestGeneratedPacks)
      assertEquals(before, store.values)
      assertEquals(0, store.commits)
      assertEquals(0, store.applies)
    }
  }

  @Test fun generatedPackRetentionSetterPreservesUnrelatedPreferences() {
    val store = FakeSharedPreferences(mapOf("compact_pack_hints" to false, "icon_previews" to false))
    val preferences = store.openAppPreferences()
    preferences.setKeepLatestGeneratedPacks(false)
    assertFalse(preferences.state.value.keepLatestGeneratedPacks)
    preferences.setKeepLatestGeneratedPacks(true)
    assertTrue(store.openAppPreferences().state.value.keepLatestGeneratedPacks)
    assertEquals(false, store.values["compact_pack_hints"])
    assertEquals(false, store.values["icon_previews"])
  }

  @Test fun legacySelectionsRestoreWhenBundledAndDegradeWithoutOverwritingSavedChoice() {
    for (fallback in SystemIconFallback.entries) {
      val store = FakeSharedPreferences(mapOf("system_icon_fallback" to fallback.name))
      assertEquals(fallback, store.openAppPreferences().state.value.systemIconFallback)
      val limited = AppPreferences(store.preferences, listOf(SystemIconFallback.DEFAULT))
      assertEquals(SystemIconFallback.DEFAULT, limited.state.value.systemIconFallback)
      assertEquals(fallback.name, store.values["system_icon_fallback"])
      assertEquals(0, store.commits)
      assertEquals(0, store.applies)
    }
  }

  @Test fun customPerfectSelectionsRoundTripWithoutRequiringLocalResources() {
    val store = FakeSharedPreferences()
    for (style in listOf(SystemIconFallback.DEFAULT_PERFECT_STYLE, "OriginOS", "\u81ea\u5b9a\u4e49")) {
      val fallback = SystemIconFallback.perfect(style)
      val preferences = store.openAppPreferences()
      preferences.setSystemIconFallback(fallback)
      assertEquals(fallback, preferences.state.value.systemIconFallback)
      assertEquals(fallback.name, store.values["system_icon_fallback"])
      assertEquals(fallback, store.openAppPreferences().state.value.systemIconFallback)
    }
  }

  @Test fun independentCompletionDisablesNativeFallbackAndRestoresItsChoice() {
    val store = FakeSharedPreferences()
    val preferences = store.openAppPreferences()
    preferences.setSystemIconFallback(SystemIconFallback.CLASSIC)
    preferences.setPerfectIconCompletion("OriginOS")
    assertEquals(SystemIconFallback.perfect("OriginOS"), preferences.state.value.systemIconFallback)
    val reopened = store.openAppPreferences()
    assertEquals(SystemIconFallback.CLASSIC, reopened.state.value.nativeSystemIconFallback)
    assertEquals("OriginOS", reopened.state.value.perfectIconCompletionStyle)
    reopened.setPerfectIconCompletion(null)
    assertEquals(SystemIconFallback.CLASSIC, store.openAppPreferences().state.value.systemIconFallback)
    assertEquals("OriginOS", store.openAppPreferences().state.value.perfectIconCompletionStyle)
  }

  @Test fun legacyPerfectSelectionMigratesWithoutLosingItsStyleOrRequiringDownloads() {
    val store = FakeSharedPreferences(mapOf("system_icon_fallback" to "PERFECT:OriginOS"))
    val preferences = store.openAppPreferences()
    assertEquals(SystemIconFallback.perfect("OriginOS"), preferences.state.value.systemIconFallback)
    assertEquals("OriginOS", preferences.state.value.perfectIconCompletionStyle)
    assertEquals(SystemIconFallback.DEFAULT, preferences.state.value.nativeSystemIconFallback)
    preferences.setPerfectIconCompletion(null)
    assertEquals(SystemIconFallback.DEFAULT, store.openAppPreferences().state.value.systemIconFallback)
  }

  @Test fun unavailableRememberedNativeChoiceRestoresSupportedDefault() {
    val store = FakeSharedPreferences(mapOf("system_icon_fallback" to "PERFECT:HyperOS4",
      "native_system_icon_fallback" to "CLASSIC"))
    val preferences = AppPreferences(store.preferences, listOf(SystemIconFallback.DEFAULT))
    assertEquals(SystemIconFallback.DEFAULT, preferences.state.value.nativeSystemIconFallback)
    preferences.setPerfectIconCompletion(null)
    assertEquals(SystemIconFallback.DEFAULT, store.openAppPreferences().state.value.systemIconFallback)
  }

  @Test fun invalidSavedValuesUseDefaultWithoutOverwritingStorage() {
    for (name in listOf("UNKNOWN", "PERFECT:", "PERFECT:../style", "PERFECT:..", "PERFECT:\n")) {
      val store = FakeSharedPreferences(mapOf("system_icon_fallback" to name))
      assertEquals(SystemIconFallback.DEFAULT, store.openAppPreferences().state.value.systemIconFallback)
      assertEquals(name, store.values["system_icon_fallback"])
      assertEquals(0, store.commits)
      assertEquals(0, store.applies)
    }
  }

  @Test fun setterRejectsUnavailableBundledChoicesWithoutWriting() {
    val store = FakeSharedPreferences()
    val preferences = AppPreferences(store.preferences, listOf(SystemIconFallback.DEFAULT))
    val invalid = listOf(SystemIconFallback.CLASSIC, SystemIconFallback.BOUNDLESS)
    for (value in invalid) {
      assertThrows(IllegalArgumentException::class.java) { preferences.setSystemIconFallback(value) }
      assertEquals(SystemIconFallback.DEFAULT, preferences.state.value.systemIconFallback)
      assertFalse(store.values.containsKey("system_icon_fallback"))
      assertEquals(0, store.commits)
      assertEquals(0, store.applies)
    }
  }

  @Test fun sharedPreferencesKeysRestoreComponentsAndClearOnlyRememberedMenus() {
    val store = FakeSharedPreferences(mapOf(
      "browser_show_system" to true,
      "pack_sort_order" to 2,
      "coloros_component_com.example.app" to true,
    ))
    val preferences = store.openAppPreferences()
    assertEquals(mapOf("com.example.app" to true), preferences.state.value.colorOsComponents)
    preferences.setRememberMenuSelections(false)
    assertFalse(store.values.containsKey("browser_show_system"))
    assertFalse(store.values.containsKey("pack_sort_order"))
    assertEquals(true, store.values["coloros_component_com.example.app"])
    assertFalse(store.openAppPreferences().state.value.rememberMenuSelections)
  }

  @Test fun lazyFallbackLoaderDefersScanUntilPreloadAndReconcilesUnavailableChoiceWithoutWriting() {
    val store = FakeSharedPreferences(mapOf("system_icon_fallback" to SystemIconFallback.CLASSIC.name))
    var loaderCalls = 0
    val preferences = AppPreferences(store.preferences) {
      loaderCalls++
      listOf(SystemIconFallback.DEFAULT)
    }
    assertEquals(0, loaderCalls)
    assertEquals(SystemIconFallback.CLASSIC, preferences.state.value.systemIconFallback)
    preferences.preloadSystemIconFallbacks()
    assertEquals(1, loaderCalls)
    assertEquals(SystemIconFallback.DEFAULT, preferences.state.value.systemIconFallback)
    assertEquals(SystemIconFallback.CLASSIC.name, store.values["system_icon_fallback"])
    // Second preload is a no-op because the lazy result is cached.
    preferences.preloadSystemIconFallbacks()
    assertEquals(1, loaderCalls)
    assertEquals(0, store.commits)
    assertEquals(0, store.applies)
  }

  @Test fun iconMaskPolicyResolveStoredModeHandlesLegacyUpgradeAndExplicitModes() {
    assertEquals(
      IconMaskMode.CUSTOM,
      os.kei.hyper.home.iconpack.IconMaskPolicy.resolveStoredMode(FakeSharedPreferences().preferences, hasCustom = true),
    )
    assertEquals(
      IconMaskMode.AUTO,
      os.kei.hyper.home.iconpack.IconMaskPolicy.resolveStoredMode(FakeSharedPreferences().preferences, hasCustom = false),
    )
    assertEquals(
      IconMaskMode.OFF,
      os.kei.hyper.home.iconpack.IconMaskPolicy.resolveStoredMode(
        FakeSharedPreferences(mapOf("complete_system_icon_config" to false)).preferences,
        hasCustom = true,
      ),
    )
    assertEquals(
      IconMaskMode.AUTO,
      os.kei.hyper.home.iconpack.IconMaskPolicy.resolveStoredMode(
        FakeSharedPreferences(mapOf("icon_mask_mode" to IconMaskMode.AUTO.name)).preferences,
        hasCustom = true,
      ),
    )
    assertEquals(
      IconMaskMode.CUSTOM,
      os.kei.hyper.home.iconpack.IconMaskPolicy.resolveStoredMode(
        FakeSharedPreferences(mapOf("icon_mask_mode" to "UNSUPPORTED_MODE")).preferences,
        hasCustom = true,
      ),
    )
  }

  @Test fun existingNamesAndSourceIdsRemainCompatible() {
    SystemIconFallback.entries.forEach {
      assertEquals(it, SystemIconFallback.valueOf(it.name))
      assertEquals("pack:system-fallback-v6:${it.name}", it.sourceId("pack"))
    }
  }

  @Test fun oldPublicationsKeepTheirSourceAssociationButRequireTheNewRenderingContract() {
    for (version in listOf(1, 2, 3, 4, 5)) {
      val old = "pack:system-fallback-v$version:DEFAULT"
      assertEquals("pack", SystemIconFallback.baseSourceId(old))
      assertEquals("pack:system-fallback-v6:DEFAULT", SystemIconFallback.DEFAULT.sourceId(old))
      assertNotEquals(old, SystemIconFallback.DEFAULT.sourceId(old))
      assertEquals(SystemIconFallback.DEFAULT.sourceId(old),
        SystemIconFallback.DEFAULT.sourceId(SystemIconFallback.DEFAULT.sourceId(old)))
    }
  }

  @Test fun downloadedStylesPersistWithIndependentIdentities() {
    val hyper = SystemIconFallback.perfect("HyperOS4")
    val other = SystemIconFallback.perfect("OriginOS")
    assertEquals("HyperOS4", hyper.perfectStyle)
    assertEquals(hyper, SystemIconFallback.valueOf(hyper.name))
    assertNotEquals(hyper.sourceId("pack"), other.sourceId("pack"))
    assertEquals("pack", SystemIconFallback.baseSourceId(other.sourceId(hyper.sourceId("pack"))))
  }

  @Test fun invalidStyleNamesCannotInjectManifestLinesOrPaths() {
    listOf("", " ", ".", "..", "../icons", "x\\icons", "x\nDEFAULT", "x\u0000", "x".repeat(129)).forEach {
      assertTrue(it, runCatching { SystemIconFallback.perfect(it) }.isFailure)
    }
    assertTrue(runCatching { SystemIconFallback.valueOf("unknown") }.isFailure)
    assertNull(SystemIconFallback.DEFAULT.perfectStyle)
  }
}
