package os.kei.hyper.home.xposed

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.IInterface
import android.os.Looper
import android.os.Parcel
import android.os.Process
import android.util.Log
import android.util.Pair
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.status.IconPackImportProtocol

internal data class PadDetailForwardRequest(val localId: String, val autoApplyToken: String?)

internal sealed interface PadDetailForwardDecision {
  data object Ignore : PadDetailForwardDecision
  data class Cancel(val reason: String) : PadDetailForwardDecision
  data class Forward(val request: PadDetailForwardRequest) : PadDetailForwardDecision
}

internal data class PadDetailIncoming(
  val callerPackage: String?,
  val launchedFromUid: Int,
  val expectedAppUid: Int?,
  val savedInstanceStatePresent: Boolean,
  val action: String?,
  val type: String?,
  val hasClipData: Boolean,
  val hasSelector: Boolean,
  val categories: Set<String>?,
  val scheme: String?,
  val authority: String?,
  val path: String?,
  val query: String?,
  val userInfo: String?,
  val port: Int,
  val fragment: String?,
  val encodedFragment: String?,
  val extrasReadable: Boolean,
  val extraKeys: Set<String>,
  val resourceCode: String?,
  val resGroup: Int?,
  val resIndex: Int?,
  val hasBuyEventExtra: Boolean,
  val hasAutoApplyTokenExtra: Boolean,
  val autoApplyToken: String?,
)

private fun isKeiHomeCaller(callerPackage: String?, uid: Int, expectedUid: Int?): Boolean =
  expectedUid != null && callerPackage == BuildConfig.APPLICATION_ID && uid == expectedUid

internal fun evaluatePadDetailForward(incoming: PadDetailIncoming): PadDetailForwardDecision =
  evaluateThemeDetail(incoming, allowRecreation = false)

private fun evaluateThemeDetail(incoming: PadDetailIncoming, allowRecreation: Boolean): PadDetailForwardDecision = with(incoming) {
  if (!isKeiHomeCaller(callerPackage, launchedFromUid, expectedAppUid)) {
    return PadDetailForwardDecision.Ignore
  }
  val isBridgeUri = scheme == IconPackImportProtocol.DETAIL_SCHEME &&
    authority == IconPackImportProtocol.DETAIL_AUTHORITY
  if (!extrasReadable) {
    return if (isBridgeUri) PadDetailForwardDecision.Cancel("unreadable extras") else PadDetailForwardDecision.Ignore
  }
  if (hasBuyEventExtra || resourceCode != IconPackImportProtocol.RESOURCE_CODE_ICONS) {
    return PadDetailForwardDecision.Ignore
  }
  if (!allowRecreation && savedInstanceStatePresent) return PadDetailForwardDecision.Cancel("recreated")
  val allowed = setOf(
    IconPackImportProtocol.EXTRA_RESOURCE_CODE,
    IconPackImportProtocol.EXTRA_RES_GROUP,
    IconPackImportProtocol.EXTRA_RES_INDEX,
    IconPackImportProtocol.AUTO_APPLY_TOKEN_EXTRA,
  )
  if (extraKeys.any { it !in allowed }) return PadDetailForwardDecision.Cancel("unexpected extras")
  if (resGroup != -1 || resIndex != -1) return PadDetailForwardDecision.Cancel("invalid index sentinel")
  if (hasAutoApplyTokenExtra && autoApplyToken == null) return PadDetailForwardDecision.Cancel("null auto-apply token")
  if (action != "android.intent.action.VIEW" || type != null || hasClipData || hasSelector ||
    (!categories.isNullOrEmpty() && categories != setOf("android.intent.category.DEFAULT"))) {
    return PadDetailForwardDecision.Cancel("invalid intent")
  }
  val localId = fragment
  if (!isBridgeUri || !path.isNullOrEmpty() || query != null || userInfo != null || port != -1 ||
    localId == null || localId != encodedFragment) {
    return PadDetailForwardDecision.Cancel("invalid URI")
  }
  if (localId.length !in 1..128 || localId.isBlank() || localId.any { it.isISOControl() || it.isWhitespace() }) {
    return PadDetailForwardDecision.Cancel("invalid localId")
  }
  if (autoApplyToken != null &&
    (!IconPackImportProtocol.isValidAutoApplyToken(autoApplyToken) ||
      !IconPackImportProtocol.isValidAutoApplyLocalId(localId))) {
    return PadDetailForwardDecision.Cancel("invalid auto-apply token or localId")
  }
  PadDetailForwardDecision.Forward(PadDetailForwardRequest(localId, autoApplyToken))
}

