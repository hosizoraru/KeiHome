package os.kei.hyper.home.ui.main

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import os.kei.hyper.home.R
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.iconpack.ColorOsFallbackRenderer
import os.kei.hyper.home.iconpack.ExtraIcon
import os.kei.hyper.home.iconpack.ExtraIconStyle
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.iconpack.NativeAdaptiveIconMask
import os.kei.hyper.home.iconpack.NativeIconShapeConfig
import os.kei.hyper.home.iconpack.nativeLauncherIconNames
import os.kei.hyper.home.ui.components.IconPreviewArtworkFrame
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4DropdownPreference
import os.kei.hyper.home.ui.components.Os4LazyColumn
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.Os4ShimmerPlaceholder
import os.kei.hyper.home.ui.components.os4Clickable
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ExtraIconsPage(model: HomeViewModel, modifier: Modifier, padding: PaddingValues) {
  val prefs by model.preferences.state.collectAsStateWithLifecycle()
  val packs by model.iconPacks.collectAsStateWithLifecycle()
  val custom by model.customIcons.state.collectAsStateWithLifecycle()
  val installed by model.apps.collectAsStateWithLifecycle()
  val source by model.browserSource.collectAsStateWithLifecycle()
  val masks by model.iconMasks.state.collectAsStateWithLifecycle()
  val updateNeeded by model.iconPackUpdateNeeded.collectAsStateWithLifecycle()
  val context = LocalContext.current.applicationContext
  val renderer = remember(context, installed.previewGeneration) { ColorOsFallbackRenderer(context) }
  val maskState by produceState<Pair<Boolean, NativeAdaptiveIconMask?>>(
    false to null,
    context,
    source?.revision,
    prefs.completeSystemIconConfig,
    masks.custom?.digest,
  ) {
    val resolved = withContext(Dispatchers.IO) {
      val fromActivePack = (source?.pack?.source as? IconPackSource.Imported)?.record?.originalFile
        ?.takeIf { it.isFile }?.let { file ->
          runCatching {
            ZipFile(file).use { zip ->
              zip.getEntry(NativeIconShapeConfig.PATH)
                ?.takeIf { it.size in 1..NativeIconShapeConfig.MAX_BYTES.toLong() }
                ?.let { entry ->
                  IconMaskPolicy.fromConfig(zip.getInputStream(entry).use { it.readBytes() })
                }
            }
          }.getOrNull()
        }
      fromActivePack ?: IconMaskPolicy.snapshot(context, prefs.completeSystemIconConfig).resolve(null)
    }
    value = true to resolved
  }
  val installedByPkg = remember(installed.capabilities) {
    installed.capabilities.orEmpty().associateBy { it.packageName }
  }
  val customizedPkgs = remember(SnapshotIdentity(custom.selections)) {
    custom.selections.mapTo(hashSetOf()) { it.packageName }
  }

  var query by rememberSaveable { mutableStateOf("") }
  val names = ExtraIcon.entries.associateWith { icon ->
    if (icon.labelRes != 0) stringResource(icon.labelRes) else icon.label
  }
  val term = query.trim()
  val visible = ExtraIcon.entries.filter { icon ->
    icon.label.contains(term, ignoreCase = true) || icon.packageName.contains(term, ignoreCase = true) ||
      names.getValue(icon).contains(term, ignoreCase = true)
  }
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.runtime.collectAsStateWithLifecycle()
  val readiness = nativeIconImportReadiness(framework, runtime)
  val extraAlert = activeIconPackImportAlert(packs, activeLocalId = runtime.report?.iconTheme?.localId)
  val listState = rememberLazyListState()
  val activePack = model.currentFallbackSource(
    runtime.report?.iconTheme,
    packs,
    prefs.colorOsComponents,
  )
  val isLightOnlyPack = prefs.iconPackAppearance == IconPackAppearance.LIGHT &&
    activePack?.format !in setOf(
      os.kei.hyper.home.iconpack.IconPackFormat.MIUI_MTZ,
      os.kei.hyper.home.iconpack.IconPackFormat.MIUI_ICONS,
    )

  Os4LazyColumn(
    state = listState,
    modifier = modifier,
    contentPadding = padding,
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    if (!readiness.isReady) {
      item(key = "readiness", contentType = "readiness") {
        IconPackImportReadinessBanner(model, framework, runtime)
      }
    }
    if (extraAlert.hasContent) {
      item(key = "failure", contentType = "failure") {
        IconPackImportFailureBanner(
          state = packs,
          result = extraAlert.result,
          errorText = extraAlert.errorText,
          autoApplyIssue = extraAlert.autoApplyIssue,
          manualThemeFallback = prefs.manualThemeFallback,
          onRecheck = model::recheckNativeIconImport,
          onDismiss = model::dismissIconPackImportFailure,
        )
      }
    }
    item(key = "summary", contentType = "summary") {
      Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            MetadataPill(
              stringResource(R.string.extra_icons_summary_count, prefs.extraIconPackages.size, ExtraIcon.entries.size),
              Os4BadgePalette.Orange,
            )
            if (updateNeeded) {
              MetadataPill(stringResource(R.string.pack_update_available_short), MiuixTheme.colorScheme.primary)
            }
          }
          if (isLightOnlyPack) {
            Text(
              stringResource(R.string.extra_icons_light_mode_note),
              style = MiuixTheme.textStyles.footnote1,
              color = MiuixTheme.colorScheme.error,
            )
          }
        }
      }
    }
    item(key = "style", contentType = "style") {
      Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
        Os4DropdownPreference(
          title = stringResource(R.string.extra_icons_style_title),
          summary = stringResource(extraIconStyleSummary(prefs.extraIconStyle)),
          items = ExtraIconStyle.entries.map { stringResource(extraIconStyleLabel(it)) },
          selectedIndex = prefs.extraIconStyle.ordinal,
          enabled = packs.nativeImporting == null,
          onSelectedIndexChange = { index ->
            model.preferences.setExtraIconStyle(ExtraIconStyle.entries[index])
          },
          modifier = Modifier.testTag("extra-icons.style"),
        )
      }
    }
    item(key = "search", contentType = "search") {
      Os4SearchField(
        query = query,
        onQueryChange = { query = it },
        label = stringResource(R.string.search_apps),
        modifier = Modifier.fillMaxWidth(),
        inputModifier = Modifier.testTag("extra-icons.search"),
      )
    }
    if (visible.isEmpty()) {
      item(key = "empty", contentType = "empty") {
        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
          Text(
            stringResource(R.string.no_matching_apps),
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
          )
        }
      }
    } else {
      item(key = "header", contentType = "header") {
        ExtraIconsRow(
          Modifier.padding(top = 4.dp, bottom = 2.dp),
          name = { ExtraColumnTitle(R.string.extra_icons_dark_preview, TextAlign.Start) },
          current = { ExtraColumnTitle(R.string.extra_icons_current) },
          extra = { ExtraColumnTitle(R.string.extra_icons_keihome) },
          toggle = { Spacer(Modifier.width(49.dp)) },
        )
      }
      items(visible, key = { it.packageName }, contentType = { "extra-icon" }) { icon ->
        val name = names.getValue(icon)
        val enabled = icon.packageName in prefs.extraIconPackages
        val interactive = packs.nativeImporting == null
        val isPreserved = icon.packageName in prefs.preservedIconPackages
        val isCustomized = icon.packageName in customizedPkgs
        val installedCap = installedByPkg[icon.packageName]
        val isInstalled = installed.capabilities == null || installedCap != null
        val targetComponent = remember(icon, installedCap?.componentName) {
          val candidate = installedCap?.componentName?.let { IconPackComponent(icon.packageName, it) }
          if (candidate != null && icon.accepts(candidate)) candidate
          else IconPackComponent(icon.packageName, icon.activity)
        }
        val currentArtwork by produceState<ExtraCurrentArtwork?>(
          null,
          icon,
          source?.revision,
          maskState,
          installed.previewGeneration,
          targetComponent,
        ) {
          if (!maskState.first) return@produceState
          value = try {
            val activeSource = source
            val entry = activeSource?.let { s ->
              nativeLauncherIconNames(targetComponent).firstNotNullOfOrNull(s.entries::get)
            }
            val packed = if (activeSource != null && entry != null) {
              // Use direct non-Monet preview matching the exact dark branch PublishedExtraIcons replaces.
              model.currentPreviews.load(activeSource, entry, icon.packageName).let { it.dark ?: it.light }
            } else null
            if (packed != null) {
              ExtraCurrentArtwork(packed, original = false)
            } else {
              val original = withContext(Dispatchers.IO) {
                val caller = currentCoroutineContext()
                renderer.renderExtra(icon, targetComponent, 192, maskState.second, original = true) {
                  caller.ensureActive()
                }
              }
              ExtraCurrentArtwork(original, original = original != null)
            }
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            ExtraCurrentArtwork(null, original = false)
          }
        }
        val extraArtwork by produceState<Pair<Boolean, Bitmap?>>(
          false to null,
          icon,
          prefs.extraIconStyle,
          maskState,
          installed.previewGeneration,
          targetComponent,
        ) {
          if (!maskState.first) return@produceState
          val rendered = try {
            withContext(Dispatchers.IO) {
              val caller = currentCoroutineContext()
              renderer.renderExtra(
                icon, targetComponent, 192, maskState.second, extraStyle = prefs.extraIconStyle,
              ) {
                caller.ensureActive()
              }
            }
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            null
          }
          value = true to rendered
        }
        val currentAlpha by animateFloatAsState(
          if (enabled) 0.48f else 1f, Os4Motion.stateSpring(), label = "extra-current-alpha",
        )
        val extraAlpha by animateFloatAsState(
          if (enabled) 1f else 0.72f, Os4Motion.stateSpring(), label = "extra-replacement-alpha",
        )
        val extraScale by animateFloatAsState(
          if (enabled) 1.05f else 0.96f, Os4Motion.stateSpring(), label = "extra-replacement-scale",
        )
        Card(Modifier.fillMaxWidth().animateItem(), insideMargin = PaddingValues(0.dp)) {
          ExtraIconsRow(
            Modifier.testTag("extra-icons.row.${icon.packageName}")
              .os4Clickable(enabled = interactive) { model.preferences.setExtraIconEnabled(icon, !enabled) }
              .heightIn(min = 66.dp)
              .padding(vertical = 10.dp),
            name = {
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
                if (isCustomized || isPreserved || !isInstalled) {
                  FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                  ) {
                    if (isCustomized) {
                      MetadataPill(stringResource(R.string.pack_completion_badge_customized), Os4BadgePalette.Purple)
                    } else if (isPreserved) {
                      MetadataPill(stringResource(R.string.pack_completion_badge_preserved), Os4BadgePalette.Blue)
                    }
                    if (!isInstalled) {
                      MetadataPill(
                        stringResource(R.string.extra_icons_not_installed),
                        MiuixTheme.colorScheme.onSurfaceSecondary,
                      )
                    }
                  }
                }
              }
            },
            current = {
              val artwork = currentArtwork
              Column(
                Modifier.graphicsLayer { alpha = currentAlpha },
                horizontalAlignment = Alignment.CenterHorizontally,
              ) {
                ExtraArtwork(
                  if (artwork?.original == true) R.string.extra_icons_original else R.string.extra_icons_current,
                  artwork?.bitmap,
                  artwork == null,
                )
                if (artwork?.original == true) ExtraColumnTitle(R.string.extra_icons_original)
              }
            },
            extra = {
              Box(Modifier.graphicsLayer {
                alpha = extraAlpha
                scaleX = extraScale
                scaleY = extraScale
              }) {
                ExtraArtwork(R.string.extra_icons_title, extraArtwork.second, !extraArtwork.first)
              }
            },
            toggle = {
              val description = stringResource(R.string.extra_icons_enable, name)
              Switch(
                checked = enabled,
                enabled = interactive,
                modifier = Modifier.heightIn(min = 48.dp)
                  .testTag("extra-icons.enable.${icon.packageName}")
                  .semantics { contentDescription = description },
                onCheckedChange = { model.preferences.setExtraIconEnabled(icon, it) },
              )
            },
          )
        }
      }
    }
  }
}

