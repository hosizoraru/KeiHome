package os.kei.hyper.home.ui.main

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.data.PadDockOptions
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4FilterChip
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.Os4ViewTabs
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.os4InsetSurfaceColor
import os.kei.hyper.home.ui.components.os4ReadableAccent
import os.kei.hyper.home.ui.components.os4SubtleBorderColor
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.anim.folmeSpring
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class TriggerPresetItem(
  val mask: Int,
  val labelRes: Int,
  val tag: String,
)

private val TRIGGER_PRESET_ITEMS = listOf(
  TriggerPresetItem(PadDockOptions.TRIGGER_PRESET_FULL, R.string.pad_dock_floating_trigger_preset_full, "full"),
  TriggerPresetItem(PadDockOptions.TRIGGER_PRESET_SIDES, R.string.pad_dock_floating_trigger_preset_sides, "sides"),
  TriggerPresetItem(PadDockOptions.TRIGGER_PRESET_CORNERS, R.string.pad_dock_floating_trigger_preset_corners, "corners"),
  TriggerPresetItem(PadDockOptions.TRIGGER_PRESET_LEFT, R.string.pad_dock_floating_trigger_preset_left, "left"),
  TriggerPresetItem(PadDockOptions.TRIGGER_PRESET_RIGHT, R.string.pad_dock_floating_trigger_preset_right, "right"),
  TriggerPresetItem(PadDockOptions.TRIGGER_PRESET_OFF, R.string.pad_dock_floating_trigger_preset_off_current, "off"),
)

private fun floatingTriggerPillFraction(isLandscape: Boolean): Float = if (isLandscape) 0.25f else 0.36f

internal fun floatingTriggerContiguousRanges(mask: Int): List<IntRange> {
  val clamped = mask and PadDockOptions.FULL_TRIGGER_MASK
  val ranges = mutableListOf<IntRange>()
  var start = -1
  for (segment in 0 until PadDockOptions.TRIGGER_SEGMENT_COUNT) {
    val active = ((clamped ushr segment) and 1) != 0
    if (active && start < 0) {
      start = segment
    } else if (!active && start >= 0) {
      ranges += start until segment
      start = -1
    }
  }
  if (start >= 0) ranges += start until PadDockOptions.TRIGGER_SEGMENT_COUNT
  return ranges
}

@Composable
private fun formatFloatingTriggerRanges(ranges: List<IntRange>): String =
  ranges.map { range ->
    stringResource(
      R.string.pad_dock_floating_trigger_range_item,
      range.first * 10,
      (range.last + 1) * 10,
    )
  }.joinToString(" · ")

@Composable
internal fun formatFloatingTriggerMaskShort(mask: Int): String {
  val clamped = mask and PadDockOptions.FULL_TRIGGER_MASK
  return when (clamped) {
    PadDockOptions.TRIGGER_PRESET_FULL -> stringResource(R.string.pad_dock_floating_trigger_preset_full)
    PadDockOptions.TRIGGER_PRESET_SIDES -> stringResource(R.string.pad_dock_floating_trigger_preset_sides)
    PadDockOptions.TRIGGER_PRESET_CORNERS -> stringResource(R.string.pad_dock_floating_trigger_preset_corners)
    PadDockOptions.TRIGGER_PRESET_LEFT -> stringResource(R.string.pad_dock_floating_trigger_preset_left)
    PadDockOptions.TRIGGER_PRESET_RIGHT -> stringResource(R.string.pad_dock_floating_trigger_preset_right)
    PadDockOptions.TRIGGER_PRESET_OFF -> stringResource(R.string.pad_dock_floating_trigger_preset_off)
    else -> {
      val ranges = floatingTriggerContiguousRanges(clamped)
      if (ranges.size <= 2) {
        formatFloatingTriggerRanges(ranges)
      } else {
        stringResource(R.string.pad_dock_floating_trigger_custom_count, Integer.bitCount(clamped))
      }
    }
  }
}

@Composable
internal fun formatFloatingTriggerEntrySummary(portraitMask: Int, landscapeMask: Int): String {
  val p = portraitMask and PadDockOptions.FULL_TRIGGER_MASK
  val l = landscapeMask and PadDockOptions.FULL_TRIGGER_MASK
  if (p == PadDockOptions.FULL_TRIGGER_MASK && l == PadDockOptions.FULL_TRIGGER_MASK) {
    return stringResource(R.string.pad_dock_floating_trigger_summary_default)
  }
  return stringResource(
    R.string.pad_dock_floating_trigger_summary_pair,
    formatFloatingTriggerMaskShort(p),
    formatFloatingTriggerMaskShort(l),
  )
}

