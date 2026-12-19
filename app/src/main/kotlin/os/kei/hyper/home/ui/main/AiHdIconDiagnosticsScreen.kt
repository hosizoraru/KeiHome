package os.kei.hyper.home.ui.main

import android.content.ClipData
import android.content.ClipboardManager
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AiHdIconEnvironmentSnapshot
import os.kei.hyper.home.data.AiHdIconOemRules
import os.kei.hyper.home.ui.components.BlurredBar
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.components.KeiHomeTopAppBar as TopAppBar
import os.kei.hyper.home.ui.components.Os4ActionDialog
import os.kei.hyper.home.ui.components.Os4CopyIconButton
import os.kei.hyper.home.ui.components.Os4DialogAction
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4RefreshIconButton
import os.kei.hyper.home.ui.components.keiHomeTopBarScroll
import os.kei.hyper.home.ui.components.rememberKeiHomeBlurBackdrop
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

@OptIn(ExperimentalScrollBarApi::class)
@Composable
internal fun AiHdIconDiagnosticsScreen(
  model: HomeViewModel,
  onBack: () -> Unit,
) {
  val context = LocalContext.current
  val ui by model.aiHdIcon.state.collectAsStateWithLifecycle()
  val snapshot = ui.snapshot

  LaunchedEffect(model) {
    if (snapshot == null) {
      model.aiHdIcon.refresh(includeApps = false, syncMirror = false)
    }
  }

  var showClearSystemDialog by remember { mutableStateOf(false) }
  var showClearPackCacheDialog by remember { mutableStateOf(false) }
  val copyTitle = stringResource(R.string.ai_hd_icon_diagnostics_title)

  val backdrop = rememberKeiHomeBlurBackdrop()
  val scrollState = rememberScrollState()
  val behavior = MiuixScrollBehavior()
  val scrollable by remember(scrollState) {
    derivedStateOf { scrollState.canScrollForward || scrollState.canScrollBackward }
  }

  Scaffold(
    backdrop = backdrop,
    modifier = Modifier.testTag("ai-hd-icons.diag.page"),
    topBar = {
      BlurredBar(backdrop, backdrop != null) {
        TopAppBar(
          title = stringResource(R.string.ai_hd_icon_diagnostics_title),
          scrollBehavior = behavior,
          expandable = false,
          color = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
          navigationIcon = {
            IconButton(onClick = onBack, modifier = Modifier.testTag("ai-hd-icons.diag.back")) {
              Icon(
                rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward, defaultSize = 28.dp),
                stringResource(R.string.pack_back),
              )
            }
          },
          actions = {
            Os4RefreshIconButton(
              busy = ui.loading || ui.operating,
              onClick = { model.aiHdIcon.refresh(includeApps = true, syncMirror = true, clearMessages = true) },
              contentDescription = stringResource(R.string.refresh),
              modifier = Modifier.testTag("ai-hd-icons.diag.refresh"),
            )
            Os4CopyIconButton(
              onClick = {
                val report = formatAiHdIconDiagnosticReport(snapshot, ui)
                context.getSystemService(ClipboardManager::class.java)
                  .setPrimaryClip(ClipData.newPlainText(copyTitle, report))
              },
              contentDescription = stringResource(R.string.ai_hd_icon_diag_copy),
              modifier = Modifier.testTag("ai-hd-icons.diag.copy"),
            )
          },
        )
      }
    },
  ) { insets ->
    val topPadding = insets.calculateTopPadding() + 4.dp
    val bottomPadding = insets.calculateBottomPadding() + 24.dp
    val yes = stringResource(R.string.ai_hd_icon_diag_yes)
    val no = stringResource(R.string.ai_hd_icon_diag_no)
    val on = stringResource(R.string.ai_hd_icon_diag_on)
    val off = stringResource(R.string.ai_hd_icon_diag_off)
    val none = stringResource(R.string.ai_hd_icon_diag_none)

    Box(Modifier.fillMaxSize()) {
      Box(
        Modifier
          .fillMaxSize()
          .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier),
        contentAlignment = Alignment.TopCenter,
      ) {
        Column(
          Modifier
            .widthIn(max = 840.dp)
            .fillMaxSize()
            .testTag("ai-hd-icons.diag.scroll")
            .keiHomeTopBarScroll(behavior)
            .verticalScroll(scrollState, overscrollEffect = null)
            .padding(start = 16.dp, end = 16.dp, top = topPadding, bottom = bottomPadding),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          SmallTitle(
            text = stringResource(R.string.ai_hd_icon_diag_section_gate),
            modifier = Modifier.semantics { heading() },
          )
          Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            DiagRow(
              label = stringResource(R.string.ai_hd_icon_diag_native_flag),
              value = snapshot?.let { if (it.nativeFeatureSupported) on else off } ?: "\u2014",
            )
            Os4InsetDivider(start = 16.dp)
            DiagRow(
              label = stringResource(R.string.ai_hd_icon_diag_module_unlock),
              value = if (ui.remoteChoice.unlockSystemFeature) on else off,
            )
            Os4InsetDivider(start = 16.dp)
            DiagRow(
              label = stringResource(R.string.ai_hd_icon_diag_effective),
              value = snapshot?.let { if (it.effectiveSupported) on else off } ?: "\u2014",
            )
            Os4InsetDivider(start = 16.dp)
            DiagRow(
              label = stringResource(R.string.ai_hd_icon_diag_status_prop),
              value = snapshot?.let { "0x${it.statusPropRaw.toString(16)}" } ?: "\u2014",
              monospace = true,
            )
            Os4InsetDivider(start = 16.dp)
            DiagRow(
              label = stringResource(R.string.ai_hd_icon_diag_framework),
              value = snapshot?.let { if (it.frameworkAvailable) yes else no } ?: "\u2014",
            )
            Os4InsetDivider(start = 16.dp)
            DiagRow(
              label = stringResource(R.string.ai_hd_icon_diag_service),
              value = snapshot?.let { if (it.serviceAvailable) yes else no } ?: "\u2014",
            )
            Os4InsetDivider(start = 16.dp)
            DiagRow(
              label = stringResource(R.string.ai_hd_icon_diag_exclusions),
              value = when {
                snapshot == null -> "\u2014"
                snapshot.exclusionsProbed -> stringResource(
                  R.string.ai_hd_icon_diag_exclusions_probed,
                  AiHdIconOemRules.HARDCODED_BLACKLIST.size,
                  snapshot.cloudBlacklist.size,
                  snapshot.secretBlacklist.size,
                )
                else -> stringResource(
                  R.string.ai_hd_icon_diag_exclusions_builtin_only,
                  AiHdIconOemRules.HARDCODED_BLACKLIST.size,
                )
              },
            )
          }

          SmallTitle(
            text = stringResource(R.string.ai_hd_icon_diag_section_assets),
            modifier = Modifier.semantics { heading() },
          )
          Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            val taiyi = snapshot?.taiyiAsset
            DiagRow(
              label = stringResource(R.string.ai_hd_icon_diag_taiyi_config),
              value = taiyi?.configName ?: none,
              monospace = taiyi != null,
            )
            if (taiyi != null) {
              Os4InsetDivider(start = 16.dp)
              DiagRow(
                label = stringResource(R.string.ai_hd_icon_diag_taiyi_parent),
                value = taiyi.parentRuntime ?: none,
                monospace = taiyi.parentRuntime != null,
              )
              Os4InsetDivider(start = 16.dp)
              DiagRow(
                label = stringResource(R.string.ai_hd_icon_diag_taiyi_plugin),
                value = "${taiyi.pluginId} v${taiyi.pluginVersion}",
                monospace = true,
              )
              Os4InsetDivider(start = 16.dp)
              DiagRow(
                label = stringResource(R.string.ai_hd_icon_diag_taiyi_model),
                value = "${taiyi.modelId} v${taiyi.modelVersion} (${Formatter.formatShortFileSize(context, taiyi.modelBytes)})",
                monospace = true,
              )
            }
            Os4InsetDivider(start = 16.dp)
            val legacy = snapshot?.legacyFallback
            DiagRow(
              label = stringResource(R.string.ai_hd_icon_diag_legacy_vendor),
              value = if (legacy != null) {
                "$yes (${Formatter.formatShortFileSize(context, legacy.modelBytes)})"
              } else none,
            )
          }

          SmallTitle(
            text = stringResource(R.string.ai_hd_icon_diag_section_storage),
            modifier = Modifier.semantics { heading() },
          )
          Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            val sysCount = snapshot?.generatedEntries?.size ?: 0
            val sysBytes = snapshot?.totalGeneratedBytes ?: 0L
            BasicComponent(
              title = stringResource(R.string.ai_hd_icon_diag_system_dir),
              summary = stringResource(
                R.string.ai_hd_icon_diag_system_dir_summary,
                sysCount,
                Formatter.formatShortFileSize(context, sysBytes),
              ),
              enabled = sysCount > 0 && !ui.operating,
              onClick = { showClearSystemDialog = true },
              modifier = Modifier.testTag("ai-hd-icons.diag.clear-system"),
            )
            Os4InsetDivider(start = 16.dp)
            BasicComponent(
              title = stringResource(R.string.ai_hd_icon_diag_pack_cache),
              summary = stringResource(
                R.string.ai_hd_icon_diag_pack_cache_summary,
                ui.packUpscaleCacheCount,
                Formatter.formatShortFileSize(context, ui.packUpscaleCacheBytes),
              ),
              enabled = ui.packUpscaleCacheCount > 0 && !ui.operating,
              onClick = { showClearPackCacheDialog = true },
              modifier = Modifier.testTag("ai-hd-icons.diag.clear-pack-cache"),
            )
          }
        }
      }
      if (scrollable) {
        VerticalScrollBar(
          adapter = rememberScrollBarAdapter(scrollState),
          modifier = Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight(),
          trackPadding = PaddingValues(top = topPadding, bottom = bottomPadding),
          topAppBarScrollBehavior = behavior,
        )
      }
    }

    val sysCount = snapshot?.generatedEntries?.size ?: 0
    Os4ActionDialog(
      show = showClearSystemDialog,
      onDismissRequest = { showClearSystemDialog = false },
      title = stringResource(R.string.ai_hd_icon_diag_clear_system_title),
      summary = stringResource(R.string.ai_hd_icon_diag_clear_system_message, sysCount),
      icon = MiuixIcons.Symbol.Delete.toCachedImageVector(),
      actions = listOf(
        Os4DialogAction(
          text = stringResource(R.string.storage_cancel),
          onClick = { showClearSystemDialog = false },
        ),
        Os4DialogAction(
          text = stringResource(R.string.ai_hd_icon_diag_clear_system),
          role = GlassDialogButtonRole.Destructive,
          onClick = {
            showClearSystemDialog = false
            model.aiHdIcon.deleteApps(emptyList(), clearAll = true)
          },
        ),
      ),
    )

    Os4ActionDialog(
      show = showClearPackCacheDialog,
      onDismissRequest = { showClearPackCacheDialog = false },
      title = stringResource(R.string.ai_hd_icon_diag_clear_pack_cache_title),
      summary = stringResource(
        R.string.ai_hd_icon_diag_clear_pack_cache_message,
        ui.packUpscaleCacheCount,
        Formatter.formatShortFileSize(context, ui.packUpscaleCacheBytes),
      ),
      icon = MiuixIcons.Symbol.Delete.toCachedImageVector(),
      actions = listOf(
        Os4DialogAction(
          text = stringResource(R.string.storage_cancel),
          onClick = { showClearPackCacheDialog = false },
        ),
        Os4DialogAction(
          text = stringResource(R.string.ai_hd_icon_diag_clear_pack_cache),
          role = GlassDialogButtonRole.Destructive,
          onClick = {
            showClearPackCacheDialog = false
            model.aiHdIcon.clearPackUpscaleCache()
          },
        ),
      ),
    )
  }
}

