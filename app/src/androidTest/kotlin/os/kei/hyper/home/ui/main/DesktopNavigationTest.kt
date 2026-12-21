package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.tencent.mmkv.MMKV
import java.util.UUID
import org.junit.After
import org.junit.Rule
import org.junit.Test
import os.kei.hyper.home.MainNavigation
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppLocalStorage
import os.kei.hyper.home.data.OnboardingPreferences
import os.kei.hyper.home.ui.theme.KeiHomeTheme
import top.yukonga.miuix.kmp.basic.Text

class DesktopNavigationTest {
  @get:Rule(order = 0) val foregroundHost = ForegroundComposeHostRule()
  @get:Rule(order = 1) val rule = createComposeRule()
  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  @Test fun navigationExperimentOpensFromCompactDesktopAndCanReturn() =
    navigationExperiment(wide = false)

  @Test fun navigationExperimentFitsWideContentAndCanReturn() =
    navigationExperiment(wide = true)

  private fun navigationExperiment(wide: Boolean) {
    store.complete()
    rule.setContent {
      androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(
          if (wide) 1f else androidx.compose.ui.platform.LocalDensity.current.density),
      ) {
        androidx.compose.foundation.layout.Box(
          androidx.compose.ui.Modifier.width(if (wide) 900.dp else 360.dp).height(800.dp),
        ) { KeiHomeTheme { MainNavigation(store) } }
      }
    }
    rule.onNode(hasText(context.getString(R.string.navigation_desktop)) and isSelectable()).performClick()
    waitForTag("desktop.settings")
    if (wide) rule.onNodeWithTag("adaptive.rail").assertIsDisplayed()
    else rule.onNodeWithTag("adaptive.rail").assertDoesNotExist()
    rule.onNodeWithTag("desktop.open.navigation").performScrollTo().performClick()
    waitForTag("desktop.page.navigation")
    rule.onNodeWithTag("nav-backdrop.enabled").performScrollTo().assertIsDisplayed()
    rule.onNodeWithText(context.getString(R.string.nav_backdrop_enable_summary)).assertIsDisplayed()
    rule.onNodeWithTag("nav-backdrop.status").performScrollTo().assertIsDisplayed()
    rule.onNodeWithTag("nav-backdrop.search").assertDoesNotExist()
    rule.onNodeWithTag("nav-backdrop.open.apps").performScrollTo().performClick()
    waitForTag("nav-backdrop.page.apps")
    if (wide) rule.onNodeWithTag("adaptive.rail").assertIsDisplayed()
    rule.onNodeWithTag("nav-backdrop.views").assertIsDisplayed()
    rule.onNode(hasTestTag("nav-backdrop.help") and
      hasAnyAncestor(hasTestTag("nav-backdrop.page.apps"))).assertDoesNotExist()
    rule.onNodeWithTag("nav-backdrop.filter").assertIsDisplayed()
    rule.onNodeWithTag("nav-backdrop.sort").assertIsDisplayed()
    rule.onNodeWithTag("nav-backdrop.open.search").performClick()
    rule.onNodeWithTag("nav-backdrop.search").performTextInput("com.mi.health")
    rule.onNodeWithTag("nav-backdrop.search").assertTextContains("com.mi.health")
    back("nav-backdrop.page.apps")
    waitForTag("desktop.page.navigation")
    rule.onNodeWithTag("nav-backdrop.help").performClick()
    waitForTag("nav-backdrop.help.sheet")
  }

  private val id = "desktop_nav_${UUID.randomUUID()}"
  private val store by lazy { OnboardingPreferences(context, id, existingConfiguration = false) }

  @After fun clean() {
    AppLocalStorage.open(context, id).close()
    MMKV.removeStorage(id)
  }

  private fun waitForTag(tag: String) {
    rule.waitUntil(10_000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    rule.waitForIdle()
    rule.mainClock.advanceTimeBy(1_000)
    rule.waitForIdle()
  }

  private fun back(pageTag: String? = null) {
    val label = hasContentDescription(context.getString(R.string.pack_back))
    val buttons = rule.onAllNodes(
      if (pageTag == null) label else label and hasAnyAncestor(hasTestTag(pageTag)))
    rule.waitUntil(10_000) {
      buttons.fetchSemanticsNodes().indices.count { buttons[it].isDisplayed() } == 1
    }
    val visible = buttons.fetchSemanticsNodes().indices.single { buttons[it].isDisplayed() }
    buttons[visible].performClick()
  }

  @Test fun categoriesShowOnlyTheirOwnControlsAndReturnToDesktop() {
    store.complete()
    rule.setContent { KeiHomeTheme { MainNavigation(store) } }
    val desktopTab = hasText(context.getString(R.string.navigation_desktop)) and isSelectable()
    rule.onNode(desktopTab).performClick()
    waitForTag("desktop.settings")
    rule.onNodeWithTag("dock-glass.switch").assertDoesNotExist()
    rule.onNodeWithTag("launcher-glass.style").assertDoesNotExist()
    rule.onNodeWithTag("theme-effects.switch").assertDoesNotExist()
    for (section in listOf("dock", "appearance", "icons")) {
      rule.onNodeWithTag("desktop.open.$section").performScrollTo().performClick()
      waitForTag("desktop.page.$section")
      rule.onNode(
        hasTestTag("status.overview.symbol") and
          hasAnyAncestor(hasTestTag("desktop.status.$section")),
        useUnmergedTree = true,
      ).assertWidthIsEqualTo(72.dp).assertHeightIsEqualTo(72.dp)
      when (section) {
        "dock" -> {
          rule.onNodeWithTag("desktop.status.dock").assertExists()
          rule.onNodeWithTag("dock-glass.switch").assertExists()
          rule.onNodeWithTag("launcher-glass.style").assertExists()
          rule.onNodeWithTag("search-glass.style").assertDoesNotExist()
        }
        "appearance" -> {
          rule.onNodeWithTag("desktop.status.appearance").assertExists()
          rule.onNodeWithTag("search-glass.style").assertDoesNotExist()
          rule.onNodeWithTag("search-capsule.mode").assertDoesNotExist()
          rule.onNodeWithTag("launcher-labels.mode").assertDoesNotExist()
          rule.onNodeWithTag("icon-shape.adaptive").assertDoesNotExist()
          rule.onNodeWithTag("small-folder.scale").assertDoesNotExist()
          rule.onNodeWithTag("drawer-bg.unlock-blur").assertDoesNotExist()
          rule.onNodeWithTag("launcher-glass.style").assertDoesNotExist()
          rule.onNodeWithTag("dock-glass.switch").assertDoesNotExist()
          val subpages = mapOf(
            AppearancePage.SEARCH to listOf("search-glass.style", "search-capsule.mode"),
            AppearancePage.LABELS to listOf("launcher-labels.mode"),
            AppearancePage.ICONS_FOLDERS to listOf("icon-shape.adaptive", "icon-shape.big", "small-folder.scale"),
            AppearancePage.DRAWER to listOf("drawer-bg.unlock-blur", "drawer-bg.radius"),
          )
          subpages.forEach { (subpage, tags) ->
            rule.onNodeWithTag("desktop.appearance.open.${subpage.route}").performScrollTo().performClick()
            waitForTag("desktop.page.appearance.${subpage.route}")
            rule.onNodeWithTag("desktop.status.appearance.${subpage.route}").assertExists()
            tags.forEach { rule.onNodeWithTag(it).performScrollTo().assertExists() }
            back("desktop.page.appearance.${subpage.route}")
            waitForTag("desktop.page.appearance")
          }
        }
        else -> {
          rule.onNodeWithTag("theme-effects.switch").assertExists()
          rule.onNodeWithTag("splash-appearance.switch").assertDoesNotExist()
          rule.onNodeWithTag("splash-icons.switch").assertExists()
          rule.onNodeWithTag("splash-icons.help.open").assertExists()
          rule.onNodeWithTag("dock-glass.switch").assertDoesNotExist()
        }
      }
      back()
      waitForTag("desktop.settings")
      rule.onNode(desktopTab).assertIsSelected()
    }
  }

  @Test fun scopePageContainsAuthorizationInformationWithoutFeatureControls() {
    store.complete()
    rule.setContent { KeiHomeTheme { MainNavigation(store) } }
    rule.onNode(hasText(context.getString(R.string.navigation_settings)) and isSelectable()).performClick()
    rule.onNodeWithText(context.getString(R.string.settings_hook_section)).performScrollTo().performClick()
    waitForTag("scope.page.summary")
    rule.onNodeWithTag("theme-effects.switch").assertDoesNotExist()
    rule.onNodeWithTag("splash-appearance.switch").assertDoesNotExist()
    rule.onNodeWithText(context.getString(R.string.scope_request)).assertDoesNotExist()
    rule.onNodeWithTag("scope.page.refresh").assertExists()
    back()
    rule.onNode(hasText(context.getString(R.string.navigation_settings)) and isSelectable()).assertIsSelected()
  }

  @Test fun wizardCanOpenACategoryAndReturnToTheSameStep() {
    store.visit(3)
    rule.setContent { KeiHomeTheme { MainNavigation(store) } }
    waitForTag("setup.page.3")
    rule.onNodeWithText(context.getString(R.string.setup_open_desktop)).performScrollTo().performClick()
    waitForTag("desktop.settings")
    rule.onNodeWithTag("desktop.open.dock").performScrollTo().performClick()
    waitForTag("desktop.page.dock")
    back()
    waitForTag("desktop.settings")
    back()
    rule.onNodeWithTag("setup.page.3").assertIsDisplayed()
  }

  @Test fun indicatorStopsAfterAcknowledgementFailureAndUnavailable() {
    val status = mutableStateOf(DesktopFeatureStatus.SAVING)
    rule.setContent { KeiHomeTheme {
      DesktopSettingProgress(status.value, tag = "operation.progress")
    } }
    rule.onNodeWithTag("operation.progress").assertExists()
    for (next in listOf(DesktopFeatureStatus.PENDING, DesktopFeatureStatus.ACCEPTED,
      DesktopFeatureStatus.SAVING, DesktopFeatureStatus.ERROR, DesktopFeatureStatus.UNAVAILABLE)) {
      rule.runOnIdle { status.value = next }
      if (next == DesktopFeatureStatus.PENDING || next == DesktopFeatureStatus.SAVING)
        rule.onNodeWithTag("operation.progress").assertExists()
      else rule.onNodeWithTag("operation.progress").assertDoesNotExist()
    }
  }

  @Test fun missingAcknowledgementTimesOutAndNewChoiceStartsANewWait() {
    val choice = mutableStateOf(0)
    rule.mainClock.autoAdvance = false
    try {
      rule.setContent { KeiHomeTheme {
        val status = rememberDesktopOperationStatus(DesktopFeatureStatus.PENDING, choice.value)
        Column {
          Text(status.name)
          DesktopSettingProgress(status, tag = "operation.progress")
        }
      } }
      rule.mainClock.advanceTimeByFrame()
      rule.onNodeWithTag("operation.progress").assertExists()
      rule.mainClock.advanceTimeBy(DESKTOP_OPERATION_TIMEOUT_MS + 100)
      rule.waitForIdle()
      rule.onNodeWithText(DesktopFeatureStatus.TIMED_OUT.name).assertExists()
      rule.onNodeWithTag("operation.progress").assertDoesNotExist()
      rule.runOnIdle { choice.value++ }
      rule.mainClock.advanceTimeByFrame()
      rule.onNodeWithText(DesktopFeatureStatus.PENDING.name).assertExists()
      rule.onNodeWithTag("operation.progress").assertExists()
    } finally {
      rule.mainClock.autoAdvance = true
    }
  }
}
