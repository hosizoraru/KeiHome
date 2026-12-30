package os.kei.hyper.home.ui.main

import android.graphics.Bitmap
import android.text.format.Formatter
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import os.kei.hyper.home.R
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackEntry
import os.kei.hyper.home.iconpack.IconPackFormat
import os.kei.hyper.home.iconpack.IconPackPreviewRepository
import os.kei.hyper.home.iconpack.IconPackPreviews
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.iconpack.effectiveDarkIconDimming
import os.kei.hyper.home.iconpack.perfect.PerfectNightEngine
import os.kei.hyper.home.status.NativeIconImportReport
import os.kei.hyper.home.status.openNativeThemeDetail
import os.kei.hyper.home.ui.components.KeiHomeIconButton
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4ShimmerPlaceholder
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonColors
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun IconPackCard(
  card: IconPackCardData,
  previews: IconPackPreviewRepository,
  appearance: IconPackAppearance,
  nativeId: String?,
  current: Boolean,
  importing: Boolean,
  enabled: Boolean,
  result: NativeIconImportReport?,
  onImport: () -> Unit,
  onRecheck: () -> Unit,
  metadataContent: @Composable (() -> Unit)? = null,
  updateNeeded: Boolean = false,
  sourceUpdated: Boolean = false,
  onRemove: (() -> Unit)? = null,
  removeEnabled: Boolean = true,
  removing: Boolean = false,
  manualThemeFallback: Boolean = false,
  darkIconDimming: os.kei.hyper.home.data.DarkIconDimmingConfig = os.kei.hyper.home.data.DarkIconDimmingConfig.OFF,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val pack = card.pack
  val generated = pack.source is IconPackSource.Generated || result?.convertedReady == false
  val native = pack.format == IconPackFormat.MIUI_MTZ || pack.format == IconPackFormat.MIUI_ICONS
  val previewAppearance = if (native) IconPackAppearance.SYSTEM else appearance
  Card(modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(14.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val removingLabel = stringResource(R.string.pack_removing)
        Text(
          pack.displayName,
          style = MiuixTheme.textStyles.body1,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        if (onRemove != null) KeiHomeIconButton(
          onClick = onRemove,
          enabled = removeEnabled,
          modifier = Modifier.testTag("pack.remove.${pack.id}").semantics {
            if (removing) contentDescription = removingLabel
          },
        ) {
          Crossfade(targetState = removing, animationSpec = tween(160), label = "pack-remove-icon") { isRemoving ->
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
              if (isRemoving) CircularProgressIndicator(size = 20.dp, strokeWidth = 2.dp)
              else Icon(
                actionIcon(PageActionIcon.CLEAR),
                stringResource(R.string.pack_remove_named, pack.displayName),
                Modifier.size(22.dp),
                tint = MiuixTheme.colorScheme.error,
              )
            }
          }
        }
      }
      FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val installed = pack.source as? IconPackSource.Installed
        val imported = pack.source as? IconPackSource.Imported
        val generatedSource = pack.source as? IconPackSource.Generated
        val isGenerated = generatedSource != null || imported?.record?.generatedBy != null
        val source = stringResource(when {
          installed != null -> R.string.icon_pack_installed
          isGenerated -> R.string.icon_pack_generated
          pack.source is IconPackSource.Builtin -> R.string.pack_source_kind_builtin
          else -> R.string.icon_pack_imported
        })
        val version = (installed?.versionName ?: pack.description.version)?.trim()
          ?.takeUnless(os.kei.hyper.home.iconpack.KeiHomePackVersion::isPlaceholder)?.take(40)
        MetadataPill(if (version == null) source else "$source · $version", MiuixTheme.colorScheme.onSurfaceSecondary)
        val packTimestamp = (generatedSource?.createdAt ?: imported?.record?.importedAt ?: 0L).takeIf { it > 0L }
        if (packTimestamp != null) {
          val relative = dashboardRelativeTime(dashboardAgeMinutes(packTimestamp))
          MetadataPill(
            stringResource(if (isGenerated) R.string.pack_built_ago else R.string.pack_added_ago, relative),
            MiuixTheme.colorScheme.onSurfaceSecondary,
          )
        } else if (version == null && imported != null && pack.format != IconPackFormat.APK) {
          MetadataPill(stringResource(R.string.icon_pack_version_unspecified), MiuixTheme.colorScheme.onSurfaceSecondary)
        }
        (pack.source as? IconPackSource.Imported)?.record?.takeIf { pack.format != IconPackFormat.APK }?.let {
          MetadataPill(
            stringResource(R.string.icon_pack_local_storage_size, Formatter.formatFileSize(LocalContext.current, it.storedBytes)),
            MiuixTheme.colorScheme.onSurfaceSecondary,
          )
        }
        pack.description.author?.trim()?.takeIf { it.isNotEmpty() }?.let {
          MetadataPill(stringResource(R.string.pack_guidance_author, it), MiuixTheme.colorScheme.onSurfaceSecondary)
        }
        pack.description.designer?.trim()?.takeIf { it.isNotEmpty() && it != pack.description.author?.trim() }?.let {
          MetadataPill(stringResource(R.string.pack_guidance_designer, it), MiuixTheme.colorScheme.onSurfaceSecondary)
        }
        if (current) MetadataPill(stringResource(R.string.icon_pack_current), MiuixTheme.colorScheme.primary)
        val warningTint = Os4BadgePalette.Warning
        if (current && sourceUpdated) MetadataPill(
          stringResource(R.string.pack_source_updated_short),
          warningTint,
        ) else if (current && updateNeeded) MetadataPill(
          stringResource(R.string.pack_update_available_short),
          warningTint,
        )
        metadataContent?.invoke()
      }
      Text(
        stringResource(R.string.icon_pack_coverage, pack.entries.size, card.matchedApps),
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
      if (current && sourceUpdated) Text(
        stringResource(R.string.pack_source_updated_reapply_hint),
        style = MiuixTheme.textStyles.footnote1,
        color = Os4BadgePalette.Warning,
        modifier = Modifier.testTag("pack.source-updated.${pack.id}"),
      )
      if (pack.colorOsProfile != null) Text(
        stringResource(R.string.icon_pack_coloros_originals, card.originalApps, card.dynamicApps),
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
      val prioritizeUpdate = !generated && nativeId != null && current && updateNeeded
      val actionDescription = stringResource(when {
        nativeId != null && (generated || prioritizeUpdate) -> R.string.icon_pack_native_update
        nativeId != null -> R.string.icon_pack_native_open
        else -> R.string.icon_pack_native_import
      })
      val updateDescription = stringResource(R.string.icon_pack_native_update)
      val openDescription = stringResource(R.string.icon_pack_native_open)
      Row(
        Modifier.fillMaxWidth().testTag("pack.preview.actions"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        BoxWithConstraints(Modifier.weight(1f).testTag("pack.preview.strip")) {
          val count = ((maxWidth.value + 6f) / 38f).toInt().coerceIn(0, 6)
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            card.previewEntries.take(count).forEach { entry ->
              key(entry.key) {
                PackIconPair(pack, entry, previews, previewAppearance, Modifier.width(32.dp), compact = true,
                  darkIconDimming = darkIconDimming)
              }
            }
          }
        }
        Column(
          Modifier.widthIn(max = 192.dp).testTag("pack.actions"),
          horizontalAlignment = Alignment.End,
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          PackActionButton(
            stringResource(when {
              importing -> R.string.pack_action_importing_short
              nativeId != null && (generated || prioritizeUpdate) -> R.string.pack_action_update_short
              nativeId != null -> R.string.pack_action_apply_short
              else -> R.string.pack_action_import_short
            }),
            onClick = {
              // Generated packs retain their source ID while their content and native theme record change.
              if (nativeId == null || generated || prioritizeUpdate) onImport()
              else openNativeThemeDetail(context, nativeId)
            },
            modifier = Modifier.semantics { contentDescription = "${pack.displayName}: $actionDescription" },
            enabled = !importing && if (generated || prioritizeUpdate) enabled && (card.matchedApps > 0 ||
              pack.format == IconPackFormat.MIUI_MTZ || pack.format == IconPackFormat.MIUI_ICONS)
            else nativeId != null || (enabled && (card.matchedApps > 0 ||
              pack.format == IconPackFormat.MIUI_MTZ || pack.format == IconPackFormat.MIUI_ICONS)),
            primary = true,
            operation = when {
              nativeId == null -> PageActionIcon.IMPORT
              generated || prioritizeUpdate -> PageActionIcon.UPDATE
              else -> PageActionIcon.APPLY
            },
          )
          if (!generated && nativeId != null) {
            if (prioritizeUpdate) PackActionButton(
              stringResource(R.string.pack_action_apply_short),
              modifier = Modifier.semantics { contentDescription = "${pack.displayName}: $openDescription" },
              onClick = { openNativeThemeDetail(context, nativeId) },
              enabled = !importing,
              operation = PageActionIcon.APPLY,
            ) else PackActionButton(
              stringResource(R.string.pack_action_update_short),
              modifier = Modifier.semantics { contentDescription = "${pack.displayName}: $updateDescription" },
              onClick = onImport,
              enabled = enabled && !importing,
            )
          }
        }
      }
      Os4AnimatedVisibility(result != null && !result.imported) {
        result?.takeIf { !it.imported }?.let { failed ->
          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
              stringResource(failed.failureLabel()),
              style = MiuixTheme.textStyles.footnote2,
              color = if (failed.pending) MiuixTheme.colorScheme.onSurfaceSecondary else MiuixTheme.colorScheme.error,
            )
            val detail = failed.message?.trim()?.takeIf { it.isNotEmpty() }
            if (detail != null && !failed.pending) {
              Text(
                detail,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
              )
            }
            if (failed.pending) TextButton(stringResource(R.string.icon_pack_recheck), onClick = onRecheck)
          }
        }
      }
      val nativeLinkReport = result?.takeIf { it.imported && it.convertedReady == false }
      val detailLinkId = if (nativeLinkReport == null && manualThemeFallback && generated &&
        (result == null || result.imported)) nativeId else null
      Os4AnimatedVisibility(nativeLinkReport != null || detailLinkId != null) {
        if (nativeLinkReport != null) {
          NativeThemeLink(nativeLinkReport, autoApply = false, enabled = !importing, manualFallback = manualThemeFallback)
        } else if (detailLinkId != null) {
          NativeThemeDetailLink(detailLinkId, enabled = !importing)
        }
      }
    }
  }
}

