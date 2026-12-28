package os.kei.hyper.home.xposed

import java.util.IdentityHashMap
import os.kei.hyper.home.data.WallpaperDimScene
import os.kei.hyper.home.data.WallpaperDimStrengths

internal const val WALLPAPER_DIM_CHANGED = "os.kei.hyper.home.action.WALLPAPER_DIM_CHANGED"
internal const val WALLPAPER_DIM_SYNC_REQUEST = "os.kei.hyper.home.action.WALLPAPER_DIM_SYNC_REQUEST"
internal const val WALLPAPER_DIM_PERMISSION = "android.permission.SET_WALLPAPER_DIM_AMOUNT"
internal const val EXTRA_WALLPAPER_DIM_ENABLED = "enabled"
internal const val EXTRA_WALLPAPER_DIM_LOCK = "lock_amount"
internal const val EXTRA_WALLPAPER_DIM_AOD = "aod_amount"
internal const val EXTRA_WALLPAPER_DIM_SEQ = "seq"

internal data class WallpaperConnectorDescriptor<Token>(
  val token: Token?,
  val destination: Int,
  val wallpaperDimAmount: Float,
  val temporaryDimAmount: Float,
  val displayId: Int = 0,
) {
  val engineBaseline: Float
    get() = maxOf(wallpaperDimAmount, temporaryDimAmount).coerceIn(0f, 1f)
}

internal data class SystemUiWallpaperDimState(
  val enabled: Boolean,
  val lockAmount: Float,
  val aodAmount: Float,
  val seq: Long,
) {
  companion object {
    fun from(enabled: Boolean, strengths: WallpaperDimStrengths, baseline: Float, seq: Long) =
      if (!enabled) SystemUiWallpaperDimState(false, 0f, 0f, seq)
      else SystemUiWallpaperDimState(
        true,
        strengths.effectiveAmount(WallpaperDimScene.LOCK, baseline),
        strengths.effectiveAmount(WallpaperDimScene.AOD, baseline),
        seq,
      )
  }
}

/**
 * Pure-Kotlin state machine unifying overlay and legacy dimming decisions for
 * [WallpaperSurfaceDimming]. Synchronized externally under WallpaperManagerService's lock.
 */
internal class WallpaperDimStateMachine<Token>(
  val overlayMode: Boolean,
  private val targetUserId: Int = 0,
) {
  @Volatile var strengths: WallpaperDimStrengths = WallpaperDimStrengths.Off
    private set
  @Volatile var keyguardLocked: Boolean? = null
    private set
  var keyguardEpoch: Long = 0L
    private set
  private val dozingDisplays = HashSet<Int>()
  var applied: Boolean = false
    private set

  fun setDisplayDozing(displayId: Int, dozing: Boolean): Boolean =
    if (dozing) dozingDisplays.add(displayId) else dozingDisplays.remove(displayId)

  fun sceneFor(displayId: Int, destination: Int): WallpaperDimScene? = when (destination) {
    FLAG_SYSTEM -> WallpaperDimScene.HOME
    FLAG_LOCK -> if (displayId in dozingDisplays) WallpaperDimScene.AOD else WallpaperDimScene.LOCK
    FLAG_SHARED -> when {
      displayId in dozingDisplays -> WallpaperDimScene.AOD
      keyguardLocked == true -> WallpaperDimScene.LOCK
      else -> WallpaperDimScene.HOME
    }
    else -> null
  }

  fun adjustedAmount(
    destination: Int,
    baseline: Float,
    ownerUserId: Int,
    displayId: Int = 0,
    current: WallpaperDimStrengths = strengths,
  ): Float = effectiveAmount(sceneFor(displayId, destination), baseline, ownerUserId, current)

  fun onKeyguardTransition(
    currentUserId: Int,
    locked: Boolean,
    connectors: List<WallpaperConnectorDescriptor<Token>>,
  ): List<Pair<Int, Float>> {
    if (keyguardLocked == locked) return emptyList()
    return transition(currentUserId, connectors, { it.destination == FLAG_SHARED }) {
      keyguardLocked = locked
      keyguardEpoch += 1L
    }
  }

  fun onDisplayDozeChanged(
    currentUserId: Int,
    displayId: Int,
    dozing: Boolean,
    connectors: List<WallpaperConnectorDescriptor<Token>>,
  ): List<Pair<Int, Float>> {
    if ((displayId in dozingDisplays) == dozing) return emptyList()
    return transition(currentUserId, connectors, {
      it.displayId == displayId && (it.destination == FLAG_LOCK || it.destination == FLAG_SHARED)
    }) {
      setDisplayDozing(displayId, dozing)
    }
  }

  private inline fun transition(
    currentUserId: Int,
    connectors: List<WallpaperConnectorDescriptor<Token>>,
    affects: (WallpaperConnectorDescriptor<Token>) -> Boolean,
    changeScene: () -> Unit,
  ): List<Pair<Int, Float>> {
    val previous = connectors.map { sceneFor(it.displayId, it.destination) }
    changeScene()
    val changed = ArrayList<Pair<Int, Float>>()
    for ((index, connector) in connectors.withIndex()) {
      if (!affects(connector)) continue
      val baseline = connector.engineBaseline
      val before = effectiveAmount(previous[index], baseline, currentUserId, strengths)
      val after = adjustedAmount(connector.destination, baseline, currentUserId, connector.displayId)
      if (before != after) changed += index to after
    }
    return changed
  }

  fun systemUiState(
    currentUserId: Int,
    enabled: Boolean,
    connectors: List<WallpaperConnectorDescriptor<Token>>,
    fallbackBaseline: Float,
    seq: Long,
  ): SystemUiWallpaperDimState {
    val primary = connectors.filter { it.displayId == 0 }
    val baseline = primary.filter { it.destination == FLAG_LOCK }.maxOfOrNull { it.engineBaseline }
      ?: primary.filter { it.destination == FLAG_SHARED }.maxOfOrNull { it.engineBaseline }
      ?: fallbackBaseline
    return SystemUiWallpaperDimState.from(enabled && currentUserId == targetUserId, strengths, baseline, seq)
  }

  private fun effectiveAmount(
    scene: WallpaperDimScene?,
    baseline: Float,
    ownerUserId: Int,
    current: WallpaperDimStrengths,
  ): Float = if (scene == null || current == WallpaperDimStrengths.Off || ownerUserId != targetUserId) baseline
    else current.effectiveAmount(scene, baseline)

  /**
   * Transitions strengths atomically under caller's lock, rolling back if [applyConnectors] throws.
   * Returns an overlay alpha snapshot when in [overlayMode] and sync is required, or null otherwise.
   */
  fun runUpdate(
    currentUserId: Int,
    nextStrengths: WallpaperDimStrengths,
    force: Boolean,
    initialKeyguard: Boolean?,
    resampleKeyguard: Boolean = false,
    keyguardSampleEpoch: Long = keyguardEpoch,
    applyConnectors: (
      previous: WallpaperDimStrengths,
      firstApply: Boolean,
      reapply: Boolean,
      recordOverlay: (Token, Float) -> Unit,
    ) -> Unit,
  ): IdentityHashMap<Token, Float>? {
    if (currentUserId != targetUserId) return null
    val previous = strengths
    if (applied && previous == nextStrengths && !force) {
      return null
    }
    if ((keyguardLocked == null || resampleKeyguard) &&
      initialKeyguard != null && keyguardSampleEpoch == keyguardEpoch
    ) {
      keyguardLocked = initialKeyguard
    }
    val firstApply = !applied
    val reapply = force || !applied
    strengths = nextStrengths
    val snapshot = if (overlayMode) IdentityHashMap<Token, Float>() else null
    try {
      applyConnectors(previous, firstApply, reapply) { token, alpha ->
        snapshot?.put(token, alpha)
      }
      applied = true
      return snapshot
    } catch (failure: Exception) {
      strengths = previous
      applied = false
      throw failure
    }
  }

  companion object {
    const val FLAG_SYSTEM = 1
    const val FLAG_LOCK = 2
    const val FLAG_SHARED = FLAG_SYSTEM or FLAG_LOCK
  }
}

