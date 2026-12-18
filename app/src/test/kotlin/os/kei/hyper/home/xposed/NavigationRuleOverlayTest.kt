package os.kei.hyper.home.xposed

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import os.kei.hyper.home.data.BILIBILI_PACKAGE
import os.kei.hyper.home.data.NavigationBackdropChoice
import os.kei.hyper.home.data.NavigationBackdropPreferences

class NavigationRuleOverlayTest {
  @Test fun defaultsNeverSelectAnApplication() {
    assertFalse(NavigationBackdropPreferences.read(null).includes("sample.app", 10001))
    assertFalse(NavigationBackdropChoice(packages = setOf("sample.app")).includes("sample.app", 10001))
    assertFalse(NavigationBackdropChoice(enabled = true).includes("sample.app", 10001))
  }

  @Test fun selectionIsBoundedToTheOwningUserAndApplicationUid() {
    val choice = NavigationBackdropChoice(true, setOf("sample.app"), 10)
    assertTrue(choice.includes("sample.app", 1010001))
    assertFalse(choice.includes("other.app", 1010001))
    assertFalse(choice.includes("sample.app", 10001))
    assertFalse(choice.includes("sample.app", 1001000))
    assertFalse(choice.includes("sample.app", -1))
  }

  @Test fun artworkBindsOnlyBilibiliAndPreservesManualSelection() {
    val ordinary = NavigationBackdropChoice(packages = setOf("sample.app"))
    val artwork = ordinary.copy(bilibiliArtwork = true)
    assertEquals(setOf("sample.app", BILIBILI_PACKAGE), artwork.selectedPackages)
    assertTrue(artwork.includesBilibiliArtwork(10001))
    assertFalse(artwork.selectsGeneral(BILIBILI_PACKAGE))
    assertFalse(artwork.includesBilibiliArtwork(1010001))
    assertFalse(artwork.includes("sample.app", 10001))
    assertNotEquals(ordinary.fingerprint(), artwork.fingerprint())
    assertEquals(ordinary, artwork.copy(bilibiliArtwork = false))
    val manuallySelected = ordinary.copy(enabled = true, packages = setOf(BILIBILI_PACKAGE))
    assertTrue(manuallySelected.includes(BILIBILI_PACKAGE, 10001))
    assertTrue(manuallySelected.selectsGeneral(BILIBILI_PACKAGE))
    assertFalse(manuallySelected.includesBilibiliArtwork(10001))
    assertEquals(manuallySelected.packages,
      manuallySelected.copy(bilibiliArtwork = true).selectedPackages)
    val bothWithOther = NavigationBackdropChoice(enabled = true, packages = setOf("sample.app"), bilibiliArtwork = true)
    assertTrue(bothWithOther.selectsGeneral("sample.app"))
    assertFalse(bothWithOther.selectsGeneral(BILIBILI_PACKAGE))
    assertTrue(bothWithOther.selects(BILIBILI_PACKAGE))
  }

  @Test fun footerPlacementSupportsEitherShiftDirectionAndRejectsMissingCoverage() {
    val avdHeight = 249f * 1120 / 1242
    val physicalHeight = 249f * 1220 / 1242
    val avdTop = bottomAlignedFooterTop(2436, 2376, 2203, avdHeight)!!
    val physicalTop = bottomAlignedFooterTop(2656, 2591, 2375, physicalHeight)!!
    assertEquals(-8.54f, avdTop - 2220, 0.02f)
    assertEquals(64.41f, physicalTop - 2347, 0.02f)
    assertNull(bottomAlignedFooterTop(2436, 2376, 2203, 60f))
    assertNull(bottomAlignedFooterTop(2436, 2376, 2203, 234f))
    assertNull(bottomAlignedFooterTop(2436, 2376, 2203, Float.NaN))
    assertNull(bottomAlignedFooterTop(2436, 2436, 2203, avdHeight))
  }

