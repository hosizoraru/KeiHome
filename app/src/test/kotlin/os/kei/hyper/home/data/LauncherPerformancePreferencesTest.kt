package os.kei.hyper.home.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.iconpack.IconGenerationManifest
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.status.NativeRuntimeState
import os.kei.hyper.home.status.RuntimeStatusReport
import os.kei.hyper.home.status.RuntimeStatusUiState
import os.kei.hyper.home.ui.main.DesktopFeatureStatus
import os.kei.hyper.home.ui.main.LauncherPerformanceUiState
import os.kei.hyper.home.ui.main.desktopBgThreadPriorityStatus
import os.kei.hyper.home.ui.main.desktopCarouselIdleStatus
import os.kei.hyper.home.ui.main.desktopMamlZipReleaseStatus
import os.kei.hyper.home.ui.main.desktopMamlZipShareStatus
import os.kei.hyper.home.ui.main.launcherNeedsRestartAfterUpdate
import os.kei.hyper.home.xposed.BridgeChannel
import os.kei.hyper.home.xposed.ConvertedIconDigestCache
import os.kei.hyper.home.xposed.ConvertedIconFileStamp
import os.kei.hyper.home.xposed.LauncherBridgeCommand
import os.kei.hyper.home.xposed.NativeMonetProtocol
import os.kei.hyper.home.xposed.SystemUiHookGuard

class LauncherPerformancePreferencesTest {

  @Test
  fun onlyDetachedMamlTickerIdleDefaultsOn() {
    val choice = LauncherPerformancePreferences.readChoice(null)
    assertFalse(choice.mamlZipShare)
    assertFalse(choice.mamlZipRelease)
    assertFalse(choice.bgThreadPriority)
    assertFalse(choice.drawerIdle)
    assertFalse(choice.carouselIdle)
    assertEquals(LauncherPerformanceChoice(mamlTickerIdle = true), choice)
    assertTrue(LauncherPerformanceChoice().mamlTickerIdle)
    val key = LauncherPerformancePreferences.KEY_MAML_TICKER_IDLE
    assertEquals("launcher_perf_maml_ticker_idle", key)
    assertTrue(LauncherPerformancePreferences.affects(key))
    val stored = FakeSharedPreferences()
    assertTrue(LauncherPerformancePreferences.readChoice(stored.preferences).mamlTickerIdle)
    stored.values[key] = false
    assertEquals(choice.copy(mamlTickerIdle = false), LauncherPerformancePreferences.readChoice(stored.preferences))
    assertEquals(0, stored.writes)
    assertTrue(LauncherPerformancePreferences.affects(LauncherPerformancePreferences.KEY_CAROUSEL_IDLE))
    assertFalse(AppPreferencesState().dynamicIconIdleRate)
  }

  @Test
  fun runtimeStatusSchema11RoundTripAndAcknowledgements() {
    val report = RuntimeStatusReport(
      requestId = "req-11",
      userId = 0,
      moduleVersion = 120001010L,
      checkedAtElapsed = 5_000L,
      nativeState = NativeRuntimeState.READY,
      launcherPid = 4321,
      launcherStartTicks = 987654L,
      launcherCapabilities = LauncherRuntimeCapabilities.KNOWN,
      launcherMamlZipShareEnabled = true,
      launcherMamlZipReleaseEnabled = false,
      launcherBgThreadPriorityEnabled = true,
    )
    val decoded = RuntimeStatusReport.decode(report.encode())
    assertNotNull(decoded)
    assertEquals(true, decoded!!.launcherMamlZipShareEnabled)
    assertEquals(false, decoded.launcherMamlZipReleaseEnabled)
    assertEquals(true, decoded.launcherBgThreadPriorityEnabled)
    assertTrue(decoded.acknowledgesMamlZipShare(true))
    assertFalse(decoded.acknowledgesMamlZipShare(false))
    assertTrue(decoded.acknowledgesMamlZipRelease(false))
    assertFalse(decoded.acknowledgesMamlZipRelease(true))
    assertTrue(decoded.acknowledgesBgThreadPriority(true))
    assertFalse(decoded.acknowledgesBgThreadPriority(false))
  }

