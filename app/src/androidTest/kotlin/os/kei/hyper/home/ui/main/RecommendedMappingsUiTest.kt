package os.kei.hyper.home.ui.main

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import com.tencent.mmkv.MMKV
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import os.kei.hyper.home.MainNavigation
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppLocalStorage
import os.kei.hyper.home.data.AppPreferences
import os.kei.hyper.home.data.AppPreferencesState
import os.kei.hyper.home.data.OnboardingPreferences
import os.kei.hyper.home.data.RecommendedIconMappings
import os.kei.hyper.home.data.ReleaseNotesPreferences
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.ui.theme.KeiHomeTheme

class RecommendedMappingsUiTest {
  @get:Rule(order = 0) val foregroundHost = ForegroundComposeHostRule()
  @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()
  private val context: Context get() = ApplicationProvider.getApplicationContext()

  private val nameTag = "icon-packs.system-name-matching"
  private val telegramTag = "recommended-mappings.telegram"
  private val phoneTag = "recommended-mappings.phone-companions"
  private val weiboTag = "recommended-mappings.weibo-lite"
  private val mtCanaryTag = "recommended-mappings.mt-manager-canary"
  private val colorOsTag = "recommended-mappings.coloros-theme-store"

  @Test fun movedNameMatchingUsesSavedValueAndAllSixSwitchesPersistIndependently() {
    val storageName = "recommended_mappings_${UUID.randomUUID()}"
    val storage = context.getSharedPreferences(storageName, Context.MODE_PRIVATE)
    storage.edit().putBoolean("system_app_name_matching", false).commit()
    val preferences = AppPreferences(storage, SystemIconFallback.entries)
    val host = Os4NavigationTestHost()
    try {
      rule.setContent {
        host.Provide {
          KeiHomeTheme {
            val state by preferences.state.collectAsStateWithLifecycle()
            RecommendedMappingsPage(state.systemAppNameMatching, state.telegramChannelMapping,
              state.phoneCompanionMapping, state.weiboLiteMapping, state.mtManagerCanaryMapping,
              state.colorOsThemeStoreMapping, nativeImporting = false,
              onSystemAppNameMatchingChange = preferences::setSystemAppNameMatching,
              onTelegramChannelMappingChange = preferences::setTelegramChannelMapping,
              onPhoneCompanionMappingChange = preferences::setPhoneCompanionMapping,
              onWeiboLiteMappingChange = preferences::setWeiboLiteMapping,
              onMtManagerCanaryMappingChange = preferences::setMtManagerCanaryMapping,
              onColorOsThemeStoreMappingChange = preferences::setColorOsThemeStoreMapping, onBack = {})
          }
        }
      }
      rule.onAllNodes(isToggleable(), useUnmergedTree = true).assertCountEquals(6)
      toggle(nameTag).assertIsOff()
      toggle(telegramTag).assertIsOn()
      toggle(phoneTag).assertIsOn()
      toggle(weiboTag).assertIsOn()
      toggle(mtCanaryTag).assertIsOff()
      toggle(colorOsTag).assertIsOn()
      rule.runOnIdle {
        assertEquals(true, AppPreferencesState().phoneCompanionMapping)
        assertEquals(false, AppPreferencesState().mtManagerCanaryMapping)
        assertEquals(false, storage.contains(RecommendedIconMappings.PHONE_COMPANION_KEY))
        assertEquals(false, storage.contains(RecommendedIconMappings.MT_MANAGER_CANARY_KEY))
        assertEquals(true, preferences.state.value.recommendedIconMappings.phoneCompanions)
        assertEquals(false, preferences.state.value.recommendedIconMappings.mtManagerCanary)
      }
      toggle(nameTag).performScrollTo().performClick().assertIsOn()
      toggle(telegramTag).performScrollTo().performClick().assertIsOff()
      toggle(mtCanaryTag).performScrollTo().performClick().assertIsOn()
      rule.runOnIdle {
        val restored = AppPreferences(storage, SystemIconFallback.entries).state.value
        assertEquals(true, storage.getBoolean("system_app_name_matching", false))
        assertEquals(true, storage.getBoolean(RecommendedIconMappings.MT_MANAGER_CANARY_KEY, false))
        assertEquals(true, restored.systemAppNameMatching)
        assertEquals(false, restored.telegramChannelMapping)
        assertEquals(true, restored.phoneCompanionMapping)
        assertEquals(true, restored.mtManagerCanaryMapping)
        assertEquals(true, restored.recommendedIconMappings.mtManagerCanary)
        assertEquals(true, restored.colorOsThemeStoreMapping)
      }
      toggle(phoneTag).performScrollTo().performClick().assertIsOff()
      rule.runOnIdle {
        val restored = AppPreferences(storage, SystemIconFallback.entries).state.value
        assertEquals(false, storage.getBoolean("phone_companion_mapping", true))
        assertEquals(false, restored.phoneCompanionMapping)
        assertEquals(false, restored.recommendedIconMappings.phoneCompanions)
        assertEquals(true, restored.systemAppNameMatching)
        assertEquals(false, restored.telegramChannelMapping)
        assertEquals(true, restored.mtManagerCanaryMapping)
        assertEquals(true, restored.colorOsThemeStoreMapping)
      }
      toggle(colorOsTag).performScrollTo().performClick().assertIsOff()
      toggle(weiboTag).performScrollTo().performClick().assertIsOff()
      toggle(mtCanaryTag).performScrollTo().performClick().assertIsOff()
      toggle(nameTag).performScrollTo().performClick().assertIsOff()
      toggle(phoneTag).performScrollTo().performClick().assertIsOn()
      rule.runOnIdle {
        val restored = AppPreferences(storage, SystemIconFallback.entries).state.value
        assertEquals(false, storage.getBoolean("system_app_name_matching", true))
        assertEquals(false, restored.systemAppNameMatching)
        assertEquals(false, restored.telegramChannelMapping)
        assertEquals(true, storage.getBoolean("phone_companion_mapping", false))
        assertEquals(true, restored.phoneCompanionMapping)
        assertEquals(true, restored.recommendedIconMappings.phoneCompanions)
        assertEquals(false, restored.recommendedIconMappings.weiboLite)
        assertEquals(false, restored.recommendedIconMappings.mtManagerCanary)
        assertEquals(false, restored.colorOsThemeStoreMapping)
      }
    } finally {
      context.deleteSharedPreferences(storageName)
    }
  }

