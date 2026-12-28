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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.text.Collator
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import os.kei.hyper.home.R
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.iconpack.ColorOsFallbackRenderer
import os.kei.hyper.home.iconpack.ExtraIcon
import os.kei.hyper.home.iconpack.ExtraIconStyle
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.IconPackFormat
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.iconpack.NativeAdaptiveIconMask
import os.kei.hyper.home.iconpack.NativeIconShapeConfig
import os.kei.hyper.home.iconpack.nativeLauncherIconNames
import os.kei.hyper.home.ui.components.BlurredBar
import os.kei.hyper.home.ui.components.IconPreviewArtworkFrame
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.components.KeiHomeTopAppBar as TopAppBar
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4DialogButton
import os.kei.hyper.home.ui.components.Os4DropdownPreference
import os.kei.hyper.home.ui.components.Os4IconBadge
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4LazyColumn
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.Os4ShimmerPlaceholder
import os.kei.hyper.home.ui.components.Os4ViewTabs
import os.kei.hyper.home.ui.components.OverlayIconCascadingDropdownMenu
import os.kei.hyper.home.ui.components.keiHomeTopBarScroll
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.rememberKeiHomeBlurBackdrop
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.DisplayBrightness
import top.yukonga.miuix.kmp.icon.symbol.Filter
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Sort1
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.foundation.clickable