  @Test
  fun desktopPerformanceFeatureStatusTransitions() {
    val report = RuntimeStatusReport(
      requestId = "req-status",
      userId = 0,
      moduleVersion = 100L,
      checkedAtElapsed = 1_000L,
      nativeState = NativeRuntimeState.READY,
      launcherPid = 2000,
      launcherStartTicks = 555L,
      launcherCapabilities = LauncherRuntimeCapabilities.KNOWN,
      launcherMamlZipShareEnabled = false,
      launcherMamlZipReleaseEnabled = true,
    )
    val runtime = RuntimeStatusUiState(report = report)
    val saved = LauncherPerformanceChoice(mamlZipShare = false, mamlZipRelease = true)
    assertEquals(
      DesktopFeatureStatus.ACCEPTED,
      desktopMamlZipShareStatus(LauncherPerformanceUiState(saved = saved), runtime, inScope = true, now = 2_000L, moduleVersion = 100L),
    )
    assertEquals(
      DesktopFeatureStatus.ACCEPTED,
      desktopMamlZipReleaseStatus(LauncherPerformanceUiState(saved = saved), runtime, inScope = true, now = 2_000L, moduleVersion = 100L),
    )
    fun carousel(status: RuntimeStatusReport, restart: Boolean = false) = desktopCarouselIdleStatus(
      LauncherPerformanceUiState(saved = saved.copy(carouselIdle = true)),
      RuntimeStatusUiState(report = status),
      inScope = true, now = 2_000L, moduleVersion = 100L, launcherNeedsRestart = restart,
    )
    val accepted = report.copy(launcherDrawerIdleEnabled = false, launcherCarouselIdleEnabled = true)
    assertEquals(DesktopFeatureStatus.ACCEPTED, carousel(accepted))
    assertEquals(DesktopFeatureStatus.PENDING, carousel(report.copy(launcherDrawerIdleEnabled = true)))
    assertEquals(DesktopFeatureStatus.PENDING, carousel(accepted.copy(launcherCarouselIdleEnabled = false)))
    val old = report.copy(launcherCapabilities = LauncherRuntimeCapabilities.DRAWER_IDLE)
    assertEquals(DesktopFeatureStatus.UNAVAILABLE, carousel(old))
    assertEquals(DesktopFeatureStatus.RESTART_REQUIRED, carousel(old, restart = true))
    val pendingOn = LauncherPerformanceChoice(mamlZipShare = true, mamlZipRelease = true)
    assertEquals(
      DesktopFeatureStatus.PENDING,
      desktopMamlZipShareStatus(LauncherPerformanceUiState(saved = pendingOn), runtime, inScope = true, now = 2_000L, moduleVersion = 100L),
    )
    val unsupportedRuntime = RuntimeStatusUiState(
      report = report.copy(
        launcherCapabilities = LauncherRuntimeCapabilities.KNOWN and
          LauncherRuntimeCapabilities.MAML_ZIP_SHARE.inv() and
          LauncherRuntimeCapabilities.MAML_ZIP_RELEASE.inv(),
      ),
    )
    assertEquals(
      DesktopFeatureStatus.UNAVAILABLE,
      desktopMamlZipShareStatus(LauncherPerformanceUiState(saved = saved), unsupportedRuntime, inScope = true, now = 2_000L, moduleVersion = 100L),
    )
    assertEquals(
      DesktopFeatureStatus.UNAVAILABLE,
      desktopMamlZipReleaseStatus(LauncherPerformanceUiState(saved = saved), unsupportedRuntime, inScope = true, now = 2_000L, moduleVersion = 100L),
    )
    assertEquals(
      DesktopFeatureStatus.RESTART_REQUIRED,
      desktopMamlZipShareStatus(
        LauncherPerformanceUiState(saved = saved),
        unsupportedRuntime,
        inScope = true,
        now = 2_000L,
        moduleVersion = 100L,
        launcherNeedsRestart = true,
      ),
    )
    assertEquals(
      DesktopFeatureStatus.RESTART_REQUIRED,
      desktopMamlZipReleaseStatus(
        LauncherPerformanceUiState(saved = saved),
        unsupportedRuntime,
        inScope = true,
        now = 2_000L,
        moduleVersion = 100L,
        launcherNeedsRestart = true,
      ),
    )
    assertEquals(
      DesktopFeatureStatus.OUT_OF_SCOPE,
      desktopMamlZipShareStatus(LauncherPerformanceUiState(saved = saved), runtime, inScope = false, now = 2_000L, moduleVersion = 100L),
    )
    val bgReport = report.copy(launcherBgThreadPriorityEnabled = true)
    val bgSaved = LauncherPerformanceChoice(bgThreadPriority = true)
    assertEquals(
      DesktopFeatureStatus.ACCEPTED,
      desktopBgThreadPriorityStatus(
        LauncherPerformanceUiState(saved = bgSaved),
        RuntimeStatusUiState(report = bgReport),
        inScope = true,
        now = 2_000L,
        moduleVersion = 100L,
      ),
    )
    val bgUnsupported = RuntimeStatusUiState(
      report = bgReport.copy(
        launcherCapabilities = LauncherRuntimeCapabilities.KNOWN and
          LauncherRuntimeCapabilities.BG_THREAD_PRIORITY.inv(),
      ),
    )
    assertEquals(
      DesktopFeatureStatus.RESTART_REQUIRED,
      desktopBgThreadPriorityStatus(
        LauncherPerformanceUiState(saved = bgSaved),
        bgUnsupported,
        inScope = true,
        now = 2_000L,
        moduleVersion = 100L,
        launcherNeedsRestart = true,
      ),
    )
    val wire = NativeMonetProtocol.bgThreadPriorityRequest(true)
    val words = ByteBuffer.wrap(wire).order(ByteOrder.LITTLE_ENDIAN)
    assertEquals(14, words.getInt(2 * Int.SIZE_BYTES))
    assertEquals(1, words.getInt(3 * Int.SIZE_BYTES))
    assertEquals(BridgeChannel.BG_THREAD_PRIORITY, LauncherBridgeCommand.SetBgThreadPriority(true).channel)
  }