private data class ExtraCurrentArtwork(val bitmap: Bitmap?, val original: Boolean)

private fun extraIconStyleLabel(style: ExtraIconStyle): Int = when (style) {
  ExtraIconStyle.COLOR_OS_CLASSIC_ART_PLUS -> R.string.extra_icons_style_coloros_classic_art_plus
  ExtraIconStyle.CLASSIC_ADAPTIVE -> R.string.extra_icons_style_classic_adaptive
}

private fun extraIconStyleSummary(style: ExtraIconStyle): Int = when (style) {
  ExtraIconStyle.COLOR_OS_CLASSIC_ART_PLUS -> R.string.extra_icons_style_coloros_classic_art_plus_summary
  ExtraIconStyle.CLASSIC_ADAPTIVE -> R.string.extra_icons_style_classic_adaptive_summary
}

@Composable
private fun ExtraIconsRow(
  modifier: Modifier,
  name: @Composable () -> Unit,
  current: @Composable () -> Unit,
  extra: @Composable () -> Unit,
  toggle: @Composable () -> Unit,
) {
  Row(
    modifier.fillMaxWidth().padding(horizontal = 14.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) { name() }
    Box(Modifier.widthIn(min = 56.dp), contentAlignment = Alignment.Center, content = { current() })
    Box(Modifier.widthIn(min = 56.dp), contentAlignment = Alignment.Center, content = { extra() })
    Box(Modifier.width(49.dp), contentAlignment = Alignment.Center, content = { toggle() })
  }
}

