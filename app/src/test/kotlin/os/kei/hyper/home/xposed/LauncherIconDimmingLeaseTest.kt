package os.kei.hyper.home.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherIconDimmingLeaseTest {
  private val process = NativeMonetProcessIdentity(9000, 123L)
  private val lease = LauncherIconDimmingLease()
  private var now = 100L

  private fun sync(active: Boolean, brightness: Int = 180, labels: Boolean = false, ack: Boolean = true) =
    lease.synchronize(active, brightness, 0, { now }, { true }, labels) { attempted ->
      attempted()
      process.takeIf { ack }
    }

  @Test fun repaintsOnlyForVisibleChanges() {
    assertFalse(sync(false))
    assertFalse(sync(false, 200))
    assertTrue(sync(true, brightness = 64))
    assertEquals(128, lease.acknowledgedBrightness(process, 0, now))
    assertEquals(false, lease.acknowledgedLabels(process, 0, now))
    assertFalse(sync(true, brightness = 128))
    assertTrue(sync(true, 200))
    assertEquals(200, lease.acknowledgedBrightness(process, 0, now))
    assertTrue(sync(true, 200, labels = true))
    assertEquals(true, lease.acknowledgedLabels(process, 0, now))
    assertTrue(sync(false, labels = true))
    assertNull(lease.acknowledgedBrightness(process, 0, now))
    assertEquals(true, lease.acknowledgedLabels(process, 0, now))
    assertFalse(sync(false, labels = true))
    assertTrue(sync(false))
    assertEquals(false, lease.acknowledgedLabels(process, 0, now))
  }

  @Test fun processAndUserSwitchesResetAckAndStaySilentWhenInactive() {
    assertFalse(sync(false))
    val nextProcess = NativeMonetProcessIdentity(9001, 456L)
    assertFalse(lease.synchronize(false, 255, 0, { now }, { true }) { attempted ->
      attempted(); nextProcess
    })
    assertNull(lease.acknowledgedActive(process, 0, now))
    assertEquals(false, lease.acknowledgedActive(nextProcess, 0, now))
    assertFalse(lease.synchronize(false, 255, 10, { now }, { true }) { attempted ->
      attempted(); nextProcess
    })
    assertNull(lease.acknowledgedActive(nextProcess, 0, now))
    assertEquals(false, lease.acknowledgedActive(nextProcess, 10, now))
  }

  @Test fun expiredRenewalsRepaintOnlyForIconsOrLabels() {
    assertFalse(sync(false))
    now += 45_001
    assertFalse(sync(false))
    assertTrue(sync(false, labels = true))
    now += 45_001
    assertTrue(sync(false, labels = true))
    assertTrue(sync(true))
    now += 45_001
    assertTrue(sync(true))
  }

  @Test fun lostAckForcesOneRepaintEvenWhenReturningToInactive() {
    assertFalse(sync(false))
    assertFalse(sync(true, ack = false))
    assertNull(lease.acknowledgedActive(process, 0, now))
    assertTrue(sync(false))
    assertFalse(sync(false))
  }
}
