package os.kei.hyper.home.ui.perfect

import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.perfect.PerfectIconCatalog
import os.kei.hyper.home.iconpack.perfect.PerfectIconOptions
import os.kei.hyper.home.iconpack.perfect.PerfectIconProgress
import os.kei.hyper.home.iconpack.perfect.PerfectIconRemote
import os.kei.hyper.home.iconpack.perfect.PerfectIconResult
import os.kei.hyper.home.ui.main.IconPackCardData

internal const val PERFECT_PACK_UI_STORAGE_ID = "perfect_icons_ui_v1"

internal enum class PerfectPackError {
  LOCAL, CATALOG, NETWORK, CHECK, STYLE_NEEDED, COOLDOWN, INSTALLED, GENERATE, IMPORT, EMPTY, CACHE, DELETE,
}

internal enum class PerfectSyncIssue { FAILED, INTERRUPTED, CORRUPT }

internal data class PerfectPackPreviewState(
  val options: PerfectIconOptions? = null,
  val sourceHash: String? = null,
  val pack: IconPackDescriptor? = null,
  val loading: Boolean = false,
  val failed: Boolean = false,
)

internal data class PerfectPackState(
  val options: PerfectIconOptions = PerfectIconOptions(),
  val catalog: PerfectIconCatalog? = null,
  val remote: PerfectIconRemote? = null,
  val loading: Boolean = false,
  val checking: Boolean = false,
  val refreshing: Boolean = false,
  val syncingStyles: Set<String> = emptySet(),
  val syncStartedAtElapsedMillis: Long = 0,
  val generating: Boolean = false,
  val clearingCache: Boolean = false,
  val deletingResources: Boolean = false,
  val previewLoading: Boolean = false,
  val progress: PerfectIconProgress? = null,
  val cacheBytes: Long = 0,
  val resourceBytes: Long = 0,
  val retryAtMillis: Long = 0,
  val error: PerfectPackError? = null,
  val result: PerfectIconResult? = null,
  val generatedOptions: PerfectIconOptions? = null,
  val pack: IconPackCardData? = null,
  val syncIssue: PerfectSyncIssue? = null,
  val syncIssueAtMillis: Long = 0,
  val lastSuccessfulSyncAtMillis: Long = 0,
  val customStaticIds: List<String> = emptyList(),
  val customStaticRevision: Long = 0,
) {
  val busy: Boolean get() = loading || checking || refreshing || generating || clearingCache ||
    deletingResources || previewLoading
  val selectedStyle: String get() = options.style.ifEmpty { "default" }
  val ready: Boolean get() = catalog?.downloadedStyles?.any {
    it.ifEmpty { "default" } == selectedStyle
  } == true
  val canGenerate: Boolean get() = ready || customStaticIds.isNotEmpty()
  val updateAvailable: Boolean get() = remote?.let { latest ->
    catalog?.let { it.revision != latest.revision }
  } == true
}
