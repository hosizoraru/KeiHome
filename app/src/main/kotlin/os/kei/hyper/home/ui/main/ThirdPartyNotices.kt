package os.kei.hyper.home.ui.main

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import os.kei.hyper.home.R
import os.kei.hyper.home.ui.components.BlurredBar
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.components.KeiHomeTopAppBar as TopAppBar
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4CopyIconButton
import os.kei.hyper.home.ui.components.Os4FilterChip
import os.kei.hyper.home.ui.components.Os4IconBadge
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4NavigationRow
import os.kei.hyper.home.ui.components.Os4TrailingChevron
import os.kei.hyper.home.ui.components.OverlayIconCascadingDropdownMenu
import os.kei.hyper.home.ui.components.keiHomeTopBarScroll
import os.kei.hyper.home.ui.components.os4InsetSurfaceColor
import os.kei.hyper.home.ui.components.os4ReadableAccent
import os.kei.hyper.home.ui.components.os4SubtleBorderColor
import os.kei.hyper.home.ui.components.rememberKeiHomeBlurBackdrop
import os.kei.hyper.home.ui.components.toCachedImageVector
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.AppData
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Layers
import top.yukonga.miuix.kmp.icon.symbol.Link
import top.yukonga.miuix.kmp.icon.symbol.Log1
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.Rocket
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.icon.symbol.Theme
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.foundation.clickable

internal data class BundledLicense(val key: String, val title: String, val asset: String)

internal val bundledLicenses = listOf(
  BundledLicense("keihome", "KeiHome · Apache 2.0", "licenses/KeiHome-Apache-2.0.txt"),
  BundledLicense("apache", "Apache 2.0", "licenses/Apache-2.0.txt"),
  BundledLicense("android-tools-notice", "Android Tools · NOTICE", "licenses/AndroidTools-NOTICE.txt"),
  BundledLicense("compose-icons-mit", "Compose Icons · MIT", "licenses/ComposeIcons-MIT.txt"),
  BundledLicense("dexkit-apache", "DexKit · Apache 2.0", "licenses/DexKit-Apache-2.0.txt"),
  BundledLicense("dexkit-lgpl", "DexKit · LGPL 3.0", "licenses/DexKit-LGPL-3.0.txt"),
  BundledLicense("dexkit-source", "DexKit · Source", "licenses/DexKit-SOURCE.txt"),
  BundledLicense("gpl", "GNU GPL 3.0", "licenses/GPL-3.0.txt"),
  BundledLicense("materialkolor", "MaterialKolor · MIT", "licenses/MaterialKolor-MIT.txt"),
  BundledLicense("mmkv", "MMKV · BSD 3-Clause", "licenses/MMKV-BSD-3-Clause.txt"),
  BundledLicense("commonmark", "CommonMark · BSD 2-Clause", "licenses/CommonMark-BSD-2-Clause.txt"),
  BundledLicense("jgit", "Eclipse JGit · EDL 1.0", "licenses/JGit-EDL-1.0.txt"),
  BundledLicense("slf4j", "SLF4J · MIT", "licenses/SLF4J-MIT.txt"),
  BundledLicense("commons-codec-notice", "Apache Commons Codec · NOTICE", "licenses/Commons-Codec-NOTICE.txt"),
  BundledLicense("libcxx", "libc++ · Apache 2.0 / LLVM", "licenses/libcxx-LICENSE.txt"),
  BundledLicense("lsplt", "LSPlt · LGPL 3.0", "licenses/LSPlt-LGPL-3.0.txt"),
  BundledLicense("lucide-isc", "Lucide Icons · ISC / MIT", "licenses/Lucide-ISC.txt"),
  BundledLicense("notices", "THIRD_PARTY_NOTICES.md", "THIRD_PARTY_NOTICES.md"),
)

private val bundledLicensesByKey = bundledLicenses.associateBy { it.key }

internal fun bundledLicenseForRoute(route: String): BundledLicense? =
  bundledLicenses.firstOrNull { route == "license/${it.key}" }

private data class NoticeText(val text: String? = null, val failed: Boolean = false)

@Composable
private fun noticeText(asset: String, retry: Int): State<NoticeText> {
  val context = LocalContext.current
  return key(asset, retry, context) {
    produceState(NoticeText()) {
      value = try {
        NoticeText(withContext(Dispatchers.IO) {
          context.assets.open(asset).bufferedReader().use { it.readText() }
        })
      } catch (_: IOException) {
        NoticeText(failed = true)
      }
    }
  }
}

