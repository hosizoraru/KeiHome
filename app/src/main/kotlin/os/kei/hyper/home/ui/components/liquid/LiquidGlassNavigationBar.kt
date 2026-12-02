// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package os.kei.hyper.home.ui.components.liquid

// Adapted from Kyant0/AndroidLiquidGlass — https://github.com/Kyant0/AndroidLiquidGlass (Apache 2.0).

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Alignment.Companion.CenterHorizontally
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import os.kei.hyper.home.ui.components.navBottomBarGestureDissolve
import os.kei.hyper.home.ui.components.os4ReadableAccent
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.BadgedBox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.NavigationItem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassMotion
import top.yukonga.miuix.kmp.material.drawEdgeStroke
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val LocalIosTabScale = staticCompositionLocalOf { { 1f } }

@Composable
internal fun IosLiquidGlassNavigationBar(
    items: List<NavigationItem>,
    selectedIndex: Int,
    onItemClick: (Int) -> Unit,
    backdrop: LayerBackdrop?,
    isBlurActive: Boolean,
    modifier: Modifier = Modifier,
    badge: (Int) -> (@Composable () -> Unit)? = { null },
    visible: Boolean = true,
) {
    val isDark = LocalKeiHomeDarkTheme.current
    val pillShape = remember { CircleShape }
    val accentColor = os4ReadableAccent(MiuixTheme.colorScheme.primary, isDark)
    val tabContentColor = MiuixTheme.colorScheme.onSurface
    val surfaceContainer = MiuixTheme.colorScheme.surfaceContainer
    // Light mode needs higher white frost opacity so dark scrolled cards do not bleed through as gray smudges.
    val containerColor = if (isBlurActive) {
        surfaceContainer.copy(alpha = if (isDark) 0.4f else 0.78f)
    } else {
        surfaceContainer
    }

    val tabsBackdrop = rememberLayerBackdrop()
    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val (barState, interactiveHighlight) = rememberLiquidGlassBarState(
        tabsCount = items.size,
        selectedIndex = selectedIndex,
        visible = visible,
        isDark = isDark,
        density = density,
        isLtr = isLtr,
        onItemClick = onItemClick,
    )

    val indicatorSpecular = if (isDark) iosIndicatorSpecularDark else iosIndicatorSpecularLight
    // Read .value only inside highlight lambdas (draw phase), never in composition.
    val gravityAngle = if (isBlurActive && barState.interactionEnabled) {
        rememberQuantizedGravityAngle()
    } else null
    val baseHighlight = if (gravityAngle != null) {
        rememberGravityRotatedHighlight(indicatorSpecular, extraDegrees = -45f, gravityAngle = gravityAngle)
    } else remember(indicatorSpecular) { derivedStateOf { indicatorSpecular } }
    val pillHighlight = if (gravityAngle != null) {
        rememberGravityRotatedHighlight(indicatorSpecular, extraDegrees = 90f, gravityAngle = gravityAngle)
    } else remember(indicatorSpecular) { derivedStateOf { indicatorSpecular } }

    val combinedBackdrop = backdrop?.let { rememberCombinedBackdrop(it, tabsBackdrop) }
    val systemBottom = WindowInsets.navigationBars.union(WindowInsets.captionBar)
        .only(WindowInsetsSides.Bottom).asPaddingValues().calculateBottomPadding()
    val bottomPaddingValue = if (systemBottom != 0.dp) 8.dp + systemBottom else 36.dp

    val tabsContent: @Composable RowScope.(interactive: Boolean) -> Unit = { interactive ->
        LiquidGlassTabRowContent(
            items = items,
            currentIndex = barState.currentIndex,
            interactive = interactive,
            badge = badge,
            onActivateTab = barState::activateTab,
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .padding(bottom = bottomPaddingValue, start = 24.dp, end = 24.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, placeable.height) {
                        if (barState.interactionEnabled) placeable.placeRelative(0, 0)
                    }
                }
                .focusProperties { canFocus = barState.interactionEnabled }
                .then(if (!barState.interactionEnabled) Modifier.clearAndSetSemantics {} else Modifier)
                .navBottomBarGestureDissolve()
                .graphicsLayer {
                    val s = barState.showScale.value
                    val progress = ((s - GlassMotion.NAV_HIDE_SCALE) / (1f - GlassMotion.NAV_HIDE_SCALE))
                        .coerceIn(0f, 1f)
                    scaleX = s
                    scaleY = s
                    alpha = progress
                    val blurPx = (1f - progress) * GlassMotion.NAV_HIDE_BLUR_DP.dp.toPx()
                    renderEffect = if (Build.VERSION.SDK_INT >= 31 && blurPx > 0.5f) {
                        BlurEffect(blurPx, blurPx, TileMode.Decal)
                    } else {
                        null
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            CompositionLocalProvider(LocalContentColor provides tabContentColor) {
                Row(
                    modifier = Modifier
                        .then(if (barState.interactionEnabled) Modifier.selectableGroup() else Modifier)
                        .onSizeChanged { barState.onBarWidthChanged(it.width) }
                        .graphicsLayer { translationX = barState.panelOffset }
                        .dropShadow(
                            shape = pillShape,
                            shadow = Shadow(
                                radius = 10.dp,
                                color = Color.Black,
                                // Lighter in light theme to avoid a visible gray fringe.
                                alpha = if (isDark) 0.2f else 0.1f,
                            ),
                        )
                        .then(
                            if (isBlurActive && backdrop != null) {
                                Modifier.drawBackdrop(
                                    backdrop = backdrop,
                                    shape = { pillShape },
                                    effects = {
                                        // 24dp lens refraction + 16dp press-scale reach, raised before blur() reads it.
                                        padding = maxOf(padding, 40.dp.toPx())
                                        vibrancy()
                                        blur(4.dp.toPx(), 4.dp.toPx())
                                        lens(refractionHeight = 24.dp.toPx(), refractionAmount = 24.dp.toPx())
                                    },
                                    onDrawFront = { drawEdgeStroke(pillShape, baseHighlight.value, alpha = 0.75f) },
                                    layerBlock = {
                                        val width = size.width.coerceAtLeast(1f)
                                        val s = lerp(1f, 1f + 16.dp.toPx() / width, barState.dampedDrag.pressProgress)
                                        scaleX = s
                                        scaleY = s
                                    },
                                    onDrawSurface = { drawRect(containerColor) },
                                )
                            } else {
                                Modifier
                                    .background(containerColor, pillShape)
                                    .then(
                                        if (isDark) Modifier
                                        else Modifier.border(0.5.dp, Color(0xFF1F2430).copy(alpha = 0.10f), pillShape),
                                    )
                            },
                        )
                        .then(
                            if (isBlurActive && barState.interactionEnabled) {
                                interactiveHighlight.modifier.then(interactiveHighlight.gestureModifier)
                            } else {
                                Modifier
                            },
                        )
                        .then(if (barState.interactionEnabled) barState.dampedDrag.modifier else Modifier)
                        .height(64.dp)
                        .padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = { tabsContent(barState.interactionEnabled) },
                )
            }

            if (isBlurActive && backdrop != null) {
                CompositionLocalProvider(
                    LocalIosTabScale provides { lerp(1f, 1.2f, barState.dampedDrag.pressProgress) },
                    LocalContentColor provides accentColor,
                ) {
                    Row(
                        modifier = Modifier
                            .clearAndSetSemantics {}
                            .alpha(0f)
                            .layerBackdrop(tabsBackdrop)
                            .graphicsLayer { translationX = barState.panelOffset }
                            .drawBackdrop(
                                backdrop = backdrop,
                                shape = { pillShape },
                                effects = {
                                    // Raise padding before blur() so its sampling clamp matches lens() on the first pass.
                                    padding = maxOf(padding, 24.dp.toPx())
                                    vibrancy()
                                    blur(4.dp.toPx(), 4.dp.toPx())
                                    lens(refractionHeight = 24.dp.toPx(), refractionAmount = 24.dp.toPx())
                                },
                                onDrawSurface = { drawRect(containerColor) },
                            )
                            .then(interactiveHighlight.modifier)
                            .height(56.dp)
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        content = { tabsContent(false) },
                    )
                }
            }

            if (barState.tabWidthPx > 0f) {
                val tabWidthDp = with(density) { barState.tabWidthPx.toDp() }
                if (isBlurActive && combinedBackdrop != null) {
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .graphicsLayer {
                                val progressOffset = barState.dampedDrag.value * barState.tabWidthPx
                                translationX = if (isLtr) progressOffset + barState.panelOffset
                                else -progressOffset + barState.panelOffset
                            }
                            .drawBackdrop(
                                backdrop = combinedBackdrop,
                                shape = { pillShape },
                                effects = {
                                    val progress = barState.dampedDrag.pressProgress
                                    lens(
                                        refractionHeight = 10.dp.toPx() * progress,
                                        refractionAmount = 14.dp.toPx() * progress,
                                        depthEffect = true,
                                        chromaticAberration = 0.5f,
                                    )
                                },
                                onDrawFront = {
                                    drawEdgeStroke(pillShape, pillHighlight.value, alpha = barState.dampedDrag.pressProgress)
                                },
                                layerBlock = {
                                    scaleX = barState.dampedDrag.scaleX
                                    scaleY = barState.dampedDrag.scaleY
                                    val v = barState.dampedDrag.velocity / 10f
                                    scaleX /= 1f - (v * 0.75f).coerceIn(-0.2f, 0.2f)
                                    scaleY *= 1f - (v * 0.25f).coerceIn(-0.2f, 0.2f)
                                },
                                onDrawSurface = {
                                    val progress = barState.dampedDrag.pressProgress
                                    drawRect(
                                        color = if (!isDark) accentColor.copy(alpha = 0.11f) else Color.White.copy(alpha = 0.1f),
                                        alpha = 1f - progress,
                                    )
                                    drawRect(Color.Black.copy(alpha = 0.03f * progress))
                                },
                            )
                            .innerShadow(shape = pillShape) {
                                InnerShadow(
                                    radius = 8.dp * barState.dampedDrag.pressProgress,
                                    color = Color.Black.copy(alpha = 0.15f),
                                    alpha = barState.dampedDrag.pressProgress,
                                )
                            }
                            .height(56.dp)
                            .width(tabWidthDp),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .graphicsLayer {
                                val progressOffset = barState.dampedDrag.value * barState.tabWidthPx
                                translationX = if (isLtr) progressOffset + barState.panelOffset
                                else -progressOffset + barState.panelOffset
                            }
                            .clip(pillShape)
                            .background(accentColor.copy(alpha = 0.15f), pillShape)
                            .height(56.dp)
                            .width(tabWidthDp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        CompositionLocalProvider(LocalContentColor provides accentColor) {
                            Row(
                                modifier = Modifier
                                    .clearAndSetSemantics {}
                                    .wrapContentWidth(align = Alignment.Start, unbounded = true)
                                    .requiredWidth(with(density) { (barState.totalWidthPx - 8.dp.toPx()).toDp() })
                                    .height(56.dp)
                                    .graphicsLayer {
                                        val progressOffset = barState.dampedDrag.value * barState.tabWidthPx
                                        translationX = if (isLtr) -progressOffset else progressOffset
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                                content = { tabsContent(false) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.LiquidGlassTabRowContent(
    items: List<NavigationItem>,
    currentIndex: Int,
    interactive: Boolean,
    badge: (Int) -> (@Composable () -> Unit)?,
    onActivateTab: (Int) -> Unit,
) {
    val tabScale = LocalIosTabScale.current
    items.forEachIndexed { index, item ->
        Column(
            modifier = Modifier
                .then(
                    if (interactive) {
                        Modifier
                            .semantics(mergeDescendants = true) {
                                selected = index == currentIndex
                                role = Role.Tab
                                onClick {
                                    onActivateTab(index)
                                    true
                                }
                            }
                            .onKeyEvent { event ->
                                val isActivationKey = event.key == Key.Enter ||
                                    event.key == Key.NumPadEnter ||
                                    event.key == Key.Spacebar
                                if (isActivationKey) {
                                    if (event.type == KeyEventType.KeyUp) onActivateTab(index)
                                    true
                                } else {
                                    false
                                }
                            }
                            .focusable()
                    } else {
                        Modifier
                    },
                )
                .weight(1f)
                .fillMaxHeight()
                .graphicsLayer {
                    val s = tabScale()
                    scaleX = s
                    scaleY = s
                },
            verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
            horizontalAlignment = CenterHorizontally,
        ) {
            BadgedBox(badge = { badge(index)?.invoke() }) {
                Icon(
                    modifier = Modifier.size(22.dp),
                    imageVector = item.icon,
                    // Decorative: the adjacent label names the item; avoids TalkBack double-read.
                    contentDescription = null,
                )
            }
            Text(
                text = item.label,
                fontSize = 11.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