@Suppress("DEPRECATION")
private fun readDetailIncoming(activity: Activity, savedInstanceStatePresent: Boolean): PadDetailIncoming {
  val caller = activity.launchedFromPackage
  val uid = activity.launchedFromUid
  val expectedUid = runCatching { activity.packageManager.getPackageUid(BuildConfig.APPLICATION_ID, 0) }.getOrNull()
  val intent = activity.intent
  val uri = intent.data
  var resourceCode: String? = null
  var resGroup: Int? = null
  var resIndex: Int? = null
  var buyEvent = false
  var keys = emptySet<String>()
  var hasToken = false
  var token: String? = null
  val readable = try {
    val extras = intent.extras
    if (extras != null) {
      keys = extras.keySet().orEmpty()
      buyEvent = extras.containsKey("REQUEST_BUY_EVENT")
      resourceCode = extras.getString(IconPackImportProtocol.EXTRA_RESOURCE_CODE)
      resGroup = extras.get(IconPackImportProtocol.EXTRA_RES_GROUP) as? Int
      resIndex = extras.get(IconPackImportProtocol.EXTRA_RES_INDEX) as? Int
      hasToken = extras.containsKey(IconPackImportProtocol.AUTO_APPLY_TOKEN_EXTRA)
      token = extras.getString(IconPackImportProtocol.AUTO_APPLY_TOKEN_EXTRA)
    }
    true
  } catch (_: RuntimeException) {
    false
  }
  return PadDetailIncoming(
    caller, uid, expectedUid, savedInstanceStatePresent, intent.action, intent.type,
    intent.clipData != null, intent.selector != null, intent.categories,
    uri?.scheme, uri?.authority, uri?.path, uri?.query, uri?.userInfo, uri?.port ?: -1,
    uri?.fragment, uri?.encodedFragment, readable, keys, resourceCode, resGroup, resIndex,
    buyEvent, hasToken, token,
  )
}

internal fun globalDetailRequest(incoming: PadDetailIncoming): PadDetailForwardRequest? =
  (evaluateThemeDetail(incoming, allowRecreation = true) as? PadDetailForwardDecision.Forward)?.request

internal class GlobalDetailLaunches(
  private val cancelActivity: (Activity) -> Unit = {
    it.setResult(Activity.RESULT_CANCELED)
    it.finish()
  },
) {
  private val started = WeakHashMap<Activity, Boolean>()
  private val dispatchedTokens = LinkedHashSet<String>()

  @Synchronized fun ready(activity: Activity, request: PadDetailForwardRequest, loadedId: String?): Boolean {
    if (loadedId != request.localId) {
      cancelActivity(activity)
      return false
    }
    val token = request.autoApplyToken ?: return false
    if (token in dispatchedTokens || started.put(activity, true) != null) return false
    if (dispatchedTokens.size >= 32) {
      dispatchedTokens.remove(dispatchedTokens.first())
    }
    dispatchedTokens += token
    return true
  }
}

