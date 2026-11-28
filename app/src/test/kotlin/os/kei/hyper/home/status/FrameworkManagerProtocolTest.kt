package os.kei.hyper.home.status

import org.junit.Assert.*
import org.junit.Test

class FrameworkManagerProtocolTest {
  @Test fun recognizesKnownFrameworkFamiliesAndForks() {
    assertEquals(FrameworkManagerProtocol.LSPOSED, FrameworkManagerProtocol.flavor("LSPosed"))
    assertEquals(FrameworkManagerProtocol.LSPOSED, FrameworkManagerProtocol.flavor("ReLSPosed"))
    assertEquals(FrameworkManagerProtocol.LSPOSED, FrameworkManagerProtocol.flavor("LSPosed_mod"))
    assertEquals(FrameworkManagerProtocol.VECTOR, FrameworkManagerProtocol.flavor("vector"))
    assertEquals(FrameworkManagerProtocol.VECTOR, FrameworkManagerProtocol.flavor("Vector (JingMatrix)"))
    assertNull(FrameworkManagerProtocol.flavor(null))
    assertNull(FrameworkManagerProtocol.flavor("   "))
    assertNull(FrameworkManagerProtocol.flavor("unknown"))
    assertNull(FrameworkManagerProtocol.flavor("EdXposed"))
  }

  @Test fun acceptsOnlyKnownDestinationsAndFrameworkProtocols() {
    for (target in FrameworkManagerProtocol.MAIN..FrameworkManagerProtocol.LOGS) {
      for (flavor in FrameworkManagerProtocol.LSPOSED..FrameworkManagerProtocol.AUTO) {
        assertTrue(FrameworkManagerProtocol.valid(target, flavor, 2_500, 1_000))
      }
    }
    for (bad in listOf(-1, 2, Int.MIN_VALUE, Int.MAX_VALUE)) {
      assertFalse(FrameworkManagerProtocol.valid(bad, FrameworkManagerProtocol.LSPOSED, 2_500, 1_000))
    }
    for (bad in listOf(-1, 3, Int.MIN_VALUE, Int.MAX_VALUE)) {
      assertFalse(FrameworkManagerProtocol.valid(FrameworkManagerProtocol.MAIN, bad, 2_500, 1_000))
    }
  }

  @Test fun rejectsExpiredAndUnboundedRequests() {
    for (deadline in listOf(0L, 999L, 1_000L, 2_501L, Long.MAX_VALUE))
      assertFalse(FrameworkManagerProtocol.valid(0, 0, deadline, 1_000))
    assertTrue(FrameworkManagerProtocol.valid(0, 0, 1_001, 1_000))
  }

  @Test fun managerPackagesRemainFrameworkSpecific() {
    assertEquals("org.lsposed.manager", FrameworkManagerProtocol.managerPackage(FrameworkManagerProtocol.LSPOSED))
    assertEquals("org.matrix.vector.manager", FrameworkManagerProtocol.managerPackage(FrameworkManagerProtocol.VECTOR))
    assertThrows(IllegalStateException::class.java) { FrameworkManagerProtocol.managerPackage(FrameworkManagerProtocol.AUTO) }
  }

  @Test fun secretCodeBroadcastMatchesAndroidSdkVersionAndFramework() {
    assertEquals("android.telephony.action.SECRET_CODE", FrameworkManagerProtocol.secretCodeAction(29))
    assertEquals("android.telephony.action.SECRET_CODE", FrameworkManagerProtocol.secretCodeAction(37))
    assertEquals("android.provider.Telephony.SECRET_CODE", FrameworkManagerProtocol.secretCodeAction(28))
    assertEquals("android_secret_code://5776733", FrameworkManagerProtocol.secretCodeUri(FrameworkManagerProtocol.LSPOSED))
    assertEquals("android_secret_code://832867", FrameworkManagerProtocol.secretCodeUri(FrameworkManagerProtocol.VECTOR))
    assertEquals("*#*#5776733#*#*", FrameworkManagerProtocol.dialCode(FrameworkManagerProtocol.LSPOSED))
    assertEquals("*#*#832867#*#*", FrameworkManagerProtocol.dialCode(FrameworkManagerProtocol.VECTOR))
    assertEquals("org.lsposed.manager.LAUNCH_MANAGER",
      FrameworkManagerProtocol.launchManagerCategory(FrameworkManagerProtocol.LSPOSED))
    assertEquals("org.matrix.vector.manager.LAUNCH_MANAGER",
      FrameworkManagerProtocol.launchManagerCategory(FrameworkManagerProtocol.VECTOR))
    assertThrows(IllegalStateException::class.java) { FrameworkManagerProtocol.secretCode(FrameworkManagerProtocol.AUTO) }
  }
}
