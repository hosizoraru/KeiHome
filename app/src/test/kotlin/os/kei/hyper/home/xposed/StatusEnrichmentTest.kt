package os.kei.hyper.home.xposed

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.util.zip.ZipEntry
import org.junit.Assert.*
import org.junit.Test
import os.kei.hyper.home.status.NativeUnavailableReason
import os.kei.hyper.home.status.RuntimeStatusRequest

class StatusEnrichmentTest {
  @Test fun greetingEofAndBackoffPreserveTheFirstCauseUntilSuccessOrProcessReplacement() {
    fun greeting(bytes: ByteArray) = runCatching {
      NativeMonetProtocol.exchange(bytes.inputStream(), ByteArrayOutputStream(), 10001, 10001, null)
    }.exceptionOrNull()
    assertTrue(greeting(byteArrayOf()) is PeerClosedBeforeGreeting)
    assertEquals(EOFException::class.java, greeting(byteArrayOf(1))?.javaClass)
    val observation = GreetingObservation()
    val process = NativeMonetProcessIdentity(123, 456)
    val cause = NativeUnavailableReason.PEER_CLOSED_BEFORE_GREETING
    observation.record(process, cause, 100)
    repeat(10) { assertEquals(cause, observation.recent(process, 100L + it)) }
    assertNull(observation.recent(process.copy(startTicks = 457), 200))
    assertNull(observation.recent(process, 61_000_000_100L))
    observation.record(process, null, 200)
    assertNull(observation.recent(process, 201))
  }

  @Test fun replacingNonceDuringDeliverySharesOneExportAndRetirementStopsReceipts() {
    val key = ThemeLookupKey(0, ActiveIconTheme.SourceStamp("icons", ActiveIconTheme.Kind.FILE), 8)
    val first = RuntimeStatusRequest("first", 0, 10, true, progressive = true)
    val received = mutableListOf<String>()
    var exports = 0
    val task = StatusEnrichment(key, first) { job ->
      exports++
      job.deliver(final = true) {
        received += it.id
        if (it == first) assertTrue(job.rebind(first.copy(id = "second")))
      }
    }
    task.run(task)
    assertEquals(listOf("first", "second"), received)
    assertEquals(1, exports)
    assertFalse(task.rebind(first))
    val retiring = StatusEnrichment(key, first) {}
    val buffer = ByteArrayOutputStream()
    val output = CurrentIconSnapshotBudget { check(!retiring.cancelled) }.boundedOutput(buffer)
    output.write(1)
    retiring.cancel()
    assertThrows(IllegalStateException::class.java) { output.write(2) }
    assertEquals(1, buffer.size())
    retiring.deliver(true) { fail() }
    assertFalse(retiring.rebind(first))
  }

  @Test fun endpointTimeoutWithoutNewEvidenceUsesTheBrokerCause() {
    for (reason in listOf(NativeUnavailableReason.PEER_CLOSED_BEFORE_GREETING,
      NativeUnavailableReason.BROKER_CALLER_REJECTED)) {
      assertEquals(reason, statusProbeReason(null, reason))
      assertEquals(NativeUnavailableReason.GREETING_FAILED,
        statusProbeReason(NativeUnavailableReason.GREETING_FAILED, reason))
    }
  }

  @Test fun expiredExportStillSendsFailureForCurrentSubscriberOnly() {
    val request = RuntimeStatusRequest("theme", 0, 100, true, progressive = true)
    val key = ThemeLookupKey(0, ActiveIconTheme.SourceStamp("icons", ActiveIconTheme.Kind.FILE), 1)
    assertEquals(0L, statusWorkRemaining(100, 8_100, progressive = false))
    assertTrue(hasStatusLookupBudget(100, 15_600, progressive = true))
    assertFalse(hasStatusLookupBudget(100, 15_601, progressive = true))
    assertEquals(0L, statusWorkRemaining(100, 18_100, progressive = true))
    assertTrue(request.isEnrichmentPending(18_101))
    val task = StatusEnrichment(key, request) {}
    val receipts = mutableListOf<String>()
    task.deliverPreview(null, { receipts += "metadata" }, { true }) { recipient, preview ->
      assertEquals(request, recipient)
      assertNull(preview)
      receipts += "failed"
    }
    assertEquals(listOf("metadata", "failed"), receipts)
    assertFalse(task.rebind(request))
    StatusEnrichment(key, request) {}.deliverPreview(null, {}, { false }) { _, _ -> fail() }
    val retired = StatusEnrichment(key, request) {}
    retired.cancel()
    retired.deliverPreview(null, {}, { true }) { _, _ -> fail() }
  }

  @Test fun snapshotEntriesUseUncompressedDeflateBlocks() {
    val buffer = ByteArrayOutputStream()
    CurrentIconSnapshotPublisher.archive(buffer).use {
      it.putNextEntry(ZipEntry("icons"))
      it.write(ByteArray(65_536))
    }
    assertTrue(buffer.size() > 65_536)
  }
}
