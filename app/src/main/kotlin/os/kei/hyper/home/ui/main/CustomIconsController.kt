package os.kei.hyper.home.ui.main

import android.content.Context
import android.graphics.BitmapFactory
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import os.kei.hyper.home.data.PendingPackageRefresh
import os.kei.hyper.home.data.PackageRefreshTarget
import os.kei.hyper.home.data.PreservedIcons
import os.kei.hyper.home.iconpack.*
import os.kei.hyper.home.status.IconPackHandoffs
import os.kei.hyper.home.data.IconPackAppearance

internal data class CustomIconsState(
  val selections: List<CustomIconSelection> = emptyList(),
  val apps: List<PreservedIconApp> = emptyList(),
  val origins: Map<String, Boolean> = emptyMap(),
  val loading: Boolean = false,
  val busy: Boolean = false,
  val failed: Boolean = false,
  val saved: Long = 0,
  val removed: Long = 0,
  val ready: Boolean = false,
  val showHidden: Boolean = false,
)

internal class CustomIconsController(
  context: Context, private val scope: CoroutineScope,
  private val repository: IconPackRepository, private val previews: IconPackPreviewRepository,
  private val onCustomSaved: (String) -> Unit,
  private val onOriginalPreserved: (String) -> Unit,
) {
  private val app = context.applicationContext
  val inventory = PreservedIconInventory(app)
  private val mutableState = MutableStateFlow(CustomIconsState())
  val state = mutableState.asStateFlow()
  private val previewWorker = Dispatchers.IO.limitedParallelism(2)
  private val previewCache = object : android.util.LruCache<String, android.graphics.Bitmap>(4 * 1024 * 1024) {
    override fun sizeOf(key: String, value: android.graphics.Bitmap) = value.allocationByteCount
  }
  private val pending = PendingPackageRefresh()
  private val wakeUp = Channel<Unit>(Channel.CONFLATED)
  private val metadataRetry = MutableStateFlow(0L)
  private val mutationLock = kotlinx.coroutines.sync.Mutex()
  private val geometryMigrated = java.util.concurrent.atomic.AtomicBoolean(false)

  init {
    scope.launch {
      CustomIconStore.revision.combine(metadataRetry) { _, _ -> Unit }.collectLatest {
        try {
          val rows = withContext(Dispatchers.IO) {
            val caller = currentCoroutineContext()
            if (geometryMigrated.compareAndSet(false, true)) {
              try {
                os.kei.hyper.home.iconpack.CustomIconGeometry.refresh(app, repository) { caller.ensureActive() }
              } catch (cancelled: CancellationException) {
                geometryMigrated.set(false)
                throw cancelled
              }
            }
            CustomIconStore.selections(app)
          }
          currentCoroutineContext().ensureActive()
          val old = state.value.selections.mapTo(hashSetOf()) { it.packageName }
          val next = rows.mapTo(hashSetOf()) { it.packageName }
          mutableState.update { it.copy(selections = rows, ready = true) }
          ((old - next) + (next - old)).forEach(::refreshApps)
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: Exception) {
          android.util.Log.w("KeiHomeCustomIcons", "Cannot read custom choices", failure)
          mutableState.update { it.copy(failed = true, ready = false) }
        }
      }
    }
    scope.launch {
      for (signal in wakeUp) {
        if (state.value.busy) continue
        val request = pending.drain()
        if (!request.global && request.targets.isEmpty()) continue
        mutableState.update { it.copy(loading = true, failed = false) }
        try {
          val locale = app.resources.configuration.locales.get(0) ?: Locale.getDefault()
          val fullOrigins = request.global || state.value.origins.isEmpty()
          val result = withContext(Dispatchers.IO) {
            val apps = inventory.read(locale,
              if (request.global) null else request.targets.mapTo(linkedSetOf()) { it.packageName },
              IconInventoryVisibility(state.value.showHidden,
                PreservedIcons.snapshot(app) + state.value.selections.map { it.packageName }))
              .filter { os.kei.hyper.home.data.PreservedIcons.isValidPackageName(it.packageName) }.distinctBy { it.packageName }
            val pm = app.packageManager
            val origins = if (fullOrigins) pm.getInstalledApplications(0).associate {
              it.packageName to (it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0)
            } else state.value.origins.toMutableMap().apply {
              request.targets.forEach { target ->
                try {
                  val info = pm.getApplicationInfo(target.packageName, 0)
                  put(target.packageName, info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0)
                } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                  remove(target.packageName)
                }
              }
            }
            apps to origins
          }
          mutableState.update { it.copy(apps = result.first, origins = result.second, loading = false) }
        } catch (cancelled: CancellationException) {
          pending.restore(request)
          throw cancelled
        } catch (failure: Exception) {
          pending.restore(request)
          android.util.Log.w("KeiHomeCustomIcons", "Cannot read custom icons", failure)
          mutableState.update { it.copy(loading = false, failed = true) }
        }
      }
    }
  }

  fun load() {
    if (!state.value.ready && state.value.failed) metadataRetry.value++
    pending.add()
    wakeUp.trySend(Unit)
  }

  fun setShowHidden(value: Boolean) {
    if (state.value.showHidden == value) return
    mutableState.update { it.copy(showHidden = value) }
    load()
  }

  fun refreshApps(packageName: String) {
    pending.add(PackageRefreshTarget(packageName))
    wakeUp.trySend(Unit)
  }

  fun save(packageName: String, label: String, pack: IconPackDescriptor, entry: IconPackEntry,
    sourceTitle: String = pack.displayName) {
    if (!state.value.ready || !mutationLock.tryLock()) return
    mutableState.update { it.copy(busy = true, failed = false) }
    scope.launch {
      try {
        val caller = currentCoroutineContext()
        val resources = withContext(Dispatchers.IO) {
          captureResources(pack, entry, packageName) { caller.ensureActive() }
        }
        // Once storage commits, finish the mutually exclusive preference even if the page closes.
        kotlinx.coroutines.nonCancellable {
          withContext(Dispatchers.IO) {
            CustomIconStore.save(app, packageName, label, pack.copy(displayName = sourceTitle), entry, resources) {
              caller.ensureActive()
            }
          }
          onCustomSaved(packageName)
          mutableState.update { it.copy(busy = false, saved = it.saved + 1) }
        }
      } catch (cancelled: CancellationException) {
        mutableState.update { it.copy(busy = false) }
        throw cancelled
      } catch (failure: Exception) {
        android.util.Log.w("KeiHomeCustomIcons", "Cannot save custom icon", failure)
        mutableState.update { it.copy(busy = false, failed = true) }
      } finally {
        mutationLock.unlock()
        wakeUp.trySend(Unit)
      }
    }
  }

  suspend fun editAdaptive(
    target: os.kei.hyper.home.data.InstalledIconCapability,
    expected: CustomIconSelection?, title: String, edit: os.kei.hyper.home.iconpack.AdaptiveEdit?,
    preview: os.kei.hyper.home.data.AppIconPreviews?,
  ): Boolean {
    if (!target.personalProfile || !target.hasLauncher || !state.value.ready || !mutationLock.tryLock()) return false
    mutableState.update { it.copy(busy = true, failed = false) }
    // Run on ViewModel scope so dismissing the detail sheet or rotating cannot abort an initiated save.
    val commitJob = scope.async {
      try {
        val resources = withContext(Dispatchers.Default) {
          edit?.let { os.kei.hyper.home.iconpack.adaptiveEditResources(
            requireNotNull(preview?.light), requireNotNull(preview?.dark)) }
        }
        kotlinx.coroutines.nonCancellable {
          withContext(Dispatchers.IO) {
            CustomIconStore.editAdaptive(app, target.packageName, target.label, title, expected, edit, resources)
          }
        }
        true
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        android.util.Log.w("KeiHomeCustomIcons", "Adaptive edit failed", e)
        false
      } finally {
        mutableState.update { it.copy(busy = false) }
        mutationLock.unlock()
        wakeUp.trySend(Unit)
      }
    }
    return commitJob.await()
  }

  fun remove(packageName: String, preserveOriginal: Boolean = false) {
    if (!state.value.ready || !mutationLock.tryLock()) return
    mutableState.update { it.copy(busy = true, failed = false) }
    scope.launch {
      try {
        currentCoroutineContext().ensureActive()
        kotlinx.coroutines.nonCancellable {
          withContext(Dispatchers.IO) { CustomIconStore.remove(app, packageName) }
          if (preserveOriginal) onOriginalPreserved(packageName)
          mutableState.update { it.copy(busy = false, removed = it.removed + 1) }
        }
      } catch (cancelled: CancellationException) {
        mutableState.update { it.copy(busy = false) }
        throw cancelled
      } catch (failure: Exception) {
        android.util.Log.w("KeiHomeCustomIcons", "Cannot remove custom icon", failure)
        mutableState.update { it.copy(busy = false, failed = true) }
      } finally {
        mutationLock.unlock()
        wakeUp.trySend(Unit)
      }
    }
  }

  private suspend fun captureResources(
    pack: IconPackDescriptor,
    entry: IconPackEntry,
    packageName: String,
    check: () -> Unit,
  ): Map<String, ByteArray> {
    val sourceTarget = entry.component ?: entry.nativeName?.let {
      val parts = it.split('#', limit = 2)
      IconPackComponent.parse(if (parts.size == 2) "${parts[0]}/${parts[1]}" else it)
    } ?: IconPackComponent(packageName)
    val selected = if (entry.component == null && entry.nativeName == null) entry.copy(component = sourceTarget) else entry
    val candidates = (listOfNotNull(selected.nativeName) + nativeLauncherIconNames(sourceTarget)).distinct()

    // Fast, isolated single-entry extraction for native MTZ / MIUI_ICONS archives so unrelated
    // invalid icons in the source pack never block capturing a valid icon.
    if ((pack.format == IconPackFormat.MIUI_MTZ || pack.format == IconPackFormat.MIUI_ICONS) &&
      pack.source is IconPackSource.Imported) {
      val sourceFile = pack.source.record.originalFile
      val extractedModule = if (pack.format == IconPackFormat.MIUI_MTZ) {
        File(app.cacheDir, "custom-mtz-${UUID.randomUUID()}.zip")
      } else null
      return try {
        val archiveFile = if (extractedModule != null) {
          ZipFile(sourceFile).use { mtz ->
            val iconsEntry = mtz.getEntry("icons") ?: throw IconPackException("Missing icons module")
            mtz.getInputStream(iconsEntry).use { input -> extractedModule.outputStream().use { input.copyTo(it) } }
          }
          extractedModule
        } else sourceFile
        ZipFile(archiveFile).use { zip ->
          val allEntries = zip.entries().asSequence().filterNot { it.isDirectory }.toList()
          val owner = candidates.firstOrNull { name -> allEntries.any { CustomIconResources.owner(it.name) == name } }
            ?: throw IconPackException("The selected icon cannot be exported")
          var bytes = 0L
          val raw = allEntries.filter { CustomIconResources.owner(it.name) == owner }.associate { resource ->
            check()
            val data = zip.getInputStream(resource).use { it.readNBytes(CustomIconResources.MAX_BYTES + 1) }
            bytes += data.size
            require(bytes <= CustomIconResources.MAX_BYTES)
            resource.name to data
          }
          CustomIconResources.select(raw, listOf(owner))
        }
      } finally { extractedModule?.delete() }
    }

    // Converted packs (APK, ColorOS, Classic ZIP, Apple): preserve authored palette masks and
    // allow explicit theme-store aliases regardless of the global recommended-mapping toggle.
    val handoff = IconPackHandoffs.prepare(
      app, repository, previews, pack.copy(entries = listOf(selected)),
      listOf(sourceTarget), IconPackAppearance.SYSTEM,
      includePalette = true,
      installedOnly = true,
      completeSystemIconConfig = false,
      iconMaskMode = os.kei.hyper.home.data.IconMaskMode.OFF,
      recommendedMappings = os.kei.hyper.home.data.RecommendedIconMappings.NONE.copy(colorOsThemeStores = true),
      applyCustomIcons = false,
      allowRuntimeOverride = false,
    )
    val module = File(app.cacheDir, "custom-capture-${UUID.randomUUID()}.zip")
    return try {
      ZipFile(handoff.file).use { theme ->
        val icons = requireNotNull(theme.getEntry("icons"))
        theme.getInputStream(icons).use { input -> module.outputStream().use { input.copyTo(it) } }
      }
      ZipFile(module).use { zip ->
        val entries = zip.entries().asSequence().filterNot { it.isDirectory }.toList()
        val owner = candidates.firstOrNull { name -> entries.any { CustomIconResources.owner(it.name) == name } }
          ?: throw IconPackException("The selected icon cannot be exported")
        var bytes = 0L
        val selectedResources = entries.filter { CustomIconResources.owner(it.name) == owner }.associate { resource ->
          check()
          val data = zip.getInputStream(resource).use { it.readNBytes(CustomIconResources.MAX_BYTES + 1) }
          bytes += data.size
          require(bytes <= CustomIconResources.MAX_BYTES)
          resource.name to data
        }
        CustomIconResources.select(selectedResources, listOf(owner))
      }
    } finally { handoff.file.delete(); module.delete() }
  }

  suspend fun preview(pack: IconPackDescriptor, entry: IconPackEntry, dark: Boolean) =
    previews.load(
      pack, entry, 96,
      maskPolicy = IconMaskPolicy.original(),
      preservedPackages = emptySet(),
      recommendedMappings = os.kei.hyper.home.data.RecommendedIconMappings.NONE.copy(colorOsThemeStores = true),
      allowRuntimeOverride = false,
    ).let { if (dark) it.dark ?: it.light else it.light }

  suspend fun preview(item: CustomIconSelection, dark: Boolean): android.graphics.Bitmap? {
    val key = "${item.token}:${item.digest}:$dark"
    synchronized(previewCache) { previewCache.get(key) }?.let { return it }
    return withContext(previewWorker) {
      synchronized(previewCache) { previewCache.get(key) }?.let { return@withContext it }
      CustomIconStore.previewBitmap(app, item, dark)?.also { bmp ->
        synchronized(previewCache) { previewCache.put(key, bmp) }
      }
    }
  }
}
