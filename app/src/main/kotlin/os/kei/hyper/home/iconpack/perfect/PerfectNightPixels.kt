package os.kei.hyper.home.iconpack.perfect

/** Shared cache contract and direct pixel entry points for native raster checks. */
internal object PerfectNightPixels {
  const val REVISION = "perfect-night-pixels-2"

  fun backgroundPlate(pixels: IntArray, width: Int, height: Int, check: () -> Unit): BooleanArray? {
    val bg = PerfectNightScene.background(pixels, width, height, false, check)
    if (bg.kind == PerfectNightScene.BgKind.COMPLEX_SCENE ||
      bg.kind == PerfectNightScene.BgKind.ALREADY_DARK) return null
    return BooleanArray(pixels.size) { pixels[it] ushr 24 > 0 }
  }

  fun recolorPlate(pixels: IntArray, width: Int, height: Int, plate: BooleanArray, check: () -> Unit) {
    val bg = PerfectNightScene.background(pixels, width, height, false, check)
    for (y in 0 until height) {
      check()
      val rgb = PerfectNightColor.nightPlateRgb(y, height, bg.tintA, bg.tintB)
      for (i in y * width until (y + 1) * width) {
        if (plate[i]) pixels[i] = (pixels[i] and -0x1000000) or rgb
      }
    }
  }

  fun liftForegroundComponents(pixels: IntArray, underlay: IntArray, width: Int, height: Int,
    check: () -> Unit): Boolean {
    val before = pixels.clone()
    PerfectNightEngine.repairOnUnderlay(pixels, underlay, width, height, check)
    return !before.contentEquals(pixels)
  }
}