  @Test
  fun launcherRestartDetectionComparesProcessStartAgainstApkUpdate() {
    // Boot at wall=1_000_000, nowElapsed=500_000 -> nowWall=1_500_000.
    // Launcher started at 100s after boot (10_000 ticks @ 100Hz) -> wall=1_100_000.
    // Module updated at wall=1_400_000 -> launcher predates update -> restart required.
    assertTrue(
      launcherNeedsRestartAfterUpdate(
        launcherStartTicks = 10_000L,
        ticksPerSecond = 100L,
        moduleLastUpdateTimeMs = 1_400_000L,
        nowWallMs = 1_500_000L,
        nowElapsedMs = 500_000L,
      ),
    )
    // Launcher restarted at 450s after boot (45_000 ticks) -> wall=1_450_000 > 1_400_000 -> up to date.
    assertFalse(
      launcherNeedsRestartAfterUpdate(
        launcherStartTicks = 45_000L,
        ticksPerSecond = 100L,
        moduleLastUpdateTimeMs = 1_400_000L,
        nowWallMs = 1_500_000L,
        nowElapsedMs = 500_000L,
      ),
    )
    assertFalse(
      launcherNeedsRestartAfterUpdate(
        launcherStartTicks = null,
        ticksPerSecond = 100L,
        moduleLastUpdateTimeMs = 1_400_000L,
        nowWallMs = 1_500_000L,
        nowElapsedMs = 500_000L,
      ),
    )
  }

