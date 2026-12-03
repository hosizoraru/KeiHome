package os.kei.hyper.home.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.nav.runtime.NavChange
import top.yukonga.miuix.kmp.nav.transition.NavRole
import top.yukonga.miuix.kmp.symbol.SymbolWeights

class Os4ChromePrimitivesTest {
  @Test
  fun cachedImageVectorReusesInstanceForSameSymbolAndParameters() {
    val first = MiuixIcons.Symbol.HomeScreen.toCachedImageVector()
    val second = MiuixIcons.Symbol.HomeScreen.toCachedImageVector()
    assertSame(first, second)
  }

  @Test
  fun cachedImageVectorSeparatesDistinctSymbolsWeightsAndSizes() {
    val homeDefault = MiuixIcons.Symbol.HomeScreen.toCachedImageVector()
    val settingsDefault = MiuixIcons.Symbol.Settings.toCachedImageVector()
    val homeLight = MiuixIcons.Symbol.HomeScreen.toCachedImageVector(weight = SymbolWeights.Light)
    val homeSmall = MiuixIcons.Symbol.HomeScreen.toCachedImageVector(defaultSize = 20.dp)

    assertNotSame(homeDefault, settingsDefault)
    assertNotSame(homeDefault, homeLight)
    assertNotSame(homeDefault, homeSmall)
  }

  @Test fun coldStartAndIdleStandaloneNeverSeedHidden() {
    assertFalse(shouldSeedNavChromeEntry(isCurrentDestination = true, isRunning = false, change = NavChange.None))
    assertFalse(shouldSeedNavChromeEntry(isCurrentDestination = true, isRunning = false, change = null))
    assertFalse(shouldSeedNavChromeEntry(isCurrentDestination = true, isRunning = true, change = NavChange.None))
    assertFalse(shouldSeedNavChromeEntry(isCurrentDestination = false, isRunning = true, change = NavChange.Push))
  }

  @Test fun enteringOrRestoredDestinationDuringTransitionSeedsHiddenForBloom() {
    assertTrue(shouldSeedNavChromeEntry(isCurrentDestination = true, isRunning = true, change = NavChange.Push))
    assertTrue(shouldSeedNavChromeEntry(isCurrentDestination = true, isRunning = true, change = NavChange.Pop))
    assertTrue(shouldSeedNavChromeEntry(isCurrentDestination = true, isRunning = true, change = NavChange.Replace))
  }

  @Test fun gestureDissolveAppliesOnlyToOutgoingSwipeProgress() {
    assertEquals(0f, navBottomBarGestureDissolveFraction(NavRole.Top, 0.5f), 0.0001f)
    assertEquals(0f, navBottomBarGestureDissolveFraction(NavRole.Covered, 0.5f), 0.0001f)
    assertEquals(0f, navBottomBarGestureDissolveFraction(NavRole.Incoming, 0.5f), 0.0001f)
    assertEquals(0f, navBottomBarGestureDissolveFraction(NavRole.Outgoing, null), 0.0001f)
    assertEquals(0f, navBottomBarGestureDissolveFraction(NavRole.Outgoing, 0f), 0.0001f)
    assertEquals(0.5f, navBottomBarGestureDissolveFraction(NavRole.Outgoing, 0.275f), 0.001f)
    assertEquals(1f, navBottomBarGestureDissolveFraction(NavRole.Outgoing, 0.8f), 0.0001f)
  }

  @Test fun lightModeClampsBrightAccentsToReadableInkContrast() {
    val brightSeeds = listOf(
      Color(0xFF34C759), // iOS green
      Color(0xFF2CB5AC), // pastel teal
      Color(0xFFC8A654), // pale gold
      Color(0xFFFF9500), // bright orange
      Color(0xFFFCD231), // bright yellow
      Color(0xFFE95C88), // pastel pink
      Color(0xFF3193FB), // bright blue
      Color(0xFFEAF2FF), // pale wallpaper swatch
    )
    brightSeeds.forEach { seed ->
      val ink = os4ReadableAccent(seed, dark = false)
      assertTrue(
        "Expected light-mode ink luminance <= 0.145 for $seed, got ${ink.luminance()}",
        ink.luminance() <= 0.146f,
      )
    }
  }

  @Test fun darkModeLiftsDarkAccentsToReadableInkContrast() {
    val darkSeeds = listOf(
      Color(0xFF0D5BD9),
      Color(0xFF16743B),
      Color(0xFF7A5700),
      Color(0xFF1E2026),
    )
    darkSeeds.forEach { seed ->
      val ink = os4ReadableAccent(seed, dark = true)
      assertTrue(
        "Expected dark-mode ink luminance >= 0.29 for $seed, got ${ink.luminance()}",
        ink.luminance() >= 0.29f,
      )
    }
  }

