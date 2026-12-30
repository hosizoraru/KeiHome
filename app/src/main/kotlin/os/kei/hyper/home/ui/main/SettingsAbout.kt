package os.kei.hyper.home.ui.main

import os.kei.hyper.home.ui.components.Os4TrailingChevron

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Process
import android.os.Build
import android.os.UserManager
import android.system.Os
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import os.kei.hyper.home.MainActivity
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppIconPreviews
import os.kei.hyper.home.data.IconCapabilityStatus
import os.kei.hyper.home.data.InstalledIconCapability
import os.kei.hyper.home.ui.components.about.AboutBackground
import os.kei.hyper.home.ui.components.BlurredBar
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.components.KeiHomeTopAppBar as TopAppBar
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4CopyIconButton
import os.kei.hyper.home.ui.components.Os4IconBadge
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.rememberKeiHomeBlurBackdrop
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import os.kei.hyper.home.ui.theme.LocalKeiHomeScrollEndHaptic
import androidx.compose.foundation.layout.Row
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.basic.Icon
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Link
import top.yukonga.miuix.kmp.icon.symbol.Log1
import top.yukonga.miuix.kmp.icon.symbol.MyDevice
import top.yukonga.miuix.kmp.icon.symbol.Share
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
internal fun AboutScreen(model: HomeViewModel, onBack: () -> Unit, onOpenNotices: () -> Unit,
  onOpenContributors: () -> Unit, onOpenEnvironment: () -> Unit) {
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val aboutScroll = rememberScrollState()
  var heroHeightPx by remember { mutableIntStateOf(0) }
  var overscrollOffset by remember { mutableFloatStateOf(0f) }
  val scrollProgress: () -> Float = {
    if (heroHeightPx > 0) (aboutScroll.value.toFloat() / heroHeightPx).coerceIn(0f, 1f) else 0f
  }
  val titleVisible by remember {
    derivedStateOf { heroHeightPx > 0 && aboutScroll.value >= heroHeightPx * 0.45f }
  }
  val heroCollapsed by remember {
    derivedStateOf { heroHeightPx > 0 && aboutScroll.value >= heroHeightPx }
  }
  val contentScrolled by remember {
    derivedStateOf { aboutScroll.canScrollBackward || overscrollOffset < -1f }
  }
  val deviceEnvironment by model.deviceEnvironment.collectAsStateWithLifecycle()
  val titleAlpha = animateFloatAsState(if (titleVisible) 1f else 0f, tween(200), label = "About title")
  val barBgAlpha = animateFloatAsState(if (heroCollapsed) 1f else 0f, tween(200), label = "About bar bg")
  LaunchedEffect(model, lifecycle) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.observeCurrentIconAppearance() }
  }
  val context = LocalContext.current
  val appName = stringResource(R.string.app_name)
  val version = stringResource(R.string.polish_about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
  val copyVersion = {
    context.getSystemService(ClipboardManager::class.java)
      .setPrimaryClip(ClipData.newPlainText(appName, "$appName $version\n${BuildConfig.APPLICATION_ID}"))
  }
  val backdrop = rememberKeiHomeBlurBackdrop()
  val hapticEnabled = LocalKeiHomeScrollEndHaptic.current
  Scaffold(containerColor = Color.Transparent, backdrop = backdrop, topBar = {
    BlurredBar(backdrop, backdrop != null) {
      TopAppBar(
        title = appName,
        isContentScrolled = contentScrolled,
        backgroundAlpha = { barBgAlpha.value },
        titleAlpha = { titleAlpha.value },
        expandable = false,
        color = MiuixTheme.colorScheme.surface,
        navigationIcon = { IconButton(onClick = onBack, minHeight = 48.dp, minWidth = 48.dp) {
          Icon(rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward, defaultSize = 28.dp), stringResource(R.string.pack_back))
        } },
        actions = {
          Os4CopyIconButton(
            onClick = copyVersion,
            contentDescription = stringResource(R.string.polish_copy_version),
            minHeight = 48.dp, minWidth = 48.dp,
            modifier = Modifier.testTag("aboutCopy"),
          )
        },
      )
    }
  }) { insets ->
    BoxWithConstraints(Modifier.fillMaxSize()
      .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)) {
      val heroHeight = (maxHeight * 0.36f).coerceIn(210.dp, 300.dp)
      AboutBackground(alpha = { 1f - scrollProgress() }) {
        Column(
          Modifier.fillMaxSize().testTag("about.scroll")
            .then(if (hapticEnabled) Modifier.scrollEndHaptic() else Modifier)
            .overScrollVertical(onOffsetChanged = { overscrollOffset = it })
            .verticalScroll(aboutScroll, overscrollEffect = null)
            .padding(
              start = 16.dp,
              end = 16.dp,
              top = insets.calculateTopPadding(),
              bottom = insets.calculateBottomPadding(),
            ),
        ) {
          Box(Modifier.fillMaxWidth().height(heroHeight).onSizeChanged { heroHeightPx = it.height },
            contentAlignment = Alignment.Center) { AboutHero(model, scrollProgress = scrollProgress) }
          AboutLinks(showSource = true, showNotices = true, onOpenNotices = onOpenNotices,
            onOpenContributors = onOpenContributors, onBackground = true)
          Spacer(Modifier.height(12.dp))
          AboutEnvironmentEntry(deviceEnvironment, onOpenEnvironment)
          Spacer(Modifier.height(32.dp))
        }
      }
    }
  }
}

