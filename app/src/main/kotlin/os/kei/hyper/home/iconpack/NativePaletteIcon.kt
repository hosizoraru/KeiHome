package os.kei.hyper.home.iconpack

import java.util.concurrent.ConcurrentHashMap

/** Event-driven palette template; exact legacy variants remain available for import validation. */
internal object NativePaletteIcon {
  private val manifestCache = ConcurrentHashMap<Long, ByteArray>()

  /**
   * Bounded exact-byte cache for repeated validated alpha masks (e.g. a shared `bg.png` plate
   * reused across thousands of Monet icons during validation or appearance-variant recognition).
   */
  internal class ValidatedMaskCache(private val maxEntries: Int = 32) {
    private class Key(val size: Int, val bytes: ByteArray) {
      private val hash = 31 * size + bytes.contentHashCode()
      override fun hashCode(): Int = hash
      override fun equals(other: Any?): Boolean =
        other is Key && size == other.size && bytes.contentEquals(other.bytes)
    }

    private val verified = LinkedHashMap<Key, Unit>(maxEntries, 0.75f, true)

    fun requireAlphaMask(bytes: ByteArray, size: Int) {
      val key = Key(size, bytes)
      synchronized(verified) {
        if (verified.containsKey(key)) return
      }
      GeneratedIconPng.requireAlphaMask(bytes, size)
      synchronized(verified) {
        if (verified.size >= maxEntries && !verified.containsKey(key)) {
          verified.keys.firstOrNull()?.let(verified::remove)
        }
        verified[key] = Unit
      }
    }
  }

  fun recognizes(
    nativeName: String, manifest: ByteArray, day: ByteArray, night: ByteArray,
    mask: ByteArray, background: ByteArray, legacyExpanded: Boolean? = null,
    maskCache: ValidatedMaskCache? = null,
  ): Boolean = try {
    NativeDayNightIcon.validateName(nativeName)
    val size = NativeDayNightIcon.pngSize(day)
    val identical = day === night || day.contentEquals(night)
    val compact = identical && legacyExpanded != true
    val matched = matchesManifest(size, compact, manifest) ||
      (legacyExpanded == null && compact && matchesManifest(size, false, manifest))
    if (matched) {
      validateImages(day, night, mask, background, maskCache)
      true
    } else false
  } catch (_: IllegalArgumentException) { false }

  fun isKnownManifest(manifest: ByteArray): Boolean {
    val text = manifest.toString(Charsets.UTF_8)
    val match = WIDTH_ATTR.find(text) ?: return false
    val size = match.groupValues[1].toIntOrNull()?.takeIf { it in 1..512 } ?: return false
    return matchesManifest(size, compact = true, manifest) || matchesManifest(size, compact = false, manifest)
  }

