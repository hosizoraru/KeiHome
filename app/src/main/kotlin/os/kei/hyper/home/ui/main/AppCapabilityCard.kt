package os.kei.hyper.home.ui.main

import android.graphics.Bitmap
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppIconPreviews
import os.kei.hyper.home.data.IconCapabilityStatus
import os.kei.hyper.home.data.IconPreviewRepository
import os.kei.hyper.home.data.InstalledIconCapability
import os.kei.hyper.home.iconpack.NativeAdaptiveIconMask
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4ShimmerPlaceholder
import os.kei.hyper.home.ui.components.Os4TrailingChevron
import os.kei.hyper.home.ui.components.os4ReadableAccent
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.icon.symbol.Help
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import androidx.compose.ui.semantics.onClick

private enum class PreviewWellTone { LIGHT, DARK }

private val defaultAdaptiveIconMaskPath by lazy {
  AdaptiveIconDrawable(ColorDrawable(android.graphics.Color.WHITE), null).apply {
    setBounds(0, 0, 100, 100)
  }.iconMask.asComposePath()
}

@Composable
internal fun AppCapabilityCard(
  app: InstalledIconCapability,
  repository: IconPreviewRepository,
  generation: Int,
  configuration: String,
  colors: IconPreviewColors?,
  showPreviews: Boolean,
  browser: IconBrowserRow? = null,
  source: IconBrowserSource? = null,
  model: HomeViewModel? = null,
  showOriginBadge: Boolean = true,
  provenance: AppIconProvenance? = null,
  onInspect: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val initialPreview = remember(app, generation, configuration, source?.revision) {
    if (model != null && browser != null) peekBrowserPreview(model, browser, source) else repository.peek(app)
  }
  val previews by produceState<AppIconPreviews?>(initialPreview, app, generation, configuration, source?.revision) {
    value = if (model != null && browser != null) browserPreview(model, browser, source) else repository.load(app)
  }
  val loading = previews == null
  val dark = LocalKeiHomeDarkTheme.current
  val effectiveProvenance = provenance ?: browser?.let { resolveAppIconProvenance(it, source) }

  val inspectLabel = stringResource(R.string.preview_glass_inspect)
  Card(
    modifier = modifier.fillMaxWidth(),
    insideMargin = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    pressFeedbackType = PressFeedbackType.Sink,
    showIndication = true,
    onClick = onInspect,
  ) {
    Column(
      modifier = Modifier.semantics { onClick(label = inspectLabel, action = null) },
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val icon = previews?.let { if (dark) it.dark ?: it.light else it.light ?: it.dark }
        Crossfade(
          targetState = loading,
          modifier = Modifier.size(40.dp),
          animationSpec = tween(180),
          label = "app-card-header-icon",
        ) { isLoading ->
          if (isLoading) Os4ShimmerPlaceholder(Modifier.size(40.dp), cornerRadius = 10.dp)
          else PreviewIcon(
            icon,
            null,
            null,
            Modifier.size(40.dp).let { base ->
              if (!dark) base.squircleBorder(0.5.dp, Color(0xFF1F2430).copy(alpha = 0.10f), 10.dp)
              else base
            },
            maskPathData = previews?.maskPathData,
          )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
              app.label,
              modifier = Modifier.weight(1f, fill = false),
              style = MiuixTheme.textStyles.body2.copy(fontWeight = FontWeight.SemiBold),
              color = MiuixTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            if (showOriginBadge && browser?.installed == true) {
              CompactTagPill(
                text = stringResource(if (app.systemApp) R.string.browser_badge_system else R.string.browser_badge_user),
                accent = if (app.systemApp) MiuixTheme.colorScheme.onSurfaceSecondary else MiuixTheme.colorScheme.primary,
              )
            }
          }
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            if (source != null && effectiveProvenance != null) {
              CompactTagPill(
                text = originPillLabel(effectiveProvenance),
                accent = originAccentColor(effectiveProvenance.origin, dark),
              )
              if (effectiveProvenance.resourceFormat.isNotableFormat()) {
                CompactTagPill(
                  text = resourceFormatLabel(effectiveProvenance.resourceFormat),
                  accent = MiuixTheme.colorScheme.onSurfaceSecondary,
                )
              }
            }
            CapabilityPill(
              label = stringResource(R.string.apps_night_feature),
              status = app.nightMode,
              positiveColor = colorResource(
                if (dark) R.color.status_hero_loaded_accent_dark else R.color.status_hero_loaded_accent,
              ),
              compact = true,
            )
            CapabilityPill(label = "Monet", status = app.monochrome, compact = true)
            if (browser != null && browser.installed && !app.hasLauncher) {
              CompactTagPill(
                text = stringResource(R.string.browser_badge_no_launcher),
                accent = MiuixTheme.colorScheme.onSurfaceSecondary,
              )
            }
            if (!app.personalProfile) {
              CompactTagPill(
                text = stringResource(R.string.profile_user, app.userId),
                accent = MiuixTheme.colorScheme.primary,
              )
            }
          }
        }
        Os4TrailingChevron()
      }
      if (showPreviews) {
        Row(
          Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          CompactPreviewSlot(
            shortLabel = stringResource(R.string.browser_slot_light_short),
            contentLabel = stringResource(R.string.monet_preview_light),
            bitmap = previews?.light,
            modifier = Modifier.weight(1f),
            loading = loading,
            wellTone = PreviewWellTone.LIGHT,
          )
          CompactPreviewSlot(
            shortLabel = stringResource(R.string.browser_slot_dark_short),
            contentLabel = stringResource(R.string.monet_preview_dark),
            bitmap = previews?.dark ?: previews?.light,
            modifier = Modifier.weight(1f),
            loading = loading,
            wellTone = PreviewWellTone.DARK,
          )
          val lightMono = previews?.lightMonochrome
          CompactPreviewSlot(
            shortLabel = stringResource(R.string.browser_slot_monet_light_short),
            contentLabel = stringResource(R.string.browser_preview_monet_light),
            bitmap = if (colors != null) lightMono ?: previews?.light else null,
            foreground = colors?.lightForeground?.takeIf { lightMono != null },
            background = colors?.lightBackground?.takeIf { lightMono != null },
            backgroundMask = previews?.backgroundMask,
            maskPathData = previews?.maskPathData,
            fallbackToOriginal = previews != null && colors != null && lightMono == null,
            modifier = Modifier.weight(1f),
            loading = loading,
            wellTone = PreviewWellTone.LIGHT,
          )
          val darkMono = previews?.darkMonochrome
          CompactPreviewSlot(
            shortLabel = stringResource(R.string.browser_slot_monet_dark_short),
            contentLabel = stringResource(R.string.browser_preview_monet_dark),
            bitmap = if (colors != null) darkMono ?: previews?.dark ?: previews?.light else null,
            foreground = colors?.darkForeground?.takeIf { darkMono != null },
            background = colors?.darkBackground?.takeIf { darkMono != null },
            backgroundMask = previews?.backgroundMask,
            maskPathData = previews?.maskPathData,
            fallbackToOriginal = previews != null && colors != null && darkMono == null,
            modifier = Modifier.weight(1f),
            loading = loading,
            wellTone = PreviewWellTone.DARK,
          )
        }
      }
    }
  }
}

