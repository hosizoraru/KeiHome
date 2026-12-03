package os.kei.hyper.home.ui.main

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import os.kei.hyper.home.R
import os.kei.hyper.home.status.ScopeRequestFeedback
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4ExplanationSheetBody
import os.kei.hyper.home.ui.components.Os4IconBadge
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.Os4NavigationRow
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.os4InsetSurfaceColor
import os.kei.hyper.home.ui.components.os4ReadableAccent
import os.kei.hyper.home.ui.components.os4SubtleBorderColor
import os.kei.hyper.home.ui.components.rememberOs4PressSource
import os.kei.hyper.home.ui.components.toCachedImageVector
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.AppData
import top.yukonga.miuix.kmp.icon.symbol.DisplayBrightness
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.FullScreen
import top.yukonga.miuix.kmp.icon.symbol.GridView
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.Image as SymbolImage
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Iphone
import top.yukonga.miuix.kmp.icon.symbol.Item
import top.yukonga.miuix.kmp.icon.symbol.Layers
import top.yukonga.miuix.kmp.icon.symbol.Link
import top.yukonga.miuix.kmp.icon.symbol.Log1
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Rocket
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.icon.symbol.Share
import top.yukonga.miuix.kmp.icon.symbol.Theme
import top.yukonga.miuix.kmp.icon.symbol.Wallpaper
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun OnboardingHero(page: Int) {
  val dark = LocalKeiHomeDarkTheme.current
  val compact = LocalDensity.current.fontScale > 1.3f
  var entered by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) { entered = true }
  val reveal by animateFloatAsState(
    targetValue = if (entered) 1f else 0f,
    animationSpec = Os4Motion.stateSpring(),
    label = "setup-art",
  )
  val (heroIcon, heroAccent) = setupHeroStyle(page)
  val readableAccent = os4ReadableAccent(heroAccent, dark)

  Column(
    modifier = Modifier.fillMaxWidth().padding(top = if (page == 0 && !compact) 16.dp else 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
  ) {
    if (page == 0) {
      val auraSize = if (compact) 100.dp else 136.dp
      val iconSize = if (compact) 78.dp else 108.dp
      val cornerRadius = if (compact) 21.dp else 29.dp
      Box(
        modifier = Modifier
          .size(auraSize)
          .graphicsLayer { alpha = reveal; translationY = (1f - reveal) * 12.dp.toPx() }
          .background(
            Brush.radialGradient(
              listOf(
                readableAccent.copy(alpha = if (dark) 0.22f else 0.14f),
                readableAccent.copy(alpha = 0.02f),
                Color.Transparent,
              ),
            ),
            CircleShape,
          ),
        contentAlignment = Alignment.Center,
      ) {
        Image(
          painter = painterResource(R.drawable.ic_launcher_foreground),
          contentDescription = null,
          modifier = Modifier
            .size(iconSize)
            .squircleClip(cornerRadius)
            .background(colorResource(R.color.ic_launcher_background))
            .squircleBorder(0.5.dp, os4SubtleBorderColor(alphaLight = 0.14f, alphaDark = 0.22f), cornerRadius),
        )
      }
    } else {
      val stageSize = if (compact) 62.dp else 76.dp
      val cornerRadius = if (compact) 18.dp else 23.dp
      val glyphSize = if (compact) 30.dp else 38.dp
      Box(
        modifier = Modifier
          .size(stageSize)
          .graphicsLayer { alpha = reveal; translationY = (1f - reveal) * 10.dp.toPx() }
          .squircleBackground(readableAccent.copy(alpha = if (dark) 0.18f else 0.11f), cornerRadius)
          .squircleBorder(0.5.dp, readableAccent.copy(alpha = if (dark) 0.24f else 0.22f), cornerRadius),
        contentAlignment = Alignment.Center,
      ) {
        Icon(heroIcon, contentDescription = null, modifier = Modifier.size(glyphSize), tint = readableAccent)
      }
    }

    val title = when (page) {
      0 -> R.string.setup_os4_welcome_title
      1 -> R.string.setup_os4_framework_title
      2 -> R.string.setup_os4_icons_title
      3 -> R.string.setup_os4_desktop_title
      else -> R.string.setup_os4_finish_title
    }
    val body = when (page) {
      0 -> R.string.setup_os4_welcome_body
      1 -> R.string.setup_os4_framework_body
      2 -> R.string.setup_os4_icons_body
      3 -> R.string.setup_os4_desktop_body
      else -> R.string.setup_os4_finish_body
    }
    Text(
      text = stringResource(title),
      modifier = Modifier.fillMaxWidth().semantics { heading() },
      style = MiuixTheme.textStyles.title1.copy(
        fontSize = if (compact) 23.sp else if (page == 0) 30.sp else 27.sp,
        lineHeight = if (compact) 30.sp else if (page == 0) 38.sp else 35.sp,
        fontWeight = FontWeight.Bold,
        lineBreak = LineBreak.Heading,
        lineHeightStyle = LineHeightStyle(
          alignment = LineHeightStyle.Alignment.Center,
          trim = LineHeightStyle.Trim.None,
        ),
      ),
      textAlign = TextAlign.Center,
    )
    Text(
      text = stringResource(body),
      modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
      style = setupBodyStyle(MiuixTheme.textStyles.body2, 1.50f),
      color = MiuixTheme.colorScheme.onSurfaceSecondary,
      textAlign = TextAlign.Center,
    )
  }
}

