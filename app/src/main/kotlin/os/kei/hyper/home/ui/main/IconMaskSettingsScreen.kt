package os.kei.hyper.home.ui.main

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import os.kei.hyper.home.R
import os.kei.hyper.home.data.ColorOsStyle
import os.kei.hyper.home.data.IconMaskMode
import os.kei.hyper.home.iconpack.ColorOsFallbackRenderer
import os.kei.hyper.home.iconpack.CustomIconMask
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.iconpack.IconPackArtwork
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackEntry
import os.kei.hyper.home.iconpack.IconPackFormat
import os.kei.hyper.home.iconpack.IconPackPreviewRepository
import os.kei.hyper.home.iconpack.IconPackPreviews
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.iconpack.NativeAdaptiveIconMask
import os.kei.hyper.home.iconpack.NativeIconShapeConfig
import os.kei.hyper.home.iconpack.OriginalAppIcons
import os.kei.hyper.home.ui.components.BlurredBar
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.components.KeiHomeTopAppBar as TopAppBar
import os.kei.hyper.home.ui.components.Os4ActionDialog
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4DialogAction
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.Os4ShimmerPlaceholder
import os.kei.hyper.home.ui.components.Os4ViewTabs
import os.kei.hyper.home.ui.components.OverlaySpinnerPreference
import os.kei.hyper.home.ui.components.keiHomeTopBarScroll
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.os4InsetSurfaceColor
import os.kei.hyper.home.ui.components.os4SubtleBorderColor
import os.kei.hyper.home.ui.components.rememberKeiHomeBlurBackdrop
import os.kei.hyper.home.ui.components.rememberOs4PressSource
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.UsageHelp
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme
import os.kei.hyper.home.ui.components.toCachedImageVector

@Composable
internal fun IconMaskSettingsScreen(model: HomeViewModel, onBack: () -> Unit) {
  val controller = model.iconMasks
  val state by controller.state.collectAsStateWithLifecycle()
  val preferences by model.preferences.state.collectAsStateWithLifecycle()
  val packs by model.iconPacks.collectAsStateWithLifecycle()
  val runtime by model.runtime.collectAsStateWithLifecycle()
  val behavior = MiuixScrollBehavior()
  val backdrop = rememberKeiHomeBlurBackdrop()
  var actionHeight by remember { mutableIntStateOf(0) }
  var picking by rememberSaveable { mutableStateOf(false) }
  var pickerError by rememberSaveable { mutableStateOf(false) }
  val actionPadding = maxOf(100.dp, with(LocalDensity.current) { actionHeight.toDp() } + 24.dp)
  val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    picking = false
    if (uri != null) controller.importMask(uri)
  }
  val launchPicker = {
    if (!state.busy && !picking) {
      pickerError = false
      picking = true
      try {
        // File providers often expose transform_config.xml as application/octet-stream.
        picker.launch(arrayOf("*/*"))
      } catch (_: Exception) {
        picking = false
        pickerError = true
      }
    }
  }
  val activePackId = remember(runtime.report, packs.nativeAssociations, packs.nativeSources) {
    val localId = runtime.report?.iconTheme?.localId
    val associated = localId?.let { packs.nativeAssociations[it] ?: packs.nativeSources[it] }
    associated
  }
  LaunchedEffect(controller) { controller.load() }
  Scaffold(modifier = Modifier.testTag("icon-mask.page"), backdrop = backdrop, topBar = {
    BlurredBar(backdrop, backdrop != null) {
      TopAppBar(title = stringResource(R.string.icon_mask_title), scrollBehavior = behavior,
        color = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
        navigationIcon = {
          IconButton(onClick = onBack) {
            Icon(rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward, defaultSize = 28.dp), stringResource(R.string.pack_back))
          }
        },
        actions = {
          val maskHelp = listOf(
            stringResource(R.string.icon_mask_priority),
            stringResource(R.string.icon_mask_uncovered_note),
            stringResource(R.string.icon_mask_xml_note),
            stringResource(R.string.icon_mask_dynamic_note),
            stringResource(R.string.icon_mask_apply_note),
          ).joinToString("\n\n")
          os.kei.hyper.home.ui.components.Os4InfoPopup(
            title = stringResource(R.string.icon_mask_rules),
            summary = maskHelp,
            icon = MiuixIcons.Symbol.UsageHelp.toCachedImageVector(),
            presentation = os.kei.hyper.home.ui.components.Os4InfoPresentation.Auto,
          )
        })
    }
  }, floatingActionButton = {
    PageActionFab(stringResource(R.string.icon_mask_import), actionIcon(PageActionIcon.IMPORT),
      modifier = Modifier.testTag("icon-mask.import"), enabled = !state.busy && !picking,
      busy = state.operation == IconMaskOperation.IMPORT || picking,
      description = stringResource(R.string.icon_mask_import_description),
      onHeightChanged = { actionHeight = it }, onClick = launchPicker)
  }) { insets ->
    Box(Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)) {
      Column(Modifier.fillMaxSize().keiHomeTopBarScroll(behavior)
        .verticalScroll(rememberScrollState(), overscrollEffect = null).padding(
          start = 16.dp, end = 16.dp, top = insets.calculateTopPadding() + 8.dp,
          bottom = insets.calculateBottomPadding() + actionPadding + 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        IconMaskSettingsContent(
          state = state,
          mode = preferences.iconMaskMode,
          onSelectMode = model.preferences::setIconMaskMode,
          onRequestImport = launchPicker,
          onReset = controller::reset,
          pickerError = pickerError,
          comparison = {
            MaskIconComparison(
              catalog = packs,
              repository = model.packPreviews,
              custom = state.custom,
              activeMode = preferences.iconMaskMode,
              activePackId = activePackId,
              preferredColorOsStyle = preferences.colorOsStyle,
            )
          },
        )
      }
    }
  }
}