@Composable
private fun ExtraColumnTitle(label: Int, alignment: TextAlign = TextAlign.Center) {
  Text(
    stringResource(label),
    textAlign = alignment,
    style = MiuixTheme.textStyles.footnote2,
    color = MiuixTheme.colorScheme.onSurfaceSecondary,
  )
}

@Composable
private fun ExtraArtwork(label: Int, bitmap: Bitmap?, loading: Boolean) {
  val name = stringResource(label)
  IconPreviewArtworkFrame(Modifier.size(40.dp)) {
    Crossfade(
      targetState = bitmap to loading,
      modifier = Modifier.fillMaxSize(),
      animationSpec = tween(180),
      label = "extra-artwork",
    ) { (image, isLoading) ->
      Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
          image != null -> Image(
            remember(image) { image.asImageBitmap() },
            contentDescription = name,
            modifier = Modifier.fillMaxSize(),
          )
          isLoading -> {
            val status = stringResource(R.string.extra_icons_loading, name)
            Os4ShimmerPlaceholder(
              Modifier.fillMaxSize().clearAndSetSemantics { contentDescription = status },
              cornerRadius = 10.dp,
            )
          }
          else -> {
            val status = stringResource(R.string.extra_icons_unavailable, name)
            Text(
              "\u2014",
              Modifier.clearAndSetSemantics { contentDescription = status },
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
          }
        }
      }
    }
  }
}
