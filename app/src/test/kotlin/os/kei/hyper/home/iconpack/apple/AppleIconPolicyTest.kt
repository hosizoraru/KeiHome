package os.kei.hyper.home.iconpack.apple

import java.io.IOException
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppleIconPolicyTest {
  private val template = "https://is1-ssl.mzstatic.com/image/thumb/art/Placeholder.mill/{w}x{h}{c}.{f}"

  @Test fun renditionSeparatesPlatformShapeSizeAndAppearance() {
    val ios = AppleIconPolicy.rendition(template, AppleIconOptions(), false)
    assertTrue(ios.endsWith("/512x512Icon.ApSiOS01.png?appearance=light"))
    assertTrue(AppleIconPolicy.rendition(template, AppleIconOptions(ApplePlatform.MACOS, 1024), true)
      .endsWith("/1024x1024Icon.ApSmac01.png?appearance=dark"))
    assertTrue(AppleIconPolicy.rendition(template,
      AppleIconOptions(ApplePlatform.IPADOS, 256, AppleCorners.ORIGINAL), true)
      .endsWith("/256x256bb.png?appearance=dark"))
  }

  @Test fun appearanceIsReplacedRatherThanDuplicated() {
    val url = AppleIconPolicy.rendition("$template?appearance=light&foo=bar", AppleIconOptions(), true)
    assertTrue(url.endsWith("?foo=bar&appearance=dark"))
    assertEquals(1, Regex("appearance=").findAll(url).count())
  }

  @Test fun untrustedAndCleartextSourcesAreRejected() {
    listOf("http://is1-ssl.mzstatic.com/a", "https://is1-ssl.mzstatic.com.evil.test/a",
      "https://is1-ssl.mzstatic.com@evil.test/a", "https://user@is1-ssl.mzstatic.com/a",
      "https://is1-ssl.mzstatic.com:444/a", "file:///tmp/icon.png",
      "https://is1-ssl.mzstatic.com/" + "a".repeat(4096)).forEach { url ->
      assertThrows(IllegalArgumentException::class.java) { AppleIconPolicy.validateUrl(url, true) }
    }
    assertThrows(IllegalArgumentException::class.java) {
      AppleIconPolicy.validateUrl("https://apps.apple.com/a", true)
    }
  }

  @Test fun unsupportedOptionsAndArbitrarySystemIdsAreRejected() {
    assertThrows(IllegalArgumentException::class.java) { AppleIconOptions(resolution = 4096) }
    assertThrows(IllegalArgumentException::class.java) { AppleIconOptions(country = "../") }
    assertThrows(IllegalArgumentException::class.java) { AppleAppMatch("../file", "", "") }
    assertThrows(IllegalArgumentException::class.java) { AppleAppMatch("system_phone", "", "") }
    assertThrows(IllegalArgumentException::class.java) { AppleAppMatch("123456789", "", "", country = "../") }
    assertThrows(IllegalArgumentException::class.java) { AppleAppMatch("123456789", "", "", country = "") }
  }

  @Test fun storefrontOverridesResolveIndependentlyOfGlobalOptionsAndArtworkIdentity() {
    val global = AppleIconOptions(country = "us")
    val legacy = AppleAppMatch("123456789", "App", "Publisher")
    val japanese = legacy.copy(country = "jp")
    assertNull(legacy.country)
    assertEquals("us", global.forApp(legacy).country)
    assertEquals("jp", global.forApp(japanese).country)
    assertEquals(global.copy(country = "jp"), global.forApp(japanese))
    assertNotEquals(legacy.artworkId(global), japanese.artworkId(global))
    assertEquals(japanese.artworkId(global), japanese.artworkId(global.copy(country = "cn")))
    assertEquals(legacy.artworkId(global), legacy.copy(country = "us").artworkId(global))
  }

  @Test fun customTwoLetterStorefrontsAreAcceptedForOptionsAndMappings() {
    listOf("gb", "ca", "tw", "kr").forEach { country ->
      val options = AppleIconOptions(country = country)
      val app = AppleAppMatch("123456789", "App", "Publisher", country = country)
      assertEquals(country, options.country)
      assertEquals(country, AppleIconOptions().forApp(app).country)
      assertTrue(app.artworkId(options).endsWith("_$country"))
    }
    listOf("GB", "g", "gbr", "1a", " g").forEach { country ->
      assertThrows(IllegalArgumentException::class.java) { AppleIconOptions(country = country) }
      assertThrows(IllegalArgumentException::class.java) { AppleAppMatch("123456789", "", "", country = country) }
    }
  }

  @Test fun systemStoresMapToAppStoreAndNeverAppleRetailStore() {
    listOf("应用商店", "软件商店", "应用市场", "App Store").forEach { label ->
      val matched = AppleSystemMappings.defaultFor(AppleAppTarget("test.store", label, true), ApplePlatform.IOS)
      assertEquals("system_appstore", matched?.id)
      assertNotEquals("375380948", matched?.id)
      assertNull(AppleSystemMappings.defaultFor(AppleAppTarget("test.store", label, false), ApplePlatform.IOS))
    }
  }

  @Test fun thirdPartyMusicAppsDoNotGetGenericRoleMapping() {
    assertNull(AppleSystemMappings.defaultFor(AppleAppTarget("third.party.music", "Music", false), ApplePlatform.IOS))
    assertEquals("1108187390", AppleSystemMappings.defaultFor(
      AppleAppTarget("com.apple.android.music", "Music", false), ApplePlatform.IOS)?.id)
  }

  @Test fun macDoesNotSilentlyBorrowAnIosProductId() {
    assertNull(AppleSystemMappings.defaultFor(
      AppleAppTarget("com.openai.chatgpt", "ChatGPT", false), ApplePlatform.MACOS))
    assertEquals("system_music", AppleSystemMappings.defaultFor(
      AppleAppTarget("com.apple.android.music", "Music", false), ApplePlatform.MACOS)?.id)
  }

  @Test fun offlineSystemSearchIsConservative() {
    assertEquals("system_appstore", AppleSystemMappings.localSearch("Apple App Store", ApplePlatform.IOS).single().id)
    assertEquals("375380948", AppleSystemMappings.localSearch("Apple Store", ApplePlatform.IOS).single().id)
    assertTrue(AppleSystemMappings.localSearch("Apple Store deals", ApplePlatform.IOS).isEmpty())
    assertTrue(AppleSystemMappings.localSearch("Music downloader", ApplePlatform.MACOS).isEmpty())
  }

  @Test fun normalizationHandlesSpacesAndWidthWithoutGuessingIdentities() {
    assertEquals("applemusic", AppleIconPolicy.normalize("Ａｐｐｌｅ Music"))
    assertNotEquals(AppleIconOptions().key, AppleIconOptions(corners = AppleCorners.ORIGINAL).key)
    assertNotEquals(AppleIconOptions().key, AppleIconOptions(platform = ApplePlatform.IPADOS).key)
  }

  @Test fun explicitSystemRegionTakesPriorityOverLanguage() {
    mapOf("zh-CN" to "cn", "zh-HK" to "hk", "zh-TW" to "tw", "en-SG" to "sg",
      "en-GB" to "gb", "ja-JP" to "jp", "zh-US" to "us").forEach { (tag, expected) ->
      assertEquals(expected, AppleStorefrontPolicy.defaultCountry(listOf(Locale.forLanguageTag(tag))))
    }
  }

  @Test fun languageOnlyAndUnknownLocalesHaveDeterministicDefaults() {
    mapOf("zh" to "cn", "zh-Hant" to "tw", "ja" to "jp", "ko" to "kr", "en" to "us")
      .forEach { (tag, expected) ->
        assertEquals(expected, AppleStorefrontPolicy.defaultCountry(listOf(Locale.forLanguageTag(tag))))
      }
    assertEquals("jp", AppleStorefrontPolicy.defaultCountry(listOf(Locale.ROOT, Locale.JAPAN)))
    assertEquals("us", AppleStorefrontPolicy.defaultCountry(emptyList()))
    assertEquals("us", AppleStorefrontPolicy.defaultCountry(listOf(Locale.ROOT)))
  }

  @Test fun HanNamesPreferChinaWithoutRedirectingMixedNamesOrExplicitChoices() {
    listOf("小米运动健康", "短信", "中国银行（手机银行）", " 記事 ").forEach {
      assertEquals("cn", AppleStorefrontPolicy.searchCountry(it, "us"))
    }
    listOf("Apple Music", "小米 HD", "12306", "メモ", "", "…").forEach {
      assertEquals("jp", AppleStorefrontPolicy.searchCountry(it, "jp"))
    }
    assertEquals("hk", AppleStorefrontPolicy.searchCountry("中国银行", "us", explicit = "hk"))
    assertEquals("us", AppleStorefrontPolicy.searchCountry("中国银行", "cn", explicit = "us"))
  }

  @get:Rule val temporary = TemporaryFolder()

  @Test fun parsesOncePerStampAndInvalidatesOnPublicationOrDeletion() {
    val file = temporary.newFile("current.json")
    var parses = 0
    val cache = ApplePublicationCache(file) { parses++; JSONObject(it.readText()) }
    fun write(id: Int, modified: Long) {
      file.writeText("""{"id":$id}""")
      assertTrue(file.setLastModified(modified))
    }
    write(1, 10_000)
    assertEquals(1, cache.read()?.getInt("id"))
    assertSame(cache.read(), cache.read())
    assertEquals(1, parses)
    write(2, 20_000)
    assertEquals(2, cache.read()?.getInt("id"))
    write(33, 20_000)
    assertEquals(33, cache.read()?.getInt("id"))
    write(44, 20_000)
    cache.invalidate()
    assertEquals(44, cache.read()?.getInt("id"))
    assertTrue(file.delete())
    assertNull(cache.read())
    write(55, 20_000)
    assertEquals(55, cache.read()?.getInt("id"))
    assertEquals(5, parses)
  }

  private val files = AppleAppMatch("1232058109", "Files", "Apple", "com.apple.DocumentsApp")
  private val options = AppleIconOptions()

  // Apple's US Files catalog response, captured 2026-11-08.
  private val extended = "https://is1-ssl.mzstatic.com/image/thumb/PurpleSource221/v4/" +
    "46/b1/5a/46b15a95-7ea6-d913-261e-576c0f2e0e3a/Placeholder.mill/{w}x{h}{c}.{f}"
  private val raster = "https://is1-ssl.mzstatic.com/image/thumb/Purple221/v4/" +
    "35/df/6a/35df6a7a-b5e0-9221-4a90-1dee835fe6ca/" +
    "filesCalistoga-0-0-1x_U007epad-0-1-0-85-220.png/{w}x{h}{c}.{f}"

  private fun catalog(includeExtended: Boolean): ByteArray {
    val platform = JSONObject().put("artwork", JSONObject().put("url", raster))
    if (includeExtended) platform.put("iconArtwork", JSONObject().put("url", extended))
    return JSONObject().put("data", JSONArray().put(JSONObject().put("id", files.id)
      .put("attributes", JSONObject().put("name", "Files")
        .put("platformAttributes", JSONObject().put("ios", platform)))))
      .toString().toByteArray()
  }

  @Test fun extendedArtworkWinsOverTheFixedRaster() {
    val result = AppleIconClient.parseArtwork(catalog(true), files, options, 42L)

    assertEquals(extended, result.template)
    assertEquals(42L, result.checkedAt)
    assertFalse(result.fallback)
    assertFalse(result.limited)
    val dark = AppleIconPolicy.rendition(result.template, options, true)
    assertTrue(dark.endsWith("/512x512Icon.ApSiOS01.png?appearance=dark"))
    assertTrue(dark.contains("/Placeholder.mill/"))
  }

  @Test fun catalogRasterFallbackIsLimitedLikeTheLookupFallback() {
    val result = AppleIconClient.parseArtwork(catalog(false), files, options, 42L)

    assertEquals(raster, result.template)
    assertTrue(result.fallback)
    assertTrue(result.limited)
  }

  @Test fun lookupRasterFallbackIsLimited() {
    val body = JSONObject().put("results", JSONArray().put(JSONObject()
      .put("trackId", files.id).put("trackName", "Files").put("artistName", "Apple")
      .put("artworkUrl512", raster.replace("/{w}x{h}{c}.{f}", "/512x512bb.jpg"))))
      .toString().toByteArray()
    val result = AppleIconClient.parseStandardArtwork(body, files, options, 42L)

    assertEquals(raster, result.template)
    assertTrue(result.fallback)
    assertTrue(result.limited)
  }

  @Test fun iosArtworkIsNotReusedForMac() {
    assertThrows(IOException::class.java) {
      AppleIconClient.parseArtwork(catalog(true), files, AppleIconOptions(platform = ApplePlatform.MACOS), 42L)
    }
  }

  @Test fun anotherProductCannotSupplyTheRequestedArtwork() {
    assertThrows(IOException::class.java) {
      AppleIconClient.parseArtwork(catalog(true), files.copy(id = "1584216193"), options, 42L)
    }
  }
}
