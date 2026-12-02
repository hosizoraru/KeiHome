package os.kei.hyper.home.iconpack

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.max

/**
 * Keeps a trigger-driven native layer program's frame rate only for its back-home animation.
 *
 * HyperOS Home's Rust MAML ticks a program at its root `frameRate` while the icon is visible, so a
 * layer program that declares 60 or 120 there keeps Home rendering at that rate on an idle
 * desktop. Stock HyperOS layer programs declare 0 and raise the rate around `back_home_*`.
 *
 * Home 9262 sends `back_home_start`/`back_home_finish` only to a short-lived transition view that
 * it creates for each return and then destroys; persistent desktop, folder and thumbnail views
 * receive `init`, `present`, `resume` and `pause`. Folme needs ticks to draw its steps: with a
 * root rate of 0 alone the transition view jumps to its end state. `FrameRateCommand` writes one
 * rate slot per program (last write wins) and a later command does not cancel an earlier delayed
 * one, so only the finish trigger schedules the lowering:
 *
 * - root `frameRate` becomes 0.
 * - `back_home_start` raises the source rate.
 * - `back_home_finish` raises it and lowers it once its motion has settled.
 * - `resume` can arrive alongside `back_home_finish` and keeps its authored commands.
 * - Remaining lifecycle triggers set 0 immediately, with a `pause` trigger added if needed.
 *
 * Only closed programs whose motion is spring `FolmeCommand`s or bounded keyframe `play(a,b)`
 * commands started by `back_home_finish` are rewritten. `back_home_start` and `back_home_finish`
 * each use a dedicated trigger. Folme configs, commands and keyframe tracks carry only attributes
 * that keep their timing bounded. Time-driven, Lottie, function and rate-controlled programs are returned
 * unchanged (`null`).
 */
internal object LayerProgramIdleRate {
  const val REVISION = "layer-idle-rate-3"
  const val MAX_BYTES = 64 * 1024
  /** Extra frames after the slowest finish motion has settled. */
  internal const val SETTLE_MARGIN_MS = 250
  private const val MAX_WINDOW_MS = 30_000
  private const val MAX_MOTION_MS = MAX_WINDOW_MS - SETTLE_MARGIN_MS

  private val limits = IconPackLimits(maxXmlBytes = MAX_BYTES, maxMappings = 1024)
  private val programPath = Regex("(?:nightmode/)?layer_animating_icons/[^/]+/[0-9]+/fancy/manifest\\.xml")
  private val lifecycle = setOf("init", "present", "resume", "pause",
    "back_home_start", "back_home_finish", "back_home_cancel")
  private val passiveTags = setOf("FolmeState", "FolmeConfig", "Group", "Image", "Rectangle", "Var",
    "PositionAnimation", "AlphaAnimation", "Item")
  /** Timer and appearance updaters redraw on their own; frames are not needed between their ticks. */
  private val updaters = setOf("DarkMode", "DateTime.Day", "DateTime.Hour", "DateTime.Minute", "DateTime.Second")
  private val timeReference = Regex("#(?:time_sys|time|second|minute|hour12|hour24|date|month|year|day_of_week)\\b")
  private val stateList = Regex("'[A-Za-z_][A-Za-z0-9_]*'(?:, *'[A-Za-z_][A-Za-z0-9_]*')*")
  private val keyframePlay = Regex("play\\((0|[1-9][0-9]{0,4}),(0|[1-9][0-9]{0,4})\\)")
  /** Attributes allowed on Folme configs, commands and keyframe items with bounded timing. */
  private val folmeConfigAttrs = setOf("name", "property", "ease", "fromSpeed")
  private val folmeCommandAttrs = setOf("target", "states", "command", "config")
  private val animationCommandAttrs = setOf("target", "command")
  private val keyframeItemAttrs = setOf("time", "x", "y", "value")
  private val transitions = setOf("back_home_start", "back_home_finish")

  fun isProgramPath(path: String): Boolean = programPath.matches(path)

