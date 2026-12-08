package os.kei.hyper.home.data

import java.security.MessageDigest
import kotlin.math.round
import kotlin.math.roundToLong
import org.json.JSONArray
import org.json.JSONObject

internal data class WallpaperPresetBinding(
  val key: String,
  val mediaKey: String? = null,
)

internal data class WallpaperPresetChoices(
  val light: WallpaperPresetBinding?,
  val dark: WallpaperPresetBinding?,
) {
  fun forMode(darkMode: Boolean): WallpaperPresetBinding? = if (darkMode) dark else light
}

internal data class WallpaperPresetFingerprint(
  val key: String,
  val mediaKey: String,
  val legacyKey: String?,
)

internal enum class WallpaperPresetMatchTier {
  EXACT,
  LEGACY_V1,
  UNIQUE_MEDIA,
}

internal sealed interface WallpaperPresetResolution<out T> {
  data class AlreadyActive<T>(val entry: T, val tier: WallpaperPresetMatchTier) : WallpaperPresetResolution<T>
  data class Apply<T>(val entry: T, val tier: WallpaperPresetMatchTier) : WallpaperPresetResolution<T>
  data object Missing : WallpaperPresetResolution<Nothing>
  data object Ambiguous : WallpaperPresetResolution<Nothing>
}

/**
 * Computes round-trip-stable HyperOS wallpaper preset identities.
 *
 * Archiving `current -> history/<ts>` and re-applying `history/<ts> -> current` mutates OEM
 * runtime fields (`matrixArr`, `offset`, `clockTopRatio`, `timeWidth`, auto-picked clock colors,
 * `randomColorType`, `home.magicType`, `lastUpdate`, asset paths). v2 therefore hashes ONLY
 * underlying media digests plus an explicit allowlist of author-intended preset configuration.
 */
internal object WallpaperPresetIdentity {
  private val templateDirectory = Regex("/data/user_de/0/com\\.miui\\.aod/files/templates/(?:current|history/[0-9]+)/")
  private val legacyMetadata = setOf("updateTemplate", "lastUpdate", "isUpdated")
  private val legacyRenderedWallpaperPaths = setOf("source", "originResourcePath", "depthVideo", "depthVideoScreenShot")

  fun fingerprint(
    config: JSONObject,
    lockMedia: String,
    homeMedia: String,
    legacyLock: String? = null,
    legacyHome: String? = null,
  ): WallpaperPresetFingerprint {
    val mediaKey = mediaKey(lockMedia, homeMedia)
    val payload = JSONArray()
      .put("hyperos4-v2")
      .put(lockMedia)
      .put(homeMedia)
      .put(authoredStyle(config))
    val key = "v2:${sha256Hex(payload.toString())}"
    val legacyKey = if (legacyLock != null && legacyHome != null) {
      legacyV1Key(config, legacyLock, legacyHome)
    } else {
      null
    }
    return WallpaperPresetFingerprint(key = key, mediaKey = mediaKey, legacyKey = legacyKey)
  }

  fun mediaKey(lockMedia: String, homeMedia: String): String {
    val payload = JSONArray().put("hyperos4-media-v2").put(lockMedia).put(homeMedia)
    return "m2:${sha256Hex(payload.toString())}"
  }

  /** Preserved v1 identity for transparent migration of existing 1.21.0 saved preferences. */
  fun legacyV1Key(config: JSONObject, lock: String, home: String): String {
    val payload = JSONArray().put("hyperos4-v1").put(normalizeLegacy(config, root = true)).put(lock).put(home)
    return sha256Hex(payload.toString())
  }

  /** Backwards-compatible alias kept for tests verifying v1 equivalence semantics. */
  fun key(config: JSONObject, lock: String, home: String): String = legacyV1Key(config, lock, home)