internal fun NativeIconImportReport.failureLabel(): Int = when (status) {
  "IMPORTING", "UNCERTAIN" -> R.string.icon_pack_native_uncertain
  "UNSUPPORTED" -> R.string.icon_pack_native_unsupported
  "PREPARATION_FAILED" -> R.string.icon_pack_native_preparation_failed
  else -> R.string.icon_pack_native_failed
}

@Composable
internal fun PackActionButton(
  label: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  primary: Boolean = false,
  compact: Boolean = true,
  operation: PageActionIcon = PageActionIcon.UPDATE,
) {
  val colors = if (primary) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors()
  Button(
    onClick = onClick,
    modifier = modifier.os4ContentSize(),
    enabled = enabled,
    minWidth = if (compact) 0.dp else ButtonDefaults.MinWidth,
    minHeight = if (compact) 48.dp else ButtonDefaults.MinHeight,
    insideMargin = if (compact) PaddingValues(12.dp) else ButtonDefaults.InsideMargin,
    colors = ButtonColors(
      color = colors.color,
      disabledColor = colors.disabledColor,
      contentColor = colors.textColor,
      disabledContentColor = colors.disabledTextColor,
    ),
  ) {
    Icon(actionIcon(operation), null, Modifier.size(20.dp))
    Text(
      label,
      Modifier.padding(start = 8.dp),
      style = if (compact) MiuixTheme.textStyles.footnote1 else MiuixTheme.textStyles.button,
    )
  }
}