  /** Returns the bounded program, or `null` when [bytes] is not a recognized trigger-driven program. */
  fun normalize(bytes: ByteArray, check: () -> Unit = {}): ByteArray? {
    val root = try {
      parse(bytes, check)
    } catch (_: IconPackException) {
      null
    } ?: return null
    val rateText = root.attrs["frameRate"] ?: return null
    val rate = rateText.toIntOrNull()?.takeIf { it in 1..120 && it.toString() == rateText } ?: return null
    // Time updaters are allowed only because no attribute may read a time variable (motionByTrigger).
    val updater = root.attrs["useVariableUpdater"]
    if (updater != null && updater != "none" && !updater.split(',').all { it in updaters }) return null
    val motion = motionByTrigger(root) ?: return null

    val rewritten = Node(root.tag, LinkedHashMap(root.attrs).apply { put("frameRate", "0") })
    for (child in root.children) {
      if (child.tag != "ExternalCommands") {
        rewritten.children += child
        continue
      }
      val commands = Node(child.tag, child.attrs)
      var pauses = false
      for (trigger in child.children) {
        val actions = trigger.attrs.getValue("action").split(',')
        pauses = pauses || "pause" in actions
        commands.children += Node(trigger.tag, trigger.attrs).apply {
          children += trigger.children
          when {
            "back_home_finish" in actions -> {
              children += rateCommand(rate)
              val window = motion.getValue(trigger) + SETTLE_MARGIN_MS
              children += rateCommand(0, window)
            }
            "back_home_start" in actions -> children += rateCommand(rate)
            "resume" !in actions -> children += rateCommand(0)
          }
        }
      }
      if (!pauses) {
        commands.children += Node("Trigger", linkedMapOf("action" to "pause")).apply { children += rateCommand(0) }
      }
      rewritten.children += commands
    }
    val output = buildString {
      append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
      write(rewritten, 0)
    }.toByteArray(Charsets.UTF_8)
    return output.takeIf { it.size <= MAX_BYTES }
  }

  /** Settle time of a Folme spring (`-2,damping,response`) to about 1% of its travel. */
  internal fun springSettleMs(damping: Double, response: Double): Int {
    val periods = max(1.05, 4.6 / (2 * PI * damping))
    // Tolerate binary rounding so a whole-millisecond product does not round up by one.
    return ceil(response * 1000 * periods - 1e-6).toInt()
  }

  private class Node(val tag: String, val attrs: Map<String, String>) {
    val children = mutableListOf<Node>()
  }

  private fun rateCommand(rate: Int, delay: Int? = null) = Node("FrameRateCommand",
    linkedMapOf("rate" to rate.toString()).apply { if (delay != null) put("delay", delay.toString()) })

  private fun parse(bytes: ByteArray, check: () -> Unit): Node? {
    val stack = ArrayList<Node>()
    var root: Node? = null
    var text = false
    BoundedPackXml.read(bytes, limits, check,
      start = { tag, attrs, _ ->
        val node = Node(tag, attrs)
        if (stack.isEmpty()) root = node else stack.last().children += node
        stack += node
      },
      text = { value, _ -> if (value.isNotBlank()) text = true },
      end = { _, _ -> stack.removeAt(stack.lastIndex) })
    return root.takeUnless { text }
  }

