package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import os.kei.hyper.home.data.MonetActionStatus
import os.kei.hyper.home.data.MonetCustomization
import os.kei.hyper.home.data.MonetIconRole
import os.kei.hyper.home.data.MonetPaletteSnapshot
import os.kei.hyper.home.data.MonetPaletteFamily
import os.kei.hyper.home.data.MonetPaletteSource
import os.kei.hyper.home.data.MonetReadState
import os.kei.hyper.home.data.MonetSchemeStyle
import os.kei.hyper.home.data.MonochromeIconSettings
import os.kei.hyper.home.data.WallpaperColorSnapshot
import os.kei.hyper.home.ui.components.KeiHomeIconButton
import os.kei.hyper.home.ui.components.KeiHomeScaffold
import os.kei.hyper.home.ui.components.LocalOs4GlassSurface
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4FilterChip
import os.kei.hyper.home.ui.components.Os4NavigationRow
import os.kei.hyper.home.ui.components.Os4ViewTabs
import os.kei.hyper.home.ui.components.os4Clickable
import os.kei.hyper.home.ui.components.toCachedImageVector
import os.kei.hyper.home.ui.theme.KeiHomeTheme
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import os.kei.hyper.home.R

class GlassInteractionsUiTest {
  @get:Rule(order = 0) val foregroundHost = ForegroundComposeHostRule()
  @get:Rule(order = 1) val compose = createComposeRule()

