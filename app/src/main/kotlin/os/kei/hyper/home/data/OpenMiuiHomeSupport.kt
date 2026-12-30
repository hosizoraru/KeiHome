package os.kei.hyper.home.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.UserManager
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

internal const val OPEN_MIUI_HOME_STANDALONE_PACKAGE = "io.github.neoruaa.openhome"
internal const val OPEN_MIUI_HOME_APPLICATION_CLASS = "com.miui.home.HomeApplication"
internal const val OPEN_MIUI_HOME_TOUCH_SERVICE = "com.rust.hyper_launcher.recents.TouchInteractionService"
internal const val OPEN_MIUI_HOME_OFFICIAL_CERT_SHA256 =
  "a6e43be5251f053ed5e05fe25083882c3177c0fc2ac0b7bcbb59eb8ec88159c9"
internal const val MAX_LAUNCHER_APK_BYTES = 512L * 1024L * 1024L
internal const val MATCH_FACTORY_ONLY_FLAG = 0x00200000

internal enum class LauncherEngineKind {
  STOCK_NATIVE,
  STOCK_JAVA,
  OPEN_MIUI_HOME_DATA_UPDATE,
  OPEN_MIUI_HOME_SYSTEM_OVERLAY,
  INACTIVE_OR_OTHER,
}

internal data class StandaloneOpenMiuiHomeInfo(
  val versionName: String?,
  val versionCode: Long,
  val hasLaunchIntent: Boolean,
)

internal data class OpenMiuiHomeSettingsTarget(
  val id: String,
  val action: String,
)

internal data class LauncherSwitchEnvironment(
  val activeKind: LauncherEngineKind,
  val defaultHomePackage: String?,
  val currentVersionName: String?,
  val currentVersionCode: Long?,
  val currentIsUpdatedSystemApp: Boolean,
  val currentHasSplits: Boolean,
  val factoryVersionName: String?,
  val factoryVersionCode: Long?,
  val factoryIsOpenMiuiHome: Boolean,
  val factoryHasSplits: Boolean,
  val standalone: StandaloneOpenMiuiHomeInfo?,
  val hasSecondaryFullUsers: Boolean = false,
  val currentApkSizeBytes: Long? = null,
  val currentLastUpdateTimeMs: Long? = null,
  val currentVcsRevision: String? = null,
) {
  val isOpenMiuiHomeActive: Boolean
    get() = activeKind == LauncherEngineKind.OPEN_MIUI_HOME_DATA_UPDATE ||
      activeKind == LauncherEngineKind.OPEN_MIUI_HOME_SYSTEM_OVERLAY

  val isComMiuiHomeDefault: Boolean
    get() = defaultHomePackage == MIUI_HOME_PACKAGE

  val canHotSwitchToOpenMiuiHome: Boolean
    get() = isComMiuiHomeDefault &&
      (activeKind == LauncherEngineKind.STOCK_NATIVE || activeKind == LauncherEngineKind.STOCK_JAVA) &&
      !currentHasSplits

  fun canHotUpgradeOpenMiuiHome(
    openSlot: CachedLauncherSlot?,
    installedOpenSha256: String? = null,
  ): Boolean {
    if (!isComMiuiHomeDefault || !isOpenMiuiHomeActive || currentHasSplits || openSlot == null) return false
    if (currentVersionCode != openSlot.versionCode) return true
    if (currentVcsRevision != null && openSlot.vcsRevision != null && currentVcsRevision != openSlot.vcsRevision) {
      return true
    }
    if (currentApkSizeBytes != null && currentApkSizeBytes != openSlot.sizeBytes) return true
    if (installedOpenSha256 != null && installedOpenSha256 != openSlot.sha256) return true
    return false
  }

  val canHotSwitchToStock: Boolean
    get() = isComMiuiHomeDefault && isOpenMiuiHomeActive && !currentHasSplits
}

