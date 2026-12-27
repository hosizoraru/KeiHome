package os.kei.hyper.home.ui.main

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AiHdIconEnvironmentSnapshot
import os.kei.hyper.home.data.AiHdIconSupportState
import os.kei.hyper.home.ui.components.BlurredBar
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.components.KeiHomeTopAppBar as TopAppBar
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4ExplainedSwitchPreference
import os.kei.hyper.home.ui.components.Os4IconBadge
import os.kei.hyper.home.ui.components.Os4InfoPopup
import os.kei.hyper.home.ui.components.Os4InfoPresentation
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4NavigationRow
import os.kei.hyper.home.ui.components.Os4RefreshIconButton
import os.kei.hyper.home.ui.components.keiHomeTopBarScroll
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.os4ReadableAccent
import os.kei.hyper.home.ui.components.rememberKeiHomeBlurBackdrop
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.DisplayBrightness
import top.yukonga.miuix.kmp.icon.symbol.GridView
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.MyDevice
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Rocket
import top.yukonga.miuix.kmp.icon.symbol.UsageHelp
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

@OptIn(ExperimentalScrollBarApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun AiHdIconScreen(
  model: HomeViewModel,
  onBack: () -> Unit,
  onNavigate: (String) -> Unit,
) {
  val ui by model.aiHdIcon.state.collectAsStateWithLifecycle()
  val prefs by model.preferences.state.collectAsStateWithLifecycle()

  LaunchedEffect(model) {
    if (!ui.appsScanned || ui.snapshot == null) {
      model.aiHdIcon.refresh(includeApps = true, syncMirror = true)
    }
  }

  val backdrop = rememberKeiHomeBlurBackdrop()
  val scrollState = rememberScrollState()
  val behavior = MiuixScrollBehavior()
  val scrollable by remember(scrollState) {
    derivedStateOf { scrollState.canScrollForward || scrollState.canScrollBackward }
  }
  var actionHeight by remember { mutableIntStateOf(0) }
  val snapshot = ui.snapshot
  val showBackfillFab = snapshot?.isGenerationReady == true && ui.eligibleCount > 0
  val actionBottomPadding = if (showBackfillFab) {
    maxOf(100.dp, with(LocalDensity.current) { actionHeight.toDp() } + 24.dp)
  } else {
    24.dp
  }

  Scaffold(
    backdrop = backdrop,
    modifier = Modifier.testTag("ai-hd-icons.page"),
    topBar = {
      BlurredBar(backdrop, backdrop != null) {
        TopAppBar(
          title = stringResource(R.string.ai_hd_icon_title),
          scrollBehavior = behavior,
          expandable = true,
          color = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
          navigationIcon = {
            IconButton(onClick = onBack, modifier = Modifier.testTag("ai-hd-icons.back")) {
              Icon(
                rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward, defaultSize = 28.dp),
                stringResource(R.string.pack_back),
              )
            }
          },
          actions = {
            Os4InfoPopup(
              title = stringResource(R.string.ai_hd_icon_help_title),
              summary = stringResource(R.string.ai_hd_icon_help_body),
              presentation = Os4InfoPresentation.Sheet,
              modifier = Modifier.testTag("ai-hd-icons.help"),
              icon = MiuixIcons.Symbol.UsageHelp.toCachedImageVector(),
            )
            Os4RefreshIconButton(
              busy = ui.loading || ui.operating,
              onClick = { model.aiHdIcon.refresh(includeApps = true, syncMirror = true, clearMessages = true) },
              contentDescription = stringResource(R.string.refresh),
              modifier = Modifier.testTag("ai-hd-icons.refresh"),
            )
          },
        )
      }
    },
    floatingActionButton = {
      if (showBackfillFab) {
        PageActionFab(
          label = stringResource(R.string.ai_hd_icon_backfill_action, ui.eligibleCount),
          icon = MiuixIcons.Symbol.Rocket.toCachedImageVector(),
          onClick = { model.aiHdIcon.generateAllEligible() },
          enabled = !ui.operating && !ui.loading,
          busy = ui.operating,
          modifier = Modifier.testTag("ai-hd-icons.fab.backfill"),
          onHeightChanged = { actionHeight = it },
        )
      }
    },
  ) { insets ->
    val topPadding = insets.calculateTopPadding() + 4.dp
    val bottomPadding = insets.calculateBottomPadding() + actionBottomPadding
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
            .testTag("ai-hd-icons.scroll")
            .keiHomeTopBarScroll(behavior)
            .verticalScroll(scrollState, overscrollEffect = null)
            .padding(start = 16.dp, end = 16.dp, top = topPadding, bottom = bottomPadding),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          AiHdIconOverviewCard(
            ui = ui,
            progressFlow = model.aiHdIcon.progress,
          )

          AnimatedVisibility(visible = !ui.error.isNullOrBlank() || !ui.notice.isNullOrBlank()) {
            val isError = !ui.error.isNullOrBlank()
            val message = ui.error ?: ui.notice.orEmpty()
            val accent = if (isError) Os4BadgePalette.Pink else Os4BadgePalette.Success
            Card(
              Modifier
                .fillMaxWidth()
                .testTag(if (isError) "ai-hd-icons.error" else "ai-hd-icons.notice"),
              insideMargin = PaddingValues(16.dp),
            ) {
              Text(
                text = message,
                style = MiuixTheme.textStyles.body2,
                color = os4ReadableAccent(accent, LocalKeiHomeDarkTheme.current),
              )
            }
          }

          SmallTitle(
            text = stringResource(R.string.ai_hd_icon_section_system),
            modifier = Modifier.semantics { heading() },
          )
          Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            if (snapshot?.nativeFeatureSupported == true) {
              BasicComponent(
                title = stringResource(R.string.ai_hd_icon_unlock_title),
                summary = stringResource(R.string.ai_hd_icon_unlock_summary_native),
                modifier = Modifier.testTag("ai-hd-icons.unlock.native"),
                startAction = {
                  Os4IconBadge(
                    icon = MiuixIcons.Symbol.Ok.toCachedImageVector(),
                    tint = Os4BadgePalette.Success,
                  )
                },
              )
            } else {
              val unlockChecked = ui.remoteChoice.unlockSystemFeature
              val canToggle = ui.remoteAvailable &&
                !ui.savingUnlock &&
                (snapshot?.canUnlock == true || unlockChecked)
              val summaryText = when {
                snapshot != null && !snapshot.hasRuntimeAssets ->
                  stringResource(R.string.ai_hd_icon_unlock_summary_unavailable)
                else -> stringResource(R.string.ai_hd_icon_unlock_summary)
              }
              Os4ExplainedSwitchPreference(
                title = stringResource(R.string.ai_hd_icon_unlock_title),
                summary = summaryText,
                explanation = stringResource(R.string.ai_hd_icon_unlock_explanation),
                checked = unlockChecked,
                onCheckedChange = { model.aiHdIcon.setUnlockSystemFeature(it) },
                tag = "ai-hd-icons.unlock.switch",
                enabled = canToggle,
              )
            }
          }

          SmallTitle(
            text = stringResource(R.string.ai_hd_icon_section_packs),
            modifier = Modifier.semantics { heading() },
          )
          Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            val fallbackEnabled = snapshot?.hasRuntimeAssets == true ||
              ui.generatedCount > 0 ||
              prefs.aiHdIconUseForFallback
            Os4ExplainedSwitchPreference(
              title = stringResource(R.string.ai_hd_icon_fallback_title),
              summary = stringResource(R.string.ai_hd_icon_fallback_summary),
              explanation = stringResource(R.string.ai_hd_icon_fallback_explanation),
              checked = prefs.aiHdIconUseForFallback,
              onCheckedChange = { model.aiHdIcon.setUseForFallback(it) },
              tag = "ai-hd-icons.fallback.switch",
              enabled = fallbackEnabled,
            )
            Os4InsetDivider(start = 16.dp)
            val packEnhanceEnabled = snapshot?.isGenerationReady == true || prefs.aiHdIconEnhanceThirdPartyPack
            val packEnhanceSummary = when (snapshot?.supportState) {
              AiHdIconSupportState.UNSUPPORTED_MISSING_ASSETS,
              AiHdIconSupportState.UNSUPPORTED_MISSING_FRAMEWORK,
              -> stringResource(R.string.ai_hd_icon_pack_enhance_summary_unavailable)
              AiHdIconSupportState.UNLOCKABLE ->
                stringResource(R.string.ai_hd_icon_pack_enhance_summary_need_unlock)
              AiHdIconSupportState.BLOCKED_BY_STATUS_FLAG ->
                stringResource(R.string.ai_hd_icon_state_blocked_summary)
              AiHdIconSupportState.NATIVE_ENABLED,
              AiHdIconSupportState.UNLOCKED_BY_KEIHOME,
              null,
              -> stringResource(R.string.ai_hd_icon_pack_enhance_summary)
            }
            Os4ExplainedSwitchPreference(
              title = stringResource(R.string.ai_hd_icon_pack_enhance_title),
              summary = packEnhanceSummary,
              explanation = stringResource(R.string.ai_hd_icon_pack_enhance_explanation),
              checked = prefs.aiHdIconEnhanceThirdPartyPack,
              onCheckedChange = { model.aiHdIcon.setEnhanceThirdPartyPack(it) },
              tag = "ai-hd-icons.pack-enhance.switch",
              enabled = packEnhanceEnabled,
            )
          }

          SmallTitle(
            text = stringResource(R.string.ai_hd_icon_section_manage),
            modifier = Modifier.semantics { heading() },
          )
          Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            val showEligible = snapshot?.isGenerationReady == true || snapshot?.canUnlock == true
            val appsBadge = when {
              showEligible && ui.eligibleCount > 0 -> stringResource(R.string.ai_hd_icon_apps_badge_eligible, ui.eligibleCount)
              ui.generatedCount > 0 -> stringResource(R.string.ai_hd_icon_apps_badge_generated, ui.generatedCount)
              else -> null
            }
            val appsBadgeTint = if (showEligible && ui.eligibleCount > 0) Os4BadgePalette.Blue else Os4BadgePalette.Success
            Os4NavigationRow(
              title = stringResource(R.string.ai_hd_icon_apps_title),
              summary = stringResource(R.string.ai_hd_icon_apps_summary),
              icon = MiuixIcons.Symbol.GridView.toCachedImageVector(),
              tint = Os4BadgePalette.Blue,
              badgeText = appsBadge,
              badgeTint = appsBadgeTint,
              modifier = Modifier.testTag("ai-hd-icons.nav.apps"),
              onClick = { onNavigate("ai-hd-icons/apps") },
            )
            Os4InsetDivider()
            Os4NavigationRow(
              title = stringResource(R.string.ai_hd_icon_diagnostics_title),
              summary = stringResource(R.string.ai_hd_icon_diagnostics_summary),
              icon = MiuixIcons.Symbol.MyDevice.toCachedImageVector(),
              tint = Os4BadgePalette.Teal,
              modifier = Modifier.testTag("ai-hd-icons.nav.diagnostics"),
              onClick = { onNavigate("ai-hd-icons/diagnostics") },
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
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiHdIconOverviewCard(
  ui: AiHdIconUiState,
  progressFlow: kotlinx.coroutines.flow.StateFlow<os.kei.hyper.home.status.AiHdIconBatchProgress?>,
) {
  val dark = LocalKeiHomeDarkTheme.current
  val snapshot = ui.snapshot
  val (accent, title, summary) = resolveOverviewPresentation(snapshot, ui.loading)
  val readableAccent = os4ReadableAccent(accent, dark)
  val cardTint = readableAccent.copy(alpha = if (dark) 0.16f else 0.08f)

  Card(
    Modifier
      .fillMaxWidth()
      .os4ContentSize()
      .testTag("ai-hd-icons.overview"),
    insideMargin = PaddingValues(0.dp),
  ) {
    CompositionLocalProvider(LocalOnTintedSurface provides true) {
      Column(
        Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(16.dp))
          .background(cardTint)
          .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Row(
          Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Os4IconBadge(
            icon = when (snapshot?.supportState) {
              AiHdIconSupportState.NATIVE_ENABLED,
              AiHdIconSupportState.UNLOCKED_BY_KEIHOME,
              -> MiuixIcons.Symbol.DisplayBrightness.toCachedImageVector()
              AiHdIconSupportState.UNLOCKABLE -> MiuixIcons.Symbol.Rocket.toCachedImageVector()
              else -> MiuixIcons.Symbol.Info.toCachedImageVector()
            },
            tint = accent,
          )
          Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
              text = title,
              style = MiuixTheme.textStyles.title4,
              fontWeight = FontWeight.SemiBold,
              color = MiuixTheme.colorScheme.onSurface,
            )
            Text(
              text = summary,
              style = MiuixTheme.textStyles.body2,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
          }
        }

        if (snapshot != null) {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            when {
              snapshot.taiyiAsset != null -> {
                MetadataPill(stringResource(R.string.ai_hd_icon_pill_taiyi), Os4BadgePalette.Success)
                MetadataPill(snapshot.taiyiAsset.configName, MiuixTheme.colorScheme.onSurfaceSecondary)
              }
              snapshot.legacyFallback != null -> {
                MetadataPill(stringResource(R.string.ai_hd_icon_pill_legacy), Os4BadgePalette.Teal)
              }
              else -> {
                MetadataPill(stringResource(R.string.ai_hd_icon_pill_no_model), Os4BadgePalette.Warning)
              }
            }
            if (ui.generatedCount > 0 || snapshot.isGenerationReady) {
              MetadataPill(
                stringResource(R.string.ai_hd_icon_pill_generated, ui.generatedCount),
                Os4BadgePalette.Blue,
              )
            }
            if ((snapshot.isGenerationReady || snapshot.canUnlock) && ui.eligibleCount > 0) {
              MetadataPill(
                stringResource(R.string.ai_hd_icon_pill_eligible, ui.eligibleCount),
                Os4BadgePalette.Purple,
              )
            }
          }
        }

        if (ui.operating) {
          AiHdBatchProgressSection(progressFlow)
        }
      }
    }
  }
}

