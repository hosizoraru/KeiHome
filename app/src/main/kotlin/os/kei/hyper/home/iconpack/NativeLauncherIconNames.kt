package os.kei.hyper.home.iconpack

/** HyperOS uses the component's namespace, rather than global class-name uniqueness. */
internal fun nativeLauncherActivityName(
  target: IconPackComponent,
  contestedForeignClasses: Set<String> = emptySet(),
): String? {
  val activity = target.className ?: return null
  val fullName = if (activity.startsWith('.')) target.packageName + activity else activity
  return if (fullName.startsWith(target.packageName) &&
    ForeignLauncherClasses.isolatedForeignClass(target, contestedForeignClasses) == null
  ) fullName else "${target.packageName}#$fullName"
}

internal fun nativeLauncherIconNames(
  target: IconPackComponent,
  contestedForeignClasses: Set<String> = emptySet(),
): List<String> {
  val legacy = target.className?.let { if (it.startsWith('.')) target.packageName + it else it }
  val isolated = ForeignLauncherClasses.isolatedForeignClass(target, contestedForeignClasses)
  return listOfNotNull(nativeLauncherActivityName(target, contestedForeignClasses),
    legacy?.takeUnless { it == isolated }, target.packageName).distinct()
}

/** Qualified native stems are filenames, never Java component names or archive paths. */
internal fun validNativeIconName(value: String): Boolean {
  if (value.isEmpty() || value.length > 240 || value.toByteArray(Charsets.UTF_8).size > 240) return false
  val separator = value.indexOf('#')
  if (separator < 0) return value == "android" || ('.' in value && validDottedName(value))
  if (value.indexOf('#', separator + 1) >= 0) return false
  val owner = value.substring(0, separator)
  val activity = value.substring(separator + 1)
  return (owner == "android" || ('.' in owner && validDottedName(owner))) &&
    '.' in activity && validDottedName(activity)
}