@Composable
internal fun IconMaskSettingsContent(
  state: IconMaskState,
  mode: IconMaskMode,
  onSelectMode: (IconMaskMode) -> Unit,
  onRequestImport: () -> Unit = {},
  onReset: () -> Unit,
  pickerError: Boolean = false,
  comparison: @Composable () -> Unit = {},
) {
  var confirmRemove by rememberSaveable { mutableStateOf(false) }
  val colors = MiuixTheme.colorScheme
  val effectiveMode = if (mode == IconMaskMode.CUSTOM && state.custom == null) IconMaskMode.AUTO else mode
  val previewPath = when (effectiveMode) {
    IconMaskMode.CUSTOM -> state.custom?.pathData ?: state.defaultPathData
    IconMaskMode.AUTO, IconMaskMode.HYPER_OS4 -> state.defaultPathData
    IconMaskMode.OFF -> null
  }
  val activeTitle = when (effectiveMode) {
    IconMaskMode.AUTO -> stringResource(R.string.icon_mask_mode_auto)
    IconMaskMode.HYPER_OS4 -> stringResource(R.string.icon_mask_mode_hyperos4)
    IconMaskMode.CUSTOM -> stringResource(R.string.icon_mask_mode_custom)
    IconMaskMode.OFF -> stringResource(R.string.icon_mask_mode_off)
  }
  val activeSummary = when (effectiveMode) {
    IconMaskMode.AUTO -> stringResource(R.string.icon_mask_mode_auto_summary)
    IconMaskMode.HYPER_OS4 -> stringResource(R.string.icon_mask_mode_hyperos4_summary)
    IconMaskMode.CUSTOM -> state.custom?.let { stringResource(R.string.icon_mask_mode_custom_summary_file, it.name) }
      ?: stringResource(R.string.icon_mask_mode_custom_summary_empty)
    IconMaskMode.OFF -> stringResource(R.string.icon_mask_mode_off_summary)
  }

  Card(Modifier.fillMaxWidth().os4ContentSize().testTag("icon-mask.status"), insideMargin = PaddingValues(16.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        MaskShapePreview(previewPath)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(activeTitle, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() })
          Text(
            activeSummary,
            style = MiuixTheme.textStyles.body2,
            color = colors.onSurfaceSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = if (effectiveMode == IconMaskMode.CUSTOM && state.custom != null) {
              Modifier.testTag("icon-mask.filename")
            } else Modifier,
          )
          if (state.busy) {
            Text(stringResource(R.string.icon_mask_working), style = MiuixTheme.textStyles.footnote1,
              color = colors.primary)
          }
        }
      }
      Os4AnimatedVisibility(state.busy) {
        LinearProgressIndicator(Modifier.fillMaxWidth().testTag("icon-mask.progress"))
      }
    }
  }

  val errorText = when {
    state.error == IconMaskOperation.IMPORT -> R.string.icon_mask_import_failed
    state.error == IconMaskOperation.RESET -> R.string.icon_mask_reset_failed
    state.error == IconMaskOperation.LOAD -> R.string.icon_mask_load_failed
    pickerError -> R.string.icon_mask_picker_failed
    else -> null
  }
  Os4AnimatedVisibility(errorText != null) {
    errorText?.let { res ->
      Card(Modifier.fillMaxWidth().testTag("icon-mask.error"), insideMargin = PaddingValues(16.dp)) {
        Text(stringResource(res), color = colors.error, style = MiuixTheme.textStyles.body2)
      }
    }
  }

  SmallTitle(stringResource(R.string.icon_mask_behavior))
  Card(Modifier.fillMaxWidth().os4ContentSize().selectableGroup(), insideMargin = PaddingValues(0.dp)) {
    val customSummary = state.custom?.let { stringResource(R.string.icon_mask_mode_custom_summary_file, it.name) }
      ?: stringResource(R.string.icon_mask_mode_custom_summary_empty)
    MaskModeOption(
      title = stringResource(R.string.icon_mask_mode_auto),
      summary = stringResource(R.string.icon_mask_mode_auto_summary),
      selected = effectiveMode == IconMaskMode.AUTO,
      enabled = !state.busy,
      tag = "icon-mask.mode.auto",
      onClick = { onSelectMode(IconMaskMode.AUTO) },
    )
    Os4InsetDivider(start = 16.dp)
    MaskModeOption(
      title = stringResource(R.string.icon_mask_mode_hyperos4),
      summary = stringResource(R.string.icon_mask_mode_hyperos4_summary),
      selected = effectiveMode == IconMaskMode.HYPER_OS4,
      enabled = !state.busy,
      tag = "icon-mask.mode.hyperos4",
      onClick = { onSelectMode(IconMaskMode.HYPER_OS4) },
    )
    Os4InsetDivider(start = 16.dp)
    MaskModeOption(
      title = stringResource(R.string.icon_mask_mode_custom),
      summary = customSummary,
      selected = effectiveMode == IconMaskMode.CUSTOM,
      enabled = !state.busy,
      tag = "icon-mask.mode.custom",
      onClick = { if (state.custom == null) onRequestImport() else onSelectMode(IconMaskMode.CUSTOM) },
    )
    Os4AnimatedVisibility(state.custom != null) {
      state.custom?.let { imported ->
        Column {
          Os4InsetDivider(start = 16.dp)
          val removePress = rememberOs4PressSource()
          BasicComponent(
            title = stringResource(R.string.icon_mask_remove_custom),
            summary = stringResource(R.string.icon_mask_remove_custom_summary, imported.name),
            enabled = !state.busy,
            holdDownState = confirmRemove,
            interactionSource = removePress,
            onClick = { confirmRemove = true },
            endActions = {
              Icon(actionIcon(PageActionIcon.CLEAR), null, Modifier.size(20.dp), tint = colors.error)
            },
            modifier = Modifier.glassPress(removePress, !state.busy).testTag("icon-mask.restore"),
          )
        }
      }
    }
    Os4InsetDivider(start = 16.dp)
    MaskModeOption(
      title = stringResource(R.string.icon_mask_mode_off),
      summary = stringResource(R.string.icon_mask_mode_off_summary),
      selected = effectiveMode == IconMaskMode.OFF,
      enabled = !state.busy,
      tag = "icon-mask.mode.off",
      onClick = { onSelectMode(IconMaskMode.OFF) },
    )
  }

  comparison()

  Os4ActionDialog(show = confirmRemove,
    onDismissRequest = { confirmRemove = false },
    title = stringResource(R.string.icon_mask_restore_question),
    summary = stringResource(R.string.icon_mask_restore_note),
    icon = actionIcon(PageActionIcon.CLEAR),
    actions = listOf(
      Os4DialogAction(stringResource(R.string.icon_mask_cancel), onClick = { confirmRemove = false },
        tag = "icon-mask.restore-cancel"),
      Os4DialogAction(stringResource(R.string.icon_mask_remove_custom),
        onClick = { confirmRemove = false; onReset() },
        role = GlassDialogButtonRole.Destructive, enabled = state.custom != null && !state.busy,
        tag = "icon-mask.restore-confirm")))
}

