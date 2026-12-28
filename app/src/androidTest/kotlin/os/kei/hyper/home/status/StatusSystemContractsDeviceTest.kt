package os.kei.hyper.home.status

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.data.LauncherIconVisibility

@RunWith(AndroidJUnit4::class)
class StatusSystemContractsDeviceTest {
  @Test fun hiddenIconKeepsSettingsEntryAndRestoresLauncherWithoutKillingApp() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val pm = context.packageManager
    val controller = LauncherIconVisibility(context)
    val original = controller.isHidden()
    val process = Process.myPid()
    fun entries(category: String) = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN)
      .addCategory(category).setPackage(BuildConfig.APPLICATION_ID), PackageManager.ResolveInfoFlags.of(0))
    try {
      controller.setHidden(true)
      assertTrue(controller.isHidden())
      assertTrue(entries(Intent.CATEGORY_LAUNCHER).isEmpty())
      // Android may still expose its own app-management entry; our desktop entry must be absent.
      assertTrue(context.getSystemService(LauncherApps::class.java)
        .getActivityList(BuildConfig.APPLICATION_ID, Process.myUserHandle())
        .none { it.componentName.className == "${BuildConfig.APPLICATION_ID}.LauncherEntry" })
      assertEquals(1, entries(Intent.CATEGORY_INFO).size)
      assertEquals(1, entries("de.robv.android.xposed.category.MODULE_SETTINGS").size)
      assertNotNull(pm.resolveActivity(Intent(Intent.ACTION_MAIN)
        .addCategory("de.robv.android.xposed.category.MODULE_SETTINGS").setPackage(BuildConfig.APPLICATION_ID),
        PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())))
      assertEquals(ComponentName(BuildConfig.APPLICATION_ID, "${BuildConfig.APPLICATION_ID}.MainActivity"),
        pm.getLaunchIntentForPackage(BuildConfig.APPLICATION_ID)?.component)
      assertTrue(pm.getActivityInfo(ComponentName(context, "os.kei.hyper.home.MainActivity"),
        PackageManager.ComponentInfoFlags.of(0)).enabled)
      controller.setHidden(false)
      assertFalse(controller.isHidden())
      assertEquals("${BuildConfig.APPLICATION_ID}.LauncherEntry", entries(Intent.CATEGORY_LAUNCHER)
        .single().activityInfo.name)
      assertEquals(process, Process.myPid())
    } finally {
      controller.setHidden(original)
    }
  }

  @Test fun emptyExportsHaveEnvironmentAndProviderUsesEachActualFilename() {
    val target = InstrumentationRegistry.getInstrumentation().targetContext
    val root = File(target.cacheDir, "share/app-log-share-test").apply { deleteRecursively(); mkdirs() }
    val context = object : ContextWrapper(target) {
      override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
      override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
    }
    try {
      val first = AppLogStore.export(context, 2, 1)
      val firstBytes = first.readBytes()
      val second = AppLogStore.export(context, 2, 1)
      assertNotEquals(first, second)
      assertTrue(firstBytes.contentEquals(first.readBytes()))
      listOf(first, second).forEach { file ->
        assertTrue(file.name.startsWith("KeiHome-AppLogs-"))
        val uri = FileProvider.getUriForFile(target, "${target.packageName}.fileprovider", file)
        target.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
          null, null, null)!!.use { cursor ->
          assertTrue(cursor.moveToFirst())
          assertEquals(file.name, cursor.getString(0))
          assertEquals(file.length(), cursor.getLong(1))
        }
        assertTrue(target.contentResolver.openInputStream(uri)!!.use { it.readBytes() }.contentEquals(file.readBytes()))
        ZipFile(file).use { zip ->
          assertEquals(setOf("README-KeiHome.txt", "environment.txt"),
            zip.entries().asSequence().map { it.name }.toSet())
          val environment = zip.getInputStream(zip.getEntry("environment.txt")).bufferedReader().use { it.readText() }
          assertTrue(environment.contains("phone.codename=${Build.DEVICE}\n"))
          assertTrue(environment.contains("system.build.incremental=${Build.VERSION.INCREMENTAL}\n"))
          val pm = context.packageManager
          val candidates = listOf("com.miui.home", "com.mi.android.globallauncher")
          val isReadOnlySystem: (android.content.pm.ApplicationInfo) -> Boolean = { a ->
            a.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0 &&
              a.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0
          }
          fun signer(pkg: String): String? {
            val flags = android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
            val cert = pm.getPackageInfo(pkg, android.content.pm.PackageManager.PackageInfoFlags.of(flags.toLong()))
              .signingInfo?.apkContentsSigners?.singleOrNull() ?: return null
            return java.security.MessageDigest.getInstance("SHA-256").digest(cert.toByteArray()).toHexString()
          }
          fun isTrustedLauncher(pkg: String): Boolean = try {
            val a = pm.getApplicationInfo(pkg, android.content.pm.PackageManager.ApplicationInfoFlags.of(0))
            a.flags and android.content.pm.ApplicationInfo.FLAG_INSTALLED != 0 && a.enabled &&
              (isReadOnlySystem(a) || signer(pkg)?.let {
                it == "c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025" || it == signer("android")
              } == true)
          } catch (_: Exception) { false }
          val homePkg = pm.resolveActivity(
            android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME),
            android.content.pm.PackageManager.MATCH_DEFAULT_ONLY,
          )?.activityInfo?.packageName
          val expectedLauncher = homePkg?.takeIf { it in candidates && isTrustedLauncher(it) }
            ?: candidates.firstOrNull(::isTrustedLauncher)
            ?: "com.miui.home"
          assertTrue(environment.contains("launcher.package=$expectedLauncher\n"))
          assertTrue(environment.contains("module.versionName=${BuildConfig.VERSION_NAME}\n"))
          assertTrue(environment.contains("module.versionCode=${BuildConfig.VERSION_CODE}\n"))
          assertTrue(environment.contains("collected.timezone="))
        }
      }
    } finally {
      AppLogStore.closeArchive(context)
      root.deleteRecursively()
    }
  }

  @Test fun rangeStatsExportAndSelectiveClear() {
    val target = InstrumentationRegistry.getInstrumentation().targetContext
    val root = File(target.cacheDir, "app-log-range-test").apply { deleteRecursively(); mkdirs() }
    val context = object : ContextWrapper(target) {
      override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
      override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
    }
    try {
      val dir = File(context.filesDir, "app-logs").apply { deleteRecursively(); mkdirs() }
      val now = System.currentTimeMillis()
      val recent = now - 60_000
      val old = now - 6 * 3_600_000
      File(dir, "${recent / 3_600_000}.log").writeText("$recent\tINFO recent\n")
      File(dir, "${old / 3_600_000}.log").writeText("$old\tINFO old\n")
      val since = now - 3 * 3_600_000
      assertEquals(1, AppLogStore.stats(context, since, now).second)
      ZipFile(AppLogStore.export(context, since, now)).use { zip ->
        assertTrue(zip.entries().asSequence().any { it.name.endsWith(".log") &&
          zip.getInputStream(it).bufferedReader().readText().contains("INFO recent") })
      }
      assertEquals(1, AppLogStore.clear(context, since, now))
      assertEquals(0, AppLogStore.stats(context, since, now).second)
      assertEquals(1, AppLogStore.stats(context, old - 1, now).second)
    } finally {
      AppLogStore.closeArchive(context)
      root.deleteRecursively()
    }
  }

  /** Requires the module's system-server scope; never executes a root/dialer command. */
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

  @Test fun diagnosticSyntaxAlsoWorksWithAndroidIcuRegex() {
    val wallpaper = """
SERVICE com.miui.miwallpaper/.server.MiuiWallPaperControllerService fixture pid=100 user=0
    miuiWallpaperData = MiuiWallpaperData{which=1, partIsDeep ={status_bar_rect=1}}
    mWallpaperChangeListeners.size=0
""".trimIndent()
    assertEquals(true to false, DesktopAppearanceDiagnostics.wallpaper(wallpaper, 0, "com.miui.home"))
    val window = """
  Window #1 Window{fixture u0 com.miui.home/com.miui.home.launcher.Launcher}:
    mDisplayId=0
    mAttrs={(0,0) ty=BASE_APPLICATION
      apr=LIGHT_STATUS_BARS}
""".trimIndent().prependIndent("  ")
    assertEquals(true, DesktopAppearanceDiagnostics.homeDarkIcons(window, 0, "com.miui.home"))
  }

  @Test fun appCannotPublishOrClaimPrivilegedRefresh() {
    for (method in listOf(DesktopAppearanceInbox.CLAIM, DesktopAppearanceInbox.REPORT)) {
      val failure = assertThrows(IllegalStateException::class.java) {
        context.contentResolver.call(Uri.parse("content://${RuntimeStatusInbox.AUTHORITY}"),
          method, null, Bundle())
      }
      assertEquals("Runtime status requires the system owner", failure.message)
    }
  }

  @Test fun consumedRefreshNonceSurvivesStoreReload() {
    val stores = mutableSetOf<String>()
    val prefix = "test-desktop-tools-${UUID.randomUUID()}-"
    val isolated = object : ContextWrapper(context) {
      override fun getSharedPreferences(name: String, mode: Int) =
        super.getSharedPreferences(prefix + name, mode).also { stores += prefix + name }
    }
    try {
      val id = UUID.randomUUID().toString()
      val user = Process.myUid() / 100_000
      assertTrue(DesktopAppearanceInbox.claim(isolated, id, user))
      DesktopAppearanceInbox.load(isolated)
      assertEquals(AppearanceRefreshResult.UNCONFIRMED, DesktopAppearanceInbox.lastRefresh.value?.result)
      assertFalse(DesktopAppearanceInbox.claim(isolated, id, user))
      assertFalse(DesktopAppearanceInbox.claim(isolated, UUID.randomUUID().toString(), user + 1))
    } finally {
      stores.forEach(context::deleteSharedPreferences)
      DesktopAppearanceInbox.load(context)
    }
  }

  @Test fun readsLiveSystemAndHomeInformation() = runBlocking {
    assumeTrue("Explicit live HyperOS acceptance fixture required",
      InstrumentationRegistry.getArguments().getString("desktopAppearanceLive") == "true")
    val service = withTimeout(15_000) { FrameworkConnection.service.filterNotNull().first() }
    val report = requireNotNull(RuntimeStatusProtocol.queryDesktopAppearance(service, DesktopAppearanceAction.INSPECT))
    assertNotNull("mode service", report.night)
    assertNotNull("wallpaper status bar region", report.wallpaperDark)
    assertNotNull("complete wallpaper listener snapshot", report.homeSubscribed)
    assertNotNull("Home window, independent of the foreground test app", report.homeDarkIcons)
    assertNotNull("launcher version", report.launcherVersion)
    assertNull("Inspection must not refresh appearance", report.refreshResult)
  }
}
