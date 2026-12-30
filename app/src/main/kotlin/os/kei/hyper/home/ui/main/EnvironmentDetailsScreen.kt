package os.kei.hyper.home.ui.main

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.ui.components.BlurredBar
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.components.KeiHomeTopAppBar as TopAppBar
import os.kei.hyper.home.ui.components.Os4CopyIconButton
import os.kei.hyper.home.ui.components.Os4DisclosureContent
import os.kei.hyper.home.ui.components.Os4DisclosureHeader
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4RefreshIconButton
import os.kei.hyper.home.ui.components.keiHomeTopBarScroll
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.rememberKeiHomeBlurBackdrop
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

@OptIn(ExperimentalScrollBarApi::class)
@Composable
internal fun EnvironmentDetailsScreen(model: HomeViewModel, onBack: () -> Unit) {
  val context = LocalContext.current
  val deviceEnvironment by model.deviceEnvironment.collectAsStateWithLifecycle()
  val refreshing by model.deviceEnvironmentRefreshing.collectAsStateWithLifecycle()
  val details = deviceEnvironment ?: AboutDeviceDetails(Build.MODEL, null, null)
  val appName = stringResource(R.string.app_name)
  val moduleVersion = stringResource(R.string.polish_about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
  val copyTitle = stringResource(R.string.environment_details_title)
  val copyReport = {
    val report = formatEnvironmentReport(
      appName = appName,
      moduleVersion = moduleVersion,
      packageName = BuildConfig.APPLICATION_ID,
      details = details,
      deviceCodename = Build.DEVICE,
      deviceModel = Build.MODEL,
      systemBuild = Build.VERSION.INCREMENTAL,
      androidRelease = Build.VERSION.RELEASE,
      androidSdk = Build.VERSION.SDK_INT,
    )
    context.getSystemService(ClipboardManager::class.java)
      .setPrimaryClip(ClipData.newPlainText(copyTitle, report))
  }

  val backdrop = rememberKeiHomeBlurBackdrop()
  val scrollState = rememberScrollState()
  val behavior = MiuixScrollBehavior()
  val scrollable by remember(scrollState) {
    derivedStateOf { scrollState.canScrollForward || scrollState.canScrollBackward }
  }
  var rustCratesExpanded by rememberSaveable { mutableStateOf(false) }

  Scaffold(
    backdrop = backdrop,
    modifier = Modifier.testTag("environment.page"),
    topBar = {
      BlurredBar(backdrop, backdrop != null) {
        TopAppBar(
          title = stringResource(R.string.environment_details_title),
          scrollBehavior = behavior,
          color = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
          navigationIcon = {
            IconButton(onClick = onBack, modifier = Modifier.testTag("environment.back")) {
              Icon(
                rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward, defaultSize = 28.dp),
                stringResource(R.string.pack_back),
              )
            }
          },
          actions = {
            Os4RefreshIconButton(
              busy = refreshing,
              onClick = model::refreshDeviceEnvironment,
              contentDescription = stringResource(R.string.refresh),
              modifier = Modifier.testTag("environment.refresh"),
            )
            Os4CopyIconButton(
              onClick = copyReport,
              contentDescription = stringResource(R.string.environment_copy_details),
              modifier = Modifier.testTag("environment.copy"),
            )
          },
        )
      }
    },
  ) { insets ->
    val topPadding = insets.calculateTopPadding() + 4.dp
    val bottomPadding = insets.calculateBottomPadding() + 24.dp
    Box(Modifier.fillMaxSize()) {
      Box(
        Modifier.fillMaxSize()
          .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier),
        contentAlignment = Alignment.TopCenter,
      ) {
        Column(
          Modifier.widthIn(max = 840.dp).fillMaxSize().testTag("environment.scroll")
            .keiHomeTopBarScroll(behavior)
            .verticalScroll(scrollState, overscrollEffect = null)
            .padding(start = 16.dp, end = 16.dp, top = topPadding, bottom = bottomPadding),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          DeviceAndSystemSection(details)
          LauncherIdentitySection(details)
          if (details.launcherBuild.hasRustSdkInfo) {
            LauncherRustSdkSection(
              build = details.launcherBuild,
              expanded = rustCratesExpanded,
              onToggleExpanded = { rustCratesExpanded = !rustCratesExpanded },
            )
          }
          if (details.launcherBuild.hasFlutterStackInfo) {
            LauncherFlutterSection(details.launcherBuild)
          }
          KeiHomeModuleSection(
            version = moduleVersion,
            minSdk = context.applicationInfo.minSdkVersion,
            targetSdk = context.applicationInfo.targetSdkVersion,
          )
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

@Composable
private fun DeviceAndSystemSection(details: AboutDeviceDetails) {
  EnvironmentSectionTitle(R.string.environment_section_device_system)
  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    val deviceIds = listOf(Build.DEVICE, Build.MODEL).distinct().joinToString(" · ")
    EnvironmentKeyValueRow(
      title = stringResource(R.string.polish_about_device),
      value = details.marketName,
      secondaryValue = deviceIds,
    )
    Os4InsetDivider(start = 16.dp)
    EnvironmentKeyValueRow(
      title = stringResource(R.string.polish_about_system),
      value = Build.VERSION.INCREMENTAL,
      secondaryValue = stringResource(
        R.string.environment_android_api_value,
        Build.VERSION.RELEASE,
        Build.VERSION.SDK_INT,
      ),
    )
    details.securityPatch?.takeIf(String::isNotBlank)?.let { patch ->
      Os4InsetDivider(start = 16.dp)
      EnvironmentKeyValueRow(
        title = stringResource(R.string.environment_security_patch),
        value = patch,
      )
    }
    details.kernelVersion?.takeIf(String::isNotBlank)?.let { kernel ->
      Os4InsetDivider(start = 16.dp)
      EnvironmentKeyValueRow(
        title = stringResource(R.string.environment_kernel_version),
        value = kernel,
      )
    }
    details.rustVersion?.takeIf(String::isNotBlank)?.let { rust ->
      Os4InsetDivider(start = 16.dp)
      EnvironmentKeyValueRow(
        title = stringResource(R.string.polish_about_rust),
        value = rust,
      )
    }
    details.systemRuntime.flutterEngine?.takeIf(String::isNotBlank)?.let { engine ->
      Os4InsetDivider(start = 16.dp)
      EnvironmentKeyValueRow(
        title = stringResource(R.string.environment_system_flutter_engine),
        value = engine,
      )
    }
    details.systemRuntime.dartSdk?.takeIf(String::isNotBlank)?.let { dart ->
      Os4InsetDivider(start = 16.dp)
      EnvironmentKeyValueRow(
        title = stringResource(R.string.environment_system_dart_sdk),
        value = dart,
      )
    }
  }
}

@Composable
private fun LauncherIdentitySection(details: AboutDeviceDetails) {
  EnvironmentSectionTitle(R.string.environment_section_launcher)
  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    details.launcherPackage?.takeIf(String::isNotBlank)?.let { pkg ->
      EnvironmentKeyValueRow(
        title = stringResource(R.string.environment_launcher_package),
        value = pkg,
        monospace = true,
      )
      Os4InsetDivider(start = 16.dp)
    }
    val launcherVersion = details.launcherVersion ?: stringResource(R.string.polish_about_unavailable)
    val launcherSummary = buildList {
      details.launcherVersionCode?.let { add(it.toString()) }
      val min = details.launcherMinSdk
      val target = details.launcherTargetSdk
      if (min != null && target != null) {
        add(stringResource(R.string.environment_sdk_range_value, min, target))
      }
      details.launcherCompileSdk?.takeIf { it > 0 }?.let {
        add(stringResource(R.string.environment_compile_sdk_value, it))
      }
    }.joinToString(" · ").ifBlank { null }
    EnvironmentKeyValueRow(
      title = stringResource(R.string.environment_launcher_version),
      value = launcherVersion,
      summary = launcherSummary,
      stackLongValue = true,
    )
    details.launcherBuild.launcherRevision?.takeIf(String::isNotBlank)?.let { revision ->
      Os4InsetDivider(start = 16.dp)
      EnvironmentKeyValueRow(
        title = stringResource(R.string.about_launcher_revision),
        value = revision,
        monospace = true,
      )
    } ?: details.launcherBuild.vcsRevision?.takeIf(String::isNotBlank)?.let { revision ->
      Os4InsetDivider(start = 16.dp)
      EnvironmentKeyValueRow(
        title = stringResource(R.string.about_launcher_source_revision),
        value = revision,
        monospace = true,
      )
    }
    details.launcherBuild.uiRevision?.takeIf(String::isNotBlank)?.let { revision ->
      Os4InsetDivider(start = 16.dp)
      EnvironmentKeyValueRow(
        title = stringResource(R.string.about_launcher_ui_revision),
        value = revision,
        monospace = true,
      )
    }
  }
}

@Composable
private fun LauncherRustSdkSection(
  build: LauncherBuildVersions,
  expanded: Boolean,
  onToggleExpanded: () -> Unit,
) {
  EnvironmentSectionTitle(R.string.environment_section_launcher_rust_sdk)
  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    var hasPrevious = false
    build.hyperOsRustSdk?.let { sdk ->
      EnvironmentKeyValueRow(
        title = stringResource(R.string.environment_hyperos_rust_sdk),
        summary = pluralStringResource(
          R.plurals.environment_rust_sdk_modules,
          build.hyperOsRustSdkCount,
          stringResource(R.string.environment_rust_scope_main),
          build.hyperOsRustSdkCount,
        ),
        value = sdk,
      )
      hasPrevious = true
    }
    build.engineRustSdk?.let { sdk ->
      if (hasPrevious) Os4InsetDivider(start = 16.dp)
      EnvironmentKeyValueRow(
        title = stringResource(R.string.environment_engine_rust_sdk),
        summary = pluralStringResource(
          R.plurals.environment_rust_sdk_modules,
          build.engineRustSdkCount,
          stringResource(R.string.environment_rust_scope_engine),
          build.engineRustSdkCount,
        ),
        value = sdk,
      )
      hasPrevious = true
    }
    build.widgetRustSdk?.let { sdk ->
      if (hasPrevious) Os4InsetDivider(start = 16.dp)
      EnvironmentKeyValueRow(
        title = stringResource(R.string.environment_widget_rust_sdk),
        summary = pluralStringResource(
          R.plurals.environment_rust_sdk_modules,
          build.widgetRustSdkCount,
          stringResource(R.string.environment_rust_scope_widget),
          build.widgetRustSdkCount,
        ),
        value = sdk,
      )
      hasPrevious = true
    }
    build.resourcesRustSdk?.let { sdk ->
      if (hasPrevious) Os4InsetDivider(start = 16.dp)
      EnvironmentKeyValueRow(
        title = stringResource(R.string.environment_resources_rust_sdk),
        summary = pluralStringResource(
          R.plurals.environment_rust_sdk_modules,
          1,
          stringResource(R.string.environment_rust_scope_resources),
          1,
        ),
        value = sdk,
      )
      hasPrevious = true
    }
    build.flutterRustBridge?.let { frb ->
      if (hasPrevious) Os4InsetDivider(start = 16.dp)
      EnvironmentKeyValueRow(
        title = stringResource(R.string.environment_flutter_rust_bridge),
        value = frb,
      )
      hasPrevious = true
    }
    if (build.nativeRustLibraries.isNotEmpty()) {
      if (hasPrevious) Os4InsetDivider(start = 16.dp)
      val totalCrates = build.nativeRustLibraries.sumOf { it.crates.size }
      val disclosureTitle = stringResource(R.string.environment_rust_crates_title)
      Os4DisclosureHeader(
        title = disclosureTitle,
        summary = pluralStringResource(
          R.plurals.environment_rust_crates_summary,
          totalCrates,
          totalCrates,
        ),
        expanded = expanded,
        actionLabel = stringResource(
          if (expanded) R.string.release_notes_ui_collapse else R.string.release_notes_ui_expand,
          disclosureTitle,
        ),
        stateLabel = stringResource(if (expanded) R.string.dashboard_expanded else R.string.dashboard_collapsed),
        onToggle = onToggleExpanded,
        modifier = Modifier.fillMaxWidth().testTag("environment.rust.crates.toggle"),
      )
      Os4DisclosureContent(expanded = expanded) {
        HorizontalDivider(color = MiuixTheme.colorScheme.dividerLine)
        Column(
          Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          build.nativeRustLibraries.forEachIndexed { libIndex, lib ->
            if (libIndex > 0) HorizontalDivider(color = MiuixTheme.colorScheme.dividerLine)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Text(
                text = lib.library,
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                color = MiuixTheme.colorScheme.primary,
              )
              lib.crates.forEach { crate ->
                Row(
                  Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Text(
                    text = crate.name,
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    style = MiuixTheme.textStyles.footnote1,
                    fontFamily = FontFamily.Monospace,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    text = crate.version,
                    style = MiuixTheme.textStyles.footnote1.copy(fontFeatureSettings = "tnum"),
                    fontFamily = FontFamily.Monospace,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                    maxLines = 1,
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

@Composable
private fun LauncherFlutterSection(build: LauncherBuildVersions) {
  EnvironmentSectionTitle(R.string.environment_section_launcher_flutter)
  val rows = listOf(
    stringResource(R.string.environment_launcher_flutter_sdk) to build.flutter,
    "hyperos" to build.hyperOs,
    "hyper_theme" to build.hyperTheme,
    "rust_maml_sdk" to build.rustMamlSdk,
  ).mapNotNull { (title, value) -> value?.takeIf(String::isNotBlank)?.let { title to it } }
  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    rows.forEachIndexed { index, (title, value) ->
      if (index > 0) Os4InsetDivider(start = 16.dp)
      EnvironmentKeyValueRow(
        title = title,
        value = value,
        stackLongValue = value.length > 26,
      )
    }
  }
}

@Composable
private fun KeiHomeModuleSection(version: String, minSdk: Int, targetSdk: Int) {
  EnvironmentSectionTitle(R.string.app_name)
  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
    EnvironmentKeyValueRow(
      title = stringResource(R.string.environment_module_version),
      value = version,
      stackLongValue = version.length > 22,
    )
    Os4InsetDivider(start = 16.dp)
    EnvironmentKeyValueRow(
      title = stringResource(R.string.polish_about_package),
      value = BuildConfig.APPLICATION_ID,
      secondaryValue = stringResource(R.string.polish_about_api_value, minSdk, targetSdk),
    )
  }
}

@Composable
private fun EnvironmentSectionTitle(@StringRes titleRes: Int) {
  Spacer(Modifier.height(4.dp))
  SmallTitle(
    text = stringResource(titleRes),
    modifier = Modifier.semantics { heading() },
  )
}

@Composable
private fun EnvironmentKeyValueRow(
  title: String,
  value: String,
  summary: String? = null,
  secondaryValue: String? = null,
  monospace: Boolean = false,
  stackLongValue: Boolean = false,
) {
  val largeFont = LocalDensity.current.fontScale >= 1.3f
  val stacked = stackLongValue || largeFont
  val valueStyle = MiuixTheme.textStyles.body2.copy(
    fontFeatureSettings = "tnum",
    fontFamily = if (monospace) FontFamily.Monospace else MiuixTheme.textStyles.body2.fontFamily,
  )
  if (stacked) {
    val combinedSummary = listOfNotNull(
      value.takeIf(String::isNotBlank),
      secondaryValue?.takeIf(String::isNotBlank),
      summary?.takeIf(String::isNotBlank),
    ).joinToString("\n")
    BasicComponent(
      title = title,
      summary = combinedSummary,
    )
  } else {
    BasicComponent(
      title = title,
      summary = summary,
      endActions = {
        Column(horizontalAlignment = Alignment.End) {
          Text(
            text = value,
            style = valueStyle,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          if (!secondaryValue.isNullOrBlank()) {
            Text(
              text = secondaryValue,
              style = MiuixTheme.textStyles.footnote2.copy(fontFeatureSettings = "tnum"),
              color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
              textAlign = TextAlign.End,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      },
    )
  }
}

internal fun formatEnvironmentReport(
  appName: String,
  moduleVersion: String,
  packageName: String,
  details: AboutDeviceDetails,
  deviceCodename: String,
  deviceModel: String,
  systemBuild: String,
  androidRelease: String,
  androidSdk: Int,
): String = buildString {
  appendLine("$appName $moduleVersion")
  appendLine("Package: $packageName")
  val deviceIds = listOf(deviceCodename, deviceModel).filter(String::isNotBlank).distinct().joinToString(" · ")
  appendLine("Device: ${details.marketName}" + if (deviceIds.isNotEmpty()) " ($deviceIds)" else "")
  appendLine("System: $systemBuild (Android $androidRelease, API $androidSdk)")
  details.securityPatch?.takeIf(String::isNotBlank)?.let { appendLine("Security patch: $it") }
  details.kernelVersion?.takeIf(String::isNotBlank)?.let { appendLine("Kernel: $it") }
  details.rustVersion?.takeIf(String::isNotBlank)?.let { appendLine("System Rust runtime: $it") }
  details.systemRuntime.flutterEngine?.takeIf(String::isNotBlank)?.let { appendLine("System Flutter engine: $it") }
  details.systemRuntime.dartSdk?.takeIf(String::isNotBlank)?.let { appendLine("System Dart SDK: $it") }
  details.launcherPackage?.takeIf(String::isNotBlank)?.let { appendLine("Launcher package: $it") }
  details.launcherVersion?.takeIf(String::isNotBlank)?.let { ver ->
    val code = details.launcherVersionCode?.let { " ($it)" }.orEmpty()
    val compile = details.launcherCompileSdk?.takeIf { it > 0 }?.let { ", compileSdk=$it" }.orEmpty()
    appendLine("Launcher: $ver$code$compile")
  }
  with(details.launcherBuild) {
    launcherRevision?.let { appendLine("HyperLauncher: $it") }
      ?: vcsRevision?.let { appendLine("Launcher revision: $it") }
    uiRevision?.let { appendLine("HyperLauncherUI: $it") }
    hyperOsRustSdk?.let {
      val count = if (hyperOsRustSdkCount > 0) " ($hyperOsRustSdkCount crates)" else ""
      appendLine("HyperOS Rust SDK: $it$count")
    }
    engineRustSdk?.let { appendLine("Engine Rust SDK: $it") }
    widgetRustSdk?.let {
      val count = if (widgetRustSdkCount > 0) " ($widgetRustSdkCount crates)" else ""
      appendLine("Widget Rust SDK: $it$count")
    }
    resourcesRustSdk?.let { appendLine("Resources Rust SDK: $it") }
    flutterRustBridge?.let { appendLine("flutter_rust_bridge: $it") }
    flutter?.let { appendLine("Launcher Flutter: $it") }
    hyperOs?.let { appendLine("Launcher hyperos: $it") }
    hyperTheme?.let { appendLine("Launcher hyper_theme: $it") }
    rustMamlSdk?.let { appendLine("Launcher rust_maml_sdk: $it") }
  }
}.trimEnd()