@Composable
private fun MaskModeOption(
  title: String,
  summary: String,
  selected: Boolean,
  enabled: Boolean,
  tag: String,
  onClick: () -> Unit,
) {
  val press = rememberOs4PressSource()
  val tint by animateColorAsState(
    if (selected) MiuixTheme.colorScheme.primary else Color.Transparent,
    Os4Motion.colorSpring(),
    label = "mask-mode-check",
  )
  BasicComponent(
    title = title,
    summary = summary,
    enabled = enabled,
    interactionSource = press,
    onClick = onClick,
    endActions = {
      if (selected) {
        Icon(rememberSymbolPainter(MiuixIcons.Symbol.Ok, defaultSize = 28.dp), null, Modifier.size(20.dp), tint = tint)
      }
    },
    modifier = Modifier.glassPress(press, enabled).semantics {
      role = Role.RadioButton
      this.selected = selected
    }.testTag(tag),
  )
}

@Composable
private fun MaskIconComparison(
  catalog: IconPacksUiState,
  repository: IconPackPreviewRepository,
  custom: CustomIconMask?,
  activeMode: IconMaskMode,
  activePackId: String?,
  preferredColorOsStyle: ColorOsStyle,
) {
  val context = LocalContext.current
  val packs = remember(SnapshotIdentity(catalog.packs)) {
    val withEntries = catalog.packs.filter { it.pack.entries.isNotEmpty() }
    val seenColorOsStyles = hashSetOf<String>()
    val deduped = mutableListOf<IconPackCardData>()
    val byColorOsStyle = withEntries.filter { it.pack.colorOsProfile != null }
      .groupBy { it.pack.colorOsProfile!!.style }
    for (card in withEntries) {
      val profile = card.pack.colorOsProfile
      if (profile == null) {
        deduped += card
      } else if (seenColorOsStyles.add(profile.style)) {
        val group = byColorOsStyle[profile.style].orEmpty()
        val chosen = group.firstOrNull { it.pack.id == activePackId }
          ?: group.firstOrNull { it.pack.colorOsProfile?.artPlus == true }
          ?: card
        deduped += chosen
      }
    }
    deduped
  }
  val previewRevision by repository.revision.collectAsStateWithLifecycle()
  val defaultSelectedId = remember(packs, activePackId, preferredColorOsStyle) {
    packs.firstOrNull { it.pack.id == activePackId }?.pack?.id
      ?: packs.firstOrNull { it.pack.colorOsProfile?.style == preferredColorOsStyle.artworkKey }?.pack?.id
      ?: packs.firstOrNull()?.pack?.id
  }
  var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
  val resolvedId = selectedId?.takeIf { id -> packs.any { it.pack.id == id } } ?: defaultSelectedId
  val selectedIndex = packs.indexOfFirst { it.pack.id == resolvedId }.coerceAtLeast(0)
  val selected = packs.getOrNull(selectedIndex)
  val darkFromSystem = LocalKeiHomeDarkTheme.current
  var darkOverride by rememberSaveable { mutableStateOf<Boolean?>(null) }
  val dark = darkOverride ?: darkFromSystem
  val effectiveActiveMode = if (activeMode == IconMaskMode.CUSTOM && custom == null) IconMaskMode.AUTO else activeMode

  val originalPolicy = remember { IconMaskPolicy.original() }
  val hyperOs4Policy = remember { IconMaskPolicy.forceHyperOs4() }
  val customPolicy = remember(custom) { custom?.let { IconMaskPolicy(IconMaskMode.CUSTOM, it) } }
  val columns = remember(customPolicy) {
    buildList {
      add(ComparisonColumn(R.string.icon_mask_compare_original, originalPolicy, IconMaskMode.OFF))
      add(ComparisonColumn(R.string.icon_mask_compare_hyperos4, hyperOs4Policy, IconMaskMode.HYPER_OS4))
      customPolicy?.let { add(ComparisonColumn(R.string.icon_mask_compare_custom, it, IconMaskMode.CUSTOM)) }
    }
  }

  SmallTitle(stringResource(R.string.icon_mask_comparison))
  Card(Modifier.fillMaxWidth().os4ContentSize().testTag("icon-mask.comparison"), insideMargin = PaddingValues(0.dp)) {
    Crossfade(targetState = selected == null, animationSpec = tween(200), label = "icon-mask-comparison") { empty ->
      if (empty) {
        Text(stringResource(if (catalog.loading) R.string.icon_mask_catalog_loading else R.string.icon_mask_no_packs),
          modifier = Modifier.padding(16.dp), style = MiuixTheme.textStyles.body2,
          color = MiuixTheme.colorScheme.onSurfaceSecondary)
      } else {
        val currentSelected = selected ?: return@Crossfade
        val items = packs.map { card ->
          val profile = card.pack.colorOsProfile
          val label = if (profile != null) {
            val styleEnum = ColorOsStyle.entries.firstOrNull { it.key == profile.style && !it.usesMonet }
            if (styleEnum != null) "ColorOS · ${stringResource(colorOsStyleLabel(styleEnum))}" else card.pack.displayName
          } else card.pack.displayName
          DropdownItem(text = label)
        }
        val hasLegacyTransforms by produceState(false, currentSelected.pack.id) {
          value = withContext(Dispatchers.IO) { packHasLegacyTransforms(currentSelected.pack) }
        }
        val launcherActivities by produceState<List<ActivityInfo>?>(null, context) {
          value = withContext(Dispatchers.IO) { queryLauncherActivities(context) }
        }
        val adaptiveBgCache = remember { ConcurrentHashMap<String, Boolean>() }
        val uncoveredSample by produceState(
          UncoveredSampleState(loaded = false, target = null),
          currentSelected.pack.id,
          launcherActivities,
        ) {
          val activities = launcherActivities ?: return@produceState
          val found = withContext(Dispatchers.IO) {
            findUncoveredFullBleedApp(context, currentSelected.pack, activities, adaptiveBgCache)
          }
          value = UncoveredSampleState(loaded = true, target = found)
        }
        val coveredSamples = remember(currentSelected) {
          val profile = currentSelected.pack.colorOsProfile
          val pool = (currentSelected.previewEntries + currentSelected.pack.entries).distinctBy { it.key }
          val prioritized = if (profile != null && profile.unmaskedPaths.isNotEmpty()) {
            pool.sortedByDescending { entry ->
              val archive = entry.light as? IconPackArtwork.Archive
              archive?.variants?.any { it.path in profile.unmaskedPaths } == true
            }
          } else pool
          prioritized.take(2)
        }
        Column {
          OverlaySpinnerPreference(title = stringResource(R.string.icon_mask_compare_pack),
            items = items, selectedIndex = selectedIndex, enabled = packs.size > 1,
            modifier = Modifier.testTag("icon-mask.pack"),
            onSelectedIndexChange = { index -> packs.getOrNull(index)?.let { selectedId = it.pack.id } })
          Os4ViewTabs(items = listOf(stringResource(R.string.monet_preview_light),
            stringResource(R.string.monet_preview_dark)), selectedIndex = if (dark) 1 else 0,
            onSelect = { darkOverride = it == 1 },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).testTag("icon-mask.compare-dark"))
          Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(
              Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                .padding(bottom = 12.dp),
              verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                columns.forEach { column ->
                  val isHighlighted = when (effectiveActiveMode) {
                    IconMaskMode.OFF -> column.mode == IconMaskMode.OFF
                    IconMaskMode.HYPER_OS4, IconMaskMode.AUTO -> column.mode == IconMaskMode.HYPER_OS4
                    IconMaskMode.CUSTOM -> column.mode == IconMaskMode.CUSTOM
                  }
                  Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                      stringResource(column.labelRes),
                      style = MiuixTheme.textStyles.footnote1,
                      fontWeight = if (isHighlighted) FontWeight.SemiBold else FontWeight.Medium,
                      color = if (isHighlighted) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                      textAlign = TextAlign.Center,
                    )
                  }
                }
              }

              // Row 1: high-signal uncovered full-bleed app showing true mask & ColorOS fallback difference.
              Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                UncoveredComparisonRow(
                  pack = currentSelected.pack,
                  target = uncoveredSample.target,
                  targetLoaded = uncoveredSample.loaded,
                  columns = columns,
                  dark = dark,
                )
                val uncoveredLabel = when {
                  !uncoveredSample.loaded -> stringResource(R.string.icon_mask_compare_row_sample)
                  uncoveredSample.target != null ->
                    stringResource(R.string.icon_mask_compare_row_uncovered, uncoveredSample.target!!.packageName)
                  else -> stringResource(R.string.icon_mask_compare_row_sample)
                }
                Text(
                  uncoveredLabel,
                  style = MiuixTheme.textStyles.footnote2,
                  color = MiuixTheme.colorScheme.onSurfaceSecondary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  textAlign = TextAlign.Center,
                  modifier = Modifier.fillMaxWidth(),
                )
              }

              coveredSamples.forEach { entry ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    columns.forEachIndexed { index, column ->
                      val label = stringResource(column.labelRes)
                      Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        MaskComparisonIcon(
                          pack = currentSelected.pack,
                          entry = entry,
                          repository = repository,
                          policy = column.policy,
                          dark = dark,
                          label = label,
                          revision = previewRevision,
                          modifier = Modifier.testTag("icon-mask.compare.$index.${entry.key}"),
                        )
                      }
                    }
                  }
                  val coveredPkg = entry.component?.packageName ?: entry.nativeName ?: entry.key
                  Text(
                    stringResource(R.string.icon_mask_compare_row_covered, coveredPkg),
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                  )
                }
              }

              Os4AnimatedVisibility(hasLegacyTransforms) {
                Text(
                  stringResource(R.string.icon_mask_compare_legacy),
                  style = MiuixTheme.textStyles.footnote1,
                  color = MiuixTheme.colorScheme.onSurfaceSecondary,
                )
              }
            }
          }
        }
      }
    }
  }
}

