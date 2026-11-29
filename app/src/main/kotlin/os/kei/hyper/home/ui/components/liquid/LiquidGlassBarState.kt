// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package os.kei.hyper.home.ui.components.liquid

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import os.kei.hyper.home.ui.components.animation.DampedDragAnimation
import os.kei.hyper.home.ui.components.animation.InteractiveHighlight
import top.yukonga.miuix.kmp.glass.GlassMotion

@Stable
internal class LiquidGlassBarState(
    private val tabsCount: Int,
    private val density: Density,
    private val isLtr: Boolean,
    private val animationScope: CoroutineScope,
    initialIndex: Int,
    initialVisible: Boolean,
    initialWidthPx: Int,
    private val onWidthMeasured: (Int) -> Unit,
    private val onItemClickState: State<(Int) -> Unit>,
) {
    var tabWidthPx by mutableFloatStateOf(0f)
        private set
    var totalWidthPx by mutableFloatStateOf(0f)
        private set
    var currentIndex by mutableIntStateOf(initialIndex)
    var interactionEnabled by mutableStateOf(initialVisible)

    val offsetAnimation: Animatable<Float, AnimationVector1D> = Animatable(0f)
    val showScale: Animatable<Float, AnimationVector1D> =
        Animatable(if (initialVisible) 1f else GlassMotion.NAV_HIDE_SCALE)

    private val rubberBandPx = with(density) { 4.dp.toPx() }
    private val horizontalPaddingPx = with(density) { 4.dp.toPx() }
    private val horizontalInsetsPx = with(density) { 8.dp.toPx() }

    init {
        if (initialWidthPx > 0) updateWidthPx(initialWidthPx)
    }

    val panelOffset: Float by derivedStateOf {
        if (totalWidthPx == 0f) {
            0f
        } else {
            val fraction = (offsetAnimation.value / totalWidthPx).coerceIn(-1f, 1f)
            rubberBandPx * fraction.sign * EaseOut.transform(abs(fraction))
        }
    }

    private fun updateWidthPx(widthPx: Int) {
        totalWidthPx = widthPx.toFloat()
        val contentWidthPx = totalWidthPx - horizontalInsetsPx
        tabWidthPx = (contentWidthPx / tabsCount).coerceAtLeast(0f)
    }

    fun onBarWidthChanged(widthPx: Int) {
        onWidthMeasured(widthPx)
        updateWidthPx(widthPx)
    }

    fun indexAt(positionX: Float): Int {
        if (tabWidthPx == 0f) return currentIndex
        val logicalX = if (isLtr) positionX else totalWidthPx - positionX
        return ((logicalX - horizontalPaddingPx) / tabWidthPx)
            .toInt()
            .coerceIn(0, tabsCount - 1)
    }

    val dampedDrag: DampedDragAnimation = DampedDragAnimation(
        animationScope = animationScope,
        initialValue = initialIndex.toFloat(),
        valueRange = 0f..(tabsCount - 1).toFloat(),
        visibilityThreshold = 0.001f,
        initialScale = 1f,
        pressedScale = 78f / 56f,
        canDrag = { position -> position.x in 0f..totalWidthPx },
        onDragStarted = { position -> updateValue(indexAt(position.x).toFloat()) },
        onDragStopped = {
            val targetIndex = targetValue.roundToInt().coerceIn(0, tabsCount - 1)
            if (currentIndex != targetIndex) currentIndex = targetIndex
            onItemClickState.value(targetIndex)
            updateValue(targetIndex.toFloat())
            animationScope.launch {
                offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
            }
        },
        onDragCancelled = {
            updateValue(currentIndex.toFloat())
            animationScope.launch {
                offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
            }
        },
        onDrag = { _, dragAmount ->
            if (tabWidthPx > 0f && dragAmount.x != 0f) {
                updateValue(
                    (targetValue + dragAmount.x / tabWidthPx * if (isLtr) 1f else -1f)
                        .coerceIn(0f, (tabsCount - 1).toFloat()),
                )
                animationScope.launch {
                    offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x)
                }
            }
        },
    )

    fun activateTab(index: Int) {
        if (currentIndex != index) currentIndex = index
        onItemClickState.value(index)
        dampedDrag.animateToValue(index.toFloat())
    }

    fun syncSelectedIndex(selectedIndex: Int) {
        if (currentIndex != selectedIndex) {
            currentIndex = selectedIndex
            dampedDrag.animateToValue(selectedIndex.toFloat())
        }
    }

    suspend fun syncVisibility(visible: Boolean, interactiveHighlight: InteractiveHighlight) {
        if (visible) {
            interactionEnabled = true
            if (showScale.value < 0.999f) delay(GlassMotion.NAV_SHOW_DELAY_MS)
            showScale.animateTo(1f, GlassMotion.navShowHide())
        } else {
            dampedDrag.reset(currentIndex.toFloat())
            interactiveHighlight.reset()
            offsetAnimation.snapTo(0f)
            showScale.animateTo(GlassMotion.NAV_HIDE_SCALE, GlassMotion.navShowHide())
            interactionEnabled = false
        }
    }
}

@Composable
internal fun rememberLiquidGlassBarState(
    tabsCount: Int,
    selectedIndex: Int,
    visible: Boolean,
    isDark: Boolean,
    density: Density,
    isLtr: Boolean,
    onItemClick: (Int) -> Unit,
): Pair<LiquidGlassBarState, InteractiveHighlight> {
    val animationScope = rememberCoroutineScope()
    val onItemClickState = rememberUpdatedState(onItemClick)
    var measuredWidthPx by remember { mutableIntStateOf(0) }
    val barState = remember(animationScope, tabsCount, density, isLtr) {
        LiquidGlassBarState(
            tabsCount = tabsCount,
            density = density,
            isLtr = isLtr,
            animationScope = animationScope,
            initialIndex = selectedIndex,
            initialVisible = visible,
            initialWidthPx = measuredWidthPx,
            onWidthMeasured = { measuredWidthPx = it },
            onItemClickState = onItemClickState,
        )
    }
    // Keyed on barState.dampedDrag and isDark so press highlight adapts cleanly to Light and Dark canvases.
    val interactiveHighlight = remember(animationScope, isLtr, barState.dampedDrag, isDark) {
        InteractiveHighlight(
            animationScope = animationScope,
            isDark = isDark,
            position = { layerSize, _ ->
                Offset(
                    x = if (isLtr) {
                        (barState.dampedDrag.value + 0.5f) * barState.tabWidthPx + barState.panelOffset
                    } else {
                        layerSize.width - (barState.dampedDrag.value + 0.5f) * barState.tabWidthPx + barState.panelOffset
                    },
                    y = layerSize.height / 2f,
                )
            },
        )
    }
    LaunchedEffect(barState, selectedIndex) {
        barState.syncSelectedIndex(selectedIndex)
    }
    LaunchedEffect(barState, visible) {
        barState.syncVisibility(visible, interactiveHighlight)
    }
    return barState to interactiveHighlight
}
