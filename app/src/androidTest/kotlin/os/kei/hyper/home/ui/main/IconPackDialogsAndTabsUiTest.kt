package os.kei.hyper.home.ui.main

import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import os.kei.hyper.home.data.AppPreferences
import os.kei.hyper.home.data.ColorOsStyle
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import os.kei.hyper.home.R
import os.kei.hyper.home.ui.theme.KeiHomeTheme

class IconPackDialogsAndTabsUiTest {
  @get:Rule(order = 0) val foregroundHost = ForegroundComposeHostRule()
  @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

  @Test fun readinessBannerShowsBlockerExplanationAndActionCallbacks() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    var refreshes = 0
    var scopes = 0
    var managers = 0
    rule.setContent {
      KeiHomeTheme {
        IconPackImportReadinessCard(
          readiness = NativeIconImportReadiness.THEMES_SCOPE_MISSING,
          canRequestScope = true,
          onRefresh = { refreshes++ },
          onRequestScope = { scopes++ },
          onOpenManager = { managers++ },
        )
      }
    }
    rule.onNodeWithTag("icon-packs.import-readiness").assertIsDisplayed()
    rule.onNodeWithText(context.getString(R.string.icon_pack_scope_needed)).assertIsDisplayed()
    rule.onNodeWithTag("icon-packs.import-readiness.refresh").performClick()
    rule.onNodeWithTag("icon-packs.import-readiness.scope").performClick()
    rule.onNodeWithTag("icon-packs.import-readiness.manager").performClick()
    rule.runOnIdle {
      assertEquals(1, refreshes)
      assertEquals(1, scopes)
      assertEquals(1, managers)
    }
  }

  @Test fun failureBannerSurfacesAutoApplyIssueWithManualApplyAndDismiss() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    var dismissed = 0
    val issue = NativeAutoApplyIssue(
      token = "tok-auto",
      sourceId = "apple",
      localId = "local-apple",
      reason = NativeAutoApplyFailureReason.CANCELLED_OR_INCOMPLETE,
      detail = "ThemeDetailActivity closed early",
    )
    rule.setContent {
      KeiHomeTheme {
        IconPackImportFailureBanner(
          state = IconPacksUiState(autoApplyIssue = issue),
          result = null,
          errorText = null,
          autoApplyIssue = issue,
          manualThemeFallback = false,
          onRecheck = {},
          onDismiss = { dismissed++ },
        )
      }
    }
    rule.onNodeWithTag("icon-packs.home-import-alert").assertIsDisplayed()
    rule.onNodeWithText(context.getString(R.string.icon_pack_auto_apply_cancelled)).assertIsDisplayed()
    rule.onNodeWithText("ThemeDetailActivity closed early").assertIsDisplayed()
    rule.onNodeWithText(context.getString(R.string.pack_action_apply_short)).assertIsDisplayed()
    rule.onNodeWithTag("icon-packs.home-import-alert.dismiss").performClick()
    rule.runOnIdle { assertEquals(1, dismissed) }
  }

  @Test fun compactDialogIsCenteredAndCanCancelPreparation() {
    verifyDialog(Density(3f), waiting = false)
  }

  @Test fun wideDialogIsCenteredAndCanContinueImportInBackground() {
    verifyDialog(Density(1f), waiting = true)
  }

  private fun verifyDialog(density: Density, waiting: Boolean) {
    var actions = 0
    lateinit var countLabel: String
    rule.setContent {
      countLabel = stringResource(R.string.coloros_generation_count, 25, 100)
      CompositionLocalProvider(LocalDensity provides density) {
        KeiHomeTheme {
          Box(Modifier.fillMaxSize().testTag("window")) {
            IconPackProgressDialog(IconPackOperationProgress(IconPackOperation.SYSTEM_IMPORT,
              if (waiting) IconPackStep.SYSTEM_IMPORT else IconPackStep.MONET,
              if (waiting) 94 else 81, done = if (waiting) 0 else 25,
              total = if (waiting) 0 else 100, cancellable = !waiting),
              onCancel = { actions++ }, onBackground = if (waiting) ({ actions++ }) else null)
          }
        }
      }
    }
    val window = rule.onNodeWithTag("window").fetchSemanticsNode().boundsInRoot
    val dialog = rule.onNodeWithTag("icon-pack.progress").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    assertTrue(abs(window.center.x - dialog.center.x) < window.width * .04f)
    assertTrue(abs(window.center.y - dialog.center.y) < window.height * .09f)
    assertTrue(dialog.width < window.width)
    rule.onNodeWithTag("icon-pack.progress.percent").assertIsDisplayed()
    rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo,
      ProgressBarRangeInfo(if (waiting) .94f else .81f, 0f..1f))).assertIsDisplayed()
    if (waiting) rule.onNodeWithTag("icon-pack.progress.count").assertDoesNotExist()
    else rule.onNodeWithTag("icon-pack.progress.count").assertIsDisplayed().assertTextEquals(countLabel)
    val action = if (waiting) "background" else "cancel"
    rule.onNodeWithTag("icon-pack.progress.$action").assertIsDisplayed().performClick()
    rule.runOnIdle { assertEquals(1, actions) }
  }

  private fun model(): HomeViewModel {
    lateinit var model: HomeViewModel
    rule.runOnUiThread {
      model = ViewModelProvider(rule.activity,
        ViewModelProvider.AndroidViewModelFactory.getInstance(
          rule.activity.applicationContext as Application))[HomeViewModel::class.java]
    }
    return model
  }

  private fun tab(label: String) = rule.onNode(
    isSelectable() and (hasText(label) or hasContentDescription(label)) and
      hasAnyAncestor(hasTestTag("icon-packs.builtin.tabs")))

  @Test fun switchingPlatformsStaysOnOnePageAndBackLeavesItOnce() {
    val prefs = AppPreferences.get(rule.activity)
    val previousStyle = prefs.state.value.colorOsStyle
    prefs.setColorOsStyle(ColorOsStyle.CLASSIC)
    try {
      val model = model()
      var back = 0
      var navigation = 0
      rule.setContent { KeiHomeTheme {
        PackDestinationScreen(model, "builtin", onBack = { back++ }, onNavigate = { navigation++ })
      } }
      tab("HyperOS").assertIsSelected()
      rule.onNodeWithText(rule.activity.getString(R.string.pack_hyperos)).assertIsDisplayed()
      rule.onNodeWithTag("icon-packs.coloros.action").assertDoesNotExist()
      tab("ColorOS").performClick().assertIsSelected()
      rule.onNodeWithTag("icon-packs.builtin").assertExists()
      rule.onNodeWithTag("icon-packs.appearance").assertExists()
      rule.onNodeWithTag("pack-guidance.help.coloros").assertIsDisplayed()
      rule.onNodeWithTag("icon-packs.coloros.action").assertIsDisplayed()
      tab("HyperOS").performClick().assertIsSelected()
      rule.onNodeWithTag("pack-guidance.help.coloros").assertDoesNotExist()
      rule.onNodeWithTag("icon-packs.coloros.action").assertDoesNotExist()
      rule.onNodeWithText(rule.activity.getString(R.string.pack_hyperos)).assertIsDisplayed()
      rule.onNodeWithContentDescription(rule.activity.getString(R.string.pack_back)).performClick()
      rule.runOnIdle {
        assertEquals(0, navigation)
        assertEquals(1, back)
      }
    } finally {
      prefs.setColorOsStyle(previousStyle)
    }
  }

  @Test fun existingColorOsLinksOpenTheMatchingTabAndSelectionSurvivesRestoration() {
    val prefs = AppPreferences.get(rule.activity)
    val previousStyle = prefs.state.value.colorOsStyle
    prefs.setColorOsStyle(ColorOsStyle.CLASSIC)
    try {
      val model = model()
      val restoration = StateRestorationTester(rule)
      restoration.setContent { KeiHomeTheme {
        PackDestinationScreen(model, "coloros", onBack = {}, onNavigate = {})
      } }
      tab("ColorOS").assertIsSelected()
      rule.onAllNodesWithText(rule.activity.getString(R.string.pack_builtin)).onFirst().assertExists()
      tab("HyperOS").performClick().assertIsSelected()
      restoration.emulateSavedInstanceStateRestore()
      tab("HyperOS").assertIsSelected()
      rule.onNodeWithTag("icon-packs.coloros.action").assertDoesNotExist()
      tab("ColorOS").performClick().assertIsSelected()
      rule.onNodeWithTag("icon-packs.appearance").assertExists()
    } finally {
      prefs.setColorOsStyle(previousStyle)
    }
  }
}
