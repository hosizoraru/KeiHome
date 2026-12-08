package os.kei.hyper.home.status

internal enum class AutoApplyNavigationStatus { LAUNCH, EXPIRED, ALREADY_HANDLED }

/** One logical App-owned receipt. Never shared with an injected process through MMKV. */
internal data class IconImportLocalState(
  val associations: Map<String, String> = emptyMap(),
  val sources: Map<String, String> = emptyMap(),
  val pendingToken: String? = null,
  val pendingSource: String? = null,
  val result: NativeIconImportReport? = null,
  val navigated: Set<String> = emptySet(),
  val request: IconPackImportRequest? = null,
  val componentPalette: Map<String, Boolean> = emptyMap(),
  val abandoned: Set<String> = emptySet(),
  val autoApplyAnchorAt: Long? = null,
) {
  val allSources: Map<String, String> get() = associations.entries.associate { it.value to it.key } + sources

  fun begin(request: IconPackImportRequest) = copy(
    pendingToken = request.token,
    pendingSource = request.sourceId,
    result = null,
    request = request,
    autoApplyAnchorAt = null,
  )

  fun accept(report: NativeIconImportReport): IconImportMutation {
    if ((pendingToken == report.token && pendingSource != report.sourceId) ||
      (result?.token == report.token && result.sourceId != report.sourceId)) {
      return IconImportMutation(this, publish = false, complete = false, accepted = false)
    }
    if (report.token in abandoned) {
      val history = if (report.imported && report.localId !in allSources) {
        allSources + (requireNotNull(report.localId) to report.sourceId)
      } else sources
      val existingOwner = allSources[report.localId]
      val forward = if (report.imported && report.sourceId !in associations &&
        (existingOwner == null || existingOwner == report.sourceId)
      ) {
        associations + (report.sourceId to requireNotNull(report.localId))
      } else associations
      return IconImportMutation(
        copy(associations = forward, sources = history, navigated = navigated + report.token),
        publish = false,
        complete = false,
        accepted = true,
      )
    }
    val current = pendingToken == report.token && pendingSource == report.sourceId
    val repeated = pendingToken == null && result?.token == report.token && result.sourceId == report.sourceId
    val bootstrap = pendingToken == null && result == null && !report.pending
    val regressive = result?.token == report.token && !result.pending && report.pending
    val alreadyNavigatedReplay = repeated && report.token in navigated &&
      result.imported && report.imported && result.convertedReady == report.convertedReady
    val publish = (current || repeated || bootstrap) && !regressive && !alreadyNavigatedReplay
    val history = if (report.imported) {
      val retained = associations.entries.associate { it.value to it.key } + sources
      if (publish || report.localId !in retained) retained + (requireNotNull(report.localId) to report.sourceId) else retained
    } else sources
    val existingOwner = allSources[report.localId]
    val forward = if (report.imported && (publish || (report.sourceId !in associations &&
        (existingOwner == null || existingOwner == report.sourceId))))
      associations + (report.sourceId to requireNotNull(report.localId)) else associations
    val complete = current && publish && !report.pending
    val nextAnchor = when {
      complete && report.imported && report.autoApplyToken != null -> request?.startedAt
      complete -> null
      else -> autoApplyAnchorAt
    }
    return IconImportMutation(copy(associations = forward, sources = history,
      pendingToken = if (complete) null else pendingToken,
      pendingSource = if (complete) null else pendingSource,
      request = if (complete) null else request,
      componentPalette = if (current && publish && report.imported && request?.preparedPalette != null)
        componentPalette + (requireNotNull(report.localId) to request.preparedPalette) else componentPalette,
      result = if (publish) report else result,
      autoApplyAnchorAt = nextAnchor), publish, complete)
  }

  /** Abandon waiting on a stalled local pending import without triggering zombie reports if it later finishes. */
  fun abandonPending(): IconImportLocalState {
    val token = pendingToken ?: return this
    val nextAbandoned = (abandoned.filterNot { it == token } + token).takeLast(MAX_ABANDONED_TOKENS).toSet()
    val clearedResult = result?.takeUnless { it.token == token || it.pending }
    return copy(
      pendingToken = null,
      pendingSource = null,
      request = null,
      result = clearedResult,
      navigated = navigated + token,
      abandoned = nextAbandoned,
      autoApplyAnchorAt = if (clearedResult == null) null else autoApplyAnchorAt,
    )
  }

  /** A saved pending operation always offers reconciliation, including after cancellation or
   * when persisting an uncertainty message failed. This is presentation, never a success ACK. */
  fun presentationResult(userId: Int): NativeIconImportReport? =
    if (pendingToken != null && pendingSource != null && result == null)
      NativeIconImportReport(pendingToken, userId, pendingSource, "UNCERTAIN") else result

  fun consumeNavigationDecision(
    report: NativeIconImportReport,
    nowElapsedMillis: Long,
    ticketTtlMillis: Long = DEFAULT_AUTO_APPLY_TTL_MS,
  ): Pair<IconImportLocalState, AutoApplyNavigationStatus> {
    val token = report.autoApplyToken ?: return this to AutoApplyNavigationStatus.ALREADY_HANDLED
    if (!report.imported || token != report.token || token in navigated ||
      result?.token != token || result.sourceId != report.sourceId || result.localId != report.localId ||
      result.autoApplyToken != token || pendingToken != null) {
      return this to AutoApplyNavigationStatus.ALREADY_HANDLED
    }
    val anchor = autoApplyAnchorAt
    if (anchor != null && (nowElapsedMillis < anchor || nowElapsedMillis - anchor > ticketTtlMillis)) {
      return copy(navigated = navigated + token) to AutoApplyNavigationStatus.EXPIRED
    }
    return copy(navigated = navigated + token) to AutoApplyNavigationStatus.LAUNCH
  }

  fun markNavigationHandled(report: NativeIconImportReport): IconImportLocalState? {
    val token = report.autoApplyToken ?: return null
    if (!report.imported || token != report.token || token in navigated ||
      result?.token != token || result.sourceId != report.sourceId || result.localId != report.localId ||
      pendingToken != null) return null
    return copy(navigated = navigated + token)
  }

  fun consumeNavigation(report: NativeIconImportReport): IconImportLocalState? {
    val (next, decision) = consumeNavigationDecision(report, autoApplyAnchorAt ?: 0L)
    return next.takeIf { decision == AutoApplyNavigationStatus.LAUNCH }
  }

  private companion object {
    const val MAX_ABANDONED_TOKENS = 32
    const val DEFAULT_AUTO_APPLY_TTL_MS = 580_000L
  }
}

internal data class IconImportMutation(val state: IconImportLocalState, val publish: Boolean, val complete: Boolean,
  val accepted: Boolean = true)
