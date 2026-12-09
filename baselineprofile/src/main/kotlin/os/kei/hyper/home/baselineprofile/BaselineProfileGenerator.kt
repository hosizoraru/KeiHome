package os.kei.hyper.home.baselineprofile

import android.os.SystemClock
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates KeiHome's Startup Profile and Baseline Profile using strictly read-only
 * navigation, scrolling, and sheet/subpage journeys so live device state stays intact.
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class BaselineProfileGenerator {

  @get:Rule
  val rule = BaselineProfileRule()

  private val packageName: String
    get() = InstrumentationRegistry.getArguments().getString("targetAppId")
      ?: "os.kei.hyper.home"

  @Test
  fun startup() {
    rule.collect(
      packageName = packageName,
      maxIterations = 3,
      stableIterations = 2,
      includeInStartupProfile = true,
    ) {
      pressHome()
      startActivityAndWait()
      ensureMainScreenReady()
      // HyperOS 4 sets dalvik.vm.ps-min-first-save-ms=8000; keep the process alive past 8s total before SIGUSR1.
      SystemClock.sleep(3_500)
    }
  }

  @Test
  fun userJourneys() {
    rule.collect(
      packageName = packageName,
      maxIterations = 3,
      stableIterations = 2,
      includeInStartupProfile = false,
    ) {
      pressHome()
      startActivityAndWait()
      ensureMainScreenReady()

      // Status tab: open Runtime detail sheet before scrolling it off-screen.
      val statusCard = device.findObject(
        By.pkg(packageName).text(Pattern.compile("Runtime|运行状态|動作状況")),
      )
      check(statusCard != null) { "Runtime status card not found on Status tab" }
      statusCard.click()
      device.waitForIdle()
      SystemClock.sleep(350)
      device.pressBack()
      device.waitForIdle()
      scrollVertical(down = true)
      scrollVertical(down = false)

      selectTab("Apps|应用|アプリ")
      SystemClock.sleep(400)
      scrollVertical(down = true, steps = 16)
      scrollVertical(down = false, steps = 16)

      selectTab("Icon packs|图标包|アイコン")
      scrollVertical(down = true)
      scrollVertical(down = false)
      openAndReturn(Pattern.compile("Available icon packs|可用图标包|利用可能なパック"))

      selectTab("Home|桌面|ホーム")
      scrollVertical(down = true)
      scrollVertical(down = false)
      val darkMode = Pattern.compile("Dark mode settings|深色模式设置|ダークモード設定")
      findOrScrollDown(darkMode).click()
      awaitSubpageBackButton("Dark mode settings")
      openAndReturn(Pattern.compile("Wallpaper|壁纸|壁紙"),
        Pattern.compile("Dim wallpaper in Dark mode|深色模式下调暗壁纸|ダークモードで壁紙を暗くする"))
      openAndReturn(Pattern.compile("Desktop icons and badges|桌面图标与角标|ホームアイコンとバッジ"),
        Pattern.compile("Dim desktop icons in dark mode|深色模式下调暗桌面图标|ダークモードでホームアイコンを暗くする"))
      openAndReturn(Pattern.compile("App launch|应用启动|アプリの起動"),
        Pattern.compile("Adapt splash backgrounds|启动遮罩夜间适配|起動画面の夜間対応"))
      device.pressBack()
      device.waitForIdle()

      selectTab("Settings|设置|設定")
      scrollVertical(down = true)
      scrollVertical(down = false)
      openAndReturn(Pattern.compile("Release notes|更新日志|更新履歴"))
      openAboutAndNotices()
    }
  }

  private fun MacrobenchmarkScope.ensureMainScreenReady() {
    check(device.wait(Until.hasObject(By.pkg(packageName).depth(0)), 10_000)) {
      "Timed out waiting for $packageName window"
    }
    check(device.currentPackageName == packageName) {
      "Expected foreground package $packageName, got ${device.currentPackageName}"
    }
    device.waitForIdle()
    val hasBottomTab = findTab("Apps|应用|アプリ") != null ||
      device.wait(Until.hasObject(By.pkg(packageName).text(Pattern.compile("Settings|设置|設定"))), 5_000)
    check(hasBottomTab) {
      "MainScreen navigation is not visible; complete onboarding and dismiss any upgrade changelog sheet before collecting Baseline Profiles."
    }
  }

  private fun MacrobenchmarkScope.findTab(pattern: String): UiObject2? {
    val candidates = device.findObjects(By.pkg(packageName).text(Pattern.compile(pattern)))
    if (candidates.isEmpty()) return null
    val bottomBarTop = (device.displayHeight * 0.78f).toInt()
    val railRight = (device.displayWidth * 0.25f).toInt()
    return candidates.firstOrNull { it.visibleBounds.centerY() >= bottomBarTop }
      ?: candidates.firstOrNull { it.visibleBounds.centerX() <= railRight }
      ?: candidates.lastOrNull()
  }

  private fun MacrobenchmarkScope.selectTab(pattern: String) {
    check(device.currentPackageName == packageName) {
      "Expected foreground package $packageName before switching tab $pattern, got ${device.currentPackageName}"
    }
    device.wait(Until.hasObject(By.pkg(packageName).text(Pattern.compile(pattern))), 5_000)
    val tab = findTab(pattern)
    check(tab != null) { "Navigation tab matching '$pattern' not found" }
    tab.click()
    device.waitForIdle()
    // Let MainNavigation HorizontalPager animateScrollToPage settle before swiping/tapping.
    SystemClock.sleep(500)
    check(device.currentPackageName == packageName) {
      "Left $packageName after clicking tab '$pattern'"
    }
  }

  private fun MacrobenchmarkScope.findOrScrollDown(target: Pattern): UiObject2 {
    var entry = device.findObject(By.pkg(packageName).text(target))
    if (entry == null) {
      scrollVertical(down = true)
      entry = device.findObject(By.pkg(packageName).text(target))
    }
    check(entry != null) { "Expected target matching '${target.pattern()}' not found" }
    return entry
  }

  private fun MacrobenchmarkScope.awaitSubpageBackButton(label: String) {
    val opened = device.wait(
      Until.hasObject(By.pkg(packageName).desc(Pattern.compile("Back|返回|戻る"))),
      3_000,
    )
    check(opened) { "Expected subpage '$label' to open with a TopAppBar Back button" }
    device.waitForIdle()
    SystemClock.sleep(350)
  }

  private fun MacrobenchmarkScope.openAndReturn(target: Pattern, content: Pattern? = null) {
    check(device.currentPackageName == packageName) {
      "Expected foreground package $packageName before opening '${target.pattern()}'"
    }
    val entry = findOrScrollDown(target)
    entry.click()
    awaitSubpageBackButton(target.pattern())
    if (content != null) {
      check(device.wait(Until.hasObject(By.pkg(packageName).text(content)), 3_000)) {
        "Missing settings content for '${target.pattern()}'"
      }
    }
    scrollVertical(down = true)
    scrollVertical(down = false)
    device.pressBack()
    device.waitForIdle()
    SystemClock.sleep(500)
    check(device.currentPackageName == packageName) {
      "Left $packageName after returning from '${target.pattern()}'"
    }
  }

  private fun MacrobenchmarkScope.openAboutAndNotices() {
    check(device.currentPackageName == packageName) {
      "Expected foreground package $packageName before opening About"
    }
    val aboutEntry = findOrScrollDown(Pattern.compile("About|关于|このアプリについて"))
    aboutEntry.click()
    awaitSubpageBackButton("About")
    scrollVertical(down = true)
    val noticesEntry = findOrScrollDown(Pattern.compile("Open-source notices|开源组件声明|オープンソース表記"))
    noticesEntry.click()
    awaitSubpageBackButton("Open-source notices")
    scrollVertical(down = true)
    scrollVertical(down = false)
    device.pressBack()
    device.waitForIdle()
    SystemClock.sleep(500)
    device.pressBack()
    device.waitForIdle()
    SystemClock.sleep(500)
    check(device.currentPackageName == packageName) {
      "Left $packageName after returning from About -> Open-source notices"
    }
  }

  private fun MacrobenchmarkScope.scrollVertical(down: Boolean, steps: Int = 24) {
    if (device.currentPackageName != packageName) return
    val x = device.displayWidth / 2
    val startY = (device.displayHeight * if (down) 0.72f else 0.34f).toInt()
    val endY = (device.displayHeight * if (down) 0.34f else 0.72f).toInt()
    device.swipe(x, startY, x, endY, steps)
    device.waitForIdle()
    SystemClock.sleep(200)
  }
}
