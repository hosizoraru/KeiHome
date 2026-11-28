package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.R
import os.kei.hyper.home.data.MonetColorFamily
import os.kei.hyper.home.data.MonetPaletteSnapshot
import os.kei.hyper.home.data.MonetPaletteSource
import os.kei.hyper.home.data.MonetReadState
import os.kei.hyper.home.ui.components.Os4ShimmerPlaceholder
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun monetStyleLabel(style: os.kei.hyper.home.data.MonetSchemeStyle): String = stringResource(when (style) {
  os.kei.hyper.home.data.MonetSchemeStyle.TONAL_SPOT -> R.string.monet_style_tonal
  os.kei.hyper.home.data.MonetSchemeStyle.VIBRANT -> R.string.monet_style_vibrant
  os.kei.hyper.home.data.MonetSchemeStyle.NEUTRAL -> R.string.monet_style_neutral
  os.kei.hyper.home.data.MonetSchemeStyle.MONOCHROME -> R.string.monet_style_mono
  os.kei.hyper.home.data.MonetSchemeStyle.EXPRESSIVE -> R.string.monet_style_expressive
  os.kei.hyper.home.data.MonetSchemeStyle.RAINBOW -> R.string.monet_style_rainbow
  os.kei.hyper.home.data.MonetSchemeStyle.FRUIT_SALAD -> R.string.monet_style_fruit_salad
  os.kei.hyper.home.data.MonetSchemeStyle.COLOROS_INSPIRATION -> R.string.pack_style_inspiration
})

@Composable
internal fun monetStyleLabel(style: String?): String = when (style) {
  "TONAL_SPOT" -> monetStyleLabel(os.kei.hyper.home.data.MonetSchemeStyle.TONAL_SPOT)
  "VIBRANT" -> monetStyleLabel(os.kei.hyper.home.data.MonetSchemeStyle.VIBRANT)
  "NEUTRAL", "SPRITZ" -> monetStyleLabel(os.kei.hyper.home.data.MonetSchemeStyle.NEUTRAL)
  "MONOCHROME", "MONOCHROMATIC" -> monetStyleLabel(os.kei.hyper.home.data.MonetSchemeStyle.MONOCHROME)
  "EXPRESSIVE" -> monetStyleLabel(os.kei.hyper.home.data.MonetSchemeStyle.EXPRESSIVE)
  "RAINBOW" -> monetStyleLabel(os.kei.hyper.home.data.MonetSchemeStyle.RAINBOW)
  "FRUIT_SALAD" -> monetStyleLabel(os.kei.hyper.home.data.MonetSchemeStyle.FRUIT_SALAD)
  "COLOROS_INSPIRATION" -> monetStyleLabel(os.kei.hyper.home.data.MonetSchemeStyle.COLOROS_INSPIRATION)
  else -> style?.takeIf { it.isNotBlank() } ?: stringResource(R.string.monet_unknown)
}

@Composable
private fun paletteStatus(readFailed: Boolean): String =
  stringResource(if (readFailed) R.string.monet_unavailable else R.string.monet_loading)

@Composable
internal fun MonetDetailCard(
  snapshot: MonetPaletteSnapshot?,
  readFailed: Boolean,
) {
  Card(
    modifier = Modifier.fillMaxWidth().os4ContentSize(),
    insideMargin = PaddingValues(0.dp),
  ) {
    if (snapshot == null || readFailed) {
      Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = paletteStatus(readFailed),
          style = MiuixTheme.textStyles.body1,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
        if (snapshot == null && !readFailed) {
          Os4ShimmerPlaceholder(Modifier.fillMaxWidth(0.6f).height(14.dp), cornerRadius = 6.dp)
          Os4ShimmerPlaceholder(Modifier.fillMaxWidth(0.85f).height(14.dp), cornerRadius = 6.dp)
        }
      }
      return@Card
    }

    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      MonetMetric(
        label = stringResource(R.string.monet_wallpaper_colors),
        value = wallpaperColorsValue(snapshot),
      )
      if (snapshot.wallpaper.state == MonetReadState.AVAILABLE) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          snapshot.wallpaper.colors.forEach { color ->
            val hex = "#%06X".format(java.util.Locale.ROOT, color and 0xFFFFFF)
            val description = stringResource(R.string.monet_wallpaper_color_description, hex)
            val swatchBorder = os.kei.hyper.home.ui.components.os4SubtleBorderColor(0.16f, 0.16f)
            Box(
              modifier = Modifier
                .size(24.dp)
                .squircleBackground(Color(color), 6.dp)
                .squircleBorder(0.75.dp, swatchBorder, 6.dp)
                .semantics { contentDescription = description },
            )
          }
        }
      }
      MonetMetric(
        label = stringResource(R.string.monet_launcher_palette),
        value = paletteValue(snapshot.launcherPalette),
      )
      MonetMetric(
        label = stringResource(R.string.monet_framework_palette),
        value = paletteValue(snapshot.frameworkPalette),
      )
      MonetMetric(
        label = stringResource(R.string.monet_themed_icons),
        value = themedIconValue(snapshot),
      )
      if (snapshot.activePalette.state == MonetReadState.AVAILABLE) {
        val source = if (snapshot.selectedPalette != null) {
          stringResource(R.string.monet_selected_palette)
        } else if (snapshot.launcherPalette.state == MonetReadState.AVAILABLE) {
          stringResource(R.string.monet_launcher_palette)
        } else {
          stringResource(R.string.monet_framework_palette)
        }
        Text(
          text = stringResource(R.string.monet_source, source),
          style = MiuixTheme.textStyles.body2,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          snapshot.families.forEach { family ->
            MonetFamilySwatch(family)
          }
        }
      }
      Text(
        text = stringResource(
          R.string.monet_current_scheme,
          monetStyleLabel(snapshot.style),
        ),
        style = MiuixTheme.textStyles.body2,
      )
      snapshot.monochrome.colorHex?.let { color ->
        Text(
          text = stringResource(R.string.monet_icon_color, color),
          style = MiuixTheme.textStyles.body2,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
      }
      Text(
        text = stringResource(R.string.monet_icon_rendering_note),
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
    }
  }
}

