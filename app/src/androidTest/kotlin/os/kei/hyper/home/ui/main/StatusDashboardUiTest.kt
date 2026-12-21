package os.kei.hyper.home.ui.main

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import io.github.libxposed.service.HookedTarget
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.data.InitialActivationStatus
import os.kei.hyper.home.data.MonetPaletteSnapshot
import os.kei.hyper.home.data.MonetPaletteSource
import os.kei.hyper.home.data.MonetReadState
import os.kei.hyper.home.data.MonochromeIconSettings
import os.kei.hyper.home.data.WallpaperColorSnapshot
import os.kei.hyper.home.status.FrameworkSnapshot
import os.kei.hyper.home.status.FrameworkTarget
import os.kei.hyper.home.status.NativeRuntimeState
import os.kei.hyper.home.status.RuntimeStatusReport
import os.kei.hyper.home.status.RuntimeStatusUiState
import os.kei.hyper.home.ui.components.KeiHomeScaffold
import os.kei.hyper.home.ui.theme.KeiHomeTheme

class StatusDashboardUiTest {
  @get:Rule(order = 0) val foregroundHost = ForegroundComposeHostRule()
  @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()
  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private val backHost = Os4NavigationTestHost()

  @Test fun pendingBindAndSnapshotTransitionDirectlyToVerifiedSuccess() {
    var state by mutableStateOf(FrameworkUiState(checking = true))
    val report = RuntimeStatusReport("test", 0, BuildConfig.VERSION_CODE.toLong(),
      SystemClock.elapsedRealtime(), NativeRuntimeState.READY)
    rule.setContent {
      backHost.Provide { KeiHomeTheme { KeiHomeScaffold {
        Box(Modifier.verticalScroll(rememberScrollState())) {
          StatusBody(state.connected, state.snapshot, state.readFailed, null, false, {}, {},
            runtime = RuntimeStatusUiState(report = report), frameworkChecking = state.checking)
        }
      } } }
    }
    title(R.string.runtime_checking).assertExists()
    title(R.string.runtime_launcher_online).assertDoesNotExist()
    title(R.string.status_overview_error_title).assertDoesNotExist()
    rule.runOnIdle { state = FrameworkUiState(connected = true, checking = true) }
    title(R.string.runtime_checking).assertExists()
    title(R.string.status_overview_error_title).assertDoesNotExist()
    rule.runOnIdle { state = FrameworkUiState(true, FrameworkSnapshot("Test", 102, true,
      FrameworkTarget(HookedTarget.State.UP_TO_DATE, BuildConfig.VERSION_CODE.toLong()), null)) }
    title(R.string.runtime_module_ready).assertExists()
    title(R.string.runtime_launcher_online).assertExists()
    rule.onNode(hasText(context.getString(R.string.status_hero_load_report_api, 102)) and
      hasAnyAncestor(hasTestTag("status.framework.card")), useUnmergedTree = true).assertExists()
    title(R.string.runtime_checking).assertDoesNotExist()
  }

  @Test fun completedDetectionStillShowsDisconnectionAndReadFailures() {
    var state by mutableStateOf(FrameworkUiState(checking = true))
    rule.setContent {
      backHost.Provide { KeiHomeTheme { KeiHomeScaffold {
        Box(Modifier.verticalScroll(rememberScrollState())) {
          StatusBody(state.connected, state.snapshot, state.readFailed, null, false, {}, {},
            frameworkChecking = state.checking)
        }
      } } }
    }
    title(R.string.runtime_checking).assertExists()
    rule.runOnIdle { state = FrameworkUiState() }
    title(R.string.status_overview_error_title).assertExists()
    rule.runOnIdle { state = FrameworkUiState(connected = true, readFailed = true) }
    title(R.string.status_overview_error_title).assertExists()
    title(R.string.runtime_launcher_online).assertDoesNotExist()
    title(R.string.status_framework_error).assertExists()
  }

  private fun title(resource: Int) = rule.onNode(
    hasText(context.getString(resource)) and hasAnyAncestor(hasTestTag("status.framework.card")),
    useUnmergedTree = true)