@Composable
private fun formatFloatingTriggerRangeReadout(mask: Int): String {
  val clamped = mask and PadDockOptions.FULL_TRIGGER_MASK
  if (clamped == 0) return stringResource(R.string.pad_dock_floating_trigger_preset_off)
  return formatFloatingTriggerRanges(floatingTriggerContiguousRanges(clamped))
}

@Composable
internal fun FloatingDockTriggerZoneScreen(
  model: HomeViewModel,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val padState by model.padDock.state.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val refreshes by model.refreshResults.collectAsStateWithLifecycle()
  val restarting by model.launcherRestarting.collectAsStateWithLifecycle()
  val restartFailed by model.launcherRestartFailed.collectAsStateWithLifecycle()

  var selectedOrientation by rememberSaveable { mutableIntStateOf(0) }
  val isLandscapeTab = selectedOrientation == 1

  val inScope = framework.dockGlassInScope()
  val scopeChecking = framework.desktopScopeChecking()
  val padChoice = padState.pending ?: padState.saved
  val now = android.os.SystemClock.elapsedRealtime()
  val version = BuildConfig.VERSION_CODE.toLong()
  val launcherNeedsRestart = rememberLauncherNeedsRestart(runtime)

  val padDockSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.PAD_DOCK)
  val padDockFloatingSupported =
    desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.PAD_DOCK_FLOATING)
  val floatingAvailable = padDockFloatingSupported != false || launcherNeedsRestart
  val floatingEnabled = padChoice?.enabled == true && padChoice.floatingDock

  // Keep interactive editing responsive while previous saves coalesce in DesktopSettingSaveQueue.
  val controlsEnabled = !restarting && floatingEnabled && floatingAvailable && desktopControlEnabled(
    inScope = inScope,
    saving = false,
    unavailable = padState.unavailable,
    hasSaved = padState.saved != null,
    supported = if (launcherNeedsRestart) null else padDockSupported,
    scopeChecking = scopeChecking,
  )

  val restartReason = padDockRestartReason(
    padState.saved,
    runtime,
    now,
    version,
    launcherNeedsRestart,
    isTabletDevice = false,
  )
  val restartNeeded = restartReason != PadDockRestartReason.NONE
  var lastRestartReason by remember { mutableStateOf(restartReason) }
  if (restartReason != PadDockRestartReason.NONE) lastRestartReason = restartReason
  val displayRestartReason = if (restartReason != PadDockRestartReason.NONE) restartReason else lastRestartReason
  val confirmedBootState = desktopRuntimeReport(runtime, now, version)?.isPadDockBootActive() != null
  LaunchedEffect(restartNeeded, restarting, confirmedBootState) {
    if (!restartNeeded && !restarting && confirmedBootState) model.clearLauncherRestartFailure()
  }

  val padStatus = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopPadDockStatus(
      padState,
      runtime,
      inScope,
      now,
      version,
      scopeChecking,
      launcherNeedsRestart,
      isTabletDevice = false,
    ),
    padChoice,
    refreshes[5],
  )

  val portraitMask = padChoice?.floatingTriggerPortraitMask ?: PadDockOptions.FULL_TRIGGER_MASK
  val landscapeMask = padChoice?.floatingTriggerLandscapeMask ?: PadDockOptions.FULL_TRIGGER_MASK
  val persistedMask = if (isLandscapeTab) landscapeMask else portraitMask
  val hasCustomTrigger = padChoice?.hasCustomTriggerZone == true
  val bothOrientationsOff = portraitMask == 0 && landscapeMask == 0

  var draftMask by remember(selectedOrientation, persistedMask) { mutableIntStateOf(persistedMask) }
  var dragOwner by remember(selectedOrientation) { mutableIntStateOf(0) }
  val activeMask = if (dragOwner != 0) draftMask else persistedMask

  fun commitMask(nextMask: Int) {
    if (!controlsEnabled) return
    val clamped = nextMask and PadDockOptions.FULL_TRIGGER_MASK
    if (isLandscapeTab) {
      model.padDock.setFloatingTriggerLandscapeMask(clamped)
    } else {
      model.padDock.setFloatingTriggerPortraitMask(clamped)
    }
  }

  fun onDragPreview(owner: Int, mask: Int) {
    if (dragOwner == 0 || dragOwner == owner) {
      dragOwner = owner
      draftMask = mask
    }
  }

  fun onDragCommit(owner: Int, mask: Int) {
    if (dragOwner == 0 || dragOwner == owner) {
      dragOwner = 0
      draftMask = mask
      commitMask(mask)
    }
  }

  fun onDragCancel(owner: Int) {
    if (dragOwner == owner) {
      dragOwner = 0
      draftMask = persistedMask
    }
  }

  Column(
    modifier = modifier.fillMaxWidth().testTag("pad-dock.floating-trigger.screen"),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    if (padChoice != null && !floatingEnabled) {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
        Text(
          text = stringResource(R.string.pad_dock_floating_trigger_enable_first),
          style = MiuixTheme.textStyles.body2,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
      }
    }

    Os4ViewTabs(
      items = listOf(
        stringResource(R.string.pad_dock_floating_trigger_portrait),
        stringResource(R.string.pad_dock_floating_trigger_landscape),
      ),
      selectedIndex = selectedOrientation,
      onSelect = { index ->
        if (index != selectedOrientation) {
          dragOwner = 0
          selectedOrientation = index
        }
      },
      modifier = Modifier.testTag("pad-dock.floating-trigger.tabs"),
    )

    Card(
      modifier = Modifier.fillMaxWidth().os4ContentSize(),
      insideMargin = PaddingValues(16.dp),
    ) {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        val activeSegments = Integer.bitCount(activeMask)
        val coveragePercent = activeSegments * 10
        val dark = LocalKeiHomeDarkTheme.current
        val accent = os4ReadableAccent(MiuixTheme.colorScheme.primary, dark)
        val badgeColor = if (activeMask == 0) MiuixTheme.colorScheme.onSurfaceSecondary else accent
        val badgeText = if (activeMask == 0) {
          stringResource(R.string.pad_dock_floating_trigger_preset_off)
        } else {
          stringResource(R.string.pad_dock_floating_trigger_coverage_pct, coveragePercent)
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            Text(
              text = stringResource(R.string.pad_dock_floating_trigger_preview_title),
              style = MiuixTheme.textStyles.subtitle,
              fontWeight = FontWeight.SemiBold,
              color = MiuixTheme.colorScheme.onSurface,
            )
            Text(
              text = formatFloatingTriggerRangeReadout(activeMask),
              style = MiuixTheme.textStyles.body2.copy(fontFeatureSettings = "tnum"),
              color = if (activeMask == 0) {
                MiuixTheme.colorScheme.onSurfaceSecondary
              } else {
                accent
              },
              modifier = Modifier.testTag("pad-dock.floating-trigger.range"),
            )
          }
          Spacer(Modifier.width(8.dp))
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(10.dp))
              .background(badgeColor.copy(alpha = if (dark) 0.18f else 0.11f))
              .border(0.5.dp, badgeColor.copy(alpha = if (dark) 0.24f else 0.22f), RoundedCornerShape(10.dp))
              .padding(horizontal = 10.dp, vertical = 4.dp),
          ) {
            Text(
              text = badgeText,
              style = MiuixTheme.textStyles.footnote1.copy(fontFeatureSettings = "tnum"),
              fontWeight = FontWeight.SemiBold,
              color = badgeColor,
              maxLines = 1,
            )
          }
        }

        // Physical bottom-edge mapping is always left-to-right (bit 0 = physical left, bit 9 = right).
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
          FloatingTriggerPhonePreview(
            mask = activeMask,
            isLandscape = isLandscapeTab,
            enabled = controlsEnabled,
            canStartDrag = { dragOwner == 0 || dragOwner == 1 },
            onPreview = { onDragPreview(1, it) },
            onCommit = { onDragCommit(1, it) },
            onCancel = { onDragCancel(1) },
          )

          Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            FloatingTriggerSegmentBar(
              mask = activeMask,
              isLandscape = isLandscapeTab,
              enabled = controlsEnabled,
              canStartDrag = { dragOwner == 0 || dragOwner == 2 },
              onPreview = { onDragPreview(2, it) },
              onCommit = { onDragCommit(2, it) },
              onCancel = { onDragCancel(2) },
            )
          }
        }

        Text(
          text = stringResource(R.string.pad_dock_floating_trigger_drag_hint),
          style = MiuixTheme.textStyles.footnote1,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
      }
    }

    Card(
      modifier = Modifier.fillMaxWidth().os4ContentSize(),
      insideMargin = PaddingValues(0.dp),
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = stringResource(R.string.pad_dock_floating_trigger_presets_title),
          style = MiuixTheme.textStyles.subtitle,
          fontWeight = FontWeight.SemiBold,
          color = MiuixTheme.colorScheme.onSurface,
        )
        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          TRIGGER_PRESET_ITEMS.forEach { preset ->
            Os4FilterChip(
              label = stringResource(preset.labelRes),
              selected = activeMask == preset.mask,
              enabled = controlsEnabled,
              onClick = {
                dragOwner = 0
                draftMask = preset.mask
                commitMask(preset.mask)
              },
              accent = if (preset.mask == 0) Os4BadgePalette.Warning else MiuixTheme.colorScheme.primary,
              modifier = Modifier.testTag("pad-dock.floating-trigger.preset.${preset.tag}"),
            )
          }
        }
      }

      Os4AnimatedVisibility(
        visible = bothOrientationsOff,
        label = "floating-trigger-both-off",
      ) {
        Column {
          Os4InsetDivider(start = 16.dp)
          Text(
            text = stringResource(R.string.pad_dock_floating_trigger_both_off_note),
            style = MiuixTheme.textStyles.footnote1,
            color = os4ReadableAccent(Os4BadgePalette.Warning, LocalKeiHomeDarkTheme.current),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
          )
        }
      }

      Os4AnimatedVisibility(
        visible = hasCustomTrigger,
        label = "floating-trigger-reset",
      ) {
        Column {
          Os4InsetDivider(start = 16.dp)
          BasicComponent(
            title = stringResource(R.string.pad_dock_floating_trigger_reset),
            summary = stringResource(R.string.pad_dock_floating_trigger_reset_summary),
            enabled = controlsEnabled,
            onClick = {
              dragOwner = 0
              draftMask = PadDockOptions.FULL_TRIGGER_MASK
              model.padDock.resetFloatingTriggerMasks()
            },
            modifier = Modifier.testTag("pad-dock.floating-trigger.reset"),
          )
        }
      }

      if (!restartNeeded) {
        DesktopSettingProgress(padStatus, tag = "desktop.feature.pad-dock.trigger.progress")
      }

      Os4AnimatedVisibility(
        visible = (restartNeeded || restarting || restartFailed) && inScope,
        label = "floating-trigger-restart-banner",
      ) {
        DockRestartBanner(
          summaryRes = padDockRestartSummaryRes(displayRestartReason, restartFailed),
          restarting = restarting,
          restartFailed = restartFailed,
          actionEnabled = !restarting && !padState.saving,
          onRestart = model::restartLauncherForDock,
          onOpenAppInfo = { openLauncherAppInfo(context) },
        )
      }

      Os4AnimatedVisibility(
        visible = padState.failed && inScope,
        label = "floating-trigger-retry",
      ) {
        Column {
          Os4InsetDivider(start = 16.dp)
          BasicComponent(
            title = stringResource(R.string.launcher_labels_retry),
            titleColor = BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.error),
            enabled = !scopeChecking && !restarting && !padState.saving,
            onClick = {
              padState.pending?.let(model.padDock::save) ?: model.readPadDockSettings()
            },
            modifier = Modifier.testTag("pad-dock.floating-trigger.retry"),
          )
        }
      }
    }
  }
}

