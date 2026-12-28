package os.kei.hyper.home.ui.main

import android.content.Intent
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.data.SearchCapsuleChoice
import os.kei.hyper.home.data.SearchCapsuleMode
import os.kei.hyper.home.data.SearchCapsulePreferences
import os.kei.hyper.home.status.FrameworkConnection
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4TrailingChevron
import os.kei.hyper.home.ui.components.OverlaySpinnerPreference
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.os4SheetScrollPadding
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Immutable
internal data class SearchCapsuleUiState(
  val saved: SearchCapsuleChoice? = null,
  val pending: SearchCapsuleChoice? = null,
  val saving: Boolean = false,
  val failed: Boolean = false,
  val unavailable: Boolean = false,
)

@Immutable
private data class LaunchableAppEntry(val packageName: String, val label: String)

internal class SearchCapsuleSettings(
  scope: CoroutineScope,
  private val inScope: () -> Boolean,
  private val onSaved: () -> Unit = {},
) {
  val state: StateFlow<SearchCapsuleUiState>
    field = MutableStateFlow(SearchCapsuleUiState())
  private val mutex = Mutex()
  private val saves = DesktopSettingSaveQueue<SearchCapsuleChoice>(scope, mutex, inScope)

  fun reset() {
    saves.reset()
    state.value = SearchCapsuleUiState()
  }

  suspend fun read() = mutex.withLock {
    val service = FrameworkConnection.service.value ?: return@withLock
    if (!inScope() || state.value.saving || state.value.pending != null) return@withLock
    try {
      val choice = SearchCapsulePreferences.read(service)
      if (FrameworkConnection.service.value === service) {
        state.update { if (it.saving) it else SearchCapsuleUiState(saved = choice) }
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: UnsupportedOperationException) {
      if (FrameworkConnection.service.value === service) {
        state.update { if (it.saving) it else it.copy(unavailable = true) }
      }
    } catch (_: Exception) {
      if (FrameworkConnection.service.value === service) {
        state.update { if (it.saving) it else it.copy(failed = true) }
      }
    }
  }

  fun setMode(mode: SearchCapsuleMode) {
    val base = state.value.pending ?: state.value.saved ?: SearchCapsuleChoice()
    if (base.mode != mode || state.value.saved == null) save(base.copy(mode = mode))
  }

  fun setTargetPackage(packageName: String) {
    val clean = packageName.trim()
    if (!SearchCapsulePreferences.isValidPackage(clean)) return
    val base = state.value.pending ?: state.value.saved ?: SearchCapsuleChoice()
    val next = base.copy(mode = SearchCapsuleMode.CUSTOM_APP, targetPackage = clean)
    if (base != next || state.value.saved == null) save(next)
  }

  fun save(choice: SearchCapsuleChoice) {
    if (state.value.unavailable) return
    saves.enqueue(
      choice,
      onQueued = { state.update { it.copy(pending = choice, saving = true, failed = false) } },
      onFailed = { _ -> state.update { it.copy(failed = true) } },
      onFinished = { state.update { it.copy(saving = false) } },
    ) { service, target, batch ->
      SearchCapsulePreferences.save(service, target)
      if (batch.isCurrent()) {
        state.update { it.copy(saved = target, pending = batch.queuedChoice, failed = false) }
        onSaved()
      }
    }
  }
}

@Composable
internal fun SearchCapsuleSettingsCard(model: HomeViewModel) {
  val context = LocalContext.current
  val state by model.searchCapsule.state.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val refreshes by model.refreshResults.collectAsStateWithLifecycle()
  val inScope = framework.launcherLabelsInScope()
  val scopeChecking = framework.desktopScopeChecking()
  val now = SystemClock.elapsedRealtime()
  val version = BuildConfig.VERSION_CODE.toLong()
  val launcherNeedsRestart = rememberLauncherNeedsRestart(runtime)
  val supported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.SEARCH_CAPSULE)
  val status = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopSearchCapsuleStatus(state, runtime, inScope, now, version, scopeChecking, launcherNeedsRestart),
    state.pending ?: state.saved,
    refreshes[5],
  )
  val activeChoice = state.pending ?: state.saved ?: SearchCapsuleChoice()
  val controlsEnabled = desktopControlEnabled(inScope, state.saving, state.unavailable, state.saved != null, supported, scopeChecking)
  var showAppPicker by remember { mutableStateOf(false) }

  val targetLabel = remember(context, activeChoice.targetPackage) {
    val pkg = activeChoice.targetPackage
    if (pkg.isEmpty()) null
    else runCatching {
      val info = context.packageManager.getApplicationInfo(pkg, 0)
      context.packageManager.getApplicationLabel(info).toString().takeIf { it.isNotBlank() } ?: pkg
    }.getOrDefault(pkg)
  }

  val modeLabels = listOf(
    R.string.search_capsule_mode_system,
    R.string.search_capsule_mode_global,
    R.string.search_capsule_mode_custom_app,
  )
  val summaryRes = when {
    status == DesktopFeatureStatus.RESTART_REQUIRED -> R.string.search_capsule_restart_summary
    !scopeChecking && supported == false -> R.string.search_capsule_unavailable
    else -> R.string.search_capsule_summary
  }

  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    OverlaySpinnerPreference(
      title = stringResource(R.string.search_capsule_title),
      summary = stringResource(summaryRes),
      items = modeLabels.map { DropdownItem(text = stringResource(it)) },
      selectedIndex = activeChoice.mode.ordinal,
      enabled = controlsEnabled,
      onSelectedIndexChange = { idx ->
        SearchCapsuleMode.entries.getOrNull(idx)?.let { mode ->
          model.searchCapsule.setMode(mode)
          if (mode == SearchCapsuleMode.CUSTOM_APP && activeChoice.targetPackage.isEmpty()) {
            showAppPicker = true
          }
        }
      },
      modifier = Modifier.testTag("search-capsule.mode"),
    )
    Os4AnimatedVisibility(
      visible = activeChoice.mode == SearchCapsuleMode.CUSTOM_APP,
      label = "search-capsule-app-row",
    ) {
      BasicComponent(
        title = stringResource(R.string.search_capsule_app_title),
        summary = targetLabel?.let { label ->
          if (label == activeChoice.targetPackage) label
          else "$label (${activeChoice.targetPackage})"
        } ?: stringResource(R.string.search_capsule_app_unset),
        enabled = controlsEnabled,
        endActions = { Os4TrailingChevron() },
        onClick = { showAppPicker = true },
        modifier = Modifier.testTag("search-capsule.app"),
      )
    }
    DesktopSettingProgress(status, Modifier.testTag("desktop.feature.search-capsule.progress"))
    Os4AnimatedVisibility(visible = state.failed && inScope, label = "search-capsule-retry") {
      BasicComponent(
        title = stringResource(R.string.launcher_labels_retry),
        enabled = !scopeChecking && !state.saving,
        onClick = {
          state.pending?.let(model.searchCapsule::save) ?: model.readSearchCapsuleSettings()
        },
      )
    }
  }

  SearchCapsuleAppPickerSheet(
    show = showAppPicker,
    selectedPackage = activeChoice.targetPackage,
    onDismiss = { showAppPicker = false },
    onSelect = { pkg ->
      showAppPicker = false
      model.searchCapsule.setTargetPackage(pkg)
    },
  )
}

