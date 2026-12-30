package os.kei.hyper.home.ui.main

import android.content.Intent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import os.kei.hyper.home.R
import os.kei.hyper.home.data.ColorOsStyle
import os.kei.hyper.home.data.DarkIconDimmingStyle
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import os.kei.hyper.home.ui.components.rememberOs4PressSource
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.squircle.squircleClip

@Composable
internal fun ColorOsSettings(model: HomeViewModel) {
  val preferences by model.preferences.state.collectAsStateWithLifecycle()
  val state by model.iconPacks.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.runtime.collectAsStateWithLifecycle()
  val readiness = nativeIconImportReadiness(framework, runtime)
  val style = preferences.colorOsStyle.takeUnless { it.usesMonet } ?: ColorOsStyle.CLASSIC
  val art = preferences.colorOsArtPlus
  val key = style.builtinKey(art)
  val card = state.packs.firstOrNull { it.pack.builtinKey == key }
  val busy = state.nativeImporting != null
  Column(Modifier.os4ContentSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(vertical = 16.dp)) {
      LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
        items(ColorOsStyle.entries.filterNot { it.usesMonet }, key = { it.key }) { option ->
          val preview = state.packs.firstOrNull {
            it.pack.builtinKey == option.builtinKey(art)
          }
          val selected = option == style
          val borderColor by animateColorAsState(
            if (selected) MiuixTheme.colorScheme.primary else Color.Transparent,
            Os4Motion.colorSpring(),
            label = "coloros-style-border",
          )
          val labelColor by animateColorAsState(
            if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
            Os4Motion.colorSpring(),
            label = "coloros-style-label",
          )
          val tileScale by animateFloatAsState(
            if (selected) 1.03f else 1f,
            Os4Motion.stateSpring(),
            label = "coloros-style-scale",
          )
          val pressSource = rememberOs4PressSource()
          Column(Modifier.width(82.dp).graphicsLayer { scaleX = tileScale; scaleY = tileScale }
            .glassPress(pressSource, !busy)
            .squircleClip(18.dp)
            .squircleBorder(2.dp, borderColor, 18.dp)
            .clickable(
              interactionSource = pressSource,
              indication = LocalIndication.current,
              enabled = !busy,
              role = Role.RadioButton,
            ) { model.preferences.setColorOsStyle(option) }
            .padding(6.dp).semantics { this.selected = selected },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            (preview?.pack?.entries?.firstOrNull { it.component?.packageName == "com.android.camera" }
              ?: preview?.previewEntries?.firstOrNull())?.let {
              PackStyleThumbnail(preview!!.pack, it, model.packPreviews, preferences.iconPackAppearance,
                preferences.darkIconDimmingConfig)
            }
            Text(stringResource(colorOsStyleLabel(option)), style = MiuixTheme.textStyles.footnote2,
              color = labelColor)
          }
        }
      }
    }
    Os4AnimatedVisibility(card != null) {
      if (card != null) Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(14.dp)) {
        Crossfade(targetState = Triple(style, art, card), animationSpec = tween(200), label = "coloros-preview-card") { (currentStyle, _, previewCard) ->
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("ColorOS · ${stringResource(colorOsStyleLabel(currentStyle))}", style = MiuixTheme.textStyles.body1)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              previewCard.previewEntries.forEach { entry ->
                PackIconPair(previewCard.pack, entry, model.packPreviews, preferences.iconPackAppearance, Modifier.weight(1f), compact = true,
                  darkIconDimming = preferences.darkIconDimmingConfig)
              }
            }
          }
        }
      }
    }
    Os4AnimatedVisibility(card == null && state.scanned && !state.isSectionLoading("coloros")) {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
        Text(stringResource(R.string.pack_local_unavailable), style = MiuixTheme.textStyles.footnote1,
          color = MiuixTheme.colorScheme.onSurfaceSecondary)
      }
    }
    Os4AnimatedVisibility(style != ColorOsStyle.NIGHT_SHADOW) {
      IconPackAppearancePreference(
        appearance = preferences.iconPackAppearance,
        onChange = model.preferences::setIconPackAppearance,
        enabled = !busy,
        compact = true,
        staticAppearance = preferences.staticAppearanceIcons,
        onStaticAppearanceChange = model.preferences::setStaticAppearanceIcons,
        darkIconDimming = preferences.darkIconDimmingConfig.isAdaptive,
        darkIconDimmingScope = preferences.darkIconDimmingScope,
        darkIconDimmingStyle = DarkIconDimmingStyle.ADAPTIVE,
        onDarkIconDimmingChange = { enableAdaptive ->
          if (enableAdaptive) {
            model.preferences.setDarkIconDimmingStyle(DarkIconDimmingStyle.ADAPTIVE)
            model.preferences.setDarkIconDimming(true)
          } else {
            model.preferences.setDarkIconDimming(false)
          }
        },
        onDarkIconDimmingScopeChange = model.preferences::setDarkIconDimmingScope,
        onDarkIconDimmingStyleChange = null,
        colorOsNativeLabels = true,
      )
    }
    Os4AnimatedVisibility(style == ColorOsStyle.NIGHT_SHADOW) {
      Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
        Column {
          Text(
            stringResource(R.string.icon_pack_coloros_night_shadow_note),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
          )
          Os4InsetDivider(start = 16.dp)
          StaticAppearanceSwitchPreference(
            checked = preferences.staticAppearanceIcons,
            enabled = !busy,
            onCheckedChange = model.preferences::setStaticAppearanceIcons,
          )
        }
      }
    }
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
      SwitchPreference(title = stringResource(R.string.pack_art_plus),
        summary = stringResource(R.string.pack_art_summary), checked = preferences.colorOsArtPlus,
        enabled = !busy, onCheckedChange = model.preferences::setColorOsArtPlus)
    }
    if (!readiness.isReady) {
      IconPackImportReadinessBanner(model, framework, runtime)
    }
    val stylePrefix = style.importSourceId("", preferences.iconPackAppearance)
    val importAlert = activeIconPackImportAlert(
      state = state,
      activeLocalId = runtime.report?.iconTheme?.localId,
      matchesSourceId = {
        os.kei.hyper.home.data.SystemIconFallback.baseSourceId(it).startsWith(stylePrefix)
      },
    )
    Os4AnimatedVisibility(importAlert.hasContent) {
      if (importAlert.hasContent) {
        IconPackImportFailureBanner(
          state = state,
          result = importAlert.result,
          errorText = importAlert.errorText,
          autoApplyIssue = importAlert.autoApplyIssue,
          manualThemeFallback = preferences.manualThemeFallback,
          onRecheck = model::recheckNativeIconImport,
          onDismiss = model::dismissIconPackImportFailure,
          rechecking = state.nativeRechecking,
          onAbandon = model::abandonPendingNativeImport.takeIf {
            canAbandonPendingImport(
              state.nativeImportingStartedAt,
              importAlert.result?.status,
              framework.connected,
              android.os.SystemClock.elapsedRealtime(),
            )
          },
        )
      }
    }
    val result = state.nativeResult?.takeIf {
      it.imported && it.convertedReady != false && !state.preparing && !busy && importAlert.autoApplyIssue == null
    }?.takeIf {
      if (card == null) {
        it.sourceId.startsWith(style.importSourceId("", preferences.iconPackAppearance))
      } else {
        val legacyIds = (card.pack.source as? os.kei.hyper.home.iconpack.IconPackSource.Builtin)
          ?.record?.legacyIds.orEmpty()
        it.sourceId == preferences.systemIconFallback.sourceId(
          style.importSourceId(card.pack.id, preferences.iconPackAppearance),
        ) || legacyIds.any { legacyId ->
          it.sourceId == preferences.systemIconFallback.sourceId(
            style.importSourceId(legacyId, preferences.iconPackAppearance),
          )
        }
      }
    }
    Os4AnimatedVisibility(result != null) {
      result?.let { currentResult ->
        Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
          NativeThemeLink(currentResult, preferences.autoApplyIconPack, enabled = !busy,
            manualFallback = preferences.manualThemeFallback)
        }
      }
    }
  }
}

