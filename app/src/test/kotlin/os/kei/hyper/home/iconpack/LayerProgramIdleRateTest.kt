package os.kei.hyper.home.iconpack

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import os.kei.hyper.home.xposed.LocalNativeIconValidator

class LayerProgramIdleRateTest {
  @get:Rule val temporary = TemporaryFolder()

  private data class Element(val tag: String, val attrs: Map<String, String>, val depth: Int)

  private val lifecycle = """
    <ExternalCommands>
      <!-- jump to the end state -->
      <Trigger action="init,present,back_home_cancel">
        <FolmeCommand target="wj" states="'state_end'" command="setTo" config="'state_config'"/>
      </Trigger>
      <Trigger action="back_home_start">
        <FolmeCommand target="wj" states="'state_init'" command="setTo" config="'state_config'"/>
      </Trigger>
      <Trigger action="back_home_finish">
        <FolmeCommand target="wj" states="'state_init','state_end'" command="fromTo" config="'state_config'"/>
      </Trigger>
    </ExternalCommands>
  """.trimIndent()

  private fun folme(rate: String = "120", ease: String = "-2,0.6,0.75", root: String = "Icon",
    extraRoot: String = "", body: String = lifecycle, view: String = defaultView) = """<?xml version="1.0" encoding="utf-8"?>
<$root version="1" frameRate="$rate" width="324" height="324" screenWidth="1080" resDensity="480"$extraRoot>
$body
<Var name="lr" expression="ifelse(#ratio}0,1,-1)"/>
<FolmeState name="state_init" rotation="-10-#lr*30" x="169+#lr*13"/>
<FolmeState name="state_end" rotation="0" x="169"/>
<FolmeConfig name="state_config" property="rotation,x" ease="$ease" fromSpeed="0"/>
$view
</$root>
""".toByteArray()

  private val defaultView = """
    <Group>
      <Image src="p1.png"/>
      <Image src="p2.png" name="wj" x="169" y="227" folmeMode="true" pivotX="13.5" pivotY="0"/>
    </Group>
  """.trimIndent()

  private fun keyframes(rate: String = "60") = """
    <Icon version="1" frameRate="$rate" width="512" height="512" screenWidth="1080" resDensity="480">
      <ExternalCommands>
        <Trigger action="init,present,back_home_cancel">
          <AnimationCommand target="p1" command="play(1600,1600)"/>
          <FolmeCommand target="fg" states="'state_end'" command="setTo" config="'state_config'"/>
        </Trigger>
        <Trigger action="back_home_start">
          <AnimationCommand target="p1" command="play(0,0)"/>
        </Trigger>
        <Trigger action="back_home_finish">
          <AnimationCommand target="p1" command="play(0,1600)"/>
          <FolmeCommand target="fg" states="'state_init','state_end'" command="fromTo" config="'state_config'"/>
        </Trigger>
      </ExternalCommands>
      <FolmeState name="state_init" y="-150"/>
      <FolmeState name="state_end" y="0"/>
      <FolmeConfig name="state_config" property="y" ease="-2,0.6,0.4" fromSpeed="0"/>
      <Group name="fg">
        <Image name="p1" src="p1.png" x="0" y="0">
          <PositionAnimation><Item x="0" y="20" time="0"/><Item x="0" y="0" time="250"/></PositionAnimation>
          <AlphaAnimation><Item value="0" time="0"/><Item value="255" time="250"/></AlphaAnimation>
        </Image>
      </Group>
    </Icon>
  """.trimIndent().toByteArray()

  @Test fun keepsTheSourceRateOnlyForTheBackHomeAnimation() {
    val elements = elements(normalized(folme()))
    assertEquals("0", elements.first().attrs["frameRate"])
    val finish = LayerProgramIdleRate.springSettleMs(0.6, 0.75) + LayerProgramIdleRate.SETTLE_MARGIN_MS
    assertEquals(mapOf(
      "init,present,back_home_cancel" to listOf(rate("0")),
      "back_home_start" to listOf(rate("120")),
      "back_home_finish" to listOf(rate("120"), rate("0", "$finish")),
      "pause" to listOf(rate("0")),
    ), rateCommandsByTrigger(elements))
  }