  @Test fun nativeImportDisablesEverySwitchWithoutChangingValuesAndUnlocksAfterCompletion() {
    var importing by mutableStateOf(true)
    var name by mutableStateOf(false)
    var telegram by mutableStateOf(true)
    var phone by mutableStateOf(true)
    var weibo by mutableStateOf(true)
    var mtCanary by mutableStateOf(false)
    var colorOs by mutableStateOf(false)
    val changes = mutableListOf<String>()
    val host = Os4NavigationTestHost()
    rule.setContent {
      host.Provide {
        KeiHomeTheme {
          RecommendedMappingsPage(name, telegram, phone, weibo, mtCanary, colorOs, importing,
            { name = it; changes += "name:$it" },
            { telegram = it; changes += "telegram:$it" },
            { phone = it; changes += "phone:$it" },
            { weibo = it; changes += "weibo:$it" },
            { mtCanary = it; changes += "mtCanary:$it" },
            { colorOs = it; changes += "coloros:$it" }, onBack = {})
        }
      }
    }
    rule.onNodeWithTag("recommended-mappings.importing").assertExists()
    for (tag in listOf(nameTag, telegramTag, phoneTag, weiboTag, mtCanaryTag, colorOsTag)) {
      toggle(tag).performScrollTo().assertIsNotEnabled().performTouchInput { click(center) }
    }
    toggle(nameTag).assertIsOff()
    toggle(telegramTag).assertIsOn()
    toggle(phoneTag).assertIsOn()
    toggle(weiboTag).assertIsOn()
    toggle(mtCanaryTag).assertIsOff()
    toggle(colorOsTag).assertIsOff()
    rule.runOnIdle {
      assertEquals(emptyList<String>(), changes)
      importing = false
    }
    rule.onNodeWithTag("recommended-mappings.importing").assertDoesNotExist()
    for (tag in listOf(nameTag, telegramTag, phoneTag, weiboTag, mtCanaryTag, colorOsTag)) {
      toggle(tag).performScrollTo().assertIsEnabled().performClick()
    }
    val expectedChanges = listOf(
      "name:true", "telegram:false", "phone:false", "weibo:false", "mtCanary:true", "coloros:true",
    )
    rule.runOnIdle {
      assertEquals(expectedChanges, changes)
      importing = true
    }
    toggle(phoneTag).performScrollTo().assertIsNotEnabled().performTouchInput { click(center) }
    toggle(phoneTag).assertIsOff()
    rule.runOnIdle {
      assertEquals(expectedChanges, changes)
      importing = false
    }
    toggle(phoneTag).performScrollTo().assertIsEnabled().performClick().assertIsOn()
    rule.runOnIdle {
      assertEquals(expectedChanges + "phone:true", changes)
    }
    rule.onNodeWithTag("recommended-mappings.update-note").performScrollTo().assertExists()
  }