  @Test fun disabledActivitiesKeepLiftWithSamplingAndAllOemFieldsSurvive() {
    val raw = """{"Neutral":{"mode":0,"color":null,"sf_sampling_mode":0,"popupMode":0,"dialogMode":1,"future":{"value":42}},"ZeroColor":{"mode":0,"color":0,"sf_sampling_mode":0},"WithViews":{"mode":0,"sf_sampling_mode":0,"viewRules":[{"future":true}]},"AuthoredZeroColorString":{"mode":0,"color":"0"},"AuthoredColor":{"mode":0,"color":-1},"OptOutSampling":{"mode":0,"sf_sampling_mode":-1},"AlreadySampled":{"mode":0,"sf_sampling_mode":1},"Player":{"mode":2,"color":"#ffffff"},"Authored":{"mode":1,"color":1},"Default":{"mode":-1}}"""
    val result = JSONObject(NavigationRuleOverlay.rewriteActivityRules(raw)!!)

    val neutral = result.getJSONObject("Neutral")
    assertEquals(0, neutral.getInt("mode"))
    assertEquals(1, neutral.getInt("sf_sampling_mode"))
    assertEquals(1, neutral.getInt("dialogMode"))
    assertEquals(0, neutral.getInt("popupMode"))
    assertEquals(42, neutral.getJSONObject("future").getInt("value"))

    // Numeric color=0 is an OEM transparent placeholder on mode=0 rules.
    assertEquals(0, result.getJSONObject("ZeroColor").getInt("mode"))
    assertEquals(1, result.getJSONObject("ZeroColor").getInt("sf_sampling_mode"))

    // Non-empty viewRules, authored colors, and explicit sampling opt-outs stay untouched.
    assertEquals(0, result.getJSONObject("WithViews").getInt("mode"))
    assertEquals(0, result.getJSONObject("WithViews").getInt("sf_sampling_mode"))
    assertTrue(result.getJSONObject("WithViews").getJSONArray("viewRules").getJSONObject(0).getBoolean("future"))
    assertFalse(result.getJSONObject("AuthoredZeroColorString").has("sf_sampling_mode"))
    assertFalse(result.getJSONObject("AuthoredColor").has("sf_sampling_mode"))
    assertEquals(0, result.getJSONObject("OptOutSampling").getInt("mode"))
    assertEquals(-1, result.getJSONObject("OptOutSampling").getInt("sf_sampling_mode"))
    assertEquals(0, result.getJSONObject("AlreadySampled").getInt("mode"))
    assertEquals(1, result.getJSONObject("AlreadySampled").getInt("sf_sampling_mode"))

    // Non-zero OEM modes stay verbatim.
    assertEquals(2, result.getJSONObject("Player").getInt("mode"))
    assertEquals("#ffffff", result.getJSONObject("Player").getString("color"))
    assertEquals(1, result.getJSONObject("Authored").getInt("mode"))
    assertEquals(-1, result.getJSONObject("Default").getInt("mode"))

    // Unlisted activities get lift-preserving "*" fallback instead of mode=-1 force-immersive.
    assertEquals(0, result.getJSONObject("*").getInt("mode"))
    assertEquals(1, result.getJSONObject("*").getInt("sf_sampling_mode"))
    assertEquals(0, JSONObject(raw).getJSONObject("Neutral").getInt("mode"))
  }

  @Test fun missingActivityFieldsAreNotSynthesizedAndEmptyRulesUseWildcardSampling() {
    val result = JSONObject(NavigationRuleOverlay.rewriteActivityRules("""{"Unknown":{"future":true}}""")!!)
    assertFalse(result.getJSONObject("Unknown").has("mode"))
    assertFalse(result.getJSONObject("Unknown").has("sf_sampling_mode"))
    assertEquals(0, result.getJSONObject("*").getInt("mode"))
    assertEquals(1, result.getJSONObject("*").getInt("sf_sampling_mode"))

    val empty = JSONObject(NavigationRuleOverlay.rewriteActivityRules("")!!)
    assertEquals(1, empty.length())
    assertEquals(0, empty.getJSONObject("*").getInt("mode"))
    assertEquals(1, empty.getJSONObject("*").getInt("sf_sampling_mode"))
  }