@Composable
private fun SearchCapsuleAppPickerSheet(
  show: Boolean,
  selectedPackage: String,
  onDismiss: () -> Unit,
  onSelect: (String) -> Unit,
) {
  val context = LocalContext.current
  val queryState = rememberTextFieldState()
  var apps by remember { mutableStateOf<List<LaunchableAppEntry>>(emptyList()) }
  LaunchedEffect(show) {
    if (!show) return@LaunchedEffect
    queryState.clearText()
    if (apps.isNotEmpty()) return@LaunchedEffect
    apps = withContext(Dispatchers.IO) {
      val pm = context.packageManager
      val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
      pm.queryIntentActivities(intent, 0)
        .mapNotNull { info ->
          val pkg = info.activityInfo?.packageName?.takeIf(SearchCapsulePreferences::isValidPackage)
            ?: return@mapNotNull null
          if (os.kei.hyper.home.data.SupportedLaunchers.isSupported(pkg)) return@mapNotNull null
          val label = info.loadLabel(pm).toString().trim().takeUnless { it.isEmpty() } ?: pkg
          LaunchableAppEntry(pkg, label)
        }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
    }
  }
  val query = queryState.text.toString().trim().lowercase()
  val filtered = remember(apps, query) {
    if (query.isEmpty()) apps
    else apps.filter { it.label.lowercase().contains(query) || it.packageName.lowercase().contains(query) }
  }

  Os4DetailsSheet(
    show = show,
    onDismissRequest = onDismiss,
    title = stringResource(R.string.search_capsule_picker_title),
    scrollContent = false,
  ) {
    val padding = os4SheetScrollPadding()
    Column(
      Modifier.fillMaxWidth().padding(top = padding.calculateTopPadding()),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      GlassTextField(
        state = queryState,
        label = stringResource(R.string.search_capsule_picker_filter),
        lineLimits = TextFieldLineLimits.SingleLine,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
      )
      if (filtered.isEmpty()) {
        Text(
          text = stringResource(R.string.settings_search_empty),
          style = MiuixTheme.textStyles.body2,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 16.dp),
        )
      } else {
        LazyColumn(
          modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
          contentPadding = PaddingValues(bottom = padding.calculateBottomPadding()),
        ) {
          items(filtered, key = { it.packageName }) { app ->
            val selected = app.packageName == selectedPackage
            BasicComponent(
              title = app.label,
              summary = app.packageName,
              endActions = if (selected) {
                {
                  Icon(
                    rememberSymbolPainter(MiuixIcons.Symbol.Ok, defaultSize = 20.dp),
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.primary,
                  )
                }
              } else null,
              onClick = { onSelect(app.packageName) },
            )
          }
        }
      }
    }
  }
}