  @Test fun firstActivationOverridesWaitAdviceAndGuideDoesNotClearIt() {
    var activation by mutableStateOf(InitialActivationStatus.REBOOT_REQUIRED)
    var opened = 0
    rule.setContent { backHost.Provide { KeiHomeTheme { KeiHomeScaffold {
      Box(Modifier.verticalScroll(rememberScrollState())) {
        StatusBody(true, FrameworkSnapshot("Test", 102, true, null, null), false,
          null, false, {}, {}, activation = activation, onOpenGuide = { opened++ })
      }
    } } } }
    rule.onNodeWithText(context.getString(R.string.activation_reboot_title)).assertIsDisplayed()
    rule.onNodeWithText(context.getString(R.string.polish_status_waiting)).assertDoesNotExist()
    rule.onNodeWithText(context.getString(R.string.status_hero_load_report_api, 102)).assertDoesNotExist()
    rule.onNodeWithTag("status.activation").assertIsDisplayed()
    capture("activation-pending.png")
    rule.onNodeWithTag("status.activation.guide").performScrollTo().performClick()
    rule.runOnIdle { assertEquals(1, opened) }
    rule.onNodeWithTag("status.activation").assertExists()
    rule.runOnIdle { activation = InitialActivationStatus.COMPLETE }
    rule.onNodeWithTag("status.activation").assertDoesNotExist()
    rule.onNodeWithText(context.getString(R.string.polish_status_waiting)).assertExists()
    rule.onNodeWithText(context.getString(R.string.status_hero_load_report_api, 102)).assertExists()
  }

  @Test fun unknownBootUsesExplicitUncertaintyInsteadOfWaitAdvice() {
    rule.setContent { backHost.Provide { KeiHomeTheme { KeiHomeScaffold {
      Box(Modifier.verticalScroll(rememberScrollState())) {
        StatusBody(true, FrameworkSnapshot("Test", 102, true, null, null), false,
          null, false, {}, {}, activation = InitialActivationStatus.UNKNOWN)
      }
    } } } }
    rule.onNodeWithText(context.getString(R.string.activation_reboot_unknown)).assertIsDisplayed()
    rule.onNodeWithText(context.getString(R.string.polish_status_waiting)).assertDoesNotExist()
    capture("activation-unknown.png")
  }

