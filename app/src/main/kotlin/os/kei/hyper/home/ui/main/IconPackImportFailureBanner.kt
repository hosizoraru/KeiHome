package os.kei.hyper.home.ui.main

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.R
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.status.IconPackImportProtocol
import os.kei.hyper.home.status.NativeIconImportReport
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class IconPackImportAlertState(
  val result: NativeIconImportReport? = null,
  val autoApplyIssue: NativeAutoApplyIssue? = null,
  val errorText: String? = null,
) {
  val hasContent: Boolean
    get() = result != null || autoApplyIssue != null || !errorText.isNullOrBlank()
}

internal fun activeIconPackImportAlert(
  state: IconPacksUiState,
  includeError: Boolean = true,
  activeLocalId: String? = null,
  matchesSourceId: ((String) -> Boolean)? = null,
): IconPackImportAlertState {
  if (state.preparing) return IconPackImportAlertState()
  val result = state.nativeResult?.takeIf {
    (!it.imported || it.convertedReady == false) &&
      (it.pending || state.nativeImporting == null) &&
      (matchesSourceId == null || matchesSourceId(it.sourceId))
  }
  val autoApplyIssue = if (result == null && state.nativeImporting == null) {
    state.autoApplyIssue?.takeIf { issue ->
      (activeLocalId == null || issue.localId != activeLocalId) &&
        (matchesSourceId == null || matchesSourceId(issue.sourceId))
    }
  } else null
  val errorText = if (includeError) state.error?.takeIf { it.isNotBlank() } else null
  return IconPackImportAlertState(result = result, autoApplyIssue = autoApplyIssue, errorText = errorText)
}

@Composable
internal fun IconPackImportFailureBanner(
  state: IconPacksUiState,
  result: NativeIconImportReport?,
  errorText: String?,
  manualThemeFallback: Boolean,
  onRecheck: () -> Unit,
  onDismiss: () -> Unit,
  autoApplyIssue: NativeAutoApplyIssue? = null,
  rechecking: Boolean = false,
  onOpenThemes: (() -> Unit)? = null,
  onAbandon: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  if (result == null && autoApplyIssue == null && errorText.isNullOrBlank()) return
  val context = LocalContext.current
  val isPending = result?.pending == true
  val isEligibilityFailure = result?.imported == true && result.convertedReady == false
  val isAutoApplyOnly = result == null && autoApplyIssue != null
  val accent = when {
    isPending -> MiuixTheme.colorScheme.primary
    isAutoApplyOnly -> Os4BadgePalette.Warning
    else -> MiuixTheme.colorScheme.error
  }
  val sourceId = result?.sourceId ?: autoApplyIssue?.sourceId
  val packName = sourceId?.let { id ->
    val base = SystemIconFallback.baseSourceId(id)
    state.packs.firstOrNull {
      it.pack.id == id || it.pack.id == base ||
        SystemIconFallback.baseSourceId(it.pack.id) == base
    }?.pack?.displayName
  }
  val headline = when {
    isEligibilityFailure -> stringResource(R.string.icon_pack_native_eligibility_failed)
    result != null -> stringResource(result.failureLabel())
    autoApplyIssue != null -> stringResource(autoApplyIssue.reasonLabel())
    else -> errorText.orEmpty()
  }
  val detail = when {
    result != null -> result.message?.trim()?.takeIf { it.isNotEmpty() && it != headline }
    autoApplyIssue != null -> autoApplyIssue.detail?.trim()?.takeIf { it.isNotEmpty() && it != headline }
    else -> null
  }
  val secondaryError = if (result != null || autoApplyIssue != null) errorText?.trim()?.takeIf {
    it.isNotEmpty() && it != headline && it != detail
  } else null
  Card(
    modifier.fillMaxWidth().os4ContentSize().testTag("icon-packs.home-import-alert"),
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
            stringResource(when {
              isPending -> R.string.icon_pack_native_pending_badge
              isAutoApplyOnly -> R.string.icon_pack_auto_apply_failed_badge
              else -> R.string.icon_pack_native_failed_badge
            }),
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
        color = if (isPending || isAutoApplyOnly) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.error,
      )
      if (detail != null) {
        Text(
          detail,
          style = MiuixTheme.textStyles.footnote2,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
          maxLines = 4,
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
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          TextButton(
            text = stringResource(if (rechecking) R.string.icon_pack_rechecking else R.string.icon_pack_recheck),
            onClick = onRecheck,
            enabled = !rechecking,
            modifier = Modifier.testTag("icon-packs.home-import-alert.recheck"),
          )
          TextButton(
            text = stringResource(R.string.icon_pack_open_themes),
            onClick = { onOpenThemes?.invoke() ?: openSystemThemesIcons(context) },
            modifier = Modifier.testTag("icon-packs.home-import-alert.open-themes"),
          )
          if (onAbandon != null) {
            TextButton(
              text = stringResource(R.string.icon_pack_abandon_pending),
              onClick = onAbandon,
              modifier = Modifier.testTag("icon-packs.home-import-alert.abandon"),
            )
          }
        }
      } else if (isEligibilityFailure && manualThemeFallback) {
        NativeThemeLink(result, autoApply = false, enabled = true, manualFallback = true)
      } else if (isAutoApplyOnly) {
        NativeThemeDetailLink(autoApplyIssue.localId, showApply = true, enabled = state.nativeImporting == null)
      }
    }
  }
}

internal fun NativeAutoApplyIssue.reasonLabel(): Int = when (reason) {
  NativeAutoApplyFailureReason.AUTHORIZATION_UNAVAILABLE -> R.string.icon_pack_auto_apply_auth_unavailable
  NativeAutoApplyFailureReason.LAUNCH_FAILED -> R.string.icon_pack_auto_apply_launch_failed
  NativeAutoApplyFailureReason.CANCELLED_OR_INCOMPLETE -> R.string.icon_pack_auto_apply_cancelled
  NativeAutoApplyFailureReason.TIMED_OUT -> R.string.icon_pack_auto_apply_timed_out
}

internal fun openSystemThemesIcons(context: Context) {
  val themes = IconPackImportProtocol.THEMES_PACKAGE
  val pm = context.packageManager
  val padIntent = if (IconPackImportProtocol.isPadDetailSplitActive(pm)) {
    val probe = Intent(Intent.ACTION_VIEW, Uri.parse(IconPackImportProtocol.PAD_ICONS_URI))
      .setPackage(themes)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val info = try {
      pm.resolveActivity(probe, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        ?.activityInfo?.takeIf {
          it.packageName == themes && it.exported && it.isEnabled && it.permission == null
        }
    } catch (_: RuntimeException) {
      null
    }
    info?.let { probe.setComponent(ComponentName(it.packageName, it.name)) }
  } else null
  val iconsTab = Intent()
    .setClassName(themes, IconPackImportProtocol.THEME_TAB_ACTIVITY)
    .putExtra(IconPackImportProtocol.EXTRA_RESOURCE_CODE, IconPackImportProtocol.RESOURCE_CODE_ICONS)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  val launcher = pm.getLaunchIntentForPackage(themes)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  for (intent in listOfNotNull(padIntent, iconsTab.takeUnless { IconPackImportProtocol.isGlobalLegacyThemes(pm) }, launcher)) {
    try {
      context.startActivity(intent)
      return
    } catch (_: RuntimeException) {
      continue
    }
  }
  Toast.makeText(context, R.string.pack_open_themes_failed, Toast.LENGTH_LONG).show()
}
