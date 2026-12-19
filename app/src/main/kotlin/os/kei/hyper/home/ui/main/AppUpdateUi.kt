package os.kei.hyper.home.ui.main

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppUpdateAvailability
import os.kei.hyper.home.data.AppUpdateCheckOutcome
import os.kei.hyper.home.data.AppUpdateChecker
import os.kei.hyper.home.data.AppUpdateFailureKind
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4DialogAction
import os.kei.hyper.home.ui.components.Os4DialogActions
import os.kei.hyper.home.ui.components.Os4IconBadge
import os.kei.hyper.home.ui.components.Os4RefreshIconButton
import os.kei.hyper.home.ui.components.Os4TrailingChevron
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
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassBottomSheetDefaults
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Update
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Immutable
internal data class AppUpdateUiState(
  val checking: Boolean = false,
  val outcome: AppUpdateCheckOutcome? = null,
  val checkNonce: Int = 0,
) {
  val hasUpdateAvailable: Boolean
    get() = (outcome as? AppUpdateCheckOutcome.Success)?.availability == AppUpdateAvailability.UPDATE_AVAILABLE
}

/** Top-bar action button for checking GitHub Latest releases with smooth busy crossfade. */
@Composable
internal fun AppUpdateCheckIconButton(
  checking: Boolean,
  hasUpdateAvailable: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val dark = LocalKeiHomeDarkTheme.current
  val readablePrimary = os4ReadableAccent(MiuixTheme.colorScheme.primary, dark)
  val description = stringResource(R.string.app_update_check)
  val checkingState = stringResource(R.string.app_update_checking)
  IconButton(
    onClick = onClick,
    enabled = !checking,
    modifier = modifier.semantics {
      contentDescription = description
      if (checking) stateDescription = checkingState
    },
  ) {
    Crossfade(
      targetState = checking,
      modifier = Modifier.size(28.dp),
      animationSpec = tween(160),
      label = "app-update-check-action",
    ) { loading ->
      Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (loading) {
          CircularProgressIndicator(size = 22.dp, strokeWidth = 2.dp)
        } else {
          Icon(
            painter = rememberSymbolPainter(MiuixIcons.Symbol.Update, defaultSize = 28.dp),
            contentDescription = null,
            modifier = Modifier.size(26.dp),
            tint = if (hasUpdateAvailable) readablePrimary else MiuixTheme.colorScheme.onBackground,
          )
        }
      }
    }
  }
}

