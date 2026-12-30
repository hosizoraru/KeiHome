package os.kei.hyper.home.ui.main

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.platform.app.InstrumentationRegistry
import com.tencent.mmkv.MMKV
import java.io.File
import java.util.UUID
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import os.kei.hyper.home.MainNavigation
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppLocalStorage
import os.kei.hyper.home.data.AppPreferences
import os.kei.hyper.home.data.AppTopBarBlur
import os.kei.hyper.home.data.AppUpdateAvailability
import os.kei.hyper.home.data.AppUpdateCheckOutcome
import os.kei.hyper.home.data.AppUpdateFailureKind
import os.kei.hyper.home.data.GitHubLatestRelease
import os.kei.hyper.home.data.GitHubReleaseAsset
import os.kei.hyper.home.data.OnboardingPreferences
import os.kei.hyper.home.data.ReleaseNotesPreferences
import os.kei.hyper.home.data.ReleaseVersion
import os.kei.hyper.home.ui.components.KeiHomeScaffold
import os.kei.hyper.home.ui.theme.KeiHomeTheme
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

class ReleaseNotesNavigationTest {
  @get:Rule(order = 0) val foregroundHost = ForegroundComposeHostRule()
  @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()
  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  @Test fun completedBackKeepsNativeNavigationAndPersistsTheOpenedUpgradeVersions() {
    val storage = id()
    ReleaseNotesPreferences(context, storage, "1.9.0", false).markRead(setOf("1.9.0"))
    val update = ReleaseNotesPreferences(context, storage, "1.11.0", true, restartVersions = emptyList())
    val onboarding = setup(true)
    val backHost = Os4NavigationTestHost()
    rule.setContent { backHost.Provide { KeiHomeTheme { MainNavigation(onboarding, update) } } }
    rule.onNodeWithTag("release-notes.body.1.11.0").assertExists()
    rule.runOnIdle { backHost.cancelBack() }
    rule.onNodeWithTag("release-notes.body.1.11.0").assertExists()
    assertEquals(listOf("1.11.0", "1.10.0"), update.state.value.unreadVersions)
    rule.runOnIdle { backHost.completeBack() }
    rule.waitForIdle()
    rule.onNodeWithTag("release-notes.page").assertDoesNotExist()
    assertTrue(update.state.value.unreadVersions.isEmpty())
    assertEquals("", update.state.value.pendingVersion)
    assertTrue(ReleaseNotesPreferences(context, storage, "1.11.0+same", true,
      restartVersions = emptyList()).state.value.unreadVersions.isEmpty())
  }
  private val stores = mutableListOf<String>()
  private var previousBlur: AppTopBarBlur? = null
  private fun id() = "release_ui_${UUID.randomUUID()}".also(stores::add)
  private fun setup(complete: Boolean) =
    OnboardingPreferences(context, id(), existingConfiguration = complete)

  @After fun clean() {
    previousBlur?.let { AppPreferences.get(context).setTopBarBlur(it) }
    stores.forEach { AppLocalStorage.open(context, it).close(); MMKV.removeStorage(it) }
  }

  private fun shot(name: String) {
    rule.waitForIdle()
    val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
    File(context.cacheDir, "release-$name.png").outputStream().use {
      check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
    }
    bitmap.recycle()
  }

  @Test fun nativeUpgradeWaitsForNotesThenShowsOneGuardedReminderOnHome() {
    val storage = id()
    ReleaseNotesPreferences(context, storage, "1.9.0", false)
    val update = ReleaseNotesPreferences(context, storage, "1.11.0", true)
    val onboarding = setup(true)
    rule.setContent { KeiHomeTheme { MainNavigation(onboarding, update) } }
    rule.onNodeWithTag("release-notes.body.1.11.0").assertExists()
    rule.onNodeWithTag("release-notes.body.1.10.0").assertExists()
    rule.onNodeWithTag("upgrade.restart.confirm").assertDoesNotExist()
    shot("111-upgrade")
    rule.onNodeWithTag("release-notes.continue").performClick()
    rule.waitUntil(5_000) {
      rule.onAllNodesWithTag("upgrade.restart.confirm").fetchSemanticsNodes().isNotEmpty()
    }
    rule.onNodeWithTag("upgrade.restart.confirm").assertIsNotEnabled()
    shot("111-restart-reminder")
    rule.waitUntil(8_000) {
      runCatching { rule.onNodeWithTag("upgrade.restart.confirm").assertIsEnabled(); true }.getOrDefault(false)
    }
    rule.onNodeWithTag("upgrade.restart.confirm").performClick()
    rule.waitUntil(5_000) { update.state.value.restartReminderVersion.isEmpty() }
    rule.onNodeWithTag("upgrade.restart.confirm").assertDoesNotExist()
    assertEquals("", ReleaseNotesPreferences(context, storage,
      "1.11.0+g7654321.b9999", true).state.value.restartReminderVersion)
  }

