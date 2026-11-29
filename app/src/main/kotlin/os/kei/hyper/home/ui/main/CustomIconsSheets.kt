package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.R
import os.kei.hyper.home.iconpack.CustomIconSelection
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackEntry
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.ui.components.Os4ActionDialog
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4DialogAction
import os.kei.hyper.home.ui.components.Os4DialogButton
import os.kei.hyper.home.ui.components.os4InsetSurfaceColor
import os.kei.hyper.home.ui.components.os4SubtleBorderColor
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun CustomIconsOverlayHost(
  controller: CustomIconsController,
  state: CustomIconsState,
  catalog: IconPacksUiState,
  preservedPackages: Set<String>,
  configuration: String,
  dark: Boolean,
  targetPackage: String?,
  target: PreservedIconApp?,
  pack: IconPackDescriptor?,
  inspecting: CustomIconSelection?,
  inspectionVisible: Boolean,
  afterInspection: (() -> Unit)?,
  onDismissInspection: () -> Unit,
  onInspectionDismissFinished: () -> Unit,
  onInspectRemove: (CustomIconSelection) -> Unit,
  onInspectEdit: (CustomIconSelection) -> Unit,
  candidate: IconPackEntry?,
  showCandidate: Boolean,
  onDismissCandidate: () -> Unit,
  onCandidateDismissFinished: () -> Unit,
  removing: CustomIconSelection?,
  showRemoving: Boolean,
  onDismissRemoving: () -> Unit,
  onRemovingDismissFinished: () -> Unit,
) {
  Os4DetailsSheet(
    show = inspectionVisible && inspecting != null,
    onDismissRequest = onDismissInspection,
    onDismissFinished = {
      if (!inspectionVisible) {
        onInspectionDismissFinished()
        afterInspection?.invoke()
      }
    },
    title = inspecting?.appLabel.orEmpty(),
    summary = stringResource(R.string.custom_icons_reapply),
    modifier = Modifier.testTag("custom-icons.details"),
  ) {
    inspecting?.let { item ->
      val sourcePack = catalog.packs.firstOrNull { it.pack.id == item.sourceId }?.pack
      val sourceTitle = if (sourcePack?.source is IconPackSource.Builtin && sourcePack.colorOsProfile != null)
        "ColorOS · ${customIconSourceTitle(sourcePack)}" else item.sourceTitle
      GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          Column(
            Modifier.weight(1f)
              .squircleBackground(MiuixTheme.colorScheme.surfaceContainerHigh, 16.dp)
              .padding(vertical = 14.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OriginalPreservedIcon(
              state.apps.firstOrNull { it.packageName == item.packageName },
              controller.inventory,
              configuration,
              64.dp,
            )
            Text(
              stringResource(R.string.custom_icons_original),
              style = MiuixTheme.textStyles.footnote1,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
              textAlign = TextAlign.Center,
            )
          }
          Column(
            Modifier.weight(1f)
              .squircleBackground(MiuixTheme.colorScheme.primary.copy(alpha = 0.10f), 16.dp)
              .padding(vertical = 14.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            SavedIconArtwork(controller, item, dark, 64.dp)
            Text(
              stringResource(R.string.custom_icons_current),
              style = MiuixTheme.textStyles.footnote1,
              color = MiuixTheme.colorScheme.primary,
              textAlign = TextAlign.Center,
            )
          }
        }
      }
      GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(sourceTitle, style = MiuixTheme.textStyles.body2)
          Text(
            item.packageName,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
          )
        }
      }
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Os4DialogButton(
          text = stringResource(R.string.custom_icons_remove),
          onClick = { onInspectRemove(item) },
          enabled = inspectionVisible && !state.busy,
          role = GlassDialogButtonRole.Destructive,
          modifier = Modifier.weight(1f),
        )
        Os4DialogButton(
          text = stringResource(R.string.custom_icons_edit),
          onClick = { onInspectEdit(item) },
          enabled = inspectionVisible && !state.busy,
          role = GlassDialogButtonRole.Primary,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }

  Os4DetailsSheet(
    show = showCandidate && candidate != null && pack != null,
    onDismissRequest = { if (!state.busy) onDismissCandidate() },
    onDismissFinished = { if (!showCandidate) onCandidateDismissFinished() },
    title = stringResource(R.string.custom_icons_confirm),
    summary = stringResource(R.string.custom_icons_confirm_summary),
  ) {
    if (candidate != null && pack != null) {
      val appTitle = target?.label ?: state.selections.firstOrNull { it.packageName == targetPackage }?.appLabel
        ?: targetPackage.orEmpty()
      val sourceTitle = (if (pack.source is IconPackSource.Builtin && pack.colorOsProfile != null) "ColorOS · " else "") +
        customIconSourceTitle(pack)
      GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
        val wellBorder = os4SubtleBorderColor(alphaLight = 0.10f, alphaDark = 0.08f)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Column(
            Modifier.weight(1f)
              .squircleBackground(os4InsetSurfaceColor(), 16.dp)
              .then(if (!LocalKeiHomeDarkTheme.current) Modifier.squircleBorder(0.5.dp, wellBorder, 16.dp) else Modifier)
              .padding(vertical = 12.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OriginalPreservedIcon(target, controller.inventory, configuration, 56.dp)
            Text(
              stringResource(R.string.custom_icons_original),
              style = MiuixTheme.textStyles.footnote2,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
          }
          Column(
            Modifier.weight(1f)
              .squircleBackground(Color(0xFFECEFF5), 16.dp)
              .squircleBorder(0.5.dp, Color(0xFF1F2430).copy(alpha = 0.10f), 16.dp)
              .padding(vertical = 12.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            SourceIconArtwork(controller, pack, candidate, false, 56.dp)
            Text(stringResource(R.string.monet_preview_light), style = MiuixTheme.textStyles.footnote2, color = Color(0xFF3C4048))
          }
          Column(
            Modifier.weight(1f)
              .squircleBackground(Color(0xFF1E2026), 16.dp)
              .squircleBorder(0.5.dp, Color.White.copy(alpha = 0.08f), 16.dp)
              .padding(vertical = 12.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            SourceIconArtwork(controller, pack, candidate, true, 56.dp)
            Text(stringResource(R.string.monet_preview_dark), style = MiuixTheme.textStyles.footnote2, color = Color(0xFFD2D5DC))
          }
        }
      }
      GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(appTitle, style = MiuixTheme.textStyles.body1)
          Text(sourceTitle, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.primary)
          Text(
            targetPackage.orEmpty(),
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
          )
        }
      }
      if (targetPackage in preservedPackages) {
        GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
          Text(
            stringResource(R.string.custom_icons_conflict_preserved),
            style = MiuixTheme.textStyles.footnote1,
            color = Os4BadgePalette.Orange,
          )
        }
      }
      if (state.failed) Text(
        stringResource(R.string.custom_icons_error),
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.error,
      )
      Os4DialogButton(
        text = stringResource(when {
          state.busy -> R.string.custom_icons_saving
          targetPackage in preservedPackages -> R.string.custom_icons_conflict_save_action
          else -> R.string.custom_icons_confirm
        }),
        onClick = { targetPackage?.let { name -> controller.save(name, appTitle, pack, candidate, sourceTitle) } },
        enabled = state.ready && !state.busy && !state.loading && targetPackage != null,
        role = GlassDialogButtonRole.Primary,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }

  Os4ActionDialog(
    show = showRemoving && removing != null,
    onDismissRequest = onDismissRemoving,
    onDismissFinished = { if (!showRemoving) onRemovingDismissFinished() },
    title = stringResource(R.string.custom_icons_remove),
    summary = removing?.appLabel.orEmpty(),
    icon = actionIcon(PageActionIcon.CLEAR),
    details = {
      Text(
        stringResource(R.string.custom_icons_remove_summary),
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
    },
    actions = listOf(
      Os4DialogAction(stringResource(R.string.logs_cancel), onClick = onDismissRemoving),
      Os4DialogAction(
        stringResource(R.string.custom_icons_remove),
        role = GlassDialogButtonRole.Destructive,
        enabled = !state.busy,
        onClick = { removing?.let { controller.remove(it.packageName) }; onDismissRemoving() },
      ),
    ),
  )
}
