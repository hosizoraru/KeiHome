package os.kei.hyper.home.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import java.security.MessageDigest

internal const val MIUI_HOME_PACKAGE = "com.miui.home"
internal const val POCO_LAUNCHER_PACKAGE = "com.mi.android.globallauncher"
internal val SUPPORTED_LAUNCHER_PACKAGES: List<String> = listOf(MIUI_HOME_PACKAGE, POCO_LAUNCHER_PACKAGE)

internal object SupportedLaunchers {
  sealed interface LookupResult {
    data class Trusted(val info: ApplicationInfo) : LookupResult
    data object NotTrusted : LookupResult
    data class Transient(val failure: Exception) : LookupResult
  }

  fun isSupported(packageName: String?): Boolean = packageName in SUPPORTED_LAUNCHER_PACKAGES

  fun isReadOnlySystemApp(info: ApplicationInfo): Boolean =
    info.flags and ApplicationInfo.FLAG_SYSTEM != 0 &&
      info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0

  private val XIAOMI_MIUI_CERT_SHA256 =
    "c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025".hexToByteArray()
  @Volatile private var cachedPlatformDigest: ByteArray? = null

  // Inputs are SHA-256 digests of the current APK signers, never signing history.
  fun isTrustedSingleSigner(signers: List<ByteArray>, platformDigest: ByteArray?): Boolean {
    val digest = signers.singleOrNull() ?: return false
    return digest.contentEquals(XIAOMI_MIUI_CERT_SHA256) || digest.contentEquals(platformDigest)
  }

  private fun extractSingleSignerDigest(info: android.content.pm.PackageInfo): ByteArray? {
    val signer = info.signingInfo?.apkContentsSigners?.singleOrNull() ?: return null
    return MessageDigest.getInstance("SHA-256").digest(signer.toByteArray())
  }

