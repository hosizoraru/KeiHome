package os.kei.hyper.home.xposed

import com.materialkolor.utils.ColorUtils
import os.kei.hyper.home.data.SplashDarkStyle

/** ColorOS's LAB lightness reflection with customizable dark floor, restricted to opaque neutral backgrounds. */
internal object SplashBackgroundPolicy {
  fun adapt(
    color: Int,
    night: Boolean,
    protectedArtwork: Boolean = false,
    style: SplashDarkStyle = SplashDarkStyle.DEFAULT,
  ): Int {
    if (!night || protectedArtwork || color ushr 24 != 255) return color
    if (!isNeutral(color)) return color
    val lab = ColorUtils.labFromArgb(color)
    if (lab[0] <= 50.0) return color
    val minL = style.baseLightness.coerceIn(0.0, 49.0)
    val reflectedL = minL + ((100.0 - lab[0]) / 50.0) * (50.0 - minL)
    return ColorUtils.argbFromLab(
      reflectedL,
      lab[1] + style.chromaA,
      lab[2] + style.chromaB,
    )
  }

  fun isNeutral(color: Int): Boolean {
    val red = color ushr 16 and 255
    val green = color ushr 8 and 255
    val blue = color and 255
    return maxOf(red, green, blue) - minOf(red, green, blue) <= 16
  }
}