@Composable
internal fun HyperOsPackCard(activeLauncherPackage: String? = null) {
  val context = LocalContext.current
  fun open(intent: Intent) {
    try { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    catch (_: android.content.ActivityNotFoundException) { }
  }
  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.pack_hyperos), style = MiuixTheme.textStyles.body1)
        Text(stringResource(R.string.pack_hyperos_summary),
          style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceSecondary)
      }
      val colors = ButtonDefaults.textButtonColors(
        color = MiuixTheme.colorScheme.primary.copy(alpha = 0.12f),
        textColor = MiuixTheme.colorScheme.primary)
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(stringResource(R.string.pack_hyperos_theme_open),
          minHeight = 48.dp, cornerRadius = 24.dp, colors = colors,
          insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp), textStyle = MiuixTheme.textStyles.footnote1,
          onClick = { openSystemThemesIcons(context) })
        TextButton(stringResource(R.string.pack_hyperos_icons_open),
          minHeight = 48.dp, cornerRadius = 24.dp, colors = colors,
          insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp), textStyle = MiuixTheme.textStyles.footnote1,
          onClick = {
            val launcher = activeLauncherPackage
              ?: os.kei.hyper.home.data.SupportedLaunchers.resolveActive(context)
              ?: return@TextButton
            open(Intent("com.miui.home.action.ICON_CUSTOMIZE").setPackage(launcher))
          })
      }
    }
  }
}

internal fun colorOsStyleLabel(style: ColorOsStyle): Int = when (style) {
  ColorOsStyle.CLASSIC -> R.string.pack_style_classic
  ColorOsStyle.DAYLIGHT -> R.string.pack_style_daylight
  ColorOsStyle.NIGHT_SHADOW -> R.string.pack_style_night
  ColorOsStyle.MATERIAL -> R.string.pack_style_material
  ColorOsStyle.PEBBLE -> R.string.pack_style_pebble
  ColorOsStyle.INSPIRATION -> R.string.pack_style_inspiration
}
