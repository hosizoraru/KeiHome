package os.kei.hyper.home.ui.main

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import os.kei.hyper.home.data.AppPreferencesState
import os.kei.hyper.home.data.DarkIconDimmingConfig
import os.kei.hyper.home.data.IconMaskMode
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.data.RecommendedIconMappings
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.data.effectiveFor
import os.kei.hyper.home.iconpack.BuiltinColorOsMappings
import os.kei.hyper.home.iconpack.CustomIconSnapshot
import os.kei.hyper.home.iconpack.CustomIconStore
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackExporter
import os.kei.hyper.home.iconpack.IconPackFormat
import os.kei.hyper.home.iconpack.IconPackLimits
import os.kei.hyper.home.iconpack.IconPackRepository
import os.kei.hyper.home.iconpack.NativeIconAdaptations
import os.kei.hyper.home.iconpack.NativePreinstalledIcons
import os.kei.hyper.home.iconpack.RecommendedPackageIcons
import os.kei.hyper.home.iconpack.effectiveDarkIconDimming
import os.kei.hyper.home.iconpack.effectiveStaticAppearanceEnabled
import os.kei.hyper.home.iconpack.perfect.PerfectIconRepository
import os.kei.hyper.home.iconpack.resolvePackIncludePalette
import os.kei.hyper.home.iconpack.resolvedPackAppearance
import os.kei.hyper.home.status.SystemIconThemeReport

/** Projection of only the preference fields that affect icon completion / update detection. */
internal data class CompletionProbePrefs(
  val systemIconFallback: SystemIconFallback,
  val systemAppNameMatching: Boolean,
  val colorOsForOtherPacks: Boolean,
  val installedIconsOnly: Boolean,
  val iconMaskMode: IconMaskMode = IconMaskMode.AUTO,
  val preservedIconPackages: Set<String>,
  val recommendedIconMappings: RecommendedIconMappings,
  val monetUnadaptedIcons: Boolean,
  val monetFullBleedIconPadding: Boolean,
  val extraIconPackages: Set<String>,
  val colorOsComponents: Map<String, Boolean>,
  val darkIconDimming: Boolean = false,
  val darkIconDimmingScope: os.kei.hyper.home.data.DarkIconDimmingScope =
    os.kei.hyper.home.data.DarkIconDimmingScope.UNADAPTED_ONLY,
  val darkIconDimmingStyle: os.kei.hyper.home.data.DarkIconDimmingStyle = os.kei.hyper.home.data.DarkIconDimmingStyle.DIMMING,
  val extraIconStyle: os.kei.hyper.home.iconpack.ExtraIconStyle =
    os.kei.hyper.home.iconpack.ExtraIconStyle.DEFAULT,
  val dynamicIconIdleRate: Boolean = false,
  val aiHdIconUseForFallback: Boolean = false,
  val aiHdIconEnhanceThirdPartyPack: Boolean = false,
) {
  val completeSystemIconConfig: Boolean
    get() = iconMaskMode != IconMaskMode.OFF

  companion object {
    fun from(state: AppPreferencesState): CompletionProbePrefs = CompletionProbePrefs(
      systemIconFallback = state.systemIconFallback,
      systemAppNameMatching = state.systemAppNameMatching,
      colorOsForOtherPacks = state.colorOsForOtherPacks,
      installedIconsOnly = state.installedIconsOnly,
      iconMaskMode = state.iconMaskMode,
      preservedIconPackages = state.preservedIconPackages,
      recommendedIconMappings = state.recommendedIconMappings,
      monetUnadaptedIcons = state.monetUnadaptedIcons,
      monetFullBleedIconPadding = state.monetFullBleedIconPadding,
      extraIconPackages = state.extraIconPackages,
      colorOsComponents = state.colorOsComponents,
      darkIconDimming = state.darkIconDimming,
      darkIconDimmingScope = state.darkIconDimmingScope,
      darkIconDimmingStyle = state.darkIconDimmingStyle,
      extraIconStyle = state.extraIconStyle,
      dynamicIconIdleRate = state.dynamicIconIdleRate,
      aiHdIconUseForFallback = state.aiHdIconUseForFallback,
      aiHdIconEnhanceThirdPartyPack = state.aiHdIconEnhanceThirdPartyPack,
    )
  }
}

