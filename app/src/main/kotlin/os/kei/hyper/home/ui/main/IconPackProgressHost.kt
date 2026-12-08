package os.kei.hyper.home.ui.main

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import os.kei.hyper.home.R
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4Dialog
import os.kei.hyper.home.ui.components.Os4DialogButton
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun IconPackProgressHost(model: HomeViewModel, applyStep: IconPackStep?) {
  val catalog by model.iconPacks.collectAsStateWithLifecycle()
  val apple by model.applePacks.state.collectAsStateWithLifecycle()
  val progress = iconPackProgress(catalog, apple.progress, apple.generatingForApply, applyStep)
  val waiting = progress?.step == IconPackStep.WAITING_FOR_SYSTEM || progress?.step == IconPackStep.SYSTEM_IMPORT ||
    progress?.step == IconPackStep.APPLYING
  val isApplyStep = progress?.operation == IconPackOperation.AUTO_APPLY
  var applyBackgrounded by remember(applyStep != null) { mutableStateOf(false) }
  var longWait by remember(catalog.nativeImportingToken, catalog.nativeImportingStartedAt) { mutableStateOf(false) }
  LaunchedEffect(catalog.nativeImportingToken, catalog.nativeImportingStartedAt, progress?.step) {
    if (progress?.step == IconPackStep.WAITING_FOR_SYSTEM) {
      longWait = true
    } else if (!isApplyStep && progress?.step == IconPackStep.SYSTEM_IMPORT) {
      val startedAt = catalog.nativeImportingStartedAt
      if (startedAt != null) {
        val remaining = 15_000L - (SystemClock.elapsedRealtime() - startedAt)
        if (remaining > 0L) delay(remaining)
        longWait = true
      }
    } else {
      longWait = false
    }
  }
  val isBackgrounded = if (isApplyStep) applyBackgrounded else catalog.nativeImportBackgrounded
  var cancelling by remember(progress?.operation, progress?.cancellable) { mutableStateOf(false) }
  val active = if (progress != null && !(waiting && isBackgrounded)) {
    if (cancelling) progress.advance(IconPackStep.CANCELLING, progress.percent) else progress
  } else null
  var retained by remember { mutableStateOf<IconPackOperationProgress?>(null) }
  if (active != null) retained = active
  val shown = active ?: retained
  if (shown != null) {
    val canRecheckInDialog = !isApplyStep && waiting && (longWait || shown.step == IconPackStep.WAITING_FOR_SYSTEM)
    IconPackProgressDialog(
      progress = shown,
      show = active != null,
      onDismissFinished = { if (active == null) retained = null },
      onCancel = {
        cancelling = true
        if (catalog.preparing) model.cancelIconPackPreparation() else model.applePacks.cancel()
      },
      onBackground = {
        if (isApplyStep) applyBackgrounded = true else model.backgroundNativeImport()
      }.takeIf { waiting },
      onRecheck = model::recheckNativeIconImport.takeIf { canRecheckInDialog },
      rechecking = catalog.nativeRechecking,
    )
  }
}

