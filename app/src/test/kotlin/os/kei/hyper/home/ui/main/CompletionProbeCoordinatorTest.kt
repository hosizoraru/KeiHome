package os.kei.hyper.home.ui.main

import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.data.AppPreferencesState
import os.kei.hyper.home.data.IconMaskMode
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.data.RecommendedIconMappings
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.iconpack.CustomIconSnapshot
import os.kei.hyper.home.iconpack.IconDrawableName
import os.kei.hyper.home.iconpack.IconGenerationManifest
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.iconpack.IconPackArtwork
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackEntry
import os.kei.hyper.home.iconpack.IconPackFormat
import os.kei.hyper.home.iconpack.IconPackSource

@OptIn(ExperimentalCoroutinesApi::class)
class CompletionProbeCoordinatorTest {
  private class FakeBackend(
    var targets: List<IconPackComponent> = listOf(IconPackComponent("com.example.app", "com.example.app.Main")),
    var systemPackages: Set<String> = emptySet(),
    var canCompleteResult: Boolean = false,
  ) : CompletionProbeBackend {
    val packageLoads = AtomicInteger(0)
    val adaptationReads = AtomicInteger(0)
    val customReads = AtomicInteger(0)
    val maskReads = AtomicInteger(0)
    val sessionOpens = AtomicInteger(0)
    val sessionCloses = AtomicInteger(0)

    override suspend fun loadPackageSnapshot(): Pair<List<IconPackComponent>, Set<String>> {
      packageLoads.incrementAndGet()
      return targets to systemPackages
    }

    override suspend fun readPerfectSourceHash(fallback: SystemIconFallback): String? =
      if (fallback.isPerfect) "perfect-hash-v1" else null

    override suspend fun readNativeAdaptations(
      packages: Set<String>,
      checkCancelled: () -> Unit,
    ): Map<String, String> {
      adaptationReads.incrementAndGet()
      return emptyMap()
    }

    override suspend fun readCustomSnapshot(): CustomIconSnapshot {
      customReads.incrementAndGet()
      return CustomIconSnapshot(emptyList(), emptyMap())
    }

    override suspend fun readMaskIdentity(iconMaskMode: IconMaskMode): String {
      maskReads.incrementAndGet()
      return when (iconMaskMode) {
        IconMaskMode.OFF -> "original"
        IconMaskMode.HYPER_OS4 -> IconMaskPolicy.FORCE_HYPER_OS4_IDENTITY
        IconMaskMode.AUTO, IconMaskMode.CUSTOM -> IconMaskPolicy.DEFAULT_IDENTITY
      }
    }

    override fun openSession(
      pack: IconPackDescriptor,
      systemFallback: SystemIconFallback?,
      systemAppNameMatching: Boolean,
      colorOsFallback: IconPackDescriptor?,
      preservedPackages: Set<String>,
      recommendedMappings: RecommendedIconMappings,
      packageMappingExclusions: Set<String>,
    ): CompletionProbeSession {
      sessionOpens.incrementAndGet()
      return object : CompletionProbeSession {
        override fun canComplete(component: IconPackComponent, checkCancelled: () -> Unit): Boolean =
          canCompleteResult

        override fun close() {
          sessionCloses.incrementAndGet()
        }
      }
    }
  }

  private val sampleTarget = IconPackComponent("com.example.app", "com.example.app.Main")
  private val sampleEntry = IconPackEntry(
    key = "com.example.app",
    component = sampleTarget,
    light = IconPackArtwork.Resource(IconDrawableName("sample_icon", "drawable")),
  )

  private fun samplePack(): IconPackDescriptor = IconPackDescriptor(
    id = "apk:os.test.icons",
    displayName = "Sample",
    format = IconPackFormat.INSTALLED_APK,
    source = IconPackSource.Installed("os.test.icons", 1, 100L),
    entries = listOf(sampleEntry),
  )

  private fun matchingBrowserSource(
    pack: IconPackDescriptor = samplePack(),
    revision: String = "rev-1",
    uncoveredMonetNames: Set<String> = emptySet(),
  ): IconBrowserSource = IconBrowserSource(
    revision = revision,
    pack = pack,
    entries = mapOf(sampleTarget.packageName to sampleEntry),
    dynamicNames = emptySet(),
    paletteNames = emptySet(),
    nativeNames = emptySet(),
    generation = IconGenerationManifest(
      schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
      considered = setOf(sampleTarget.flattened),
      completeSystemIconConfig = false,
      iconMaskIdentity = "original",
      installedOnly = false,
      recommendedMappings = RecommendedIconMappings(),
    ),
    uncoveredMonetNames = uncoveredMonetNames,
  )

