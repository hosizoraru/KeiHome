package os.kei.hyper.home.ui.main

import android.content.Context
import android.graphics.Bitmap
import android.text.format.DateFormat
import android.text.format.Formatter
import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import os.kei.hyper.home.R
import os.kei.hyper.home.iconpack.perfect.PerfectGitNetworkOptions
import os.kei.hyper.home.iconpack.perfect.PerfectGitNetworkPreferences
import os.kei.hyper.home.iconpack.perfect.PerfectIconCatalog
import os.kei.hyper.home.iconpack.perfect.PerfectIconOptions
import os.kei.hyper.home.iconpack.perfect.PerfectIconRemote
import os.kei.hyper.home.iconpack.perfect.PerfectIconStyleDetails
import os.kei.hyper.home.ui.components.KeiHomeScaffold
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.perfect.PerfectConnectionSettings
import os.kei.hyper.home.ui.perfect.PerfectDownloadStatusCard
import os.kei.hyper.home.ui.perfect.PerfectPackDestination
import os.kei.hyper.home.ui.perfect.PerfectPackError
import os.kei.hyper.home.ui.perfect.PerfectPackOptions
import os.kei.hyper.home.ui.perfect.PerfectPackState
import os.kei.hyper.home.ui.perfect.PerfectPackTab
import os.kei.hyper.home.ui.perfect.PerfectResourceConfirmations
import os.kei.hyper.home.ui.perfect.PerfectResourceContent
import os.kei.hyper.home.ui.perfect.PerfectResourceStyleDialogState
import os.kei.hyper.home.ui.perfect.PerfectSyncBadges
import os.kei.hyper.home.ui.perfect.PerfectSyncIssue
import os.kei.hyper.home.ui.theme.KeiHomeTheme
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.theme.MiuixTheme

class PerfectPackUiTest {
  @get:Rule(order = 0) val foregroundHost = ForegroundComposeHostRule()
  @get:Rule(order = 1) val rule = createComposeRule()
  private val context: Context get() = ApplicationProvider.getApplicationContext()

  @Test fun checkingRemoteMetadataDoesNotCreateOrAdvanceTheSuccessfulSyncBadge() {
    var state by mutableStateOf(PerfectPackState(
      remote = PerfectIconRemote(revision = "a".repeat(40), checkedAt = 2_000)))
    rule.setContent {
      KeiHomeTheme {
        FlowRow { PerfectSyncBadges(state, MiuixTheme.colorScheme.primary) }
      }
    }
    rule.onNodeWithTag("perfect.sync.remote-status").assertIsDisplayed()
    rule.onAllNodesWithTag("perfect.sync.success").assertCountEquals(0)
    rule.runOnIdle {
      state = state.copy(catalog = PerfectIconCatalog(
        revision = "a".repeat(40), styles = listOf("default"), updatedAt = 1_000, iconCount = 10),
        lastSuccessfulSyncAtMillis = 1_000)
    }
    val lastSuccess = rule.onNodeWithTag("perfect.sync.success")
      .fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
    rule.runOnIdle {
      state = state.copy(remote = PerfectIconRemote(revision = "b".repeat(40), checkedAt = 3_000))
    }
    assertEquals(lastSuccess, rule.onNodeWithTag("perfect.sync.success")
      .fetchSemanticsNode().config[SemanticsProperties.ContentDescription])
    rule.runOnIdle { assertEquals(1_000L, state.lastSuccessfulSyncAtMillis) }
  }

  @Test fun deletingResourcesRequiresOs4ConfirmationAndRetainsCancelWhileBusy() {
    exerciseDestructiveAction(deleteResources = true)
  }

  @Test fun clearingCachesRequiresOs4ConfirmationAndRetainsCancelWhileBusy() {
    exerciseDestructiveAction(deleteResources = false)
  }

  @Test fun batchDownloadRequiresExplicitActionAndKeepsTheCurrentPreviewStyle() {
    val state = resourceState()
    val requests = mutableListOf<Set<String>>()
    setResourceContent(state, onDownload = { requests += it })
    rule.onNodeWithTag("perfect.resources.selection-mode").performClick()
    rule.onNodeWithTag("perfect.resources.style.default").performScrollTo().performClick()
    rule.onNodeWithTag("perfect.resources.style.Square").performScrollTo().performClick()
    rule.runOnIdle { assertEquals(emptyList<Set<String>>(), requests) }
    rule.onNodeWithTag("perfect.resources.download").performClick()
    rule.runOnIdle {
      assertEquals(listOf(setOf("default", "Square")), requests)
      assertEquals("Rounded", state.options.style)
    }
    rule.onAllNodesWithTag("perfect.resources.download").assertCountEquals(0)
    rule.onAllNodesWithTag("perfect.resources.select.default").assertCountEquals(0)
  }

