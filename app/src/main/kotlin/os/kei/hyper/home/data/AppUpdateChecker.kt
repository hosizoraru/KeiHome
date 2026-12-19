package os.kei.hyper.home.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import os.kei.hyper.home.BuildConfig

internal enum class AppUpdateAvailability {
  UPDATE_AVAILABLE,
  UP_TO_DATE,
  AHEAD_OF_LATEST,
}

internal enum class AppUpdateFailureKind {
  NETWORK,
  RATE_LIMITED,
  NO_RELEASE,
  HTTP_ERROR,
  INVALID_RESPONSE,
}

internal data class GitHubReleaseAsset(
  val name: String,
  val downloadUrl: String,
  val sizeBytes: Long?,
)

internal data class GitHubLatestRelease(
  val tagName: String,
  val version: ReleaseVersion,
  val title: String,
  val body: String,
  val htmlUrl: String,
  val publishedAt: String?,
  val apkAsset: GitHubReleaseAsset?,
  val fromRedirectFallback: Boolean = false,
) {
  val publishedDate: String?
    get() = publishedAt?.let { timestamp ->
      runCatching {
        OffsetDateTime.parse(timestamp).toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
      }.getOrNull()
    }
}

internal sealed interface AppUpdateCheckOutcome {
  val checkedAtMillis: Long

  data class Success(
    val release: GitHubLatestRelease,
    val currentVersion: ReleaseVersion,
    val availability: AppUpdateAvailability,
    override val checkedAtMillis: Long,
  ) : AppUpdateCheckOutcome

  data class Failure(
    val kind: AppUpdateFailureKind,
    val httpStatus: Int? = null,
    override val checkedAtMillis: Long,
  ) : AppUpdateCheckOutcome
}

internal data class AppUpdateHttpResponse(
  val statusCode: Int,
  val body: ByteArray = ByteArray(0),
  val etag: String? = null,
  val rateLimitRemaining: Int? = null,
)

internal interface AppUpdateTransport {
  suspend fun fetchLatestReleaseJson(url: String, etag: String?): AppUpdateHttpResponse
  suspend fun resolveLatestTagRedirect(url: String): String?
}

/**
 * Bounded HTTPS transport for checking GitHub Latest releases without external client libraries.
 * Supports gzip, ETag conditional requests (304), cancellation-safe socket teardown, and
 * strict host/path validation for both api.github.com and github.com fallback redirects.
 */