private fun Modifier.triggerSegmentPointerInput(
  key: Any,
  minYFraction: Float,
  mask: Int,
  enabled: Boolean,
  canStartDrag: () -> Boolean,
  onPreview: (Int) -> Unit,
  onCommit: (Int) -> Unit,
  onCancel: () -> Unit,
): Modifier = composed {
  val latestMask by rememberUpdatedState(mask)
  val latestEnabled by rememberUpdatedState(enabled)
  val latestCanStart by rememberUpdatedState(canStartDrag)
  val latestOnPreview by rememberUpdatedState(onPreview)
  val latestOnCommit by rememberUpdatedState(onCommit)
  val latestOnCancel by rememberUpdatedState(onCancel)
  val haptic = LocalHapticFeedback.current
  val touchSlop = LocalViewConfiguration.current.touchSlop

  pointerInput(key) {
    awaitEachGesture {
      val down = awaitFirstDown(requireUnconsumed = false)
      if (!latestEnabled || !latestCanStart() || size.width <= 0 || size.height <= 0) return@awaitEachGesture
      if (minYFraction > 0f && down.position.y < size.height * minYFraction) return@awaitEachGesture
      val startIndex = segmentIndexForX(down.position.x, size.width)
      val baseMask = latestMask
      val paintOn = ((baseMask ushr startIndex) and 1) == 0
      var workingMask = baseMask
      var lastSegment = startIndex
      var painting = false
      var committed = false

      try {
        while (true) {
          val event = awaitPointerEvent()
          val change = event.changes.firstOrNull { it.id == down.id } ?: break
          if (!latestEnabled) break
          if (!change.pressed) {
            if (!change.isConsumed) {
              if (painting) {
                change.consume()
                committed = true
                latestOnCommit(workingMask)
              } else {
                change.consume()
                val toggled = applySegmentRange(baseMask, startIndex, startIndex, paintOn)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                committed = true
                latestOnCommit(toggled)
              }
            }
            break
          }
          if (change.isConsumed) break
          val dx = change.position.x - down.position.x
          val dy = change.position.y - down.position.y
          if (!painting) {
            if (abs(dy) > touchSlop && abs(dy) > abs(dx)) break
            if (abs(dx) > touchSlop) {
              painting = true
              workingMask = applySegmentRange(baseMask, startIndex, startIndex, paintOn)
              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              latestOnPreview(workingMask)
            }
          }
          if (painting) {
            change.consume()
            val seg = segmentIndexForX(change.position.x, size.width)
            if (seg != lastSegment) {
              workingMask = applySegmentRange(workingMask, lastSegment, seg, paintOn)
              lastSegment = seg
              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              latestOnPreview(workingMask)
            }
          }
        }
      } finally {
        if (!committed) latestOnCancel()
      }
    }
  }
}

