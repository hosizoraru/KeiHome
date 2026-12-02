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
  val cached = remember(cacheKey) { ApplePreviewImages.cache.get(cacheKey)?.bitmap }
  val image by produceState<ImageBitmap?>(cached, cacheKey) {
    if (maskPolicy == null) {
      value = null
      return@produceState
    }
    value = withContext(ApplePreviewImages.decodeDispatcher) {
      val epoch = ApplePreviewImages.currentGeneration()
      val mtime = file.lastModified()
      val length = file.length()
      ApplePreviewImages.cache.get(cacheKey)
        ?.takeIf { it.lastModified == mtime && it.length == length }
        ?.let { return@withContext it.bitmap }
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
      clipped.asImageBitmap().also {
        ApplePreviewImages.putIfCurrent(epoch, cacheKey, ApplePreviewImages.Entry(mtime, length, it))
      }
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

internal object ApplePreviewImages {
  internal class Entry(val lastModified: Long, val length: Long, val bitmap: ImageBitmap)

  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val decodeDispatcher = Dispatchers.IO.limitedParallelism(2)

  private val lock = Any()
  private var generation = 0L

  val cache = object : LruCache<String, Entry>(8 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Entry): Int = value.bitmap.width * value.bitmap.height * 4
  }

  fun currentGeneration(): Long = synchronized(lock) { generation }

  fun putIfCurrent(epoch: Long, key: String, entry: Entry) = synchronized(lock) {
    if (epoch == generation) cache.put(key, entry)
  }

  fun clear() = synchronized(lock) {
    generation++
    cache.evictAll()
  }

  fun sizeBytes(): Long = synchronized(lock) { cache.size().toLong() }
}
