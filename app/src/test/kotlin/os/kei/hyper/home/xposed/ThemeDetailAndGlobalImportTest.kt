package os.kei.hyper.home.xposed

import java.util.Collections
import org.junit.Assert.*
import org.junit.Test
import org.luckypray.dexkit.util.DexSignUtil
import os.kei.hyper.home.status.IconPackImportProtocol
import os.kei.hyper.home.xposed.PadDetailForwardDecision.*
import os.kei.hyper.home.xposed.fixture.GlobalHost as Host

class ThemeDetailAndGlobalImportTest {
  private val manual = PadDetailIncoming(
    callerPackage = "os.kei.hyper.home", launchedFromUid = 10123, expectedAppUid = 10123,
    savedInstanceStatePresent = false, action = "android.intent.action.VIEW", type = null,
    hasClipData = false, hasSelector = false, categories = null,
    scheme = "ViewLocalResource", authority = "view.local.resource", path = "", query = null,
    userInfo = null, port = -1, fragment = "pack.1", encodedFragment = "pack.1", extrasReadable = true,
    extraKeys = setOf("REQUEST_RESOURCE_CODE", "REQUEST_RES_GROUP", "REQUEST_RES_INDEX"),
    resourceCode = "icons", resGroup = -1, resIndex = -1, hasBuyEventExtra = false,
    hasAutoApplyTokenExtra = false, autoApplyToken = null,
  )
  private val token = "12345678-abcd-4321-9876-0123456789ab"
  private val auto = manual.copy(fragment = "pack_1", encodedFragment = "pack_1",
    hasAutoApplyTokenExtra = true, autoApplyToken = token,
    extraKeys = manual.extraKeys + IconPackImportProtocol.AUTO_APPLY_TOKEN_EXTRA)

  @Test fun forwardsManualAndAuthorizedRequestShapes() {
    assertEquals(Forward(PadDetailForwardRequest("pack.1", null)), evaluatePadDetailForward(manual))
    assertEquals(Forward(PadDetailForwardRequest("pack_1", token)),
      evaluatePadDetailForward(auto.copy(categories = setOf("android.intent.category.DEFAULT"))))
  }

  @Test fun ignoresOtherCallersAndNativeRequestsEvenOnRecreation() {
    listOf(manual.copy(callerPackage = "other"), manual.copy(launchedFromUid = 10124),
      manual.copy(expectedAppUid = null), manual.copy(hasBuyEventExtra = true),
      manual.copy(resourceCode = "fonts"), manual.copy(resourceCode = "theme"),
      manual.copy(resourceCode = null, extraKeys = setOf("REQUEST_CTA")),
      manual.copy(scheme = "theme", authority = "zhuti.xiaomi.com", extrasReadable = false, resourceCode = null))
      .forEach {
        assertEquals(Ignore, evaluatePadDetailForward(it.copy(savedInstanceStatePresent = true)))
      }
  }

  @Test fun cancelsRecognizedRequestsThatCannotBeForwarded() {
    assertEquals(Cancel("recreated"), evaluatePadDetailForward(manual.copy(savedInstanceStatePresent = true)))
    assertEquals(Cancel("unreadable extras"),
      evaluatePadDetailForward(manual.copy(extrasReadable = false, resourceCode = null, extraKeys = emptySet())))
    assertEquals(Cancel("unexpected extras"),
      evaluatePadDetailForward(manual.copy(extraKeys = manual.extraKeys + "other")))
    assertEquals(Cancel("invalid index sentinel"), evaluatePadDetailForward(manual.copy(resGroup = 0)))
    assertEquals(Cancel("invalid index sentinel"), evaluatePadDetailForward(manual.copy(resIndex = null)))
    assertEquals(Cancel("null auto-apply token"), evaluatePadDetailForward(auto.copy(autoApplyToken = null)))
    val invalid = Cancel("invalid auto-apply token or localId")
    assertEquals(invalid, evaluatePadDetailForward(auto.copy(autoApplyToken = "bad")))
    assertEquals(invalid, evaluatePadDetailForward(auto.copy(fragment = "pack.1", encodedFragment = "pack.1")))
  }

  @Test fun rejectsIntentPayloadsAndNonCanonicalUris() {
    listOf(manual.copy(action = null), manual.copy(type = "text/plain"), manual.copy(hasClipData = true),
      manual.copy(hasSelector = true), manual.copy(categories = setOf("other")),
      manual.copy(scheme = "https"), manual.copy(authority = "other"), manual.copy(path = "/"),
      manual.copy(query = ""), manual.copy(port = 80), manual.copy(userInfo = "user"),
      manual.copy(fragment = "#", encodedFragment = "%23"), manual.copy(fragment = null)).forEach {
      assertTrue(it.toString(), evaluatePadDetailForward(it) is Cancel)
    }
    listOf("", "a b", "a\u0000b", "x".repeat(129)).forEach {
      assertTrue(evaluatePadDetailForward(manual.copy(fragment = it, encodedFragment = it)) is Cancel)
    }
  }

