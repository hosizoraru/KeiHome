package os.kei.hyper.home.ui.apple

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.res.stringResource
import os.kei.hyper.home.R
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.iconpack.apple.AppleAppTarget
import os.kei.hyper.home.ui.components.Os4ActionDialog
import os.kei.hyper.home.ui.components.Os4DialogAction
import os.kei.hyper.home.ui.main.HomeViewModel
import os.kei.hyper.home.ui.main.IconPackDarkModeSheet
import os.kei.hyper.home.ui.main.IconPackDarkModeSurface
import os.kei.hyper.home.ui.main.PageActionIcon
import os.kei.hyper.home.ui.main.actionIcon
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole

@Composable
internal fun ApplePackDialogsHost(
  active: Boolean,
  enabled: Boolean,
  model: HomeViewModel,
  prefs: ApplePackPrefsSlice,
  showDarkModeSheet: Boolean,
  onDismissDarkModeSheet: () -> Unit,
  state: ApplePackUiState,
  controller: ApplePackController,
  maskPolicy: IconMaskPolicy?,
  inspectionRow: AppleMappingRow?,
  showInspection: Boolean,
  pendingEditAfterInspection: AppleAppTarget?,
  onSetShowInspection: (Boolean) -> Unit,
  onClearInspection: () -> Unit,
  onSetPendingEdit: (AppleAppTarget?) -> Unit,
  onOpenSearch: () -> Unit,
  showClearDownloads: Boolean,
  onDismissClearDownloads: () -> Unit,
  mappingConfirmation: String?,
  showMappingConfirmation: Boolean,
  onDismissMappingConfirmation: () -> Unit,
  onClearMappingConfirmation: () -> Unit,
  onBack: () -> Unit,
  transferMessage: String?,
  showTransferMessage: Boolean,
  onDismissTransferMessage: () -> Unit,
  onClearTransferMessage: () -> Unit,
) {
  inspectionRow?.let { row ->
    key(row.target.componentKey, state.options.platform, state.options.country) {
      AppleMappingInspection(
        row = row,
        state = state,
        controller = controller,
        maskPolicy = maskPolicy,
        show = active && showInspection,
        enabled = enabled,
        onDismiss = { onSetShowInspection(false) },
        onDismissFinished = {
          if (!showInspection) {
            onClearInspection()
            val target = pendingEditAfterInspection
            onSetPendingEdit(null)
            if (target != null) {
              controller.edit(target)
              onOpenSearch()
            }
          }
        },
        onEdit = {
          onSetPendingEdit(row.target)
          onSetShowInspection(false)
        },
      )
    }
  }
  IconPackDarkModeSheet(
    show = active && showDarkModeSheet,
    onDismiss = onDismissDarkModeSheet,
    surface = IconPackDarkModeSurface.STANDARD,
    appearance = prefs.iconPackAppearance,
    darkDimming = prefs.darkIconDimmingConfig,
    staticAppearance = prefs.staticAppearanceIcons,
    onAppearanceChange = model.preferences::setIconPackAppearance,
    onDarkDimmingChange = model.preferences::setDarkIconDimmingConfig,
    onStaticAppearanceChange = model.preferences::setStaticAppearanceIcons,
    globalEnabled = enabled,
  )
  Os4ActionDialog(
    show = active && showClearDownloads,
    title = stringResource(R.string.apple_clear_downloads),
    summary = stringResource(R.string.apple_glass_clear_confirm),
    icon = actionIcon(PageActionIcon.CLEAR),
    onDismissRequest = onDismissClearDownloads,
    actions = listOf(
      Os4DialogAction(stringResource(R.string.logs_cancel), onClick = onDismissClearDownloads),
      Os4DialogAction(
        stringResource(R.string.apple_clear_downloads),
        enabled = enabled && !state.searching,
        role = GlassDialogButtonRole.Destructive,
        tag = "apple.cache.confirm-clear",
        onClick = { onDismissClearDownloads(); controller.clearDownloads() },
      ),
    ),
  )
  val resetMapping = mappingConfirmation == "reset"
  Os4ActionDialog(
    show = showMappingConfirmation && mappingConfirmation != null,
    title = stringResource(if (resetMapping) R.string.apple_restore_mapping else R.string.apple_disable_mapping),
    summary = stringResource(
      if (resetMapping) R.string.apple_glass_restore_confirm else R.string.apple_glass_exclude_confirm,
      state.editing?.label.orEmpty(),
    ),
    icon = actionIcon(PageActionIcon.CLEAR),
    onDismissRequest = onDismissMappingConfirmation,
    onDismissFinished = { if (!showMappingConfirmation) onClearMappingConfirmation() },
    actions = listOf(
      Os4DialogAction(stringResource(R.string.logs_cancel), onClick = onDismissMappingConfirmation),
      Os4DialogAction(
        stringResource(if (resetMapping) R.string.apple_restore_mapping else R.string.apple_disable_mapping),
        enabled = enabled && state.editing != null,
        role = GlassDialogButtonRole.Destructive,
        tag = "apple.mapping.confirm-change",
        onClick = {
          onDismissMappingConfirmation()
          controller.mapping(null, reset = resetMapping)
          onBack()
        },
      ),
    ),
  )
  Os4ActionDialog(
    show = active && showTransferMessage && transferMessage != null,
    onDismissRequest = onDismissTransferMessage,
    onDismissFinished = { if (!showTransferMessage) onClearTransferMessage() },
    title = stringResource(R.string.apple_mapping_transfer),
    summary = transferMessage.orEmpty(),
    icon = actionIcon(PageActionIcon.IMPORT),
    actions = listOf(
      Os4DialogAction(
        stringResource(R.string.apple_mapping_transfer_done),
        role = GlassDialogButtonRole.Primary,
        onClick = onDismissTransferMessage,
      ),
    ),
  )
}
