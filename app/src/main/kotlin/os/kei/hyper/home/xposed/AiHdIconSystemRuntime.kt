package os.kei.hyper.home.xposed

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import android.util.Log
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean
import os.kei.hyper.home.data.AiHdIconAssetProbe
import os.kei.hyper.home.data.AiHdIconAssetProbeResult
import os.kei.hyper.home.data.AiHdIconEnvironmentSnapshot
import os.kei.hyper.home.data.AiHdIconPreferences
import os.kei.hyper.home.data.AiHdIconRemoteChoice

/**
 * Unlocks HyperOS `support_ai_hd_icon` inside `system_server`'s `CustFeatureResolveHelper` /
 * `HyperOSCustFeatureResolveServer` strictly fail-closed: only returns `true` when the user
 * opted in AND the device ROM actually ships matching Taiyi `icon_isr` plugin + model (or legacy
 * `/vendor` `libAIHDIcon.so` + model) plus the required HyperOS framework and ThemeManager service.
 *
 * Callers (`IHyperOSCustFeatureResolve$Stub.onTransact`, `HyperOSCustFeatureResolveServer`,
 * `HyperOSCustFeatureResolve.getBoolean`, `IconCustomizer.isAiHdIconSupported`) are deoptimized
 * via [deoptimizeCallers] AFTER `HookGroup.removeUnreplacedOldHooks()` so hot-reloaded hooks
 * cannot be bypassed by ART JIT/AOT inlining or overwritten by an unhooked prior handle.
 */
