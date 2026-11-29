package os.kei.hyper.home.xposed

import java.util.IdentityHashMap
import os.kei.hyper.home.data.WallpaperDimStrengths
import os.kei.hyper.home.data.wallpaperOverlayDimAlpha

internal data class WallpaperConnectorDescriptor<Token>(
  val token: Token?,
  val destination: Int,
  val wallpaperDimAmount: Float,
  val temporaryDimAmount: Float,
) {
  val engineBaseline: Float
    get() = maxOf(wallpaperDimAmount, temporaryDimAmount).coerceIn(0f, 1f)
}

internal sealed interface WallpaperKeyguardAction<Token> {
  data class OverlayUpdates<Token>(val updates: Map<Token, Float>) : WallpaperKeyguardAction<Token>
  data class LegacyDimApplies<Token>(val targets: List<Pair<Int, Float>>) : WallpaperKeyguardAction<Token>
  data object None : WallpaperKeyguardAction<Nothing>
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
  @Volatile var keyguard: Boolean? = null
    private set
  var applied: Boolean = false
    private set

  fun adjustedAmount(
    destination: Int,
    baseline: Float,
    ownerUserId: Int,
    current: WallpaperDimStrengths = strengths,
  ): Float {
    if (current == WallpaperDimStrengths.Off || ownerUserId != targetUserId) return baseline
    val lock = when (destination) {
      FLAG_SYSTEM -> false
      FLAG_LOCK -> true
      FLAG_SHARED -> keyguard == true
      else -> return baseline
    }
    return current.effectiveAmount(lock, baseline)
  }

  fun onKeyguardTransition(
    currentUserId: Int,
    locked: Boolean,
    connectors: List<WallpaperConnectorDescriptor<Token>>,
  ): WallpaperKeyguardAction<Token> {
    val previous = keyguard
    keyguard = locked
    val current = strengths
    if (previous == locked || current.home == current.lock || currentUserId != targetUserId) {
      @Suppress("UNCHECKED_CAST")
      return WallpaperKeyguardAction.None as WallpaperKeyguardAction<Token>
    }
    if (overlayMode) {
      val updates = IdentityHashMap<Token, Float>()
      for (connector in connectors) {
        if (connector.destination != FLAG_SHARED) continue
        val engineBaseline = connector.engineBaseline
        val next = current.effectiveAmount(locked, engineBaseline)
        if (next != current.effectiveAmount(previous == true, engineBaseline)) {
          connector.token?.let { binder ->
            updates[binder] = wallpaperOverlayDimAlpha(next, engineBaseline)
          }
        }
      }
      if (updates.isEmpty()) {
        @Suppress("UNCHECKED_CAST")
        return WallpaperKeyguardAction.None as WallpaperKeyguardAction<Token>
      }
      return WallpaperKeyguardAction.OverlayUpdates(updates)
    }
    val legacyTargets = ArrayList<Pair<Int, Float>>()
    for ((index, connector) in connectors.withIndex()) {
      if (connector.destination != FLAG_SHARED) continue
      val next = current.effectiveAmount(locked, connector.wallpaperDimAmount)
      if (next != current.effectiveAmount(previous == true, connector.wallpaperDimAmount)) {
        legacyTargets += index to next
      }
    }
    if (legacyTargets.isEmpty()) {
      @Suppress("UNCHECKED_CAST")
      return WallpaperKeyguardAction.None as WallpaperKeyguardAction<Token>
    }
    return WallpaperKeyguardAction.LegacyDimApplies(legacyTargets)
  }

  /**
   * Transitions strengths atomically under caller's lock, rolling back if [applyConnectors] throws.
   * Returns an overlay alpha snapshot when in [overlayMode] and sync is required, or null otherwise.
   */
  fun runUpdate(
    currentUserId: Int,
    nextStrengths: WallpaperDimStrengths,
    force: Boolean,
    initialKeyguard: Boolean?,
    applyConnectors: (
      previous: WallpaperDimStrengths,
      firstApply: Boolean,
      reapply: Boolean,
      recordOverlay: (Token, Float) -> Unit,
    ) -> Unit,
  ): IdentityHashMap<Token, Float>? {
    if (currentUserId != targetUserId) return null
    val previous = strengths
    if (applied && previous == nextStrengths && (!force || nextStrengths == WallpaperDimStrengths.Off)) {
      return null
    }
    if (keyguard == null && initialKeyguard != null) keyguard = initialKeyguard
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

/**
 * Pure-Kotlin overlay lifecycle tracker unifying full reconciliation ([pruneMissing] = true)
 * and partial token updates ([pruneMissing] = false) for wallpaper dim ColorLayers.
 */
internal class WallpaperOverlayTracker<Token, Parent, Layer>(
  private val parentIdentity: (Parent) -> Any,
  private val isLayerValid: (Layer) -> Boolean,
) {
  private class Entry<Parent, Layer>(
    val parentKey: Any,
    val layer: Layer,
    var alpha: Float,
  )

  private val entries = IdentityHashMap<Token, Entry<Parent, Layer>>()

  val size: Int get() = entries.size

  fun reconcile(
    targets: Map<Token, Float>,
    pruneMissing: Boolean,
    resolveParents: (Collection<Token>) -> Map<Token, Parent>,
    createLayer: (Parent) -> Layer?,
    commit: (toApply: List<Pair<Layer, Float>>, toRelease: List<Layer>) -> Unit,
  ) {
    if (pruneMissing) {
      val activeTokens = IdentityHashMap<Token, Float>(targets.size)
      for ((token, alpha) in targets) {
        if (alpha > 0f) activeTokens[token] = alpha
      }
      if (activeTokens.isEmpty()) {
        clear(commit)
        return
      }
      val resolved = resolveParents(activeTokens.keys)
      val toApply = ArrayList<Pair<Layer, Float>>()
      val toRelease = ArrayList<Layer>()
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
      commit(toApply, toRelease)
      return
    }

    if (targets.isEmpty()) return
    val needed = ArrayList<Token>()
    for ((token, alpha) in targets) {
      if (alpha > 0f) needed += token
    }
    val resolved = if (needed.isNotEmpty()) resolveParents(needed) else emptyMap()
    val toApply = ArrayList<Pair<Layer, Float>>()
    val toRelease = ArrayList<Layer>()
    for ((token, alpha) in targets) {
      val existing = entries[token]
      if (alpha <= 0f) {
        if (existing != null) {
          toRelease += existing.layer
          entries.remove(token)
        }
        continue
      }
      val parent = resolved[token]
      if (parent == null) {
        if (existing != null && !isLayerValid(existing.layer)) {
          toRelease += existing.layer
          entries.remove(token)
        }
        continue
      }
      val key = parentIdentity(parent)
      if (existing != null && existing.parentKey === key && isLayerValid(existing.layer)) {
        if (existing.alpha != alpha) {
          existing.alpha = alpha
          toApply += existing.layer to alpha
        }
      } else {
        if (existing != null) {
          toRelease += existing.layer
          entries.remove(token)
        }
        val layer = createLayer(parent) ?: continue
        entries[token] = Entry(key, layer, alpha)
        toApply += layer to alpha
      }
    }
    commit(toApply, toRelease)
  }

  fun clear(commit: (toApply: List<Pair<Layer, Float>>, toRelease: List<Layer>) -> Unit) {
    if (entries.isEmpty()) return
    val toRelease = ArrayList<Layer>(entries.size)
    for (entry in entries.values) toRelease += entry.layer
    entries.clear()
    commit(emptyList(), toRelease)
  }
}