  @Test fun cjkVisualWeightMatchesLatinEquivalent() {
    val zh = "图标包未覆盖系统应用时，可按应用名称查找相应图标。调整后需更新并应用图标包。"
    val en = "For system apps not covered by the pack, try finding a matching icon by app name. Update and apply the pack after changing."
    val zhUnits = explanationVisualUnits(zh)
    val enUnits = explanationVisualUnits(en)
    assertTrue("Expected zh units ($zhUnits) > raw length (${zh.length})", zhUnits > zh.length)
    assertFalse(shouldUseSheetForExplanation(zh, Os4InfoPresentation.Auto))
    assertFalse(shouldUseSheetForExplanation(en, Os4InfoPresentation.Auto))
    assertTrue("Expected en units ($enUnits) <= 220", enUnits <= 220)
  }

  @Test fun autoPresentationRoutesShortAndMediumTipsToPopupAndLongGuidesToSheet() {
    val shortZh = "图标包没有适配微博轻享版时，使用微博的图标。已设为保留原始图标的应用仍使用原图标。"
    val mediumZh = "为可适配的普通图标生成一张深色图片，减轻桌面启动动画的负担。切到浅色模式后这些图标仍为深色，日历和时钟保留各自的外观切换与动画。更改后需重新生成并应用。"
    val longSingleZh = "系统切换深浅色时换用预先生成的浅色或深色图标，不再为每个图标加载动态配置。打开应用更流畅，切换时保持桌面当前页和已打开的应用。导入后桌面会在后台重新加载一次即生效；之后每次切换，抽屉图标在下次息屏时更新。"
    val multiParagraphZh = "使用已应用到系统的图标方案，遵循自定义图标与保留原图规则。\n\n仅补全未提供图标的纯色系统启动页，不替换应用自带图标。\n\n关闭后下次冷启动恢复系统行为。"
    val compactThreeLinePopup = "ColorOS 灵感\n\n全部应用\n\n预览仅展示已解析结果。"

    assertFalse(shouldUseSheetForExplanation(shortZh, Os4InfoPresentation.Auto))
    assertFalse(shouldUseSheetForExplanation(mediumZh, Os4InfoPresentation.Auto))
    assertFalse(shouldUseSheetForExplanation(compactThreeLinePopup, Os4InfoPresentation.Auto))
    assertTrue(shouldUseSheetForExplanation(longSingleZh, Os4InfoPresentation.Auto))
    assertTrue(shouldUseSheetForExplanation(multiParagraphZh, Os4InfoPresentation.Auto))

    // Explicit overrides always win when there are no links.
    assertFalse(shouldUseSheetForExplanation(multiParagraphZh, Os4InfoPresentation.Popup))
    assertTrue(shouldUseSheetForExplanation(shortZh, Os4InfoPresentation.Sheet))
    // Interactive links always escalate to a bottom sheet so action rows fit cleanly.
    assertTrue(shouldUseSheetForExplanation(shortZh, Os4InfoPresentation.Auto, hasLinks = true))
    assertTrue(shouldUseSheetForExplanation(shortZh, Os4InfoPresentation.Popup, hasLinks = true))
  }

  @Test fun shortTwoSentenceTipsStayCohesiveWithoutOverBulleting() {
    val shortZh = "图标包未覆盖系统应用时，可按应用名称查找相应图标。调整后需更新并应用图标包。"
    val items = parseOs4ExplanationItems(shortZh)
    assertEquals(listOf(shortZh), items)
  }

  @Test fun multiSentenceDenseCopySplitsIntoScannablePointsAndProtectsPeriods() {
    val denseEn = "Uses version 18.01.07 rules (e.g. com.miui.home layers). Preserves dynamic clocks and calendars. Reapply the icon pack after changing."
    val items = parseOs4ExplanationItems(denseEn)
    assertEquals(
      listOf(
        "Uses version 18.01.07 rules (e.g. com.miui.home layers).",
        "Preserves dynamic clocks and calendars.",
        "Reapply the icon pack after changing.",
      ),
      items,
    )
  }

  @Test fun ultraShortStubsMergeIntoNeighboringBullet() {
    val withStub = "减小生成包体积，新装应用后可能需更新。默认关闭。为保持离线覆盖完整，原生导入资源不会裁剪，重新生成后即生效。"
    val items = parseOs4ExplanationItems(withStub)
    assertEquals(2, items.size)
    assertTrue(items.first().contains("默认关闭。"))
  }

  @Test fun explicitParagraphsArePreserved() {
    val text = "第一段规则说明。\n\n第二段注意事项。"
    assertEquals(listOf("第一段规则说明。", "第二段注意事项。"), parseOs4ExplanationItems(text))
  }
}
