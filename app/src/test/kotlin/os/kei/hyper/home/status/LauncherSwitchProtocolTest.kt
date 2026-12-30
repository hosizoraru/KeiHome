package os.kei.hyper.home.status

import android.content.pm.PackageInstaller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherSwitchProtocolTest {
  @Test
  fun validBroadcastChecksOpAndBoundedTtl() {
    assertTrue(LauncherSwitchProtocol.validBroadcast(LauncherSwitchProtocol.OP_INSTALL_HANDOFF_APK, 5_000L, 2_000L))
    assertTrue(LauncherSwitchProtocol.validBroadcast(LauncherSwitchProtocol.OP_QUERY_SWITCH_STATE, 6_000L, 2_000L))
    assertFalse(LauncherSwitchProtocol.validBroadcast(0, 5_000L, 2_000L))
    assertFalse(LauncherSwitchProtocol.validBroadcast(99, 5_000L, 2_000L))
    assertFalse(LauncherSwitchProtocol.validBroadcast(LauncherSwitchProtocol.OP_INSTALL_FACTORY_STOCK, 2_000L, 2_000L))
    assertFalse(LauncherSwitchProtocol.validBroadcast(LauncherSwitchProtocol.OP_INSTALL_FACTORY_STOCK, 7_000L, 2_000L))
  }

  @Test
  fun sessionInstallFlagsIncludeProductionAllowDowngrade() {
    val withDowngrade = LauncherSwitchProtocol.computeSessionInstallFlags(0, allowDowngrade = true)
    assertTrue(withDowngrade and LauncherSwitchProtocol.INSTALL_REPLACE_EXISTING != 0)
    assertTrue(withDowngrade and LauncherSwitchProtocol.INSTALL_REQUEST_DOWNGRADE != 0)
    assertTrue(withDowngrade and LauncherSwitchProtocol.INSTALL_ALLOW_DOWNGRADE != 0)

    val withoutDowngrade = LauncherSwitchProtocol.computeSessionInstallFlags(0, allowDowngrade = false)
    assertTrue(withoutDowngrade and LauncherSwitchProtocol.INSTALL_REPLACE_EXISTING != 0)
    assertEquals(0, withoutDowngrade and LauncherSwitchProtocol.INSTALL_REQUEST_DOWNGRADE)
    assertEquals(0, withoutDowngrade and LauncherSwitchProtocol.INSTALL_ALLOW_DOWNGRADE)
  }

  @Test
  fun failureClassifierDistinguishesLegacyInstallerCodes() {
    assertEquals(
      LauncherSwitchFailure.SIGNATURE_MISMATCH,
      LauncherSwitchProtocol.classifyInstallerFailure(
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE,
        -7,
        "INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match",
      ),
    )
    assertEquals(
      LauncherSwitchFailure.DOWNGRADE_REJECTED,
      LauncherSwitchProtocol.classifyInstallerFailure(
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE,
        -25,
        "INSTALL_FAILED_VERSION_DOWNGRADE",
      ),
    )
    assertEquals(
      LauncherSwitchFailure.TEST_ONLY,
      LauncherSwitchProtocol.classifyInstallerFailure(
        PackageInstaller.STATUS_FAILURE_INVALID,
        -15,
        "INSTALL_FAILED_TEST_ONLY",
      ),
    )
    assertEquals(
      LauncherSwitchFailure.USER_ACTION_REQUIRED,
      LauncherSwitchProtocol.classifyInstallerFailure(
        PackageInstaller.STATUS_PENDING_USER_ACTION,
        0,
        null,
      ),
    )
    assertEquals(
      LauncherSwitchFailure.STORAGE_INSUFFICIENT,
      LauncherSwitchProtocol.classifyInstallerFailure(
        PackageInstaller.STATUS_FAILURE_STORAGE,
        -4,
        "INSTALL_FAILED_INSUFFICIENT_STORAGE",
      ),
    )
  }

  @Test
  fun switchPhaseWireRoundTripsAndLocalProgressClearsCleanly() {
    for (phase in LauncherSwitchPhase.entries) {
      assertEquals(phase, LauncherSwitchPhase.fromWire(phase.wire))
    }
    assertEquals(null, LauncherSwitchPhase.fromWire("unknown"))

    LauncherSwitchInbox.publishLocalProgress(LauncherSwitchPhase.STREAMING, requestId = "req-p", percent = 45)
    assertEquals(LauncherSwitchPhase.STREAMING, LauncherSwitchInbox.progress.value?.phase)
    assertEquals(45, LauncherSwitchInbox.progress.value?.percent)

    LauncherSwitchInbox.clearProgress("req-p")
    assertEquals(null, LauncherSwitchInbox.progress.value)

    // Unknown / completed requestIds must not resurrect progress flow.
    assertFalse(LauncherSwitchInbox.acceptProgress(null))
  }
}
