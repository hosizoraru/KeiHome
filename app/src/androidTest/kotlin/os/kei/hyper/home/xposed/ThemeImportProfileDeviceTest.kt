package os.kei.hyper.home.xposed

import android.content.Intent
import android.content.pm.PackageManager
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
import org.luckypray.dexkit.wrap.DexMethod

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
      require(provided.length() in 1..16)
      repeat(provided.length()) { paths += provided.getString(it) }
    }
    val expected = setOf("rights", "downloadRights", "apply", "detailReady", "validate", "parent", "inner", "registry",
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
      assertEquals("Incomplete method roles: $path", expected, proof.keys)
      // Use each APK's own classes, without initializing or running the Themes application.
      val loader = PathClassLoader(path, sharedLoader)
      proof.forEach { (role, descriptor) ->
        val method = DexMethod(descriptor).getMethodInstance(loader)
        assertEquals("Role owner mismatch: $role in $path", method.declaringClass.classLoader, loader)
      }
      val download = DexMethod(proof.getValue("downloadRights")).getMethodInstance(loader)
      assertEquals("com.android.thememanager.controller.online.DrmService", download.declaringClass.name)
      assertEquals(listOf("com.android.thememanager.basemodule.resource.model.Resource", "int",
        "java.lang.String", "boolean"), download.parameterTypes.map { it.name })
      assertNotNull(download.returnType.getConstructor(Int::class.javaPrimitiveType))
      val apply = DexMethod(proof.getValue("apply")).getMethodInstance(loader)
      val removeObserver = DexMethod(proof.getValue("removeObserver")).getMethodInstance(loader)
      assertEquals("androidx.lifecycle.LiveData", removeObserver.declaringClass.name)
      assertEquals(listOf("androidx.lifecycle.Observer"), removeObserver.parameterTypes.map { it.name })
      assertEquals(Void.TYPE, removeObserver.returnType)
      assertEquals("androidx.lifecycle.MutableLiveData", apply.parameterTypes[6].name)
      assertTrue(removeObserver.declaringClass.isAssignableFrom(apply.parameterTypes[6]))
      val pcService = Class.forName(ThemeIconImportRuntime.SERVICE_CLASS, false, loader)
      val onBind = pcService.getDeclaredMethod("onBind", Intent::class.java)
      assertEquals("ThemePCService.onBind return mismatch in $path", IBinder::class.java, onBind.returnType)
      val resourceType = Class.forName("${ThemeIconImportRuntime.PACKAGE_NAME}.basemodule.resource.model.Resource", false, loader)
      val validatorType = DexMethod(proof.getValue("validate")).getMethodInstance(loader).declaringClass
      val validatorInstanceFields = validatorType.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }
      assertEquals("ApplyValidateThemeTask Set field mismatch in $path", 1,
        validatorInstanceFields.count { Set::class.java.isAssignableFrom(it.type) })
      assertEquals("ApplyValidateThemeTask Resource field mismatch in $path", 1,
        validatorInstanceFields.count { it.type == resourceType })
      val statusType = Class.forName("${ThemeIconImportRuntime.PACKAGE_NAME}.router.app.entity.ThemeStatus", false, loader)
      assertNotNull(statusType.getConstructor(String::class.java))
      assertEquals(Int::class.javaPrimitiveType, statusType.getField("status").type)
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
      val info = requireNotNull(context.packageManager.getPackageArchiveInfo(path, 0))
      assertEquals(ThemeIconImportRuntime.PACKAGE_NAME, info.packageName)
      reports.put(JSONObject().put("apk", path).put("versionName", info.versionName)
        .put("versionCode", info.longVersionCode).put("roles", JSONObject(proof))
        .put("aiHdIconUtilsResolved", aiUtilsResolved)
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