  @Test fun bilibiliLaunchOnlyLeavesDetailAndDynamicActivitiesUntouched() {
    val home = "tv.danmaku.bili.MainActivityV2"
    val detail = "com.bilibili.ship.theseus.detail.UnitedBizDetailsActivity"
    val compose = "com.bilibili.lib.ui.ComposeActivity"
    val story = "com.bilibili.video.story.StoryVideoActivity"
    val prefs = "com.bilibili.app.preferences.BiliPreferencesActivity"
    val raw = """{"$home":{"mode":0,"color":null,"sf_sampling_mode":0},"$detail":{"mode":0,"color":null,"dialogMode":1},"$compose":{"mode":0,"color":null,"sf_sampling_mode":1},"$story":{"mode":0,"sf_sampling_mode":0,"color":0},"$prefs":{"mode":2}}"""

    val rewritten = NavigationRuleOverlay.rewriteActivityRules(raw, launchActivity = home, launchOnly = true)!!
    val result = JSONObject(rewritten)
    assertEquals(0, result.getJSONObject(home).getInt("mode"))
    assertEquals(1, result.getJSONObject(home).getInt("sf_sampling_mode"))
    assertEquals(0, result.getJSONObject(detail).getInt("mode"))
    assertFalse(result.getJSONObject(detail).has("sf_sampling_mode"))
    assertEquals(0, result.getJSONObject(compose).getInt("mode"))
    assertEquals(1, result.getJSONObject(compose).getInt("sf_sampling_mode"))
    assertEquals(0, result.getJSONObject(story).getInt("sf_sampling_mode"))
    assertEquals(2, result.getJSONObject(prefs).getInt("mode"))
    assertFalse(result.has("*"))
    assertEquals(rewritten, NavigationRuleOverlay.rewriteActivityRules(rewritten, launchActivity = home, launchOnly = true))

    // Without a resolved launcher activity, launch-only mode fails closed.
    assertNull(NavigationRuleOverlay.rewriteActivityRules(raw, launchActivity = null, launchOnly = true))

    // When enabling a previously disabled/absent OEM bundle in launch-only mode, unlisted
    // activities are explicitly disabled via "*" so they never fall into force-immersive.
    val synthesized = NavigationRuleOverlay.rewriteActivityRules(
      "", launchActivity = home, launchOnly = true, disableUnlistedInLaunchOnly = true,
    )!!
    val synthObj = JSONObject(synthesized)
    assertEquals(0, synthObj.getJSONObject(home).getInt("mode"))
    assertEquals(1, synthObj.getJSONObject(home).getInt("sf_sampling_mode"))
    assertEquals(0, synthObj.getJSONObject("*").getInt("mode"))
    assertFalse(synthObj.getJSONObject("*").has("sf_sampling_mode"))
    assertEquals(
      synthesized,
      NavigationRuleOverlay.rewriteActivityRules(synthesized, launchActivity = home, launchOnly = true),
    )
    // Enabling an OEM-disabled bundle that contains a prefix wildcard fails closed in launch-only mode.
    assertNull(
      NavigationRuleOverlay.rewriteActivityRules(
        """{"com.example.Prefix*":{"mode":1,"color":1}}""",
        launchActivity = home,
        launchOnly = true,
        disableUnlistedInLaunchOnly = true,
      ),
    )

    for ((mode, sampling) in listOf(2 to 0, -1 to 0, 0 to -1, 0 to 1)) {
      val input = """{"$home":{"mode":$mode,"sf_sampling_mode":$sampling}}"""
      val preserved = JSONObject(NavigationRuleOverlay.rewriteActivityRules(input, home, launchOnly = true)!!)
      assertEquals(mode, preserved.getJSONObject(home).getInt("mode"))
      assertEquals(sampling, preserved.getJSONObject(home).getInt("sf_sampling_mode"))
    }
  }

