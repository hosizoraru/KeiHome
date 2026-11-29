package os.kei.hyper.home.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import os.kei.hyper.home.R
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.nativeLauncherIconNames
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4NavigationRow
import os.kei.hyper.home.ui.components.os4Clickable
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.icon.MiuixIcons
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.icon.symbol.Layers
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class FallbackPipelineStep(
  val id: String,
  val chipLabel: String,
  val title: String,
  val summary: String,
  val accent: Color,
)

@Composable
internal fun IconFallbackSettingsEntry(onOpen: (String) -> Unit) {
  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
    Os4NavigationRow(
      title = stringResource(R.string.icon_fallback_title),
      summary = stringResource(R.string.icon_fallback_entry_summary),
      icon = MiuixIcons.Symbol.Layers.toCachedImageVector(),
      tint = Os4BadgePalette.Pink,
      modifier = Modifier.testTag("icon-fallback.entry"),
      onClick = { onOpen("fallback-settings") },
    )
  }
}

@Composable
internal fun compactFallbackBadge(style: SystemIconFallback): String = when (style) {
  SystemIconFallback.DEFAULT -> stringResource(R.string.system_fallback_default)
  SystemIconFallback.CLASSIC -> stringResource(R.string.system_fallback_classic)
  SystemIconFallback.BOUNDLESS -> stringResource(R.string.system_fallback_boundless)
  else -> stringResource(R.string.icon_fallback_chip_perfect, requireNotNull(style.perfectStyle))
}

