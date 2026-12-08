package os.kei.hyper.home.iconpack

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Animatable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import android.util.TypedValue
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import os.kei.hyper.home.data.AppDisplayStorage
import os.kei.hyper.home.data.IconMaskMode
import os.kei.hyper.home.data.RecommendedIconMappings

/** Shared snapshots: the UI must not mutate or recycle these bitmaps. Null is an unavailable
 * preview, never a reason to substitute a recolored or unrelated application icon. */
internal data class IconPackPreviews(
  val light: Bitmap? = null,
  val dark: Bitmap? = null,
  val lightFailure: String? = null,
  val darkFailure: String? = null,
  val hasDedicatedDark: Boolean = false,
  val darkNativelyDimmed: Boolean = false,
)

internal class IconPackPreviewRepository(
  context: Context,
  dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
  private val application = context.applicationContext
  private val archivePool = ChannelZipArchivePool(maxOpen = 4)
  private val renderer = IconPackRenderer(application, archivePool = archivePool)
  private val worker = dispatcher.limitedParallelism(
    (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4),
  )
  private val lock = Any()
  private val generation = java.util.concurrent.atomic.AtomicLong(0L)
  private val requests = Array(32) { Mutex() }
  private val sessionLock = Any()
  private val sessions = LinkedHashMap<SessionKey, PooledSession>(8, 0.75f, true)
  private val cacheRevision = MutableStateFlow(0)
  val revision = cacheRevision.asStateFlow()
  private val policyLock = Any()
  private val maskFile = File(application.filesDir, "icon-shape/custom-mask.json")
  private val preferences by lazy { AppDisplayStorage.open(application) }
  private var defaultPolicy: Pair<PolicyStamp, IconMaskPolicy>? = null
  private val cache = object : LruCache<Key, IconPackPreviews>(4 * 1024 * 1024) {
    override fun sizeOf(key: Key, value: IconPackPreviews) =
      (value.light?.allocationByteCount ?: 0) + (value.dark?.allocationByteCount ?: 0)
  }

  private class PooledSession(val session: IconPackRenderer.Session) {
    var activeUsers = 0
    var retired = false
  }

  private inner class SessionLease(private val pooled: PooledSession) : Closeable {
    val session: IconPackRenderer.Session get() = pooled.session
    private var released = false

    override fun close() {
      val toClose = synchronized(sessionLock) {
        if (released) return
        released = true
        pooled.activeUsers--
        if (pooled.retired && pooled.activeUsers == 0) pooled.session else null
      }
      toClose?.close()
    }
  }

  private fun acquireSession(
    pack: IconPackDescriptor,
    dark: Boolean,
    policy: IconMaskPolicy,
    clipOutput: Boolean,
    preserved: Set<String>,
    mappings: RecommendedIconMappings,
    allowRuntimeOverride: Boolean,
    cfg: Configuration,
    densityDpi: Int,
    requestedGeneration: Long,
  ): SessionLease {
    val key = SessionKey(
      packId = pack.id,
      source = pack.source,
      format = pack.format,
      fileStamps = sourceStamps(pack.source),
      entriesIdentity = 31 * pack.entries.size + pack.recommendedAliases.hashCode(),
      dark = dark,
      layoutDirection = cfg.layoutDirection,
      localeTags = cfg.locales.toLanguageTags(),
      density = densityDpi,
      mask = policy.identity,
      clipped = clipOutput,
      preserved = preserved,
      mappings = mappings,
      allowRuntimeOverride = allowRuntimeOverride,
      generation = requestedGeneration,
    )
    synchronized(sessionLock) {
      sessions[key]?.let { existing ->
        if (!existing.retired) {
          existing.activeUsers++
          return SessionLease(existing)
        }
      }
    }
    val opened = renderer.open(
      pack = pack,
      dark = dark,
      maskPolicy = policy,
      clipOutput = clipOutput,
      preservedPackages = preserved,
      recommendedMappings = mappings,
      allowRuntimeOverride = allowRuntimeOverride,
      trackUsage = false,
    )
    val toClose = mutableListOf<IconPackRenderer.Session>()
    val lease = synchronized(sessionLock) {
      if (requestedGeneration != generation.get()) {
        val transient = PooledSession(opened).apply { activeUsers = 1; retired = true }
        return@synchronized SessionLease(transient)
      }
      sessions[key]?.let { existing ->
        if (!existing.retired) {
          existing.activeUsers++
          toClose += opened
          return@synchronized SessionLease(existing)
        }
      }
      val pooled = PooledSession(opened).apply { activeUsers = 1 }
      sessions[key] = pooled
      while (sessions.size > MAX_POOLED_SESSIONS) {
        val iterator = sessions.entries.iterator()
        val eldest = iterator.next()
        if (eldest.value === pooled) break
        iterator.remove()
        eldest.value.retired = true
        if (eldest.value.activeUsers == 0) toClose += eldest.value.session
      }
      SessionLease(pooled)
    }
    toClose.forEach { it.close() }
    return lease
  }

  private fun sourceStamps(source: IconPackSource): List<Long> = when (source) {
    is IconPackSource.Installed -> listOf(source.versionCode, source.updatedAt)
    is IconPackSource.Generated -> listOf(source.file.length(), source.file.lastModified())
    is IconPackSource.Imported -> listOf(
      source.record.originalFile.length(),
      source.record.originalFile.lastModified(),
      source.record.iconsFile?.length() ?: -1L,
      source.record.iconsFile?.lastModified() ?: -1L,
    )
    is IconPackSource.Builtin -> listOf(source.record.id.hashCode().toLong())
  }

  suspend fun load(pack: IconPackDescriptor, entry: IconPackEntry, sizePx: Int = 128,
    maskPolicy: IconMaskPolicy? = null, clipOutput: Boolean = true,
    preservedPackages: Set<String>? = null, recommendedMappings: RecommendedIconMappings? = null,
    allowRuntimeOverride: Boolean = true): IconPackPreviews {
    require(sizePx in 1..512)
    val requestedGeneration = generation.get()
    return withContext(worker) {
      val caller = currentCoroutineContext()
      caller.ensureActive()
      val policy = maskPolicy ?: defaultMaskPolicy()
      val preserved = preservedPackages ?: os.kei.hyper.home.data.PreservedIcons.snapshot(application)
      val mappings = recommendedMappings ?: RecommendedIconMappings.snapshot(application)
      val cfg = application.resources.configuration
      val densityDpi = application.resources.displayMetrics.densityDpi
      val isPreserved = (entry.component ?: entry.nativeName?.let(::componentFromNativeName))
        ?.packageName in preserved
      val key = Key(pack.id, pack.source, sourceStamps(pack.source), entry.key, sizePx, cfg.layoutDirection,
        cfg.locales.toLanguageTags(), densityDpi,
        policy.identity, clipOutput, isPreserved, mappings, allowRuntimeOverride)
      synchronized(lock) { cache.get(key)?.let { return@withContext it } }
      requests[(key.hashCode() and Int.MAX_VALUE) % requests.size].withLock {
        synchronized(lock) {
          if (generation.get() == requestedGeneration) cache.get(key)?.let { return@withContext it }
        }
        fun render(dark: Boolean): Pair<IconPackRenderer.RenderOutcome?, String?> = try {
          caller.ensureActive()
          val outcome = acquireSession(pack, dark, policy, clipOutput, preserved, mappings,
            allowRuntimeOverride, cfg, densityDpi, requestedGeneration).use { lease ->
            lease.session.renderOutcome(entry, sizePx) { caller.ensureActive() }
          }
          outcome to if (outcome == null) "No static artwork for this mode" else null
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: Exception) { null to (failure.message ?: "Artwork cannot be previewed") }
        val (lightOutcome, lightFailure) = render(false)
        val (darkOutcome, darkFailure) = render(true)
        val light = lightOutcome?.bitmap
        val dark = darkOutcome?.bitmap
        val darkNativelyDimmed = darkOutcome?.usedNativeColorOsDimming == true
        val hasDedicatedDark = darkOutcome?.hasDistinctDarkSource == true ||
          (!darkNativelyDimmed && light != null && dark != null && !light.sameAs(dark))
        val result = IconPackPreviews(
          light = light,
          dark = dark,
          lightFailure = lightFailure,
          darkFailure = darkFailure,
          hasDedicatedDark = hasDedicatedDark,
          darkNativelyDimmed = darkNativelyDimmed,
        )
        synchronized(lock) {
          caller.ensureActive()
          if (generation.get() == requestedGeneration && (light != null || dark != null)) cache.put(key, result)
        }
        result
      }
    }
  }

  /** Never consult pending private mask settings when previewing a published theme. */
  suspend fun loadApplied(pack: IconPackDescriptor, entry: IconPackEntry, sizePx: Int = 128): IconPackPreviews =
    load(pack, entry, sizePx, maskPolicy = IconMaskPolicy(false), clipOutput = false,
      preservedPackages = emptySet(), recommendedMappings = RecommendedIconMappings.NONE)

  private fun defaultMaskPolicy(): IconMaskPolicy {
    val stamp = PolicyStamp(
      IconMaskPolicy.resolveStoredMode(preferences, hasCustom = maskFile.isFile),
      maskFile.length(),
      maskFile.lastModified(),
      CustomIconMaskStore.currentRevision(),
      generation.get(),
    )
    return synchronized(policyLock) {
      defaultPolicy?.takeIf { it.first == stamp }?.second
        ?: IconMaskPolicy.snapshot(application, stamp.mode).also { defaultPolicy = stamp to it }
    }
  }

  /** Worker-only snapshot shared by direct artwork previews outside pack descriptors. */
  internal fun maskSnapshot(): IconMaskPolicy = defaultMaskPolicy()

  fun sizeBytes(): Int = synchronized(lock) { cache.size() }
  fun clear() {
    generation.incrementAndGet()
    synchronized(lock) {
      cache.evictAll()
      cacheRevision.value++
    }
    val toClose = synchronized(sessionLock) {
      val closable = mutableListOf<IconPackRenderer.Session>()
      for (pooled in sessions.values) {
        pooled.retired = true
        if (pooled.activeUsers == 0) closable += pooled.session
      }
      sessions.clear()
      closable
    }
    toClose.forEach { it.close() }
    renderer.clearCaches()
    archivePool.clear()
  }

  private fun componentFromNativeName(nativeName: String): IconPackComponent? =
    IconPackComponent.parse(if ('#' in nativeName) nativeName.replace('#', '/') else nativeName)

  private data class PolicyStamp(
    val mode: IconMaskMode,
    val size: Long,
    val modified: Long,
    val storeRevision: Long,
    val generation: Long,
  )
  private data class Key(val packId: String, val source: IconPackSource, val stamps: List<Long>, val entry: String,
    val size: Int, val layoutDirection: Int, val localeTags: String, val density: Int,
    val mask: String, val clipped: Boolean, val preserved: Boolean, val mappings: RecommendedIconMappings,
    val allowRuntimeOverride: Boolean)
  private data class SessionKey(
    val packId: String,
    val source: IconPackSource,
    val format: IconPackFormat,
    val fileStamps: List<Long>,
    val entriesIdentity: Int,
    val dark: Boolean,
    val layoutDirection: Int,
    val localeTags: String,
    val density: Int,
    val mask: String,
    val clipped: Boolean,
    val preserved: Set<String>,
    val mappings: RecommendedIconMappings,
    val allowRuntimeOverride: Boolean,
    val generation: Long,
  )

  companion object {
    private const val MAX_POOLED_SESSIONS = 6
  }
}