@Composable
private fun FloatingTriggerPhonePreview(
  mask: Int,
  isLandscape: Boolean,
  enabled: Boolean,
  canStartDrag: () -> Boolean,
  onPreview: (Int) -> Unit,
  onCommit: (Int) -> Unit,
  onCancel: () -> Unit,
) {
  val dark = LocalKeiHomeDarkTheme.current
  val accent = os4ReadableAccent(MiuixTheme.colorScheme.primary, dark)
  val surface = MiuixTheme.colorScheme.surface
  val onSurface = MiuixTheme.colorScheme.onSurface

  val frameWidth by animateDpAsState(
    targetValue = if (isLandscape) 256.dp else 148.dp,
    animationSpec = folmeSpring(damping = 0.9f, response = 0.36f),
    label = "trigger-preview-width",
  )
  val frameHeight by animateDpAsState(
    targetValue = if (isLandscape) 140.dp else 184.dp,
    animationSpec = folmeSpring(damping = 0.9f, response = 0.36f),
    label = "trigger-preview-height",
  )
  val pillFraction by animateFloatAsState(
    targetValue = floatingTriggerPillFraction(isLandscape),
    animationSpec = Os4Motion.stateSpring(),
    label = "trigger-pill-fraction",
  )
  val dockAlpha by animateFloatAsState(
    targetValue = if (mask != 0) 1f else 0f,
    animationSpec = Os4Motion.stateSpring(),
    label = "trigger-floating-dock-alpha",
  )

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .height(206.dp)
      .squircleBackground(os4InsetSurfaceColor(), 18.dp)
      .squircleBorder(0.5.dp, os4SubtleBorderColor(), 18.dp),
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier = Modifier
        .size(width = frameWidth, height = frameHeight)
        .clip(RoundedCornerShape(22.dp))
        .border(
          width = 1.5.dp,
          color = if (dark) Color.White.copy(alpha = 0.16f) else Color(0xFF1F2430).copy(alpha = 0.16f),
          shape = RoundedCornerShape(22.dp),
        )
        // Exclude only the interactive bottom trigger band so total edge exclusion stays well under Android's 200dp cap.
        .systemGestureExclusion { coords ->
          val h = coords.size.height.toFloat()
          Rect(0f, h * 0.55f, coords.size.width.toFloat(), h)
        }
        .triggerSegmentPointerInput(
          key = isLandscape,
          minYFraction = 0.55f,
          mask = mask,
          enabled = enabled,
          canStartDrag = canStartDrag,
          onPreview = onPreview,
          onCommit = onCommit,
          onCancel = onCancel,
        ),
    ) {
      Canvas(Modifier.fillMaxSize()) {
        drawPhonePreviewCanvas(
          mask = mask,
          isLandscape = isLandscape,
          dark = dark,
          accent = accent,
          surface = surface,
          onSurface = onSurface,
          pillFraction = pillFraction,
          dockAlpha = dockAlpha,
        )
      }
    }
  }
}

