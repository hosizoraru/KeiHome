package os.kei.hyper.home.xposed

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherGlassLeaseTest {
  private val process = NativeMonetProcessIdentity(9000, 123L)

  @Test fun pairLeaseKeepsAllNineCombinationsDistinctAndSamePolicyRenewalsQuiet() {
    val lease = LauncherGlassLease()
    var at = 100L
    var exchanges = 0
    fun sync(policy: Int) = lease.synchronize(policy, 0, { at++ }, { true }) { attempted ->
      exchanges++; attempted(); process
    }
    for (dock in 0..2) for (search in 0..2) {
      val policy = dock or (search shl 2)
      assertTrue("policy=$policy", sync(policy))
      assertEquals(policy, lease.acknowledgedStyle(process, 0, at))
      repeat(3) { assertFalse(sync(policy)) }
    }
    assertEquals(36, exchanges)
  }

  @Test fun changingOnlyDockOrOnlySearchInvalidatesThePreviousPairChoice() {
    val lease = LauncherGlassLease()
    var at = 100L
    for (policy in listOf(0, 4, 8, 9, 10, 6, 2, 1, 0)) {
      assertTrue(lease.synchronize(policy, 0, { at++ }, { true }) { process })
      assertEquals(policy, lease.acknowledgedStyle(process, 0, at))
      assertFalse(lease.synchronize(policy, 0, { at++ }, { true }) { process })
    }
  }

  @Test fun aQuietPairRenewalExtendsItsExpiryWithoutReusingTheOriginalDeadline() {
    val lease = LauncherGlassLease()
    assertTrue(lease.synchronize(9, 0, { 100L }, { true }) { process })
    assertFalse(lease.synchronize(9, 0, { 45_099L }, { true }) { process })
    assertEquals(9, lease.acknowledgedStyle(process, 0, 45_100))
    assertEquals(9, lease.acknowledgedStyle(process, 0, 90_098))
    assertNull(lease.acknowledgedStyle(process, 0, 90_099))
    assertTrue(lease.synchronize(9, 0, { 90_099L }, { true }) { process })
  }

  @Test fun pairPreflightRejectionPreservesOldUserAndOriginalExpiryWithoutWriting() {
    val lease = LauncherGlassLease()
    assertTrue(lease.synchronize(9, 0, { 100L }, { true }) { process })
    val output = ByteArrayOutputStream()
    var writes = 0
    assertFalse(lease.synchronize(6, 10, { 200L }, { true }) { attempted ->
      val accepted = NativeMonetProtocol.exchange(ByteArrayInputStream(words(0x334d484b, 1, 1_010_123, 16)),
        output, 1_010_123, 1_010_123, NativeMonetProtocol.launcherGlassPairRequest(6),
        onWriteAttempt = { writes++; attempted() })
      if (accepted) process else null
    })
    assertEquals(0, writes)
    assertEquals(0, output.size())
    assertEquals(9, lease.acknowledgedStyle(process, 0, 45_099))
    assertNull(lease.acknowledgedStyle(process, 10, 200))
    assertNull(lease.acknowledgedStyle(process, 0, 45_100))
    assertTrue(lease.synchronize(9, 0, { 45_100L }, { true }) { process })
  }

  @Test fun failedPairWriteInvalidatesOldUserAckAndRequiresReconciliation() {
    val lease = LauncherGlassLease()
    lease.synchronize(9, 0, { 100L }, { true }) { process }
    var writes = 0
    val output = object : OutputStream() {
      override fun write(value: Int) {
        assertEquals(1, writes)
        throw InterruptedIOException("partial pair")
      }
    }
    assertThrows(InterruptedIOException::class.java) {
      lease.synchronize(6, 10, { 200L }, { true }) { attempted ->
        NativeMonetProtocol.exchange(ByteArrayInputStream(words(0x334d484b, 1, 1_010_123, 80)),
          output, 1_010_123, 1_010_123, NativeMonetProtocol.launcherGlassPairRequest(6),
          onWriteAttempt = { writes++; attempted() })
        process
      }
    }
    assertEquals(1, writes)
    assertNull(lease.acknowledgedStyle(process, 0, 200))
    assertNull(lease.acknowledgedStyle(process, 10, 200))
    assertTrue(lease.synchronize(9, 0, { 300L }, { true }) { process })
    assertFalse(lease.synchronize(9, 0, { 400L }, { true }) { process })
  }

  @Test fun pairLeaseDoesNotTransferAcrossUsersProcessesOrRetiredSelection() {
    val lease = LauncherGlassLease()
    assertTrue(lease.synchronize(9, 0, { 100L }, { true }) { process })
    assertTrue(lease.synchronize(9, 10, { 200L }, { true }) { process })
    assertNull(lease.acknowledgedStyle(process, 0, 200))
    val restarted = process.copy(startTicks = process.startTicks + 1)
    assertTrue(lease.synchronize(9, 10, { 300L }, { true }) { restarted })
    assertNull(lease.acknowledgedStyle(process, 10, 300))
    var current = true
    assertFalse(lease.synchronize(6, 10, { 400L }, { current }) { attempted ->
      attempted(); current = false; restarted
    })
    assertNull(lease.acknowledgedStyle(restarted, 10, 400))
    assertTrue(lease.synchronize(9, 10, { 500L }, { true }) { restarted })
  }

  @Test fun invalidPairPoliciesCannotExchangeOrEraseAnAcceptedPair() {
    val lease = LauncherGlassLease()
    assertTrue(lease.synchronize(9, 0, { 100L }, { true }) { process })
    for (policy in listOf(-1, Int.MIN_VALUE, 3, 7, 11, 12, 15, 16, 64, Int.MAX_VALUE)) {
      assertFalse(lease.synchronize(policy, 0, { 200L }, { true }) { error("must not exchange") })
      assertEquals(9, lease.acknowledgedStyle(process, 0, 200))
    }
  }

  @Test fun systemReconcilesResidentStateAndAllStyleChangesNotifyOnce() {
    val lease = LauncherGlassLease()
    var at = 100L
    fun sync(style: Int) = lease.synchronize(style, 0, { at++ }, { true }) { attempted -> attempted(); process }
    assertTrue(sync(0))
    repeat(3) { assertFalse(sync(0)) }
    for (style in listOf(1, 2, 0, 2, 1, 0)) {
      assertTrue(sync(style))
      assertEquals(style, lease.acknowledgedStyle(process, 0, at))
      repeat(4) { assertFalse(sync(style)) }
    }
  }

  @Test fun aWriteWithoutAnAckInvalidatesTheLeaseAndReconcilesEvenThePreviousChoice() {
    for (style in 0..2) {
      val lease = LauncherGlassLease()
      assertTrue(lease.synchronize(style, 0, { 100L }, { true }) { process })
      assertFalse(lease.synchronize((style + 1) % 3, 0, { 200L }, { true }) { attempted ->
        attempted(); null
      })
      assertNull(lease.acknowledgedStyle(process, 0, 200))
      assertTrue(lease.synchronize(style, 0, { 300L }, { true }) { process })
      assertFalse(lease.synchronize(style, 0, { 400L }, { true }) { process })
    }
  }

  @Test fun failuresBeforeWritingDoNotEraseThePreviouslyAcceptedLease() {
    val lease = LauncherGlassLease()
    lease.synchronize(1, 0, { 100L }, { true }) { process }
    assertFalse(lease.synchronize(2, 0, { 200L }, { true }) { null })
    assertEquals(1, lease.acknowledgedStyle(process, 0, 200))
    assertThrows(IllegalStateException::class.java) {
      lease.synchronize(2, 0, { 300L }, { true }) { attempted ->
        attempted(); error("ACK lost")
      }
    }
    assertNull(lease.acknowledgedStyle(process, 0, 300))
  }

  @Test fun userProcessClockAndLeaseExpiryCannotReuseAnOldAck() {
    val lease = LauncherGlassLease()
    lease.synchronize(2, 0, { 100L }, { true }) { process }
    assertEquals(2, lease.acknowledgedStyle(process, 0, 45_099))
    assertNull(lease.acknowledgedStyle(process, 0, 45_100))
    assertNull(lease.acknowledgedStyle(process, 10, 100))
    assertNull(lease.acknowledgedStyle(process.copy(startTicks = 124), 0, 100))
    assertNull(lease.acknowledgedStyle(null, 0, 100))
    assertNull(lease.acknowledgedStyle(process, 0, 99))
    assertTrue(lease.synchronize(2, 0, { 45_100L }, { true }) { process })
    assertFalse(lease.synchronize(2, 0, { 45_101L }, { true }) { process })
    assertTrue(lease.synchronize(2, 10, { 45_102L }, { true }) { process })
    assertTrue(lease.synchronize(2, 10, { 45_103L }, { true }) { process.copy(startTicks = 124) })
  }

  @Test fun staleSelectionAfterAWriteCannotBeReportedAsAccepted() {
    val lease = LauncherGlassLease()
    var current = true
    assertFalse(lease.synchronize(1, 0, { 100L }, { current }) { attempted ->
      attempted(); current = false; process
    })
    assertNull(lease.acknowledgedStyle(process, 0, 100))
    assertTrue(lease.synchronize(0, 0, { 200L }, { true }) { process })
    assertFalse(lease.synchronize(0, 0, { 300L }, { true }) { process })
  }

  @Test fun inactiveAndInvalidRequestsDoNotExchange() {
    val lease = LauncherGlassLease()
    for (style in listOf(-1, 3, Int.MAX_VALUE))
      assertFalse(lease.synchronize(style, 0, { 0L }, { true }) { error("must not exchange") })
    assertFalse(lease.synchronize(1, -1, { 0L }, { true }) { error("must not exchange") })
    assertFalse(lease.synchronize(1, 0, { 0L }, { false }) { error("must not exchange") })
  }

  private enum class MaterialChangeFeature { DOCK, ICON, LABEL }

  @Test fun materialChangesBurstQueuesOnceAndRetryAndAllChannelsSurvive() {
    val changes = MaterialChanges(MaterialChangeFeature::class.java)
    val target = mutableSetOf<MaterialChangeFeature>()
    var posted = 0
    changes.offer(MaterialChangeFeature.LABEL) { false }
    repeat(50) {
      changes.offer(MaterialChangeFeature.DOCK) { posted++; true }
      changes.offer(MaterialChangeFeature.ICON) { posted++; true }
    }
    changes.drainTo(target)
    assertEquals(1, posted)
    assertEquals(setOf(MaterialChangeFeature.DOCK, MaterialChangeFeature.ICON), target)
    changes.offer(null) { posted++; true }
    changes.drainTo(target)
    assertEquals(2, posted)
    assertEquals(MaterialChangeFeature.entries.toSet(), target)
  }

  @Test fun labelLeaseSwitchesModesReconcilesLostOrStaleAcksAndRespectsBoundaries() {
    val lease = LauncherLabelLease()
    var time = 0L
    fun sync(mode: Int) = lease.synchronize(mode, 0, { time++ }, { true }) { it(); process }
    assertFalse(sync(0))
    for (mode in listOf(1, 2, 0, 2, 1, 0)) {
      assertTrue(sync(mode))
      repeat(4) { assertFalse(sync(mode)) }
    }
    for (original in 0..2) {
      val missing = LauncherLabelLease()
      missing.synchronize(original, 0, { 0L }, { true }) { it(); process }
      assertFalse(missing.synchronize((original + 1) % 3, 0, { 1L }, { true }) { it(); null })
      assertNull(missing.acknowledgedMode(process, 2))
      assertTrue(missing.synchronize(original, 0, { 2L }, { true }) { it(); process })
      assertFalse(missing.synchronize(original, 0, { 3L }, { true }) { it(); process })
    }
    val stale = LauncherLabelLease()
    var current = true
    assertFalse(stale.synchronize(1, 0, { 0L }, { current }) { it(); current = false; process })
    assertNull(stale.acknowledgedMode(process, 1))
    assertTrue(stale.synchronize(1, 0, { 1L }, { true }) { it(); process })

    val bounded = LauncherLabelLease()
    assertTrue(bounded.synchronize(2, 0, { 1L }, { true }) { it(); process })
    assertEquals(2, bounded.acknowledgedMode(process, 45_000))
    assertEquals(2, bounded.acknowledgedMode(process, 45_000, user = 0))
    assertNull(bounded.acknowledgedMode(process, 45_000, user = 10))
    assertNull(bounded.acknowledgedMode(process, 45_001))
    assertNull(bounded.acknowledgedMode(process.copy(startTicks = process.startTicks + 1), 2))
    assertTrue(bounded.synchronize(2, 0, { 45_001L }, { true }) { it(); process })
    assertFalse(bounded.synchronize(2, 0, { 45_002L }, { true }) { it(); process })

    var calls = 0
    for (mode in listOf(-1, 3, Int.MAX_VALUE)) {
      assertFalse(bounded.synchronize(mode, 0, { 0L }, { true }) { calls++; process })
    }
    assertFalse(bounded.synchronize(1, 0, { 0L }, { false }) { calls++; process })
    assertEquals(0, calls)
  }

  @Test fun dockGlassLeaseReconcilesStateChangesRestartIdentityAndGeometryFields() {
    val dock = DockGlassLease()
    fun sync(enabled: Boolean, at: Long) = dock.synchronize(enabled, 0, { at }, { true }) { process }
    assertTrue(sync(false, 100))
    assertEquals(false, dock.acknowledgedEnabled(process, 0, 100))
    assertFalse(sync(false, 15_100))
    assertTrue(sync(true, 15_200))
    assertFalse(sync(true, 30_200))
    assertNull(dock.acknowledgedEnabled(process, 0, 75_200))
    assertTrue(sync(true, 75_200))

    val lost = DockGlassLease()
    assertTrue(lost.synchronize(true, 0, { 100 }, { true }) { process })
    assertFalse(lost.synchronize(false, 0, { 200 }, { true }) { attempted -> attempted(); null })
    assertNull(lost.acknowledgedEnabled(process, 0, 200))
    assertFalse(lost.hasAcknowledgement(0, 200))
    assertTrue(lost.synchronize(true, 0, { 300 }, { true }) { process })

    val restartedLease = DockGlassLease()
    val restarted = process.copy(startTicks = process.startTicks + 1)
    fun syncRestart(target: NativeMonetProcessIdentity, at: Long) =
      restartedLease.synchronize(true, 0, { at }, { true }, 10_240, 1) { target }
    assertTrue(syncRestart(process, 100))
    assertNull(restartedLease.acknowledgedEnabled(restarted, 0, 200))
    assertTrue(syncRestart(restarted, 200))
    assertEquals(true, restartedLease.acknowledgedEnabled(restarted, 0, 200))
    assertNull(restartedLease.acknowledgedEnabled(process, 0, 200))
    assertFalse(syncRestart(restarted, 300))

    val scoped = DockGlassLease()
    assertTrue(scoped.synchronize(true, 0, { 100 }, { true }) { process })
    assertNull(scoped.acknowledgedEnabled(process, 10, 100))
    assertNull(scoped.acknowledgedEnabled(restarted, 0, 100))
    assertNull(scoped.acknowledgedEnabled(process, 0, 99))
    assertFalse(scoped.synchronize(false, 0, { 200 }, { false }) { error("must not exchange") })
    var current = true
    assertFalse(scoped.synchronize(false, 0, { 200 }, { current }) { attempted ->
      attempted(); current = false; process
    })
    assertNull(scoped.acknowledgedEnabled(process, 0, 200))
    assertTrue(scoped.synchronize(false, 10, { 300 }, { true }) { process })
    assertEquals(false, scoped.acknowledgedEnabled(process, 10, 300))

    val corners = DockGlassLease()
    fun syncCorner(enabled: Boolean, corner: Int) =
      corners.synchronize(enabled, 0, { 100L }, { true }, corner) { process }
    assertTrue(syncCorner(false, 0))
    assertFalse(syncCorner(false, 10_240))
    assertTrue(syncCorner(true, 10_240))
    assertFalse(syncCorner(true, 10_240))
    assertTrue(syncCorner(true, 12_800))
    assertFalse(syncCorner(true, 12_800))

    val styles = DockGlassLease()
    fun syncStyle(enabled: Boolean, style: Int) =
      styles.synchronize(enabled, 0, { 100L }, { true }, 10_240, style) { process }
    assertTrue(syncStyle(true, 1))
    assertEquals(1, styles.acknowledgedOptions(process, 0, 100))
    assertFalse(syncStyle(true, 1))
    assertTrue(syncStyle(true, 0))
    assertEquals(0, styles.acknowledgedOptions(process, 0, 100))
    assertFalse(syncStyle(true, 0))
    assertTrue(syncStyle(false, 0))
    assertTrue(syncStyle(false, 1))
    assertFalse(syncStyle(false, 1))

    val base = os.kei.hyper.home.data.DockGlassChoice(
      cornerStyle = os.kei.hyper.home.data.DockGlassCornerStyle.CUSTOM,
    )
    for (enabled in listOf(true, false)) {
      val geo = DockGlassLease()
      for (choice in listOf(base, base.copy(verticalPaddingDp = 0),
        base.copy(verticalPaddingDp = 0, verticalOffsetDp = -48),
        base.copy(verticalPaddingDp = 0, verticalOffsetDp = -48, customRadiusDp = 64))) {
        fun syncGeo() = geo.synchronize(enabled, 0, { 100L }, { true }, options = choice.options) { process }
        assertTrue(syncGeo())
        assertEquals(choice.options, geo.acknowledgedOptions(process, 0, 100))
        assertFalse(syncGeo())
      }
    }

    val styleGuard = DockGlassLease()
    assertTrue(styleGuard.synchronize(true, 0, { 100L }, { true }, options = 1) { process })
    assertNull(styleGuard.acknowledgedOptions(restarted, 0, 100))
    assertNull(styleGuard.acknowledgedOptions(process, 10, 100))
    assertNull(styleGuard.acknowledgedOptions(process, 0, 99))
    assertNull(styleGuard.acknowledgedOptions(process, 0, 45_100))
    assertFalse(styleGuard.synchronize(true, 0, { 200L }, { true }, options = 0) { attempted ->
      attempted(); null
    })
    assertNull(styleGuard.acknowledgedOptions(process, 0, 200))
    assertTrue(styleGuard.synchronize(true, 0, { 300L }, { true }, options = 1) { process })
    var stillCurrent = true
    assertFalse(styleGuard.synchronize(true, 0, { 400L }, { stillCurrent }, options = 0) { attempted ->
      attempted(); stillCurrent = false; process
    })
    assertNull(styleGuard.acknowledgedOptions(process, 0, 400))
    assertTrue(styleGuard.synchronize(true, 0, { 500L }, { true }, options = 1) { process })
    assertFalse(styleGuard.synchronize(true, 0, { 600L }, { true }, options = 1) { process })
  }

  private fun words(vararg values: Int): ByteArray =
    ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
      values.forEach { putInt(it) }
    }.array()
}