private data class ComparisonColumn(
  val labelRes: Int,
  val policy: IconMaskPolicy,
  val mode: IconMaskMode,
)

private data class UncoveredSampleState(
  val loaded: Boolean,
  val target: IconPackComponent?,
)

@Composable
private fun UncoveredComparisonRow(
  pack: IconPackDescriptor,
  target: IconPackComponent?,
  targetLoaded: Boolean,
  columns: List<ComparisonColumn>,
  dark: Boolean,
) {
  val context = LocalContext.current
  val sizePx = with(LocalDensity.current) { 50.dp.roundToPx() }.coerceIn(32, 192)
  val images by produceState<Map<IconMaskMode, ImageBitmap>?>(
    null,
    pack.id,
    target,
    targetLoaded,
    columns,
    dark,
    sizePx,
  ) {
    if (!targetLoaded) {
      value = null
      return@produceState
    }
    value = withContext(Dispatchers.IO) {
      val profile = pack.colorOsProfile
      val sources = ColorOsFallbackRenderer.Sources(context)
      var sharedUnmasked: Bitmap? = null
      var sharedUnmaskedComputed = false
      var sharedUnmaskedReferenced = false
      fun unmaskedBase(): Bitmap? {
        if (!sharedUnmaskedComputed) {
          sharedUnmaskedComputed = true
          if (target != null) {
            sharedUnmasked = if (profile != null) {
              ColorOsFallbackRenderer(context, style = profile.style, sources = sources, useStyleGeometry = false)
                .render(target, dark, sizePx, mask = null)
            } else {
              OriginalAppIcons.render(context, target, sizePx, dark, mask = null)
            }
          }
        }
        return sharedUnmasked
      }
      val rendered = LinkedHashMap<IconMaskMode, ImageBitmap>(columns.size)
      try {
        for (column in columns) {
          val resolvedMask = column.policy.resolve(null)
          val columnBitmap = if (target != null && profile != null && !column.policy.enabled) {
            val colorOsMask = runCatching {
              when (val src = pack.source) {
                is IconPackSource.Builtin -> src.record.read(profile.maskPath, 4 * 1024 * 1024)
                else -> profile.read(profile.maskPath)
              }.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            }.getOrNull()
            try {
              ColorOsFallbackRenderer(context, style = profile.style, sources = sources, useStyleGeometry = true)
                .render(target, dark, sizePx, mask = colorOsMask)
            } finally {
              colorOsMask?.recycle()
            }
          } else {
            unmaskedBase()?.let { base ->
              IconMaskPolicy.clipIfExceeds(base, resolvedMask, recycleSource = false)
            }
          } ?: syntheticFullBleedSample(sizePx, dark, resolvedMask, profile?.style, !column.policy.enabled)
          if (columnBitmap === sharedUnmasked) {
            sharedUnmaskedReferenced = true
          }
          rendered[column.mode] = columnBitmap.asImageBitmap()
        }
      } finally {
        if (!sharedUnmaskedReferenced) sharedUnmasked?.recycle()
      }
      rendered
    }
  }
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    columns.forEachIndexed { index, column ->
      val label = stringResource(column.labelRes)
      Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
        ComparisonTile(
          image = images?.get(column.mode),
          loading = images == null,
          dark = dark,
          label = label,
          modifier = Modifier.testTag("icon-mask.compare.uncovered.$index"),
        )
      }
    }
  }
}