  @Test fun generalModeProtectsBilibiliDetailAndUnlistedComposeActivity() {
    val home = "tv.danmaku.bili.MainActivityV2"
    val detail = "com.bilibili.ship.theseus.detail.UnitedBizDetailsActivity"
    val story = "com.bilibili.video.story.StoryVideoActivity"
    val space = "com.bilibili.app.authorspace.local.LocalAuthorSpaceActivity"
    // Simulate an OEM table where ComposeActivity is unlisted and detail/story are mode=0, sf=0.
    val raw = """{"$home":{"mode":0,"sf_sampling_mode":0},"$detail":{"mode":0,"dialogMode":1},"$story":{"mode":0,"color":0,"sf_sampling_mode":0},"$space":{"mode":2,"dialogMode":1}}"""

    val rewritten = NavigationRuleOverlay.rewriteActivityRules(raw, launchActivity = home)!!
    val result = JSONObject(rewritten)
    for (kept in listOf(home, detail, story, "*")) {
      assertEquals(kept, 0, result.getJSONObject(kept).getInt("mode"))
      assertEquals(kept, 1, result.getJSONObject(kept).getInt("sf_sampling_mode"))
    }
    assertEquals(1, result.getJSONObject(detail).getInt("dialogMode"))
    assertEquals(2, result.getJSONObject(space).getInt("mode"))
    assertFalse(result.getJSONObject(space).has("sf_sampling_mode"))
    assertEquals(rewritten, NavigationRuleOverlay.rewriteActivityRules(rewritten, launchActivity = home))
  }

  @Test fun existingWildcardsUpgradeSafelyAndDistinctPrefixWildcardsAreNeverShadowed() {
    // Existing neutral "*" rule (e.g. Xiaohongshu) keeps mode=0 & dialogMode while enabling sampling.
    val xhs = """{"*":{"mode":0,"color":null,"dialogMode":3},"Special":{"mode":2}}"""
    val xhsOut = JSONObject(NavigationRuleOverlay.rewriteActivityRules(xhs)!!)
    assertEquals(0, xhsOut.getJSONObject("*").getInt("mode"))
    assertEquals(1, xhsOut.getJSONObject("*").getInt("sf_sampling_mode"))
    assertEquals(3, xhsOut.getJSONObject("*").getInt("dialogMode"))
    assertEquals(2, xhsOut.getJSONObject("Special").getInt("mode"))

    // Existing mode=1 "*" rule (e.g. tmri) stays verbatim.
    val authoredStar = """{"*":{"mode":1,"color":1,"sf_sampling_mode":0}}"""
    val authoredStarOut = JSONObject(NavigationRuleOverlay.rewriteActivityRules(authoredStar)!!)
    assertEquals(1, authoredStarOut.getJSONObject("*").getInt("mode"))
    assertEquals(0, authoredStarOut.getJSONObject("*").getInt("sf_sampling_mode"))

    // Distinct prefix wildcard (e.g. WeChat AppBrandUI*) must not be shadowed by "*".
    val wechat = """{"com.tencent.mm.plugin.appbrand.ui.AppBrandUI*":{"mode":1,"color":1,"sf_sampling_mode":0},"com.tencent.mm.ui.chatting.ChattingUI":{"mode":0,"sf_sampling_mode":0}}"""
    val wechatOut = JSONObject(
      NavigationRuleOverlay.rewriteActivityRules(wechat, launchActivity = "com.tencent.mm.ui.LauncherUI")!!,
    )
    assertFalse(wechatOut.has("*"))
    assertEquals(1, wechatOut.getJSONObject("com.tencent.mm.plugin.appbrand.ui.AppBrandUI*").getInt("mode"))
    assertEquals(0, wechatOut.getJSONObject("com.tencent.mm.plugin.appbrand.ui.AppBrandUI*").getInt("sf_sampling_mode"))
    assertEquals(0, wechatOut.getJSONObject("com.tencent.mm.ui.chatting.ChattingUI").getInt("mode"))
    assertEquals(1, wechatOut.getJSONObject("com.tencent.mm.ui.chatting.ChattingUI").getInt("sf_sampling_mode"))
    assertEquals(0, wechatOut.getJSONObject("com.tencent.mm.ui.LauncherUI").getInt("mode"))
    assertEquals(1, wechatOut.getJSONObject("com.tencent.mm.ui.LauncherUI").getInt("sf_sampling_mode"))

    // Equivalent neutral prefix wildcard (e.g. Douyin mini-app placeholder) upgrades to sf=1
    // and can coexist safely with "*".
    val douyin = """{"com.tt.miniapphost.placeholder.MiniAppChildProcessMultiInsActivity*":{"mode":0,"sf_sampling_mode":0},"com.ss.android.ugc.aweme.splash.SplashActivity":{"mode":0,"sf_sampling_mode":0},"com.ss.android.ugc.aweme.detail.ui.DetailActivity":{"mode":0,"sf_sampling_mode":0},"com.ss.android.ugc.aweme.setting.ui.DouYinSettingNewVersionActivity":{"mode":2,"sf_sampling_mode":0}}"""
    val douyinOut = JSONObject(NavigationRuleOverlay.rewriteActivityRules(douyin)!!)
    assertEquals(0, douyinOut.getJSONObject("*").getInt("mode"))
    assertEquals(1, douyinOut.getJSONObject("*").getInt("sf_sampling_mode"))
    assertEquals(1, douyinOut.getJSONObject("com.ss.android.ugc.aweme.splash.SplashActivity").getInt("sf_sampling_mode"))
    assertEquals(1, douyinOut.getJSONObject("com.ss.android.ugc.aweme.detail.ui.DetailActivity").getInt("sf_sampling_mode"))
    assertEquals(2, douyinOut.getJSONObject("com.ss.android.ugc.aweme.setting.ui.DouYinSettingNewVersionActivity").getInt("mode"))
    assertEquals(0, douyinOut.getJSONObject("com.ss.android.ugc.aweme.setting.ui.DouYinSettingNewVersionActivity").getInt("sf_sampling_mode"))
  }

