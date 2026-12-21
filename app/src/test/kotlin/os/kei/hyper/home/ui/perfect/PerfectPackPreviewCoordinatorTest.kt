package os.kei.hyper.home.ui.perfect

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackFormat
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.iconpack.perfect.PerfectIconOptions

class PerfectPackPreviewCoordinatorTest {
  private fun dummyDescriptor(id: String, file: File) = IconPackDescriptor(
    id = id,
    displayName = "default",
    format = IconPackFormat.MIUI_ICONS,
    source = IconPackSource.Generated(file, "digest", 0L),
    entries = emptyList(),
  )

  @Test
  fun `invalidate cancels in-flight preview, cleans temp scratch file, and blocks stale commit`() = runBlocking {
    val dir = Files.createTempDirectory("perfect-preview-test").toFile()
    try {
      val started = CompletableDeferred<File>()
      val release = CompletableDeferred<Unit>()
      var loading = false
      var finishedCalled = false

      val coordinator = PerfectPackPreviewCoordinator(
        scope = this,
        cacheDir = dir,
        buildDescriptor = { _, scratch ->
          started.complete(scratch)
          release.await()
          dummyDescriptor("stale", scratch)
        },
        ioDispatcher = Dispatchers.Default,
      )

      val job = coordinator.load(
        options = PerfectIconOptions(style = "HyperOS4"),
        sourceHash = "hash-1",
        ready = true,
        refresh = true,
        onStartLoading = { loading = true },
        onFinished = { isCurrent -> if (isCurrent()) finishedCalled = true },
      )
      val scratch = started.await()
      assertTrue(loading)
      assertTrue(scratch.exists())

      coordinator.invalidate { loading = false }
      release.complete(Unit)
      job?.join()

      assertFalse(loading)
      assertFalse(finishedCalled)
      assertFalse(coordinator.state.value.loading)
      assertNull(coordinator.state.value.pack)
      assertFalse(scratch.exists())
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun `cancellation still clears loading flag via NonCancellable`() = runBlocking {
    val dir = Files.createTempDirectory("perfect-preview-cancel").toFile()
    try {
      val started = CompletableDeferred<Unit>()
      var loading = false
      var finishedCount = 0

      val coordinator = PerfectPackPreviewCoordinator(
        scope = this,
        cacheDir = dir,
        buildDescriptor = { _, scratch ->
          started.complete(Unit)
          CompletableDeferred<Unit>().await()
          dummyDescriptor("never", scratch)
        },
        ioDispatcher = Dispatchers.Default,
      )

      val job = coordinator.load(
        options = PerfectIconOptions(),
        sourceHash = "hash-cancel",
        ready = true,
        refresh = true,
        onStartLoading = { loading = true },
        onFinished = { isCurrent ->
          if (isCurrent()) {
            finishedCount++
            loading = false
          }
        },
      )
      started.await()
      job?.cancel()
      job?.join()

      assertFalse(loading)
      assertEquals(1, finishedCount)
      assertFalse(coordinator.state.value.loading)
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun `rapid overlapping loads allocate distinct scratch files`() = runBlocking {
    val dir = Files.createTempDirectory("perfect-preview-distinct").toFile()
    try {
      val seen = CopyOnWriteArrayList<File>()
      val firstStarted = CompletableDeferred<Unit>()
      val releaseFirst = CompletableDeferred<Unit>()
      var count = 0

      val coordinator = PerfectPackPreviewCoordinator(
        scope = this,
        cacheDir = dir,
        buildDescriptor = { _, scratch ->
          seen += scratch
          if (++count == 1) {
            firstStarted.complete(Unit)
            releaseFirst.await()
          }
          dummyDescriptor("pack-$count", scratch)
        },
        ioDispatcher = Dispatchers.Default,
      )

      val job1 = coordinator.load(
        options = PerfectIconOptions(style = "A"),
        sourceHash = "h1",
        ready = true,
        refresh = true,
        onStartLoading = {},
        onFinished = { _ -> },
      )
      firstStarted.await()
      val job2 = coordinator.load(
        options = PerfectIconOptions(style = "B"),
        sourceHash = "h2",
        ready = true,
        refresh = true,
        onStartLoading = {},
        onFinished = { _ -> },
      )
      releaseFirst.complete(Unit)
      job1?.join()
      job2?.join()

      assertEquals(2, seen.size)
      assertNotEquals(seen[0].name, seen[1].name)
      assertEquals("pack-2", coordinator.state.value.pack?.id)
      assertTrue(dir.listFiles().orEmpty().isEmpty())
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test fun installedAppLabelsPrefersPersonalProfileAndMapsNativeActivityNames() {
    val capabilities = listOf(
      os.kei.hyper.home.data.InstalledIconCapability(
        label = "Work App",
        packageName = "com.example.chat",
        userId = 10L,
        personalProfile = false,
        nightMode = os.kei.hyper.home.data.IconCapabilityStatus.UNKNOWN,
        monochrome = os.kei.hyper.home.data.IconCapabilityStatus.UNKNOWN,
        componentName = "com.example.chat.MainActivity",
      ),
      os.kei.hyper.home.data.InstalledIconCapability(
        label = "Personal Chat",
        packageName = "com.example.chat",
        userId = 0L,
        personalProfile = true,
        nightMode = os.kei.hyper.home.data.IconCapabilityStatus.DETECTED,
        monochrome = os.kei.hyper.home.data.IconCapabilityStatus.NOT_DETECTED,
        componentName = "com.example.chat.MainActivity",
      ),
      os.kei.hyper.home.data.InstalledIconCapability(
        label = "Foreign Alias",
        packageName = "com.example.alias",
        userId = 0L,
        personalProfile = true,
        nightMode = os.kei.hyper.home.data.IconCapabilityStatus.DETECTED,
        monochrome = os.kei.hyper.home.data.IconCapabilityStatus.NOT_DETECTED,
        componentName = "org.other.LaunchActivity",
      ),
    )
    val labels = installedAppLabels(capabilities)
    assertEquals("Personal Chat", labels["com.example.chat"])
    assertEquals("Personal Chat", labels["com.example.chat.MainActivity"])
    assertEquals("Foreign Alias", labels["com.example.alias"])
    assertEquals("Foreign Alias", labels["com.example.alias#org.other.LaunchActivity"])
    org.junit.Assert.assertNull(labels["com.example.missing"])
  }

  @Test fun perfectFallbackRecoveryNormalizesStylesAndFormatsImportFailures() {
    assertEquals("default", normalizePerfectStyleKey(""))
    assertEquals("default", normalizePerfectStyleKey("default"))
    assertEquals("HyperOS4", normalizePerfectStyleKey("HyperOS4"))

    for (nativeFallback in os.kei.hyper.home.data.SystemIconFallback.entries) {
      org.junit.Assert.assertNull(affectedPerfectCompletionStyle(nativeFallback, null))
      org.junit.Assert.assertNull(affectedPerfectCompletionStyle(nativeFallback, setOf("HyperOS4")))
    }
    val hyperOs4 = os.kei.hyper.home.data.SystemIconFallback.perfect("HyperOS4")
    assertEquals("HyperOS4", affectedPerfectCompletionStyle(hyperOs4, null))
    assertEquals("HyperOS4", affectedPerfectCompletionStyle(hyperOs4, setOf("HyperOS4")))
    assertEquals("HyperOS4", affectedPerfectCompletionStyle(hyperOs4, setOf("OriginOS", "HyperOS4")))
    org.junit.Assert.assertNull(affectedPerfectCompletionStyle(hyperOs4, setOf("OriginOS")))
    org.junit.Assert.assertNull(affectedPerfectCompletionStyle(hyperOs4, emptySet()))

    val defaultPerfect = os.kei.hyper.home.data.SystemIconFallback.perfect("default")
    assertEquals("default", affectedPerfectCompletionStyle(defaultPerfect, null))
    assertEquals("default", affectedPerfectCompletionStyle(defaultPerfect, setOf("")))
    assertEquals("default", affectedPerfectCompletionStyle(defaultPerfect, setOf("default")))
    org.junit.Assert.assertNull(affectedPerfectCompletionStyle(defaultPerfect, setOf("HyperOS4")))

    for (reason in listOf(
      os.kei.hyper.home.iconpack.perfect.PerfectFallbackUnavailableReason.MISSING_RESOURCES,
      os.kei.hyper.home.iconpack.perfect.PerfectFallbackUnavailableReason.STYLE_NOT_DOWNLOADED,
      os.kei.hyper.home.iconpack.perfect.PerfectFallbackUnavailableReason.CORRUPT_SOURCE,
    )) {
      val rootCause = os.kei.hyper.home.iconpack.perfect.PerfectFallbackUnavailableException(
        "HyperOS4",
        reason,
        "Perfect Icons local resources are unavailable",
        java.nio.file.NoSuchFileException("/data/user/0/os.kei.hyper.home/files/perfect-icons/catalog.json"),
      )
      val wrapped = IllegalStateException("outer wrapper", rootCause)
      org.junit.Assert.assertSame(rootCause, os.kei.hyper.home.ui.main.findPerfectFallbackUnavailable(wrapped))
      val formatted = os.kei.hyper.home.ui.main.formatImportFailureMessage(
        failure = wrapped,
        formatUnavailable = { style -> "unavailable:$style" },
        formatChanged = { "changed" },
        fallback = { "fallback:${it.message}" },
      )
      assertEquals("unavailable:HyperOS4", formatted)
    }

    val changed = RuntimeException(
      "wrapped",
      os.kei.hyper.home.iconpack.perfect.PerfectFallbackUnavailableException(
        "default",
        os.kei.hyper.home.iconpack.perfect.PerfectFallbackUnavailableReason.SOURCE_CHANGED,
        "changed",
      ),
    )
    assertEquals(
      "changed",
      os.kei.hyper.home.ui.main.formatImportFailureMessage(
        failure = changed,
        formatUnavailable = { style -> "unavailable:$style" },
        formatChanged = { "changed" },
      ),
    )

    val unrelated = IllegalArgumentException("Failed requirement.")
    org.junit.Assert.assertNull(os.kei.hyper.home.ui.main.findPerfectFallbackUnavailable(unrelated))
    assertEquals(
      "fallback:Failed requirement.",
      os.kei.hyper.home.ui.main.formatImportFailureMessage(
        failure = unrelated,
        formatUnavailable = { style -> "unavailable:$style" },
        formatChanged = { "changed" },
        fallback = { "fallback:${it.message}" },
      ),
    )
  }
}