  @Test fun resumeTriggersKeepTheirCommandsWithoutLoweringTheRate() {
    val finish = LayerProgramIdleRate.springSettleMs(0.6, 0.75) + LayerProgramIdleRate.SETTLE_MARGIN_MS
    for (action in listOf("resume", "init,resume")) {
      val source = folme(body = lifecycle.replace("action=\"init,present,back_home_cancel\"", "action=\"$action\""))
      val output = normalized(source)
      val rewritten = elements(output)
      assertEquals("0", rewritten.first().attrs["frameRate"])
      assertEquals(elements(source).filter { it.tag == "FolmeCommand" }, rewritten.filter { it.tag == "FolmeCommand" })
      assertEquals(action, mapOf(
        action to emptyList(),
        "back_home_start" to listOf(rate("120")),
        "back_home_finish" to listOf(rate("120"), rate("0", "$finish")),
        "pause" to listOf(rate("0")),
      ), rateCommandsByTrigger(rewritten))
      LocalNativeIconValidator.validate(archive(output))
    }
  }

  @Test fun anAuthoredPauseTriggerLowersTheRateWithoutASecondPauseTrigger() {
    val pause = "<Trigger action=\"pause\"><FolmeCommand target=\"wj\" states=\"'state_end'\" " +
      "command=\"setTo\" config=\"'state_config'\"/></Trigger>\n</ExternalCommands>"
    val elements = elements(normalized(folme(body = lifecycle.replace("</ExternalCommands>", pause))))
    assertEquals(1, elements.count { it.tag == "Trigger" && it.attrs["action"] == "pause" })
    assertEquals(listOf(rate("0")), rateCommandsByTrigger(elements)["pause"])
  }

  /** Dark-icon dimming adds a timer/appearance updater and a night source selector. */
  private fun dimmed() = folme(extraRoot = " useVariableUpdater=\"DateTime.Minute,DarkMode\"",
    view = defaultView.replace("folmeMode=\"true\"",
      "folmeMode=\"true\" srcExp=\"ifelse(#__darkmode,'keihome_night/p2.png','p2.png')\""))

  @Test fun dimmedProgramsKeepTheirUpdatersAndNightSelector() {
    val after = elements(normalized(dimmed()))
    assertEquals("DateTime.Minute,DarkMode", after.first().attrs["useVariableUpdater"])
    assertEquals("ifelse(#__darkmode,'keihome_night/p2.png','p2.png')",
      after.single { it.attrs["name"] == "wj" }.attrs["srcExp"])
  }

  @Test fun keyframePlaybackAndSpringsShareTheFinishWindow() {
    val window = maxOf(1600, LayerProgramIdleRate.springSettleMs(0.6, 0.4)) + LayerProgramIdleRate.SETTLE_MARGIN_MS
    assertEquals(listOf(rate("60"), rate("0", "$window")),
      rateCommandsByTrigger(elements(normalized(keyframes())))["back_home_finish"])
  }

  @Test fun keepsEveryAuthoredElementAttributeAndCanvasRoot() {
    val source = folme(root = "bg")
    val before = elements(source)
    val after = elements(normalized(source))
    assertEquals("bg", after.first().tag)
    assertEquals(before.first().attrs.keys.toList(), after.first().attrs.keys.toList())
    assertEquals(before.first().attrs - "frameRate", after.first().attrs - "frameRate")
    val authored = after.drop(1).filterNot {
      it.tag == "FrameRateCommand" || (it.tag == "Trigger" && it.attrs["action"] == "pause")
    }
    assertEquals(before.drop(1).map { it.tag to it.attrs }, authored.map { it.tag to it.attrs })
  }