/** Pure appearance settings that affect the build fingerprint without requiring any IO probe. */
internal data class AppearanceFingerprintPrefs(
  val iconPackAppearance: IconPackAppearance,
  val staticAppearanceIcons: Boolean,
) {
  companion object {
    fun from(state: AppPreferencesState): AppearanceFingerprintPrefs = AppearanceFingerprintPrefs(
      iconPackAppearance = state.iconPackAppearance,
      staticAppearanceIcons = state.staticAppearanceIcons,
    )
  }
}

/** Intermediate base inputs produced by Stage A so Stage B computes fingerprints purely in CPU. */
internal data class BuildFingerprintBase(
  val baseSourceId: String,
  val fallback: SystemIconFallback,
  val perfectSourceHash: String?,
  val systemAppNameMatching: Boolean,
  val colorOsForOtherPacks: Boolean,
  val installedIconsOnly: Boolean,
  val completeSystemIconConfig: Boolean,
  val iconMaskIdentity: String,
  val preservedPackages: Set<String>,
  val recommendedMappings: RecommendedIconMappings,
  val customIconIdentity: String?,
  val extraIconPackages: Set<String>,
  val monetUnadaptedIcons: Boolean,
  val monetFullBleedIconPadding: Boolean,
  val darkIconDimming: Boolean = false,
  val darkIconDimmingScope: os.kei.hyper.home.data.DarkIconDimmingScope =
    os.kei.hyper.home.data.DarkIconDimmingScope.UNADAPTED_ONLY,
  val darkIconDimmingStyle: os.kei.hyper.home.data.DarkIconDimmingStyle = os.kei.hyper.home.data.DarkIconDimmingStyle.DIMMING,
  val extraIconStyle: os.kei.hyper.home.iconpack.ExtraIconStyle =
    os.kei.hyper.home.iconpack.ExtraIconStyle.DEFAULT,
  val dynamicIconIdleRate: Boolean = false,
  val aiHdIconUseForFallback: Boolean = false,
  val aiHdIconEnhanceThirdPartyPack: Boolean = false,
  val colorOsComponents: Map<String, Boolean> = emptyMap(),
  val packForPolicy: IconPackDescriptor? = null,
  val includePalette: Boolean = false,
) {
  fun fingerprintFor(appearance: AppearanceFingerprintPrefs): String {
    val resolvedAppearance = resolvedPackAppearance(baseSourceId, appearance.iconPackAppearance)
    val policyPack = packForPolicy
    val rawDimConfig = DarkIconDimmingConfig(darkIconDimming, darkIconDimmingScope, darkIconDimmingStyle)
    val effectiveDim = if (policyPack != null) {
      effectiveDarkIconDimming(policyPack, resolvedAppearance, rawDimConfig, includePalette)
    } else rawDimConfig
    val effectiveStatic = if (policyPack != null) {
      effectiveStaticAppearanceEnabled(policyPack, resolvedAppearance, appearance.staticAppearanceIcons, effectiveDim)
    } else appearance.staticAppearanceIcons
    return computeIconPackBuildFingerprint(
      baseSourceId = baseSourceId,
      nativeRenderRevision = policyPack?.nativeRenderRevision,
      nativeFormat = policyPack?.format in setOf(IconPackFormat.MIUI_MTZ, IconPackFormat.MIUI_ICONS),
      appearance = resolvedAppearance,
      fallback = fallback,
      perfectSourceHash = perfectSourceHash,
      systemAppNameMatching = systemAppNameMatching,
      colorOsForOtherPacks = colorOsForOtherPacks,
      installedIconsOnly = installedIconsOnly,
      completeSystemIconConfig = completeSystemIconConfig,
      iconMaskIdentity = iconMaskIdentity,
      preservedPackages = preservedPackages,
      recommendedMappings = recommendedMappings,
      customIconIdentity = customIconIdentity,
      extraIconPackages = extraIconPackages,
      monetUnadaptedIcons = monetUnadaptedIcons,
      monetFullBleedIconPadding = monetFullBleedIconPadding,
      staticAppearanceIcons = effectiveStatic,
      darkIconDimming = effectiveDim.enabled,
      darkIconDimmingScope = effectiveDim.effectiveScope,
      darkIconDimmingStyle = effectiveDim.style,
      extraIconStyle = extraIconStyle,
      dynamicIconIdleRate = dynamicIconIdleRate,
      aiHdIconUseForFallback = aiHdIconUseForFallback,
      aiHdIconEnhanceThirdPartyPack = aiHdIconEnhanceThirdPartyPack,
    )
  }
}

