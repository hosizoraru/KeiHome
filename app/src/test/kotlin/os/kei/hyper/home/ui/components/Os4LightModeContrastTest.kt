package os.kei.hyper.home.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class Os4LightModeContrastTest {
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
}