  @Test fun inlineTabsRemainDrawableInsideTheRecordedPage() {
    compose.setContent {
      KeiHomeTheme {
        val backdrop = rememberLayerBackdrop()
        KeiHomeScaffold(backdrop = backdrop) {
          Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
            Os4ViewTabs(listOf("Light", "Dark", "Compare"), 2, {},
              Modifier.testTag("recorded.tabs"))
          }
        }
      }
    }
    val image = compose.onNodeWithTag("recorded.tabs").captureToImage()
    assertTrue(image.width > 0 && image.height > 0)
  }

  @Test fun switchingMonetStyleDisablesApplyWithoutShowingMissingSeed() {
    val seed = 0xff445577.toInt()
    val emptyPalette = MonetPaletteSource("empty", MonetReadState.NOT_PROVIDED, emptyList())
    val snapshot = MonetPaletteSnapshot(
      source = null, style = null,
      wallpaper = WallpaperColorSnapshot(MonetReadState.AVAILABLE, listOf(seed)),
      launcherPalette = emptyPalette, frameworkPalette = emptyPalette,
      monochrome = MonochromeIconSettings(enabled = true, colorArgb = null),
    )
    var style by mutableStateOf<MonetSchemeStyle?>(null)
    var current by mutableStateOf<MonetPaletteSnapshot?>(snapshot)
    var submitted by mutableStateOf<MonetCustomization?>(null)
    val states = mutableListOf<MonetApplyUiState>()
    compose.setContent {
      MonetPicker(snapshot = current, readFailed = false, actionAvailable = true,
        actionStatus = MonetActionStatus.APPLIED, submittedChoice = submitted, preferredStyle = style,
        familiesExpanded = true, onFamiliesExpandedChange = {},
        iconsExpanded = true, onIconsExpandedChange = {},
      ) { apply, _, _ -> SideEffect { states += apply } }
    }
    compose.waitUntil(5_000) { compose.runOnIdle { states.lastOrNull()?.enabled == true } }
    for (target in listOf(MonetSchemeStyle.COLOROS_INSPIRATION, null)) {
      val expectedStyle = target ?: MonetSchemeStyle.TONAL_SPOT
      compose.runOnIdle {
        states.clear()
        style = target
        current = snapshot.copy(customization = MonetCustomization(style = expectedStyle))
        submitted = MonetCustomization(style = if (target == null) MonetSchemeStyle.COLOROS_INSPIRATION
          else MonetSchemeStyle.TONAL_SPOT)
      }
      compose.waitUntil(5_000) {
        compose.runOnIdle { states.lastOrNull()?.let { it.choice.style == expectedStyle && it.enabled } == true }
      }
      compose.runOnIdle {
        assertTrue(states.any { !it.enabled && it.notice == null })
        assertTrue(states.all { it.notice == null })
      }
    }
    compose.runOnIdle { submitted = current?.customization }
    compose.runOnIdle { assertEquals(R.string.monet_action_applied, states.last().notice) }
    compose.runOnIdle { current = null }
    compose.runOnIdle { assertEquals(R.string.monet_seed_waiting, states.last().notice) }
  }

  @Test fun expandedMonetFamiliesAndRolesNeverOverlapAtLargeFont() {
    var familiesExpanded by mutableStateOf(true)
    var iconsExpanded by mutableStateOf(true)
    val palette = MonetPaletteFamily.entries.flatMap { family ->
      (0..100).map { tone -> "${family.key}$tone" to 0xff445577.toInt() }
    }.toMap()
    compose.setContent {
      CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
        KeiHomeTheme {
          KeiHomeScaffold(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
              MonetAdvancedColors(MonetCustomization(), 0xff445577.toInt(), palette, enabled = true,
                familiesExpanded = familiesExpanded, onFamiliesExpandedChange = { familiesExpanded = it },
                iconsExpanded = iconsExpanded, onIconsExpandedChange = { iconsExpanded = it }, onChange = {})
            }
          }
        }
      }
    }
    assertOrdered(MonetPaletteFamily.entries.map { "monet.custom.family.${it.name}" })
    assertOrdered(listOf("monet.custom.backgroundFamily") +
      MonetIconRole.entries.map { "monet.custom.role.${it.name}" })
    compose.onNodeWithTag("monet.custom.palettes").performClick()
    compose.onNodeWithTag("monet.custom.family.PRIMARY").assertDoesNotExist()
    compose.onNodeWithTag("monet.custom.icons").performScrollTo().performClick()
    compose.onNodeWithTag("monet.custom.backgroundFamily").assertDoesNotExist()
    compose.onNodeWithTag("monet.custom.icons").performScrollTo().performClick()
    compose.onNodeWithTag("monet.custom.backgroundFamily").assertExists()
    compose.onNodeWithTag("monet.custom.family.PRIMARY").assertDoesNotExist()
  }

  @Test fun sheetTabsPreserveSelectionAndBackDismissesWithoutInvokingAnAction() {
    var visible by mutableStateOf(true)
    var selected by mutableIntStateOf(0)
    var dismissals = 0
    var finished = 0
    val host = Os4NavigationTestHost()
    compose.setContent {
      host.Provide {
        KeiHomeTheme {
          KeiHomeScaffold(Modifier.fillMaxSize()) {
            Os4DetailsSheet(visible, { dismissals++; visible = false }, title = "Preview",
              modifier = Modifier.testTag("glass.details"), onDismissFinished = { finished++ }) {
              Os4ViewTabs(listOf("Compare", "Light", "Dark"), selected, { selected = it })
              Text("Mode $selected", Modifier.testTag("glass.details.mode"))
            }
          }
        }
      }
    }
    compose.onNodeWithText("Dark").performClick().assertIsSelected()
    compose.runOnIdle { assertEquals(2, selected) }
    compose.runOnIdle { host.completeBack() }
    compose.waitForIdle()
    compose.runOnIdle {
      assertEquals(1, dismissals)
      assertEquals(1, finished)
      assertEquals(2, selected)
    }
    compose.onNodeWithTag("glass.details").assertDoesNotExist()
  }

  @Test fun reopeningASheetDuringExitCancelsTheOldCompletion() {
    var visible by mutableStateOf(true)
    var dismissals = 0
    var finished = 0
    val host = Os4NavigationTestHost()
    compose.setContent {
      host.Provide {
        KeiHomeTheme {
          KeiHomeScaffold(Modifier.fillMaxSize()) {
            Os4DetailsSheet(visible, { dismissals++; visible = false }, title = "Preview",
              modifier = Modifier.testTag("glass.details"), onDismissFinished = { finished++ }) {
              Text("Retained preview")
            }
          }
        }
      }
    }
    compose.onNodeWithText("Retained preview").assertIsDisplayed()
    val openBounds = compose.onNodeWithTag("glass.details").getUnclippedBoundsInRoot()
    compose.mainClock.autoAdvance = false
    // Back requests dismissal only after sliding off-screen; use the wrapper's immediate dismissal.
    compose.onNodeWithTag("glass.details").performSemanticsAction(SemanticsActions.Dismiss) { dismiss ->
      dismiss().let { }
    }
    compose.mainClock.advanceTimeBy(80)
    compose.runOnIdle {
      assertTrue("Dismissal must start before reopening", !visible)
      assertEquals(1, dismissals)
      assertEquals("Native exit must still be running before reopening", 0, finished)
    }
    val exitingBounds = compose.onNodeWithTag("glass.details").getUnclippedBoundsInRoot()
    assertTrue("The sheet must move before interrupting its exit", exitingBounds.top > openBounds.top)
    compose.runOnIdle { visible = true }
    compose.mainClock.advanceTimeBy(1_000)
    compose.runOnIdle { assertEquals(1, dismissals); assertEquals(0, finished) }
    compose.onNodeWithText("Retained preview").assertIsDisplayed()
    compose.mainClock.autoAdvance = true
    compose.runOnIdle { host.completeBack() }
    compose.waitForIdle()
    compose.runOnIdle { assertEquals(2, dismissals); assertEquals(1, finished) }
    compose.onNodeWithTag("glass.details").assertDoesNotExist()
  }

  private fun assertOrdered(tags: List<String>) {
    compose.waitForIdle()
    val bounds = tags.map { compose.onNodeWithTag(it).getUnclippedBoundsInRoot() }
    bounds.zipWithNext().forEachIndexed { index, (first, second) ->
      assertTrue("${tags[index]} overlaps ${tags[index + 1]}: $first / $second",
        first.bottom > first.top && first.bottom <= second.top)
    }
  }

  @Test fun pressCancellationAndDisabledSurfacesNeverInvokeTheAction() {
    var enabled by mutableStateOf(true)
    var actions = 0
    compose.setContent {
      KeiHomeTheme {
        Box(Modifier.size(100.dp).os4Clickable(enabled = enabled, role = Role.Button) { actions++ }
          .testTag("glass.press")) { Text("Action") }
      }
    }
    compose.onNodeWithTag("glass.press").performTouchInput {
      down(center)
      moveTo(Offset(-100f, -100f))
      up()
    }
    compose.runOnIdle { assertEquals(0, actions) }
    compose.onNodeWithTag("glass.press").performClick()
    compose.runOnIdle { assertEquals(1, actions); enabled = false }
    compose.onNodeWithTag("glass.press").assertIsNotEnabled().performTouchInput { click(center) }
    compose.runOnIdle { assertEquals(1, actions) }
  }

  @Test fun cardRowsPreserveFullBleedBoundsWhilePressedAndChipsHonorClickState() {
    var rowClicks = 0
    var sheetOptionClicks = 0
    var chipClicks = 0
    var pillClicks = 0
    var cardClicks = 0
    var chipEnabled by mutableStateOf(true)
    compose.setContent {
      KeiHomeTheme {
        Column(Modifier.fillMaxSize()) {
          Card(Modifier.fillMaxWidth().testTag("press.nav-card"), insideMargin = PaddingValues(0.dp)) {
            Os4NavigationRow(
              title = "Wallpaper",
              summary = "Dimming and pairs",
              icon = MiuixIcons.Symbol.Info.toCachedImageVector(),
              tint = Os4BadgePalette.Blue,
              modifier = Modifier.testTag("press.nav-row"),
              onClick = { rowClicks++ },
            )
          }
          GlassCard(Modifier.fillMaxWidth().testTag("press.glass-card"), insideMargin = PaddingValues(0.dp)) {
            BasicComponent(
              title = "Keep current pair",
              summary = "Selected for this mode",
              onClick = { sheetOptionClicks++ },
              modifier = Modifier.testTag("press.glass-row"),
            )
          }
          Os4FilterChip(
            label = "Enabled",
            selected = true,
            enabled = chipEnabled,
            onClick = { chipClicks++ },
            modifier = Modifier.testTag("press.chip"),
          )
          MetadataPill(
            label = "abc1234",
            color = Os4BadgePalette.Blue,
            modifier = Modifier.testTag("press.pill"),
            onClick = { pillClicks++ },
          )
          Card(
            modifier = Modifier.fillMaxWidth().testTag("press.sink-card"),
            insideMargin = PaddingValues(12.dp),
            pressFeedbackType = PressFeedbackType.Sink,
            showIndication = true,
            onClick = { cardClicks++ },
          ) {
            Text("Standalone card")
          }
        }
      }
    }
    val navCardBounds = compose.onNodeWithTag("press.nav-card").getUnclippedBoundsInRoot()
    val glassCardBounds = compose.onNodeWithTag("press.glass-card").getUnclippedBoundsInRoot()
    compose.onNodeWithTag("press.nav-row").performTouchInput { down(center) }
    compose.waitForIdle()
    val navRowPressedBounds = compose.onNodeWithTag("press.nav-row").getUnclippedBoundsInRoot()
    assertEquals(navCardBounds.left, navRowPressedBounds.left)
    assertEquals(navCardBounds.right, navRowPressedBounds.right)
    compose.onNodeWithTag("press.nav-row").performTouchInput { up() }

    compose.onNodeWithTag("press.glass-row").performTouchInput { down(center) }
    compose.waitForIdle()
    val glassRowPressedBounds = compose.onNodeWithTag("press.glass-row").getUnclippedBoundsInRoot()
    assertEquals(glassCardBounds.left, glassRowPressedBounds.left)
    assertEquals(glassCardBounds.right, glassRowPressedBounds.right)
    compose.onNodeWithTag("press.glass-row").performTouchInput { up() }

    compose.onNodeWithTag("press.chip").performClick()
    compose.onNodeWithTag("press.pill").performClick()
    compose.onNodeWithTag("press.sink-card").performClick()
    compose.runOnIdle {
      assertEquals(1, rowClicks)
      assertEquals(1, sheetOptionClicks)
      assertEquals(1, chipClicks)
      assertEquals(1, pillClicks)
      assertEquals(1, cardClicks)
      chipEnabled = false
    }
    compose.onNodeWithTag("press.chip").assertIsNotEnabled().performTouchInput { click(center) }
    compose.runOnIdle { assertEquals(1, chipClicks) }
  }

  @Test fun sheetHeaderActionsUseGlassToolbarSizingAndExposeGlassSurfaceContext() {
    var visible by mutableStateOf(true)
    var selected by mutableIntStateOf(0)
    var refreshes = 0
    var inGlassSurface = false
    val host = Os4NavigationTestHost()
    compose.setContent {
      host.Provide {
        KeiHomeTheme {
          val backdrop = rememberLayerBackdrop()
          KeiHomeScaffold(Modifier.fillMaxSize(), backdrop = backdrop) {
            Box(Modifier.fillMaxSize().layerBackdrop(backdrop))
            Os4DetailsSheet(
              show = visible,
              onDismissRequest = { visible = false },
              title = "Presets",
              modifier = Modifier.testTag("glass.sheet.header"),
              endAction = {
                KeiHomeIconButton(onClick = { refreshes++ }, modifier = Modifier.testTag("sheet.header.refresh")) {
                  Text("R")
                }
              },
              headerBottomContent = {
                Os4ViewTabs(listOf("Light", "Dark"), selected, { selected = it },
                  Modifier.testTag("sheet.header.tabs"))
              },
            ) {
              inGlassSurface = LocalOs4GlassSurface.current
              Text("Option $selected", Modifier.testTag("sheet.body.value"))
            }
          }
        }
      }
    }
    compose.onNodeWithTag("sheet.header.refresh").assertWidthIsEqualTo(40.dp).assertHeightIsEqualTo(40.dp).performClick()
    compose.onNodeWithText("Dark").performClick().assertIsSelected()
    compose.runOnIdle {
      assertEquals(1, refreshes)
      assertEquals(1, selected)
      assertTrue("Sheet content must observe LocalOs4GlassSurface", inGlassSurface)
    }
    compose.runOnIdle { host.completeBack() }
    compose.waitForIdle()
    compose.onNodeWithTag("glass.sheet.header").assertDoesNotExist()
  }
}
