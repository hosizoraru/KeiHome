package os.kei.hyper.home.iconpack

/** Includes intentional system-dark pass-throughs which have no alternate raster. */
internal object PerfectNightManifest {
  const val PATH = "keihome-perfect-dark-adapted.txt"
  const val MAX_BYTES = 512 * 1024

  fun encode(names: Set<String>): ByteArray {
    require(names.all(::validNativeIconName))
    return names.sorted().joinToString("\n").encodeToByteArray().also { require(it.size <= MAX_BYTES) }
  }

  fun decode(bytes: ByteArray): Set<String> {
    require(bytes.size <= MAX_BYTES)
    if (bytes.isEmpty()) return emptySet()
    val names = linkedSetOf<String>()
    for (name in bytes.decodeToString(throwOnInvalidSequence = true).split('\n')) {
      require(validNativeIconName(name) && names.add(name))
    }
    return names
  }
}
