package os.kei.hyper.home.iconpack

import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.data.SystemIconFallback

class HyperOsPrecustFallbackStoreTest {

  @Test
  fun discoversAndLoadsClassicAndBoundlessFromPrecustRoot() {
    val root = Files.createTempDirectory("precust-store-test").toFile()
    try {
      val metaDir = File(root, "meta/icons").apply { mkdirs() }
      val contentDir = File(root, "content/icons").apply { mkdirs() }

      val classicId = "5edd6a35-b729-4eac-a4c3-384aa6b5f891"
      val boundlessId = "99d719ef-cc46-4da2-82f9-13ee5a6a3099"
      File(metaDir, "$classicId.mrm").writeText(
        """{"localId":"$classicId","titles":{"en_US":"Classic","zh_CN":"经典","ja_JP":"クラシック"}}""",
      )
      File(metaDir, "$boundlessId.mrm").writeText(
        """{"localId":"$boundlessId","titles":{"en_US":"Limitless","zh_CN":"无界","ja_JP":"リミットレス"}}""",
      )

      val quietPng = fakeSquarePng(256, 0x11)
      val flatCameraPng = fakeSquarePng(192, 0x22)
      val flatSettingsPng = fakeSquarePng(192, 0x33)
      val boundlessCameraPng = fakeSquarePng(168, 0x44)
      val nonSquarePng = fakePng(120, 80)

      writeZip(
        File(contentDir, "$classicId.mrc"),
        mapOf(
          "transform_config.xml" to
            """<IconTransform><Config name="ConfigIconMask" value="M0 0H100V100H0Z" /></IconTransform>""".toByteArray(),
          "layer_animating_icons/com.android.camera/quiet/quietImage.png" to quietPng,
          "res/drawable-xxhdpi/com.android.camera.png" to flatCameraPng,
          "res/drawable-xxhdpi/com.android.settings.png" to flatSettingsPng,
          "res/drawable-xxhdpi/status_bar_toggle_wifi_on.png" to flatSettingsPng,
          "res/drawable-xxhdpi/com.bad.nonsquare.png" to nonSquarePng,
          "layer_animating_icons/com.miui.weather2/0/fancy/manifest.xml" to "<Icon/>".toByteArray(),
        ),
      )

      writeZip(
        File(contentDir, "$boundlessId.mrc"),
        mapOf(
          "res/drawable-xxhdpi/com.android.camera.png" to boundlessCameraPng,
          "res/drawable-xxhdpi/icon_pattern.png" to flatSettingsPng,
          "fancy_icons/com.xiaomi.calendar/den480/calendar_icon_1.png" to flatSettingsPng,
        ),
      )

      val store = HyperOsPrecustFallbackStore(listOf(root))
      assertTrue(store.isAvailable(SystemIconFallback.CLASSIC))
      assertTrue(store.isAvailable(SystemIconFallback.BOUNDLESS))
      assertFalse(store.isAvailable(SystemIconFallback.DEFAULT))

      val classic = store.load(SystemIconFallback.CLASSIC)
      assertNotNull(classic)
      assertEquals("M0 0H100V100H0Z", classic!!.maskPathData)
      // quietImage takes precedence over flat xxhdpi; flat xxhdpi supplements uncovered system apps.
      assertEquals(setOf("com.android.camera", "com.android.settings"), classic.icons.keys)
      assertArrayEquals(quietPng, classic.icons["com.android.camera"])
      assertArrayEquals(flatSettingsPng, classic.icons["com.android.settings"])

      val boundless = store.load(SystemIconFallback.BOUNDLESS)
      assertNotNull(boundless)
      assertNull(boundless!!.maskPathData)
      assertEquals(setOf("com.android.camera"), boundless.icons.keys)
      assertArrayEquals(boundlessCameraPng, boundless.icons["com.android.camera"])
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun rejectsPathTraversalOutsidePrecustRoot() {
    val outer = Files.createTempDirectory("precust-outer").toFile()
    try {
      val root = File(outer, "theme/.data").apply { mkdirs() }
      val metaDir = File(root, "meta/icons").apply { mkdirs() }
      val escaped = File(outer, "escaped.mrc")
      writeZip(escaped, mapOf("res/drawable-xxhdpi/com.android.camera.png" to fakeSquarePng(168, 0x55)))
      File(metaDir, "bad.mrm").writeText(
        """{"localId":"../../escaped","contentPath":"${escaped.absolutePath}","titles":{"en_US":"Limitless"}}""",
      )
      val store = HyperOsPrecustFallbackStore(listOf(root))
      assertFalse(store.isAvailable(SystemIconFallback.BOUNDLESS))
      assertNull(store.load(SystemIconFallback.BOUNDLESS))
    } finally {
      outer.deleteRecursively()
    }
  }

  private fun writeZip(target: File, entries: Map<String, ByteArray>) {
    ZipOutputStream(target.outputStream()).use { zip ->
      entries.forEach { (name, bytes) ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
      }
    }
  }

  private fun fakeSquarePng(size: Int, marker: Int): ByteArray = fakePng(size, size, marker)

  private fun fakePng(width: Int, height: Int, marker: Int = 0): ByteArray {
    val bytes = ByteArray(32)
    val sig = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
    System.arraycopy(sig, 0, bytes, 0, 8)
    bytes[12] = 'I'.code.toByte()
    bytes[13] = 'H'.code.toByte()
    bytes[14] = 'D'.code.toByte()
    bytes[15] = 'R'.code.toByte()
    val header = ByteBuffer.wrap(bytes, 16, 8)
    header.putInt(width)
    header.putInt(height)
    bytes[31] = marker.toByte()
    return bytes
  }
}