  @Test fun phoenixNeutralRulesUseRenderedSamplingWithoutPackageHardcode() {
    val main = "com.dragon.read.pages.main.MainFragmentActivity"
    val playback = "com.dragon.read.component.shortvideo.impl.ShortSeriesActivity"
    val raw = """{"$playback":{"mode":0,"sf_sampling_mode":0,"viewRules":[],"dialogMode":0},"$main":{"mode":0,"sf_sampling_mode":0},"Other":{"mode":0,"sf_sampling_mode":0}}"""

    val result = JSONObject(NavigationRuleOverlay.rewriteActivityRules(raw)!!)
    val rule = result.getJSONObject(playback)
    assertEquals(0, rule.getInt("mode"))
    assertEquals(1, rule.getInt("sf_sampling_mode"))
    assertEquals(0, rule.getInt("dialogMode"))
    assertEquals(1, result.getJSONObject(main).getInt("sf_sampling_mode"))
    assertEquals(1, result.getJSONObject("Other").getInt("sf_sampling_mode"))
    assertEquals(1, result.getJSONObject("*").getInt("sf_sampling_mode"))
    assertEquals(result.toString(), NavigationRuleOverlay.rewriteActivityRules(result.toString()))

    for (policy in listOf(
      """"mode":1,"sf_sampling_mode":0""",
      """"mode":0,"sf_sampling_mode":-1""",
      """"mode":0,"sf_sampling_mode":0,"color":"#000000"""",
      """"mode":0,"sf_sampling_mode":0,"viewRules":[{"id":"footer"}]""",
    )) {
      val original = JSONObject("{$policy}")
      val updated = JSONObject(NavigationRuleOverlay.rewriteActivityRules("""{"$playback":$original}""")!!)
        .getJSONObject(playback)
      assertEquals(original.getInt("sf_sampling_mode"), updated.getInt("sf_sampling_mode"))
    }
  }