internal class GitHubAppUpdateTransport(
  private val userAgent: String = "KeiHome/${BuildConfig.VERSION_NAME.substringBefore('+')}",
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AppUpdateTransport {
  override suspend fun fetchLatestReleaseJson(url: String, etag: String?): AppUpdateHttpResponse {
    try {
      return withTimeout(REQUEST_TIMEOUT_MS) { fetchApi(url, etag) }
    } catch (failure: TimeoutCancellationException) {
      currentCoroutineContext().ensureActive()
      throw IOException("GitHub release check timed out", failure)
    }
  }

  override suspend fun resolveLatestTagRedirect(url: String): String? {
    try {
      return withTimeout(REDIRECT_TIMEOUT_MS) { fetchRedirectLocation(url) }
    } catch (failure: TimeoutCancellationException) {
      currentCoroutineContext().ensureActive()
      throw IOException("GitHub redirect fallback timed out", failure)
    }
  }

  private suspend fun fetchApi(url: String, etag: String?): AppUpdateHttpResponse = withContext(ioDispatcher) {
    var next = url
    repeat(3) {
      validateApiUrl(next)
      val connection = URI(next).toURL().openConnection() as HttpURLConnection
      connection.requestMethod = "GET"
      connection.instanceFollowRedirects = false
      connection.connectTimeout = CONNECT_TIMEOUT_MS
      connection.readTimeout = READ_TIMEOUT_MS
      connection.setRequestProperty("User-Agent", userAgent)
      connection.setRequestProperty("Accept", "application/vnd.github+json")
      connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
      connection.setRequestProperty("Accept-Encoding", "gzip")
      if (!etag.isNullOrBlank()) {
        connection.setRequestProperty("If-None-Match", etag)
      }
      val result = coroutineScope {
        val closer = launch(ioDispatcher, start = CoroutineStart.UNDISPATCHED) {
          try {
            awaitCancellation()
          } finally {
            connection.disconnect()
          }
        }
        try {
          currentCoroutineContext().ensureActive()
          val code = connection.responseCode
          if (code in REDIRECT_CODES) {
            val location = connection.getHeaderField("Location") ?: throw IOException("Missing redirect location")
            next = URI(next).resolve(location).toString()
            null
          } else {
            val responseEtag = connection.getHeaderField("ETag")?.trim()?.takeIf(String::isNotEmpty)
            val remaining = connection.getHeaderField("X-RateLimit-Remaining")?.trim()?.toIntOrNull()
            if (code == 304) {
              AppUpdateHttpResponse(statusCode = 304, etag = responseEtag ?: etag, rateLimitRemaining = remaining)
            } else if (code != 200) {
              AppUpdateHttpResponse(statusCode = code, etag = responseEtag, rateLimitRemaining = remaining)
            } else {
              val gzipped = connection.contentEncoding.equals("gzip", ignoreCase = true)
              if (!gzipped && connection.contentLengthLong > MAX_RESPONSE_BYTES) {
                throw IOException("GitHub release response too large")
              }
              val rawStream = connection.inputStream
              val stream = if (gzipped) GZIPInputStream(rawStream) else rawStream
              val bytes = stream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                  currentCoroutineContext().ensureActive()
                  val count = input.read(buffer)
                  if (count < 0) break
                  if (output.size() + count > MAX_RESPONSE_BYTES) {
                    throw IOException("GitHub release response too large")
                  }
                  output.write(buffer, 0, count)
                }
                output.toByteArray()
              }
              AppUpdateHttpResponse(
                statusCode = code,
                body = bytes,
                etag = responseEtag,
                rateLimitRemaining = remaining,
              )
            }
          }
        } finally {
          closer.cancel()
          connection.disconnect()
        }
      }
      if (result != null) return@withContext result
    }
    throw IOException("Too many GitHub API redirects")
  }

  private suspend fun fetchRedirectLocation(url: String): String? = withContext(ioDispatcher) {
    validateWebUrl(url)
    for (method in listOf("HEAD", "GET")) {
      val connection = URI(url).toURL().openConnection() as HttpURLConnection
      connection.requestMethod = method
      connection.instanceFollowRedirects = false
      connection.connectTimeout = CONNECT_TIMEOUT_MS
      connection.readTimeout = READ_TIMEOUT_MS
      connection.setRequestProperty("User-Agent", userAgent)
      val outcome = coroutineScope {
        val closer = launch(ioDispatcher, start = CoroutineStart.UNDISPATCHED) {
          try {
            awaitCancellation()
          } finally {
            connection.disconnect()
          }
        }
        try {
          currentCoroutineContext().ensureActive()
          val code = connection.responseCode
          when {
            code in REDIRECT_CODES -> {
              val location = connection.getHeaderField("Location")?.trim()?.takeIf(String::isNotEmpty)
              location?.let { URI(url).resolve(it).toString() } to true
            }
            code == 405 && method == "HEAD" -> null to false
            else -> null to true
          }
        } finally {
          closer.cancel()
          connection.disconnect()
        }
      }
      if (outcome.second) return@withContext outcome.first
    }
    null
  }

  companion object {
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val REQUEST_TIMEOUT_MS = 20_000L
    private const val REDIRECT_TIMEOUT_MS = 12_000L
    private const val MAX_RESPONSE_BYTES = 512 * 1024
    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

    internal fun validateApiUrl(url: String) {
      val uri = URI(url)
      val path = uri.path.orEmpty()
      val validPath = path.startsWith("/repos/${AppUpdateChecker.REPO_PATH}/") || path.startsWith("/repositories/")
      require(uri.scheme.equals("https", ignoreCase = true) &&
        uri.host.equals("api.github.com", ignoreCase = true) && validPath) {
        "Untrusted GitHub API URL"
      }
    }

    internal fun validateWebUrl(url: String) {
      val uri = URI(url)
      val path = uri.path.orEmpty()
      require(uri.scheme.equals("https", ignoreCase = true) &&
        uri.host.equals("github.com", ignoreCase = true) &&
        path.startsWith("/${AppUpdateChecker.REPO_PATH}/")) {
        "Untrusted GitHub web URL"
      }
    }
  }
}

/**
 * Checks the repository's GitHub Latest release against the currently installed version.
 * Caches the latest ETag + parsed release in memory for the current session so repeated checks
 * receive HTTP 304 without consuming GitHub's unauthenticated API rate limit, and gracefully falls
 * back to the public web redirect when api.github.com is rate-limited.
 */
