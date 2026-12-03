package os.kei.hyper.home.ui.main

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppLocalStorage
import os.kei.hyper.home.iconpack.apple.AppleAppMatch
import os.kei.hyper.home.iconpack.apple.AppleAppTarget
import os.kei.hyper.home.iconpack.apple.AppleIconRepository
import os.kei.hyper.home.ui.apple.AppleMappingRow
import os.kei.hyper.home.ui.apple.ApplePackController
import os.kei.hyper.home.ui.apple.ApplePackDestination
import os.kei.hyper.home.ui.apple.ApplePackTab
import os.kei.hyper.home.ui.apple.AppleSelectionToolbar
import os.kei.hyper.home.ui.apple.appleMappingSelection
import os.kei.hyper.home.ui.theme.KeiHomeTheme

class ApplePackUiTest {
  @get:Rule(order = 0) val foregroundHost = ForegroundComposeHostRule()
  @get:Rule(order = 1) val rule = createComposeRule()

  private fun fixture(block: suspend (AppleIconRepository, CoroutineScope) -> Unit) = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val namespace = "apple_loading_${UUID.randomUUID()}"
    val directory = File(context.cacheDir, namespace)
    val job = SupervisorJob()
    val scope = CoroutineScope(job + Dispatchers.Main.immediate)
    try { block(AppleIconRepository(context, directory = directory, namespace = namespace), scope) }
    finally {
      job.cancelAndJoin()
      directory.deleteRecursively()
      AppLocalStorage.open(context, namespace).clearAll()
    }
  }

  private suspend fun awaitRevision(controller: ApplePackController, revision: Int) =
    withTimeout(10_000) {
      controller.state.first { !it.loading && it.previewRevision >= revision }
    }

  @Test fun emptySnapshotSurvivesEntryAndTargetInvalidationStillRefreshes() = fixture { repo, scope ->
    val reads = AtomicInteger()
    val controller = ApplePackController(scope, repo,
      loadTargets = { reads.incrementAndGet(); emptyList() }, onGenerated = {})
    withContext(Dispatchers.Main) { controller.ensureLoaded() }
    awaitRevision(controller, 1)
    withContext(Dispatchers.Main) {
      repeat(3) { controller.ensureLoaded() }
      assertFalse(controller.state.value.loading)
      assertEquals(1, reads.get())
      controller.refreshTargetsIfLoaded()
    }
    awaitRevision(controller, 2)
    assertEquals(2, reads.get())
    withContext(Dispatchers.Main) { controller.load() }
    awaitRevision(controller, 3)
    assertEquals(3, reads.get())
  }

  @Test fun entriesShareInFlightWorkAndExplicitInvalidationsQueueOneFollowup() = fixture { repo, scope ->
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    val reads = AtomicInteger()
    val controller = ApplePackController(scope, repo, loadTargets = {
      if (reads.incrementAndGet() == 1) {
        entered.complete(Unit)
        release.await()
      }
      emptyList()
    }, onGenerated = {})
    withContext(Dispatchers.Main) { controller.ensureLoaded() }
    withTimeout(10_000) { entered.await() }
    withContext(Dispatchers.Main) {
      repeat(3) { controller.ensureLoaded() }
      repeat(3) { controller.load() }
      controller.refreshTargetsIfLoaded()
    }
    release.complete(Unit)
    awaitRevision(controller, 2)
    assertEquals(2, reads.get())
  }

  @Test fun failedInitialLoadCanRetryOnEntry() = fixture { repo, scope ->
    val reads = AtomicInteger()
    val controller = ApplePackController(scope, repo, loadTargets = {
      if (reads.incrementAndGet() == 1) throw IOException("Owned fixture failure")
      emptyList()
    }, onGenerated = {})
    withContext(Dispatchers.Main) { controller.ensureLoaded() }
    withTimeout(10_000) { controller.state.first { !it.loading && it.error != null } }
    withContext(Dispatchers.Main) { controller.ensureLoaded() }
    awaitRevision(controller, 1)
    assertEquals(2, reads.get())
    assertNull(controller.state.value.error)
  }

  @Test fun optionChangeDuringInitialReadQueuesCurrentRowsAndGenerationState() = fixture { repo, scope ->
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    val reads = AtomicInteger()
    val controller = ApplePackController(scope, repo, loadTargets = {
      if (reads.incrementAndGet() == 1) {
        entered.complete(Unit)
        release.await()
      }
      listOf(AppleAppTarget("test.loading.fixture", "Owned fixture", false))
    }, onGenerated = {})
    withContext(Dispatchers.Main) { controller.ensureLoaded() }
    withTimeout(10_000) { entered.await() }
    withContext(Dispatchers.Main) {
      controller.options(controller.state.value.options.copy(country = "cn"))
    }
    release.complete(Unit)
    val state = awaitRevision(controller, 2)
    assertEquals(2, reads.get())
    assertEquals("cn", state.options.country)
    assertEquals("test.loading.fixture", state.rows.single().target.packageName)
    assertTrue(state.pendingChanges)
  }

  @Test fun localeEntryReusesLabelsUntilLanguageChangesIncludingSwitchBack() = fixture { repo, scope ->
    val reads = AtomicInteger()
    val label = AtomicReference("English")
    val controller = ApplePackController(scope, repo, loadTargets = {
      reads.incrementAndGet()
      listOf(AppleAppTarget("test.loading.fixture", label.get(), false))
    }, onGenerated = {})
    withContext(Dispatchers.Main) { controller.ensureLoaded("en-US") }
    awaitRevision(controller, 1)
    withContext(Dispatchers.Main) {
      repeat(3) { controller.ensureLoaded("en-US") }
      assertEquals(1, reads.get())
      label.set("Chinese")
      repeat(3) { controller.ensureLoaded("zh-CN") }
    }
    assertEquals("Chinese", awaitRevision(controller, 2).rows.single().target.label)
    assertEquals(2, reads.get())
    withContext(Dispatchers.Main) {
      label.set("English")
      controller.ensureLoaded("en-US")
    }
    assertEquals("English", awaitRevision(controller, 3).rows.single().target.label)
    assertEquals(3, reads.get())
  }

  @Test fun localeChangeDuringLoadPublishesOnlyLatestLabelsWithOneFollowup() = fixture { repo, scope ->
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    val reads = AtomicInteger()
    val label = AtomicReference("English")
    val controller = ApplePackController(scope, repo, loadTargets = {
      val captured = label.get()
      if (reads.incrementAndGet() == 1) {
        entered.complete(Unit)
        release.await()
      }
      listOf(AppleAppTarget("test.loading.fixture", captured, false))
    }, onGenerated = {})
    withContext(Dispatchers.Main) { controller.ensureLoaded("en-US") }
    withTimeout(10_000) { entered.await() }
    withContext(Dispatchers.Main) {
      label.set("Chinese")
      repeat(3) { controller.ensureLoaded("zh-CN") }
    }
    release.complete(Unit)
    val state = awaitRevision(controller, 1)
    assertEquals(2, reads.get())
    assertEquals(1, state.previewRevision)
    assertEquals("Chinese", state.rows.single().target.label)
    withContext(Dispatchers.Main) {
      repeat(3) { controller.ensureLoaded("zh-CN") }
      assertFalse(controller.state.value.loading)
    }
    assertEquals(2, reads.get())
  }

  @Test fun bulkRowsWaitForWorkerWithoutBlockingMain() = fixture { repo, scope ->
    val worker = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    val release = CountDownLatch(1)
    val dispatched = CompletableDeferred<Unit>()
    val dispatcher = object : CoroutineDispatcher() {
      override fun dispatch(context: CoroutineContext, block: Runnable) {
        dispatched.complete(Unit)
        worker.dispatch(context, Runnable {
          check(release.await(10, TimeUnit.SECONDS))
          block.run()
        })
      }
    }
    try {
      val controller = ApplePackController(scope, repo, rowDispatcher = dispatcher,
        loadTargets = { listOf(AppleAppTarget("test.loading.fixture", "Owned fixture", false)) },
        onGenerated = {})
      withContext(Dispatchers.Main) { controller.ensureLoaded() }
      withTimeout(10_000) { dispatched.await() }
      withContext(Dispatchers.Main) { assertTrue(controller.state.value.loading) }
      release.countDown()
      val state = awaitRevision(controller, 1)
      assertEquals("test.loading.fixture", state.rows.single().target.packageName)
    } finally {
      release.countDown()
      worker.close()
    }
  }

  @Test fun directEntryAndTabSwitchesRetainIndependentBrowserQueries() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val backHost = Os4NavigationTestHost()
    val restoration = StateRestorationTester(rule)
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
            ApplePackDestination(model, ApplePackTab.MATCHED, onBack = { exits++ }, onOpenSearch = {})
          }
        }
      }
    }

    fun tab(value: ApplePackTab) = context.getString(value.label).let { label ->
      rule.onNode(isSelectable() and hasAnyAncestor(hasTestTag("icon-packs.apple.tabs")) and
        (hasContentDescription(label) or hasText(label)))
    }
    fun query(value: ApplePackTab) = rule.onNode(hasTestTag("apple.browser.query") and
      hasAnyAncestor(hasTestTag("icon-packs.${value.section}")))
    val matchedTabs = isSelectable() and hasAnyAncestor(hasTestTag("apple.matched.views"))
    fun matchedView(label: Int) = rule.onNode(matchedTabs and hasText(context.getString(label), substring = true))
    val emptyQuery = "keihome-no-matched-fixture-498d3"

    tab(ApplePackTab.MATCHED).assertIsSelected()
    matchedView(R.string.apple_filter_all).assertIsSelected()
    val views = rule.onNodeWithTag("apple.matched.views").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    assertTrue(views.bottom <= query(ApplePackTab.MATCHED).fetchSemanticsNode().boundsInRoot.top)
    matchedView(R.string.apple_filter_system).performClick().assertIsSelected()
    query(ApplePackTab.MATCHED).performTextInput(emptyQuery)
    val zeroCounts = listOf(R.string.apple_filter_all, R.string.apple_filter_system, R.string.browser_origin_user)
      .map { context.getString(R.string.browser_view_count, context.getString(it), 0) }
    rule.waitUntil(timeoutMillis = 5_000) {
      zeroCounts.all { rule.onAllNodes(matchedTabs and hasText(it)).fetchSemanticsNodes().size == 1 }
    }
    tab(ApplePackTab.MAPPINGS).performClick().assertIsSelected()
    query(ApplePackTab.MAPPINGS).performTextInput("settings")
    tab(ApplePackTab.GENERATE).performClick().assertIsSelected()
    val bar = rule.onNodeWithTag("icon-packs.apple.tabs").fetchSemanticsNode().boundsInRoot
    val action = rule.onNodeWithTag("apple.action").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    assertTrue(action.bottom <= bar.top)
    tab(ApplePackTab.MATCHED).performClick().assertIsSelected()
    query(ApplePackTab.MATCHED).assertTextContains(emptyQuery)
    matchedView(R.string.apple_filter_system).assertIsSelected()
    matchedView(R.string.browser_origin_user).performClick().assertIsSelected()
    query(ApplePackTab.MATCHED).assertTextContains(emptyQuery)
    tab(ApplePackTab.MAPPINGS).performClick().assertIsSelected()
    query(ApplePackTab.MAPPINGS).assertTextContains("settings")
    restoration.emulateSavedInstanceStateRestore()
    tab(ApplePackTab.MAPPINGS).assertIsSelected()
    query(ApplePackTab.MAPPINGS).assertTextContains("settings")
    tab(ApplePackTab.MATCHED).performClick()
    matchedView(R.string.browser_origin_user).assertIsSelected()
    tab(ApplePackTab.MAPPINGS).performClick()
    rule.onNodeWithTag("apple.selection-mode").performClick()
    val toolbar = rule.onNodeWithTag("apple.selection.toolbar").assertIsDisplayed()
    val restoredBar = rule.onNodeWithTag("icon-packs.apple.tabs").fetchSemanticsNode().boundsInRoot
    assertTrue(toolbar.fetchSemanticsNode().boundsInRoot.bottom <= restoredBar.top)
    rule.onNodeWithTag("apple.selection.done").assertIsDisplayed().performClick()
    toolbar.assertDoesNotExist()
    rule.onNodeWithContentDescription(context.getString(R.string.pack_back)).performClick()
    rule.runOnIdle { assertEquals(1, exits) }
  }

  private val mapped = AppleMappingRow(AppleAppTarget("test.mapped", "Mapped", false),
    AppleAppMatch("123456", "Apple app", "Publisher"), custom = false)
  private val excluded = AppleMappingRow(AppleAppTarget("test.excluded", "Excluded", false), null, custom = true)
  private val unmatched = AppleMappingRow(AppleAppTarget("test.unmatched", "Unmatched", false), null, custom = false)

  @Test fun selectAllAndClearKeepMatchAndExportTargetsSeparate() {
    val rows = listOf(mapped, excluded, unmatched)
    var chosen by mutableStateOf(emptyList<String>())
    var matched = emptySet<String>()
    var exported = emptySet<String>()
    rule.setContent {
      KeiHomeTheme {
        val selection = appleMappingSelection(rows, chosen, allowMatch = true, now = 0)
        AppleSelectionToolbar(selection, allowMatch = true, enabled = true, matchingEnabled = true,
          onSelectAll = { chosen = selection.selectable.toList() },
          onClear = { chosen = emptyList() }, onMatch = { matched = selection.match },
          onExport = { exported = selection.export.map { it.target.packageName }.toSet() },
          onDone = { chosen = emptyList() })
      }
    }
    rule.onNodeWithTag("apple.selection.match").assertIsNotEnabled()
    rule.onNodeWithTag("apple.selection.export").assertIsNotEnabled()
    rule.onNodeWithTag("apple.selection.all").performClick()
    rule.onNodeWithTag("apple.selection.all").assertIsNotEnabled()
    rule.onNodeWithTag("apple.selection.match").performClick()
    rule.onNodeWithTag("apple.selection.export").performClick()
    rule.runOnIdle {
      assertEquals(setOf("test.unmatched"), matched)
      assertEquals(setOf("test.mapped", "test.excluded"), exported)
    }
    rule.onNodeWithTag("apple.selection.none").performClick()
    rule.onNodeWithTag("apple.selection.match").assertIsNotEnabled()
    rule.onNodeWithTag("apple.selection.export").assertIsNotEnabled()
    rule.runOnIdle { assertTrue(chosen.isEmpty()) }
  }

  @Test fun matchedPreviewGalleryOffersExportWithoutAnUnsupportedMatchOrRemoveAction() {
    val selection = appleMappingSelection(listOf(mapped), listOf("test.mapped"), allowMatch = false, now = 0)
    var exported = false
    rule.setContent {
      KeiHomeTheme {
        AppleSelectionToolbar(selection, allowMatch = false, enabled = true, matchingEnabled = true,
          onSelectAll = {}, onClear = {}, onMatch = { error("Gallery must not expose auto-match") },
          onExport = { exported = true }, onDone = {})
      }
    }
    rule.onNodeWithTag("apple.selection.match").assertDoesNotExist()
    rule.onNodeWithTag("apple.selection.remove").assertDoesNotExist()
    rule.onNodeWithTag("apple.selection.export").assertIsEnabled().performClick()
    rule.runOnIdle { assertTrue(exported) }
  }

  @Test fun cooldownBlocksMatchingButKeepsExportAvailableAndBusySelectionCanAlwaysClose() {
    val rows = listOf(mapped, unmatched)
    val selection = appleMappingSelection(rows, rows.map { it.target.packageName }, allowMatch = true, now = 0)
    var enabled by mutableStateOf(true)
    var closed = false
    rule.setContent {
      KeiHomeTheme {
        AppleSelectionToolbar(selection, allowMatch = true, enabled = enabled, matchingEnabled = false,
          onSelectAll = {}, onClear = {}, onMatch = { error("Cooldown must block matching") },
          onExport = {}, onDone = { closed = true })
      }
    }
    rule.onNodeWithTag("apple.selection.match").assertIsNotEnabled()
    rule.onNodeWithTag("apple.selection.export").assertIsEnabled()
    rule.runOnIdle { enabled = false }
    rule.onNodeWithTag("apple.selection.export").assertIsNotEnabled()
    rule.onNodeWithTag("apple.selection.none").assertIsNotEnabled()
    rule.onNodeWithTag("apple.selection.done").assertIsEnabled().performClick()
    rule.runOnIdle { assertTrue(closed) }
  }
}