  private fun capture(name: String) {
    rule.waitForIdle()
    InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { bitmap ->
      File(context.cacheDir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
      bitmap.recycle()
    }
  }

  private val framework = FrameworkSnapshot("Test framework", 102, true, null, null)

  @Test fun runtimeSheetDoesNotExpandThePageAndStillExpiresWhileOpen() {
    val report = RuntimeStatusReport("test", 0, BuildConfig.VERSION_CODE.toLong(),
      SystemClock.elapsedRealtime() - RuntimeStatusReport.FRESHNESS_MS + 6_000L,
      NativeRuntimeState.READY, launcherPid = 123, detail = "Test diagnostic")
    rule.setContent {
      backHost.Provide {
        KeiHomeTheme {
          KeiHomeScaffold {
            Box(Modifier.verticalScroll(rememberScrollState())) {
              StatusBody(true, framework, false, null, false, {}, {},
                runtime = RuntimeStatusUiState(report = report))
            }
          }
        }
      }
    }
    val card = rule.onNodeWithTag("status.runtime.card")
    card.performScrollTo()
    val bounds = card.fetchSemanticsNode().boundsInRoot
    card.performClick()
    rule.onNodeWithTag("status.runtime.sheet").assertIsDisplayed()
    rule.onNodeWithText("Test diagnostic").assertExists()
    assertAligned("status.runtime.overview", "status.runtime.scope", R.string.dashboard_system_scope)
    assertEquals(bounds, card.fetchSemanticsNode().boundsInRoot)
    val ready = context.getString(R.string.dashboard_pill_launcher) + " · " +
      context.getString(R.string.dashboard_pill_ready)
    val expired = context.getString(R.string.dashboard_pill_launcher) + " · " +
      context.getString(R.string.runtime_expired)
    rule.onNodeWithTag("status.runtime.launcher.sheet").assertTextEquals(ready)
    rule.waitUntil(8_000) {
      runCatching {
        rule.onNodeWithTag("status.runtime.launcher.sheet").assertTextEquals(expired); true
      }.getOrDefault(false)
    }
    rule.runOnIdle { backHost.completeBack() }
    rule.waitUntil(5_000) {
      runCatching { rule.onNodeWithTag("status.runtime.sheet").assertDoesNotExist(); true }.getOrDefault(false)
    }
    assertEquals(bounds, card.fetchSemanticsNode().boundsInRoot)
  }

  @Test fun monetSheetTracksReadFailuresAndNavigatesOnlyAfterExit() {
    var failed by mutableStateOf(false)
    var opened = 0
    rule.setContent {
      backHost.Provide {
        KeiHomeTheme {
          KeiHomeScaffold {
            Box(Modifier.verticalScroll(rememberScrollState())) {
              StatusBody(true, framework, false, null, failed, {}, { opened++ })
            }
          }
        }
      }
    }
    rule.onNodeWithTag("status.monet.card").performScrollTo().performClick()
    rule.onNodeWithTag("status.monet.sheet").assertIsDisplayed()
    mapOf("source" to R.string.monet_seed_source, "style" to R.string.dashboard_style,
      "colors" to R.string.monet_palette).forEach { (tag, title) ->
      assertAligned("status.monet.overview", "status.monet.$tag", title)
    }
    rule.runOnIdle { failed = true }
    rule.onNodeWithTag("status.monet.palette.sheet").assertExists()
    val failedPill = context.getString(R.string.dashboard_pill_palette) + " · " +
      context.getString(R.string.monet_state_unavailable)
    rule.onNodeWithTag("status.monet.palette.sheet").assertTextEquals(failedPill)
    rule.runOnIdle { failed = false }
    rule.onNodeWithTag("status.monet.palette.sheet").assertTextEquals(
      context.getString(R.string.dashboard_state_pill, context.getString(R.string.dashboard_pill_palette),
        context.getString(R.string.status_unknown)))
    val click = rule.onNodeWithTag("status.monet.settings").performScrollTo()
      .fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
    rule.runOnIdle {
      click().let { }
      click().let { }
      assertEquals(0, opened)
    }
    rule.waitUntil(5_000) { opened == 1 }
    rule.onNodeWithTag("status.monet.sheet").assertDoesNotExist()
  }

  @Test fun largeFontKeepsLongDetailValuesBelowTheirLabels() {
    val style = "Custom palette style with an unusually long description that must remain readable"
    val palette = MonetPaletteSource("Test palette", MonetReadState.NOT_PROVIDED, emptyList())
    val snapshot = MonetPaletteSnapshot("HOME_WALLPAPER", style,
      WallpaperColorSnapshot(MonetReadState.NOT_PROVIDED, emptyList()),
      palette, palette, MonochromeIconSettings(false, null))
    rule.setContent {
      CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
        backHost.Provide {
          KeiHomeTheme {
            KeiHomeScaffold {
              Box(Modifier.verticalScroll(rememberScrollState())) {
                StatusBody(true, framework, false, snapshot, false, {}, {})
              }
            }
          }
        }
      }
    }
    rule.onNodeWithTag("status.monet.card").performScrollTo().performClick()
    val value = rule.onNodeWithText(style).performScrollTo().assertIsDisplayed()
      .fetchSemanticsNode().boundsInRoot
    val label = rule.onNodeWithText(context.getString(R.string.dashboard_style))
      .fetchSemanticsNode().boundsInRoot
    assertTrue("The value must follow the label without overlap", value.top >= label.bottom)
    assertEquals(label.left, value.left, 1f)
    assertTrue("The long value should wrap instead of being truncated", value.height > label.height)
    rule.onNodeWithTag("status.monet.settings").performScrollTo().assertIsDisplayed()
  }

  private fun assertAligned(overview: String, detail: String, title: Int) {
    val header = rule.onNodeWithTag(overview).fetchSemanticsNode().boundsInRoot
    val row = rule.onNodeWithTag(detail).fetchSemanticsNode().boundsInRoot
    assertEquals(header.left, row.left, 1f)
    assertEquals(header.right, row.right, 1f)
    val label = rule.onNodeWithText(context.getString(title)).fetchSemanticsNode().boundsInRoot
    assertEquals("The actual text must share the overview's left edge", header.left, label.left, 1f)
  }
}