private fun IconResourceFormat.isNotableFormat(): Boolean = when (this) {
  IconResourceFormat.LAYER_ANIMATING,
  IconResourceFormat.ANIMATING,
  IconResourceFormat.FANCY_MAML,
  IconResourceFormat.LAYERED_STATIC -> true
  IconResourceFormat.PALETTE_MAML,
  IconResourceFormat.DAY_NIGHT_MAML,
  IconResourceFormat.STATIC_PNG,
  IconResourceFormat.APK_NATIVE -> false
}

@Composable
private fun CompactTagPill(text: String, accent: Color) {
  MetadataPill(label = text, color = accent, compact = true)
}

@Composable
internal fun CapabilityPill(
  label: String,
  status: IconCapabilityStatus,
  positiveColor: Color? = null,
  compact: Boolean = false,
) {
  val value = stringResource(when (status) {
    IconCapabilityStatus.DETECTED -> R.string.apps_supported
    IconCapabilityStatus.NOT_DETECTED -> R.string.apps_not_provided
    IconCapabilityStatus.UNKNOWN -> R.string.status_needs_verification
  })
  val darkTheme = LocalKeiHomeDarkTheme.current
  val rawColor = when (status) {
    IconCapabilityStatus.DETECTED -> positiveColor ?: MiuixTheme.colorScheme.primary
    IconCapabilityStatus.NOT_DETECTED -> MiuixTheme.colorScheme.onSurfaceSecondary
    IconCapabilityStatus.UNKNOWN -> Os4BadgePalette.Warning
  }
  val tint = if (status == IconCapabilityStatus.NOT_DETECTED) {
    if (darkTheme) MiuixTheme.colorScheme.onSurfaceSecondary else Color(0xFF424650)
  } else {
    os4ReadableAccent(rawColor, darkTheme)
  }
  MetadataPill(
    label = label,
    color = rawColor,
    compact = compact,
    modifier = Modifier.semantics(mergeDescendants = true) { stateDescription = value },
    trailingContent = {
      when (status) {
        IconCapabilityStatus.DETECTED -> Icon(rememberSymbolPainter(MiuixIcons.Symbol.Ok, defaultSize = 28.dp), null, Modifier.size(11.dp), tint = tint)
        IconCapabilityStatus.UNKNOWN -> Icon(rememberSymbolPainter(MiuixIcons.Symbol.Help, defaultSize = 28.dp), null, Modifier.size(11.dp), tint = tint)
        IconCapabilityStatus.NOT_DETECTED -> Text("\u2014", style = MiuixTheme.textStyles.footnote2, color = tint)
      }
    },
  )
}

