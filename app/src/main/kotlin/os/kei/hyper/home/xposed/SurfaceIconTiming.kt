package os.kei.hyper.home.xposed

import java.util.TimeZone

internal enum class DynamicIconKind {
  NONE, CLOCK, CALENDAR, WEATHER;

  fun minuteKey(minute: Long): Long? = if (this == CLOCK) minute else null
  fun dayKey(now: Long): Long? = if (this == CALENDAR) localDayKey(now) else null
}

internal fun localDayKey(now: Long, zone: TimeZone = TimeZone.getDefault()): Long =
  Math.floorDiv(now + zone.getOffset(now), 86_400_000L)

internal const val WEATHER_TTL_MS = 600_000L
internal const val WEATHER_RETRY_MS = 60_000L

internal class WeatherState(val temperature: Int?, val global: Boolean, var checkedAtElapsedMs: Long) {
  val deadline get() = checkedAtElapsedMs + if (temperature == null) WEATHER_RETRY_MS else WEATHER_TTL_MS

  fun needsRender(next: Int?, now: Long): Boolean {
    checkedAtElapsedMs = now
    return next != null && next != temperature
  }
}

/** Owned by the cache lock. Deadlines use the handler's uptime clock. */
internal class SurfaceIconRetries<K> {
  private data class Retry(val count: Int, var deadline: Long?)
  private val retries = mutableMapOf<K, Retry>()
  val hasRetries get() = retries.isNotEmpty()
  val nextDeadline: Long? get() = retries.values.mapNotNull { it.deadline }.minOrNull()

  fun waiting(key: K) = retries[key]?.deadline != null

  fun failed(key: K, now: Long): Boolean {
    val count = (retries[key]?.count ?: 0) + 1
    if (count > 3) {
      retries.remove(key)
      return false
    }
    retries[key] = Retry(count, now + 5_000L)
    return true
  }

  fun takeDue(now: Long): List<K> = buildList {
    for ((key, retry) in retries) {
      val deadline = retry.deadline ?: continue
      if (now >= deadline) {
        add(key)
        retry.deadline = null
      }
    }
  }

  fun remove(key: K) { retries.remove(key) }
  fun clear() = retries.clear()
}

internal class DynamicIconMinutes<K>(private val onDemandChanged: () -> Unit) {
  private val minutes = mutableMapOf<K, Long>()
  val hasIcons get() = minutes.isNotEmpty()
  operator fun get(key: K) = minutes[key]

  inline fun forEachStale(minute: Long, action: (K) -> Unit) {
    for ((key, previous) in minutes) if (previous != minute) action(key)
  }

  fun update(key: K, minute: Long?) {
    val hadIcons = hasIcons
    if (minute == null) minutes.remove(key) else minutes[key] = minute
    if (hadIcons != hasIcons) onDemandChanged()
  }
}

internal fun allowIconTick(interactive: Boolean?) = interactive != false