@Composable
private fun setupHeroStyle(page: Int): Pair<ImageVector, Color> = when (page) {
  0 -> MiuixIcons.Symbol.HomeScreen.toCachedImageVector() to MiuixTheme.colorScheme.primary
  1 -> MiuixIcons.Symbol.Link.toCachedImageVector() to Os4BadgePalette.Blue
  2 -> MiuixIcons.Symbol.Theme.toCachedImageVector() to Os4BadgePalette.Pink
  3 -> MiuixIcons.Symbol.HomeScreen.toCachedImageVector() to Os4BadgePalette.Indigo
  else -> MiuixIcons.Symbol.Ok.toCachedImageVector() to Os4BadgePalette.Green
}

@Composable
internal fun OnboardingStepContent(
  model: HomeViewModel,
  page: Int,
  onOpenPack: (String) -> Unit,
  onOpenDesktop: () -> Unit,
  onOpenSettings: (String) -> Unit,
  onOpenDesktopSection: (String) -> Unit,
) {
  when (page) {
    0 -> SetupFeaturePillars()
    1 -> {
      SetupConnectionPanel(model)
      val manager = rememberFrameworkManagerAction()
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        Column(Modifier.fillMaxWidth()) {
          SetupExternalLink(
            title = R.string.setup_os4_framework_manager,
            body = R.string.setup_os4_framework_action_summary,
            icon = MiuixIcons.Symbol.Share.toCachedImageVector(),
            tint = Os4BadgePalette.Blue,
            onClick = manager,
          )
          Os4InsetDivider()
          SetupLink(
            title = R.string.setup_os4_scope,
            body = R.string.setup_os4_scope_body,
            icon = MiuixIcons.Symbol.Link.toCachedImageVector(),
            tint = Os4BadgePalette.Teal,
          ) { onOpenSettings("hook") }
        }
      }
      SetupNote(R.string.setup_os4_activation)
    }
    2 -> {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SetupSectionHeading(R.string.setup_os4_icons_sources_section)
        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
          Column(Modifier.fillMaxWidth()) {
            SetupLink(
              R.string.icon_pack_library,
              R.string.setup_library_body,
              MiuixIcons.Symbol.Item.toCachedImageVector(),
              Os4BadgePalette.Blue,
            ) { onOpenPack("library") }
            Os4InsetDivider()
            SetupLink(
              R.string.perfect_icons_title,
              R.string.setup_perfect_body,
              MiuixIcons.Symbol.Theme.toCachedImageVector(),
              Os4BadgePalette.Pink,
            ) { onOpenPack("perfect") }
            Os4InsetDivider()
            SetupLink(
              R.string.perfect_git_resources,
              R.string.setup_perfect_resources_body,
              MiuixIcons.Symbol.Download.toCachedImageVector(),
              Os4BadgePalette.Teal,
            ) { onOpenPack("perfect-sources") }
            Os4InsetDivider()
            SetupLink(
              R.string.apple_pack_title,
              R.string.setup_apple_body,
              MiuixIcons.Symbol.Iphone.toCachedImageVector(),
              Os4BadgePalette.Indigo,
            ) { onOpenPack("apple") }
          }
        }
      }
      SetupNote(R.string.pack_system_appearance_note, R.string.setup_native_icons_title)
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SetupSectionHeading(R.string.setup_os4_icons_customize_section)
        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
          Column(Modifier.fillMaxWidth()) {
            SetupLink(
              R.string.navigation_monet,
              R.string.setup_monet_body,
              MiuixIcons.Symbol.Wallpaper.toCachedImageVector(),
              Os4BadgePalette.Purple,
            ) { onOpenPack("monet") }
            Os4InsetDivider()
            SetupLink(
              R.string.pack_completion_title,
              R.string.setup_fallback_body,
              MiuixIcons.Symbol.Layers.toCachedImageVector(),
              Os4BadgePalette.Pink,
            ) { onOpenPack("fallback") }
            Os4InsetDivider()
            SetupLink(
              R.string.icon_mask_entry_title,
              R.string.setup_mask_body,
              MiuixIcons.Symbol.SymbolImage.toCachedImageVector(),
              Os4BadgePalette.Gold,
            ) { onOpenPack("icon-mask") }
            Os4InsetDivider()
            SetupLink(
              R.string.preserved_icons_title,
              R.string.setup_preserved_body,
              MiuixIcons.Symbol.GridView.toCachedImageVector(),
              Os4BadgePalette.Green,
            ) { onOpenPack("preserved-icons") }
            Os4InsetDivider()
            SetupLink(
              R.string.custom_icons_title,
              R.string.custom_icons_entry,
              MiuixIcons.Symbol.Edit.toCachedImageVector(),
              Os4BadgePalette.Orange,
            ) { onOpenPack("custom-icons") }
            Os4InsetDivider()
            SetupLink(
              R.string.recommended_mappings_title,
              R.string.setup_recommended_mappings_body,
              MiuixIcons.Symbol.Link.toCachedImageVector(),
              Os4BadgePalette.Blue,
            ) { onOpenPack("recommended-mappings") }
            Os4InsetDivider()
            SetupLink(
              R.string.setup_os4_icons_more,
              R.string.setup_os4_icons_more_body,
              MiuixIcons.Symbol.Settings.toCachedImageVector(),
              Os4BadgePalette.Teal,
            ) { onOpenPack("settings") }
          }
        }
      }
      SetupNote(R.string.setup_icon_tip_body, R.string.setup_icon_tip_title)
      SetupStorageHelp()
    }
    3 -> {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        Column(Modifier.fillMaxWidth()) {
          SetupLink(
            R.string.setup_os4_desktop_dock,
            DesktopSection.DOCK.summary,
            MiuixIcons.Symbol.HomeScreen.toCachedImageVector(),
            Os4BadgePalette.Blue,
          ) { onOpenDesktopSection(DesktopSection.DOCK.route) }
          Os4InsetDivider()
          SetupLink(
            R.string.setup_os4_desktop_appearance,
            DesktopSection.APPEARANCE.summary,
            MiuixIcons.Symbol.Wallpaper.toCachedImageVector(),
            Os4BadgePalette.Purple,
          ) { onOpenDesktopSection(DesktopSection.APPEARANCE.route) }
          Os4InsetDivider()
          SetupLink(
            R.string.setup_os4_desktop_launch,
            DesktopSection.ICONS.summary,
            MiuixIcons.Symbol.Item.toCachedImageVector(),
            Os4BadgePalette.Pink,
          ) { onOpenDesktopSection(DesktopSection.ICONS.route) }
          Os4InsetDivider()
          SetupLink(
            DesktopSection.DARK_MODE.title,
            DesktopSection.DARK_MODE.summary,
            MiuixIcons.Symbol.DisplayBrightness.toCachedImageVector(),
            Os4BadgePalette.Indigo,
          ) { onOpenDesktopSection(DesktopSection.DARK_MODE.route) }
          Os4InsetDivider()
          SetupLink(
            DesktopSection.PERFORMANCE.title,
            DesktopSection.PERFORMANCE.summary,
            MiuixIcons.Symbol.Rocket.toCachedImageVector(),
            Os4BadgePalette.Orange,
          ) { onOpenDesktopSection(DesktopSection.PERFORMANCE.route) }
          Os4InsetDivider()
          SetupLink(
            DesktopSection.NAVIGATION.title,
            DesktopSection.NAVIGATION.summary,
            MiuixIcons.Symbol.FullScreen.toCachedImageVector(),
            Os4BadgePalette.Teal,
          ) { onOpenDesktopSection(DesktopSection.NAVIGATION.route) }
          Os4InsetDivider()
          SetupLink(
            R.string.setup_open_desktop,
            R.string.desktop_overview_summary,
            MiuixIcons.Symbol.GridView.toCachedImageVector(),
            Os4BadgePalette.Blue,
            onClick = onOpenDesktop,
          )
        }
      }
      SetupNote(R.string.setup_os4_desktop_note)
    }
    else -> {
      SetupConnectionPanel(model)
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        Column(Modifier.fillMaxWidth()) {
          SetupLink(
            R.string.settings_hook_section,
            R.string.settings_hook_summary,
            MiuixIcons.Symbol.Link.toCachedImageVector(),
            Os4BadgePalette.Blue,
          ) { onOpenSettings("hook") }
          Os4InsetDivider()
          SetupLink(
            R.string.settings_log_section,
            R.string.settings_log_summary,
            MiuixIcons.Symbol.Log1.toCachedImageVector(),
            Os4BadgePalette.Purple,
          ) { onOpenSettings("log") }
          Os4InsetDivider()
          SetupLink(
            R.string.settings_cache_section,
            R.string.settings_cache_summary,
            MiuixIcons.Symbol.AppData.toCachedImageVector(),
            Os4BadgePalette.Orange,
          ) { onOpenSettings("cache") }
        }
      }
      SetupCombinedNotes(
        primaryBody = R.string.setup_os4_help_body,
        primaryTitle = R.string.setup_os4_help,
        secondaryBody = R.string.setup_cache_body,
      )
    }
  }
}

