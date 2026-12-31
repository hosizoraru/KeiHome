package os.kei.hyper.home.status

import androidx.compose.runtime.Immutable
import java.util.Base64
import os.kei.hyper.home.data.DockGlassOptions
import os.kei.hyper.home.data.DrawerBackgroundOptions
import os.kei.hyper.home.data.MamlHdScaleOptions
import os.kei.hyper.home.data.PadDockOptions
import os.kei.hyper.home.data.SmallFolderScaleOptions

@Immutable
internal data class IconRefreshReceipt(val callbacks: Int, val completedAtMillis: Long)

internal enum class NativeRuntimeState { READY, UNAVAILABLE, INACTIVE_USER }

internal object LauncherRuntimeCapabilities {
  const val MONET = 1
  const val THEME_MATERIALS = 2
  const val LABELS = 4
  const val DOCK = 8
  const val GLASS = 16
  const val DOCK_LAYOUT = 32
  const val GLASS_PAIR = 64
  const val DOCK_HORIZONTAL_PADDING = 128
  const val WALLPAPER_RECONNECT = 256
  const val ICON_DIMMING = 512
  const val MAML_ZIP_SHARE = 1024
  const val MAML_ZIP_RELEASE = 2048
  const val BG_THREAD_PRIORITY = 4096
  const val FOLDER_BLUR = 131072
  const val DRAWER_BLUR = 262144
  const val DRAWER_IDLE = 524288
  const val CAROUSEL_IDLE = 1048576
  const val PERSISTENT_CHANNEL = 8192
  const val RECENTS_WHITE_BACKING = 16384
  const val LABEL_BADGE_DIMMING = 32768
  const val APPEARANCE = 65536
  const val INDEPENDENT_TITLES = 1 shl 21
  const val PAD_DOCK = 1 shl 22
  const val PAD_DOCK_ACTIVE = 1 shl 23
  const val PAD_DOCK_FLOATING = 1 shl 24
  const val PAD_DOCK_FLOATING_ACTIVE = 1 shl 25
  const val PAD_RECENTS = 1 shl 26
  const val SMALL_FOLDER_SCALE = 1 shl 27
  const val DRAWER_BACKGROUND = 1 shl 28
  const val MAML_HD_SCALE = 1 shl 29
  const val SEARCH_CAPSULE = 1 shl 30
  const val MAML_TICKER_IDLE = 1 shl 31
  const val KNOWN = -1

  fun validAppearance(options: Int): Boolean =
    options in 0..255 && options and 3 != 3 && options and 48 != 48

  fun supportedAppearance(options: Int, capabilities: Int): Int = when {
    capabilities and INDEPENDENT_TITLES != 0 -> options
    capabilities and APPEARANCE != 0 -> options and 15
    else -> 0
  }

  fun isValid(bits: Int): Boolean =
    (bits and PAD_DOCK_ACTIVE == 0 || bits and PAD_DOCK != 0) &&
    (bits and PAD_DOCK_FLOATING == 0 || bits and PAD_DOCK != 0) &&
    (bits and PAD_DOCK_FLOATING_ACTIVE == 0 ||
      bits and (PAD_DOCK_FLOATING or PAD_DOCK_ACTIVE) == (PAD_DOCK_FLOATING or PAD_DOCK_ACTIVE)) &&
    (bits and INDEPENDENT_TITLES == 0 || bits and APPEARANCE != 0) &&
    (bits and APPEARANCE == 0 || bits and LABELS != 0) && (bits and GLASS_PAIR == 0 || bits and GLASS != 0) &&
    (bits and DOCK_HORIZONTAL_PADDING == 0 || bits and (DOCK or DOCK_LAYOUT) == (DOCK or DOCK_LAYOUT))
}

internal object NativeRuntimeDiagnostic {
  // Preserve the wire diagnostic so older resident payload reports remain recognizable.
  const val MONET_CAPABILITY_UNAVAILABLE = "native Monet capability unavailable"
}