@Composable
internal fun AppUpdateStatusCard(
  outcome: AppUpdateCheckOutcome,
  checking: Boolean,
  sheetOpen: Boolean,
  onOpenSheet: () -> Unit,
  onRetry: () -> Unit,
  onOpenExternal: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val dark = LocalKeiHomeDarkTheme.current
  when (outcome) {
    is AppUpdateCheckOutcome.Success -> {
      val updateAvailable = outcome.availability == AppUpdateAvailability.UPDATE_AVAILABLE
      val accent = when (outcome.availability) {
        AppUpdateAvailability.UPDATE_AVAILABLE -> os4ReadableAccent(MiuixTheme.colorScheme.primary, dark)
        AppUpdateAvailability.UP_TO_DATE, AppUpdateAvailability.AHEAD_OF_LATEST -> Os4BadgePalette.Green
      }
      val title = when (outcome.availability) {
        AppUpdateAvailability.UPDATE_AVAILABLE ->
          stringResource(R.string.app_update_available_banner_title, outcome.release.tagName)
        AppUpdateAvailability.UP_TO_DATE -> stringResource(R.string.app_update_up_to_date_title)
        AppUpdateAvailability.AHEAD_OF_LATEST -> stringResource(R.string.app_update_ahead_title)
      }
      val summary = when (outcome.availability) {
        AppUpdateAvailability.UPDATE_AVAILABLE ->
          stringResource(R.string.app_update_available_banner_summary, outcome.currentVersion.toString())
        AppUpdateAvailability.UP_TO_DATE ->
          stringResource(
            R.string.app_update_up_to_date_summary,
            outcome.currentVersion.toString(),
            outcome.release.tagName,
          )
        AppUpdateAvailability.AHEAD_OF_LATEST ->
          stringResource(
            R.string.app_update_ahead_summary,
            outcome.currentVersion.toString(),
            outcome.release.tagName,
          )
      }
      val press = rememberOs4PressSource()
      Card(
        modifier = modifier
          .fillMaxWidth()
          .testTag("release-notes.update-banner")
          .squircleBorder(
            width = 0.75.dp,
            color = accent.copy(alpha = if (dark) 0.30f else 0.24f),
            cornerRadius = CardDefaults.CornerRadius,
          ),
        insideMargin = PaddingValues(0.dp),
      ) {
        BasicComponent(
          title = title,
          summary = summary,
          onClick = onOpenSheet,
          holdDownState = sheetOpen,
          interactionSource = press,
          insideMargin = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
          startAction = {
            Os4IconBadge(
              icon = (if (updateAvailable) MiuixIcons.Symbol.Update else MiuixIcons.Symbol.Ok).toCachedImageVector(),
              tint = if (updateAvailable) Os4BadgePalette.Blue else Os4BadgePalette.Green,
              size = 30.dp,
              cornerRadius = 9.dp,
              iconSize = 16.dp,
            )
          },
          endActions = { Os4TrailingChevron() },
          modifier = Modifier.glassPress(press),
        )
      }
    }
    is AppUpdateCheckOutcome.Failure -> {
      val warningAccent = Os4BadgePalette.Warning
      Card(
        modifier = modifier
          .fillMaxWidth()
          .os4ContentSize()
          .testTag("release-notes.update-banner")
          .squircleBorder(
            width = 0.75.dp,
            color = warningAccent.copy(alpha = if (dark) 0.30f else 0.24f),
            cornerRadius = CardDefaults.CornerRadius,
          ),
        insideMargin = PaddingValues(0.dp),
      ) {
        BasicComponent(
          title = stringResource(R.string.app_update_failed_title),
          summary = appUpdateFailureSummary(outcome),
          insideMargin = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
          startAction = {
            Os4IconBadge(
              icon = MiuixIcons.Symbol.Info.toCachedImageVector(),
              tint = warningAccent,
              size = 30.dp,
              cornerRadius = 9.dp,
              iconSize = 16.dp,
            )
          },
          bottomAction = {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
              val vertical = maxWidth < 260.dp || LocalDensity.current.fontScale > 1.3f
              if (vertical) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                  TextButton(
                    text = stringResource(if (checking) R.string.app_update_checking else R.string.app_update_retry),
                    onClick = onRetry,
                    enabled = !checking,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth().testTag("release-notes.update-retry"),
                  )
                  TextButton(
                    text = stringResource(R.string.app_update_open_github),
                    onClick = { onOpenExternal(AppUpdateChecker.LATEST_RELEASE_WEB_URL) },
                    modifier = Modifier.fillMaxWidth().testTag("release-notes.update-github"),
                  )
                }
              } else {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  TextButton(
                    text = stringResource(if (checking) R.string.app_update_checking else R.string.app_update_retry),
                    onClick = onRetry,
                    enabled = !checking,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f).testTag("release-notes.update-retry"),
                  )
                  TextButton(
                    text = stringResource(R.string.app_update_open_github),
                    onClick = { onOpenExternal(AppUpdateChecker.LATEST_RELEASE_WEB_URL) },
                    modifier = Modifier.weight(1f).testTag("release-notes.update-github"),
                  )
                }
              }
            }
          },
        )
      }
    }
  }
}

