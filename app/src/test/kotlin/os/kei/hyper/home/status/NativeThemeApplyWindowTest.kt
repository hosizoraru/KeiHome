package os.kei.hyper.home.status

import android.app.Activity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NativeThemeApplyWindowTest {
  @Test fun reportsAppliedCancelledAndTimedOutOutcomesCleanly() = runTest {
    val window = NativeThemeApplyWindow(
      scope = this,
      timeoutMillis = 1_000L,
      completeHoldMillis = 200L,
    )
    val outcomes = mutableListOf<NativeThemeApplyOutcome>()
    var deliver: ((Int) -> Unit)? = null

    assertFalse(window.launchWithStarter(start = { false }, onOutcome = { outcomes += it }))
    assertEquals(NativeThemeApplyWindow.State.IDLE, window.state.value)

    // Successful RESULT_OK transitions APPLYING -> COMPLETE -> IDLE.
    assertTrue(window.launchWithStarter(start = { deliver = it; true }, onOutcome = { outcomes += it }))
    assertEquals(NativeThemeApplyWindow.State.APPLYING, window.state.value)
    deliver?.invoke(Activity.RESULT_OK)
    runCurrent()
    assertEquals(NativeThemeApplyWindow.State.COMPLETE, window.state.value)
    assertEquals(listOf(NativeThemeApplyOutcome.APPLIED), outcomes)
    advanceTimeBy(250L)
    runCurrent()
    assertEquals(NativeThemeApplyWindow.State.IDLE, window.state.value)

    // RESULT_CANCELED surfaces CANCELLED_OR_INCOMPLETE and returns to IDLE.
    assertTrue(window.launchWithStarter(start = { deliver = it; true }, onOutcome = { outcomes += it }))
    assertEquals(NativeThemeApplyWindow.State.APPLYING, window.state.value)
    deliver?.invoke(Activity.RESULT_CANCELED)
    advanceUntilIdle()
    assertEquals(NativeThemeApplyWindow.State.IDLE, window.state.value)
    assertEquals(
      listOf(NativeThemeApplyOutcome.APPLIED, NativeThemeApplyOutcome.CANCELLED_OR_INCOMPLETE),
      outcomes,
    )

    // Timeout surfaces TIMED_OUT and returns to IDLE.
    assertTrue(window.launchWithStarter(start = { true }, onOutcome = { outcomes += it }))
    assertEquals(NativeThemeApplyWindow.State.APPLYING, window.state.value)
    advanceTimeBy(1_050L)
    runCurrent()
    assertEquals(NativeThemeApplyWindow.State.IDLE, window.state.value)
    assertEquals(
      listOf(
        NativeThemeApplyOutcome.APPLIED,
        NativeThemeApplyOutcome.CANCELLED_OR_INCOMPLETE,
        NativeThemeApplyOutcome.TIMED_OUT,
      ),
      outcomes,
    )
  }

  @Test fun supersededLaunchCannotClobberActiveApplyStateOrOutcome() = runTest {
    val window = NativeThemeApplyWindow(
      scope = this,
      timeoutMillis = 1_000L,
      completeHoldMillis = 200L,
    )
    val outcomes = mutableListOf<NativeThemeApplyOutcome>()
    var firstDeliver: ((Int) -> Unit)? = null
    var secondDeliver: ((Int) -> Unit)? = null

    assertTrue(window.launchWithStarter(start = { firstDeliver = it; true }, onOutcome = { outcomes += it }))
    assertTrue(window.launchWithStarter(start = { secondDeliver = it; true }, onOutcome = { outcomes += it }))
    assertEquals(NativeThemeApplyWindow.State.APPLYING, window.state.value)

    // Completing the superseded first launch must not flip state to IDLE or emit an outcome.
    firstDeliver?.invoke(Activity.RESULT_CANCELED)
    runCurrent()
    assertEquals(NativeThemeApplyWindow.State.APPLYING, window.state.value)
    assertTrue(outcomes.isEmpty())

    // Completing the active second launch emits APPLIED and finishes cleanly.
    secondDeliver?.invoke(Activity.RESULT_OK)
    advanceUntilIdle()
    assertEquals(NativeThemeApplyWindow.State.IDLE, window.state.value)
    assertEquals(listOf(NativeThemeApplyOutcome.APPLIED), outcomes)
  }

  @Test fun immediateCancellationSuggestsReimport() {
    assertTrue(needsThemeDetailRetry(Activity.RESULT_CANCELED, 180))
  }

  @Test fun applyingOrReturningAfterViewingDoesNotSuggestReimport() {
    assertFalse(needsThemeDetailRetry(Activity.RESULT_OK, 180))
    assertFalse(needsThemeDetailRetry(Activity.RESULT_CANCELED, 8_000))
  }
}
