package os.kei.hyper.home.xposed

import os.kei.hyper.home.iconpack.BoundedPackXml
import os.kei.hyper.home.iconpack.IconPackLimits

/**
 * Restricted MAML XML and `transform_config.xml` admission validator for local icon modules.
 * Enforces an allowlist of visual/transform tags, bounded SVG mask geometry, local-only paths, and
 * pure expression functions.
 */
internal object LocalMamlXmlValidator {
  const val PAIR_XML_LIMIT = 64 * 1024

  private val visualTags = setOf(
    "Icon", "Group", "Image", "Var", "DateTime", "VariableBinders", "BroadcastBinder",
    "VariableAnimation", "AniFrame", "ExternalCommands", "Trigger", "VariableCommand",
    "FrameRateCommand", "AnimationCommand", "FolmeCommand", "FolmeState", "FolmeConfig",
  )
  private val transformTags = setOf("IconTransform", "ScaleX", "ScaleY", "PointsMapping", "Point", "Config")
  private val clockActions = setOf(
    "android.intent.action.TIME_SET", "android.intent.action.TIMEZONE_CHANGED",
    "android.intent.action.DATE_CHANGED", "android.intent.action.LOCALE_CHANGED",
  )
  private val localPath = Regex("[A-Za-z0-9_./-]*")
  private val quoted = Regex("'([^']*)'|\"([^\"]*)\"")
  private val pureFunctions = setOf(
    "ifelse", "eq", "ne", "gt", "ge", "lt", "le",
    "and", "or", "not", "min", "max", "abs", "int", "round", "floor", "ceil",
  )

  fun validClockBinding(attrs: Map<String, String>): Boolean =
    attrs.keys == setOf("action") && attrs["action"] in clockActions

  fun validate(bytes: ByteArray, limits: IconPackLimits, transform: Boolean) {
    var root: String? = null
    val stringVariables = mutableSetOf<String>()
    val imageVariables = mutableSetOf<String>()
    BoundedPackXml.read(bytes, limits, start = { tag, attrs, depth ->
      if (depth == 1) root = tag
      require(tag in if (transform) transformTags else visualTags) { "Unsupported local icon element: $tag" }
      require(attrs.values.none {
        it.contains("://") || it.contains("content:", true) || it.contains("file:", true) ||
          it.contains('\\') || it.contains("..") || it.trimStart().startsWith('/')
      }) { "External local icon reference" }
      if (tag == "Config") {
        require(transform && depth == 2 && attrs.keys == setOf("name", "value")) {
          "Unsupported local transform configuration"
        }
        when (attrs["name"]) {
          "SupportLayerIcon", "UseDynamicIcon" ->
            require(attrs["value"] in setOf("true", "false"))
          "ConfigIconMask" -> maskPath(requireNotNull(attrs["value"]))
          else -> error("Unsupported local transform setting")
        }
      }
      if (tag == "Icon") require(attrs["useVariableUpdater"].let { it == null || it == "DateTime" }) {
        "Unsupported local icon updater"
      }
      if (tag == "BroadcastBinder") require(validClockBinding(attrs)) {
        "Unsupported local icon broadcast binding"
      }
      if (tag == "Var" || tag == "VariableCommand") {
        attrs["expression"]?.let(::expression)
        if (tag == "Var" && attrs["type"] == "string") {
          require(attrs.keys.all { it in setOf("name", "type", "expression") }) {
            "Unsupported local image variable attributes"
          }
          require(!attrs["expression"].isNullOrBlank()) { "Missing local image variable expression" }
          stringVariables += requireNotNull(attrs["name"])
        }
        if (tag == "VariableCommand") {
          require(attrs.keys.all { it in setOf("name", "expression", "delay") } &&
            !attrs["expression"].isNullOrBlank()) { "Unsupported local variable command" }
          attrs["delay"]?.let(::expression)
        }
      }
      if (tag == "Image" || tag == "DateTime") {
        attrs["src"]?.let { require(localPath.matches(it) && !it.startsWith('/')) { "Nonlocal image source" } }
        attrs["srcExp"]?.let {
          if (it.matches(Regex("@[A-Za-z_][A-Za-z0-9_]*"))) imageVariables += it.drop(1)
          else expression(it)
        }
      }
    })
    require(root == if (transform) "IconTransform" else "Icon") { "Unexpected local icon root" }
    require(stringVariables.containsAll(imageVariables)) { "Unverified computed image source" }
  }