  @Test
  fun nativeProtocolExchangesMamlPerfCommandsAndGatesCapabilities() {
    val shareCmd = LauncherBridgeCommand.SetMamlZipShare(true)
    val releaseCmd = LauncherBridgeCommand.SetMamlZipRelease(true)
    assertEquals(BridgeChannel.MAML_ZIP_SHARE, shareCmd.channel)
    assertEquals(BridgeChannel.MAML_ZIP_RELEASE, releaseCmd.channel)
    assertEquals(NativeMonetProtocol.MAML_ZIP_SHARE_CAPABILITY, shareCmd.readinessCapability)
    assertEquals(NativeMonetProtocol.MAML_ZIP_RELEASE_CAPABILITY, releaseCmd.readinessCapability)

    fun greetingAndAck(capabilities: Int): ByteArray {
      val buf = ByteBuffer.allocate(7 * Int.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
      buf.putInt(0x334d484b).putInt(1).putInt(1000).putInt(capabilities)
      buf.putInt(0x334d484b).putInt(1).putInt(0)
      return buf.array()
    }

    val out = ByteArrayOutputStream()
    assertTrue(
      NativeMonetProtocol.exchange(
        ByteArrayInputStream(greetingAndAck(LauncherRuntimeCapabilities.KNOWN)),
        out,
        targetUid = 1000,
        peerUid = 1000,
        request = shareCmd.encodeWireRequest(),
        readinessCapability = shareCmd.readinessCapability,
      ),
    )
    var failure: String? = null
    assertFalse(
      NativeMonetProtocol.exchange(
        ByteArrayInputStream(greetingAndAck(LauncherRuntimeCapabilities.KNOWN and LauncherRuntimeCapabilities.MAML_ZIP_RELEASE.inv())),
        ByteArrayOutputStream(),
        targetUid = 1000,
        peerUid = 1000,
        request = releaseCmd.encodeWireRequest(),
        readinessCapability = releaseCmd.readinessCapability,
        onFailure = { failure = it },
      ),
    )
    assertEquals("native MAML ZIP release capability unavailable", failure)
  }

  @Test
  fun iconGenerationManifestSchema29PreservesDynamicIconIdleRate() {
    val enabled = IconGenerationManifest(
      schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
      dynamicIconIdleRate = true,
    )
    val decodedEnabled = IconGenerationManifest.decode(enabled.encode())
    assertTrue(decodedEnabled.dynamicIconIdleRate)

    val disabled = IconGenerationManifest(
      schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
      dynamicIconIdleRate = false,
    )
    val decodedDisabled = IconGenerationManifest.decode(disabled.encode())
    assertFalse(decodedDisabled.dynamicIconIdleRate)
  }

  @Test
  fun convertedIconDigestCacheHitsOnMatchingStampAndInvalidatesOnChange() {
    var stamp = ConvertedIconFileStamp(1L, 100L, 4096L, 10L, 0L, 10L, 0L)
    var hashCalls = 0
    val cache = ConvertedIconDigestCache(
      stamp = { stamp },
      hash = {
        hashCalls += 1
        "sha-$hashCalls"
      },
    )
    val file = File("/tmp/fake-icons")
    assertEquals("sha-1", cache.sha256(file))
    assertEquals("sha-1", cache.sha256(file))
    assertEquals(1, hashCalls)

    stamp = stamp.copy(ino = 101L)
    assertEquals("sha-2", cache.sha256(file))
    assertEquals(2, hashCalls)
  }

  @Test
  fun inlineSystemUiHookGuardPreventsReentryAndDisablesOnFailure() {
    var failures = 0
    val guard = SystemUiHookGuard { failures += 1 }
    val nested = guard.run("fallback") {
      val inner = guard.run("reentrant") { "should-not-run" }
      assertEquals("reentrant", inner)
      "outer"
    }
    assertEquals("outer", nested)
    assertEquals(0, failures)

    assertEquals("fallback", guard.run("fallback") { error("boom") })
    assertEquals(1, failures)
    assertEquals("fallback", guard.run("fallback") { "disabled-now" })
    assertEquals(1, failures)
  }
}
