package os.kei.hyper.home.ui.components

import androidx.compose.animation.CapturedAnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import os.kei.hyper.home.R
import top.yukonga.miuix.kmp.anim.folmeSpring
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.icon.symbol.Copy
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Shared MIUIX OS4 motion vocabulary powered by Folme springs and Compose 1.13 captured transitions. */
internal object Os4Motion {
  fun sizeSpring(): SpringSpec<IntSize> =
    folmeSpring(damping = 0.9f, response = 0.38f, visibilityThreshold = IntSize(1, 1))

  fun revealSpring(): SpringSpec<IntSize> =
    folmeSpring(damping = 0.92f, response = 0.34f, visibilityThreshold = IntSize(1, 1))

  fun colorSpring(): SpringSpec<Color> =
    folmeSpring(damping = 0.95f, response = 0.32f)

  fun stateSpring(): SpringSpec<Float> =
    folmeSpring(damping = 0.88f, response = 0.32f, visibilityThreshold = 0.001f)

  fun expandVertical(): EnterTransition =
    expandVertically(revealSpring(), expandFrom = Alignment.Top) + fadeIn(tween(180))

  fun shrinkVertical(): ExitTransition =
    shrinkVertically(revealSpring(), shrinkTowards = Alignment.Top) + fadeOut(tween(140))
}

/** Smooth vertical disclosure backed by CapturedAnimatedVisibility to avoid exit recomposition flicker. */
@Composable
internal fun Os4AnimatedVisibility(
  visible: Boolean,
  modifier: Modifier = Modifier,
  enter: EnterTransition = Os4Motion.expandVertical(),
  exit: ExitTransition = Os4Motion.shrinkVertical(),
  label: String = "os4-visibility",
  content: @Composable () -> Unit,
) {
  CapturedAnimatedVisibility(
    visible = visible,
    modifier = modifier,
    enter = enter,
    exit = exit,
    label = label,
    content = content,
  )
}

/** Smooth container height reflow aligned with MIUIX sheet/card Folme physics. */
internal fun Modifier.os4ContentSize(): Modifier = animateContentSize(Os4Motion.sizeSpring())

/**
 * Ref-counted shared shimmer clock provided at the theme root.
 * Runs zero frames when no placeholders are mounted, and drives all visible placeholders in
 * lockstep via draw-phase [graphicsLayer] reads without per-frame recomposition.
 */
internal class Os4ShimmerClock(private val scope: CoroutineScope) {
  val phase = mutableFloatStateOf(0f)
  private var activeCount = 0
  private var job: Job? = null

  fun acquire() {
    activeCount++
    if (activeCount == 1) start()
  }

  fun release() {
    if (activeCount <= 0) return
    activeCount--
    if (activeCount == 0) {
      job?.cancel()
      job = null
      phase.floatValue = 0f
    }
  }

  private fun start() {
    job?.cancel()
    job = scope.launch {
      val halfPeriodNanos = 900_000_000L
      val fullPeriodNanos = halfPeriodNanos * 2L
      val origin = withFrameNanos { it }
      while (isActive) {
        val elapsed = (withFrameNanos { it } - origin).coerceAtLeast(0L)
        val cycle = (elapsed % fullPeriodNanos).toFloat() / halfPeriodNanos.toFloat()
        phase.floatValue = if (cycle <= 1f) cycle else 2f - cycle
      }
    }
  }
}

internal val LocalOs4ShimmerClock = staticCompositionLocalOf<Os4ShimmerClock?> { null }

@Composable
internal fun rememberOs4ShimmerClock(): Os4ShimmerClock {
  val scope = rememberCoroutineScope()
  return remember(scope) { Os4ShimmerClock(scope) }
}