  /**
   * Maps every lifecycle trigger to the time its motion needs, or `null` when anything in the
   * program could change the picture without a trigger, motion is started outside
   * `back_home_finish`, or its duration cannot be bounded.
   */
  private fun motionByTrigger(root: Node): Map<Node, Int>? {
    if (root.attrs.values.any { timeReference.containsMatchIn(it) }) return null
    val springs = hashMapOf<String, Int>()
    val keyframeImages = hashSetOf<String>()
    var external: Node? = null
    fun visit(node: Node, parent: Node?): Boolean {
      val allowed = when (node.tag) {
        "ExternalCommands" -> parent === root && external == null && node.attrs.isEmpty()
        // A Trigger under a Var threshold reacts to value changes, not to the lifecycle.
        "Trigger" -> parent?.tag == "ExternalCommands"
        "FolmeCommand", "AnimationCommand" -> parent?.tag == "Trigger"
        in passiveTags -> parent?.tag != "ExternalCommands" && parent?.tag != "Trigger"
        else -> false
      }
      if (!allowed) return false
      if (node.tag == "ExternalCommands") external = node
      if (node.attrs.values.any { timeReference.containsMatchIn(it) }) return false
      when (node.tag) {
        "FolmeConfig" -> {
          if (!folmeConfigAttrs.containsAll(node.attrs.keys)) return false
          val name = node.attrs["name"] ?: return false
          val settle = springSettle(node.attrs["ease"]) ?: return false
          if (springs.put(name, settle) != null) return false
        }
        "FolmeCommand" -> if (!folmeCommandAttrs.containsAll(node.attrs.keys)) return false
        "AnimationCommand" -> if (node.attrs.keys != animationCommandAttrs) return false
        "PositionAnimation", "AlphaAnimation" -> {
          if (parent?.tag != "Image" || node.attrs.isNotEmpty()) return false
          keyframeImages += parent.attrs["name"] ?: return false
        }
        // Keyframes only: an Item elsewhere would belong to an element this check does not know.
        "Item" -> if ((parent?.tag != "PositionAnimation" && parent?.tag != "AlphaAnimation") ||
          !keyframeItemAttrs.containsAll(node.attrs.keys)) return false
      }
      return node.children.all { visit(it, node) }
    }
    if (!root.children.all { visit(it, root) }) return null
    val triggers = external?.children.orEmpty()
    if (triggers.isEmpty()) return null

    val initialized = hashSetOf<String>()
    val transitionTriggers = hashSetOf<String>()
    val motion = linkedMapOf<Node, Int>()
    for (trigger in triggers) {
      if (trigger.tag != "Trigger" || trigger.attrs.keys != setOf("action")) return null
      val actions = trigger.attrs.getValue("action").split(',')
      if (!actions.all { it in lifecycle }) return null
      if ("resume" in actions && ("pause" in actions || "back_home_cancel" in actions)) return null
      // A transition trigger raises the rate, so it must not also fire on a persistent view, and
      // each transition owns one trigger: a second finish would lower the rate under the first.
      val transition = actions.filter { it in transitions }
      if (transition.isNotEmpty() && (actions.size != 1 || !transitionTriggers.add(transition.single()))) return null
      if (trigger.children.isEmpty()) return null
      var longest = 0
      for (command in trigger.children) {
        if (command.children.isNotEmpty()) return null
        val duration = when (command.tag) {
          "FolmeCommand" -> when (command.attrs["command"]) {
            "setTo", "cancel" -> 0
            "to", "fromTo" -> {
              val configs = command.attrs["config"]?.takeIf(stateList::matches) ?: return null
              configs.split(',').maxOf { springs[it.trim().removeSurrounding("'")] ?: return null }
            }
            else -> return null
          }
          "AnimationCommand" -> {
            val target = command.attrs["target"]?.takeIf { it in keyframeImages } ?: return null
            val range = keyframePlay.matchEntire(command.attrs["command"].orEmpty()) ?: return null
            val start = range.groupValues[1].toInt()
            val end = range.groupValues[2].toInt()
            if (end < start || end - start > MAX_MOTION_MS) return null
            if ("init" in actions) initialized += target
            end - start
          }
          else -> return null
        }
        longest = max(longest, duration)
      }
      // Only the finish trigger keeps frames after it returns; motion elsewhere would stall.
      if (longest > 0 && "back_home_finish" !in actions) return null
      if (longest > MAX_MOTION_MS) return null
      motion[trigger] = longest
    }
    if (motion.values.none { it > 0 }) return null
    // An uncommanded keyframe track would play on its own; leave such programs to their root rate.
    if (!initialized.containsAll(keyframeImages)) return null
    return motion
  }

  private fun springSettle(ease: String?): Int? {
    val values = ease?.split(',')?.map { it.trim().toDoubleOrNull() ?: return null } ?: return null
    if (values.size != 3 || values[0] != -2.0) return null
    val damping = values[1]
    val response = values[2]
    if (!damping.isFinite() || !response.isFinite() || damping <= 0.0 || damping > 4.0 ||
      response <= 0.0 || response > 10.0) return null
    val periods = max(1.05, 4.6 / (2 * PI * damping))
    val settle = ceil(response * 1000 * periods - 1e-6)
    if (!settle.isFinite() || settle > MAX_MOTION_MS.toDouble()) return null
    return settle.toInt()
  }

  private fun StringBuilder.write(node: Node, depth: Int) {
    repeat(depth) { append("  ") }
    append('<').append(node.tag)
    node.attrs.forEach { (key, value) -> append(' ').append(key).append("=\"").append(escape(value)).append('"') }
    if (node.children.isEmpty()) {
      append(" />\n")
      return
    }
    append(">\n")
    node.children.forEach { write(it, depth + 1) }
    repeat(depth) { append("  ") }
    append("</").append(node.tag).append(">\n")
  }

  private fun escape(value: String): String = buildString(value.length) {
    for (character in value) when (character) {
      '&' -> append("&amp;")
      '<' -> append("&lt;")
      '>' -> append("&gt;")
      '"' -> append("&quot;")
      '\t' -> append("&#9;")
      '\n' -> append("&#10;")
      '\r' -> append("&#13;")
      else -> append(character)
    }
  }
}