internal data class RuntimeStatusRequest(
  val id: String, val userId: Int, val startedAtElapsed: Long, val includeIconTheme: Boolean = false,
  val desktopAction: DesktopAppearanceAction? = null,
  val progressive: Boolean = false,
) {
  fun isPending(now: Long) = pendingWithin(now, REQUEST_LIFETIME_MS)
  fun isEnrichmentPending(now: Long) = pendingWithin(now, ENRICHMENT_LIFETIME_MS)

  private fun pendingWithin(now: Long, lifetime: Long) = id.isNotBlank() && userId >= 0 &&
    startedAtElapsed >= 0 && now >= startedAtElapsed && now - startedAtElapsed <= lifetime

  companion object {
    const val REQUEST_LIFETIME_MS = 10_000L
    const val ENRICHMENT_LIFETIME_MS = 20_000L
  }
}

/** A nonce-bound observation of the resident native endpoint, not a pixel/rendering receipt. */
@Immutable
internal data class RuntimeStatusReport(
  val requestId: String,
  val userId: Int,
  val moduleVersion: Long,
  val checkedAtElapsed: Long,
  val nativeState: NativeRuntimeState,
  val launcherPid: Int? = null,
  val launcherStartTicks: Long? = null,
  val refresh: IconRefreshReceipt? = null,
  val detail: String? = null,
  val iconTheme: SystemIconThemeReport? = null,
  val launcherLabelMode: Int? = null,
  val launcherAppearance: Int? = null,
  val dockGlassEnabled: Boolean? = null,
  val dockGlassPid: Int? = null,
  val dockGlassStartTicks: Long? = null,
  val dockGlassCornerStyle: Int? = null, // Raw command-8 options; low 3 bits are the corner style.
  val launcherGlassAvailable: Boolean = false,
  val launcherGlassStyle: Int? = null,
  val launcherCapabilities: Int? = null,
  val launcherSearchGlassStyle: Int? = null,
  val launcherIconDimmingActive: Boolean? = null,
  val launcherIconDimmingBrightness: Int? = null,
  val launcherMamlZipShareEnabled: Boolean? = null,
  val launcherMamlZipReleaseEnabled: Boolean? = null,
  val launcherBgThreadPriorityEnabled: Boolean? = null,
  val launcherFolderBlurEnabled: Boolean? = null,
  val launcherDrawerBlurEnabled: Boolean? = null,
  val launcherDrawerIdleEnabled: Boolean? = null,
  val launcherCarouselIdleEnabled: Boolean? = null,
  val launcherLabelBadgeDimmingActive: Boolean? = null,
  val launcherPadDockOptions: Int? = null,
  val launcherPadRecentsEnabled: Boolean? = null,
  val launcherSmallFolderScalePct: Int? = null,
  val launcherDrawerBgOptions: Int? = null,
  val launcherMamlHdScaleMode: Int? = null,
  val launcherSearchCapsuleEnabled: Boolean? = null,
  val launcherPadDockTriggerZone: Int? = null,
  val launcherMamlTickerIdleEnabled: Boolean? = null,
  // Sent alongside the versioned report so older apps can still decode the core status.
  val retirement: RetirementSnapshot? = null,
) {
  fun supportsLauncherCapability(capability: Int): Boolean? =
    launcherCapabilities?.takeIf {
      LauncherRuntimeCapabilities.isValid(it) && launcherPid != null && launcherPid > 0 &&
        launcherStartTicks != null && launcherStartTicks > 0 && nativeState != NativeRuntimeState.INACTIVE_USER
    }?.let { it and capability == capability }

  val hasMissingMonetCapability: Boolean
    get() = nativeState == NativeRuntimeState.UNAVAILABLE &&
      detail == NativeRuntimeDiagnostic.MONET_CAPABILITY_UNAVAILABLE

  fun acknowledgesDockGlass(choice: os.kei.hyper.home.data.DockGlassChoice?): Boolean =
    choice != null && dockGlassEnabled == choice.enabled && dockGlassCornerStyle == choice.options &&
      dockGlassPid != null && dockGlassStartTicks != null

  fun acknowledgesLauncherGlass(style: os.kei.hyper.home.data.LauncherGlassStyle?): Boolean =
    style != null && launcherGlassAvailable && nativeState != NativeRuntimeState.INACTIVE_USER &&
      launcherGlassStyle == style.nativeValue

  fun acknowledgesSearchGlass(choice: os.kei.hyper.home.data.LauncherGlassChoice?): Boolean =
    choice != null && launcherGlassAvailable && nativeState != NativeRuntimeState.INACTIVE_USER &&
      supportsLauncherCapability(LauncherRuntimeCapabilities.GLASS_PAIR) == true &&
      launcherSearchGlassStyle == choice.resolvedSearch.nativeValue &&
      (choice.search != os.kei.hyper.home.data.SearchGlassStyle.FOLLOW_DOCK ||
        launcherGlassStyle == choice.dock.nativeValue)

  fun acknowledgesIconDimming(active: Boolean, brightnessByte: Int): Boolean =
    supportsLauncherCapability(LauncherRuntimeCapabilities.ICON_DIMMING) == true &&
      launcherIconDimmingActive == active &&
      (!active || launcherIconDimmingBrightness == brightnessByte)

  fun acknowledgesMamlZipShare(enabled: Boolean?): Boolean =
    enabled != null &&
      supportsLauncherCapability(LauncherRuntimeCapabilities.MAML_ZIP_SHARE) == true &&
      launcherMamlZipShareEnabled == enabled

  fun acknowledgesMamlZipRelease(enabled: Boolean?): Boolean =
    enabled != null &&
      supportsLauncherCapability(LauncherRuntimeCapabilities.MAML_ZIP_RELEASE) == true &&
      launcherMamlZipReleaseEnabled == enabled

  fun acknowledgesBgThreadPriority(enabled: Boolean?): Boolean =
    enabled != null &&
      supportsLauncherCapability(LauncherRuntimeCapabilities.BG_THREAD_PRIORITY) == true &&
      launcherBgThreadPriorityEnabled == enabled

  fun acknowledgesFolderBlur(enabled: Boolean?): Boolean =
    enabled != null &&
      supportsLauncherCapability(LauncherRuntimeCapabilities.FOLDER_BLUR) == true &&
      launcherFolderBlurEnabled == enabled

  fun acknowledgesDrawerBlur(enabled: Boolean?): Boolean =
    enabled != null &&
      supportsLauncherCapability(LauncherRuntimeCapabilities.DRAWER_BLUR) == true &&
      launcherDrawerBlurEnabled == enabled
  fun acknowledgesDrawerIdle(enabled: Boolean?): Boolean =
    enabled != null &&
      supportsLauncherCapability(LauncherRuntimeCapabilities.DRAWER_IDLE) == true &&
      launcherDrawerIdleEnabled == enabled
  fun acknowledgesCarouselIdle(enabled: Boolean?): Boolean =
    enabled != null &&
      supportsLauncherCapability(LauncherRuntimeCapabilities.CAROUSEL_IDLE) == true &&
      launcherCarouselIdleEnabled == enabled

  fun acknowledgesMamlTickerIdle(enabled: Boolean?): Boolean =
    enabled != null &&
      supportsLauncherCapability(LauncherRuntimeCapabilities.MAML_TICKER_IDLE) == true &&
      launcherMamlTickerIdleEnabled == enabled

  private fun expectedPadDockOptions(saved: os.kei.hyper.home.data.PadDockChoice): Int =
    if (supportsLauncherCapability(LauncherRuntimeCapabilities.PAD_DOCK_FLOATING) == true) {
      saved.options
    } else saved.options and PadDockOptions.FLOATING_BIT.inv()

  fun acknowledgesPadDock(saved: os.kei.hyper.home.data.PadDockChoice?, isTabletDevice: Boolean = false): Boolean {
    if (saved == null || launcherPadDockOptions == null ||
      supportsLauncherCapability(LauncherRuntimeCapabilities.PAD_DOCK) != true) return false
    if (isTabletDevice) return PadDockOptions.recentCount(launcherPadDockOptions) == saved.recentCount
    return launcherPadDockOptions == expectedPadDockOptions(saved) &&
      (launcherPadDockTriggerZone ?: 0) == PadDockOptions.effectiveTriggerZone(saved)
  }

  /**
   * An older resident launcher may omit the trigger zone, strip the empty-Dock
   * fallback, or also clamp the recent count to three.
   */
  fun acknowledgesLegacyClampedPadDock(saved: os.kei.hyper.home.data.PadDockChoice?): Boolean {
    if (saved == null || launcherPadDockOptions == null ||
      supportsLauncherCapability(LauncherRuntimeCapabilities.PAD_DOCK) != true) return false
    val expected = expectedPadDockOptions(saved)
    if (launcherPadDockOptions == expected) {
      return PadDockOptions.effectiveTriggerZone(saved) != 0 && (launcherPadDockTriggerZone ?: 0) == 0
    }
    return launcherPadDockOptions == PadDockOptions.stripEmptyFallback(expected) ||
      launcherPadDockOptions == PadDockOptions.clampLegacy12Bit(expected)
  }

  fun isPadDockBootActive(): Boolean? =
    if (supportsLauncherCapability(LauncherRuntimeCapabilities.PAD_DOCK) == true) {
      supportsLauncherCapability(LauncherRuntimeCapabilities.PAD_DOCK_ACTIVE) == true
    } else null

  fun isPadDockFloatingBootActive(): Boolean? =
    if (supportsLauncherCapability(LauncherRuntimeCapabilities.PAD_DOCK_FLOATING) == true) {
      supportsLauncherCapability(LauncherRuntimeCapabilities.PAD_DOCK_FLOATING_ACTIVE) == true
    } else null

  fun acknowledgesPadRecents(choice: os.kei.hyper.home.data.PadRecentsChoice?): Boolean =
    choice != null &&
      supportsLauncherCapability(LauncherRuntimeCapabilities.PAD_RECENTS) == true &&
      launcherPadRecentsEnabled == choice.enabled

  fun acknowledgesSmallFolderScale(choice: os.kei.hyper.home.data.SmallFolderScaleChoice?): Boolean =
    choice != null &&
      supportsLauncherCapability(LauncherRuntimeCapabilities.SMALL_FOLDER_SCALE) == true &&
      launcherSmallFolderScalePct == choice.scalePercent

  fun acknowledgesDrawerBackground(choice: os.kei.hyper.home.data.DrawerBackgroundChoice?): Boolean =
    choice != null &&
      supportsLauncherCapability(LauncherRuntimeCapabilities.DRAWER_BACKGROUND) == true &&
      launcherDrawerBgOptions == choice.options

  fun acknowledgesMamlHdScale(choice: os.kei.hyper.home.data.MamlHdScaleChoice?): Boolean =
    choice != null &&
      supportsLauncherCapability(LauncherRuntimeCapabilities.MAML_HD_SCALE) == true &&
      launcherMamlHdScaleMode == choice.wireValue

  fun acknowledgesSearchCapsule(choice: os.kei.hyper.home.data.SearchCapsuleChoice?): Boolean =
    choice != null &&
      supportsLauncherCapability(LauncherRuntimeCapabilities.SEARCH_CAPSULE) == true &&
      launcherSearchCapsuleEnabled == choice.nativeEnabled

  fun isFresh(now: Long): Boolean = now >= checkedAtElapsed && now - checkedAtElapsed <= FRESHNESS_MS

  fun matches(request: RuntimeStatusRequest, now: Long): Boolean = request.isPending(now) && requestId == request.id &&
    userId == request.userId && checkedAtElapsed >= request.startedAtElapsed && isFresh(now)

  // Schema 11 has 26 pipe-delimited fields; schemas 1..10 retain their field positions.
  // [23] MAML shared ZIP ACK (-1/0/1); [24] MAML deferred release ACK (-1/0/1);
  // [25] Background thread priority governance ACK (-1/0/1).
  private val hasBlurAck get() = launcherFolderBlurEnabled != null || launcherDrawerBlurEnabled != null

  // Append only the fields supported by this launcher. A carousel receipt
  // can be present without a drawer receipt, represented by -1 in field 30.
  private val schema get() = when {
    launcherMamlTickerIdleEnabled != null -> 24
    launcherPadDockTriggerZone != null -> 23
    launcherSearchCapsuleEnabled != null -> 22
    launcherMamlHdScaleMode != null -> 21
    launcherDrawerBgOptions != null -> 20
    launcherSmallFolderScalePct != null -> 19
    launcherPadRecentsEnabled != null -> 18
    launcherPadDockOptions != null -> 17
    launcherCarouselIdleEnabled != null -> 16
    launcherDrawerIdleEnabled != null -> 15
    hasBlurAck -> 14
    launcherAppearance != null -> 13
    else -> 12
  }

  fun encode(): String = listOf(
    schema, requestId, userId, moduleVersion, checkedAtElapsed, nativeState.name,
    launcherPid ?: 0, launcherStartTicks ?: 0, refresh?.callbacks ?: -1,
    refresh?.completedAtMillis ?: 0,
    Base64.getEncoder().encodeToString(detail.orEmpty().take(400).toByteArray(Charsets.UTF_8)),
    iconTheme?.encode().orEmpty(),
    launcherLabelMode ?: -1,
    dockGlassEnabled?.let { if (it) 1 else 0 } ?: -1,
    dockGlassPid ?: 0, dockGlassStartTicks ?: 0, dockGlassCornerStyle ?: -1,
    if (launcherGlassAvailable) 1 else 0, launcherGlassStyle ?: -1,
    // Reserve the literal -1 for absence, including when every capability is set.
    launcherCapabilities?.toUInt()?.toString() ?: "-1",
    launcherSearchGlassStyle ?: -1,
    launcherIconDimmingActive?.let { if (it) 1 else 0 } ?: -1,
    launcherIconDimmingBrightness ?: -1,
    launcherMamlZipShareEnabled?.let { if (it) 1 else 0 } ?: -1,
    launcherMamlZipReleaseEnabled?.let { if (it) 1 else 0 } ?: -1,
    launcherBgThreadPriorityEnabled?.let { if (it) 1 else 0 } ?: -1,
    launcherLabelBadgeDimmingActive?.let { if (it) 1 else 0 } ?: -1,
  ).joinToString("|") + buildString {
    if (schema >= 13) append('|').append(launcherAppearance ?: -1)
    if (schema >= 14) {
      append('|').append(launcherFolderBlurEnabled?.compareTo(false) ?: -1)
      append('|').append(launcherDrawerBlurEnabled?.compareTo(false) ?: -1)
    }
    if (schema >= 15) append('|').append(launcherDrawerIdleEnabled?.compareTo(false) ?: -1)
    if (schema >= 16) append('|').append(launcherCarouselIdleEnabled?.compareTo(false) ?: -1)
    if (schema >= 17) append('|').append(launcherPadDockOptions ?: -1)
    if (schema >= 18) append('|').append(launcherPadRecentsEnabled?.compareTo(false) ?: -1)
    if (schema >= 19) append('|').append(launcherSmallFolderScalePct ?: -1)
    if (schema >= 20) append('|').append(launcherDrawerBgOptions ?: -1)
    if (schema >= 21) append('|').append(launcherMamlHdScaleMode ?: -1)
    if (schema >= 22) append('|').append(launcherSearchCapsuleEnabled?.compareTo(false) ?: -1)
    if (schema >= 23) append('|').append(launcherPadDockTriggerZone ?: -1)
    if (schema >= 24) append('|').append(launcherMamlTickerIdleEnabled?.compareTo(false))
  }

  companion object {
    const val FRESHNESS_MS = 30_000L

    fun decode(raw: String?): RuntimeStatusReport? = try {
      val fields = raw?.split('|')
      if (fields == null || !((fields.size == 11 && fields[0] == "1") ||
          (fields.size == 12 && fields[0] == "2") || (fields.size == 13 && fields[0] == "3") ||
          (fields.size == 16 && fields[0] == "4") || (fields.size == 17 && fields[0] == "5") ||
          (fields.size == 19 && fields[0] == "6") || (fields.size == 20 && fields[0] == "7") ||
          (fields.size == 21 && fields[0] == "8") || (fields.size == 23 && fields[0] == "9") ||
          (fields.size == 25 && fields[0] == "10") || (fields.size == 26 && fields[0] == "11") ||
          (fields.size == 27 && fields[0] == "12") || (fields.size == 28 && fields[0] == "13") ||
          (((fields.size == 30 && fields[0] == "14") ||
            (fields.size == 31 && fields[0] == "15" && fields[30].toInt() in 0..1) ||
            (fields.size == 32 && fields[0] == "16" && fields[30].toInt() in -1..1 && fields[31].toInt() in 0..1) ||
            (fields.size == 33 && fields[0] == "17" && fields[30].toInt() in -1..1 && fields[31].toInt() in -1..1 &&
              PadDockOptions.isValid(fields[32].toInt())) ||
            (fields.size == 34 && fields[0] == "18" && fields[30].toInt() in -1..1 && fields[31].toInt() in -1..1 &&
              (fields[32].toInt() == -1 || PadDockOptions.isValid(fields[32].toInt())) &&
              fields[33].toInt() in 0..1) ||
            (fields.size == 35 && fields[0] == "19" && fields[30].toInt() in -1..1 && fields[31].toInt() in -1..1 &&
              (fields[32].toInt() == -1 || PadDockOptions.isValid(fields[32].toInt())) &&
              fields[33].toInt() in -1..1 &&
              SmallFolderScaleOptions.isValid(fields[34].toInt())) ||
            (fields.size == 36 && fields[0] == "20" && fields[30].toInt() in -1..1 && fields[31].toInt() in -1..1 &&
              (fields[32].toInt() == -1 || PadDockOptions.isValid(fields[32].toInt())) &&
              fields[33].toInt() in -1..1 &&
              (fields[34].toInt() == -1 || SmallFolderScaleOptions.isValid(fields[34].toInt())) &&
              DrawerBackgroundOptions.isValid(fields[35].toInt())) ||
            (fields.size == 37 && fields[0] == "21" && fields[30].toInt() in -1..1 && fields[31].toInt() in -1..1 &&
              (fields[32].toInt() == -1 || PadDockOptions.isValid(fields[32].toInt())) &&
              fields[33].toInt() in -1..1 &&
              (fields[34].toInt() == -1 || SmallFolderScaleOptions.isValid(fields[34].toInt())) &&
              (fields[35].toInt() == -1 || DrawerBackgroundOptions.isValid(fields[35].toInt())) &&
              MamlHdScaleOptions.isValid(fields[36].toInt())) ||
            (((fields.size == 38 && fields[0] == "22" && fields[37].toInt() in 0..1) ||
              (fields.size == 39 && fields[0] == "23" && fields[37].toInt() in -1..1 &&
                PadDockOptions.isValidTriggerZone(fields[38].toInt())) ||
              (fields.size == 40 && fields[0] == "24" && fields[37].toInt() in -1..1 &&
                (fields[38] == "-1" || PadDockOptions.isValidTriggerZone(fields[38].toInt())) &&
                fields[39].toInt() in 0..1)) &&
              fields[30].toInt() in -1..1 && fields[31].toInt() in -1..1 &&
              (fields[32].toInt() == -1 || PadDockOptions.isValid(fields[32].toInt())) &&
              fields[33].toInt() in -1..1 &&
              (fields[34].toInt() == -1 || SmallFolderScaleOptions.isValid(fields[34].toInt())) &&
              (fields[35].toInt() == -1 || DrawerBackgroundOptions.isValid(fields[35].toInt())) &&
              (fields[36].toInt() == -1 || MamlHdScaleOptions.isValid(fields[36].toInt())))) &&
            fields[27].toInt() >= -1 &&
            fields[28].toInt() in -1..1 && fields[29].toInt() in -1..1))) null else {
        val state = NativeRuntimeState.valueOf(fields[5])
        val pid = fields[6].toInt().takeIf { it > 0 }
        val start = fields[7].toLong().takeIf { it > 0 }
        val count = fields[8].toInt()
        val refreshedAt = fields[9].toLong()
        RuntimeStatusReport(
          requestId = fields[1], userId = fields[2].toInt(), moduleVersion = fields[3].toLong(),
          checkedAtElapsed = fields[4].toLong(), nativeState = state,
          launcherPid = pid, launcherStartTicks = start,
          refresh = if (count >= 0 && refreshedAt > 0) IconRefreshReceipt(count, refreshedAt) else null,
          detail = String(Base64.getDecoder().decode(fields[10]), Charsets.UTF_8).takeIf { it.isNotEmpty() },
          iconTheme = fields.getOrNull(11)?.takeIf { it.isNotEmpty() }?.let(SystemIconThemeReport::decode),
          launcherAppearance = fields.getOrNull(27)?.toInt()?.takeUnless { fields.size >= 30 && it == -1 },
          launcherFolderBlurEnabled = fields.getOrNull(28)?.toInt()?.takeIf { it >= 0 }?.let { it == 1 },
          launcherDrawerBlurEnabled = fields.getOrNull(29)?.toInt()?.takeIf { it >= 0 }?.let { it == 1 },
          launcherDrawerIdleEnabled = fields.getOrNull(30)?.toInt()?.takeIf { it >= 0 }?.let { it == 1 },
          launcherCarouselIdleEnabled = fields.getOrNull(31)?.toInt()?.takeIf { it >= 0 }?.let { it == 1 },
          launcherPadDockOptions = fields.getOrNull(32)?.toInt()?.takeIf(PadDockOptions::isValid),
          launcherPadRecentsEnabled = fields.getOrNull(33)?.toInt()?.takeIf { it >= 0 }?.let { it == 1 },
          launcherSmallFolderScalePct = fields.getOrNull(34)?.toInt()?.takeIf(SmallFolderScaleOptions::isValid),
          launcherDrawerBgOptions = fields.getOrNull(35)?.toInt()?.takeIf(DrawerBackgroundOptions::isValid),
          launcherMamlHdScaleMode = fields.getOrNull(36)?.toInt()?.takeIf(MamlHdScaleOptions::isValid),
          launcherPadDockTriggerZone = fields.getOrNull(38)?.toInt()?.takeUnless { it == -1 },
          launcherMamlTickerIdleEnabled = fields.getOrNull(39)?.toInt()?.let { it == 1 },
          launcherSearchCapsuleEnabled = fields.getOrNull(37)?.toInt()?.takeIf { it >= 0 }?.let { it == 1 },
          launcherLabelMode = fields.getOrNull(12)?.toInt()?.takeIf { it in 0..2 },
          dockGlassEnabled = fields.getOrNull(13)?.toInt()?.takeIf { it in 0..1 }?.let { it == 1 },
          dockGlassPid = fields.getOrNull(14)?.toInt()?.takeIf { it > 0 },
          dockGlassStartTicks = fields.getOrNull(15)?.toLong()?.takeIf { it > 0 },
          // v4 had only the existing rounded style; earlier schemas had no Dock ACK.
          dockGlassCornerStyle = if (fields.size == 16 && fields[13] != "-1") 0
            else fields.getOrNull(16)?.toInt()?.takeIf(DockGlassOptions::isValid),
          launcherGlassAvailable = fields.getOrNull(17) == "1",
          launcherGlassStyle = fields.getOrNull(18)?.toInt()?.takeIf { it in 0..2 },
          launcherCapabilities = fields.getOrNull(19)?.takeUnless { it == "-1" }?.let { value ->
            value.toLongOrNull()?.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt() ?: return null
          },
          launcherSearchGlassStyle = fields.getOrNull(20)?.toInt()?.takeIf { it in 0..2 },
          launcherIconDimmingActive = fields.getOrNull(21)?.toInt()?.takeIf { it in 0..1 }?.let { it == 1 },
          launcherIconDimmingBrightness = fields.getOrNull(22)?.toInt()?.takeIf { it in 128..255 },
          launcherMamlZipShareEnabled = fields.getOrNull(23)?.toInt()?.takeIf { it in 0..1 }?.let { it == 1 },
          launcherMamlZipReleaseEnabled = fields.getOrNull(24)?.toInt()?.takeIf { it in 0..1 }?.let { it == 1 },
          launcherLabelBadgeDimmingActive = fields.getOrNull(26)?.toInt()?.takeIf { it in 0..1 }?.let { it == 1 },
          launcherBgThreadPriorityEnabled = fields.getOrNull(25)?.toInt()?.takeIf { it in 0..1 }?.let { it == 1 },
        ).takeIf {
          it.requestId.isNotBlank() && it.userId >= 0 && it.moduleVersion > 0 && it.checkedAtElapsed >= 0 &&
            (fields.getOrNull(11).isNullOrEmpty() || it.iconTheme != null) &&
            (fields.size < 13 || fields[12].toInt() in -1..2) &&
            (fields.size < 16 || (fields[13].toInt() in -1..1 &&
              (if (it.dockGlassEnabled == null) fields[14] == "0" && fields[15] == "0"
              else it.dockGlassPid != null && it.dockGlassStartTicks != null))) &&
            (fields.size < 17 || ((fields[16] == "-1" || DockGlassOptions.isValid(fields[16].toInt())) &&
              (if (it.dockGlassEnabled == null) it.dockGlassCornerStyle == null
              else it.dockGlassCornerStyle != null))) &&
            (fields.size < 19 || (fields[17] in listOf("0", "1") && fields[18].toInt() in -1..2 &&
              (it.launcherGlassAvailable || it.launcherGlassStyle == null))) &&
            (fields.size < 20 || it.launcherCapabilities == null ||
              (LauncherRuntimeCapabilities.isValid(it.launcherCapabilities) && pid != null && start != null)) &&
            (fields.size < 21 || (fields[20].toInt() in -1..2 &&
              (it.launcherSearchGlassStyle == null || (it.launcherGlassAvailable &&
                it.supportsLauncherCapability(LauncherRuntimeCapabilities.GLASS_PAIR) == true)))) &&
            (fields.size < 23 || (fields[21].toInt() in -1..1 && fields[22].toInt().let { b ->
              b == -1 || (b in 128..255 && it.launcherIconDimmingActive == true)
            })) &&
            (fields.size < 25 || (fields[23].toInt() in -1..1 && fields[24].toInt() in -1..1)) &&
            (it.launcherAppearance == null || (LauncherRuntimeCapabilities.validAppearance(it.launcherAppearance) &&
              (it.launcherAppearance < 16 || it.supportsLauncherCapability(LauncherRuntimeCapabilities.INDEPENDENT_TITLES) == true) &&
              it.launcherLabelMode != null &&
              it.supportsLauncherCapability(LauncherRuntimeCapabilities.APPEARANCE) == true)) &&
            (fields.size < 27 || fields[26].toInt() in -1..1) &&
            (fields.size < 26 || fields[25].toInt() in -1..1) &&
            (state != NativeRuntimeState.READY || (pid != null && start != null))
        }
      }
    } catch (_: IllegalArgumentException) { null }
  }
}