  @Test fun escapesAttributeValuesThatXmlReservesOnOutput() {
    val view = """<Group><Image src="p1.png"/><Image name="wj" src="p2.png" x="1&lt;2" y="3&amp;4" alpha="&quot;"/></Group>"""
    val before = elements(folme(view = view))
    val after = elements(normalized(folme(view = view)))
    val image = { list: List<Element> -> list.single { it.attrs["name"] == "wj" }.attrs }
    assertEquals(image(before), image(after))
  }

  @Test fun normalizedProgramsRemainAdmittedByLocalLayerValidation() {
    for (source in listOf(folme(), folme(root = "fg"), keyframes(), folme(rate = "60", ease = "-2,0.4,1"), dimmed())) {
      LocalNativeIconValidator.validate(archive(source))
      LocalNativeIconValidator.validate(archive(normalized(source)))
    }
  }

  @Test fun normalizationIsIdempotent() {
    for (source in listOf(folme(), keyframes())) {
      assertNull(LayerProgramIdleRate.normalize(normalized(source)))
    }
  }

  @Test fun leavesProgramsWithoutBoundedTriggerMotionUnchanged() {
    val rejected = listOf(
      "zero root rate" to folme(rate = "0"),
      "noncanonical rate" to folme(rate = "060"),
      "rate above the display" to folme(rate = "121"),
      "computed rate" to folme(rate = "#second"),
      "time expression on the root" to String(folme()).replace("width=\"324\"", "width=\"324+#second\"").toByteArray(),
      "missing rate" to String(folme()).replace(" frameRate=\"120\"", "").toByteArray(),
      "unknown updater" to folme(extraRoot = " useVariableUpdater=\"Battery\""),
      "partly unknown updater" to folme(extraRoot = " useVariableUpdater=\"DateTime.Minute,Battery\""),
      "duration ease" to folme(ease = "6,500"),
      "unbounded spring" to folme(ease = "-2,0,1"),
      "overflowing tiny-damping spring" to folme(ease = "-2,1e-9,1"),
      "over-budget spring" to folme(ease = "-2,0.01,1"),
      "long spring" to folme(ease = "-2,0.5,11"),
      "spring with extra values" to folme(ease = "-2,0.6,0.75,1"),
      "authored rate command" to folme(body = lifecycle.replace("</Trigger>\n  <Trigger action=\"back_home_start\">",
        "<FrameRateCommand rate=\"0\"/></Trigger>\n  <Trigger action=\"back_home_start\">")),
      "Folme callback" to String(folme()).replace("fromSpeed=\"0\"", "fromSpeed=\"0\" onComplete=\"done\"").toByteArray(),
      "delayed Folme config" to String(folme()).replace("fromSpeed=\"0\"", "fromSpeed=\"0\" delay=\"500\"").toByteArray(),
      "unknown Folme config attribute" to String(folme()).replace("fromSpeed=\"0\"",
        "fromSpeed=\"0\" unknown=\"1\"").toByteArray(),
      "duplicate Folme config name" to folme(view =
        """<FolmeConfig name="state_config" property="rotation,x" ease="-2,0.6,0.4" fromSpeed="0"/>""" + "\n" + defaultView),
      "animation without config" to folme(body = lifecycle.replace(
        "command=\"fromTo\" config=\"'state_config'\"", "command=\"fromTo\"")),
      "unknown config" to folme(body = lifecycle.replace(
        "command=\"fromTo\" config=\"'state_config'\"", "command=\"fromTo\" config=\"'missing'\"")),
      "time expression" to folme(view = defaultView.replace("x=\"169\"", "x=\"#second\"")),
      "system time variable" to folme(view = defaultView.replace("y=\"227\"", "y=\"#time_sys%2\"")),
      "text element" to folme(view = defaultView.replace("</Group>",
        "<Text name=\"t\" textExp=\"formatDate('E',#time_sys)\" size=\"10\"/></Group>")),
      "lottie element" to folme(view = defaultView.replace("</Group>", "<Lottie name=\"l\" src=\"a.json\"/></Group>")),
      "threshold trigger" to folme(view = defaultView + "<Var expression=\"#__darkmode\" threshold=\"1\">" +
        "<Trigger><FolmeCommand target=\"wj\" states=\"'state_end'\" command=\"to\" config=\"'state_config'\"/>" +
        "</Trigger></Var>"),
      "command outside a trigger" to folme(view = defaultView.replace("</Group>",
        "<FolmeCommand target=\"wj\" states=\"'state_end'\" command=\"to\" config=\"'state_config'\"/></Group>")),
      "unknown lifecycle action" to folme(body = lifecycle.replace("back_home_start", "screen_on")),
      "empty trigger" to folme(body = lifecycle.replace(
        "<Trigger action=\"back_home_start\">\n    <FolmeCommand target=\"wj\" states=\"'state_init'\" " +
          "command=\"setTo\" config=\"'state_config'\"/>\n  </Trigger>", "<Trigger action=\"back_home_start\"/>")),
      "only instant triggers" to folme(body = lifecycle.replace("command=\"fromTo\"", "command=\"setTo\"")),
      "motion outside the finish trigger" to folme(body = lifecycle.replace(
        "action=\"back_home_finish\"", "action=\"present\"")),
      "uncommanded keyframes" to String(keyframes()).replace(
        "<AnimationCommand target=\"p1\" command=\"play(1600,1600)\"/>", "").toByteArray(),
      "reversed keyframe range" to String(keyframes()).replace("play(0,1600)", "play(1600,0)").toByteArray(),
      "over-budget keyframe range" to String(keyframes()).replace("play(0,1600)", "play(0,60000)").toByteArray(),
      "nonliteral keyframe range" to String(keyframes()).replace("play(0,1600)", "play(0,#end)").toByteArray(),
      "transition sharing a trigger with pause" to folme(body = lifecycle.replace(
        "action=\"back_home_start\"", "action=\"back_home_start,pause\"")),
      "transition sharing a trigger with init" to folme(body = lifecycle.replace(
        "action=\"back_home_finish\"", "action=\"init,back_home_finish\"")),
      "resume sharing a trigger with pause" to folme(body = lifecycle.replace(
        "action=\"init,present,back_home_cancel\"", "action=\"resume,pause\"")),
      "resume sharing a trigger with back_home_cancel" to folme(body = lifecycle.replace(
        "action=\"init,present,back_home_cancel\"", "action=\"resume,back_home_cancel\"")),
      "second finish trigger" to folme(body = lifecycle.replace("</ExternalCommands>",
        "  <Trigger action=\"back_home_finish\">\n    <FolmeCommand target=\"wj\" states=\"'state_end'\" " +
          "command=\"setTo\" config=\"'state_config'\"/>\n  </Trigger>\n</ExternalCommands>")),
      "second start trigger" to folme(body = lifecycle.replace("</ExternalCommands>",
        "  <Trigger action=\"back_home_start\">\n    <FolmeCommand target=\"wj\" states=\"'state_init'\" " +
          "command=\"setTo\" config=\"'state_config'\"/>\n  </Trigger>\n</ExternalCommands>")),
      "delayed Folme command" to folme(body = lifecycle.replace(
        "command=\"fromTo\" config=\"'state_config'\"", "command=\"fromTo\" config=\"'state_config'\" delay=\"900\"")),
      "conditional keyframe command" to String(keyframes()).replace(
        "command=\"play(0,1600)\"", "command=\"play(0,1600)\" condition=\"1\"").toByteArray(),
      "looping keyframe track" to String(keyframes()).replace("<PositionAnimation>",
        "<PositionAnimation loop=\"true\">").toByteArray(),
      "eased keyframe item" to String(keyframes()).replace("<Item value=\"255\" time=\"250\"/>",
        "<Item value=\"255\" time=\"250\" easeType=\"BounceEaseOut\"/>").toByteArray(),
      "item outside a keyframe track" to String(keyframes()).replace("<Group name=\"fg\">",
        "<Group name=\"fg\"><Item value=\"1\"/>").toByteArray(),
      "malformed XML" to "<Icon frameRate=\"60\">".toByteArray(),
      "document type" to ("<!DOCTYPE Icon>" + String(folme()).substringAfter("?>")).toByteArray(),
    )
    val bases = listOf(folme(), keyframes()).map(::String)
    for ((label, source) in rejected) {
      assertFalse("Mutation must change the fixture: $label", String(source) in bases)
      assertNull("Must leave $label unchanged", LayerProgramIdleRate.normalize(source))
    }
  }

