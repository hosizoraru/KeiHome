package os.kei.hyper.home.iconpack.apple

import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppleHybridClientTest {
  private val options = AppleIconOptions(country = "us")
  private val extended = "https://is1-ssl.mzstatic.com/image/thumb/test/Placeholder.mill/{w}x{h}{c}.{f}"
  private val flat = "https://is1-ssl.mzstatic.com/image/thumb/test/AppIcon.png/512x512bb.jpg"

  private class Clock(var now: Long = 1_800_000_000_000L)

  private fun queryParam(url: String, key: String): String {
    val raw = URI(url).rawQuery.orEmpty()
    for (part in raw.split('&')) {
      val kv = part.split('=', limit = 2)
      if (kv.size == 2 && URLDecoder.decode(kv[0], "UTF-8") == key) {
        return URLDecoder.decode(kv[1], "UTF-8")
      }
    }
    return ""
  }

  private fun catalogJson(ids: List<String>): ByteArray {
    val entries = ids.joinToString(",") { id ->
      """{"id":"$id","attributes":{"name":"App $id","platformAttributes":{"ios":{"iconArtwork":{"url":"$extended"}}}}}"""
    }
    return """{"data":[$entries]}""".toByteArray()
  }

  private fun lookupJson(ids: List<String>): ByteArray {
    val entries = ids.joinToString(",") { id ->
      """{"trackId":$id,"trackName":"Fallback $id","artistName":"Pub","bundleId":"com.test.app$id","artworkUrl512":"$flat"}"""
    }
    return """{"results":[$entries]}""".toByteArray()
  }

  @Test fun catalogRateLimitDoesNotBlockItunesSearchAndFallsBackInBulk() = runBlocking {
    val clock = Clock()
    val urls = mutableListOf<String>()
    val apps = (0 until 120).map { AppleAppMatch((1_000_000_000L + it).toString(), "App $it", "Pub") }
    var catalogCalls = 0
    val client = AppleIconClient(AppleIconTransport { url ->
      urls += url
      when (URI(url).host) {
        AppleIconClient.HOST_APPS -> {
          catalogCalls++
          if (catalogCalls == 1) catalogJson(queryParam(url, "ids").split(','))
          else throw AppleRequestException(429, clock.now + 15_000)
        }
        AppleIconClient.HOST_ITUNES -> {
          val ids = queryParam(url, "id").split(',').filter { it.isNotEmpty() }
          lookupJson(ids)
        }
        else -> throw AssertionError("Unexpected host: $url")
      }
    }, metadataIntervalMillis = 0, clockMillis = { clock.now })

    val result = client.artworks(apps, options)
    // First 50 resolved via apps.apple.com, remaining 70 resolved in ONE bulk itunes.apple.com/lookup call!
    assertEquals(120, result.size)
    assertEquals(50, result.values.count { !it.fallback })
    assertEquals(70, result.values.count { it.fallback })
    assertEquals(2, catalogCalls)
    val itunesLookups = urls.filter { URI(it).host == AppleIconClient.HOST_ITUNES }
    assertEquals(1, itunesLookups.size)
    assertEquals(70, queryParam(itunesLookups.single(), "id").split(',').size)

    // apps.apple.com is cooling down, but itunes.apple.com search MUST remain completely unblocked!
    assertTrue(client.catalogRetryAtMillis() > clock.now)
    assertEquals(0L, client.searchRetryAtMillis())
    val searchEntries = client.searchWithArtwork("App", options)
    assertEquals(0, searchEntries.size) // empty lookupJson for term -> valid 200
  }

  @Test fun lookupByBundleIdsResolvesMultiplePackagesWithFallbackTemplatesInOneCall() = runBlocking {
    val urls = mutableListOf<String>()
    val client = AppleIconClient(AppleIconTransport { url ->
      urls += url
      val bundles = queryParam(url, "bundleId").split(',')
      val entries = bundles.mapIndexed { idx, bid ->
        """{"trackId":${2_000_000_000L + idx},"trackName":"Title $idx","artistName":"Dev","bundleId":"$bid","artworkUrl512":"$flat"}"""
      }.joinToString(",")
      """{"results":[$entries]}""".toByteArray()
    }, metadataIntervalMillis = 0)

    val found = client.lookupByBundleIds(listOf("com.example.one", "com.example.two"), options)
    assertEquals(1, urls.size)
    assertEquals(2, found.size)
    assertEquals("2000000000", found["com.example.one"]?.app?.id)
    assertNotNull(found["com.example.one"]?.fallbackArtwork)
    assertTrue(found["com.example.one"]?.fallbackArtwork?.fallback == true)
    assertEquals("https://is1-ssl.mzstatic.com/image/thumb/test/AppIcon.png/{w}x{h}{c}.{f}",
      found["com.example.one"]?.fallbackArtwork?.template)
  }

  @Test fun cdnImageDownloadsRunConcurrentlyWithoutGlobalMetadataMutex() = runBlocking {
    val active = AtomicInteger(0)
    val maxActive = AtomicInteger(0)
    val twoInFlight = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    val client = AppleIconClient(AppleIconTransport { _ ->
      val now = active.incrementAndGet()
      maxActive.accumulateAndGet(now, ::maxOf)
      if (now >= 2) twoInFlight.complete(Unit)
      twoInFlight.await()
      release.complete(Unit)
      active.decrementAndGet()
      byteArrayOf(1, 2, 3)
    }, metadataIntervalMillis = 0)

    coroutineScope {
      val jobs = (0 until 4).map { idx ->
        async { client.image("https://is1-ssl.mzstatic.com/image/thumb/test/$idx.png") }
      }
      jobs.awaitAll()
    }
    assertTrue("Expected >= 2 concurrent CDN downloads, saw ${maxActive.get()}", maxActive.get() >= 2)
  }

  @Test fun curatedPresetsCoverTopCnAndGlobalAppsWithValidStorefrontFallbacks() {
    val alipay = AppleSystemMappings.defaultFor(
      AppleAppTarget("com.eg.android.AlipayGphone", "支付宝", false), AppleIconOptions(country = "cn"))
    assertEquals("333206289", alipay?.id)
    assertEquals(null, alipay?.country)

    val biliInUs = AppleSystemMappings.defaultFor(
      AppleAppTarget("tv.danmaku.bili", "哔哩哔哩", false), AppleIconOptions(country = "us"))
    assertEquals("736536022", biliInUs?.id)
    assertEquals("cn", biliInUs?.country)

    val discordInCn = AppleSystemMappings.defaultFor(
      AppleAppTarget("com.discord", "Discord", false), AppleIconOptions(country = "cn"))
    assertEquals("985746746", discordInCn?.id)
    assertEquals("us", discordInCn?.country)

    val githubInUs = AppleSystemMappings.defaultFor(
      AppleAppTarget("com.github.android", "GitHub", false), AppleIconOptions(country = "us"))
    assertEquals("1477376905", githubInUs?.id)
    assertEquals(null, githubInUs?.country)
  }

  @Test fun styleOptionKeyRemainsBackwardCompatibleForStandardAndDistinctForMono() {
    val standard = AppleIconOptions()
    val glass = AppleIconOptions(style = AppleIconStyle.LIQUID_GLASS)
    val mono = AppleIconOptions(style = AppleIconStyle.MONOCHROME)
    assertEquals("IOS:512:ROUNDED:us", standard.key)
    assertFalse(standard.key == glass.key)
    assertFalse(standard.key == mono.key)
    assertFalse(glass.key == mono.key)
  }
}