  @Test fun searchFindsPageByLocalizedSwitchesAndPackageNamesWithoutRenderingInlineSwitches() {
    var locale by mutableStateOf("en")
    var query by mutableStateOf("")
    var navigations = 0
    rule.setContent {
      val configuration = Configuration(context.resources.configuration).apply {
        setLocales(LocaleList.forLanguageTags(locale))
      }
      val localizedContext = context.createConfigurationContext(configuration)
      CompositionLocalProvider(LocalContext provides localizedContext, LocalConfiguration provides configuration) {
        KeiHomeTheme {
          Column(Modifier.verticalScroll(rememberScrollState())) {
            SettingsContent(AppPreferencesState(), {}, {}, {}, {}, {}, {}, {},
              ThemeEffectsUiState(), false, {}, ThemeEffectsUiState(), FrameworkUiState(), {},
              query, null, onOpenNotices = {}, launcherLabelsContent = {}, dockGlassContent = {},
              onOpenRecommendedMappings = { navigations++ }) {}
          }
        }
      }
    }
    for (tag in listOf("en", "zh-CN", "ja")) {
      val configuration = Configuration(context.resources.configuration).apply {
        setLocales(LocaleList.forLanguageTags(tag))
      }
      val resources = context.createConfigurationContext(configuration).resources
      val queries = listOf(R.string.recommended_mappings_title, R.string.system_name_matching_title,
        R.string.recommended_mappings_telegram_title, R.string.recommended_mappings_phone_companions_title,
        R.string.recommended_mappings_coloros_title, R.string.recommended_mappings_weibo_lite_title,
        R.string.recommended_mappings_mt_canary_title)
        .map(resources::getString) + listOf("com.android.thememanager", "com.miui.themestore",
          "com.android.server.telecom", "com.android.phone", "com.android.incallui",
          "com.weico.international", "com.sina.weibo", "bin.mt.plus.canary", "bin.mt.plus")
      for (text in queries) {
        rule.runOnIdle { locale = tag; query = text }
        rule.onNodeWithTag("settings.entry.recommended-mappings").performScrollTo().performClick()
        rule.onNodeWithTag(nameTag).assertDoesNotExist()
        rule.onNodeWithTag(telegramTag).assertDoesNotExist()
        rule.onNodeWithTag(phoneTag).assertDoesNotExist()
        rule.onNodeWithTag(weiboTag).assertDoesNotExist()
        rule.onNodeWithTag(mtCanaryTag).assertDoesNotExist()
        rule.onNodeWithTag(colorOsTag).assertDoesNotExist()
        rule.onNodeWithText(resources.getString(R.string.settings_search_empty)).assertDoesNotExist()
      }
    }
    rule.runOnIdle { assertEquals(48, navigations); query = "no-such-mapping-789" }
    rule.onNodeWithTag("settings.entry.recommended-mappings").assertDoesNotExist()
  }