@Composable
internal fun PackIconPair(
  pack: IconPackDescriptor,
  entry: IconPackEntry,
  repository: IconPackPreviewRepository,
  appearance: IconPackAppearance,
  modifier: Modifier,
  compact: Boolean = false,
  distinctOnly: Boolean = false,
  darkIconDimming: os.kei.hyper.home.data.DarkIconDimmingConfig = os.kei.hyper.home.data.DarkIconDimmingConfig.OFF,
) {
  val configuration = LocalConfiguration.current.toString()
  val maskRevision by repository.revision.collectAsStateWithLifecycle()
  val preview by key(pack.id, pack.source, entry, configuration, compact, maskRevision) {
    produceState<IconPackPreviews?>(null) { value = repository.load(pack, entry, if (compact) 96 else 144) }
  }
  val lightArtwork = if (appearance.sourceDarkMode(false)) preview?.dark else preview?.light
  val darkArtwork = if (appearance.sourceDarkMode(true)) preview?.dark else preview?.light
  val effectiveDim = effectiveDarkIconDimming(pack, appearance, darkIconDimming)
  val hasDedicatedDark = appearance.normalized() != IconPackAppearance.LIGHT && (
    preview?.hasDedicatedDark ?: (
      entry.hasDedicatedNightArtwork() || pack.colorOsProfile?.isIntrinsicallyDark == true
    )
  )
  val darkNativelyDimmed = preview?.darkNativelyDimmed == true
  val useSemanticDark = effectiveDim.isAdaptive && !hasDedicatedDark && preview?.light != null
  val semanticDarkBitmap by produceState<ImageBitmap?>(null, preview?.light, useSemanticDark) {
    value = null
    if (useSemanticDark) value = renderSemanticDarkPreview(preview?.light)
  }
  val light = remember(lightArtwork) { lightArtwork?.asImageBitmap() }
  val dark = (if (useSemanticDark) semanticDarkBitmap else null) ?: remember(darkArtwork) { darkArtwork?.asImageBitmap() }
  val applyExtraDimFilter = if (useSemanticDark || (appearance.sourceDarkMode(true) && darkNativelyDimmed)) {
    false
  } else {
    appearance == IconPackAppearance.DIM_AT_NIGHT || effectiveDim.shouldDim(hasDedicatedDark)
  }
  val nightFilter = remember(applyExtraDimFilter) {
    if (applyExtraDimFilter) {
      ColorFilter.lighting(Color(IconPackAppearance.DIM_COLOR_MULTIPLY).copy(alpha = 1f), Color.Black)
    } else null
  }
  Column(
    modifier.testTag("pack.preview.pair"),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    val appearances = if (distinctOnly && !hasDedicatedDark && !darkNativelyDimmed && !applyExtraDimFilter && !useSemanticDark) {
      listOf(light to false)
    } else listOf(light to false, dark to true)
    val appDark = LocalKeiHomeDarkTheme.current
    appearances.forEach { (bitmap, isDark) ->
      val iconSize = if (compact) 32.dp else 50.dp
      val wellRadius = if (compact) 8.dp else 12.dp
      Crossfade(
        targetState = bitmap to (preview == null),
        modifier = Modifier.size(iconSize),
        animationSpec = tween(180),
        label = "pack-icon-pair",
      ) { (image, loading) ->
        Box(
          Modifier
            .fillMaxSize()
            .then(
              if (!appDark && image != null) {
                Modifier.squircleBorder(0.5.dp, Color(0xFF1F2430).copy(alpha = 0.10f), wellRadius)
              } else Modifier,
            ),
          contentAlignment = Alignment.Center,
        ) {
          when {
            image != null -> Image(
              image,
              stringResource(if (isDark) R.string.icon_pack_dark_preview else R.string.icon_pack_light_preview),
              Modifier.fillMaxSize(),
              colorFilter = if (isDark) nightFilter else null,
            )
            loading -> Os4ShimmerPlaceholder(Modifier.fillMaxSize(), cornerRadius = wellRadius)
            else -> Text("—", color = MiuixTheme.colorScheme.onSurfaceSecondary)
          }
        }
      }
    }
  }
}

