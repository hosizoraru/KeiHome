package os.kei.hyper.home.iconpack.apple

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val MAX_BACKOFF_MILLIS = 24 * 60 * 60 * 1_000L

internal class AppleRequestException(val status: Int, val retryAtMillis: Long = 0L) :
  IOException("Apple HTTP $status")

/** A search or bundleId lookup result paired with its optional fallback `artworkUrl512` template. */
internal data class AppleSearchEntry(
  val app: AppleAppMatch,
  val fallbackArtwork: AppleArtwork? = null,
)

internal fun appleRetryAfterMillis(header: String?, now: Long): Long {
  val value = header?.trim()?.takeIf { it.length <= 128 } ?: return 0L
  val seconds = value.toLongOrNull()
  val deadline = if (seconds != null) {
    if (seconds < 0) return 0L
    now + seconds.coerceAtMost(MAX_BACKOFF_MILLIS / 1_000) * 1_000
  } else try {
    ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
  } catch (_: Exception) { return 0L }
  return deadline.coerceIn(now, now + MAX_BACKOFF_MILLIS)
}

internal fun interface AppleIconTransport {
  suspend fun get(url: String): ByteArray
}

/** Bounded HTTP transport with gzip support; cancellation disconnects blocking reads. */
internal class AppleHttpTransport(private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO) : AppleIconTransport {
  override suspend fun get(url: String): ByteArray {
    try { return withTimeout(30_000) { fetch(url) }
    } catch (failure: TimeoutCancellationException) {
      currentCoroutineContext().ensureActive()
      throw IOException("Apple request timed out", failure)
    }
  }

  private suspend fun fetch(url: String): ByteArray = withContext(ioDispatcher) {
    var next = url
    repeat(4) {
      AppleIconPolicy.validateUrl(next)
      val connection = URI(next).toURL().openConnection() as HttpURLConnection
      connection.instanceFollowRedirects = false
      connection.connectTimeout = 12_000
      connection.readTimeout = 15_000
      connection.setRequestProperty("User-Agent", "KeiHome/AppleArtwork")
      connection.setRequestProperty("Accept", "application/json,image/png")
      connection.setRequestProperty("Accept-Encoding", "gzip")
      val response = coroutineScope {
        val closer = launch(ioDispatcher, start = CoroutineStart.UNDISPATCHED) {
          try { awaitCancellation() } finally { connection.disconnect() }
        }
        try {
          currentCoroutineContext().ensureActive()
          val code = connection.responseCode
          if (code in listOf(301, 302, 303, 307, 308)) {
            val location = connection.getHeaderField("Location") ?: throw IOException("Missing redirect")
            next = URI(next).resolve(location).toString()
            null
          } else {
            if (code != 200) throw AppleRequestException(code,
              if (code == 429 || code == 503)
                appleRetryAfterMillis(connection.getHeaderField("Retry-After"), System.currentTimeMillis()) else 0L)
            val gzipped = connection.contentEncoding.equals("gzip", ignoreCase = true)
            if (!gzipped && connection.contentLengthLong > AppleIconPolicy.MAX_RESPONSE) {
              throw IOException("Apple response too large")
            }
            val rawStream = connection.inputStream
            val stream = if (gzipped) GZIPInputStream(rawStream) else rawStream
            stream.use { input ->
              val output = ByteArrayOutputStream()
              val buffer = ByteArray(16 * 1024)
              while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > AppleIconPolicy.MAX_RESPONSE) throw IOException("Apple response too large")
                output.write(buffer, 0, count)
              }
              output.toByteArray()
            }
          }
        } finally { closer.cancel(); connection.disconnect() }
      }
      if (response != null) return@withContext response
    }
    throw IOException("Too many Apple redirects")
  }
}

/**
 * Hybrid low-rate-limit Apple Storefront & CDN client:
 * - Isolates metadata pacing and backoff per host (`apps.apple.com` vs `itunes.apple.com`)
 *   so an `apps.apple.com` 429 never locks out `itunes.apple.com` search or bulk lookup.
 * - Runs CDN image downloads (`is*-ssl.mzstatic.com`) concurrently via a bounded semaphore.
 * - Uses verified batch limits (`50` IDs/call on `apps.apple.com`, `150` IDs/call on `itunes.apple.com/lookup`,
 *   `100` bundleIds/call on `itunes.apple.com/lookup?bundleId=...`).
 * - Honors short `Retry-After <= 20s` (Apple Daiquiri edge WAF typically returns 7–8s) with a single
 *   automatic retry before falling back to `itunes.apple.com/lookup`.
 */
