package os.kei.hyper.home.iconpack

import android.content.Context
import android.util.Log
import os.kei.hyper.home.data.RecommendedIconMappings
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class InstalledPackageVersion(val packageName: String, val version: Long, val updated: Long)

internal class InstalledIconPackCache<T : Any> {
  private data class Pack<T>(val version: InstalledPackageVersion, val configuration: String, val value: T)
  private val packs = mutableMapOf<String, Pack<T>>()
  private val absent = mutableMapOf<String, InstalledPackageVersion>()

  fun getOrLoad(version: InstalledPackageVersion, configuration: String, load: () -> T?): T? {
    val name = version.packageName
    synchronized(this) {
      if (absent[name] == version) return null
      packs[name]?.let { if (it.version == version && it.configuration == configuration) return it.value }
    }
    val value = load()
    synchronized(this) {
      if (value == null) {
        packs.remove(name)
        absent[name] = version
      } else {
        absent.remove(name)
        packs[name] = Pack(version, configuration, value)
      }
    }
    return value
  }

  @Synchronized fun retainPackages(names: Set<String>) {
    packs.keys.retainAll(names)
    absent.keys.retainAll(names)
  }
}

/** App-process catalog only. The native bridge owns loaded-theme observations and apply.
 * No root paths, all-packages permission, package installation, or persistent URI grant. */