@Composable
internal fun AboutHero(model: HomeViewModel, scrollProgress: () -> Float = { 0f }) {
  val appName = stringResource(R.string.app_name)
  val version = stringResource(R.string.polish_about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
  val dark = LocalKeiHomeDarkTheme.current
  val titleColors = if (dark) listOf(Color(0xff85dcea), Color(0xffa9a4ff))
    else listOf(Color(0xff155d7b), Color(0xff5044a6))
  // Stagger hero fade-out in draw phase so scrolling never recomposes the hero subtree.
  fun Modifier.heroFade(start: Float, span: Float = 0.28f): Modifier = graphicsLayer {
    val p = ((scrollProgress() - start) / span).coerceIn(0f, 1f)
    alpha = 1f - p
    scaleX = 1f - p * 0.05f
    scaleY = 1f - p * 0.05f
  }
  Column(Modifier.fillMaxWidth().testTag("about.hero").padding(horizontal = 12.dp, vertical = 16.dp),
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Box(Modifier.heroFade(0.32f)) { AboutAppIcon(model) }
    Text(appName, modifier = Modifier.heroFade(0.18f),
      style = MiuixTheme.textStyles.title1.copy(brush = Brush.linearGradient(titleColors),
        fontSize = 36.sp, fontWeight = FontWeight.Bold), textAlign = TextAlign.Center)
    val darkTheme = LocalKeiHomeDarkTheme.current
    Text(
      version,
      modifier = Modifier.heroFade(0.05f)
        .squircleBackground(
          if (darkTheme) MiuixTheme.colorScheme.onSurface.copy(alpha = 0.10f)
          else Color.White.copy(alpha = 0.66f),
          12.dp,
        )
        .then(
          if (darkTheme) Modifier
          else Modifier.squircleBorder(0.5.dp, Color.White.copy(alpha = 0.88f), 12.dp),
        )
        .padding(horizontal = 12.dp, vertical = 5.dp),
      style = MiuixTheme.textStyles.footnote1,
      fontWeight = FontWeight.Medium,
      color = if (darkTheme) MiuixTheme.colorScheme.onSurfaceSecondary else Color(0xFF3C404B),
      textAlign = TextAlign.Center,
    )
  }
}

@Composable
private fun AboutAppIcon(model: HomeViewModel) {
  val context = LocalContext.current
  val source by model.browserSource.collectAsStateWithLifecycle()
  val monet by model.monet.collectAsStateWithLifecycle()
  val configuration = androidx.compose.ui.platform.LocalConfiguration.current.toString()
  val previews by produceState<AppIconPreviews?>(null, model, source?.revision, configuration) {
    val active = source
    val entry = active?.entries?.get(MainActivity::class.java.name) ?: active?.entries?.get(context.packageName)
    val themed = try {
      if (entry != null && active != null) model.currentPreviews.load(active, entry) else null
    } catch (cancelled: CancellationException) { throw cancelled
    } catch (_: Exception) { null }
    value = themed?.takeIf { it.light != null || it.dark != null || it.lightMonochrome != null || it.darkMonochrome != null } ?: run {
      val serial = context.getSystemService(UserManager::class.java)?.getSerialNumberForUser(Process.myUserHandle()) ?: -1L
      model.previews.load(InstalledIconCapability(context.packageName, context.packageName, serial, true,
        IconCapabilityStatus.UNKNOWN, IconCapabilityStatus.UNKNOWN, versionCode = BuildConfig.VERSION_CODE.toLong()), 256)
    }
  }
  val colors = remember(monet.snapshot) { previewColors(monet.snapshot) }
  CurrentAppearanceIcon(previews, monet.snapshot?.monochrome?.enabled == true, colors, Modifier.size(96.dp)) {
    Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null,
      modifier = Modifier.size(96.dp)
        .squircleSurface(androidx.compose.ui.res.colorResource(R.color.ic_launcher_background), 25.dp))
  }
}

