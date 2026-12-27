package os.kei.hyper.home.xposed

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Binder
import android.util.Log
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.atomic.AtomicBoolean
import os.kei.hyper.home.data.AiHdIconAssetProbe
import os.kei.hyper.home.data.AiHdIconAssetProbeResult
import os.kei.hyper.home.data.AiHdIconEnvironmentSnapshot
import os.kei.hyper.home.data.AiHdIconPreferences
import os.kei.hyper.home.data.AiHdIconRemoteChoice

/**
 * Unlocks HyperOS `support_ai_hd_icon` inside `system_server`'s `HyperOSCustFeatureResolveServer`
 * strictly fail-closed: only returns `true` when the user opted in AND the device ROM actually
 * ships matching Taiyi `icon_isr` plugin + model (or legacy `/vendor` `libAIHDIcon.so` + model)
 * plus the required HyperOS framework and ThemeManager service.
 */
internal class AiHdIconSystemRuntime(
  private val xposed: XposedInterface,
) {
  @Volatile private var choice = AiHdIconRemoteChoice()
  @Volatile private var cachedAssets: AiHdIconAssetProbeResult? = null
  @Volatile private var cachedNativeSupported: Boolean? = null
  @Volatile private var cachedFrameworkAvailable: Boolean = false
  @Volatile private var cachedServiceAvailable: Boolean? = null
  @Volatile private var cachedCloudBlacklist: List<String> = emptyList()
  @Volatile private var cachedSecretBlacklist: List<String> = emptyList()
  @Volatile private var cachedExclusionsProbed: Boolean = false
  @Volatile private var cachedExclusionsAtMs: Long = 0L
  @Volatile private var started: Boolean = false
  private var preferences: SharedPreferences? = null
  private val loggedUnlock = AtomicBoolean(false)
  private val loggedMissingAssets = AtomicBoolean(false)
  private val listener = SharedPreferences.OnSharedPreferenceChangeListener { source, _ ->
    refresh(source)
  }

  fun install(
    loader: ClassLoader,
    oldHooks: List<XposedInterface.HookHandle>,
    runActive: ((() -> Any?) -> Any?),
  ): Pair<XposedInterface.HookHandle, XposedInterface.HookHandle?> {
    cachedFrameworkAvailable = isFrameworkAvailable(loader)
    val serverClass = Class.forName("com.miui.server.HyperOSCustFeatureResolveServer", false, loader)
    val method = serverClass.getDeclaredMethod(
      "getCustResolveBooleanFeature",
      String::class.java,
      Boolean::class.javaPrimitiveType,
    )
    require(method.returnType == Boolean::class.javaPrimitiveType)
    return installOrReplaceIconHook(
      xposed = xposed,
      previous = findMatchingIconHook(oldHooks, HOOK_ID, method),
      id = HOOK_ID,
      executable = method,
      hooker = XposedInterface.Hooker { chain ->
        runActive {
          val key = chain.getArg(0) as? String
          if (key != AiHdIconEnvironmentSnapshot.FEATURE_NAME) {
            return@runActive chain.proceed()
          }
          val nativeValue = (chain.proceed() as? Boolean) == true
          cachedNativeSupported = nativeValue
          if (nativeValue) {
            return@runActive true
          }
          if (!choice.unlockSystemFeature) {
            return@runActive false
          }
          val assets = ensureAssetsProbed()
          if (canUnlock(assets.hasAnyRuntimeAsset, cachedFrameworkAvailable, cachedServiceAvailable)) {
            if (loggedUnlock.compareAndSet(false, true)) {
              xposed.log(
                Log.INFO,
                TAG,
                "Unlocked support_ai_hd_icon via KeiHome (taiyi=${assets.taiyiAsset?.configName}, " +
                  "legacy=${assets.legacyFallback != null})",
              )
            }
            true
          } else {
            if (loggedMissingAssets.compareAndSet(false, true)) {
              xposed.log(
                Log.WARN,
                TAG,
                "KeiHome refused to unlock support_ai_hd_icon: hasAssets=${assets.hasAnyRuntimeAsset} " +
                  "framework=$cachedFrameworkAvailable service=$cachedServiceAvailable",
              )
            }
            false
          }
        }
      },
    )
  }

  @Synchronized fun start() {
    if (started) return
    started = true
    try {
      val source = xposed.getRemotePreferences(AiHdIconPreferences.GROUP)
      preferences = source
      source.registerOnSharedPreferenceChangeListener(listener)
      refresh(source)
    } catch (failure: Exception) {
      started = false
      choice = AiHdIconRemoteChoice()
      val _ = runCatching { preferences?.unregisterOnSharedPreferenceChangeListener(listener) }
      preferences = null
      xposed.log(Log.WARN, TAG, "AI HD icon preferences unavailable; preserving OEM feature state", failure)
    }
  }

  @Synchronized fun stop() {
    started = false
    choice = AiHdIconRemoteChoice()
    val _ = runCatching { preferences?.unregisterOnSharedPreferenceChangeListener(listener) }
    preferences = null
    cachedServiceAvailable = null
    cachedCloudBlacklist = emptyList()
    cachedSecretBlacklist = emptyList()
    cachedExclusionsProbed = false
    cachedExclusionsAtMs = 0L
    loggedUnlock.set(false)
    loggedMissingAssets.set(false)
  }

  fun updateOemExclusions(cloud: List<String>, secret: List<String>, nowElapsedMs: Long) {
    cachedCloudBlacklist = cloud
    cachedSecretBlacklist = secret
    cachedExclusionsProbed = true
    cachedExclusionsAtMs = nowElapsedMs
  }

  fun hasFreshExclusions(nowElapsedMs: Long, ttlMs: Long = 60_000L): Boolean =
    cachedExclusionsProbed && nowElapsedMs - cachedExclusionsAtMs in 0L..ttlMs

  @Synchronized private fun refresh(source: SharedPreferences) {
    if (!started || preferences !== source) return
    val updated = runCatching { AiHdIconPreferences.readSnapshot(source) }
      .getOrDefault(AiHdIconRemoteChoice())
    if (choice != updated) {
      choice = updated
      loggedUnlock.set(false)
      loggedMissingAssets.set(false)
      resetIconCustomizerCache()
    }
  }

  fun probeServiceAvailability(context: Context): Boolean {
    val identity = Binder.clearCallingIdentity()
    val available = try {
      isModIconServiceAvailable(context)
    } finally {
      Binder.restoreCallingIdentity(identity)
    }
    val changed = synchronized(this) {
      if (!started) return available
      val updated = cachedServiceAvailable != available
      if (updated) cachedServiceAvailable = available
      updated
    }
    if (changed) resetIconCustomizerCache()
    return available
  }

  fun probeEnvironment(context: Context): AiHdIconEnvironmentSnapshot {
    val assets = AiHdIconAssetProbe.probeAssets().also { cachedAssets = it }
    val frameworkOk = isFrameworkAvailable(context.classLoader).also { cachedFrameworkAvailable = it }
    val serviceOk = probeServiceAvailability(context)
    // Trigger HyperOSCustFeatureResolve.getBoolean once so our hook observes the true native OEM value.
    val resolvedFeature = runCatching {
      val cls = Class.forName("miui.os.HyperOSCustFeatureResolve")
      val getBoolean = cls.getDeclaredMethod("getBoolean", String::class.java, Boolean::class.javaPrimitiveType)
      (getBoolean.invoke(null, AiHdIconEnvironmentSnapshot.FEATURE_NAME, false) as? Boolean) == true
    }.getOrDefault(false)
    val nativeValue = cachedNativeSupported ?: resolvedFeature
    val statusProp = readStatusProp()
    val unlockRequested = choice.unlockSystemFeature
    val effective = (nativeValue || (unlockRequested && canUnlock(assets.hasAnyRuntimeAsset, frameworkOk, serviceOk))) &&
      (statusProp and AiHdIconEnvironmentSnapshot.STATUS_CLOUD_DISABLED_BIT) == 0 &&
      (statusProp and AiHdIconEnvironmentSnapshot.STATUS_SECRET_DISABLED_BIT) == 0
    val generated = AiHdIconAssetProbe.listGeneratedIcons()
    return AiHdIconEnvironmentSnapshot(
      nativeFeatureSupported = nativeValue,
      unlockRequested = unlockRequested,
      effectiveSupported = effective,
      statusPropRaw = statusProp,
      frameworkAvailable = frameworkOk,
      serviceAvailable = serviceOk,
      taiyiAsset = assets.taiyiAsset,
      legacyFallback = assets.legacyFallback,
      generatedEntries = generated,
      cloudBlacklist = cachedCloudBlacklist,
      secretBlacklist = cachedSecretBlacklist,
      exclusionsProbed = cachedExclusionsProbed,
      probedAtMs = System.currentTimeMillis(),
    )
  }

  fun resetIconCustomizerCache(): Boolean = runCatching {
    val cls = Class.forName("miui.content.res.IconCustomizer")
    val field = cls.getDeclaredField("sAiHdDeviceSupported")
    field.isAccessible = true
    field.setInt(null, -1)
    true
  }.getOrDefault(false)

  private fun ensureAssetsProbed(): AiHdIconAssetProbeResult =
    cachedAssets ?: AiHdIconAssetProbe.probeAssets().also { cachedAssets = it }

  private fun isFrameworkAvailable(loader: ClassLoader): Boolean = runCatching {
    val cls = Class.forName("miui.content.res.IconCustomizer", false, loader)
    cls.getDeclaredMethod("isAiHdIconSupported")
    cls.getDeclaredMethod("isNeedSuperResolution", Context::class.java, String::class.java)
    true
  }.getOrDefault(false)

  private fun isModIconServiceAvailable(context: Context): Boolean = runCatching {
    val intent = Intent(MOD_ICON_SERVICE_ACTION).setPackage(ThemeIconImportRuntime.PACKAGE_NAME)
    context.packageManager.resolveService(intent, PackageManager.ResolveInfoFlags.of(0)) != null
  }.getOrDefault(false)

  private fun readStatusProp(): Int = runCatching {
    val cls = Class.forName("android.os.SystemProperties")
    val getInt = cls.getMethod("getInt", String::class.java, Int::class.javaPrimitiveType)
    (getInt.invoke(null, AiHdIconEnvironmentSnapshot.STATUS_PROP, 0) as? Int) ?: 0
  }.getOrDefault(0)

  companion object {
    internal fun canUnlock(assets: Boolean, framework: Boolean, cachedServiceAvailable: Boolean?): Boolean {
      val serviceOk = cachedServiceAvailable == true
      return assets && framework && serviceOk
    }

    const val HOOK_ID = "keihome.system.ai_hd_icon.cust_feature.v1"
    const val MOD_ICON_SERVICE_ACTION = "com.miui.icon.IMiuiModIcon"
    const val TAG = "KeiHomeAiHdIcon"
  }
}
