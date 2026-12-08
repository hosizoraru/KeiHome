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
}
