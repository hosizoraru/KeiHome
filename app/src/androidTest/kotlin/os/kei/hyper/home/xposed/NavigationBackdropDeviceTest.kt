package os.kei.hyper.home.xposed

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.PixelCopy
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.data.NavigationBackdropChoice
import os.kei.hyper.home.data.NavigationBackdropPreferences
import os.kei.hyper.home.status.NavigationBackdropInbox

@RunWith(AndroidJUnit4::class)
class NavigationBackdropDeviceTest {
  @Test fun remoteSetsRemainReadableWithoutTheModulesClassLoader() {
    var captured: Set<String>? = null
    lateinit var editor: android.content.SharedPreferences.Editor
    editor = java.lang.reflect.Proxy.newProxyInstance(
      android.content.SharedPreferences.Editor::class.java.classLoader,
      arrayOf(android.content.SharedPreferences.Editor::class.java),
    ) { _, method, arguments ->
      when (method.name) {
        "commit" -> true
        "putStringSet" -> {
          @Suppress("UNCHECKED_CAST")
          captured = arguments!![1] as Set<String>
          editor
        }
        else -> editor
      }
    } as android.content.SharedPreferences.Editor
    val preferences = java.lang.reflect.Proxy.newProxyInstance(
      android.content.SharedPreferences::class.java.classLoader,
      arrayOf(android.content.SharedPreferences::class.java),
    ) { _, _, _ -> editor } as android.content.SharedPreferences
    for (packages in listOf(emptySet(), setOf("one.app"), setOf("one.app", "two.app"))) {
      NavigationBackdropPreferences.write(preferences, NavigationBackdropChoice(packages = packages))
      assertEquals(packages, wireSet(captured!!))
    }
    assertThrows(android.os.BadParcelableException::class.java) { wireSet(emptySet()) }
  }

  private fun wireSet(packages: Set<String>): Set<String> {
    val source = Bundle().apply { putSerializable("put", hashMapOf("packages" to packages)) }
    val parcel = android.os.Parcel.obtain()
    return try {
      parcel.writeBundle(source)
      val bytes = parcel.marshall()
      parcel.unmarshall(bytes, 0, bytes.size)
      parcel.setDataPosition(0)
      val restored = parcel.readBundle(Bundle::class.java.classLoader)!!
      @Suppress("DEPRECATION", "UNCHECKED_CAST")
      (restored.getSerializable("put") as Map<String, Set<String>>).getValue("packages")
    } finally {
      parcel.recycle()
    }
  }

  @Test fun selectedPackagesCannotReceiveAnotherUidCompatibilityRules() {
    // The controlled OEM test needs am instrument --no-hidden-api-checks.
    assumeTrue(InstrumentationRegistry.getArguments()
      .getString("navigationRuleDeliveryActive") == "true")
    val manager = Class.forName("com.miui.nbi.MiuiNBIManager")
      .getDeclaredMethod("getDefault").apply { isAccessible = true }.invoke(null)
    val method = manager.javaClass.getMethod("getSystemNBIRules", String::class.java)
      .apply { isAccessible = true }
    // These packages are selected for the controlled acceptance run. The caller
    // is KeiHome's UID, so it must receive the untouched OEM rules instead.
    assertNull(method.invoke(manager, "com.mi.health"))
    val result = method.invoke(manager, "tv.danmaku.bili") as Bundle
    assertEquals(0, JSONObject(result.getString("activityRules")!!)
      .getJSONObject("tv.danmaku.bili.MainActivityV2").getInt("mode"))
  }

  @Test fun copiedBundleRetainsNativeVersionGatesAndUnknownExtras() {
    val original = Bundle().apply {
      putBoolean("enable", false)
      putString("versionCode", "100,200")
      putInt("disableVersionCode", 99999)
      putString("future", "unchanged")
      putString("activityRules", """{"Main":{"mode":0,"dialogMode":0}}""")
    }
    val result = NavigationRuleOverlay.apply(original)!!
    assertNotSame(original, result)
    assertTrue(result.getBoolean("enable"))
    assertEquals("100,200", result.getString("versionCode"))
    assertEquals(99999, result.getInt("disableVersionCode"))
    assertEquals("unchanged", result.getString("future"))
    val rewrittenRules = JSONObject(result.getString("activityRules")!!)
    assertEquals(0, rewrittenRules.getJSONObject("Main").getInt("mode"))
    assertEquals(1, rewrittenRules.getJSONObject("Main").getInt("sf_sampling_mode"))
    assertEquals(0, rewrittenRules.getJSONObject("*").getInt("mode"))
    assertEquals(1, rewrittenRules.getJSONObject("*").getInt("sf_sampling_mode"))
    assertFalse(original.getBoolean("enable"))
    assertEquals(0, JSONObject(original.getString("activityRules")!!).getJSONObject("Main").getInt("mode"))
    assertFalse(JSONObject(original.getString("activityRules")!!).getJSONObject("Main").has("sf_sampling_mode"))
  }