private fun DrawScope.drawPhonePreviewCanvas(
  mask: Int,
  isLandscape: Boolean,
  dark: Boolean,
  accent: Color,
  surface: Color,
  onSurface: Color,
  pillFraction: Float,
  dockAlpha: Float,
) {
  val topBg = lerp(surface, accent, if (dark) 0.14f else 0.08f)
  val bottomBg = lerp(surface, accent, if (dark) 0.06f else 0.03f)
  drawRect(brush = Brush.verticalGradient(listOf(topBg, bottomBg)))

  val padX = size.width * 0.08f
  val barY = 10.dp.toPx()
  val skeletonTint = onSurface.copy(alpha = if (dark) 0.09f else 0.07f)
  val skeletonStrong = onSurface.copy(alpha = if (dark) 0.14f else 0.11f)

  drawRoundRect(
    color = skeletonStrong,
    topLeft = Offset(padX, barY),
    size = Size(20.dp.toPx(), 4.dp.toPx()),
    cornerRadius = CornerRadius(2.dp.toPx()),
  )
  drawRoundRect(
    color = skeletonStrong,
    topLeft = Offset(size.width - padX - 24.dp.toPx(), barY),
    size = Size(24.dp.toPx(), 4.dp.toPx()),
    cornerRadius = CornerRadius(2.dp.toPx()),
  )

  val contentTop = barY + 13.dp.toPx()
  val cardWidth = size.width - padX * 2
  if (isLandscape) {
    val halfW = (cardWidth - 8.dp.toPx()) * 0.5f
    val cardH = size.height * 0.36f
    drawRoundRect(
      color = skeletonTint,
      topLeft = Offset(padX, contentTop),
      size = Size(halfW, cardH),
      cornerRadius = CornerRadius(10.dp.toPx()),
    )
    drawRoundRect(
      color = skeletonTint,
      topLeft = Offset(padX + halfW + 8.dp.toPx(), contentTop),
      size = Size(halfW, cardH),
      cornerRadius = CornerRadius(10.dp.toPx()),
    )
  } else {
    val firstH = size.height * 0.24f
    drawRoundRect(
      color = skeletonTint,
      topLeft = Offset(padX, contentTop),
      size = Size(cardWidth, firstH),
      cornerRadius = CornerRadius(11.dp.toPx()),
    )
    val secondTop = contentTop + firstH + 8.dp.toPx()
    val secondH = size.height * 0.18f
    drawRoundRect(
      color = skeletonTint,
      topLeft = Offset(padX, secondTop),
      size = Size(cardWidth * 0.72f, secondH),
      cornerRadius = CornerRadius(9.dp.toPx()),
    )
  }

  if (dockAlpha > 0.01f) {
    val dockW = size.width * (if (isLandscape) 0.54f else 0.78f)
    val dockH = if (isLandscape) 22.dp.toPx() else 24.dp.toPx()
    val dockLeft = (size.width - dockW) * 0.5f
    val dockTop = size.height - dockH - (if (isLandscape) 24.dp.toPx() else 30.dp.toPx())
    val dockFill = if (dark) Color(0xFF282E3A).copy(alpha = 0.78f * dockAlpha)
      else Color.White.copy(alpha = 0.84f * dockAlpha)
    val dockRim = if (dark) Color.White.copy(alpha = 0.24f * dockAlpha)
      else accent.copy(alpha = 0.28f * dockAlpha)
    drawRoundRect(
      color = dockFill,
      topLeft = Offset(dockLeft, dockTop),
      size = Size(dockW, dockH),
      cornerRadius = CornerRadius(dockH * 0.44f),
    )
    drawRoundRect(
      color = dockRim,
      topLeft = Offset(dockLeft, dockTop),
      size = Size(dockW, dockH),
      cornerRadius = CornerRadius(dockH * 0.44f),
      style = Stroke(width = 0.8.dp.toPx()),
    )
    val iconSize = dockH * 0.54f
    val iconTop = dockTop + (dockH - iconSize) * 0.5f
    val iconGap = (dockW - iconSize * 6 - 7.dp.toPx()) / 7f
    var cursorX = dockLeft + iconGap.coerceAtLeast(3.dp.toPx())
    val step = iconSize + iconGap.coerceAtLeast(2.dp.toPx())
    for (idx in 0 until 6) {
      if (idx == 4) {
        val divX = cursorX + 1.dp.toPx()
        drawLine(
          color = onSurface.copy(alpha = 0.22f * dockAlpha),
          start = Offset(divX, dockTop + dockH * 0.26f),
          end = Offset(divX, dockTop + dockH * 0.74f),
          strokeWidth = 1.dp.toPx(),
          cap = StrokeCap.Round,
        )
        cursorX += 5.dp.toPx()
      }
      val iconColor = if (idx < 4) {
        accent.copy(alpha = (if (dark) 0.48f else 0.34f) * dockAlpha)
      } else {
        onSurface.copy(alpha = (if (dark) 0.24f else 0.18f) * dockAlpha)
      }
      drawRoundRect(
        color = iconColor,
        topLeft = Offset(cursorX, iconTop),
        size = Size(iconSize, iconSize),
        cornerRadius = CornerRadius(iconSize * 0.28f),
      )
      cursorX += step
    }
  }

  val segWidth = size.width / PadDockOptions.TRIGGER_SEGMENT_COUNT.toFloat()
  val glowHeight = if (isLandscape) 24.dp.toPx() else 28.dp.toPx()
  val activeSpans = floatingTriggerContiguousRanges(mask)
  for (span in activeSpans) {
    val spanLeft = span.first * segWidth
    val spanWidth = (span.last - span.first + 1) * segWidth
    drawRect(
      brush = Brush.verticalGradient(
        colors = listOf(
          Color.Transparent,
          accent.copy(alpha = if (dark) 0.42f else 0.30f),
        ),
        startY = size.height - glowHeight,
        endY = size.height,
      ),
      topLeft = Offset(spanLeft, size.height - glowHeight),
      size = Size(spanWidth, glowHeight),
    )
    val edgeHeight = 4.dp.toPx()
    drawRoundRect(
      color = accent.copy(alpha = if (dark) 0.92f else 0.86f),
      topLeft = Offset(spanLeft + 1.dp.toPx(), size.height - edgeHeight - 1.dp.toPx()),
      size = Size((spanWidth - 2.dp.toPx()).coerceAtLeast(2f), edgeHeight),
      cornerRadius = CornerRadius(edgeHeight * 0.5f),
    )
    val cx = spanLeft + spanWidth * 0.5f
    val cy = size.height - 13.dp.toPx()
    val halfChevron = min(4.dp.toPx(), spanWidth * 0.22f)
    if (halfChevron >= 2.dp.toPx()) {
      val chevronPath = Path().apply {
        moveTo(cx - halfChevron, cy + halfChevron * 0.55f)
        lineTo(cx, cy - halfChevron * 0.45f)
        lineTo(cx + halfChevron, cy + halfChevron * 0.55f)
      }
      drawPath(
        path = chevronPath,
        color = accent.copy(alpha = if (dark) 0.92f else 0.85f),
        style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
      )
    }
  }

  val pillW = size.width * pillFraction
  val pillH = 3.5.dp.toPx()
  val pillX = (size.width - pillW) * 0.5f
  val pillY = size.height - pillH - 4.5.dp.toPx()
  drawRoundRect(
    color = if (dark) Color.White.copy(alpha = 0.82f) else Color(0xFF1F2430).copy(alpha = 0.72f),
    topLeft = Offset(pillX, pillY),
    size = Size(pillW, pillH),
    cornerRadius = CornerRadius(pillH * 0.5f),
  )
}

