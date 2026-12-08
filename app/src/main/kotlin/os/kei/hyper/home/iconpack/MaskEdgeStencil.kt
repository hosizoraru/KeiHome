package os.kei.hyper.home.iconpack

/**
 * Sparse list of mask edge pixels (`alpha < 255`) used to test whether a source icon extends
 * beyond a target shape without scanning interior opaque pixels or holding a full pixel array.
 */
internal class MaskEdgeStencil(
  val indices: IntArray,
  val alphas: IntArray,
) {
  /** Returns true if any pixel in [argbPixels] has greater alpha than the mask at that edge pixel. */
  fun exceeds(argbPixels: IntArray, check: () -> Unit = {}): Boolean {
    for (i in indices.indices) {
      if ((i and 2047) == 0) check()
      if ((argbPixels[indices[i]] ushr 24) > alphas[i]) return true
    }
    return false
  }

  companion object {
    /** Builds an edge stencil from rasterized ARGB mask pixels, or null if all pixels are opaque. */
    fun build(argbPixels: IntArray): MaskEdgeStencil? {
      var edgeCount = 0
      for (px in argbPixels) {
        if ((px ushr 24) < 255) edgeCount++
      }
      if (edgeCount == 0) return null
      val indices = IntArray(edgeCount)
      val alphas = IntArray(edgeCount)
      var out = 0
      for (i in argbPixels.indices) {
        val alpha = argbPixels[i] ushr 24
        if (alpha < 255) {
          indices[out] = i
          alphas[out] = alpha
          out++
        }
      }
      return MaskEdgeStencil(indices, alphas)
    }
  }
}