  @Test fun footerColorsDistinguishArtworkTransparencyAndHandleContrast() {
    fun strip(rgb: Int) = IntArray(33) { 0xff000000.toInt() or rgb }
    fun paint(rgb: Int, previous: Boolean? = null) = FooterPalette.handlePaint(strip(rgb), previous)!!
    assertEquals(0x80ffffff.toInt(), paint(0x17181a))
    assertEquals(0, paint(0xf0e2d4) and 0xffffff)
    assertEquals(0, paint(0x757575, true) and 0xffffff)
    assertEquals(0xffffff, paint(0x757575, false) and 0xffffff)
    assertTrue(paint(0x757575, true) ushr 24 > paint(0xffffff) ushr 24)
    assertTrue(paint(0xffc8d8) ushr 24 in 102..145)
    // The white majority favors dark ink even if the preceding tab needed white.
    val split = IntArray(33) { if (it < 20) -1 else 0xff000000.toInt() }
    assertEquals(paint(0xffffff), FooterPalette.handlePaint(split, false))
    val solid = strip(0x222222)
    assertEquals(solid.first(), FooterPalette.solid(solid))
    solid[2] = -1
    assertNull(FooterPalette.solid(solid))
    assertEquals(0xffffff, FooterPalette.handlePaint(solid, null)!! and 0xffffff)
    solid[3] = 0
    assertNull(FooterPalette.handlePaint(solid, null))
    assertNull(FooterPalette.handlePaint(intArrayOf(), null))
  }

  @Test fun malformedOrUnexpectedActivityTreesStayUnchanged() {
    for (raw in listOf("not-json", "[]", "{\"Main\":null}", "{\"Main\":0}", "{\"Main\":[]}"))
      assertNull(raw, NavigationRuleOverlay.rewriteActivityRules(raw))
  }

  @Test fun ruleLimitsFailClosedIncludingUtf8ByteLength() {
    assertNull(NavigationRuleOverlay.rewriteActivityRules("x".repeat(NavigationRuleOverlay.MAX_RULE_BYTES + 1)))
    val unicode = JSONObject().put("Main", JSONObject().put("future", "\u4e00".repeat(45000))).toString()
    assertTrue(unicode.length < NavigationRuleOverlay.MAX_RULE_BYTES)
    assertNull(NavigationRuleOverlay.rewriteActivityRules(unicode))
    val tooMany = JSONObject()
    repeat(NavigationRuleOverlay.MAX_ACTIVITIES + 1) { tooMany.put("A$it", JSONObject().put("mode", 0)) }
    assertNull(NavigationRuleOverlay.rewriteActivityRules(tooMany.toString()))
  }

  @Test fun applyingTheOverlayAgainDoesNotChangePolicy() {
    val first = NavigationRuleOverlay.rewriteActivityRules("""{"Main":{"mode":0},"Other":{"mode":2}}""")!!
    assertEquals(first, NavigationRuleOverlay.rewriteActivityRules(first))
  }

  @Test fun settingsFingerprintIsOrderIndependentAndIncludesActivationAndUser() {
    val choice = NavigationBackdropChoice(true, setOf("one.app", "two.app"))
    assertEquals(choice.fingerprint(), choice.copy(packages = setOf("two.app", "one.app")).fingerprint())
    assertEquals(64, choice.fingerprint().length)
    assertNotEquals(choice.fingerprint(), choice.copy(enabled = false).fingerprint())
    assertNotEquals(choice.fingerprint(), choice.copy(userId = 10).fingerprint())
  }

  @Test fun deepAndTrailingJsonIsNotNormalizedIntoANewPolicy() {
    val raw = "{\"Main\":{\"future\":" + "[".repeat(40) + "0" + "]".repeat(40) + "}}"
    assertNull(NavigationRuleOverlay.rewriteActivityRules(raw))
    assertNull(NavigationRuleOverlay.rewriteActivityRules("{} {}"))
    assertNull(NavigationRuleOverlay.rewriteActivityRules("{} trailing"))
    val quoted = JSONObject().put("Main", JSONObject().put("mode", 0).put("future", "[\"\\\\{}]"))
    assertNotNull(NavigationRuleOverlay.rewriteActivityRules(quoted.toString()))
  }

