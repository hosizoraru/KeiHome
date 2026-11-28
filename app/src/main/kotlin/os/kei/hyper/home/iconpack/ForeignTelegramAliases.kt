package os.kei.hyper.home.iconpack

import java.util.zip.ZipFile

/** Static lookup and MAML use different filenames for a launcher class outside its APK namespace. */
internal object ForeignTelegramAliases {
  data class ShieldResult(
    val resources: Map<String, ByteArray> = emptyMap(),
    val shieldedOriginalNames: Set<String> = emptySet(),
    val shieldedAuthoredNames: Set<String> = emptySet(),
  )

  fun additions(archive: ZipFile, targets: List<IconPackComponent>, nativeLayers: Boolean, check: () -> Unit,
    original: (IconPackComponent, dark: Boolean) -> ByteArray?): Map<String, ByteArray> =
    build(archive, targets, nativeLayers, check, original).resources

  fun build(
    archive: ZipFile,
    targets: List<IconPackComponent>,
    nativeLayers: Boolean,
    check: () -> Unit,
    original: (IconPackComponent, dark: Boolean) -> ByteArray?,
  ): ShieldResult =
    build(
      paths = archive.entries().asSequence().filterNot { it.isDirectory }.map { it.name },
      targets = targets,
      nativeLayers = nativeLayers,
      check = check,
      read = { path ->
        archive.getInputStream(archive.getEntry(path)).use { it.readNBytes(CustomIconResources.MAX_BYTES + 1) }
      },
      original = original,
    )

  fun additions(
    paths: Sequence<String>, targets: List<IconPackComponent>, nativeLayers: Boolean, check: () -> Unit,
    read: (String) -> ByteArray,
    original: (IconPackComponent, dark: Boolean) -> ByteArray?,
  ): Map<String, ByteArray> =
    build(paths, targets, nativeLayers, check, read, original).resources

