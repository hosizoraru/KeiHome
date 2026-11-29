package os.kei.hyper.home.status

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OptionalScopeControllerTest {
  private val target = "tv.danmaku.bili"

  private inner class FakeClient : OptionalScopeClient {
    override val identity: Any get() = this
    var granted = false
    var readError = false
    var submitError = false
    var removeError = false
    var ignoreRemove = false
    var reads = 0
    val requests = mutableListOf<String>()
    val removals = mutableListOf<String>()
    val callbacks = mutableListOf<ScopeDecision>()

    override fun isGranted(packageName: String): Boolean {
      reads++
      check(!readError) { "read failed" }
      return granted
    }

    override fun request(packageName: String, callback: ScopeDecision) {
      check(!submitError) { "submit failed" }
      requests += packageName
      callbacks += callback
    }

    override fun remove(packageName: String) {
      check(!removeError) { "remove failed" }
      removals += packageName
      if (!ignoreRemove) granted = false
    }
  }

  private fun TestScope.controller(
    client: FakeClient,
    onReconciled: suspend (Boolean?) -> Unit = {},
  ): OptionalScopeController = OptionalScopeController(
    packageName = target,
    owner = backgroundScope,
    io = StandardTestDispatcher(testScheduler),
    timeoutMillis = 100,
    resumeGraceMillis = 10,
    onReconciled = onReconciled,
  ).apply {
    connect(client)
  }

  @Test fun requestSubmitsTargetAndReconcilesAuthoritativeGrant() = runTest {
    val client = FakeClient()
    val reconciled = mutableListOf<Boolean?>()
    val controller = controller(client) { reconciled += it }
    controller.refresh()
    runCurrent()
    assertEquals(false, controller.state.value.granted)
    assertTrue(controller.state.value.canRequest)

    controller.request()
    runCurrent()
    assertEquals(listOf(target), client.requests)
    assertTrue(controller.state.value.requesting)

    client.granted = true
    client.callbacks.single().complete(true, null)
    runCurrent()

    assertFalse(controller.state.value.requesting)
    assertEquals(true, controller.state.value.granted)
    assertTrue(controller.state.value.canRemove)
    assertEquals(true, reconciled.last())
  }

  @Test fun preflightGrantSkipsRequestSubmissionAndCompletes() = runTest {
    val client = FakeClient()
    val controller = controller(client)
    controller.refresh()
    runCurrent()

    client.granted = true
    controller.request()
    runCurrent()

    assertTrue(client.requests.isEmpty())
    assertFalse(controller.state.value.requesting)
    assertEquals(true, controller.state.value.granted)
    assertEquals(OptionalScopeFeedback.APPROVED, controller.state.value.feedback)
  }

  @Test fun approvalWithoutActualGrantReportsReturnedInsteadOfApproved() = runTest {
    val client = FakeClient()
    val controller = controller(client)
    controller.refresh()
    runCurrent()

    controller.request()
    runCurrent()
    client.callbacks.single().complete(true, null)
    runCurrent()

    assertFalse(controller.state.value.requesting)
    assertEquals(false, controller.state.value.granted)
    assertEquals(OptionalScopeFeedback.RETURNED, controller.state.value.feedback)
    assertTrue(controller.state.value.canRequest)
  }

  @Test fun rejectionClearsBusyAndAllowsExplicitRetry() = runTest {
    val client = FakeClient()
    val controller = controller(client)
    controller.refresh()
    runCurrent()

    controller.request()
    runCurrent()
    client.callbacks.single().complete(false, "User denied")
    runCurrent()

    assertFalse(controller.state.value.requesting)
    assertEquals(OptionalScopeFeedback.FAILED, controller.state.value.feedback)
    assertEquals("User denied", controller.state.value.error)
    assertTrue(controller.state.value.canRequest)

    controller.request()
    runCurrent()
    assertEquals(2, client.requests.size)
  }

  @Test fun manualGrantClearsEarlierRejectionFeedback() = runTest {
    val client = FakeClient()
    val controller = controller(client)
    controller.refresh()
    runCurrent()

    controller.request()
    runCurrent()
    client.callbacks.single().complete(false, "denied")
    runCurrent()

    client.granted = true
    controller.refresh()
    runCurrent()

    assertEquals(true, controller.state.value.granted)
    assertEquals(OptionalScopeFeedback.NONE, controller.state.value.feedback)
    assertNull(controller.state.value.error)
  }

  @Test fun repeatedTapsSubmitOnlyOnce() = runTest {
    val client = FakeClient()
    val controller = controller(client)
    controller.refresh()
    runCurrent()

    repeat(4) { controller.request() }
    runCurrent()

    assertEquals(1, client.requests.size)
    assertTrue(controller.state.value.requesting)
  }

  @Test fun returningWithoutCallbackReleasesBusyAfterGracePeriod() = runTest {
    val client = FakeClient()
    val controller = controller(client)
    controller.refresh()
    runCurrent()

    controller.request()
    runCurrent()
    controller.onResumed()
    advanceTimeBy(10)
    runCurrent()

    assertFalse(controller.state.value.requesting)
    assertEquals(OptionalScopeFeedback.RETURNED, controller.state.value.feedback)
    assertTrue(controller.state.value.canRequest)
  }

  @Test fun returningWithManualGrantCompletesImmediately() = runTest {
    val client = FakeClient()
    val controller = controller(client)
    controller.refresh()
    runCurrent()

    controller.request()
    runCurrent()
    client.granted = true
    controller.onResumed()
    advanceTimeBy(10)
    runCurrent()

    assertFalse(controller.state.value.requesting)
    assertEquals(true, controller.state.value.granted)
    assertEquals(OptionalScopeFeedback.APPROVED, controller.state.value.feedback)
  }

  @Test fun timeoutRechecksAndAllowsRetry() = runTest {
    val client = FakeClient()
    val controller = controller(client)
    controller.refresh()
    runCurrent()

    controller.request()
    runCurrent()
    val before = client.reads
    advanceTimeBy(100)
    runCurrent()

    assertFalse(controller.state.value.requesting)
    assertTrue(client.reads > before)
    assertEquals(OptionalScopeFeedback.TIMEOUT, controller.state.value.feedback)
    assertTrue(controller.state.value.canRequest)
  }

  @Test fun disconnectAndReplacementInvalidatePendingCallbacks() = runTest {
    val first = FakeClient()
    val controller = controller(first)
    controller.refresh()
    runCurrent()

    controller.request()
    runCurrent()
    controller.connect(null)
    first.callbacks.single().complete(true, null)
    runCurrent()
    assertEquals(OptionalScopeUiState(), controller.state.value)

    val second = FakeClient()
    controller.connect(second)
    controller.refresh()
    runCurrent()
    first.callbacks.single().complete(false, "stale")
    runCurrent()
    assertEquals(OptionalScopeFeedback.NONE, controller.state.value.feedback)
    assertNull(controller.state.value.error)
  }

  @Test fun removeRevokesScopeAndConfirmsAbsence() = runTest {
    val client = FakeClient().apply { granted = true }
    val reconciled = mutableListOf<Boolean?>()
    val controller = controller(client) { reconciled += it }
    controller.refresh()
    runCurrent()
    assertTrue(controller.state.value.canRemove)

    val removed = controller.removeAndWait()
    runCurrent()

    assertTrue(removed)
    assertEquals(listOf(target), client.removals)
    assertEquals(false, controller.state.value.granted)
    assertFalse(controller.state.value.removing)
    assertEquals(OptionalScopeFeedback.NONE, controller.state.value.feedback)
    assertEquals(false, reconciled.last())
  }

  @Test fun removeSkipsBinderMutationWhenAlreadyUngranted() = runTest {
    val client = FakeClient().apply { granted = false }
    val controller = controller(client)
    controller.refresh()
    runCurrent()

    val removed = controller.removeAndWait()
    runCurrent()

    assertTrue(removed)
    assertTrue(client.removals.isEmpty())
    assertEquals(false, controller.state.value.granted)
  }

  @Test fun removeReportsFailureWhenTargetRemainsGrantedOrThrows() = runTest {
    val ignored = FakeClient().apply {
      granted = true
      ignoreRemove = true
    }
    val controller = controller(ignored)
    controller.refresh()
    runCurrent()

    assertFalse(controller.removeAndWait())
    assertEquals(true, controller.state.value.granted)
    assertEquals(OptionalScopeFeedback.REMOVE_FAILED, controller.state.value.feedback)
    assertNull(controller.state.value.error)

    val throwing = FakeClient().apply {
      granted = true
      removeError = true
    }
    controller.connect(throwing)
    controller.refresh()
    runCurrent()

    assertFalse(controller.removeAndWait())
    assertEquals(true, controller.state.value.granted)
    assertEquals(OptionalScopeFeedback.REMOVE_FAILED, controller.state.value.feedback)
    assertEquals("remove failed", controller.state.value.error)
  }

  @Test fun observeGrantedPreservesRemoveFailureUntilActuallyRemoved() = runTest {
    val client = FakeClient().apply {
      granted = true
      removeError = true
    }
    val controller = controller(client)
    controller.refresh()
    runCurrent()

    assertFalse(controller.removeAndWait())
    assertEquals(OptionalScopeFeedback.REMOVE_FAILED, controller.state.value.feedback)

    // Subsequent poll still seeing granted == true must not clear REMOVE_FAILED.
    val stillGrantedSeq = controller.beginRead(client)!!
    assertTrue(controller.observeGranted(client, stillGrantedSeq, true))
    assertEquals(OptionalScopeFeedback.REMOVE_FAILED, controller.state.value.feedback)
    assertEquals("remove failed", controller.state.value.error)

    // Once actually removed externally, REMOVE_FAILED clears.
    val removedSeq = controller.beginRead(client)!!
    assertTrue(controller.observeGranted(client, removedSeq, false))
    assertEquals(OptionalScopeFeedback.NONE, controller.state.value.feedback)
    assertNull(controller.state.value.error)
  }

  @Test fun ensureConnectedKeepsPendingRequestForSameIdentity() = runTest {
    val client = FakeClient()
    val controller = controller(client)
    controller.refresh()
    runCurrent()

    controller.request()
    runCurrent()
    assertTrue(controller.state.value.requesting)

    var created = 0
    controller.ensureConnected(client) {
      created++
      FakeClient()
    }
    assertEquals(0, created)
    assertTrue(controller.state.value.requesting)
  }
}