@Composable
private fun CompactPreviewSlot(
  shortLabel: String,
  contentLabel: String,
  bitmap: Bitmap?,
  modifier: Modifier,
  foreground: Int? = null,
  background: Int? = null,
  backgroundMask: Bitmap? = null,
  maskPathData: String? = null,
  fallbackToOriginal: Boolean = false,
  loading: Boolean = false,
  wellTone: PreviewWellTone,
) {
  val darkTheme = LocalKeiHomeDarkTheme.current
  // Light slots use cool daylight slate so white squircles pop; Dark slots use an authentic dark stage.
  val wellColor = when (wellTone) {
    PreviewWellTone.LIGHT -> if (darkTheme) Color(0xFF343842) else Color(0xFFECEFF5)
    PreviewWellTone.DARK -> if (darkTheme) Color(0xFF282B33) else Color(0xFF21242D)
  }
  val wellBorder = when (wellTone) {
    PreviewWellTone.LIGHT -> if (darkTheme) Color.White.copy(alpha = 0.08f) else Color(0xFF1F2430).copy(alpha = 0.10f)
    PreviewWellTone.DARK -> if (darkTheme) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.14f)
  }
  val labelColor = when (wellTone) {
    PreviewWellTone.LIGHT -> if (darkTheme) {
      MiuixTheme.colorScheme.onSurfaceSecondary.copy(alpha = if (fallbackToOriginal) 0.60f else 0.92f)
    } else {
      Color(if (fallbackToOriginal) 0xFF6B707D else 0xFF3E424D)
    }
    PreviewWellTone.DARK -> if (darkTheme) {
      MiuixTheme.colorScheme.onSurfaceSecondary.copy(alpha = if (fallbackToOriginal) 0.60f else 0.92f)
    } else {
      Color(if (fallbackToOriginal) 0xFF9EA4B3 else 0xFFDCE0EA)
    }
  }
  Row(
    modifier = modifier
      .height(38.dp)
      .squircleBackground(wellColor, 11.dp)
      .squircleBorder(0.5.dp, wellBorder, 11.dp)
      .padding(horizontal = 5.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
  ) {
    Crossfade(
      targetState = loading,
      modifier = Modifier.size(26.dp),
      animationSpec = tween(180),
      label = "compact-preview-icon",
    ) { isLoading ->
      if (isLoading) Os4ShimmerPlaceholder(Modifier.size(26.dp), cornerRadius = 7.dp)
      else PreviewIcon(
        bitmap,
        foreground,
        background,
        Modifier.size(26.dp).semantics { contentDescription = contentLabel },
        backgroundMask,
        maskPathData,
      )
    }
    Text(
      shortLabel,
      style = MiuixTheme.textStyles.footnote2,
      fontWeight = FontWeight.Medium,
      color = labelColor,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Clip,
    )
  }
}

