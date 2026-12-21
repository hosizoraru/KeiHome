package os.kei.hyper.home.ui.main

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.LocaleList
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.platform.app.InstrumentationRegistry
import com.tencent.mmkv.MMKV
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import os.kei.hyper.home.MainNavigation
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppLocalStorage
import os.kei.hyper.home.data.AppPreferences
import os.kei.hyper.home.data.AppPreferencesState
import os.kei.hyper.home.data.OnboardingPreferences
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.data.supportsLowBrightnessContrast
import os.kei.hyper.home.data.supportsSystemDarkStyle
import os.kei.hyper.home.status.NativeIconImportReport
import os.kei.hyper.home.status.NativeThemeWindowActivity
import os.kei.hyper.home.ui.theme.KeiHomeTheme

class PackSettingsUiTest {
  @get:Rule(order = 0) val foregroundHost = ForegroundComposeHostRule()
  @get:Rule(order = 1) val rule = createComposeRule()
  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private val id = "pack_settings_nav_${UUID.randomUUID()}"
  private val store by lazy { OnboardingPreferences(context, id, existingConfiguration = false) }

  private val preferenceFiles = mutableListOf<String>()

  @After fun clean() {
    preferenceFiles.forEach(context::deleteSharedPreferences)
    AppLocalStorage.open(context, id).close()
    MMKV.removeStorage(id)
  }

