package os.kei.hyper.home.ui.main

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.LruCache
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import os.kei.hyper.home.R
import os.kei.hyper.home.data.WallpaperPresetBinding
import os.kei.hyper.home.data.WallpaperPresetChoices
import os.kei.hyper.home.data.WallpaperPresetPreferences
import os.kei.hyper.home.data.WallpaperPresetResolution
import os.kei.hyper.home.data.resolveWallpaperPreset
import os.kei.hyper.home.status.FrameworkConnection
import os.kei.hyper.home.status.WallpaperPresetProtocol as Protocol
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4RefreshIconButton
import os.kei.hyper.home.ui.components.Os4ShimmerPlaceholder
import os.kei.hyper.home.ui.components.Os4TrailingChevron
import os.kei.hyper.home.ui.components.Os4ViewTabs
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.rememberOs4PressSource
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheetDefaults
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun WallpaperPresetSettingsCard(model: HomeViewModel) {
  val framework by model.framework.collectAsStateWithLifecycle()
  val service by FrameworkConnection.service.collectAsStateWithLifecycle()
  val inScope = framework.wallpaperDimmingInScope()
  var show by rememberSaveable { mutableStateOf(false) }
  var choices by remember(service) { mutableStateOf<WallpaperPresetChoices?>(null) }

  LaunchedEffect(inScope, service, show) {
    val activeService = service
    choices = if (inScope && activeService != null) {
      runCatching { WallpaperPresetPreferences.read(activeService) }.getOrNull()
    } else {
      null
    }
  }

  val summaryRes = when {
    !inScope -> R.string.wallpaper_presets_scope
    choices?.light != null && choices?.dark != null -> R.string.wallpaper_presets_summary_both
    choices?.light != null -> R.string.wallpaper_presets_summary_light_only
    choices?.dark != null -> R.string.wallpaper_presets_summary_dark_only
    else -> R.string.wallpaper_presets_summary
  }
  val press = rememberOs4PressSource()
  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
    BasicComponent(
      title = stringResource(R.string.wallpaper_presets_title),
      summary = stringResource(summaryRes),
      enabled = inScope,
      holdDownState = show && inScope,
      onClick = { show = true },
      interactionSource = press,
      endActions = { Os4TrailingChevron() },
      modifier = Modifier.testTag("wallpaper-presets.open").glassPress(press, inScope),
    )
  }
  WallpaperPresetSheet(show && inScope) { show = false }
}