internal class AiHdIconSystemRuntime(
  private val xposed: XposedInterface,
  private val onUnlockStateChanged: () -> Unit = {},
) {
  internal data class ResolvedHookTarget(
    val targetMethod: Method,
    val callersToDeoptimize: List<Method>,
  )

  @Volatile private var choice = AiHdIconRemoteChoice()
  @Volatile private var cachedAssets: AiHdIconAssetProbeResult? = null
  @Volatile private var cachedAssetsAtMs: Long = 0L
  @Volatile private var cachedNativeSupported: Boolean? = null
  @Volatile private var cachedFrameworkAvailable: Boolean = false
  @Volatile private var cachedServiceAvailable: Boolean? = null
  @Volatile private var cachedCloudBlacklist: List<String> = emptyList()
  @Volatile private var cachedSecretBlacklist: List<String> = emptyList()
  @Volatile private var cachedExclusionsProbed: Boolean = false
  @Volatile private var cachedExclusionsAtMs: Long = 0L
  @Volatile private var started: Boolean = false
  @Volatile private var pendingDeoptTarget: ResolvedHookTarget? = null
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
    val resolved = resolveHookTarget(loader)
    pendingDeoptTarget = resolved
    return installOrReplaceIconHook(
      xposed = xposed,
      previous = findMatchingIconHook(oldHooks, HOOK_ID, resolved.targetMethod),
      id = HOOK_ID,
      executable = resolved.targetMethod,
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

  /**
   * Deoptimizes ART callers AFTER `HookGroup.removeUnreplacedOldHooks()` so unhooked legacy
   * handles (such as upgrading from 1.24.0's `HyperOSCustFeatureResolveServer` hook to
   * `CustFeatureResolveHelper`) cannot overwrite the deoptimized entry point.
   */
  fun deoptimizeCallers() {
    val resolved = pendingDeoptTarget ?: return
    pendingDeoptTarget = null
    val failedCallers = resolved.callersToDeoptimize.filterNot { caller ->
      runCatching { xposed.deoptimize(caller) }.getOrDefault(false)
    }
    val deoptimized = resolved.callersToDeoptimize.size - failedCallers.size
    xposed.log(
      if (failedCallers.isEmpty()) Log.INFO else Log.WARN,
      TAG,
      "AI HD icon feature hook ready: target=${resolved.targetMethod.declaringClass.simpleName}." +
        "${resolved.targetMethod.name} deoptimized=$deoptimized/${resolved.callersToDeoptimize.size}" +
        if (failedCallers.isNotEmpty()) {
          " failed=${failedCallers.joinToString { "${it.declaringClass.simpleName}.${it.name}" }}"
        } else {
          ""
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
      refresh(source, notifyChange = false)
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
    pendingDeoptTarget = null
    cachedAssets = null
    cachedAssetsAtMs = 0L
    cachedNativeSupported = null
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

  /**
   * Synchronously applies an authenticated unlock state transition from `OP_RESET_FEATURE_CACHE`
   * so immediate status probes and `.aiicon` recycling do not race with async `RemotePreferences`
   * binder pushes.
   */
  fun applyRequestedUnlock(enabled: Boolean): Boolean {
    val changed = synchronized(this) {
      if (!started) return false
      val updated = AiHdIconRemoteChoice(unlockSystemFeature = enabled)
      if (choice == updated) return false
      choice = updated
      loggedUnlock.set(false)
      loggedMissingAssets.set(false)
      true
    }
    if (changed) resetIconCustomizerCache()
    return changed
  }

  private fun refresh(source: SharedPreferences, notifyChange: Boolean = true) {
    val changed = synchronized(this) {
      if (!started || preferences !== source) return
      val updated = runCatching { AiHdIconPreferences.readSnapshot(source) }
        .getOrDefault(AiHdIconRemoteChoice())
      if (choice == updated) return
      choice = updated
      loggedUnlock.set(false)
      loggedMissingAssets.set(false)
      true
    }
    if (changed) {
      resetIconCustomizerCache()
      if (notifyChange) onUnlockStateChanged()
    }
  }

  /**
   * Pure read-only probe of ThemeManager's `IMiuiModIcon` service declaration (including Direct
   * Boot unaware components). Never performs process-kill side effects.
   */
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

  /** Probes once when uncached or previously false (e.g. before user unlock). */
  fun ensureServiceAvailabilityProbed(context: Context): Boolean {
    if (cachedServiceAvailable == true) return true
    return probeServiceAvailability(context)
  }

  fun probeEnvironment(context: Context): AiHdIconEnvironmentSnapshot {
    val identity = Binder.clearCallingIdentity()
    try {
      val assets = AiHdIconAssetProbe.probeAssets().also {
        cachedAssets = it
        cachedAssetsAtMs = SystemClock.elapsedRealtime()
      }
      val frameworkOk = isFrameworkAvailable(context.classLoader).also { cachedFrameworkAvailable = it }
      val serviceOk = probeServiceAvailability(context)
      // Exercise the actual IHyperOSCustFeatureResolve$Stub.onTransact Binder path first so
      // effectiveSupported reflects what cross-process ThemeManager/.aiicon clients observe.
      val resolvedFeature = queryFeatureViaBinderStub() ?: queryFeatureDirect()
      val nativeValue = cachedNativeSupported ?: resolvedFeature
      val statusProp = readStatusProp()
      val unlockRequested = choice.unlockSystemFeature
      val effective = resolvedFeature &&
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
    } finally {
      Binder.restoreCallingIdentity(identity)
    }
  }

  fun resetIconCustomizerCache(): Boolean = runCatching {
    val cls = Class.forName("miui.content.res.IconCustomizer")
    val field = cls.getDeclaredField("sAiHdDeviceSupported")
    field.isAccessible = true
    field.setInt(null, -1)
    true
  }.getOrDefault(false)

  private fun queryFeatureViaBinderStub(): Boolean? = runCatching {
    val binder = Class.forName("android.os.ServiceManager")
      .getMethod("getService", String::class.java)
      .invoke(null, CUST_FEATURE_SERVICE_NAME) as? IBinder
      ?: error("HyperOSCustFeatureResolve binder unavailable")
    val stubClass = Class.forName(CUST_FEATURE_STUB_CLASS)
    val txCode = stubClass.getDeclaredField("TRANSACTION_getCustResolveBooleanFeature")
      .apply { isAccessible = true }
      .getInt(null)
    val descriptor = runCatching { binder.interfaceDescriptor }.getOrNull()
      ?.takeIf { it.isNotBlank() } ?: CUST_FEATURE_INTERFACE_DESCRIPTOR
    val data = Parcel.obtain()
    val reply = Parcel.obtain()
    try {
      data.writeInterfaceToken(descriptor)
      data.writeString(AiHdIconEnvironmentSnapshot.FEATURE_NAME)
      data.writeBoolean(false)
      check(binder.transact(txCode, data, reply, 0)) { "Binder transact($txCode) returned false" }
      reply.readException()
      reply.readBoolean()
    } finally {
      reply.recycle()
      data.recycle()
    }
  }.onFailure { failure ->
    xposed.log(
      Log.WARN,
      TAG,
      "Binder stub probe for support_ai_hd_icon fell back to direct call: " +
        "${failure.javaClass.simpleName}: ${failure.message}",
    )
  }.getOrNull()

  private fun queryFeatureDirect(): Boolean = runCatching {
    val cls = Class.forName(CUST_FEATURE_RESOLVE_CLASS)
    val getBoolean = cls.getDeclaredMethod("getBoolean", String::class.java, Boolean::class.javaPrimitiveType)
    (getBoolean.invoke(null, AiHdIconEnvironmentSnapshot.FEATURE_NAME, false) as? Boolean) == true
  }.getOrDefault(false)

  private fun ensureAssetsProbed(): AiHdIconAssetProbeResult {
    val cached = cachedAssets
    if (cached != null) {
      if (cached.hasAnyRuntimeAsset) return cached
      val ageMs = SystemClock.elapsedRealtime() - cachedAssetsAtMs
      if (ageMs in 0L..NEGATIVE_ASSET_CACHE_TTL_MS) return cached
    }
    return AiHdIconAssetProbe.probeAssets().also {
      cachedAssets = it
      cachedAssetsAtMs = SystemClock.elapsedRealtime()
    }
  }

  private fun isFrameworkAvailable(loader: ClassLoader): Boolean = runCatching {
    val cls = Class.forName("miui.content.res.IconCustomizer", false, loader)
    cls.getDeclaredMethod("isAiHdIconSupported")
    cls.getDeclaredMethod("isNeedSuperResolution", Context::class.java, String::class.java)
    true
  }.getOrDefault(false)

  private fun isModIconServiceAvailable(context: Context): Boolean = runCatching {
    val intent = Intent(MOD_ICON_SERVICE_ACTION).setPackage(ThemeIconImportRuntime.PACKAGE_NAME)
    context.packageManager.resolveService(
      intent,
      PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DIRECT_BOOT_UNAWARE.toLong()),
    ) != null
  }.getOrDefault(false)

  private fun readStatusProp(): Int = runCatching {
    val cls = Class.forName("android.os.SystemProperties")
    val getInt = cls.getMethod("getInt", String::class.java, Int::class.javaPrimitiveType)
    (getInt.invoke(null, AiHdIconEnvironmentSnapshot.STATUS_PROP, 0) as? Int) ?: 0
  }.getOrDefault(0)

  companion object {
    internal fun resolveHookTarget(loader: ClassLoader): ResolvedHookTarget {
      val serverClass = Class.forName(CUST_FEATURE_SERVER_CLASS, false, loader)
      val serverMethod = serverClass.getDeclaredMethod(
        "getCustResolveBooleanFeature",
        String::class.java,
        Boolean::class.javaPrimitiveType,
      )
      require(serverMethod.returnType == Boolean::class.javaPrimitiveType)

      // Prefer hooking CustFeatureResolveHelper.getCustResolveBooleanFeature (56 DEX code units,
      // outside ART JIT inline budget) when HyperOSCustFeatureResolveServer directly owns it;
      // otherwise fall back to HyperOSCustFeatureResolveServer.getCustResolveBooleanFeature.
      val helperMethod = runCatching {
        val helperClass = Class.forName(CUST_FEATURE_HELPER_CLASS, false, loader)
        if (serverClass.declaredFields.none { it.type == helperClass }) return@runCatching null
        helperClass.getDeclaredMethod(
          "getCustResolveBooleanFeature",
          String::class.java,
          Boolean::class.javaPrimitiveType,
        ).takeIf { it.returnType == Boolean::class.javaPrimitiveType }
      }.getOrNull()

      val targetMethod = helperMethod ?: serverMethod
      val callers = LinkedHashSet<Method>()
      if (helperMethod != null) callers += serverMethod
      runCatching {
        Class.forName(CUST_FEATURE_STUB_CLASS, false, loader).getDeclaredMethod(
          "onTransact",
          Int::class.javaPrimitiveType,
          Parcel::class.java,
          Parcel::class.java,
          Int::class.javaPrimitiveType,
        )
      }.getOrNull()?.let(callers::add)
      runCatching {
        Class.forName(CUST_FEATURE_RESOLVE_CLASS, false, loader).getDeclaredMethod(
          "getBoolean",
          String::class.java,
          Boolean::class.javaPrimitiveType,
        )
      }.getOrNull()?.let(callers::add)
      runCatching {
        Class.forName("miui.content.res.IconCustomizer", false, loader)
          .getDeclaredMethod("isAiHdIconSupported")
      }.getOrNull()?.let(callers::add)

      return ResolvedHookTarget(
        targetMethod = targetMethod,
        callersToDeoptimize = callers.toList(),
      )
    }

    internal fun canUnlock(assets: Boolean, framework: Boolean, cachedServiceAvailable: Boolean?): Boolean {
      val serviceOk = cachedServiceAvailable == true
      return assets && framework && serviceOk
    }

    const val HOOK_ID = "keihome.system.ai_hd_icon.cust_feature.v1"
    const val MOD_ICON_SERVICE_ACTION = "com.miui.icon.IMiuiModIcon"
    const val TAG = "KeiHomeAiHdIcon"
    private const val NEGATIVE_ASSET_CACHE_TTL_MS = 30_000L
    private const val CUST_FEATURE_SERVICE_NAME = "HyperOSCustFeatureResolve"
    private const val CUST_FEATURE_INTERFACE_DESCRIPTOR = "miui.os.IHyperOSCustFeatureResolve"
    private const val CUST_FEATURE_RESOLVE_CLASS = "miui.os.HyperOSCustFeatureResolve"
    private const val CUST_FEATURE_STUB_CLASS = "miui.os.IHyperOSCustFeatureResolve\$Stub"
    private const val CUST_FEATURE_SERVER_CLASS = "com.miui.server.HyperOSCustFeatureResolveServer"
    private const val CUST_FEATURE_HELPER_CLASS = "com.miui.server.custfeatureresolve.CustFeatureResolveHelper"
  }
}