@Composable
private fun DiagRow(
  label: String,
  value: String,
  monospace: Boolean = false,
) {
  if (monospace && value.length > 14) {
    Column(
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 13.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text(
        text = label,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
      Text(
        text = value,
        style = MiuixTheme.textStyles.body2,
        fontWeight = FontWeight.Medium,
        fontFamily = FontFamily.Monospace,
      )
    }
  } else {
    Row(
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 13.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = label,
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
        modifier = Modifier.weight(1f),
      )
      Text(
        text = value,
        style = MiuixTheme.textStyles.body2,
        fontWeight = FontWeight.Medium,
        fontFamily = if (monospace) FontFamily.Monospace else null,
        textAlign = TextAlign.End,
        softWrap = false,
      )
    }
  }
}

private fun formatAiHdIconDiagnosticReport(
  snapshot: AiHdIconEnvironmentSnapshot?,
  ui: AiHdIconUiState,
): String = buildString {
  appendLine("KeiHome AI HD Icons Diagnostic")
  if (snapshot == null) {
    appendLine("status=system_server_unavailable")
    return@buildString
  }
  appendLine("supportState=${snapshot.supportState}")
  appendLine("nativeFeatureSupported=${snapshot.nativeFeatureSupported}")
  appendLine("unlockRequested=${snapshot.unlockRequested}")
  appendLine("effectiveSupported=${snapshot.effectiveSupported}")
  appendLine("statusPropRaw=0x${snapshot.statusPropRaw.toString(16)}")
  appendLine("frameworkAvailable=${snapshot.frameworkAvailable}")
  appendLine("serviceAvailable=${snapshot.serviceAvailable}")
  appendLine(
    "exclusionsProbed=${snapshot.exclusionsProbed} " +
      "builtin=${AiHdIconOemRules.HARDCODED_BLACKLIST.size} " +
      "cloud=${snapshot.cloudBlacklist.size} " +
      "secret=${snapshot.secretBlacklist.size}",
  )
  if (snapshot.cloudBlacklist.isNotEmpty()) {
    appendLine("cloudBlacklistSample=${snapshot.cloudBlacklist.take(20).joinToString(",")}")
  }
  if (snapshot.secretBlacklist.isNotEmpty()) {
    appendLine("secretBlacklistSample=${snapshot.secretBlacklist.take(20).joinToString(",")}")
  }
  snapshot.taiyiAsset?.let { t ->
    appendLine("taiyi.config=${t.configName} (${t.configFile})")
    appendLine("taiyi.parent=${t.parentRuntime}")
    appendLine("taiyi.plugin=${t.pluginId}@v${t.pluginVersion} (${t.pluginFile})")
    appendLine("taiyi.model=${t.modelId}@v${t.modelVersion} bytes=${t.modelBytes} (${t.modelFile})")
  } ?: appendLine("taiyi=none")
  snapshot.legacyFallback?.let { l ->
    appendLine("legacy.lib=${l.libPath}")
    appendLine("legacy.model=${l.modelPath} bytes=${l.modelBytes}")
  } ?: appendLine("legacy=none")
  appendLine("systemGeneratedCount=${snapshot.generatedEntries.size} bytes=${snapshot.totalGeneratedBytes}")
  appendLine("eligibleApps=${ui.eligibleCount}")
  appendLine("packUpscaleCacheCount=${ui.packUpscaleCacheCount} bytes=${ui.packUpscaleCacheBytes}")
}