@Composable
internal fun ExtraIconsScreen(model: HomeViewModel, onBack: () -> Unit) {
  val prefs by model.preferences.state.collectAsStateWithLifecycle()
  val packs by model.iconPacks.collectAsStateWithLifecycle()
  val custom by model.customIcons.state.collectAsStateWithLifecycle()
  val installed by model.apps.collectAsStateWithLifecycle()
  val source by model.browserSource.collectAsStateWithLifecycle()
  val masks by model.iconMasks.state.collectAsStateWithLifecycle()
  val updateNeeded by model.iconPackUpdateNeeded.collectAsStateWithLifecycle()
  val currentFingerprint by model.currentPackBuildFingerprint.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.runtime.collectAsStateWithLifecycle()
  val context = LocalContext.current.applicationContext
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val locales = LocalConfiguration.current.locales.toLanguageTags()
  val primaryLocale = LocalLocale.current.platformLocale
  val collator = remember(primaryLocale) { Collator.getInstance(primaryLocale) }

  LaunchedEffect(model, lifecycle, locales) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      coroutineScope {
        launch { model.observePage(3, locales) }
        model.observeFallbackResources(pageObserved = true)
      }
    }
  }

  val renderer = remember(context, installed.previewGeneration) { ColorOsFallbackRenderer(context) }
  val maskState by produceState<Pair<Boolean, NativeAdaptiveIconMask?>>(
    false to null,
    context,
    source?.revision,
    prefs.iconMaskMode,
    masks.custom?.digest,
  ) {
    val resolved = withContext(Dispatchers.IO) {
      val pack = source?.pack
      val record = (pack?.source as? IconPackSource.Imported)?.record
      val file = if (pack?.format == IconPackFormat.MIUI_MTZ) record?.iconsFile else record?.originalFile
      val (configBytes, legacyStyle) = file?.takeIf { it.isFile }?.let {
        runCatching { ZipFile(it).use(NativeIconShapeConfig::source) }.getOrNull()
      } ?: NativeIconShapeConfig.Source(null, false)
      IconMaskPolicy.snapshot(context, prefs.iconMaskMode).resolve(configBytes, legacyStyle)
    }
    value = true to resolved
  }

  val installedByPkg = remember(installed.capabilities) {
    installed.capabilities.orEmpty().associateBy { it.packageName }
  }
  val customizedPkgs = remember(SnapshotIdentity(custom.selections)) {
    custom.selections.mapTo(hashSetOf()) { it.packageName }
  }
  val installedLoaded = installed.capabilities != null
  val installedExtraPkgs = remember(installedByPkg) {
    ExtraIcon.entries.mapNotNullTo(hashSetOf()) { it.packageName.takeIf(installedByPkg::containsKey) }
  }

  var query by rememberSaveable { mutableStateOf("") }
  var viewOrdinal by rememberSaveable { mutableIntStateOf(ExtraIconsView.ALL.ordinal) }
  var installFilterOrdinal by rememberSaveable { mutableIntStateOf(ExtraIconsInstallFilter.ALL.ordinal) }
  var overrideFilterOrdinal by rememberSaveable { mutableIntStateOf(ExtraIconsOverrideFilter.ALL.ordinal) }
  var sortOrdinal by rememberSaveable { mutableIntStateOf(ExtraIconsSort.DEFAULT.ordinal) }
  var reverse by rememberSaveable { mutableStateOf(false) }
  var showHelp by remember { mutableStateOf(false) }

  val view = ExtraIconsView.entries.getOrElse(viewOrdinal) { ExtraIconsView.ALL }
  val filter = ExtraIconsFilter(
    install = ExtraIconsInstallFilter.entries.getOrElse(installFilterOrdinal) { ExtraIconsInstallFilter.ALL },
    overrideStatus = ExtraIconsOverrideFilter.entries.getOrElse(overrideFilterOrdinal) { ExtraIconsOverrideFilter.ALL },
  )
  val sort = ExtraIconsSort.entries.getOrElse(sortOrdinal) { ExtraIconsSort.DEFAULT }

  val names = ExtraIcon.entries.associateWith { icon ->
    if (icon.labelRes != 0) stringResource(icon.labelRes) else icon.label
  }
  val entries = remember(
    names,
    SnapshotIdentity(prefs.extraIconPackages),
    SnapshotIdentity(prefs.preservedIconPackages),
    SnapshotIdentity(customizedPkgs),
    installedLoaded,
    SnapshotIdentity(installedByPkg),
  ) {
    ExtraIcon.entries.map { icon ->
      ExtraIconListEntry(
        icon = icon,
        displayName = names.getValue(icon),
        enabled = icon.packageName in prefs.extraIconPackages,
        installed = !installedLoaded || icon.packageName in installedByPkg,
        customized = icon.packageName in customizedPkgs,
        preserved = icon.packageName in prefs.preservedIconPackages,
      )
    }
  }
  val projection = remember(entries, query, filter, sort, reverse, collator) {
    projectExtraIcons(entries, query, filter, sort, reverse, collator)
  }
  val visible = projection.itemsFor(view)

  val listState = rememberLazyListState()
  LaunchedEffect(listState) {
    snapshotFlow { Triple(view, filter, sort to reverse) }.drop(1).collect {
      listState.scrollToItem(0)
    }
  }

  val readiness = nativeIconImportReadiness(framework, runtime)
  val extraAlert = activeIconPackImportAlert(packs, activeLocalId = runtime.report?.iconTheme?.localId)
  val activePack = model.currentFallbackSource(
    runtime.report?.iconTheme,
    packs,
    prefs.colorOsComponents,
  )
  val pendingApply = pendingNativeApplication(
    state = packs,
    activeId = runtime.report?.iconTheme?.localId,
    fallback = prefs.systemIconFallback,
    expectedBaseSourceId = activePack?.id,
    expectedFingerprint = currentFingerprint,
  ) != null
  val showUpdateNeeded = updateNeeded && !pendingApply
  val isLightOnlyPack = prefs.iconPackAppearance == IconPackAppearance.LIGHT &&
    activePack?.format !in setOf(IconPackFormat.MIUI_MTZ, IconPackFormat.MIUI_ICONS)
  val interactive = packs.nativeImporting == null

  var actionHeight by remember { mutableIntStateOf(0) }
  val actionBottomPadding = maxOf(100.dp, with(LocalDensity.current) { actionHeight.toDp() } + 24.dp)
  val behavior = MiuixScrollBehavior()
  val backdrop = rememberKeiHomeBlurBackdrop()

  Scaffold(
    backdrop = backdrop,
    modifier = Modifier.testTag("icon-packs.extra-icons"),
    topBar = {
      BlurredBar(backdrop, backdrop != null) {
        TopAppBar(
          title = stringResource(R.string.extra_icons_title),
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
            ExtraIconsFilterMenu(
              filter = filter,
              onInstallChange = { installFilterOrdinal = it.ordinal },
              onOverrideChange = { overrideFilterOrdinal = it.ordinal },
              onReset = {
                installFilterOrdinal = ExtraIconsInstallFilter.ALL.ordinal
                overrideFilterOrdinal = ExtraIconsOverrideFilter.ALL.ordinal
              },
            )
            ExtraIconsSortMenu(
              sort = sort,
              reverse = reverse,
              onSortChange = { sortOrdinal = it.ordinal },
              onReverseToggle = { reverse = !reverse },
            )
            ExtraIconsMoreMenu(
              interactive = interactive,
              installedLoaded = installedLoaded,
              hasUnenabledInstalled = installedLoaded && installedExtraPkgs.any { it !in prefs.extraIconPackages },
              hasEnabledUninstalled = installedLoaded && prefs.extraIconPackages.any { it !in installedExtraPkgs },
              canEnableAll = prefs.extraIconPackages.size < ExtraIcon.entries.size,
              canDisableAll = prefs.extraIconPackages.isNotEmpty(),
              onEnableInstalled = {
                model.preferences.setExtraIconPackages(
                  enableInstalledExtraIcons(prefs.extraIconPackages, installedExtraPkgs),
                )
              },
              onDisableUninstalled = {
                model.preferences.setExtraIconPackages(
                  disableUninstalledExtraIcons(prefs.extraIconPackages, installedExtraPkgs),
                )
              },
              onEnableAll = { model.preferences.setExtraIconPackages(enableAllExtraIcons()) },
              onDisableAll = { model.preferences.setExtraIconPackages(disableAllExtraIcons()) },
              onRefresh = { model.refresh(3) },
              onShowHelp = { showHelp = true },
            )
          },
          bottomContent = {
            Os4ViewTabs(
              items = listOf(
                stringResource(R.string.browser_view_count, stringResource(R.string.extra_icons_tab_all), projection.all.size),
                stringResource(R.string.browser_view_count, stringResource(R.string.extra_icons_tab_enabled), projection.enabled.size),
                stringResource(R.string.browser_view_count, stringResource(R.string.extra_icons_tab_disabled), projection.disabled.size),
              ),
              selectedIndex = view.ordinal,
              onSelect = { viewOrdinal = it },
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("extra-icons.views"),
            )
          },
        )
      }
    },
    floatingActionButton = {
      PackActionFab(model, 3, "extra-icons", onHeightChanged = { actionHeight = it })
    },
  ) { insets ->
    val listPadding = PaddingValues(
      start = 16.dp,
      end = 16.dp,
      top = insets.calculateTopPadding() + 8.dp,
      bottom = insets.calculateBottomPadding() + actionBottomPadding + 24.dp,
    )
    Box(Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)) {
      PagePullToRefresh(model, 3, listPadding, Modifier.testTag("extra-icons.pull-to-refresh")) { busy ->
        Os4LazyColumn(
          state = listState,
          modifier = Modifier.fillMaxSize().keiHomeTopBarScroll(behavior, overScrollEnabled = !busy),
          listModifier = Modifier.testTag("extra-icons.list"),
          contentPadding = listPadding,
          topAppBarScrollBehavior = behavior,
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
                rechecking = packs.nativeRechecking,
                onAbandon = model::abandonPendingNativeImport.takeIf {
                  canAbandonPendingImport(
                    packs.nativeImportingStartedAt,
                    extraAlert.result?.status,
                    framework.connected,
                    android.os.SystemClock.elapsedRealtime(),
                  )
                },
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
          item(key = "style", contentType = "style") {
            Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
              Os4DropdownPreference(
                title = stringResource(R.string.extra_icons_style_title),
                summary = stringResource(extraIconStyleSummary(prefs.extraIconStyle)),
                items = ExtraIconStyle.entries.map { stringResource(extraIconStyleLabel(it)) },
                selectedIndex = prefs.extraIconStyle.ordinal,
                enabled = interactive,
                onSelectedIndexChange = { index ->
                  model.preferences.setExtraIconStyle(ExtraIconStyle.entries[index])
                },
                modifier = Modifier.testTag("extra-icons.style"),
              )
              if (installedLoaded || filter.isActive || showUpdateNeeded || pendingApply || isLightOnlyPack) {
                Os4InsetDivider(start = 16.dp)
                Column(
                  Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                  verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    if (installedLoaded) {
                      MetadataPill(
                        stringResource(
                          R.string.extra_icons_installed_count,
                          installedExtraPkgs.size,
                          ExtraIcon.entries.size,
                        ),
                        Os4BadgePalette.Teal,
                      )
                    }
                    if (filter.install != ExtraIconsInstallFilter.ALL) {
                      MetadataPill(
                        stringResource(extraInstallFilterLabel(filter.install)),
                        MiuixTheme.colorScheme.primary,
                      )
                    }
                    if (filter.overrideStatus != ExtraIconsOverrideFilter.ALL) {
                      MetadataPill(
                        stringResource(extraOverrideFilterLabel(filter.overrideStatus)),
                        Os4BadgePalette.Purple,
                      )
                    }
                    if (pendingApply) {
                      MetadataPill(
                        stringResource(R.string.pack_pending_apply),
                        MiuixTheme.colorScheme.primary,
                      )
                    } else if (showUpdateNeeded) {
                      MetadataPill(
                        stringResource(R.string.pack_update_available_short),
                        Os4BadgePalette.Orange,
                      )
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
          }
          if (visible.isEmpty()) {
            item(key = "empty", contentType = "empty") {
              ExtraIconsEmptyCard(
                modifier = Modifier.fillMaxWidth()
                  .animateItem(fadeInSpec = tween(180), fadeOutSpec = tween(120), placementSpec = null),
                hasQuery = query.isNotBlank(),
                filterActive = filter.isActive,
                view = view,
                onClearQuery = { query = "" },
                onResetFilter = {
                  installFilterOrdinal = ExtraIconsInstallFilter.ALL.ordinal
                  overrideFilterOrdinal = ExtraIconsOverrideFilter.ALL.ordinal
                },
                onShowAll = { viewOrdinal = ExtraIconsView.ALL.ordinal },
              )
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
            items(visible, key = { it.icon.packageName }, contentType = { "extra-icon" }) { entry ->
              val icon = entry.icon
              val name = entry.displayName
              val enabled = entry.enabled
              val installedCap = installedByPkg[icon.packageName]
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
                  val iconEntry = activeSource?.let { s ->
                    nativeLauncherIconNames(targetComponent).firstNotNullOfOrNull(s.entries::get)
                  }
                  val packed = if (activeSource != null && iconEntry != null) {
                    // Use direct non-Monet preview matching the exact dark branch PublishedExtraIcons replaces.
                    model.currentPreviews.load(activeSource, iconEntry, icon.packageName).let { it.dark ?: it.light }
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
              Card(
                Modifier.fillMaxWidth().animateItem(fadeInSpec = tween(180), fadeOutSpec = tween(120), placementSpec = null),
                insideMargin = PaddingValues(0.dp),
              ) {
                ExtraIconsRow(
                  Modifier.testTag("extra-icons.row.${icon.packageName}")
                    .clickable(enabled = interactive) { model.preferences.setExtraIconEnabled(icon, !enabled) }
                    .heightIn(min = 66.dp)
                    .padding(vertical = 10.dp),
                  name = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                      Text(name, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
                      if (entry.customized || entry.preserved || !entry.installed) {
                        FlowRow(
                          horizontalArrangement = Arrangement.spacedBy(4.dp),
                          verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                          if (entry.customized) {
                            MetadataPill(
                              stringResource(R.string.pack_completion_badge_customized),
                              Os4BadgePalette.Purple,
                            )
                          } else if (entry.preserved) {
                            MetadataPill(
                              stringResource(R.string.pack_completion_badge_preserved),
                              Os4BadgePalette.Blue,
                            )
                          }
                          if (!entry.installed) {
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
    }
    Os4DetailsSheet(
      show = showHelp,
      onDismissRequest = { showHelp = false },
      title = stringResource(R.string.extra_icons_title),
      summary = stringResource(R.string.extra_icons_instructions),
      modifier = Modifier.testTag("extra-icons.help"),
    ) {
      Os4DialogButton(
        text = stringResource(android.R.string.ok),
        onClick = { showHelp = false },
        role = GlassDialogButtonRole.Primary,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

@Composable
private fun ExtraIconsFilterMenu(
  filter: ExtraIconsFilter,
  onInstallChange: (ExtraIconsInstallFilter) -> Unit,
  onOverrideChange: (ExtraIconsOverrideFilter) -> Unit,
  onReset: () -> Unit,
) {
  val installSummary = stringResource(extraInstallFilterLabel(filter.install))
  val overrideSummary = stringResource(extraOverrideFilterLabel(filter.overrideStatus))
  val filterEntry = DropdownEntry(
    items = listOf(
      DropdownItem(
        text = stringResource(R.string.extra_icons_filter_install),
        summary = installSummary,
        children = ExtraIconsInstallFilter.entries.map { value ->
          DropdownItem(
            text = stringResource(extraInstallFilterLabel(value)),
            selected = filter.install == value,
            onClick = { onInstallChange(value) },
          )
        },
      ),
      DropdownItem(
        text = stringResource(R.string.extra_icons_filter_override),
        summary = overrideSummary,
        children = ExtraIconsOverrideFilter.entries.map { value ->
          DropdownItem(
            text = stringResource(extraOverrideFilterLabel(value)),
            selected = filter.overrideStatus == value,
            onClick = { onOverrideChange(value) },
          )
        },
      ),
    ),
  )
  val resetEntry = DropdownEntry(
    items = listOf(
      DropdownItem(
        text = stringResource(R.string.browser_reset),
        enabled = filter.isActive,
        onClick = onReset,
      ),
    ),
  )
  OverlayIconCascadingDropdownMenu(
    entries = listOf(filterEntry, resetEntry),
    modifier = Modifier.testTag("extra-icons.filter"),
  ) {
    Icon(
      rememberSymbolPainter(MiuixIcons.Symbol.Filter, defaultSize = 28.dp),
      contentDescription = stringResource(R.string.extra_icons_filter_desc, "$installSummary · $overrideSummary"),
      tint = if (filter.isActive) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onBackground,
    )
  }
}

@Composable
private fun ExtraIconsSortMenu(
  sort: ExtraIconsSort,
  reverse: Boolean,
  onSortChange: (ExtraIconsSort) -> Unit,
  onReverseToggle: () -> Unit,
) {
  val currentLabel = stringResource(extraSortLabel(sort))
  val choices = DropdownEntry(
    items = ExtraIconsSort.entries.map { value ->
      DropdownItem(
        text = stringResource(extraSortLabel(value)),
        selected = sort == value,
        onClick = { onSortChange(value) },
      )
    },
  )
  val direction = DropdownEntry(
    items = listOf(
      DropdownItem(
        text = stringResource(R.string.browser_sort_reverse),
        selected = reverse,
        onClick = onReverseToggle,
      ),
    ),
  )
  OverlayIconCascadingDropdownMenu(
    entries = listOf(choices, direction),
    modifier = Modifier.testTag("extra-icons.sort"),
  ) {
    Icon(
      rememberSymbolPainter(MiuixIcons.Symbol.Sort1, defaultSize = 28.dp),
      contentDescription = stringResource(R.string.extra_icons_sort_desc, currentLabel),
      tint = if (sort != ExtraIconsSort.DEFAULT || reverse) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onBackground,
    )
  }
}

@Composable
private fun ExtraIconsMoreMenu(
  interactive: Boolean,
  installedLoaded: Boolean,
  hasUnenabledInstalled: Boolean,
  hasEnabledUninstalled: Boolean,
  canEnableAll: Boolean,
  canDisableAll: Boolean,
  onEnableInstalled: () -> Unit,
  onDisableUninstalled: () -> Unit,
  onEnableAll: () -> Unit,
  onDisableAll: () -> Unit,
  onRefresh: () -> Unit,
  onShowHelp: () -> Unit,
) {
  val batchEntry = DropdownEntry(
    items = listOf(
      DropdownItem(
        text = stringResource(R.string.extra_icons_batch_enable_installed),
        enabled = interactive && installedLoaded && hasUnenabledInstalled,
        onClick = onEnableInstalled,
      ),
      DropdownItem(
        text = stringResource(R.string.extra_icons_batch_disable_uninstalled),
        enabled = interactive && installedLoaded && hasEnabledUninstalled,
        onClick = onDisableUninstalled,
      ),
      DropdownItem(
        text = stringResource(R.string.extra_icons_batch_enable_all),
        enabled = interactive && canEnableAll,
        onClick = onEnableAll,
      ),
      DropdownItem(
        text = stringResource(R.string.extra_icons_batch_disable_all),
        enabled = interactive && canDisableAll,
        onClick = onDisableAll,
      ),
    ),
  )
  val utilitiesEntry = DropdownEntry(
    items = listOf(
      DropdownItem(
        text = stringResource(R.string.extra_icons_action_refresh),
        onClick = onRefresh,
      ),
      DropdownItem(
        text = stringResource(R.string.pack_guidance_title),
        onClick = onShowHelp,
      ),
    ),
  )
  OverlayIconCascadingDropdownMenu(
    entries = listOf(batchEntry, utilitiesEntry),
    modifier = Modifier.testTag("extra-icons.more"),
  ) {
    Icon(
      rememberSymbolPainter(MiuixIcons.Symbol.More, defaultSize = 28.dp),
      contentDescription = stringResource(R.string.extra_icons_more_desc),
      tint = MiuixTheme.colorScheme.onBackground,
    )
  }
}

@Composable
private fun ExtraIconsEmptyCard(
  modifier: Modifier = Modifier,
  hasQuery: Boolean,
  filterActive: Boolean,
  view: ExtraIconsView,
  onClearQuery: () -> Unit,
  onResetFilter: () -> Unit,
  onShowAll: () -> Unit,
) {
  val messageRes = when {
    hasQuery -> R.string.no_matching_apps
    filterActive -> R.string.extra_icons_empty_filtered
    view == ExtraIconsView.ENABLED -> R.string.extra_icons_empty_enabled
    view == ExtraIconsView.DISABLED -> R.string.extra_icons_empty_disabled
    else -> R.string.no_matching_apps
  }
  val action: Pair<Int, () -> Unit>? = when {
    hasQuery -> R.string.extra_icons_clear_search to onClearQuery
    filterActive -> R.string.browser_reset to onResetFilter
    view != ExtraIconsView.ALL -> R.string.extra_icons_view_all to onShowAll
    else -> null
  }
  Card(
    modifier,
    insideMargin = PaddingValues(24.dp),
  ) {
    Column(
      Modifier.fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Os4IconBadge(
        icon = MiuixIcons.Symbol.DisplayBrightness.toCachedImageVector(),
        tint = Os4BadgePalette.Orange,
        size = 52.dp,
        cornerRadius = 16.dp,
        iconSize = 26.dp,
      )
      Text(
        stringResource(messageRes),
        modifier = Modifier.testTag("extra-icons.empty"),
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
        textAlign = TextAlign.Center,
      )
      if (action != null) {
        TextButton(
          text = stringResource(action.first),
          onClick = action.second,
          colors = ButtonDefaults.textButtonColorsPrimary(),
          cornerRadius = 20.dp,
          insideMargin = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
          modifier = Modifier.testTag("extra-icons.empty.action"),
        )
      }
    }
  }
}

private data class ExtraCurrentArtwork(val bitmap: Bitmap?, val original: Boolean)

private fun extraIconStyleLabel(style: ExtraIconStyle): Int = when (style) {
  ExtraIconStyle.COLOR_OS_CLASSIC_ART_PLUS -> R.string.extra_icons_style_coloros_classic_art_plus
  ExtraIconStyle.COLOR_OS_DAYLIGHT_ART_PLUS -> R.string.extra_icons_style_coloros_daylight_art_plus
  ExtraIconStyle.COLOR_OS_NIGHT_SHADOW_ART_PLUS -> R.string.extra_icons_style_coloros_night_shadow_art_plus
  ExtraIconStyle.COLOR_OS_MATERIAL_ART_PLUS -> R.string.extra_icons_style_coloros_material_art_plus
  ExtraIconStyle.COLOR_OS_PEBBLE_ART_PLUS -> R.string.extra_icons_style_coloros_pebble_art_plus
  ExtraIconStyle.CLASSIC_ADAPTIVE -> R.string.extra_icons_style_classic_adaptive
}

private fun extraIconStyleSummary(style: ExtraIconStyle): Int = when (style) {
  ExtraIconStyle.COLOR_OS_CLASSIC_ART_PLUS -> R.string.extra_icons_style_coloros_classic_art_plus_summary
  ExtraIconStyle.COLOR_OS_DAYLIGHT_ART_PLUS -> R.string.extra_icons_style_coloros_daylight_art_plus_summary
  ExtraIconStyle.COLOR_OS_NIGHT_SHADOW_ART_PLUS -> R.string.extra_icons_style_coloros_night_shadow_art_plus_summary
  ExtraIconStyle.COLOR_OS_MATERIAL_ART_PLUS -> R.string.extra_icons_style_coloros_material_art_plus_summary
  ExtraIconStyle.COLOR_OS_PEBBLE_ART_PLUS -> R.string.extra_icons_style_coloros_pebble_art_plus_summary
  ExtraIconStyle.CLASSIC_ADAPTIVE -> R.string.extra_icons_style_classic_adaptive_summary
}

private fun extraInstallFilterLabel(value: ExtraIconsInstallFilter): Int = when (value) {
  ExtraIconsInstallFilter.ALL -> R.string.extra_icons_filter_all
  ExtraIconsInstallFilter.INSTALLED -> R.string.extra_icons_filter_installed
  ExtraIconsInstallFilter.NOT_INSTALLED -> R.string.extra_icons_filter_not_installed
}

private fun extraOverrideFilterLabel(value: ExtraIconsOverrideFilter): Int = when (value) {
  ExtraIconsOverrideFilter.ALL -> R.string.extra_icons_filter_all
  ExtraIconsOverrideFilter.EFFECTIVE -> R.string.extra_icons_filter_effective
  ExtraIconsOverrideFilter.OVERRIDDEN -> R.string.extra_icons_filter_overridden
}

private fun extraSortLabel(value: ExtraIconsSort): Int = when (value) {
  ExtraIconsSort.DEFAULT -> R.string.extra_icons_sort_default
  ExtraIconsSort.NAME -> R.string.browser_sort_name
  ExtraIconsSort.PACKAGE -> R.string.browser_sort_package
  ExtraIconsSort.ENABLED -> R.string.extra_icons_sort_enabled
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