@Composable
private fun FloatingTriggerSegmentBar(
  mask: Int,
  isLandscape: Boolean,
  enabled: Boolean,
  canStartDrag: () -> Boolean,
  onPreview: (Int) -> Unit,
  onCommit: (Int) -> Unit,
  onCancel: () -> Unit,
) {
  val dark = LocalKeiHomeDarkTheme.current
  val accent = os4ReadableAccent(MiuixTheme.colorScheme.primary, dark)
  val haptic = LocalHapticFeedback.current
  val latestMask by rememberUpdatedState(mask)
  val enabledStateText = stringResource(R.string.pad_dock_floating_trigger_state_enabled)
  val disabledStateText = stringResource(R.string.pad_dock_floating_trigger_state_disabled)

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .widthIn(max = 380.dp)
      .systemGestureExclusion(),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(44.dp)
        .testTag("pad-dock.floating-trigger.bar")
        .triggerSegmentPointerInput(
          key = isLandscape,
          minYFraction = 0f,
          mask = mask,
          enabled = enabled,
          canStartDrag = canStartDrag,
          onPreview = onPreview,
          onCommit = onCommit,
          onCancel = onCancel,
        ),
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      for (segment in 0 until PadDockOptions.TRIGGER_SEGMENT_COUNT) {
        val active = ((mask ushr segment) and 1) != 0
        val segStartPct = segment * 10
        val segEndPct = (segment + 1) * 10
        val segDesc = stringResource(R.string.pad_dock_floating_trigger_segment_desc, segStartPct, segEndPct)
        val fill by animateColorAsState(
          targetValue = when {
            active && enabled -> accent.copy(alpha = if (dark) 0.30f else 0.16f)
            active -> accent.copy(alpha = if (dark) 0.16f else 0.09f)
            else -> os4InsetSurfaceColor()
          },
          animationSpec = Os4Motion.colorSpring(),
          label = "trigger-seg-fill-$segment",
        )
        val borderColor by animateColorAsState(
          targetValue = when {
            active && enabled -> accent.copy(alpha = if (dark) 0.72f else 0.56f)
            active -> accent.copy(alpha = 0.28f)
            else -> os4SubtleBorderColor()
          },
          animationSpec = Os4Motion.colorSpring(),
          label = "trigger-seg-border-$segment",
        )
        val dotColor by animateColorAsState(
          targetValue = when {
            active && enabled -> accent
            active -> accent.copy(alpha = 0.5f)
            else -> MiuixTheme.colorScheme.onSurfaceSecondary.copy(alpha = 0.28f)
          },
          animationSpec = Os4Motion.colorSpring(),
          label = "trigger-seg-dot-$segment",
        )

        Box(
          modifier = Modifier
            .weight(1f)
            .fillMaxSize()
            .squircleBackground(fill, 9.dp)
            .squircleBorder(if (active) 1.dp else 0.5.dp, borderColor, 9.dp)
            .testTag("pad-dock.floating-trigger.seg.$segment")
            .semantics {
              role = Role.Checkbox
              contentDescription = segDesc
              stateDescription = if (active) enabledStateText else disabledStateText
              toggleableState = ToggleableState(active)
              if (enabled) {
                onClick {
                  val currentActive = ((latestMask ushr segment) and 1) != 0
                  val toggled = applySegmentRange(latestMask, segment, segment, !currentActive)
                  haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  onCommit(toggled)
                  true
                }
              } else {
                disabled()
              }
            },
          contentAlignment = Alignment.Center,
        ) {
          Box(
            modifier = Modifier
              .size(width = if (active) 10.dp else 4.dp, height = 4.dp)
              .clip(CircleShape)
              .background(dotColor),
          )
        }
      }
    }

    val pillFraction by animateFloatAsState(
      targetValue = floatingTriggerPillFraction(isLandscape),
      animationSpec = Os4Motion.stateSpring(),
      label = "trigger-bar-pill-guide",
    )
    Box(
      modifier = Modifier.fillMaxWidth().height(5.dp),
      contentAlignment = Alignment.Center,
    ) {
      Box(
        modifier = Modifier
          .fillMaxWidth(pillFraction)
          .height(3.5.dp)
          .clip(CircleShape)
          .background(MiuixTheme.colorScheme.onSurface.copy(alpha = if (dark) 0.42f else 0.30f)),
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = stringResource(R.string.pad_dock_floating_trigger_edge_left),
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
      Text(
        text = stringResource(R.string.pad_dock_floating_trigger_edge_pill),
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
      Text(
        text = stringResource(R.string.pad_dock_floating_trigger_edge_right),
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
    }
  }
}

internal fun segmentIndexForX(x: Float, widthPx: Int): Int {
  if (widthPx <= 0) return 0
  return ((x / widthPx.toFloat()) * PadDockOptions.TRIGGER_SEGMENT_COUNT)
    .toInt()
    .coerceIn(0, PadDockOptions.TRIGGER_SEGMENT_COUNT - 1)
}

internal fun applySegmentRange(mask: Int, from: Int, to: Int, enable: Boolean): Int {
  val lo = min(from, to).coerceIn(0, PadDockOptions.TRIGGER_SEGMENT_COUNT - 1)
  val hi = max(from, to).coerceIn(0, PadDockOptions.TRIGGER_SEGMENT_COUNT - 1)
  var bits = 0
  for (i in lo..hi) bits = bits or (1 shl i)
  return (if (enable) mask or bits else mask and bits.inv()) and PadDockOptions.FULL_TRIGGER_MASK
}