  private fun platformSignerDigest(pm: PackageManager): ByteArray? =
    cachedPlatformDigest ?: run {
      val info = pm.getPackageInfo("android",
        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
      extractSingleSignerDigest(info)?.also { cachedPlatformDigest = it }
    }

  private fun verifySigningInfo(pm: PackageManager, info: android.content.pm.PackageInfo): Boolean? {
    val digest = extractSingleSignerDigest(info) ?: return false
    if (digest.contentEquals(XIAOMI_MIUI_CERT_SHA256)) return true
    val platform = try {
      platformSignerDigest(pm)
    } catch (_: Exception) {
      return null
    } ?: return null
    return isTrustedSingleSigner(listOf(digest), platform)
  }

  internal fun verifyArchiveSigner(pm: PackageManager, info: android.content.pm.PackageInfo): Boolean? =
    verifySigningInfo(pm, info)

  fun hasTrustedSignature(pm: PackageManager, name: String, matchUninstalled: Boolean = false): Boolean? {
    if (!isSupported(name)) return false
    return try {
      val flags = PackageManager.GET_SIGNING_CERTIFICATES or
        (if (matchUninstalled) PackageManager.MATCH_UNINSTALLED_PACKAGES else 0)
      val info = pm.getPackageInfo(name, PackageManager.PackageInfoFlags.of(flags.toLong()))
      verifySigningInfo(pm, info)
    } catch (_: PackageManager.NameNotFoundException) {
      false
    } catch (_: Exception) {
      null
    }
  }

  fun lookupTrusted(pm: PackageManager, name: String): LookupResult {
    if (!isSupported(name)) return LookupResult.NotTrusted
    return try {
      val pkgInfo = pm.getPackageInfo(
        name, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
      )
      val appInfo = pkgInfo.applicationInfo
      if (appInfo == null || appInfo.flags and ApplicationInfo.FLAG_INSTALLED == 0 || !appInfo.enabled) {
        return LookupResult.NotTrusted
      }
      if (isReadOnlySystemApp(appInfo)) return LookupResult.Trusted(appInfo)
      when (verifySigningInfo(pm, pkgInfo)) {
        true -> LookupResult.Trusted(appInfo)
        false -> LookupResult.NotTrusted
        null -> LookupResult.Transient(IllegalStateException("platform signing digest unavailable"))
      }
    } catch (_: PackageManager.NameNotFoundException) {
      LookupResult.NotTrusted
    } catch (failure: Exception) {
      LookupResult.Transient(failure)
    }
  }

  fun installedInfo(pm: PackageManager, name: String): ApplicationInfo? =
    (lookupTrusted(pm, name) as? LookupResult.Trusted)?.info

  fun isInstalledTrustedLauncher(packageManager: PackageManager, packageName: String): Boolean? =
    when (lookupTrusted(packageManager, packageName)) {
      is LookupResult.Trusted -> true
      LookupResult.NotTrusted -> false
      is LookupResult.Transient -> null
    }

  /**
   * Non-native-auth lookup for UI, scope visibility, launcher restart, and icon-refresh listeners.
   * Preserves strict Xiaomi/platform signing on [lookupTrusted] while recognizing positively
   * identified OpenMiuiHome installed as `com.miui.home` (`FLAG_SYSTEM != 0`).
   */
  fun lookupInstalledSystemLauncher(pm: PackageManager, name: String): LookupResult {
    val trusted = lookupTrusted(pm, name)
    if (trusted !is LookupResult.NotTrusted || name != MIUI_HOME_PACKAGE) return trusted
    val openHome = OpenMiuiHomeSupport.lookupInstalledOpenMiuiHome(pm)
    return if (openHome != null) LookupResult.Trusted(openHome) else LookupResult.NotTrusted
  }

  fun installedSystemLauncherInfo(pm: PackageManager, name: String): ApplicationInfo? =
    (lookupInstalledSystemLauncher(pm, name) as? LookupResult.Trusted)?.info

  fun isInstalledSystemLauncher(packageManager: PackageManager, packageName: String): Boolean? =
    when (lookupInstalledSystemLauncher(packageManager, packageName)) {
      is LookupResult.Trusted -> true
      LookupResult.NotTrusted -> false
      is LookupResult.Transient -> null
    }

  fun resolveActiveSystemLauncher(context: Context, grantedScope: Set<String> = emptySet()): String? {
    val pm = context.packageManager
    return selectActive(
      runCatching { defaultHome(pm) }.getOrNull(),
      { isInstalledSystemLauncher(pm, it) },
      grantedScope,
    )
  }

  fun defaultHome(pm: PackageManager): String? =
    pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
      PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName

  fun selectActive(
    defaultHome: String?, installed: (String) -> Boolean?, grantedScope: Set<String> = emptySet(),
  ): String? {
    if (defaultHome != null && isSupported(defaultHome)) {
      when (installed(defaultHome)) {
        true -> return defaultHome
        null -> return null
        false -> Unit
      }
    }
    val grantedTrusted = SUPPORTED_LAUNCHER_PACKAGES.filter { it in grantedScope && installed(it) == true }
    return grantedTrusted.singleOrNull() ?: SUPPORTED_LAUNCHER_PACKAGES.firstOrNull { installed(it) == true }
  }

  fun resolveActive(context: Context, grantedScope: Set<String> = emptySet()): String? {
    val pm = context.packageManager
    return selectActive(runCatching { defaultHome(pm) }.getOrNull(),
      { isInstalledTrustedLauncher(pm, it) }, grantedScope)
  }

  fun filterVisibleScopeTargets(
    declared: List<String>, installed: (String) -> Boolean?, activeLauncher: String? = null,
  ): List<String> {
    if (activeLauncher != null && isSupported(activeLauncher) && installed(activeLauncher) == true) {
      return declared.filterNot { isSupported(it) && it != activeLauncher }
    }
    val states = declared.filter(::isSupported).associateWith(installed)
    return if (true in states.values) declared.filterNot { states[it] == false } else declared
  }
}
