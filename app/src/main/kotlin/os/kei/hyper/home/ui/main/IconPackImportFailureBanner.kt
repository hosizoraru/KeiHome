package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.R
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.status.NativeIconImportReport
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun IconPackImportFailureBanner(
  state: IconPacksUiState,
  result: NativeIconImportReport?,
  errorText: String?,
  manualThemeFallback: Boolean,
  onRecheck: () -> Unit,
  onDismiss: () -> Unit,
) {
  if (result == null && errorText.isNullOrBlank()) return
  val isPending = result?.pending == true
  val isEligibilityFailure = result?.imported == true && result.convertedReady == false
  val accent = if (isPending) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.error
  val packName = result?.sourceId?.let { sourceId ->
    val base = SystemIconFallback.baseSourceId(sourceId)
    state.packs.firstOrNull {
      it.pack.id == sourceId || it.pack.id == base ||
        SystemIconFallback.baseSourceId(it.pack.id) == base
    }?.pack?.displayName
  }
  val headline = when {
    isEligibilityFailure -> stringResource(R.string.icon_pack_native_eligibility_failed)
    result != null -> stringResource(result.failureLabel())
    else -> errorText.orEmpty()
  }
  val detail = when {
    result != null -> result.message?.trim()?.takeIf { it.isNotEmpty() && it != headline }
    else -> null
  }
  val secondaryError = if (result != null) errorText?.trim()?.takeIf {
    it.isNotEmpty() && it != headline && it != detail
  } else null
  Card(
    Modifier.fillMaxWidth().os4ContentSize().testTag("icon-packs.home-import-alert"),
    insideMargin = PaddingValues(16.dp),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(
          Modifier.weight(1f),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          MetadataPill(
            stringResource(if (isPending) R.string.icon_pack_native_pending_badge else R.string.icon_pack_native_failed_badge),
            accent,
          )
          if (!packName.isNullOrBlank()) {
            Text(
              packName,
              style = MiuixTheme.textStyles.footnote1,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        if (!isPending) {
          TextButton(
            text = stringResource(R.string.icon_pack_dismiss_notice),
            onClick = onDismiss,
            modifier = Modifier.testTag("icon-packs.home-import-alert.dismiss"),
          )
        }
      }
      Text(
        headline,
        style = MiuixTheme.textStyles.body2,
        color = if (isPending) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.error,
      )
      if (detail != null) {
        Text(
          detail,
          style = MiuixTheme.textStyles.footnote2,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (secondaryError != null) {
        Text(
          secondaryError,
          style = MiuixTheme.textStyles.footnote2,
          color = MiuixTheme.colorScheme.error,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (isPending) {
        TextButton(
          text = stringResource(R.string.icon_pack_recheck),
          onClick = onRecheck,
          modifier = Modifier.testTag("icon-packs.home-import-alert.recheck"),
        )
      } else if (isEligibilityFailure && manualThemeFallback) {
        NativeThemeLink(result, autoApply = false, enabled = true, manualFallback = true)
      }
    }
  }
}
