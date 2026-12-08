package os.kei.hyper.home.ui.perfect

import java.nio.file.NoSuchFileException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.iconpack.perfect.PerfectFallbackUnavailableException
import os.kei.hyper.home.iconpack.perfect.PerfectFallbackUnavailableReason
import os.kei.hyper.home.ui.main.findPerfectFallbackUnavailable
import os.kei.hyper.home.ui.main.formatImportFailureMessage

class PerfectFallbackRecoveryTest {
  @Test fun normalizePerfectStyleKeyMapsEmptyToDefault() {
    assertEquals("default", normalizePerfectStyleKey(""))
    assertEquals("default", normalizePerfectStyleKey("default"))
    assertEquals("HyperOS4", normalizePerfectStyleKey("HyperOS4"))
  }

  @Test fun affectedPerfectCompletionStyleMatchesAllOrRemovedSubsetOnly() {
    for (nativeFallback in SystemIconFallback.entries) {
      assertNull(affectedPerfectCompletionStyle(nativeFallback, null))
      assertNull(affectedPerfectCompletionStyle(nativeFallback, setOf("HyperOS4")))
    }
    val hyperOs4 = SystemIconFallback.perfect("HyperOS4")
    assertEquals("HyperOS4", affectedPerfectCompletionStyle(hyperOs4, null))
    assertEquals("HyperOS4", affectedPerfectCompletionStyle(hyperOs4, setOf("HyperOS4")))
    assertEquals("HyperOS4", affectedPerfectCompletionStyle(hyperOs4, setOf("OriginOS", "HyperOS4")))
    assertNull(affectedPerfectCompletionStyle(hyperOs4, setOf("OriginOS")))
    assertNull(affectedPerfectCompletionStyle(hyperOs4, emptySet()))

    val defaultPerfect = SystemIconFallback.perfect("default")
    assertEquals("default", affectedPerfectCompletionStyle(defaultPerfect, null))
    assertEquals("default", affectedPerfectCompletionStyle(defaultPerfect, setOf("")))
    assertEquals("default", affectedPerfectCompletionStyle(defaultPerfect, setOf("default")))
    assertNull(affectedPerfectCompletionStyle(defaultPerfect, setOf("HyperOS4")))
  }

  @Test fun formatImportFailureMessageExtractsNestedFallbackUnavailableAndChanged() {
    for (reason in listOf(
      PerfectFallbackUnavailableReason.MISSING_RESOURCES,
      PerfectFallbackUnavailableReason.STYLE_NOT_DOWNLOADED,
      PerfectFallbackUnavailableReason.CORRUPT_SOURCE,
    )) {
      val rootCause = PerfectFallbackUnavailableException(
        "HyperOS4",
        reason,
        "Perfect Icons local resources are unavailable",
        NoSuchFileException("/data/user/0/os.kei.hyper.home/files/perfect-icons/catalog.json"),
      )
      val wrapped = IllegalStateException("outer wrapper", rootCause)
      assertSame(rootCause, findPerfectFallbackUnavailable(wrapped))
      val formatted = formatImportFailureMessage(
        failure = wrapped,
        formatUnavailable = { style -> "unavailable:$style" },
        formatChanged = { "changed" },
        fallback = { "fallback:${it.message}" },
      )
      assertEquals("unavailable:HyperOS4", formatted)
    }

    val changed = RuntimeException(
      "wrapped",
      PerfectFallbackUnavailableException(
        "default",
        PerfectFallbackUnavailableReason.SOURCE_CHANGED,
        "changed",
      ),
    )
    assertEquals(
      "changed",
      formatImportFailureMessage(
        failure = changed,
        formatUnavailable = { style -> "unavailable:$style" },
        formatChanged = { "changed" },
      ),
    )

    val unrelated = IllegalArgumentException("Failed requirement.")
    assertNull(findPerfectFallbackUnavailable(unrelated))
    assertEquals(
      "fallback:Failed requirement.",
      formatImportFailureMessage(
        failure = unrelated,
        formatUnavailable = { style -> "unavailable:$style" },
        formatChanged = { "changed" },
        fallback = { "fallback:${it.message}" },
      ),
    )
  }
}