  private fun authoredStyle(config: JSONObject): JSONObject = JSONObject().apply {
    val lockSection = config.optJSONObject("lockscreenInfo")
    val homeSection = config.optJSONObject("homeInfo")
    lockSection?.optJSONObject("clockInfo")?.let { put("clock", authoredClock(it)) }
    lockSection?.optJSONObject("signatureInfo")?.let(::authoredSignature)?.let { put("signature", it) }
    lockSection?.optJSONObject("doodle")?.let(::authoredDoodle)?.let { put("doodle", it) }
    lockSection?.optJSONObject("smartFrame")?.let(::authoredSmartFrame)?.let { put("smartFrame", it) }
    lockSection?.optJSONObject("wallpaperInfo")?.let { put("lockWallpaper", authoredWallpaper(it, includeSubject = true)) }
    homeSection?.optJSONObject("wallpaperInfo")?.let { put("homeWallpaper", authoredWallpaper(it, includeSubject = false)) }
    if (homeSection != null && homeSection.has("followStatus")) {
      put("homeFollowStatus", homeSection.optInt("followStatus", 0))
    }
  }

  private fun authoredClock(clock: JSONObject): JSONObject = JSONObject().apply {
    put("templateId", clock.optString("templateId", ""))
    put("style", clock.optInt("style", 0))
    put("fontStyle", clock.optInt("fontStyle", 0))
    put("clockEffect", clock.optInt("clockEffect", 0))
    put("clockWeight", clock.optInt("clockWeight", 0))
    put("hollowStyle", clock.optInt("hollowStyle", 0))
    put("clockDepthType", clock.optInt("clockDepthType", 0))
    put("isDoubleRow", clock.optBoolean("isDoubleRow", false))
    put("isColonShow", clock.optBoolean("isColonShow", true))
    put("enableDiffusion", clock.optBoolean("enableDiffusion", false))
    put("glassTransparency", roundDecimal(clock.optDouble("glassTransparency", 0.0), 100.0))
    val autoPrimary = clock.optBoolean("isAutoPrimaryColor", true)
    val autoSecondary = clock.optBoolean("isAutoSecondaryColor", true)
    put("isAutoPrimaryColor", autoPrimary)
    put("isAutoSecondaryColor", autoSecondary)
    put("isDiffHourMinuteColor", clock.optBoolean("isDiffHourMinuteColor", false))
    if (!autoPrimary) put("primaryColor", clock.optInt("primaryColor", 0))
    if (!autoSecondary) put("secondaryColor", clock.optInt("secondaryColor", 0))
  }

  private fun authoredSignature(signature: JSONObject): JSONObject? {
    val content = signature.optString("content", "")
    val templateId = signature.optString("templateId", "")
    if (content.isEmpty() && templateId.isEmpty()) return null
    return JSONObject().apply {
      put("templateId", templateId)
      put("content", content)
      put("alignment", signature.optInt("alignment", 0))
      put("templateFontType", signature.optInt("templateFontType", 0))
    }
  }

  private fun authoredDoodle(doodle: JSONObject): JSONObject = JSONObject().apply {
    if (doodle.has("solidColor")) put("solidColor", doodle.optInt("solidColor", 0))
  }

  private fun authoredSmartFrame(frame: JSONObject): JSONObject = JSONObject().apply {
    if (frame.has("templateId")) put("templateId", frame.optString("templateId", ""))
    if (frame.has("shape")) put("shape", frame.optInt("shape", 0))
    if (frame.has("color")) put("color", frame.optInt("color", 0))
    if (frame.has("style")) put("style", frame.optInt("style", 0))
  }

  private fun authoredWallpaper(info: JSONObject, includeSubject: Boolean): JSONObject = JSONObject().apply {
    put("resourceType", info.optString("resourceType", "image").ifBlank { "image" }.lowercase())
    put("enableBlur", info.optBoolean("enableBlur", false))
    put("enableBlurHome", info.optBoolean("enableBlurHome", false))
    put("isDepthVideo", info.optBoolean("isDepthVideo", false))
    put("videoType", info.optInt("videoType", 0))
    put("isAiGenerated", info.optBoolean("isAiGenerated", false))
    if (includeSubject) put("supportSubject", info.optBoolean("supportSubject", false))
    info.optJSONObject("positionInfo")?.let { pos ->
      put("positionBox", JSONObject().apply {
        put("left", roundCoordinate(pos.optDouble("left", 0.0)))
        put("top", roundCoordinate(pos.optDouble("top", 0.0)))
        put("right", roundCoordinate(pos.optDouble("right", 0.0)))
        put("bottom", roundCoordinate(pos.optDouble("bottom", 0.0)))
        put("orientation", pos.optInt("orientation", 0))
        put("useSquareArea", pos.optBoolean("useSquareArea", false))
      })
    }
  }

