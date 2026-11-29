package os.kei.hyper.home.ui.apple

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import os.kei.hyper.home.R
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.Os4ShimmerPlaceholder
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun AppleArtworkThumb(
  file: File,
  label: String,
  size: Dp = 76.dp,
  dark: Boolean = false,
  maskPolicy: IconMaskPolicy?,
) {
  val sizePx = with(LocalDensity.current) { size.roundToPx() }
  val cacheKey = "${file.path}:$sizePx:${maskPolicy?.identity}"
  val cached = remember(cacheKey) { ApplePreviewImages.cache.get(cacheKey) }
  val image by produceState<ImageBitmap?>(cached, cacheKey) {
    if (maskPolicy == null) {
      value = null
      return@produceState
    }
    value = withContext(Dispatchers.IO) {
      ApplePreviewImages.cache.get(cacheKey)?.let { return@withContext it }
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeFile(file.path, bounds)
      var sample = 1
      while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= sizePx) sample *= 2
      val bitmap = BitmapFactory.decodeFile(
        file.path,
        BitmapFactory.Options().apply { inSampleSize = sample },
      ) ?: return@withContext null
      val clipped = IconMaskPolicy.clip(bitmap, maskPolicy.resolve(null))
      if (clipped !== bitmap) bitmap.recycle()
      clipped.asImageBitmap().also { ApplePreviewImages.cache.put(cacheKey, it) }
    }
  }
  Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Box(Modifier.size(size)) {
      Crossfade(targetState = image, animationSpec = tween(160), label = "apple-artwork") { bitmap ->
        if (bitmap != null) Image(bitmap, label, Modifier.fillMaxSize())
        else Os4ShimmerPlaceholder(Modifier.fillMaxSize(), cornerRadius = 14.dp)
      }
    }
    Text(
      label,
      style = MiuixTheme.textStyles.footnote1,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      textAlign = TextAlign.Center,
    )
  }
}

@Composable
internal fun AppleBatchProgressCard(state: ApplePackUiState, onCancel: () -> Unit) {
  val progress = state.batchProgress
  val fraction = progress?.takeIf { it.total > 0 }?.let { (it.done.toFloat() / it.total).coerceIn(0f, 1f) }
  val animatedFraction by animateFloatAsState(fraction ?: 0f, Os4Motion.stateSpring(), label = "apple-batch-progress")
  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    BasicComponent(
      title = stringResource(R.string.apple_batch_progress, progress?.done ?: 0, progress?.total ?: 0),
      summary = progress?.label?.takeIf { it.isNotBlank() },
    )
    LinearProgressIndicator(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
      progress = if (fraction != null) animatedFraction else null,
    )
    BasicComponent(title = stringResource(R.string.apple_batch_cancel), onClick = onCancel)
  }
}

private object ApplePreviewImages {
  val cache = object : LruCache<String, ImageBitmap>(8 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
  }
}