  @Test fun plainHandleStillShowsWhileAwaitingTheNextNativeSample() {
    fun over(color: Int, background: Int): Int {
      val alpha = color ushr 24
      return ((color and 255) * alpha + background * (255 - alpha) + 127) / 255
    }
    val light = plainGesturePaint(0x80ffffff.toInt())
    val dark = plainGesturePaint(0x66000000)
    assertEquals(128, over(light, 0))
    assertEquals(153, over(dark, 255))
    assertEquals(207, over(light, 255))
    assertEquals(48, over(dark, 0))
    for (color in listOf(0x00000000, 0x00ffffff, 0xffffffff.toInt(), 0xff888888.toInt(), 0x80ff0000.toInt(), 0x80654321.toInt())) {
      assertEquals(color, plainGesturePaint(color))
    }
  }

  @Test fun hideHandleOnLauncherDefaultsOffAndDoesNotChangeSystemServerFingerprint() {
    val base = NavigationBackdropChoice(enabled = true, packages = setOf("one.app"), glassHandle = true)
    assertFalse(base.hideHandleOnLauncher)
    assertFalse(NavigationBackdropPreferences.read(null).hideHandleOnLauncher)
    val hidden = base.copy(hideHandleOnLauncher = true)
    assertEquals(base.fingerprint(), hidden.fingerprint())
    assertNotEquals(base, hidden)
  }

  @Test fun launcherHandleHideAppliesStrictlyToSystemLauncherHomeScene() {
    assertFalse(
      shouldHideGestureHandleOnLauncher(
        hideEnabled = false,
        barPackageKnown = true,
        foregroundBarPackage = SYSTEM_LAUNCHER_PACKAGE,
        imeManagedBar = false,
        topPackageName = SYSTEM_LAUNCHER_PACKAGE,
        topActivityClassName = SYSTEM_LAUNCHER_HOME_ACTIVITY,
      ),
    )
    assertTrue(
      shouldHideGestureHandleOnLauncher(
        hideEnabled = true,
        barPackageKnown = true,
        foregroundBarPackage = SYSTEM_LAUNCHER_PACKAGE,
        imeManagedBar = false,
        topPackageName = SYSTEM_LAUNCHER_PACKAGE,
        topActivityClassName = SYSTEM_LAUNCHER_HOME_ACTIVITY,
      ),
    )
    // WMS can switch bar ownership to com.miui.home slightly before AMS updates topActivity.
    assertTrue(
      shouldHideGestureHandleOnLauncher(
        hideEnabled = true,
        barPackageKnown = true,
        foregroundBarPackage = SYSTEM_LAUNCHER_PACKAGE,
        imeManagedBar = false,
        topPackageName = "os.kei.hyper.home",
        topActivityClassName = "os.kei.hyper.home.LauncherEntry",
      ),
    )
    // Launcher settings / sub-activities inside com.miui.home keep the gesture handle visible.
    assertFalse(
      shouldHideGestureHandleOnLauncher(
        hideEnabled = true,
        barPackageKnown = true,
        foregroundBarPackage = SYSTEM_LAUNCHER_PACKAGE,
        imeManagedBar = false,
        topPackageName = SYSTEM_LAUNCHER_PACKAGE,
        topActivityClassName = "com.miui.home.settings.MiuiHomeSettingActivity",
      ),
    )
    // Any other app always shows the gesture handle.
    assertFalse(
      shouldHideGestureHandleOnLauncher(
        hideEnabled = true,
        barPackageKnown = true,
        foregroundBarPackage = "os.kei.hyper.home",
        imeManagedBar = false,
        topPackageName = SYSTEM_LAUNCHER_PACKAGE,
        topActivityClassName = SYSTEM_LAUNCHER_HOME_ACTIVITY,
      ),
    )
    // IME active over launcher never suppresses the handle.
    assertFalse(
      shouldHideGestureHandleOnLauncher(
        hideEnabled = true,
        barPackageKnown = true,
        foregroundBarPackage = null,
        imeManagedBar = true,
        topPackageName = SYSTEM_LAUNCHER_PACKAGE,
        topActivityClassName = SYSTEM_LAUNCHER_HOME_ACTIVITY,
      ),
    )
    assertFalse(
      shouldHideGestureHandleOnLauncher(
        hideEnabled = true,
        barPackageKnown = true,
        foregroundBarPackage = SYSTEM_LAUNCHER_PACKAGE,
        imeManagedBar = false,
        topPackageName = SYSTEM_LAUNCHER_PACKAGE,
        topActivityClassName = SYSTEM_LAUNCHER_HOME_ACTIVITY,
        imeVisible = true,
      ),
    )
    // Before the first bar attribute event (e.g. API 102 hot reload while on Home), use topActivity.
    assertTrue(
      shouldHideGestureHandleOnLauncher(
        hideEnabled = true,
        barPackageKnown = false,
        foregroundBarPackage = null,
        imeManagedBar = false,
        topPackageName = SYSTEM_LAUNCHER_PACKAGE,
        topActivityClassName = SYSTEM_LAUNCHER_HOME_ACTIVITY,
      ),
    )
    assertFalse(
      shouldHideGestureHandleOnLauncher(
        hideEnabled = true,
        barPackageKnown = false,
        foregroundBarPackage = null,
        imeManagedBar = false,
        topPackageName = SYSTEM_LAUNCHER_PACKAGE,
        topActivityClassName = "com.miui.home.settings.MiuiHomeSettingActivity",
      ),
    )
    assertFalse(
      shouldHideGestureHandleOnLauncher(
        hideEnabled = true,
        barPackageKnown = false,
        foregroundBarPackage = null,
        imeManagedBar = false,
        topPackageName = "os.kei.hyper.home",
        topActivityClassName = "os.kei.hyper.home.LauncherEntry",
      ),
    )
  }