  @Test fun batchRemovalOnlyIncludesDownloadedSelectionAndRequiresConfirmationAfterCancel() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val state = resourceState()
    val requests = mutableListOf<Set<String>>()
    setResourceContent(state, onRemove = { requests += it })
    rule.onNodeWithTag("perfect.resources.selection-mode").performClick()
    listOf("default", "Rounded", "Square").forEach {
      rule.onNodeWithTag("perfect.resources.style.$it").performScrollTo().performClick()
    }
    rule.onNodeWithTag("perfect.resources.remove").performClick()
    val summary = context.getString(R.string.perfect_git_remove_confirm, 2,
      context.getString(R.string.perfect_icons_style_default) + ", Rounded",
      Formatter.formatFileSize(context, state.resourceBytes)) + "\n" +
      context.getString(R.string.perfect_git_remove_all_scope)
    waitForDisplayed(hasText(summary), "batch-remove-scope")
    rule.onNodeWithText(summary).assertIsDisplayed()
    waitForDisplayed(hasTestTag("perfect.resources.cancel-remove"), "batch-remove-presented")
    waitForDisplayed(hasTestTag("perfect.resources.confirm-remove"), "batch-remove-confirm-presented")
    rule.runOnIdle { assertEquals(emptyList<Set<String>>(), requests) }
    rule.onNodeWithTag("perfect.resources.cancel-remove").performClick()
    waitForDismissed("perfect.resources.cancel-remove")
    rule.runOnIdle { assertEquals(emptyList<Set<String>>(), requests) }
    rule.onNodeWithTag("perfect.resources.remove").performClick()
    waitForDisplayed(hasTestTag("perfect.resources.confirm-remove"), "batch-remove-reopened")
    rule.onNodeWithTag("perfect.resources.confirm-remove").performClick()
    waitForDismissed("perfect.resources.confirm-remove")
    rule.runOnIdle {
      assertEquals(listOf(setOf("default", "Rounded")), requests)
      assertEquals("Rounded", state.options.style)
    }
    rule.onAllNodesWithTag("perfect.resources.remove").assertCountEquals(0)
  }

  @Test fun browsingHasNoSelectionChromeAndSingleStyleOpensActions() {
    val requests = mutableListOf<Set<String>>()
    setResourceContent(resourceState(), onDownload = { requests += it })
    rule.onNodeWithTag("perfect.resources.status").assertIsDisplayed()
    listOf("all", "none", "download", "remove", "select.default").forEach {
      rule.onAllNodesWithTag("perfect.resources.$it").assertCountEquals(0)
    }
    rule.onNodeWithTag("perfect.resources.style.default").performScrollTo().performClick()
    val context = ApplicationProvider.getApplicationContext<Context>()
    waitForDisplayed(hasText(context.getString(R.string.perfect_resource_style_ready)), "single-style-actions")
    rule.onNodeWithText(context.getString(R.string.action_label_update)).performClick()
    waitForDismissed("perfect.resources.style-download")
    rule.runOnIdle { assertEquals(listOf(setOf("default")), requests) }
  }

  @Test fun styleDialogReopenCancelsPendingHandoffAndRejectsStaleCallbacks() {
    val dialog = PerfectResourceStyleDialogState()
    dialog.open("default")
    val first = dialog.session!!
    dialog.dismiss(first.id, PerfectResourceStyleDialogState.Action.PREVIEW)
    assertEquals("default", dialog.session!!.style)
    assertEquals(false, dialog.session!!.show)
    dialog.dismiss(first.id, PerfectResourceStyleDialogState.Action.DOWNLOAD)
    dialog.dismiss(first.id)
    assertEquals(PerfectResourceStyleDialogState.Action.PREVIEW, dialog.session!!.action)

    dialog.open("default")
    val reopened = dialog.session!!
    assertTrue(reopened.show)
    assertNull(reopened.action)
    dialog.dismiss(first.id, PerfectResourceStyleDialogState.Action.DOWNLOAD)
    assertEquals(reopened, dialog.session)
    assertNull(dialog.finish(first.id))
    assertNull(dialog.finish(reopened.id))
    dialog.dismiss(reopened.id, PerfectResourceStyleDialogState.Action.REMOVE)
    dialog.dismiss(first.id, PerfectResourceStyleDialogState.Action.DOWNLOAD)
    assertNull(dialog.finish(first.id))
    val finished = dialog.finish(reopened.id)!!
    assertEquals("default", finished.style)
    assertEquals(PerfectResourceStyleDialogState.Action.REMOVE, finished.action)
    assertNull(dialog.finish(reopened.id))
    assertNull(dialog.session)
  }

  @Test fun styleDetailsBackKeepsContentUntilExitAndReopensWithoutActions() {
    val host = Os4NavigationTestHost()
    val requests = mutableListOf<Set<String>>()
    val previews = mutableListOf<String>()
    setResourceContent(resourceState(), backHost = host, onDownload = { requests += it },
      onRemove = { requests += it }, onPreview = { previews += it })
    rule.onNodeWithTag("perfect.resources.style.default").performScrollTo().performClick()
    waitForDisplayed(hasTestTag("perfect.resources.style-close"), "style-details-before-back")
    rule.mainClock.autoAdvance = false
    rule.runOnIdle { host.completeBack() }
    rule.mainClock.advanceTimeByFrame()
    rule.onAllNodesWithTag("perfect.resources.style-close").assertCountEquals(1)
    rule.mainClock.autoAdvance = true
    waitForDismissed("perfect.resources.style-close")
    rule.runOnIdle { assertTrue(requests.isEmpty()); assertTrue(previews.isEmpty()) }

    rule.onNodeWithTag("perfect.resources.style.Rounded").performScrollTo().performClick()
    waitForDisplayed(hasTestTag("perfect.resources.style-close"), "style-details-reopened")
    rule.onNodeWithTag("perfect.resources.style-close").performClick()
    waitForDismissed("perfect.resources.style-close")
    rule.runOnIdle { assertTrue(requests.isEmpty()); assertTrue(previews.isEmpty()) }
  }

  @Test fun singleStyleRemovalWaitsForDetailExitBeforePresentingConfirmation() {
    val requests = mutableListOf<Set<String>>()
    setResourceContent(resourceState(), onRemove = { requests += it })
    rule.onNodeWithTag("perfect.resources.style.default").performScrollTo().performClick()
    waitForDisplayed(hasTestTag("perfect.resources.style-remove"), "style-details-before-remove")
    rule.mainClock.autoAdvance = false
    rule.onNodeWithTag("perfect.resources.style-remove").performClick()
    rule.mainClock.advanceTimeByFrame()
    rule.onAllNodesWithTag("perfect.resources.style-download").assertCountEquals(1)
    rule.onAllNodesWithTag("perfect.resources.confirm-remove").assertCountEquals(0)
    rule.runOnIdle { assertTrue(requests.isEmpty()) }
    rule.mainClock.autoAdvance = true
    waitForDisplayed(hasTestTag("perfect.resources.confirm-remove"), "single-style-remove-presented")
    rule.onAllNodesWithTag("perfect.resources.style-download").assertCountEquals(0)
    rule.runOnIdle { assertTrue(requests.isEmpty()) }
    rule.onNodeWithTag("perfect.resources.cancel-remove").performClick()
    waitForDismissed("perfect.resources.cancel-remove")
    rule.runOnIdle { assertTrue(requests.isEmpty()) }
  }

  @Test fun selectionControlsClearHiddenItemsAndBackReturnsToBrowsing() {
    val backHost = Os4NavigationTestHost()
    var exits = 0
    setResourceContent(resourceState(), backHost = backHost, onBack = { exits++ })
    rule.onNodeWithTag("perfect.resources.selection-mode").performClick()
    rule.onNodeWithTag("perfect.resources.all").performClick()
    rule.onNodeWithTag("perfect.resources.download").assertIsDisplayed()
    rule.onNodeWithTag("perfect.resources.none").performClick()
    rule.onNodeWithTag("perfect.resources.download").assertIsNotEnabled()
    rule.onNodeWithTag("perfect.resources.all").performClick()
    val filterLabel = ApplicationProvider.getApplicationContext<Context>()
      .getString(R.string.perfect_git_filter_downloaded)
    rule.onNode(hasText(filterLabel, substring = true) and hasAnyAncestor(hasTestTag("perfect.resources.views"))).performClick()
    rule.onNodeWithTag("perfect.resources.download").assertIsNotEnabled()
    rule.onAllNodesWithTag("perfect.resources.style.Square").assertCountEquals(0)
    rule.runOnIdle { backHost.completeBack() }
    rule.onAllNodesWithTag("perfect.resources.download").assertCountEquals(0)
    rule.onAllNodesWithTag("perfect.resources.select.default").assertCountEquals(0)
    rule.runOnIdle { assertEquals(0, exits) }
    rule.onNodeWithTag("perfect.resources.selection-mode").performClick()
    rule.onNodeWithTag("perfect.resources.download").assertIsNotEnabled()
  }

  private fun resourceState() = PerfectPackState(
    options = PerfectIconOptions(style = "Rounded"),
    catalog = PerfectIconCatalog(revision = "a".repeat(40),
      styles = listOf("default", "Rounded", "Square"), downloadedStyles = listOf("default", "Rounded"),
      updatedAt = 1_000, iconCount = 10),
    remote = PerfectIconRemote(revision = "b".repeat(40),
      availableStyles = listOf("default", "Rounded", "Square")),
    resourceBytes = 8L * 1024 * 1024, cacheBytes = 1024L * 1024)

  @Test fun synchronizationDisablesNewSelectionAndRefresh() {
    var checks = 0
    setResourceContent(resourceState().copy(refreshing = true), onCheck = { checks++ })
    rule.onNodeWithTag("perfect.resources.selection-mode").assertIsNotEnabled()
    rule.onNodeWithTag("perfect.resources.refresh").assertDoesNotExist()
    rule.onNodeWithTag("perfect.resources.pull-to-refresh").performTouchInput { swipeDown() }
    rule.runOnIdle { assertEquals(0, checks) }
    rule.onAllNodesWithTag("perfect.resources.download").assertCountEquals(0)
  }

  @Test fun pullRefreshChecksResourcesAndSelectionToolbarStillHasFiveNamedActions() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    var checks = 0
    setResourceContent(resourceState(), onCheck = { checks++ })
    rule.onNodeWithTag("perfect.resources.selection-mode")
      .assertContentDescriptionEquals(context.getString(R.string.perfect_resource_select))
    rule.onNodeWithTag("perfect.resources.refresh").assertDoesNotExist()
    val refresh = rule.onNodeWithTag("perfect.resources.pull-to-refresh")
      .fetchSemanticsNode().config[SemanticsActions.CustomActions].single()
    rule.runOnIdle { assertTrue(refresh.action()) }
    rule.runOnIdle { assertEquals(1, checks) }
    rule.onNodeWithTag("perfect.resources.selection-mode").performClick()
    listOf("all" to R.string.perfect_git_select_all, "none" to R.string.perfect_resource_select_none,
      "download" to R.string.action_label_download, "remove" to R.string.perfect_resource_remove_short,
      "done" to R.string.perfect_resource_done).forEach { (tag, label) ->
      rule.onNodeWithTag("perfect.resources.$tag").assertIsDisplayed()
        .assertContentDescriptionEquals(context.getString(label))
    }
    rule.onAllNodesWithTag("perfect.resources.selection-mode").assertCountEquals(0)
    rule.onNodeWithTag("perfect.resources.all").performClick()
    rule.onNodeWithTag("perfect.resources.done").performClick()
    rule.onAllNodesWithTag("perfect.resources.toolbar").assertCountEquals(0)
    rule.onNodeWithTag("perfect.resources.selection-mode").performClick()
    rule.onNodeWithTag("perfect.resources.download").assertIsNotEnabled()
  }

  @Test fun largeTextKeepsTheLastStyleAboveSelectionActions() {
    setResourceContent(resourceState(), fontScale = 1.6f)
    rule.onNodeWithTag("perfect.resources.selection-mode").performClick()
    rule.onNodeWithTag("perfect.resources.style.Square").performScrollTo()
    rule.waitForIdle()
    val row = rule.onNodeWithTag("perfect.resources.style.Square").assertIsDisplayed()
      .fetchSemanticsNode().boundsInRoot
    val controls = rule.onNodeWithTag("perfect.resources.all").assertIsDisplayed()
      .fetchSemanticsNode().boundsInRoot
    assertTrue("The selection toolbar must not cover the last style", row.bottom <= controls.top)
  }

  @Test fun largeTextStyleDialogKeepsAllFourActionsVisibleAndRequiresExplicitConfirmation() {
    val requests = mutableListOf<Set<String>>()
    setResourceContent(resourceState(), fontScale = 1.6f, onDownload = { requests += it })
    rule.onNodeWithTag("perfect.resources.style.default").performScrollTo().performClick()
    val context = ApplicationProvider.getApplicationContext<Context>()
    waitForDisplayed(hasTestTag("perfect.resources.style-download"), "large-style-dialog")
    val update = rule.onNodeWithTag("perfect.resources.style-download").assertIsDisplayed()
    rule.onNodeWithText(context.getString(R.string.perfect_resource_remove_short)).assertIsDisplayed()
    rule.onNodeWithTag("perfect.resources.style-preview").assertIsDisplayed()
    val close = rule.onNodeWithText(context.getString(R.string.perfect_resource_close)).assertIsDisplayed()
    assertTrue(update.fetchSemanticsNode().boundsInRoot.bottom <= close.fetchSemanticsNode().boundsInRoot.top)
    rule.runOnIdle { assertEquals(emptyList<Set<String>>(), requests) }
    update.performClick()
    waitForDismissed("perfect.resources.style-download")
    rule.runOnIdle { assertEquals(listOf(setOf("default")), requests) }
  }

  @Test fun downloadedStyleShowsItsSizeAndPreviewDoesNotStartDownloadOrDeletion() {
    val previews = mutableListOf<String>()
    val requests = mutableListOf<Set<String>>()
    val initial = resourceState()
    val state = initial.copy(catalog = initial.catalog!!.copy(
      styleDetails = mapOf("default" to PerfectIconStyleDetails(bytes = 4L * 1024 * 1024,
        ownBytes = 1024L * 1024, sharedBytes = 3L * 1024 * 1024))))
    setResourceContent(state, onDownload = { requests += it }, onRemove = { requests += it },
      onPreview = { previews += it })
    rule.onNodeWithTag("perfect.resources.size.default", useUnmergedTree = true).assertIsDisplayed()
    rule.onNodeWithTag("perfect.resources.style.default").performClick()
    waitForDisplayed(hasTestTag("perfect.resources.style-preview"), "downloaded-style-details")
    rule.onNodeWithTag("perfect.resources.style-own-size", useUnmergedTree = true).assertIsDisplayed()
    rule.onNodeWithTag("perfect.resources.style-shared-size", useUnmergedTree = true).assertIsDisplayed()
    rule.mainClock.autoAdvance = false
    rule.onNodeWithTag("perfect.resources.style-preview").performClick()
    rule.mainClock.advanceTimeByFrame()
    rule.onAllNodesWithTag("perfect.resources.style-preview").assertCountEquals(1)
    rule.runOnIdle { assertTrue(previews.isEmpty()); assertTrue(requests.isEmpty()) }
    rule.mainClock.autoAdvance = true
    waitForDismissed("perfect.resources.style-preview")
    rule.runOnIdle {
      assertEquals(listOf("default"), previews)
      assertTrue(requests.isEmpty())
    }
    rule.onAllNodesWithTag("perfect.resources.style-preview").assertCountEquals(0)
  }

  @Test fun transferDetailsDisappearAfterSyncCompletes() {
    var state by mutableStateOf(resourceState().copy(refreshing = true,
      syncingStyles = setOf("HyperOS4"), syncStartedAtElapsedMillis = android.os.SystemClock.elapsedRealtime() - 2_000))
    rule.setContent { KeiHomeTheme { PerfectDownloadStatusCard(state) } }
    rule.onNodeWithTag("perfect.transfer").assertIsDisplayed()
    rule.onNodeWithTag("perfect.transfer.style.HyperOS4").assertIsDisplayed()
    rule.runOnIdle { state = state.copy(refreshing = false) }
    rule.onAllNodesWithTag("perfect.transfer").assertCountEquals(0)
  }

  @Test fun importantGenerationOptionsAreEditableOnTheOverview() {
    var options by mutableStateOf(PerfectIconOptions())
    var dimming by mutableStateOf(os.kei.hyper.home.data.DarkIconDimmingConfig.OFF)
    var staticAppearance by mutableStateOf(false)
    var showDarkSheet by mutableStateOf(false)
    rule.setContent {
      KeiHomeTheme {
        KeiHomeScaffold { padding ->
          Box(Modifier.fillMaxSize().padding(padding)) {
            PerfectPackOptions(
              options = options,
              catalogStyles = listOf("default"),
              downloadedStyles = listOf("default"),
              enabled = true,
              onOptionsChange = { options = it.normalized() },
              darkDimming = dimming,
              staticAppearance = staticAppearance,
              onOpenDarkMode = { showDarkSheet = true },
            )
            IconPackDarkModeSheet(
              show = showDarkSheet,
              onDismiss = { showDarkSheet = false },
              surface = IconPackDarkModeSurface.PERFECT,
              appearance = os.kei.hyper.home.data.IconPackAppearance.SYSTEM,
              darkDimming = dimming,
              staticAppearance = staticAppearance,
              onAppearanceChange = {},
              onDarkDimmingChange = { dimming = it },
              onStaticAppearanceChange = { staticAppearance = it },
              perfectOptions = options,
              onPerfectOptionsChange = { options = it.normalized() },
              sheetTag = "perfect.options.dark-mode.sheet",
            )
          }
        }
      }
    }
    val initial = options
    rule.onNodeWithTag("perfect.options.dynamic").performClick()
    rule.runOnIdle { assertEquals(!initial.dynamic, options.dynamic) }
    rule.onNodeWithTag("perfect.options.dark-mode").assertIsDisplayed().performClick()
    waitForDisplayed(hasTestTag("perfect.options.dark-mode.sheet"), "perfect-dark-mode-sheet")
    rule.onNodeWithTag("perfect.options.dark.original").assertIsSelected()
    rule.onNodeWithTag("perfect.options.dark.auto").performClick()
    rule.runOnIdle {
      assertTrue(options.staticNight)
      assertEquals(false, options.fixedDark)
      assertEquals(false, options.useFixedDark)
    }
    rule.onNodeWithTag("perfect.options.dark.fixed-dark").performClick()
    rule.runOnIdle {
      assertTrue(options.staticNight)
      assertTrue(options.fixedDark)
      assertTrue(options.useFixedDark)
    }
    rule.onNodeWithTag("perfect.options.dark.original").performClick()
    rule.runOnIdle {
      assertEquals(false, options.staticNight)
      assertEquals(false, options.fixedDark)
      assertEquals(false, options.useFixedDark)
    }
    rule.onNodeWithTag("dark-sheet.adaptation.ADAPTIVE").performScrollTo().performClick()
    rule.runOnIdle { assertTrue(dimming.isAdaptive) }
    rule.onNodeWithTag("perfect.options.dark.conflict").performScrollTo().assertIsDisplayed()
    rule.onNodeWithTag("perfect.options.dark.auto").performScrollTo().performClick()
    rule.onNodeWithTag("dark-sheet.adaptation.DIMMING_ALL").performScrollTo().performClick()
    rule.runOnIdle {
      assertEquals(os.kei.hyper.home.data.DarkIconDimmingStyle.DIMMING, dimming.style)
      assertEquals(os.kei.hyper.home.data.DarkIconDimmingScope.ALL, dimming.scope)
    }
    rule.onNodeWithTag("perfect.options.dark.conflict").performScrollTo().assertIsDisplayed()
    rule.onNodeWithTag("perfect.options.dark-mode.sheet.done").performClick()
    waitForDismissed("perfect.options.dark-mode.sheet")
  }

  private fun setResourceContent(state: PerfectPackState, onDownload: (Set<String>) -> Unit = {},
    onRemove: (Set<String>) -> Unit = {}, backHost: Os4NavigationTestHost = Os4NavigationTestHost(),
    onBack: () -> Unit = {}, onCheck: () -> Unit = {}, onPreview: (String) -> Unit = {}, fontScale: Float? = null) {
    rule.setContent {
      backHost.Provide {
        KeiHomeTheme {
          val density = LocalDensity.current
          CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale ?: density.fontScale)) {
            PerfectResourceContent(state, busy = state.busy, onBack = onBack, onCheck = onCheck,
              onDownload = onDownload, onRemove = onRemove, onRepair = {}, onDelete = {}, onClearCache = {},
              onPreview = onPreview)
          }
        }
      }
    }
  }

  private fun exerciseDestructiveAction(deleteResources: Boolean) {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val backHost = Os4NavigationTestHost()
    val state = PerfectPackState(resourceBytes = 8L * 1024 * 1024, cacheBytes = 1024L * 1024)
    var busy by mutableStateOf(false)
    var confirmDelete by mutableStateOf(false)
    var confirmCache by mutableStateOf(false)
    var deletions = 0
    var cacheClears = 0
    rule.setContent {
      backHost.Provide {
        KeiHomeTheme {
          KeiHomeScaffold(Modifier.fillMaxSize()) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
              BasicComponent(
                title = context.getString(R.string.perfect_icons_clear_cache),
                enabled = !busy && state.cacheBytes > 0,
                onClick = { confirmCache = true },
                modifier = Modifier.testTag("icon-packs.perfect.clear-cache"),
              )
              BasicComponent(
                title = context.getString(R.string.perfect_git_delete),
                enabled = !busy && state.resourceBytes > 0,
                onClick = { confirmDelete = true },
                modifier = Modifier.testTag("icon-packs.perfect.delete-resources"),
              )
            }
            PerfectResourceConfirmations(state, busy, confirmDelete, confirmCache,
              onDismissDelete = { confirmDelete = false },
              onDismissClearCache = { confirmCache = false },
              onDelete = { deletions++ }, onClearCache = { cacheClears++ })
          }
        }
      }
    }
    val action = rule.onNodeWithTag(if (deleteResources) "icon-packs.perfect.delete-resources"
      else "icon-packs.perfect.clear-cache")
    val confirmTag = if (deleteResources) "icon-packs.perfect.confirm-delete"
      else "icon-packs.perfect.confirm-clear-cache"
    val cancelTag = if (deleteResources) "icon-packs.perfect.cancel-delete"
      else "icon-packs.perfect.cancel-clear-cache"
    val confirm = rule.onNodeWithTag(confirmTag)
    val cancel = rule.onNodeWithTag(cancelTag)
    action.performClick()
    rule.runOnIdle { assertEquals(0, deletions + cacheClears) }
    val summary = context.getString(if (deleteResources) R.string.perfect_git_delete_confirm
      else R.string.perfect_git_clear_cache_confirm, Formatter.formatFileSize(context,
      if (deleteResources) state.resourceBytes else state.cacheBytes))
    waitForDisplayed(hasText(summary), "$confirmTag-scope")
    rule.onNodeWithText(summary).assertIsDisplayed()
    waitForDisplayed(hasTestTag(cancelTag), "$cancelTag-presented")
    cancel.performClick()
    waitForDismissed(cancelTag)
    rule.runOnIdle { assertEquals(0, deletions + cacheClears) }
    action.performClick()
    waitForDisplayed(hasTestTag(confirmTag), "$confirmTag-busy")
    rule.runOnIdle { busy = true }
    confirm.assertIsNotEnabled()
    confirm.performTouchInput { click() }
    rule.runOnIdle { assertEquals(0, deletions + cacheClears) }
    cancel.performClick()
    waitForDismissed(cancelTag)
    rule.runOnIdle { busy = false }
    action.performClick()
    waitForDisplayed(hasTestTag(confirmTag), "$confirmTag-reopened")
    confirm.performClick()
    waitForDismissed(confirmTag)
    rule.runOnIdle {
      assertEquals(if (deleteResources) 1 else 0, deletions)
      assertEquals(if (deleteResources) 0 else 1, cacheClears)
      assertEquals(false, confirmDelete)
      assertEquals(false, confirmCache)
    }
  }

  private fun waitForDisplayed(matcher: SemanticsMatcher, label: String) {
    try {
      rule.waitUntil(10_000) {
        val nodes = rule.onAllNodes(matcher)
        nodes.fetchSemanticsNodes().indices.any { nodes[it].isDisplayed() }
      }
    } catch (failure: Throwable) {
      captureDialogFailure(label, failure)
      throw failure
    }
  }

  private fun waitForDismissed(tag: String) {
    try {
      rule.waitUntil(10_000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty() }
    } catch (failure: Throwable) {
      captureDialogFailure("$tag-dismissal", failure)
      throw failure
    }
  }

  private fun captureDialogFailure(label: String, failure: Throwable) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val directory = File(instrumentation.targetContext.cacheDir, "perfect-git-ui-failures")
    val stem = label.replace(Regex("[^A-Za-z0-9._-]"), "_")
    runCatching {
      directory.mkdirs()
      File(directory, "$stem-semantics.txt").writeText(rule.onRoot(useUnmergedTree = true).printToString())
    }.onFailure { failure.addSuppressed(it) }
    runCatching {
      directory.mkdirs()
      instrumentation.uiAutomation.takeScreenshot()?.let { screenshot ->
        try {
          File(directory, "$stem-window.png").outputStream().use {
            screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
          }
        } finally {
          screenshot.recycle()
        }
      }
    }.onFailure { failure.addSuppressed(it) }
    Log.e("PerfectGitUiTest", "Dialog failure diagnostics: ${directory.absolutePath}/$stem", failure)
  }

  private val preferences get() = PerfectGitNetworkPreferences(
    InstrumentationRegistry.getInstrumentation().targetContext)
  private fun withDefaultConnection(block: () -> Unit) {
    val original = preferences.read()
    try {
      preferences.write(PerfectGitNetworkOptions())
      block()
    } finally {
      preferences.write(original)
    }
  }

  @Test fun exampleCanBeSavedAndRetryIsRequestedOnlyAfterPersistence() = withDefaultConnection {
    var retried = 0
    rule.setContent { KeiHomeTheme { Scaffold { insets -> Box(Modifier.padding(insets).padding(24.dp)) {
      PerfectConnectionSettings(onSaved = {
        assertEquals("https://gh-proxy.org/", preferences.read().acceleration)
        retried++
      })
    } } } }
    rule.onNodeWithTag("perfect.connection.open").performClick()
    rule.onNodeWithTag("perfect.connection.fill_example").performScrollTo().performClick()
    rule.onNodeWithTag("perfect.connection.save").performClick()
    rule.waitUntil(10_000) { retried == 1 }
  }

  @Test fun invalidAccelerationCannotBePersistedAndCancelDoesNotRetry() = withDefaultConnection {
    var retried = 0
    rule.setContent { KeiHomeTheme { Scaffold { insets -> Box(Modifier.padding(insets).padding(24.dp)) {
      PerfectConnectionSettings(onSaved = { retried++ })
    } } } }
    rule.onNodeWithTag("perfect.connection.open").performClick()
    rule.onNodeWithTag("perfect.connection.acceleration").performScrollTo()
      .performTextReplacement("http://insecure.example/")
    rule.onNodeWithTag("perfect.connection.save").performClick()
    rule.waitUntil(5_000) {
      rule.onAllNodesWithTag("perfect.connection.error").fetchSemanticsNodes().isNotEmpty()
    }
    rule.onNodeWithTag("perfect.connection.error").assertIsDisplayed()
    assertEquals(PerfectGitNetworkOptions(), preferences.read())
    assertEquals(0, retried)
    rule.onNodeWithTag("perfect.connection.cancel").performClick()
    assertEquals(0, retried)
  }

  private val noticeTag = "perfect.resources.notice"

  @Test fun noticesAppearForEachProblemAndLeaveNoEmptyPanelAfterRecoveryOrCooldownExpiry() {
    var state by mutableStateOf(PerfectPackState())
    setContent { state }
    rule.onAllNodesWithTag(noticeTag).assertCountEquals(0)
    val future = System.currentTimeMillis() + 60 * 60 * 1000L
    for (problem in listOf(
      PerfectPackState(error = PerfectPackError.NETWORK),
      PerfectPackState(syncIssue = PerfectSyncIssue.CORRUPT),
      PerfectPackState(retryAtMillis = future),
    )) {
      rule.runOnIdle { state = problem }
      rule.onAllNodesWithTag(noticeTag).assertCountEquals(1)
      rule.runOnIdle { state = PerfectPackState() }
      rule.onAllNodesWithTag(noticeTag).assertCountEquals(0)
    }
    rule.runOnIdle { state = PerfectPackState(retryAtMillis = System.currentTimeMillis() - 1) }
    rule.onAllNodesWithTag(noticeTag).assertCountEquals(0)
  }

  @Test fun cooldownErrorAppearsOnceWithTheLocalizedRetryTimeInTheSameCard() {
    val retry = System.currentTimeMillis() + 60 * 60 * 1000L
    setContent { PerfectPackState(error = PerfectPackError.COOLDOWN, retryAtMillis = retry) }
    val error = context.getString(R.string.perfect_icons_error_cooldown)
    val detail = cooldownDetail(retry)
    rule.onAllNodesWithTag(noticeTag).assertCountEquals(1)
    assertNoticeMessage(error)
    assertNoticeMessage(detail)
  }

  @Test fun longFailureCooldownAndRepairGuidanceWrapWithoutTruncationAtLargeTextSize() {
    val retry = System.currentTimeMillis() + 60 * 60 * 1000L
    setContent(fontScale = 1.6f) {
      PerfectPackState(error = PerfectPackError.NETWORK, retryAtMillis = retry,
        syncIssue = PerfectSyncIssue.CORRUPT)
    }
    rule.onAllNodesWithTag(noticeTag).assertCountEquals(1)
    val messages = listOf(context.getString(R.string.perfect_icons_error_network),
      cooldownDetail(retry), context.getString(R.string.perfect_resource_corrupt))
    for (message in messages) {
      assertNoticeMessage(message)
      val layouts = mutableListOf<TextLayoutResult>()
      rule.onNodeWithText(message, useUnmergedTree = true)
        .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { getLayouts ->
          assertTrue(getLayouts(layouts))
        }
      assertTrue("Message must expose its text layout", layouts.isNotEmpty())
      layouts.forEach {
        assertFalse("Notice must wrap instead of overflowing or truncating", it.hasVisualOverflow)
        if (message == messages.first()) assertTrue("Long error must wrap", it.lineCount > 1)
      }
    }
  }

  private fun assertNoticeMessage(text: String) {
    rule.onAllNodesWithText(text, useUnmergedTree = true).assertCountEquals(1)
    rule.onNodeWithText(text, useUnmergedTree = true)
      .assert(hasAnyAncestor(hasTestTag(noticeTag))).performScrollTo().assertIsDisplayed()
  }

  private fun cooldownDetail(retry: Long) = context.getString(R.string.perfect_icons_cooldown_detail,
    DateFormat.getTimeFormat(context).format(Date(retry)))

  private fun setContent(fontScale: Float? = null, state: () -> PerfectPackState) {
    val host = Os4NavigationTestHost()
    rule.setContent {
      host.Provide {
        KeiHomeTheme {
          val density = LocalDensity.current
          CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale ?: density.fontScale)) {
            Box(Modifier.widthIn(max = 360.dp).fillMaxSize()) {
              PerfectResourceContent(state(), busy = false, onBack = {},
                onCheck = { error("Notice rendering must not start a network check") },
                onDownload = { error("Notice rendering must not start a download") },
                onRemove = {}, onRepair = {}, onDelete = {}, onClearCache = {})
            }
          }
        }
      }
    }
  }

  @Test fun tabsRetainResourceSelectionAndBackLeavesTheDestination() {
    val backHost = Os4NavigationTestHost()
    val restoration = StateRestorationTester(rule)
    val context = ApplicationProvider.getApplicationContext<Context>()
    val owner = object : LifecycleOwner {
      override val lifecycle = LifecycleRegistry.createUnsafe(this).apply {
        currentState = Lifecycle.State.CREATED
      }
    }
    var exits = 0
    restoration.setContent {
      val model: HomeViewModel = viewModel()
      backHost.Provide {
        CompositionLocalProvider(LocalLifecycleOwner provides owner) {
          KeiHomeTheme {
            PerfectPackDestination(model, PerfectPackTab.GENERATE, onBack = { exits++ })
          }
        }
      }
    }

    fun tab(value: PerfectPackTab) = context.getString(value.label).let { label ->
      rule.onNode(isSelectable() and hasAnyAncestor(hasTestTag("icon-packs.perfect.tabs")) and
        (hasContentDescription(label) or hasText(label)))
    }
    fun assertAboveTabs(tag: String) {
      val tabs = rule.onNodeWithTag("icon-packs.perfect.tabs").fetchSemanticsNode().boundsInRoot
      val button = rule.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
      assertTrue(button.bottom <= tabs.top)
    }

    tab(PerfectPackTab.GENERATE).assertIsSelected()
    assertAboveTabs("icon-packs.perfect.generate")
    val bottomBar = rule.onNodeWithTag("icon-packs.perfect.tabs")
    val barBounds = bottomBar.getUnclippedBoundsInRoot()
    val generate = rule.onNodeWithTag("icon-packs.perfect")
    val generateBounds = generate.getUnclippedBoundsInRoot()
    rule.mainClock.autoAdvance = false
    try {
      tab(PerfectPackTab.RESOURCES).performClick()
      rule.mainClock.advanceTimeBy(80)
      tab(PerfectPackTab.RESOURCES).assertIsSelected()
      assertEquals(barBounds, bottomBar.getUnclippedBoundsInRoot())
      val movingBounds = generate.getUnclippedBoundsInRoot()
      assertTrue(movingBounds.left != generateBounds.left)
      assertTrue(movingBounds.left < generateBounds.right && movingBounds.right > generateBounds.left)
    } finally {
      rule.mainClock.autoAdvance = true
    }
    tab(PerfectPackTab.RESOURCES).assertIsSelected()
    rule.onNodeWithTag("perfect.resources.selection-mode").performClick()
    assertAboveTabs("perfect.resources.toolbar")
    rule.onNodeWithTag("perfect.resources.all").performClick()
    rule.onNodeWithTag("perfect.resources.download").assertIsEnabled()
    tab(PerfectPackTab.PREVIEW).performClick().assertIsSelected()
    rule.onNodeWithText(context.getString(R.string.perfect_icons_preview_note)).assertExists()
    restoration.emulateSavedInstanceStateRestore()
    tab(PerfectPackTab.PREVIEW).assertIsSelected()
    tab(PerfectPackTab.RESOURCES).performClick().assertIsSelected()
    assertAboveTabs("perfect.resources.toolbar")
    rule.onNodeWithTag("perfect.resources.download").assertIsEnabled()
    rule.runOnIdle { backHost.completeBack() }
    rule.onNodeWithTag("perfect.resources.toolbar").assertDoesNotExist()
    rule.runOnIdle { assertEquals(0, exits) }
    rule.onNodeWithContentDescription(context.getString(R.string.pack_back)).performClick()
    rule.runOnIdle { assertEquals(1, exits) }
  }
}