@Composable
private fun NoticeCategory.badgeStyle(): Pair<ImageVector, Color> = when (this) {
  NoticeCategory.PRESENTATION -> MiuixIcons.Symbol.Layers.toCachedImageVector() to Os4BadgePalette.Blue
  NoticeCategory.SYSTEM -> MiuixIcons.Symbol.Settings.toCachedImageVector() to Os4BadgePalette.Orange
  NoticeCategory.IMAGES -> MiuixIcons.Symbol.Theme.toCachedImageVector() to Os4BadgePalette.Pink
  NoticeCategory.DATA -> MiuixIcons.Symbol.AppData.toCachedImageVector() to Os4BadgePalette.Teal
  NoticeCategory.RUNTIME -> MiuixIcons.Symbol.Rocket.toCachedImageVector() to Os4BadgePalette.Purple
  NoticeCategory.REFERENCES -> MiuixIcons.Symbol.Link.toCachedImageVector() to Os4BadgePalette.Gold
}

@StringRes
private fun AttributionKind.labelRes(): Int = when (this) {
  AttributionKind.DEPENDENCY -> R.string.notices_dependencies
  AttributionKind.SOURCE -> R.string.notices_sources
  AttributionKind.HISTORY -> R.string.notices_history
}

@Composable
private fun AttributionKind.tint(): Color = when (this) {
  AttributionKind.DEPENDENCY -> Os4BadgePalette.Blue
  AttributionKind.SOURCE -> Os4BadgePalette.Purple
  AttributionKind.HISTORY -> Os4BadgePalette.Gold
}

@OptIn(ExperimentalScrollBarApi::class)
@Composable
internal fun NoticesDestinationScreen(route: String, onBack: () -> Unit, onNavigate: (String) -> Unit) {
  val license = bundledLicenseForRoute(route)
  val component = thirdPartyComponentForRoute(route)
  val category = noticeCategoryForRoute(route)
  val title = when (license?.key) {
    "keihome" -> stringResource(R.string.project_license_title)
    "notices" -> stringResource(R.string.notices_full)
    "dexkit-source" -> stringResource(R.string.notices_source_offer)
    else -> license?.title ?: component?.name ?: stringResource(category?.title ?: R.string.settings_notices)
  }
  var retry by remember(route) { mutableIntStateOf(0) }
  val document = if (license != null) noticeText(license.asset, retry).value else NoticeText()
  val context = LocalContext.current
  val backdrop = rememberKeiHomeBlurBackdrop()
  val behavior = key(route) { MiuixScrollBehavior() }
  val resetTopBar: () -> Unit = remember(behavior) {
    {
      behavior.state.heightOffset = 0f
      behavior.state.contentOffset = 0f
      behavior.state.overscrollOffset = 0f
    }
  }

  Scaffold(
    backdrop = backdrop,
    modifier = Modifier.testTag("notices.page"),
    topBar = {
      BlurredBar(backdrop, backdrop != null) {
        TopAppBar(
          title = title,
          scrollBehavior = behavior,
          color = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
          navigationIcon = {
            IconButton(onClick = onBack, modifier = Modifier.testTag("notices.back")) {
              Icon(
                rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward, defaultSize = 28.dp),
                stringResource(R.string.pack_back),
              )
            }
          },
          actions = {
            if (route == "notices" || category != null) {
              OverlayIconCascadingDropdownMenu(
                entries = listOf(DropdownEntry(items = listOf(
                  DropdownItem(
                    text = stringResource(R.string.notices_full),
                    onClick = { onNavigate("license/notices") },
                  ),
                ))),
                modifier = Modifier.testTag("notices.documents"),
              ) {
                Icon(
                  rememberSymbolPainter(MiuixIcons.Symbol.More, defaultSize = 28.dp),
                  stringResource(R.string.project_license_documents_menu),
                )
              }
            }
            if (license != null) {
              Os4CopyIconButton(
                enabled = document.text != null,
                contentDescription = stringResource(R.string.notices_copy_document),
                modifier = Modifier.testTag("notices.copy"),
                onClick = {
                  document.text?.let { text ->
                    try {
                      context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText(title, text))
                    } catch (_: RuntimeException) {
                      // Ignore clipboard binder failures (e.g., TransactionTooLargeException).
                    }
                  }
                },
              )
            }
          },
        )
      }
    },
  ) { insets ->
    val topPadding = insets.calculateTopPadding() + 8.dp
    val bottomPadding = insets.calculateBottomPadding() + 32.dp
    key(route) {
      val scrollState = rememberScrollState()
      val scrollable by remember(scrollState) {
        derivedStateOf { scrollState.canScrollForward || scrollState.canScrollBackward }
      }
      Box(Modifier.fillMaxSize().imePadding()) {
        Box(
          Modifier.fillMaxSize()
            .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier),
          contentAlignment = Alignment.TopCenter,
        ) {
          Column(
            Modifier.widthIn(max = 840.dp).fillMaxSize()
              .testTag("notices.scroll")
              .keiHomeTopBarScroll(behavior)
              .verticalScroll(scrollState, overscrollEffect = null)
              .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Bottom))
              .padding(start = 16.dp, end = 16.dp, top = topPadding, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            when {
              license != null -> {
                if (license.key == "keihome") ProjectLicenseSummary()
                LicenseDocument(
                  state = document,
                  asset = license.asset,
                  onRetry = { retry++ },
                )
              }
              component != null -> ThirdPartyComponentDetails(component, onNavigate)
              else -> ThirdPartyNotices(onNavigate, category, onSearchChanged = resetTopBar)
            }
          }
        }
        if (scrollable) {
          VerticalScrollBar(
            adapter = rememberScrollBarAdapter(scrollState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            trackPadding = PaddingValues(top = topPadding, bottom = bottomPadding),
            topAppBarScrollBehavior = behavior,
          )
        }
      }
    }
  }
}

