package os.kei.hyper.home.xposed

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import os.kei.hyper.home.iconpack.IconPackBudgets

class ThemeIconImportGateTest {
  @Test fun activeNativeImportRejectsRetirementWithoutDisablingTheOldOwner() {
    val gate = ThemeIconImportGate()
    assertTrue(gate.enter())
    var saved = false
    assertFalse(gate.retire { saved = true })
    assertFalse(saved)
    assertTrue(gate.enter())
    gate.leave()
    gate.leave()
    assertTrue(gate.retire { saved = true })
    assertTrue(saved)
    assertFalse(gate.enter())
  }

  @Test fun failedStateTransferLeavesExistingBinderUsable() {
    val gate = ThemeIconImportGate()
    assertFalse(gate.retire { error("Framework rejected the saved state") })
    assertTrue(gate.enter())
    gate.leave()
    assertTrue(gate.retire {})
    assertFalse(gate.enter())
  }

  @Test fun retirementClosesReentrantAdmissionAndSavesOnlyOnce() {
    val gate = ThemeIconImportGate()
    var saves = 0
    assertTrue(gate.retire {
      saves++
      assertFalse(gate.enter())
      assertFalse(gate.retire { saves++ })
    })
    assertTrue(gate.retire { saves++ })
    assertEquals(1, saves)
    assertFalse(gate.enter())
  }

  @Test fun queuedInitializationAndThreadReturnBothMustFinishBeforeRetirement() {
    val gate = ThemeIconImportGate()
    assertTrue(gate.enter()) // Queued attach callback owns admission before its worker starts.
    var alive = false
    assertFalse(gate.retire(workersStopped = { !alive }) { error("Callback still queued") })
    alive = true
    gate.leave() // Worker finally ran, but the thread has not returned from its entry point.
    assertFalse(gate.retire(workersStopped = { !alive }) { error("Thread still alive") })
    assertTrue(gate.enter())
    gate.leave()
    alive = false
    assertFalse(gate.retire(workersStopped = { !alive }) { error("State transfer rejected") })
    assertTrue(gate.enter()) // Failure keeps the old owner usable.
    gate.leave()
    assertTrue(gate.retire(workersStopped = { !alive }) {})
    assertFalse(gate.enter())
  }

  @Test fun binderAdmissionReturnsWhileStateExportWaitsForAnExternalOwner() {
    val gate = ThemeIconImportGate()
    val exporting = CountDownLatch(1)
    val release = CountDownLatch(1)
    val executor = Executors.newFixedThreadPool(2)
    try {
      val retirement = executor.submit<Boolean> {
        gate.retire {
          exporting.countDown()
          check(release.await(5, TimeUnit.SECONDS))
        }
      }
      assertTrue(exporting.await(5, TimeUnit.SECONDS))
      assertFalse(executor.submit<Boolean> { gate.enter() }.get(3, TimeUnit.SECONDS))
      release.countDown()
      assertTrue(retirement.get(5, TimeUnit.SECONDS))
      assertFalse(gate.enter())
    } finally {
      release.countDown()
      executor.shutdownNow()
    }
  }

  @Test fun admissionClosedInterruptsActiveInitializationWorkerBeforeJoin() {
    val gate = ThemeIconImportGate(isMainThread = { false })
    val started = CountDownLatch(1)
    assertTrue(gate.enter())
    val worker = Thread {
      started.countDown()
      try {
        Thread.sleep(5_000L)
      } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
      } finally {
        gate.leave()
      }
    }
    worker.start()
    assertTrue(started.await(2, TimeUnit.SECONDS))

    var admissionClosedSawRejectedEnter = false
    assertTrue(
      gate.retire(
        workersStopped = {
          worker.join(1_000L)
          !worker.isAlive
        },
        onAdmissionClosed = {
          admissionClosedSawRejectedEnter = !gate.enter()
          worker.interrupt()
        },
      ) {},
    )
    assertTrue(admissionClosedSawRejectedEnter)
    assertFalse(worker.isAlive)
    assertFalse(gate.enter())
  }

  private val child = "9a25f784-7cc5-45d7-8068-6fd3c877c63f"
  private val hash = "7e6e775172d1fb5621cb990dea3e23243e5f0dea"
  private val path = "/storage/emulated/0/Android/data/com.android.thememanager/files/MIUI/theme/.data/meta/icons/$child.mrm"

  @Test fun appliedCompoundResolvesToItsImportedIconChild() {
    // The same observed row's local_id is the different Compound parent b7625ba6-....
    assertEquals(child, NativeIconComponentIdentity.fromProvider(path, hash))
  }

  @Test fun alternateStorageMountDoesNotChangeComponentIdentity() {
    assertEquals(child, NativeIconComponentIdentity.fromProvider(
      path.replace("/storage/emulated/0", "/sdcard"), hash))
  }

  @Test fun missingHashOrANonIconPathCannotEstablishAssociation() {
    assertNull(NativeIconComponentIdentity.fromProvider(path, null))
    assertNull(NativeIconComponentIdentity.fromProvider(path.replace("/icons/", "/wallpaper/"), hash))
  }

  @Test fun arbitraryTitlesOrInvalidMetadataNamesAreNotComponentIds() {
    assertNull(NativeIconComponentIdentity.fromProvider(path.replace(child, "ColorOS Classic"), hash))
    assertNull(NativeIconComponentIdentity.fromProvider(path.replace(".mrm", ".png"), hash))
  }

  @Test fun rejectsTheObservedIosLowStorageCaseBeforeSubmission() {
    val error = assertThrows(IOException::class.java) {
      NativeIconImportStorage.checkAvailable(654935850, 1536L * 1024 * 1024)
    }
    assertTrue(error.message!!.contains("Insufficient storage"))
    assertTrue(error.message!!.contains("Free storage and retry"))
  }

  @Test fun acceptsTheReservationBoundaryAndRejectsOneByteLess() {
    val required = NativeIconImportStorage.requiredFreeBytes(654935850)
    NativeIconImportStorage.checkAvailable(654935850, required)
    assertThrows(IOException::class.java) {
      NativeIconImportStorage.checkAvailable(654935850, required - 1)
    }
  }

  @Test fun maximumArchiveDoesNotOverflowAndInvalidSizesAreRejected() {
    assertTrue(NativeIconImportStorage.requiredFreeBytes(IconPackBudgets.ARCHIVE_BYTES) > 3L * 1024 * 1024 * 1024)
    for (invalid in listOf(-1L, 0L, IconPackBudgets.ARCHIVE_BYTES + 1)) {
      assertThrows(IllegalArgumentException::class.java) {
        NativeIconImportStorage.requiredFreeBytes(invalid)
      }
    }
  }
}
