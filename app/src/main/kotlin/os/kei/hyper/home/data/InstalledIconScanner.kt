package os.kei.hyper.home.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import java.util.concurrent.atomic.AtomicLong
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.xposed.IconResourceAssessment
import os.kei.hyper.home.xposed.IconResourceInspector
import os.kei.hyper.home.xposed.IconSupportStatus

enum class IconCapabilityStatus {
  DETECTED,
  NOT_DETECTED,
  UNKNOWN,
}

data class InstalledIconCapability(
  val label: String,
  val packageName: String,
  val userId: Long,
  val personalProfile: Boolean,
  val nightMode: IconCapabilityStatus,
  val monochrome: IconCapabilityStatus,
  val monochromeFallbackRecommended: Boolean = false,
  val versionCode: Long = -1L,
  val iconResourceIds: Set<Int> = emptySet(),
  val systemApp: Boolean = false,
  val hasLauncher: Boolean = true,
  val updatedAt: Long = 0,
  val componentName: String? = null,
  val overlayApp: Boolean = false,
)

internal data class InstalledIconInventory(
  val capabilities: List<InstalledIconCapability>,
  val fullRefresh: Boolean,
)

class InstalledIconScanner internal constructor(
  private val context: Context,
  private val diskStore: IconAssessmentDiskStore,
  private val maxWorkers: Int = BoundedScanExecutor.DEFAULT_WORKERS,
) {
  constructor(context: Context) : this(context, MmkvIconAssessmentDiskStore(context))

  private val packageManager = context.packageManager
  private val launcherApps = context.getSystemService(LauncherApps::class.java)
  private val userManager = context.getSystemService(UserManager::class.java)
  private val assessments = PackageAssessmentCache<AssessmentKey, IconResourceAssessment>()
  private val overlayRevision = AtomicLong()
  private var inventory: Inventory? = null

  private data class ScannerConfigKey(
    val densityDpi: Int,
    val layoutDirection: Int,
    val locales: String,
    val uiModeType: Int,
  )

  private data class Inventory(
    val scope: PackageInventoryScope<ScannerConfigKey>,
    val rows: List<InstalledIconCapability>,
  )

  private val ordering = compareByDescending<InstalledIconCapability> {
    it.nightMode == IconCapabilityStatus.DETECTED
  }.thenBy { it.label.lowercase() }.thenBy { it.packageName }

  private val diskSyncLock = Any()

  internal fun invalidate(targets: Set<PackageRefreshTarget>) {
    synchronized(diskSyncLock) {
      assessments.invalidate { key -> targets.any { it.matches(key.packageName, key.userSerial) } }
      IconAssessmentDiskCache.invalidateTargets(diskStore, targets)
    }
  }

  fun invalidateAll() {
    synchronized(diskSyncLock) {
      overlayRevision.incrementAndGet()
      assessments.invalidate()
      diskStore.clear()
    }
  }

  private data class AssessmentKey(
    val packageName: String,
    val userSerial: Long,
    val apk: OverlayApkIdentity,
    val overlayResourceDirs: List<OverlayFileIdentity>,
    val version: Long,
    val updated: Long,
    val activities: List<Pair<String, Int>>,
    val configuration: ScannerConfigKey,
    val overlayRevision: Long,
  )

  fun scan(checkCancelled: () -> Unit = {}): List<InstalledIconCapability> =
    refresh(PackageRefreshBatch(emptySet(), true), checkCancelled).capabilities

  /** One worker owns each scanner. Only successfully completed inventories become merge baselines. */
  internal fun refresh(
    request: PackageRefreshBatch,
    checkCancelled: () -> Unit = {},
  ): InstalledIconInventory {
    checkCancelled()
    val apps = requireNotNull(launcherApps) { "LauncherApps unavailable" }
    val users = userManager?.userProfiles.orEmpty()
    check(users.isNotEmpty()) { "User profiles unavailable" }
    val profiles = users.associateBy { userManager?.getSerialNumberForUser(it) ?: -1L }
    val configuration = Configuration(context.resources.configuration).apply {
      uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
    }
    val configKey = configKeyFor(configuration)
    var scope = PackageInventoryScope(configKey, profiles.keys.toSet(), overlayRevision.get())
    val previous = inventory
    val inspector = IconResourceInspector(packageManager)
    val revision = assessments.revision
    var fullRefresh = false
    val result = refreshPackageInventory(
      previous?.rows, previous?.scope, scope, request,
      { PackageRefreshTarget(it.packageName, it.userId) }, { it.overlayApp }, ordering,
      readTarget = { target ->
        checkCancelled()
        readTarget(apps, inspector, configuration, configKey, profiles.getValue(target.userSerial!!),
          target.packageName, revision, scope.resourceRevision, checkCancelled)
      },
      readFull = {
        fullRefresh = true
        // Preserve disk cache on cold start (previous == null) and configuration-only changes
        // (disk key hashes density/locale/layoutDirection/uiModeType); clear on explicit global refresh.
        if (previous != null && request.global && overlayRevision.get() == previous.scope.resourceRevision) {
          invalidateAll()
        }
        scope = scope.copy(resourceRevision = overlayRevision.get())
        val fullRevision = assessments.revision
        users.flatMap { user ->
          scanUser(apps, inspector, configuration, configKey, user, fullRevision, scope.resourceRevision, checkCancelled)
        }.sortedWith(ordering)
      },
    )
    checkCancelled()
    if (overlayRevision.get() == scope.resourceRevision) {
      inventory = Inventory(scope, result)
      if (fullRefresh) {
        val activeSlots = result.mapTo(HashSet(result.size)) {
          IconAssessmentDiskCache.slot(it.userId, it.packageName)
        }
        IconAssessmentDiskCache.prune(diskStore, activeSlots)
      }
    }
    return InstalledIconInventory(result, fullRefresh)
  }

  private fun configKeyFor(configuration: Configuration): ScannerConfigKey {
    val density = configuration.densityDpi.takeIf { it != Configuration.DENSITY_DPI_UNDEFINED }
      ?: context.resources.displayMetrics.densityDpi
    return ScannerConfigKey(
      densityDpi = density,
      layoutDirection = configuration.layoutDirection,
      locales = configuration.locales.toLanguageTags(),
      uiModeType = configuration.uiMode and Configuration.UI_MODE_TYPE_MASK,
    )
  }

  private fun scanUser(
    apps: LauncherApps,
    inspector: IconResourceInspector,
    configuration: Configuration,
    configKey: ScannerConfigKey,
    user: UserHandle,
    revision: Long,
    overlayRevision: Long,
    checkCancelled: () -> Unit,
  ): List<InstalledIconCapability> {
    checkCancelled()
    val personal = user == Process.myUserHandle()
    val serial = userManager?.getSerialNumberForUser(user) ?: -1L
    val launched = apps.getActivityList(null, user).groupBy { it.componentName.packageName }
    val installed = if (personal) packageManager.getInstalledPackages(
      PackageManager.PackageInfoFlags.of(0)) else emptyList()
    val infos = installed.associateBy { it.packageName }
    val packageNames = (launched.keys + infos.keys).toList()
    val overlayFiles = java.util.concurrent.ConcurrentHashMap<String, OverlayFileIdentity>()

    return BoundedScanExecutor.mapNotNullOrdered(
      items = packageNames,
      maxWorkers = maxWorkers,
      checkCancelled = checkCancelled,
    ) { packageName, workerCheck ->
      val entries = launched[packageName].orEmpty()
      val info = infos[packageName] ?: if (personal) {
        try { packageManager.getPackageInfo(packageName, 0) }
        catch (_: PackageManager.NameNotFoundException) { return@mapNotNullOrdered null }
      } else null
      val app = entries.firstOrNull()?.activityInfo?.applicationInfo ?: info?.applicationInfo
        ?: return@mapNotNullOrdered null
      buildRow(
        inspector = inspector,
        configuration = Configuration(configuration),
        configKey = configKey,
        serial = serial,
        personal = personal,
        packageName = packageName,
        entries = entries,
        info = info,
        app = app,
        revision = revision,
        overlayRevision = overlayRevision,
        statOverlay = { path -> overlayFiles.computeIfAbsent(path, IconAssessmentDiskCache::statOverlayFile) },
        checkCancelled = workerCheck,
      )
    }
  }

  private fun readTarget(
    apps: LauncherApps,
    inspector: IconResourceInspector,
    configuration: Configuration,
    configKey: ScannerConfigKey,
    user: UserHandle,
    packageName: String,
    revision: Long,
    overlayRevision: Long,
    checkCancelled: () -> Unit,
  ): InstalledIconCapability? {
    val entries = apps.getActivityList(packageName, user)
    val personal = user == Process.myUserHandle()
    val serial = userManager?.getSerialNumberForUser(user) ?: -1L
    val info = if (personal) try { packageManager.getPackageInfo(packageName, 0) }
      catch (_: PackageManager.NameNotFoundException) { return null }
    else null
    if (!personal && entries.isEmpty()) return null
    val app = entries.firstOrNull()?.activityInfo?.applicationInfo ?: info?.applicationInfo
      ?: error("ApplicationInfo unavailable for $packageName")
    return buildRow(
      inspector = inspector,
      configuration = configuration,
      configKey = configKey,
      serial = serial,
      personal = personal,
      packageName = packageName,
      entries = entries,
      info = info,
      app = app,
      revision = revision,
      overlayRevision = overlayRevision,
      checkCancelled = checkCancelled,
    )
  }

  private fun buildRow(
    inspector: IconResourceInspector,
    configuration: Configuration,
    configKey: ScannerConfigKey,
    serial: Long,
    personal: Boolean,
    packageName: String,
    entries: List<LauncherActivityInfo>,
    info: PackageInfo?,
    app: ApplicationInfo,
    revision: Long,
    overlayRevision: Long,
    statOverlay: (String) -> OverlayFileIdentity = IconAssessmentDiskCache::statOverlayFile,
    checkCancelled: () -> Unit,
  ): InstalledIconCapability {
    checkCancelled()
    val sourceActivities = entries.map(LauncherActivityInfo::getActivityInfo).ifEmpty {
      listOf(android.content.pm.ActivityInfo().apply {
        this.packageName = packageName; applicationInfo = app; icon = app.icon; name = packageName
      })
    }
    val overlay = isOverlay(app)
    // Public PackageManager is scoped to the current user. Never substitute its metadata for work apps.
    val version = info?.longVersionCode ?: -1L
    val updated = info?.lastUpdateTime ?: app.sourceDir?.let { java.io.File(it).lastModified() } ?: 0L
    val assessment = if (overlay) null else {
      val apk = if (serial >= 0L) {
        app.sourceDir?.let {
          overlayApkIdentity(packageName, app.uid, listOf(it) + app.splitSourceDirs.orEmpty())
        }
      } else null
      val overlayResourceDirs = if (apk != null) {
        IconAssessmentDiskCache.statOverlayResourceDirs(app, statOverlay)
      } else emptyList()
      val activityPairs = sourceActivities.map { activity -> activity.name to activity.iconResource }
      val key = apk?.let {
        AssessmentKey(
          packageName = packageName,
          userSerial = serial,
          apk = it,
          overlayResourceDirs = overlayResourceDirs,
          version = version,
          updated = updated,
          activities = activityPairs,
          configuration = configKey,
          overlayRevision = overlayRevision,
        )
      }
      assessments.resolve(key, revision, cacheable = IconAssessmentDiskCache::isCacheable) {
        checkCancelled()
        val diskSlot = if (key != null) IconAssessmentDiskCache.slot(serial, packageName) else null
        val diskHash = if (key != null) {
          IconAssessmentDiskCache.computeKeyHash(
            IconAssessmentDiskCache.KeyComponents(
              appVersionCode = BuildConfig.VERSION_CODE.toLong(),
              sdkInt = Build.VERSION.SDK_INT,
              buildFingerprint = Build.FINGERPRINT.orEmpty(),
              packageName = packageName,
              userSerial = serial,
              apk = key.apk,
              overlayResourceDirs = key.overlayResourceDirs,
              versionCode = version,
              lastUpdateTime = updated,
              activities = activityPairs,
              densityDpi = configKey.densityDpi,
              layoutDirection = configKey.layoutDirection,
              locales = configKey.locales,
              uiModeType = configKey.uiModeType,
            ),
          )
        } else null

        if (diskSlot != null && diskHash != null) {
          IconAssessmentDiskCache.decode(diskStore.get(diskSlot), diskHash)?.let { return@resolve it }
        }

        val inspected = inspector.assess(sourceActivities, configuration)
        checkCancelled()
        if (diskSlot != null && diskHash != null && IconAssessmentDiskCache.isCacheable(inspected)) {
          val encoded = IconAssessmentDiskCache.encode(diskHash, inspected)
          synchronized(diskSyncLock) {
            if (assessments.revision == revision) {
              diskStore.put(diskSlot, encoded)
            }
          }
        }
        inspected
      }
    }
    return InstalledIconCapability(
      label = entries.firstOrNull()?.label?.toString() ?: app.loadLabel(packageManager).toString(),
      packageName = packageName, userId = serial, personalProfile = personal,
      nightMode = assessment?.nightMode?.toCapabilityStatus() ?: IconCapabilityStatus.UNKNOWN,
      monochrome = assessment?.monochrome?.toCapabilityStatus() ?: IconCapabilityStatus.UNKNOWN,
      monochromeFallbackRecommended = assessment?.monochromeFallbackRecommended == true,
      versionCode = version, iconResourceIds = sourceActivities.map { it.iconResource }.filter { it != 0 }.toSet(),
      overlayApp = overlay, systemApp = app.flags and ApplicationInfo.FLAG_SYSTEM != 0,
      hasLauncher = entries.isNotEmpty(), updatedAt = updated,
      componentName = entries.firstOrNull()?.componentName?.className,
    )
  }

  private fun isOverlay(info: ApplicationInfo): Boolean =
    isResourceOverlay(packageManager, info)
}

private fun IconSupportStatus.toCapabilityStatus(): IconCapabilityStatus =
  when (this) {
    IconSupportStatus.DETECTED -> IconCapabilityStatus.DETECTED
    IconSupportStatus.NOT_DETECTED -> IconCapabilityStatus.NOT_DETECTED
    IconSupportStatus.UNKNOWN -> IconCapabilityStatus.UNKNOWN
  }
