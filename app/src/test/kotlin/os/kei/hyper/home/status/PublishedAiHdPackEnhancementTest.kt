package os.kei.hyper.home.status

import java.nio.ByteBuffer
import java.nio.ByteOrder
import os.kei.hyper.home.iconpack.NativeDayNightIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PublishedAiHdPackEnhancementTest {

  private fun fakeSquarePng(size: Int): ByteArray =
    ByteBuffer.allocate(33).order(ByteOrder.BIG_ENDIAN).apply {
      putInt(0x89504e47.toInt())
      putInt(0x0d0a1a0a)
      putInt(13)
      putInt(0x49484452)
      putInt(size)
      putInt(size)
    }.array()

  @Test
  fun planCandidates_selectsLowResFlatIconsAndSkipsProtectedFormats() {
    val lowRes144 = fakeSquarePng(144)
    val lowRes192 = fakeSquarePng(192)
    val hd268 = fakeSquarePng(268)

    val entries = linkedMapOf(
      // 1. Eligible flat day-only low-res PNG (144px)
      "res/drawable-xxhdpi/com.example.flat.png" to lowRes144,
      // 2. Eligible day+night low-res PNG (192px) with KeiHome NativeDayNightIcon manifest
      "res/drawable-xxhdpi/com.example.daynight.png" to lowRes192,
      "nightmode/res/drawable-xxhdpi/com.example.daynight.png" to lowRes192,
      "fancy_icons/com.example.daynight/manifest.xml" to NativeDayNightIcon.manifest(192, compact = false),
      // 3. Skip: already HD (>192px)
      "res/drawable-xxhdpi/com.example.alreadyhd.png" to hd268,
      // 4. Skip: layered icon directory
      "res/drawable-xxhdpi/com.example.layered.png" to lowRes144,
      "res/drawable-xxhdpi/com.example.layered/0.png" to lowRes144,
      // 5. Skip: layer_animating_icons
      "res/drawable-xxhdpi/com.example.anim.png" to lowRes144,
      "layer_animating_icons/com.example.anim/1/layer.png" to lowRes144,
      // 6. Skip: live dynamic OEM icon
      "res/drawable-xxhdpi/com.android.calendar.png" to lowRes144,
      // 7. Skip: authored third-party fancy_icons MAML
      "res/drawable-xxhdpi/com.example.custommaml.png" to lowRes144,
      "fancy_icons/com.example.custommaml/manifest.xml" to "<Icon version=\"1\"><Var name=\"custom\"/></Icon>".toByteArray(),
      // 8. Skip: excluded (e.g. custom user icon)
      "res/drawable-xxhdpi/com.example.excluded.png" to lowRes144,
      // 9. Skip: mismatched day/night dimensions
      "res/drawable-xxhdpi/com.example.mismatch.png" to lowRes144,
      "nightmode/res/drawable-xxhdpi/com.example.mismatch.png" to lowRes192,
      // 10. Skip: not installed
      "res/drawable-xxhdpi/com.example.uninstalled.png" to lowRes144,
    )

    val installed = setOf(
      "com.example.flat",
      "com.example.daynight",
      "com.example.alreadyhd",
      "com.example.layered",
      "com.example.anim",
      "com.android.calendar",
      "com.example.custommaml",
      "com.example.excluded",
      "com.example.mismatch",
    )

    val candidates = PublishedAiHdPackEnhancement.planCandidates(
      allPaths = entries.keys,
      installedTargetNames = installed,
      excludedNames = setOf("com.example.excluded"),
      read = { path, _ -> entries[path] },
    ).associateBy { it.nativeName }

    assertEquals(setOf("com.example.flat", "com.example.daynight"), candidates.keys)

    val flat = candidates.getValue("com.example.flat")
    assertEquals(144, flat.sourceSize)
    assertNull(flat.nightPath)
    assertFalse(flat.hasFancyManifest)

    val dayNight = candidates.getValue("com.example.daynight")
    assertEquals(192, dayNight.sourceSize)
    assertEquals("nightmode/res/drawable-xxhdpi/com.example.daynight.png", dayNight.nightPath)
    assertTrue(dayNight.hasFancyManifest)
    assertEquals(false, dayNight.fancyCompact)
  }

  @Test
  fun protocolValidation_enforcesTokenAndSenderRules() {
    assertTrue(AiHdIconProtocol.validToken("abcdef0123456789ABCDEF0123456789"))
    assertFalse(AiHdIconProtocol.validToken("short"))
    assertFalse(AiHdIconProtocol.validToken("../escape-path-attempt"))
    assertFalse(AiHdIconProtocol.validToken("invalid chars with spaces!"))

    assertTrue(AiHdIconProtocol.validBroadcast(AiHdIconProtocol.OP_QUERY_STATUS, 1_000L + 3_000L, 1_000L))
    assertTrue(AiHdIconProtocol.validBroadcast(AiHdIconProtocol.OP_RESET_FEATURE_CACHE, 1_000L + AiHdIconProtocol.BROADCAST_DEADLINE_MS, 1_000L))
    assertTrue(AiHdIconProtocol.validBroadcast(AiHdIconProtocol.OP_QUERY_EXCLUSIONS, 1_000L + AiHdIconProtocol.BROADCAST_DEADLINE_MS, 1_000L))
    assertFalse(AiHdIconProtocol.validBroadcast(0, 4_000L, 1_000L))
    assertFalse(AiHdIconProtocol.validBroadcast(99, 4_000L, 1_000L))
    assertFalse(AiHdIconProtocol.validBroadcast(AiHdIconProtocol.OP_GENERATE_APPS, 1_000L, 1_000L))
    assertFalse(AiHdIconProtocol.validBroadcast(AiHdIconProtocol.OP_GENERATE_APPS, 1_000L + AiHdIconProtocol.BROADCAST_DEADLINE_MS + 1L, 1_000L))
  }
}
