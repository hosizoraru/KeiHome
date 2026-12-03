package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.R
import os.kei.hyper.home.data.IconCapabilityStatus
import os.kei.hyper.home.iconpack.IconMappingRule
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4IconBadge
import os.kei.hyper.home.ui.components.Os4ShimmerPlaceholder
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.icon.MiuixIcons
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Theme
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun AppIconDetailSourceCard(
  row: IconBrowserRow,
  source: IconBrowserSource?,
  provenance: AppIconProvenance,
  activePackTitle: String?,
  darkTheme: Boolean,
) {
  GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      DetailSectionTitle(stringResource(R.string.browser_detail_section_source))
      Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        val originAccent = originAccentColor(provenance.origin, darkTheme)
        val originBadgeTint = if (provenance.origin == IconOriginKind.APK_ORIGINAL ||
          provenance.origin == IconOriginKind.SYSTEM_FALLBACK
        ) {
          if (darkTheme) Color(0xFF9AA5B8) else Color(0xFF475569)
        } else {
          originAccent
        }
        Os4IconBadge(
          icon = MiuixIcons.Symbol.Theme.toCachedImageVector(),
          tint = originBadgeTint,
          size = 36.dp,
          cornerRadius = 10.dp,
          iconSize = 20.dp,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            if (provenance.origin == IconOriginKind.APK_MONET_ADAPTED)
              stringResource(R.string.browser_origin_title_apk_monet)
            else originPillLabel(provenance),
            style = MiuixTheme.textStyles.body1.copy(fontWeight = FontWeight.SemiBold),
            color = MiuixTheme.colorScheme.onSurface,
          )
          Text(
            when (provenance.origin) {
              IconOriginKind.CUSTOM_ICON -> provenance.customSelection?.sourceTitle ?: activePackTitle
                ?: stringResource(R.string.status_unknown)
              IconOriginKind.APK_MONET_ADAPTED -> stringResource(R.string.browser_origin_subtitle_apk_monet)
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
          MetadataPill(resourceFormatLabel(provenance.resourceFormat), Os4BadgePalette.Indigo)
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

      HorizontalDivider(color = MiuixTheme.colorScheme.dividerLine)

      Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (provenance.origin == IconOriginKind.APK_MONET_ADAPTED) {
          DetailKeyValueRow(
            stringResource(R.string.browser_detail_origin_mode),
            stringResource(R.string.browser_detail_origin_apk_monet_value),
          )
        } else if (activePackTitle != null && provenance.origin != IconOriginKind.PRESERVED_ORIGINAL &&
          provenance.origin != IconOriginKind.APK_ORIGINAL) {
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
}

@Composable
internal fun AppIconDetailRulesCard(
  provenance: AppIconProvenance,
  darkTheme: Boolean,
) {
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
}

@Composable
internal fun AppIconDetailApkDiagnosticsCard(
  row: IconBrowserRow,
  darkTheme: Boolean,
) {
  val context = LocalContext.current
  val apkDiagnostics by produceState<InstalledApkIconDiagnostics?>(
    initialValue = null,
    row.apkApp,
    row.installed,
  ) {
    value = if (row.installed) inspectInstalledApkIcon(context, row.apkApp) else null
  }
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
            DetailKeyValueRow(stringResource(R.string.browser_apk_target_sdk), "API ${diag.targetSdkVersion}")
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
    verticalAlignment = Alignment.Top,
  ) {
    Text(label, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceSecondary)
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
    KeiHomeTriggeredRule.RECOMMENDED_MAPPING -> R.string.browser_rule_recommended_mapping_title
    KeiHomeTriggeredRule.FOREIGN_CLASS_SHIELD -> R.string.browser_rule_foreign_shield_title
    KeiHomeTriggeredRule.PERFECT_FALLBACK_COMPLETION -> R.string.browser_rule_perfect_title
    KeiHomeTriggeredRule.SYSTEM_FALLBACK_COMPLETION -> R.string.browser_rule_fallback_title
    KeiHomeTriggeredRule.COLOR_OS_DYNAMIC_PORT -> R.string.browser_rule_coloros_title
    KeiHomeTriggeredRule.UNCOVERED_APK_MONET_WRAP -> R.string.browser_rule_uncovered_monet_title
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
    KeiHomeTriggeredRule.RECOMMENDED_MAPPING -> stringResource(
      R.string.browser_rule_recommended_mapping_desc,
      stringResource(when (provenance.mappedRule) {
        IconMappingRule.TELEGRAM_CHANNEL -> R.string.recommended_mappings_telegram_title
        IconMappingRule.PHONE_COMPANION -> R.string.recommended_mappings_phone_companions_title
        IconMappingRule.WEIBO_LITE -> R.string.recommended_mappings_weibo_lite_title
        IconMappingRule.MT_MANAGER_CANARY -> R.string.recommended_mappings_mt_canary_title
        IconMappingRule.COLOROS_THEME_STORE -> R.string.recommended_mappings_coloros_title
        IconMappingRule.SYSTEM_APP_NAME -> R.string.system_name_matching_title
        else -> R.string.recommended_mappings_title
      }),
    )
    KeiHomeTriggeredRule.FOREIGN_CLASS_SHIELD -> stringResource(R.string.browser_rule_foreign_shield_desc)
    KeiHomeTriggeredRule.PERFECT_FALLBACK_COMPLETION -> stringResource(
      R.string.browser_rule_perfect_desc,
      provenance.systemFallback?.perfectStyle ?: stringResource(R.string.status_unknown),
    )
    KeiHomeTriggeredRule.SYSTEM_FALLBACK_COMPLETION -> stringResource(
      R.string.browser_rule_fallback_desc,
      provenance.systemFallback?.let { systemFallbackName(it) } ?: stringResource(R.string.status_unknown),
    )
    KeiHomeTriggeredRule.COLOR_OS_DYNAMIC_PORT -> stringResource(R.string.browser_rule_coloros_desc)
    KeiHomeTriggeredRule.UNCOVERED_APK_MONET_WRAP -> stringResource(R.string.browser_rule_uncovered_monet_desc)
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
    MetadataPill(label = title, color = accent, leadingIcon = MiuixIcons.Symbol.Ok.toCachedImageVector())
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
  IconOriginKind.APK_MONET_ADAPTED -> stringResource(R.string.browser_origin_pill_apk_monet)
  IconOriginKind.APK_ORIGINAL -> stringResource(R.string.browser_origin_pill_apk)
}

@Composable
internal fun originAccentColor(origin: IconOriginKind, darkTheme: Boolean): Color = when (origin) {
  IconOriginKind.PRESERVED_ORIGINAL -> colorResource(
    if (darkTheme) R.color.status_hero_warning_accent_dark else R.color.status_hero_warning_accent,
  )
  IconOriginKind.CUSTOM_ICON, IconOriginKind.EXTRA_ICON, IconOriginKind.COLOR_OS_DYNAMIC ->
    colorResource(if (darkTheme) R.color.status_hero_loaded_accent_dark else R.color.status_hero_loaded_accent)
  IconOriginKind.APK_MONET_ADAPTED -> Os4BadgePalette.Teal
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
  KeiHomeTriggeredRule.UNCOVERED_APK_MONET_WRAP,
  KeiHomeTriggeredRule.FOREIGN_CLASS_SHIELD -> Os4BadgePalette.Teal
  else -> MiuixTheme.colorScheme.primary
}