  private fun roundDecimal(value: Double, scale: Double): Number {
    if (!value.isFinite()) return 0
    val rounded = round(value * scale) / scale
    return if (rounded == 0.0) 0 else rounded
  }

  private fun roundCoordinate(value: Double): Long =
    if (value.isFinite()) value.roundToLong() else 0L

  private fun normalizeLegacy(value: Any?, root: Boolean = false, wallpaperInfo: Boolean = false): Any? = when (value) {
    is JSONObject -> JSONObject().apply {
      for (key in value.keys().asSequence().sorted()) {
        if (root && key in legacyMetadata) continue
        if (wallpaperInfo && key in legacyRenderedWallpaperPaths) continue
        val entry = value.opt(key)
        put(
          key,
          if (key == "matrixArr" && entry is JSONArray && entry.length() == 9) normalizeLegacyMatrix(entry)
          else normalizeLegacy(entry, wallpaperInfo = key == "wallpaperInfo"),
        )
      }
    }
    is JSONArray -> JSONArray().apply {
      repeat(value.length()) { put(normalizeLegacy(value.opt(it))) }
    }
    is String -> templateDirectory.replace(value) { "template/" }
      .replace("/data/system/theme_magic/users/0/wallpaper/crop_subject", "template/crop_subject")
    else -> value
  }

  private fun normalizeLegacyMatrix(matrix: JSONArray): JSONArray = JSONArray().apply {
    repeat(matrix.length()) { index ->
      val value = matrix.opt(index)
      val precision = if (index == 2 || index == 5) 10.0 else 10_000.0
      val rounded = if (value is Number) round(value.toDouble() * precision) / precision else value
      put(if (rounded is Double && rounded == 0.0) 0 else rounded)
    }
  }

  private fun sha256Hex(input: String): String =
    MessageDigest.getInstance("SHA-256").digest(input.toByteArray()).toHexString()
}

internal fun <T> resolveWallpaperPreset(
  target: WallpaperPresetBinding,
  current: T?,
  history: List<T>,
  key: (T) -> String,
  mediaKey: (T) -> String,
  legacyKey: (T) -> String? = { null },
): WallpaperPresetResolution<T> {
  // Tier 1: exact v2 key match (or exact match on legacy value).
  if (current != null && key(current) == target.key) {
    return WallpaperPresetResolution.AlreadyActive(current, WallpaperPresetMatchTier.EXACT)
  }
  history.firstOrNull { key(it) == target.key }?.let {
    return WallpaperPresetResolution.Apply(it, WallpaperPresetMatchTier.EXACT)
  }

  // Tier 2: transparent v1 -> v2 upgrade match for saved 1.21.0 preferences.
  if (!target.key.startsWith("v2:")) {
    if (current != null && legacyKey(current) == target.key) {
      return WallpaperPresetResolution.AlreadyActive(current, WallpaperPresetMatchTier.LEGACY_V1)
    }
    history.firstOrNull { legacyKey(it) == target.key }?.let {
      return WallpaperPresetResolution.Apply(it, WallpaperPresetMatchTier.LEGACY_V1)
    }
  }

  // Tier 3: unique underlying media fallback when HyperOS mutated peripheral template attributes.
  val targetMedia = target.mediaKey
  if (targetMedia != null) {
    val currentMatches = current != null && mediaKey(current) == targetMedia
    val historyMatches = history.filter { mediaKey(it) == targetMedia }
    if (currentMatches) {
      return if (historyMatches.isEmpty()) {
        WallpaperPresetResolution.AlreadyActive(current, WallpaperPresetMatchTier.UNIQUE_MEDIA)
      } else {
        WallpaperPresetResolution.Ambiguous
      }
    }
    when (historyMatches.size) {
      1 -> return WallpaperPresetResolution.Apply(historyMatches[0], WallpaperPresetMatchTier.UNIQUE_MEDIA)
      in 2..Int.MAX_VALUE -> return WallpaperPresetResolution.Ambiguous
    }
  }

  return WallpaperPresetResolution.Missing
}
