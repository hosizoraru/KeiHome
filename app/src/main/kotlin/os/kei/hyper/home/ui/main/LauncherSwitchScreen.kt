package os.kei.hyper.home.ui.main

import android.app.Activity
import android.content.Context
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import os.kei.hyper.home.R
import os.kei.hyper.home.data.ApkArchiveRejectReason
import os.kei.hyper.home.data.ApkValidationResult
import os.kei.hyper.home.data.CachedLauncherSlot
import os.kei.hyper.home.data.LauncherEngineKind
import os.kei.hyper.home.data.LauncherSwitchEnvironment
import os.kei.hyper.home.data.LauncherSwitchSlot
import os.kei.hyper.home.data.LauncherSwitchStore
import os.kei.hyper.home.data.LauncherSwitchStoreSnapshot
import os.kei.hyper.home.data.OpenMiuiHomeSupport
import os.kei.hyper.home.iconpack.IconPackRepository
import os.kei.hyper.home.status.LauncherSwitchClient
import os.kei.hyper.home.status.LauncherSwitchFailure
import os.kei.hyper.home.status.LauncherSwitchOutcome
import os.kei.hyper.home.status.LauncherSwitchPhase
import os.kei.hyper.home.status.LauncherSwitchProgress
import os.kei.hyper.home.status.LauncherSwitchProtocol
import os.kei.hyper.home.status.LauncherSwitchServerState
import os.kei.hyper.home.ui.components.BlurredBar
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.components.KeiHomeTopAppBar as TopAppBar
import os.kei.hyper.home.ui.components.Os4ActionDialog
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4DialogAction
import os.kei.hyper.home.ui.components.Os4DialogActions
import os.kei.hyper.home.ui.components.Os4DialogButton
import os.kei.hyper.home.ui.components.Os4DisclosureContent
import os.kei.hyper.home.ui.components.Os4DisclosureHeader
import os.kei.hyper.home.ui.components.Os4IconBadge
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4RefreshIconButton
import os.kei.hyper.home.ui.components.keiHomeTopBarScroll
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.rememberKeiHomeBlurBackdrop
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.HomeFill
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.Rocket
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class LauncherSwitchPageState(
  val environment: LauncherSwitchEnvironment,
  val store: LauncherSwitchStoreSnapshot,
  val serverState: LauncherSwitchServerState?,
  val currentBootCount: Int?,
  val installedOpenSha256: String?,
)

private enum class ConfirmActionKind {
  SWITCH_TO_OPEN,
  UPGRADE_OPEN,
  SWITCH_TO_STOCK,
}

private data class SwitchConfirmationRequest(
  val kind: ConfirmActionKind,
  val targetSlot: LauncherSwitchSlot,
  val targetVersionLabel: String,
  val targetVersionCode: Long?,
  val isDowngrade: Boolean,
  val capturedActiveKind: LauncherEngineKind,
  val capturedFactoryIsOpen: Boolean,
  val capturedSlotSha256: String?,
)

private data class SwitchFeedbackBanner(
  val message: String,
  val tone: StatusTone,
  val showGoHome: Boolean = false,
  val showOpenManager: Boolean = false,
)

