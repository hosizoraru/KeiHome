package os.kei.hyper.home.data

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test
import os.kei.hyper.home.ui.main.AppLanguage

class AppDisplayPreferencesTest {
  @Test fun monetDisclosuresDefaultToExpandedAndRestoreIndependently() {
    val store = Store(legacyValues())
    val originalValues = store.values.toMap()
    val preferences = store.open()
    val defaults = preferences.state.value
    assertEquals(true, defaults.monetPalettesExpanded)
    assertEquals(true, defaults.monetIconColorsExpanded)
    assertEquals(originalValues, store.values)

    preferences.setMonetPalettesExpanded(false)
    val palettesCollapsed = defaults.copy(monetPalettesExpanded = false)
    assertEquals(palettesCollapsed, preferences.state.value)
    assertEquals(palettesCollapsed, store.open().state.value)

    preferences.setMonetIconColorsExpanded(false)
    preferences.setMonetPalettesExpanded(true)
    val iconColorsCollapsed = defaults.copy(monetIconColorsExpanded = false)
    assertEquals(iconColorsCollapsed, preferences.state.value)
    assertEquals(iconColorsCollapsed, store.open().state.value)
    assertEquals(originalValues + mapOf("monet_palettes_expanded" to true,
      "monet_icon_colors_expanded" to false), store.values)
  }

  @Test fun displayControlsUseDefaultsWithoutMigratingExistingChoices() {
    val store = Store(legacyValues())
    val before = store.values.toMap()
    val state = store.open().state.value

    assertEquals(100, state.appScalePercent)
    assertEquals(true, state.squircleShapes)
    assertEquals(true, state.scrollEndHaptic)
    assertEquals(AppTopBarBlur.OFF, state.topBarBlur)
    assertEquals(before, store.values)
    assertEquals(AppTopBarBlur.PROGRESSIVE, Store(mutableMapOf()).open().state.value.topBarBlur)
  }

  @Test fun scaleAndDisabledEffectsRestoreWithOtherAppearancePreferences() {
    val store = Store(legacyValues())
    val initial = store.open().state.value
    val preferences = store.open()
    preferences.setSquircleShapes(false)
    preferences.setScrollEndHaptic(false)
    preferences.setAppScalePercent(107)
    val expected = initial.copy(squircleShapes = false, scrollEndHaptic = false, appScalePercent = 107)

    assertEquals(expected, preferences.state.value)
    assertEquals(expected, store.open().state.value)
  }

  @Test fun scaleStaysWithinSupportedRangeWhenRestoredAndSaved() {
    val store = Store(mutableMapOf("ui_scale_percent" to 70))
    val preferences = store.open()
    assertEquals(80, preferences.state.value.appScalePercent)
    assertEquals(70, store.values["ui_scale_percent"])

    preferences.setAppScalePercent(120)
    assertEquals(110, preferences.state.value.appScalePercent)
    assertEquals(110, store.open().state.value.appScalePercent)
  }

  @Test fun missingStyleDefaultsToOs4GlassWithoutWritingPreferences() {
    assertEquals(AppNavigationBarStyle.OS4_GLASS, AppPreferencesState().navigationBarStyle)
    for (values in listOf(mutableMapOf<String, Any>(), legacyValues())) {
      val store = Store(values)
      val before = store.values.toMap()

      assertEquals(AppNavigationBarStyle.OS4_GLASS, store.open().state.value.navigationBarStyle)
      assertEquals(before, store.values)
      assertFalse(store.values.containsKey("navigation_bar_style"))
    }
  }

  @Test fun bothStylesRestoreWithoutOverwritingOtherPreferences() {
    for (style in AppNavigationBarStyle.entries) {
      val store = Store(legacyValues().apply { put("navigation_bar_style", style.name) })
      val before = store.values.toMap()

      assertEquals(style, store.open().state.value.navigationBarStyle)
      assertEquals(before, store.values)
    }
  }

  @Test fun changesUpdateStateImmediatelyAndPersistAcrossInstancesPreservingOtherKeys() {
    val store = Store(legacyValues())
    val originalValues = store.values.toMap()
    val originalState = store.open().state.value
    var preferences = store.open()

    for (style in listOf(AppNavigationBarStyle.OS4_GLASS, AppNavigationBarStyle.IOS_LIKE,
        AppNavigationBarStyle.OS4_GLASS)) {
      preferences.setNavigationBarStyle(style)
      assertEquals(originalState.copy(navigationBarStyle = style), preferences.state.value)
      assertEquals(originalValues + ("navigation_bar_style" to style.name), store.values)
      preferences = store.open()
      assertEquals(originalState.copy(navigationBarStyle = style), preferences.state.value)
    }
  }

