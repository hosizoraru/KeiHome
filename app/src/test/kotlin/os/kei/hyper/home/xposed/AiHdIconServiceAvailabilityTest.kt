package os.kei.hyper.home.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.status.AiHdIconProtocol

class AiHdIconServiceAvailabilityTest {
  @Test fun unlockRequiresPositiveServiceProbe() {
    assertFalse(AiHdIconSystemRuntime.canUnlock(true, true, null))
    assertFalse(AiHdIconSystemRuntime.canUnlock(true, true, false))
    assertTrue(AiHdIconSystemRuntime.canUnlock(true, true, true))
  }

  @Test fun isolatedWorkerGuardNeverTargetsMainThemeProcess() {
    assertTrue(AiHdIconWorkerRecovery.isIsolatedWorkerProcess("com.android.thememanager.aiicon"))
    assertTrue(AiHdIconWorkerRecovery.isIsolatedWorkerProcess("com.android.thememanager:aiicon"))
    assertFalse(AiHdIconWorkerRecovery.isIsolatedWorkerProcess("com.android.thememanager"))
    assertFalse(AiHdIconWorkerRecovery.isIsolatedWorkerProcess("com.android.thememanager2"))
    assertFalse(AiHdIconWorkerRecovery.isIsolatedWorkerProcess("com.miui.home"))
    assertFalse(AiHdIconWorkerRecovery.isIsolatedWorkerProcess(""))
    assertFalse(AiHdIconWorkerRecovery.isIsolatedWorkerProcess(null))
  }

  @Test fun summarizeBackfillFailureMapsOemCodesAndExceptions() {
    assertNull(AiHdIconWorkerRecovery.summarizeBackfillFailure(emptyMap(), null, 0))
    assertEquals(
      AiHdIconProtocol.DETAIL_SERVICE_UNINITIALIZED,
      AiHdIconWorkerRecovery.summarizeBackfillFailure(mapOf(-1 to 81), null, 81),
    )
    assertEquals(
      AiHdIconProtocol.DETAIL_MODEL_INFERENCE_FAILED,
      AiHdIconWorkerRecovery.summarizeBackfillFailure(mapOf(-2 to 5), null, 5),
    )
    assertEquals(
      "${AiHdIconProtocol.DETAIL_PREFIX_CODE}-9",
      AiHdIconWorkerRecovery.summarizeBackfillFailure(mapOf(-9 to 2), null, 2),
    )
    assertEquals(
      "${AiHdIconProtocol.DETAIL_PREFIX_CODES}-1x10,-2x3",
      AiHdIconWorkerRecovery.summarizeBackfillFailure(mapOf(-2 to 3, -1 to 10), null, 13),
    )
    assertEquals(
      "DeadObjectException",
      AiHdIconWorkerRecovery.summarizeBackfillFailure(emptyMap(), "DeadObjectException", 1),
    )
    assertNull(
      AiHdIconWorkerRecovery.summarizeBackfillFailure(emptyMap(), null, 4),
    )
  }
}
