package os.kei.hyper.home.data

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateCheckerTest {
  private class FakeTransport(
    private val apiResponses: ArrayDeque<() -> AppUpdateHttpResponse>,
    private val redirectResponse: () -> String? = { null },
  ) : AppUpdateTransport {
    val receivedEtags = mutableListOf<String?>()
    var redirectCalls = 0

    override suspend fun fetchLatestReleaseJson(url: String, etag: String?): AppUpdateHttpResponse {
      assertEquals(AppUpdateChecker.LATEST_RELEASE_API_URL, url)
      receivedEtags += etag
      return apiResponses.removeFirst().invoke()
    }

    override suspend fun resolveLatestTagRedirect(url: String): String? {
      assertEquals(AppUpdateChecker.LATEST_RELEASE_WEB_URL, url)
      redirectCalls++
      return redirectResponse()
    }
  }

  private fun sampleReleaseJson(
    tag: String = "v1.24.0",
    name: String? = "v1.24.0",
    body: String? = "## Highlights\n\n- Added update check",
    htmlUrl: String = "https://github.com/hosizoraru/KeiHome/releases/tag/$tag",
    publishedAt: String? = "2026-12-20T10:30:00Z",
    draft: Boolean = false,
    prerelease: Boolean = false,
    assetsJson: String = """[
      {
        "name": "checksums.txt",
        "state": "uploaded",
        "size": 128,
        "browser_download_url": "https://github.com/hosizoraru/KeiHome/releases/download/$tag/checksums.txt"
      },
      {
        "name": "KeiHome-$tag.apk",
        "state": "uploaded",
        "size": 55722436,
        "browser_download_url": "https://github.com/hosizoraru/KeiHome/releases/download/$tag/KeiHome-$tag.apk"
      }
    ]""",
  ): ByteArray {
    val nameField = if (name == null) "null" else "\"$name\""
    val bodyField = if (body == null) "null" else "\"${body.replace("\n", "\\n")}\""
    val publishedField = if (publishedAt == null) "null" else "\"$publishedAt\""
    return """
      {
        "tag_name": "$tag",
        "name": $nameField,
        "draft": $draft,
        "prerelease": $prerelease,
        "published_at": $publishedField,
        "html_url": "$htmlUrl",
        "body": $bodyField,
        "assets": $assetsJson
      }
    """.trimIndent().toByteArray(Charsets.UTF_8)
  }

  @Test
  fun detectsNewerGitHubLatestReleaseAndSelectsApkAsset() = runTest {
    val transport = FakeTransport(
      ArrayDeque(
        listOf {
          AppUpdateHttpResponse(
            statusCode = 200,
            body = sampleReleaseJson(tag = "v1.24.0"),
            etag = "W/\"abc\"",
            rateLimitRemaining = 59,
          )
        },
      ),
    )
    val checker = AppUpdateChecker(transport = transport, clockMillis = { 1000L })

    val outcome = checker.check("1.23.0+g310e528.b1493")
    assertTrue(outcome is AppUpdateCheckOutcome.Success)
    val success = outcome as AppUpdateCheckOutcome.Success
    assertEquals(AppUpdateAvailability.UPDATE_AVAILABLE, success.availability)
    assertEquals(ReleaseVersion(1, 23, 0), success.currentVersion)
    assertEquals(ReleaseVersion(1, 24, 0), success.release.version)
    assertEquals("v1.24.0", success.release.tagName)
    assertEquals("2026-12-20", success.release.publishedDate)
    assertEquals("## Highlights\n\n- Added update check", success.release.body)
    assertFalse(success.release.fromRedirectFallback)
    assertNotNull(success.release.apkAsset)
    assertEquals("KeiHome-v1.24.0.apk", success.release.apkAsset?.name)
    assertEquals(55722436L, success.release.apkAsset?.sizeBytes)
    assertEquals(
      "https://github.com/hosizoraru/KeiHome/releases/download/v1.24.0/KeiHome-v1.24.0.apk",
      success.release.apkAsset?.downloadUrl,
    )
  }

  @Test
  fun detectsUpToDateAndAheadOfLatestVersions() = runTest {
    val transport = FakeTransport(
      ArrayDeque(
        listOf(
          { AppUpdateHttpResponse(statusCode = 200, body = sampleReleaseJson(tag = "v1.23.0"), etag = "W/\"123\"") },
          { AppUpdateHttpResponse(statusCode = 304, etag = "W/\"123\"") },
        ),
      ),
    )
    var now = 1000L
    val checker = AppUpdateChecker(transport = transport, clockMillis = { now })

    val same = checker.check("1.23.0+gabcdef.b1493") as AppUpdateCheckOutcome.Success
    assertEquals(AppUpdateAvailability.UP_TO_DATE, same.availability)

    now = 2000L
    val ahead = checker.check("1.24.0+gabcdef.b1500") as AppUpdateCheckOutcome.Success
    assertEquals(AppUpdateAvailability.AHEAD_OF_LATEST, ahead.availability)
    assertEquals(2000L, ahead.checkedAtMillis)
    assertEquals(listOf(null, "W/\"123\""), transport.receivedEtags)
  }

  @Test
  fun fallsBackToPublicRedirectWhenApiIsRateLimited() = runTest {
    val transport = FakeTransport(
      apiResponses = ArrayDeque(
        listOf { AppUpdateHttpResponse(statusCode = 403, rateLimitRemaining = 0) },
      ),
      redirectResponse = { "https://github.com/hosizoraru/KeiHome/releases/tag/v1.25.1" },
    )
    val checker = AppUpdateChecker(transport = transport, clockMillis = { 5000L })

    val outcome = checker.check("1.23.0") as AppUpdateCheckOutcome.Success
    assertEquals(1, transport.redirectCalls)
    assertEquals(AppUpdateAvailability.UPDATE_AVAILABLE, outcome.availability)
    assertEquals("v1.25.1", outcome.release.tagName)
    assertEquals("https://github.com/hosizoraru/KeiHome/releases/tag/v1.25.1", outcome.release.htmlUrl)
    assertTrue(outcome.release.fromRedirectFallback)
    assertNull(outcome.release.apkAsset)
    assertEquals("", outcome.release.body)
  }

  @Test
  fun reportsRateLimitedWhenBothApiAndRedirectFallbackFail() = runTest {
    val transport = FakeTransport(
      apiResponses = ArrayDeque(
        listOf { AppUpdateHttpResponse(statusCode = 429, rateLimitRemaining = 0) },
      ),
      redirectResponse = { throw IOException("timeout") },
    )
    val checker = AppUpdateChecker(transport = transport, clockMillis = { 5000L })

    val outcome = checker.check("1.23.0") as AppUpdateCheckOutcome.Failure
    assertEquals(AppUpdateFailureKind.RATE_LIMITED, outcome.kind)
    assertEquals(429, outcome.httpStatus)
  }

  @Test
  fun classifiesNetworkNoReleaseHttpAndInvalidResponses() = runTest {
    val checkerNetwork = AppUpdateChecker(
      transport = FakeTransport(ArrayDeque(listOf { throw IOException("offline") })),
    )
    assertEquals(
      AppUpdateFailureKind.NETWORK,
      (checkerNetwork.check("1.23.0") as AppUpdateCheckOutcome.Failure).kind,
    )

    val checker404 = AppUpdateChecker(
      transport = FakeTransport(ArrayDeque(listOf { AppUpdateHttpResponse(statusCode = 404) })),
    )
    assertEquals(
      AppUpdateFailureKind.NO_RELEASE,
      (checker404.check("1.23.0") as AppUpdateCheckOutcome.Failure).kind,
    )

    val checker502 = AppUpdateChecker(
      transport = FakeTransport(ArrayDeque(listOf { AppUpdateHttpResponse(statusCode = 502) })),
    )
    val failure502 = checker502.check("1.23.0") as AppUpdateCheckOutcome.Failure
    assertEquals(AppUpdateFailureKind.HTTP_ERROR, failure502.kind)
    assertEquals(502, failure502.httpStatus)

    val checker403NonRateLimit = AppUpdateChecker(
      transport = FakeTransport(
        apiResponses = ArrayDeque(listOf { AppUpdateHttpResponse(statusCode = 403, rateLimitRemaining = 59) }),
        redirectResponse = { null },
      ),
    )
    val failure403 = checker403NonRateLimit.check("1.23.0") as AppUpdateCheckOutcome.Failure
    assertEquals(AppUpdateFailureKind.HTTP_ERROR, failure403.kind)
    assertEquals(403, failure403.httpStatus)

    val checkerPrerelease = AppUpdateChecker(
      transport = FakeTransport(
        ArrayDeque(listOf { AppUpdateHttpResponse(statusCode = 200, body = sampleReleaseJson(prerelease = true)) }),
      ),
    )
    assertEquals(
      AppUpdateFailureKind.INVALID_RESPONSE,
      (checkerPrerelease.check("1.23.0") as AppUpdateCheckOutcome.Failure).kind,
    )
  }

  @Test
  fun handlesJsonNullFieldsAndSanitizesUntrustedUrls() {
    val parsed = AppUpdateChecker.parseLatestReleaseJson(
      sampleReleaseJson(
        tag = "v1.24.0",
        name = null,
        body = null,
        publishedAt = null,
        htmlUrl = "https://evil.example/phish",
        assetsJson = """[
          {
            "name": "KeiHome-v1.24.0.apk",
            "state": "uploaded",
            "size": 1000,
            "browser_download_url": "https://evil.example/KeiHome-v1.24.0.apk"
          }
        ]""",
      ),
    )
    assertNotNull(parsed)
    assertEquals("v1.24.0", parsed!!.title)
    assertEquals("", parsed.body)
    assertNull(parsed.publishedAt)
    assertEquals("https://github.com/hosizoraru/KeiHome/releases/tag/v1.24.0", parsed.htmlUrl)
    assertNull(parsed.apkAsset)
  }

  @Test
  fun rejectsMalformedAndPathTraversalTags() {
    assertNull(AppUpdateChecker.parseLatestReleaseJson(sampleReleaseJson(tag = "v1.24.0+../../evil")))
    assertNull(AppUpdateChecker.parseRedirectLocation("https://github.com/hosizoraru/KeiHome/releases"))
    assertNull(AppUpdateChecker.parseRedirectLocation("https://evil.example/hosizoraru/KeiHome/releases/tag/v1.24.0"))
    assertNull(AppUpdateChecker.parseRedirectLocation("https://github.com/hosizoraru/KeiHome/releases/tag/v1.24.0/extra"))
  }

  @Test
  fun rethrowsCancellationExceptionInsteadOfSwallowingAsNetworkError() = runTest {
    val checker = AppUpdateChecker(
      transport = FakeTransport(ArrayDeque(listOf { throw CancellationException("cancelled") })),
    )
    var caught = false
    try {
      checker.check("1.23.0")
    } catch (_: CancellationException) {
      caught = true
    }
    assertTrue(caught)
  }
}
