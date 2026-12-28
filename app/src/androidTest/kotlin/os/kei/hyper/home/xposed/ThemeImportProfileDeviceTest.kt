package os.kei.hyper.home.xposed

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.IBinder
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dalvik.system.PathClassLoader
import java.io.File
import java.lang.reflect.Modifier
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import os.kei.hyper.home.status.IconPackImportProtocol

@RunWith(AndroidJUnit4::class)
class ThemeImportProfileDeviceTest {
  @Test fun resolvesInstalledAndProvidedApksByRolesWithoutAnOemVersionTable() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val currentInfo = runCatching {
      context.packageManager.getApplicationInfo(ThemeIconImportRuntime.PACKAGE_NAME, 0)
    }.getOrNull()
    assumeTrue("HyperOS Themes package not installed", currentInfo != null)
    val current = requireNotNull(currentInfo).sourceDir
    val arguments = InstrumentationRegistry.getArguments()
    val paths = linkedSetOf(current)
    arguments.getString("previousThemesApk")?.let(paths::add)
    arguments.getString("themesApks")?.let { value ->
      val provided = JSONArray(value)
      require(provided.length() in 1..64)
      repeat(provided.length()) { paths += provided.getString(it) }
    }
    val cnRoles = setOf("rights", "downloadRights", "apply", "detailReady", "validate", "parent", "inner", "registry",
      "iconContext", "controllerManager", "lookup", "appContext", "removeObserver")
    val sharedLibraries = context.packageManager.getApplicationInfo(ThemeIconImportRuntime.PACKAGE_NAME,
      PackageManager.GET_SHARED_LIBRARY_FILES).sharedLibraryFiles.orEmpty()
    val sharedLoader = PathClassLoader(sharedLibraries.joinToString(File.pathSeparator),
      ClassLoader.getSystemClassLoader())
    val reports = JSONArray()
    for (path in paths) {
      val apk = File(path)
      assertTrue("Unreadable Themes fixture: $path", apk.isFile && apk.canRead())
      val started = System.nanoTime()
      val proof = ThemeImportProfile.inspect(path, context.codeCacheDir)
      // Use each APK's own classes, without initializing or running the Themes application.
      val loader = PathClassLoader(path, sharedLoader)
      val family = requireNotNull(ThemeImportProfile.detectFamily(loader))
      val global = family == ThemeImportFamily.GLOBAL
      val expected = if (!global) cnRoles else cnRoles - "apply" + setOf(
        "applyDirect", "applyTaskOnPreExecute", "controllerFactory", "listLocal", "deleteLocal",
        "importerSetController", "importerRun", "detailKeepCode", "detailLocalLookup")
      assertEquals("Incomplete method roles: $path", expected, proof.keys)
      val profile = ThemeImportProfile.reflect(loader, proof)
      val contract = profile.verifyContract(loader)
      assertEquals(family, contract.family)
      val serviceName = ThemeImportProfile.bridgeServiceClassName(family)
      val service = Class.forName(serviceName, false, loader)
      val onBind = service.getDeclaredMethod("onBind", Intent::class.java)
      assertEquals("$serviceName.onBind return mismatch in $path", IBinder::class.java, onBind.returnType)
      val resourceType = contract.resourceClass
      val validatorType = profile["validate"].declaringClass
      val validatorInstanceFields = validatorType.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }
      assertEquals("ApplyValidateThemeTask Set field mismatch in $path", 1,
        validatorInstanceFields.count { Set::class.java.isAssignableFrom(it.type) })
      assertEquals("ApplyValidateThemeTask Resource field mismatch in $path", 1,
        validatorInstanceFields.count { it.type == resourceType })
      val aiUtilsClass = runCatching {
        Class.forName("${ThemeIconImportRuntime.PACKAGE_NAME}.aiicon.MiuiAiHdIconUtils", false, loader)
      }.getOrNull()
      val aiUtilsResolved = if (aiUtilsClass != null) {
        assertNotNull("MiuiAiHdIconUtils reflection contract failed in $path",
          ThemeAiIconUpscaler.resolveAiUtilsFromClass(aiUtilsClass))
        true
      } else {
        false
      }
      val info = requireNotNull(context.packageManager.getPackageArchiveInfo(
        path, PackageManager.PackageInfoFlags.of((PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_PROVIDERS).toLong()),
      ))
      assertEquals(ThemeIconImportRuntime.PACKAGE_NAME, info.packageName)
      val providers = info.providers.orEmpty()
      val themeProvider = providers.single { it.name == "${ThemeIconImportRuntime.PACKAGE_NAME}.service.ThemeProvider" }
      assertTrue("ThemeProvider not exported/enabled in $path", themeProvider.exported && themeProvider.enabled)
      assertEquals("${ThemeIconImportRuntime.PACKAGE_NAME}.theme_provider", themeProvider.authority)
      val runtimeProvider = providers.single { it.name == "${ThemeIconImportRuntime.PACKAGE_NAME}.service.ThemeRuntimeDataProvider" }
      assertTrue("ThemeRuntimeDataProvider not exported/enabled in $path", runtimeProvider.exported && runtimeProvider.enabled)
      assertEquals("${ThemeIconImportRuntime.PACKAGE_NAME}.provider", runtimeProvider.authority)
      val activities = info.activities.orEmpty()
      val bridge = info.services.orEmpty().single { it.name == serviceName }
      assertTrue(bridge.enabled && bridge.exported)
      val detailName = if (global) IconPackImportProtocol.GLOBAL_THEME_DETAIL_ACTIVITY else ThemeIconImportRuntime.DETAIL_CLASS
      val detail = requireNotNull(activities.find { it.name == detailName }) {
        "Missing ThemeDetailActivity in $path"
      }
      assertTrue("ThemeDetailActivity is disabled in $path", detail.enabled)
      if (global) {
        assertTrue(detail.exported)
        assertNull(bridge.permission)
        assertFalse(info.services.orEmpty().any { it.name == ThemeIconImportRuntime.SERVICE_CLASS })
        assertFalse(activities.any { it.name == ThemeIconImportRuntime.DETAIL_CLASS })
        assertNull(aiUtilsClass)
        assertEquals(profile["detailLocalLookup"].declaringClass, profile["detailReady"].declaringClass)
        val detailBase = profile["detailReady"].declaringClass.superclass
        val hostField = requireNotNull(contract.fragmentHostField)
        val resourceField = requireNotNull(contract.fragmentResourceField)
        assertEquals(detailBase, hostField.declaringClass)
        assertEquals(detailBase, resourceField.declaringClass)
        assertEquals(contract.resourceClass, resourceField.type)
        assertTrue(contract.liveDataObserveMethod.parameterTypes[0].isAssignableFrom(hostField.type))
        assertEquals(contract.resourceContextClass, contract.detailResContextField!!.type)
        assertEquals(profile["importerRun"].declaringClass, contract.importerConstructor!!.declaringClass)
        assertEquals("onPreExecute", profile["applyTaskOnPreExecute"].name)
      }
      val splitManifest = activities.find { it.name == ThemeIconImportRuntime.PAD_SPLIT_CLASS }
      val iconsManifest = activities.find { it.name == IconPackImportProtocol.PAD_ICON_SETTINGS_ACTIVITY }
      val padSplitManifestRoute = !detail.exported
      if (padSplitManifestRoute) {
        val split = requireNotNull(splitManifest) { "Missing PadTransToSplitActivity in $path" }
        assertTrue("Pad split activity is private/disabled/restricted in $path",
          split.exported && split.enabled && split.permission == null)
        assertEquals(ActivityInfo.LAUNCH_MULTIPLE, split.launchMode)
        val icons = requireNotNull(iconsManifest) { "Missing IconPadSettingActivity in $path" }
        assertTrue("Pad icon settings activity is private/disabled/restricted in $path",
          icons.exported && icons.enabled && icons.permission == null)
        if (path == current) {
          val resolved = context.packageManager.resolveActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(IconPackImportProtocol.PAD_ICONS_URI))
              .setPackage(ThemeIconImportRuntime.PACKAGE_NAME),
            PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
          )?.activityInfo
          assertEquals(IconPackImportProtocol.PAD_ICON_SETTINGS_ACTIVITY, resolved?.name)
          assertTrue(resolved?.exported == true && resolved.isEnabled && resolved.permission == null)
        }
      }
      val cls = try {
        Class.forName(ThemeIconImportRuntime.PAD_SPLIT_CLASS, false, loader)
      } catch (missing: ClassNotFoundException) {
        if (padSplitManifestRoute) throw missing
        null
      }
      val padSplitClassResolved = cls != null
      if (cls != null) {
        ThemeIconImportRuntime.resolvePadSplitOnCreate(cls, loader)
      }
      reports.put(JSONObject().put("apk", path).put("versionName", info.versionName)
        .put("family", family.name).put("versionCode", info.longVersionCode).put("roles", JSONObject(proof))
        .put("aiHdIconUtilsResolved", aiUtilsResolved)
        .put("detailExported", detail.exported)
        .put("padSplitManifestRoute", padSplitManifestRoute)
        .put("padSplitClassResolved", padSplitClassResolved)
        .put("padIconsExported", iconsManifest?.exported == true)
        .put("elapsedMs", (System.nanoTime() - started) / 1_000_000))
    }
    if (arguments.getString("writeDiagnostics") == "true") {
      File(context.cacheDir, "theme-import-profile-diagnostics.json").writeText(reports.toString(2))
    }
  }

  @Test fun refusesAnUnrelatedApkInsteadOfInventingAContract() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    assertTrue(runCatching { ThemeImportProfile.inspect(context.applicationInfo.sourceDir, context.codeCacheDir) }.isFailure)
  }
}