/** Private transport to the installed native PC importer; all actual import work stays in Themes. */
internal class ThemeIconImportRuntime(
  private val xposed: XposedInterface,
  val classLoader: ClassLoader,
  private val profile: ThemeImportProfile,
) : ReloadableRuntime {
  override val exportedHostLoader: ClassLoader
    get() = classLoader
  private val gate = ThemeIconImportGate()
  private val approvalWarningLogged = AtomicBoolean()
  private val generation = System.identityHashCode(this).toString(16)
  private val contract: ThemeImportProfile.HostContract = profile.verifyContract(classLoader)
  private val grants = ConvertedIconGrants(contract) { stage, nanos ->
    xposed.log(Log.INFO, TAG,
      "Converted $stage hash generation=$generation tid=${Process.myTid()} elapsedMs=${nanos / 1_000_000}")
  }
  private val initializationScheduled = AtomicBoolean()
  private val initLock = Any()
  private var initializationCancelled = false
  @Volatile private var initializationThread: Thread? = null
  @Volatile private var grantsReady = false
  @Volatile private var convertedGuard: ThemeConvertedGuard? = null
  @Volatile private var appearanceVariants: ThemeAppearanceVariants? = null
  @Volatile private var automaticApply: NativeIconAutoApply? = null
  private val mainHandler = Handler(Looper.getMainLooper())
  private val pendingAutoApplyPosts = mutableListOf<Runnable>()

  private fun appearance(context: Context): ThemeAppearanceVariants =
    appearanceVariants ?: synchronized(this) {
      appearanceVariants ?: ThemeAppearanceVariants(context).also { store ->
        appearanceVariants = store
        grants.appearanceSiblings = store::siblings
        convertedGuard?.appearanceSiblings = store::siblings
      }
    }

  fun install(oldHooks: List<XposedInterface.HookHandle> = emptyList()) {
    // Establish rollback ownership before any fallible host lookup so failed API 102 reloads
    // never leave retired hooks installed alongside the replacement diagnostic bridge.
    val hooks = HookGroup(xposed, oldHooks)
    try {
      val attach = Application::class.java.getDeclaredMethod("attach", Context::class.java)
      val global = contract.family == ThemeImportFamily.GLOBAL
      val service = Class.forName(ThemeImportProfile.bridgeServiceClassName(contract.family), false, classLoader)
      val adapter = if (global) GlobalThemePcAdapter(contract) else null
      val method = service.getDeclaredMethod("onBind", Intent::class.java)
      require(method.returnType == IBinder::class.java) { "Unexpected Themes onBind contract" }
      val rights = profile["rights"]
      val drmResults = requireNotNull(rights.returnType.enumConstants)
      val success = drmResults.single { (it as Enum<*>).name == "DRM_SUCCESS" }
      val downloadRights = profile["downloadRights"]
      val downloadResponse = contract.downloadResponseConstructor
      val apply = contract.applyMethod
      val detailReady = profile["detailReady"]
      val automatic = NativeIconAutoApply(contract).also { automaticApply = it }
      val validate = profile["validate"]
      // Resolve the complete installed-DEX contract before changing hooks. Registration stays unavailable
      // until every approval callback is installed in this generation.
      hooks.installOrReplace(ATTACH_HOOK_ID, attach, XposedInterface.Hooker { chain ->
        if (!gate.enter()) return@Hooker chain.proceed()
        try {
          val result = chain.proceed()
          try {
            // ApplicationInfo belongs to the actual attached instance, not a guessed Themes
            // application class or a heap-enumerated object. Run after native onCreate returns.
            initialize(requireNotNull(chain.thisObject) as Application, afterAttach = true)
          } catch (failure: Exception) {
            warnApproval(failure)
          }
          result
        } finally { gate.leave() }
      })
      val hooker = XposedInterface.Hooker { chain ->
        val isPrivate = (chain.getArg(0) as? Intent)?.action == PRIVATE_ACTION
        // Old callbacks can arrive during replacement. Once retired, non-private binds still
        // proceed natively while our private bridge action returns null so callers rebind.
        if (!gate.enter()) return@Hooker if (isPrivate) null else chain.proceed()
        try {
          if (!isPrivate) {
            chain.proceed()
          } else {
            try {
              val host = requireNotNull(chain.thisObject)
              val context = (host as Context).applicationContext
              (context as? Application)?.let { initialize(it) }
              guardedBinder(adapter ?: resolveNativePcBinder(host), context)
            } catch (failure: Exception) {
              xposed.log(Log.WARN, TAG, "Could not resolve the Themes import Binder", failure)
              ThemeBridgeDispatcher.createDiagnosticBinder(
                gate,
                "Native PC Binder unavailable: ${ThemeBridgeDispatcher.formatFailure(failure, "BinderError")}",
              )
            }
          }
        } finally { gate.leave() }
      }
      // Run outermost for our private Binder action so conflicting Themes modules hooking onBind
      // at default/legacy priority cannot short-circuit or overwrite PRIVATE_ACTION to null.
      // Every non-private intent transparently proceeds through chain.proceed().
      hooks.installOrReplace(HOOK_ID, method, hooker, priority = XposedInterface.PRIORITY_HIGHEST)
      hooks.installOrReplace(RIGHTS_HOOK_ID, rights, XposedInterface.Hooker { chain ->
        if (!gate.enter()) return@Hooker chain.proceed()
        try {
          if (approved {
              val hostContext = requireNotNull(chain.getArg(0))
              val supplied = requireNotNull(chain.getArg(if (global) 2 else 3))
              convertedGuard?.approve(supplied, hostContext) ?: grants.eligible(hostContext, supplied)
            }) success
          else chain.proceed()
        } finally { gate.leave() }
      })
      hooks.installOrReplace(DOWNLOAD_RIGHTS_HOOK_ID, downloadRights, XposedInterface.Hooker { chain ->
        if (!gate.enter()) return@Hooker chain.proceed()
        try {
          ThemeConvertedApproval.dispatch(
            approval = {
              if (approved {
                  val supplied = requireNotNull(chain.getArg(0))
                  convertedGuard?.approve(supplied, null) ?: grants.eligible(null, supplied)
                }) {
                xposed.log(Log.INFO, TAG,
                  "Converted preapproved standard rights generation=$generation pid=${Process.myPid()}")
                downloadResponse.newInstance(ThemeConvertedGuard.RIGHTS_SUCCESS)
              } else null
            },
            original = { chain.proceed() },
            failed = ::warnApproval,
          )
        } finally { gate.leave() }
      })
      hooks.installOrReplace(APPLY_HOOK_ID, apply, XposedInterface.Hooker { chain ->
        if (!gate.enter()) return@Hooker chain.proceed()
        try {
          val rewritten = try {
            val code = if (global) chain.getArg(1)?.let { contract.resourceCodeMethod.invoke(it) } else chain.getArg(1)
            if (code == "icons" && approvedScope {
                val supplied = requireNotNull(chain.getArg(2))
                convertedGuard?.iconsOnly(supplied) == true || grants.iconsOnly(supplied)
              }) {
              chain.args.toTypedArray().also { args ->
                if (global) args[3] = contract.iconsOnlyInfo(args[3])
                else args[8] = false // withRelateResource; native icons otherwise also relates wallpaper.
              }
            } else null
          } catch (failure: Exception) {
            warnApproval(failure)
            null
          }
          if (rewritten != null) chain.proceed(rewritten) else chain.proceed()
        } finally { gate.leave() }
      })
      hooks.installOrReplace(VALIDATE_HOOK_ID, validate, XposedInterface.Hooker { chain ->
        if (!gate.enter()) return@Hooker chain.proceed()
        try {
          if (approved {
              convertedGuard?.validates(requireNotNull(chain.thisObject), chain.getArg(1) as String)
                ?: grants.validates(requireNotNull(chain.thisObject), chain.getArg(1) as String,
                  chain.getArg(0) as Context)
            }) Pair(true, success)
          else chain.proceed()
        } finally { gate.leave() }
      })
      val launches = if (global) GlobalDetailLaunches() else null
      if (global) {
        hooks.installOrReplace("keihome.theme.global.keep_icons.v1", profile["detailKeepCode"], XposedInterface.Hooker { chain ->
          if (chain.getArg(0) != "theme" || !gate.enter()) return@Hooker chain.proceed()
          try {
            val activity = chain.thisObject as Activity
            val ctx = contract.detailResContextField!!.get(activity)
            if (ctx != null && contract.resourceCodeMethod.invoke(ctx) == "icons" &&
              globalDetailRequest(readDetailIncoming(activity, false)) != null) null else chain.proceed()
          } finally { gate.leave() }
        })
        hooks.installOrReplace("keihome.theme.global.lookup.v1", profile["detailLocalLookup"], XposedInterface.Hooker { chain ->
          if (!gate.enter()) return@Hooker chain.proceed()
          try {
            val result = chain.proceed()
            val activity = contract.fragmentHostField!!.get(chain.thisObject) as? Activity ?: return@Hooker result
            if (!profile["detailKeepCode"].declaringClass.isInstance(activity)) return@Hooker result
            val request = globalDetailRequest(readDetailIncoming(activity, false)) ?: return@Hooker result
            val loadedId = result?.let { contract.localIdMethod.invoke(it) as? String }
            if (loadedId != request.localId) {
              // Reject missing or mismatched local icons before u.V1/W1 renders a blank Resource.
              activity.setResult(Activity.RESULT_CANCELED)
              null
            } else result
          } finally { gate.leave() }
        })
        hooks.installOrReplace("keihome.theme.global.task.v1", profile["applyTaskOnPreExecute"], XposedInterface.Hooker { chain ->
          if (!gate.enter()) return@Hooker chain.proceed()
          try {
            val result = chain.proceed()
            @Suppress("DEPRECATION")
            val cancelled = (chain.thisObject as? android.os.AsyncTask<*, *, *>)?.isCancelled == true
            if (!cancelled) automatic.onTaskStarted()
            result
          } finally { gate.leave() }
        })
      }
      hooks.installOrReplace(AUTO_APPLY_HOOK_ID, detailReady, XposedInterface.Hooker { chain ->
        if (!gate.enter()) return@Hooker chain.proceed()
        try {
          val result = chain.proceed()
          val activity: Activity
          val readyResource: Any
          val code: String
          if (launches != null) {
            activity = contract.fragmentHostField!!.get(chain.thisObject) as? Activity ?: return@Hooker result
            if (!profile["detailKeepCode"].declaringClass.isInstance(activity)) return@Hooker result
            val request = globalDetailRequest(readDetailIncoming(activity, false)) ?: return@Hooker result
            val resource = contract.fragmentResourceField!!.get(chain.thisObject)
            val id = resource?.let { contract.localIdMethod.invoke(it) as? String }
            if (!launches.ready(activity, request, id)) return@Hooker result
            readyResource = requireNotNull(resource)
            code = "icons"
          } else {
            if (chain.getArg(2) != true) return@Hooker result
            activity = chain.thisObject as Activity
            readyResource = requireNotNull(chain.getArg(0))
            code = chain.getArg(1) as String
          }
          // The local resource arrives during onCreate. Let the native activity reach
          // STARTED before applying, so lifecycle observers receive every status.
          val activityRef = WeakReference(activity)
          val resourceRef = WeakReference(readyResource)
          lateinit var postTask: Runnable
          postTask = Runnable {
            synchronized(pendingAutoApplyPosts) { pendingAutoApplyPosts.remove(postTask) }
            if (gate.enter()) try {
              val targetActivity = activityRef.get() ?: return@Runnable
              val targetResource = resourceRef.get() ?: return@Runnable
              try { automatic.resourceReady(targetActivity, targetResource, code) }
              catch (failure: Exception) {
                xposed.log(Log.WARN, TAG, "Automatic icons apply unavailable; native detail remains available", failure)
              }
            } finally { gate.leave() }
          }
          synchronized(pendingAutoApplyPosts) { pendingAutoApplyPosts += postTask }
          if (!mainHandler.post(postTask)) {
            synchronized(pendingAutoApplyPosts) { pendingAutoApplyPosts.remove(postTask) }
          }
          result
        } finally { gate.leave() }
      })
      if (!global) installPadDetailBridge(hooks)
      hooks.removeUnreplacedOldHooks { xposed.log(Log.WARN, TAG, "Could not remove old Themes hook", it) }
    } catch (failure: Throwable) {
      hooks.rollback { xposed.log(Log.WARN, TAG, "Could not roll back Themes hook", it) }
      throw failure
    }
    grantsReady = true
    // API 102 does not replay attach on reload. This is the framework's live application,
    // and only its host Context crosses into our new generation.
    try {
      val application = Class.forName("android.app.ActivityThread").getDeclaredMethod("currentApplication")
        .invoke(null) as? Application
      application?.let { initialize(it) }
    } catch (failure: Exception) {
      warnApproval(failure)
    }
    xposed.log(Log.INFO, TAG, "Installed private Themes import and converted-icon approval hooks")
  }

  private fun installPadDetailBridge(hooks: HookGroup) {
    try {
      val cls = Class.forName(PAD_SPLIT_CLASS, false, classLoader)
      val padOnCreate = resolvePadSplitOnCreate(cls, classLoader)
      hooks.installOrReplace(PAD_SPLIT_HOOK_ID, padOnCreate, XposedInterface.Hooker { chain ->
        if (!gate.enter()) {
          val result = chain.proceed()
          val activity = chain.thisObject as Activity
          if (!activity.isFinishing && !activity.isDestroyed &&
            evaluatePadDetailForward(readDetailIncoming(activity, savedInstanceStatePresent = true)) !is
              PadDetailForwardDecision.Ignore
          ) {
            activity.setResult(Activity.RESULT_CANCELED)
            activity.finish()
          }
          return@Hooker result
        }
        try {
          val result = chain.proceed()
          handlePadSplitOnCreate(chain.thisObject as Activity, chain.getArg(0) != null)
          result
        } finally { gate.leave() }
      })
    } catch (_: ClassNotFoundException) {
      return
    } catch (failure: LinkageError) {
      xposed.log(Log.WARN, TAG, "Could not link Pad Themes detail bridge", failure)
    } catch (failure: Exception) {
      xposed.log(Log.WARN, TAG, "Could not install Pad Themes detail bridge", failure)
    }
  }

  private fun handlePadSplitOnCreate(activity: Activity, savedInstanceStatePresent: Boolean) {
    if (activity.isFinishing || activity.isDestroyed) return
    val incoming = readDetailIncoming(activity, savedInstanceStatePresent)
    when (val decision = evaluatePadDetailForward(incoming)) {
      PadDetailForwardDecision.Ignore -> return
      is PadDetailForwardDecision.Cancel -> {
        xposed.log(Log.WARN, TAG, "Cancelled Pad Themes detail: ${decision.reason}")
        activity.setResult(Activity.RESULT_CANCELED)
        activity.finish()
      }
      is PadDetailForwardDecision.Forward -> {
        val req = decision.request
        try {
          val forward = IconPackImportProtocol.buildNativeDetailIntent(DETAIL_CLASS, req.localId, req.autoApplyToken)
            .addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT)
          activity.startActivity(forward)
        } catch (failure: RuntimeException) {
          xposed.log(Log.WARN, TAG, "Could not forward Pad Themes detail", failure)
          activity.setResult(Activity.RESULT_CANCELED)
        } finally {
          activity.finish()
        }
      }
    }
  }

  private fun initialize(application: Application, afterAttach: Boolean = false) {
    if (!grantsReady) return
    val info = application.applicationInfo
    if (info.packageName != PACKAGE_NAME || info.uid != Process.myUid()) return
    val store = appearance(application)
    // Bind the copies before publishing the guard: a validation may read it at once.
    val guard = convertedGuard ?: ThemeConvertedGuard(application, contract)
      .also { it.appearanceSiblings = store::siblings; convertedGuard = it }
    guard.appearanceSiblings = store::siblings
    if (initializationThread?.isAlive == true) return
    if (!initializationScheduled.compareAndSet(false, true)) return
    if (!gate.enter()) { initializationScheduled.set(false); return }
    val start = Runnable {
      try {
        val worker = synchronized(initLock) {
          if (initializationCancelled) {
            initializationScheduled.set(false)
            gate.leave()
            return@Runnable
          }
          Thread({
            try { grants.initialize(application) }
            catch (_: InterruptedException) {
              initializationScheduled.set(false)
              Thread.currentThread().interrupt()
            }
            catch (failure: Exception) {
              initializationScheduled.set(false)
              warnApproval(failure)
            } finally { gate.leave() }
          }, "KeiHomeConvertedGrants").apply {
            isDaemon = true
            contextClassLoader = ClassLoader.getSystemClassLoader()
          }.also { initializationThread = it }
        }
        worker.start()
      }
      catch (failure: Throwable) {
        initializationScheduled.set(false)
        gate.leave()
        warnApproval(failure)
      }
    }
    if (afterAttach) {
      // Admission includes the queued callback, so retirement cannot leave an old closure
      // on the main Looper or start an old-generation worker after a successful state save.
      val posted = try { Handler(Looper.getMainLooper()).post(start) }
        catch (failure: Exception) { warnApproval(failure); false }
      if (!posted) {
        initializationScheduled.set(false)
        gate.leave()
      }
    } else start.run()
  }

  private fun approved(check: () -> Boolean): Boolean = try {
      (convertedGuard != null || grantsReady) && Looper.myLooper() != Looper.getMainLooper() && check()
    }
    catch (failure: Exception) {
      warnApproval(failure)
      false
    }

  private fun warnApproval(failure: Throwable) {
    if (failure is InterruptedException) Thread.currentThread().interrupt()
    if (approvalWarningLogged.compareAndSet(false, true)) {
      xposed.log(Log.WARN, TAG, "Converted approval unavailable; retaining native rights behavior", failure)
    }
  }

  private fun approvedScope(check: () -> Boolean): Boolean = try { (convertedGuard != null || grantsReady) && check() }
    catch (failure: Exception) { warnApproval(failure); false }

  /** Never wait on an import from a lifecycle callback. Refuse reload until active calls finish. */
  override fun retire(saveState: () -> Unit): Boolean {
    val retired = gate.retire(
      workersStopped = {
        cancelPendingAutoApplyPosts()
        awaitInitializationStopped() && (automaticApply?.detachAll() != false)
      },
      onAdmissionClosed = {
        synchronized(initLock) {
          initializationCancelled = true
          initializationThread?.interrupt()
        }
        bridgeDispatcher.interruptActiveLongTransactions()
        cancelPendingAutoApplyPosts()
      },
    ) {
      saveState()
      grants.retire()
      grantsReady = false
      convertedGuard = null
      appearanceVariants = null
      automaticApply = null
    }
    if (!retired) {
      synchronized(initLock) { initializationCancelled = false }
    }
    return retired
  }

  private fun cancelPendingAutoApplyPosts() {
    val pending = synchronized(pendingAutoApplyPosts) {
      pendingAutoApplyPosts.toList().also { pendingAutoApplyPosts.clear() }
    }
    for (task in pending) {
      mainHandler.removeCallbacks(task)
    }
  }

  private fun awaitInitializationStopped(timeoutMillis: Long = 300L): Boolean {
    val worker = initializationThread ?: return true
    if (worker === Thread.currentThread()) return false
    if (!worker.isAlive) {
      initializationThread = null
      return true
    }
    return try {
      worker.join(timeoutMillis)
      if (!worker.isAlive) {
        initializationThread = null
        true
      } else false
    } catch (_: InterruptedException) {
      Thread.currentThread().interrupt()
      false
    }
  }

  override fun retirementStatus(): String = gate.retirementStatus()

  private val bridgeDispatcher = ThemeBridgeDispatcher(
    gate = gate,
    isGrantsReady = { grantsReady },
    registerConverted = { ctx, path, localId, proof -> grants.register(ctx, path, localId, proof) },
    registeredContent = { ctx, localId, primary -> grants.registeredContent(ctx, localId, primary) },
    authorizeAutoApply = { ctx, token, local -> NativeIconAutoApply.authorize(ctx, token, local) },
    appearance = ::appearance,
    log = { priority, message, failure ->
      if (failure == null) xposed.log(priority, TAG, message)
      else xposed.log(priority, TAG, message, failure)
    },
    pruneSupersededIcons = { native, ctx, keepLocalIds, activeLocalId, activeHash ->
      ThemeSupersededIconPruner.execute(
        native = native,
        context = ctx,
        keepLocalIds = keepLocalIds,
        activeLocalId = activeLocalId,
        activeHash = activeHash,
        inspectSnapshots = grants::inspectLocalIcons,
        activeAppearanceLocalId = { appearance(it).activeRecordLocalId() },
        pruneGrants = grants::prune,
        pruneVariants = { c, deleted, existing, protectedIds ->
          appearance(c).pruneLocalIds(deleted, existing, protectedIds)
        },
        log = { priority, message, failure ->
          if (failure == null) xposed.log(priority, TAG, message)
          else xposed.log(priority, TAG, message, failure)
        },
      )
    },
    upscaleAiIconBatch = { ctx, inputFd, outputFd, targetSizePx ->
      ThemeAiIconUpscaler.upscaleZipBatch(
        context = ctx,
        inputFd = inputFd,
        outputFd = outputFd,
        targetSizePx = targetSizePx,
        log = { priority, message, failure ->
          if (failure == null) xposed.log(priority, TAG, message)
          else xposed.log(priority, TAG, message, failure)
        },
      )
    },
    readAiIconExclusions = ThemeAiIconUpscaler::readOemExclusions,
  )

  private fun guardedBinder(native: IBinder, context: Context): IBinder =
    bridgeDispatcher.createBinder(native, context)

  companion object {
    const val PACKAGE_NAME = IconPackImportProtocol.THEMES_PACKAGE
    const val DETAIL_CLASS = IconPackImportProtocol.THEME_DETAIL_ACTIVITY
    const val PAD_SPLIT_CLASS = IconPackImportProtocol.PAD_SPLIT_ACTIVITY
    private const val PAD_SPLIT_HOOK_ID = "keihome.theme.pad.detail_bridge.v1"
    const val SERVICE_CLASS = "$PACKAGE_NAME.service.ThemePCService"

    internal fun resolvePadSplitOnCreate(cls: Class<*>, expectedLoader: ClassLoader): Method {
      require(cls.classLoader === expectedLoader) { "Unexpected Pad split ClassLoader" }
      require(Activity::class.java.isAssignableFrom(cls) && !Modifier.isAbstract(cls.modifiers)) {
        "Unexpected Pad split Activity class"
      }
      return cls.getDeclaredMethod("onCreate", Bundle::class.java).also { method ->
        require(!Modifier.isStatic(method.modifiers) && !Modifier.isAbstract(method.modifiers) &&
          method.returnType == Void.TYPE) { "Unexpected Pad split onCreate contract" }
      }
    }
    const val PRIVATE_ACTION = "os.kei.hyper.home.action.BIND_NATIVE_ICON_IMPORT"
    const val PC_DESCRIPTOR = "$PACKAGE_NAME.service.IThemePCService"
    const val HOOK_ID = "keihome.theme.icon_import.bind.v2"
    private const val ATTACH_HOOK_ID = "keihome.theme.converted_icon.attach.v1"
    const val GRANT_DESCRIPTOR = "os.kei.hyper.home.IConvertedIconGrant.v1"
    const val DIAGNOSTIC_DESCRIPTOR = "os.kei.hyper.home.IThemeImportBridgeDiagnostic.v1"
    const val READ_DIAGNOSTIC = 0x004b4800
    const val REGISTER_CONVERTED = 0x004b4801
    const val AUTHORIZE_AUTO_APPLY = 0x004b4802
    const val REGISTER_APPEARANCE_VARIANTS = 0x004b4803
    const val SYNC_APPEARANCE_VARIANT = 0x004b4804
    const val UNREGISTER_APPEARANCE_VARIANTS = 0x004b4805
    const val OPEN_APPEARANCE_PRIMARY = 0x004b4806
    const val PRUNE_SUPERSEDED_ICONS = 0x004b4807
    const val UPSCALE_AI_ICON_BATCH = 0x004b4808
    const val READ_AI_ICON_EXCLUSIONS = 0x004b4809
    private const val AUTO_APPLY_HOOK_ID = "keihome.theme.icon.auto_apply.v1"
    private const val RIGHTS_HOOK_ID = "keihome.theme.converted_icon.rights.v1"
    private const val DOWNLOAD_RIGHTS_HOOK_ID = "keihome.theme.converted_icon.download_rights.v1"
    private const val APPLY_HOOK_ID = "keihome.theme.converted_icon.apply.v1"
    private const val VALIDATE_HOOK_ID = "keihome.theme.converted_icon.validate.v1"
    private const val TAG = "KeiHomeThemeImport"
  }
}