  private fun toggle(tag: String) = rule.onNode(
    isToggleable() and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)

  private val stores = mutableListOf<String>()

  @After fun removeTestStores() {
    stores.forEach { id ->
      AppLocalStorage.open(context, id).close()
      MMKV.removeStorage(id)
    }
  }

  @Test fun fallbackKeepsPreservedEntryAndOpensRecommendedMappingsWithBackNavigation() {
    setMainContent()
    selectTab(R.string.navigation_icon_packs)
    rule.onNodeWithText(context.getString(R.string.pack_completion_title)).performScrollTo().performClick()
    rule.onNodeWithTag("icon-packs.open-preserved-icons").assertIsDisplayed()
    rule.onNodeWithTag("icon-packs.system-name-matching").assertDoesNotExist()
    rule.onNodeWithTag("icon-packs.open-recommended-mappings").assertIsDisplayed().performClick()
    rule.onNodeWithTag("recommended-mappings.page").assertIsDisplayed()
    rule.onNodeWithTag("icon-packs.system-name-matching").assertExists()
    rule.onNodeWithTag("recommended-mappings.telegram").assertExists()
    rule.onNodeWithTag("recommended-mappings.phone-companions").assertExists()
    rule.onNodeWithTag("recommended-mappings.mt-manager-canary").assertExists()
    rule.onNodeWithTag("recommended-mappings.coloros-theme-store").assertExists()
    rule.onNodeWithTag("recommended-mappings.back").performClick()
    rule.onNodeWithTag("icon-packs.open-recommended-mappings").assertIsDisplayed()
    rule.onNodeWithTag("icon-packs.open-preserved-icons").performClick()
    rule.onNodeWithTag("preserved-icons.search").assertIsDisplayed()
  }

  @Test fun settingsSearchOpensPackDestinationAndBackPreservesQuery() {
    setMainContent()
    selectTab(R.string.navigation_settings)
    rule.onNodeWithTag("settings.search", useUnmergedTree = true)
      .performTextInput("com.android.server.telecom")
    rule.onNodeWithTag("settings.entry.recommended-mappings").performScrollTo().performClick()
    rule.onNodeWithTag("recommended-mappings.page").assertIsDisplayed()
    rule.onNodeWithTag("recommended-mappings.back").performClick()
    rule.onNodeWithTag("settings.entry.recommended-mappings").assertIsDisplayed()
    rule.onNodeWithText("com.android.server.telecom", useUnmergedTree = true).assertIsDisplayed()
  }

  private fun selectTab(@StringRes labelRes: Int) {
    val label = context.getString(labelRes)
    // Glass names tabs by content description; iOS merges the visible label.
    val tab = rule.onNode(isSelectable() and (hasContentDescription(label) or hasText(label)))
    tab.assertIsDisplayed().performClick().assertIsSelected()
    rule.waitForIdle()
  }

  private fun setMainContent() {
    fun storageId() = "recommended_navigation_${UUID.randomUUID()}".also { stores += it }
    val setup = OnboardingPreferences(context, storageId(), existingConfiguration = true)
    val releaseNotes = ReleaseNotesPreferences(context, storageId(), updatedInstallation = false,
      allowLegacyUpgrade = false)
    val host = Os4NavigationTestHost()
    rule.setContent {
      host.Provide {
        KeiHomeTheme {
          MainNavigation(setup, releaseNotes)
        }
      }
    }
  }
}
