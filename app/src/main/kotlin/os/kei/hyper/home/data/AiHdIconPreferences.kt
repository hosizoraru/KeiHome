package os.kei.hyper.home.data

import android.content.SharedPreferences
import io.github.libxposed.service.XposedService
import java.util.WeakHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class AiHdIconRemoteChoice(
  val unlockSystemFeature: Boolean = false,
)

/**
 * Syncs the system-level `support_ai_hd_icon` unlock choice to `system_server` via API 102
 * `RemotePreferences`, using the same unconfirmed-write quarantine contract as
 * [ThemeEffectsPreferences].
 */
internal object AiHdIconPreferences {
  const val GROUP = "ai_hd_icon_v1"
  private const val KEY_UNLOCK_SYSTEM_FEATURE = "unlock_system_feature"

  private val mutex = Mutex()
  private val unconfirmed = WeakHashMap<SharedPreferences, Unit>()

  fun readSnapshot(preferences: SharedPreferences?): AiHdIconRemoteChoice {
    if (preferences == null) return AiHdIconRemoteChoice()
    return AiHdIconRemoteChoice(
      unlockSystemFeature = preferences.getBoolean(KEY_UNLOCK_SYSTEM_FEATURE, false),
    )
  }

  suspend fun read(
    service: XposedService,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
  ): AiHdIconRemoteChoice = withContext(dispatcher) {
    read(remote(service))
  }

  suspend fun save(
    service: XposedService,
    choice: AiHdIconRemoteChoice,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
  ) = withContext(dispatcher) {
    save(remote(service), choice)
  }

  internal suspend fun read(preferences: SharedPreferences): AiHdIconRemoteChoice = mutex.withLock {
    check(!unconfirmed.containsKey(preferences)) { "AI HD icon remote save is unconfirmed" }
    readSnapshot(preferences)
  }

  internal suspend fun save(preferences: SharedPreferences, choice: AiHdIconRemoteChoice) = mutex.withLock {
    unconfirmed[preferences] = Unit
    check(
      preferences.edit()
        .putBoolean(KEY_UNLOCK_SYSTEM_FEATURE, choice.unlockSystemFeature)
        .commit(),
    ) {
      "AI HD icon remote save is unconfirmed"
    }
    unconfirmed.remove(preferences)
  }

  private fun remote(service: XposedService): SharedPreferences {
    if (service.apiVersion < 102 || service.frameworkProperties and XposedService.PROP_CAP_REMOTE == 0L) {
      throw UnsupportedOperationException("Framework remote preferences unavailable")
    }
    return service.getRemotePreferences(GROUP)
  }
}