/** Counts hook callbacks and delegated Binder calls; commit closes admission atomically. */
internal class ThemeIconImportGate(
  isMainThread: () -> Boolean = {
    Looper.getMainLooper()?.let { it == Looper.myLooper() } == true
  },
) {
  private val lifecycle = ThemeCompatibilityLifecycle(isMainThread = isMainThread)

  fun enter(): Boolean = lifecycle.enter()

  fun leave() = lifecycle.leave()

  fun retire(
    workersStopped: () -> Boolean = { true },
    onAdmissionClosed: () -> Unit = {},
    saveState: () -> Unit,
  ): Boolean = lifecycle.retire(workersStopped, onAdmissionClosed, saveState)

  fun retirementStatus(): String = lifecycle.retirementFailure ?: "cleanup pending"
}

/**
 * Resolves the single live native `IThemePCService` Binder from [service], walking superclasses
 * up to `android.app.Service` and accepting both `IBinder` and `IInterface` instance fields.
 */
internal fun resolveNativePcBinder(
  service: Any,
  expectedDescriptor: String = ThemeIconImportRuntime.PC_DESCRIPTOR,
): IBinder {
  val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<IBinder, Boolean>())
  val candidates = mutableListOf<IBinder>()
  var type: Class<*>? = service.javaClass
  while (type != null && type != Any::class.java &&
    type.name != "android.app.Service" &&
    type.name != "android.content.ContextWrapper" &&
    type.name != "android.content.Context"
  ) {
    for (field in type.declaredFields) {
      if (Modifier.isStatic(field.modifiers)) continue
      if (!IBinder::class.java.isAssignableFrom(field.type) &&
        !IInterface::class.java.isAssignableFrom(field.type)
      ) continue
      field.isAccessible = true
      val value = field.get(service)
      val binder = (value as? IBinder) ?: (value as? IInterface)?.asBinder() ?: continue
      if (binder.isBinderAlive && binder.interfaceDescriptor == expectedDescriptor && seen.add(binder)) {
        candidates += binder
      }
    }
    type = type.superclass
  }
  return candidates.singleOrNull()
    ?: error("Expected one live native PC Binder field, found ${candidates.size}")
}

