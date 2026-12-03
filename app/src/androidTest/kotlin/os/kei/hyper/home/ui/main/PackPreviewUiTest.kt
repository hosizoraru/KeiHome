package os.kei.hyper.home.ui.main

import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Process
import android.os.UserManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import os.kei.hyper.home.R
import os.kei.hyper.home.data.IconCapabilityStatus
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.data.IconPreviewRepository
import os.kei.hyper.home.data.InstalledIconCapability
import os.kei.hyper.home.data.PackageRefreshTarget
import os.kei.hyper.home.data.PreservedIcons
import os.kei.hyper.home.iconpack.*
import os.kei.hyper.home.ui.components.IconPreviewArtworkFrame
import os.kei.hyper.home.ui.theme.KeiHomeTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(AndroidJUnit4::class)
class PackPreviewUiTest {
  @get:Rule(order = 0) val foregroundHost = ForegroundComposeHostRule()
  @get:Rule(order = 1) val rule = createComposeRule()
  private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

  @Test fun importSharesPreviewRowAndPairsFitAtNormalAndLargeText() = cardGeometry(false)
  @Test fun applyAndUpdateRemainUsableInTheSamePreviewRow() = cardGeometry(true)

  private fun cardGeometry(imported: Boolean) {
    val scale = mutableFloatStateOf(1f)
    val entries = List(6) { IconPackEntry("sample.$it", light = IconPackArtwork.Archive(emptyList())) }
    val pack = IconPackDescriptor("preview.geometry", "Preview", IconPackFormat.INSTALLED_APK,
      IconPackSource.Installed("preview.geometry", 1, 0), entries)
    val repository = IconPackPreviewRepository(context)
    var imports = 0
    rule.setContent { KeiHomeTheme {
      val density = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(density.density, scale.floatValue)) {
        Box(Modifier.width(320.dp)) {
          IconPackCard(IconPackCardData(pack, 6, entries), repository, IconPackAppearance.SYSTEM,
            nativeId = if (imported) "native" else null, current = false, importing = false,
            enabled = true, result = null, onImport = { imports++ }, onRecheck = {})
        }
      }
    } }
    for (size in listOf(1f, 1.6f, 2f)) {
      rule.runOnIdle { scale.floatValue = size }
      val strip = rule.onNodeWithTag("pack.preview.strip").fetchSemanticsNode().boundsInRoot
      val actions = rule.onNodeWithTag("pack.actions").fetchSemanticsNode().boundsInRoot
      assertTrue("Actions belong beside the preview strip", strip.right < actions.left)
      assertEquals(strip.center.y, actions.center.y, 1f)
      val pairs = rule.onAllNodesWithTag("pack.preview.pair").fetchSemanticsNodes()
      assertTrue("Keep representative pairs on a narrow window", pairs.size >= 2)
      for (pair in pairs) {
        assertTrue(pair.boundsInRoot.left >= strip.left - 1)
        assertTrue(pair.boundsInRoot.right <= strip.right + 1)
      }
      val label = context.getString(if (imported) R.string.pack_action_update_short else R.string.pack_action_import_short)
      rule.onNodeWithText(label).assertIsDisplayed().assertIsEnabled().performClick()
      if (imported) rule.onNodeWithText(context.getString(R.string.pack_action_apply_short))
        .assertIsDisplayed().assertIsEnabled()
    }
    rule.runOnIdle { assertEquals(3, imports) }
  }

  @Test fun opaqueArtworkHasNoAddedInsetsBackplateOrCornerClip() = inspectFrame(false)
  @Test fun maskedArtworkKeepsTransparentCornersInTheLargePreview() = inspectFrame(true)

  private fun inspectFrame(masked: Boolean) {
    val raw = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
      eraseColor(android.graphics.Color.MAGENTA)
    }
    val bitmap = if (masked) IconMaskPolicy.clip(raw, NativeAdaptiveIconMask.fromPathData("test.circle",
      "M50 0 A50 50 0 1 1 50 100 A50 50 0 1 1 50 0 Z")) else raw
    rule.setContent { KeiHomeTheme {
      Box(Modifier.size(96.dp).background(Color.Green).testTag("frame.canvas")) {
        IconPreviewArtworkFrame(Modifier.testTag("frame")) {
          Image(bitmap.asImageBitmap(), null, Modifier.size(96.dp).testTag("frame.image"))
        }
      }
    } }
    assertEquals(rule.onNodeWithTag("frame.image").fetchSemanticsNode().boundsInRoot,
      rule.onNodeWithTag("frame").fetchSemanticsNode().boundsInRoot)
    val pixels = rule.onNodeWithTag("frame.canvas").captureToImage().toPixelMap()
    assertEquals(Color.Magenta.toArgb(), pixels[pixels.width / 2, pixels.height / 2].toArgb())
    assertEquals((if (masked) Color.Green else Color.Magenta).toArgb(), pixels[1, 1].toArgb())
  }

  @Test fun mountedStyleThumbnailReloadsWhenRepositoryRevisionChanges() {
    val color = AtomicInteger(android.graphics.Color.MAGENTA)
    val reads = AtomicInteger()
    val builtin = BuiltinIconPack("revision.preview", "Revision preview", setOf("probe.png")) { _, _, check ->
      check()
      reads.incrementAndGet()
      val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply { eraseColor(color.get()) }
      try {
        ByteArrayOutputStream().use { out ->
          bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
          out.toByteArray()
        }
      } finally { bitmap.recycle() }
    }
    val artwork = IconPackArtwork.Archive(
      listOf(IconArchiveVariant("probe.png", IconResourceQualifiers("drawable", densityDpi = 0))))
    val entry = IconPackEntry("probe", light = artwork, dark = artwork)
    val pack = IconPackDescriptor("revision.preview", "Revision preview", IconPackFormat.MIUI_ICONS,
      IconPackSource.Builtin(builtin), listOf(entry))
    val repository = IconPackPreviewRepository(context)
    rule.setContent { KeiHomeTheme {
      Box(Modifier.size(48.dp).testTag("thumbnail")) {
        PackStyleThumbnail(pack, entry, repository, IconPackAppearance.SYSTEM)
      }
    } }
    fun centerColor(): Int {
      val pixels = rule.onNodeWithTag("thumbnail").captureToImage().toPixelMap()
      return pixels[pixels.width / 2, pixels.height / 2].toArgb()
    }
    rule.waitUntil(10_000) { reads.get() > 0 && centerColor() == Color.Magenta.toArgb() }
    val before = reads.get()
    color.set(android.graphics.Color.CYAN)
    rule.runOnIdle { repository.clear() }
    rule.waitUntil(10_000) { reads.get() > before && centerColor() == Color.Cyan.toArgb() }
  }

  @Test fun usesPublishedArtworkDespitePendingMaskAndPreservedPackage() {
    MaskPreviewPolicyFixture().use { fixture ->
      val pending = runBlocking(Dispatchers.IO) { IconMaskPolicy.snapshot(fixture.context) }
      assertEquals(NativeIconMaskImport.canonicalPath(MaskPreviewPolicyFixture.SQUARE),
        pending.custom?.pathData)
      val fallbackLoads = AtomicInteger()
      val repository = CurrentIconPreviewRepository(fixture.context, { _, _ ->
        fallbackLoads.incrementAndGet()
        IconPackPreviews()
      })
      val visible = mutableStateOf(true)
      try {
        rule.setContent {
          MiuixTheme {
            if (visible.value) AppliedPackThumbnail(fixture.source(), fixture.entry, repository,
              fixture.theme(), 0, Modifier.background(Color.White).testTag("applied"))
          }
        }
        awaitColor(Color.Blue)
        assertPixels(Color.Blue, Color.White)
        assertEquals("Published static artwork must bypass prospective rendering", 0, fallbackLoads.get())
        fixture.writePending(MaskPreviewPolicyFixture.CIRCLE)
        repository.clear()
        rule.runOnIdle { visible.value = false }
        rule.runOnIdle { visible.value = true }
        awaitColor(Color.Blue)
        assertPixels(Color.Blue, Color.White)
      } finally {
        rule.runOnIdle { visible.value = false }
        rule.waitForIdle()
      }
    }
  }

  @Test fun reloadsForGenerationThemeAndConfigurationAndHidesMismatchedSnapshot() {
    MaskPreviewPolicyFixture().use { fixture ->
      val repository = CurrentIconPreviewRepository(fixture.context, { _, _ -> IconPackPreviews() })
      val source = mutableStateOf(fixture.source())
      val theme = mutableStateOf(fixture.theme())
      val generation = mutableStateOf(0)
      val night = mutableStateOf(false)
      val visible = mutableStateOf(true)
      try {
        rule.setContent {
          val configuration = Configuration(LocalConfiguration.current).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
              if (night.value) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
          }
          CompositionLocalProvider(LocalConfiguration provides configuration) {
            MiuixTheme {
              if (visible.value) AppliedPackThumbnail(source.value, fixture.entry, repository,
                theme.value, generation.value, Modifier.background(Color.White).testTag("applied"))
            }
          }
        }
        awaitColor(Color.Blue)
        fixture.writePublished(MaskPreviewPolicyFixture.SQUARE, android.graphics.Color.RED)
        repository.clear()
        rule.runOnIdle { generation.value++ }
        awaitColor(Color.Red)
        assertPixels(Color.Red, Color.Red)

        rule.runOnIdle { theme.value = fixture.theme("replacement") }
        awaitColor(Color.White)
        assertPixels(Color.White, Color.White)
        rule.runOnIdle { source.value = fixture.source("replacement") }
        awaitColor(Color.Red)

        fixture.writePublished(MaskPreviewPolicyFixture.CIRCLE, android.graphics.Color.GREEN)
        repository.clear()
        rule.runOnIdle { night.value = true }
        awaitColor(Color.Green)
        assertPixels(Color.Green, Color.White)
      } finally {
        rule.runOnIdle { visible.value = false }
        rule.waitForIdle()
      }
    }
  }

  private fun awaitColor(expected: Color) {
    rule.waitUntil(timeoutMillis = 10_000) {
      val pixels = rule.onNodeWithTag("applied").captureToImage().toPixelMap()
      pixels[pixels.width / 2, pixels.height / 2] == expected
    }
  }

  private fun assertPixels(center: Color, corner: Color) {
    val pixels = rule.onNodeWithTag("applied").captureToImage().toPixelMap()
    assertTrue(pixels.width > 0 && pixels.height > 0)
    assertEquals(center, pixels[pixels.width / 2, pixels.height / 2])
    assertEquals(corner, pixels[pixels.width / 10, pixels.height / 10])
  }

  @Test fun colorAndMonetFallbackUseTheSamePublishedShape() {
    val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLUE) }
    val visible = androidx.compose.runtime.mutableStateOf(true)
    val shape = "M50,0 L100,50 L50,100 L0,50 Z"
    try {
      rule.setContent {
        MiuixTheme {
          if (visible.value) androidx.compose.foundation.layout.Row {
            Box(Modifier.background(Color.White)) {
              PreviewIcon(bitmap, null, null, Modifier.size(64.dp).testTag("color"), maskPathData = shape)
            }
            Box(Modifier.background(Color.White)) {
              PreviewIcon(bitmap, android.graphics.Color.BLUE, android.graphics.Color.GRAY,
                Modifier.size(64.dp).testTag("monet"), maskPathData = shape)
            }
          }
        }
      }
      for (tag in listOf("color", "monet")) {
        val pixels = rule.onNodeWithTag(tag).captureToImage().toPixelMap()
        assertEquals(Color.White, pixels[0, 0])
        assertEquals(Color.Blue, pixels[pixels.width / 2, pixels.height / 2])
      }
    } finally {
      rule.runOnIdle { visible.value = false }
      rule.waitForIdle()
      bitmap.recycle()
    }
  }

  @Test fun preservedSampleStillShowsOriginalOs4AndCustomPackMasks() {
    MaskPreviewPolicyFixture().use { fixture ->
      fixture.writePublished(MaskPreviewPolicyFixture.SQUARE, android.graphics.Color.BLUE)
      val component = requireNotNull(fixture.entry.component)
      assertTrue(component.packageName in PreservedIcons.snapshot(fixture.context))
      val path = MaskPreviewPolicyFixture.CIRCLE
      val digest = MessageDigest.getInstance("SHA-256").digest(path.toByteArray())
        .joinToString("") { "%02x".format(it) }
      val policies = listOf(
        IconMaskPolicy(false),
        IconMaskPolicy.hyperOs4Preview(),
        IconMaskPolicy(true, CustomIconMask(path, "Circle", digest)),
      )
      val repository = IconPackPreviewRepository(fixture.context)
      val visible = mutableStateOf(true)
      try {
        rule.setContent {
          MiuixTheme {
            if (visible.value) Row {
              policies.forEachIndexed { index, policy ->
                MaskComparisonIcon(fixture.pack, fixture.entry, repository, policy,
                  false, "Comparison $index", 0, Modifier.testTag("comparison-$index"))
              }
            }
          }
        }
        rule.waitUntil(timeoutMillis = 10_000) {
          policies.indices.all { index ->
            val pixels = rule.onNodeWithTag("comparison-$index").captureToImage().toPixelMap()
            pixels[pixels.width / 2, pixels.height / 2] == Color.Red
          }
        }
        val stage = Color(0xfff0f1f4)
        assertSample(0, 0.08f, Color.Red)
        assertSample(1, 0.08f, stage)
        assertSample(1, 0.14f, Color.Red)
        assertSample(2, 0.14f, stage)
        // Comparison must not change the saved preservation selection or the normal renderer.
        assertTrue(component.packageName in PreservedIcons.snapshot(fixture.context))
        runBlocking(Dispatchers.IO) {
          val ordinary = repository.load(fixture.pack, fixture.entry, maskPolicy = policies[0])
          val expected = requireNotNull(OriginalAppIcons.render(fixture.context,
            component, 128, false))
          try { assertTrue(requireNotNull(ordinary.light).sameAs(expected)) }
          finally { expected.recycle() }
        }
      } finally {
        rule.runOnIdle { visible.value = false }
        rule.waitForIdle()
      }
    }
  }

  private fun assertSample(index: Int, fraction: Float, expected: Color) {
    val pixels = rule.onNodeWithTag("comparison-$index").captureToImage().toPixelMap()
    assertEquals(expected, pixels[(pixels.width * fraction).toInt(), (pixels.height * fraction).toInt()])
  }

  private fun app() = InstalledIconCapability(
    label = "KeiHome", packageName = context.packageName,
    userId = context.getSystemService(UserManager::class.java)!!
      .getSerialNumberForUser(Process.myUserHandle()),
    personalProfile = true, nightMode = IconCapabilityStatus.UNKNOWN,
    monochrome = IconCapabilityStatus.UNKNOWN,
  )

  @Test fun originalInvalidationPreservesOtherPackagesAndProfiles() = runBlocking {
    val app = app()
    val repository = IconPreviewRepository(context)
    try {
      val before = repository.load(app, 64)
      repository.invalidatePackages(setOf(PackageRefreshTarget("example.unrelated")))
      assertSame(before, repository.load(app, 64))
      repository.invalidatePackages(setOf(PackageRefreshTarget(app.packageName, app.userId + 1)))
      assertSame(before, repository.load(app, 64))
      repository.invalidatePackages(setOf(PackageRefreshTarget(app.packageName, app.userId)))
      assertNotSame(before, repository.load(app, 64))
      assertFalse(before.light!!.isRecycled)
    } finally { repository.clear() }
  }

  @Test fun currentFallbackInvalidatesOnlyItsOwningPackage() = runBlocking {
    val app = app()
    val originals = IconPreviewRepository(context)
    val repository = CurrentIconPreviewRepository(context, { _, _ -> IconPackPreviews() })
    val archive = File.createTempFile("package-preview-", ".zip", context.cacheDir)
    try {
      ZipOutputStream(archive.outputStream()).use { zip ->
        zip.putNextEntry(ZipEntry(NativeIconShapeConfig.PATH))
        zip.write(NativeIconShapeConfig.complete(null, NativeAdaptiveIconMask.HYPER_OS4_PATH_DATA)!!)
        zip.closeEntry()
      }
      val record = StoredIconPack("probe", "probe", 0, IconPackFormat.MIUI_ICONS,
        archive, archive, archive.length(), null)
      val pack = IconPackDescriptor("probe", "probe", IconPackFormat.MIUI_ICONS,
        IconPackSource.Imported(record), emptyList())
      val source = IconBrowserSource("probe", pack, emptyMap(), emptySet(), emptySet())
      val before = repository.loadOriginal(source, app, originals)
      repository.invalidatePackages(setOf(PackageRefreshTarget("example.unrelated")))
      assertSame(before, repository.loadOriginal(source, app, originals))
      repository.invalidatePackages(setOf(PackageRefreshTarget(app.packageName, app.userId + 1)))
      assertSame(before, repository.loadOriginal(source, app, originals))
      // Keep the underlying original bitmap so this specifically exercises the current cache's owner.
      repository.invalidatePackages(setOf(PackageRefreshTarget(app.packageName)))
      assertNotSame(before, repository.loadOriginal(source, app, originals))
      assertFalse(before.light!!.isRecycled)
    } finally {
      repository.clear()
      originals.clear()
      archive.delete()
    }
  }
}
