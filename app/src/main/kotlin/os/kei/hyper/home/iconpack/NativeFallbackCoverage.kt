package os.kei.hyper.home.iconpack

/** Unrecognized qualifiers or dynamic programs must still protect a pack's own artwork. */
internal fun nativeFallbackProtectedNames(paths: Sequence<String>): Set<String> = buildSet {
  for (path in paths) {
    NativeArchivePaths.owner(path)?.let(::add)
  }
}