/** Reconciles the current set of wallpaper dim ColorLayers and their parent surfaces. */
internal class WallpaperOverlayTracker<Token, Parent, Layer>(
  private val parentIdentity: (Parent) -> Any,
  private val isLayerValid: (Layer) -> Boolean,
) {
  private class Entry<Layer>(
    val parentKey: Any,
    val layer: Layer,
    var alpha: Float,
  )

  private val entries = IdentityHashMap<Token, Entry<Layer>>()

  val size: Int get() = entries.size

  fun reconcile(
    targets: Map<Token, Float>,
    resolveParents: (Collection<Token>) -> Map<Token, Parent>,
    createLayer: (Parent) -> Layer?,
    commit: (toApply: List<Pair<Layer, Float>>, toRelease: List<Layer>) -> Unit,
    underParentLock: (() -> Unit) -> Unit = { it() },
  ) {
    val activeTokens = IdentityHashMap<Token, Float>(targets.size)
    for ((token, alpha) in targets) {
      if (alpha > 0f) activeTokens[token] = alpha
    }
    if (activeTokens.isEmpty()) {
      clear(commit)
      return
    }
    val toApply = ArrayList<Pair<Layer, Float>>()
    val toRelease = ArrayList<Layer>()
    try {
      underParentLock {
        val resolved = resolveParents(activeTokens.keys)
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
          val (token, existing) = iterator.next()
          val alpha = activeTokens[token]
          val resolvedParent = resolved[token]
          if (alpha == null || alpha <= 0f || resolvedParent == null ||
            existing.parentKey !== parentIdentity(resolvedParent) || !isLayerValid(existing.layer)
          ) {
            toRelease += existing.layer
            iterator.remove()
          }
        }
        for ((token, alpha) in activeTokens) {
          val parent = resolved[token] ?: continue
          val existing = entries[token]
          if (existing != null) {
            if (existing.alpha != alpha) {
              existing.alpha = alpha
              toApply += existing.layer to alpha
            }
          } else {
            val layer = createLayer(parent) ?: continue
            entries[token] = Entry(parentIdentity(parent), layer, alpha)
            toApply += layer to alpha
          }
        }
      }
    } finally {
      if (toApply.isNotEmpty() || toRelease.isNotEmpty()) {
        commit(toApply, toRelease)
      }
    }
  }

  fun clear(commit: (toApply: List<Pair<Layer, Float>>, toRelease: List<Layer>) -> Unit) {
    if (entries.isEmpty()) return
    val toRelease = ArrayList<Layer>(entries.size)
    for (entry in entries.values) toRelease += entry.layer
    entries.clear()
    commit(emptyList(), toRelease)
  }
}