  @Test fun release110UpgradeShowsOnlyCurrentDetailsAndDoesNotRepeatForAnotherBuild() {
    val storage = id()
    ReleaseNotesPreferences(context, storage, "1.9.0", false)
    val update = ReleaseNotesPreferences(context, storage, "1.10.0", true)
    val before = AppPreferences.get(context).state.value
    val onboarding = setup(true)
    rule.setContent { KeiHomeTheme { MainNavigation(onboarding, update) } }
    rule.onNodeWithTag("release-notes.page").assertIsDisplayed()
    rule.onNodeWithTag("release-notes.body.1.10.0").assertExists()
    rule.onNodeWithTag("release-notes.body.1.9.0").assertDoesNotExist()
    shot("110-upgrade")
    rule.onNodeWithTag("release-notes.continue").performClick()
    rule.onNodeWithTag("release-notes.page").assertDoesNotExist()
    assertEquals("1.10.0", update.state.value.readThrough)
    assertEquals("", ReleaseNotesPreferences(context, storage,
      "1.10.0+g7654321.b9999", true).state.value.pendingVersion)
    assertEquals(before, AppPreferences.get(context).state.value)
  }

  @Test fun prefixUpgradeOpensOnceAndManualSettingsEntryRemainsAvailable() {
    val storage = id()
    ReleaseNotesPreferences(context, storage, "1.4.0", false)
    val update = ReleaseNotesPreferences(context, storage, "1.10.0", true)
    val onboarding = setup(true)
    val before = AppPreferences.get(context).state.value
    rule.setContent { KeiHomeTheme { MainNavigation(onboarding, update) } }
    rule.onNodeWithTag("release-notes.page").assertIsDisplayed()
    rule.onNodeWithTag("release-notes.body.1.10.0").assertExists()
    rule.onNodeWithTag("release-notes.body.1.9.0").assertDoesNotExist()
    rule.onNodeWithTag("release-notes.body.1.8.0").assertDoesNotExist()
    rule.onNodeWithTag("release-notes.body.1.7.0").assertDoesNotExist()
    rule.onNodeWithTag("release-notes.body.1.6.0").assertDoesNotExist()
    rule.onNodeWithTag("release-notes.body.1.5.0").assertDoesNotExist()
    val version = rule.onNodeWithTag("release-notes.version.1.10.0", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    val date = rule.onNodeWithTag("release-notes.date.1.10.0", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    assertTrue("Date must be on the right of the version", date.left >= version.right)
    assertTrue("Date and version must share a row", date.top < version.bottom && date.bottom > version.top)
    shot("upgrade")
    rule.onNodeWithTag("release-notes.continue").performClick()
    rule.onNodeWithTag("release-notes.page").assertDoesNotExist()
    assertEquals("", update.state.value.pendingVersion)
    assertEquals("", ReleaseNotesPreferences(context, storage, "1.10.0+g7654321.b9999", true).state.value.pendingVersion)
    rule.onNode(hasText(context.getString(R.string.navigation_settings)) and isSelectable()).performClick()
    val search = rule.onNodeWithTag("settings.search").performScrollTo().performClick()
    search.performTextReplacement(context.getString(R.string.setup_title))
    search.performImeAction()
    rule.onNodeWithText(context.getString(R.string.settings_search_empty)).assertDoesNotExist()
    rule.onNodeWithTag("settings.entry.release-notes").performScrollTo().performClick()
    rule.onNodeWithTag("release-notes.page").assertIsDisplayed()
    rule.onNodeWithTag("release-notes.continue").assertDoesNotExist()
    val installedVersion = update.state.value.observedVersion
    rule.onNodeWithTag("release-notes.body.$installedVersion").assertExists()
    rule.onNodeWithTag("release-notes.version.1.11.0", useUnmergedTree = true).assertDoesNotExist()
    rule.onNodeWithTag("release-notes.body.1.8.0").assertDoesNotExist()
    rule.onNodeWithTag("release-notes.body.1.7.0").assertDoesNotExist()
    rule.onNodeWithTag("release-notes.body.1.6.0").assertDoesNotExist()
    rule.onNodeWithTag("release-notes.toggle.$installedVersion").performScrollTo().performClick()
    rule.onNodeWithTag("release-notes.body.$installedVersion").assertDoesNotExist()
    rule.onNodeWithTag("release-notes.date.1.5.0", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
    shot("manual-collapsed")
    rule.onNodeWithTag("release-notes.toggle.1.5.0").performClick()
    rule.onNodeWithTag("release-notes.body.1.5.0").assertExists()
    rule.onNodeWithTag("release-notes.back").performClick()
    rule.onNodeWithTag("settings.entry.release-notes").assertExists()
    assertEquals(before, AppPreferences.get(context).state.value)
  }

  @Test fun independentDisclosuresSurviveRestorationAndOlderVersionsExcludeFutureCards() {
    val restore = StateRestorationTester(rule)
    restore.setContent { KeiHomeTheme { ReleaseNotesScreen({}, currentVersion = "1.5.0") } }
    rule.onNodeWithTag("release-notes.body.1.5.0").assertExists()
    rule.onNodeWithTag("release-notes.release.1.6.0").assertDoesNotExist()
    rule.onNodeWithTag("release-notes.toggle.1.4.0").performScrollTo().performClick()
    rule.onNodeWithTag("release-notes.body.1.4.0").assertExists()
    restore.emulateSavedInstanceStateRestore()
    rule.onNodeWithTag("release-notes.body.1.4.0").assertExists()
    rule.onNodeWithTag("release-notes.body.1.5.0").assertExists()
    rule.onNodeWithTag("release-notes.toggle.1.5.0").performScrollTo().performClick()
    rule.onNodeWithTag("release-notes.body.1.5.0").assertDoesNotExist()
    restore.emulateSavedInstanceStateRestore()
    rule.onNodeWithTag("release-notes.body.1.5.0").assertDoesNotExist()
    rule.onNodeWithTag("release-notes.body.1.4.0").assertExists()
  }

  @Test fun firstInstallationUsesGuideWithoutOpeningReleaseNotesAfterCompletion() {
    val onboarding = setup(false)
    val notes = ReleaseNotesPreferences(context, id(), "1.9.0", false)
    rule.setContent { KeiHomeTheme { MainNavigation(onboarding, notes) } }
    rule.onNodeWithTag("setup.page.0").assertIsDisplayed()
    rule.onNodeWithTag("release-notes.page").assertDoesNotExist()
    rule.onNodeWithTag("setup.exit").performClick()
    rule.onNodeWithTag("release-notes.page").assertDoesNotExist()
    assertEquals("", notes.state.value.pendingVersion)
  }

  @Test fun upgradeDuringUnfinishedGuideWaitsForTheGuideThenShowsTheChangedPrefix() {
    val storage = id()
    ReleaseNotesPreferences(context, storage, "1.6.0", false, allowLegacyUpgrade = false)
    val update = ReleaseNotesPreferences(context, storage, "1.7.0", true, allowLegacyUpgrade = false)
    val onboarding = setup(false)
    rule.setContent { KeiHomeTheme { MainNavigation(onboarding, update) } }
    rule.onNodeWithTag("setup.page.0").assertIsDisplayed()
    rule.onNodeWithTag("release-notes.page").assertDoesNotExist()
    rule.onNodeWithTag("setup.exit").performClick()
    rule.onNodeWithTag("release-notes.page").assertIsDisplayed()
    rule.onNodeWithTag("release-notes.continue").performClick()
    assertEquals("", update.state.value.pendingVersion)
  }

  @Test fun largeTextKeepsHistoricalContentAboveTheContinueAction() {
    rule.setContent {
      val density = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(density.density, 1.6f)) {
        KeiHomeTheme { ReleaseNotesScreen({}, onContinue = {}) }
      }
    }
    rule.onNodeWithTag("release-notes.toggle.1.7.0").performScrollTo().performClick()
    rule.onNodeWithTag("release-notes.toggle.1.4.0").performScrollTo().performClick()
    rule.onNodeWithTag("release-notes.end").performScrollTo().assertIsDisplayed()
    rule.onNodeWithTag("release-notes.content").performTouchInput { swipeUp() }
    rule.waitForIdle()
    val end = rule.onNodeWithTag("release-notes.end").fetchSemanticsNode().boundsInRoot
    val action = rule.onNodeWithTag("release-notes.continue").fetchSemanticsNode().boundsInRoot
    assertTrue("End of historical notes must remain above the floating action", end.bottom <= action.top)
    shot("large-end")
  }

  @Test fun currentBadgeCollapsedSummaryAndEmptyUnreadCardRenderClearly() {
    rule.setContent { KeiHomeTheme { ReleaseNotesScreen({}, currentVersion = "1.19.0") } }
    rule.onNodeWithTag("release-notes.current.1.19.0", useUnmergedTree = true).assertIsDisplayed()
    rule.onNodeWithTag("release-notes.summary.1.19.0", useUnmergedTree = true).assertDoesNotExist()
    rule.onNodeWithTag("release-notes.toggle.1.19.0").performClick()
    rule.onNodeWithTag("release-notes.body.1.19.0").assertDoesNotExist()
    rule.onNodeWithTag("release-notes.summary.1.19.0", useUnmergedTree = true).assertIsDisplayed()
    val unread = context.getString(R.string.release_notes_ui_unread)
    rule.onNode(hasText(unread, substring = true) and hasAnyAncestor(hasTestTag("release-notes.views"))).performClick()
    rule.onNodeWithTag("release-notes.empty").assertIsDisplayed()
  }

  @Test fun lightThemeRetainsReadableCollapsedDates() {
    rule.setContent {
      val controller = remember { ThemeController(colorSchemeMode = ColorSchemeMode.Light) }
      CompositionLocalProvider(LocalKeiHomeDarkTheme provides false) {
        MiuixTheme(controller = controller) { ReleaseNotesScreen({}, currentVersion = "1.6.0") }
      }
    }
    rule.onNodeWithTag("release-notes.toggle.1.6.0").performScrollTo().performClick()
    rule.onNodeWithTag("release-notes.body.1.6.0").assertDoesNotExist()
    rule.onNodeWithTag("release-notes.date.1.6.0", useUnmergedTree = true).assertIsDisplayed()
    rule.onNodeWithTag("release-notes.date.1.4.0", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
    shot("light-collapsed")
  }

  @Test fun scrolledNotesPassBehindTheToolbarAcrossAllMaterialSettings() {
    val preferences = AppPreferences.get(context)
    previousBlur = preferences.state.value.topBarBlur
    rule.setContent { KeiHomeTheme { ReleaseNotesScreen({}) } }
    rule.onNodeWithTag("release-notes.toggle.1.4.0").performScrollTo().performClick()
    for (mode in AppTopBarBlur.entries) {
      rule.runOnIdle { preferences.setTopBarBlur(mode) }
      rule.onNodeWithTag("release-notes.content").performTouchInput { swipeUp() }
      rule.waitForIdle()
      val viewport = rule.onNodeWithTag("release-notes.content").fetchSemanticsNode().boundsInRoot
      val toolbar = rule.onNodeWithTag("release-notes.topbar").fetchSemanticsNode().boundsInRoot
      assertTrue("Scrollable content must extend beneath the $mode toolbar", viewport.top < toolbar.bottom)
      rule.onNodeWithTag("release-notes.back").assertIsDisplayed().assertHasClickAction()
      shot("toolbar-${mode.name.lowercase()}")
    }
  }

  private val readStateId by lazy { id() }

  @Test fun unreadViewCanAcknowledgeOneVersionAndMarksOpenedNotesWhenLeaving() {
    ReleaseNotesPreferences(context, readStateId, "1.9.0", false).markRead(setOf("1.9.0"))
    val update = ReleaseNotesPreferences(context, readStateId, "1.11.0", true)
    rule.setContent {
      KeiHomeTheme {
        var open by remember { mutableStateOf(true) }
        val state by update.state.collectAsStateWithLifecycle()
        if (open) ReleaseNotesScreen(onBack = { open = false }, currentVersion = state.observedVersion,
          unreadVersions = state.unreadVersions.toSet(), onReadVersions = update::markRead)
        else Text("Done")
      }
    }
    val unread = context.getString(R.string.release_notes_ui_unread)
    rule.onNode(hasText(unread, substring = true) and hasAnyAncestor(hasTestTag("release-notes.views"))).performClick()
    rule.onNodeWithTag("release-notes.release.1.9.0").assertDoesNotExist()
    rule.onNodeWithTag("release-notes.read.1.11.0").performScrollTo().performClick()
    rule.waitForIdle()
    rule.onNodeWithTag("release-notes.release.1.11.0").assertDoesNotExist()
    rule.onNodeWithTag("release-notes.toggle.1.10.0").performScrollTo().performClick()
    rule.onNodeWithTag("release-notes.body.1.10.0").assertExists()
    rule.onNodeWithTag("release-notes.back").performClick()
    rule.onNodeWithText("Done").assertExists()
    val saved = ReleaseNotesPreferences(context, readStateId, "1.11.0+another", true).state.value
    assertTrue(saved.unreadVersions.isEmpty())
    assertEquals("1.11.0", saved.restartReminderVersion)
  }

  @Test fun freshInstallationReadStateSurvivesRelaunchAndRestoredBackupsGetANewBaseline() {
    val first = ReleaseNotesPreferences(context, readStateId, "1.10.0", false, installationTime = 100L)
    assertEquals(listOf("1.10.0"), first.state.value.unreadVersions)
    first.markRead(setOf("1.10.0"))
    assertTrue(ReleaseNotesPreferences(context, readStateId, "1.10.0+same", false,
      installationTime = 100L).state.value.unreadVersions.isEmpty())
    val upgrade = ReleaseNotesPreferences(context, readStateId, "1.11.0", true, installationTime = 100L)
    assertEquals(listOf("1.11.0"), upgrade.state.value.unreadVersions)
    upgrade.markRead(setOf("1.11.0"))
    val restored = ReleaseNotesPreferences(context, readStateId, "1.11.0", false, installationTime = 200L).state.value
    assertEquals(listOf("1.11.0"), restored.unreadVersions)
    assertEquals("", restored.pendingVersion)
    assertEquals("", restored.restartReminderVersion)
  }

  private val back = Os4NavigationTestHost()

  @Test fun countdownGuardsStaleClicksAndBackThenDeliversOnceAfterExit() {
    var version by mutableStateOf("1.11.0")
    var acknowledged = 0
    val start = SystemClock.elapsedRealtime()
    rule.setContent { back.Provide { MiuixTheme { KeiHomeScaffold {
      UpgradeRestartReminder(version) { acknowledged++; version = "" }
    } } } }
    val button = rule.onNodeWithTag("upgrade.restart.confirm")
    button.assertIsNotEnabled()
    val click = button.fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
    rule.runOnIdle { click().let { }; assertEquals(0, acknowledged) }
    back.completeBack()
    button.assertExists()
    rule.waitUntil(8_000) { runCatching { button.assertIsEnabled(); true }.getOrDefault(false) }
    rule.runOnIdle {
      assertTrue(SystemClock.elapsedRealtime() - start >= 5_000L)
      click().let { }; click().let { }
      assertEquals(0, acknowledged)
    }
    rule.waitUntil(5_000) { acknowledged == 1 }
    rule.runOnIdle { assertEquals(1, acknowledged) }
    button.assertDoesNotExist()
  }

  @Test fun aNewPresentationRestartsTheFullWait() {
    var version by mutableStateOf("1.11.0")
    rule.setContent { back.Provide { MiuixTheme { KeiHomeScaffold {
      UpgradeRestartReminder(version) { fail("Not yet confirmed") }
    } } } }
    val button = rule.onNodeWithTag("upgrade.restart.confirm")
    rule.waitUntil(8_000) { runCatching { button.assertIsEnabled(); true }.getOrDefault(false) }
    rule.runOnIdle { version = "" }
    rule.waitForIdle()
    rule.runOnIdle { version = "1.11.0" }
    button.assertIsNotEnabled()
  }

  @Test fun topBarUpdateCheckShowsAvailableSheetAndHandlesUpToDateAndFailure() {
    var state by mutableStateOf(AppUpdateUiState())
    var checks = 0
    rule.setContent {
      KeiHomeTheme {
        ReleaseNotesScreen(
          onBack = {},
          currentVersion = "1.23.0",
          updateState = state,
          onCheckUpdates = { checks++ },
        )
      }
    }
    rule.onNodeWithTag("release-notes.check-update").assertIsDisplayed().assertIsEnabled().performClick()
    assertEquals(1, checks)

    rule.runOnIdle { state = state.copy(checking = true) }
    rule.onNodeWithTag("release-notes.check-update").assertIsNotEnabled()

    val newerRelease = GitHubLatestRelease(
      tagName = "v1.24.0",
      version = ReleaseVersion(1, 24, 0),
      title = "v1.24.0",
      body = "- Added in-app GitHub Latest update check",
      htmlUrl = "https://github.com/hosizoraru/KeiHome/releases/tag/v1.24.0",
      publishedAt = "2026-12-20T08:00:00Z",
      apkAsset = GitHubReleaseAsset(
        name = "KeiHome-v1.24.0.apk",
        downloadUrl = "https://github.com/hosizoraru/KeiHome/releases/download/v1.24.0/KeiHome-v1.24.0.apk",
        sizeBytes = 55_000_000L,
      ),
    )
    rule.runOnIdle {
      state = AppUpdateUiState(
        checking = false,
        outcome = AppUpdateCheckOutcome.Success(
          release = newerRelease,
          currentVersion = ReleaseVersion(1, 23, 0),
          availability = AppUpdateAvailability.UPDATE_AVAILABLE,
          checkedAtMillis = 1000L,
        ),
        checkNonce = 1,
      )
    }
    rule.waitUntil(5_000) {
      rule.onAllNodesWithTag("app-update.sheet.download-apk").fetchSemanticsNodes().isNotEmpty()
    }
    rule.onNodeWithTag("app-update.sheet.tag").assertExists()
    rule.onNodeWithTag("app-update.sheet.notes").assertExists()
    rule.onNodeWithTag("app-update.sheet.release-page").assertExists()
    rule.onNodeWithTag("app-update.sheet.close").performClick()
    rule.waitUntil(5_000) {
      rule.onAllNodesWithTag("app-update.sheet.download-apk").fetchSemanticsNodes().isEmpty()
    }
    rule.onNodeWithTag("release-notes.update-banner").assertIsDisplayed()

    rule.runOnIdle {
      state = AppUpdateUiState(
        checking = false,
        outcome = AppUpdateCheckOutcome.Failure(AppUpdateFailureKind.NETWORK, checkedAtMillis = 2000L),
        checkNonce = 2,
      )
    }
    rule.onNodeWithTag("release-notes.update-retry").assertIsDisplayed().performClick()
    assertEquals(2, checks)
    rule.onNodeWithTag("release-notes.update-github").assertIsDisplayed()
  }

  @Test fun release1250ShowcaseSupportsSlideSelectionGatedCtaAndRestoredDetailDisclosure() {
    var openedAction: ReleaseNoteHighlightAction? = null
    val restore = StateRestorationTester(rule)
    restore.setContent {
      KeiHomeTheme {
        ReleaseNotesScreen(
          onBack = {},
          currentVersion = "1.25.0",
          onOpenHighlight = { openedAction = it },
        )
      }
    }
    rule.onNodeWithTag("release-notes.showcase.1.25.0").assertIsDisplayed()
    rule.onNodeWithTag("release-notes.showcase.cta.launcher-switch").performScrollTo().performClick()
    rule.runOnIdle { assertEquals(ReleaseNoteHighlightAction.LAUNCHER_SWITCH, openedAction) }
    rule.onNodeWithTag("release-notes.showcase.dot.3").performScrollTo().performClick()
    rule.waitUntil(5_000) {
      rule.onAllNodesWithTag("release-notes.showcase.cta.ltpo-guard").fetchSemanticsNodes().isNotEmpty()
    }
    rule.onNodeWithTag("release-notes.showcase.cta.ltpo-guard").performScrollTo().performClick()
    rule.runOnIdle { assertEquals(ReleaseNoteHighlightAction.LTPO_MAML_GUARD, openedAction) }

    rule.onNodeWithTag("release-notes.toggle-all.1.25.0").performScrollTo().performClick()
    rule.onNodeWithTag("release-notes.item.1.25.0.0").assertExists()
    restore.emulateSavedInstanceStateRestore()
    rule.onNodeWithTag("release-notes.toggle-all.1.25.0").performScrollTo()
      .assertTextContains(context.getString(R.string.release_notes_ui_collapse_details))
  }

  @Test fun upgradeFlowHidesHighlightTryItActionToPreserveRestartPath() {
    rule.setContent {
      KeiHomeTheme {
        ReleaseNotesScreen(
          onBack = {},
          currentVersion = "1.25.0",
          onContinue = {},
          onOpenHighlight = { fail("Upgrade flow must not expose highlight jump CTA") },
        )
      }
    }
    rule.onNodeWithTag("release-notes.showcase.1.25.0").assertIsDisplayed()
    rule.onNodeWithTag("release-notes.showcase.cta.launcher-switch").assertDoesNotExist()
  }
}
