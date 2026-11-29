package os.kei.hyper.home.status

import java.lang.ref.WeakReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class OptionalScopeFeedback {
  NONE,
  APPROVED,
  FAILED,
  RETURNED,
  TIMEOUT,
  REMOVE_FAILED,
}

internal data class OptionalScopeUiState(
  val connected: Boolean = false,
  val granted: Boolean? = null,
  val requesting: Boolean = false,
  val removing: Boolean = false,
  val feedback: OptionalScopeFeedback = OptionalScopeFeedback.NONE,
  val error: String? = null,
) {
  val busy: Boolean get() = requesting || removing
  val canRequest: Boolean get() = connected && !busy && granted == false
  val canRemove: Boolean get() = connected && !busy && granted == true
}

internal interface OptionalScopeClient {
  val identity: Any
  fun isGranted(packageName: String): Boolean
  fun request(packageName: String, callback: ScopeDecision)
  fun remove(packageName: String)
}

/**
 * Manages an optional target declared in META-INF/xposed/scope.list on demand:
 * requests authorization only when the user opts in, and removes the scope via
 * libxposed 102 `removeScope` when disabled or explicitly cleaned up.
 *
 * State changes run on the owner's main scope; Binder calls run on [io].
 */
internal class OptionalScopeController(
  private val packageName: String,
  private val owner: CoroutineScope,
  private val io: CoroutineDispatcher = Dispatchers.IO,
  private val timeoutMillis: Long = 120_000,
  private val resumeGraceMillis: Long = 1_500,
  private val onReconciled: suspend (granted: Boolean?) -> Unit = {},
) {
  private val mutable = MutableStateFlow(OptionalScopeUiState())
  val state = mutable.asStateFlow()
  private var client: OptionalScopeClient? = null
  private var requestId = 0L
  private var readId = 0L
  private var appliedRead = 0L
  private var timeout: Job? = null

  fun connect(value: OptionalScopeClient?) {
    requestId++
    timeout?.cancel()
    timeout = null
    client = value
    mutable.value = OptionalScopeUiState(connected = value != null)
  }

  fun ensureConnected(identity: Any, create: () -> OptionalScopeClient) {
    if (client?.identity === identity) return
    connect(create())
  }

  fun beginRead(identity: Any): Long? = if (client?.identity === identity) ++readId else null

  fun observeGranted(identity: Any, sequence: Long, granted: Boolean): Boolean {
    if (client?.identity !== identity || sequence < appliedRead) return false
    appliedRead = sequence
    applyGranted(granted)
    return true
  }

  suspend fun refresh(): Boolean? {
    val current = client ?: return null
    val sequence = ++readId
    return try {
      val granted = withContext(io) { current.isGranted(packageName) }
      if (client !== current || sequence < appliedRead) return mutable.value.granted
      appliedRead = sequence
      applyGranted(granted)
      onReconciled(granted)
      granted
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      null
    }
  }

  fun request() {
    owner.launch {
      if (!mutable.value.canRequest) return@launch
      val current = client ?: return@launch
      val token = ++requestId
      mutable.value = mutable.value.copy(
        requesting = true,
        feedback = OptionalScopeFeedback.NONE,
        error = null,
      )
      timeout = owner.launch {
        delay(timeoutMillis)
        if (active(token, current)) {
          timeout = null
          finishRequest(OptionalScopeFeedback.TIMEOUT)
          refresh()
        }
      }
      try {
        // Reconcile again at submission time; a manager may have granted the scope since the last poll.
        val sequence = ++readId
        val granted = withContext(io) { current.isGranted(packageName) }
        if (!active(token, current)) return@launch
        observeGranted(current.identity, sequence, granted)
        onReconciled(mutable.value.granted)
        if (!active(token, current)) return@launch
        if (mutable.value.granted == true) {
          finishRequest(OptionalScopeFeedback.APPROVED)
          return@launch
        }
        val callback = WeakDecision(this@OptionalScopeController, token)
        withContext(io) { current.request(packageName, callback) }
      } catch (cancelled: CancellationException) {
        if (active(token, current)) finishRequest(OptionalScopeFeedback.NONE)
        throw cancelled
      } catch (error: Exception) {
        if (active(token, current)) {
          finishRequest(OptionalScopeFeedback.FAILED, error.message)
          refresh()
        }
      }
    }
  }

  fun remove() {
    owner.launch { removeAndWait() }
  }

  /**
   * Removes [packageName] from the framework scope on [io] and confirms the updated state.
   * Returns `true` only when the framework confirms [packageName] is no longer in scope.
   */
  suspend fun removeAndWait(): Boolean {
    val current = client ?: return false
    if (mutable.value.busy) return false
    val token = ++requestId
    timeout?.cancel()
    timeout = null
    mutable.value = mutable.value.copy(
      removing = true,
      feedback = OptionalScopeFeedback.NONE,
      error = null,
    )
    return try {
      val remaining = withContext(io) {
        if (current.isGranted(packageName)) {
          current.remove(packageName)
        }
        current.isGranted(packageName)
      }
      if (token != requestId || client !== current) return false
      appliedRead = ++readId
      mutable.value = mutable.value.copy(
        granted = remaining,
        removing = false,
        feedback = if (remaining) OptionalScopeFeedback.REMOVE_FAILED else OptionalScopeFeedback.NONE,
        error = null,
      )
      onReconciled(remaining)
      !remaining
    } catch (cancelled: CancellationException) {
      if (token == requestId && client === current) {
        mutable.value = mutable.value.copy(removing = false)
      }
      throw cancelled
    } catch (error: Exception) {
      if (token != requestId || client !== current) return false
      val refreshed = withContext(io) {
        runCatching { current.isGranted(packageName) }.getOrNull()
      }
      if (token != requestId || client !== current) return false
      if (refreshed != null) appliedRead = ++readId
      val actual = refreshed ?: mutable.value.granted
      mutable.value = mutable.value.copy(
        granted = actual,
        removing = false,
        feedback = if (actual == false) OptionalScopeFeedback.NONE else OptionalScopeFeedback.REMOVE_FAILED,
        error = if (actual == false) null else sanitizeError(error.message),
      )
      onReconciled(actual)
      actual == false
    }
  }

  fun onResumed() {
    val token = requestId
    if (!mutable.value.requesting) return
    owner.launch {
      delay(resumeGraceMillis)
      refresh()
      if (token == requestId && mutable.value.requesting) {
        finishRequest(OptionalScopeFeedback.RETURNED)
      }
    }
  }

  private fun applyGranted(granted: Boolean) {
    val previous = mutable.value
    val clearFeedback = if (granted) {
      previous.feedback == OptionalScopeFeedback.FAILED ||
        previous.feedback == OptionalScopeFeedback.RETURNED ||
        previous.feedback == OptionalScopeFeedback.TIMEOUT
    } else {
      previous.feedback == OptionalScopeFeedback.REMOVE_FAILED ||
        previous.feedback == OptionalScopeFeedback.APPROVED
    }
    mutable.value = previous.copy(
      granted = granted,
      feedback = if (clearFeedback) OptionalScopeFeedback.NONE else previous.feedback,
      error = if (clearFeedback) null else previous.error,
    )
    if (mutable.value.requesting && granted) {
      finishRequest(OptionalScopeFeedback.APPROVED)
    }
  }

  private fun active(token: Long, value: OptionalScopeClient): Boolean =
    token == requestId && client === value && mutable.value.requesting

  private fun finishRequest(feedback: OptionalScopeFeedback, error: String? = null) {
    requestId++
    timeout?.cancel()
    timeout = null
    mutable.value = mutable.value.copy(
      requesting = false,
      feedback = feedback,
      error = sanitizeError(error),
    )
  }

  private fun onDecision(token: Long, approved: Boolean, error: String?) {
    owner.launch {
      if (token != requestId || !mutable.value.requesting) return@launch
      finishRequest(if (approved) OptionalScopeFeedback.APPROVED else OptionalScopeFeedback.FAILED, error)
      val finishedToken = requestId
      // An approval callback does not guarantee the final grant; the framework scope is authoritative.
      val actual = refresh()
      if (approved && actual != true && finishedToken == requestId) {
        mutable.value = mutable.value.copy(feedback = OptionalScopeFeedback.RETURNED)
      }
    }
  }

  private fun sanitizeError(error: String?): String? =
    error?.trim()?.take(240)?.takeIf { it.isNotEmpty() }

  private class WeakDecision(owner: OptionalScopeController, private val token: Long) : ScopeDecision {
    private val owner = WeakReference(owner)
    override fun complete(approved: Boolean, error: String?) {
      owner.get()?.onDecision(token, approved, error)
    }
  }
}
