package os.kei.hyper.home.data

import android.content.SharedPreferences
import java.lang.reflect.Proxy

/**
 * Reusable in-memory [SharedPreferences] fake for JVM unit tests.
 * Supports commit failure/exception simulation, read-only guards, write counters, and snapshots.
 */
internal class FakeSharedPreferences(
  initial: Map<String, Any?> = emptyMap(),
  var commitSucceeds: Boolean = true,
  var commitThrows: Throwable? = null,
  var readOnly: Boolean = false,
) {
  val values = LinkedHashMap<String, Any?>(initial)
  val snapshots = mutableListOf<Map<String, Any?>>()
  var commits = 0
    private set
  var applies = 0
    private set
  var writes = 0
    private set

  val preferences: SharedPreferences = Proxy.newProxyInstance(
    SharedPreferences::class.java.classLoader,
    arrayOf(SharedPreferences::class.java),
  ) { proxy, method, args ->
    when (method.name) {
      "hashCode" -> System.identityHashCode(proxy)
      "equals" -> proxy === args?.firstOrNull()
      "toString" -> "FakeSharedPreferences"
      "getAll" -> HashMap(values)
      "getString" -> values[args[0] as String] as? String ?: args[1] as? String
      "getStringSet" -> {
        @Suppress("UNCHECKED_CAST")
        (values[args[0] as String] as? Set<String>)?.let(::LinkedHashSet) ?: args[1]
      }
      "getInt" -> values[args[0] as String] as? Int ?: args[1] as Int
      "getLong" -> values[args[0] as String] as? Long ?: args[1] as Long
      "getFloat" -> values[args[0] as String] as? Float ?: args[1] as Float
      "getBoolean" -> values[args[0] as String] as? Boolean ?: args[1] as Boolean
      "contains" -> values.containsKey(args[0] as String)
      "edit" -> createEditor()
      "registerOnSharedPreferenceChangeListener",
      "unregisterOnSharedPreferenceChangeListener" -> Unit
      else -> error("Unexpected SharedPreferences.${method.name}")
    }
  } as SharedPreferences

  fun openAppPreferences() = AppPreferences(preferences, SystemIconFallback.entries)

  private fun createEditor(): SharedPreferences.Editor {
    val staged = LinkedHashMap<String, Any?>()
    val removed = LinkedHashSet<String>()
    var clearRequested = false
    lateinit var editor: SharedPreferences.Editor
    editor = Proxy.newProxyInstance(
      SharedPreferences.Editor::class.java.classLoader,
      arrayOf(SharedPreferences.Editor::class.java),
    ) { _, method, args ->
      when (method.name) {
        "putString", "putInt", "putLong", "putFloat", "putBoolean" -> {
          val key = args[0] as String
          if (args[1] == null) {
            staged.remove(key)
            removed.add(key)
          } else {
            removed.remove(key)
            staged[key] = args[1]
          }
          editor
        }
        "putStringSet" -> {
          val key = args[0] as String
          @Suppress("UNCHECKED_CAST")
          val set = args[1] as? Set<String>
          if (set == null) {
            staged.remove(key)
            removed.add(key)
          } else {
            removed.remove(key)
            staged[key] = LinkedHashSet(set)
          }
          editor
        }
        "remove" -> {
          val key = args[0] as String
          staged.remove(key)
          removed.add(key)
          editor
        }
        "clear" -> {
          clearRequested = true
          staged.clear()
          removed.clear()
          editor
        }
        "commit" -> {
          if (readOnly) error("Read-only preferences must not be mutated")
          commitThrows?.let { throw it }
          commits += 1
          writes += 1
          if (commitSucceeds) {
            applyChanges(clearRequested, removed, staged)
          }
          commitSucceeds
        }
        "apply" -> {
          if (readOnly) error("Read-only preferences must not be mutated")
          applies += 1
          writes += 1
          applyChanges(clearRequested, removed, staged)
          Unit
        }
        else -> error("Unexpected SharedPreferences.Editor.${method.name}")
      }
    } as SharedPreferences.Editor
    return editor
  }

  private fun applyChanges(
    clearRequested: Boolean,
    removed: Set<String>,
    staged: Map<String, Any?>,
  ) {
    if (clearRequested) values.clear()
    removed.forEach(values::remove)
    values.putAll(staged)
    snapshots += LinkedHashMap(values)
  }
}
