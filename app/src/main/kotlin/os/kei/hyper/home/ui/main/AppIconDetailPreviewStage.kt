package os.kei.hyper.home.ui.main

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppIconPreviews
import os.kei.hyper.home.ui.components.IconPreviewArtworkFrame
import os.kei.hyper.home.ui.components.IconPreviewComparison
import os.kei.hyper.home.ui.components.IconPreviewMode
import os.kei.hyper.home.ui.components.Os4ShimmerPlaceholder
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun AppIconDetailPreviewStage(
  previews: AppIconPreviews?,
  colors: IconPreviewColors?,
  mode: IconPreviewMode,
) {
  val appDark = LocalKeiHomeDarkTheme.current
  IconPreviewComparison(mode) { dark, modifier ->
    val stageBg = when {
      dark -> Color(0xFF1E2129)
      appDark -> Color(0xFF343842)
      else -> Color(0xFFECEFF6)
    }
    val stageBorder = when {
      dark -> Color.White.copy(alpha = 0.08f)
      appDark -> Color.White.copy(alpha = 0.08f)
      else -> Color(0xFF1F2430).copy(alpha = 0.10f)
    }
    val stageTextColor = when {
      dark -> Color(0xFFDCE0EA)
      appDark -> Color(0xFFDCE0EA)
      else -> Color(0xFF3C404B)
    }
    val originalPillBg = when {
      dark -> Color.White.copy(alpha = 0.12f)
      appDark -> Color.White.copy(alpha = 0.12f)
      else -> Color.White.copy(alpha = 0.78f)
    }
    Column(
      modifier
        .squircleBackground(stageBg, 18.dp)
        .squircleBorder(0.5.dp, stageBorder, 18.dp)
        .padding(horizontal = 10.dp, vertical = 14.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      val original = if (dark) previews?.dark ?: previews?.light else previews?.light ?: previews?.dark
      DetailPreviewSlot(
        label = stringResource(if (dark) R.string.preview_glass_dark else R.string.preview_glass_light),
        bitmap = original,
        labelColor = stageTextColor,
        originalPillBg = originalPillBg,
        loading = previews == null,
      )
      val monochrome = if (dark) previews?.darkMonochrome else previews?.lightMonochrome
      DetailPreviewSlot(
        label = stringResource(if (dark) R.string.browser_preview_monet_dark else R.string.browser_preview_monet_light),
        bitmap = if (colors != null) monochrome ?: original else null,
        foreground = if (monochrome != null) {
          if (dark) colors?.darkForeground else colors?.lightForeground
        } else null,
        background = if (monochrome != null) {
          if (dark) colors?.darkBackground else colors?.lightBackground
        } else null,
        backgroundMask = previews?.backgroundMask,
        maskPathData = previews?.maskPathData,
        labelColor = stageTextColor,
        originalPillBg = originalPillBg,
        original = previews != null && colors != null && monochrome == null,
        loading = previews == null,
      )
    }
  }
}

@Composable
private fun DetailPreviewSlot(
  label: String,
  bitmap: Bitmap?,
  labelColor: Color,
  originalPillBg: Color,
  foreground: Int? = null,
  background: Int? = null,
  backgroundMask: Bitmap? = null,
  maskPathData: String? = null,
  original: Boolean = false,
  loading: Boolean = false,
) {
  Column(
    Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    IconPreviewArtworkFrame {
      Crossfade(
        targetState = loading,
        modifier = Modifier.size(80.dp),
        animationSpec = tween(180),
        label = "detail-preview-icon",
      ) { isLoading ->
        if (isLoading) Os4ShimmerPlaceholder(Modifier.size(80.dp), cornerRadius = 18.dp)
        else PreviewIcon(
          bitmap,
          foreground,
          background,
          Modifier.size(80.dp).semantics { contentDescription = label },
          backgroundMask,
          maskPathData,
        )
      }
    }
    Text(
      label,
      style = MiuixTheme.textStyles.footnote1,
      fontWeight = FontWeight.Medium,
      color = labelColor,
      textAlign = TextAlign.Center,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    if (original) {
      Text(
        stringResource(R.string.apps_original_icon),
        modifier = Modifier
          .clip(CircleShape)
          .background(originalPillBg)
          .padding(horizontal = 7.dp, vertical = 2.dp),
        style = MiuixTheme.textStyles.footnote2,
        fontWeight = FontWeight.Medium,
        color = labelColor,
        maxLines = 1,
      )
    }
  }
}
