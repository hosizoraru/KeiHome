package os.kei.hyper.home.xposed

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiHdIconServiceAvailabilityTest {
  @Test fun unlockRequiresPositiveServiceProbe() {
    assertFalse(AiHdIconSystemRuntime.canUnlock(true, true, null))
    assertFalse(AiHdIconSystemRuntime.canUnlock(true, true, false))
    assertTrue(AiHdIconSystemRuntime.canUnlock(true, true, true))
  }
}