  /**
   * Opt-in: normalizes the programs of a real archive (`KEIHOME_LOCAL_ICON_ARCHIVE`), checks that
   * every changed program keeps local admission, and optionally writes the result to
   * `KEIHOME_IDLE_RATE_OUTPUT`.
   */
  @Test fun normalizesTheExplicitLocalArchive() {
    val path = System.getenv("KEIHOME_LOCAL_ICON_ARCHIVE")
    org.junit.Assume.assumeTrue("Explicit local archive fixture required", !path.isNullOrBlank())
    val output = System.getenv("KEIHOME_IDLE_RATE_OUTPUT")?.takeIf { it.isNotBlank() }?.let(::File)
      ?: temporary.newFile()
    val changed = linkedMapOf<String, ByteArray>()
    var continuous = 0
    java.util.zip.ZipFile(File(requireNotNull(path))).use { zip ->
      ZipOutputStream(output.outputStream()).use { out ->
        for (entry in zip.entries()) {
          val bytes = zip.getInputStream(entry).use { it.readBytes() }
          val replacement = if (LayerProgramIdleRate.isProgramPath(entry.name)) {
            val rate = elements(bytes).first().attrs["frameRate"]
            if (rate != null && rate != "0") continuous++
            LayerProgramIdleRate.normalize(bytes)?.also { changed[entry.name] = it }
          } else null
          out.putNextEntry(ZipEntry(entry.name))
          out.write(replacement ?: bytes)
          out.closeEntry()
        }
      }
    }
    println("Layer programs with a continuous root rate: $continuous; normalized: ${changed.size}")
    changed.keys.forEach { println("normalized $it") }
    // Validate each changed icon group on its own, before and after, so unrelated resources of the
    // archive cannot mask or cause a result.
    val groups = changed.keys.map { it.removePrefix("nightmode/").split('/').take(2).joinToString("/") + "/" }.toSet()
    for (group in groups) {
      fun extract(source: File): File = temporary.newFile().apply {
        java.util.zip.ZipFile(source).use { zip ->
          ZipOutputStream(outputStream()).use { out ->
            for (entry in zip.entries()) {
              if (!entry.name.removePrefix("nightmode/").startsWith(group)) continue
              out.putNextEntry(ZipEntry(entry.name))
              zip.getInputStream(entry).use { it.copyTo(out) }
              out.closeEntry()
            }
          }
        }
      }
      val admitted = runCatching { LocalNativeIconValidator.validate(extract(File(path))) }.isSuccess
      println("group $group source admitted=$admitted")
      if (!admitted) continue
      try {
        LocalNativeIconValidator.validate(extract(output))
      } catch (failure: Exception) {
        throw AssertionError("Normalized group lost local admission: $group", failure)
      }
    }
  }

