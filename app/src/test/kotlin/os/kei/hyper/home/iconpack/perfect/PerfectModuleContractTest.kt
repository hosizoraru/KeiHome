package os.kei.hyper.home.iconpack.perfect

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test

class PerfectModuleContractTest {
  @Test fun integerAndBulkWritesShareTheExactLimit() {
    val bytes = ByteArrayOutputStream()
    val output = PerfectIconOutputLimit(bytes, 3)
    output.write(byteArrayOf(1, 2))
    output.write(3)
    assertThrows(IOException::class.java) { output.write(4) }
    assertThrows(IOException::class.java) { output.write(byteArrayOf(4, 5)) }
    assertArrayEquals(byteArrayOf(1, 2, 3), bytes.toByteArray())
  }

  @Test fun zipFinalizationCannotWriteBeyondTheLimit() {
    val bytes = ByteArrayOutputStream()
    assertThrows(IOException::class.java) {
      ZipOutputStream(PerfectIconOutputLimit(bytes, 60)).use { zip ->
        zip.putNextEntry(ZipEntry("a"))
        zip.write(byteArrayOf(1, 2, 3))
        zip.closeEntry()
      }
    }
    assertTrue(bytes.size() <= 60)
  }

  @Test fun cancellationAndInvalidSlicesDoNotWriteAnything() {
    val bytes = ByteArrayOutputStream()
    val cancelled = PerfectIconOutputLimit(bytes, 3) { throw CancellationException() }
    assertThrows(CancellationException::class.java) { cancelled.write(byteArrayOf(1)) }
    assertThrows(IndexOutOfBoundsException::class.java) {
      PerfectIconOutputLimit(bytes, 3).write(byteArrayOf(1), 0, 2)
    }
    assertEquals(0, bytes.size())
  }

  private fun configs(bytes: ByteArray): Map<String, String> {
    val document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
      .parse(ByteArrayInputStream(bytes))
    assertEquals("IconTransform", document.documentElement.tagName)
    val nodes = document.getElementsByTagName("Config")
    return (0 until nodes.length).associate { index ->
      val attrs = nodes.item(index).attributes
      attrs.getNamedItem("name").nodeValue to attrs.getNamedItem("value").nodeValue
    }
  }

  @Test fun unavailableStockShapeLeavesNativeDefaultAndNoDevicePathInOutput() {
    assertEquals(mapOf("SupportLayerIcon" to "true", "UseDynamicIcon" to "false"),
      configs(HyperOs4IconModule.transform(false, null)))
  }

  @Test fun providedShapeRoundTripsWithoutCreatingAdditionalXmlFields() {
    val mask = "M 0 0 L 100 0 L 100 100 Z"
    val values = configs(HyperOs4IconModule.transform(true, mask))
    assertEquals(mask, values["ConfigIconMask"])
    assertEquals("true", values["UseDynamicIcon"])
    val quoted = """M 0 0 " /><Config name="injected" value="true" /> &"""
    assertEquals(quoted, configs(HyperOs4IconModule.transform(false, quoted))["ConfigIconMask"])
    assertEquals(3, configs(HyperOs4IconModule.transform(false, quoted)).size)
  }

  @Test fun stockShapeChangesInvalidateDestinationCacheIdentity() {
    val mask = "M 0 0 L 100 0 L 100 100 Z"
    assertNotEquals(HyperOs4IconModule.cacheIdentity(null), HyperOs4IconModule.cacheIdentity(mask))
    assertNotEquals(HyperOs4IconModule.cacheIdentity(mask), HyperOs4IconModule.cacheIdentity("$mask "))
  }

  @Test fun oversizedAndControlCharacterMasksAreRejected() {
    for (mask in listOf("", "x".repeat(4097), "M0\u00000")) {
      assertThrows(IllegalArgumentException::class.java) { HyperOs4IconModule.transform(false, mask) }
    }
  }

  @Test fun blackUsesColorParserArgbWithExactDayAndNeutral238Night() {
    assertEquals("argb(255,ifelse(#__darkmode,238,0),ifelse(#__darkmode,238,0),ifelse(#__darkmode,238,0))",
      PerfectDynamicIconValidator.nightTextColor("#000000"))
  }

  @Test fun everyEligibleGrayPreservesOriginalAlphaAndDayChannels() {
    // Decode the emitted channels independently of the admission regex.
    val parser = Regex("""argb\((\d+),ifelse\(#__darkmode,(\d+),(\d+)\),ifelse\(#__darkmode,(\d+),(\d+)\),ifelse\(#__darkmode,(\d+),(\d+)\)\)""")
    for (alpha in listOf(0, 1, 32, 127, 254, 255)) for (gray in 0..32) {
      val literal = "#%02x%02x%02x%02x".format(alpha, gray, gray, gray)
      val expression = requireNotNull(PerfectDynamicIconValidator.nightTextColor(literal))
      val channels = requireNotNull(parser.matchEntire(expression)).groupValues.drop(1).map(String::toInt)
      assertEquals(listOf(alpha, 238, gray, 238, gray, 238, gray), channels)
      assertTrue(PerfectDynamicIconValidator.validLiveTextColor(expression, true))
    }
  }

  @Test fun coloredAndBrighterLiteralsAreNeverLifted() {
    for (literal in listOf("#3482FF", "#000001", "#010000", "#000100", "#20201f",
      "#212121", "#D8D8D8", "#FFFFFF", "#803482ff")) {
      assertNull(literal, PerfectDynamicIconValidator.nightTextColor(literal))
      assertTrue(PerfectDynamicIconValidator.validLiveTextColor(literal, false))
    }
  }

  @Test fun generatedExpressionRequiresDarkModeRegistration() {
    val expression = requireNotNull(PerfectDynamicIconValidator.nightTextColor("#181818"))
    assertTrue(PerfectDynamicIconValidator.validLiveTextColor(expression.replace(",238,", ",216,"), true))
    assertFalse(PerfectDynamicIconValidator.validLiveTextColor(expression.replaceFirst(",238,", ",216,"), true))
    assertFalse(PerfectDynamicIconValidator.validLiveTextColor(expression, false))
    assertTrue(PerfectDynamicIconValidator.validLiveTextColor(expression, true))
  }

  @Test fun generatedWhitelistRejectsArbitraryOrAlmostMatchingExpressions() {
    val expression = requireNotNull(PerfectDynamicIconValidator.nightTextColor("#101010"))
    val invalid = listOf(
      expression.replace("255,", "256,"),
      expression.replace("255,", "-1,"),
      expression.replace("255,", "0255,"),
      expression.replace(",238,", ",217,"),
      expression.replace(",16)", ",33)"),
      expression.replaceFirst(",16)", ",15)"),
      expression.replace("#__darkmode", "#dark"),
      expression.replace("#__darkmode", "#__darkmode+1"),
      expression.replace("argb(", "argb( "),
      expression + " ",
      "argb(255,1,2,3)",
      "ifelse(#__darkmode,'#D8D8D8','#000000')",
      "@theme_color", "#000", "#000000000", "",
    )
    for (value in invalid) {
      assertFalse(value, PerfectDynamicIconValidator.validLiveTextColor(value, true))
      assertNull(PerfectDynamicIconValidator.nightTextColor(value))
    }
  }
}