  @Test fun globalLocalDetailAcceptsRotationButNeverBroadensCallerOrUriChecks() {
    assertEquals(PadDetailForwardRequest("pack.1", null), globalDetailRequest(manual.copy(savedInstanceStatePresent = true)))
    assertEquals(PadDetailForwardRequest("pack_1", token), globalDetailRequest(auto))
    for (invalid in listOf(auto.copy(callerPackage = "other"), auto.copy(launchedFromUid = 42),
      auto.copy(resourceCode = "theme"), auto.copy(query = "x"), auto.copy(encodedFragment = "%61"),
      auto.copy(extraKeys = auto.extraKeys + "REQUEST_BUY_EVENT"), auto.copy(autoApplyToken = "bad"))) {
      assertEquals(null, globalDetailRequest(invalid))
    }
  }

  private val host = Host::class.java
  private val classes = host.declaredClasses
  private val methods = (classes.toList() + host).flatMap { it.declaredMethods.toList() }
  private val descriptors = listOf("inner", "registry", "appContext", "iconContext", "controllerFactory",
    "controllerManager", "lookup", "listLocal", "deleteLocal", "importerSetController", "importerRun",
    "downloadRights", "rights", "parent", "validate", "removeObserver", "detailKeepCode", "detailLocalLookup",
    "detailReady", "applyDirect", "applyTaskOnPreExecute").mapIndexed { index, role ->
    val name = if (role == "applyTaskOnPreExecute") "onPreExecute" else ('a' + index).toString()
    role to DexSignUtil.getDescriptor(methods.single { it.name == name })
  }.toMap()
  private val contract = ThemeImportProfile.reflect(host.classLoader!!, descriptors).verifyContract(
    object : ClassLoader(host.classLoader) {
      override fun loadClass(name: String) =
        classes.single { it.simpleName == name.substringAfterLast('.').substringAfterLast('$') }
    },
  )

  @Test fun importsAndDeletesRefreshBothIndexesAndSnapshotTheLiveList() {
    assertEquals(ThemeImportFamily.GLOBAL, contract.family)
    assertEquals(Host.M::class.java, contract.fragmentHostField!!.declaringClass)
    Host.icons = Host.D("icons")
    Host.theme = Host.D("theme")
    Host.refreshed.clear()
    val adapter = GlobalThemePcAdapter(contract)
    assertEquals(ThemePcBridge.PC_DESCRIPTOR, adapter.interfaceDescriptor)
    assertEquals("0", adapter.request(2, "/tmp/icons.mtz").getString("code"))
    assertEquals("0", adapter.request(2, "${ThemeAppearanceVariants.IMPORT_STAGE_ROOT}/bad/icons.mtz").getString("code"))
    assertTrue(Host.refreshed.isEmpty())
    adapter.importStage("checked/icons.mtz")
    assertEquals(listOf("theme", "icons"), Host.refreshed)
    assertEquals("checked/icons.mtz", Host.theme.cached.path)
    assertEquals("0", adapter.request(5, "Theme").getString("code"))
    val reply = adapter.request(5, "Icon")
    assertEquals("1", reply.getString("code"))
    val row = reply.getJSONObject("value").getJSONArray("localResources").getJSONObject(0)
    assertEquals("child", row.getString("localId"))
    assertEquals("Name child", row.getString("name"))
    assertEquals("hash-child", row.getString("hash"))
    assertEquals("hash-parent", row.getString("parentHash"))
    for (id in listOf("", " ", "other", "a".repeat(129))) {
      assertEquals("0", adapter.request(6, "Icon", id).getString("code"))
    }
    assertEquals("0", adapter.request(6, "Theme", "child").getString("code"))
    // Inventory over 700 fails closed instead of silently truncating.
    Host.icons.extraListItems = 700
    assertEquals("0", adapter.request(5, "Icon").getString("code"))
    Host.icons.extraListItems = 0
    // deleteLocal returning false fails closed while still refreshing both managers.
    Host.icons.deleteResult = false
    assertEquals("0", adapter.request(6, "Icon", "child").getString("code"))
    Host.icons.deleteResult = true
    Host.refreshed.clear()
    assertEquals("1", adapter.request(6, "Icon", "child").getString("code"))
    assertNull(Host.icons.cached)
    assertNull(Host.theme.cached)
    assertEquals(listOf("icons", "theme"), Host.refreshed)
    Host.refreshed.clear()
    assertThrows(IllegalStateException::class.java) { adapter.importStage("") }
    assertEquals(listOf("theme", "icons"), Host.refreshed)
    // InvocationTargetException unwraps Error (rethrown) and restores InterruptedException.
    Host.icons.listError = OutOfMemoryError("boom")
    try {
      assertThrows(OutOfMemoryError::class.java) { adapter.request(5, "Icon") }
    } finally { Host.icons.listError = null }
    Host.icons.listError = InterruptedException("interrupted")
    try {
      val interrupted = adapter.request(5, "Icon")
      assertEquals("0", interrupted.getString("code"))
      assertEquals("interrupted", interrupted.getString("msg"))
      assertTrue(Thread.interrupted())
    } finally { Host.icons.listError = null }
  }