  @Test fun recognizesOnlyNumberedLayerProgramManifests() {
    assertTrue(LayerProgramIdleRate.isProgramPath("layer_animating_icons/com.tencent.mm/1/fancy/manifest.xml"))
    assertTrue(LayerProgramIdleRate.isProgramPath(
      "layer_animating_icons/com.baidu.BaiduMap#com.baidu.baidumaps.WelcomeScreen.Alias0/0/fancy/manifest.xml"))
    assertTrue(LayerProgramIdleRate.isProgramPath("nightmode/layer_animating_icons/a.b/2/fancy/manifest.xml"))
    for (path in listOf(
      "fancy_icons/com.tencent.mm/manifest.xml",
      "animating_icons/com.tencent.mm/fancy/manifest.xml",
      "layer_animating_icons/com.tencent.mm/fancy/manifest.xml",
      "layer_animating_icons/com.tencent.mm/1/quiet/manifest.xml",
      "layer_animating_icons/com.tencent.mm/config.xml",
      "layer_animating_icons/com.tencent.mm/x/fancy/manifest.xml",
    )) assertFalse(path, LayerProgramIdleRate.isProgramPath(path))
  }

  @Test fun springSettleCoversUnderdampedAndCriticallyDampedSprings() {
    assertEquals(1831, LayerProgramIdleRate.springSettleMs(0.4, 1.0))
    assertEquals(1050, LayerProgramIdleRate.springSettleMs(0.9, 1.0))
    assertEquals(420, LayerProgramIdleRate.springSettleMs(1.0, 0.4))
  }