/**
 * Fail-closed fallback runtime installed only when [ThemeImportProfile] or [ThemeIconImportRuntime]
 * setup fails. Hooks only the detected service’s `onBind` for [ThemeIconImportRuntime.PRIVATE_ACTION] at
 * [XposedInterface.PRIORITY_HIGHEST] so system_server receives the exact failure cause instead of
 * an opaque `onNullBinding`, while never exposing import or approval operations.
 */
internal class ThemeImportDiagnosticRuntime(
  private val xposed: XposedInterface,
  val classLoader: ClassLoader,
  private val reason: String,
) : ReloadableRuntime {
  override val exportedHostLoader: ClassLoader
    get() = classLoader
  private val gate = ThemeIconImportGate()
  @Volatile private var hookHandle: XposedInterface.HookHandle? = null

  fun install(oldHooks: List<XposedInterface.HookHandle> = emptyList()) {
    val family = requireNotNull(ThemeImportProfile.detectFamily(classLoader))
    val service = Class.forName(ThemeImportProfile.bridgeServiceClassName(family), false, classLoader)
    val method = service.getDeclaredMethod("onBind", Intent::class.java)
    require(method.returnType == IBinder::class.java) { "Unexpected Themes onBind contract" }
    val hooks = HookGroup(xposed, oldHooks)
    try {
      val handle = hooks.installOrReplace(
        ThemeIconImportRuntime.HOOK_ID,
        method,
        XposedInterface.Hooker { chain ->
          val isPrivate = (chain.getArg(0) as? Intent)?.action == ThemeIconImportRuntime.PRIVATE_ACTION
          if (!gate.enter()) return@Hooker if (isPrivate) null else chain.proceed()
          try {
            if (!isPrivate) chain.proceed()
            else ThemeBridgeDispatcher.createDiagnosticBinder(gate, reason)
          } finally {
            gate.leave()
          }
        },
        priority = XposedInterface.PRIORITY_HIGHEST,
      )
      hooks.removeUnreplacedOldHooks { xposed.log(Log.WARN, TAG, "Could not remove old Themes hook", it) }
      hookHandle = handle
    } catch (failure: Throwable) {
      hooks.rollback { xposed.log(Log.WARN, TAG, "Could not roll back Themes diagnostic hook", it) }
      throw failure
    }
    xposed.log(Log.WARN, TAG, "Installed fail-closed Themes diagnostic bridge: $reason")
  }

  fun activeHandles(): List<XposedInterface.HookHandle> = listOfNotNull(hookHandle)

  override fun retire(saveState: () -> Unit): Boolean = gate.retire { saveState() }

  override fun retirementStatus(): String = gate.retirementStatus()

  private companion object {
    const val TAG = "KeiHomeThemeImport"
  }
}