@Composable
internal fun AboutLinks(showSource: Boolean, showNotices: Boolean, onOpenNotices: () -> Unit,
  onBackground: Boolean = false, showChannel: Boolean = true, onOpenContributors: (() -> Unit)? = null) {
  val context = LocalContext.current
  val uriHandler = LocalUriHandler.current
  val linkMargin = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
  val links: @Composable ColumnScope.() -> Unit = {
    var hasPrevious = false
    if (showSource) {
      BasicComponent(
        title = stringResource(R.string.settings_source),
        insideMargin = linkMargin,
        onClick = { uriHandler.openUri(ProjectLinks.SOURCE_URL) },
        onClickLabel = stringResource(R.string.settings_source_open),
        startAction = { Os4IconBadge(MiuixIcons.Symbol.Link.toCachedImageVector(), Os4BadgePalette.Indigo, size = 32.dp, cornerRadius = 9.dp, iconSize = 17.dp) },
        endActions = {
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("GitHub", style = MiuixTheme.textStyles.footnote1,
              color = MiuixTheme.colorScheme.onSurfaceSecondary)
            Icon(actionIcon(PageActionIcon.OPEN_EXTERNAL),
              stringResource(R.string.settings_source_open),
              modifier = Modifier.size(16.dp),
              tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
          }
        },
      )
      hasPrevious = true
    }
    if (showChannel) {
      if (hasPrevious) Os4InsetDivider(start = 60.dp)
      BasicComponent(
        title = stringResource(R.string.update_channel),
        insideMargin = linkMargin,
        startAction = { Os4IconBadge(MiuixIcons.Symbol.Share.toCachedImageVector(), Os4BadgePalette.Blue, size = 32.dp, cornerRadius = 9.dp, iconSize = 17.dp) },
        onClick = {
          if (!UpdateChannel.open(context))
            android.widget.Toast.makeText(context, R.string.update_channel_failed, android.widget.Toast.LENGTH_LONG).show()
        },
        endActions = {
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
              stringResource(R.string.update_channel_summary),
              style = MiuixTheme.textStyles.footnote1,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Icon(actionIcon(PageActionIcon.OPEN_EXTERNAL), null,
              modifier = Modifier.size(16.dp),
              tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
          }
        },
      )
      hasPrevious = true
    }
    if (showNotices) {
      if (hasPrevious) Os4InsetDivider(start = 60.dp)
      BasicComponent(
        title = stringResource(R.string.settings_notices),
        insideMargin = linkMargin,
        onClick = onOpenNotices,
        modifier = Modifier.testTag("about.notices"),
        startAction = { Os4IconBadge(MiuixIcons.Symbol.Log1.toCachedImageVector(), Os4BadgePalette.Teal, size = 32.dp, cornerRadius = 9.dp, iconSize = 17.dp) },
        endActions = { Os4TrailingChevron() },
      )
      hasPrevious = true
    }
    if (onOpenContributors != null) {
      if (hasPrevious) Os4InsetDivider(start = 60.dp)
      BasicComponent(
        title = stringResource(R.string.about_contributors_title),
        insideMargin = linkMargin,
        onClick = onOpenContributors,
        modifier = Modifier.testTag("about.contributors"),
        startAction = { Os4IconBadge(MiuixIcons.Symbol.Info.toCachedImageVector(), Os4BadgePalette.Pink, size = 32.dp, cornerRadius = 9.dp, iconSize = 17.dp) },
        endActions = { Os4TrailingChevron() },
      )
    }
  }
  if (onBackground) GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp), content = links)
  else Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp), content = links)
}

