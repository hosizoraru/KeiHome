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
}