/** Subtle theme-aware pulsing squircle placeholder for async artwork and card skeletons. */
@Composable
internal fun Os4ShimmerPlaceholder(
  modifier: Modifier = Modifier,
  cornerRadius: Dp = 10.dp,
) {
  val dark = os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme.current
  val minAlpha = if (dark) 0.055f else 0.06f
  val maxAlpha = if (dark) 0.135f else 0.115f
  val sharedClock = LocalOs4ShimmerClock.current
  val alphaState = if (sharedClock != null) {
    DisposableEffect(sharedClock) {
      sharedClock.acquire()
      onDispose { sharedClock.release() }
    }
    null
  } else {
    val transition = rememberInfiniteTransition(label = "os4-shimmer")
    transition.animateFloat(
      initialValue = minAlpha,
      targetValue = maxAlpha,
      animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
      label = "os4-shimmer-alpha",
    )
  }
  Box(
    modifier
      .graphicsLayer {
        alpha = if (sharedClock != null) {
          minAlpha + (maxAlpha - minAlpha) * sharedClock.phase.floatValue
        } else {
          alphaState!!.value
        }
      }
      .squircleBackground(MiuixTheme.colorScheme.onSurface, cornerRadius),
  )
}

/** Top-bar refresh icon button with smooth Crossfade between refresh glyph and busy indicator. */
@Composable
internal fun Os4RefreshIconButton(
  busy: Boolean,
  onClick: () -> Unit,
  contentDescription: String,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  val progress = stringResource(R.string.refresh_in_progress)
  KeiHomeIconButton(
    onClick = onClick,
    enabled = enabled && !busy,
    modifier = modifier.semantics {
      this.contentDescription = contentDescription
      if (busy) stateDescription = progress
    },
  ) {
    Crossfade(
      targetState = busy,
      modifier = Modifier.size(28.dp),
      animationSpec = tween(160),
      label = "os4-refresh-action",
    ) { loading ->
      Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (loading) CircularProgressIndicator(size = 22.dp, strokeWidth = 2.dp)
        else Icon(rememberSymbolPainter(MiuixIcons.Symbol.Refresh, defaultSize = 28.dp),
          contentDescription = null,
          modifier = Modifier.size(26.dp),
          tint = MiuixTheme.colorScheme.onBackground,
        )
      }
    }
  }
}

internal class CopyFeedbackState(
  val copied: Boolean,
  val trigger: () -> Unit,
)

/** Transient confirmation state for copy-to-clipboard actions with subtle haptic feedback. */
@Composable
internal fun rememberCopyFeedback(durationMillis: Long = 1500L): CopyFeedbackState {
  val haptic = LocalHapticFeedback.current
  var nonce by remember { mutableIntStateOf(0) }
  var copied by remember { mutableStateOf(false) }
  LaunchedEffect(nonce) {
    if (nonce > 0) {
      copied = true
      delay(durationMillis)
      copied = false
    }
  }
  return CopyFeedbackState(copied) {
    haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
    nonce++
  }
}

/** Top-bar copy icon button that crossfades briefly into a checkmark on copy. */
@Composable
internal fun Os4CopyIconButton(
  onClick: () -> Unit,
  contentDescription: String,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  minHeight: Dp = keiHomeIconButtonSize(),
  minWidth: Dp = keiHomeIconButtonSize(),
) {
  val feedback = rememberCopyFeedback()
  KeiHomeIconButton(
    onClick = {
      onClick()
      feedback.trigger()
    },
    enabled = enabled,
    minHeight = minHeight,
    minWidth = minWidth,
    modifier = modifier.semantics { this.contentDescription = contentDescription },
  ) {
    Crossfade(
      targetState = feedback.copied,
      modifier = Modifier.size(28.dp),
      animationSpec = tween(180),
      label = "os4-copy-action",
    ) { done ->
      Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Icon(
          imageVector = if (done) MiuixIcons.Symbol.Ok.toCachedImageVector() else MiuixIcons.Symbol.Copy.toCachedImageVector(),
          contentDescription = null,
          modifier = Modifier.size(if (done) 22.dp else 26.dp),
          tint = if (done) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onBackground,
        )
      }
    }
  }
}
