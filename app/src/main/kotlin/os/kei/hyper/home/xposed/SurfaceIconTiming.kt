package os.kei.hyper.home.xposed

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

  fun update(key: K, minute: Long?) {
    val hadIcons = hasIcons
    if (minute == null) minutes.remove(key) else minutes[key] = minute
    if (hadIcons != hasIcons) onDemandChanged()
  }
}
