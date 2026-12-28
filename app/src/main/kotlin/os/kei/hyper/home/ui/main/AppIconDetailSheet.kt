package os.kei.hyper.home.ui.main

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.composables.icons.lucide.R as LucideR
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppIconPreviews
import os.kei.hyper.home.status.SingleIconRefresh
import os.kei.hyper.home.ui.components.IconPreviewMode
import os.kei.hyper.home.ui.components.IconPreviewModeTabs
import os.kei.hyper.home.ui.components.KeiHomeIconButton
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4CopyIconButton
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4RefreshIconButton
import os.kei.hyper.home.ui.components.os4Clickable
import os.kei.hyper.home.ui.components.os4SheetHeaderTabHorizontalPadding
import os.kei.hyper.home.ui.components.toCachedImageVector
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Copy
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun AppIconDetailSheet(
  row: IconBrowserRow,
  show: Boolean,
  onDismissRequest: () -> Unit,
  onDismissFinished: () -> Unit,
  previews: AppIconPreviews?,
  colors: IconPreviewColors?,
  source: IconBrowserSource?,
  provenance: AppIconProvenance,
  activePackTitle: String?,
  isPreservedPreference: Boolean,
  savedChoice: os.kei.hyper.home.iconpack.CustomIconSelection?,
  model: HomeViewModel,
  originals: os.kei.hyper.home.data.IconPreviewRepository,
  onTogglePreserveOriginal: () -> Unit,
) {
  val context = LocalContext.current
  val appContext = context.applicationContext
  val haptic = LocalHapticFeedback.current
  val scope = rememberCoroutineScope()
  val darkTheme = LocalKeiHomeDarkTheme.current
  var selectedModeIndex by rememberSaveable { mutableIntStateOf(IconPreviewMode.COMPARE.ordinal) }
  val mode = IconPreviewMode.entries.getOrElse(selectedModeIndex) { IconPreviewMode.COMPARE }
  val tabInset = os4SheetHeaderTabHorizontalPadding(24.dp)

  val apkDiagnostics by produceState<InstalledApkIconDiagnostics?>(
    initialValue = null,
    row.apkApp,
    row.installed,
  ) {
    value = if (row.installed) inspectInstalledApkIcon(context, row.apkApp) else null
  }

  val canRefresh = row.installed && row.app.hasLauncher && row.app.userId >= 0
  val receipt by model.editReceipt.collectAsStateWithLifecycle()
  val confirmedEdit = savedChoice != null && source.confirmsEdit(savedChoice, row.apkApp.componentName)
  val savedTitle = if (os.kei.hyper.home.iconpack.AdaptiveEdit.from(savedChoice) != null) {
    stringResource(R.string.adaptive_origin)
  } else savedChoice?.sourceTitle
  val autoReceipt = if (canRefresh && confirmedEdit && savedChoice.token == provenance.customSelection?.token) {
    receipt?.resultFor(row.apkApp.userId, savedChoice.token, source?.revision)
  } else null
  var refreshCode by remember(row.key, savedTitle, isPreservedPreference, provenance, autoReceipt) {
    mutableIntStateOf(if (autoReceipt == null) 0 else refreshFeedback(autoReceipt))
  }
  var refreshBannerNonce by remember(row.key) { mutableIntStateOf(0) }
  var showRefreshBanner by remember(row.key) { mutableStateOf(false) }
  val refreshBusy = refreshCode == R.string.browser_icon_sending
  val triggerRefresh: () -> Unit = {
    if (canRefresh && !refreshBusy) {
      refreshCode = R.string.browser_icon_sending
      showRefreshBanner = false
      scope.launch {
        refreshCode = refreshFeedback(SingleIconRefresh.request(appContext, row.app.packageName, row.app.userId))
        refreshBannerNonce++
      }
    }
  }
  LaunchedEffect(refreshBannerNonce) {
    if (refreshBannerNonce > 0) {
      showRefreshBanner = true
      delay(3_000L)
      showRefreshBanner = false
    }
  }

  var copied by remember(row.key) { mutableStateOf(false) }
  val copyPackage: () -> Unit = {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard?.setPrimaryClip(ClipData.newPlainText(row.app.label, row.app.packageName))
    haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
    copied = true
  }
  var preserveToggled by remember(row.key) { mutableStateOf(false) }
  var observedPreserved by remember(row.key) { mutableStateOf(isPreservedPreference) }
  LaunchedEffect(row.key, isPreservedPreference) {
    if (isPreservedPreference != observedPreserved) {
      observedPreserved = isPreservedPreference
      preserveToggled = true
    }
  }
  LaunchedEffect(copied) {
    if (copied) {
      delay(2_000L)
      copied = false
    }
  }

  val warningAccent = colorResource(
    if (darkTheme) R.color.status_hero_warning_accent_dark else R.color.status_hero_warning_accent,
  )
  Os4DetailsSheet(
    show = show,
    onDismissRequest = onDismissRequest,
    onDismissFinished = onDismissFinished,
    title = row.app.label,
    summary = if (canRefresh) null else row.app.packageName,
    modifier = Modifier.testTag("apps.preview.details"),
    startAction = if (row.installed) {
      {
        KeiHomeIconButton(
          onClick = onTogglePreserveOriginal,
          modifier = Modifier.testTag("apps.detail.preserve"),
        ) {
          Crossfade(
            targetState = isPreservedPreference,
            animationSpec = tween(180),
            label = "detail-preserve-icon",
          ) { preserved ->
            Icon(
              imageVector = ImageVector.vectorResource(
                if (preserved) LucideR.drawable.lucide_ic_shield_check else LucideR.drawable.lucide_ic_shield,
              ),
              contentDescription = stringResource(
                if (preserved) R.string.browser_action_unpreserve_original else R.string.browser_action_preserve_original,
              ),
              modifier = Modifier.size(21.dp),
              tint = if (preserved) warningAccent else MiuixTheme.colorScheme.onSurface,
            )
          }
        }
      }
    } else null,
    endAction = if (canRefresh) {
      {
        Os4RefreshIconButton(
          busy = refreshBusy,
          onClick = triggerRefresh,
          contentDescription = stringResource(R.string.browser_icon_refresh),
          modifier = Modifier.testTag("apps.detail.header.refresh"),
        )
      }
    } else {
      {
        Os4CopyIconButton(
          onClick = copyPackage,
          contentDescription = stringResource(
            if (copied) R.string.browser_action_copied else R.string.browser_action_copy_package,
          ),
          modifier = Modifier.testTag("apps.detail.copy"),
        )
      }
    },
    headerBottomContent = {
      IconPreviewModeTabs(
        mode = mode,
        onSelect = { selectedModeIndex = it.ordinal },
        modifier = Modifier.fillMaxWidth().padding(horizontal = tabInset),
      )
    },
  ) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      if (canRefresh) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .os4Clickable(
              role = Role.Button,
              cornerRadius = 10.dp,
              onClickLabel = stringResource(R.string.browser_action_copy_package),
              onClick = copyPackage,
            )
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .testTag("apps.detail.copy"),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = row.app.packageName,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          Crossfade(
            targetState = copied,
            animationSpec = tween(180),
            label = "detail-inline-copy",
          ) { done ->
            Icon(
              imageVector = if (done) MiuixIcons.Symbol.Ok.toCachedImageVector() else MiuixIcons.Symbol.Copy.toCachedImageVector(),
              contentDescription = null,
              modifier = Modifier.size(15.dp),
              tint = if (done) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceSecondary,
            )
          }
        }
      }

      val refreshError = refreshCode == R.string.browser_icon_unavailable || refreshCode == R.string.browser_icon_timeout
      val feedbackText = when {
        copied -> stringResource(R.string.browser_action_copied_package, row.app.packageName)
        showRefreshBanner && !refreshBusy && refreshCode != 0 -> stringResource(refreshCode)
        preserveToggled -> stringResource(
          if (isPreservedPreference) R.string.browser_action_preserved_enabled_hint
          else R.string.browser_action_preserved_disabled_hint,
        )
        else -> null
      }
      val feedbackAccent = when {
        copied -> MiuixTheme.colorScheme.primary
        showRefreshBanner && !refreshBusy && refreshCode != 0 ->
          if (refreshError) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary
        else -> warningAccent
      }
      Os4AnimatedVisibility(visible = feedbackText != null, label = "detail-action-feedback") {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(feedbackAccent.copy(alpha = if (darkTheme) 0.16f else 0.11f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          val isRefreshBanner = !copied && showRefreshBanner && !refreshBusy && refreshCode != 0
          Icon(
            rememberSymbolPainter(
              if (isRefreshBanner && refreshError) MiuixIcons.Symbol.Info else MiuixIcons.Symbol.Ok,
              defaultSize = 28.dp,
            ),
            null,
            Modifier.size(15.dp),
            tint = feedbackAccent,
          )
          Text(
            feedbackText.orEmpty(),
            style = MiuixTheme.textStyles.footnote1,
            color = feedbackAccent,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }

      GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(horizontal = 14.dp, vertical = 16.dp)) {
        AppIconDetailPreviewStage(previews = previews, colors = colors, mode = mode)
      }

      if (canRefresh) {
        val canShowAdaptiveEditor = row.apkApp.personalProfile &&
          apkDiagnostics?.drawableKind == ApkDrawableKind.ADAPTIVE_LAYERED &&
          apkDiagnostics?.hasBackgroundLayer == true &&
          apkDiagnostics?.hasForegroundLayer == true
        GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
          Column(Modifier.fillMaxWidth()) {
            if (canShowAdaptiveEditor) {
              AdaptiveIconEditor(model, row, savedChoice, isPreservedPreference)
              Os4InsetDivider(start = 16.dp)
            }
            SingleIconRefreshRow(
              provenance = provenance,
              savedCustomTitle = savedTitle,
              preserve = isPreservedPreference,
              shaped = source.hasAppliedShapedEdit(row),
              confirmed = confirmedEdit,
              busy = refreshBusy,
              feedback = refreshCode,
              onRefresh = triggerRefresh,
            )
          }
        }
      }

      AppIconDetailSourceCard(row, source, provenance, activePackTitle, darkTheme)

      if (provenance.rules.isNotEmpty()) {
        AppIconDetailRulesCard(provenance, darkTheme)
      }

      if (row.installed) {
        AppIconDetailApkDiagnosticsCard(
          rowKey = row.key,
          apkDiagnostics = apkDiagnostics,
          comparison = {
            IconShapeInspection(row, originals, previews, mode)
          },
          darkTheme = darkTheme,
        )
      }
    }
  }
}

