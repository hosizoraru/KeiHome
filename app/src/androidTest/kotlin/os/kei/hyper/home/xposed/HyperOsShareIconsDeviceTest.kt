package os.kei.hyper.home.xposed

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class HyperOsShareIconsDeviceTest {
  private fun app() = ResolveInfo().apply {
    activityInfo = ActivityInfo().apply {
      name = "com.example.app.Share"
      applicationInfo = ApplicationInfo().apply {
        packageName = "com.example.app"
        uid = 10_222
        icon = 7
      }
    }
  }

  @Test fun applicationIconsResolveToComponentAwareIdentity() {
    val info = app()
    assertEquals("com.example.app" to "com.example.app.Share", shareAppIdentity(info, 0))
    info.icon = 7
    info.activityInfo.icon = 7
    assertNotNull(shareAppIdentity(info, 0))
  }

  @Test fun customActionArtworkAndCrossProfileBadgesRemainNative() {
    val info = app()
    info.icon = 8
    assertNull(shareAppIdentity(info, 0))
    info.icon = 0
    info.activityInfo.icon = 9
    assertNull(shareAppIdentity(info, 0))
    info.activityInfo.icon = 0
    info.resolvePackageName = "com.example.resources"
    assertNull(shareAppIdentity(info, 0))
    info.resolvePackageName = null
    info.activityInfo.applicationInfo.uid = 1_010_222
    assertNull(shareAppIdentity(info, 0))
    assertNotNull(shareAppIdentity(info, 10))
  }

  @Test fun absentIdentityNeverReplacesNativeIcon() {
    assertNull(shareAppIdentity(ResolveInfo(), 0))
    val info = app()
    info.activityInfo.name = null
    assertNull(shareAppIdentity(info, 0))
    info.activityInfo.name = "com.example.app.Share"
    info.activityInfo.applicationInfo.packageName = ""
    assertNull(shareAppIdentity(info, 0))
  }

  @Test fun installedOemProfileAuthenticatesRealBindAndIconSource() {
    val target = InstrumentationRegistry.getInstrumentation().targetContext
    val host = runCatching {
      target.createPackageContext(HyperOsShareProfile.PACKAGE,
        Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY)
    }.getOrNull()
    assumeTrue("OEM intentresolver package not installed", host != null)
    val resolvedHost = requireNotNull(host)
    val context = object : ContextWrapper(resolvedHost) {
      override fun getCodeCacheDir() = target.codeCacheDir
    }
    val worker = Executors.newSingleThreadExecutor()
    try {
      val profile = worker.submit<HyperOsShareProfile> {
        HyperOsShareProfile.resolve(context, resolvedHost.classLoader)
      }.get(20, TimeUnit.SECONDS)
      assertEquals("onBindGroupTargetItem", profile.bind.name)
      assertEquals("com.android.intentresolver.chooser.DisplayResolveInfo", profile.ordinaryTarget.name)
      assertTrue(profile.accepts(profile.ordinaryTarget))
      assertNotNull(profile.groupedTarget)
      assertTrue(profile.accepts(profile.groupedTarget))
      assertFalse(profile.accepts(Class.forName(
        "com.android.intentresolver.chooser.SelectableTargetInfo", false, resolvedHost.classLoader)))
    } finally { worker.shutdownNow() }
  }

  private class RecordingShareIconView(context: Context) : android.widget.ImageView(context) {
    var writes = 0
    override fun setImageDrawable(drawable: android.graphics.drawable.Drawable?) {
      writes++
      super.setImageDrawable(drawable)
    }
  }

  @Test fun unchangedShareSnapshotsReuseDrawableAndDoNotInvalidateView() =
    InstrumentationRegistry.getInstrumentation().runOnMainSync {
      val bitmap = android.graphics.Bitmap.createBitmap(192, 192, android.graphics.Bitmap.Config.ARGB_8888)
      val view = RecordingShareIconView(InstrumentationRegistry.getInstrumentation().targetContext)
      val original = android.graphics.drawable.ColorDrawable(android.graphics.Color.RED)
      val presentation = ShareIconPresentation(original)
      try {
        view.setImageDrawable(original)
        view.writes = 0
        presentation.apply(view, bitmap)
        val replacement = view.drawable
        repeat(128) { presentation.apply(view, bitmap) }
        assertEquals(1, view.writes)
        assertSame(replacement, view.drawable)

        view.setImageDrawable(original)
        presentation.apply(view, bitmap)
        assertSame(replacement, view.drawable)
        assertEquals(3, view.writes)
        assertFalse(bitmap.isRecycled)
      } finally { view.setImageDrawable(null); bitmap.recycle() }
    }

  @Test fun newShareAppearanceReplacesSnapshotAndMissingResourceRestoresNativeOriginal() =
    InstrumentationRegistry.getInstrumentation().runOnMainSync {
      val first = android.graphics.Bitmap.createBitmap(192, 192, android.graphics.Bitmap.Config.ARGB_8888)
      val second = android.graphics.Bitmap.createBitmap(192, 192, android.graphics.Bitmap.Config.ARGB_8888)
      val original = android.graphics.drawable.ColorDrawable(android.graphics.Color.BLUE)
      val presentation = ShareIconPresentation(original)
      val view = RecordingShareIconView(InstrumentationRegistry.getInstrumentation().targetContext)
      try {
        presentation.apply(view, first)
        val before = view.drawable
        presentation.apply(view, second)
        assertNotSame(before, view.drawable)
        val replacement = view.drawable
        val pendingWrites = view.writes
        presentation.apply(view, null, pending = true)
        assertSame("Keep the last valid image while its replacement is loading", replacement, view.drawable)
        assertEquals(pendingWrites, view.writes)
        presentation.apply(view, null)
        assertSame(original, view.drawable)
        val writes = view.writes
        presentation.apply(view, null)
        assertEquals(writes, view.writes)
        assertFalse(first.isRecycled)
        assertFalse(second.isRecycled)
      } finally { view.setImageDrawable(null); first.recycle(); second.recycle() }
    }
}
