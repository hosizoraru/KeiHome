package os.kei.hyper.home.ui.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import os.kei.hyper.home.data.InstalledIconCapability
import os.kei.hyper.home.data.MonetPaletteSnapshot
import os.kei.hyper.home.data.MonetSchemes

internal data class AppsOverviewStats(
  val coveredCount: Int,
  val nightCount: Int,
  val monetCount: Int,
  val originalCount: Int,
)

internal class AppsInspectionUi(
  val row: IconBrowserRow?,
  val show: Boolean,
  val open: (IconBrowserRow) -> Unit,
  val dismiss: () -> Unit,
  val dismissFinished: () -> Unit,
)

@Composable
internal fun rememberAppsInspectionState(sourceRevision: String?, display: AppsBrowserDisplay): AppsInspectionUi {
  // Reset when the active source changes, before a new source can be paired with the old selection.
  var selectedKey by rememberSaveable(sourceRevision) { mutableStateOf<String?>(null) }
  var show by rememberSaveable(sourceRevision) { mutableStateOf(false) }
  val rows = display.rows
  val focused = remember(selectedKey, SnapshotIdentity(rows)) {
    selectedKey?.let { key -> rows.firstOrNull { it.key == key } }
  }
  LaunchedEffect(selectedKey, focused, display.loading) {
    if (selectedKey != null && focused == null && !display.loading) {
      selectedKey = null
      show = false
    }
  }
  return AppsInspectionUi(
    focused,
    show && focused != null,
    open = {
      if (display.hasSnapshot) {
        selectedKey = it.key
        show = true
      }
    },
    dismiss = { show = false },
    dismissFinished = { if (!show) selectedKey = null },
  )
}

internal data class AppsBrowserResult(
  val request: Any,
  val rows: List<IconBrowserRow>,
  val total: Int,
  val rowsRequest: Any = request,
  val dataset: Any = rowsRequest,
  val originRows: List<List<IconBrowserRow>> = listOf(
    rows,
    rows.filter { it.installed && !it.app.systemApp },
    rows.filter { it.installed && it.app.systemApp },
  ),
)

internal suspend fun computeAppsBrowserMatches(
  request: Any,
  rows: List<IconBrowserRow>,
  query: String,
  rowsRequest: Any = request,
  dataset: Any = rowsRequest,
): AppsBrowserResult {
  val context = currentCoroutineContext()
  val matches = rows.filter {
    context.ensureActive()
    it.app.matchesQuery(query)
  }
  context.ensureActive()
  return AppsBrowserResult(request, matches, rows.size, rowsRequest, dataset)
}

/** Retain pending filters only within the same application inventory and icon source. */
internal class AppsBrowserDisplay(
  request: Any,
  result: AppsBrowserResult?,
  rowsRequest: Any = request,
  dataset: Any = rowsRequest,
) {
  private val current = result?.takeIf { it.request === request && it.rowsRequest === rowsRequest && it.dataset === dataset }
  private val usable = current ?: result?.takeIf { it.dataset === dataset }
  val loading get() = current == null
  val hasSnapshot get() = usable != null
  val rebuilding = current == null && result?.rowsRequest !== rowsRequest
  val rows get() = usable?.rows.orEmpty()
  val total get() = usable?.total ?: 0
  val showEmpty get() = current != null && current.rows.isEmpty()
  val originRows = usable?.originRows ?: listOf(emptyList(), emptyList(), emptyList())
  val counts = usable?.originRows?.map { it.size }
}

internal data class IconPreviewColors(
  val lightBackground: Int,
  val lightForeground: Int,
  val darkBackground: Int,
  val darkForeground: Int,
)

internal fun previewColors(snapshot: MonetPaletteSnapshot?): IconPreviewColors? {
  val palette = snapshot?.families?.flatMap { family ->
    family.colors.mapNotNull { color -> color.tone?.let { "${family.name}$it" to color.value } }
  }?.toMap()?.takeIf { it.isNotEmpty() } ?: return null
  val choice = snapshot.customization?.takeIf { snapshot.customizationActive }
  val light = MonetSchemes.iconRoles(palette, dark = false, choice = choice) ?: return null
  val dark = MonetSchemes.iconRoles(palette, dark = true, choice = choice) ?: return null
  return IconPreviewColors(light.background, light.foreground, dark.background, dark.foreground)
}

internal fun InstalledIconCapability.matchesQuery(query: String): Boolean = query.trim().let {
  it.isEmpty() || label.contains(it, ignoreCase = true) || packageName.contains(it, ignoreCase = true)
}