  fun build(
    paths: Sequence<String>,
    targets: List<IconPackComponent>,
    nativeLayers: Boolean,
    check: () -> Unit,
    read: (String) -> ByteArray,
    original: (IconPackComponent, dark: Boolean) -> ByteArray?,
  ): ShieldResult {
    val distinctTargets = targets.distinct()
    val foreignTargets = distinctTargets.filter { ForeignLauncherClasses.foreignClass(it) != null }
    if (foreignTargets.isEmpty()) return ShieldResult()
    val wanted = foreignTargets.flatMapTo(hashSetOf()) { target ->
      listOfNotNull(target.packageName, nativeLauncherActivityName(target))
    }
    val allOwners = hashSetOf<String>()
    val owners = linkedMapOf<String, MutableList<String>>()
    for (path in paths) {
      check()
      val owner = CustomIconResources.owner(path) ?: continue
      allOwners += owner
      if (owner in wanted) owners.getOrPut(owner) { arrayListOf() }.add(path)
    }
    val candidates = foreignTargets.filter { ForeignLauncherClasses.needsArchiveShield(it, allOwners) }
    if (candidates.isEmpty()) return ShieldResult()
    val shieldedOriginal = linkedSetOf<String>()
    val shieldedAuthored = linkedSetOf<String>()
    val resources = buildMap {
      var bytesCopied = 0L
      fun copy(source: String, target: String, sourcePaths: List<String>) {
        for (path in sourcePaths) {
          check()
          val payload = read(path)
          bytesCopied += payload.size
          require(payload.size <= CustomIconResources.MAX_BYTES &&
            bytesCopied <= NativeDefaultAliasCompletion.MAX_COPY_BYTES) { "Telegram icon aliases exceed the copy budget" }
          val (name, bytes) = CustomIconResources.rekey(path, payload, source, target)
          put(name, bytes)
        }
      }
      val activeCounts = distinctTargets.filter { it.className != null }.groupingBy { it.packageName }.eachCount()
      for (target in candidates) {
        check()
        val pkg = target.packageName
        val exact = nativeLauncherActivityName(target) ?: continue
        val exactResources = owners[exact].orEmpty()
        val packageResources = owners[pkg].orEmpty()
        if (exactResources.isEmpty() && packageResources.isNotEmpty()) {
          copy(pkg, exact, packageResources)
          shieldedAuthored += exact
        }

        // A foreign class can use the package MAML root. Only derive that root from an
        // activity when the package has a single active launcher component; multi-activity
        // foreign packages get an explicit MAML descriptor on their qualified component name.
        val singleLauncher = activeCounts[pkg] == 1
        val packageProgram = packageResources.any { isProgram(it, pkg) }
        val exactProgram = exactResources.filter { isProgram(it, exact) }
        val needsPackageProgram = singleLauncher && !packageProgram
        val needsExactProgram = !singleLauncher && exactProgram.isEmpty() && !packageProgram
        if (needsPackageProgram && exactProgram.isNotEmpty()) {
          copy(exact, pkg, exactProgram)
          shieldedAuthored += pkg
        }
        val needsExact = exactResources.isEmpty() && packageResources.isEmpty()
        val needsDescriptor = (needsPackageProgram && exactProgram.isEmpty()) || needsExactProgram
        if (!needsExact && !needsDescriptor) continue

        val authored = if (exactResources.isNotEmpty()) exactResources else packageResources
        // Never overwrite authored layered static resources with APK original artwork.
        if (authored.isNotEmpty() && flatPng(authored, false, read) == null) continue
        val day = flatPng(authored, false, read) ?: original(target, false) ?: continue
        val night = flatPng(authored, true, read)?.takeIf { NativeDayNightIcon.pngSize(it) == NativeDayNightIcon.pngSize(day) }
          ?: if (authored.isEmpty()) original(target, true) ?: day else day
        val fromOriginal = authored.isEmpty()
        if (needsExact) {
          putAll(NativeDayNightIcon.artworkEntries(exact, day, night, requiresNativeDescriptor = needsExactProgram))
          if (fromOriginal) shieldedOriginal += exact else shieldedAuthored += exact
        } else if (needsExactProgram) {
          val entries = NativeDayNightIcon.entries(exact, day, night)
          putAll(entries.filterKeys { it !in exactResources })
          shieldedAuthored += exact
        }
        if (needsPackageProgram) {
          val pkgDay = flatPng(packageResources, false, read) ?: day
          val pkgNight = flatPng(packageResources, true, read)
            ?.takeIf { NativeDayNightIcon.pngSize(it) == NativeDayNightIcon.pngSize(pkgDay) }
            ?: if (packageResources.isEmpty()) night else pkgDay
          // Keep flat fallbacks byte-identical to fancy_icons/$pkg/day.png & night.png so
          // GeneratedNativeIconValidator never rejects mismatched sizes or bytes.
          val entries = NativeDayNightIcon.entries(pkg, pkgDay, pkgNight)
          putAll(entries)
          if (nativeLayers) {
            val root = "layer_animating_icons/$pkg"
            put("$root/config.xml", CONFIG)
            put("$root/0/quiet/quietImage.png", pkgDay)
            put("nightmode/$root/config.xml", CONFIG)
            put("nightmode/$root/0/quiet/quietImage.png", pkgNight)
          }
          if (fromOriginal) shieldedOriginal += pkg else shieldedAuthored += pkg
        }
      }
    }
    return ShieldResult(resources, shieldedOriginal, shieldedAuthored)
  }

  private fun isProgram(path: String, owner: String): Boolean {
    val root = path.removePrefix("nightmode/").substringBefore('/')
    return when (root) {
      "fancy_icons", "animating_icons", "layer_animating_icons" ->
        path.removePrefix("nightmode/").startsWith("$root/$owner/")
      else -> false
    }
  }

  private fun flatPng(paths: List<String>, dark: Boolean, read: (String) -> ByteArray): ByteArray? {
    val path = paths.firstOrNull {
      it.startsWith("nightmode/") == dark && it.endsWith(".png") &&
        it.removePrefix("nightmode/").count { c -> c == '/' } in 0..2 &&
        !it.removePrefix("nightmode/").startsWith("fancy_icons/")
    } ?: return null
    val bytes = read(path)
    return bytes.takeIf { runCatching { NativeDayNightIcon.pngSize(it) }.isSuccess }
  }

  private val CONFIG = """
    <Config><Variables>
      <Variable name="layer0" type="string" value="0"/>
      <Variable name="layer_only_quiet0" type="string" value="true"/>
    </Variables></Config>
  """.trimIndent().toByteArray(Charsets.UTF_8)
}