@Composable
internal fun LauncherSwitchScreen(model: HomeViewModel, onBack: () -> Unit) {
  val context = LocalContext.current
  val resources = LocalResources.current
  val scope = rememberCoroutineScope()
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val openFrameworkManager = rememberFrameworkManagerAction()

  var pageState by remember { mutableStateOf<LauncherSwitchPageState?>(null) }
  var refreshing by remember { mutableStateOf(false) }
  var busyImporting by remember { mutableStateOf(false) }
  var pendingImportSlotWire by rememberSaveable { mutableStateOf<String?>(null) }
  var packagesExpanded by rememberSaveable { mutableStateOf(false) }
  var confirmDialog by remember { mutableStateOf<SwitchConfirmationRequest?>(null) }
  var renderedConfirm by remember { mutableStateOf<SwitchConfirmationRequest?>(null) }
  if (confirmDialog != null) renderedConfirm = confirmDialog
  var feedback by remember { mutableStateOf<SwitchFeedbackBanner?>(null) }
  val switchOp by model.launcherSwitchOp.collectAsStateWithLifecycle()
  val liveProgress by model.launcherSwitchProgress.collectAsStateWithLifecycle()
  val busySwitching = switchOp.switching

  suspend fun reloadState() {
    refreshing = true
    try {
      val loaded = withContext(Dispatchers.IO) {
        val server = runCatching { LauncherSwitchClient.queryServerState(context) }.getOrNull()
        val env = OpenMiuiHomeSupport.inspectEnvironment(
          context = context,
          factoryIsOpenOverride = server?.factoryIsOpenMiuiHome,
          factoryVersionNameOverride = server?.factoryVersionName,
          factoryVersionCodeOverride = server?.factoryVersionCode,
          factoryHasSplitsOverride = server?.factoryHasSplits,
          hasSecondaryFullUsersOverride = server?.hasSecondaryFullUsers,
        )
        LauncherSwitchStore.pruneStaleCapturedStock(context, env.factoryVersionCode, env.factoryIsOpenMiuiHome)
        val store = LauncherSwitchStore.readSnapshot(context)
        val bootCount = LauncherSwitchStore.currentBootCount(context)
        // Compute current OpenMiuiHome SHA-256 only when versionCode, VCS revision & size all match
        // cached OpenMiuiHome so same-versionCode rebuilds still offer direct hot update without slowing normal loads.
        val openSlot = store.openMiuiHomeSlot
        val vcsDiffers = env.currentVcsRevision != null && openSlot?.vcsRevision != null &&
          env.currentVcsRevision != openSlot.vcsRevision
        val installedOpenSha = if (env.isOpenMiuiHomeActive && openSlot != null && !vcsDiffers &&
          env.currentVersionCode == openSlot.versionCode &&
          (env.currentApkSizeBytes == null || env.currentApkSizeBytes == openSlot.sizeBytes)
        ) {
          LauncherSwitchStore.computeCurrentLauncherSha256(context)
        } else null
        LauncherSwitchPageState(env, store, server, bootCount, installedOpenSha)
      }
      pageState = loaded
      confirmDialog?.let { pending ->
        val currentSha = when (pending.targetSlot) {
          LauncherSwitchSlot.OPEN_MIUI_HOME -> loaded.store.openMiuiHomeSlot?.sha256
          LauncherSwitchSlot.STOCK -> loaded.store.stockSlot?.sha256
        }
        if (pending.capturedActiveKind != loaded.environment.activeKind ||
          pending.capturedFactoryIsOpen != loaded.environment.factoryIsOpenMiuiHome ||
          pending.capturedSlotSha256 != currentSha ||
          loaded.serverState == null
        ) {
          confirmDialog = null
        }
      }
    } finally {
      refreshing = false
    }
  }

  LaunchedEffect(lifecycle) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      reloadState()
    }
  }

  LaunchedEffect(switchOp.lastOutcome) {
    val (targetSlot, outcome) = switchOp.lastOutcome ?: return@LaunchedEffect
    val wasUpgrade = switchOp.lastWasSameEngineUpgrade
    feedback = if (outcome.ok) {
      val msgRes = when {
        targetSlot == LauncherSwitchSlot.OPEN_MIUI_HOME && wasUpgrade ->
          R.string.launcher_switch_result_success_upgrade_open
        targetSlot == LauncherSwitchSlot.OPEN_MIUI_HOME ->
          R.string.launcher_switch_result_success_open
        else -> R.string.launcher_switch_result_success_stock
      }
      SwitchFeedbackBanner(
        message = resources.getString(msgRes),
        tone = StatusTone.READY,
        showGoHome = true,
      )
    } else {
      val needsManager = outcome.failure in setOf(
        LauncherSwitchFailure.SIGNATURE_MISMATCH,
        LauncherSwitchFailure.DOWNGRADE_REJECTED,
        LauncherSwitchFailure.FRAMEWORK_UNAVAILABLE,
      )
      SwitchFeedbackBanner(
        message = failureMessage(context, outcome),
        tone = StatusTone.ERROR,
        showOpenManager = needsManager,
      )
    }
    model.clearLauncherSwitchOutcome()
    scope.launch { reloadState() }
  }

  // Reconcile an in-flight switch if the process or screen was recreated mid-session (aligned to 90s install timeout).
  val remoteInFlight = !busySwitching &&
    (pageState?.serverState?.inFlight == true || pageState?.store?.pending != null)
  LaunchedEffect(remoteInFlight, lifecycle) {
    if (!remoteInFlight) return@LaunchedEffect
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      val maxTicks = (LauncherSwitchProtocol.INSTALL_TIMEOUT_MS / 2_000L).toInt().coerceAtLeast(15)
      repeat(maxTicks) {
        delay(2_000L)
        reloadState()
        val current = pageState
        if (current != null && current.serverState?.inFlight != true && current.store.pending == null) {
          model.onLauncherEngineChanged(expectStockNative = !current.environment.isOpenMiuiHomeActive)
          return@repeatOnLifecycle
        }
      }
    }
  }

  val apkPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    val targetSlot = LauncherSwitchSlot.fromWire(pendingImportSlotWire)
    pendingImportSlotWire = null
    val uri = if (result.resultCode == Activity.RESULT_OK) result.data?.data else null
    if (targetSlot == null || uri == null) return@rememberLauncherForActivityResult
    scope.launch {
      busyImporting = true
      feedback = null
      try {
        val outcome = withContext(Dispatchers.IO) {
          LauncherSwitchStore.importApk(context, targetSlot, uri)
        }
        feedback = when (outcome) {
          is ApkValidationResult.Valid -> SwitchFeedbackBanner(
            message = resources.getString(
              R.string.launcher_switch_import_success,
              OpenMiuiHomeSupport.formatOpenMiuiHomeBuildLabel(
                outcome.info.versionName,
                outcome.info.versionCode,
                outcome.info.vcsRevision,
              ),
              Formatter.formatShortFileSize(context, outcome.info.sizeBytes),
            ),
            tone = StatusTone.READY,
          )
          is ApkValidationResult.Rejected -> SwitchFeedbackBanner(
            message = rejectMessage(context, outcome.reason),
            tone = StatusTone.ERROR,
          )
        }
        reloadState()
      } finally {
        busyImporting = false
      }
    }
  }

  fun launchImport(slot: LauncherSwitchSlot) {
    if (busyImporting || busySwitching) return
    pendingImportSlotWire = slot.wire
    apkPicker.launch(IconPackRepository.createImportIntent(context))
  }

  fun clearCachedSlot(slot: LauncherSwitchSlot) {
    if (busyImporting || busySwitching) return
    scope.launch {
      withContext(Dispatchers.IO) { LauncherSwitchStore.clearSlot(context, slot) }
      feedback = SwitchFeedbackBanner(resources.getString(R.string.launcher_switch_cache_cleared), StatusTone.CHECKING)
      reloadState()
    }
  }

  fun executeSwitch(targetSlot: LauncherSwitchSlot) {
    if (busyImporting || busySwitching) return
    feedback = null
    model.executeLauncherSwitch(targetSlot)
  }

  fun openHomeScreen() {
    val _ = runCatching { context.startActivity(OpenMiuiHomeSupport.createHomeIntent()) }
  }

  val behavior = MiuixScrollBehavior()
  val backdrop = rememberKeiHomeBlurBackdrop()
  val busy = busyImporting || busySwitching || remoteInFlight

  Scaffold(
    modifier = Modifier.testTag("desktop.page.launcher-switch"),
    backdrop = backdrop,
    topBar = {
      BlurredBar(backdrop, backdrop != null) {
        TopAppBar(
          title = stringResource(R.string.launcher_switch_title),
          scrollBehavior = behavior,
          color = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
          navigationIcon = {
            IconButton(onClick = onBack) {
              Icon(
                rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward, defaultSize = 28.dp),
                stringResource(R.string.pack_back),
              )
            }
          },
          actions = {
            Os4RefreshIconButton(
              busy = refreshing,
              onClick = { scope.launch { reloadState() } },
              contentDescription = stringResource(R.string.refresh),
            )
          },
        )
      }
    },
  ) { insets ->
    Box(Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)) {
      Column(
        Modifier.fillMaxSize()
          .keiHomeTopBarScroll(behavior)
          .verticalScroll(rememberScrollState(), overscrollEffect = null)
          .padding(
            PaddingValues(
              start = 16.dp,
              end = 16.dp,
              top = insets.calculateTopPadding() + 4.dp,
              bottom = insets.calculateBottomPadding() + 24.dp,
            ),
          ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        val current = pageState
        if (current != null) {
          val env = current.environment
          val openSlot = current.store.openMiuiHomeSlot
          val stockSlot = current.store.stockSlot
          val canUpgradeOpen = env.canHotUpgradeOpenMiuiHome(openSlot, current.installedOpenSha256)
          val canRestoreStock = env.canHotSwitchToStock &&
            (stockSlot != null || (!env.factoryIsOpenMiuiHome && !env.factoryHasSplits))
          val revertedAfterReboot = LauncherSwitchStore.isRevertedAfterReboot(
            current.store,
            env,
            current.currentBootCount,
          )
          val activeProgress = liveProgress ?: current.serverState?.takeIf { it.inFlight }?.let { srv ->
            srv.phase?.let { LauncherSwitchProgress(srv.requestId, it, srv.progressPercent) }
          }

          LauncherSwitchOverviewCard(
            environment = env,
            openSlot = openSlot,
            onRefresh = { scope.launch { reloadState() } },
          )

          feedback?.let { banner ->
            Card(Modifier.fillMaxWidth().testTag("launcher.switch.feedback"), insideMargin = PaddingValues(16.dp)) {
              Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                  text = banner.message,
                  style = MiuixTheme.textStyles.body2,
                  color = when (banner.tone) {
                    StatusTone.ERROR -> MiuixTheme.colorScheme.error
                    StatusTone.READY -> desktopStatusColor(StatusTone.READY)
                    else -> MiuixTheme.colorScheme.onSurface
                  },
                )
                if (banner.showGoHome) {
                  Os4DialogButton(
                    text = stringResource(R.string.launcher_switch_action_go_home),
                    modifier = Modifier.fillMaxWidth().testTag("launcher.switch.action.go_home"),
                    role = GlassDialogButtonRole.Primary,
                    onClick = ::openHomeScreen,
                  )
                }
                if (banner.showOpenManager) {
                  Os4DialogButton(
                    text = stringResource(R.string.launcher_switch_action_open_lsposed),
                    modifier = Modifier.fillMaxWidth().testTag("launcher.switch.action.open_lsposed"),
                    onClick = openFrameworkManager,
                  )
                }
              }
            }
          }

          val emphasizeConsoleCta = feedback?.showGoHome != true
          EngineControlConsoleCard(
            context = context,
            environment = env,
            stockSlot = stockSlot,
            openSlot = openSlot,
            canUpgradeOpen = canUpgradeOpen,
            canRestoreStock = canRestoreStock,
            revertedAfterReboot = revertedAfterReboot,
            emphasizePrimaryCta = emphasizeConsoleCta,
            busy = busy,
            busyImporting = busyImporting,
            busySwitching = busySwitching || remoteInFlight,
            progress = activeProgress,
            onRequestSwitchToOpen = { label, versionCode ->
              confirmDialog = SwitchConfirmationRequest(
                kind = if (canUpgradeOpen) ConfirmActionKind.UPGRADE_OPEN else ConfirmActionKind.SWITCH_TO_OPEN,
                targetSlot = LauncherSwitchSlot.OPEN_MIUI_HOME,
                targetVersionLabel = label,
                targetVersionCode = versionCode,
                isDowngrade = versionCode != null && env.currentVersionCode != null &&
                  versionCode < env.currentVersionCode,
                capturedActiveKind = env.activeKind,
                capturedFactoryIsOpen = env.factoryIsOpenMiuiHome,
                capturedSlotSha256 = openSlot?.sha256,
              )
            },
            onRequestSwitchToStock = { label, versionCode ->
              confirmDialog = SwitchConfirmationRequest(
                kind = ConfirmActionKind.SWITCH_TO_STOCK,
                targetSlot = LauncherSwitchSlot.STOCK,
                targetVersionLabel = label,
                targetVersionCode = versionCode,
                isDowngrade = versionCode != null && env.currentVersionCode != null &&
                  versionCode < env.currentVersionCode,
                capturedActiveKind = env.activeKind,
                capturedFactoryIsOpen = env.factoryIsOpenMiuiHome,
                capturedSlotSha256 = stockSlot?.sha256,
              )
            },
            onImportOpen = { launchImport(LauncherSwitchSlot.OPEN_MIUI_HOME) },
            onImportStock = { launchImport(LauncherSwitchSlot.STOCK) },
          )

          if (openSlot == null && !env.isOpenMiuiHomeActive) {
            env.standalone?.let { standalone ->
              Card(Modifier.fillMaxWidth().testTag("launcher.switch.standalone"), insideMargin = PaddingValues(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                  Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Os4IconBadge(MiuixIcons.Symbol.Info.toCachedImageVector(), Os4BadgePalette.Orange)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                      Text(
                        text = stringResource(R.string.launcher_switch_standalone_title),
                        style = MiuixTheme.textStyles.body1,
                        fontWeight = FontWeight.SemiBold,
                      )
                      Text(
                        text = stringResource(
                          R.string.launcher_switch_standalone_summary,
                          standalone.versionName ?: standalone.versionCode.toString(),
                        ),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceSecondary,
                      )
                    }
                  }
                  if (standalone.hasLaunchIntent) {
                    Os4DialogButton(
                      text = stringResource(R.string.launcher_switch_standalone_open),
                      modifier = Modifier.fillMaxWidth().testTag("launcher.switch.standalone.open"),
                      onClick = {
                        OpenMiuiHomeSupport.createStandaloneLaunchIntent(context.packageManager)?.let { intent ->
                          val _ = runCatching { context.startActivity(intent) }
                        }
                      },
                    )
                  }
                }
              }
            }
          }

          PackageManagementDisclosureCard(
            context = context,
            environment = env,
            store = current.store,
            expanded = packagesExpanded,
            busy = busy,
            busyImporting = busyImporting,
            onToggle = { packagesExpanded = !packagesExpanded },
            onImportOpen = { launchImport(LauncherSwitchSlot.OPEN_MIUI_HOME) },
            onImportStock = { launchImport(LauncherSwitchSlot.STOCK) },
            onClearOpen = { clearCachedSlot(LauncherSwitchSlot.OPEN_MIUI_HOME) },
            onClearStock = { clearCachedSlot(LauncherSwitchSlot.STOCK) },
          )

          Card(Modifier.fillMaxWidth().testTag("launcher.switch.reminder"), insideMargin = PaddingValues(14.dp)) {
            Text(
              text = stringResource(R.string.launcher_switch_compact_reminder),
              style = MiuixTheme.textStyles.footnote1,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
          }
        }
      }
    }

    val activeConfirm = confirmDialog ?: renderedConfirm
    val confirmKind = activeConfirm?.kind ?: ConfirmActionKind.SWITCH_TO_OPEN
    val targetVersionLabel = activeConfirm?.targetVersionLabel.orEmpty()
    val hasSecondaryUsers = pageState?.environment?.hasSecondaryFullUsers == true
    val baseBody = stringResource(
      when (confirmKind) {
        ConfirmActionKind.SWITCH_TO_OPEN -> R.string.launcher_switch_confirm_body_open
        ConfirmActionKind.UPGRADE_OPEN -> R.string.launcher_switch_confirm_body_upgrade_open
        ConfirmActionKind.SWITCH_TO_STOCK -> R.string.launcher_switch_confirm_body_stock
      },
      targetVersionLabel,
    )
    val downgradeNote = if (activeConfirm?.isDowngrade == true) {
      "\n\n" + stringResource(R.string.launcher_switch_confirm_downgrade_note)
    } else ""
    val multiUserNote = if (hasSecondaryUsers) {
      "\n\n" + stringResource(R.string.launcher_switch_confirm_multi_user_warning)
    } else ""
    Os4ActionDialog(
      show = confirmDialog != null,
      onDismissRequest = { confirmDialog = null },
      onDismissFinished = { if (confirmDialog == null) renderedConfirm = null },
      title = stringResource(
        when (confirmKind) {
          ConfirmActionKind.SWITCH_TO_OPEN -> R.string.launcher_switch_confirm_to_open_title
          ConfirmActionKind.UPGRADE_OPEN -> R.string.launcher_switch_confirm_upgrade_open_title
          ConfirmActionKind.SWITCH_TO_STOCK -> R.string.launcher_switch_confirm_to_stock_title
        },
      ),
      summary = baseBody + downgradeNote + multiUserNote,
      icon = MiuixIcons.Symbol.Refresh.toCachedImageVector(),
      actions = listOf(
        Os4DialogAction(
          text = stringResource(R.string.storage_cancel),
          onClick = { confirmDialog = null },
          role = GlassDialogButtonRole.Normal,
          tag = "launcher.switch.confirm.cancel",
        ),
        Os4DialogAction(
          text = stringResource(
            when (confirmKind) {
              ConfirmActionKind.SWITCH_TO_OPEN -> R.string.launcher_switch_confirm_proceed_open
              ConfirmActionKind.UPGRADE_OPEN -> R.string.launcher_switch_confirm_proceed_upgrade
              ConfirmActionKind.SWITCH_TO_STOCK -> R.string.launcher_switch_confirm_proceed_stock
            },
          ),
          onClick = {
            val slot = confirmDialog?.targetSlot ?: return@Os4DialogAction
            confirmDialog = null
            executeSwitch(slot)
          },
          role = GlassDialogButtonRole.Primary,
          enabled = !busy,
          tag = "launcher.switch.confirm.proceed",
        ),
      ),
    )
  }
}

