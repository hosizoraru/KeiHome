package os.kei.hyper.home.xposed

import android.os.Bundle
import org.json.JSONObject

/** Copies a delivered rule bundle; the OEM controller and cloud table remain untouched. */
internal object NavigationRuleOverlay {
  const val MAX_RULE_BYTES = 128 * 1024
  const val MAX_ACTIVITIES = 512

  fun apply(
    original: Bundle?,
    launchActivity: String? = null,
    launchOnly: Boolean = false,
  ): Bundle? {
    @Suppress("DEPRECATION")
    if (original?.containsKey("activityRules") == true &&
      original.get("activityRules") !is String) return original
    val raw = original?.getString("activityRules").orEmpty()
    val originallyEnabled = original?.getBoolean("enable", false) == true
    val rewritten = rewriteActivityRules(
      raw = raw,
      launchActivity = launchActivity,
      launchOnly = launchOnly,
      disableUnlistedInLaunchOnly = launchOnly && !originallyEnabled,
    ) ?: return original
    return Bundle(original ?: Bundle()).apply {
      putBoolean("enable", true)
      putString("activityRules", rewritten)
    }
  }

  fun rewriteActivityRules(
    raw: String,
    launchActivity: String? = null,
    launchOnly: Boolean = false,
    disableUnlistedInLaunchOnly: Boolean = false,
  ): String? {
    if (launchOnly && launchActivity == null) return null
    if (raw.length > MAX_RULE_BYTES || utf8ByteLength(raw) > MAX_RULE_BYTES) return null
    if (raw.isNotEmpty() && raw.firstOrNull { !it.isWhitespace() } != '{') return null
    var depth = 0
    var finished = false
    var quoted = false
    var escaped = false
    for (character in raw) {
      if (finished && !character.isWhitespace()) return null
      if (quoted) {
        if (escaped) escaped = false
        else if (character == '\\') escaped = true
        else if (character == '"') quoted = false
      } else when (character) {
        '"' -> quoted = true
        '{', '[' -> { if (++depth > 32) return null }
        '}', ']' -> { if (--depth < 0) return null; if (depth == 0) finished = true }
      }
    }
    if (quoted || depth != 0) return null
    val rules = if (raw.isEmpty()) JSONObject() else try { JSONObject(raw) }
      catch (_: Exception) { return null }
    if (rules.length() > MAX_ACTIVITIES) return null
    val names = buildList {
      val keys = rules.keys()
      while (keys.hasNext()) add(keys.next())
    }
    for (name in names) {
      val activity = rules.optJSONObject(name) ?: return null
      if (!launchOnly || name == launchActivity) {
        // Keep mode=0 (never -1) and opt into sf_sampling_mode=1 so HyperOS samples
        // bottom pixels without calling setNavigationBarForceImmersive() / consumeBottomBars().
        if (isEligibleNeutralRule(activity)) activity.put("sf_sampling_mode", 1)
      }
    }
    if (launchOnly) {
      val target = launchActivity!!
      if (!rules.has(target)) {
        if (rules.length() >= MAX_ACTIVITIES) return null
        rules.put(target, sampledRule())
      }
      if (disableUnlistedInLaunchOnly && !rules.has("*")) {
        if (names.any { it != "*" && '*' in it } || rules.length() >= MAX_ACTIVITIES) return null
        rules.put("*", JSONObject().put("mode", 0))
      }
    } else if (!rules.has("*")) {
      val hasDistinctPrefix = names.any { name ->
        val activity = rules.optJSONObject(name) ?: return null
        isDistinctPrefixWildcard(name, activity)
      }
      if (!hasDistinctPrefix && rules.length() < MAX_ACTIVITIES) {
        rules.put("*", sampledRule())
      } else if (launchActivity != null && !rules.has(launchActivity) && rules.length() < MAX_ACTIVITIES) {
        rules.put(launchActivity, sampledRule())
      }
    }
    return rules.toString().takeIf { utf8ByteLength(it) <= MAX_RULE_BYTES }
  }

  private fun utf8ByteLength(value: String): Int {
    var bytes = 0
    var i = 0
    val len = value.length
    while (i < len) {
      val c = value[i].code
      if (c < 0x80) {
        bytes += 1
      } else if (c < 0x800) {
        bytes += 2
      } else if (c in 0xD800..0xDBFF && i + 1 < len && value[i + 1].code in 0xDC00..0xDFFF) {
        bytes += 4
        i++
      } else {
        bytes += 3
      }
      i++
    }
    return bytes
  }

  private fun sampledRule(): JSONObject = JSONObject().put("mode", 0).put("sf_sampling_mode", 1)

  private fun hasAuthoredColor(activity: JSONObject): Boolean {
    if (!activity.has("color") || activity.isNull("color")) return false
    val color = activity.opt("color")
    // OEM JSON uses numeric 0 (transparent placeholder) alongside null on neutral mode=0 rules.
    return !(color is Number && color.toInt() == 0 && color.toDouble() == 0.0)
  }

  private fun hasViewRules(activity: JSONObject): Boolean {
    if (!activity.has("viewRules") || activity.isNull("viewRules")) return false
    val rules = activity.optJSONArray("viewRules") ?: return true
    return rules.length() > 0
  }

  private fun isEligibleNeutralRule(activity: JSONObject): Boolean =
    activity.opt("mode") == 0 &&
      (!activity.has("sf_sampling_mode") || activity.isNull("sf_sampling_mode") ||
        activity.opt("sf_sampling_mode") == 0) &&
      !hasAuthoredColor(activity) &&
      !hasViewRules(activity)

  private fun isDistinctPrefixWildcard(name: String, activity: JSONObject): Boolean {
    if (name == "*" || '*' !in name) return false
    // HyperOS findValueForActivity iterates HashMap.entrySet() for wildcards, so "*" can
    // race with prefix wildcards unless every map lookup yields the same effective policy.
    val mode = activity.opt("mode")
    val equivalentMode = mode == null || mode == 0 || mode == -1
    val samplingEnabled = activity.opt("sf_sampling_mode") == 1
    val defaultDialog = !activity.has("dialogMode") || activity.isNull("dialogMode") ||
      activity.opt("dialogMode") == 0
    val defaultPopup = !activity.has("popupMode") || activity.isNull("popupMode") ||
      activity.opt("popupMode") == 0
    val defaultAppColor = !activity.has("appNavColorDisabled") ||
      activity.isNull("appNavColorDisabled") || activity.opt("appNavColorDisabled") == 0
    return !(equivalentMode && samplingEnabled && !hasAuthoredColor(activity) &&
      !hasViewRules(activity) && defaultDialog && defaultPopup && defaultAppColor)
  }
}
