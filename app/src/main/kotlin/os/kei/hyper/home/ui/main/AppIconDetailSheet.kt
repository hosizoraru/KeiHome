package os.kei.hyper.home.ui.main

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppIconPreviews
import os.kei.hyper.home.data.IconCapabilityStatus
import os.kei.hyper.home.ui.components.IconPreviewArtworkFrame
import os.kei.hyper.home.ui.components.IconPreviewComparison
import os.kei.hyper.home.ui.components.IconPreviewMode
import os.kei.hyper.home.ui.components.IconPreviewModeTabs
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4ShimmerPlaceholder
import os.kei.hyper.home.ui.components.os4ViewTabsShadowPadding
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Ok
import top.yukonga.miuix.kmp.icon.glass.Theme
import top.yukonga.miuix.kmp.squircle.squircleBackground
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
  onTogglePreserveOriginal: () -> Unit,
) {
  val context = LocalContext.current
  val darkTheme = LocalKeiHomeDarkTheme.current
  var selectedModeIndex by rememberSaveable { mutableIntStateOf(IconPreviewMode.COMPARE.ordinal) }
  val mode = IconPreviewMode.entries.getOrElse(selectedModeIndex) { IconPreviewMode.COMPARE }
  val shadowPadding = os4ViewTabsShadowPadding(LocalDensity.current)
  val tabInset = (24.dp - shadowPadding).coerceAtLeast(0.dp)

  val apkDiagnostics by produceState<InstalledApkIconDiagnostics?>(
    initialValue = null,
    row.apkApp,
    row.installed,
  ) {
    value = if (row.installed) inspectInstalledApkIcon(context, row.apkApp) else null
  }

  var copied by remember(row.key) { mutableStateOf(false) }
  var preserveToggled by remember(row.key) { mutableStateOf(false) }
  LaunchedEffect(copied) {
    if (copied) {
      delay(2_000L)
      copied = false
    }
  }

  Os4DetailsSheet(
    show = show,
    onDismissRequest = onDismissRequest,
    onDismissFinished = onDismissFinished,
    title = row.app.label,
    summary = row.app.packageName,
    modifier = Modifier.testTag("apps.preview.details"),
    headerBottomContent = {
      IconPreviewModeTabs(
        mode = mode,
        onSelect = { selectedModeIndex = it.ordinal },
        modifier = Modifier.fillMaxWidth().padding(horizontal = tabInset),
      )
    },
  ) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      // Section 1: Interactive 4-Variant Preview Showcase
      GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(horizontal = 14.dp, vertical = 16.dp)) {
        AppIconDetailPreviewStage(previews = previews, colors = colors, mode = mode)
      }

      // Section 2: Icon Source & Resolution
      GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          DetailSectionTitle(stringResource(R.string.browser_detail_section_source))
          Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            val originAccent = originAccentColor(provenance.origin, darkTheme)
            Box(
              Modifier.size(36.dp).squircleBackground(originAccent.copy(alpha = if (darkTheme) 0.18f else 0.13f), 10.dp),
              contentAlignment = Alignment.Center,
            ) {
              Icon(MiuixIcons.Glass.Theme, null, Modifier.size(20.dp), tint = originAccent)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(
                originPillLabel(provenance),
                style = MiuixTheme.textStyles.body1.copy(fontWeight = FontWeight.SemiBold),
                color = MiuixTheme.colorScheme.onSurface,
              )
              Text(
                when (provenance.origin) {
                  IconOriginKind.CUSTOM_ICON -> provenance.customSelection?.sourceTitle ?: activePackTitle
                    ?: stringResource(R.string.status_unknown)
                  IconOriginKind.PRESERVED_ORIGINAL, IconOriginKind.APK_ORIGINAL -> row.app.packageName
                  else -> activePackTitle ?: source?.pack?.displayName ?: stringResource(R.string.status_unknown)
                },
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }

          FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (source != null) {
              MetadataPill(
                resourceFormatLabel(provenance.resourceFormat),
                MiuixTheme.colorScheme.primary,
              )
            }
            CapabilityPill(
              stringResource(R.string.apps_night_feature),
              row.app.nightMode,
              colorResource(if (darkTheme) R.color.status_hero_loaded_accent_dark else R.color.status_hero_loaded_accent),
            )
            CapabilityPill("Monet", row.app.monochrome)
            if (row.installed) {
              MetadataPill(
                stringResource(if (row.app.systemApp) R.string.browser_badge_system else R.string.browser_badge_user),
                MiuixTheme.colorScheme.onSurfaceSecondary,
              )
            }
            if (row.installed && !row.app.hasLauncher) {
              MetadataPill(stringResource(R.string.browser_badge_no_launcher), MiuixTheme.colorScheme.onSurfaceSecondary)
            }
            if (!row.app.personalProfile) {
              MetadataPill(stringResource(R.string.profile_user, row.app.userId), MiuixTheme.colorScheme.primary)
            }
          }

          Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (activePackTitle != null) {
              DetailKeyValueRow(stringResource(R.string.browser_detail_active_pack), activePackTitle)
            }
            provenance.customSelection?.let { custom ->
              DetailKeyValueRow(
                stringResource(R.string.browser_detail_custom_source),
                "${custom.sourceTitle} · ${custom.sourceEntry}",
              )
            }
            provenance.matchedNativeName?.let { matched ->
              DetailKeyValueRow(stringResource(R.string.browser_detail_matched_resource), matched)
            }
            DetailKeyValueRow(
              stringResource(R.string.browser_detail_resource_format),
              resourceFormatLabel(provenance.resourceFormat),
            )
          }
        }
      }

      // Section 3: KeiHome Processing Rules
      GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          DetailSectionTitle(stringResource(R.string.browser_detail_section_rules))
          if (provenance.rules.isEmpty()) {
            Text(
              stringResource(R.string.browser_detail_no_special_rules),
              style = MiuixTheme.textStyles.footnote1,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
          } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
              provenance.rules.forEach { rule ->
                TriggeredRuleItem(rule = rule, provenance = provenance, darkTheme = darkTheme)
              }
            }
          }
        }
      }

      // Section 4: Android 13–17 APK Native Icon Diagnostics
      if (row.installed) {
        GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
          Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DetailSectionTitle(stringResource(R.string.browser_detail_section_apk))
            val diag = apkDiagnostics
            if (diag == null) {
              Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Os4ShimmerPlaceholder(Modifier.fillMaxWidth(0.75f).height(14.dp), cornerRadius = 6.dp)
                Os4ShimmerPlaceholder(Modifier.fillMaxWidth(0.55f).height(14.dp), cornerRadius = 6.dp)
              }
            } else {
              FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CapabilityPill(
                  stringResource(R.string.browser_apk_native_night),
                  diag.apkNightMode,
                  colorResource(if (darkTheme) R.color.status_hero_loaded_accent_dark else R.color.status_hero_loaded_accent),
                )
                val monoStatus = when {
                  diag.monochromeLayerKind == ApkMonochromeLayerKind.NONE -> IconCapabilityStatus.NOT_DETECTED
                  diag.monochromeUsable == true -> IconCapabilityStatus.DETECTED
                  else -> IconCapabilityStatus.UNKNOWN
                }
                CapabilityPill(stringResource(R.string.browser_apk_native_monochrome), monoStatus)
              }
              Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                DetailKeyValueRow(
                  stringResource(R.string.browser_apk_drawable_type),
                  stringResource(when (diag.drawableKind) {
                    ApkDrawableKind.ADAPTIVE_LAYERED -> R.string.browser_apk_drawable_adaptive
                    ApkDrawableKind.VECTOR -> R.string.browser_apk_drawable_vector
                    ApkDrawableKind.BITMAP -> R.string.browser_apk_drawable_bitmap
                    ApkDrawableKind.OTHER -> R.string.browser_apk_drawable_other
                  }),
                )
                DetailKeyValueRow(
                  stringResource(R.string.browser_apk_native_monochrome),
                  stringResource(when {
                    diag.monochromeLayerKind == ApkMonochromeLayerKind.NONE -> R.string.browser_apk_mono_none
                    diag.monochromeUsable == false -> R.string.browser_apk_mono_unusable
                    diag.monochromeLayerKind == ApkMonochromeLayerKind.VECTOR -> R.string.browser_apk_mono_vector_ok
                    else -> R.string.browser_apk_mono_bitmap_ok
                  }),
                )
                if (diag.targetSdkVersion > 0) {
                  DetailKeyValueRow(
                    stringResource(R.string.browser_apk_target_sdk),
                    "API ${diag.targetSdkVersion}",
                  )
                }
                val versionSummary = listOfNotNull(
                  diag.versionName,
                  diag.versionCode.takeIf { it >= 0 }?.let { "($it)" },
                ).joinToString(" ")
                if (versionSummary.isNotEmpty()) {
                  DetailKeyValueRow(stringResource(R.string.browser_apk_version), versionSummary)
                }
                diag.activityClassName?.let { cls ->
                  DetailKeyValueRow(stringResource(R.string.browser_apk_entry_activity), cls)
                }
                diag.iconResourceHex?.let { hex ->
                  DetailKeyValueRow(stringResource(R.string.browser_apk_resource_id), hex)
                }
              }
            }
          }
        }

        // Section 5: Quick Actions
        GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
          Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DetailSectionTitle(stringResource(R.string.browser_detail_section_actions))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              TextButton(
                text = stringResource(
                  if (isPreservedPreference) R.string.browser_action_unpreserve_original
                  else R.string.browser_action_preserve_original,
                ),
                onClick = {
                  onTogglePreserveOriginal()
                  preserveToggled = true
                },
                modifier = Modifier.weight(1f),
                colors = if (isPreservedPreference) ButtonDefaults.textButtonColorsPrimary()
                else ButtonDefaults.textButtonColors(),
              )
              TextButton(
                text = stringResource(
                  if (copied) R.string.browser_action_copied else R.string.browser_action_copy_package,
                ),
                onClick = {
                  val clipboard = context.getSystemService(ClipboardManager::class.java)
                  clipboard?.setPrimaryClip(ClipData.newPlainText(row.app.label, row.app.packageName))
                  copied = true
                },
                modifier = Modifier.weight(1f),
              )
            }
            Os4AnimatedVisibility(visible = preserveToggled, label = "preserve-toggle-hint") {
              Text(
                stringResource(R.string.browser_action_preserve_hint),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun AppIconDetailPreviewStage(
  previews: AppIconPreviews?,
  colors: IconPreviewColors?,
  mode: IconPreviewMode,
) {
  IconPreviewComparison(mode) { dark, modifier ->
    Column(
      modifier,
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
      val original = if (dark) previews?.dark ?: previews?.light else previews?.light ?: previews?.dark
      DetailPreviewSlot(
        label = stringResource(if (dark) R.string.preview_glass_dark else R.string.preview_glass_light),
        bitmap = original,
        loading = previews == null,
      )
      val monochrome = if (dark) previews?.darkMonochrome else previews?.lightMonochrome
      DetailPreviewSlot(
        label = stringResource(if (dark) R.string.browser_preview_monet_dark else R.string.browser_preview_monet_light),
        bitmap = if (colors != null) monochrome ?: original else null,
        foreground = if (monochrome != null) {
          if (dark) colors?.darkForeground else colors?.lightForeground
        } else null,
        background = if (monochrome != null) {
          if (dark) colors?.darkBackground else colors?.lightBackground
        } else null,
        backgroundMask = previews?.backgroundMask,
        maskPathData = previews?.maskPathData,
        original = previews != null && colors != null && monochrome == null,
        loading = previews == null,
      )
    }
  }
}

@Composable
private fun DetailPreviewSlot(
  label: String,
  bitmap: Bitmap?,
  foreground: Int? = null,
  background: Int? = null,
  backgroundMask: Bitmap? = null,
  maskPathData: String? = null,
  original: Boolean = false,
  loading: Boolean = false,
) {
  Column(
    Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    IconPreviewArtworkFrame {
      Crossfade(
        targetState = loading,
        modifier = Modifier.size(80.dp),
        animationSpec = tween(180),
        label = "detail-preview-icon",
      ) { isLoading ->
        if (isLoading) Os4ShimmerPlaceholder(Modifier.size(80.dp), cornerRadius = 18.dp)
        else PreviewIcon(
          bitmap,
          foreground,
          background,
          Modifier.size(80.dp).semantics { contentDescription = label },
          backgroundMask,
          maskPathData,
        )
      }
    }
    Text(
      label,
      style = MiuixTheme.textStyles.footnote1,
      color = MiuixTheme.colorScheme.onSurfaceSecondary,
      textAlign = TextAlign.Center,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    if (original) {
      Text(
        stringResource(R.string.apps_original_icon),
        modifier = Modifier
          .clip(CircleShape)
          .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f))
          .padding(horizontal = 7.dp, vertical = 2.dp),
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun DetailSectionTitle(title: String) {
  Text(
    title,
    style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
    color = MiuixTheme.colorScheme.onSurfaceSecondary,
  )
}

@Composable
private fun DetailKeyValueRow(label: String, value: String) {
  Row(
    Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      label,
      style = MiuixTheme.textStyles.footnote1,
      color = MiuixTheme.colorScheme.onSurfaceSecondary,
    )
    Text(
      value,
      modifier = Modifier.weight(1f),
      style = MiuixTheme.textStyles.footnote1,
      color = MiuixTheme.colorScheme.onSurface,
      textAlign = TextAlign.End,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun TriggeredRuleItem(
  rule: KeiHomeTriggeredRule,
  provenance: AppIconProvenance,
  darkTheme: Boolean,
) {
  val accent = ruleAccentColor(rule, darkTheme)
  val title = stringResource(when (rule) {
    KeiHomeTriggeredRule.PRESERVED_ORIGINAL -> R.string.browser_rule_preserved_title
    KeiHomeTriggeredRule.CUSTOM_ICON_REPLACEMENT -> R.string.browser_rule_custom_title
    KeiHomeTriggeredRule.EXTRA_ICON_COMPLETION -> R.string.browser_rule_extra_title
    KeiHomeTriggeredRule.PERFECT_FALLBACK_COMPLETION -> R.string.browser_rule_perfect_title
    KeiHomeTriggeredRule.SYSTEM_FALLBACK_COMPLETION -> R.string.browser_rule_fallback_title
    KeiHomeTriggeredRule.COLOR_OS_DYNAMIC_PORT -> R.string.browser_rule_coloros_title
    KeiHomeTriggeredRule.GENERIC_MONET_SYNTHESIS -> R.string.browser_rule_generic_monet_title
    KeiHomeTriggeredRule.MONET_FULL_BLEED_INSET -> R.string.browser_rule_full_bleed_title
    KeiHomeTriggeredRule.ICON_SHAPE_MASK -> R.string.browser_rule_shape_mask_title
    KeiHomeTriggeredRule.STATIC_APPEARANCE_DUAL_COPY -> R.string.browser_rule_static_appearance_title
    KeiHomeTriggeredRule.MONOCHROME_QUALITY_GUARD -> R.string.browser_rule_mono_guard_title
  })
  val description = when (rule) {
    KeiHomeTriggeredRule.PRESERVED_ORIGINAL -> stringResource(R.string.browser_rule_preserved_desc)
    KeiHomeTriggeredRule.CUSTOM_ICON_REPLACEMENT -> stringResource(
      R.string.browser_rule_custom_desc,
      provenance.customSelection?.sourceTitle ?: stringResource(R.string.status_unknown),
    )
    KeiHomeTriggeredRule.EXTRA_ICON_COMPLETION -> stringResource(R.string.browser_rule_extra_desc)
    KeiHomeTriggeredRule.PERFECT_FALLBACK_COMPLETION -> stringResource(
      R.string.browser_rule_perfect_desc,
      provenance.systemFallback?.perfectStyle ?: stringResource(R.string.status_unknown),
    )
    KeiHomeTriggeredRule.SYSTEM_FALLBACK_COMPLETION -> stringResource(
      R.string.browser_rule_fallback_desc,
      provenance.systemFallback?.let { systemFallbackName(it) } ?: stringResource(R.string.status_unknown),
    )
    KeiHomeTriggeredRule.COLOR_OS_DYNAMIC_PORT -> stringResource(R.string.browser_rule_coloros_desc)
    KeiHomeTriggeredRule.GENERIC_MONET_SYNTHESIS -> stringResource(R.string.browser_rule_generic_monet_desc)
    KeiHomeTriggeredRule.MONET_FULL_BLEED_INSET -> stringResource(R.string.browser_rule_full_bleed_desc)
    KeiHomeTriggeredRule.ICON_SHAPE_MASK -> stringResource(
      R.string.browser_rule_shape_mask_desc,
      provenance.maskIdentity?.let(::maskIdentitySummary) ?: "HyperOS",
    )
    KeiHomeTriggeredRule.STATIC_APPEARANCE_DUAL_COPY -> stringResource(R.string.browser_rule_static_appearance_desc)
    KeiHomeTriggeredRule.MONOCHROME_QUALITY_GUARD -> stringResource(R.string.browser_rule_mono_guard_desc)
  }
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(
      modifier = Modifier
        .clip(CircleShape)
        .background(accent.copy(alpha = if (darkTheme) 0.16f else 0.13f))
        .padding(horizontal = 8.dp, vertical = 3.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Icon(MiuixIcons.Glass.Ok, null, Modifier.size(12.dp), tint = accent)
      Text(title, style = MiuixTheme.textStyles.footnote2.copy(fontWeight = FontWeight.Medium), color = accent)
    }
    Text(
      description,
      style = MiuixTheme.textStyles.footnote2,
      color = MiuixTheme.colorScheme.onSurfaceSecondary,
    )
  }
}

@Composable
internal fun originPillLabel(provenance: AppIconProvenance): String = when (provenance.origin) {
  IconOriginKind.PRESERVED_ORIGINAL -> stringResource(R.string.browser_origin_pill_preserved)
  IconOriginKind.CUSTOM_ICON -> stringResource(R.string.browser_origin_pill_custom)
  IconOriginKind.EXTRA_ICON -> stringResource(R.string.browser_origin_pill_extra)
  IconOriginKind.COLOR_OS_DYNAMIC -> stringResource(R.string.browser_origin_pill_coloros)
  IconOriginKind.PERFECT_COMPLETION -> stringResource(
    R.string.perfect_completion_badge,
    provenance.systemFallback?.perfectStyle ?: "",
  )
  IconOriginKind.SYSTEM_FALLBACK -> stringResource(
    R.string.system_fallback_badge,
    provenance.systemFallback?.let { systemFallbackName(it) } ?: "",
  )
  IconOriginKind.PACK_REDRAWN -> stringResource(R.string.browser_origin_pill_pack)
  IconOriginKind.APK_ORIGINAL -> stringResource(R.string.browser_origin_pill_apk)
}

@Composable
internal fun originAccentColor(origin: IconOriginKind, darkTheme: Boolean): Color = when (origin) {
  IconOriginKind.PRESERVED_ORIGINAL -> colorResource(
    if (darkTheme) R.color.status_hero_warning_accent_dark else R.color.status_hero_warning_accent,
  )
  IconOriginKind.CUSTOM_ICON, IconOriginKind.EXTRA_ICON, IconOriginKind.COLOR_OS_DYNAMIC ->
    colorResource(if (darkTheme) R.color.status_hero_loaded_accent_dark else R.color.status_hero_loaded_accent)
  IconOriginKind.PERFECT_COMPLETION, IconOriginKind.PACK_REDRAWN -> MiuixTheme.colorScheme.primary
  IconOriginKind.SYSTEM_FALLBACK, IconOriginKind.APK_ORIGINAL -> MiuixTheme.colorScheme.onSurfaceSecondary
}

@Composable
internal fun resourceFormatLabel(format: IconResourceFormat): String = stringResource(when (format) {
  IconResourceFormat.PALETTE_MAML -> R.string.browser_format_palette_maml
  IconResourceFormat.DAY_NIGHT_MAML -> R.string.browser_format_day_night_maml
  IconResourceFormat.LAYER_ANIMATING -> R.string.browser_format_layer_animating
  IconResourceFormat.ANIMATING -> R.string.browser_format_animating
  IconResourceFormat.FANCY_MAML -> R.string.browser_format_fancy_maml
  IconResourceFormat.LAYERED_STATIC -> R.string.browser_format_layered_static
  IconResourceFormat.STATIC_PNG -> R.string.browser_format_static_png
  IconResourceFormat.APK_NATIVE -> R.string.browser_format_apk_native
})

@Composable
private fun ruleAccentColor(rule: KeiHomeTriggeredRule, darkTheme: Boolean): Color = when (rule) {
  KeiHomeTriggeredRule.PRESERVED_ORIGINAL, KeiHomeTriggeredRule.MONOCHROME_QUALITY_GUARD ->
    colorResource(if (darkTheme) R.color.status_hero_warning_accent_dark else R.color.status_hero_warning_accent)
  KeiHomeTriggeredRule.CUSTOM_ICON_REPLACEMENT,
  KeiHomeTriggeredRule.EXTRA_ICON_COMPLETION,
  KeiHomeTriggeredRule.COLOR_OS_DYNAMIC_PORT ->
    colorResource(if (darkTheme) R.color.status_hero_loaded_accent_dark else R.color.status_hero_loaded_accent)
  else -> MiuixTheme.colorScheme.primary
}