@Composable
private fun LauncherSwitchOverviewCard(
  environment: LauncherSwitchEnvironment,
  openSlot: CachedLauncherSlot?,
  onRefresh: () -> Unit,
) {
  val kindLabel = stringResource(
    when (environment.activeKind) {
      LauncherEngineKind.STOCK_NATIVE -> R.string.launcher_switch_kind_stock_native
      LauncherEngineKind.STOCK_JAVA -> R.string.launcher_switch_kind_stock_java
      LauncherEngineKind.OPEN_MIUI_HOME_DATA_UPDATE -> R.string.launcher_switch_kind_open_data
      LauncherEngineKind.OPEN_MIUI_HOME_SYSTEM_OVERLAY -> R.string.launcher_switch_kind_open_overlay
      LauncherEngineKind.INACTIVE_OR_OTHER -> R.string.launcher_switch_kind_other
    },
  )
  val summary = when (environment.activeKind) {
    LauncherEngineKind.STOCK_NATIVE, LauncherEngineKind.STOCK_JAVA -> {
      if (openSlot != null) {
        stringResource(
          R.string.launcher_switch_summary_stock_ready,
          compactOpenLabel(openSlot),
        )
      } else {
        stringResource(R.string.launcher_switch_summary_stock)
      }
    }
    LauncherEngineKind.OPEN_MIUI_HOME_DATA_UPDATE -> stringResource(R.string.launcher_switch_summary_open_data)
    LauncherEngineKind.OPEN_MIUI_HOME_SYSTEM_OVERLAY -> stringResource(R.string.launcher_switch_summary_open_overlay)
    LauncherEngineKind.INACTIVE_OR_OTHER -> stringResource(R.string.launcher_switch_summary_inactive)
  }
  val tone = when (environment.activeKind) {
    LauncherEngineKind.STOCK_NATIVE, LauncherEngineKind.STOCK_JAVA,
    LauncherEngineKind.OPEN_MIUI_HOME_DATA_UPDATE -> StatusTone.READY
    LauncherEngineKind.OPEN_MIUI_HOME_SYSTEM_OVERLAY,
    LauncherEngineKind.INACTIVE_OR_OTHER -> StatusTone.WARNING
  }
  StatusOverviewCard(
    title = kindLabel,
    summary = summary,
    details = emptyList(),
    tone = tone,
    onRefresh = onRefresh,
    modifier = Modifier.testTag("launcher.switch.overview"),
    badgeContent = {
      environment.currentVersionName?.let { ver ->
        MetadataPill(
          label = compactLauncherVersion(ver, openMiuiHome = environment.isOpenMiuiHomeActive) ?: ver,
          color = desktopStatusColor(tone),
        )
      }
      if (environment.isOpenMiuiHomeActive) {
        environment.currentVcsRevision?.let { rev ->
          MetadataPill(
            label = rev,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
          )
        }
      }
      if (environment.isComMiuiHomeDefault) {
        MetadataPill(
          label = stringResource(
            if (environment.currentIsUpdatedSystemApp) R.string.launcher_switch_pill_updated
            else R.string.launcher_switch_pill_factory,
          ),
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
      }
    },
  )
}

@Composable
private fun EngineControlConsoleCard(
  context: Context,
  environment: LauncherSwitchEnvironment,
  stockSlot: CachedLauncherSlot?,
  openSlot: CachedLauncherSlot?,
  canUpgradeOpen: Boolean,
  canRestoreStock: Boolean,
  revertedAfterReboot: Boolean,
  emphasizePrimaryCta: Boolean,
  busy: Boolean,
  busyImporting: Boolean,
  busySwitching: Boolean,
  progress: LauncherSwitchProgress?,
  onRequestSwitchToOpen: (label: String, versionCode: Long?) -> Unit,
  onRequestSwitchToStock: (label: String, versionCode: Long?) -> Unit,
  onImportOpen: () -> Unit,
  onImportStock: () -> Unit,
) {
  val factoryLabel = compactLauncherVersion(
    environment.factoryVersionName,
    openMiuiHome = environment.factoryIsOpenMiuiHome,
  ) ?: environment.factoryVersionName
    ?: environment.factoryVersionCode?.toString()
    ?: stringResource(R.string.status_unknown)
  val stockTargetLabel = stockSlot?.let {
    compactLauncherVersion(it.versionName, openMiuiHome = false) ?: it.versionName ?: it.versionCode.toString()
  } ?: factoryLabel
  val stockTargetVersionCode = stockSlot?.versionCode ?: environment.factoryVersionCode
  val openTargetLabel = openSlot?.let(::compactOpenLabel)

  val isStockActive = environment.activeKind == LauncherEngineKind.STOCK_NATIVE ||
    environment.activeKind == LauncherEngineKind.STOCK_JAVA

  val targetIcon = when {
    environment.isOpenMiuiHomeActive && !canUpgradeOpen -> MiuixIcons.Symbol.HomeFill.toCachedImageVector()
    else -> MiuixIcons.Symbol.Rocket.toCachedImageVector()
  }
  val targetTint = when {
    environment.isOpenMiuiHomeActive && !canUpgradeOpen -> Os4BadgePalette.Blue
    else -> Os4BadgePalette.Green
  }
  val targetTitle = when {
    environment.isOpenMiuiHomeActive && canUpgradeOpen && openSlot != null ->
      stringResource(R.string.launcher_switch_slot_open_title)
    environment.isOpenMiuiHomeActive ->
      stringResource(R.string.launcher_switch_slot_stock_title)
    else ->
      stringResource(R.string.launcher_switch_slot_open_title)
  }
  val targetSubtitle = when {
    environment.isOpenMiuiHomeActive && canUpgradeOpen && openTargetLabel != null ->
      stringResource(R.string.launcher_switch_console_target_upgrade, openTargetLabel)
    environment.isOpenMiuiHomeActive && canRestoreStock ->
      stringResource(R.string.launcher_switch_console_target_stock_ready, stockTargetLabel)
    environment.isOpenMiuiHomeActive && environment.factoryIsOpenMiuiHome && stockSlot == null ->
      stringResource(R.string.launcher_switch_console_target_stock_missing)
    isStockActive && openTargetLabel != null ->
      stringResource(R.string.launcher_switch_console_target_open_ready, openTargetLabel)
    else ->
      stringResource(R.string.launcher_switch_console_target_open_missing)
  }

  Card(Modifier.fillMaxWidth().os4ContentSize().testTag("launcher.switch.console"), insideMargin = PaddingValues(16.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      if (revertedAfterReboot && openTargetLabel != null) {
        Text(
          text = stringResource(R.string.launcher_switch_reboot_inline_summary, openTargetLabel),
          style = MiuixTheme.textStyles.footnote1,
          color = desktopStatusColor(StatusTone.WARNING),
          modifier = Modifier.testTag("launcher.switch.reboot_notice"),
        )
      }

      Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Os4IconBadge(targetIcon, targetTint)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = targetTitle,
            style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = targetSubtitle,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
          )
        }
      }

      if (busySwitching) {
        Column(
          modifier = Modifier.fillMaxWidth().testTag("launcher.switch.in_flight"),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          val phaseText = progressPhaseLabel(context, progress)
          Text(
            text = phaseText,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
          )
          val fraction = progress?.takeIf { it.phase == LauncherSwitchPhase.STREAMING }?.percent
            ?.let { (it / 100f).coerceIn(0f, 1f) }
          if (fraction != null) {
            LinearProgressIndicator(progress = fraction, modifier = Modifier.fillMaxWidth())
          } else {
            LinearProgressIndicator(Modifier.fillMaxWidth())
          }
        }
      }

      val primaryButtonRole = if (emphasizePrimaryCta) GlassDialogButtonRole.Primary else GlassDialogButtonRole.Normal
      when {
        isStockActive && openSlot != null && environment.canHotSwitchToOpenMiuiHome -> {
          Os4DialogButton(
            text = stringResource(
              if (busySwitching) R.string.launcher_switch_action_switching
              else R.string.launcher_switch_action_to_open,
            ),
            modifier = Modifier.fillMaxWidth().testTag("launcher.switch.action.to_open"),
            role = primaryButtonRole,
            enabled = !busy,
            onClick = { onRequestSwitchToOpen(openTargetLabel ?: openSlot.versionCode.toString(), openSlot.versionCode) },
          )
        }
        isStockActive && openSlot == null -> {
          Os4DialogButton(
            text = stringResource(
              if (busyImporting) R.string.launcher_switch_action_importing
              else R.string.launcher_switch_action_import_open,
            ),
            modifier = Modifier.fillMaxWidth().testTag("launcher.switch.action.import_open"),
            role = primaryButtonRole,
            enabled = !busy,
            onClick = onImportOpen,
          )
        }
        environment.isOpenMiuiHomeActive -> {
          if (canUpgradeOpen && openSlot != null) {
            Os4DialogButton(
              text = stringResource(
                if (busySwitching) R.string.launcher_switch_action_switching
                else R.string.launcher_switch_action_upgrade_open,
                openTargetLabel ?: openSlot.versionCode.toString(),
              ),
              modifier = Modifier.fillMaxWidth().testTag("launcher.switch.action.upgrade_open"),
              role = primaryButtonRole,
              enabled = !busy,
              onClick = { onRequestSwitchToOpen(openTargetLabel ?: openSlot.versionCode.toString(), openSlot.versionCode) },
            )
          }
          if (canRestoreStock) {
            Os4DialogButton(
              text = stringResource(
                if (busySwitching) R.string.launcher_switch_action_switching
                else R.string.launcher_switch_action_to_stock,
              ),
              modifier = Modifier.fillMaxWidth().testTag("launcher.switch.action.to_stock"),
              role = if (canUpgradeOpen) GlassDialogButtonRole.Normal else primaryButtonRole,
              enabled = !busy,
              onClick = { onRequestSwitchToStock(stockTargetLabel, stockTargetVersionCode) },
            )
          } else if (environment.factoryIsOpenMiuiHome && stockSlot == null) {
            Os4DialogButton(
              text = stringResource(R.string.launcher_switch_action_import_stock),
              modifier = Modifier.fillMaxWidth().testTag("launcher.switch.action.import_stock"),
              role = primaryButtonRole,
              enabled = !busy,
              onClick = onImportStock,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun PackageManagementDisclosureCard(
  context: Context,
  environment: LauncherSwitchEnvironment,
  store: LauncherSwitchStoreSnapshot,
  expanded: Boolean,
  busy: Boolean,
  busyImporting: Boolean,
  onToggle: () -> Unit,
  onImportOpen: () -> Unit,
  onImportStock: () -> Unit,
  onClearOpen: () -> Unit,
  onClearStock: () -> Unit,
) {
  val totalCached = store.totalCachedBytes
  val headerSummary = if (totalCached > 0L) {
    stringResource(
      R.string.launcher_switch_packages_summary_cached,
      Formatter.formatShortFileSize(context, totalCached),
    )
  } else {
    stringResource(R.string.launcher_switch_packages_summary_empty)
  }
  val stockSlot = store.stockSlot
  val openSlot = store.openMiuiHomeSlot
  val isStockActive = environment.activeKind == LauncherEngineKind.STOCK_NATIVE ||
    environment.activeKind == LauncherEngineKind.STOCK_JAVA
  val factoryLabel = compactLauncherVersion(
    environment.factoryVersionName,
    openMiuiHome = environment.factoryIsOpenMiuiHome,
  ) ?: environment.factoryVersionName
    ?: environment.factoryVersionCode?.toString()
    ?: stringResource(R.string.status_unknown)
  val stockCachedLabel = stockSlot?.let {
    compactLauncherVersion(it.versionName, openMiuiHome = false) ?: it.versionName ?: it.versionCode.toString()
  }
  val currentStockLabel = compactLauncherVersion(environment.currentVersionName, openMiuiHome = false)
    ?: environment.currentVersionName
    ?: environment.currentVersionCode?.toString()
    ?: factoryLabel
  val stockSummary = when {
    stockSlot != null -> stringResource(
      R.string.launcher_switch_slot_stock_cached_summary,
      stockCachedLabel ?: stockSlot.versionCode.toString(),
      Formatter.formatShortFileSize(context, stockSlot.sizeBytes),
    )
    environment.factoryIsOpenMiuiHome -> stringResource(R.string.launcher_switch_slot_stock_overlay_missing)
    isStockActive && environment.currentIsUpdatedSystemApp -> stringResource(
      R.string.launcher_switch_slot_stock_auto_summary,
      currentStockLabel,
    )
    else -> stringResource(R.string.launcher_switch_slot_stock_factory_summary, factoryLabel)
  }
  val openSummary = when {
    openSlot != null -> stringResource(
      R.string.launcher_switch_slot_open_ready,
      compactOpenLabel(openSlot),
      Formatter.formatShortFileSize(context, openSlot.sizeBytes),
    )
    environment.isOpenMiuiHomeActive -> stringResource(
      R.string.launcher_switch_slot_open_current_uncached,
      environment.currentVersionCode?.let { code ->
        OpenMiuiHomeSupport.formatOpenMiuiHomeBuildLabel(
          environment.currentVersionName,
          code,
          environment.currentVcsRevision,
        )
      } ?: environment.currentVersionName ?: stringResource(R.string.status_unknown),
    )
    else -> stringResource(R.string.launcher_switch_slot_open_empty)
  }

  Card(Modifier.fillMaxWidth().os4ContentSize().testTag("launcher.switch.packages"), insideMargin = PaddingValues(0.dp)) {
    Os4DisclosureHeader(
      title = stringResource(R.string.launcher_switch_packages_title),
      summary = headerSummary,
      expanded = expanded,
      actionLabel = stringResource(R.string.launcher_switch_packages_title),
      stateLabel = stringResource(if (expanded) R.string.launcher_switch_action_active else R.string.launcher_switch_packages_title),
      onToggle = onToggle,
      modifier = Modifier.testTag("launcher.switch.packages.toggle"),
    )
    Os4DisclosureContent(expanded = expanded) {
      Os4InsetDivider(start = 16.dp)
      SlotDetailRow(
        icon = MiuixIcons.Symbol.Rocket.toCachedImageVector(),
        tint = Os4BadgePalette.Green,
        title = stringResource(R.string.launcher_switch_slot_open_title),
        summary = openSummary,
        active = environment.isOpenMiuiHomeActive,
        pills = openSlot?.let { slot ->
          {
            MetadataPill(
              label = stringResource(
                if (slot.isOfficialOpenMiuiHomeCert) R.string.launcher_switch_pill_official_cert
                else R.string.launcher_switch_pill_custom_cert,
              ),
              color = if (slot.isOfficialOpenMiuiHomeCert) desktopStatusColor(StatusTone.READY)
              else MiuixTheme.colorScheme.onSurfaceSecondary,
              compact = true,
            )
            MetadataPill(
              label = stringResource(R.string.launcher_switch_pill_version_code, slot.versionCode),
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
              compact = true,
            )
            slot.vcsRevision?.let { rev ->
              MetadataPill(
                label = rev,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                compact = true,
              )
            }
          }
        },
        actions = {
          if (openSlot == null) {
            Os4DialogButton(
              text = stringResource(
                if (busyImporting) R.string.launcher_switch_action_importing
                else R.string.launcher_switch_action_import_open,
              ),
              modifier = Modifier.fillMaxWidth().testTag("launcher.switch.action.import_open_manage"),
              enabled = !busy,
              onClick = onImportOpen,
            )
          } else {
            Os4DialogActions(
              actions = listOf(
                Os4DialogAction(
                  text = stringResource(
                    if (busyImporting) R.string.launcher_switch_action_importing
                    else R.string.launcher_switch_action_reimport_open,
                  ),
                  onClick = onImportOpen,
                  enabled = !busy,
                  tag = "launcher.switch.action.reimport_open",
                ),
                Os4DialogAction(
                  text = stringResource(R.string.launcher_switch_action_clear_cache),
                  onClick = onClearOpen,
                  enabled = !busy,
                  tag = "launcher.switch.action.clear_open",
                ),
              ),
            )
          }
        },
      )
      Os4InsetDivider(start = 16.dp)
      SlotDetailRow(
        icon = MiuixIcons.Symbol.HomeFill.toCachedImageVector(),
        tint = Os4BadgePalette.Blue,
        title = stringResource(R.string.launcher_switch_slot_stock_title),
        summary = stockSummary,
        active = isStockActive,
        pills = stockSlot?.let { slot ->
          {
            MetadataPill(
              label = stringResource(R.string.launcher_switch_pill_version_code, slot.versionCode),
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
              compact = true,
            )
          }
        },
        actions = {
          if (stockSlot != null) {
            Os4DialogActions(
              actions = listOf(
                Os4DialogAction(
                  text = stringResource(R.string.launcher_switch_action_reimport_stock),
                  onClick = onImportStock,
                  enabled = !busy,
                  tag = "launcher.switch.action.reimport_stock",
                ),
                Os4DialogAction(
                  text = stringResource(R.string.launcher_switch_action_clear_cache),
                  onClick = onClearStock,
                  enabled = !busy,
                  tag = "launcher.switch.action.clear_stock",
                ),
              ),
            )
          } else if (environment.factoryIsOpenMiuiHome) {
            Os4DialogButton(
              text = stringResource(R.string.launcher_switch_action_import_stock),
              modifier = Modifier.fillMaxWidth().testTag("launcher.switch.action.import_stock_manage"),
              enabled = !busy,
              onClick = onImportStock,
            )
          }
        },
      )
    }
  }
}

@Composable
private fun SlotDetailRow(
  icon: ImageVector,
  tint: Color,
  title: String,
  summary: String,
  active: Boolean,
  pills: (@Composable () -> Unit)?,
  actions: @Composable () -> Unit,
) {
  Column(
    Modifier.fillMaxWidth().padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Os4IconBadge(icon, tint)
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
          Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = title,
            modifier = Modifier.weight(1f, fill = false),
            style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.SemiBold,
          )
          if (active) {
            MetadataPill(
              label = stringResource(R.string.launcher_switch_action_active),
              color = desktopStatusColor(StatusTone.READY),
              compact = true,
            )
          }
        }
        Text(
          text = summary,
          style = MiuixTheme.textStyles.footnote1,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
      }
    }
    if (pills != null) {
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        pills()
      }
    }
    actions()
  }
}

private fun compactOpenLabel(slot: CachedLauncherSlot): String =
  OpenMiuiHomeSupport.formatOpenMiuiHomeBuildLabel(slot.versionName, slot.versionCode, slot.vcsRevision)

private fun progressPhaseLabel(context: Context, progress: LauncherSwitchProgress?): String = when (progress?.phase) {
  LauncherSwitchPhase.PREPARING -> context.getString(R.string.launcher_switch_phase_preparing)
  LauncherSwitchPhase.BACKING_UP_STOCK -> context.getString(R.string.launcher_switch_phase_backing_up)
  LauncherSwitchPhase.STREAMING -> context.getString(
    R.string.launcher_switch_phase_streaming,
    progress.percent ?: 0,
  )
  LauncherSwitchPhase.COMMITTING -> context.getString(R.string.launcher_switch_phase_committing)
  LauncherSwitchPhase.VERIFYING -> context.getString(R.string.launcher_switch_phase_verifying)
  null -> context.getString(R.string.launcher_switch_action_switching)
}

private fun rejectMessage(context: Context, reason: ApkArchiveRejectReason): String = context.getString(
  when (reason) {
    ApkArchiveRejectReason.STANDALONE_VARIANT -> R.string.launcher_switch_reject_standalone
    ApkArchiveRejectReason.WRONG_PACKAGE -> R.string.launcher_switch_reject_wrong_package
    ApkArchiveRejectReason.TEST_ONLY_UNSUPPORTED -> R.string.launcher_switch_reject_test_only
    ApkArchiveRejectReason.MIN_SDK_TOO_HIGH -> R.string.launcher_switch_reject_min_sdk
    ApkArchiveRejectReason.NOT_OPEN_MIUI_HOME -> R.string.launcher_switch_reject_not_open
    ApkArchiveRejectReason.NOT_TRUSTED_STOCK -> R.string.launcher_switch_reject_not_stock
    ApkArchiveRejectReason.TOO_LARGE -> R.string.launcher_switch_reject_too_large
    ApkArchiveRejectReason.HAS_SPLITS -> R.string.launcher_switch_reject_splits
    ApkArchiveRejectReason.INSUFFICIENT_STORAGE -> R.string.launcher_switch_reject_storage
    ApkArchiveRejectReason.UNREADABLE_OR_CORRUPT -> R.string.launcher_switch_reject_corrupt
  },
)

private fun failureMessage(context: Context, outcome: LauncherSwitchOutcome): String = when (outcome.failure) {
  LauncherSwitchFailure.SIGNATURE_MISMATCH -> context.getString(R.string.launcher_switch_err_signature)
  LauncherSwitchFailure.DOWNGRADE_REJECTED -> context.getString(R.string.launcher_switch_err_downgrade)
  LauncherSwitchFailure.USER_ACTION_REQUIRED -> context.getString(R.string.launcher_switch_err_user_action)
  LauncherSwitchFailure.TEST_ONLY -> context.getString(R.string.launcher_switch_err_test_only)
  LauncherSwitchFailure.STORAGE_INSUFFICIENT -> context.getString(R.string.launcher_switch_err_storage)
  LauncherSwitchFailure.SYSTEM_OVERLAY_BLOCKED -> context.getString(R.string.launcher_switch_err_overlay)
  LauncherSwitchFailure.SPLIT_APK_UNSUPPORTED -> context.getString(R.string.launcher_switch_err_splits)
  LauncherSwitchFailure.MULTI_USER_BLOCKED -> context.getString(R.string.launcher_switch_err_multi_user)
  LauncherSwitchFailure.BUSY -> context.getString(R.string.launcher_switch_err_busy)
  LauncherSwitchFailure.HASH_MISMATCH -> context.getString(R.string.launcher_switch_err_hash)
  LauncherSwitchFailure.FRAMEWORK_UNAVAILABLE -> context.getString(R.string.launcher_switch_err_framework)
  LauncherSwitchFailure.TIMEOUT -> context.getString(R.string.launcher_switch_err_timeout)
  LauncherSwitchFailure.UNKNOWN, null -> context.getString(
    R.string.launcher_switch_err_unknown,
    outcome.statusMessage ?: "status=${outcome.installerStatus}, legacy=${outcome.legacyStatus}",
  )
}