  @Test fun unknownStylesFallBackWithoutRewritingStorageAndCanBeReplaced() {
    for (name in listOf("FUTURE_STYLE", "", "ios_like", " OS4_GLASS ")) {
      val store = Store(legacyValues().apply { put("navigation_bar_style", name) })
      val before = store.values.toMap()
      val preferences = store.open()

      assertEquals(AppNavigationBarStyle.OS4_GLASS, preferences.state.value.navigationBarStyle)
      assertEquals(before, store.values)
      preferences.setNavigationBarStyle(AppNavigationBarStyle.OS4_GLASS)
      assertEquals(AppNavigationBarStyle.OS4_GLASS, preferences.state.value.navigationBarStyle)
      assertEquals(AppNavigationBarStyle.OS4_GLASS, store.open().state.value.navigationBarStyle)
      assertEquals(before + ("navigation_bar_style" to AppNavigationBarStyle.OS4_GLASS.name), store.values)
    }
  }

  private fun legacyValues(): MutableMap<String, Any> = mutableMapOf(
    "appearance" to AppAppearance.DARK.name,
    "ui_color_mode" to AppColorMode.MONET.name,
    "remember_menus" to false,
    "icon_previews" to false,
    "top_bar_blur" to AppTopBarBlur.OFF.name,
    "coloros_component_com.example.app" to true,
    "browser_show_system" to true,
    "pack_sort_order" to 2,
    "unrelated_key" to "keep",
  )

  private class Store(val values: MutableMap<String, Any>) {
    private val preferences = Proxy.newProxyInstance(
      SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java),
    ) { _, method, args ->
      when (method.name) {
        "getAll" -> values.toMap()
        "getString", "getBoolean", "getLong", "getInt" -> values[args!![0] as String] ?: args[1]
        "contains" -> values.containsKey(args!![0] as String)
        "edit" -> editor()
        else -> error("Unexpected preference call: ${method.name}")
      }
    } as SharedPreferences

    fun open() = AppPreferences(preferences, SystemIconFallback.entries)