  private fun normalized(source: ByteArray): ByteArray =
    requireNotNull(LayerProgramIdleRate.normalize(source)) { "Expected a bounded program" }

  private fun elements(bytes: ByteArray): List<Element> {
    val list = mutableListOf<Element>()
    BoundedPackXml.read(bytes, IconPackLimits(maxXmlBytes = 64 * 1024),
      start = { tag, attrs, depth -> list += Element(tag, attrs, depth) })
    return list
  }

  private fun rate(rate: String, delay: String? = null): Map<String, String> =
    if (delay == null) mapOf("rate" to rate) else mapOf("rate" to rate, "delay" to delay)

  /** FrameRateCommand attributes that are direct children of each lifecycle trigger. */
  private fun rateCommandsByTrigger(elements: List<Element>): Map<String, List<Map<String, String>>> {
    val result = linkedMapOf<String, List<Map<String, String>>>()
    elements.forEachIndexed { index, element ->
      if (element.tag != "Trigger") return@forEachIndexed
      result[element.attrs.getValue("action")] = elements.drop(index + 1)
        .takeWhile { it.depth > element.depth }
        .filter { it.depth == element.depth + 1 && it.tag == "FrameRateCommand" }
        .map { it.attrs }
    }
    return result
  }

  private fun archive(manifest: ByteArray): File = temporary.newFile().apply {
    val root = "layer_animating_icons/io.github.example/"
    val png = tinyPng()
    val resources = mapOf(
      root + "config.xml" to
        "<Config><Variables><Variable name='layer0' value='0'/></Variables></Config>".toByteArray(),
      root + "0/quiet/quietImage.png" to png,
      root + "0/fancy/manifest.xml" to manifest,
      root + "0/fancy/p1.png" to png,
      root + "0/fancy/p2.png" to png,
      root + "0/fancy/keihome_night/p2.png" to png,
    )
    ZipOutputStream(outputStream()).use { zip ->
      resources.forEach { (name, bytes) ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
      }
    }
  }

  private fun tinyPng(): ByteArray {
    val output = ByteArrayOutputStream()
    val data = DataOutputStream(output)
    data.write(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a))
    fun chunk(name: String, payload: ByteArray) {
      val type = name.toByteArray(Charsets.US_ASCII)
      data.writeInt(payload.size)
      data.write(type)
      data.write(payload)
      val crc = CRC32().apply { update(type); update(payload) }
      data.writeInt(crc.value.toInt())
    }
    val header = ByteArrayOutputStream()
    DataOutputStream(header).use {
      it.writeInt(2); it.writeInt(2); it.writeByte(8); it.writeByte(6)
      it.writeByte(0); it.writeByte(0); it.writeByte(0)
    }
    chunk("IHDR", header.toByteArray())
    val compressed = ByteArrayOutputStream()
    DeflaterOutputStream(compressed).use { pixels ->
      repeat(2) {
        pixels.write(0)
        repeat(2) { pixels.write(byteArrayOf(40, 80, 120, 0xff.toByte())) }
      }
    }
    chunk("IDAT", compressed.toByteArray())
    chunk("IEND", byteArrayOf())
    return output.toByteArray()
  }
}