  @Test
  fun unrelatedPrefsAppearanceTogglesLoadingTransitionsAndUncoveredNamesTriggerZeroReprobes() = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val pack = samplePack()
    val browserSource = MutableStateFlow<IconBrowserSource?>(matchingBrowserSource())
    val iconPacks = MutableStateFlow(IconPacksUiState(scanned = true))
    val preferences = MutableStateFlow(AppPreferencesState(iconMaskMode = IconMaskMode.OFF))
    val inventoryRevision = MutableStateFlow(0)
    val perfectCatalogKey = MutableStateFlow<String?>("cat-1")
    val customMaskDigest = MutableStateFlow<String?>("mask-1")
    val customIconRevision = MutableStateFlow(0L)
    val backend = FakeBackend()

    val uncaught = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
    val warnings = mutableListOf<Throwable>()
    val scope = CoroutineScope(
      SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, t -> uncaught.set(t) },
    )
    try {
      val coordinator = CompletionProbeCoordinator(
        scope = scope,
        browserSource = browserSource,
        iconPacks = iconPacks,
        preferences = preferences,
        packageInventoryRevision = inventoryRevision,
        perfectCatalogKey = perfectCatalogKey,
        customMaskDigest = customMaskDigest,
        customIconRevision = customIconRevision,
        resolveActivePack = { pack },
        backend = backend,
        ioDispatcher = dispatcher,
        debounceMs = 0L,
        onWarning = { warnings += it },
      )

      advanceUntilIdle()
      uncaught.get()?.let { throw AssertionError("Uncaught in coordinator scope", it) }
      if (warnings.isNotEmpty()) throw AssertionError("Warnings: $warnings", warnings.first())
      assertEquals(1, backend.packageLoads.get())
      assertEquals(1, backend.customReads.get())
      val initialFp = coordinator.currentPackBuildFingerprint.value
      assertNotNull(initialFp)
      assertFalse(coordinator.iconPackUpdateNeeded.value)

      // 1. Flip unrelated preferences (e.g. autoApplyIconPack, keepLatestGeneratedPacks, rememberMenuSelections) -> 0 probes!
      preferences.value = preferences.value.copy(
        autoApplyIconPack = !preferences.value.autoApplyIconPack,
        keepLatestGeneratedPacks = !preferences.value.keepLatestGeneratedPacks,
        rememberMenuSelections = !preferences.value.rememberMenuSelections,
      )
      advanceUntilIdle()
      assertEquals(1, backend.packageLoads.get())
      assertEquals(1, backend.customReads.get())

      // 2. Flip iconPackAppearance / staticAppearanceIcons -> Stage B updates fingerprint with 0 probes & 0 IPCs!
      preferences.value = preferences.value.copy(
        iconPackAppearance = IconPackAppearance.DARK,
        staticAppearanceIcons = true,
      )
      advanceUntilIdle()
      assertEquals(1, backend.packageLoads.get())
      assertEquals(1, backend.customReads.get())
      val updatedFp = coordinator.currentPackBuildFingerprint.value
      assertNotNull(updatedFp)
      assertNotEquals(initialFp, updatedFp)

      // 3. Loading toggle around unchanged active pack -> 0 re-probes!
      iconPacks.value = iconPacks.value.copy(loading = true)
      advanceUntilIdle()
      iconPacks.value = iconPacks.value.copy(loading = false)
      advanceUntilIdle()
      assertEquals(1, backend.packageLoads.get())
      assertEquals(1, backend.customReads.get())

      // 4. uncoveredMonetNames populated asynchronously on same browserSource.revision -> 0 re-probes!
      browserSource.value = matchingBrowserSource(revision = "rev-1", uncoveredMonetNames = setOf("com.other.app"))
      advanceUntilIdle()
      assertEquals(1, backend.packageLoads.get())
      assertEquals(1, backend.customReads.get())

      // 5. perfectCatalogKey & customMaskDigest changes are ignored when fallback != perfect and iconMaskMode == OFF!
      perfectCatalogKey.value = "cat-2"
      customMaskDigest.value = "mask-2"
      advanceUntilIdle()
      assertEquals(1, backend.packageLoads.get())
      assertEquals(1, backend.customReads.get())
    } finally {
      scope.cancel()
    }
  }

  @Test
  fun lazyProbeSessionSkipsOpenOnMetadataMismatchAndCachesPackageSnapshotByRevision() = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val pack = samplePack()
    val browserSource = MutableStateFlow<IconBrowserSource?>(matchingBrowserSource())
    val iconPacks = MutableStateFlow(IconPacksUiState(scanned = true))
    val preferences = MutableStateFlow(AppPreferencesState(iconMaskMode = IconMaskMode.OFF))
    val inventoryRevision = MutableStateFlow(0)
    val perfectCatalogKey = MutableStateFlow<String?>(null)
    val customMaskDigest = MutableStateFlow<String?>(null)
    val customIconRevision = MutableStateFlow(0L)
    val backend = FakeBackend(
      targets = listOf(IconPackComponent("com.example.app", "com.example.app.Main")),
    )

    val uncaught = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
    val warnings = mutableListOf<Throwable>()
    val scope = CoroutineScope(
      SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, t -> uncaught.set(t) },
    )
    try {
      val coordinator = CompletionProbeCoordinator(
        scope = scope,
        browserSource = browserSource,
        iconPacks = iconPacks,
        preferences = preferences,
        packageInventoryRevision = inventoryRevision,
        perfectCatalogKey = perfectCatalogKey,
        customMaskDigest = customMaskDigest,
        customIconRevision = customIconRevision,
        resolveActivePack = { pack },
        backend = backend,
        ioDispatcher = dispatcher,
        debounceMs = 0L,
        onWarning = { warnings += it },
      )

      advanceUntilIdle()
      uncaught.get()?.let { throw AssertionError("Uncaught in coordinator scope", it) }
      if (warnings.isNotEmpty()) throw AssertionError("Warnings: $warnings", warnings.first())
      assertEquals(1, backend.packageLoads.get())
      assertEquals(0, backend.sessionOpens.get())
      assertFalse(coordinator.iconPackUpdateNeeded.value)

      // Flip iconMaskMode -> metadata mismatch short-circuits iconPackNeedsUpdate with 0 probe opens
      // AND reuses the cached PackageManager snapshot (still 1 package load)!
      preferences.value = preferences.value.copy(iconMaskMode = IconMaskMode.AUTO)
      advanceUntilIdle()
      assertTrue(coordinator.iconPackUpdateNeeded.value)
      assertEquals(1, backend.packageLoads.get())
      assertEquals(0, backend.sessionOpens.get())
      assertEquals(2, backend.customReads.get())

      // Bumping packageInventoryRevision invalidates the cached package snapshot!
      inventoryRevision.value = 1
      advanceUntilIdle()
      assertEquals(2, backend.packageLoads.get())
      assertEquals(0, backend.sessionOpens.get())
    } finally {
      scope.cancel()
    }
  }

  @Test
  fun runtimeThemeColorOsComponentsAndNativeAssociationChangesTriggerReprobe() = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val pack = samplePack()
    val altPack = pack.copy(id = "apk:os.test.alt", displayName = "Alt")
    var activePack = pack
    val browserSource = MutableStateFlow<IconBrowserSource?>(matchingBrowserSource())
    val iconPacks = MutableStateFlow(IconPacksUiState(scanned = true))
    val preferences = MutableStateFlow(AppPreferencesState(iconMaskMode = IconMaskMode.OFF))
    val inventoryRevision = MutableStateFlow(0)
    val perfectCatalogKey = MutableStateFlow<String?>(null)
    val customMaskDigest = MutableStateFlow<String?>(null)
    val customIconRevision = MutableStateFlow(0L)
    val runtimeThemeKey = MutableStateFlow<Pair<String?, String?>?>("theme-a" to "Theme A")
    val backend = FakeBackend()

    val uncaught = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
    val warnings = mutableListOf<Throwable>()
    val scope = CoroutineScope(
      SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, t -> uncaught.set(t) },
    )
    try {
      val coordinator = CompletionProbeCoordinator(
        scope = scope,
        browserSource = browserSource,
        iconPacks = iconPacks,
        preferences = preferences,
        packageInventoryRevision = inventoryRevision,
        perfectCatalogKey = perfectCatalogKey,
        customMaskDigest = customMaskDigest,
        customIconRevision = customIconRevision,
        runtimeThemeKey = runtimeThemeKey,
        resolveActivePack = { activePack },
        backend = backend,
        ioDispatcher = dispatcher,
        debounceMs = 0L,
        onWarning = { warnings += it },
      )

      advanceUntilIdle()
      uncaught.get()?.let { throw AssertionError("Uncaught in coordinator scope", it) }
      if (warnings.isNotEmpty()) throw AssertionError("Warnings: $warnings", warnings.first())
      assertEquals(1, backend.customReads.get())
      val fp0 = coordinator.currentPackBuildFingerprint.value

      // 1. Runtime active theme changes -> re-resolves active pack & re-probes!
      activePack = altPack
      runtimeThemeKey.value = "theme-b" to "Theme B"
      advanceUntilIdle()
      assertEquals(2, backend.customReads.get())
      assertNotEquals(fp0, coordinator.currentPackBuildFingerprint.value)

      // 2. colorOsComponents changes -> re-probes!
      preferences.value = preferences.value.copy(colorOsComponents = mapOf("calendar" to false))
      advanceUntilIdle()
      assertEquals(3, backend.customReads.get())

      // 3. nativeAssociations changes -> re-resolves active pack & re-probes!
      activePack = pack
      iconPacks.value = iconPacks.value.copy(
        nativeAssociations = mapOf("theme-b" to pack.id),
      )
      advanceUntilIdle()
      assertEquals(4, backend.customReads.get())
      assertEquals(fp0, coordinator.currentPackBuildFingerprint.value)
    } finally {
      scope.cancel()
    }
  }

  @Test
  fun stageBStaticAppearanceToggleDerivesUpdateWithoutBackendReprobe() = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val pack = samplePack()
    val sourceWithSelectors = matchingBrowserSource(pack = pack).copy(
      nativeNames = setOf(sampleTarget.packageName),
      resourceFormats = mapOf(
        sampleTarget.packageName to IconResourceFormat.PALETTE_MAML,
      ),
    )
    val browserSource = MutableStateFlow<IconBrowserSource?>(sourceWithSelectors)
    val iconPacks = MutableStateFlow(IconPacksUiState(scanned = true))
    val preferences = MutableStateFlow(
      AppPreferencesState(iconMaskMode = IconMaskMode.OFF, staticAppearanceIcons = false),
    )
    val staticMode = MutableStateFlow(os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.NONE)
    val backend = FakeBackend()
    val scope = CoroutineScope(SupervisorJob() + dispatcher)
    try {
      val coordinator = CompletionProbeCoordinator(
        scope = scope,
        browserSource = browserSource,
        iconPacks = iconPacks,
        preferences = preferences,
        packageInventoryRevision = MutableStateFlow(0),
        perfectCatalogKey = MutableStateFlow<String?>(null),
        customMaskDigest = MutableStateFlow<String?>(null),
        customIconRevision = MutableStateFlow(0L),
        runtimeThemeKey = MutableStateFlow<Pair<String?, String?>?>("theme-a" to "Theme A"),
        staticAppearanceMode = staticMode,
        resolveActivePack = { pack },
        backend = backend,
        ioDispatcher = dispatcher,
        debounceMs = 50L,
      )
      advanceUntilIdle()
      assertEquals(1, backend.packageLoads.get())
      assertFalse(coordinator.iconPackUpdateNeeded.value)

      // Toggle static ON while runtime mode is NONE and selectors exist -> prompts update without reprobe.
      preferences.value = preferences.value.copy(staticAppearanceIcons = true)
      advanceUntilIdle()
      assertTrue(coordinator.iconPackUpdateNeeded.value)
      assertEquals(1, backend.packageLoads.get())
      assertEquals(0, backend.sessionOpens.get())

      // Runtime switches to PAUSED_PRIMARY / LIGHT -> matches ON, update prompt clears.
      staticMode.value = os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.PAUSED_PRIMARY
      advanceUntilIdle()
      assertFalse(coordinator.iconPackUpdateNeeded.value)
      staticMode.value = os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.LIGHT
      advanceUntilIdle()
      assertFalse(coordinator.iconPackUpdateNeeded.value)

      // Toggle static OFF while runtime is registered -> prompts update immediately.
      preferences.value = preferences.value.copy(staticAppearanceIcons = false)
      advanceUntilIdle()
      assertTrue(coordinator.iconPackUpdateNeeded.value)

      // No flattenable selectors -> enabling static never asks for an update while NONE.
      browserSource.value = sourceWithSelectors.copy(
        revision = "rev-2",
        resourceFormats = mapOf(
          sampleTarget.packageName to IconResourceFormat.STATIC_PNG,
        ),
      )
      staticMode.value = os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.NONE
      preferences.value = preferences.value.copy(staticAppearanceIcons = true)
      advanceUntilIdle()
      assertFalse(coordinator.iconPackUpdateNeeded.value)
    } finally {
      scope.cancel()
    }
  }

  @Test
  fun darkAppearanceWithDarkDimmingConvergesInUnifiedStageBWithoutLoop() = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val pack = samplePack()
    val darkApplied = matchingBrowserSource(pack = pack).copy(
      nativeNames = setOf(sampleTarget.packageName),
      generation = IconGenerationManifest(
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        considered = setOf(sampleTarget.flattened),
        completeSystemIconConfig = false,
        iconMaskIdentity = "original",
        installedOnly = false,
        recommendedMappings = RecommendedIconMappings(),
        darkIconDimming = false,
        sourceAppearance = IconPackAppearance.DARK,
      ),
    )
    val preferences = MutableStateFlow(
      AppPreferencesState(
        iconMaskMode = IconMaskMode.OFF,
        iconPackAppearance = IconPackAppearance.DARK,
        darkIconDimming = true,
      ),
    )
    val backend = FakeBackend()
    val scope = CoroutineScope(SupervisorJob() + dispatcher)
    try {
      val coordinator = CompletionProbeCoordinator(
        scope = scope,
        browserSource = MutableStateFlow(darkApplied),
        iconPacks = MutableStateFlow(IconPacksUiState(scanned = true)),
        preferences = preferences,
        packageInventoryRevision = MutableStateFlow(0),
        perfectCatalogKey = MutableStateFlow(null),
        customMaskDigest = MutableStateFlow(null),
        customIconRevision = MutableStateFlow(0L),
        resolveActivePack = { pack },
        backend = backend,
        ioDispatcher = dispatcher,
        debounceMs = 0L,
      )
      advanceUntilIdle()
      assertFalse(
        "DARK + darkIconDimming must converge cleanly: ${coordinator.iconPackUpdateAssessment.value.diagnosticSummary()}",
        coordinator.iconPackUpdateNeeded.value,
      )
      assertEquals(IconPackUpdateAssessment.UP_TO_DATE, coordinator.iconPackUpdateAssessment.value)

      // Switching back to SYSTEM triggers SettingsChanged(APPEARANCE + DARK_ICON_DIMMING) via Stage B with 0 reprobes.
      preferences.value = preferences.value.copy(iconPackAppearance = IconPackAppearance.SYSTEM)
      advanceUntilIdle()
      assertTrue(coordinator.iconPackUpdateNeeded.value)
      assertTrue(IconPackUpdateSetting.APPEARANCE in coordinator.iconPackUpdateAssessment.value.settingsChanged)
      assertEquals(1, backend.packageLoads.get())
    } finally {
      scope.cancel()
    }
  }

  @Test
  fun aiHdIconSwitchesFlowIntoCurrentPackBuildFingerprintAndMatchPreparedFingerprint() = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val pack = samplePack()
    val applied = matchingBrowserSource(pack)
    val preferences = MutableStateFlow(
      AppPreferencesState(
        iconMaskMode = IconMaskMode.OFF,
        aiHdIconUseForFallback = false,
        aiHdIconEnhanceThirdPartyPack = false,
      ),
    )
    val backend = FakeBackend()
    val scope = CoroutineScope(SupervisorJob() + dispatcher)
    try {
      val coordinator = CompletionProbeCoordinator(
        scope = scope,
        browserSource = MutableStateFlow(applied),
        iconPacks = MutableStateFlow(IconPacksUiState(scanned = true)),
        preferences = preferences,
        packageInventoryRevision = MutableStateFlow(0),
        perfectCatalogKey = MutableStateFlow(null),
        customMaskDigest = MutableStateFlow(null),
        customIconRevision = MutableStateFlow(0L),
        resolveActivePack = { pack },
        backend = backend,
        ioDispatcher = dispatcher,
        debounceMs = 0L,
      )
      advanceUntilIdle()
      val baseFp = coordinator.currentPackBuildFingerprint.value
      assertEquals(
        coordinator.computePreparedFingerprint(pack.id, IconPackAppearance.SYSTEM, preferences.value, pack),
        baseFp,
      )

      val withFallback = preferences.value.copy(aiHdIconUseForFallback = true)
      preferences.value = withFallback
      advanceUntilIdle()
      val fallbackFp = coordinator.currentPackBuildFingerprint.value
      assertNotEquals(baseFp, fallbackFp)
      assertEquals(
        coordinator.computePreparedFingerprint(pack.id, IconPackAppearance.SYSTEM, withFallback, pack),
        fallbackFp,
      )

      val withEnhance = withFallback.copy(aiHdIconEnhanceThirdPartyPack = true)
      preferences.value = withEnhance
      advanceUntilIdle()
      val enhanceFp = coordinator.currentPackBuildFingerprint.value
      assertNotEquals(fallbackFp, enhanceFp)
      assertEquals(
        coordinator.computePreparedFingerprint(pack.id, IconPackAppearance.SYSTEM, withEnhance, pack),
        enhanceFp,
      )
    } finally {
      scope.cancel()
    }
  }
}