  @Test fun primaryDisplaySystemBarIdAcceptsHyperOsMultiStatusBarBit() {
    assertTrue(isPrimaryDisplaySystemBarId(0))
    assertTrue(isPrimaryDisplaySystemBarId(1 shl 24))
    assertFalse(isPrimaryDisplaySystemBarId(1))
    assertFalse(isPrimaryDisplaySystemBarId((1 shl 24) or 1))
    assertFalse(isPrimaryDisplaySystemBarId(2 shl 24))
    assertFalse(isPrimaryDisplaySystemBarId(-1))
  }

  @Test fun resultsAreScopedByUserAndPackageAndExpireAfterThirtySeconds() {
    var now = 100L
    val cache = NavigationResolutionCache { now }
    assertEquals("home", cache.resolve(0, null) { "home" })
    assertEquals("work-home", cache.resolve(10, null) { "work-home" })
    assertNull(cache.resolve(0, "app") { null })
    assertEquals("work-app", cache.resolve(10, "app") { "work-app" })
    now += 29_999
    assertEquals("home", cache.resolve(0, null) { error("early expiry") })
    assertNull(cache.resolve(0, "app") { error("uncached absence") })
    now++
    assertEquals("new-home", cache.resolve(0, null) { "new-home" })
    assertEquals("new-app", cache.resolve(0, "app") { "new-app" })
  }

  @Test fun evictsLeastRecentlyUsedAndClearDropsInFlightLookups() {
    val cache = NavigationResolutionCache { 0L }
    repeat(64) { cache.resolve(0, "app$it") { "old" } }
    cache.resolve(0, "app0") { error("early eviction") }
    cache.resolve(0, null) { "home" }
    assertEquals("old", cache.resolve(0, "app0") { error("evicted recent entry") })
    assertEquals("new", cache.resolve(0, "app1") { "new" })
    cache.resolve(10, null) { cache.clear(); "retired" }
    assertEquals("fresh", cache.resolve(10, null) { "fresh" })
    assertEquals("fresh", cache.resolve(0, null) { "fresh" })
  }
}
