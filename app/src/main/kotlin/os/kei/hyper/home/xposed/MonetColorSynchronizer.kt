package os.kei.hyper.home.xposed

import os.kei.hyper.home.status.NativeUnavailableReason
import os.kei.hyper.home.status.RuntimeStatusDiagnostics
import os.kei.hyper.home.status.RuntimeStatusTimings

import os.kei.hyper.home.ui.main.isTabletLauncherDevice
import os.kei.hyper.home.status.RetirementSnapshot

import os.kei.hyper.home.status.withIdentity

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.database.ContentObserver
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.os.SystemClock
import android.net.Uri
import android.provider.Settings
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicLong
import os.kei.hyper.home.data.MonetAction
import os.kei.hyper.home.data.MonetActionRequest
import os.kei.hyper.home.data.MonetCustomization
import os.kei.hyper.home.data.MonetSchemes
import os.kei.hyper.home.data.ThemeEffectsPreferences
import os.kei.hyper.home.data.parseMonetPaletteJson
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.status.IconRefreshReceipt
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.status.NativeRuntimeState
import os.kei.hyper.home.status.NativeRuntimeDiagnostic
import os.kei.hyper.home.status.RuntimeStatusInbox
import os.kei.hyper.home.status.RuntimeStatusReport
import os.kei.hyper.home.status.RuntimeStatusRequest
import os.kei.hyper.home.status.SystemIconThemeReport
import os.kei.hyper.home.status.ThemeMaterialAutoEnable

private const val STATUS_DELIVERY_MARGIN_MS = 2_000L
private const val THEME_FAILURE_COOLDOWN_MS = 15_000L

private data class ThemeLookup<T>(val key: ThemeLookupKey, val value: T?, val retryAt: Long)

internal class ActiveThemeIdentityCache(
  private val iconTheme: ActiveIconTheme,
  private val now: () -> Long = { System.nanoTime() / 1_000_000L },
) {
  @Volatile private var cached: ThemeLookup<NativeIconPackManager.Identity>? = null

  fun peek(userId: Int, generation: Long): NativeIconPackManager.Identity? =
    cached?.takeIf { it.key == ThemeLookupKey(userId, iconTheme.activeArchiveStamp(), generation) }?.value

  fun resolve(
    userId: Int,
    generation: Long,
    lookup: () -> NativeIconPackManager.Identity?,
  ): NativeIconPackManager.Identity? {
    val key = ThemeLookupKey(userId, iconTheme.activeArchiveStamp(), generation)
    val previous = cached
    previous?.takeIf { it.key == key && (it.value != null || now() < it.retryAt) }?.let { return it.value }
    val identity = lookup()
    val next = if (key.stamp.kind == ActiveIconTheme.Kind.FILE || key.stamp.kind == ActiveIconTheme.Kind.MISSING) {
      ThemeLookup(key, identity, now() + THEME_FAILURE_COOLDOWN_MS)
    } else null
    synchronized(this) { if (cached === previous) cached = next }
    return identity
  }

  @Synchronized fun clear() { cached = null }
}

internal class AppearancePrimaryResolver(
  private val iconTheme: ActiveIconTheme,
  private val hasAppearanceVariants: () -> Boolean = { true },
  private val now: () -> Long = { System.nanoTime() / 1_000_000L },
) {
  @Volatile private var cached: ThemeLookup<ThemeAppearanceVariants.ActiveAppearanceStatus>? = null

  @Synchronized fun clear() { cached = null }

  fun peek(userId: Int, generation: Long): ThemeAppearanceVariants.ActiveAppearanceStatus? =
    cached?.takeIf { it.key == ThemeLookupKey(userId, iconTheme.activeArchiveStamp(), generation) }?.value

  fun resolveStatus(
    userId: Int = 0,
    generation: Long = 0L,
    lookup: () -> NativeIconPackManager.AppearancePrimaryQueryResult,
  ): ThemeAppearanceVariants.ActiveAppearanceStatus? {
    val key = ThemeLookupKey(userId, iconTheme.activeArchiveStamp(), generation)
    if (key.stamp.kind != ActiveIconTheme.Kind.FILE || !hasAppearanceVariants()) {
      clear()
      return null
    }
    val previous = cached
    previous?.takeIf { it.key == key && (it.value != null || now() < it.retryAt) }?.let { return it.value }
    val status = (lookup() as? NativeIconPackManager.AppearancePrimaryQueryResult.Known)?.status
    synchronized(this) {
      if (cached === previous) cached = ThemeLookup(key, status, now() + THEME_FAILURE_COOLDOWN_MS)
    }
    return status
  }
}

internal fun statusWorkRemaining(startedAtElapsed: Long, now: Long, progressive: Boolean): Long {
  val lifetime = if (progressive) RuntimeStatusRequest.ENRICHMENT_LIFETIME_MS else RuntimeStatusRequest.REQUEST_LIFETIME_MS
  return lifetime - (now - startedAtElapsed) - STATUS_DELIVERY_MARGIN_MS
}

internal fun hasStatusLookupBudget(startedAtElapsed: Long, now: Long, progressive: Boolean = false): Boolean =
  statusWorkRemaining(startedAtElapsed, now, progressive) >= 2_500L

/**
 * Keeps HyperOS's selected monochrome icon color aligned with its live
 * wallpaper palette without taking ownership of a user's manual selection.
 *
 * The launcher stores this color as a signed int32 in Settings.System. The
 * secure marker lets a later wallpaper/theme change distinguish a value
 * written by this module from one selected by the user.
 */