internal interface CompletionProbeSession : Closeable {
  fun canComplete(component: IconPackComponent, checkCancelled: () -> Unit): Boolean
}

internal interface CompletionProbeBackend {
  suspend fun loadPackageSnapshot(): Pair<List<IconPackComponent>, Set<String>>
  suspend fun readPerfectSourceHash(fallback: SystemIconFallback): String?
  suspend fun readNativeAdaptations(packages: Set<String>, checkCancelled: () -> Unit): Map<String, String>
  suspend fun readCustomSnapshot(): CustomIconSnapshot
  suspend fun readMaskIdentity(iconMaskMode: IconMaskMode): String
  suspend fun readColorOsFallback(pack: IconPackDescriptor, colorOsForOtherPacks: Boolean): IconPackDescriptor? = null
  fun openSession(
    pack: IconPackDescriptor,
    systemFallback: SystemIconFallback?,
    systemAppNameMatching: Boolean,
    colorOsFallback: IconPackDescriptor?,
    preservedPackages: Set<String>,
    recommendedMappings: RecommendedIconMappings,
    packageMappingExclusions: Set<String>,
  ): CompletionProbeSession
}

internal class AndroidCompletionProbeBackend(
  private val application: Application,
  private val packRepository: IconPackRepository,
  private val perfectRepository: PerfectIconRepository,
  private val nativeIconAdaptations: NativeIconAdaptations,
  private val launcherIconTargets: suspend () -> List<IconPackComponent>,
) : CompletionProbeBackend {
  private val exporter = IconPackExporter(application, IconPackLimits())

  override suspend fun loadPackageSnapshot(): Pair<List<IconPackComponent>, Set<String>> {
    val targets = launcherIconTargets()
    val pm = application.packageManager
    val installed = pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
    val system = installed.filter {
      it.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0 ||
        NativePreinstalledIcons.matches(pm, it)
    }.mapTo(hashSetOf()) { it.packageName }
    installed.forEach { app ->
      if (app.packageName !in system &&
        os.kei.hyper.home.iconpack.SystemIconCompanions.matches(app.packageName, { it in system }) { ui, host ->
          try { pm.checkSignatures(ui, host) == PackageManager.SIGNATURE_MATCH }
          catch (_: SecurityException) { false }
        }
      ) {
        system += app.packageName
      }
    }
    return targets to system
  }

  override suspend fun readPerfectSourceHash(fallback: SystemIconFallback): String? {
    if (!fallback.isPerfect) return null
    val catalog = perfectRepository.catalog()
    val style = fallback.perfectStyle
    return if (catalog != null && style != null && style in catalog.downloadedStyles) catalog.sourceHash else null
  }

  override suspend fun readNativeAdaptations(
    packages: Set<String>,
    checkCancelled: () -> Unit,
  ): Map<String, String> = nativeIconAdaptations.read(packages) { checkCancelled() }

  override suspend fun readCustomSnapshot(): CustomIconSnapshot =
    CustomIconSnapshot(CustomIconStore.selections(application), emptyMap())

  override suspend fun readMaskIdentity(iconMaskMode: IconMaskMode): String =
    IconMaskPolicy.snapshot(application, iconMaskMode).identity

  override suspend fun readColorOsFallback(
    pack: IconPackDescriptor,
    colorOsForOtherPacks: Boolean,
  ): IconPackDescriptor? =
    if (colorOsForOtherPacks && pack.colorOsProfile == null) packRepository.runtimeFallback() else null

  override fun openSession(
    pack: IconPackDescriptor,
    systemFallback: SystemIconFallback?,
    systemAppNameMatching: Boolean,
    colorOsFallback: IconPackDescriptor?,
    preservedPackages: Set<String>,
    recommendedMappings: RecommendedIconMappings,
    packageMappingExclusions: Set<String>,
  ): CompletionProbeSession {
    val delegate = exporter.openCompletionProbe(
      pack = pack,
      systemFallback = systemFallback,
      systemAppNameMatching = systemAppNameMatching,
      colorOsFallback = colorOsFallback,
      preservedPackages = preservedPackages,
      recommendedMappings = recommendedMappings,
      packageMappingExclusions = packageMappingExclusions,
    )
    return object : CompletionProbeSession {
      override fun canComplete(component: IconPackComponent, checkCancelled: () -> Unit): Boolean =
        delegate.canComplete(component, checkCancelled)

      override fun close() = delegate.close()
    }
  }
}

