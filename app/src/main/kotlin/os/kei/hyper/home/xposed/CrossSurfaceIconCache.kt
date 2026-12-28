package os.kei.hyper.home.xposed

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.os.Process
import android.provider.Settings
import android.util.Log
import android.util.LruCache
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipFile
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.NativeAdaptiveIconMask
import os.kei.hyper.home.iconpack.NativePaletteIcon
import os.kei.hyper.home.iconpack.nativeLauncherActivityName
import os.kei.hyper.home.iconpack.validDottedName
import os.kei.hyper.home.xposed.SurfaceIconKeyIndex.Key

/** Host-local, bounded snapshots. Hooks only read memory and enqueue; never decode or use Binder. */
internal class CrossSurfaceIconCache(
  private val context: Context,
  private val maxEntries: Int = 64,
  private val themeFile: File = File("/data/system/theme/icons"),
  private val paletteState: () -> Long = {
    Settings.System.getLong(context.contentResolver, NativePaletteIcon.STATE_KEY, 0L)
  },
  private val systemPaletteEvents: Boolean = false,
  private val eagerReload: Boolean = true,
  private val refreshOnMinute: Boolean = false,
  private val notifyOnMiss: Boolean = !eagerReload,
  private val acceptsComponent: ((IconPackComponent) -> Boolean)? = null,
  private val originalOnMiss: Set<String> = emptySet(),
  private val maxIdentities: Int = maxEntries,
  private val watchThemeArchive: Boolean = false,
  /** Called on the worker before an archive or appearance reload, so host caches can follow it. */
  private val beforeAppearanceReload: (() -> Unit)? = null,
  /** Optional process-local shared store unifying archive leases and epoch across surfaces. */
  private val sharedStore: ProcessThemeIconStore? = null,
  /** Kept last so Kotlin trailing-lambda callers always wire cache-ready replay notifications. */
  private val onReady: (() -> Unit)? = null,
) {
  init {
    require(maxEntries in 1..64)
    require(maxIdentities in maxEntries..2 * maxEntries)
  }

  private val keys = SurfaceIconKeyIndex()
  private data class Appearance(val dark: Boolean, val locale: Locale, val palette: Long)
  @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN") // Used for timedWait/notifyAll during retirement.
  private val lock = java.lang.Object()
  private val store: ProcessThemeIconStore = sharedStore ?: ProcessThemeIconStore(themeFile)
  private val revision: AtomicLong = store.revision
  private val thread = HandlerThread("KeiHomeSurfaceIcons", Process.THREAD_PRIORITY_BACKGROUND).apply {
    contextClassLoader = ClassLoader.getSystemClassLoader()
  }
  private lateinit var handler: Handler
  @Volatile private var active = false
  private var started = false
  private var stopping = false
  @Volatile private var cleanupComplete = false
  @Volatile private var cleanupStage = "not requested"
  private var cleanupScheduled = false

  private val refreshAppearance = Runnable {
    invalidate()
    if (active) runBeforeAppearanceReload()
  }
  private var appearanceRefreshQueued = false
  private var observedPalette: Long? = null
  private val paletteRevisionCounter = AtomicLong()
  val paletteRevision: Long get() = paletteRevisionCounter.get()
  private val wanted = LinkedHashMap<Key, Unit>(16, 0.75f, true)
  private val pending = linkedSetOf<Key>()
  private val misses = hashSetOf<Key>()
  private val retries = SurfaceIconRetries<Key>()
  private val retryDue = Runnable {
    synchronized(lock) {
      if (!active) return@Runnable
      retries.takeDue(SystemClock.uptimeMillis()).forEach(::enqueueLocked)
      scheduleRetryLocked()
    }
  }
  private val dynamicMinutes = DynamicIconMinutes<Key>(::queueTickUpdateLocked)

  private val calendarDays = mutableMapOf<Key, Long>()
  private val weather = mutableMapOf<Key, WeatherState>()
  private val weatherCheck = Runnable {
    if (active && observers.interactive()) checkWeather()
  }

  private fun scheduleWeatherLocked() {
    handler.removeCallbacks(weatherCheck)
    if (!active || !refreshOnMinute || !eagerReload) return
    val next = weather.values.minOfOrNull { it.deadline } ?: return
    handler.postDelayed(weatherCheck, (next - SystemClock.elapsedRealtime()).coerceAtLeast(0))
  }

  // Provider IPC belongs to the worker, outside the lock shared with view hooks.
  private fun checkWeather() {
    val now = SystemClock.elapsedRealtime()
    while (active) {
      val state = synchronized(lock) { weather.values.firstOrNull { now >= it.deadline } } ?: break
      val temperature = weatherTemperature.read(context, state.global, forceRefresh = true)
      synchronized(lock) {
        if (!active) return
        val lazyEvict = mutableListOf<Key>()
        for ((key, current) in weather) {
          if (current.global == state.global && now >= current.deadline && current.needsRender(temperature, now)) {
            if (eagerReload) enqueueLocked(key) else lazyEvict += key
          }
        }
        if (lazyEvict.isNotEmpty()) {
          lazyEvict.forEach(cache::remove)
          scheduleReadyLocked()
        }
      }
    }
    synchronized(lock) { scheduleWeatherLocked() }
  }

  private fun refreshDynamic(screenOn: Boolean) {
    val now = System.currentTimeMillis()
    val elapsed = SystemClock.elapsedRealtime()
    var dueWeather = false
    synchronized(lock) {
      if (!active) return
      if (eagerReload) {
        dynamicMinutes.forEachStale(now / 60_000L, ::enqueueLocked)
        if (screenOn && calendarDays.isNotEmpty()) {
          val today = localDayKey(now)
          for ((key, day) in calendarDays) if (day != today) enqueueLocked(key)
        }
        dueWeather = screenOn && weather.isNotEmpty()
      } else {
        var stale = false
        dynamicMinutes.forEachStale(now / 60_000L) { stale = true }
        if (screenOn && !stale && calendarDays.isNotEmpty()) {
          val today = localDayKey(now)
          if (calendarDays.values.any { it != today }) stale = true
        }
        dueWeather = screenOn && weather.values.any { elapsed >= it.deadline }
        if (stale) scheduleReadyLocked()
      }
    }
    if (dueWeather) checkWeather()
  }

  private fun queueTickUpdateLocked() {
    if (active && refreshOnMinute) {
      handler.removeCallbacks(updateTickReceiver)
      // Debounce unregister slightly so minute rollover or reload does not thrash AMS register/unregister.
      if (dynamicMinutes.hasIcons || calendarDays.isNotEmpty() || weather.isNotEmpty()) handler.post(updateTickReceiver)
      else handler.postDelayed(updateTickReceiver, TICK_UNREGISTER_DEBOUNCE_MS)
    }
  }

  private val updateTickReceiver = Runnable {
    val needed = synchronized(lock) { active && dynamicMinutes.hasIcons }
    observers.setTimeTickEnabled(needed, handler)
    val screen = synchronized(lock) { active && (needed || calendarDays.isNotEmpty() || weather.isNotEmpty()) }
    observers.setScreenOnEnabled(screen, handler)
  }

  private fun scheduleRetryLocked() {
    handler.removeCallbacks(retryDue)
    retries.nextDeadline?.let { handler.postAtTime(retryDue, it) }
  }
  private val weatherTemperature = WeatherIconTemperature()
  private val cache = object : LruCache<Key, Bitmap>(
    maxEntries * SurfaceIconSnapshotRenderer.SIZE * SurfaceIconSnapshotRenderer.SIZE * 4,
  ) {
    override fun entryRemoved(evicted: Boolean, key: Key, oldValue: Bitmap, newValue: Bitmap?) {
      if (newValue == null) {
        dynamicMinutes.update(key, null)
        if (calendarDays.remove(key) != null && calendarDays.isEmpty()) queueTickUpdateLocked()
        if (weather.remove(key) != null) {
          scheduleWeatherLocked()
          if (weather.isEmpty()) queueTickUpdateLocked()
        }
      }
    }
    override fun sizeOf(key: Key, value: Bitmap) = value.allocationByteCount
  }
  private var stamp: ThemeFileStamp? = null
  private var stampGeneration = -1L
  @Volatile private var lastLoadedDark: Boolean? = null
  // Worker-owned lease for one drain batch; releasing avoids retaining obsolete theme files.
  private var archiveLease: ProcessThemeArchive.Lease? = null
  private var archiveGeneration = -1L
  private var appearance: Appearance? = null
  private var drainScheduled = false
  private var loadingBatch = false
  private val drainWork = Runnable { drain() }
  private var archiveCheckQueued = false
  private val checkArchiveWork = Runnable { verifyArchiveAndAppearance() }
  private var warned = false
  private var notifyReady: Runnable? = null

  private val observers = SurfaceAppearanceObserver(
    context = context,
    themeFile = themeFile,
    watchThemeArchive = watchThemeArchive,
    refreshOnMinute = refreshOnMinute,
    systemPaletteEvents = systemPaletteEvents,
    sharedStore = sharedStore,
    isActive = { active },
    onAppearanceChanged = ::appearanceChanged,
    onPaletteChanged = ::paletteChanged,
    onTimeTick = { refreshDynamic(screenOn = false) },
    onScreenOn = { refreshDynamic(screenOn = true) },
    onLowMemory = {
      val notify = synchronized(lock) {
        if (!active) return@SurfaceAppearanceObserver
        store.bumpEpoch(notifyListeners = false)
        clearSnapshotsLocked()
        true
      }
      if (notify) sharedStore?.notifyLowMemory()
    },
  )

  fun start() {
    synchronized(lock) {
      // Instances are single-use. A late start must not resurrect a retired cache.
      if (started || stopping) return
      started = true
      thread.start()
      handler = Handler(thread.looper)
      active = true
      handler.post { observers.register(handler) }
      wanted.keys.forEach { enqueueLocked(it) }
    }
  }

  private fun runBeforeAppearanceReload() {
    if (!active) return
    beforeAppearanceReload?.let { step ->
      try {
        step()
      } catch (failure: Exception) {
        Log.w(TAG, "Host icon caches kept their previous artwork", failure)
      }
    }
  }

  /** Runs on the existing worker; one packed commit invalidates every retained identity. */
  private fun paletteChanged() {
    if (!active) return
    try {
      val palette = paletteState()
      if (observedPalette == palette) return
      observedPalette = palette
      paletteRevisionCounter.incrementAndGet()
      invalidate()
      runBeforeAppearanceReload()
    } catch (failure: Exception) {
      if (!warned) {
        warned = true
        Log.w(TAG, "Could not read committed icon palette", failure)
      }
    }
  }

  fun peek(packageName: String): Bitmap? = synchronized(lock) {
    if (!active || appearanceRefreshQueued) null else keys.peekPackage(packageName, cache::get)
  }

  fun get(packageName: String, activityName: String? = null): Bitmap? {
    if (!validDottedName(packageName) || packageName.length > 240) return null
    val activity = activityName?.takeIf { validDottedName(it) && it.length <= 240 }
    synchronized(lock) {
      if (!active) {
        // Only remember identities. Threads, decoding and Binder work wait for start().
        if (!started && !stopping) retainWantedLocked(packageName, activity)
        return null
      }
      val key = retainWantedLocked(packageName, activity)
      if (appearanceRefreshQueued) return null
      val stale = dynamicMinutes[key]?.let { it != System.currentTimeMillis() / 60_000L } == true ||
        calendarDays[key]?.let { it != localDayKey(System.currentTimeMillis()) } == true
      if (stale) {
        if (!eagerReload) cache.remove(key)
        else if (key !in pending && !retries.waiting(key)) enqueueLocked(key)
      }
      if ((!refreshOnMinute || !eagerReload) && weather[key]?.let {
          SystemClock.elapsedRealtime() >= it.deadline
        } == true && !handler.hasCallbacks(weatherCheck)) handler.post(weatherCheck)
      cache.get(key)?.let { return it }
      if (key in misses || key in pending || retries.waiting(key)) return null
      enqueueLocked(key)
    }
    return null
  }

  fun isActive(): Boolean = active && !stopping

  fun isSettled(): Boolean = synchronized(lock) {
    active && !stopping && !appearanceRefreshQueued && pending.isEmpty() && !retries.hasRetries
  }

  private fun retainWantedLocked(packageName: String, activity: String?): Key {
    val key = keys.retain(packageName, activity)
    // Bound cold requests and the active working set; never recycle host-owned bitmaps.
    wanted[key] = Unit
    if (wanted.size > maxIdentities) {
      val oldest = wanted.keys.first()
      wanted.remove(oldest)
      keys.remove(oldest)
      pending.remove(oldest)
      misses.remove(oldest)
      retries.remove(oldest)
      cache.remove(oldest)
    }
    return key
  }

  /** A definitive miss, distinct from an asynchronously pending snapshot. */
  fun isMissing(packageName: String, activityName: String? = null): Boolean = synchronized(lock) {
    val key = keys.find(packageName, activityName?.takeIf { validDottedName(it) && it.length <= 240 })
    key != null && key in misses
  }

  private fun appearanceChanged() {
    if (!watchThemeArchive) {
      invalidate()
      return
    }
    val notify = synchronized(lock) {
      if (!active) return
      // Evict stale light/dark snapshots immediately so SystemUI's own configuration pass
      // never binds previous-mode artwork during the 64ms coalesce window.
      store.bumpEpoch(notifyListeners = false)
      clearSnapshotsLocked()
      if (appearanceRefreshQueued) return@synchronized true
      // A theme apply can deliver a file event, a broadcast and a configuration change.
      appearanceRefreshQueued = handler.postDelayed(refreshAppearance, 64L)
      true
    }
    if (notify) sharedStore?.notifyEpochChanged()
  }

  /**
   * Schedules a lightweight worker check for theme-archive file replacement or dark/light mode
   * drift missed while a host window or process was idle or backgrounded.
   */
  fun checkArchiveChanged() {
    synchronized(lock) {
      if (!active || stopping || appearanceRefreshQueued || archiveCheckQueued) return
      archiveCheckQueued = handler.post(checkArchiveWork)
    }
  }

  /**
   * Handles a host configuration delivered synchronously by SystemUI's `ConfigurationControllerImpl`.
   * Invalidates immediately when the night bit or locale changes, OR when an earlier pre-dispatch
   * archive swap (`AppearanceFastSwap`) rendered snapshots against the previous night mode.
   *
   * Returns the bumped store revision when invalidation occurred, or null when unchanged.
   */
  fun onHostConfigurationChanged(config: android.content.res.Configuration): Long? {
    val keyChanged = observers.recordHostConfiguration(config)
    val nextNight = config.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
    val nextDark = if (nextNight == android.content.res.Configuration.UI_MODE_NIGHT_UNDEFINED) null
    else nextNight == android.content.res.Configuration.UI_MODE_NIGHT_YES
    val staleDark = synchronized(lock) {
      nextDark != null && lastLoadedDark != null && lastLoadedDark != nextDark
    }
    if (!keyChanged && !staleDark) return null
    val bumped = synchronized(lock) {
      if (!active) return null
      val rev = store.bumpEpoch(notifyListeners = false)
      clearSnapshotsLocked()
      if (!appearanceRefreshQueued) {
        appearanceRefreshQueued = handler.postDelayed(refreshAppearance, 64L)
      }
      rev
    }
    sharedStore?.notifyEpochChanged()
    return bumped
  }

  private fun verifyArchiveAndAppearance() {
    synchronized(lock) { archiveCheckQueued = false }
    if (!active) return
    val currentStamp = store.archive.currentStamp()
    val stampChanged = stampGeneration >= 0L && currentStamp != stamp
    val previousDark = lastLoadedDark
    val (config, authoritative) = observers.snapshotConfiguration()
    val darkChanged = previousDark != null && ThemeAppearanceResolver.resolveDarkMode(
      context = context,
      deliveredConfig = config,
      preferHostResources = watchThemeArchive,
      preferDeliveredConfig = authoritative,
      useNightModeOverride = false,
    ) != previousDark
    if (stampChanged || darkChanged) {
      stamp = null
      stampGeneration = -1L
      closeArchive()
      invalidate()
      runBeforeAppearanceReload()
    }
  }

  fun invalidate() {
    val notify = synchronized(lock) {
      if (!active) return
      if (appearanceRefreshQueued) handler.removeCallbacks(refreshAppearance)
      appearanceRefreshQueued = false
      store.bumpEpoch(notifyListeners = false)
      clearSnapshotsLocked()
      if (eagerReload) wanted.keys.forEach { enqueueLocked(it) }
      else scheduleReadyLocked()
      true
    }
    if (notify) sharedStore?.notifyEpochChanged()
  }

  private fun clearSnapshotsLocked() {
    cache.evictAll()
    handler.removeCallbacks(weatherCheck)
    weatherTemperature.clear()
    pending.clear()
    misses.clear()
    retries.clear()
    lastLoadedDark = null
    archiveCheckQueued = false
    handler.removeCallbacks(checkArchiveWork)
    handler.removeCallbacks(retryDue)
    notifyReady?.let { handler.removeCallbacks(it) }
    notifyReady = null
  }

  private fun enqueueLocked(key: Key) {
    pending += key
    if (!drainScheduled) {
      drainScheduled = true
      if (!handler.post(drainWork)) {
        drainScheduled = false
        pending.clear()
      }
    }
  }

  private fun scheduleReadyLocked() {
    if (!active || onReady == null) return
    notifyReady?.let {
      if (!eagerReload) return
      handler.removeCallbacks(it)
    }
    val generation = revision.get()
    val ready = object : Runnable {
      override fun run() {
        val publish = synchronized(lock) {
          if (notifyReady !== this) return
          notifyReady = null
          active && generation == revision.get()
        }
        if (publish) try {
          onReady.invoke()
        } catch (failure: Exception) {
          Log.w(TAG, "Native icon refresh unavailable", failure)
        }
      }
    }
    notifyReady = ready
    if (!handler.postDelayed(ready, 32L)) notifyReady = null
  }

  private fun drain() {
    synchronized(lock) {
      if (!active) return
      loadingBatch = true
    }
    try {
      drainBatch()
    } finally {
      synchronized(lock) {
        loadingBatch = false
        if (stopping) Thread.interrupted() // Do not carry cancellation into observer cleanup.
      }
    }
  }

  private fun drainBatch() {
    var changed = false
    // Yield to appearance events and retirement between small batches, rather than
    // queueing a runnable (and a palette Binder read) for every retained icon.
    repeat(8) {
      val next = synchronized(lock) {
        if (active) pending.firstOrNull()?.let { it to revision.get() } else null
      }
      if (next != null) changed = load(next.first, next.second) || changed
    }
    val more = synchronized(lock) {
      if (changed) scheduleReadyLocked()
      if (active && pending.isNotEmpty() && handler.post(drainWork)) true
      else {
        drainScheduled = false
        false
      }
    }
    if (!more) closeArchive()
  }

  private fun load(key: Key, generation: Long): Boolean {
    if (!active || generation != revision.get()) {
      closeArchive()
      return false
    }
    var bitmap: Bitmap? = null
    var dynamic = DynamicIconKind.NONE
    var reading: WeatherState? = null
    val now = System.currentTimeMillis()
    try {
      val currentStamp = store.archive.currentStamp()
      if (stampGeneration == generation && currentStamp != stamp) {
        closeArchive()
        invalidate()
        runBeforeAppearanceReload()
        return false
      }
      stamp = currentStamp
      stampGeneration = generation
      val hasArchive = currentStamp != null && currentStamp.regular &&
        currentStamp.size in 1..(1024L * 1024 * 1024)
      val canUseOriginal = key.name in originalOnMiss
      val component = IconPackComponent(key.name, key.activity)
      if (acceptsComponent?.invoke(component) == false) {
        return publish(key, generation, null, DynamicIconKind.NONE, now)
      }
      fun checkCurrent() { check(active && generation == revision.get()) }
      if (archiveGeneration != generation) {
        check(closeArchive())
        archiveGeneration = generation
      }
      val current = appearance ?: run {
        val (config, authoritative) = observers.snapshotConfiguration()
        val mode = store.readNightMode(context, generation)
        val dark = ThemeAppearanceResolver.resolveDarkMode(
          context = context,
          deliveredConfig = config,
          preferHostResources = watchThemeArchive,
          preferDeliveredConfig = authoritative,
          nightModeOverride = mode,
          useNightModeOverride = true,
        )
        lastLoadedDark = dark
        val palette = paletteState()
        val previousPalette = observedPalette
        if (previousPalette != null && previousPalette != palette) {
          observedPalette = palette
          paletteRevisionCounter.incrementAndGet()
          closeArchive()
          invalidate()
          runBeforeAppearanceReload()
          return false
        }
        observedPalette = palette
        val locale = ThemeAppearanceResolver.resolveLocale(
          context = context,
          deliveredConfig = config,
          preferHostResources = watchThemeArchive && !authoritative,
        )
        Appearance(dark, locale, palette).also { appearance = it }
      }
      val monetActive = current.palette ushr 48 == 1L
      if (!hasArchive && !canUseOriginal && !monetActive) return publish(key, generation, null, DynamicIconKind.NONE, now)
      val zip = if (hasArchive) acquireZip(currentStamp) else null
      if (hasArchive && zip == null && archiveGeneration != generation) return false
      var maskResolved = false
      var cachedMask: NativeAdaptiveIconMask? = null
      fun resolvedMask(): NativeAdaptiveIconMask? {
        if (!maskResolved) {
          cachedMask = zip?.let { SurfaceIconSnapshotRenderer.resolveMask(it, ::checkCurrent) }
          maskResolved = true
        }
        return cachedMask
      }
      if (zip != null) {
        val name = nativeLauncherActivityName(component) ?: key.name
        bitmap = SurfaceIconSnapshotRenderer.render(
          zip = zip,
          name = name,
          dark = current.dark,
          locale = current.locale,
          now = now,
          palette = current.palette,
          check = ::checkCurrent,
          packageName = key.name,
          resolvedMask = resolvedMask(),
          originalIcon = {
            SurfaceIconSnapshotRenderer.renderMonetOrOriginal(
              context, component, current.dark, current.palette, resolvedMask(),
              allowOriginalFallback = true, check = ::checkCurrent,
            )
          },
          weatherTemperature = { global ->
            weatherTemperature.read(context, global).also {
              reading = WeatherState(it, global, SystemClock.elapsedRealtime())
            }
          },
          onDynamicKind = { dynamic = it },
        )
      }
      if (bitmap == null && (canUseOriginal || monetActive)) {
        bitmap = SurfaceIconSnapshotRenderer.renderMonetOrOriginal(
          context, component, current.dark, current.palette, resolvedMask(),
          allowOriginalFallback = canUseOriginal, check = ::checkCurrent,
        )
      }
    } catch (failure: Exception) {
      if (active && generation == revision.get() && !warned) {
        warned = true
        Log.w(TAG, "Themed snapshot unavailable; retaining native app icon", failure)
      }
      return synchronized(lock) {
        if (!active || generation != revision.get() || key !in wanted) return@synchronized false
        pending -= key
        if (retries.failed(key, SystemClock.uptimeMillis())) {
          scheduleRetryLocked()
          false
        } else {
          if (cache.get(key) != null) {
            if (dynamicMinutes[key] != null) dynamicMinutes.update(key, now / 60_000L)
            if (calendarDays[key] != null) calendarDays[key] = localDayKey(now)
            weather[key]?.let {
              it.checkedAtElapsedMs = SystemClock.elapsedRealtime()
              scheduleWeatherLocked()
            }
            return@synchronized false
          }
          misses += key
          notifyOnMiss
        }
      }
    }
    return publish(key, generation, bitmap, dynamic, now, reading)
  }

  private fun acquireZip(currentStamp: ThemeFileStamp?): ZipFile? {
    archiveLease?.let { return it.zip }
    return when (val result = store.archive.acquire()) {
      is ProcessThemeArchive.AcquireResult.Acquired -> {
        if (result.lease.stamp != currentStamp) {
          result.lease.close()
          closeArchive()
          invalidate()
          runBeforeAppearanceReload()
          return null
        }
        archiveLease = result.lease
        result.lease.zip
      }
      is ProcessThemeArchive.AcquireResult.Unavailable -> {
        throw result.failure ?: java.io.IOException("Theme archive temporarily unavailable")
      }
      is ProcessThemeArchive.AcquireResult.Missing -> null
    }
  }

  private fun publish(
    key: Key, generation: Long, bitmap: Bitmap?, dynamic: DynamicIconKind, now: Long,
    reading: WeatherState? = null,
  ): Boolean =
    synchronized(lock) {
      if (!active || generation != revision.get() || key !in wanted) {
        bitmap?.recycle()
        return@synchronized false
      }
      pending -= key
      retries.remove(key)
      if (bitmap != null) {
        misses.remove(key)
        dynamicMinutes.update(key, dynamic.minuteKey(now / 60_000L))
        val hadCalendar = calendarDays.isNotEmpty()
        val day = dynamic.dayKey(now)
        if (day != null) calendarDays[key] = day else calendarDays.remove(key)
        if (hadCalendar != calendarDays.isNotEmpty()) queueTickUpdateLocked()
        val hadWeather = weather.isNotEmpty()
        if (dynamic == DynamicIconKind.WEATHER && reading != null) {
          val previous = weather[key]
          weather[key] = if (reading.temperature == null && previous?.temperature != null) {
            WeatherState(previous.temperature, reading.global, reading.checkedAtElapsedMs)
          } else reading
        } else weather.remove(key)
        if (hadWeather != weather.isNotEmpty()) queueTickUpdateLocked()
        if (dynamic == DynamicIconKind.WEATHER || hadWeather != weather.isNotEmpty()) scheduleWeatherLocked()
        cache.put(key, bitmap)
      } else {
        cache.remove(key)
        misses += key
      }
      bitmap != null || notifyOnMiss
    }

  private fun closeArchive(): Boolean {
    return try {
      val leaseOk = archiveLease?.releaseAndReport() ?: true
      archiveLease = null
      val idleOk = if (sharedStore == null) store.archive.releaseIdle() else true
      archiveGeneration = -1L
      appearance = null
      leaseOk && idleOk
    } catch (failure: Exception) {
      Log.w(TAG, "Could not close themed icon archive", failure)
      false
    }
  }

  /**
   * Framework retirement calls this outside hooks. Wait without holding the admission lock;
   * main/worker callers only request shutdown. Timeout or incomplete cleanup blocks retirement.
   */
  fun stop(): Boolean {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(STOP_TIMEOUT_MS)
    requestStop()
    return awaitStopped(deadline)
  }

  /** Close admission immediately; let independent owners drain in parallel. */
  fun requestStop() {
    synchronized(lock) {
      if (!stopping) {
        stopping = true
        active = false
        cleanupStage = "queued"
        revision.incrementAndGet()
        if (started && ::handler.isInitialized) {
          handler.removeCallbacksAndMessages(null)
          // Never interrupt registration or a cleanup already running on this looper.
          // The batch cannot finish and move to cleanup while this lock is held.
          if (loadingBatch && Thread.currentThread() !== thread) thread.interrupt()
        } else if (!started) {
          wanted.clear()
          keys.clear()
          cleanupComplete = true
          cleanupStage = "complete"
        }
      }
      if (!cleanupComplete && !cleanupScheduled && started && ::handler.isInitialized) {
        cleanupScheduled = true
        if (!handler.post { cleanup() }) {
          cleanupScheduled = false
          Log.w(TAG, "Could not enqueue icon-cache cleanup; retirement remains blocked")
        }
      }
    }
  }

  fun awaitStopped(deadline: Long): Boolean {
    // A failed cleanup leaves the worker alive for a later explicit retry.
    // Wait for this attempt's result as well as thread termination.
    if (Thread.currentThread() === thread || Looper.myLooper() == Looper.getMainLooper()) {
      return cleanupComplete && !thread.isAlive
    }
    synchronized(lock) {
      while (cleanupScheduled) {
        val remaining = deadline - System.nanoTime()
        if (remaining <= 0) return false
        try {
          TimeUnit.NANOSECONDS.timedWait(lock, remaining)
        } catch (_: InterruptedException) {
          Thread.currentThread().interrupt()
          return false
        }
      }
      if (!cleanupComplete) return false
    }
    if (thread.isAlive) {
      if (Thread.currentThread() === thread || Looper.myLooper() == Looper.getMainLooper()) return false
      val remaining = deadline - System.nanoTime()
      if (remaining <= 0) return false
      try {
        TimeUnit.NANOSECONDS.timedJoin(thread, remaining)
      } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        return false
      }
    }
    return cleanupComplete && !thread.isAlive
  }

  fun retirementStatus(): String =
    "stage=$cleanupStage cleanupComplete=$cleanupComplete worker=${thread.state}"

  private fun cleanup() {
    cleanupStage = "close archive"
    var complete = closeArchive()
    if (sharedStore == null) {
      complete = store.close() && complete
    }
    try {
      complete = observers.unregisterAll { stage -> cleanupStage = stage } && complete
      synchronized(lock) {
        clearSnapshotsLocked()
        wanted.clear()
        keys.clear()
      }
      cleanupComplete = complete
      cleanupStage = if (complete) "complete" else "cleanup failed"
    } finally {
      if (cleanupComplete) thread.quitSafely()
      synchronized(lock) {
        cleanupScheduled = false
        lock.notifyAll()
      }
    }
  }

  private companion object {
    const val TAG = "KeiHomeSurfaceIcons"
    const val STOP_TIMEOUT_MS = 5_000L
    const val TICK_UNREGISTER_DEBOUNCE_MS = 2_000L
  }
}

/** Folded replay must never admit an evicted source into the working set. */
internal inline fun <T> SurfaceIconKeyIndex.peekPackage(name: String, read: (Key) -> T?): T? =
  find(name, null)?.let(read)