internal enum class ApkArchiveRejectReason {
  UNREADABLE_OR_CORRUPT,
  STANDALONE_VARIANT,
  WRONG_PACKAGE,
  TEST_ONLY_UNSUPPORTED,
  MIN_SDK_TOO_HIGH,
  NOT_OPEN_MIUI_HOME,
  NOT_TRUSTED_STOCK,
  TOO_LARGE,
  HAS_SPLITS,
  INSUFFICIENT_STORAGE,
}

internal data class ValidatedApkInfo(
  val packageName: String,
  val versionName: String?,
  val versionCode: Long,
  val minSdk: Int,
  val sha256: String,
  val sizeBytes: Long,
  val certSha256: String?,
  val isOfficialOpenMiuiHomeCert: Boolean,
  val vcsRevision: String? = null,
)

internal sealed interface ApkValidationResult {
  data class Valid(val info: ValidatedApkInfo) : ApkValidationResult
  data class Rejected(val reason: ApkArchiveRejectReason, val detail: String? = null) : ApkValidationResult
}

internal data class ParsedArchiveMetadata(
  val packageName: String,
  val versionName: String?,
  val versionCode: Long,
  val minSdk: Int,
  val flags: Int,
  val applicationClassName: String?,
  val serviceNames: Set<String>,
  val certSha256: String?,
  val isTrustedStockSigner: Boolean,
  val vcsRevision: String? = null,
)

internal object OpenMiuiHomeSupport {
  /**
   * Positive triple check for OpenMiuiHome installed as `com.miui.home`:
   * 1. `FLAG_SYSTEM` + `FLAG_HAS_CODE`
   * 2. `ApplicationInfo.className == "com.miui.home.HomeApplication"`
   * 3. Not signed with the official Xiaomi/platform launcher certificate
   */
  fun isOpenMiuiHomeSignatureAndClass(
    packageName: String?,
    flags: Int,
    applicationClassName: String?,
    trustedStockSignature: Boolean?,
  ): Boolean {
    if (packageName != MIUI_HOME_PACKAGE) return false
    if (flags and ApplicationInfo.FLAG_SYSTEM == 0) return false
    if (flags and ApplicationInfo.FLAG_HAS_CODE == 0) return false
    if (applicationClassName != OPEN_MIUI_HOME_APPLICATION_CLASS) return false
    return trustedStockSignature == false
  }

  fun classifyInstalledLauncher(
    defaultHomePackage: String?,
    currentFlags: Int?,
    currentClassName: String?,
    currentTrustedSignature: Boolean?,
    factoryIsOpenMiuiHome: Boolean?,
  ): LauncherEngineKind {
    if (defaultHomePackage != MIUI_HOME_PACKAGE || currentFlags == null) {
      return LauncherEngineKind.INACTIVE_OR_OTHER
    }
    if (currentFlags and ApplicationInfo.FLAG_INSTALLED == 0) {
      return LauncherEngineKind.INACTIVE_OR_OTHER
    }
    val isOpen = isOpenMiuiHomeSignatureAndClass(
      packageName = MIUI_HOME_PACKAGE,
      flags = currentFlags,
      applicationClassName = currentClassName,
      trustedStockSignature = currentTrustedSignature,
    )
    if (isOpen) {
      val updated = currentFlags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0
      return if (factoryIsOpenMiuiHome == true || !updated) {
        LauncherEngineKind.OPEN_MIUI_HOME_SYSTEM_OVERLAY
      } else {
        LauncherEngineKind.OPEN_MIUI_HOME_DATA_UPDATE
      }
    }
    val isReadOnlySystem = currentFlags and ApplicationInfo.FLAG_SYSTEM != 0 &&
      currentFlags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0
    if (!isReadOnlySystem && currentTrustedSignature != true) {
      return LauncherEngineKind.INACTIVE_OR_OTHER
    }
    return if (currentFlags and ApplicationInfo.FLAG_HAS_CODE == 0) {
      LauncherEngineKind.STOCK_NATIVE
    } else {
      LauncherEngineKind.STOCK_JAVA
    }
  }

  fun isInstalledOpenMiuiHome(pm: PackageManager): Boolean =
    lookupInstalledOpenMiuiHome(pm) != null