internal class MonetColorSynchronizer(
  private val retirementSnapshot: () -> RetirementSnapshot,
  private val iconTheme: ActiveIconTheme,
  private val hasAppearanceVariants: () -> Boolean = { true },
  private val systemClassLoader: () -> ClassLoader? = { null },
  private val nativeBrokerInstallFailure: () -> String? = { null },
  private val recentBrokerFailure: () -> String? = { NativeMonetSocketBroker.recentFailure() },
  private val activeAppearanceStatusLookup: ((Context) -> NativeIconPackManager.AppearancePrimaryQueryResult)? = null,
) {
  private val native = NativeMonetClient()
  val lastExchangeNeedsRetry: Boolean
    get() = !native.lastExchangeSucceeded && !native.lastFailureWasUnsupportedCapability
  val lastGreeting: NativeMonetGreeting? get() = native.lastGreeting
  val exchangeCount: Long get() = native.exchangeCount
  private val resources = MonetResourcePolicy(iconTheme)
  private val actionBaseline = MonetAction.Baseline()
  private val wallpaperSeeds = WallpaperSeedPublisher()
  private val themeMaterials = ThemeMaterialLease()
  private val launcherLabels = LauncherLabelLease()
  private val dockGlass = DockGlassLease()
  private val padDock = PadDockLease()
  private val padRecents = LauncherPerformanceToggleLease()
  private val smallFolderScale = LauncherPolicyLease<Int>(
    isActiveValue = { it != os.kei.hyper.home.data.SmallFolderScaleOptions.DEFAULT_PCT },
    notifyOnFirstAck = false,
  )
  private val drawerBackground = LauncherPolicyLease<Int>(
    isActiveValue = { it != 0 },
    notifyOnFirstAck = false,
  )
  private val mamlHdScale = LauncherPolicyLease<Int>(
    isActiveValue = { it != 0 },
    notifyOnFirstAck = false,
  )
  private val searchCapsule = LauncherPerformanceToggleLease()
  private val launcherGlass = LauncherGlassLease()
  private val iconDimming = LauncherIconDimmingLease()
  private val mamlZipShare = LauncherPerformanceToggleLease()
  private val mamlZipRelease = LauncherPerformanceToggleLease()
  private val bgThreadPriority = LauncherPerformanceToggleLease()
  private val folderBlur = LauncherPerformanceToggleLease()
  private val drawerBlur = LauncherPerformanceToggleLease()
  private val drawerIdle = LauncherPerformanceToggleLease()
  private val carouselIdle = LauncherPerformanceToggleLease()
  private val mamlTickerIdle = LauncherPerformanceToggleLease()
  private val leases = listOf<PolicyLease>(
    themeMaterials, launcherLabels, dockGlass, padDock, padRecents, smallFolderScale,
    drawerBackground, mamlHdScale, searchCapsule, launcherGlass, iconDimming, mamlZipShare,
    mamlZipRelease, bgThreadPriority, folderBlur, drawerBlur, drawerIdle, carouselIdle, mamlTickerIdle,
  )
  private var lastInvalidatedEpoch = -1L
  private val expires = { native.lastExchangeUsesV1Expiry }

  fun invalidateForResync(epoch: Long) {
    if (epoch == lastInvalidatedEpoch) return
    leases.forEach { it.invalidate() }
    previousPolicy = null
    resetAck.invalidate()
    lastInvalidatedEpoch = epoch
  }

  fun hasExpiredV1Leases(process: NativeMonetProcessIdentity, userId: Int, nowElapsed: Long): Boolean =
    leases.any { it.isExpiredFor(process, userId, nowElapsed) }

  fun adoptPendingChannel(baseContext: Context, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    return mayWrite() && native.adoptPendingChannel(context)
  }

  private val appearancePrimary = AppearancePrimaryResolver(iconTheme, hasAppearanceVariants)
  private val themeIdentityCache = ActiveThemeIdentityCache(iconTheme)

  private fun resolveAppearanceStatus(
    context: Context, userId: Int, generation: Long,
  ): ThemeAppearanceVariants.ActiveAppearanceStatus? =
    appearancePrimary.resolveStatus(userId, generation) {
      activeAppearanceStatusLookup?.invoke(context) ?: NativeIconPackManager.activeAppearanceStatus(context)
    }

  private fun resolveThemeIdentity(context: Context, userId: Int, generation: Long): NativeIconPackManager.Identity? =
    themeIdentityCache.resolve(userId, generation) {
      NativeIconPackManager.identity(context)
    }

  fun synchronizeLauncherGlass(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    val style = os.kei.hyper.home.data.LauncherGlassPreferences.readChoice(preferences).nativePolicy
    val current = { mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
      os.kei.hyper.home.data.LauncherGlassPreferences.readChoice(preferences).nativePolicy == style }
    return launcherGlass.synchronize(style, user, SystemClock::elapsedRealtime, current, expires) { attempted ->
      native.executeForProcess(context, LauncherBridgeCommand.SetLauncherGlass(style), attempted)
    }
  }

  fun synchronizeDockGlass(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    val choice = os.kei.hyper.home.data.DockGlassPreferences.readChoice(preferences)
    val enabled = choice.enabled
    val options = choice.options
    val cornerQ8 = if (enabled) DockScreenCorners.readQ8(context) else 0
    val current = { mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
      os.kei.hyper.home.data.DockGlassPreferences.readChoice(preferences) == choice }
    return dockGlass.synchronize(enabled, user, SystemClock::elapsedRealtime, current, cornerQ8, options, expires) { attempted ->
      native.executeForProcess(context, LauncherBridgeCommand.SetDockGlass(enabled, cornerQ8, options), attempted)
    }
  }

  fun synchronizePadDock(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    val choice = os.kei.hyper.home.data.PadDockPreferences.readChoice(preferences)
    val state = PadDockWireState(choice, isTabletLauncherDevice())
    val current = {
      mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
        os.kei.hyper.home.data.PadDockPreferences.readChoice(preferences) == choice
    }
    val command = LauncherBridgeCommand.SetPadDock(state.options, state.triggerZone)
    return padDock.synchronize(state, user, SystemClock::elapsedRealtime, current) { attempted, onEffective ->
      native.executeForProcess(context, command, attempted, onEffective)
    }
  }

  fun synchronizePadRecents(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    val enabled = os.kei.hyper.home.data.PadRecentsPreferences.readChoice(preferences).enabled
    val current = {
      mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
        os.kei.hyper.home.data.PadRecentsPreferences.readChoice(preferences).enabled == enabled
    }
    return padRecents.synchronize(enabled, user, SystemClock::elapsedRealtime, current, expires) { attempted ->
      native.executeForProcess(context, LauncherBridgeCommand.SetPadRecents(enabled), attempted)
    }
  }

  fun synchronizeSmallFolderScale(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    val pct = os.kei.hyper.home.data.SmallFolderScalePreferences.readChoice(preferences).scalePercent
    val current = {
      mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
        os.kei.hyper.home.data.SmallFolderScalePreferences.readChoice(preferences).scalePercent == pct
    }
    return smallFolderScale.synchronize(pct, user, SystemClock::elapsedRealtime, current, expires) { attempted ->
      native.executeForProcess(context, LauncherBridgeCommand.SetSmallFolderScale(pct), attempted)
    }
  }

  fun synchronizeDrawerBackground(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    val options = os.kei.hyper.home.data.DrawerBackgroundPreferences.readChoice(preferences).options
    val current = {
      mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
        os.kei.hyper.home.data.DrawerBackgroundPreferences.readChoice(preferences).options == options
    }
    return drawerBackground.synchronize(options, user, SystemClock::elapsedRealtime, current, expires) { attempted ->
      native.executeForProcess(context, LauncherBridgeCommand.SetDrawerBackground(options), attempted)
    }
  }

  fun synchronizeMamlHdScale(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    val mode = os.kei.hyper.home.data.MamlHdScalePreferences.readChoice(preferences).wireValue
    val current = {
      mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
        os.kei.hyper.home.data.MamlHdScalePreferences.readChoice(preferences).wireValue == mode
    }
    return mamlHdScale.synchronize(mode, user, SystemClock::elapsedRealtime, current, expires) { attempted ->
      native.executeForProcess(context, LauncherBridgeCommand.SetMamlHdScale(mode), attempted)
    }
  }

  fun synchronizeSearchCapsule(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    val enabled = os.kei.hyper.home.data.SearchCapsulePreferences.readChoice(preferences).nativeEnabled
    val current = {
      mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
        os.kei.hyper.home.data.SearchCapsulePreferences.readChoice(preferences).nativeEnabled == enabled
    }
    return searchCapsule.synchronize(enabled, user, SystemClock::elapsedRealtime, current, expires) { attempted ->
      native.executeForProcess(context, LauncherBridgeCommand.SetSearchCapsule(enabled), attempted)
    }
  }

  fun synchronizeLauncherLabels(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    val mode = os.kei.hyper.home.data.LauncherLabelPreferences.read(preferences).nativeValue
    val options = os.kei.hyper.home.data.LauncherLabelPreferences.options(preferences)
    val current = { mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
      os.kei.hyper.home.data.LauncherLabelPreferences.read(preferences).nativeValue == mode &&
      os.kei.hyper.home.data.LauncherLabelPreferences.options(preferences) == options }
    return launcherLabels.synchronize(mode or (options shl 2), user, SystemClock::elapsedRealtime, current, expires) { attempted ->
      native.executeForProcess(context, LauncherBridgeCommand.SetLauncherLabels(mode, options), attempted)
    }
  }

  fun synchronizeIconDimming(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    fun computeEffective(): LauncherBridgeCommand.SetIconDimming {
      val choice = os.kei.hyper.home.data.LauncherIconDimmingPreferences.readChoice(preferences)
      val darkMode = (baseContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
      val active = choice.enabled && darkMode
      val brightnessByte = if (active) choice.brightnessByte
        else os.kei.hyper.home.data.LauncherIconDimmingPreferences.MAX_BRIGHTNESS_BYTE
      return LauncherBridgeCommand.SetIconDimming(active, brightnessByte, darkMode && choice.dimLabelsAndBadges)
    }
    val command = computeEffective()
    val current = {
      mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
        computeEffective() == command
    }
    return iconDimming.synchronize(command.enabled, command.brightnessByte, user, SystemClock::elapsedRealtime, current, command.dimLabelsAndBadges, expires) { attempted ->
      native.executeForProcess(context, command, attempted)
    }
  }

  fun synchronizeMamlZipShare(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    val enabled = os.kei.hyper.home.data.LauncherPerformancePreferences.readChoice(preferences).mamlZipShare
    val current = {
      mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
        os.kei.hyper.home.data.LauncherPerformancePreferences.readChoice(preferences).mamlZipShare == enabled
    }
    return mamlZipShare.synchronize(enabled, user, SystemClock::elapsedRealtime, current, expires) { attempted ->
      native.executeForProcess(context, LauncherBridgeCommand.SetMamlZipShare(enabled), attempted)
    }
  }

  fun synchronizeMamlZipRelease(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    val enabled = os.kei.hyper.home.data.LauncherPerformancePreferences.readChoice(preferences).mamlZipRelease
    val current = {
      mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
        os.kei.hyper.home.data.LauncherPerformancePreferences.readChoice(preferences).mamlZipRelease == enabled
    }
    return mamlZipRelease.synchronize(enabled, user, SystemClock::elapsedRealtime, current, expires) { attempted ->
      native.executeForProcess(context, LauncherBridgeCommand.SetMamlZipRelease(enabled), attempted)
    }
  }

  fun synchronizeBgThreadPriority(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    val enabled = os.kei.hyper.home.data.LauncherPerformancePreferences.readChoice(preferences).bgThreadPriority
    val current = {
      mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
        os.kei.hyper.home.data.LauncherPerformancePreferences.readChoice(preferences).bgThreadPriority == enabled
    }
    return bgThreadPriority.synchronize(enabled, user, SystemClock::elapsedRealtime, current, expires) { attempted ->
      native.executeForProcess(context, LauncherBridgeCommand.SetBgThreadPriority(enabled), attempted)
    }
  }
  fun synchronizeFolderBlur(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    val enabled = os.kei.hyper.home.data.LauncherPerformancePreferences.readChoice(preferences).folderBlur
    val current = {
      mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
        os.kei.hyper.home.data.LauncherPerformancePreferences.readChoice(preferences).folderBlur == enabled
    }
    return folderBlur.synchronize(enabled, user, SystemClock::elapsedRealtime, current, expires) { attempted ->
      native.executeForProcess(context, LauncherBridgeCommand.SetFolderBlur(enabled), attempted)
    }
  }
  fun synchronizeDrawerBlur(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    val enabled = os.kei.hyper.home.data.LauncherPerformancePreferences.readChoice(preferences).drawerBlur
    val current = {
      mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
        os.kei.hyper.home.data.LauncherPerformancePreferences.readChoice(preferences).drawerBlur == enabled
    }
    return drawerBlur.synchronize(enabled, user, SystemClock::elapsedRealtime, current, expires) { attempted ->
      native.executeForProcess(context, LauncherBridgeCommand.SetDrawerBlur(enabled), attempted)
    }
  }
  fun synchronizeDrawerIdle(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    val enabled = os.kei.hyper.home.data.LauncherPerformancePreferences.readChoice(preferences).drawerIdle
    val current = {
      mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
        os.kei.hyper.home.data.LauncherPerformancePreferences.readChoice(preferences).drawerIdle == enabled
    }
    return drawerIdle.synchronize(enabled, user, SystemClock::elapsedRealtime, current, expires) { attempted ->
      native.executeForProcess(context, LauncherBridgeCommand.SetDrawerIdle(enabled), attempted)
    }
  }
  fun synchronizeCarouselIdle(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    val enabled = os.kei.hyper.home.data.LauncherPerformancePreferences.readChoice(preferences).carouselIdle
    val current = {
      mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
        os.kei.hyper.home.data.LauncherPerformancePreferences.readChoice(preferences).carouselIdle == enabled
    }
    return carouselIdle.synchronize(enabled, user, SystemClock::elapsedRealtime, current, expires) { attempted ->
      native.executeForProcess(context, LauncherBridgeCommand.SetCarouselIdle(enabled), attempted)
    }
  }
  fun synchronizeMamlTickerIdle(baseContext: Context, preferences: SharedPreferences?, mayWrite: () -> Boolean): Boolean {
    if (preferences == null || !mayWrite() || Thread.currentThread().isInterrupted) return false
    val user = currentUserId() ?: return false
    val context = contextForUser(baseContext, user) ?: return false
    val enabled = os.kei.hyper.home.data.LauncherPerformancePreferences.readChoice(preferences).mamlTickerIdle
    val current = {
      mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == user &&
        os.kei.hyper.home.data.LauncherPerformancePreferences.readChoice(preferences).mamlTickerIdle == enabled
    }
    return mamlTickerIdle.synchronize(enabled, user, SystemClock::elapsedRealtime, current, expires) { attempted ->
      native.executeForProcess(context, LauncherBridgeCommand.SetMamlTickerIdle(enabled), attempted)
    }
  }
  private val materialIdentityGeneration = AtomicLong()
  private var defaultMaterialIdentityGeneration = -1L
  private var defaultMaterialIdentityUser = -1
  private var autoEnableRetryGeneration = -1L
  private var autoEnableRetryAtElapsed = 0L
  private var lastPaletteRefresh: Long? = null
  internal data class Publication(
    val colors: IconColors,
    val denied: Set<String>,
    val process: NativeMonetProcessIdentity?,
    val theme: ActiveIconTheme.Signature?,
    val userId: Int,
  ) {
    // Any palette, denial, process, theme or user change requires refreshing mounted icons
    // (including MAML NativePaletteIcon entries whose colors do not observe key_monochrome_color).
    fun needsPackageRefresh(previous: Publication?): Boolean = previous == null ||
      userId != previous.userId || denied != previous.denied ||
      process != previous.process || theme != previous.theme ||
      colors != previous.colors
  }
  private var previousPolicy: Publication? = null
  private val resetAck = MonetResetAcknowledgement()
  @Volatile private var lastLoggedLauncherHandshake: String? = null
  private val paletteQuery = AtomicReference<CancellationSignal?>()

  fun start(): Boolean = native.start()
  fun invalidateIconResources(packageName: String? = null, clearMaskCache: Boolean = true) {
    resources.invalidate(packageName, clearMaskCache = clearMaskCache)
    if (packageName == null) {
      materialIdentityGeneration.incrementAndGet()
      themeIdentityCache.clear()
      appearancePrimary.clear()
    }
  }
  fun stop() {
    paletteQuery.getAndSet(null)?.cancel()
    lastLoggedLauncherHandshake = null
    native.stop()
  }
  fun awaitStopped(deadlineNanos: Long): Boolean = native.awaitStopped(deadlineNanos)

  /** Independent of palette/settings/probes: works with Monet disabled on the same owned worker. */
  fun synchronizeThemeMaterials(
    baseContext: Context,
    preferences: SharedPreferences?,
    mayWrite: () -> Boolean,
  ): Boolean {
    if (!mayWrite() || Thread.currentThread().isInterrupted) return false
    val userId = currentUserId() ?: return false
    val context = contextForUser(baseContext, userId) ?: return false
    val identityGeneration = materialIdentityGeneration.get()
    val nowElapsed = SystemClock.elapsedRealtime()
    val retryCooling = autoEnableRetryGeneration == identityGeneration && nowElapsed < autoEnableRetryAtElapsed
    if (preferences != null && !preferences.getBoolean(ThemeEffectsPreferences.AUTO_ENABLE_HANDLED, false) &&
      !retryCooling &&
      (defaultMaterialIdentityGeneration != identityGeneration || defaultMaterialIdentityUser != userId) &&
      context.getSystemService(android.os.UserManager::class.java)?.isUserUnlocked == true
    ) {
      val stamp = iconTheme.activeArchiveStamp()
      if (stamp.kind == ActiveIconTheme.Kind.MISSING) {
        defaultMaterialIdentityGeneration = identityGeneration
        defaultMaterialIdentityUser = userId
      } else {
        when (resolveThemeIdentity(context, userId, identityGeneration)?.default) {
          true -> {
            defaultMaterialIdentityGeneration = identityGeneration
            defaultMaterialIdentityUser = userId
          }
          false -> if (mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == userId) {
            autoEnableRetryGeneration = identityGeneration
            autoEnableRetryAtElapsed = SystemClock.elapsedRealtime() + AUTO_ENABLE_RETRY_COOLDOWN_MS
            context.contentResolver.call(RuntimeStatusInbox.AUTHORITY, ThemeMaterialAutoEnable.METHOD, null, null)
          }
          null -> {
            autoEnableRetryGeneration = identityGeneration
            autoEnableRetryAtElapsed = SystemClock.elapsedRealtime() + AUTO_ENABLE_RETRY_COOLDOWN_MS
          }
        }
      }
    }
    val enabled = preferences?.getBoolean(ThemeEffectsPreferences.KEY, false) ?: false
    val isCurrent = {
      mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == userId &&
        (preferences?.getBoolean(ThemeEffectsPreferences.KEY, false) ?: false) == enabled
    }
    return themeMaterials.synchronize(
      enabled, userId, nowElapsed = { SystemClock.elapsedRealtime() }, isCurrent = isCurrent, expires = expires,
    ) { onWriteAttempted ->
      native.executeForProcess(context, LauncherBridgeCommand.SetThemeMaterials(enabled), onWriteAttempted)
    }
  }

  /** Runs on the existing monitor worker, serialized with policy exchanges and retirement. */
  fun reportRuntimeStatus(
    baseContext: Context,
    request: RuntimeStatusRequest,
    refresh: IconRefreshReceipt?,
    isCurrent: () -> Boolean,
    diagnostic: (String) -> Unit = {},
    onLauncherObserved: (NativeMonetProcessIdentity) -> Unit = {},
    enqueue: (StatusEnrichment) -> Unit,
    onReason: (NativeUnavailableReason?) -> Unit,
    cancelled: () -> Boolean,
  ): Boolean {
    val started = SystemClock.elapsedRealtime()
    if (!isCurrent()) return false
    val context = contextForUser(baseContext, request.userId) ?: return false
    if (request.desktopAction != null) {
      val wallpaperReconnectActive = if (currentUserId() == request.userId) {
        native.isAvailable(context)
        native.lastGreeting?.let {
          if (isCurrent()) onLauncherObserved(it.process)
          (it.capabilities and os.kei.hyper.home.status.LauncherRuntimeCapabilities.WALLPAPER_RECONNECT) != 0
        }
      } else null
      return DesktopAppearanceTools.handle(
        context, request, isCurrent, systemClassLoader(), wallpaperReconnectActive, diagnostic)
    }
    val activeUser = currentUserId()
    val identities = NativeRuntimeIdentitySelection()
    val nativeStart = SystemClock.elapsedRealtime()
    val reason = when (activeUser) {
      null -> NativeUnavailableReason.FOREGROUND_USER_UNKNOWN
      request.userId -> native.probeForStatus(context)
      else -> NativeUnavailableReason.INACTIVE_USER
    }
    val nativeMs = (SystemClock.elapsedRealtime() - nativeStart).toInt()
    onReason(reason)
    if (activeUser == request.userId && reason != NativeUnavailableReason.WORKER_DRAINING) {
      identities.observe(native.lastGreeting)
      val observed = identities.process
      if (observed != null && isCurrent()) {
        onLauncherObserved(observed)
      }
    }
    // The authenticated greeting already carries dock capability. Never open a second endpoint.
    val greeting = identities.greeting
    val dockAvailable = greeting != null &&
      greeting.capabilities and NativeMonetProtocol.DOCK_GLASS_CAPABILITY != 0 &&
      dockGlass.hasAcknowledgement(request.userId, SystemClock.elapsedRealtime()) && isCurrent()
    val process = identities.process
    val acknowledgementProcess = identities.acknowledgementProcess
    val launcherGlassAvailable = greeting?.launcherGlassAvailable == true
    val searchGlassAvailable = greeting != null &&
      greeting.capabilities and NativeMonetProtocol.LAUNCHER_GLASS_PAIR_CAPABILITY != 0
    val glassPolicy = launcherGlass.acknowledgedStyle(
      acknowledgementProcess.takeIf { launcherGlassAvailable }, request.userId, SystemClock.elapsedRealtime())
    val dockProcess = acknowledgementProcess.takeIf { dockAvailable }
    val dockCheckedAt = SystemClock.elapsedRealtime()
    val dockEnabled = dockGlass.acknowledgedEnabled(dockProcess, request.userId, dockCheckedAt)
    val dockOptions = dockGlass.acknowledgedOptions(dockProcess, request.userId, dockCheckedAt)
    val state = when {
      activeUser != null && activeUser != request.userId -> NativeRuntimeState.INACTIVE_USER
      greeting?.monetAvailable == true -> NativeRuntimeState.READY
      else -> NativeRuntimeState.UNAVAILABLE
    }
    val iconDimmingAvailable = greeting != null &&
      greeting.capabilities and NativeMonetProtocol.ICON_DIMMING_CAPABILITY != 0
    val iconDimmingProcess = acknowledgementProcess.takeIf { iconDimmingAvailable }
    val iconDimmingCheckedAt = SystemClock.elapsedRealtime()
    val mamlZipShareAvailable = greeting != null &&
      greeting.capabilities and NativeMonetProtocol.MAML_ZIP_SHARE_CAPABILITY != 0
    val mamlZipReleaseAvailable = greeting != null &&
      greeting.capabilities and NativeMonetProtocol.MAML_ZIP_RELEASE_CAPABILITY != 0
    val bgThreadPriorityAvailable = greeting != null &&
      greeting.capabilities and NativeMonetProtocol.BG_THREAD_PRIORITY_CAPABILITY != 0
    val folderBlurAvailable = greeting != null &&
      greeting.capabilities and NativeMonetProtocol.FOLDER_BLUR_CAPABILITY != 0
    val drawerBlurAvailable = greeting != null &&
      greeting.capabilities and NativeMonetProtocol.DRAWER_BLUR_CAPABILITY != 0
    val drawerIdleAvailable = greeting != null &&
      greeting.capabilities and NativeMonetProtocol.DRAWER_IDLE_CAPABILITY != 0
    val carouselIdleAvailable = greeting != null &&
      greeting.capabilities and NativeMonetProtocol.CAROUSEL_IDLE_CAPABILITY != 0
    val mamlTickerIdleAvailable = greeting != null &&
      greeting.capabilities and NativeMonetProtocol.MAML_TICKER_IDLE_CAPABILITY != 0
    val padDockAvailable = greeting != null &&
      greeting.capabilities and NativeMonetProtocol.PAD_DOCK_CAPABILITY != 0
    val padRecentsAvailable = greeting != null &&
      greeting.capabilities and NativeMonetProtocol.PAD_RECENTS_CAPABILITY != 0
    val smallFolderScaleAvailable = greeting != null &&
      greeting.capabilities and NativeMonetProtocol.SMALL_FOLDER_SCALE_CAPABILITY != 0
    val drawerBackgroundAvailable = greeting != null &&
      greeting.capabilities and NativeMonetProtocol.DRAWER_BACKGROUND_CAPABILITY != 0
    val mamlHdScaleAvailable = greeting != null &&
      greeting.capabilities and NativeMonetProtocol.MAML_HD_SCALE_CAPABILITY != 0
    val searchCapsuleAvailable = greeting != null &&
      greeting.capabilities and NativeMonetProtocol.SEARCH_CAPSULE_CAPABILITY != 0
    val perfCheckedAt = SystemClock.elapsedRealtime()
    val padAck = padDock.acknowledged(
      acknowledgementProcess.takeIf { padDockAvailable }, request.userId, perfCheckedAt,
    )
    val report = RuntimeStatusReport(
      requestId = request.id, userId = request.userId,
      moduleVersion = BuildConfig.VERSION_CODE.toLong(), checkedAtElapsed = SystemClock.elapsedRealtime(),
      nativeState = state, launcherPid = process?.pid, launcherStartTicks = process?.startTicks,
      refresh = identities.retainEarlierAcknowledgement(refresh),
      launcherLabelMode = launcherLabels.acknowledgedMode(acknowledgementProcess, perfCheckedAt, request.userId),
      launcherAppearance = if (greeting != null &&
        greeting.capabilities and LauncherRuntimeCapabilities.APPEARANCE != 0
      ) launcherLabels.acknowledgedOptions(acknowledgementProcess, perfCheckedAt, request.userId)?.let {
        LauncherRuntimeCapabilities.supportedAppearance(it, greeting.capabilities)
      } else null,
      dockGlassEnabled = dockEnabled,
      dockGlassCornerStyle = dockOptions,
      dockGlassPid = dockProcess?.pid.takeIf { dockEnabled != null },
      dockGlassStartTicks = dockProcess?.startTicks.takeIf { dockEnabled != null },
      launcherGlassAvailable = launcherGlassAvailable,
      launcherCapabilities = greeting?.capabilities,
      launcherGlassStyle = glassPolicy?.and(3),
      launcherSearchGlassStyle = glassPolicy?.takeIf { searchGlassAvailable }?.ushr(2),
      launcherIconDimmingActive = iconDimming.acknowledgedActive(iconDimmingProcess, request.userId, iconDimmingCheckedAt),
      launcherIconDimmingBrightness = iconDimming.acknowledgedBrightness(iconDimmingProcess, request.userId, iconDimmingCheckedAt),
      launcherLabelBadgeDimmingActive = iconDimming.acknowledgedLabels(
        acknowledgementProcess.takeIf { greeting != null && greeting.capabilities and LauncherRuntimeCapabilities.LABEL_BADGE_DIMMING != 0 },
        request.userId, perfCheckedAt,
      ),
      launcherMamlZipShareEnabled = mamlZipShare.acknowledgedEnabled(
        acknowledgementProcess.takeIf { mamlZipShareAvailable }, request.userId, perfCheckedAt,
      ),
      launcherMamlZipReleaseEnabled = mamlZipRelease.acknowledgedEnabled(
        acknowledgementProcess.takeIf { mamlZipReleaseAvailable }, request.userId, perfCheckedAt,
      ),
      launcherBgThreadPriorityEnabled = bgThreadPriority.acknowledgedEnabled(
        acknowledgementProcess.takeIf { bgThreadPriorityAvailable }, request.userId, perfCheckedAt,
      ),
      launcherFolderBlurEnabled = folderBlur.acknowledgedEnabled(
        acknowledgementProcess.takeIf { folderBlurAvailable }, request.userId, perfCheckedAt,
      ),
      launcherDrawerBlurEnabled = drawerBlur.acknowledgedEnabled(
        acknowledgementProcess.takeIf { drawerBlurAvailable }, request.userId, perfCheckedAt,
      ),
      launcherDrawerIdleEnabled = drawerIdle.acknowledgedEnabled(
        acknowledgementProcess.takeIf { drawerIdleAvailable }, request.userId, perfCheckedAt,
      ),
      launcherCarouselIdleEnabled = carouselIdle.acknowledgedEnabled(
        acknowledgementProcess.takeIf { carouselIdleAvailable }, request.userId, perfCheckedAt,
      ),
      launcherMamlTickerIdleEnabled = mamlTickerIdle.acknowledgedEnabled(
        acknowledgementProcess.takeIf { mamlTickerIdleAvailable }, request.userId, perfCheckedAt,
      ),
      launcherPadDockOptions = padAck?.options,
      launcherPadDockTriggerZone = padAck?.triggerZone,
      launcherPadRecentsEnabled = padRecents.acknowledgedEnabled(
        acknowledgementProcess.takeIf { padRecentsAvailable }, request.userId, perfCheckedAt,
      ),
      launcherSmallFolderScalePct = smallFolderScale.acknowledged(
        acknowledgementProcess.takeIf { smallFolderScaleAvailable }, request.userId, perfCheckedAt,
      ),
      launcherDrawerBgOptions = drawerBackground.acknowledged(
        acknowledgementProcess.takeIf { drawerBackgroundAvailable }, request.userId, perfCheckedAt,
      ),
      launcherMamlHdScaleMode = mamlHdScale.acknowledged(
        acknowledgementProcess.takeIf { mamlHdScaleAvailable }, request.userId, perfCheckedAt,
      ),
      launcherSearchCapsuleEnabled = searchCapsule.acknowledgedEnabled(
        acknowledgementProcess.takeIf { searchCapsuleAvailable }, request.userId, perfCheckedAt,
      ),
      iconTheme = if (!request.progressive && request.includeIconTheme && activeUser == request.userId) {
        enrichTheme(context, request, themeKey(request.userId), null, cancelled)
      } else null,
      detail = if (state == NativeRuntimeState.UNAVAILABLE) {
        when (reason) {
          NativeUnavailableReason.PEER_CLOSED_BEFORE_GREETING -> "Native peer closed before greeting"
          NativeUnavailableReason.UNSUPPORTED_DEFAULT_HOME -> "Default home does not support native policies"
          NativeUnavailableReason.WORKER_DRAINING -> "Native worker draining"
          else -> composeUnavailableDiagnostic(activeUser, greeting, NativeMonetClient.lastTransportFailure,
            recentBrokerFailure(), nativeBrokerInstallFailure()) ?: reason?.name?.lowercase()?.replace('_', ' ')
        }
      } else null,
    )
    val handshake = formatLauncherHandshakeDiagnostic(state, process, greeting?.capabilities)
    if (handshake != lastLoggedLauncherHandshake) {
      lastLoggedLauncherHandshake = handshake
      diagnostic(handshake)
    }
    if (!isCurrent() || currentUserId() != activeUser) return false
    val timings = RuntimeStatusTimings(dispatchAgeMs = (started - request.startedAtElapsed).toInt(),
      nativeMs = nativeMs, coreMs = (SystemClock.elapsedRealtime() - started).toInt())
    val accepted = context.contentResolver.call(
      RuntimeStatusInbox.AUTHORITY, RuntimeStatusInbox.REPORT_METHOD, report.encode(),
      android.os.Bundle().apply {
        putString("id", request.id)
        putString(RetirementSnapshot.EXTRA, retirementSnapshot().encode())
        RuntimeStatusDiagnostics(reason, report.detail, timings, supportsProgressive = true,
          supportsDesktopSlot = true).writeTo(this)
      },
    )?.getBoolean("accepted") == true
    if (accepted && request.progressive && request.includeIconTheme && activeUser == request.userId) {
      enqueue(StatusEnrichment(themeKey(request.userId), request) { task ->
        enrichTheme(context, request, task.key, task) { task.cancelled }
      })
    }
    return accepted
  }

  private fun themeKey(userId: Int) =
    ThemeLookupKey(userId, iconTheme.activeArchiveStamp(), materialIdentityGeneration.get())

  private fun enrichTheme(context: Context, request: RuntimeStatusRequest, key: ThemeLookupKey,
    task: StatusEnrichment?, cancelled: () -> Boolean): SystemIconThemeReport? {
    val start = SystemClock.elapsedRealtime()
    val generation = key.generation
    fun active() = !cancelled() && !Thread.currentThread().isInterrupted
    fun startedAt() = (task?.request ?: request).startedAtElapsed
    fun hasBudget() = active() && statusWorkRemaining(startedAt(), SystemClock.elapsedRealtime(), task != null) > 0
    fun canLookup() = hasStatusLookupBudget(startedAt(), SystemClock.elapsedRealtime(), task != null)
    fun current() = !cancelled() && currentUserId() == key.userId && themeKey(key.userId) == key
    fun valid() = hasBudget() && current()
    if (!valid()) return null
    fun describeForStatus(s: ThemeAppearanceVariants.ActiveAppearanceStatus?): SystemIconThemeReport {
      val primarySha = s?.primarySha256?.takeIf {
        s.mode == SystemIconThemeReport.StaticAppearanceMode.LIGHT ||
          s.mode == SystemIconThemeReport.StaticAppearanceMode.DARK
      }
      val nightOverride = s?.primaryNightCount?.takeIf {
        s.mode == SystemIconThemeReport.StaticAppearanceMode.DARK && it >= 0
      }
      val fallbackMode = if (hasAppearanceVariants()) {
        SystemIconThemeReport.StaticAppearanceMode.UNKNOWN
      } else {
        SystemIconThemeReport.StaticAppearanceMode.NONE
      }
      return iconTheme.describe(
        primaryIdentity = primarySha,
        staticAppearanceMode = s?.mode ?: fallbackMode,
        nightResourceCountOverride = nightOverride,
        appliedAtMillisOverride = s?.appliedAtMillis?.takeIf { it > 0L },
      )
    }
    val status = if (canLookup()) {
      resolveAppearanceStatus(context, request.userId, generation)
    } else appearancePrimary.peek(request.userId, generation)
    val primarySha256 = status?.primarySha256?.takeIf {
      status.mode == SystemIconThemeReport.StaticAppearanceMode.LIGHT ||
        status.mode == SystemIconThemeReport.StaticAppearanceMode.DARK
    }
    if (!valid()) return null
    val inventory = describeForStatus(status)
    val identity = if (valid() && canLookup()) {
      resolveThemeIdentity(context, request.userId, generation)
    } else themeIdentityCache.peek(request.userId, generation)
    val exportPrimary: ((Set<String>) -> java.io.File?)? = if (primarySha256 == null) null else ({ names ->
      if (hasBudget()) NativeIconPackManager.exportAppearancePrimaryPreview(context, primarySha256, names) else null
    })
    if (!valid()) return null
    val theme = inventory.withIdentity(identity?.title, identity?.localId, identity?.default, identity?.hash)
    val previewStart = SystemClock.elapsedRealtime()
    val themeMs = (previewStart - start).toInt()
    var delivered: String? = null
    fun sendMetadata(recipient: RuntimeStatusRequest) {
      if (delivered == recipient.id || !current()) return
      val extras = android.os.Bundle().apply {
        putString("id", recipient.id)
        putInt("user", recipient.userId)
        putIntArray("timings", RuntimeStatusTimings(themeMs = themeMs).serverStages())
      }
      context.contentResolver.call(RuntimeStatusInbox.AUTHORITY, RuntimeStatusInbox.REPORT_THEME_METHOD,
        theme.encode(), extras)
      delivered = recipient.id
    }
    val previewNeeded = theme.archivePath != null && theme.source != SystemIconThemeReport.Source.UNAVAILABLE
    task?.deliver(final = !previewNeeded, ::sendMetadata)
    if (!previewNeeded) return theme
    val preview = if (valid()) CurrentIconSnapshotPublisher.publish(context, inventory, ::active,
      request.userId, ::valid, exportPrimary) else null
    if (task == null) return if (valid()) theme.copy(previewKey = preview) else null
    val previewMs = (SystemClock.elapsedRealtime() - previewStart).toInt()
    task.deliverPreview(preview, ::sendMetadata, ::current) { recipient, previewKey ->
      context.contentResolver.call(RuntimeStatusInbox.AUTHORITY, RuntimeStatusInbox.REPORT_PREVIEW_METHOD,
        null, android.os.Bundle().apply {
          putString("id", recipient.id)
          putInt("user", recipient.userId)
          putString("revision", theme.revision)
          putString("previewKey", previewKey)
          putBoolean("ok", previewKey != null)
          putIntArray("timings", RuntimeStatusTimings(previewMs = previewMs).serverStages())
        })
    }
    return theme.copy(previewKey = preview)
  }

  fun reportDesktop(base: Context, request: RuntimeStatusRequest, current: () -> Boolean) {
    val context = contextForUser(base, request.userId) ?: return
    val channel = NativeMonetSocketBroker.latestChannelState()
    val cached = native.authenticatedGreeting?.takeIf {
      channel?.target?.userId == request.userId && it.process == channel.process && currentUserId() == request.userId
    }
    DesktopAppearanceTools.handle(context, request, current, systemClassLoader(),
      cached?.let { it.capabilities and LauncherRuntimeCapabilities.WALLPAPER_RECONNECT != 0 }) {}
  }

  fun synchronize(
    baseContext: Context,
    excludingObserver: ContentObserver? = null,
    actionPreferences: SharedPreferences? = null,
    wallpaperChanged: Boolean = false,
    transportUnavailable: Boolean = false,
    mayWrite: () -> Boolean = { true },
  ): SynchronizationResult {
    if (!mayWrite()) return SynchronizationResult.SelectionChanged
    val userId = currentUserId() ?: return SynchronizationResult.Unsupported
    val context = contextForUser(baseContext, userId) ?: return SynchronizationResult.Unsupported
    val stillCurrent = { mayWrite() && !Thread.currentThread().isInterrupted && currentUserId() == userId }
    val resolver = context.contentResolver
    val refresh = MonetAction.paletteRefresh(actionPreferences, userId)
    val forceRefresh = refresh != null && refresh != lastPaletteRefresh
    var wallpaperCache: os.kei.hyper.home.data.WallpaperColorSnapshot? = null
    fun ensureWallpaper(force: Boolean): os.kei.hyper.home.data.WallpaperColorSnapshot {
      wallpaperCache?.let { return it }
      return wallpaperSeeds.readAndPublish(context, userId, force, stillCurrent).also {
        wallpaperCache = it
      }
    }
    if (forceRefresh) {
      ensureWallpaper(force = true)
      if (stillCurrent()) {
        Settings.Secure.putString(resolver, MonetAction.PALETTE_REFRESHED, refresh.toString())
        lastPaletteRefresh = refresh
      }
    }
    val actionStore = object : MonetAction.Store {
      override fun read() = MonetAction.Selection(
        Settings.System.getString(resolver, KEY_MONOCHROME_COLOR),
        Settings.Secure.getString(resolver, KEY_AUTO_COLOR),
        Settings.System.getString(resolver, KEY_MONOCHROME),
        Settings.Secure.getString(resolver, MonetAction.Setting.HANDLED.key),
        Settings.Secure.getString(resolver, MonetAction.Setting.APPLIED.key),
        Settings.Secure.getString(resolver, MonetAction.Setting.CUSTOMIZATION.key),
      )
      override fun write(setting: MonetAction.Setting, value: String): Boolean =
        if (setting.secure) Settings.Secure.putString(resolver, setting.key, value)
        else Settings.System.putString(resolver, setting.key, value)
      override fun notifyChanged() {
        resolver.notifyChange(Settings.System.getUriFor(KEY_MONOCHROME_COLOR), excludingObserver)
      }
    }
    val observed = actionStore.read()
    val attempt = actionBaseline.capture(
      MonetAction.read(actionPreferences), userId, observed, System.currentTimeMillis(),
    )
    val action = attempt?.request
    val initial = attempt?.initial ?: observed
    val actionCurrent = {
      stillCurrent() && (action == null ||
        (MonetAction.read(actionPreferences) == action &&
          MonetAction.pending(action, userId, initial, System.currentTimeMillis()) == action))
    }
    fun actionInterruption(): SynchronizationResult? {
      val request = action ?: return null
      return when (MonetAction.checkSelection(request, initial, actionStore, actionCurrent)) {
        null -> null
        MonetAction.ApplyResult.WRITE_FAILED -> throw IOException("Could not persist Monet request cancellation")
        else -> SynchronizationResult.SelectionChanged
      }
    }
    val openMiuiHomeActive = runCatching {
      val pm = context.packageManager
      os.kei.hyper.home.data.SupportedLaunchers.defaultHome(pm) == os.kei.hyper.home.data.MIUI_HOME_PACKAGE &&
        os.kei.hyper.home.data.OpenMiuiHomeSupport.isInstalledOpenMiuiHome(pm)
    }.getOrDefault(false)
    val suspendedForOpenHome = Settings.Secure.getString(resolver, KEY_SUSPENDED_MONOCHROME) == "1"
    actionInterruption()?.let { return it }
    if (action?.enabled == false && !action.preserveEnabled) {
      val reset = if (openMiuiHomeActive) {
        val palette = publishMamlPalette(context, null, excludingObserver, actionCurrent)
        if (palette == GeneratedPalettePublication.Result.SELECTION_CHANGED ||
          palette == GeneratedPalettePublication.Result.NATIVE_UNAVAILABLE || !actionCurrent()
        ) {
          return actionInterruption() ?: SynchronizationResult.SelectionChanged
        }
        if (palette == GeneratedPalettePublication.Result.WRITE_FAILED) {
          return SynchronizationResult.WriteFailed(0)
        }
        val changed = previousPolicy != null || palette == GeneratedPalettePublication.Result.CHANGED
        previousPolicy = null
        Settings.Secure.putString(resolver, KEY_SUSPENDED_MONOCHROME, null)
        WithdrawResult(acknowledged = true, changed = changed)
      } else {
        withdraw(context, excludingObserver, actionCurrent)
      }
      if (!reset.acknowledged) return actionInterruption() ?: SynchronizationResult.NativeUnavailable
      Settings.Secure.putString(resolver, KEY_SUSPENDED_MONOCHROME, null)
      val disabled = MonetAction.applyDisabled(action, initial, actionStore, actionCurrent)
      if (disabled == MonetAction.ApplyResult.WRITE_FAILED) return SynchronizationResult.WriteFailed(0)
      if (disabled != MonetAction.ApplyResult.APPLIED) return SynchronizationResult.SelectionChanged
      val expected = initial.updated(MonetAction.Setting.HANDLED, action.revision.toString())
        .updated(MonetAction.Setting.ENABLED, "0")
      val disabledCurrent = { actionCurrent() && actionStore.read() == expected }
      if (!disabledCurrent()) return SynchronizationResult.SelectionChanged
      if (!actionStore.write(MonetAction.Setting.APPLIED, action.revision.toString())) {
        return SynchronizationResult.WriteFailed(0)
      }
      return SynchronizationResult.Applied(0, refreshPackages = initial.enabled == "1" || reset.changed)
    }
    if (openMiuiHomeActive) {
      val currentRaw = Settings.System.getString(resolver, KEY_MONOCHROME_COLOR)
      val current = MonetColorPolicy.parseColor(currentRaw)
      val marker = MonetColorPolicy.parseColor(Settings.Secure.getString(resolver, KEY_AUTO_COLOR))
      val keiHomeOwnedActive = Settings.System.getInt(resolver, KEY_MONOCHROME, 0) == 1 &&
        marker != null &&
        MonetColorPolicy.mayReplace(true, current, marker)
      if (keiHomeOwnedActive) {
        if (!Settings.Secure.putString(resolver, KEY_SUSPENDED_MONOCHROME, "1")) {
          return SynchronizationResult.WriteFailed(0)
        }
        if (!Settings.System.putInt(resolver, KEY_MONOCHROME, 0)) {
          Settings.Secure.putString(resolver, KEY_SUSPENDED_MONOCHROME, null)
          return SynchronizationResult.WriteFailed(0)
        }
        resolver.notifyChange(Settings.System.getUriFor(KEY_MONOCHROME), excludingObserver)
        val palette = publishMamlPalette(context, null, excludingObserver, stillCurrent)
        if (palette == GeneratedPalettePublication.Result.WRITE_FAILED) {
          return SynchronizationResult.WriteFailed(0)
        }
        previousPolicy = null
        return if (action != null) SynchronizationResult.NativeUnavailable else SynchronizationResult.Restored
      }
      if (action != null) return SynchronizationResult.NativeUnavailable
      return SynchronizationResult.Disabled
    }
    val resumingFromOpenHome = action == null &&
      suspendedForOpenHome &&
      initial.enabled != "1" &&
      MonetColorPolicy.parseColor(Settings.Secure.getString(resolver, KEY_AUTO_COLOR)) != null
    if (action == null && initial.enabled != "1" && !resumingFromOpenHome) {
      if (suspendedForOpenHome) Settings.Secure.putString(resolver, KEY_SUSPENDED_MONOCHROME, null)
      if (wallpaperChanged) ensureWallpaper(force = true)
      if (previousPolicy == null && !forceRefresh &&
        resetAck.matches(NativeMonetSocketBroker.latestProcess())
      ) {
        return SynchronizationResult.Disabled
      }
      if (transportUnavailable && (previousPolicy != null || lastExchangeNeedsRetry)) {
        return SynchronizationResult.NativeUnavailable
      }
      val reset = withdraw(context, excludingObserver, stillCurrent)
      if (!reset.acknowledged && (previousPolicy != null || lastExchangeNeedsRetry)) {
        return SynchronizationResult.NativeUnavailable
      }
      // The background remains stored when the toggle alone is turned off.
      // Keep its ownership marker so re-enabling can resume automatic colors.
      return if (reset.changed) SynchronizationResult.Restored else SynchronizationResult.Disabled
    }

    val wallpaper = ensureWallpaper(force = wallpaperChanged)
    // Compatibility comes from the live native resolver and its authenticated
    // policy ACK below. A launcher update must not require an APK hash allowlist.
    val customization = action?.customization ?: MonetCustomization.decode(initial.customization)
    val uiMode = context.resources.configuration.uiMode
    val colors = if (customization != null &&
      !(customization.source == os.kei.hyper.home.data.MonetSeedSource.SYSTEM_COLOR &&
        customization.paletteOverrides.isEmpty())
    ) {
      val seed = if (customization.source == os.kei.hyper.home.data.MonetSeedSource.SYSTEM_COLOR)
        readFrameworkPrimary50(context) else customization.seed(wallpaper)
      if (seed == null) return SynchronizationResult.NoPalette
      val systemDark = uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
        android.content.res.Configuration.UI_MODE_NIGHT_YES
      MonetSchemes.iconRolesForSeed(
        seed = seed,
        style = customization.style,
        overrides = customization.paletteOverrides,
        dark = systemDark,
        choice = customization,
      )?.takeIf { MonetColorPolicy.isLegiblePair(it.foreground, it.background) }
        ?.let { IconColors(it.foreground, it.background) }
        ?: return SynchronizationResult.NoColor
    } else {
      val palette = if (customization?.source == os.kei.hyper.home.data.MonetSeedSource.SYSTEM_COLOR) {
        readFrameworkPalette(context) ?: return SynchronizationResult.NoPalette
      } else {
        readPalette(context, resolver, stillCurrent) ?: return SynchronizationResult.NoPalette
      }
      MonetColorPolicy.selectPair(
        palette = palette,
        uiMode = uiMode,
        customization = customization,
      ) ?: return SynchronizationResult.NoColor
    }
    val selected = colors.background
    fun preserveSelection(denied: Set<String>): SynchronizationResult {
      val request = checkNotNull(action)
      var policy: Publication? = null
      val result = applyPreservedMonetSelection(request, selected, initial, actionStore,
        publishNative = {
          native.publish(context, colors.foreground, selected, denied).also { acknowledged ->
            if (acknowledged) {
              resetAck.invalidate()
              policy = Publication(colors, denied, native.acknowledgedProcess, resources.themeSignature, userId)
            }
          }
        },
        withdrawNative = {
          withdraw(context, excludingObserver) { actionCurrent() && actionStore.read() == initial }.acknowledged
        },
        publishPalette = { expected ->
          when (publishMamlPalette(context, colors, excludingObserver) {
            actionCurrent() && actionStore.read() == expected
          }) {
            GeneratedPalettePublication.Result.CHANGED, GeneratedPalettePublication.Result.UNCHANGED ->
              MonetAction.ApplyResult.APPLIED
            GeneratedPalettePublication.Result.SELECTION_CHANGED -> MonetAction.ApplyResult.SELECTION_CHANGED
            GeneratedPalettePublication.Result.NATIVE_UNAVAILABLE -> MonetAction.ApplyResult.NATIVE_UNAVAILABLE
            GeneratedPalettePublication.Result.WRITE_FAILED -> MonetAction.ApplyResult.WRITE_FAILED
          }
        }, isCurrent = actionCurrent)
      return when (result) {
        MonetAction.ApplyResult.APPLIED -> {
          if (initial.enabled == "1") {
            previousPolicy = policy
            resetAck.invalidate()
          }
          SynchronizationResult.Applied(selected, refreshPackages = initial.enabled == "1")
        }
        MonetAction.ApplyResult.WRITE_FAILED -> {
          withdraw(context, excludingObserver) {
            actionCurrent() && actionStore.read().enabled == initial.enabled
          }
          SynchronizationResult.WriteFailed(selected)
        }
        MonetAction.ApplyResult.SELECTION_CHANGED -> {
          if (policy != null) withdraw(context, excludingObserver, stillCurrent)
          SynchronizationResult.SelectionChanged
        }
        MonetAction.ApplyResult.NATIVE_UNAVAILABLE -> SynchronizationResult.NativeUnavailable
      }
    }
    if (action?.preserveEnabled == true && initial.enabled != "1") return preserveSelection(emptySet())
    val currentRaw = Settings.System.getString(resolver, KEY_MONOCHROME_COLOR)
    val current = MonetColorPolicy.parseColor(currentRaw)
    val marker = MonetColorPolicy.parseColor(Settings.Secure.getString(resolver, KEY_AUTO_COLOR))

    if (action == null && ((currentRaw != null && current == null) ||
      !MonetColorPolicy.mayReplace(true, current, marker))
    ) {
      if (transportUnavailable && (previousPolicy != null || lastExchangeNeedsRetry)) {
        return SynchronizationResult.NativeUnavailable
      }
      val reset = withdraw(context, excludingObserver, stillCurrent)
      if (!reset.acknowledged && (previousPolicy != null || lastExchangeNeedsRetry)) {
        return SynchronizationResult.NativeUnavailable
      }
      if (marker != null && stillCurrent()) {
        Settings.Secure.putString(resolver, KEY_AUTO_COLOR, null)
      }
      return if (reset.changed) SynchronizationResult.Restored else SynchronizationResult.Manual(current)
    }
    actionInterruption()?.let { return it }
    val denied = resources.deniedPackages(context, actionCurrent)
    actionInterruption()?.let { return it }
    // An explicit selection may have arrived while querying the wallpaper.
    if (action == null && (!stillCurrent() ||
      (!resumingFromOpenHome && Settings.System.getInt(resolver, KEY_MONOCHROME, 0) != 1) ||
      Settings.System.getString(resolver, KEY_MONOCHROME_COLOR) != currentRaw)
    ) {
      return SynchronizationResult.SelectionChanged
    }
    if (action?.preserveEnabled == true) return preserveSelection(denied)
    // A new Java generation must not darken the background while an older
    // native payload still renders a fixed black foreground.
    if (transportUnavailable && action == null) return SynchronizationResult.NativeUnavailable
    if (!native.publish(context, colors.foreground, colors.background, denied)) {
      return actionInterruption() ?: SynchronizationResult.NativeUnavailable
    }
    // Publishing authenticates the endpoint and waits for its ACK in the same exchange.
    val policy = Publication(colors, denied, native.acknowledgedProcess, resources.themeSignature, userId)
    val refreshPackages = policy.needsPackageRefresh(previousPolicy)
    resetAck.invalidate()
    var paletteChanged = false
    fun publishPalette(): SynchronizationResult? {
      val result = publishMamlPalette(context, colors, excludingObserver) {
        actionCurrent() && Settings.System.getInt(resolver, KEY_MONOCHROME, 0) == 1 &&
          MonetColorPolicy.parseColor(Settings.System.getString(resolver, KEY_MONOCHROME_COLOR)) == selected &&
          MonetColorPolicy.parseColor(Settings.Secure.getString(resolver, KEY_AUTO_COLOR)) == selected
      }
      return when (result) {
        GeneratedPalettePublication.Result.CHANGED -> { paletteChanged = true; null }
        GeneratedPalettePublication.Result.UNCHANGED -> null
        GeneratedPalettePublication.Result.SELECTION_CHANGED -> SynchronizationResult.SelectionChanged
        GeneratedPalettePublication.Result.NATIVE_UNAVAILABLE -> SynchronizationResult.NativeUnavailable
        GeneratedPalettePublication.Result.WRITE_FAILED -> {
          withdraw(context, excludingObserver, stillCurrent)
          SynchronizationResult.WriteFailed(selected)
        }
      }
    }
    if (action != null) {
      val applyResult = MonetAction.applyAcknowledged(
        action, selected, initial, actionStore, nativeAcknowledged = true,
        publish = { expected ->
          when (publishMamlPalette(context, colors, excludingObserver) {
            actionCurrent() && actionStore.read() == expected
          }) {
            GeneratedPalettePublication.Result.CHANGED -> {
              paletteChanged = true
              MonetAction.ApplyResult.APPLIED
            }
            GeneratedPalettePublication.Result.UNCHANGED -> MonetAction.ApplyResult.APPLIED
            GeneratedPalettePublication.Result.SELECTION_CHANGED -> MonetAction.ApplyResult.SELECTION_CHANGED
            GeneratedPalettePublication.Result.NATIVE_UNAVAILABLE -> MonetAction.ApplyResult.NATIVE_UNAVAILABLE
            GeneratedPalettePublication.Result.WRITE_FAILED -> MonetAction.ApplyResult.WRITE_FAILED
          }
        },
        isCurrent = actionCurrent,
      )
      return when (applyResult) {
        MonetAction.ApplyResult.APPLIED -> {
          if (suspendedForOpenHome) Settings.Secure.putString(resolver, KEY_SUSPENDED_MONOCHROME, null)
          previousPolicy = policy
          resetAck.invalidate()
          SynchronizationResult.Applied(selected, refreshPackages = true)
        }
        MonetAction.ApplyResult.WRITE_FAILED -> {
          withdraw(context, excludingObserver, stillCurrent)
          SynchronizationResult.WriteFailed(selected)
        }
        MonetAction.ApplyResult.SELECTION_CHANGED -> {
          withdraw(context, excludingObserver, stillCurrent)
          SynchronizationResult.SelectionChanged
        }
        MonetAction.ApplyResult.NATIVE_UNAVAILABLE -> SynchronizationResult.NativeUnavailable
      }
    }
    if (!stillCurrent() || Settings.System.getString(resolver, KEY_MONOCHROME_COLOR) != currentRaw) {
      withdraw(context, excludingObserver, stillCurrent)
      return SynchronizationResult.SelectionChanged
    }
    if (resumingFromOpenHome) {
      val latestRequest = MonetAction.read(actionPreferences)
      val newerDisablePending = latestRequest != null &&
        latestRequest.enabled == false &&
        !latestRequest.preserveEnabled &&
        MonetAction.pending(latestRequest, userId, actionStore.read(), System.currentTimeMillis()) == latestRequest
      if (newerDisablePending) {
        withdraw(context, excludingObserver, stillCurrent)
        return SynchronizationResult.SelectionChanged
      }
      if (!Settings.System.putInt(resolver, KEY_MONOCHROME_COLOR, selected)) {
        withdraw(context, excludingObserver, stillCurrent)
        return SynchronizationResult.WriteFailed(selected)
      }
      if (!Settings.Secure.putString(resolver, KEY_AUTO_COLOR, selected.toString())) {
        // Restore prior color while KEY_MONOCHROME is still 0 so automatic ownership stays intact.
        Settings.System.putString(resolver, KEY_MONOCHROME_COLOR, currentRaw)
        withdraw(context, excludingObserver, stillCurrent)
        return SynchronizationResult.WriteFailed(selected)
      }
      if (!Settings.System.putInt(resolver, KEY_MONOCHROME, 1)) {
        withdraw(context, excludingObserver, stillCurrent)
        return SynchronizationResult.WriteFailed(selected)
      }
      Settings.Secure.putString(resolver, KEY_SUSPENDED_MONOCHROME, null)
      publishPalette()?.let { return it }
      previousPolicy = policy
      resetAck.invalidate()
      resolver.notifyChange(Settings.System.getUriFor(KEY_MONOCHROME), excludingObserver)
      resolver.notifyChange(Settings.System.getUriFor(KEY_MONOCHROME_COLOR), excludingObserver)
      return SynchronizationResult.Applied(selected, refreshPackages = true)
    }
    val changed = previousPolicy != policy
    if (current == selected && marker == current) {
      publishPalette()?.let { return it }
      previousPolicy = policy
      resetAck.invalidate()
      if (changed) resolver.notifyChange(Settings.System.getUriFor(KEY_MONOCHROME_COLOR), excludingObserver)
      return if (changed || paletteChanged) SynchronizationResult.Applied(selected, refreshPackages || paletteChanged)
      else SynchronizationResult.Unchanged(selected)
    }
    if (!Settings.System.putInt(resolver, KEY_MONOCHROME_COLOR, selected)) {
      withdraw(context, excludingObserver, stillCurrent)
      return SynchronizationResult.WriteFailed(selected)
    }
    // This marker is private to KeiHome and is only used to avoid replacing
    // a later user-selected color.
    if (!Settings.Secure.putString(resolver, KEY_AUTO_COLOR, selected.toString())) {
      withdraw(context, excludingObserver, stillCurrent)
      return SynchronizationResult.WriteFailed(selected)
    }
    publishPalette()?.let { return it }
    previousPolicy = policy
    resetAck.invalidate()
    resolver.notifyChange(Settings.System.getUriFor(KEY_MONOCHROME_COLOR), excludingObserver)
    return SynchronizationResult.Applied(selected, refreshPackages || paletteChanged)
  }

  private fun publishMamlPalette(
    context: Context, colors: IconColors?, excludingObserver: ContentObserver?, isCurrent: () -> Boolean,
  ): GeneratedPalettePublication.Result {
    val resolver = context.contentResolver
    return GeneratedPalettePublication.publish(colors, nativeAcknowledged = true,
      store = object : GeneratedPalettePublication.Store {
        override fun read(key: String): String? = Settings.System.getString(resolver, key)
        override fun write(key: String, value: String) = Settings.System.putString(resolver, key, value)
        override fun notifyChanged(key: String) {
          resolver.notifyChange(Settings.System.getUriFor(key), excludingObserver)
          if (key == os.kei.hyper.home.iconpack.NativePaletteIcon.STATE_KEY) {
            CrossSurfaceIconEvents.publishPaletteChanged(context)
          }
        }
      }, isCurrent = isCurrent)
  }

  private data class WithdrawResult(val acknowledged: Boolean, val changed: Boolean)

  private fun withdraw(
    context: Context, excludingObserver: ContentObserver?, isCurrent: () -> Boolean,
  ): WithdrawResult {
    if (!isCurrent()) return WithdrawResult(false, false)
    val hadReset = resetAck.beginWithdrawal { if (native.disable(context)) native.acknowledgedProcess else null }
      ?: return WithdrawResult(false, false)
    val palette = publishMamlPalette(context, null, excludingObserver, isCurrent)
    if (palette == GeneratedPalettePublication.Result.SELECTION_CHANGED ||
      palette == GeneratedPalettePublication.Result.NATIVE_UNAVAILABLE || !isCurrent()) return WithdrawResult(false, false)
    if (palette == GeneratedPalettePublication.Result.WRITE_FAILED) throw IOException("Could not disable generated icon palette")
    val changed = previousPolicy != null || !hadReset ||
      palette == GeneratedPalettePublication.Result.CHANGED
    if (changed) context.contentResolver.notifyChange(
      Settings.System.getUriFor(KEY_MONOCHROME_COLOR), excludingObserver,
    )
    previousPolicy = null
    resetAck.acknowledge(native.acknowledgedProcess)
    return WithdrawResult(true, changed)
  }

  private fun currentUserId(): Int? = try {
    (NativeMonetPlatformMembers.currentUser.invoke(null) as? Int)
      ?.takeIf { it >= 0 }
  } catch (_: Exception) {
    null
  }

  private fun contextForUser(base: Context, userId: Int): Context? = try {
    val user = NativeMonetPlatformMembers.userHandle.invoke(null, userId)
    NativeMonetPlatformMembers.userContext.invoke(base, user, 0) as? Context
  } catch (_: Exception) {
    null
  }

  private fun readPalette(
    context: Context,
    resolver: android.content.ContentResolver,
    isCurrent: () -> Boolean,
  ): Map<String, Int>? =
    readLauncherPalette(resolver, isCurrent) ?: readFrameworkPalette(context).takeIf { isCurrent() }

  private fun readLauncherPalette(
    resolver: android.content.ContentResolver,
    isCurrent: () -> Boolean,
  ): Map<String, Int>? {
    val cancellation = CancellationSignal()
    paletteQuery.set(cancellation)
    try {
      if (!isCurrent()) throw OperationCanceledException()
      val raw = resolver.query(PALETTE_URI, null, null, null, null, cancellation)?.use { cursor ->
        if (!cursor.moveToFirst()) null
        else {
          val result = cursor.getColumnIndex("result")
          if (result < 0) null else cursor.getString(result)
        }
      }
      if (!isCurrent()) throw OperationCanceledException()
      return raw?.let { parseMonetPaletteJson(it) }
        ?.flatMap { family ->
          family.colors.mapNotNull { color ->
            color.tone?.let { tone -> "${family.name}$tone" to color.value }
          }
        }
        ?.toMap()
        ?.takeIf { it.isNotEmpty() }
    } catch (cancelled: OperationCanceledException) {
      throw cancelled
    } catch (_: Exception) {
      return null
    } finally {
      paletteQuery.compareAndSet(cancellation, null)
    }
  }

  @Volatile private var cachedFrameworkPaletteIds: List<Pair<String, Int>>? = null

  private fun frameworkPaletteIds(context: Context): List<Pair<String, Int>> {
    cachedFrameworkPaletteIds?.let { return it }
    val tones = listOf(
      1000 to 0, 900 to 10, 800 to 20, 700 to 30, 600 to 40, 500 to 50,
      400 to 60, 300 to 70, 200 to 80, 100 to 90, 50 to 95, 10 to 99, 0 to 100,
    )
    val families = listOf(
      "primary" to "system_accent1",
      "secondary" to "system_accent2",
      "tertiary" to "system_accent3",
      "neutral" to "system_neutral1",
      "neutral-variant" to "system_neutral2",
    )
    val resolved = buildList(families.size * tones.size) {
      for ((name, prefix) in families) {
        for ((suffix, tone) in tones) {
          val id = context.resources.getIdentifier("${prefix}_$suffix", "color", "android")
          if (id != 0) add("${name}$tone" to id)
        }
      }
    }
    if (resolved.isNotEmpty()) cachedFrameworkPaletteIds = resolved
    return resolved
  }

  private fun readFrameworkPrimary50(context: Context): Int? = try {
    val id = frameworkPaletteIds(context).firstOrNull { it.first == "primary50" }?.second ?: 0
    if (id == 0) null else context.resources.getColor(id, context.theme)
  } catch (_: Throwable) {
    null
  }

  private fun readFrameworkPalette(context: Context): Map<String, Int>? {
    return try {
      val ids = frameworkPaletteIds(context)
      if (ids.isEmpty()) return null
      val out = LinkedHashMap<String, Int>(ids.size)
      for ((key, id) in ids) {
        try {
          out[key] = context.resources.getColor(id, context.theme)
        } catch (_: Throwable) {}
      }
      out.takeIf { it.isNotEmpty() }
    } catch (_: Throwable) {
      null
    }
  }

  internal sealed interface SynchronizationResult {
    // Class names are obfuscated in Release; log the same state names in every variant.
    val diagnosticName: String get() = when (this) {
      Disabled -> "Disabled"
      Unsupported -> "Unsupported"
      NativeUnavailable -> "NativeUnavailable"
      Restored -> "Restored"
      NoPalette -> "NoPalette"
      NoColor -> "NoColor"
      SelectionChanged -> "SelectionChanged"
      is Manual -> "Manual"
      is Unchanged -> "Unchanged"
      is Applied -> "Applied"
      is WriteFailed -> "WriteFailed"
    }

    data object Disabled : SynchronizationResult
    data object Unsupported : SynchronizationResult
    data object NativeUnavailable : SynchronizationResult
    data object Restored : SynchronizationResult
    data object NoPalette : SynchronizationResult
    data object NoColor : SynchronizationResult
    data object SelectionChanged : SynchronizationResult
    data class Manual(val color: Int?) : SynchronizationResult
    data class Unchanged(val color: Int) : SynchronizationResult
    data class Applied(val color: Int, val refreshPackages: Boolean) : SynchronizationResult
    data class WriteFailed(val color: Int) : SynchronizationResult
  }

  private companion object {
    val PALETTE_URI: Uri = Uri.parse("content://com.miui.launcher.wallpaper.palette")
    const val KEY_MONOCHROME = "key_monochrome"
    const val KEY_MONOCHROME_COLOR = "key_monochrome_color"
    const val KEY_AUTO_COLOR = "keihome_monet_auto_color"
    const val KEY_SUSPENDED_MONOCHROME = "keihome_monet_suspended_for_open_home"
    const val AUTO_ENABLE_RETRY_COOLDOWN_MS = 60_000L
  }
}

internal fun formatLauncherHandshakeDiagnostic(
  state: NativeRuntimeState,
  process: NativeMonetProcessIdentity?,
  capabilities: Int?,
): String =
  "launcher state=$state pid=${process?.pid ?: 0} start=${process?.startTicks ?: 0} " +
    "caps=${capabilities?.let { "0x${it.toUInt().toString(16)}" } ?: "none"} " +
    "recentsWb=${capabilities?.let { (it and LauncherRuntimeCapabilities.RECENTS_WHITE_BACKING) != 0 } ?: "unknown"}"

internal fun composeUnavailableDiagnostic(
  activeUser: Int?,
  greeting: NativeMonetGreeting?,
  transport: String?,
  broker: String?,
  install: String?,
): String? = when {
  activeUser == null -> "Foreground user unavailable"
  greeting?.monetAvailable == false -> NativeRuntimeDiagnostic.MONET_CAPABILITY_UNAVAILABLE
  else -> listOfNotNull(transport, broker, install)
    .map { it.trim() }
    .filter { it.isNotEmpty() }
    .distinct()
    .joinToString("; ")
    .take(256)
    .ifBlank { null }
}

/** Actual explicit-color transaction, shared by on/off paths without ever writing the toggle. */
internal fun applyPreservedMonetSelection(
  request: MonetActionRequest, color: Int, initial: MonetAction.Selection, store: MonetAction.Store,
  publishNative: () -> Boolean, withdrawNative: () -> Boolean,
  publishPalette: (MonetAction.Selection) -> MonetAction.ApplyResult,
  isCurrent: () -> Boolean,
): MonetAction.ApplyResult {
  require(request.preserveEnabled)
  if (!MonetAction.isUnconsumed(request, initial)) return MonetAction.ApplyResult.SELECTION_CHANGED
  MonetAction.checkSelection(request, initial, store, isCurrent)?.let { return it }
  val enabled = initial.enabled == "1"
  val acknowledged = if (enabled) publishNative() else withdrawNative()
  MonetAction.checkSelection(request, initial, store, isCurrent)?.let { return it }
  return MonetAction.applyPreservingEnabled(request, color, initial, store, acknowledged,
    publish = { expected -> if (enabled) publishPalette(expected) else MonetAction.ApplyResult.APPLIED },
    isCurrent = isCurrent)
}

internal class MonetResetAcknowledgement {
  private var lastResetProcess: NativeMonetProcessIdentity? = null

  // A failed disable leaves the prior ACK intact, but cannot acknowledge the current request.
  fun beginWithdrawal(disable: () -> NativeMonetProcessIdentity?): Boolean? {
    val process = disable() ?: return null
    return matches(process).also { invalidate() }
  }

  fun matches(process: NativeMonetProcessIdentity?) = process != null && process == lastResetProcess
  fun invalidate() { lastResetProcess = null }
  fun acknowledge(process: NativeMonetProcessIdentity?) { lastResetProcess = process }
}

/** Confirmed changes and recovery from uncertain writes reconcile icons; normal renewals do not. */
internal class ThemeMaterialLease : PolicyLease {
  override fun invalidate() = lease.invalidate()

  override fun isExpiredFor(process: NativeMonetProcessIdentity?, userId: Int?, nowElapsed: Long) =
    lease.isExpiredFor(process, userId, nowElapsed)

  private val lease = LauncherPolicyLease<Boolean>(
    isActiveValue = { it },
    notifyOnFirstAck = false,
  )

  fun hasAcknowledgement(userId: Int, nowElapsed: Long) = lease.hasAcknowledgement(userId, nowElapsed)

  /** exchange reports attempted writes on this caller's thread before returning or throwing. */
  fun synchronize(
    enabled: Boolean,
    userId: Int,
    nowElapsed: () -> Long,
    isCurrent: () -> Boolean,
    expires: () -> Boolean = { true },
    exchange: (onWriteAttempted: () -> Unit) -> NativeMonetProcessIdentity?,
  ): Boolean = lease.synchronize(enabled, userId, nowElapsed, isCurrent, expires, exchange)
}
