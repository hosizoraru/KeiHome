package os.kei.hyper.home.xposed

import android.os.IBinder
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.data.WallpaperDimStrengths
import os.kei.hyper.home.status.NavigationReceipt
import os.kei.hyper.home.status.navigationReceipt

class RuntimeChurnTest {
  @Test fun onlyClocksDemandTicksAndWakeCatchesUpOnce() {
    var changes = 0
    val clock = DynamicIconMinutes<DynamicIconKind> { changes++ }
    DynamicIconKind.entries.forEach { clock.update(it, it.minuteKey(42)) }
    assertEquals(1, changes)
    val stale = mutableListOf<DynamicIconKind>()
    if (allowIconTick(false)) clock.forEachStale(43) { stale += it }
    assertTrue(stale.isEmpty())
    assertTrue(allowIconTick(null))
    assertTrue(allowIconTick(true))
    clock.forEachStale(500) { stale += it }
    assertEquals(listOf(DynamicIconKind.CLOCK), stale)
    clock.update(DynamicIconKind.CLOCK, 500)
    clock.forEachStale(500) { fail("already current") }
    clock.update(DynamicIconKind.CLOCK, null)
    assertFalse(clock.hasIcons)
    assertEquals(2, changes)
  }

  @Test fun calendarSurvivesMinuteChangesButExpiresAtLocalMidnight() {
    val zone = TimeZone.getTimeZone("GMT+05:30")
    val midnight = (24 * 60 - 330) * 60_000L
    assertNotEquals(localDayKey(midnight - 1, zone), localDayKey(midnight, zone))
    val cache = SplashSnapshotCache<String, Any>()
    val art = Any()
    val start = 600_000_000L
    val minute = start / 60_000
    val day = DynamicIconKind.CALENDAR.dayKey(start)
    assertNotNull(day)
    cache.put("day", art, 1, Long.MAX_VALUE, day = day)
    assertSame(art, cache.get("day", 1, minute)?.value)
    assertNull(cache.get("day", 2, minute + 1440))
    assertNull(DynamicIconKind.NONE.dayKey(start))
  }

  @Test fun weatherPreservesPreviousReadingThroughTransientFailureAndRetriesMissingData() {
    val state = WeatherState(20, true, 42)
    assertEquals(600_042L, state.deadline)
    assertFalse(state.needsRender(20, state.deadline))
    assertEquals(1_200_042L, state.deadline)
    assertFalse(state.needsRender(null, state.deadline))
    assertEquals(20, state.temperature)
    assertEquals(1_800_042L, state.deadline)
    assertTrue(state.needsRender(-1, state.deadline))
    val missing = WeatherState(null, false, 0)
    assertFalse(missing.needsRender(null, 60_000))
    assertEquals(120_000L, missing.deadline)
    assertTrue(missing.needsRender(0, missing.deadline))
    val cache = SplashSnapshotCache<String, Any>()
    val bitmap = Any()
    cache.put("weather", bitmap, 1, WEATHER_TTL_MS)
    assertSame(bitmap, cache.get("weather", 599_999, 78)?.value)
    assertNull(cache.get("weather", 600_000, 78))
  }

  @Test fun foldedPeekNeverReadmitsAnEvictedPackageOrUsesAnActivity() {
    val keys = SurfaceIconKeyIndex()
    val packageKey = keys.retain("app.mail", null)
    keys.retain("app.mail", "app.mail.Compose")
    val art = Any()
    assertSame(art, keys.peekPackage("app.mail") { if (it == packageKey) art else null })
    keys.remove(packageKey)
    repeat(100) { assertNull(keys.peekPackage<Any>("app.mail") { error("unexpected cache read") }) }
    assertEquals(1, keys.size)
  }

  @Test fun hostAndSystemIconConfigurationBothContributeToDeduplication() {
    val key = IconConfigurationKey(16, "en-US", null, null)
    assertEquals(key to key, key.copy() to key.copy())
    for (changed in listOf(key.copy(nightMask = 32), key.copy(locales = "zh-CN"),
      key.copy(assetsSeq = 3), key.copy(themeChanged = 7))) {
      assertNotEquals(key to key, changed to key)
      assertNotEquals(key to key, key to changed)
    }
  }

  @Test fun proxyRowsCanBeRememberedSilentlyAndIdempotentlyReused() {
    val row = SystemUiNotificationRowReplay.Row(WeakReference(null), "app.mail", false)
    assertFalse(row.remember("app.chat", false))
    assertFalse(row.markPending("app.mail"))
    assertFalse(row.markPending("android"))
    assertFalse(row.pending)
    assertTrue(row.markPending("app.chat"))
    assertTrue(row.pending)
    row.pending = false
    row.rebinding = true
    assertFalse(row.remember("app.other", true))
    row.rebinding = false
    // Same package after async reinflation is idempotent and must not loop reInflateViews().
    assertFalse(row.remember("app.other", true))
    assertFalse(row.pending)
    // Reusing the same row for a different package re-arms pending when requested.
    assertTrue(row.remember("app.next", true))
    assertTrue(row.pending)
    assertFalse(row.remember("app.next", false))
    assertTrue(row.pending)
    assertTrue(row.markPending())
  }

