package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.status.RuntimeStatusUiState
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class NativeIconImportReadiness {
  READY,
  CHECKING,
  FRAMEWORK_DISCONNECTED,
  FRAMEWORK_READ_FAILED,
  THEMES_SCOPE_MISSING,
  RUNTIME_TIMED_OUT,
  RUNTIME_READ_FAILED,
  RUNTIME_NOT_REPORTED,
  MODULE_VERSION_MISMATCH,
  ;

  val isReady: Boolean get() = this == READY
}

internal fun nativeIconImportReadiness(
  framework: FrameworkUiState,
  runtime: RuntimeStatusUiState,
  installedVersion: Long = BuildConfig.VERSION_CODE.toLong(),
): NativeIconImportReadiness = when {
  framework.readFailed -> NativeIconImportReadiness.FRAMEWORK_READ_FAILED
  !framework.connected -> if (framework.checking) NativeIconImportReadiness.CHECKING
    else NativeIconImportReadiness.FRAMEWORK_DISCONNECTED
  framework.snapshot == null -> if (framework.checking) NativeIconImportReadiness.CHECKING
    else NativeIconImportReadiness.FRAMEWORK_READ_FAILED
  !framework.snapshot.themesInScope -> NativeIconImportReadiness.THEMES_SCOPE_MISSING
  runtime.readFailed -> NativeIconImportReadiness.RUNTIME_READ_FAILED
  runtime.timedOut -> NativeIconImportReadiness.RUNTIME_TIMED_OUT
  runtime.report == null -> if (runtime.checking) NativeIconImportReadiness.CHECKING
    else NativeIconImportReadiness.RUNTIME_NOT_REPORTED
  runtime.report.moduleVersion != installedVersion -> NativeIconImportReadiness.MODULE_VERSION_MISMATCH
  else -> NativeIconImportReadiness.READY
}

@Composable
internal fun IconPackImportReadinessBanner(
  model: HomeViewModel,
  framework: FrameworkUiState,
  runtime: RuntimeStatusUiState,
  modifier: Modifier = Modifier,
) {
  val readiness = nativeIconImportReadiness(framework, runtime)
  if (readiness.isReady) return
  val refreshing by model.refreshing.collectAsStateWithLifecycle()
  val scopeState by model.scopeRequests.state.collectAsStateWithLifecycle()
  val openManager = rememberFrameworkManagerAction()
  IconPackImportReadinessCard(
    readiness = readiness,
    refreshing = 3 in refreshing,
    canRequestScope = scopeState.connected && scopeState.canRequest && !scopeState.requesting,
    scopeRequesting = scopeState.requesting,
    onRefresh = { model.refresh(3) },
    onRequestScope = { model.scopeRequests.request() },
    onOpenManager = openManager,
    modifier = modifier,
  )
}

@Composable
internal fun IconPackImportReadinessCard(
  readiness: NativeIconImportReadiness,
  refreshing: Boolean = false,
  canRequestScope: Boolean = false,
  scopeRequesting: Boolean = false,
  onRefresh: () -> Unit = {},
  onRequestScope: () -> Unit = {},
  onOpenManager: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  if (readiness.isReady) return
  val isChecking = readiness == NativeIconImportReadiness.CHECKING
  val isError = readiness == NativeIconImportReadiness.FRAMEWORK_DISCONNECTED ||
    readiness == NativeIconImportReadiness.FRAMEWORK_READ_FAILED ||
    readiness == NativeIconImportReadiness.RUNTIME_READ_FAILED
  val badgeTint = when {
    isChecking -> MiuixTheme.colorScheme.primary
    isError -> MiuixTheme.colorScheme.error
    else -> Os4BadgePalette.Warning
  }
  val message = stringResource(when (readiness) {
    NativeIconImportReadiness.CHECKING -> R.string.icon_pack_import_checking_summary
    NativeIconImportReadiness.FRAMEWORK_DISCONNECTED -> R.string.icon_pack_import_framework_disconnected
    NativeIconImportReadiness.FRAMEWORK_READ_FAILED -> R.string.icon_pack_import_framework_read_failed
    NativeIconImportReadiness.THEMES_SCOPE_MISSING -> R.string.icon_pack_scope_needed
    NativeIconImportReadiness.RUNTIME_TIMED_OUT -> R.string.icon_pack_import_runtime_timed_out
    NativeIconImportReadiness.RUNTIME_READ_FAILED -> R.string.icon_pack_import_runtime_read_failed
    NativeIconImportReadiness.RUNTIME_NOT_REPORTED -> R.string.icon_pack_import_runtime_not_reported
    NativeIconImportReadiness.MODULE_VERSION_MISMATCH -> R.string.icon_pack_import_version_mismatch
    NativeIconImportReadiness.READY -> return
  })
  val showManagerAction = readiness == NativeIconImportReadiness.FRAMEWORK_DISCONNECTED ||
    readiness == NativeIconImportReadiness.THEMES_SCOPE_MISSING ||
    readiness == NativeIconImportReadiness.RUNTIME_NOT_REPORTED ||
    readiness == NativeIconImportReadiness.MODULE_VERSION_MISMATCH
  val showScopeAction = readiness == NativeIconImportReadiness.THEMES_SCOPE_MISSING &&
    (canRequestScope || scopeRequesting)
  Card(
    modifier.fillMaxWidth().os4ContentSize().testTag("icon-packs.import-readiness"),
    insideMargin = PaddingValues(16.dp),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      MetadataPill(
        stringResource(if (isChecking) R.string.icon_pack_import_checking_badge else R.string.icon_pack_import_blocked_badge),
        badgeTint,
      )
      Text(
        message,
        style = MiuixTheme.textStyles.footnote1,
        color = if (isError) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurface,
      )
      if (!isChecking) {
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          TextButton(
            text = stringResource(R.string.refresh),
            onClick = onRefresh,
            enabled = !refreshing,
            modifier = Modifier.heightIn(min = 48.dp).testTag("icon-packs.import-readiness.refresh"),
          )
          if (showScopeAction) {
            TextButton(
              text = stringResource(R.string.scope_request),
              onClick = onRequestScope,
              enabled = canRequestScope && !scopeRequesting,
              modifier = Modifier.heightIn(min = 48.dp).testTag("icon-packs.import-readiness.scope"),
            )
          }
          if (showManagerAction) {
            TextButton(
              text = stringResource(R.string.scope_open_manager),
              onClick = onOpenManager,
              modifier = Modifier.heightIn(min = 48.dp).testTag("icon-packs.import-readiness.manager"),
            )
          }
        }
      }
    }
  }
}