@Composable
private fun AiHdBatchProgressSection(
  progressFlow: kotlinx.coroutines.flow.StateFlow<os.kei.hyper.home.status.AiHdIconBatchProgress?>,
) {
  val active by progressFlow.collectAsStateWithLifecycle()
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (active != null && active!!.total > 0) {
      val current = active!!
      val fraction = (current.completed.toFloat() / current.total.toFloat()).coerceIn(0f, 1f)
      LinearProgressIndicator(progress = fraction, modifier = Modifier.fillMaxWidth())
      val label = if (!current.currentPackage.isNullOrBlank()) {
        stringResource(
          R.string.ai_hd_icon_backfill_running_pkg,
          current.completed,
          current.total,
          current.currentPackage,
        )
      } else {
        stringResource(R.string.ai_hd_icon_backfill_running, current.completed, current.total)
      }
      Text(
        text = label,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
    } else {
      LinearProgressIndicator(Modifier.fillMaxWidth())
    }
  }
}

@Composable
private fun resolveOverviewPresentation(
  snapshot: AiHdIconEnvironmentSnapshot?,
  loading: Boolean,
): Triple<Color, String, String> = when {
  snapshot == null && loading -> Triple(
    Os4BadgePalette.Blue,
    stringResource(R.string.ai_hd_icon_state_probing),
    stringResource(R.string.ai_hd_icon_entry_summary),
  )
  snapshot == null -> Triple(
    Os4BadgePalette.Warning,
    stringResource(R.string.ai_hd_icon_state_no_bridge),
    stringResource(R.string.ai_hd_icon_state_no_bridge_summary),
  )
  else -> when (snapshot.supportState) {
    AiHdIconSupportState.NATIVE_ENABLED -> Triple(
      Os4BadgePalette.Success,
      stringResource(R.string.ai_hd_icon_state_native),
      stringResource(R.string.ai_hd_icon_state_native_summary),
    )
    AiHdIconSupportState.UNLOCKED_BY_KEIHOME -> Triple(
      Os4BadgePalette.Success,
      stringResource(R.string.ai_hd_icon_state_unlocked),
      stringResource(R.string.ai_hd_icon_state_unlocked_summary),
    )
    AiHdIconSupportState.UNLOCKABLE -> Triple(
      Os4BadgePalette.Blue,
      stringResource(R.string.ai_hd_icon_state_unlockable),
      stringResource(R.string.ai_hd_icon_state_unlockable_summary),
    )
    AiHdIconSupportState.BLOCKED_BY_STATUS_FLAG -> Triple(
      Os4BadgePalette.Warning,
      stringResource(R.string.ai_hd_icon_state_blocked),
      stringResource(R.string.ai_hd_icon_state_blocked_summary),
    )
    AiHdIconSupportState.UNSUPPORTED_MISSING_ASSETS -> Triple(
      Os4BadgePalette.Warning,
      stringResource(R.string.ai_hd_icon_state_missing_assets),
      stringResource(R.string.ai_hd_icon_state_missing_assets_summary),
    )
    AiHdIconSupportState.UNSUPPORTED_MISSING_FRAMEWORK -> Triple(
      Os4BadgePalette.Warning,
      stringResource(R.string.ai_hd_icon_state_missing_framework),
      stringResource(R.string.ai_hd_icon_state_missing_framework_summary),
    )
  }
}