  @Test fun clearsRelatedCodesAndCopiesOptionsOnlyForImmutableSets() {
    val info = Host.ApplyThemeInfo()
    info.codes.add("wallpaper")
    assertSame(info, contract.iconsOnlyInfo(info))
    assertTrue(info.codes.isEmpty())
    info.codes = Collections.singleton("wallpaper")
    info.ignored = setOf("fonts")
    info.track = Host.TrackInfo()
    info.type = "local"
    info.message = "Applying icons"
    info.progress = false
    val clean = contract.iconsOnlyInfo(info) as Host.ApplyThemeInfo
    assertTrue(clean.codes.isEmpty())
    assertEquals(info.ignored, clean.ignored)
    assertSame(info.track, clean.track)
    assertEquals(info.type, clean.type)
    assertEquals(info.message, clean.message)
    assertFalse(clean.progress)
  }

  @Test fun detailDeliveryDeduplicatesAcrossRecreatedActivitiesAndCancelsMismatches() {
    val cancelled = mutableListOf<Host.ThemeDetailActivity>()
    val launches = GlobalDetailLaunches {
      cancelled += it as Host.ThemeDetailActivity
      it.finish()
    }
    val mismatched = Host.ThemeDetailActivity()
    val request = PadDetailForwardRequest("child", "ticket-1")
    assertFalse(launches.ready(mismatched, request, "other"))
    assertEquals(listOf(mismatched), cancelled)
    assertTrue(mismatched.finished)
    val activity = Host.ThemeDetailActivity()
    assertFalse(launches.ready(activity, request.copy(autoApplyToken = null), "child"))
    assertFalse(activity.finished)
    assertTrue(launches.ready(activity, request, "child"))
    assertFalse(launches.ready(activity, request, "child"))
    // Activity recreation replays the same auto-apply token; suppress re-dispatch without finishing.
    val recreated = Host.ThemeDetailActivity()
    assertFalse(launches.ready(recreated, request, "child"))
    assertFalse(recreated.finished)
    assertTrue(launches.ready(Host.ThemeDetailActivity(), request.copy(autoApplyToken = "ticket-2"), "child"))
  }

  @Test fun synchronousStartSkipsWhenMiuiOptimizationDisabledAndOnlyTrueCompletes() {
    Host.applyInvocations = 0
    val disabledOpt = NativeIconAutoApply(contract, isMainThread = { true }, miuiOptimizationEnabled = { false })
    val disabledLive = NativeIconAutoApply.newLiveData(contract, "ticket") as Host.L
    var consumedWhenDisabled = false
    assertFalse(disabledOpt.observeAndApply(Host.ThemeDetailActivity(), Host.Resource(), disabledLive, "ticket", "child") {
      consumedWhenDisabled = true; true
    })
    assertFalse(consumedWhenDisabled)
    assertEquals(0, Host.applyInvocations)
    assertNull(disabledLive.observer)

    val automatic = NativeIconAutoApply(contract, isMainThread = { true }, miuiOptimizationEnabled = { true })
    val live = NativeIconAutoApply.newLiveData(contract, "ticket") as Host.L
    val activity = Host.ThemeDetailActivity()
    val resource = Host.Resource()
    fun launch() = automatic.observeAndApply(activity, resource, live, "ticket", "child") { true }
    Host.started = Runnable { automatic.onTaskStarted() }
    try {
      assertTrue(launch())
      assertNotNull(live.observer)
      live.observer.changed(false)
      assertNotNull(live.observer)
      assertTrue(automatic.detachAll())
      assertNull(live.observer)
    } finally {
      Host.started = null
    }
    assertFalse(launch())
    assertNull(live.observer)
    assertFalse(NativeIconAutoApply.completed(contract, false))
    assertFalse(NativeIconAutoApply.completed(contract, 98))
    assertTrue(NativeIconAutoApply.completed(contract, true))
    assertTrue(automatic.detachAll())
  }
}