@Immutable
internal data class RuntimeStatusUiState(
  val report: RuntimeStatusReport? = null,
  val checking: Boolean = false,
  val timedOut: Boolean = false,
  val readFailed: Boolean = false,
  val clientFailure: ClientQueryFailure? = null,
  val diagnostics: RuntimeStatusDiagnostics? = null,
  val themeState: EnrichmentStageState = EnrichmentStageState.IDLE,
  val previewState: EnrichmentStageState = EnrichmentStageState.IDLE,
)

/**
 * Returns true when the running `com.miui.home` process started before the installed KeiHome APK
 * was last updated, so its native `.so` still reflects an older build until the launcher restarts.
 */
internal fun launcherNeedsRestartAfterUpdate(
  launcherStartTicks: Long?,
  ticksPerSecond: Long,
  moduleLastUpdateTimeMs: Long,
  nowWallMs: Long,
  nowElapsedMs: Long,
): Boolean {
  if (launcherStartTicks == null || launcherStartTicks <= 0L || ticksPerSecond <= 0L ||
    moduleLastUpdateTimeMs <= 0L || nowElapsedMs <= 0L) return false
  val launcherElapsedMs = launcherStartTicks * 1_000L / ticksPerSecond
  val bootWallMs = nowWallMs - nowElapsedMs
  val launcherStartedWallMs = bootWallMs + launcherElapsedMs
  return launcherStartedWallMs + 2_000L < moduleLastUpdateTimeMs
}