/** Used by preview and explicit static export, with one resource session for a batch. */
internal class IconPackRenderer(
  private val context: Context,
  private val colorOsSources: ColorOsFallbackRenderer.Sources? = null,
  private val archivePool: ChannelZipArchivePool? = null,
) {
  private val android = AndroidIconPackResources(context)
  private val maskLock = Any()
  private val previewMasks = LruCache<MaskKey, ResolvedMask>(16)
  private val previewConfigs = LruCache<SourceKey, PreviewConfig>(8)

  private data class SourceKey(val source: IconPackSource, val format: IconPackFormat, val stamps: List<Long>)
  private data class MaskKey(val source: SourceKey, val policy: String)
  private data class ResolvedMask(val value: NativeAdaptiveIconMask?)
  private data class PreviewConfig(val bytes: ByteArray?, val legacy: Boolean, val cacheable: Boolean = true)

  fun clearCaches() {
    synchronized(maskLock) {
      previewMasks.evictAll()
      previewConfigs.evictAll()
    }
  }

  private fun previewMask(pack: IconPackDescriptor, policy: IconMaskPolicy): NativeAdaptiveIconMask? {
    val files = when (val source = pack.source) {
      is IconPackSource.Imported -> listOfNotNull(source.record.originalFile, source.record.iconsFile)
      is IconPackSource.Generated -> listOf(source.file)
      else -> emptyList()
    }
    val sourceKey = SourceKey(pack.source, pack.format, files.flatMap { listOf(it.length(), it.lastModified()) })
    val key = MaskKey(sourceKey, policy.identity)
    return synchronized(maskLock) {
      previewMasks.get(key)?.let { return@synchronized it.value }
      val cached = previewConfigs.get(sourceKey)
      val config = cached ?: readPreviewConfig(pack).also {
        if (it.cacheable) previewConfigs.put(sourceKey, it)
      }
      policy.resolve(config.bytes, config.legacy).also {
        if (config.cacheable) previewMasks.put(key, ResolvedMask(it))
      }
    }
  }

  private fun readPreviewConfig(pack: IconPackDescriptor): PreviewConfig {
    if (pack.format !in setOf(IconPackFormat.MIUI_MTZ, IconPackFormat.MIUI_ICONS))
      return PreviewConfig(null, false)
    return try {
      when (val source = pack.source) {
        is IconPackSource.Builtin -> PreviewConfig(
          if (NativeIconShapeConfig.PATH in source.record.paths)
            source.record.read(NativeIconShapeConfig.PATH, NativeIconShapeConfig.MAX_BYTES) else null,
          NativeIconShapeConfig.hasLegacyStyle(source.record.paths.asSequence()))
        is IconPackSource.Installed -> PreviewConfig(null, false)
        else -> {
          val file = when (source) {
            is IconPackSource.Generated -> source.file
            is IconPackSource.Imported -> if (pack.format == IconPackFormat.MIUI_MTZ)
              source.record.iconsFile ?: throw IconPackException("Missing native icons module")
            else source.record.originalFile
            else -> error("Unsupported native source")
          }
          ZipFile(file).use { zip ->
            val legacy = NativeIconShapeConfig.hasLegacyStyle(
              zip.entries().asSequence().filterNot { it.isDirectory }.map { it.name })
            val bytes = zip.getEntry(NativeIconShapeConfig.PATH)?.let { item ->
              require(item.size in 1..NativeIconShapeConfig.MAX_BYTES.toLong())
              zip.getInputStream(item).use { it.readNBytes(NativeIconShapeConfig.MAX_BYTES + 1) }
            }
            PreviewConfig(bytes, legacy)
          }
        }
      }
    } catch (cancelled: CancellationException) { throw cancelled
    } catch (_: Exception) {
      // An unreadable authored program must not become a missing program and select fallback,
      // and transient I/O errors must not permanently poison the mask cache.
      PreviewConfig(byteArrayOf(), true, cacheable = false)
    }
  }

  internal data class RenderOutcome(
    val bitmap: Bitmap,
    val resolvedRule: IconMappingRule? = null,
    val fromSupplement: Boolean = false,
    val hasDistinctDarkSource: Boolean = false,
    val usedOriginalAppIcon: Boolean = false,
    val usedNativeColorOsDimming: Boolean = false,
  )

  fun open(pack: IconPackDescriptor, dark: Boolean, colorOsFallback: IconPackDescriptor? = null,
    maskPolicy: IconMaskPolicy? = null, clipOutput: Boolean = true,
    preservedPackages: Set<String> = os.kei.hyper.home.data.PreservedIcons.snapshot(context),
    recommendedMappings: RecommendedIconMappings = RecommendedIconMappings.snapshot(context),
    packageMappingExclusions: Set<String> = emptySet(),
    nameMatcher: IconNameMatcher? = null,
    contestedForeignClasses: Set<String> = emptySet(),
    allowColorOsGeneric: Boolean = true,
    allowRuntimeOverride: Boolean = true,
    fallbackForeignOriginal: Boolean = true,
    trackUsage: Boolean = true,
    reuseBuiltinFd: Boolean = false): Session {
    val pack = BuiltinColorOsMappings.selected(pack, recommendedMappings.colorOsThemeStores)
    val resources = when (val source = pack.source) {
      is IconPackSource.Installed -> {
        val info = context.packageManager.getPackageInfo(source.packageName, PackageManager.PackageInfoFlags.of(0))
        if (info.longVersionCode != source.versionCode || info.lastUpdateTime != source.updatedAt) {
          throw IconPackException("Icon pack changed; refresh the catalog")
        }
        android.installed(info.applicationInfo ?: throw IconPackException("Missing application resources"), dark)
      }
      is IconPackSource.Imported -> if (pack.format == IconPackFormat.APK) android.archive(source.record.originalFile, dark) else null
      is IconPackSource.Builtin -> null
      is IconPackSource.Generated -> null
    }
    return Session(pack, dark, resources, colorOsFallback, maskPolicy, clipOutput,
      preservedPackages, recommendedMappings, packageMappingExclusions,
      nameMatcher, contestedForeignClasses, allowColorOsGeneric, allowRuntimeOverride,
      fallbackForeignOriginal, trackUsage, reuseBuiltinFd)
  }

  inner class Session(
    private val pack: IconPackDescriptor,
    private val dark: Boolean,
    private val android: AndroidIconPackResources.Session?,
    private val supplementary: IconPackDescriptor?,
    maskPolicy: IconMaskPolicy?,
    private val clipOutput: Boolean,
    private val preservedPackages: Set<String>,
    private val recommendedMappings: RecommendedIconMappings,
    private val packageMappingExclusions: Set<String>,
    private val nameMatcher: IconNameMatcher? = null,
    private val contestedForeignClasses: Set<String> = emptySet(),
    private val allowColorOsGeneric: Boolean = true,
    private val allowRuntimeOverride: Boolean = true,
    private val fallbackForeignOriginal: Boolean = true,
    private val trackUsage: Boolean = true,
    private val reuseBuiltinFd: Boolean = false,
  ) : Closeable {
    private val builtinSessionState = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
      if (reuseBuiltinFd) (pack.source as? IconPackSource.Builtin)?.record?.openReadSession() else null
    }
    private fun readBuiltinLayerBytes(record: BuiltinIconPack, path: String, maxBytes: Int, check: () -> Unit): ByteArray =
      if (reuseBuiltinFd) record.read(path, maxBytes, builtinSessionState.value, check)
      else record.read(path, maxBytes, check)

    private val nativeMask by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { NativeAdaptiveIconMask.load() }
    private val previewMask by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
      previewMask(pack, maskPolicy ?: IconMaskPolicy.snapshot(context))
    }
    private val originals by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
      pack.colorOsProfile?.let {
        ColorOsFallbackRenderer(
          context,
          style = it.style,
          sources = colorOsSources ?: ColorOsFallbackRenderer.Sources(context),
          useStyleGeometry = previewMask == null,
        )
      }
    }
    private val styleMaskLock = Any()
    private var styleMaskLoaded = false
    private var styleMask: Bitmap? = null
    private val styleMaskScaled = mutableMapOf<Int, Bitmap>()
    private fun loadStyleMask(check: () -> Unit): Bitmap? {
      if (previewMask != null) return null
      val profile = pack.colorOsProfile ?: return null
      synchronized(styleMaskLock) {
        if (!styleMaskLoaded) {
          val bytes = when (val source = pack.source) {
            is IconPackSource.Builtin -> readBuiltinLayerBytes(source.record, profile.maskPath, 4 * 1024 * 1024, check)
            else -> profile.read(profile.maskPath, check)
          }
          IconRasterHeader.requireSquareLossless(bytes, check = check)
          styleMask = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: throw IconPackException("Invalid ColorOS shape mask")
          styleMaskLoaded = true
        }
        return styleMask
      }
    }
    private fun colorOsFallbackMask(check: () -> Unit): Bitmap? {
      if (previewMask != null) return null
      return loadStyleMask(check)
    }
    private fun applyColorOsStyleMask(icon: Bitmap, sizePx: Int, dimInDark: Boolean, check: () -> Unit): Bitmap {
      val mask = loadStyleMask(check) ?: return if (dimInDark) dimBitmap(icon) else icon
      val cs = icon.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB)
      val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888, true, cs)
      val canvas = Canvas(out)
      val materialInset = pack.colorOsProfile?.style == "material"
      val dst = if (materialInset) {
        val extent = kotlin.math.ceil(sizePx * 0.8375f).toInt()
        val offset = (sizePx - extent) / 2
        Rect(offset, offset, offset + extent, offset + extent)
      } else {
        Rect(0, 0, sizePx, sizePx)
      }
      val key = (sizePx shl 16) or dst.width()
      val scaledMask = synchronized(styleMaskLock) {
        styleMaskScaled.getOrPut(key) {
          if (mask.width == dst.width() && mask.height == dst.height()) mask
          else Bitmap.createScaledBitmap(mask, dst.width(), dst.height(), true)
        }
      }
      val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        if (dimInDark) colorFilter = PublishedDarkIconDimming.nightDimmingPaint().colorFilter
      }
      canvas.drawBitmap(icon, null, dst, drawPaint)
      val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
      }
      canvas.drawBitmap(scaledMask, null, dst, maskPaint)
      return out
    }
    private fun dimBitmap(source: Bitmap): Bitmap {
      val cs = source.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB)
      val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888, true, cs)
      out.density = source.density
      Canvas(out).drawBitmap(source, 0f, 0f, PublishedDarkIconDimming.nightDimmingPaint())
      return out
    }
    private val nativePairs = ConcurrentHashMap<IconPackComponent, Boolean>()
    private val supplementState = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
      // Supplemental ColorOS artwork runs BEFORE Perfect/System fallback, so it must only supply
      // explicit ColorOS artwork and never pre-empt Perfect/System fallback with generic APK rasterization.
      supplementary?.let { open(it, dark, maskPolicy = maskPolicy, clipOutput = false,
        preservedPackages = preservedPackages, recommendedMappings = recommendedMappings,
        packageMappingExclusions = packageMappingExclusions + packageMappings.authoredTargets,
        contestedForeignClasses = contestedForeignClasses,
        allowColorOsGeneric = false, allowRuntimeOverride = allowRuntimeOverride,
        fallbackForeignOriginal = fallbackForeignOriginal, trackUsage = trackUsage) }
    }
    private val supplement by supplementState
    private val mappingResolver by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
      IconMappingResolver(pack, recommendedMappings, packageMappingExclusions, nameMatcher, contestedForeignClasses)
    }
    private val packageMappings get() = mappingResolver.packageMappings
    private val nightProofs = ConcurrentHashMap<String, Boolean>()
    private val nightResourceState = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
      if (dark) android else when (val source = pack.source) {
        is IconPackSource.Installed -> {
          val info = context.packageManager.getApplicationInfo(source.packageName, PackageManager.ApplicationInfoFlags.of(0))
          this@IconPackRenderer.android.installed(info, true)
        }
        is IconPackSource.Imported -> if (pack.format == IconPackFormat.APK)
          this@IconPackRenderer.android.archive(source.record.originalFile, true) else null
        else -> null
      }
    }
    private val nativeConsulted = ConcurrentHashMap.newKeySet<IconPackComponent>()
    private val runtimeArtwork = ConcurrentHashMap.newKeySet<IconPackComponent>()
    private val runtimeMonochrome = ConcurrentHashMap.newKeySet<IconPackComponent>()
    val nativeAdaptationTargets: Set<IconPackComponent> get() = nativeConsulted +
      if (supplementState.isInitialized()) supplement?.nativeAdaptationTargets.orEmpty() else emptySet()
    fun usedRuntimeArtwork(target: IconPackComponent): Boolean = target in runtimeArtwork ||
      supplementState.isInitialized() && supplement?.usedRuntimeArtwork(target) == true
    fun usedRuntimeMonochrome(target: IconPackComponent): Boolean = target in runtimeMonochrome ||
      supplementState.isInitialized() && supplement?.usedRuntimeMonochrome(target) == true

    private fun matching(target: IconPackComponent): IconPackEntry? = mappingResolver.exactMatch(target)

    private fun readArchiveBytes(file: File, path: String, maxBytes: Int, check: () -> Unit): ByteArray {
      val pool = archivePool
      if (pool != null) {
        return pool.acquire(file).use { lease -> lease.archive.readEntry(path, maxBytes, check) }
      }
      return IconPackArchive.readEntry(file, path, maxBytes, check)
    }

    private fun hasNight(entry: IconPackEntry): Boolean {
      nightProofs[entry.key]?.let { return it }
      val computed = entry.hasDedicatedNightArtwork() || run {
        val resource = entry.dark as? IconPackArtwork.Resource ?: return@run false
        val session = nightResourceState.value ?: return@run false
        val resources = session.resources
        val id = session.drawableId(resource.drawable)
        if (id == 0) return@run false
        val value = TypedValue()
        resources.getValue(id, value, true)
        value.string?.toString()?.substringBeforeLast('/')?.split('/')?.any {
          it.split('-').contains("night")
        } == true
      }
      nightProofs.putIfAbsent(entry.key, computed)
      return computed
    }

    private fun hasNativeDayNightCached(
      fallbackRenderer: ColorOsFallbackRenderer,
      target: IconPackComponent,
      check: () -> Unit,
    ): Boolean {
      nativePairs[target]?.let { return it }
      val computed = fallbackRenderer.hasNativeDayNight(target, check)
      nativePairs.putIfAbsent(target, computed)
      return computed
    }

    fun prefersAppIcon(target: IconPackComponent, entry: IconPackEntry?, check: () -> Unit): Boolean {
      if (!allowRuntimeOverride || !allowColorOsGeneric) return false
      val source = pack.colorOsProfile?.source(target)
      val fallbackRenderer = originals ?: return false
      if (entry?.artwork(dark) == null || source?.runtimeArtwork(dark) != true) return false
      if (trackUsage) nativeConsulted += target
      return hasNativeDayNightCached(fallbackRenderer, target, check)
    }

    fun resolve(target: IconPackComponent): IconMappingResolution? =
      mappingResolver.resolve(target, dark, supportsNight = ::hasNight)

    /** Explicit artwork precedes official app adaptations; downloaded OEM art is fallback. */
    fun renderTarget(entry: IconPackEntry?, target: IconPackComponent?, sizePx: Int, check: () -> Unit): Bitmap? =
      renderInternal(resolution = null, explicitEntry = entry, useExplicitEntry = true, target = target,
        sizePx = sizePx, check = check)?.bitmap

    internal fun renderResolved(
      resolution: IconMappingResolution?,
      target: IconPackComponent?,
      sizePx: Int,
      check: () -> Unit,
    ): RenderOutcome? =
      renderInternal(resolution = resolution, explicitEntry = null, useExplicitEntry = false, target = target,
        sizePx = sizePx, check = check)

    private fun renderInternal(
      resolution: IconMappingResolution?,
      explicitEntry: IconPackEntry?,
      useExplicitEntry: Boolean,
      target: IconPackComponent?,
      sizePx: Int,
      check: () -> Unit,
    ): RenderOutcome? {
      if (target != null && target.packageName in preservedPackages) {
        val raw = OriginalAppIcons.render(context, target, sizePx, dark, check) ?: return null
        return RenderOutcome(raw, usedOriginalAppIcon = true)
      }
      val outcome = renderTargetOutcome(resolution, explicitEntry, useExplicitEntry, target, sizePx, check, null)
        ?: return null
      if (!clipOutput) return outcome
      return outcome.copy(bitmap = maskOutput(outcome.bitmap))
    }

    /** Final static outputs need the same shape even when the native loader bypasses MAML. */
    fun maskOutput(bitmap: Bitmap): Bitmap {
      return try {
        val clipped = IconMaskPolicy.clipIfExceeds(bitmap, previewMask)
        clipped.also { if (it !== bitmap) bitmap.recycle() }
      } catch (failure: Throwable) {
        bitmap.recycle()
        throw failure
      }
    }

    fun completedEntry(target: IconPackComponent, existing: IconPackEntry?): IconPackEntry? =
      mappingResolver.resolve(target, dark, existing, useExplicitExisting = true, supportsNight = ::hasNight)?.entry

    private fun completionDonor(target: IconPackComponent, entry: IconPackEntry?): IconPackEntry? =
      mappingResolver.completionDonor(target, dark, entry, ::hasNight)?.entry

    private fun monochromeTarget(target: IconPackComponent): IconPackComponent =
      completionDonor(target, allowedEntry(matching(target), target))?.component ?: target

    private fun packageDonor(target: IconPackComponent, entry: IconPackEntry? = null): IconPackEntry? =
      mappingResolver.packageDonor(target, entry ?: matching(target))?.entry

    fun hasPackageMapping(target: IconPackComponent): Boolean =
      target.packageName in RecommendedPackageIcons.TARGETS && target.packageName !in preservedPackages &&
        (packageDonor(target) != null || supplement?.hasPackageMapping(target) == true)

    private fun allowedEntry(entry: IconPackEntry?, target: IconPackComponent? = null): IconPackEntry? =
      mappingResolver.allowedEntry(entry, target)

    private fun renderTargetOutcome(
      suppliedResolution: IconMappingResolution?,
      explicitEntry: IconPackEntry?,
      useExplicitEntry: Boolean,
      target: IconPackComponent?,
      sizePx: Int,
      check: () -> Unit,
      adaptiveMask: NativeAdaptiveIconMask?,
    ): RenderOutcome? {
      val resolved = if (useExplicitEntry) {
        if (target != null) {
          mappingResolver.resolve(target, dark, explicitEntry, useExplicitExisting = true, supportsNight = ::hasNight)
        } else {
          allowedEntry(explicitEntry, null)?.let { IconMappingResolution(it, IconMappingRule.EXACT_MATCH) }
        }
      } else {
        suppliedResolution
      }
      val entry = resolved?.entry
      val resolvedRule = resolved?.rule?.takeIf { it.isRecommended }
      val isolatedForeign = target != null &&
        ForeignLauncherClasses.isolatedForeignClass(target, contestedForeignClasses) != null
      if (target != null && isolatedForeign && entry == null) {
        if (supplementary != null) {
          supplement?.renderTargetOutcome(
            supplement?.resolve(target), null, useExplicitEntry = false,
            target = target, sizePx = sizePx, check = check, adaptiveMask = adaptiveMask,
          )?.let { return it.copy(fromSupplement = true) }
        }
        return if (fallbackForeignOriginal) {
          OriginalAppIcons.render(context, target, sizePx, dark, check)
            ?.let { RenderOutcome(it, usedOriginalAppIcon = true) }
        } else null
      }
      if (target != null && prefersAppIcon(target, entry, check)) {
        val fallbackRenderer = originals!!
        val raw = fallbackRenderer.render(target, dark, sizePx, mask = colorOsFallbackMask(check), check = check)
        if (raw != null) {
          return RenderOutcome(
            bitmap = raw,
            resolvedRule = null,
            fromSupplement = false,
            hasDistinctDarkSource = dark,
            usedOriginalAppIcon = true,
            usedNativeColorOsDimming = dark && pack.colorOsProfile?.dimsFallbackInDark == true,
          )
        }
      }
      if (entry != null) {
        val profile = pack.colorOsProfile
        if (dark && entry.dark == null && entry.light != null && profile != null &&
          target != null && allowRuntimeOverride && allowColorOsGeneric &&
          profile.source(target)?.runtimeArtwork(false) == true
        ) {
          val fallbackRenderer = originals
          if (fallbackRenderer != null && hasNativeDayNightCached(fallbackRenderer, target, check)) {
            val raw = fallbackRenderer.render(target, true, sizePx, mask = colorOsFallbackMask(check), check = check)
            if (raw != null) {
              if (trackUsage) nativeConsulted += target
              return RenderOutcome(
                bitmap = raw,
                resolvedRule = null,
                fromSupplement = false,
                hasDistinctDarkSource = true,
                usedOriginalAppIcon = true,
                usedNativeColorOsDimming = profile.dimsFallbackInDark,
              )
            }
          }
        }
        val isDonor = resolvedRule in DONOR_RULES
        val selected = when {
          entry.artwork(dark) != null -> entry
          dark && entry.light != null && (profile == null || isDonor || profile.dimsUnadaptedPackIconInDark) ->
            entry.copy(dark = entry.light)
          else -> null
        }
        if (selected != null) {
          val hasNativeNight = dark && hasNight(entry)
          val shouldNativeDim = dark && profile?.dimsUnadaptedPackIconInDark == true && !hasNativeNight
          val dimmedInMask = booleanArrayOf(false)
          val rendered = renderArtwork(selected, sizePx, check, adaptiveMask, shouldNativeDim, dimmedInMask)
          if (rendered != null) {
            val finalBitmap = if (shouldNativeDim && !dimmedInMask[0]) {
              try { dimBitmap(rendered) } finally { rendered.recycle() }
            } else rendered
            if (target != null && profile?.source(target)?.runtimeArtwork(dark) == true) {
              runtimeArtwork += target
            }
            val distinctDark = dark && (hasNativeNight || profile?.isIntrinsicallyDark == true)
            return RenderOutcome(
              bitmap = finalBitmap,
              resolvedRule = resolvedRule,
              fromSupplement = false,
              hasDistinctDarkSource = distinctDark,
              usedNativeColorOsDimming = shouldNativeDim,
            )
          }
        }
      }
      if (target != null && supplementary != null) {
        return supplement?.renderTargetOutcome(
          supplement?.resolve(target), null, useExplicitEntry = false,
          target = target, sizePx = sizePx, check = check, adaptiveMask = adaptiveMask,
        )?.copy(fromSupplement = true)
      }
      return null
    }

    /** Monochrome is an independent capability; never infer it from colored night artwork. */
    fun colorOsMonochromeIsFallback(target: IconPackComponent): Boolean {
      val profile = pack.colorOsProfile ?: return supplement?.colorOsMonochromeIsFallback(target) == true
      val source = profile.source(monochromeTarget(target))
      return source?.monochromePath == null || source.runtimeMonochrome
    }

    fun colorOsMonochrome(target: IconPackComponent, sizePx: Int, check: () -> Unit): Bitmap? {
      if (target.packageName in preservedPackages) return null
      val profile = pack.colorOsProfile
        ?: return supplement?.colorOsMonochrome(target, sizePx, check)
      val sourceTarget = monochromeTarget(target)
      val source = profile.source(sourceTarget)
      fun supplied(): Bitmap? = source?.monochromePath?.let { path ->
        val bytes = when (val packSource = pack.source) {
          is IconPackSource.Builtin -> readBuiltinLayerBytes(packSource.record, path, 4 * 1024 * 1024, check)
          else -> profile.read(path, check)
        }
        IconRasterHeader.requireSquareLossless(bytes, check = check)
        val layer = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
          ?: throw IconPackException("Invalid ColorOS monochrome layer")
        try {
          // The supplied PNG is an adaptive child, just like APK monochrome, not a finished mask.
          requireNotNull(originals).monochromeLayer(sourceTarget,
            BitmapDrawable(context.resources, layer).apply { isFilterBitmap = true },
            sizePx, check)
        } finally { layer.recycle() }
      }
      if (source?.monochromePath != null && !source.runtimeMonochrome) return supplied()
      nativeConsulted += target
      return originals?.monochrome(sourceTarget, false, sizePx, mask = null, check = check) ?: supplied()?.also {
        if (source?.runtimeMonochrome == true) runtimeMonochrome += target
      }
    }

    /** Native image pairs need both a closed program and matching two-tone pixel geometry. */
    fun themedLayers(entry: IconPackEntry, sizePx: Int, check: () -> Unit): Pair<Bitmap, Bitmap>? {
      val native = entry.light as? IconPackArtwork.Archive
      if (native?.palettePair == true) {
        val source = pack.source as? IconPackSource.Imported ?: return null
        val file = if (native.part == IconArchivePart.ICONS) source.record.iconsFile else source.record.originalFile
        return NativeMamlMonet.read(entry, check) { path ->
          readArchiveBytes(file ?: throw IconPackException("Missing icons module"),
            path, 4 * 1024 * 1024, check)
        }?.use { artwork ->
          val foreground = Bitmap.createScaledBitmap(artwork.foreground, sizePx, sizePx, true)
          val background = Bitmap.createScaledBitmap(artwork.background, sizePx, sizePx, true)
          // ScaledBitmap may return its input; ownership must outlive Artwork.close().
          (if (foreground === artwork.foreground) foreground.copy(Bitmap.Config.ARGB_8888, false) else foreground) to
            (if (background === artwork.background) background.copy(Bitmap.Config.ARGB_8888, false) else background)
        }
      }
      val artwork = entry.artwork(dark) as? IconPackArtwork.Resource ?: return null
      val session = android ?: return null
      val id = session.drawableId(artwork.drawable)
      if (id == 0) return null
      validateDrawable(session.resources, id, DrawableBudget(), 0, check)
      val original = session.resources.getDrawable(id, null).mutate() as? AdaptiveIconDrawable ?: return null
      val drawable = if (original.monochrome != null) original else {
        if (!AndroidPaletteIcon.foreground(session.resources, id, check)) return null
        AdaptiveIconDrawable(original.background, original.foreground, original.foreground)
      }
      drawable.setBounds(0, 0, sizePx, sizePx)
      val background = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
      try {
        Canvas(background).drawPath((previewMask ?: nativeMask)?.pathFor(drawable) ?: drawable.iconMask,
          Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        val foreground = ColorOsFallbackRenderer(context).rasterize(drawable, false, sizePx,
          mask = background, monochrome = true, check = check)
        return foreground to background
      } catch (failure: Throwable) {
        background.recycle()
        throw failure
      }
    }

    fun render(entry: IconPackEntry, sizePx: Int, check: () -> Unit = {}): Bitmap? =
      renderOutcome(entry, sizePx, check)?.bitmap

    internal fun renderOutcome(entry: IconPackEntry, sizePx: Int, check: () -> Unit = {}): RenderOutcome? {
      val target = entry.component ?: entry.nativeName?.let { nativeName ->
        IconPackComponent.parse(if ('#' in nativeName) nativeName.replace('#', '/') else nativeName)
      }
      return renderInternal(resolution = null, explicitEntry = entry, useExplicitEntry = true, target = target,
        sizePx = sizePx, check = check)
    }

    private fun renderArtwork(entry: IconPackEntry, sizePx: Int, check: () -> Unit,
      adaptiveMask: NativeAdaptiveIconMask?, dimInMask: Boolean = false,
      dimmedInMask: BooleanArray? = null): Bitmap? {
      require(sizePx in 1..512)
      check()
      return when (val artwork = entry.artwork(dark)) {
        null -> null
        is IconPackArtwork.Resource -> {
          val session = android ?: throw IconPackException("Missing APK resource session")
          val id = session.drawableId(artwork.drawable)
          if (id == 0) return null
          val value = TypedValue()
          session.resources.getValue(id, value, true)
          if (rasterPath(value.string?.toString())) {
            bitmap({ session.resources.openRawResource(id) }, sizePx, check)
          } else {
            validateDrawable(session.resources, id, DrawableBudget(), 0, check)
            check()
            val drawable = session.resources.getDrawable(id, null).mutate()
            (drawable as? Animatable)?.stop()
            draw(drawable, sizePx, if (drawable is AdaptiveIconDrawable) adaptiveMask else null, check)
          }
        }
        is IconPackArtwork.Archive -> {
          val profile = pack.colorOsProfile
          ArchiveLayerRenderer.render(artwork, dark, context.resources.displayMetrics.densityDpi,
            Build.VERSION.SDK_INT, sizePx, check) { selected ->
            val bytes = when (val source = pack.source) {
              is IconPackSource.Builtin -> readBuiltinLayerBytes(source.record, selected.path, 16 * 1024 * 1024, check)
              is IconPackSource.Generated ->
                readArchiveBytes(source.file, selected.path, 16 * 1024 * 1024, check)
              is IconPackSource.Imported -> {
                val file = if (artwork.part == IconArchivePart.ICONS) source.record.iconsFile else source.record.originalFile
                readArchiveBytes(file ?: throw IconPackException("Missing icons module"), selected.path, 16 * 1024 * 1024, check)
              }
              else -> throw IconPackException("Missing archive source")
            }
            val rawBitmap = bitmap(bytes, sizePx, check)
            if (profile != null && selected.path in profile.unmaskedPaths) {
              val masked = try {
                applyColorOsStyleMask(rawBitmap, sizePx, dimInMask, check)
              } catch (failure: Throwable) {
                rawBitmap.recycle()
                throw failure
              }
              if (dimInMask && masked !== rawBitmap) dimmedInMask?.set(0, true)
              if (masked !== rawBitmap) rawBitmap.recycle()
              masked
            } else {
              rawBitmap
            }
          }
        }
      }
    }

    override fun close() {
      if (nightResourceState.isInitialized()) nightResourceState.value?.takeIf { it !== android }?.close()
      synchronized(styleMaskLock) {
        styleMaskScaled.values.forEach { if (it !== styleMask) it.recycle() }
        styleMaskScaled.clear()
        styleMask?.recycle()
        styleMask = null
        styleMaskLoaded = false
      }
      if (builtinSessionState.isInitialized()) builtinSessionState.value?.close()
      android?.close()
      if (supplementState.isInitialized()) supplement?.close()
    }
  }

  private fun rasterPath(path: String?) = path?.substringAfterLast('.')?.lowercase() in setOf("png", "webp", "jpg", "jpeg")

  private fun bounds(input: () -> InputStream): BitmapFactory.Options = BitmapFactory.Options().also { options ->
    options.inJustDecodeBounds = true
    input().use { BitmapFactory.decodeStream(it, null, options) }
    if (options.outWidth !in 1..8192 || options.outHeight !in 1..8192 ||
      options.outWidth.toLong() * options.outHeight > 32L * 1024 * 1024
    ) throw IconPackException("Invalid or oversized raster artwork")
  }

  private fun bitmap(bytes: ByteArray, size: Int, check: () -> Unit): Bitmap {
    val dimensions = try {
      IconRasterHeader.read(bytes.inputStream(), bytes.size.toLong(), check)
    } catch (_: IconPackException) {
      throw IconPackException("Invalid or oversized raster artwork")
    }
    if (dimensions.width !in 1..8192 || dimensions.height !in 1..8192 ||
      dimensions.width.toLong() * dimensions.height > 32L * 1024 * 1024
    ) throw IconPackException("Invalid or oversized raster artwork")
    var sample = 1
    while (maxOf(dimensions.width, dimensions.height) / sample > size * 2) sample *= 2
    check()
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
      inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888; inScaled = false
    }) ?: throw IconPackException("Invalid raster artwork")
    try {
      check()
      val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
      try {
        Canvas(output).drawBitmap(decoded, null, fit(decoded.width, decoded.height, size), Paint(Paint.FILTER_BITMAP_FLAG))
        return output
      } catch (failure: Exception) { output.recycle(); throw failure }
    } finally { decoded.recycle() }
  }

  private fun bitmap(input: () -> InputStream, size: Int, check: () -> Unit): Bitmap {
    val dimensions = bounds(input)
    var sample = 1
    while (maxOf(dimensions.outWidth, dimensions.outHeight) / sample > size * 2) sample *= 2
    check()
    val decoded = input().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
      inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888; inScaled = false
    }) } ?: throw IconPackException("Invalid raster artwork")
    try {
      check()
      val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
      try {
        Canvas(output).drawBitmap(decoded, null, fit(decoded.width, decoded.height, size), Paint(Paint.FILTER_BITMAP_FLAG))
        return output
      } catch (failure: Exception) { output.recycle(); throw failure }
    } finally { decoded.recycle() }
  }

  private class DrawableBudget {
    val seen = mutableSetOf<Int>()
    val visiting = mutableSetOf<Int>()
    var pixels = 0L
    var events = 0
    var textBytes = 0L
  }

  /** Bound the whole referenced graph before framework inflation, including reference cycles. */
  private fun validateDrawable(resources: Resources, id: Int, budget: DrawableBudget, depth: Int, check: () -> Unit) {
    if (id in budget.visiting) throw IconPackException("Cyclic drawable reference")
    if (id in budget.seen) return
    if (depth > 12 || budget.seen.size >= 64) throw IconPackException("Drawable reference limit exceeded")
    budget.seen += id
    budget.visiting += id
    try {
      check()
      val value = TypedValue()
      resources.getValue(id, value, true)
      val path = value.string?.toString() ?: return
      if (rasterPath(path)) {
        val dimensions = bounds { resources.openRawResource(id) }
        // Nested bitmaps are inflated by Android without our thumbnail sampling.
        budget.pixels += dimensions.outWidth.toLong() * dimensions.outHeight
        if (budget.pixels > 4L * 1024 * 1024) throw IconPackException("Oversized nested drawable graph")
        return
      }
      if (!path.endsWith(".xml")) throw IconPackException("Unsupported drawable resource")
      resources.getXml(id).use { xml ->
        while (xml.eventType != XmlPullParser.END_DOCUMENT) {
          check()
          if (++budget.events > 8192 || xml.depth > 32) throw IconPackException("Drawable XML limit exceeded")
          if (xml.eventType == XmlPullParser.START_TAG) {
            if (xml.depth == 1 && xml.name !in STATIC_DRAWABLE_TAGS) throw IconPackException("Unsupported static drawable type")
            if (xml.name in setOf("animated-vector", "animated-selector", "animation-list", "drawable")) {
              throw IconPackException("Animated or custom drawable inflation is not supported")
            }
            if (xml.attributeCount > 64) throw IconPackException("Drawable attribute limit exceeded")
            for (i in 0 until xml.attributeCount) {
              if (xml.getAttributeName(i) == "class") throw IconPackException("Custom drawable classes are not loaded")
              budget.textBytes += xml.getAttributeValue(i).length
              if (budget.textBytes > 1024 * 1024) throw IconPackException("Drawable path limit exceeded")
              val reference = xml.getAttributeResourceValue(i, 0)
              if (reference != 0 && resources.getResourceTypeName(reference) in setOf("drawable", "mipmap")) {
                validateDrawable(resources, reference, budget, depth + 1, check)
              }
            }
          }
          xml.next()
        }
      }
    } finally { budget.visiting.remove(id) }
  }

  private fun draw(drawable: Drawable, size: Int, nativeMask: NativeAdaptiveIconMask?, check: () -> Unit): Bitmap {
    val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    try {
      DrawableViewport.draw(Canvas(output), drawable, Rect(0, 0, size, size), fitAspectRatio = true)
      check()
      return IconMaskPolicy.clip(output, nativeMask).also { if (it !== output) output.recycle() }
    } catch (failure: Exception) { output.recycle(); throw failure }
  }

  private fun fit(width: Int, height: Int, size: Int): Rect {
    val scale = size.toDouble() / maxOf(width, height)
    val w = maxOf(1, (width * scale).toInt())
    val h = maxOf(1, (height * scale).toInt())
    return Rect((size - w) / 2, (size - h) / 2, (size - w) / 2 + w, (size - h) / 2 + h)
  }

  private companion object {
    val STATIC_DRAWABLE_TAGS = setOf("vector", "adaptive-icon", "bitmap", "inset", "layer-list",
      "selector", "shape", "clip", "scale", "rotate", "color", "ripple")
    val DONOR_RULES = setOf(
      IconMappingRule.PHONE_COMPANION,
      IconMappingRule.WEIBO_LITE,
      IconMappingRule.MT_MANAGER_CANARY,
      IconMappingRule.TELEGRAM_CHANNEL,
    )
  }
}
