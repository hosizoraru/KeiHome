package os.kei.hyper.home.data

import com.materialkolor.utils.ColorUtils

/**
 * Target dark surface style for neutral launch-splash backgrounds in night mode.
 *
 * Each preset defines the floor CIE L* lightness (and optional subtle warm chroma) that pure white
 * maps to, while preserving relative lightness nuances for slightly tinted neutral shades.
 */
internal enum class SplashDarkStyle(
  val storageValue: String,
  val baseLightness: Double,
  val chromaA: Double = 0.0,
  val chromaB: Double = 0.0,
) {
  /** Pure black (#000000) for white splashes; identical to ColorOS default LAB reflection. */
  ENHANCED("enhanced", baseLightness = 0.0),
  /** Deep OLED charcoal (~#121212); avoids OLED pure-black smearing while remaining near-black. */
  OLED_CHARCOAL("charcoal", baseLightness = 5.4),
  /** Medium dark gray (~#181818); matches ColorOS and KeiHome Medium dark style. */
  MEDIUM("medium", baseLightness = 8.0),
  /** Gentle dark gray (~#303030); matches ColorOS and KeiHome Gentle dark style. */
  GENTLE("gentle", baseLightness = 20.0),
  /** Warm eye-care dark charcoal (~#1B1816); softens blue-light glare on OLED panels at night. */
  WARM("warm", baseLightness = 8.5, chromaA = 1.2, chromaB = 3.2),
  ;

  fun previewBackgroundArgb(): Int = ColorUtils.argbFromLab(baseLightness, chromaA, chromaB)

  companion object {
    val DEFAULT: SplashDarkStyle = ENHANCED

    fun fromStorage(value: String?): SplashDarkStyle =
      entries.firstOrNull { it.storageValue == value } ?: DEFAULT
  }
}