  @Test fun inactivePrivateTransactionsAreConsumedEvenWithoutReply() {
    assertTrue(NativeMonetSocketBroker.replyInactive(null, 0))
    assertTrue(NativeMonetSocketBroker.replyInactive(null, IBinder.FLAG_ONEWAY))
  }

  @Test fun forcedWallpaperSyncPreservesKeyguardUnlessResampledOnMatchingEpoch() {
    val machine = WallpaperDimStateMachine<String>(overlayMode = true)
    val strengths = WallpaperDimStrengths(home = 25, lock = 45)
    val connectors = listOf(WallpaperConnectorDescriptor("t", WallpaperDimStateMachine.FLAG_SHARED, 0f, 0f))
    machine.runUpdate(0, strengths, false, true) { _, _, _, _ -> }
    assertEquals(true, machine.keyguardLocked)
    // Unlock transition (keyguardgoingaway) must not be clobbered by a normal force=true update.
    machine.onKeyguardTransition(0, false, connectors)
    assertEquals(false, machine.keyguardLocked)
    machine.runUpdate(0, strengths, force = true, initialKeyguard = true) { _, _, _, _ -> }
    assertEquals(false, machine.keyguardLocked)
    // Explicit resample with a stale epoch (TOCTOU) is also rejected.
    val staleEpoch = machine.keyguardEpoch - 1L
    machine.runUpdate(0, strengths, force = true, initialKeyguard = true,
      resampleKeyguard = true, keyguardSampleEpoch = staleEpoch) { _, _, _, _ -> }
    assertEquals(false, machine.keyguardLocked)
    // Explicit resample on matching epoch recovers a missed transition (e.g., retirement rollback).
    machine.runUpdate(0, strengths, force = true, initialKeyguard = true,
      resampleKeyguard = true, keyguardSampleEpoch = machine.keyguardEpoch) { _, _, _, _ -> }
    assertEquals(true, machine.keyguardLocked)
  }

  @Test fun componentFilterRequiresPositiveProofForEveryChange() {
    fun skip(vararg names: String, launchers: Set<String> = setOf(".Main")) =
      provenNonLauncherChanges("app.test", arrayOf(*names), isActivity = {
        when (it) {
          "app.test.Sync" -> false
          "app.test.Details", "app.test.Main" -> true
          else -> error("unknown component")
        }
      }, launchers = { launchers })
    assertTrue(skip(".Sync", "app.test.Details"))
    assertTrue(skip(".Sync", launchers = emptySet()))
    assertFalse(skip(".Sync", ".Main"))
    assertFalse(skip(".Details", launchers = emptySet()))
    assertFalse(skip(".Details", launchers = setOf("app.test.Details")))
    assertFalse(skip(".Sync", ".Unknown"))
    assertFalse(skip("app.test"))
    assertFalse(skip())
    assertFalse(provenNonLauncherChanges("app.test", arrayOf(".Details"), { true }) {
      throw SecurityException()
    })
  }

  @Test fun onlyNewerProvidersSilentlySettleRejectedNavigationReceipts() {
    val version = BuildConfig.VERSION_CODE.toLong()
    assertEquals(NavigationReceipt.ACCEPTED, navigationReceipt(true, version))
    assertEquals(NavigationReceipt.TRANSIENT, navigationReceipt(null, 0))
    assertEquals(NavigationReceipt.STALE_BUILD, navigationReceipt(false, version + 1))
    assertEquals(NavigationReceipt.REJECTED, navigationReceipt(false, version))
    assertEquals(NavigationReceipt.REJECTED, navigationReceipt(false, 0))
  }

  @Test fun onlyQueuedImportRetriesSuppressTransientFailure() {
    val failure = ReceiptDeliveryResult.TRANSIENT_FAILURE
    assertFalse(failedReceiptDelivery(failure, 0, true) { true })
    assertThrows(IOException::class.java) { failedReceiptDelivery(failure, 3, true) { false } }
    assertThrows(IOException::class.java) { failedReceiptDelivery(failure, 0, false) { error("unexpected retry") } }
  }

  @Test fun disabledSplashDoesNotExhaustDiagnostics() {
    val sequence = AtomicInteger()
    val reason = SplashIconFallbackPolicy.beforeBackground(false, 1, 3, false, false, false)
    assertEquals("disabled", reason)
    repeat(100) { assertFalse(takeSplashDiagnostic(sequence, "")) }
    assertEquals(0, sequence.get())
    repeat(32) { assertTrue(takeSplashDiagnostic(sequence, "hit")) }
    assertFalse(takeSplashDiagnostic(sequence, "hit"))
  }
}