@Composable
internal fun MaskComparisonIcon(
  pack: IconPackDescriptor,
  entry: IconPackEntry,
  repository: IconPackPreviewRepository,
  policy: IconMaskPolicy,
  dark: Boolean,
  label: String,
  revision: Int,
  modifier: Modifier,
) {
  val configuration = LocalConfiguration.current.toString()
  val sizePx = with(LocalDensity.current) { 50.dp.roundToPx() }.coerceIn(32, 192)
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val preview by produceState<IconPackPreviews?>(null, pack, entry, policy, configuration, sizePx, lifecycle, revision) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      value = try {
        repository.load(pack, entry, sizePx = sizePx, maskPolicy = policy, preservedPackages = emptySet())
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        IconPackPreviews()
      }
      awaitCancellation()
    }
  }
  val artwork = if (dark) preview?.dark else preview?.light
  val bitmap = remember(artwork) { artwork?.asImageBitmap() }
  ComparisonTile(bitmap, preview == null, dark, label, modifier)
}

@Composable
private fun ComparisonTile(
  image: ImageBitmap?,
  loading: Boolean,
  dark: Boolean,
  label: String,
  modifier: Modifier,
) {
  val tileBg by animateColorAsState(
    if (dark) Color(0xff232428) else Color(0xffeceff5),
    Os4Motion.colorSpring(),
    label = "mask-compare-bg",
  )
  // No clip or shape is added by the UI: every column shows the shared renderer's output.
  Box(
    modifier.size(56.dp)
      .background(tileBg)
      .then(
        if (!dark) Modifier.squircleBorder(0.5.dp, Color(0xFF1F2430).copy(alpha = 0.10f), 0.dp)
        else Modifier,
      ),
    contentAlignment = Alignment.Center,
  ) {
    Crossfade(targetState = image to loading, animationSpec = tween(180), label = "mask-compare-icon") { (bmp, isLoading) ->
      Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
          bmp != null -> Image(bmp, label, Modifier.size(50.dp))
          isLoading -> Os4ShimmerPlaceholder(Modifier.size(44.dp), cornerRadius = 10.dp)
          else -> Text(stringResource(R.string.icon_mask_compare_unavailable),
            style = MiuixTheme.textStyles.footnote2, color = if (dark) Color(0xFFDCE0EA) else Color(0xFF4A4D55))
        }
      }
    }
  }
}