@Composable
private fun AboutEnvironmentEntry(
  deviceEnvironment: AboutDeviceDetails?,
  onOpenEnvironment: () -> Unit,
) {
  val summary = remember(deviceEnvironment) {
    val system = Build.VERSION.INCREMENTAL
      .substringBeforeLast('.', Build.VERSION.INCREMENTAL)
      .takeIf(String::isNotBlank)
    val launcher = deviceEnvironment?.launcherVersion?.let(::compactLauncherVersion)?.replace(' ', '\u00A0')
    val compact = listOfNotNull(system, launcher).joinToString(" · ")
    compact.ifBlank { deviceEnvironment?.marketName?.takeIf(String::isNotBlank) ?: Build.MODEL }
  }.ifBlank { stringResource(R.string.environment_details_entry_fallback) }
  GlassCard(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    BasicComponent(
      title = stringResource(R.string.environment_details_title),
      summary = summary,
      insideMargin = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
      onClick = onOpenEnvironment,
      modifier = Modifier.testTag("about.environment"),
      startAction = {
        Os4IconBadge(
          icon = MiuixIcons.Symbol.MyDevice.toCachedImageVector(),
          tint = Os4BadgePalette.Purple,
          size = 32.dp,
          cornerRadius = 9.dp,
          iconSize = 17.dp,
        )
      },
      endActions = { Os4TrailingChevron() },
    )
  }
}

internal data class AboutDeviceDetails(
  val marketName: String,
  val launcherVersion: String?,
  val rustVersion: String?,
  val launcherPackage: String? = null,
  val launcherBuild: LauncherBuildVersions = LauncherBuildVersions(),
  val launcherVersionCode: Long? = null,
  val launcherMinSdk: Int? = null,
  val launcherTargetSdk: Int? = null,
  val launcherCompileSdk: Int? = null,
  val securityPatch: String? = null,
  val kernelVersion: String? = null,
  val systemRuntime: SystemRuntimeVersions = SystemRuntimeVersions(),
)

internal fun loadAboutDeviceDetails(
  context: android.content.Context,
  grantedScope: Set<String> = emptySet(),
): AboutDeviceDetails {
  val launcherPackage = os.kei.hyper.home.data.SupportedLaunchers.resolveActiveSystemLauncher(context, grantedScope)
  val launcher = launcherPackage?.let {
    runCatching { context.packageManager.getPackageInfo(it, 0) }.getOrNull()
  }
  val appInfo = launcher?.applicationInfo
  val kernel = systemProperty("ro.kernel.version").ifBlank {
    runCatching { Os.uname().release.substringBefore('-') }.getOrDefault("")
  }.ifBlank { null }
  return AboutDeviceDetails(
    marketName = systemProperty("ro.product.marketname").ifBlank { Build.MODEL },
    launcherVersion = launcher?.versionName,
    rustVersion = systemProperty("rust.runtime_version").ifBlank { null },
    launcherPackage = launcherPackage,
    launcherBuild = appInfo?.sourceDir?.let(LauncherBuildVersions::read) ?: LauncherBuildVersions(),
    launcherVersionCode = launcher?.longVersionCode,
    launcherMinSdk = appInfo?.minSdkVersion?.takeIf { it > 0 },
    launcherTargetSdk = appInfo?.targetSdkVersion?.takeIf { it > 0 },
    launcherCompileSdk = appInfo?.compileSdkVersion?.takeIf { it > 0 },
    securityPatch = Build.VERSION.SECURITY_PATCH.takeIf(String::isNotBlank),
    kernelVersion = kernel,
    systemRuntime = SystemRuntimeVersions.read(),
  )
}

private fun systemProperty(key: String): String = runCatching {
  val property = Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
  (property.invoke(null, key) as? String)?.trim().orEmpty()
}.getOrDefault("")
