package os.kei.hyper.home.status

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Requires the module's system-server scope; never executes a root/dialer command. */
@RunWith(AndroidJUnit4::class)
class FrameworkManagerDeviceTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  @Test fun secretCodeIntentMatchesSdkAndTargetFramework() {
    val modernLsposed = FrameworkManagerProtocol.secretCodeIntent(FrameworkManagerProtocol.LSPOSED, 29)
    assertEquals("android.telephony.action.SECRET_CODE", modernLsposed.action)
    assertEquals("android_secret_code://5776733", modernLsposed.dataString)
    assertEquals("android", modernLsposed.`package`)
    assertNotEquals(0, modernLsposed.flags and Intent.FLAG_RECEIVER_FOREGROUND)

    val legacyLsposed = FrameworkManagerProtocol.secretCodeIntent(FrameworkManagerProtocol.LSPOSED, 28)
    assertEquals("android.provider.Telephony.SECRET_CODE", legacyLsposed.action)
    assertEquals("android_secret_code://5776733", legacyLsposed.dataString)
    assertEquals("android", legacyLsposed.`package`)

    val vector = FrameworkManagerProtocol.secretCodeIntent(FrameworkManagerProtocol.VECTOR, 35)
    assertEquals("android.telephony.action.SECRET_CODE", vector.action)
    assertEquals("android_secret_code://832867", vector.dataString)
    assertEquals("android", vector.`package`)
  }

  @Test fun logsFollowUpClonesOnlyMatchingManagerLaunchIntent() {
    val base = Intent(Intent.ACTION_MAIN)
      .addCategory("org.lsposed.manager.LAUNCH_MANAGER")
      .setPackage("com.android.shell")
    val logs = FrameworkManagerProtocol.logsFollowUpIntent(base, FrameworkManagerProtocol.LSPOSED)
    assertNotNull(logs)
    assertEquals("logs", logs!!.dataString)
    assertEquals("com.android.shell", logs.`package`)
    assertTrue(logs.hasCategory("org.lsposed.manager.LAUNCH_MANAGER"))
    assertNotEquals(0, logs.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
    assertNotEquals(0, logs.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP)
    assertNull(FrameworkManagerProtocol.logsFollowUpIntent(base, FrameworkManagerProtocol.VECTOR))
    assertNull(FrameworkManagerProtocol.logsFollowUpIntent(Intent(Intent.ACTION_MAIN), FrameworkManagerProtocol.LSPOSED))
  }

  @Test fun opensParasiticManagerFromActualAppUid() = runBlocking {
    org.junit.Assume.assumeTrue("Requires active LSPosed framework service", FrameworkConnection.service.value != null)
    assertTrue(FrameworkManagerLauncher.requestParasitic(context,
      FrameworkManagerProtocol.MAIN, FrameworkManagerProtocol.LSPOSED))
  }

  @Test fun opensParasiticLogsFromActualAppUid() = runBlocking {
    org.junit.Assume.assumeTrue("Requires active LSPosed framework service", FrameworkConnection.service.value != null)
    assertTrue(FrameworkManagerLauncher.requestParasitic(context,
      FrameworkManagerProtocol.LOGS, FrameworkManagerProtocol.LSPOSED))
  }

  @Test fun rejectsMalformedDestinationFromEvenTheAuthorizedApp() = runBlocking {
    assertFalse(FrameworkManagerLauncher.requestParasitic(context, 99, FrameworkManagerProtocol.LSPOSED))
  }

  @Test fun transportDenialReturnsFallbackInsteadOfCrashing() = runBlocking {
    assertFalse(FrameworkManagerLauncher.requestParasitic(
      FailedTransport(context, true), FrameworkManagerProtocol.MAIN, FrameworkManagerProtocol.LSPOSED))
  }

  @Test fun stalledTransportDoesNotWaitIndefinitely() = runBlocking {
    val start = SystemClock.elapsedRealtime()
    assertFalse(FrameworkManagerLauncher.requestParasitic(
      FailedTransport(context, false), FrameworkManagerProtocol.MAIN, FrameworkManagerProtocol.LSPOSED))
    assertTrue(SystemClock.elapsedRealtime() - start < 7_000)
  }

  @Test fun rejectsExpiredRequest() {
    val done = CountDownLatch(1)
    var result = -1
    context.sendOrderedBroadcast(Intent(FrameworkManagerProtocol.ACTION).setPackage("android")
      .putExtra("target", FrameworkManagerProtocol.MAIN).putExtra("flavor", FrameworkManagerProtocol.LSPOSED)
      .putExtra("deadline", SystemClock.elapsedRealtime() - 100), null,
      BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),
      object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { result = resultCode; done.countDown() }
      }, Handler(Looper.getMainLooper()), 0, null, null)
    assertTrue(done.await(3, TimeUnit.SECONDS))
    assertEquals(0, result)
  }

  private class FailedTransport(base: Context, private val denied: Boolean) : ContextWrapper(base) {
    override fun sendOrderedBroadcast(intent: Intent, permission: String?, options: Bundle?,
      receiver: BroadcastReceiver?, scheduler: Handler?, initialCode: Int, initialData: String?,
      initialExtras: Bundle?) {
      if (denied) throw SecurityException("Unavailable bridge")
    }
  }
}