  private fun waitForTag(tag: String) {
    rule.waitUntil(10_000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    finishAnimations()
  }

  private fun finishAnimations() {
    rule.waitForIdle()
    rule.mainClock.advanceTimeBy(1_000)
    rule.waitForIdle()
  }

  private fun back() {
    val buttons = rule.onAllNodesWithContentDescription(context.getString(R.string.pack_back))
    rule.waitUntil(10_000) {
      buttons.fetchSemanticsNodes().indices.count { buttons[it].isDisplayed() } == 1
    }
    val visible = buttons.fetchSemanticsNodes().indices.single { buttons[it].isDisplayed() }
    buttons[visible].performClick()
  }

  @Test fun preferencesBelongToPacksAndBackReturnsToPacks() {
    val preferences = AppPreferences.get(context)
    val original = preferences.state.value
    store.complete()
    rule.setContent { KeiHomeTheme { MainNavigation(store) } }
    val expand = rule.onAllNodesWithContentDescription(context.getString(R.string.navigation_expand))
    if (expand.fetchSemanticsNodes().isNotEmpty()) {
      expand[0].performClick()
      finishAnimations()
    }
    rule.onNode(hasText(context.getString(R.string.navigation_settings)) and isSelectable()).performClick()
    finishAnimations()
    rule.onNodeWithText(context.getString(R.string.pack_action_settings)).assertDoesNotExist()
    rule.onNode(hasText(context.getString(R.string.navigation_icon_packs)) and isSelectable()).performClick()
    finishAnimations()
    rule.onNode(hasText(context.getString(R.string.navigation_icon_packs)) and isSelectable()).assertIsSelected()
    val settings = hasText(context.getString(R.string.pack_action_settings))
    rule.onNode(settings and hasClickAction()).performScrollTo().assertIsDisplayed().performClick()
    waitForTag("icon-packs.settings")
    rule.onNodeWithText(context.getString(R.string.pack_settings_generation)).assertIsDisplayed()
    rule.onNodeWithText(context.getString(R.string.pack_auto_apply)).assertIsDisplayed()
    rule.onNodeWithText(context.getString(R.string.pack_installed_icons_only)).assertIsDisplayed()
    rule.onNodeWithTag("settings.compact-pack-hints").assertDoesNotExist()
    rule.onNodeWithTag("icon-packs.complete-system-icon-config").assertDoesNotExist()
    rule.onNodeWithTag("icon-packs.open-mask").performScrollTo().performClick()
    waitForTag("icon-mask.page")
    rule.onNodeWithTag("icon-mask.import").assertIsDisplayed()
    rule.onNodeWithTag("icon-mask.mode.auto").performScrollTo().assertIsDisplayed()
    rule.onNodeWithTag("icon-mask.mode.hyperos4").performScrollTo().assertIsDisplayed()
    rule.onNodeWithTag("icon-mask.mode.custom").performScrollTo().assertIsDisplayed()
    rule.onNodeWithTag("icon-mask.mode.off").performScrollTo().assertIsDisplayed()
    rule.waitUntil(15_000) {
      rule.onAllNodesWithTag("icon-mask.pack").fetchSemanticsNodes().isNotEmpty()
    }
    rule.onNodeWithText(context.getString(R.string.icon_mask_compare_original)).performScrollTo().assertIsDisplayed()
    rule.onNodeWithText(context.getString(R.string.icon_mask_compare_hyperos4)).assertIsDisplayed()
    rule.waitUntil(20_000) {
      listOf(R.string.icon_mask_compare_original, R.string.icon_mask_compare_hyperos4).all {
        rule.onAllNodesWithContentDescription(context.getString(it)).fetchSemanticsNodes().isNotEmpty()
      }
    }
    rule.runOnIdle { assertEquals("Opening mask comparisons must not edit preferences", original, preferences.state.value) }
    back()
    waitForTag("icon-packs.settings")
    rule.onNodeWithTag("settings.icon-previews").performScrollTo().assertIsDisplayed()
    back()
    rule.onNode(hasText(context.getString(R.string.navigation_icon_packs)) and isSelectable()).assertIsSelected()
    rule.onNodeWithText(context.getString(R.string.pack_action_settings)).assertExists()
    rule.runOnIdle { assertEquals("Navigation must not change the active configuration", original, preferences.state.value) }
  }

  @Test fun wizardShortcutReturnsToItsOriginalStep() {
    val preferences = AppPreferences.get(context)
    val original = preferences.state.value
    store.visit(2)
    rule.setContent { KeiHomeTheme { MainNavigation(store) } }
    waitForTag("setup.page.2")
    rule.onNodeWithText(context.getString(R.string.setup_os4_icons_more)).performScrollTo().performClick()
    waitForTag("icon-packs.settings")
    rule.onNodeWithText(context.getString(R.string.pack_auto_apply)).assertIsDisplayed()
    rule.onNodeWithTag("icon-packs.open-mask").performScrollTo().performClick()
    waitForTag("icon-mask.page")
    rule.onNodeWithTag("icon-mask.mode.auto").performScrollTo().assertIsDisplayed()
    back()
    waitForTag("icon-packs.settings")
    back()
    rule.onNodeWithTag("setup.page.2").assertIsDisplayed()
    rule.runOnIdle { assertEquals("Wizard shortcuts must not enable or apply mask settings", original, preferences.state.value) }
  }

  @Test fun wideShortcutsSwitchDetailsAndBackReturnsToTheOwningTabAfterResize() {
    var width by mutableStateOf(900.dp)
    store.complete()
    rule.setContent {
      CompositionLocalProvider(LocalDensity provides Density(1f)) {
        KeiHomeTheme {
          Box(Modifier.size(width, 700.dp)) { MainNavigation(store) }
        }
      }
    }
    fun selectShortcut(shortcut: MainShortcut, destinationTag: String) {
      val match = hasText(context.getString(shortcut.title)) and hasClickAction() and
        hasAnyAncestor(hasTestTag("adaptive.rail"))
      val expand = rule.onAllNodesWithContentDescription(context.getString(R.string.navigation_expand))
      if (expand.fetchSemanticsNodes().isNotEmpty()) expand[0].performClick()
      rule.waitUntil(10_000) { rule.onAllNodes(match).fetchSemanticsNodes().size == 1 }
      rule.onNode(match).performScrollTo().assertIsDisplayed().performClick()
      waitForTag(destinationTag)
    }

    selectShortcut(MainShortcut.LIBRARY, "icon-packs.library")
    selectShortcut(MainShortcut.MONET, "icon-packs.monet.destination")

    rule.runOnIdle { width = 744.dp }
    rule.onNodeWithTag("adaptive.rail").assertIsDisplayed()
    rule.runOnIdle { width = 520.dp }
    rule.onNodeWithTag("adaptive.rail").assertDoesNotExist()
    rule.onNodeWithTag("icon-packs.monet.destination").assertIsDisplayed()
    back()
    rule.onNode(hasText(context.getString(R.string.navigation_icon_packs)) and isSelectable())
      .assertIsSelected()

    rule.runOnIdle { width = 900.dp }
    rule.onNodeWithTag("adaptive.rail").assertIsDisplayed()
    selectShortcut(MainShortcut.DARK_MODE, "desktop.page.dark-mode")
    val orderedRows = buildList {
      if (supportsSystemDarkStyle()) add("desktop.dark-mode.system-style")
      if (supportsLowBrightnessContrast()) add("dark-mode.low-contrast.switch")
      addAll(DarkModePage.entries.map { "desktop.dark-mode.${it.route}" })
    }
    val positions = orderedRows.map { rule.onNodeWithTag(it).getUnclippedBoundsInRoot().top }
    assertTrue("Dark mode rows must follow their group order",
      positions.zipWithNext().all { (above, below) -> above < below })
    val controls = mapOf(
      DarkModePage.WALLPAPER to listOf("wallpaper-dimming.switch", "wallpaper-presets.open"),
      DarkModePage.ICONS to listOf("desktop.dark-mode.icon-dimming", "desktop.dark-mode.label-badge-dimming"),
      DarkModePage.SPLASH to listOf("splash-appearance.switch"),
    )
    controls.forEach { (page, tags) ->
      tags.forEach { rule.onNodeWithTag(it).assertDoesNotExist() }
      rule.onNodeWithTag("desktop.dark-mode.${page.route}").performScrollTo().performClick()
      waitForTag("desktop.page.dark-mode.${page.route}")
      tags.forEach { rule.onNodeWithTag(it).performScrollTo().assertIsDisplayed() }
      back()
      waitForTag("desktop.page.dark-mode")
    }
    rule.onNodeWithTag("desktop.dark-mode.tools").performScrollTo().performClick()
    waitForTag("desktop.page.tools")
    back()
    waitForTag("desktop.page.dark-mode")
    back()
    rule.onNode(hasText(context.getString(R.string.navigation_desktop)) and isSelectable())
      .assertIsSelected()
  }

  private val tag = "icon-packs.open-current"

  @Test fun defaultOnSwitchDispatchesAndPersistsFalseAndTrueAcrossReopenedPreferences() {
    val storageName = "pack_settings_test_${UUID.randomUUID()}".also(preferenceFiles::add)
    val storage = context.getSharedPreferences(storageName, Context.MODE_PRIVATE)
    assertTrue(storage.edit()
      .putBoolean("auto_apply_icons", false)
      .putBoolean("installed_icons_only", true)
      .putBoolean("remember_menus", false)
      .putBoolean("icon_previews", false)
      .putString("unrelated_key", "keep")
      .commit())
    val originalValues = storage.all.toMap()
    var preferences by mutableStateOf(AppPreferences(storage, SystemIconFallback.entries))
    val originalState = preferences.state.value
    val changes = mutableListOf<Boolean>()
    val unrelatedChanges = mutableListOf<String>()
    rule.setContent {
      KeiHomeTheme {
        val current = preferences
        val state by current.state.collectAsStateWithLifecycle()
        Column(Modifier.verticalScroll(rememberScrollState())) {
          PackSettingsContent(
            preferences = state,
            onAutoApply = { unrelatedChanges += "auto-apply" },
            onInstalledOnly = { unrelatedChanges += "installed-only" },
            onRememberMenus = { unrelatedChanges += "remember-menus" },
            onPreviews = { unrelatedChanges += "previews" },
            onOpenCurrentIconPack = {
              changes += it
              current.setOpenCurrentIconPack(it)
            },
            onKeepLatestGeneratedPacks = { unrelatedChanges += "keep-latest-generated-packs" },
          )
        }
      }
    }

    rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
    rule.onNodeWithText(context.getString(R.string.pack_settings_experience)).assertExists()
    toggle().assertIsOn()
    rule.runOnIdle {
      assertTrue(originalState.openCurrentIconPack)
      assertFalse(storage.contains(KEY))
      assertEquals(originalValues, storage.all)
      assertEquals(emptyList<Boolean>(), changes)
      assertEquals(emptyList<String>(), unrelatedChanges)
    }

    for ((index, value) in listOf(false, true).withIndex()) {
      toggle().performClick()
      if (value) toggle().assertIsOn() else toggle().assertIsOff()
      val expectedChanges = listOf(false, true).take(index + 1)
      rule.runOnIdle {
        val expectedState = originalState.copy(openCurrentIconPack = value)
        assertEquals(expectedChanges, changes)
        assertEquals(emptyList<String>(), unrelatedChanges)
        assertEquals(expectedState, preferences.state.value)
        assertEquals(value, storage.getBoolean(KEY, !value))
        assertEquals(originalValues + (KEY to value), storage.all)

        val reopened = AppPreferences(
          context.getSharedPreferences(storageName, Context.MODE_PRIVATE), SystemIconFallback.entries)
        assertEquals(expectedState, reopened.state.value)
        preferences = reopened
      }
      if (value) toggle().assertIsOn() else toggle().assertIsOff()
      rule.runOnIdle {
        assertEquals("Restoring preferences must not dispatch another callback", expectedChanges, changes)
        assertEquals(emptyList<String>(), unrelatedChanges)
        assertEquals(originalValues + (KEY to value), storage.all)
      }
    }
  }

  private fun toggle() = rule.onNode(
    isToggleable() and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)

  private val retentionTag = "settings.keep-latest-generated-packs"

  @Test fun retentionDefaultsOnInAllLocalesWithoutCompactSettingAndSurvivesDisabledMenuMemory() {
    val locale = mutableStateOf("en")
    val state = mutableStateOf(AppPreferencesState(rememberMenuSelections = false))
    val changes = mutableListOf<Boolean>()
    rule.setContent {
      val configuration = Configuration(context.resources.configuration).apply {
        setLocales(LocaleList.forLanguageTags(locale.value))
      }
      val localizedContext = context.createConfigurationContext(configuration)
      CompositionLocalProvider(LocalContext provides localizedContext, LocalConfiguration provides configuration) {
        KeiHomeTheme {
          Column(Modifier.verticalScroll(rememberScrollState())) {
            PackSettingsContent(state.value, {}, {}, {
              state.value = state.value.copy(rememberMenuSelections = it)
            }, {}, showAutoApply = false, showInstalledOnly = false, showPreviews = false,
              onKeepLatestGeneratedPacks = {
                changes += it
                state.value = state.value.copy(keepLatestGeneratedPacks = it)
              })
          }
        }
      }
    }
    for (tag in listOf("en", "zh-CN", "ja")) {
      val resources = context.createConfigurationContext(Configuration(context.resources.configuration).apply {
        setLocales(LocaleList.forLanguageTags(tag))
      }).resources
      rule.runOnIdle { locale.value = tag }
      rule.onNodeWithTag(retentionTag).performScrollTo()
      rule.onNodeWithText(resources.getString(R.string.generated_pack_retention_title)).assertExists()
      rule.onNodeWithText(resources.getString(R.string.generated_pack_retention_summary)).assertExists()
      rule.onNodeWithTag("settings.compact-pack-hints").assertDoesNotExist()
      retentionToggle().assertIsOn().performClick()
      retentionToggle().assertIsOff().performClick()
      retentionToggle().assertIsOn()
      rule.runOnIdle { assertFalse(state.value.rememberMenuSelections) }
      rule.onNodeWithTag("settings.remember-pack-menus").performScrollTo()
      menuToggle().assertIsOff().performClick()
      rule.runOnIdle { assertTrue(state.value.keepLatestGeneratedPacks) }
      menuToggle().assertIsOn().performClick()
    }
    rule.runOnIdle { assertEquals(listOf(false, true, false, true, false, true), changes) }
  }

  @Test fun retentionIsSearchableInPacksSectionAndUsesSharedCallback() {
    val query = mutableStateOf(context.getString(R.string.generated_pack_retention_title))
    val section = mutableStateOf<SettingsSection?>(SettingsSection.PACKS)
    val state = mutableStateOf(AppPreferencesState())
    val changes = mutableListOf<Boolean>()
    rule.setContent {
      KeiHomeTheme {
        Column(Modifier.verticalScroll(rememberScrollState())) {
          SettingsContent(
            preferences = state.value,
            onPreviewsChange = {}, onClearIconCache = {}, onPageUserScrollChange = {},
            onPagerGestureChange = {}, onAutoApplyChange = {}, onInstalledIconsOnlyChange = {},
            onRememberMenusChange = {},
            splash = ThemeEffectsUiState(), splashInScope = false, onSplashChange = {},
            themeEffects = ThemeEffectsUiState(), framework = FrameworkUiState(),
            onThemeEffectsChange = {}, onOpenNotices = {}, launcherLabelsContent = {},
            dockGlassContent = {}, fallbackContent = {},
            query = query.value, section = section.value,
            onKeepLatestGeneratedPacksChange = {
              changes += it
              state.value = state.value.copy(keepLatestGeneratedPacks = it)
            },
          )
        }
      }
    }
    retentionToggle().assertIsOn().performClick()
    retentionToggle().assertIsOff()
    rule.onNodeWithTag("settings.compact-pack-hints").assertDoesNotExist()
    rule.runOnIdle { query.value = context.getString(R.string.generated_pack_retention_summary) }
    retentionToggle().assertIsOff()
    rule.runOnIdle { section.value = SettingsSection.APP }
    rule.onNodeWithTag(retentionTag).assertDoesNotExist()
    rule.runOnIdle { section.value = SettingsSection.PACKS }
    retentionToggle().assertIsOff()
    rule.runOnIdle { assertEquals(listOf(false), changes) }
  }

  private fun retentionToggle() = rule.onNode(
    isToggleable() and hasAnyAncestor(hasTestTag(retentionTag)), useUnmergedTree = true)

  private fun menuToggle() = rule.onNode(
    isToggleable() and hasAnyAncestor(hasTestTag("settings.remember-pack-menus")), useUnmergedTree = true)

  @Test fun switchPersistsAndOnlyOffersManualHandoffForAnImportedRecord() {
    val storageName = "pack_settings_test_${UUID.randomUUID()}".also(preferenceFiles::add)
    val storage = context.getSharedPreferences(storageName, Context.MODE_PRIVATE)
    val prefs = AppPreferences(storage, SystemIconFallback.entries)
    val imported = NativeIconImportReport("token", 0, "source", "IMPORTED", "local",
      convertedReady = false)
    var report by mutableStateOf(imported)
    var busy by mutableStateOf(false)
    var launch: Intent? = null
    var launchOptions: Bundle? = null
    rule.setContent {
      KeiHomeTheme {
        val preferences by prefs.state.collectAsStateWithLifecycle()
        Column {
          PackSettingsContent(
            preferences, onAutoApply = {}, onInstalledOnly = {}, onRememberMenus = {}, onPreviews = {},
            showAutoApply = false, showInstalledOnly = false, showRememberMenus = false, showPreviews = false,
            onManualThemeFallback = prefs::setManualThemeFallback,
          )
          val host = LocalContext.current
          val recordingHost = object : ContextWrapper(host) {
            override fun startActivity(intent: Intent) {
              launch = intent
            }

            override fun startActivity(intent: Intent, options: Bundle?) {
              launch = intent
              launchOptions = options
            }
          }
          CompositionLocalProvider(LocalContext provides recordingHost) {
            NativeThemeLink(report, autoApply = false, enabled = !busy,
              manualFallback = preferences.manualThemeFallback)
          }
        }
      }
    }
    val toggle = rule.onNode(isToggleable() and hasAnyAncestor(hasTestTag("icon-packs.manual-theme-fallback")),
      useUnmergedTree = true)
    val view = rule.onNodeWithContentDescription(context.getString(R.string.pack_action_view))
    val apply = rule.onNodeWithContentDescription(context.getString(R.string.pack_apply_native))
    toggle.assertIsOff()
    view.assertDoesNotExist()
    apply.assertDoesNotExist()

    toggle.performClick().assertIsOn()
    view.assertIsEnabled().performClick()
    apply.assertDoesNotExist()
    rule.onNodeWithText(context.getString(R.string.pack_manual_theme_validation_incomplete)).assertExists()
    rule.runOnIdle {
      assertTrue(AppPreferences(storage, SystemIconFallback.entries).state.value.manualThemeFallback)
      assertTrue(prefs.state.value.autoApplyIconPack)
      val activity = requireNotNull(launch)
      assertEquals(1, launchOptions?.getInt("android.activity.windowingMode"))
      val detail = requireNotNull(activity.getParcelableExtra(NativeThemeWindowActivity.THEME, Intent::class.java))
      assertEquals("com.android.thememanager", detail.component?.packageName)
      assertEquals("local", detail.data?.fragment)
      assertEquals("icons", detail.getStringExtra("REQUEST_RESOURCE_CODE"))
      assertEquals(-1, detail.getIntExtra("REQUEST_RES_GROUP", 0))
      assertEquals(-1, detail.getIntExtra("REQUEST_RES_INDEX", 0))
      assertFalse(detail.hasExtra("keihome.AUTO_APPLY_TOKEN"))
      busy = true
    }
    view.assertIsNotEnabled()
    rule.runOnIdle { busy = false; report = imported.copy(status = "UNCERTAIN") }
    view.assertDoesNotExist()
    rule.runOnIdle { report = imported.copy(status = "FAILED") }
    view.assertDoesNotExist()
    rule.runOnIdle { report = imported.copy(localId = null) }
    view.assertDoesNotExist()

    toggle.performClick().assertIsOff()
    rule.runOnIdle {
      assertFalse(AppPreferences(storage, SystemIconFallback.entries).state.value.manualThemeFallback)
      report = imported.copy(convertedReady = true)
    }
    apply.assertIsEnabled()
  }

  private fun monetToggle(tag: String) = rule.onNode(
    isToggleable() and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)

  @Test fun monetArtworkPreferencesPaddingWorksIndependentlyAndLocksDuringGeneration() {
    rule.setContent {
      var enabled by remember { mutableStateOf(false) }
      var padding by remember { mutableStateOf(false) }
      KeiHomeTheme { Column {
        MonetArtworkPreferences(enabled, padding, true, { enabled = it }, { padding = it })
      } }
    }
    val child = monetToggle("monet.fullbleed.padding")
    child.assertIsOff().assertIsEnabled().performClick().assertIsOn()
    monetToggle("monet.unadapted").assertIsOff().performClick()
    child.assertIsOn().assertIsEnabled()
    monetToggle("monet.unadapted").performClick()
    child.assertIsOn().assertIsEnabled()
    monetToggle("monet.unadapted").performClick()
    child.assertIsOn().assertIsEnabled()
  }

  @Test fun monetArtworkPreferencesLockWhenBusy() {
    rule.setContent {
      KeiHomeTheme { Column { MonetArtworkPreferences(true, false, false, {}, {}) } }
    }
    monetToggle("monet.unadapted").assertIsNotEnabled()
    monetToggle("monet.fullbleed.padding").assertIsOff().assertIsNotEnabled()
  }

  private companion object {
    const val KEY = "open_current_icon_pack"
  }
}