  fun lookupInstalledOpenMiuiHome(pm: PackageManager): ApplicationInfo? {
    val pkgInfo = try {
      pm.getPackageInfo(
        MIUI_HOME_PACKAGE,
        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
      )
    } catch (_: Exception) {
      return null
    }
    val appInfo = pkgInfo.applicationInfo ?: return null
    if (appInfo.flags and ApplicationInfo.FLAG_INSTALLED == 0 || !appInfo.enabled) return null
    val trusted = SupportedLaunchers.verifyArchiveSigner(pm, pkgInfo)
    return if (isOpenMiuiHomeSignatureAndClass(
        packageName = pkgInfo.packageName,
        flags = appInfo.flags,
        applicationClassName = appInfo.className,
        trustedStockSignature = trusted,
      )
    ) {
      appInfo
    } else {
      null
    }
  }

  fun isFactoryPackageOpenMiuiHome(pm: PackageManager, preloadedFactory: PackageInfo? = null): Boolean? {
    val factoryInfo = preloadedFactory ?: readFactoryPackageInfo(pm) ?: return null
    val appInfo = factoryInfo.applicationInfo ?: return null
    if (appInfo.flags and ApplicationInfo.FLAG_HAS_CODE == 0) return false
    if (appInfo.className != OPEN_MIUI_HOME_APPLICATION_CLASS) return false
    return when (SupportedLaunchers.verifyArchiveSigner(pm, factoryInfo)) {
      true -> false
      false -> true
      null -> null
    }
  }

  // MATCH_FACTORY_ONLY_FLAG (0x00200000) is an Android hidden PackageManager flag.
  @SuppressLint("WrongConstant")
  fun readFactoryPackageInfo(pm: PackageManager): PackageInfo? = try {
    val flags = MATCH_FACTORY_ONLY_FLAG.toLong() or PackageManager.GET_SIGNING_CERTIFICATES.toLong()
    pm.getPackageInfo(MIUI_HOME_PACKAGE, PackageManager.PackageInfoFlags.of(flags))
  } catch (_: Exception) {
    null
  }

  fun inspectStandalone(pm: PackageManager): StandaloneOpenMiuiHomeInfo? {
    val pkgInfo = try {
      pm.getPackageInfo(OPEN_MIUI_HOME_STANDALONE_PACKAGE, PackageManager.PackageInfoFlags.of(0))
    } catch (_: Exception) {
      return null
    }
    val appInfo = pkgInfo.applicationInfo ?: return null
    if (appInfo.flags and ApplicationInfo.FLAG_INSTALLED == 0 || !appInfo.enabled) return null
    val launchIntent = runCatching { pm.getLaunchIntentForPackage(OPEN_MIUI_HOME_STANDALONE_PACKAGE) }.getOrNull()
    return StandaloneOpenMiuiHomeInfo(
      versionName = pkgInfo.versionName?.trim()?.takeIf(String::isNotEmpty),
      versionCode = pkgInfo.longVersionCode,
      hasLaunchIntent = launchIntent != null,
    )
  }

  fun createStandaloneLaunchIntent(pm: PackageManager): Intent? =
    runCatching { pm.getLaunchIntentForPackage(OPEN_MIUI_HOME_STANDALONE_PACKAGE) }.getOrNull()
      ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

  fun createHomeIntent(): Intent = Intent(Intent.ACTION_MAIN)
    .addCategory(Intent.CATEGORY_HOME)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

  fun createOpenMiuiHomeSettingsIntent(action: String): Intent = Intent(action)
    .setPackage(MIUI_HOME_PACKAGE)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

