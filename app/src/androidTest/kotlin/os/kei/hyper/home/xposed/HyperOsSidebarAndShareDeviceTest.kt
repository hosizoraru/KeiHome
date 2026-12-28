package os.kei.hyper.home.xposed

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.test.platform.app.InstrumentationRegistry
import dalvik.system.PathClassLoader
import java.io.File
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class HyperOsSidebarAndShareDeviceTest {
  private fun withProfile(block: (Context, HyperOsSidebarProfile) -> Unit) {
    val app = InstrumentationRegistry.getInstrumentation().targetContext
    val host = runCatching {
      app.createPackageContext(HyperOsSidebarProfile.PACKAGE,
        Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY)
    }.getOrNull()
    assumeTrue("HyperOS Security package not installed", host != null)
    val resolvedHost = requireNotNull(host)
    val context = object : ContextWrapper(resolvedHost) {
      override fun getCacheDir() = app.cacheDir
    }
    val worker = Executors.newSingleThreadExecutor()
    try {
      val profile = worker.submit<HyperOsSidebarProfile> {
        HyperOsSidebarProfile.resolve(context, resolvedHost.classLoader)
      }.get(30, TimeUnit.SECONDS)
      block(resolvedHost, profile)
    } finally { worker.shutdownNow() }
  }

  @Test fun resolvesSharedRequestsAndAuthenticatedGridAndRailBinders() = withProfile { _, profile ->
    assertEquals(2, profile.bindMethods.size)
    assertEquals(2, profile.requestMethods.size)
    assertEquals(1, profile.requestMethods.map { it.declaringClass }.distinct().size)
    profile.requestMethods.forEach { method ->
      assertTrue(Modifier.isStatic(method.modifiers))
      assertEquals(Void.TYPE, method.returnType)
      assertEquals(String::class.java, method.parameterTypes[0])
      assertEquals(ImageView::class.java, method.parameterTypes[1])
    }
    profile.bindMethods.forEach { method ->
      assertFalse(Modifier.isStatic(method.modifiers))
      assertEquals(Void.TYPE, method.returnType)
      assertEquals(1, method.parameterTypes.size)
      assertFalse(profile.requestMethods.contains(method))
    }
    val grid = profile.bindMethods.single { it != profile.rail.bind }
    assertTrue(grid.parameterTypes.single().name.startsWith("com.miui.dock.allapps."))
    assertEquals(grid, profile.grid.bind)
    assertEquals(grid.parameterTypes.single(), profile.grid.packageInfo.declaringClass)
    assertEquals(android.content.pm.PackageInfo::class.java, profile.grid.packageInfo.returnType)
    assertTrue(profile.grid.image.declaringClass.isAssignableFrom(grid.declaringClass))
    assertEquals(ImageView::class.java, profile.grid.image.returnType)
    assertNull(profile.grid.identity(Any()))
    assertNull(profile.grid.imageView(Any()))
    val cancel = requireNotNull(profile.cancel)
    assertEquals(profile.requestMethods.first().declaringClass, cancel.declaringClass)
    assertTrue(Modifier.isStatic(cancel.modifiers))
    assertEquals(listOf(ImageView::class.java), cancel.parameterTypes.toList())
  }

  @Test fun cachedRailAccessorsUseDiscoveredModelAndHostResource() = withProfile { host, profile ->
    val rail = profile.rail
    assertTrue(profile.bindMethods.contains(rail.bind))
    assertEquals(rail.bind.declaringClass, rail.model.declaringClass)
    assertEquals(rail.model.type, rail.packageName.declaringClass)
    assertEquals(rail.model.type, rail.uid.declaringClass)
    assertEquals(String::class.java, rail.packageName.type)
    assertEquals(Int::class.javaPrimitiveType, rail.uid.type)
    assertEquals(ImageView::class.java, rail.image.type)
    assertEquals(View::class.java, rail.holderRoot.type)
    assertTrue(rail.holderRoot.declaringClass.isAssignableFrom(rail.image.declaringClass))
    assertTrue(rail.alternateIconId != 0)
    assertEquals("icon_view", host.resources.getResourceEntryName(rail.alternateIconId))
    assertEquals(HyperOsSidebarProfile.PACKAGE,
      host.resources.getResourcePackageName(rail.alternateIconId))
    assertNull(rail.identity(Any()))
    assertNull(rail.imageView(Any()))
  }

  @Test fun railAccessorsReadIdentityBeforeBindAndSupportBothHolderForms() {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    instrumentation.runOnMainSync {
      val app = instrumentation.targetContext
      val root = FrameLayout(app)
      val icon = ImageView(app).apply { id = View.generateViewId() }
      root.addView(icon)
      fun field(owner: Class<*>, name: String) =
        owner.getDeclaredField(name).apply { isAccessible = true }
      val rail = HyperOsSidebarRailBinding(
        bind = RailItemFixture::class.java.getDeclaredMethod("bind", HolderFixture::class.java),
        model = field(RailItemFixture::class.java, "model"),
        packageName = field(AppFixture::class.java, "packageName"),
        uid = field(AppFixture::class.java, "uid"),
        image = field(ImageHolderFixture::class.java, "image"),
        holderRoot = field(HolderFixture::class.java, "root"),
        alternateIconId = icon.id,
      )
      val item = RailItemFixture()
      assertNull(rail.identity(item))
      item.model = AppFixture()
      assertEquals("example.app" to 10123, rail.identity(item))
      item.model!!.uid = 110123
      assertEquals("example.app" to 110123, rail.identity(item))
      item.model!!.uid = -1
      assertNull(rail.identity(item))
      item.model!!.uid = 10123
      item.model!!.packageName = ""
      assertNull(rail.identity(item))
      item.model!!.packageName = null
      assertNull(rail.identity(item))
      assertSame(icon, rail.imageView(ImageHolderFixture(root, icon)))
      assertSame(icon, rail.imageView(HolderFixture(root)))
      assertNull(rail.imageView(HolderFixture(FrameLayout(app))))
    }
  }

  @Test fun cacheRestoresAcrossModuleLoadersWithoutNativeDiscovery() = withProfile { host, profile ->
    val value = System.getProperties()[HyperOsSidebarProfileCache.KEY]
    assertTrue(value is String)
    assertTrue((value as String).toByteArray(Charsets.UTF_8).size <= HyperOsSidebarProfileCache.MAX_BYTES)
    val app = InstrumentationRegistry.getInstrumentation().targetContext
    val generation = PathClassLoader(app.applicationInfo.sourceDir, app.classLoader.parent)
    val cacheClass = Class.forName(HyperOsSidebarProfileCache::class.java.name, true, generation)
    assertNotSame(HyperOsSidebarProfileCache::class.java, cacheClass)
    val cache = cacheClass.declaredConstructors.single().apply { isAccessible = true }.newInstance()
    val restore = cacheClass.declaredMethods.single {
      it.parameterTypes.toList() == listOf(Context::class.java, ClassLoader::class.java, String::class.java)
    }.apply { isAccessible = true }
    val result = requireNotNull(restore.invoke(cache, host, host.classLoader,
      HyperOsSidebarProfileCache.sourceIdentity(host.applicationInfo.sourceDir)))
    assertSame(generation, result.javaClass.classLoader)
    val methods = result.javaClass.declaredFields.filter {
      !Modifier.isStatic(it.modifiers) && List::class.java.isAssignableFrom(it.type)
    }.flatMap {
      it.isAccessible = true
      (it.get(result) as List<*>).filterIsInstance<Method>()
    }
    assertEquals((profile.requestMethods + profile.bindMethods).toSet(), methods.toSet())
    assertTrue(methods.none { it.declaringClass.classLoader === generation })
    assertEquals(value, System.getProperty(HyperOsSidebarProfileCache.KEY))
  }

  @Test fun invalidCacheRemovesOnlyItsOwnProperty() = withProfile { host, _ ->
    val key = HyperOsSidebarProfileCache.KEY
    val original = requireNotNull(System.getProperty(key))
    val sentinel = "$key.test.sentinel"
    val properties = System.getProperties()
    val previousSentinel = properties.put(sentinel, "retained")
    try {
      val corruptions = listOf(
        JSONObject(original).put("schema", HyperOsSidebarProfileCache.SCHEMA + 1).toString(),
        JSONObject(original).put("source", "other APK").toString(),
        JSONObject(original).apply {
          val method = getJSONArray("methods").getJSONObject(0)
          method.put("m", method.getInt("m") xor Modifier.STATIC)
        }.toString(),
        JSONObject(original).apply {
          val field = getJSONArray("fields").getJSONObject(0)
          field.put("m", field.getInt("m") xor Modifier.STATIC)
        }.toString(),
        JSONObject(original).apply {
          val methods = getJSONArray("methods")
          (0 until methods.length()).map { methods.getJSONObject(it) }
            .single { it.getString("d") == getString("grid") }.put("c", JSONArray())
        }.toString(),
        JSONObject(original).apply { put("modelGetter", getString("packageGetter")) }.toString(),
        JSONObject(original).apply {
          getJSONArray("methods").getJSONObject(0).put("d", "invalid descriptor")
        }.toString(),
        "x".repeat(HyperOsSidebarProfileCache.MAX_BYTES + 1),
      )
      for (value in corruptions) {
        System.setProperty(key, value)
        assertNull(HyperOsSidebarProfileCache.restore(host, host.classLoader))
        assertFalse(properties.containsKey(key))
        assertEquals("retained", System.getProperty(sentinel))
      }
      properties[key] = 1
      assertNull(HyperOsSidebarProfileCache.restore(host, host.classLoader))
      assertFalse(properties.containsKey(key))
      System.setProperty(key, original)
      HyperOsSidebarProfileCache.invalidate()
      assertFalse(properties.containsKey(key))
      assertEquals("retained", System.getProperty(sentinel))
    } finally {
      System.setProperty(key, original)
      if (previousSentinel == null) properties.remove(sentinel)
      else properties[sentinel] = previousSentinel
    }
  }

  @Test fun sourceIdentityUsesCanonicalPathAndActualApkBytesWithoutVersionOrStatKeys() {
    val app = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File.createTempFile("sidebar-source-", ".apk", app.cacheDir)
    fun write(dex: String = "dexA", manifest: String = "manifestA", resource: String = "resA",
      reverse: Boolean = false, second: String = "second") {
      val entries = listOf("classes2.dex" to second, "AndroidManifest.xml" to manifest,
        "classes.dex" to dex, "res/test.txt" to resource)
      ZipOutputStream(file.outputStream()).use { zip ->
        for ((name, content) in if (reverse) entries.reversed() else entries) {
          zip.putNextEntry(ZipEntry(name).apply { time = 0 })
          zip.write(content.toByteArray(Charsets.UTF_8))
          zip.closeEntry()
        }
      }
    }
    try {
      write()
      val original = HyperOsSidebarProfileCache.sourceIdentity(file.path)
      assertTrue(JSONObject(original).getString("sha256").matches(Regex("[0-9a-f]{64}")))
      val originalLength = file.length()
      val originalTime = file.lastModified()
      assertEquals(original,
        HyperOsSidebarProfileCache.sourceIdentity(File(file.parentFile, "./${file.name}").path))
      write(dex = "dexB")
      assertEquals(originalLength, file.length())
      assertTrue(file.setLastModified(originalTime))
      assertEquals(originalTime, file.lastModified())
      assertNotEquals(original, HyperOsSidebarProfileCache.sourceIdentity(file.path))
      write(resource = "resB", reverse = true)
      assertNotEquals(original, HyperOsSidebarProfileCache.sourceIdentity(file.path))
      write(dex = "dexLonger")
      assertNotEquals(original, HyperOsSidebarProfileCache.sourceIdentity(file.path))
      write(second = "secondB")
      assertNotEquals(original, HyperOsSidebarProfileCache.sourceIdentity(file.path))
      write(manifest = "manifestB")
      assertNotEquals(original, HyperOsSidebarProfileCache.sourceIdentity(file.path))
    } finally { file.delete() }
  }

  @Test fun sourceIdentityRejectsMissingDex() {
    val app = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File.createTempFile("sidebar-invalid-", ".apk", app.cacheDir)
    try {
      ZipOutputStream(file.outputStream()).use { zip ->
        zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
        zip.write("unchanged-version".toByteArray())
        zip.closeEntry()
      }
      assertTrue(runCatching { HyperOsSidebarProfileCache.sourceIdentity(file.path) }.isFailure)
    } finally { file.delete() }
  }

  private class AppFixture {
    @JvmField var packageName: String? = "example.app"
    @JvmField var uid: Int = 10123
  }

  private class RailItemFixture {
    @JvmField var model: AppFixture? = null
    fun bind(holder: HolderFixture) = Unit
  }

  private open class HolderFixture(@JvmField val root: View)
  private class ImageHolderFixture(root: View, @JvmField val image: ImageView) : HolderFixture(root)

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