@Composable
internal fun PackStyleThumbnail(
  pack: IconPackDescriptor,
  entry: IconPackEntry,
  repository: IconPackPreviewRepository,
  appearance: IconPackAppearance,
  darkIconDimming: os.kei.hyper.home.data.DarkIconDimmingConfig = os.kei.hyper.home.data.DarkIconDimmingConfig.OFF,
) {
  val configuration = LocalConfiguration.current
  val appDark = LocalKeiHomeDarkTheme.current
  val dark = appearance.sourceDarkMode(appDark)
  val maskRevision by repository.revision.collectAsStateWithLifecycle()
  val preview by key(pack.id, pack.source, entry, configuration.toString(), maskRevision) {
    produceState<IconPackPreviews?>(null) { value = repository.load(pack, entry, 144) }
  }
  val effectiveDim = effectiveDarkIconDimming(pack, appearance, darkIconDimming)
  val hasDedicatedDark = appearance.normalized() != IconPackAppearance.LIGHT && (
    preview?.hasDedicatedDark ?: (
      entry.hasDedicatedNightArtwork() || pack.colorOsProfile?.isIntrinsicallyDark == true
    )
  )
  val darkNativelyDimmed = preview?.darkNativelyDimmed == true
  val useSemanticDark = appDark && effectiveDim.isAdaptive && !hasDedicatedDark && preview?.light != null
  val semanticDarkBitmap by produceState<ImageBitmap?>(null, preview?.light, useSemanticDark) {
    value = null
    if (useSemanticDark) value = renderSemanticDarkPreview(preview?.light)
  }
  val dimFilter = remember(appDark, appearance, effectiveDim, hasDedicatedDark, darkNativelyDimmed, useSemanticDark) {
    val alreadyDimmed = dark && darkNativelyDimmed
    if (appDark && !useSemanticDark && !alreadyDimmed &&
      (appearance == IconPackAppearance.DIM_AT_NIGHT || effectiveDim.shouldDim(hasDedicatedDark))) {
      ColorFilter.lighting(Color(IconPackAppearance.DIM_COLOR_MULTIPLY).copy(alpha = 1f), Color.Black)
    } else null
  }
  val artwork = if (dark) preview?.dark else preview?.light
  val bitmap = (if (useSemanticDark) semanticDarkBitmap else null) ?: remember(artwork) { artwork?.asImageBitmap() }
  Crossfade(
    targetState = bitmap to (preview == null),
    modifier = Modifier.size(54.dp),
    animationSpec = tween(180),
    label = "pack-style-thumbnail",
  ) { (image, loading) ->
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      if (image != null) Image(
        image,
        null,
        Modifier.size(50.dp).then(
          if (!appDark) Modifier.squircleBorder(0.5.dp, Color(0xFF1F2430).copy(alpha = 0.10f), 12.dp)
          else Modifier,
        ),
        colorFilter = dimFilter,
      )
      else if (loading) Os4ShimmerPlaceholder(Modifier.size(46.dp), cornerRadius = 12.dp)
    }
  }
}

private val semanticDarkPreviewCache = LruCache<Long, ImageBitmap>(64)

private suspend fun renderSemanticDarkPreview(source: Bitmap?): ImageBitmap? {
  if (source == null || source.isRecycled || source.width !in 1..512 || source.height !in 1..512) return null
  val key = (System.identityHashCode(source).toLong() shl 32) or
    ((source.generationId.toLong() and 0xffffffffL))
  semanticDarkPreviewCache.get(key)?.let { return it }
  return withContext(Dispatchers.Default) {
    val w = source.width
    val h = source.height
    val pixels = IntArray(w * h)
    try {
      source.getPixels(pixels, 0, w, 0, 0, w, h)
    } catch (_: IllegalStateException) {
      return@withContext null
    }
    PerfectNightEngine.transformFlat(pixels, w, h, { coroutineContext.ensureActive() })
    Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888).asImageBitmap().also {
      semanticDarkPreviewCache.put(key, it)
    }
  }
}