internal class IconPackRepository(
  context: Context,
  private val limits: IconPackLimits = IconPackLimits(),
  dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
  private val application = context.applicationContext
  private val worker = dispatcher.limitedParallelism(2)
  private val store = IconPackStore(File(application.noBackupFilesDir, "icon-packs"), limits)
  private val validationCache = IconPackValidationCache(File(application.cacheDir, "icon-pack-validation"), limits)
  private val builtinRoot = File(application.cacheDir, "builtin-icon-packs")
  private val builtins = BuiltinIconPackStore(application.assets, limits)
  private val android = AndroidIconPackResources(application, limits)
  private val importedCache = mutableMapOf<String, IconPackDescriptor>()
  private data class InstalledPack(val index: AndroidIconPackIndex, val description: IconPackDescription)
  private val installedCache = InstalledIconPackCache<InstalledPack>()
  private var builtinCache: IconPackScanResult? = null
  private val builtinMutex = Mutex()

  fun invalidateInstalled() = installedCache.retainPackages(emptySet())

  suspend fun listBuiltins(): IconPackScanResult = withContext(worker) {
    val mappings = RecommendedIconMappings.snapshot(application)
    val result = builtinMutex.withLock {
      builtinCache?.let { return@withLock it }
      // Legacy per-version copies are regenerable. New builtins read directly from the APK.
      builtinRoot.deleteRecursively()
      val caller = currentCoroutineContext()
      val packs = mutableListOf<IconPackDescriptor>()
      val failures = mutableListOf<IconPackFailure>()
      for (record in builtins.list { caller.ensureActive() }.filter { it.role == BuiltinPackRole.PRIMARY }) {
        caller.ensureActive()
        try {
          packs += loadBuiltin(record) { caller.ensureActive() }
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: Exception) { failures += IconPackFailure(record.key, failure.message.orEmpty()) }
      }
      IconPackScanResult(packs, failures).also { builtinCache = it }
    }
    result.copy(packs = result.packs.map { BuiltinColorOsMappings.selected(it, mappings.colorOsThemeStores) })
  }

  suspend fun listInstalled(): IconPackScanResult = withContext(worker) {
    val caller = currentCoroutineContext()
    val pm = application.packageManager
    val candidates = linkedSetOf<String>()
    val failures = mutableListOf<IconPackFailure>()
    // The current Manifest already exposes launcher activities. Intent-specific queries can
    // discover additional visible packs without requiring QUERY_ALL_PACKAGES.
    val intents = listOf(
      Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
      Intent("org.adw.launcher.THEMES"),
      Intent(Intent.ACTION_MAIN).addCategory("com.anddoes.launcher.THEME"),
      Intent("com.novalauncher.THEME"),
      Intent("ch.deletescape.lawnchair.ICONPACK"),
    )
    for (intent in intents) {
      caller.ensureActive()
      try {
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
          .forEach { it.activityInfo?.packageName?.let(candidates::add) }
      } catch (cancelled: CancellationException) { throw cancelled
      } catch (failure: Exception) { failures += IconPackFailure(intent.action.orEmpty(), failure.message ?: "Package discovery failed") }
    }
    val packs = mutableListOf<IconPackDescriptor>()
    val configuration = application.resources.configuration.toString()
    for (pkg in candidates.take(2000)) {
      caller.ensureActive()
      try {
        val info = pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
        val version = InstalledPackageVersion(pkg, info.longVersionCode, info.lastUpdateTime)
        val pack = installedCache.getOrLoad(version, configuration) {
          android.index(info, check = { caller.ensureActive() })?.let { index ->
            InstalledPack(index, apkDescription(info, check = { caller.ensureActive() }))
          }
        }
        if (pack == null) continue
        val index = pack.index
        packs += IconPackDescriptor("installed:$pkg", index.displayName, IconPackFormat.INSTALLED_APK,
          IconPackSource.Installed(pkg, info.longVersionCode, info.lastUpdateTime, info.versionName), index.entries,
          description = pack.description, notices = index.notices, directives = index.directives)
      } catch (cancelled: CancellationException) { throw cancelled
      } catch (failure: Exception) { failures += IconPackFailure(pkg, failure.message ?: "Icon pack cannot be read") }
    }
    installedCache.retainPackages(candidates)
    if (candidates.size > 2000) failures += IconPackFailure("installed", "Installed-package scan limit exceeded")
    IconPackScanResult(packs.sortedBy { it.displayName.lowercase() }, failures, visibilityLimited = true)
  }

  suspend fun removeImported(pack: IconPackDescriptor) = withContext(worker) {
    val source = pack.source as? IconPackSource.Imported
      ?: throw IconPackException("Only local imports can be removed")
    require(pack.id == source.record.id)
    store.remove(source.record.id)
    synchronized(importedCache) { importedCache.remove(source.record.id) }
    Unit
  }

  suspend fun listImported(): IconPackScanResult = withContext(worker) {
    val caller = currentCoroutineContext()
    val listing = store.list()
    val packs = mutableListOf<IconPackDescriptor>()
    val failures = listing.failures.toMutableList()
    for (record in listing.records) {
      caller.ensureActive()
      try { packs += load(record) { caller.ensureActive() }
      } catch (cancelled: CancellationException) { throw cancelled
      } catch (failure: Exception) { failures += IconPackFailure(record.id, failure.message ?: "Imported pack cannot be read") }
    }
    IconPackScanResult(packs, failures)
  }

  /** Call from the OpenDocument result while its read grant is alive. Bytes are copied before
   * returning. Provider metadata is for display only; the archive reader enforces its own limit. */
  suspend fun import(
    uri: Uri, onBytes: (Long, Long?) -> Unit = { _, _ -> }, onValidating: () -> Unit = {},
  ): IconPackImportResult = withContext(worker) {
    val caller = currentCoroutineContext()
    try {
      if (uri.scheme != "content") throw IconPackException("Select an icon pack using the system document picker")
      val resolver = application.contentResolver
      var reportedSize: Long? = null
      val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        reportedSize = cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !cursor.isNull(it) }
          ?.let(cursor::getLong)?.takeIf { it > 0 }
        cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let(cursor::getString)?.take(256)
      } ?: "Icon pack"
      caller.ensureActive()
      val stored = (resolver.openInputStream(uri) ?: throw IconPackException("Document cannot be opened")).use { input ->
        store.import(input, name, Build.VERSION.SDK_INT, { caller.ensureActive() }, onValidating = onValidating,
          onBytes = { done -> onBytes(done, reportedSize?.takeIf { done <= it }) },
          validateApk = { file ->
          if (android.index(android.archiveInfo(file), file) { caller.ensureActive() } == null) {
            throw IconPackException("APK contains no supported appfilter")
          }
        })
      }
      IconPackImportResult.Success(load(stored.record) { caller.ensureActive() }, stored.alreadyPresent)
    } catch (cancelled: CancellationException) { throw cancelled
    } catch (failure: Exception) {
      IconPackImportResult.Failure(failure.message ?: "Icon pack could not be imported", failure)
    }
  }

  /** Internal publication path; document imports continue to require a granted content URI. */
  suspend fun importPerfectPublication(file: File, displayName: String = "Perfect Icons.zip",
    keepLatest: Boolean = true): IconPackImportResult = withContext(worker) {
    val caller = currentCoroutineContext()
    try {
      val owned = File(application.filesDir, "perfect-icons/generated").canonicalFile
      require(file.canonicalFile.parentFile == owned &&
        java.nio.file.Files.isRegularFile(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) &&
        file.name.startsWith("perfect-") && file.extension == "zip") {
        "Expected a completed Perfect Icons publication"
      }
      caller.ensureActive()
      require(displayName.length in 1..256 && displayName.none { it.code < 32 })
      val stored = file.inputStream().use { input ->
        store.import(input, displayName, Build.VERSION.SDK_INT, { caller.ensureActive() },
          generatedBy = GeneratedPackProducer.PERFECT, replacingGenerated = keepLatest)
      }
      require(stored.record.format == IconPackFormat.MIUI_ICONS) {
        "Expected a standalone Perfect Icons module"
      }
      IconPackImportResult.Success(load(stored.record) { caller.ensureActive() }, stored.alreadyPresent)
    } catch (cancelled: CancellationException) { throw cancelled
    } catch (failure: Exception) {
      IconPackImportResult.Failure(failure.message ?: "Generated icon pack could not be imported", failure)
    }
  }

  suspend fun prunePerfectPublications(latest: IconPackDescriptor, file: File) = withContext(worker) {
    val record = (latest.source as? IconPackSource.Imported)?.record ?: return@withContext
    val root = File(application.filesDir, "perfect-icons/generated")
    val removed = store.pruneGenerated(GeneratedPackProducer.PERFECT, record.id)
    synchronized(importedCache) { removed.forEach { importedCache.remove(it) } }
    val failures = pruneGeneratedArchives(root, file, GeneratedPackProducer.PERFECT)
    if (failures.isNotEmpty()) Log.w("KeiHomePerfectIcons", "Some previous generated ZIPs could not be removed")
  }

  internal val archiveLimits: IconPackLimits get() = limits

  internal fun createExporter(): IconPackExporter = IconPackExporter(application, limits)

  /** Classic/APK export is a static snapshot of one mode. Native imports preserve the entire
   * original icons module, including night/animation resources. Neither path applies the pack. */
  suspend fun exportNativeIcons(
    pack: IconPackDescriptor,
    targets: List<IconPackComponent>,
    darkMode: Boolean,
    sizePx: Int = 192,
    systemFallback: os.kei.hyper.home.data.SystemIconFallback? = null,
    systemAppNameMatching: Boolean = false,
    colorOsForOtherPacks: Boolean = false,
    installedOnly: Boolean = false,
    maskPolicy: IconMaskPolicy? = null,
    preservedPackages: Set<String> = os.kei.hyper.home.data.PreservedIcons.snapshot(application),
    recommendedMappings: RecommendedIconMappings? = null,
    packageMappingExclusions: Set<String> = emptySet(),
    colorOsSources: ColorOsFallbackRenderer.Sources? = null,
    allowEmpty: Boolean = false,
    includeMonochrome: Boolean = true,
    verifyOutput: Boolean = true,
    allowRuntimeOverride: Boolean = true,
    onProgress: ((Int, Int, String) -> Unit)? = null,
    onNativeProgress: ((ColorOsGenerationProgress) -> Unit)? = null,
  ): IconPackExportResult = withContext(worker) {
    val caller = currentCoroutineContext()
    val fallback = if (colorOsForOtherPacks && pack.colorOsProfile == null) runtimeFallback() else null
    IconPackExporter(application, limits).export(pack, targets, darkMode, sizePx, systemFallback,
      systemAppNameMatching, fallback, installedOnly, maskPolicy, preservedPackages,
      recommendedMappings ?: RecommendedIconMappings.snapshot(application),
      packageMappingExclusions = packageMappingExclusions,
      colorOsSources = colorOsSources, allowEmpty = allowEmpty,
      includeMonochrome = includeMonochrome, verifyOutput = verifyOutput,
      allowRuntimeOverride = allowRuntimeOverride,
      onProgress = onProgress,
      onNativeProgress = onNativeProgress) { caller.ensureActive() }
  }

  private var runtimeFallbackCache: IconPackDescriptor? = null
  suspend fun runtimeFallback(): IconPackDescriptor? = withContext(worker) {
    builtinMutex.withLock {
      runtimeFallbackCache?.let { return@withLock it }
      val caller = currentCoroutineContext()
      val record = builtins.list { caller.ensureActive() }.firstOrNull {
        it.role == BuiltinPackRole.FALLBACK && it.key == "coloros-runtime-fallback"
      } ?: return@withLock null
      loadBuiltin(record) { caller.ensureActive() }.also { runtimeFallbackCache = it }
    }
  }

  private fun loadBuiltin(record: BuiltinIconPack, check: () -> Unit): IconPackDescriptor {
    val index = IconPackArchive(limits).classicIndex(record.paths, Build.VERSION.SDK_INT, check) { path, max ->
      record.read(path, max, check)
    }
    return BuiltinColorOsMappings.withAliases(IconPackDescriptor(record.id, index.description.title ?: record.key, index.format,
      IconPackSource.Builtin(record), index.entries, index.description, index.previews, index.notices, index.directives,
      colorOsProfile = ColorOsPackProfile.load(record, check), builtinKey = record.key))
  }

  private fun load(record: StoredIconPack, check: () -> Unit): IconPackDescriptor {
    synchronized(importedCache) { importedCache[record.id]?.let { return it } }
    val descriptor = if (record.format == IconPackFormat.APK) {
      if (sha256(record.originalFile, check) != record.id) throw IconPackException("Stored archive checksum mismatch")
      val info = android.archiveInfo(record.originalFile)
      val index = android.index(info, record.originalFile, check)
        ?: throw IconPackException("APK contains no supported appfilter")
      IconPackDescriptor(record.id, index.displayName, record.format, IconPackSource.Imported(record), index.entries,
        description = apkDescription(info, record.originalFile, check), notices = index.notices, directives = index.directives)
    } else {
      val index = validationCache.inspect(record, Build.VERSION.SDK_INT, check).index
      IconPackDescriptor(record.id, index.description.title ?: record.originalName, index.format,
        IconPackSource.Imported(record), index.entries, index.description, index.previews, index.notices, index.directives,
        colorOsProfile = ColorOsPackProfile.load(record, check))
    }
    check()
    synchronized(importedCache) { importedCache[record.id] = descriptor }
    return descriptor
  }

  private fun apkDescription(info: PackageInfo, file: File? = null, check: () -> Unit): IconPackDescription {
    val author = try {
      check()
      val app = info.applicationInfo
      if (app == null) null else {
        val session = if (file == null) android.installed(app, false) else android.archive(file, false, info)
        session.use {
          val resources = session.resources
          ApkIconPackAuthorMetadata.read(
            readString = { key ->
              resources.getIdentifier(key, "string", info.packageName).takeIf { it != 0 }?.let(resources::getString)
            },
            readCreator = { title ->
              resources.getIdentifier("contributors", "xml", info.packageName).takeIf { it != 0 }?.let { id ->
                resources.getXml(id).use { parser -> ApkIconPackAuthorMetadata.creator(parser, title, check) }
              }
            },
            check = check,
          )
        }
      }
    } catch (cancelled: CancellationException) { throw cancelled
    } catch (_: Exception) { null }
    return IconPackDescription(author = author)
  }

  companion object {
    /** MTZ providers commonly report application/octet-stream, so do not filter only ZIP MIME. */
    fun createImportIntent(context: Context): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
      addCategory(Intent.CATEGORY_OPENABLE)
      type = "*/*"
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      // An implicit request can be rerouted to HyperOS Safe Access, which can drop the result.
      // Resolve the installed platform picker by its standard action.
      context.packageManager.queryIntentActivities(this,
        PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY)
        .firstOrNull()?.activityInfo?.let { setClassName(it.packageName, it.name) }
    }
  }
}