private fun refreshFeedback(code: Int): Int = when (code) {
  SingleIconRefresh.SENT -> R.string.browser_icon_sent
  SingleIconRefresh.UNAVAILABLE -> R.string.browser_icon_unavailable
  else -> R.string.browser_icon_timeout
}

@Composable
private fun SingleIconRefreshRow(
  provenance: AppIconProvenance,
  savedCustomTitle: String?,
  preserve: Boolean,
  shaped: Boolean,
  confirmed: Boolean,
  busy: Boolean,
  feedback: Int,
  onRefresh: () -> Unit,
) {
  val note = when {
    preserve && provenance.origin != IconOriginKind.PRESERVED_ORIGINAL -> stringResource(R.string.browser_icon_saved_keep)
    !preserve && provenance.origin == IconOriginKind.PRESERVED_ORIGINAL -> stringResource(R.string.browser_icon_saved_restore)
    !preserve && savedCustomTitle != null && provenance.customSelection == null ->
      stringResource(R.string.browser_icon_saved_custom, savedCustomTitle)
    shaped && savedCustomTitle == null -> stringResource(R.string.browser_icon_removed_edit)
    confirmed -> stringResource(R.string.browser_icon_matching_edit)
    else -> stringResource(R.string.browser_icon_refresh_hint)
  }
  val feedbackError = feedback == R.string.browser_icon_unavailable || feedback == R.string.browser_icon_timeout
  BasicComponent(
    title = stringResource(if (busy) R.string.browser_icon_sending else R.string.browser_icon_refresh),
    summary = note,
    enabled = !busy,
    role = Role.Button,
    insideMargin = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    onClick = onRefresh,
    endActions = {
      Crossfade(
        targetState = busy,
        animationSpec = tween(160),
        label = "detail-refresh-indicator",
      ) { loading ->
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
          if (loading) {
            CircularProgressIndicator(size = 18.dp, strokeWidth = 2.dp)
          } else {
            Icon(
              painter = rememberSymbolPainter(MiuixIcons.Symbol.Refresh, defaultSize = 28.dp),
              contentDescription = null,
              modifier = Modifier.size(20.dp),
              tint = MiuixTheme.colorScheme.primary,
            )
          }
        }
      }
    },
    bottomAction = if (!busy && feedback != 0) {
      {
        Text(
          text = stringResource(feedback),
          style = MiuixTheme.textStyles.footnote1,
          color = if (feedbackError) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary,
          modifier = Modifier.padding(top = 6.dp),
        )
      }
    } else null,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("apps.detail.refresh"),
  )
}