@Composable
private fun NoticePlaceholder(failed: Boolean, onRetry: () -> Unit) {
  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
    BasicComponent(
      title = stringResource(if (failed) R.string.settings_notice_unavailable else R.string.settings_notice_loading),
      summary = if (failed) stringResource(R.string.notices_retry) else null,
      onClick = if (failed) onRetry else null,
      startAction = if (failed) {
        { Os4IconBadge(MiuixIcons.Symbol.Refresh.toCachedImageVector(), Os4BadgePalette.Warning) }
      } else null,
      endActions = {
        if (!failed) CircularProgressIndicator(size = 20.dp, strokeWidth = 2.dp)
      },
    )
  }
}

@Composable
internal fun ThirdPartyNotices(
  onNavigate: (String) -> Unit,
  category: NoticeCategory? = null,
  onSearchChanged: () -> Unit = {},
) {
  val resources = LocalResources.current
  var query by rememberSaveable(category?.key) { mutableStateOf("") }
  var retry by remember { mutableIntStateOf(0) }
  val state by noticeText("third-party-dependencies.tsv", retry)
  val dependencies = remember(state.text) {
    state.text?.let { runCatching { parseBundledDependencies(it) }.getOrNull() }
  }
  val componentDeps = remember(dependencies) {
    val all = dependencies.orEmpty()
    thirdPartyComponents.associate { it.key to it.dependencies(all) }
  }
  val included = remember(dependencies, componentDeps) {
    thirdPartyComponents.filter {
      it.kind != AttributionKind.DEPENDENCY || componentDeps[it.key].orEmpty().isNotEmpty()
    }
  }
  val terms = remember(query) { query.trim().split(Regex("\\s+")).filter(String::isNotBlank) }
  val projectLicenseTitle = stringResource(R.string.project_license_title)
  val showProjectLicense = category == null &&
    terms.all { "$projectLicenseTitle Apache License 2.0".contains(it, ignoreCase = true) }
  val filtered = remember(included, componentDeps, category, terms, resources) {
    included.filter { component ->
      if (category != null && component.category != category) return@filter false
      if (terms.isEmpty()) return@filter true
      val searchable = buildString {
        append(component.name)
        append(' ')
        append(resources.getString(component.description))
        append(' ')
        append(component.source)
        for (licenseKey in component.licenseKeys) {
          bundledLicensesByKey[licenseKey]?.title?.let {
            append(' ')
            append(it)
          }
        }
        for (dep in componentDeps[component.key].orEmpty()) {
          append(' ')
          append(dep.coordinate)
        }
      }
      terms.all { searchable.contains(it, ignoreCase = true) }
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Os4SearchField(
      query = query,
      onQueryChange = {
        query = it
        onSearchChanged()
      },
      label = stringResource(R.string.notices_search),
      inputModifier = Modifier.testTag("notices.search"),
    )
    if (showProjectLicense) {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        Os4NavigationRow(
          title = projectLicenseTitle,
          summary = "Apache License 2.0",
          icon = MiuixIcons.Symbol.Log1.toCachedImageVector(),
          tint = Os4BadgePalette.Blue,
          modifier = Modifier.testTag("notices.project-license"),
          onClick = { onNavigate("license/keihome") },
        )
      }
    }
    if (dependencies == null) {
      NoticePlaceholder(state.failed || state.text != null) { retry++ }
    }
    Crossfade(
      targetState = category == null && terms.isEmpty(),
      animationSpec = tween(180),
      label = "notices-search-mode",
    ) { showCategories ->
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showCategories) {
          val categoriesWithCount = NoticeCategory.entries.mapNotNull { entry ->
            val count = filtered.count { it.category == entry }
            if (count > 0) entry to count else null
          }
          if (dependencies != null && categoriesWithCount.isNotEmpty()) {
            Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
              categoriesWithCount.forEachIndexed { index, (entry, count) ->
                if (index > 0) Os4InsetDivider()
                val (icon, tint) = entry.badgeStyle()
                Os4NavigationRow(
                  title = stringResource(entry.title),
                  icon = icon,
                  tint = tint,
                  badgeText = count.toString(),
                  badgeTint = tint,
                  modifier = Modifier.testTag("notices.category.${entry.key}"),
                  onClick = { onNavigate("notices/category/${entry.key}") },
                )
              }
            }
          }
        } else {
          if (filtered.isEmpty() && dependencies != null && !showProjectLicense) {
            NoticesEmptyCard(hasQuery = query.isNotBlank(), onClear = {
              query = ""
              onSearchChanged()
            })
          }
          NoticeCategory.entries.forEach { entry ->
            val entries = filtered.filter { it.category == entry }
            if (entries.isNotEmpty()) {
              val groupTitle = stringResource(entry.title)
              val (_, tint) = entry.badgeStyle()
              Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallTitle(
                  text = stringResource(R.string.project_license_group_count, groupTitle, entries.size),
                  insideMargin = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 2.dp),
                  modifier = Modifier.semantics { heading() },
                )
                Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                  entries.forEachIndexed { index, component ->
                    if (index > 0) Os4InsetDivider(start = 16.dp)
                    NoticeComponentRow(
                      component = component,
                      dependencies = componentDeps[component.key].orEmpty(),
                      categoryTint = tint,
                      onClick = { onNavigate("component/${component.key}") },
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
}

@Composable
private fun NoticesEmptyCard(hasQuery: Boolean, onClear: () -> Unit) {
  val dark = LocalKeiHomeDarkTheme.current
  val accent = MiuixTheme.colorScheme.onSurfaceSecondary
  Card(Modifier.fillMaxWidth().testTag("notices.empty"), insideMargin = PaddingValues(0.dp)) {
    Column(
      Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 28.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(
        Modifier.size(44.dp).clip(CircleShape)
          .background(accent.copy(alpha = if (dark) 0.16f else 0.10f)),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          MiuixIcons.Symbol.Search.toCachedImageVector(),
          contentDescription = null,
          tint = accent,
          modifier = Modifier.size(22.dp),
        )
      }
      Text(
        text = stringResource(R.string.notices_search_empty),
        style = noticesBodyStyle(MiuixTheme.textStyles.body2, 1.48f),
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
        textAlign = TextAlign.Center,
      )
      if (hasQuery) {
        Os4FilterChip(
          label = stringResource(R.string.extra_icons_clear_search),
          selected = false,
          onClick = onClear,
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoticeComponentRow(
  component: ThirdPartyComponent,
  dependencies: List<BundledDependency>,
  categoryTint: Color,
  onClick: () -> Unit,
) {
  val distinctVersions = remember(dependencies) { dependencies.map { it.version }.distinct() }
  val singleVersion = distinctVersions.singleOrNull()
  val badgeLabel = when {
    singleVersion != null -> singleVersion
    dependencies.size > 1 -> "${dependencies.size}"
    component.kind != AttributionKind.DEPENDENCY -> stringResource(component.kind.labelRes())
    else -> null
  }
  val badgeTint = if (component.kind != AttributionKind.DEPENDENCY) component.kind.tint() else categoryTint

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .testTag("notices.component.${component.key}")
      .clickable(role = Role.Button, onClick = onClick)
      .padding(horizontal = 16.dp, vertical = 14.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = component.name,
          style = MiuixTheme.textStyles.body1,
          fontWeight = FontWeight.SemiBold,
          color = MiuixTheme.colorScheme.onSurface,
        )
        badgeLabel?.let {
          MetadataPill(it, badgeTint, compact = true)
        }
      }
      Text(
        text = stringResource(component.description),
        style = noticesBodyStyle(MiuixTheme.textStyles.body2, 1.46f),
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
    }
    Os4TrailingChevron()
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ThirdPartyComponentDetails(component: ThirdPartyComponent, onNavigate: (String) -> Unit) {
  val context = LocalContext.current
  val uriHandler = LocalUriHandler.current
  var retry by remember { mutableIntStateOf(0) }
  val isDependency = component.kind == AttributionKind.DEPENDENCY
  val state = if (isDependency) noticeText("third-party-dependencies.tsv", retry).value else NoticeText()
  val versions = remember(state.text, component, isDependency) {
    if (!isDependency) emptyList()
    else state.text?.let { runCatching { component.dependencies(parseBundledDependencies(it)) }.getOrNull() }
  }
  val (categoryIcon, categoryTint) = component.category.badgeStyle()

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
      Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
          verticalAlignment = Alignment.Top,
        ) {
          Os4IconBadge(
            icon = categoryIcon,
            tint = categoryTint,
            size = 44.dp,
            cornerRadius = 13.dp,
            iconSize = 22.dp,
            modifier = Modifier.padding(top = 2.dp),
          )
          Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
              text = component.name,
              style = MiuixTheme.textStyles.title3,
              fontWeight = FontWeight.SemiBold,
              color = MiuixTheme.colorScheme.onSurface,
              modifier = Modifier.semantics { heading() },
            )
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              MetadataPill(stringResource(component.category.title), categoryTint, compact = true)
              MetadataPill(stringResource(component.kind.labelRes()), component.kind.tint(), compact = true)
            }
          }
        }
        Text(
          text = stringResource(component.description),
          style = noticesBodyStyle(MiuixTheme.textStyles.body2, 1.50f),
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
        if (component.key == "back-gesture") {
          Box(
            Modifier.fillMaxWidth()
              .squircleBackground(os4InsetSurfaceColor(), 14.dp)
              .squircleBorder(0.5.dp, os4SubtleBorderColor(alphaLight = 0.09f, alphaDark = 0.12f), 14.dp)
              .padding(horizontal = 14.dp, vertical = 12.dp),
          ) {
            Text(
              text = stringResource(R.string.notices_back_gesture_thanks),
              style = noticesBodyStyle(MiuixTheme.textStyles.footnote1, 1.50f),
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
          }
        }
      }
    }

    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
      BasicComponent(
        title = stringResource(R.string.notices_source),
        summary = component.source.removePrefix("https://"),
        role = Role.Button,
        modifier = Modifier.testTag("notices.source"),
        startAction = {
          Os4IconBadge(
            icon = MiuixIcons.Symbol.Link.toCachedImageVector(),
            tint = Os4BadgePalette.Blue,
          )
        },
        onClick = {
          try {
            uriHandler.openUri(component.source)
          } catch (_: RuntimeException) {
            Toast.makeText(context, R.string.notices_source_unavailable, Toast.LENGTH_SHORT).show()
          }
        },
        endActions = {
          Icon(
            actionIcon(PageActionIcon.OPEN_EXTERNAL),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
          )
        },
      )
    }

    if (component.licenseKeys.isNotEmpty()) {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SmallTitle(
          text = stringResource(R.string.settings_license_files),
          insideMargin = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 2.dp),
          modifier = Modifier.semantics { heading() },
        )
        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
          component.licenseKeys.forEachIndexed { index, key ->
            if (index > 0) Os4InsetDivider()
            val license = bundledLicensesByKey.getValue(key)
            Os4NavigationRow(
              title = if (key == "dexkit-source") stringResource(R.string.notices_source_offer) else license.title,
              icon = MiuixIcons.Symbol.Log1.toCachedImageVector(),
              tint = Os4BadgePalette.Teal,
              modifier = Modifier.testTag("notices.license.$key"),
              onClick = { onNavigate("license/$key") },
            )
          }
        }
      }
    }

    if (isDependency) {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SmallTitle(
          text = stringResource(R.string.notices_versions),
          insideMargin = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 2.dp),
          modifier = Modifier.semantics { heading() },
        )
        if (versions == null) {
          NoticePlaceholder(state.failed || state.text != null) { retry++ }
        } else {
          Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            SelectionContainer {
              Column(Modifier.fillMaxWidth()) {
                versions.forEachIndexed { index, dependency ->
                  if (index > 0) Os4InsetDivider(start = 16.dp)
                  DependencyVersionRow(dependency)
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun DependencyVersionRow(dependency: BundledDependency) {
  val dark = LocalKeiHomeDarkTheme.current
  val versionTint = os4ReadableAccent(Os4BadgePalette.Blue, dark)
  Column(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Text(
      text = "${dependency.group}:${dependency.module}",
      style = MiuixTheme.textStyles.body2.copy(
        fontFamily = FontFamily.Monospace,
        fontSize = 13.sp,
        lineHeight = 19.sp,
      ),
      fontWeight = FontWeight.Medium,
      color = MiuixTheme.colorScheme.onSurface,
    )
    Box(
      Modifier
        .squircleBackground(versionTint.copy(alpha = if (dark) 0.16f else 0.10f), 8.dp)
        .squircleBorder(0.5.dp, versionTint.copy(alpha = if (dark) 0.24f else 0.20f), 8.dp)
        .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
      Text(
        text = dependency.version,
        style = MiuixTheme.textStyles.footnote2.copy(fontFamily = FontFamily.Monospace),
        fontWeight = FontWeight.Medium,
        color = versionTint,
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProjectLicenseSummary() {
  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Os4IconBadge(
          icon = MiuixIcons.Symbol.Log1.toCachedImageVector(),
          tint = Os4BadgePalette.Blue,
          size = 40.dp,
          cornerRadius = 12.dp,
          iconSize = 20.dp,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = stringResource(R.string.project_license_copyright),
              style = MiuixTheme.textStyles.body1,
              fontWeight = FontWeight.SemiBold,
              color = MiuixTheme.colorScheme.onSurface,
              modifier = Modifier.semantics { heading() },
            )
            MetadataPill("Apache-2.0", Os4BadgePalette.Blue, compact = true)
          }
        }
      }
      Text(
        text = stringResource(R.string.project_license_scope),
        style = noticesBodyStyle(MiuixTheme.textStyles.body2, 1.50f),
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
      Text(
        text = stringResource(R.string.project_license_source_status),
        style = noticesBodyStyle(MiuixTheme.textStyles.body2, 1.50f),
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
    }
  }
}

@Composable
private fun LicenseDocument(
  state: NoticeText,
  asset: String,
  onRetry: () -> Unit,
) {
  Crossfade(targetState = state, animationSpec = tween(200), label = "license-document") { current ->
    val content = current.text
    if (content == null) {
      NoticePlaceholder(current.failed, onRetry)
    } else {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        Column(Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .background(os4InsetSurfaceColor())
              .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              MiuixIcons.Symbol.Log1.toCachedImageVector(),
              contentDescription = null,
              modifier = Modifier.size(15.dp),
              tint = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
            Text(
              text = asset,
              style = MiuixTheme.textStyles.footnote2.copy(fontFamily = FontFamily.Monospace),
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Os4InsetDivider(start = 0.dp, end = 0.dp)
          SelectionContainer {
            Text(
              text = content,
              style = noticesBodyStyle(MiuixTheme.textStyles.body2, 1.52f),
              color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.88f),
              modifier = Modifier.fillMaxWidth().padding(16.dp).testTag("notices.document"),
            )
          }
        }
      }
    }
  }
}

private fun noticesBodyStyle(base: TextStyle, multiplier: Float): TextStyle {
  val fontSize = if (base.fontSize.isSpecified) base.fontSize else 14.sp
  return base.copy(
    lineHeight = fontSize * multiplier,
    lineBreak = LineBreak.Paragraph,
    lineHeightStyle = LineHeightStyle(
      alignment = LineHeightStyle.Alignment.Center,
      trim = LineHeightStyle.Trim.None,
    ),
  )
}