  @Test fun malformedBundleIsReturnedByIdentityAndMissingRuleUsesWildcardSampling() {
    val original = Bundle().apply { putString("activityRules", "{") }
    assertSame(original, NavigationRuleOverlay.apply(original))
    val fresh = NavigationRuleOverlay.apply(null)!!
    assertTrue(fresh.getBoolean("enable"))
    val freshRules = JSONObject(fresh.getString("activityRules")!!)
    assertEquals(0, freshRules.getJSONObject("*").getInt("mode"))
    assertEquals(1, freshRules.getJSONObject("*").getInt("sf_sampling_mode"))
    val launchOnlyFresh = NavigationRuleOverlay.apply(null, launchActivity = "Home", launchOnly = true)!!
    val launchOnlyRules = JSONObject(launchOnlyFresh.getString("activityRules")!!)
    assertEquals(1, launchOnlyRules.getJSONObject("Home").getInt("sf_sampling_mode"))
    assertEquals(0, launchOnlyRules.getJSONObject("*").getInt("mode"))
    assertFalse(launchOnlyRules.getJSONObject("*").has("sf_sampling_mode"))
    assertNull(NavigationRuleOverlay.apply(null, launchActivity = null, launchOnly = true))
    val future = Bundle().apply { putInt("activityRules", 42) }
    assertSame(future, NavigationRuleOverlay.apply(future))
  }

  @Test fun invalidRemoteChoicesAreRejectedAndEmptyPreferencesDefaultOff() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val name = "navigation_backdrop_test_${UUID.randomUUID()}"
    val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    try {
      val defaults = NavigationBackdropPreferences.read(prefs)
      assertFalse(defaults.enabled)
      assertFalse(defaults.hideHandleOnLauncher)
      NavigationBackdropPreferences.write(prefs, NavigationBackdropChoice(hideHandleOnLauncher = true))
      assertTrue(NavigationBackdropPreferences.read(prefs).hideHandleOnLauncher)
      prefs.edit().putBoolean("enabled", true).putStringSet("packages", setOf("bad/package")).commit()
      assertThrows(IllegalArgumentException::class.java) { NavigationBackdropPreferences.read(prefs) }
      prefs.edit().putStringSet("packages", setOf("test.valid")).putInt("user", -1).commit()
      assertThrows(IllegalArgumentException::class.java) { NavigationBackdropPreferences.read(prefs) }
    } finally { context.deleteSharedPreferences(name) }
  }

  @Test fun staleSystemStatusCannotOverwriteCurrentRuntimeCapability() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val before = NavigationBackdropInbox.read(context)
    assertFalse(NavigationBackdropInbox.accept(context, Bundle().apply {
      putLong("version", BuildConfig.VERSION_CODE.toLong() - 1)
      putBoolean("available", true)
    }))
    assertFalse(NavigationBackdropInbox.accept(context, Bundle().apply {
      putLong("version", BuildConfig.VERSION_CODE.toLong() + 1)
      putBoolean("available", true)
    }))
    assertEquals(before, NavigationBackdropInbox.read(context))
  }

  @Test fun renderedFooterChangesFromLightToDarkAndReleasesItsLayer() {
    ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
      val applied = LinkedBlockingQueue<Unit>()
      val id = View.generateViewId()
      lateinit var sampling: BilibiliFooterSampling
      lateinit var footer: View
      lateinit var observer: ViewTreeObserver.OnPreDrawListener
      scenario.onActivity { activity ->
        val window = activity.window
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        window.isNavigationBarContrastEnforced = false
        val decor = window.decorView
        val content = FrameLayout(activity).apply { setBackgroundColor(Color.MAGENTA) }
        activity.setContentView(content)
        footer = View(activity).apply { this.id = id; setBackgroundColor(Color.WHITE) }
        val insets = decor.rootWindowInsets
        assumeTrue(insets != null && insets.getInsets(WindowInsets.Type.tappableElement()).bottom == 0)
        val inset = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
        assumeTrue(inset > 0)
        content.addView(footer, FrameLayout.LayoutParams(-1, inset * 3, Gravity.BOTTOM).apply { bottomMargin = inset })
        sampling = BilibiliFooterSampling(activity, listOf(id)) { applied.offer(Unit) }
        observer = ViewTreeObserver.OnPreDrawListener { sampling.update(decor.height - inset, null); true }
        decor.viewTreeObserver.addOnPreDrawListener(observer)
      }
      try {
        for (color in listOf(Color.WHITE, Color.BLACK)) {
          applied.clear()
          scenario.onActivity { footer.setBackgroundColor(color); it.window.decorView.invalidate() }
          assertNotNull("Footer was not sampled", applied.poll(8, TimeUnit.SECONDS))
          scenario.onActivity { activity ->
            val appearance = activity.window.insetsController!!.systemBarsAppearance
            assertEquals(color == Color.WHITE, appearance and APPEARANCE_LIGHT_NAVIGATION_BARS != 0)
          }
          assertEquals(color, bottomPixel(scenario))
        }
      } finally {
        scenario.onActivity { it.window.decorView.viewTreeObserver.removeOnPreDrawListener(observer); sampling.clear() }
      }
      assertEquals(Color.MAGENTA, bottomPixel(scenario))
    }
  }

  private fun bottomPixel(scenario: ActivityScenario<ComponentActivity>): Int {
    val result = LinkedBlockingQueue<Int>()
    scenario.onActivity { activity ->
      val decor = activity.window.decorView
      val region = Rect(8, decor.height - 8, 9, decor.height - 7)
      val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
      decor.viewTreeObserver.registerFrameCommitCallback {
        PixelCopy.request(activity.window, region, bitmap, { status ->
          result.offer(if (status == PixelCopy.SUCCESS) bitmap.getPixel(0, 0) else Color.TRANSPARENT)
          bitmap.recycle()
        }, Handler(Looper.getMainLooper()))
      }
      decor.invalidate()
    }
    return requireNotNull(result.poll(5, TimeUnit.SECONDS))
  }
}
