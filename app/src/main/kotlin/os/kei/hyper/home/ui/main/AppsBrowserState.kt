package os.kei.hyper.home.ui.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext

internal class AppsBrowserUi(
  val query: String,
  val onQueryChange: (String) -> Unit,
  val origin: Int,
  val display: AppsBrowserDisplay,
  val search: LocalSearchStatus = LocalSearchStatus(),
  val scan: AppsUiState = AppsUiState(),
  val source: IconBrowserSource? = null,
) {
  val visibleRows get() = display.originRows[origin.coerceIn(0, 2)]
}

private class AppsRefreshContent {
  var display: AppsBrowserDisplay? = null
  var pending = false
}

@Composable
internal fun rememberAppsRefreshContent(browser: AppsBrowserUi, busy: Boolean): AppsBrowserUi {
  val retained = remember(browser.query) { AppsRefreshContent() }
  val display = if ((busy || retained.pending) && browser.display.loading) {
    retained.display ?: browser.display
  } else browser.display
  // A committed holder avoids snapshot writes for the display object recreated each composition.
  SideEffect {
    if (!browser.display.loading) retained.display = browser.display
    retained.pending = busy || (retained.pending && browser.display.loading)
  }
  return AppsBrowserUi(browser.query, browser.onQueryChange, browser.origin, display,
    browser.search, browser.scan, browser.source)
}

@Composable
internal fun rememberAppsBrowserState(model: HomeViewModel, enabled: Boolean): AppsBrowserUi {
  var started by remember { mutableStateOf(false) }
  LaunchedEffect(enabled) { if (enabled) started = true }
  val appsFlow = remember(model, started) {
    if (started) model.apps else flowOf(AppsUiState())
  }
  val scan by appsFlow.collectAsStateWithLifecycle(initialValue = AppsUiState())
  val sourceFlow = remember(model, started) {
    if (started) model.browserSource else flowOf<IconBrowserSource?>(null)
  }
  val source by sourceFlow.collectAsStateWithLifecycle(initialValue = null)
  val optionsFlow = remember(model, started) {
    if (started) model.browserOptions else flowOf(model.browserOptions.value)
  }
  val options by optionsFlow.collectAsStateWithLifecycle(initialValue = model.browserOptions.value)
  var query by rememberSaveable { mutableStateOf("") }
  val capabilities = scan.capabilities
  val currentSource = source
  val currentQuery = query
  val dataset = remember(SnapshotIdentity(capabilities), SnapshotIdentity(currentSource)) { Any() }
  // Build and sort once for all three views. Origin changes only select a partition.
  val projectionOptions = options.copy(origin = 0)
  val rowsRequest = remember(dataset, projectionOptions) { Any() }
  val rows by produceState<Pair<Any, List<IconBrowserRow>>?>(null, rowsRequest, started) {
    val input = capabilities?.takeIf { started } ?: return@produceState
    val projected = withContext(Dispatchers.Default) {
      browserRows(input, currentSource, projectionOptions, "")
    }
    currentCoroutineContext().ensureActive()
    value = rowsRequest to projected
  }
  val readyRows = rows?.takeIf { it.first === rowsRequest }?.second
  val result = rememberLocalSearch(dataset, currentQuery, rowsRequest, readyRows != null) { request ->
    computeAppsBrowserMatches(request, checkNotNull(readyRows), request.query, rowsRequest, dataset)
  }
  return AppsBrowserUi(query, { query = it }, options.origin,
    AppsBrowserDisplay(result.request, result.value, rowsRequest, dataset),
    result.status, scan, currentSource)
}