@Composable
private fun WallpaperPresetSheet(show: Boolean, onDismiss: () -> Unit) {
  val context = LocalContext.current.applicationContext
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val service by FrameworkConnection.service.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  val refresh = remember { Channel<Boolean>(Channel.CONFLATED) }
  val thumbnails = remember { LruCache<String, PresetThumbnail>(24) }
  val previewPermits = remember { Semaphore(2) }
  val systemDark = isSystemInDarkTheme()
  var mode by rememberSaveable { mutableIntStateOf(if (systemDark) 1 else 0) }
  var catalog by remember { mutableStateOf<Protocol.Catalog?>(null) }
  var choices by remember(service) { mutableStateOf<WallpaperPresetChoices?>(null) }
  var loading by remember { mutableStateOf(false) }
  var loadFailed by remember { mutableStateOf(false) }
  var saving by remember { mutableStateOf(false) }
  var saveFailed by remember { mutableStateOf(false) }
  var applyingRequested by remember { mutableStateOf(false) }
  val activeService = service

  LaunchedEffect(show) {
    if (show) {
      mode = if (systemDark) 1 else 0
    } else {
      applyingRequested = false
    }
  }

  val items = remember(catalog) { catalog?.items.orEmpty().distinctBy { it.key } }
  val currentItem = remember(items) { items.firstOrNull { it.isCurrent } }
  val historyItems = remember(items) { items.filterNot { it.isCurrent } }

  val lightResolution = remember(choices?.light, items) {
    val binding = choices?.light ?: return@remember null
    if (catalog == null) null
    else resolveWallpaperPreset(binding, currentItem, historyItems, { it.key }, { it.mediaKey }, { it.legacyKey })
  }
  val darkResolution = remember(choices?.dark, items) {
    val binding = choices?.dark ?: return@remember null
    if (catalog == null) null
    else resolveWallpaperPreset(binding, currentItem, historyItems, { it.key }, { it.mediaKey }, { it.legacyKey })
  }

  val isDarkTab = mode == 1
  val selectedBinding = choices?.forMode(isDarkTab)
  val selectedResolution = if (isDarkTab) darkResolution else lightResolution
  val lightSelectedKey = lightResolution.resolvedKey()
  val darkSelectedKey = darkResolution.resolvedKey()
  val selectedKey = if (isDarkTab) darkSelectedKey else lightSelectedKey
  val otherSelectedKey = if (isDarkTab) lightSelectedKey else darkSelectedKey
  val systemActiveDark = catalog?.activeDarkMode ?: systemDark
  val isSystemActiveTab = isDarkTab == systemActiveDark
  val tabState = catalog?.stateFor(isDarkTab) ?: Protocol.PresetSyncState.IDLE
  val tabFailed = tabState == Protocol.PresetSyncState.APPLY_FAILED &&
    selectedBinding != null &&
    catalog?.stateKeyFor(isDarkTab) in setOfNotNull(selectedKey, selectedBinding.key)
  val activeApplying = (catalog?.applying == true && isSystemActiveTab) || (applyingRequested && isSystemActiveTab)
  val isApplyingAny by rememberUpdatedState(applyingRequested || catalog?.applying == true)

  LaunchedEffect(show, context, lifecycle, activeService) {
    if (!show) return@LaunchedEffect
    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
          if (!isApplyingAny) refresh.trySend(true)
        }
      }
      val resolver = context.contentResolver
      resolver.registerContentObserver(Settings.Secure.getUriFor(Protocol.SYSTEM_CONFIG), false, observer)
      try {
        refresh.trySend(true)
        for (force in refresh) {
          loading = true
          try {
            var currentChoices = if (activeService == null) null else WallpaperPresetPreferences.read(activeService)
            val result = Protocol.catalog(context, force = force) ?: run {
              delay(400)
              Protocol.catalog(context, force = force)
            }
            if (result != null && currentChoices != null && activeService != null) {
              val distinct = result.items.distinctBy { it.key }
              val cur = distinct.firstOrNull { it.isCurrent }
              val hist = distinct.filterNot { it.isCurrent }
              var migrated = false
              for ((darkMode, binding) in listOf(false to currentChoices.light, true to currentChoices.dark)) {
                if (binding == null) continue
                val resolvedItem = when (
                  val resolution = resolveWallpaperPreset(
                    target = binding,
                    current = cur,
                    history = hist,
                    key = { it.key },
                    mediaKey = { it.mediaKey },
                    legacyKey = { it.legacyKey },
                  )
                ) {
                  is WallpaperPresetResolution.AlreadyActive -> resolution.entry
                  is WallpaperPresetResolution.Apply -> resolution.entry
                  else -> null
                } ?: continue
                if (binding.key != resolvedItem.key || binding.mediaKey != resolvedItem.mediaKey) {
                  WallpaperPresetPreferences.save(
                    activeService,
                    darkMode,
                    WallpaperPresetBinding(resolvedItem.key, resolvedItem.mediaKey),
                  )
                  migrated = true
                }
              }
              if (migrated) {
                currentChoices = WallpaperPresetPreferences.read(activeService)
              }
            }
            choices = currentChoices
            if (result != null) catalog = result
            loadFailed = result == null || currentChoices == null
          } catch (failure: CancellationException) {
            throw failure
          } catch (_: Exception) {
            loadFailed = true
          } finally {
            loading = false
          }
        }
      } finally {
        resolver.unregisterContentObserver(observer)
      }
    }
  }

  LaunchedEffect(show, context, catalog?.applying, applyingRequested) {
    if (!show || (!applyingRequested && catalog?.applying != true)) return@LaunchedEffect
    repeat(30) {
      delay(500)
      val polled = Protocol.catalog(context, force = false) ?: return@repeat
      catalog = polled
      if (!polled.applying) {
        applyingRequested = false
        return@LaunchedEffect
      }
    }
    applyingRequested = false
    refresh.trySend(true)
  }

  fun select(item: Protocol.PresetItem?) {
    if (activeService == null || choices == null || saving || (item != null && loadFailed)) return
    val dark = isDarkTab
    val binding = item?.let { WallpaperPresetBinding(it.key, it.mediaKey) }
    val alreadySelected = if (item == null) selectedBinding == null else item.key == selectedKey
    val shouldApplyNow = item != null && dark == systemActiveDark && (!item.isCurrent || tabFailed)

    if (alreadySelected) {
      if (!shouldApplyNow) return
      saving = true
      saveFailed = false
      scope.launch {
        try {
          if (Protocol.applyNow(context)) {
            applyingRequested = true
          } else {
            saveFailed = true
          }
        } catch (failure: CancellationException) {
          throw failure
        } catch (_: Exception) {
          saveFailed = true
        } finally {
          saving = false
        }
      }
      return
    }

    saving = true
    saveFailed = false
    scope.launch {
      try {
        WallpaperPresetPreferences.save(activeService, dark, binding)
        choices = WallpaperPresetPreferences.read(activeService)
        if (shouldApplyNow) {
          if (Protocol.applyNow(context)) {
            applyingRequested = true
          } else {
            refresh.trySend(true)
          }
        } else if ((item == null && dark == systemActiveDark) || tabState != Protocol.PresetSyncState.IDLE) {
          refresh.trySend(false)
        }
      } catch (failure: CancellationException) {
        throw failure
      } catch (_: Exception) {
        saveFailed = true
      } finally {
        saving = false
      }
    }
  }

  val listState = rememberLazyListState()
  Os4DetailsSheet(
    show,
    onDismiss,
    title = stringResource(R.string.wallpaper_presets_title),
    scrollContent = false,
    insideMargin = GlassBottomSheetDefaults.InsideMargin,
    endAction = {
      Os4RefreshIconButton(
        busy = loading || saving || activeApplying,
        onClick = { refresh.trySend(true) },
        contentDescription = stringResource(R.string.wallpaper_presets_refresh),
        modifier = Modifier.testTag("wallpaper-presets.refresh"),
      )
    },
    headerBottomContent = {
      Os4ViewTabs(
        listOf(stringResource(R.string.wallpaper_presets_light), stringResource(R.string.wallpaper_presets_dark)),
        mode,
        { mode = it },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
      )
    },
    scrollOffset = {
      if (listState.firstVisibleItemIndex > 0) 1000f else listState.firstVisibleItemScrollOffset.toFloat()
    },
  ) {
    val status = when {
      loadFailed -> R.string.wallpaper_presets_unavailable
      saveFailed -> R.string.wallpaper_presets_save_failed
      activeApplying -> R.string.wallpaper_presets_applying
      tabFailed -> R.string.wallpaper_presets_apply_failed
      loading && catalog == null -> R.string.wallpaper_presets_loading
      catalog != null && selectedBinding != null && selectedResolution is WallpaperPresetResolution.Ambiguous ->
        R.string.wallpaper_presets_ambiguous
      catalog != null && selectedBinding != null && selectedResolution is WallpaperPresetResolution.Missing ->
        R.string.wallpaper_presets_missing
      catalog?.currentArchivable == false || catalog?.currentUnsupported == true ->
        R.string.wallpaper_presets_current_unarchivable
      catalog != null && items.isEmpty() -> R.string.wallpaper_presets_empty
      else -> null
    }
    Os4AnimatedVisibility(visible = status != null, label = "wallpaper-presets-status") {
      status?.let {
        Text(
          stringResource(it),
          modifier = Modifier.padding(horizontal = 12.dp),
          style = MiuixTheme.textStyles.body2,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
      }
    }
    val enabled = choices != null && !saving && !loadFailed
    LazyColumn(
      state = listState,
      modifier = Modifier.selectableGroup(),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      item(key = "preset.keep") {
        PresetOption(
          title = stringResource(R.string.wallpaper_presets_keep),
          summary = if (choices != null && selectedBinding == null) stringResource(R.string.wallpaper_presets_selected) else null,
          selected = choices != null && selectedBinding == null,
          enabled = choices != null && !saving,
          onClick = { select(null) },
          modifier = Modifier.animateItem(),
        )
      }
      val hasCurrent = items.any { it.isCurrent }
      itemsIndexed(items, key = { _, item -> item.key }) { index, item ->
        val isApplyingThis = activeApplying && (
          catalog?.applyingKey == item.key ||
            (catalog?.applyingKey == null && item.key == selectedKey)
          )
        val isSelectedThis = item.key == selectedKey
        val isSelectedOther = item.key == otherSelectedKey
        val rowSummary = when {
          isApplyingThis -> stringResource(R.string.wallpaper_presets_applying_item)
          isSelectedThis && isSelectedOther -> stringResource(R.string.wallpaper_presets_selected_both)
          isSelectedThis -> stringResource(R.string.wallpaper_presets_selected)
          isSelectedOther -> stringResource(
            if (isDarkTab) R.string.wallpaper_presets_selected_other_light
            else R.string.wallpaper_presets_selected_other_dark,
          )
          else -> null
        }
        val title = if (item.isCurrent) {
          stringResource(R.string.wallpaper_presets_current)
        } else {
          stringResource(R.string.wallpaper_presets_number, index + if (hasCurrent) 0 else 1)
        }
        PresetOption(
          title = title,
          summary = rowSummary,
          selected = isSelectedThis,
          enabled = enabled,
          onClick = { select(item) },
          modifier = Modifier.animateItem(),
        ) {
          val previewToken = item.previewToken
          var thumbnail by remember(item.key) { mutableStateOf(thumbnails[item.key]) }
          LaunchedEffect(show, item.key, previewToken) {
            if (!show || thumbnail?.token == previewToken) return@LaunchedEffect
            val image = previewPermits.withPermit { Protocol.preview(context, item.key) } ?: return@LaunchedEffect
            thumbnail = PresetThumbnail(previewToken, image).also { thumbnails.put(item.key, it) }
          }
          PresetPreview(thumbnail?.image)
        }
      }
    }
  }
}