internal class AppleIconClient(
  private val transport: AppleIconTransport = AppleHttpTransport(),
  private val metadataIntervalMillis: Long = DEFAULT_CATALOG_INTERVAL_MS,
  private val clockMillis: () -> Long = System::currentTimeMillis,
) {
  init { require(metadataIntervalMillis in 0..60_000) }

  private data class Backoff(val retryAt: Long, val strikes: Int, val status: Int)
  private val hostMutexes = ConcurrentHashMap<String, Mutex>()
  private val cdnSemaphore = Semaphore(MAX_CONCURRENT_CDN)
  private val nextMetadataAt = ConcurrentHashMap<String, Long>()
  private val adaptiveDelay = ConcurrentHashMap<String, Long>()
  private val consecutiveSuccesses = ConcurrentHashMap<String, Int>()
  private val stateLock = Any()
  private val backoffs = linkedMapOf<String, Backoff>()
  private var onBackoffChanged: ((String) -> Unit)? = null

  fun backoffSnapshot(): String = synchronized(stateLock) { snapshotLocked() }

  fun setOnBackoffChanged(callback: (String) -> Unit) {
    synchronized(stateLock) { onBackoffChanged = callback }
  }

  /** Returns the active cooldown deadline across all hosts, or for a specific [host] when provided. */
  fun retryAtMillis(host: String? = null): Long = synchronized(stateLock) {
    val now = clockMillis()
    if (host != null) {
      backoffs[host]?.retryAt?.takeIf { it > now } ?: 0L
    } else {
      backoffs.values.maxOfOrNull { it.retryAt.takeIf { time -> time > now } ?: 0L } ?: 0L
    }
  }

  fun searchRetryAtMillis(): Long = retryAtMillis(HOST_ITUNES)

  fun catalogRetryAtMillis(): Long = retryAtMillis(HOST_APPS)

  fun restoreBackoff(snapshot: String?) {
    if (snapshot == null || snapshot.length !in 1..8_192) return
    val restored = try {
      val root = JSONObject(snapshot)
      if (root.optInt("version") != 1) return
      val hosts = root.getJSONObject("hosts")
      if (hosts.length() > 16) return
      val now = clockMillis()
      buildMap<String, Backoff> {
        for (host in hosts.keys()) {
          if (!allowedHost(host)) continue
          val value = hosts.optJSONObject(host) ?: continue
          val time = value.opt("retryAtMillis") as? Number ?: continue
          val strikes = value.opt("strikes") as? Number ?: continue
          val status = value.opt("status") as? Number ?: continue
          if (time.toDouble() != time.toLong().toDouble() ||
            strikes.toDouble() != strikes.toInt().toDouble() ||
            status.toDouble() != status.toInt().toDouble()) continue
          if (time.toLong() !in (now - MAX_BACKOFF_MILLIS)..(now + MAX_BACKOFF_MILLIS) ||
            strikes.toInt() !in 1..7 || status.toInt() !in listOf(429, 503)) continue
          put(host, Backoff(time.toLong(), strikes.toInt(), status.toInt()))
        }
      }
    } catch (_: Exception) { return }
    synchronized(stateLock) {
      for ((host, state) in restored) {
        val current = backoffs[host]
        if (current == null || state.retryAt > current.retryAt) backoffs[host] = state
      }
    }
    notifyBackoffChanged()
  }

  private fun snapshotLocked(): String {
    val hosts = JSONObject()
    val now = clockMillis()
    val persisted = backoffs.entries.filter { (host, state) ->
      allowedHost(host) && state.retryAt in (now - MAX_BACKOFF_MILLIS)..(now + MAX_BACKOFF_MILLIS)
    }.sortedWith(compareBy<Map.Entry<String, Backoff>> {
      if (it.key == HOST_APPS || it.key == HOST_ITUNES) 0 else 1
    }.thenByDescending { it.value.retryAt }).take(16)
    for ((host, state) in persisted) hosts.put(host, JSONObject()
      .put("retryAtMillis", state.retryAt).put("strikes", state.strikes).put("status", state.status))
    return JSONObject().put("version", 1).put("hosts", hosts).toString()
  }

  private fun notifyBackoffChanged() {
    val (callback, snapshot) = synchronized(stateLock) { onBackoffChanged to snapshotLocked() }
    try { callback?.invoke(snapshot)
    } catch (cancelled: CancellationException) { throw cancelled
    } catch (_: Exception) { /* Persistence failure must not hide the typed HTTP failure. */ }
  }

  suspend fun search(term: String, options: AppleIconOptions, allowIdLookup: Boolean = true): List<AppleAppMatch> =
    searchWithArtwork(term, options, allowIdLookup).map { it.app }

  /** Searches `itunes.apple.com` and preserves fallback `artworkUrl512` templates for cache warming. */
  suspend fun searchWithArtwork(
    term: String,
    options: AppleIconOptions,
    allowIdLookup: Boolean = true,
  ): List<AppleSearchEntry> {
    require(term.trim().length in 1..100)
    val direct = allowIdLookup && term.trim().matches(Regex("[0-9]{6,12}"))
    val body = metadataRequest("https://$HOST_ITUNES/${if (direct) "lookup" else "search"}?" + query(mapOf(
      (if (direct) "id" else "term") to term.trim(), "country" to options.country,
      "entity" to options.platform.entity, "limit" to "20",
    )))
    return parseSearchEntries(body, options, clockMillis(), limit = 20)
  }

  /**
   * HQ-ICON fast path: resolves up to [BUNDLE_LOOKUP_BATCH_SIZE] exact bundle IDs in a single
   * low-rate-limit `itunes.apple.com/lookup?bundleId=...` call.
   */
  suspend fun lookupByBundleIds(
    bundleIds: List<String>,
    options: AppleIconOptions,
  ): Map<String, AppleSearchEntry> {
    val valid = bundleIds.map { it.trim() }
      .filter { it.length in 3..150 && it.matches(Regex("[A-Za-z0-9._-]+")) }
      .distinct()
    if (valid.isEmpty()) return emptyMap()
    val result = linkedMapOf<String, AppleSearchEntry>()
    for (batch in valid.chunked(BUNDLE_LOOKUP_BATCH_SIZE)) {
      currentCoroutineContext().ensureActive()
      val body = metadataRequest("https://$HOST_ITUNES/lookup?" + query(mapOf(
        "bundleId" to batch.joinToString(","),
        "country" to options.country,
        "entity" to options.platform.entity,
      )))
      for (entry in parseSearchEntries(body, options, clockMillis(), limit = batch.size * 2)) {
        val bid = entry.app.bundleId
        if (bid.isNotEmpty() && bid !in result) result[bid] = entry
      }
    }
    return result
  }

  suspend fun artwork(app: AppleAppMatch, options: AppleIconOptions): AppleArtwork {
    return artworks(listOf(app), options)[app.id] ?: throw IOException("Apple artwork unavailable")
  }

  /**
   * Plain app-ID keys; callers must keep effective storefront/platform together.
   *
   * Strategy:
   * 1. Query `apps.apple.com` in batches of [CATALOG_BATCH_SIZE] (50) for native `iconArtwork`
   *    (`Placeholder.mill`) light+dark templates.
   * 2. Whenever `apps.apple.com` is in backoff, rate-limited, or omits IDs, immediately resolve all
   *    remaining missing IDs via bulk `itunes.apple.com/lookup` in chunks of [LOOKUP_BATCH_SIZE] (150).
   */
  suspend fun artworks(apps: List<AppleAppMatch>, options: AppleIconOptions): Map<String, AppleArtwork> {
    val result = linkedMapOf<String, AppleArtwork>()
    var lastFailure: Exception? = null
    val publicApps = apps.filter { it.id.matches(Regex("[0-9]{6,12}")) }
    require(publicApps.map { options.forApp(it).country }.distinct().size <= 1) {
      "Apple artwork batches must use one effective storefront"
    }
    val groups = publicApps.distinctBy { it.id }.groupBy { options.forApp(it).country }
    val additional = if (options.platform == ApplePlatform.MACOS) "mac" else "iphone"
    for ((country, countryApps) in groups) {
      val effective = options.copy(country = country)
      var catalogBlocked = catalogRetryAtMillis() > clockMillis()
      for (batch in countryApps.chunked(CATALOG_BATCH_SIZE)) {
        currentCoroutineContext().ensureActive()
        if (catalogBlocked) break
        try {
          val body = metadataRequest("https://$HOST_APPS/api/apps/v1/catalog/$country/apps?" +
            query(mapOf("ids" to batch.joinToString(",") { it.id }, "platform" to "web",
              "additionalPlatforms" to additional, "extend" to "iconArtwork",
              "fields[apps]" to "name,bundleId,artwork,iconArtwork", "l" to "en-US")))
          for (app in batch) {
            currentCoroutineContext().ensureActive()
            try { result[app.id] = parseArtwork(body, app, effective, clockMillis())
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (failure: Exception) { lastFailure = failure }
          }
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: Exception) {
          lastFailure = failure
          if (failure is AppleRequestException && (failure.status == 429 || failure.status == 503)) {
            catalogBlocked = true
          }
        }
      }
      val missing = countryApps.filter { it.id !in result }
      if (missing.isEmpty()) continue
      for (chunk in missing.chunked(LOOKUP_BATCH_SIZE)) {
        currentCoroutineContext().ensureActive()
        try {
          val body = metadataRequest("https://$HOST_ITUNES/lookup?" +
            query(mapOf("id" to chunk.joinToString(",") { it.id }, "country" to country,
              "entity" to options.platform.entity)))
          for (app in chunk) {
            currentCoroutineContext().ensureActive()
            try { result[app.id] = parseStandardArtwork(body, app, effective, clockMillis())
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (failure: Exception) {
              if (lastFailure !is AppleRequestException) lastFailure = failure
            }
          }
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: Exception) {
          if (failure is AppleRequestException || lastFailure !is AppleRequestException) lastFailure = failure
          if (failure is AppleRequestException && (failure.status == 429 || failure.status == 503)) break
        }
      }
    }
    if (result.isEmpty() && lastFailure != null) throw lastFailure
    return result
  }

  /** Downloads a validated Apple CDN image concurrently (up to [MAX_CONCURRENT_CDN] in flight). */
  suspend fun image(url: String): ByteArray {
    AppleIconPolicy.validateUrl(url, artwork = true)
    return cdnRequest(url)
  }

  private fun baseIntervalFor(host: String): Long {
    if (metadataIntervalMillis == 0L) return 0L
    return when (host) {
      HOST_ITUNES -> minOf(metadataIntervalMillis, DEFAULT_ITUNES_INTERVAL_MS)
      else -> metadataIntervalMillis
    }
  }

  private suspend fun metadataRequest(url: String): ByteArray {
    AppleIconPolicy.validateUrl(url)
    val host = URI(url).host
    val lock = hostMutexes.computeIfAbsent(host) { Mutex() }
    return lock.withLock {
      var retriedShort = false
      while (true) {
        checkBlocked(host)
        val interval = adaptiveDelay[host] ?: baseIntervalFor(host)
        if (interval > 0L) {
          delay(((nextMetadataAt[host] ?: 0L) - System.nanoTime() / 1_000_000).coerceAtLeast(0))
        }
        checkBlocked(host)
        try {
          val body = transport.get(url)
          recordSuccess(host)
          return@withLock body
        } catch (failure: AppleRequestException) {
          val now = clockMillis()
          // Apple's Daiquiri WAF often returns 429 with Retry-After: 7–8s.
          // Honor one short cooldown transparently in live mode before escalating backoff.
          val shortWait = failure.retryAtMillis - now
          if (!retriedShort && metadataIntervalMillis > 0L && failure.status == 429 &&
            shortWait in 1L..SHORT_RETRY_MAX_MS) {
            retriedShort = true
            delay(shortWait + 1_500L)
            continue
          }
          if (failure.status == 429 || failure.status == 503) {
            val deadline = recordRateLimit(host, failure)
            throw AppleRequestException(failure.status, deadline)
          }
          throw failure
        } finally {
          val nextInterval = adaptiveDelay[host] ?: baseIntervalFor(host)
          if (nextInterval > 0L) {
            nextMetadataAt[host] = System.nanoTime() / 1_000_000 + nextInterval
          }
        }
      }
      @Suppress("UNREACHABLE_CODE")
      throw IllegalStateException()
    }
  }

  private suspend fun cdnRequest(url: String): ByteArray {
    AppleIconPolicy.validateUrl(url, artwork = true)
    val host = URI(url).host
    return cdnSemaphore.withPermit {
      checkBlocked(host)
      try {
        val body = transport.get(url)
        recordSuccess(host)
        body
      } catch (failure: AppleRequestException) {
        if (failure.status == 429 || failure.status == 503) {
          val deadline = recordRateLimit(host, failure)
          throw AppleRequestException(failure.status, deadline)
        }
        throw failure
      }
    }
  }

  private fun checkBlocked(host: String) {
    val blocked = synchronized(stateLock) { backoffs[host]?.takeIf { it.retryAt > clockMillis() } }
    if (blocked != null) throw AppleRequestException(blocked.status, blocked.retryAt)
  }

  private fun recordSuccess(host: String) {
    val changed = synchronized(stateLock) { backoffs.remove(host) != null }
    if (changed) notifyBackoffChanged()
    val base = baseIntervalFor(host)
    if (base > 0L) {
      val streak = (consecutiveSuccesses[host] ?: 0) + 1
      if (streak >= 5) {
        consecutiveSuccesses[host] = 0
        val current = adaptiveDelay[host]
        if (current != null && current > base) {
          adaptiveDelay[host] = (current * 3 / 4).coerceAtLeast(base)
        }
      } else {
        consecutiveSuccesses[host] = streak
      }
    }
  }

  private fun recordRateLimit(host: String, failure: AppleRequestException): Long {
    consecutiveSuccesses[host] = 0
    val base = baseIntervalFor(host)
    if (base > 0L) {
      val current = adaptiveDelay[host] ?: base
      adaptiveDelay[host] = (current * 2).coerceAtMost(8_000L)
    }
    val deadline = synchronized(stateLock) {
      val now = clockMillis()
      val previous = backoffs[host]?.takeIf { it.retryAt >= now - MAX_BACKOFF_MILLIS }
      val strikes = ((previous?.strikes ?: 0) + 1).coerceAtMost(7)
      val exponential = (BACKOFF_BASE_MS shl (strikes - 1)).coerceAtMost(BACKOFF_MAX_MS)
      val retryAt = maxOf(now + exponential, failure.retryAtMillis)
        .coerceAtMost(now + MAX_BACKOFF_MILLIS)
      if (host !in backoffs && backoffs.size >= 16) {
        backoffs.entries.firstOrNull { it.value.retryAt <= now }?.let { backoffs.remove(it.key) }
      }
      backoffs[host] = Backoff(retryAt, strikes, failure.status)
      retryAt
    }
    notifyBackoffChanged()
    return deadline
  }

  companion object {
    const val HOST_APPS = "apps.apple.com"
    const val HOST_ITUNES = "itunes.apple.com"
    const val CATALOG_BATCH_SIZE = 50
    const val LOOKUP_BATCH_SIZE = 150
    const val BUNDLE_LOOKUP_BATCH_SIZE = 100
    const val DEFAULT_CATALOG_INTERVAL_MS = 2_200L
    const val DEFAULT_ITUNES_INTERVAL_MS = 550L
    const val BACKOFF_BASE_MS = 15_000L
    const val BACKOFF_MAX_MS = 10 * 60 * 1_000L
    private const val SHORT_RETRY_MAX_MS = 20_000L
    private const val MAX_CONCURRENT_CDN = 6

    private fun allowedHost(host: String): Boolean =
      host in listOf(HOST_APPS, HOST_ITUNES) ||
        host.matches(Regex("is[0-9]{1,2}-ssl\\.mzstatic\\.com"))

    private fun query(values: Map<String, String>): String = values.entries.joinToString("&") {
      "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}"
    }.replace("%2C", ",").replace("%5B", "[").replace("%5D", "]")

    internal fun parseSearchEntries(
      body: ByteArray,
      options: AppleIconOptions,
      now: Long,
      limit: Int = 20,
    ): List<AppleSearchEntry> {
      val results = JSONObject(String(body, Charsets.UTF_8)).getJSONArray("results")
      return buildList {
        for (index in 0 until minOf(results.length(), limit)) {
          val row = results.getJSONObject(index)
          if (options.platform == ApplePlatform.MACOS && row.optString("kind") != "mac-software") continue
          if (options.platform == ApplePlatform.IPADOS && (row.optJSONArray("supportedDevices")?.let { devices ->
              (0 until devices.length()).none { devices.optString(it).startsWith("iPad") }
            } ?: true)) continue
          val id = row.optString("trackId")
          if (!id.matches(Regex("[0-9]{6,12}"))) continue
          val match = AppleAppMatch(
            id = id,
            name = row.optString("trackName").take(200),
            publisher = row.optString("artistName").take(200),
            bundleId = row.optString("bundleId").take(200),
            country = options.country,
          )
          val fallback = runCatching {
            val url = row.optString("artworkUrl512", row.optString("artworkUrl100"))
            parseTemplateFromUrl(url, options)?.let { template ->
              AppleArtwork(match, template, now, fallback = true, limited = true)
            }
          }.getOrNull()
          add(AppleSearchEntry(match, fallback))
        }
      }.distinctBy { it.app.id }
    }

    private fun parseTemplateFromUrl(url: String, options: AppleIconOptions): String? {
      if (url.isBlank()) return null
      AppleIconPolicy.validateUrl(url, artwork = true)
      val uri = URI(url)
      if (!uri.path.substringAfterLast('/').matches(Regex("[0-9]+x[0-9]+[A-Za-z0-9.-]*\\.(jpg|jpeg|png|webp)"))) {
        return null
      }
      val template = url.substringBefore('?').substringBeforeLast('/') + "/{w}x{h}{c}.{f}"
      AppleIconPolicy.rendition(template, options, false)
      return template
    }

    internal fun parseArtwork(
      body: ByteArray,
      app: AppleAppMatch,
      options: AppleIconOptions,
      now: Long,
    ): AppleArtwork {
      val data = JSONObject(String(body, Charsets.UTF_8)).getJSONArray("data")
      val entry = (0 until data.length()).map { data.getJSONObject(it) }.singleOrNull {
        it.optString("id") == app.id
      } ?: throw IOException("Apple application unavailable")
      val attributes = entry.getJSONObject("attributes")
      val platform = attributes.getJSONObject("platformAttributes").optJSONObject(options.platform.attribute)
        ?: throw IOException("Apple platform unavailable")
      val extended = platform.optJSONObject("iconArtwork")
      val artwork = extended ?: platform.optJSONObject("artwork") ?: throw IOException("Apple artwork unavailable")
      val template = artwork.getString("url")
      AppleIconPolicy.rendition(template, options, false)
      return AppleArtwork(app.copy(name = attributes.optString("name", app.name)), template, now,
        fallback = extended == null, limited = extended == null)
    }

    internal fun parseStandardArtwork(
      body: ByteArray,
      app: AppleAppMatch,
      options: AppleIconOptions,
      now: Long,
    ): AppleArtwork {
      val results = JSONObject(String(body, Charsets.UTF_8)).getJSONArray("results")
      val entry = (0 until results.length()).map { results.getJSONObject(it) }
        .singleOrNull { it.optString("trackId") == app.id } ?: throw IOException("Apple app unavailable")
      if (options.platform == ApplePlatform.MACOS && entry.optString("kind") != "mac-software")
        throw IOException("Apple Mac app unavailable")
      if (options.platform == ApplePlatform.IPADOS) {
        val devices = entry.optJSONArray("supportedDevices") ?: throw IOException("Apple iPad app unavailable")
        if ((0 until devices.length()).none { devices.optString(it).startsWith("iPad") })
          throw IOException("Apple iPad app unavailable")
      }
      val url = entry.optString("artworkUrl512", entry.optString("artworkUrl100"))
      val template = parseTemplateFromUrl(url, options) ?: throw IllegalArgumentException("Invalid Apple artwork URL")
      return AppleArtwork(app.copy(name = entry.optString("trackName", app.name),
        publisher = entry.optString("artistName", app.publisher)), template, now, fallback = true, limited = true)
    }
  }
}