  private val WIDTH_ATTR = Regex("""<Icon\b[^>]*\bwidth="(\d+)"""")

  private fun matchesManifest(size: Int, compact: Boolean, bytes: ByteArray): Boolean =
    manifest(size, compact, false).contentEquals(bytes) || manifest(size, compact, true).contentEquals(bytes)

  const val FOREGROUND_KEY = "keihome_maml_fg_hex"
  const val BACKGROUND_KEY = "keihome_maml_bg_hex"
  const val ENABLED_KEY = "keihome_maml_enabled"
  const val STATE_KEY = "keihome_maml_palette_state"

  /** Opaque RGB pair plus enable at bit 48; every value is exactly representable as a double. */
  fun packedState(foreground: Int, background: Int): Long =
    (1L shl 48) or ((foreground.toLong() and 0xffffff) shl 24) or (background.toLong() and 0xffffff)

  fun entries(
    nativeName: String, lightPng: ByteArray, darkPng: ByteArray,
    monochromePng: ByteArray, backgroundMaskPng: ByteArray,
    legacyExpanded: Boolean = false, legacyScalarBinders: Boolean = false,
  ): Map<String, ByteArray> {
    val size = validateImages(lightPng, darkPng, monochromePng, backgroundMaskPng, null)
    val pair = NativeDayNightIcon.entries(nativeName, lightPng, darkPng, legacyExpanded = legacyExpanded)
    val root = "fancy_icons/$nativeName"
    return pair + linkedMapOf(
      "$root/manifest.xml" to manifest(size, "$root/night.png" !in pair, legacyScalarBinders),
      "$root/mask.png" to monochromePng.copyOf(),
      "$root/bg.png" to backgroundMaskPng.copyOf(),
    )
  }

  /**
   * Fast-path builder for trusted in-process producers that already validated square [size] and
   * non-empty alpha-mask silhouettes on the source pixel arrays before PNG encoding.
   * Avoids redundant pure-Kotlin PNG inflation/Paeth-unfiltering and byte-array copies.
   */
  fun entriesPrevalidated(
    nativeName: String,
    size: Int,
    lightPng: ByteArray,
    darkPng: ByteArray,
    monochromePng: ByteArray,
    backgroundMaskPng: ByteArray,
    includeFlatFallbacks: Boolean = true,
  ): LinkedHashMap<String, ByteArray> {
    NativeDayNightIcon.validateName(nativeName)
    val identical = lightPng === darkPng || lightPng.contentEquals(darkPng)
    val root = "fancy_icons/$nativeName"
    val out = LinkedHashMap<String, ByteArray>(if (includeFlatFallbacks) 7 else 5)
    if (includeFlatFallbacks) {
      out["res/drawable-xxhdpi/$nativeName.png"] = lightPng
      out["nightmode/res/drawable-xxhdpi/$nativeName.png"] = darkPng
    }
    out["$root/manifest.xml"] = manifest(size, compact = identical, legacyScalarBinders = false)
    out["$root/day.png"] = lightPng
    if (!identical) out["$root/night.png"] = darkPng
    out["$root/mask.png"] = monochromePng
    out["$root/bg.png"] = backgroundMaskPng
    return out
  }

  private fun validateImages(
    lightPng: ByteArray, darkPng: ByteArray, monochromePng: ByteArray, backgroundMaskPng: ByteArray,
    maskCache: ValidatedMaskCache?,
  ): Int {
    val size = GeneratedIconPng.squareSize(lightPng)
    require(lightPng === darkPng || GeneratedIconPng.squareSize(darkPng) == size) { "Day/night PNG dimensions must match" }
    if (maskCache != null) {
      maskCache.requireAlphaMask(monochromePng, size)
      maskCache.requireAlphaMask(backgroundMaskPng, size)
    } else {
      GeneratedIconPng.requireAlphaMask(monochromePng, size)
      GeneratedIconPng.requireAlphaMask(backgroundMaskPng, size)
    }
    return size
  }

  private fun manifest(size: Int, compact: Boolean, legacyScalarBinders: Boolean): ByteArray {
    val key = (size.toLong() shl 2) or (if (compact) 2L else 0L) or (if (legacyScalarBinders) 1L else 0L)
    return manifestCache.computeIfAbsent(key) { buildManifest(size, compact, legacyScalarBinders) }
  }

  private fun buildManifest(size: Int, compact: Boolean, legacyScalarBinders: Boolean): ByteArray {
    val enabled = if (legacyScalarBinders) "#palette_enabled" else "int(#palette_state/281474976710656)"
    val dayVisibility = if (compact) "(1-$enabled)" else "(1-$enabled)*(1-#__darkmode)"
    val nightImage = if (compact) "" else
      "\n        <Image x=\"0\" y=\"0\" w=\"$size\" h=\"$size\" src=\"night.png\" visibility=\"(1-$enabled)*#__darkmode\" />"
    val fgTint = if (legacyScalarBinders) "@palette_fg" else
      "argb(255,int((#palette_state%281474976710656)/1099511627776)," +
        "int((#palette_state%1099511627776)/4294967296),int((#palette_state%4294967296)/16777216))"
    val bgTint = if (legacyScalarBinders) "@palette_bg" else
      "argb(255,int((#palette_state%16777216)/65536),int((#palette_state%65536)/256),#palette_state%256)"
    val binders = if (legacyScalarBinders) """
      <ContentProviderBinder name="palette_fg" uri="content://settings/system/$FOREGROUND_KEY" columns="value" updateInterval="-1" queryAtStart="true">
        <Variable name="palette_fg" type="string" column="value" row="0" />
      </ContentProviderBinder>
      <ContentProviderBinder name="palette_bg" uri="content://settings/system/$BACKGROUND_KEY" columns="value" updateInterval="-1" queryAtStart="true">
        <Variable name="palette_bg" type="string" column="value" row="0" />
      </ContentProviderBinder>
      <ContentProviderBinder name="palette_enabled" uri="content://settings/system/$ENABLED_KEY" columns="value" updateInterval="-1" queryAtStart="true">
        <Variable name="palette_enabled" type="int" column="value" row="0" />
      </ContentProviderBinder>
    """.trimIndent() else """
      <ContentProviderBinder name="palette_state" uri="content://settings/system/$STATE_KEY" columns="value" updateInterval="-1" queryAtStart="true">
        <Variable name="palette_state" type="double" column="value" row="0" />
      </ContentProviderBinder>
    """.trimIndent()
    val manifest = """
      <?xml version="1.0" encoding="utf-8"?>
      <Icon version="1" width="$size" height="$size" screenWidth="1080" resDensity="480" frameRate="0" useVariableUpdater="none">
        <VariableBinders>
${binders.prependIndent("          ")}
        </VariableBinders>
        <Image x="0" y="0" w="$size" h="$size" src="day.png" visibility="$dayVisibility" />$nightImage
        <Image x="0" y="0" w="$size" h="$size" src="bg.png" tint="$bgTint" tintmode="5" visibility="$enabled" />
        <Image x="0" y="0" w="$size" h="$size" src="mask.png" tint="$fgTint" tintmode="5" visibility="$enabled" />
      </Icon>
    """.trimIndent() + "\n"
    return manifest.toByteArray(Charsets.UTF_8)
  }
}