@Composable
private fun SetupFeaturePillars() {
  val stacked = LocalDensity.current.fontScale > 1.35f
  val items = listOf(
    Triple(R.string.setup_os4_feature_icons, MiuixIcons.Symbol.Theme.toCachedImageVector(), Os4BadgePalette.Pink),
    Triple(R.string.setup_os4_feature_desktop, MiuixIcons.Symbol.HomeScreen.toCachedImageVector(), Os4BadgePalette.Blue),
    Triple(R.string.setup_os4_feature_control, MiuixIcons.Symbol.Settings.toCachedImageVector(), Os4BadgePalette.Teal),
  )
  if (stacked) {
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
      Column(Modifier.fillMaxWidth()) {
        items.forEachIndexed { index, (titleRes, icon, tint) ->
          if (index > 0) Os4InsetDivider()
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Os4IconBadge(icon = icon, tint = tint)
            Text(
              text = stringResource(titleRes),
              style = MiuixTheme.textStyles.body1,
              fontWeight = FontWeight.Medium,
              color = MiuixTheme.colorScheme.onSurface,
            )
          }
        }
      }
    }
  } else {
    Row(
      modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      items.forEach { (titleRes, icon, tint) ->
        Card(
          modifier = Modifier.weight(1f).fillMaxHeight(),
          insideMargin = PaddingValues(horizontal = 10.dp, vertical = 16.dp),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Os4IconBadge(
              icon = icon,
              tint = tint,
              size = 42.dp,
              cornerRadius = 13.dp,
              iconSize = 21.dp,
            )
            Text(
              text = stringResource(titleRes),
              style = MiuixTheme.textStyles.footnote1,
              fontWeight = FontWeight.SemiBold,
              color = MiuixTheme.colorScheme.onSurface,
              textAlign = TextAlign.Center,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun SetupSectionHeading(@StringRes title: Int) {
  SmallTitle(
    text = stringResource(title),
    insideMargin = PaddingValues(start = 16.dp, top = 2.dp, end = 16.dp, bottom = 0.dp),
    modifier = Modifier.semantics { heading() },
  )
}

@Composable
private fun SetupLink(
  @StringRes title: Int,
  @StringRes body: Int,
  icon: ImageVector,
  tint: Color,
  onClick: () -> Unit,
) {
  Os4NavigationRow(
    title = stringResource(title),
    summary = stringResource(body),
    icon = icon,
    tint = tint,
    onClick = onClick,
  )
}

@Composable
private fun SetupExternalLink(
  @StringRes title: Int,
  @StringRes body: Int,
  icon: ImageVector,
  tint: Color,
  onClick: () -> Unit,
) {
  val pressSource = rememberOs4PressSource()
  BasicComponent(
    title = stringResource(title),
    summary = stringResource(body),
    role = Role.Button,
    interactionSource = pressSource,
    modifier = Modifier.glassPress(pressSource),
    startAction = { Os4IconBadge(icon = icon, tint = tint) },
    endActions = {
      Icon(
        actionIcon(PageActionIcon.OPEN_EXTERNAL),
        contentDescription = null,
        modifier = Modifier.size(16.dp),
        tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
      )
    },
    onClick = onClick,
  )
}

@Composable
private fun SetupNote(@StringRes body: Int, @StringRes title: Int? = null) {
  val dark = LocalKeiHomeDarkTheme.current
  val accent = os4ReadableAccent(MiuixTheme.colorScheme.primary, dark)
  val density = LocalDensity.current
  val bodyStyle = setupBodyStyle(MiuixTheme.textStyles.footnote1, 1.50f)
  val iconTopOffset = remember(bodyStyle.lineHeight, density.density, density.fontScale) {
    if (bodyStyle.lineHeight.isSpecified) {
      with(density) { ((bodyStyle.lineHeight.toDp() - 16.dp) / 2f).coerceAtLeast(0.dp) }
    } else 2.dp
  }
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .squircleBackground(os4InsetSurfaceColor(), 16.dp)
      .squircleBorder(0.5.dp, os4SubtleBorderColor(alphaLight = 0.09f, alphaDark = 0.12f), 16.dp)
      .padding(horizontal = 14.dp, vertical = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalAlignment = Alignment.Top,
  ) {
    Icon(
      MiuixIcons.Symbol.Info.toCachedImageVector(),
      contentDescription = null,
      modifier = Modifier.padding(top = iconTopOffset).size(16.dp),
      tint = accent,
    )
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      if (title != null) {
        Text(
          text = stringResource(title),
          style = MiuixTheme.textStyles.footnote1,
          fontWeight = FontWeight.SemiBold,
          color = MiuixTheme.colorScheme.onSurface,
          modifier = Modifier.semantics { heading() },
        )
      }
      Text(
        text = stringResource(body),
        style = bodyStyle,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
    }
  }
}

@Composable
private fun SetupCombinedNotes(
  @StringRes primaryBody: Int,
  @StringRes primaryTitle: Int,
  @StringRes secondaryBody: Int,
) {
  val dark = LocalKeiHomeDarkTheme.current
  val accent = os4ReadableAccent(MiuixTheme.colorScheme.primary, dark)
  val density = LocalDensity.current
  val bodyStyle = setupBodyStyle(MiuixTheme.textStyles.footnote1, 1.50f)
  val iconTopOffset = remember(bodyStyle.lineHeight, density.density, density.fontScale) {
    if (bodyStyle.lineHeight.isSpecified) {
      with(density) { ((bodyStyle.lineHeight.toDp() - 16.dp) / 2f).coerceAtLeast(0.dp) }
    } else 2.dp
  }
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .squircleBackground(os4InsetSurfaceColor(), 16.dp)
      .squircleBorder(0.5.dp, os4SubtleBorderColor(alphaLight = 0.09f, alphaDark = 0.12f), 16.dp)
      .padding(horizontal = 14.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.Top,
    ) {
      Icon(
        MiuixIcons.Symbol.Info.toCachedImageVector(),
        contentDescription = null,
        modifier = Modifier.padding(top = iconTopOffset).size(16.dp),
        tint = accent,
      )
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = stringResource(primaryTitle),
          style = MiuixTheme.textStyles.footnote1,
          fontWeight = FontWeight.SemiBold,
          color = MiuixTheme.colorScheme.onSurface,
          modifier = Modifier.semantics { heading() },
        )
        Text(
          text = stringResource(primaryBody),
          style = bodyStyle,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
      }
    }
    Os4InsetDivider(start = 0.dp, end = 0.dp)
    Text(
      text = stringResource(secondaryBody),
      style = bodyStyle,
      color = MiuixTheme.colorScheme.onSurfaceSecondary,
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SetupConnectionPanel(model: HomeViewModel) {
  val state by model.scopeRequests.state.collectAsStateWithLifecycle()
  val plan = state.plan
  val trustedPlan = if (state.connected && !state.readFailed) plan else null
  val connectionColor = desktopStatusColor(if (state.connected) StatusTone.READY else StatusTone.WARNING)
  val scopeColor = desktopStatusColor(if (trustedPlan?.complete == true) StatusTone.READY else StatusTone.WARNING)
  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(16.dp)) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Os4IconBadge(
          icon = if (state.connected) MiuixIcons.Symbol.Ok.toCachedImageVector()
          else MiuixIcons.Symbol.Info.toCachedImageVector(),
          tint = connectionColor,
        )
        FlowRow(
          modifier = Modifier.weight(1f),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          MetadataPill(
            stringResource(if (state.connected) R.string.setup_os4_module_ready else R.string.setup_os4_module_pending),
            connectionColor,
          )
          val label = if (trustedPlan != null) {
            stringResource(R.string.setup_os4_scopes_granted, trustedPlan.requiredGranted, trustedPlan.requiredEligible.size)
          } else {
            stringResource(R.string.setup_os4_scopes_unknown)
          }
          MetadataPill(label, scopeColor)
        }
      }
      Os4AnimatedVisibility(state.canRequest || state.requesting) {
        TextButton(
          text = stringResource(R.string.scope_request),
          onClick = model.scopeRequests::request,
          enabled = !state.requesting,
          colors = ButtonDefaults.textButtonColorsPrimary(),
          modifier = Modifier.fillMaxWidth(),
        )
      }
      val feedback = when {
        state.readFailed -> R.string.scope_read_failed
        plan?.complete == true -> null
        state.feedback == ScopeRequestFeedback.APPROVED -> R.string.scope_partial
        state.feedback == ScopeRequestFeedback.FAILED -> R.string.scope_failed
        state.feedback == ScopeRequestFeedback.RETURNED -> R.string.scope_returned
        state.feedback == ScopeRequestFeedback.TIMEOUT -> R.string.scope_timeout
        else -> null
      }
      Os4AnimatedVisibility(feedback != null) {
        feedback?.let { res ->
          Text(
            text = stringResource(res),
            style = setupBodyStyle(MiuixTheme.textStyles.footnote1, 1.46f),
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
          )
        }
      }
      Os4AnimatedVisibility(state.requesting) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
      }
    }
  }
}

@Composable
private fun SetupStorageHelp() {
  var showing by rememberSaveable { mutableStateOf(false) }
  var mounted by remember { mutableStateOf(showing) }

  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
    Os4NavigationRow(
      title = stringResource(R.string.setup_local_icons_title),
      summary = stringResource(R.string.setup_local_icons_summary),
      icon = MiuixIcons.Symbol.Folder.toCachedImageVector(),
      tint = Os4BadgePalette.Gold,
      onClick = {
        mounted = true
        showing = true
      },
    )
  }
  if (mounted) {
    val sheetScroll = rememberScrollState()
    Os4DetailsSheet(
      show = showing,
      title = stringResource(R.string.setup_local_icons_title),
      scrollContent = false,
      scrollOffset = { sheetScroll.value.toFloat() },
      modifier = Modifier.testTag("setup.storage-help.sheet"),
      onDismissRequest = { showing = false },
      onDismissFinished = { if (!showing) mounted = false },
    ) {
      Os4ExplanationSheetBody(
        items = listOf(
          stringResource(R.string.setup_local_icons_body),
          stringResource(R.string.generated_pack_retention_note),
        ),
        onDismiss = { showing = false },
        scrollState = sheetScroll,
      )
    }
  }
}

private fun setupBodyStyle(base: TextStyle, multiplier: Float): TextStyle {
  val fontSize = if (base.fontSize.isSpecified) base.fontSize else 14.sp
  return base.copy(
    lineHeight = fontSize * multiplier,
    lineBreak = LineBreak.Paragraph,
    lineHeightStyle = LineHeightStyle(
      alignment = LineHeightStyle.Alignment.Center,
      trim = LineHeightStyle.Trim.None,
    ),
  )
}
