package os.kei.hyper.home.ui.main

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import os.kei.hyper.home.R
import os.kei.hyper.home.data.ColorOsStyle
import os.kei.hyper.home.iconpack.CustomIconSelection
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackEntry
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.ui.components.Os4FilterChip
import os.kei.hyper.home.ui.components.Os4ShimmerPlaceholder
import os.kei.hyper.home.ui.components.Os4ViewTabs
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class SourceIconPreviewKey(
  val pack: String,
  val source: IconPackSource,
  val entry: String,
  val dark: Boolean,
)

@Composable
internal fun CustomIconOriginTabs(
  counts: List<Int>,
  selected: Int,
  onSelect: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  Os4ViewTabs(
    items = listOf(R.string.browser_all, R.string.browser_badge_user, R.string.browser_badge_system)
      .mapIndexed { index, label -> "${stringResource(label)} (${counts[index]})" },
    selectedIndex = selected,
    onSelect = onSelect,
    modifier = modifier.fillMaxWidth().testTag("custom-icons.origins"),
  )
}

@Composable
internal fun CustomIconOriginChips(
  counts: List<Int>,
  selected: Int,
  onSelect: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  val labels = listOf(R.string.browser_all, R.string.browser_badge_user, R.string.browser_badge_system)
  FlowRow(
    modifier = modifier.fillMaxWidth().testTag("custom-icons.origins"),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    labels.forEachIndexed { index, labelRes ->
      Os4FilterChip(
        label = "${stringResource(labelRes)} (${counts[index]})",
        selected = selected == index,
        onClick = { onSelect(index) },
      )
    }
  }
}

@Composable
internal fun SourceIconArtwork(
  controller: CustomIconsController,
  pack: IconPackDescriptor,
  entry: IconPackEntry,
  dark: Boolean,
  iconSize: Dp = 60.dp,
) {
  val key = SourceIconPreviewKey(pack.id, pack.source, entry.key, dark)
  val result by produceState<Pair<SourceIconPreviewKey, Bitmap?>?>(null, key) {
    val bitmap = try { controller.preview(pack, entry, dark) }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { null }
    value = key to bitmap
  }
  val matched = result?.takeIf { it.first == key }
  CustomIconArtwork(matched?.second, loading = matched == null, iconSize = iconSize)
}

@Composable
internal fun SavedIconArtwork(
  controller: CustomIconsController,
  item: CustomIconSelection,
  dark: Boolean,
  iconSize: Dp = 60.dp,
) {
  val key = item.token to dark
  val result by produceState<Pair<Pair<String, Boolean>, Bitmap?>?>(null, key) {
    val bitmap = try { controller.preview(item, dark) }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { null }
    value = key to bitmap
  }
  val matched = result?.takeIf { it.first == key }
  CustomIconArtwork(matched?.second, loading = matched == null, iconSize = iconSize)
}

@Composable
internal fun CustomIconArtwork(
  bitmap: Bitmap?,
  loading: Boolean = false,
  iconSize: Dp = 60.dp,
) {
  val image = remember(bitmap) { bitmap?.asImageBitmap() }
  Crossfade(
    targetState = image to loading,
    modifier = Modifier.size(iconSize),
    animationSpec = tween(180),
    label = "custom-icon-artwork",
  ) { (img, isLoading) ->
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      when {
        img != null -> Image(img, contentDescription = null, modifier = Modifier.fillMaxSize())
        isLoading -> Os4ShimmerPlaceholder(Modifier.fillMaxSize(), cornerRadius = 12.dp)
        else -> Icon(
          actionIcon(PageActionIcon.PACKS),
          contentDescription = null,
          tint = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
      }
    }
  }
}

@Composable
internal fun customIconSourceTitle(pack: IconPackDescriptor): String {
  val profile = pack.colorOsProfile ?: return pack.displayName
  if (pack.source !is IconPackSource.Builtin) return pack.displayName
  if (profile.builtin?.key == "coloros-runtime-fallback") return stringResource(R.string.system_fallback_title)
  val style = ColorOsStyle.entries.firstOrNull { it.key == profile.style } ?: return pack.displayName
  val title = stringResource(colorOsStyleLabel(style))
  return if (profile.artPlus == true) stringResource(R.string.custom_icons_style_art_on, title) else title
}
