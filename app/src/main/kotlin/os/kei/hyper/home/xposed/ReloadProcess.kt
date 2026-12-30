package os.kei.hyper.home.xposed

import os.kei.hyper.home.data.BILIBILI_PACKAGE

internal fun ownsReloadableJava(process: String, uid: Int): Boolean =
  when (process.substringBefore(':')) {
    "system", "system_server" -> uid == android.os.Process.SYSTEM_UID && ':' !in process
    HyperOsShareProfile.PACKAGE, SystemUiThemeCompatibilityRuntime.PACKAGE_NAME,
    // The import service, detail activity and validation callbacks have no verified
    // common process assignment across supported Themes builds. Admit secondary hosts too.
    ThemeIconImportRuntime.PACKAGE_NAME -> true
    else -> HostAppIconRuntime.supports(process) || process == BILIBILI_PACKAGE
  }

/** System-server ownership is checked separately by ownsReloadableJava. */
internal fun supportsRetiredCollectionHint(process: String): Boolean =
  process.isNotEmpty() && process.substringBefore(':') != BILIBILI_PACKAGE

/** Loaded by the framework without owning any hooks. Never target these from the app. */
internal fun isPassiveSystemWorker(process: String, uid: Int): Boolean =
  uid == android.os.Process.SYSTEM_UID && when (process) {
    "com.miui.securitycenter.bootaware",
    "com.miui.securitycenter.cache",
    "com.miui.securitycenter.power",
    "com.miui.securitycenter.remote",
    "com.miui.securitycenter.uniauth",
    "com.miui.securitycenter:cache",
    "com.miui.securitycenter:remote",
    -> true
    else -> false
  }