  private const val VCS_INFO_ENTRY = "META-INF/version-control-info.textproto"
  private const val MAX_VCS_INFO_BYTES = 4096
  private val vcsRevisionRegex = Regex("""revision:\s*"([0-9a-fA-F]{7,40})"""")

  fun parseVcsRevisionTextproto(text: String): String? {
    if (text.length > MAX_VCS_INFO_BYTES) return null
    val match = vcsRevisionRegex.findAll(text).singleOrNull() ?: return null
    return match.groupValues[1].lowercase().take(7)
  }

  fun readVcsRevisionFromZip(zip: ZipFile): String? = runCatching {
    val entry = zip.getEntry(VCS_INFO_ENTRY) ?: return null
    if (entry.size !in 1L..MAX_VCS_INFO_BYTES.toLong()) return null
    val bytes = zip.getInputStream(entry).use { it.readNBytes(MAX_VCS_INFO_BYTES + 1) }
    if (bytes.size.toLong() != entry.size) return null
    parseVcsRevisionTextproto(bytes.decodeToString(throwOnInvalidSequence = true))
  }.getOrNull()

  fun readApkVcsRevision(path: String): String? = runCatching {
    ZipFile(path).use(::readVcsRevisionFromZip)
  }.getOrNull()

  fun formatOpenMiuiHomeBuildLabel(
    versionName: String?,
    versionCode: Long,
    vcsRevision: String? = null,
  ): String {
    val base = versionName?.trim()?.takeIf(String::isNotEmpty) ?: versionCode.toString()
    val rev = vcsRevision?.trim()?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{7,40}")) }?.take(7)
    return if (rev != null && !base.contains(rev, ignoreCase = true)) "$base ($rev)" else base
  }

  fun resolveOpenMiuiHomeSettings(pm: PackageManager): List<OpenMiuiHomeSettingsTarget> {
    val candidates = listOf(
      OpenMiuiHomeSettingsTarget("home", "$MIUI_HOME_PACKAGE.Setting"),
      OpenMiuiHomeSettingsTarget("icons", "$MIUI_HOME_PACKAGE.action.ICON_CUSTOMIZE"),
      OpenMiuiHomeSettingsTarget("drawer", "$MIUI_HOME_PACKAGE.action.ALL_APPS_SETTINGS"),
      OpenMiuiHomeSettingsTarget("search", "$MIUI_HOME_PACKAGE.action.SEARCH_SETTINGS"),
    )
    return candidates.filter { target ->
      val intent = Intent(target.action).setPackage(MIUI_HOME_PACKAGE)
      val activityInfo = runCatching {
        pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
      }.getOrNull()?.activityInfo
      activityInfo?.exported == true && activityInfo.permission.isNullOrEmpty()
    }
  }

  fun hasSecondaryFullUsers(context: Context): Boolean = runCatching {
    val userManager = context.getSystemService(UserManager::class.java) ?: return@runCatching false
    val getUsers = UserManager::class.java.getMethod("getUsers")
    val users = getUsers.invoke(userManager) as? List<*> ?: return@runCatching false
    users.any { userInfo ->
      if (userInfo == null) return@any false
      val id = runCatching { userInfo.javaClass.getField("id").getInt(userInfo) }.getOrDefault(0)
      if (id == 0 || id == 999) return@any false
      val isFull = runCatching { userInfo.javaClass.getMethod("isFull").invoke(userInfo) as? Boolean }.getOrNull()
      val isProfile = runCatching { userInfo.javaClass.getMethod("isProfile").invoke(userInfo) as? Boolean }.getOrNull()
      when {
        isFull != null -> isFull
        isProfile != null -> !isProfile
        else -> true
      }
    }
  }.getOrDefault(false)

  fun inspectEnvironment(
    context: Context,
    factoryIsOpenOverride: Boolean? = null,
    factoryVersionNameOverride: String? = null,
    factoryVersionCodeOverride: Long? = null,
    factoryHasSplitsOverride: Boolean? = null,
    hasSecondaryFullUsersOverride: Boolean? = null,
  ): LauncherSwitchEnvironment {
    val pm = context.packageManager
    val defaultHome = runCatching { SupportedLaunchers.defaultHome(pm) }.getOrNull()
    val currentPkg = try {
      pm.getPackageInfo(
        MIUI_HOME_PACKAGE,
        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
      )
    } catch (_: Exception) {
      null
    }
    val currentApp = currentPkg?.applicationInfo
    val trusted = currentPkg?.let { SupportedLaunchers.verifyArchiveSigner(pm, it) }
    val localFactoryPkg = readFactoryPackageInfo(pm)
    val localFactoryApp = localFactoryPkg?.applicationInfo
    val factoryIsOpen = factoryIsOpenOverride ?: isFactoryPackageOpenMiuiHome(pm, localFactoryPkg) ?: false
    val activeKind = classifyInstalledLauncher(
      defaultHomePackage = defaultHome,
      currentFlags = currentApp?.flags,
      currentClassName = currentApp?.className,
      currentTrustedSignature = trusted,
      factoryIsOpenMiuiHome = factoryIsOpen,
    )
    val currentApkSizeBytes = currentApp?.sourceDir?.let(::File)?.takeIf(File::isFile)?.length()?.takeIf { it > 0L }
    val currentVcsRevision = if (activeKind == LauncherEngineKind.OPEN_MIUI_HOME_DATA_UPDATE ||
      activeKind == LauncherEngineKind.OPEN_MIUI_HOME_SYSTEM_OVERLAY
    ) {
      currentApp?.sourceDir?.let(::readApkVcsRevision)
    } else null
    return LauncherSwitchEnvironment(
      activeKind = activeKind,
      defaultHomePackage = defaultHome,
      currentVersionName = currentPkg?.versionName?.trim()?.takeIf(String::isNotEmpty),
      currentVersionCode = currentPkg?.longVersionCode,
      currentIsUpdatedSystemApp = currentApp != null &&
        (currentApp.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0),
      currentHasSplits = !currentApp?.splitSourceDirs.isNullOrEmpty(),
      factoryVersionName = factoryVersionNameOverride
        ?: localFactoryPkg?.versionName?.trim()?.takeIf(String::isNotEmpty),
      factoryVersionCode = factoryVersionCodeOverride ?: localFactoryPkg?.longVersionCode,
      factoryIsOpenMiuiHome = factoryIsOpen,
      factoryHasSplits = factoryHasSplitsOverride ?: !localFactoryApp?.splitSourceDirs.isNullOrEmpty(),
      standalone = inspectStandalone(pm),
      hasSecondaryFullUsers = hasSecondaryFullUsersOverride ?: hasSecondaryFullUsers(context),
      currentApkSizeBytes = currentApkSizeBytes,
      currentLastUpdateTimeMs = currentPkg?.lastUpdateTime?.takeIf { it > 0L },
      currentVcsRevision = currentVcsRevision,
    )
  }

  fun validateParsedArchive(
    metadata: ParsedArchiveMetadata,
    targetSlot: LauncherSwitchSlot,
    sha256: String,
    sizeBytes: Long,
    currentSdk: Int = Build.VERSION.SDK_INT,
  ): ApkValidationResult {
    if (sizeBytes <= 0L || sizeBytes > MAX_LAUNCHER_APK_BYTES) {
      return ApkValidationResult.Rejected(ApkArchiveRejectReason.TOO_LARGE)
    }
    if (metadata.packageName == OPEN_MIUI_HOME_STANDALONE_PACKAGE) {
      return ApkValidationResult.Rejected(ApkArchiveRejectReason.STANDALONE_VARIANT, metadata.packageName)
    }
    if (metadata.packageName != MIUI_HOME_PACKAGE) {
      return ApkValidationResult.Rejected(ApkArchiveRejectReason.WRONG_PACKAGE, metadata.packageName)
    }
    if (metadata.flags and ApplicationInfo.FLAG_TEST_ONLY != 0) {
      return ApkValidationResult.Rejected(ApkArchiveRejectReason.TEST_ONLY_UNSUPPORTED)
    }
    if (metadata.minSdk > currentSdk) {
      return ApkValidationResult.Rejected(
        ApkArchiveRejectReason.MIN_SDK_TOO_HIGH,
        "minSdk=${metadata.minSdk}, device=$currentSdk",
      )
    }
    val cert = metadata.certSha256?.lowercase()
    return when (targetSlot) {
      LauncherSwitchSlot.OPEN_MIUI_HOME -> {
        val hasCode = metadata.flags and ApplicationInfo.FLAG_HAS_CODE != 0
        val hasHomeApp = metadata.applicationClassName == OPEN_MIUI_HOME_APPLICATION_CLASS
        val hasTouchService = OPEN_MIUI_HOME_TOUCH_SERVICE in metadata.serviceNames
        if (!hasCode || !hasHomeApp || !hasTouchService || metadata.isTrustedStockSigner) {
          ApkValidationResult.Rejected(ApkArchiveRejectReason.NOT_OPEN_MIUI_HOME)
        } else {
          ApkValidationResult.Valid(
            ValidatedApkInfo(
              packageName = metadata.packageName,
              versionName = metadata.versionName,
              versionCode = metadata.versionCode,
              minSdk = metadata.minSdk,
              sha256 = sha256,
              sizeBytes = sizeBytes,
              certSha256 = cert,
              isOfficialOpenMiuiHomeCert = cert == OPEN_MIUI_HOME_OFFICIAL_CERT_SHA256,
              vcsRevision = metadata.vcsRevision,
            ),
          )
        }
      }
      LauncherSwitchSlot.STOCK -> {
        if (!metadata.isTrustedStockSigner) {
          ApkValidationResult.Rejected(ApkArchiveRejectReason.NOT_TRUSTED_STOCK)
        } else {
          ApkValidationResult.Valid(
            ValidatedApkInfo(
              packageName = metadata.packageName,
              versionName = metadata.versionName,
              versionCode = metadata.versionCode,
              minSdk = metadata.minSdk,
              sha256 = sha256,
              sizeBytes = sizeBytes,
              certSha256 = cert,
              isOfficialOpenMiuiHomeCert = false,
              vcsRevision = null,
            ),
          )
        }
      }
    }
  }

  fun validateApkArchive(
    pm: PackageManager,
    file: File,
    targetSlot: LauncherSwitchSlot,
    sha256: String,
    sizeBytes: Long,
    currentSdk: Int = Build.VERSION.SDK_INT,
  ): ApkValidationResult {
    if (!file.isFile || !file.canRead()) {
      return ApkValidationResult.Rejected(ApkArchiveRejectReason.UNREADABLE_OR_CORRUPT)
    }
    val flags = PackageManager.GET_SERVICES.toLong() or PackageManager.GET_SIGNING_CERTIFICATES.toLong()
    val pkgInfo = try {
      pm.getPackageArchiveInfo(file.absolutePath, PackageManager.PackageInfoFlags.of(flags))
    } catch (_: Exception) {
      null
    } ?: return ApkValidationResult.Rejected(ApkArchiveRejectReason.UNREADABLE_OR_CORRUPT)
    val appInfo = pkgInfo.applicationInfo
      ?: return ApkValidationResult.Rejected(ApkArchiveRejectReason.UNREADABLE_OR_CORRUPT)
    val certHex = extractSingleSignerHex(pkgInfo)
    val trustedStock = SupportedLaunchers.verifyArchiveSigner(pm, pkgInfo) == true
    val vcsRevision = if (targetSlot == LauncherSwitchSlot.OPEN_MIUI_HOME) {
      readApkVcsRevision(file.absolutePath)
    } else null
    val metadata = ParsedArchiveMetadata(
      packageName = pkgInfo.packageName.orEmpty(),
      versionName = pkgInfo.versionName?.trim()?.takeIf(String::isNotEmpty),
      versionCode = pkgInfo.longVersionCode,
      minSdk = appInfo.minSdkVersion,
      flags = appInfo.flags,
      applicationClassName = appInfo.className,
      serviceNames = pkgInfo.services.orEmpty().mapNotNull { it.name }.toSet(),
      certSha256 = certHex,
      isTrustedStockSigner = trustedStock,
      vcsRevision = vcsRevision,
    )
    return validateParsedArchive(metadata, targetSlot, sha256, sizeBytes, currentSdk)
  }

  fun extractSingleSignerHex(info: PackageInfo): String? {
    val signer = info.signingInfo?.apkContentsSigners?.singleOrNull() ?: return null
    val digest = MessageDigest.getInstance("SHA-256").digest(signer.toByteArray())
    return digest.joinToString("") { "%02x".format(it) }
  }
}
