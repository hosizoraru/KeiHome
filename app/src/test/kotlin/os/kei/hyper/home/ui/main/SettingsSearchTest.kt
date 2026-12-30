package os.kei.hyper.home.ui.main

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {
  @Test fun matchesAllTermsIgnoringCaseAndWhitespace() {
    assertTrue(settingsQueryMatches("  monet  SYSTEM  ", "System Monet palette"))
    assertFalse(settingsQueryMatches("monet dark", "System Monet palette"))
    assertTrue(settingsQueryMatches("  ", "Any setting"))
  }

  @Test fun matchesLocalizedLabelsAndSummaries() {
    assertTrue(settingsQueryMatches("材质", "系统外观 保留系统材质效果"))
    assertTrue(settingsQueryMatches("外観", "システムの外観"))
    assertFalse(settingsQueryMatches("壁纸", "系统外观 保留系统材质效果"))
  }

  @Test fun launcherGlassSearchIncludesLocalizedWallpaperSchemesAndScope() {
    assertTrue(settingsQueryMatches("柔光 浅色壁纸", "系统外观 柔光玻璃质感 跟随壁纸 浅色壁纸方案 深色壁纸方案 Dock 搜索"))
    assertTrue(settingsQueryMatches("glass dark wallpaper", "System appearance Soft glass material Follow wallpaper Light wallpaper scheme Dark wallpaper scheme"))
    assertTrue(settingsQueryMatches("ガラス 明るい壁紙", "システムの外観 ソフトガラスの質感 壁紙に合わせる 明るい壁紙用の配色 暗い壁紙用の配色"))
    assertFalse(settingsQueryMatches("玻璃 性能", "系统外观 柔光玻璃质感 跟随壁纸 浅色壁纸方案 深色壁纸方案"))
  }

  @Test fun singleEntryIconMaskSearchMatchesLocalizedMaskKeywords() {
    assertTrue(settingsQueryMatches("图标遮罩", "图标包设置 图标遮罩 自动 统一 HyperOS 4 自定义遮罩"))
    assertTrue(settingsQueryMatches("icon mask", "Icon Pack Settings Icon mask Auto Uniform HyperOS 4 Custom"))
  }

  @Test fun floatingDockTriggerZoneSearchMatchesLocalizedKeywords() {
    assertTrue(settingsQueryMatches("小白条 两侧", "Dock 触发区域 小白条两侧 左右底角 竖屏 横屏"))
    assertTrue(settingsQueryMatches("trigger zone", "Dock Trigger zone Sides of pill Bottom corners Portrait Landscape"))
    assertTrue(settingsQueryMatches("トリガー バー", "Dock トリガー領域 バーの両側 左右の隅 縦向き 横向き"))
  }

  @Test fun padDockSpacingAndContentSearchMatchesLocalizedKeywords() {
    assertTrue(settingsQueryMatches("底部偏移", "Dock 尺寸与间距 底托留白 底部偏移 跟随系统"))
    assertTrue(settingsQueryMatches("bottom offset", "Dock Size and spacing Pill padding Bottom offset Follow system"))
    assertTrue(settingsQueryMatches("下端オフセット", "Dock サイズと間隔 ピルの余白 下端オフセット システムに従う"))
    assertTrue(settingsQueryMatches("平板样式 Dock 搜索", "桌面 Dock 平板样式 Dock 内容与快捷入口 搜索图标"))
    assertTrue(settingsQueryMatches("Home screen trigger zone", "Home screen Dock Pad-style Dock Trigger zone"))
    assertTrue(settingsQueryMatches("Padスタイル Dock 検索", "ホーム画面 Dock Padスタイル Dock 内容とショートカット 検索アイコン"))
    org.junit.Assert.assertEquals(
      os.kei.hyper.home.R.string.pad_dock_spacing_summary_compact,
      padDockSpacingPaddingSummaryRes(os.kei.hyper.home.data.PadDockPillPadding.COMPACT),
    )
    org.junit.Assert.assertEquals(
      os.kei.hyper.home.R.string.pad_dock_spacing_summary_standard,
      padDockSpacingPaddingSummaryRes(os.kei.hyper.home.data.PadDockPillPadding.STANDARD),
    )
    org.junit.Assert.assertEquals(
      os.kei.hyper.home.R.string.pad_dock_spacing_summary_spacious,
      padDockSpacingPaddingSummaryRes(os.kei.hyper.home.data.PadDockPillPadding.SPACIOUS),
    )
    org.junit.Assert.assertEquals(
      os.kei.hyper.home.R.string.pad_dock_spacing_summary_system,
      padDockSpacingPaddingSummaryRes(os.kei.hyper.home.data.PadDockPillPadding.SYSTEM),
    )
  }

  @Test fun subpageSearchVisibilityPreventsDuplicatesWithoutHidingUnreachableEntries() {
    val generic = "桌面 Dock Dock 样式 平板样式 Dock Pad Dock"
    val contentSpecific = "内容与快捷入口 最近使用应用 在 Dock 左侧显示系统搜索快捷入口 超级小爱"
    val floatingSpecific = "应用内悬浮 Dock 触发区域 小白条 两侧 底角"
    // Even though specific strings contain "Dock", bare "Dock" or "平板样式 Dock" must NOT count as specific.
    assertFalse(settingsQueryHasSpecificTerm("Dock", contentSpecific, generic))
    assertFalse(settingsQueryHasSpecificTerm("Dock", floatingSpecific, generic))
    assertFalse(settingsQueryHasSpecificTerm("平板样式 Dock", floatingSpecific, generic))
    assertTrue(settingsQueryHasSpecificTerm("Dock 最近使用应用", contentSpecific, generic))
    assertTrue(settingsQueryHasSpecificTerm("平板样式 Dock 搜索", contentSpecific, generic))
    assertTrue(settingsQueryHasSpecificTerm("Dock 悬浮", floatingSpecific, generic))
    assertTrue(settingsQueryHasSpecificTerm("小白条", floatingSpecific, generic))
    // Bare "Dock" with parent rendered -> suppress subpage card to avoid spamming Dock results.
    assertFalse(
      settingsSubpageEntryVisible(
        allTermsMatch = true,
        specificTermMatches = false,
        parentRendered = true,
        parentShowsSubpageRow = false,
      ),
    )
    // Specific query while parent hides Pad Dock rows (NATIVE / GLASS_PLATE) -> keep direct shortcut visible.
    assertTrue(
      settingsSubpageEntryVisible(
        allTermsMatch = true,
        specificTermMatches = true,
        parentRendered = true,
        parentShowsSubpageRow = false,
      ),
    )
    // Specific query while parent already renders Pad Dock rows (PAD_DOCK) -> deduplicate.
    assertFalse(
      settingsSubpageEntryVisible(
        allTermsMatch = true,
        specificTermMatches = true,
        parentRendered = true,
        parentShowsSubpageRow = true,
      ),
    )
    // Query matched only subpage (parent not rendered) -> always visible.
    assertTrue(
      settingsSubpageEntryVisible(
        allTermsMatch = true,
        specificTermMatches = true,
        parentRendered = false,
        parentShowsSubpageRow = false,
      ),
    )
  }

  @Test fun floatingTriggerSegmentHelpersHandleContiguousRangesAndDragPainting() {
    org.junit.Assert.assertEquals(emptyList<IntRange>(), floatingTriggerContiguousRanges(0))
    org.junit.Assert.assertEquals(listOf(0..9), floatingTriggerContiguousRanges(0x3ff))
    org.junit.Assert.assertEquals(listOf(0..2, 7..9), floatingTriggerContiguousRanges(0x387))
    org.junit.Assert.assertEquals(listOf(0..1, 8..9), floatingTriggerContiguousRanges(0x303))
    org.junit.Assert.assertEquals(0, segmentIndexForX(-10f, 300))
    org.junit.Assert.assertEquals(0, segmentIndexForX(0f, 300))
    org.junit.Assert.assertEquals(4, segmentIndexForX(149f, 300))
    org.junit.Assert.assertEquals(9, segmentIndexForX(300f, 300))
    org.junit.Assert.assertEquals(9, segmentIndexForX(999f, 300))
    org.junit.Assert.assertEquals(0, segmentIndexForX(50f, 0))
    org.junit.Assert.assertEquals(0x387, applySegmentRange(0x3ff, 6, 3, enable = false))
    org.junit.Assert.assertEquals(0x3ff, applySegmentRange(0x387, 3, 6, enable = true))
  }

  @Test fun iconPackDarkAdaptationAndPerfectModesRoundTripCleanly() {
    for (choice in DarkAdaptationChoice.entries) {
      org.junit.Assert.assertEquals(choice, DarkAdaptationChoice.from(choice.toConfig()))
    }
    val base = os.kei.hyper.home.iconpack.perfect.PerfectIconOptions(style = "HyperOS4")
    for (mode in PerfectDarkModeChoice.entries) {
      val updated = mode.applyTo(base)
      org.junit.Assert.assertEquals(mode, PerfectDarkModeChoice.from(updated))
      org.junit.Assert.assertEquals(updated, updated.normalized())
    }
    val legacyStale = base.copy(staticNight = false, fixedDark = true)
    org.junit.Assert.assertEquals(base.copy(staticNight = false, fixedDark = false), legacyStale.normalized())
    assertTrue(settingsQueryMatches("深浅色 智能重绘", "深浅色图标 深浅色 深色模式 夜间图标 调暗 智能重绘 静态双副本"))
    assertTrue(settingsQueryMatches("light dark dimming", "Light & dark icons light dark night mode dimming adaptive redraw"))
  }

  @Test fun dialogButtonPairFitsStacksWhenEitherLabelExceedsHalfSlot() {
    assertTrue(
      os.kei.hyper.home.ui.components.dialogButtonPairFits(
        containerWidthPx = 900,
        gapPx = 36,
        horizontalInsetPx = 96,
        safetyPx = 12,
        maxLabelWidthPx = 280,
      ),
    )
    assertFalse(
      os.kei.hyper.home.ui.components.dialogButtonPairFits(
        containerWidthPx = 900,
        gapPx = 36,
        horizontalInsetPx = 96,
        safetyPx = 12,
        maxLabelWidthPx = 360,
      ),
    )
  }
}