private fun packHasLegacyTransforms(pack: IconPackDescriptor): Boolean {
  if (pack.format != IconPackFormat.MIUI_MTZ && pack.format != IconPackFormat.MIUI_ICONS) return false
  return try {
    when (val source = pack.source) {
      is IconPackSource.Builtin -> NativeIconShapeConfig.hasLegacyStyle(source.record.paths.asSequence())
      is IconPackSource.Generated -> ZipFile(source.file).use { zip ->
        NativeIconShapeConfig.hasLegacyStyle(zip.entries().asSequence().filterNot { it.isDirectory }.map { it.name })
      }
      is IconPackSource.Imported -> {
        val file = if (pack.format == IconPackFormat.MIUI_MTZ) source.record.iconsFile else source.record.originalFile
        file?.takeIf { it.isFile }?.let {
          ZipFile(it).use { zip ->
            NativeIconShapeConfig.hasLegacyStyle(zip.entries().asSequence().filterNot { it.isDirectory }.map { it.name })
          }
        } ?: false
      }
      is IconPackSource.Installed -> false
    }
  } catch (_: Exception) {
    false
  }
}

private fun queryLauncherActivities(context: android.content.Context): List<ActivityInfo> {
  val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
  return runCatching {
    context.packageManager.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0))
  }.getOrNull().orEmpty().mapNotNull { it.activityInfo }
}