  /** Thread-safe bounded exact-byte cache for validated authored XML manifests. */
  class ValidatedXmlCache {
    private class Key(val bytes: ByteArray) {
      private val hash = bytes.contentHashCode()
      override fun equals(other: Any?) = other is Key && bytes.contentEquals(other.bytes)
      override fun hashCode() = hash
    }

    private val entries = LinkedHashMap<Key, Unit>(64, 0.75f, true)

    fun validate(bytes: ByteArray, checkXml: (ByteArray) -> Unit) {
      if (bytes.size > PAIR_XML_LIMIT) {
        checkXml(bytes)
        return
      }
      val key = Key(bytes)
      synchronized(entries) {
        if (entries.containsKey(key)) return
      }
      checkXml(bytes)
      synchronized(entries) {
        if (entries.size >= 64 && !entries.containsKey(key)) {
          entries.keys.firstOrNull()?.let(entries::remove)
        }
        entries[Key(bytes.copyOf())] = Unit
      }
    }
  }

  /** Bounded SVG geometry, including elliptical arcs, without arbitrary expressions or URIs. */
  private fun maskPath(value: String) {
    require(value.length in 1..4096)
    val token = Regex("[MLHVCSQTAZmlhvcsqtaz]|[-+]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][-+]?[0-9]+)?")
    val tokens = token.findAll(value).map { it.value }.toList()
    require(tokens.joinToString("") == value.filterNot { it.isWhitespace() || it == ',' })
    require(tokens.firstOrNull() in setOf("M", "m") && tokens.lastOrNull() in setOf("Z", "z"))
    val arity = mapOf(
      'M' to 2, 'L' to 2, 'H' to 1, 'V' to 1, 'C' to 6,
      'S' to 4, 'Q' to 4, 'T' to 2, 'A' to 7, 'Z' to 0,
    )
    var index = 0
    var segments = 0
    while (index < tokens.size) {
      val command = tokens[index++].singleOrNull()?.uppercaseChar()
      val count = arity[command] ?: error("Invalid icon mask command")
      if (count == 0) continue
      var groups = 0
      while (index < tokens.size && tokens[index].first() !in "MLHVCSQTAZmlhvcsqtaz") {
        require(index + count <= tokens.size && ++segments <= 256)
        val params = DoubleArray(count) {
          val coordinate = tokens[index++].toDoubleOrNull()
          require(coordinate != null && coordinate.isFinite() && coordinate in -1000.0..1000.0)
          coordinate
        }
        if (command == 'A') {
          require(params[0] >= 0.0 && params[1] >= 0.0 &&
            (params[3] == 0.0 || params[3] == 1.0) && (params[4] == 0.0 || params[4] == 1.0))
        }
        groups++
      }
      require(groups > 0)
    }
  }

  private fun expression(value: String) {
    val arithmetic = quoted.replace(value) { match ->
      val path = match.groups[1]?.value ?: requireNotNull(match.groups[2]).value
      require(localPath.matches(path) && !path.startsWith('/') && !path.contains("..")) {
        "Nonlocal image expression literal"
      }
      "0"
    }
    require(arithmetic.matches(Regex("[\\sA-Za-z0-9_#.()+*/%<>=!&|?:,\\-]*"))) {
      "Unsupported local image expression"
    }
    require(Regex("\\b([A-Za-z_][A-Za-z0-9_]*)\\s*\\(").findAll(arithmetic)
      .all { it.groupValues[1] in pureFunctions }) { "Unsupported local expression function" }
  }
}
