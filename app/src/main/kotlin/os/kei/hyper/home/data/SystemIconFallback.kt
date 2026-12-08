package os.kei.hyper.home.data

@ConsistentCopyVisibility
internal data class SystemIconFallback private constructor(val name: String) {
  val perfectStyle: String? get() = name.takeIf { it.startsWith(PERFECT_PREFIX) }?.removePrefix(PERFECT_PREFIX)
  val isPerfect: Boolean get() = perfectStyle != null

  fun sourceId(id: String): String = "${baseSourceId(id)}$SOURCE_SUFFIX$name"

  companion object {
    val DEFAULT = SystemIconFallback("DEFAULT")
    val CLASSIC = SystemIconFallback("CLASSIC")
    val BOUNDLESS = SystemIconFallback("BOUNDLESS")
    val entries = listOf(DEFAULT, CLASSIC, BOUNDLESS)
    const val DEFAULT_PERFECT_STYLE = "HyperOS4"
    private const val PERFECT_PREFIX = "PERFECT:"
    private const val SOURCE_SUFFIX = ":system-fallback-v6:"
    fun baseSourceId(id: String): String =
      id.substringBefore(":system-fallback-v1:").substringBefore(":system-fallback-v2:")
        .substringBefore(":system-fallback-v3:")
        .substringBefore(":system-fallback-v4:")
        .substringBefore(":system-fallback-v5:")
        .substringBefore(SOURCE_SUFFIX)
    fun perfect(style: String): SystemIconFallback {
      require(style.length in 1..128 && style.isNotBlank() && style != "common" &&
        !style.startsWith('.') && style !in setOf(".", "..") &&
        style.none { it.code < 32 || it in "/\\\u007f" }) { "Invalid Perfect Icons fallback style" }
      return SystemIconFallback("$PERFECT_PREFIX$style")
    }
    fun valueOf(name: String): SystemIconFallback =
      entries.firstOrNull { it.name == name } ?: if (name.startsWith(PERFECT_PREFIX))
        perfect(name.removePrefix(PERFECT_PREFIX)) else throw IllegalArgumentException("Unknown system fallback")
  }
}

/**
 * Suppress Perfect fallback on standalone Perfect packs so their installed-only selection is not
 * inflated back with thousands of offline upstream icons; non-Perfect system fallbacks remain active.
 */
internal fun SystemIconFallback?.effectiveFor(
  pack: os.kei.hyper.home.iconpack.IconPackDescriptor,
): SystemIconFallback? =
  if (this != null && isPerfect &&
    (pack.source as? os.kei.hyper.home.iconpack.IconPackSource.Imported)?.record?.generatedBy ==
      os.kei.hyper.home.iconpack.GeneratedPackProducer.PERFECT) {
    null
  } else {
    this
  }