internal class AppUpdateChecker(
  private val transport: AppUpdateTransport = GitHubAppUpdateTransport(),
  private val clockMillis: () -> Long = System::currentTimeMillis,
) {
  private val cacheLock = Any()
  private var cachedEtag: String? = null
  private var cachedRelease: GitHubLatestRelease? = null

  suspend fun check(currentVersionName: String = BuildConfig.VERSION_NAME): AppUpdateCheckOutcome {
    val now = clockMillis()
    val current = parseVersion(currentVersionName)
      ?: return AppUpdateCheckOutcome.Failure(AppUpdateFailureKind.INVALID_RESPONSE, checkedAtMillis = now)
    val (etag, previousRelease) = synchronized(cacheLock) { cachedEtag to cachedRelease }
    val response = try {
      transport.fetchLatestReleaseJson(LATEST_RELEASE_API_URL, etag)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      return AppUpdateCheckOutcome.Failure(AppUpdateFailureKind.NETWORK, checkedAtMillis = clockMillis())
    }

    when (response.statusCode) {
      304 -> {
        if (previousRelease != null) {
          return successOutcome(previousRelease, current, clockMillis())
        }
        // Cache missed despite 304: re-fetch unconditionally once.
        val fresh = try {
          transport.fetchLatestReleaseJson(LATEST_RELEASE_API_URL, etag = null)
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (_: Exception) {
          return AppUpdateCheckOutcome.Failure(AppUpdateFailureKind.NETWORK, checkedAtMillis = clockMillis())
        }
        return handleApiResponse(fresh, current)
      }
      else -> return handleApiResponse(response, current)
    }
  }

  private suspend fun handleApiResponse(
    response: AppUpdateHttpResponse,
    current: ReleaseVersion,
  ): AppUpdateCheckOutcome {
    val checkedAt = clockMillis()
    return when (response.statusCode) {
      200 -> {
        val parsed = parseLatestReleaseJson(response.body)
          ?: return AppUpdateCheckOutcome.Failure(
            AppUpdateFailureKind.INVALID_RESPONSE,
            httpStatus = 200,
            checkedAtMillis = checkedAt,
          )
        synchronized(cacheLock) {
          cachedEtag = response.etag
          cachedRelease = parsed
        }
        successOutcome(parsed, current, checkedAt)
      }
      404 -> AppUpdateCheckOutcome.Failure(
        AppUpdateFailureKind.NO_RELEASE,
        httpStatus = 404,
        checkedAtMillis = checkedAt,
      )
      403, 429 -> {
        // Unauthenticated GitHub API shares a 60 req/hr/IP quota; fall back to the public
        // /releases/latest redirect so users on shared IPs still get an accurate version check.
        val fallback = tryRedirectFallback()
        if (fallback != null) {
          successOutcome(fallback, current, clockMillis())
        } else {
          val kind = if (response.statusCode == 429 || response.rateLimitRemaining == 0 || response.statusCode == 403) {
            AppUpdateFailureKind.RATE_LIMITED
          } else {
            AppUpdateFailureKind.HTTP_ERROR
          }
          AppUpdateCheckOutcome.Failure(kind, httpStatus = response.statusCode, checkedAtMillis = clockMillis())
        }
      }
      else -> AppUpdateCheckOutcome.Failure(
        AppUpdateFailureKind.HTTP_ERROR,
        httpStatus = response.statusCode,
        checkedAtMillis = checkedAt,
      )
    }
  }

  private suspend fun tryRedirectFallback(): GitHubLatestRelease? {
    val location = try {
      transport.resolveLatestTagRedirect(LATEST_RELEASE_WEB_URL)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      return null
    } ?: return null
    return parseRedirectLocation(location)
  }

  private fun successOutcome(
    release: GitHubLatestRelease,
    current: ReleaseVersion,
    checkedAtMillis: Long,
  ): AppUpdateCheckOutcome.Success {
    val availability = compareVersions(current = current, remote = release.version)
    return AppUpdateCheckOutcome.Success(
      release = release,
      currentVersion = current,
      availability = availability,
      checkedAtMillis = checkedAtMillis,
    )
  }

  companion object {
    const val REPO_PATH = "hosizoraru/KeiHome"
    const val REPO_WEB_URL = "https://github.com/$REPO_PATH"
    const val LATEST_RELEASE_API_URL = "https://api.github.com/repos/$REPO_PATH/releases/latest"
    const val LATEST_RELEASE_WEB_URL = "$REPO_WEB_URL/releases/latest"
    private const val RELEASES_TAG_PREFIX = "$REPO_WEB_URL/releases/tag/"
    private const val RELEASES_DOWNLOAD_PREFIX = "$REPO_WEB_URL/releases/download/"

    internal fun parseVersion(raw: String): ReleaseVersion? {
      val trimmed = raw.trim()
      if (trimmed.isEmpty()) return null
      val withoutPrefix = if (trimmed.startsWith('v') || trimmed.startsWith('V')) {
        trimmed.substring(1)
      } else {
        trimmed
      }
      return ReleaseVersion.parse(withoutPrefix)
    }

    internal fun compareVersions(current: ReleaseVersion, remote: ReleaseVersion): AppUpdateAvailability {
      val diff = remote.compareTo(current)
      return when {
        diff > 0 -> AppUpdateAvailability.UPDATE_AVAILABLE
        diff == 0 -> AppUpdateAvailability.UP_TO_DATE
        else -> AppUpdateAvailability.AHEAD_OF_LATEST
      }
    }

    private val SAFE_TAG_PATTERN = Regex("[vV]?[0-9]+\\.[0-9]+\\.[0-9]+")

    private fun JSONObject.optNonNullString(key: String): String =
      if (isNull(key)) "" else optString(key, "").trim()

    internal fun parseLatestReleaseJson(bytes: ByteArray): GitHubLatestRelease? {
      if (bytes.isEmpty()) return null
      return runCatching {
        val json = JSONObject(String(bytes, Charsets.UTF_8))
        if (json.optBoolean("draft", false) || json.optBoolean("prerelease", false)) return null
        val tag = json.optNonNullString("tag_name")
        if (!SAFE_TAG_PATTERN.matches(tag)) return null
        val version = parseVersion(tag) ?: return null
        val title = json.optNonNullString("name").ifEmpty { tag }
        val body = json.optNonNullString("body").replace("\r\n", "\n").trim()
        val rawHtmlUrl = json.optNonNullString("html_url")
        val htmlUrl = sanitizeReleaseHtmlUrl(rawHtmlUrl, tag)
        val publishedAt = json.optNonNullString("published_at").takeIf(String::isNotEmpty)
        val apkAsset = selectApkAsset(json.optJSONArray("assets"))
        GitHubLatestRelease(
          tagName = tag,
          version = version,
          title = title,
          body = body,
          htmlUrl = htmlUrl,
          publishedAt = publishedAt,
          apkAsset = apkAsset,
          fromRedirectFallback = false,
        )
      }.getOrNull()
    }

    internal fun parseRedirectLocation(location: String): GitHubLatestRelease? {
      val trimmed = location.trim()
      if (!trimmed.startsWith(RELEASES_TAG_PREFIX)) return null
      val tag = trimmed.removePrefix(RELEASES_TAG_PREFIX)
        .substringBefore('?')
        .substringBefore('#')
        .trimEnd('/')
        .trim()
      if (!SAFE_TAG_PATTERN.matches(tag)) return null
      val version = parseVersion(tag) ?: return null
      return GitHubLatestRelease(
        tagName = tag,
        version = version,
        title = tag,
        body = "",
        htmlUrl = "$RELEASES_TAG_PREFIX$tag",
        publishedAt = null,
        apkAsset = null,
        fromRedirectFallback = true,
      )
    }

    internal fun sanitizeReleaseHtmlUrl(rawUrl: String, tagName: String): String {
      val fallback = "$RELEASES_TAG_PREFIX$tagName"
      if (rawUrl.isEmpty()) return fallback
      val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return fallback
      val valid = uri.scheme.equals("https", ignoreCase = true) &&
        uri.host.equals("github.com", ignoreCase = true) &&
        uri.path?.startsWith("/$REPO_PATH/releases/", ignoreCase = false) == true
      return if (valid) rawUrl else fallback
    }

    internal fun selectApkAsset(assets: JSONArray?): GitHubReleaseAsset? {
      if (assets == null || assets.length() == 0) return null
      val candidates = buildList {
        for (index in 0 until assets.length()) {
          val item = assets.optJSONObject(index) ?: continue
          val name = item.optNonNullString("name")
          if (!name.endsWith(".apk", ignoreCase = true)) continue
          val state = item.optNonNullString("state")
          if (state.isNotEmpty() && !state.equals("uploaded", ignoreCase = true)) continue
          val downloadUrl = item.optNonNullString("browser_download_url")
          if (!isTrustedDownloadUrl(downloadUrl)) continue
          val size = item.optLong("size", -1L).takeIf { it > 0L }
          add(GitHubReleaseAsset(name = name, downloadUrl = downloadUrl, sizeBytes = size))
        }
      }
      if (candidates.isEmpty()) return null
      return candidates.firstOrNull { it.name.lowercase(Locale.ROOT).contains("keihome") } ?: candidates.first()
    }

    private fun isTrustedDownloadUrl(url: String): Boolean {
      if (!url.startsWith(RELEASES_DOWNLOAD_PREFIX)) return false
      val uri = runCatching { URI(url) }.getOrNull() ?: return false
      return uri.scheme.equals("https", ignoreCase = true) &&
        uri.host.equals("github.com", ignoreCase = true) &&
        uri.path?.startsWith("/$REPO_PATH/releases/download/", ignoreCase = false) == true
    }
  }
}