@Composable
internal fun IconFallbackOrderCard(model: HomeViewModel, expandedInline: Boolean = false) {
  val preferences by model.preferences.state.collectAsStateWithLifecycle()
  val runtime by model.runtime.collectAsStateWithLifecycle()
  val packs by model.iconPacks.collectAsStateWithLifecycle()
  val source by model.browserSource.collectAsStateWithLifecycle()
  val apps by model.apps.collectAsStateWithLifecycle()
  val updateNeeded by model.iconPackUpdateNeeded.collectAsStateWithLifecycle()
  val currentFingerprint by model.currentPackBuildFingerprint.collectAsStateWithLifecycle()
  val theme = runtime.report?.iconTheme
  val pack = model.currentFallbackSource(theme, packs, preferences.colorOsComponents)
  val colorOs = pack?.colorOsProfile != null || preferences.colorOsForOtherPacks
  val supplemental = pack?.colorOsProfile == null && preferences.colorOsForOtherPacks
  val fallback = preferences.systemIconFallback
  val scheme = MiuixTheme.colorScheme
  val steps = buildList {
    add(FallbackPipelineStep(
      id = "primary",
      chipLabel = stringResource(R.string.icon_fallback_primary),
      title = stringResource(R.string.icon_fallback_primary),
      summary = pack?.displayName ?: theme?.title ?: stringResource(R.string.icon_fallback_primary_summary),
      accent = scheme.primary,
    ))
    if (supplemental) {
      add(FallbackPipelineStep(
        id = "coloros-artwork",
        chipLabel = stringResource(R.string.icon_fallback_chip_coloros_art),
        title = stringResource(R.string.icon_fallback_coloros_artwork),
        summary = stringResource(R.string.icon_fallback_coloros_artwork_summary),
        accent = Os4BadgePalette.Orange,
      ))
    }
    add(FallbackPipelineStep(
      id = if (fallback.isPerfect) "perfect" else "system",
      chipLabel = if (fallback.isPerfect) stringResource(
        R.string.icon_fallback_chip_perfect, requireNotNull(fallback.perfectStyle),
      ) else stringResource(R.string.icon_fallback_chip_system, systemFallbackName(fallback)),
      title = if (fallback.isPerfect) systemFallbackName(fallback) else
        stringResource(R.string.icon_fallback_system_source, systemFallbackName(fallback)),
      summary = stringResource(if (fallback.isPerfect) R.string.icon_fallback_completion_summary
        else R.string.icon_fallback_system_summary),
      accent = if (fallback.isPerfect) Os4BadgePalette.Pink else Os4BadgePalette.Blue,
    ))
    if (colorOs) {
      add(FallbackPipelineStep(
        id = "coloros-generic",
        chipLabel = stringResource(R.string.icon_fallback_chip_coloros_gen),
        title = stringResource(R.string.icon_fallback_coloros_generic),
        summary = stringResource(R.string.icon_fallback_coloros_generic_summary),
        accent = Os4BadgePalette.Orange,
      ))
    }
    add(FallbackPipelineStep(
      id = "original",
      chipLabel = stringResource(R.string.icon_fallback_original),
      title = stringResource(R.string.icon_fallback_original),
      summary = stringResource(R.string.icon_fallback_original_summary),
      accent = scheme.onSurfaceSecondary,
    ))
  }

  val applied = source?.systemFallback
  val pending = pendingNativeApplication(
    state = packs,
    activeId = theme?.localId,
    fallback = fallback,
    expectedBaseSourceId = pack?.id,
    expectedFingerprint = currentFingerprint,
  )
  val activeTitle = pack?.displayName ?: theme?.title ?: stringResource(R.string.icon_fallback_no_active_pack)
  var showOrderDetails by rememberSaveable { mutableStateOf(false) }

  Card(
    Modifier.fillMaxWidth().os4ContentSize().testTag("icon-fallback.order"),
    insideMargin = PaddingValues(16.dp),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            activeTitle,
            style = MiuixTheme.textStyles.title4,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            if (applied != null) {
              val completion = applied.style.isPerfect
              MetadataPill(
                stringResource(
                  if (completion) R.string.perfect_completion_applied
                  else R.string.system_fallback_applied,
                  if (completion) requireNotNull(applied.style.perfectStyle)
                  else systemFallbackName(applied.style),
                  applied.names.size,
                ),
                if (completion) Os4BadgePalette.Pink else Os4BadgePalette.Blue,
              )
            }
            source?.generation?.colorOsPackages?.size?.let { count ->
              if (count > 0) MetadataPill(
                stringResource(R.string.coloros_fallback_applied, count),
                Os4BadgePalette.Orange,
              )
            }
            if (pending != null) {
              MetadataPill(stringResource(R.string.pack_pending_apply), scheme.primary)
            } else if (updateNeeded) {
              val description = stringResource(R.string.pack_update_available)
              MetadataPill(
                stringResource(R.string.pack_update_available_short),
                scheme.primary,
                Modifier.semantics { contentDescription = description },
              )
            }
          }
        }
        if (applied != null && source != null) {
          val current = source!!
          val matchedNames = apps.capabilities.orEmpty()
            .filter { it.hasLauncher }
            .mapNotNull { cap ->
              nativeLauncherIconNames(IconPackComponent(cap.packageName, cap.componentName))
                .firstOrNull { it in applied.names }
            }
            .distinct()
            .take(2)
            .ifEmpty { applied.names.sorted().take(2) }
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            matchedNames.mapNotNull(current.entries::get).distinctBy { it.key }.forEach {
              AppliedPackThumbnail(
                current, it, model.currentPreviews,
                runtime.report?.iconTheme, apps.previewGeneration,
              )
            }
          }
        }
      }

      Os4InsetDivider(start = 0.dp, end = 0.dp)

      if (expandedInline) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            stringResource(R.string.icon_fallback_order_title),
            style = MiuixTheme.textStyles.footnote1,
            fontWeight = FontWeight.SemiBold,
            color = scheme.onSurfaceSecondary,
          )
          FallbackVerticalSteps(steps)
        }
      } else {
        Column(
          Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .os4Clickable(cornerRadius = 12.dp) { showOrderDetails = true }
            .padding(vertical = 2.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              stringResource(R.string.icon_fallback_order_title),
              style = MiuixTheme.textStyles.footnote1,
              fontWeight = FontWeight.Medium,
              color = scheme.onSurfaceSecondary,
            )
            Text(
              "${stringResource(R.string.icon_fallback_order_details)} ›",
              style = MiuixTheme.textStyles.footnote2,
              fontWeight = FontWeight.Medium,
              color = scheme.primary,
            )
          }
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            val darkTheme = os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme.current
            steps.forEachIndexed { index, step ->
              key(step.id) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                  Row(
                    Modifier.squircleBackground(step.accent.copy(alpha = if (darkTheme) 0.16f else 0.10f), 9.dp)
                      .then(
                        if (darkTheme) Modifier
                        else Modifier.squircleBorder(0.5.dp, step.accent.copy(alpha = 0.22f), 9.dp),
                      )
                      .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                  ) {
                    Text(
                      "${index + 1}",
                      style = MiuixTheme.textStyles.footnote2,
                      fontWeight = FontWeight.Bold,
                      color = step.accent,
                    )
                    Text(
                      step.chipLabel,
                      style = MiuixTheme.textStyles.footnote2,
                      fontWeight = FontWeight.Medium,
                      color = step.accent,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                  if (index < steps.lastIndex) {
                    Text(
                      "›",
                      style = MiuixTheme.textStyles.footnote1,
                      color = scheme.onSurfaceSecondary.copy(alpha = if (darkTheme) 0.65f else 0.80f),
                    )
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  Os4DetailsSheet(
    show = showOrderDetails,
    onDismissRequest = { showOrderDetails = false },
    title = stringResource(R.string.icon_fallback_order_title),
    summary = stringResource(R.string.icon_fallback_order_summary),
  ) {
    GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
      FallbackVerticalSteps(steps)
    }
    Text(
      stringResource(R.string.icon_fallback_priority_rules),
      style = MiuixTheme.textStyles.footnote1,
      color = scheme.onSurfaceSecondary,
    )
    Text(
      stringResource(R.string.icon_fallback_pending_note),
      style = MiuixTheme.textStyles.footnote2,
      color = scheme.onSurfaceSecondary,
    )
  }
}

@Composable
private fun FallbackVerticalSteps(steps: List<FallbackPipelineStep>) {
  val scheme = MiuixTheme.colorScheme
  Column(Modifier.fillMaxWidth().os4ContentSize()) {
    steps.forEachIndexed { index, step ->
      val isLast = index == steps.lastIndex
      key(step.id) {
        Row(
          Modifier.fillMaxWidth().height(IntrinsicSize.Min),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Column(
            Modifier.width(26.dp).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            val darkTheme = os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme.current
            Box(
              Modifier.size(26.dp).squircleBackground(step.accent.copy(alpha = if (darkTheme) 0.18f else 0.11f), 8.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                "${index + 1}",
                style = MiuixTheme.textStyles.footnote2,
                fontWeight = FontWeight.SemiBold,
                color = step.accent,
              )
            }
            if (!isLast) {
              Box(
                Modifier.width(2.dp).weight(1f)
                  .padding(vertical = 3.dp)
                  .background(scheme.dividerLine),
              )
            }
          }
          Column(
            Modifier.weight(1f).padding(top = 1.dp, bottom = if (isLast) 2.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            Text(step.title, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
            Text(
              step.summary,
              style = MiuixTheme.textStyles.footnote2,
              color = scheme.onSurfaceSecondary,
            )
          }
        }
      }
    }
  }
}
