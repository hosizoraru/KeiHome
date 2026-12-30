package os.kei.hyper.home.ui.main

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import os.kei.hyper.home.R
import os.kei.hyper.home.data.OnboardingPreferences
import os.kei.hyper.home.ui.components.BlurredBar
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.components.KeiHomeTopAppBar as TopAppBar
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.keiHomeTopBarScroll
import os.kei.hyper.home.ui.components.os4InsetSurfaceColor
import os.kei.hyper.home.ui.components.os4ReadableAccent
import os.kei.hyper.home.ui.components.os4SubtleBorderColor
import os.kei.hyper.home.ui.components.rememberKeiHomeBlurBackdrop
import os.kei.hyper.home.ui.components.rememberOs4PressSource
import os.kei.hyper.home.ui.components.toCachedImageVector
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import os.kei.hyper.home.ui.theme.LocalKeiHomeScrollEndHaptic
import top.yukonga.miuix.kmp.anim.folmeSpring
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@OptIn(ExperimentalScrollBarApi::class)
@Composable
internal fun OnboardingScreen(
  model: HomeViewModel,
  page: Int,
  replay: Boolean,
  onBack: () -> Unit,
  onExit: () -> Unit,
  onNext: () -> Unit,
  onOpenPack: (String) -> Unit,
  onOpenDesktop: () -> Unit,
  onOpenSettings: (String) -> Unit,
  onOpenDesktopSection: (String) -> Unit,
) {
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(model, lifecycle, page) {
    if (page == 1 || page == 4) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      model.observeScopeStatus()
    }
  }
  val backdrop = rememberKeiHomeBlurBackdrop()
  val dark = LocalKeiHomeDarkTheme.current
  val readablePrimary = os4ReadableAccent(MiuixTheme.colorScheme.primary, dark)
  val stepLabel = stringResource(R.string.setup_step, page + 1, OnboardingPreferences.PAGE_COUNT)

  OnboardingPageLayout(
    backdrop = backdrop,
    modifier = Modifier.testTag("setup.page.$page"),
    header = {
      Box(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)),
        contentAlignment = Alignment.TopCenter,
      ) {
        val exitPress = rememberOs4PressSource()
        Row(
          Modifier.widthIn(max = 640.dp).fillMaxWidth()
            .testTag("setup.header")
            .padding(horizontal = 24.dp, vertical = 8.dp)
            .heightIn(min = 48.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = stringResource(R.string.app_name),
            modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MiuixTheme.textStyles.subtitle,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onSurface,
          )
          Row(
            Modifier.semantics { contentDescription = stepLabel },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            repeat(OnboardingPreferences.PAGE_COUNT) { index ->
              val width by animateDpAsState(
                targetValue = if (index == page) 22.dp else 6.dp,
                animationSpec = folmeSpring(damping = 0.88f, response = 0.34f),
                label = "setup-step",
              )
              val targetColor = when {
                index == page -> readablePrimary
                index < page -> readablePrimary.copy(alpha = 0.42f)
                else -> MiuixTheme.colorScheme.onSurface.copy(alpha = if (dark) 0.22f else 0.16f)
              }
              val dotColor by animateColorAsState(
                targetValue = targetColor,
                animationSpec = Os4Motion.colorSpring(),
                label = "setup-step-color",
              )
              Box(Modifier.width(width).height(6.dp).background(dotColor, CircleShape))
            }
          }
          Box(
            modifier = Modifier
              .padding(start = 8.dp)
              .heightIn(min = 48.dp)
              .testTag("setup.exit")
              .clickable(
                interactionSource = exitPress,
                indication = null,
                role = Role.Button,
                onClick = onExit,
              ),
            contentAlignment = Alignment.Center,
          ) {
            Box(
              modifier = Modifier
                .glassPress(exitPress)
                .clip(CircleShape)
                .background(os4InsetSurfaceColor())
                .border(0.5.dp, os4SubtleBorderColor(alphaLight = 0.12f, alphaDark = 0.14f), CircleShape)
                .padding(horizontal = 14.dp, vertical = 8.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = stringResource(if (replay) R.string.setup_os4_exit else R.string.setup_os4_later),
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                maxLines = 1,
              )
            }
          }
        }
      }
    },
    footer = {
      Box(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
        contentAlignment = Alignment.BottomCenter,
      ) {
        Row(
          Modifier.widthIn(max = 640.dp).fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 12.dp)
            .testTag("setup.toolbar"),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
            Os4AnimatedVisibility(
              visible = page > 0 || replay,
              enter = scaleIn(Os4Motion.stateSpring(), initialScale = 0.84f) + fadeIn(tween(180)),
              exit = scaleOut(Os4Motion.stateSpring(), targetScale = 0.84f) + fadeOut(tween(140)),
              label = "setup-previous",
            ) {
              val previous = stringResource(if (page == 0) R.string.pack_back else R.string.setup_previous)
              GlassIconButton(
                onClick = onBack,
                backdrop = backdrop,
                inheritTopBarMaterial = false,
                style = GlassDefaults.style(dark),
                size = 56.dp,
                modifier = Modifier.testTag("setup.previous")
                  .semantics { role = Role.Button; contentDescription = previous },
              ) {
                Icon(
                  rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward, defaultSize = 28.dp),
                  contentDescription = null,
                  modifier = Modifier.size(24.dp),
                )
              }
            }
          }
          PageActionFab(
            label = stringResource(when (page) {
              0 -> R.string.setup_os4_start
              4 -> R.string.setup_os4_done
              else -> R.string.setup_os4_next
            }),
            icon = if (page == 4) MiuixIcons.Symbol.Ok.toCachedImageVector()
            else MiuixIcons.Symbol.ChevronForward.toCachedImageVector(),
            onClick = onNext,
            trailingIcon = true,
            modifier = Modifier.widthIn(max = 260.dp).testTag("setup.next"),
          )
        }
      }
    },
  ) { insets ->
    val hapticEnabled = LocalKeiHomeScrollEndHaptic.current
    AnimatedContent(
      targetState = page,
      transitionSpec = {
        val forward = targetState > initialState
        val enterOffset: (Int) -> Int = { if (forward) it / 4 else -it / 4 }
        val exitOffset: (Int) -> Int = { if (forward) -it / 5 else it / 5 }
        (slideInHorizontally(tween(240), enterOffset) + fadeIn(tween(220))) togetherWith
          (slideOutHorizontally(tween(180), exitOffset) + fadeOut(tween(150)))
      },
      label = "setup-page-transition",
    ) { currentPage ->
      val scrollState = rememberScrollState()
      val scrollable by remember(scrollState) {
        derivedStateOf { scrollState.canScrollForward || scrollState.canScrollBackward }
      }
      Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
          Modifier.widthIn(max = 640.dp).fillMaxSize()
            .testTag("setup.content")
            .then(if (hapticEnabled) Modifier.scrollEndHaptic() else Modifier)
            .overScrollVertical()
            .verticalScroll(scrollState, overscrollEffect = null)
            .padding(insets)
            .padding(horizontal = 24.dp),
          verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          OnboardingHero(currentPage)
          OnboardingStepContent(
            model = model,
            page = currentPage,
            onOpenPack = onOpenPack,
            onOpenDesktop = onOpenDesktop,
            onOpenSettings = onOpenSettings,
            onOpenDesktopSection = onOpenDesktopSection,
          )
          Spacer(Modifier.height(8.dp).testTag("setup.end"))
        }
        if (scrollable) {
          VerticalScrollBar(
            adapter = rememberScrollBarAdapter(scrollState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            trackPadding = insets,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalScrollBarApi::class)
@Composable
internal fun OnboardingDesktopScreen(
  model: HomeViewModel,
  onBack: () -> Unit,
  onOpenSection: (String) -> Unit,
) {
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(model, lifecycle) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.observeDesktopStatus(DesktopSection.OVERVIEW) }
  }
  val backdrop = rememberKeiHomeBlurBackdrop()
  val behavior = MiuixScrollBehavior()
  val scrollState = rememberScrollState()
  val scrollable by remember(scrollState) {
    derivedStateOf { scrollState.canScrollForward || scrollState.canScrollBackward }
  }

  Scaffold(
    backdrop = backdrop,
    topBar = {
      BlurredBar(backdrop, backdrop != null) {
        TopAppBar(
          title = stringResource(R.string.desktop_home_title),
          modifier = Modifier.testTag("setup.desktop.topbar"),
          scrollBehavior = behavior,
          color = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
          navigationIcon = {
            IconButton(onClick = onBack) {
              Icon(
                rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward, defaultSize = 28.dp),
                stringResource(R.string.pack_back),
              )
            }
          },
        )
      }
    },
  ) { insets ->
    val topPadding = insets.calculateTopPadding() + 8.dp
    val bottomPadding = insets.calculateBottomPadding() + 24.dp
    Box(Modifier.fillMaxSize()) {
      Box(
        Modifier.fillMaxSize()
          .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier),
        contentAlignment = Alignment.TopCenter,
      ) {
        Column(
          Modifier.widthIn(max = 840.dp).fillMaxSize()
            .testTag("setup.desktop.content")
            .keiHomeTopBarScroll(behavior)
            .verticalScroll(scrollState, overscrollEffect = null)
            .padding(start = 16.dp, end = 16.dp, top = topPadding, bottom = bottomPadding),
        ) {
          DesktopPage(model, onOpenSection, showLauncherSwitch = false)
        }
      }
      if (scrollable) {
        VerticalScrollBar(
          adapter = rememberScrollBarAdapter(scrollState),
          modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
          trackPadding = PaddingValues(top = topPadding, bottom = bottomPadding),
          topAppBarScrollBehavior = behavior,
        )
      }
    }
  }
}
