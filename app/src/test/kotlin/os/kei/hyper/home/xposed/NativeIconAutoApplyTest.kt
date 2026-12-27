package os.kei.hyper.home.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.luckypray.dexkit.util.DexSignUtil
import os.kei.hyper.home.xposed.fixture.FoldHost

class NativeIconAutoApplyTest {
  private fun contract(lookup: String = "b"): ThemeImportProfile.HostContract {
    val host = FoldHost::class.java
    val classes = host.declaredClasses
    val methods = (classes.toList() + host).flatMap { it.declaredMethods.toList() }
    val descriptors = mapOf(
      "controllerManager" to "a", "lookup" to lookup, "downloadRights" to "d",
      "inner" to "e", "registry" to "f", "iconContext" to "g", "removeObserver" to "i",
      "detailReady" to "k", "rights" to "l", "parent" to "m", "apply" to "n",
      "validate" to "o", "appContext" to "p",
    ).mapValues { (_, name) -> DexSignUtil.getDescriptor(methods.single { it.name == name }) }
    val profile = ThemeImportProfile.reflect(requireNotNull(host.classLoader), descriptors)
    return ThemeImportProfile.HostContract(profile) { name ->
      classes.single { it.simpleName == name.substringAfterLast('.').substringAfterLast('$') }
    }
  }

  @Test fun obfuscatedHostAllowsNonPublicConstructionAndObservation() {
    val contract = contract()
    val context = FoldHost.A()
    assertNotNull(contract.themeControllerConstructor.newInstance(context))
    assertNotNull(contract.resourceResolverConstructor.newInstance(FoldHost.Resource(), context))
    assertNotNull(contract.downloadResponseConstructor.newInstance(0))
    val live = NativeIconAutoApply.newLiveData(contract, "token")
    var received: Any? = null
    val observer = FoldHost.I { received = it }
    contract.liveDataObserveMethod.invoke(live, object : FoldHost.J {}, observer)
    assertEquals("h", contract.observerOnChangedMethod.name)
    assertEquals("token", (received as FoldHost.ThemeStatus).token)
    assertEquals(0, contract.statusField.getInt(received))
    contract.removeObserver.invoke(live, observer)
  }

  @Test fun incompatibleLookupFailsDuringVerification() {
    assertThrows(IllegalArgumentException::class.java) { contract(lookup = "c") }
  }
}