@Composable
internal fun AppUpdateSheet(
  show: Boolean,
  updateState: AppUpdateUiState,
  onDismiss: () -> Unit,
  onRecheck: () -> Unit,
) {
  val context = LocalContext.current
  val uriHandler = LocalUriHandler.current
  val openExternal: (String) -> Unit = remember(context, uriHandler) {
    { url ->
      try {
        uriHandler.openUri(url)
      } catch (_: RuntimeException) {
        Toast.makeText(context, R.string.notices_source_unavailable, Toast.LENGTH_SHORT).show()
      }
    }
  }
  var latchedSuccess by remember { mutableStateOf(updateState.outcome as? AppUpdateCheckOutcome.Success) }
  var pendingUrl by remember { mutableStateOf<String?>(null) }
  val liveSuccess = updateState.outcome as? AppUpdateCheckOutcome.Success
  LaunchedEffect(liveSuccess) {
    if (liveSuccess != null) latchedSuccess = liveSuccess
  }
  val activeSuccess = liveSuccess ?: latchedSuccess
  val failureWhileOpen = updateState.outcome as? AppUpdateCheckOutcome.Failure
  val dark = LocalKeiHomeDarkTheme.current
  val readablePrimary = os4ReadableAccent(MiuixTheme.colorScheme.primary, dark)
  val title = stringResource(
    if (activeSuccess?.availability == AppUpdateAvailability.UPDATE_AVAILABLE) {
      R.string.app_update_sheet_title_available
    } else {
      R.string.app_update_sheet_title_latest
    },
  )

  fun closeAndOpen(url: String) {
    pendingUrl = url
    onDismiss()
  }

  Os4DetailsSheet(
    show = show,
    onDismissRequest = onDismiss,
    onDismissFinished = {
      val target = pendingUrl
      pendingUrl = null
      if (target != null) openExternal(target)
    },
    title = title,
    insideMargin = GlassBottomSheetDefaults.InsideMargin,
    modifier = Modifier.testTag("app-update.sheet"),
    startAction = {
      IconButton(
        onClick = onDismiss,
        modifier = Modifier.testTag("app-update.sheet.close"),
      ) {
        Icon(
          painter = rememberSymbolPainter(MiuixIcons.Symbol.Close1, defaultSize = 24.dp),
          contentDescription = stringResource(R.string.app_update_close),
        )
      }
    },
    endAction = {
      Os4RefreshIconButton(
        busy = updateState.checking,
        onClick = onRecheck,
        contentDescription = stringResource(R.string.app_update_recheck),
        modifier = Modifier.testTag("app-update.sheet.recheck"),
      )
    },
    footer = {
      val release = activeSuccess?.release
      val actions = if (release != null) {
        when {
          activeSuccess.availability == AppUpdateAvailability.UPDATE_AVAILABLE && release.apkAsset != null -> listOf(
            Os4DialogAction(
              text = stringResource(R.string.app_update_open_release_page),
              onClick = { closeAndOpen(release.htmlUrl) },
              role = GlassDialogButtonRole.Normal,
              tag = "app-update.sheet.release-page",
            ),
            Os4DialogAction(
              text = stringResource(R.string.app_update_download_apk),
              onClick = { closeAndOpen(release.apkAsset.downloadUrl) },
              role = GlassDialogButtonRole.Primary,
              tag = "app-update.sheet.download-apk",
            ),
          )
          else -> listOf(
            Os4DialogAction(
              text = stringResource(R.string.app_update_close),
              onClick = onDismiss,
              role = GlassDialogButtonRole.Normal,
              tag = "app-update.sheet.dismiss",
            ),
            Os4DialogAction(
              text = stringResource(R.string.app_update_open_release_page),
              onClick = { closeAndOpen(release.htmlUrl) },
              role = GlassDialogButtonRole.Primary,
              tag = "app-update.sheet.release-page",
            ),
          )
        }
      } else {
        listOf(
          Os4DialogAction(
            text = stringResource(R.string.app_update_close),
            onClick = onDismiss,
            role = GlassDialogButtonRole.Normal,
          ),
        )
      }
      Os4DialogActions(actions = actions)
    },
  ) {
    if (activeSuccess == null) return@Os4DetailsSheet
    val release = activeSuccess.release

    Os4AnimatedVisibility(
      visible = failureWhileOpen != null,
      label = "app-update-sheet-recheck-error",
    ) {
      if (failureWhileOpen != null) {
        GlassCard(
          modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
          insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = MiuixIcons.Symbol.Info.toCachedImageVector(),
              contentDescription = null,
              modifier = Modifier.size(16.dp),
              tint = Os4BadgePalette.Warning,
            )
            Text(
              text = appUpdateFailureSummary(failureWhileOpen),
              style = MiuixTheme.textStyles.body2,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
              modifier = Modifier.weight(1f),
            )
          }
        }
      }
    }

    GlassCard(
      modifier = Modifier.fillMaxWidth().testTag("app-update.sheet.overview"),
      insideMargin = PaddingValues(16.dp),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
          itemVerticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = release.tagName,
            style = MiuixTheme.textStyles.title3,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("app-update.sheet.tag"),
          )
          val (pillLabel, pillColor) = when (activeSuccess.availability) {
            AppUpdateAvailability.UPDATE_AVAILABLE ->
              stringResource(R.string.app_update_pill_new) to readablePrimary
            AppUpdateAvailability.UP_TO_DATE ->
              stringResource(R.string.app_update_pill_latest) to Os4BadgePalette.Green
            AppUpdateAvailability.AHEAD_OF_LATEST ->
              stringResource(R.string.app_update_pill_ahead) to MiuixTheme.colorScheme.onSurfaceSecondary
          }
          MetadataPill(label = pillLabel, color = pillColor, compact = true)
          release.publishedDate?.let { date ->
            MetadataPill(
              label = date,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
              compact = true,
            )
          }
        }

        val versionComparison = when (activeSuccess.availability) {
          AppUpdateAvailability.UPDATE_AVAILABLE -> stringResource(
            R.string.app_update_version_transition,
            activeSuccess.currentVersion.toString(),
            release.version.toString(),
          )
          AppUpdateAvailability.UP_TO_DATE -> stringResource(
            R.string.app_update_version_matched,
            activeSuccess.currentVersion.toString(),
          )
          AppUpdateAvailability.AHEAD_OF_LATEST -> stringResource(
            R.string.app_update_version_ahead_detail,
            activeSuccess.currentVersion.toString(),
            release.version.toString(),
          )
        }
        Text(
          text = versionComparison,
          style = MiuixTheme.textStyles.body2,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
        )

        release.apkAsset?.let { asset ->
          val sizeLabel = asset.sizeBytes?.let { Formatter.formatShortFileSize(context, it) }
          val assetMeta = if (sizeLabel != null) "${asset.name} · $sizeLabel" else asset.name
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .squircleBackground(os4InsetSurfaceColor(), 10.dp)
              .squircleBorder(0.5.dp, os4SubtleBorderColor(), 10.dp)
              .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = MiuixIcons.Symbol.Download.toCachedImageVector(),
              contentDescription = null,
              modifier = Modifier.size(15.dp),
              tint = readablePrimary,
            )
            Text(
              text = assetMeta,
              style = MiuixTheme.textStyles.footnote1,
              color = MiuixTheme.colorScheme.onSurface,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f),
            )
          }
        }

        if (release.fromRedirectFallback) {
          Text(
            text = stringResource(R.string.app_update_redirect_fallback_note),
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
          )
        }
      }
    }

    if (release.body.isNotBlank()) {
      SmallTitle(
        text = stringResource(R.string.app_update_release_notes_heading),
        insideMargin = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 2.dp),
        modifier = Modifier.semantics { heading() },
      )
      GlassCard(
        modifier = Modifier.fillMaxWidth().testTag("app-update.sheet.notes"),
        insideMargin = PaddingValues(16.dp),
      ) {
        ReleaseNotesMarkdown(release.body)
      }
    }
  }
}

@Composable
internal fun appUpdateFailureSummary(failure: AppUpdateCheckOutcome.Failure): String = when (failure.kind) {
  AppUpdateFailureKind.NETWORK -> stringResource(R.string.app_update_error_network)
  AppUpdateFailureKind.RATE_LIMITED -> stringResource(R.string.app_update_error_rate_limited)
  AppUpdateFailureKind.NO_RELEASE -> stringResource(R.string.app_update_error_no_release)
  AppUpdateFailureKind.HTTP_ERROR -> stringResource(
    R.string.app_update_error_http,
    failure.httpStatus ?: 0,
  )
  AppUpdateFailureKind.INVALID_RESPONSE -> stringResource(R.string.app_update_error_invalid)
}