@Composable
private fun wallpaperColorsValue(snapshot: MonetPaletteSnapshot): String =
  when (snapshot.wallpaper.state) {
    MonetReadState.AVAILABLE -> stringResource(
      R.string.monet_wallpaper_colors_value,
      snapshot.wallpaper.colors.size,
    )
    MonetReadState.NOT_PROVIDED -> stringResource(R.string.monet_wallpaper_not_provided)
    MonetReadState.UNAVAILABLE -> stringResource(R.string.monet_wallpaper_unavailable)
  }

@Composable
private fun paletteValue(palette: MonetPaletteSource): String =
  when (palette.state) {
    MonetReadState.AVAILABLE -> stringResource(
      R.string.monet_state_available,
      palette.generatedColorCount,
    )
    MonetReadState.NOT_PROVIDED -> stringResource(R.string.monet_state_not_provided)
    MonetReadState.UNAVAILABLE -> stringResource(R.string.monet_state_unavailable)
  }

@Composable
private fun themedIconValue(snapshot: MonetPaletteSnapshot): String =
  when (snapshot.monochrome.enabled) {
    true -> stringResource(R.string.monet_themed_icons_on)
    false -> stringResource(R.string.monet_themed_icons_off)
    null -> stringResource(R.string.monet_themed_icons_unknown)
  }

@Composable
private fun MonetMetric(label: String, value: String) {
  Column {
    Text(
      text = label,
      style = MiuixTheme.textStyles.footnote1,
      color = MiuixTheme.colorScheme.onSurfaceSecondary,
    )
    Text(text = value, style = MiuixTheme.textStyles.body1)
  }
}

@Composable
private fun MonetFamilySwatch(family: MonetColorFamily) {
  val name = when (family.name) {
    "primary" -> stringResource(R.string.monet_family_primary)
    "secondary" -> stringResource(R.string.monet_family_secondary)
    "tertiary" -> stringResource(R.string.monet_family_tertiary)
    "neutral" -> stringResource(R.string.monet_family_neutral)
    "neutral-variant" -> stringResource(R.string.monet_family_neutral_variant)
    else -> family.name
  }
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = name,
      modifier = Modifier.weight(1f),
      style = MiuixTheme.textStyles.footnote1,
      color = MiuixTheme.colorScheme.onSurfaceSecondary,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
      family.colors
        .filter { it.tone in listOf(0, 20, 40, 60, 80, 100) }
        .take(6)
        .forEach { color ->
          val hex = "#%08X".format(java.util.Locale.ROOT, color.value)
          val description = color.tone?.let { tone ->
            stringResource(R.string.monet_swatch_tone_description, name, tone, hex)
          } ?: stringResource(R.string.monet_swatch_description, name, hex)
          val swatchBorder = os.kei.hyper.home.ui.components.os4SubtleBorderColor(0.16f, 0.16f)
          Box(
            modifier = Modifier
              .size(18.dp)
              .squircleBackground(Color(color.value), 5.dp)
              .squircleBorder(0.5.dp, swatchBorder, 5.dp)
              .semantics { contentDescription = description },
          )
        }
    }
  }
}