@Composable
internal fun IconPackProgressDialog(
  progress: IconPackOperationProgress,
  onCancel: () -> Unit,
  onBackground: (() -> Unit)? = null,
  onRecheck: (() -> Unit)? = null,
  rechecking: Boolean = false,
  show: Boolean = true,
  onDismissFinished: (() -> Unit)? = null,
) {
  val title = stringResource(when (progress.operation) {
    IconPackOperation.LOCAL_IMPORT -> R.string.pack_progress_local_title
    IconPackOperation.GENERATE -> R.string.apple_generate
    IconPackOperation.SYSTEM_IMPORT -> R.string.pack_progress_system_title
    IconPackOperation.AUTO_APPLY -> R.string.pack_progress_apply_title
  })
  val animatedFraction by animateFloatAsState(
    targetValue = (progress.measuredPercent / 100f).coerceIn(0f, 1f),
    animationSpec = Os4Motion.stateSpring(),
    label = "pack-progress-bar",
  )
  Scaffold(containerColor = Color.Transparent) {
    Os4Dialog(show = show, title = title, onDismissRequest = {}, onDismissFinished = onDismissFinished,
      centered = true, dismissible = false, sampleBackdrop = false,
      modifier = Modifier.testTag("icon-pack.progress")) {
      Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()).os4ContentSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(stringResource(if (progress.step == IconPackStep.COMPLETE &&
              progress.operation != IconPackOperation.AUTO_APPLY) R.string.pack_progress_local_complete
            else progress.step.label()), Modifier.weight(1f).testTag("icon-pack.progress.step")
            .semantics { liveRegion = LiveRegionMode.Polite }, style = MiuixTheme.textStyles.body1)
          Text(stringResource(R.string.pack_progress_percentage, progress.percent),
            modifier = Modifier.testTag("icon-pack.progress.percent"), style = MiuixTheme.textStyles.subtitle)
        }
        LinearProgressIndicator(progress = { animatedFraction })
        Os4AnimatedVisibility(visible = progress.total > 0 || (progress.inKiB && progress.done > 0)) {
          val count = when {
            !progress.inKiB -> stringResource(R.string.coloros_generation_count, progress.done, progress.total)
            progress.total > 0 -> stringResource(R.string.pack_progress_kib, progress.done, progress.total)
            else -> stringResource(R.string.pack_progress_kib_unknown, progress.done)
          }
          Text(count,
            modifier = Modifier.testTag("icon-pack.progress.count"),
            style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceSecondary)
        }
        Os4AnimatedVisibility(visible = !progress.item.isNullOrBlank()) {
          Text(progress.item.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceSecondary)
        }
        Os4AnimatedVisibility(visible = onRecheck != null) {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              stringResource(R.string.pack_progress_system_long_wait_hint),
              style = MiuixTheme.textStyles.footnote1,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
            Os4DialogButton(
              stringResource(if (rechecking) R.string.icon_pack_rechecking else R.string.icon_pack_recheck),
              { onRecheck?.invoke() },
              enabled = !rechecking,
              modifier = Modifier.fillMaxWidth().testTag("icon-pack.progress.recheck"),
            )
          }
        }
        Os4AnimatedVisibility(visible = progress.cancellable) {
          Os4DialogButton(stringResource(R.string.coloros_generation_cancel), onCancel,
            modifier = Modifier.fillMaxWidth().testTag("icon-pack.progress.cancel"))
        }
        Os4AnimatedVisibility(visible = onBackground != null) {
          Os4DialogButton(stringResource(R.string.pack_progress_background), { onBackground?.invoke() },
            modifier = Modifier.fillMaxWidth().testTag("icon-pack.progress.background"))
        }
      }
    }
  }
}

private fun IconPackStep.label(): Int = when (this) {
  IconPackStep.READING_FILE, IconPackStep.COPYING_NATIVE -> R.string.pack_progress_reading_file
  IconPackStep.VALIDATING_FILE -> R.string.pack_progress_validating
  IconPackStep.APPLICATIONS -> R.string.coloros_generation_applications
  IconPackStep.METADATA -> R.string.apple_fetch_metadata
  IconPackStep.ARTWORK -> R.string.pack_progress_artwork
  IconPackStep.APPLE_PACKAGING, IconPackStep.PACKAGING -> R.string.coloros_generation_packaging
  IconPackStep.LIGHT -> R.string.coloros_generation_light
  IconPackStep.DARK -> R.string.coloros_generation_dark
  IconPackStep.PAIRING -> R.string.coloros_generation_pairing
  IconPackStep.ADAPTATIONS, IconPackStep.COMPLETING_NATIVE -> R.string.coloros_generation_adaptations
  IconPackStep.STAMPING -> R.string.pack_progress_resources
  IconPackStep.MASKING -> R.string.coloros_generation_masking
  IconPackStep.MONET -> R.string.pack_progress_monet
  IconPackStep.MONET_WRITING -> R.string.pack_progress_monet_writing
  IconPackStep.CUSTOM_ICONS -> R.string.pack_progress_custom
  IconPackStep.SYSTEM_IMPORT -> R.string.pack_progress_system_import
  IconPackStep.WAITING_FOR_SYSTEM -> R.string.pack_progress_system_wait
  IconPackStep.APPLYING -> R.string.pack_progress_system_apply
  IconPackStep.FINISHING -> R.string.pack_progress_finishing
  IconPackStep.CANCELLING -> R.string.pack_progress_cancelling
  IconPackStep.GENERATED -> R.string.pack_progress_generated
  IconPackStep.COMPLETE -> R.string.pack_progress_complete
}