private fun findUncoveredFullBleedApp(
  context: android.content.Context,
  pack: IconPackDescriptor,
  activities: List<ActivityInfo>,
  adaptiveBgCache: ConcurrentHashMap<String, Boolean>,
): IconPackComponent? {
  val pm = context.packageManager
  val coveredPkgs = pack.entries.mapNotNullTo(hashSetOf()) {
    it.component?.packageName ?: it.nativeName?.substringBefore('#')
  }
  for (info in activities) {
    val pkg = info.packageName ?: continue
    if (pkg in coveredPkgs || pkg == context.packageName) continue
    if (ColorOsFallbackRenderer.dynamicReason(pkg, info.metaData) != null) continue
    val key = "$pkg/${info.name}"
    val hasAdaptiveBg = adaptiveBgCache.getOrPut(key) {
      val drawable = runCatching { info.loadIcon(pm) }.getOrNull()
      drawable is AdaptiveIconDrawable && drawable.background != null
    }
    if (hasAdaptiveBg) {
      return IconPackComponent(pkg, info.name)
    }
  }
  return null
}

private fun syntheticFullBleedSample(
  sizePx: Int,
  dark: Boolean,
  mask: NativeAdaptiveIconMask?,
  colorOsStyle: String?,
  useStyleGeometry: Boolean,
): Bitmap {
  val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bitmap)
  val top = if (dark) android.graphics.Color.rgb(44, 102, 188) else android.graphics.Color.rgb(66, 138, 245)
  val bottom = if (dark) android.graphics.Color.rgb(26, 62, 128) else android.graphics.Color.rgb(38, 96, 212)
  val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    shader = LinearGradient(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), top, bottom, Shader.TileMode.CLAMP)
  }
  val bounds = if (useStyleGeometry && colorOsStyle == "material") {
    val inset = sizePx * 0.08125f
    android.graphics.RectF(inset, inset, sizePx - inset, sizePx - inset)
  } else {
    android.graphics.RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat())
  }
  canvas.drawRect(bounds, bgPaint)
  val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = if (dark) android.graphics.Color.argb(230, 224, 236, 255) else android.graphics.Color.WHITE
  }
  canvas.drawCircle(sizePx / 2f, sizePx / 2f, bounds.width() * 0.22f, fgPaint)
  return if (mask != null) IconMaskPolicy.clipIfExceeds(bitmap, mask) else bitmap
}