    private fun editor(): SharedPreferences.Editor {
      val pending = mutableMapOf<String, Any>()
      return Proxy.newProxyInstance(
        SharedPreferences.Editor::class.java.classLoader, arrayOf(SharedPreferences.Editor::class.java),
      ) { editor, method, args ->
        when (method.name) {
          "putString", "putBoolean", "putInt" -> {
            pending[args!![0] as String] = requireNotNull(args[1])
            editor
          }
          "apply" -> {
            values.putAll(pending)
            null
          }
          else -> error("Unexpected editor call: ${method.name}")
        }
      } as SharedPreferences.Editor
    }
  }

  @Test fun savesEveryUserChoiceIncludingDirectionAndOverlayVisibility() {
    val value = IconBrowserOptions(2, 1, 2, 4, 3, true, true, true)
    assertEquals(value, IconBrowserOptions.restore(value.stored()))
  }
  @Test fun olderAndInvalidStorageRestoresSafeDefaults() {
    assertEquals(IconBrowserOptions(), IconBrowserOptions.restore(emptyMap<String, Any>()))
    assertEquals(IconBrowserOptions(), IconBrowserOptions.restore(mapOf("scope" to 3,
      "origin" to -1, "coverage" to "2", "support" to 5, "sort" to 4, "overlays" to "true")))
  }

  @Test
  fun recognizesSystemAndRegionalLanguagePreferences() {
    assertEquals(AppLanguage.SYSTEM, AppLanguage.fromTag(""))
    assertEquals(AppLanguage.CHINESE, AppLanguage.fromTag("zh-Hans-CN"))
    assertEquals(AppLanguage.ENGLISH, AppLanguage.fromTag("en-US,ja"))
    assertEquals(AppLanguage.JAPANESE, AppLanguage.fromTag("ja-JP"))
  }

  @Test
  fun doesNotMisrepresentUnsupportedLanguages() {
    assertNull(AppLanguage.fromTag("zh-Hant-TW"))
    assertNull(AppLanguage.fromTag("fr"))
  }

  @Test fun newOptionDefaultsOffPersistsAndDoesNotEnableItsParent() {
    val store = Store(mutableMapOf())
    val preferences = store.open()
    assertFalse(preferences.state.value.monetFullBleedIconPadding)
    preferences.setMonetFullBleedIconPadding(true)
    assertTrue(store.open().state.value.monetFullBleedIconPadding)
    assertFalse(preferences.state.value.monetUnadaptedIcons)
    preferences.setMonetUnadaptedIcons(true)
    preferences.setMonetUnadaptedIcons(false)
    assertTrue(preferences.state.value.monetFullBleedIconPadding)
    preferences.setMonetFullBleedIconPadding(false)
    assertFalse(store.open().state.value.monetFullBleedIconPadding)
  }

  @Test
  fun retiredGestureRestoresSupportedModeWithoutChangingAppearance() {
    val store = Store(mutableMapOf(
      "pager_gesture" to "IOS_LIKE",
      "appearance" to "DARK",
      "navigation_bar_style" to "IOS_LIKE",
    ))
    val preferences = store.open()
    assertEquals(AppPagerGesture.CROSS_AXIS, preferences.state.value.pagerGesture)
    assertEquals(AppAppearance.DARK, preferences.state.value.appearance)
    assertEquals(AppNavigationBarStyle.IOS_LIKE, preferences.state.value.navigationBarStyle)

    preferences.setPagerGesture(AppPagerGesture.NATIVE)
    val restored = store.open().state.value
    assertEquals(AppPagerGesture.NATIVE, restored.pagerGesture)
    assertEquals(AppAppearance.DARK, restored.appearance)
    assertEquals(AppNavigationBarStyle.IOS_LIKE, restored.navigationBarStyle)
  }

  @Test fun openCurrentIconPackDefaultsOnAndPersistsAcrossInstancesPreservingOtherState() {
    assertTrue(AppPreferencesState().openCurrentIconPack)
    val key = "open_current_icon_pack"
    fun existing() = mapOf<String, Any>(
      "appearance" to AppAppearance.DARK.name,
      "ui_color_mode" to AppColorMode.MONET.name,
      "auto_apply_icons" to false,
      "installed_icons_only" to true,
      "remember_menus" to false,
      "icon_previews" to false,
      "top_bar_blur" to AppTopBarBlur.OFF.name,
      "navigation_bar_style" to AppNavigationBarStyle.IOS_LIKE.name,
      PreservedIcons.KEY to setOf("com.example.saved"),
      "coloros_component_com.example.app" to true,
      "pack_sort_order" to 2,
      "unrelated_key" to "keep",
    )
    for (initial in listOf(emptyMap<String, Any>(), existing())) {
      val fake = FakeSharedPreferences(initial)
      assertTrue(fake.openAppPreferences().state.value.openCurrentIconPack)
      assertTrue(fake.openAppPreferences().state.value.openCurrentIconPack)
      assertEquals(initial, fake.values)
      assertFalse(fake.values.containsKey(key))
      assertEquals(0, fake.writes)
    }
    for (value in listOf(false, true)) {
      val fake = FakeSharedPreferences(existing() + (key to value))
      val expected = FakeSharedPreferences(existing()).openAppPreferences().state.value.copy(openCurrentIconPack = value)
      assertEquals(expected, fake.openAppPreferences().state.value)
      assertEquals(existing() + (key to value), fake.values)
      assertEquals(0, fake.writes)
    }
    val fake = FakeSharedPreferences(existing())
    val originalValues = fake.values.toMap()
    var preferences = fake.openAppPreferences()
    val originalState = preferences.state.value
    for ((index, value) in listOf(false, true, false, true).withIndex()) {
      preferences.setOpenCurrentIconPack(value)
      val expected = originalState.copy(openCurrentIconPack = value)
      assertEquals(expected, preferences.state.value)
      assertEquals(originalValues + (key to value), fake.values)
      assertEquals(index + 1, fake.writes)

      preferences = fake.openAppPreferences()
      assertEquals(expected, preferences.state.value)
      assertEquals(originalValues + (key to value), fake.values)
      assertEquals(index + 1, fake.writes)
    }
  }

  @Test fun packGuidanceRevisionsRemainIndependentMonotonicAndWriteFreeOnRead() {
    val saved = mutableMapOf<String, Int>()
    var writes = 0
    fun open() = PackGuidancePreferences(
      { saved[it] ?: 0 },
      { key, revision -> saved[key] = revision; writes++; true },
    )
    PackGuidancePage.entries.forEach { assertFalse(open().hasSeen(it)) }
    assertTrue(saved.isEmpty())
    assertEquals(0, writes)
    assertEquals(PackGuidancePage.entries.size, PackGuidancePage.entries.map { it.storageKey }.distinct().size)

    open().markSeen(PackGuidancePage.APPLE)
    assertTrue(open().hasSeen(PackGuidancePage.APPLE))
    PackGuidancePage.entries.filter { it != PackGuidancePage.APPLE }.forEach { assertFalse(open().hasSeen(it)) }
    repeat(5) { open().markSeen(PackGuidancePage.APPLE) }
    assertEquals(1, writes)

    val revision = PackGuidancePreferences.CURRENT_REVISION
    open().markSeen(PackGuidancePage.PERFECT, revision - 1)
    assertFalse(open().hasSeen(PackGuidancePage.PERFECT))
    open().markSeen(PackGuidancePage.PERFECT)
    assertTrue(open().hasSeen(PackGuidancePage.PERFECT))
    open().markSeen(PackGuidancePage.PERFECT, revision - 1)
    assertEquals(revision, saved[PackGuidancePage.PERFECT.storageKey])
    assertEquals(3, writes)

    saved.clear()
    PackGuidancePage.entries.forEachIndexed { index, page -> open().markSeen(page, index + 1) }
    PackGuidancePage.entries.forEachIndexed { index, page ->
      assertTrue(open().hasSeen(page, index + 1))
      assertFalse(open().hasSeen(page, index + 2))
    }
  }
}