private fun WallpaperPresetResolution<Protocol.PresetItem>?.resolvedKey(): String? = when (this) {
  is WallpaperPresetResolution.AlreadyActive -> entry.key
  is WallpaperPresetResolution.Apply -> entry.key
  else -> null
}

private data class PresetThumbnail(val token: String, val image: Protocol.Preview)

@Composable
private fun PresetOption(
  title: String,
  summary: String?,
  selected: Boolean,
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  preview: (@Composable RowScope.() -> Unit)? = null,
) {
  val press = rememberOs4PressSource()
  GlassCard(modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    BasicComponent(
      title = title,
      enabled = enabled,
      onClick = onClick,
      interactionSource = press,
      summary = summary,
      endActions = preview,
      modifier = Modifier.glassPress(press, enabled).semantics {
        this.selected = selected
        role = Role.RadioButton
      },
    )
  }
}

@Composable
private fun PresetPreview(preview: Protocol.Preview?) {
  Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    listOf(preview?.lock to R.string.wallpaper_dimming_lock, preview?.home to R.string.wallpaper_dimming_home)
      .forEach { (bitmap, label) ->
        Crossfade(
          targetState = bitmap,
          modifier = Modifier.width(33.dp).aspectRatio(0.51f).squircleClip(7.dp),
          animationSpec = tween(200),
          label = "wallpaper-preset-thumb",
        ) { target ->
          if (target == null) Os4ShimmerPlaceholder(Modifier.fillMaxSize(), cornerRadius = 7.dp)
          else Image(
            remember(target) { target.asImageBitmap() },
            stringResource(label),
            Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
          )
        }
      }
  }
}