@Composable
private fun MaskShapePreview(pathData: String?) {
  val mask = remember(pathData) {
    pathData?.let { runCatching { NativeAdaptiveIconMask.fromPathData("mask-settings-preview", it) }.getOrNull() }
  }
  val color = MiuixTheme.colorScheme.primary
  val description = stringResource(R.string.icon_mask_shape)
  val borderColor = os4SubtleBorderColor(alphaLight = 0.10f, alphaDark = 0.08f)
  Box(Modifier.size(72.dp).squircleBackground(os4InsetSurfaceColor(), 16.dp)
    .squircleBorder(0.5.dp, borderColor, 16.dp)
    .testTag("icon-mask.shape").semantics { contentDescription = description },
    contentAlignment = Alignment.Center) {
    Crossfade(targetState = mask, animationSpec = tween(200), label = "mask-shape-preview") { activeMask ->
      Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (activeMask != null) Canvas(Modifier.size(56.dp)) {
          val path = activeMask.pathForBounds(Rect(0, 0, size.width.toInt(), size.height.toInt())).asComposePath()
          drawPath(path, Brush.linearGradient(listOf(color, color.copy(alpha = 0.45f))))
        }
        else Text(stringResource(R.string.icon_mask_shape_unavailable),
          style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceSecondary,
          modifier = Modifier.padding(8.dp))
      }
    }
  }
}