@Composable
internal fun CurrentAppearanceIcon(
  previews: AppIconPreviews?,
  monetEnabled: Boolean,
  colors: IconPreviewColors?,
  modifier: Modifier,
  placeholder: (@Composable () -> Unit)? = null,
) {
  val night = LocalKeiHomeDarkTheme.current
  val bitmap = previews?.let { if (night) it.dark ?: it.light else it.light }
  val mono = previews?.let { if (night) it.darkMonochrome ?: it.lightMonochrome else it.lightMonochrome }
  val palette = colors?.takeIf { monetEnabled && mono != null }
  Crossfade(
    targetState = bitmap == null && palette == null && placeholder != null,
    animationSpec = tween(220),
    label = "current-appearance-icon",
  ) { showPlaceholder ->
    if (showPlaceholder && placeholder != null) {
      placeholder()
    } else {
      PreviewIcon(
        if (palette != null) mono else bitmap,
        if (night) palette?.darkForeground else palette?.lightForeground,
        if (night) palette?.darkBackground else palette?.lightBackground,
        modifier,
        previews?.backgroundMask,
        previews?.maskPathData,
      )
    }
  }
}

@Composable
internal fun PreviewIcon(
  bitmap: Bitmap?,
  foreground: Int?,
  background: Int?,
  modifier: Modifier,
  backgroundMask: Bitmap? = null,
  maskPathData: String? = null,
) {
  val maskImage = remember(backgroundMask) { backgroundMask?.asImageBitmap() }
  val image = remember(bitmap) { bitmap?.asImageBitmap() }
  val publishedShape = remember(maskPathData) {
    maskPathData?.let {
      NativeAdaptiveIconMask.fromPathData("published-preview", it)
    }?.let { mask ->
      GenericShape { size, _ ->
        addPath(mask.pathForBounds(android.graphics.Rect(0, 0, size.width.toInt(), size.height.toInt())).asComposePath())
      }
    }
  }
  val placeholder = MiuixTheme.colorScheme.surfaceVariant
  if (image != null && foreground == null) {
    Image(
      image,
      contentDescription = null,
      modifier = if (publishedShape != null) modifier.clip(publishedShape) else modifier,
    )
  } else Canvas(if (publishedShape != null) modifier.clip(publishedShape) else modifier) {
    if (maskImage != null && background != null) drawImage(
      maskImage,
      dstSize = IntSize(size.width.toInt(), size.height.toInt()),
      colorFilter = ColorFilter.tint(Color(background)),
    ) else if (publishedShape != null) drawRect(background?.let(::Color) ?: placeholder)
    else scale(size.width / 100f, size.height / 100f, pivot = Offset.Zero) {
      drawPath(defaultAdaptiveIconMaskPath, background?.let(::Color) ?: placeholder)
    }
    if (image != null && foreground != null) drawImage(
      image,
      dstSize = IntSize(size.width.toInt(), size.height.toInt()),
      colorFilter = ColorFilter.tint(Color(foreground)),
    )
  }
}