/**
 * Two-stage icon-pack update & build-fingerprint pipeline:
 *
 * - **Stage A** collapses all probe-relevant inputs into a single [ProbeKey] with `.distinctUntilChanged()`
 *   and skips re-probing when `iconPacks.loading` toggles around an unchanged active pack, when unrelated
 *   preferences flip, or when `uncoveredMonetNames` updates on the same `browserSource.revision`.
 *   It also caches the PackageManager snapshot by `packageInventoryRevision` and opens the exporter's
 *   completion probe lazily only when [iconPackNeedsUpdate] reaches component checks.
 * - **Stage B** combines Stage A's [BuildFingerprintBase] with [AppearanceFingerprintPrefs] purely on CPU
 *   with zero debounce, zero IO, and zero PackageManager IPCs.
 */
internal class CompletionProbeCoordinator(
  scope: CoroutineScope,
  browserSource: StateFlow<IconBrowserSource?>,
  iconPacks: StateFlow<IconPacksUiState>,
  preferences: StateFlow<AppPreferencesState>,
  packageInventoryRevision: StateFlow<Int>,
  perfectCatalogKey: Flow<String?>,
  customMaskDigest: Flow<String?>,
  customIconRevision: Flow<Long>,
  runtimeThemeKey: Flow<Pair<String?, String?>?> = MutableStateFlow(null),
  staticAppearanceMode: Flow<SystemIconThemeReport.StaticAppearanceMode> =
    MutableStateFlow(SystemIconThemeReport.StaticAppearanceMode.NONE),
  private val resolveActivePack: () -> IconPackDescriptor?,
  private val backend: CompletionProbeBackend,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val defaultDispatcher: CoroutineDispatcher =
    if (ioDispatcher === Dispatchers.IO) Dispatchers.Default else ioDispatcher,
  private val debounceMs: Long = 250L,
  private val onWarning: (Throwable) -> Unit = { failure ->
    android.util.Log.w("KeiHomePackUpdate", "Icon update inventory unavailable", failure)
  },
  private val onAssessmentChanged: (IconPackUpdateAssessment) -> Unit = {},
) {
  private sealed interface ProbeInput {
    data object Suspended : ProbeInput
    data object Empty : ProbeInput
    data class Ready(val key: ProbeKey) : ProbeInput
  }

  private data class ProbeKey(
    val browserRevision: String,
    val activePack: IconPackDescriptor,
    val prefs: CompletionProbePrefs,
    val packageInventoryRevision: Int,
    val perfectCatalogKey: String?,
    val customMaskDigest: String?,
    val customIconRevision: Long,
    val activeLocalId: String? = null,
  )

  private data class CachedPackageSnapshot(
    val revision: Int,
    val targets: List<IconPackComponent>,
    val systemPackages: Set<String>,
  )

  private data class CachedNativeAdaptations(
    val revision: Int,
    val packages: Set<String>,
    val fingerprints: Map<String, String>,
  )

  private val _iconPackUpdateAssessment = MutableStateFlow(IconPackUpdateAssessment.UP_TO_DATE)
  val iconPackUpdateAssessment: StateFlow<IconPackUpdateAssessment> = _iconPackUpdateAssessment

  private val _iconPackUpdateNeeded = MutableStateFlow(false)
  val iconPackUpdateNeeded: StateFlow<Boolean> = _iconPackUpdateNeeded

  private val _activeInstalledPackUpdated = MutableStateFlow(false)
  val activeInstalledPackUpdated: StateFlow<Boolean> = _activeInstalledPackUpdated

  private val _currentPackBuildFingerprint = MutableStateFlow<String?>(null)
  val currentPackBuildFingerprint: StateFlow<String?> = _currentPackBuildFingerprint

  private val fingerprintBase = MutableStateFlow<BuildFingerprintBase?>(null)
  private val stageAState = MutableStateFlow<ProbeWorldSnapshot?>(null)
  private var lastCompletedKey: ProbeKey? = null
  private var lastLoggedDiagnostic: String? = null
  @Volatile private var cachedPackageSnapshot: CachedPackageSnapshot? = null
  @Volatile private var cachedNativeAdaptations: CachedNativeAdaptations? = null

  private fun publishAssessment(assessment: IconPackUpdateAssessment) {
    _iconPackUpdateAssessment.value = assessment
    _iconPackUpdateNeeded.value = assessment.updateNeeded
    _activeInstalledPackUpdated.value = assessment.sourceUpdated
    val diagnostic = assessment.diagnosticSummary()
    if (diagnostic != lastLoggedDiagnostic) {
      lastLoggedDiagnostic = diagnostic
      onAssessmentChanged(assessment)
    }
  }

  init {
    val probePrefsFlow = preferences.map(CompletionProbePrefs::from).distinctUntilChanged()
    val appearancePrefsFlow = preferences.map(AppearanceFingerprintPrefs::from).distinctUntilChanged()

    // Stage B: Pure CPU fingerprint & unified update assessment on Default dispatcher
    // (zero debounce, zero IO, never blocks the UI thread on large icon packs).
    scope.launch {
      combine(fingerprintBase, appearancePrefsFlow) { base, appearance ->
        base?.fingerprintFor(appearance)
      }.flowOn(defaultDispatcher).distinctUntilChanged().collect { fingerprint ->
        _currentPackBuildFingerprint.value = fingerprint
      }
    }
    scope.launch {
      combine(stageAState, appearancePrefsFlow, staticAppearanceMode.distinctUntilChanged()) { world, appearance, staticMode ->
        if (world == null) IconPackUpdateAssessment.UP_TO_DATE
        else assessWorld(world, appearance, staticMode)
      }.flowOn(defaultDispatcher).distinctUntilChanged().collect(::publishAssessment)
    }

    // Stage A: Single key projection with distinctUntilChanged + lastCompletedKey deduplication.
    data class PackGateSnapshot(
      val loading: Boolean,
      val importing: Boolean,
      val packIdentities: List<Pair<String, Any>>,
      val nativeSources: Map<String, String>,
      val nativeAssociations: Map<String, String>,
    )

    val packGateFlow = iconPacks.map { state ->
      PackGateSnapshot(
        loading = state.loading,
        importing = state.nativeImporting != null,
        packIdentities = state.packs.map { it.pack.id to it.pack.source },
        nativeSources = state.nativeSources,
        nativeAssociations = state.nativeAssociations,
      )
    }.distinctUntilChanged()

    val coreInputs = combine(
      browserSource.map { it?.revision }.distinctUntilChanged(),
      packGateFlow,
      probePrefsFlow,
      packageInventoryRevision,
      runtimeThemeKey.distinctUntilChanged(),
    ) { browserRev, gate, prefs, invRev, themeKey ->
      val activePack = if (gate.loading || browserRev == null || gate.importing) null else resolveActivePack()
      when {
        gate.loading -> ProbeInput.Suspended
        browserRev == null || gate.importing || activePack == null -> ProbeInput.Empty
        else -> ProbeInput.Ready(
          ProbeKey(
            browserRevision = browserRev,
            activePack = activePack,
            prefs = prefs,
            packageInventoryRevision = invRev,
            perfectCatalogKey = null,
            customMaskDigest = null,
            customIconRevision = 0L,
            activeLocalId = themeKey?.first,
          ),
        )
      }
    }

    val auxiliaryInputs = combine(
      perfectCatalogKey.distinctUntilChanged(),
      customMaskDigest.distinctUntilChanged(),
      customIconRevision.distinctUntilChanged(),
    ) { perfectKey, maskDigest, customRev -> Triple(perfectKey, maskDigest, customRev) }

    scope.launch {
      combine(coreInputs, auxiliaryInputs) { core, (perfectKey, maskDigest, customRev) ->
        when (core) {
          ProbeInput.Suspended -> ProbeInput.Suspended
          ProbeInput.Empty -> ProbeInput.Empty
          is ProbeInput.Ready -> ProbeInput.Ready(
            core.key.copy(
              perfectCatalogKey = if (core.key.prefs.systemIconFallback.isPerfect) perfectKey else null,
              customMaskDigest = if (core.key.prefs.iconMaskMode == IconMaskMode.CUSTOM ||
                core.key.prefs.iconMaskMode == IconMaskMode.AUTO) maskDigest else null,
              customIconRevision = customRev,
            ),
          )
        }
      }.distinctUntilChanged().collectLatest { input ->
        when (input) {
          ProbeInput.Suspended -> return@collectLatest
          ProbeInput.Empty -> {
            lastCompletedKey = null
            stageAState.value = null
            publishAssessment(IconPackUpdateAssessment.UP_TO_DATE)
            fingerprintBase.value = null
            return@collectLatest
          }
          is ProbeInput.Ready -> {
            val key = input.key
            if (key == lastCompletedKey) return@collectLatest
            val currentSource = browserSource.value
            val source = currentSource?.takeIf { it.revision == key.browserRevision }
            if (source == null) {
              if (currentSource == null) {
                lastCompletedKey = null
                stageAState.value = null
                publishAssessment(IconPackUpdateAssessment.UP_TO_DATE)
                fingerprintBase.value = null
              }
              return@collectLatest
            }
            val result = try {
              if (debounceMs > 0L) delay(debounceMs)
              evaluate(key, source)
            } catch (cancelled: CancellationException) {
              throw cancelled
            } catch (failure: Exception) {
              onWarning(failure)
              lastCompletedKey = null
              stageAState.value = null
              publishAssessment(IconPackUpdateAssessment.UP_TO_DATE)
              fingerprintBase.value = null
              return@collectLatest
            }
            lastCompletedKey = key
            stageAState.value = result
            fingerprintBase.value = result.fingerprintBase
          }
        }
      }
    }
  }

  private data class ProbeWorldSnapshot(
    val pack: IconPackDescriptor,
    val source: IconBrowserSource,
    val targets: List<IconPackComponent>,
    val systemPackages: Set<String>,
    val prefs: CompletionProbePrefs,
    val nameMatching: Boolean,
    val perfectSource: String?,
    val nativeAdaptations: Map<String, String>,
    val custom: CustomIconSnapshot,
    val maskIdentity: String,
    val colorOsFallback: IconPackDescriptor?,
    val includePalette: Boolean,
    val fingerprintBase: BuildFingerprintBase,
    val canCompleteCache: Map<IconPackComponent, Boolean>,
  )

  private fun assessWorld(
    world: ProbeWorldSnapshot,
    appearance: AppearanceFingerprintPrefs,
    staticMode: SystemIconThemeReport.StaticAppearanceMode,
  ): IconPackUpdateAssessment = assessIconPackUpdate(
    pack = world.pack,
    source = world.source,
    targets = world.targets,
    fallback = world.prefs.systemIconFallback,
    systemPackages = world.systemPackages,
    nameMatching = world.nameMatching,
    colorOsForOtherPacks = world.prefs.colorOsForOtherPacks,
    nativeAdaptations = world.nativeAdaptations,
    installedOnly = world.prefs.installedIconsOnly,
    perfectSource = world.perfectSource,
    completeSystemIconConfig = world.prefs.completeSystemIconConfig,
    iconMaskIdentity = world.maskIdentity,
    preservedPackages = world.prefs.preservedIconPackages,
    recommendedMappings = world.prefs.recommendedIconMappings,
    customizedPackages = world.custom.packages,
    customIconIdentity = world.custom.identity,
    monetUnadaptedIcons = world.prefs.monetUnadaptedIcons,
    monetFullBleedIconPadding = world.prefs.monetFullBleedIconPadding,
    extraIconPackages = world.prefs.extraIconPackages,
    extraIconStyle = world.prefs.extraIconStyle,
    darkIconDimming = world.prefs.darkIconDimming,
    darkIconDimmingScope = world.prefs.darkIconDimmingScope,
    darkIconDimmingStyle = world.prefs.darkIconDimmingStyle,
    dynamicIconIdleRate = world.prefs.dynamicIconIdleRate,
    colorOsFallback = world.colorOsFallback,
    appearance = appearance.iconPackAppearance,
    includePalette = world.includePalette,
    staticAppearanceIcons = appearance.staticAppearanceIcons,
    staticAppearanceMode = staticMode,
    canComplete = { component -> world.canCompleteCache[component] == true },
  )

  private suspend fun evaluate(key: ProbeKey, source: IconBrowserSource): ProbeWorldSnapshot =
    withContext(ioDispatcher) {
      val prefs = key.prefs
      val mappings = prefs.recommendedIconMappings
      val pack = BuiltinColorOsMappings.selected(key.activePack, mappings.colorOsThemeStores)
      val fallback = prefs.systemIconFallback
      val includePalette = resolvePackIncludePalette(pack, key.activeLocalId, prefs.colorOsComponents)
      val apkSourceUpdated = iconPackSourceUpdated(pack, source, fallback)

      val snapshot = cachedPackageSnapshot?.takeIf { it.revision == key.packageInventoryRevision }
        ?: backend.loadPackageSnapshot().let { (targets, system) ->
          CachedPackageSnapshot(key.packageInventoryRevision, targets, system).also {
            cachedPackageSnapshot = it
          }
        }
      val perfectSource = backend.readPerfectSourceHash(fallback)
      val nameMatching = prefs.systemAppNameMatching &&
        pack.format != IconPackFormat.MIUI_MTZ && pack.format != IconPackFormat.MIUI_ICONS
      val caller = currentCoroutineContext()
      val colorOsExtra = prefs.colorOsForOtherPacks

      val adaptationKeys = source.generation?.nativeAdaptations?.keys.orEmpty()
      val fingerprints = cachedNativeAdaptations
        ?.takeIf { it.revision == key.packageInventoryRevision && it.packages == adaptationKeys }
        ?.fingerprints
        ?: backend.readNativeAdaptations(adaptationKeys) { caller.ensureActive() }.also {
          cachedNativeAdaptations = CachedNativeAdaptations(key.packageInventoryRevision, adaptationKeys, it)
        }

      val custom = backend.readCustomSnapshot()
      val maskIdentity = backend.readMaskIdentity(prefs.iconMaskMode)
      val base = BuildFingerprintBase(
        baseSourceId = pack.id,
        fallback = fallback,
        perfectSourceHash = perfectSource,
        systemAppNameMatching = prefs.systemAppNameMatching,
        colorOsForOtherPacks = colorOsExtra,
        installedIconsOnly = prefs.installedIconsOnly,
        completeSystemIconConfig = prefs.completeSystemIconConfig,
        iconMaskIdentity = maskIdentity,
        preservedPackages = prefs.preservedIconPackages - custom.packages,
        recommendedMappings = mappings,
        customIconIdentity = custom.identity,
        extraIconPackages = prefs.extraIconPackages,
        monetUnadaptedIcons = prefs.monetUnadaptedIcons,
        monetFullBleedIconPadding = prefs.monetFullBleedIconPadding,
        darkIconDimming = prefs.darkIconDimming,
        darkIconDimmingScope = prefs.darkIconDimmingScope,
        darkIconDimmingStyle = prefs.darkIconDimmingStyle,
        extraIconStyle = prefs.extraIconStyle,
        dynamicIconIdleRate = prefs.dynamicIconIdleRate,
        aiHdIconUseForFallback = prefs.aiHdIconUseForFallback,
        aiHdIconEnhanceThirdPartyPack = prefs.aiHdIconEnhanceThirdPartyPack,
        colorOsComponents = prefs.colorOsComponents,
        packForPolicy = pack,
        includePalette = includePalette,
      )

      val colorOsFallback = if (apkSourceUpdated) null else backend.readColorOsFallback(pack, colorOsExtra)
      val canCompleteCache = hashMapOf<IconPackComponent, Boolean>()
      if (!apkSourceUpdated) {
        // Pre-probe lazy component completion on IO only if non-appearance checks reach coverage.
        // Stage B then evaluates appearance/static/dimming purely on CPU using this exact cache.
        val isNative = pack.format == IconPackFormat.MIUI_MTZ || pack.format == IconPackFormat.MIUI_ICONS
        val probeAppearance = source.generation?.sourceAppearance ?: if (
          !isNative && pack.colorOsProfile == null && prefs.darkIconDimming &&
          source.generation?.darkIconDimming != true
        ) IconPackAppearance.DARK else IconPackAppearance.SYSTEM
        var lazySession: CompletionProbeSession? = null
        try {
          assessIconPackUpdate(
            pack = pack,
            source = source,
            targets = snapshot.targets,
            fallback = fallback,
            systemPackages = snapshot.systemPackages,
            nameMatching = nameMatching,
            colorOsForOtherPacks = colorOsExtra,
            nativeAdaptations = fingerprints,
            installedOnly = prefs.installedIconsOnly,
            perfectSource = perfectSource,
            completeSystemIconConfig = prefs.completeSystemIconConfig,
            iconMaskIdentity = maskIdentity,
            preservedPackages = prefs.preservedIconPackages,
            recommendedMappings = mappings,
            customizedPackages = custom.packages,
            customIconIdentity = custom.identity,
            monetUnadaptedIcons = prefs.monetUnadaptedIcons,
            monetFullBleedIconPadding = prefs.monetFullBleedIconPadding,
            extraIconPackages = prefs.extraIconPackages,
            extraIconStyle = prefs.extraIconStyle,
            darkIconDimming = prefs.darkIconDimming,
            darkIconDimmingScope = prefs.darkIconDimmingScope,
            darkIconDimmingStyle = prefs.darkIconDimmingStyle,
            dynamicIconIdleRate = prefs.dynamicIconIdleRate,
            colorOsFallback = colorOsFallback,
            appearance = probeAppearance,
            includePalette = includePalette,
          ) { component ->
            canCompleteCache.getOrPut(component) {
              val session = lazySession ?: backend.openSession(
                pack = pack,
                systemFallback = fallback.effectiveFor(pack),
                systemAppNameMatching = nameMatching,
                colorOsFallback = colorOsFallback,
                preservedPackages = prefs.preservedIconPackages - custom.packages,
                recommendedMappings = mappings,
                packageMappingExclusions = custom.packages,
              ).also { lazySession = it }
              session.canComplete(component) { caller.ensureActive() }
            }
          }
        } finally {
          lazySession?.close()
        }
      }
      ProbeWorldSnapshot(
        pack = pack,
        source = source,
        targets = snapshot.targets,
        systemPackages = snapshot.systemPackages,
        prefs = prefs,
        nameMatching = nameMatching,
        perfectSource = perfectSource,
        nativeAdaptations = fingerprints,
        custom = custom,
        maskIdentity = maskIdentity,
        colorOsFallback = colorOsFallback,
        includePalette = includePalette,
        fingerprintBase = base,
        canCompleteCache = canCompleteCache,
      )
    }

  /** Shared fingerprint computation reused by [NativePackImportCoordinator] during pack preparation. */
  suspend fun computePreparedFingerprint(
    baseSourceId: String,
    appearance: IconPackAppearance,
    selected: AppPreferencesState,
    pack: IconPackDescriptor? = null,
    includePalette: Boolean = false,
  ): String = withContext(ioDispatcher) {
    val customSnap = backend.readCustomSnapshot()
    val perfectHash = backend.readPerfectSourceHash(selected.systemIconFallback)
    val maskIdentity = backend.readMaskIdentity(selected.iconMaskMode)
    val rawDim = selected.darkIconDimmingConfig
    val effectiveDim = if (pack != null) {
      effectiveDarkIconDimming(pack, appearance, rawDim, includePalette)
    } else rawDim
    val effectiveStatic = if (pack != null) {
      effectiveStaticAppearanceEnabled(pack, appearance, selected.staticAppearanceIcons, effectiveDim)
    } else selected.staticAppearanceIcons
    computeIconPackBuildFingerprint(
      baseSourceId = baseSourceId,
      nativeRenderRevision = pack?.nativeRenderRevision,
      nativeFormat = pack?.format in setOf(IconPackFormat.MIUI_MTZ, IconPackFormat.MIUI_ICONS),
      appearance = appearance,
      fallback = selected.systemIconFallback,
      perfectSourceHash = perfectHash,
      systemAppNameMatching = selected.systemAppNameMatching,
      colorOsForOtherPacks = selected.colorOsForOtherPacks,
      installedIconsOnly = selected.installedIconsOnly,
      completeSystemIconConfig = selected.completeSystemIconConfig,
      iconMaskIdentity = maskIdentity,
      preservedPackages = selected.preservedIconPackages - customSnap.packages,
      recommendedMappings = selected.recommendedIconMappings,
      customIconIdentity = customSnap.identity,
      extraIconPackages = selected.extraIconPackages,
      monetUnadaptedIcons = selected.monetUnadaptedIcons,
      monetFullBleedIconPadding = selected.monetFullBleedIconPadding,
      staticAppearanceIcons = effectiveStatic,
      darkIconDimming = effectiveDim.enabled,
      darkIconDimmingScope = effectiveDim.effectiveScope,
      darkIconDimmingStyle = effectiveDim.style,
      extraIconStyle = selected.extraIconStyle,
      dynamicIconIdleRate = selected.dynamicIconIdleRate,
      aiHdIconUseForFallback = selected.aiHdIconUseForFallback,
      aiHdIconEnhanceThirdPartyPack = selected.aiHdIconEnhanceThirdPartyPack,
    )
  }
}
