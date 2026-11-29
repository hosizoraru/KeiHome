package os.kei.hyper.home.iconpack

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Derives fixed light and dark copies of a generated, system-following icons archive.
 *
 * HyperOS Home ignores `nightmode/res` for ordinary icons, so a system-following archive gives
 * each differing pair a generated MAML selector. Every selector enters Home's MAML path during
 * launch and return transitions. The static copies remove only selectors that this generator
 * can reproduce byte for byte from the archive's own day and night PNGs. The dark copy then
 * places the night PNG at the default path. Authored programs (clock, calendar, weather),
 * system-frontend compatibility descriptors (including phone companions), icons that another
 * resource can also serve, and unrecognized groups stay unchanged.
 *
 * Exactly one copy is active at a time; the caller swaps them when the system appearance
 * changes. Palette selectors are flattened too; [Result.paletteFlattened] tells the caller that
 * the original archive is still required while the live palette is enabled.
 */
internal object NativeAppearanceVariants {
  enum class Role { PRIMARY, LIGHT, DARK }

  data class Result(val flattened: Int, val paletteFlattened: Int, val retained: Int)

  class NothingToFlatten : IllegalArgumentException("No generated appearance selectors to flatten")

  private const val FANCY = "fancy_icons/"
  private const val DAY = "res/drawable-xxhdpi/"
  private const val NIGHT = "nightmode/res/drawable-xxhdpi/"
  private const val NIGHT_ROOT = "nightmode/"
  private const val PNG = ".png"
  private val PROGRAMS = setOf("fancy_icons", "animating_icons", "layer_animating_icons")
  private const val MAX_MANIFEST_BYTES = 64 * 1024
  private const val MAX_IMAGE_BYTES = 4 * 1024 * 1024

  /** The palette-backed original keeps live Monet coloring; otherwise follow the system mode. */
  fun target(night: Boolean, paletteEnabled: Boolean, paletteFlattened: Boolean): Role = when {
    paletteEnabled && paletteFlattened -> Role.PRIMARY
    night -> Role.DARK
    else -> Role.LIGHT
  }

  fun write(
    source: File,
    light: File,
    dark: File,
    check: () -> Unit = {},
    limits: IconPackLimits = IconPackLimits(),
    verifyDerived: Boolean = false,
  ): Result {
    require(setOf(source.canonicalFile, light.canonicalFile, dark.canonicalFile).size == 3)
    val plan = ZipFile(source).use { zip -> plan(zip, check, limits) }
    if (plan.flattened.isEmpty()) throw NothingToFlatten()
    val excluded = plan.flattened.flatMapTo(HashSet()) { it.files }
    val includes = { path: String -> path !in excluded }
    val darkAliases = plan.flattened.associate { "$DAY${it.name}.png" to "$NIGHT${it.name}.png" }
    RawIconArchive.write(source, light, includes = includes, check = check,
      maxOutputBytes = limits.maxInputBytes, limits = limits)
    RawIconArchive.write(source, dark, includes = includes, rawAliases = darkAliases,
      check = check, maxOutputBytes = limits.maxInputBytes, limits = limits)
    if (verifyDerived) {
      verifyDerivedCopies(source, light, dark, excluded, darkAliases, limits, check)
    }
    return Result(plan.flattened.size, plan.flattened.count { it.palette }, plan.retained)
  }

  /**
   * Proves via Central Directory `(crc, size, compressedSize, method)` parity against the already-
   * admitted [source] that [light] and [dark] contain only exact unchanged source entries (with
   * flattened selectors removed, and [darkAliases] pointing to each icon's night PNG).
   */
  private fun verifyDerivedCopies(
    source: File,
    light: File,
    dark: File,
    excluded: Set<String>,
    darkAliases: Map<String, String>,
    limits: IconPackLimits,
    check: () -> Unit,
  ) {
    require(light.isFile && light.length() in 1..limits.maxInputBytes) { "Derived light copy size limit" }
    require(dark.isFile && dark.length() in 1..limits.maxInputBytes) { "Derived dark copy size limit" }
    data class Sig(val crc: Long, val size: Long, val compressedSize: Long, val method: Int)
    val sourceSigs = HashMap<String, Sig>()
    ZipFile(source).use { zip ->
      zip.entries().asSequence().filterNot { it.isDirectory }.forEach { e ->
        check()
        sourceSigs[e.name] = Sig(e.crc, e.size, e.compressedSize, e.method)
      }
    }
    val expectedLight = sourceSigs.filterKeys { it !in excluded }
    val expectedDark = HashMap(expectedLight)
    for ((dest, src) in darkAliases) {
      expectedDark[dest] = requireNotNull(sourceSigs[src]) { "Missing dark alias source: $src" }
    }
    fun verifyArchive(file: File, expected: Map<String, Sig>, label: String) {
      ZipFile(file).use { zip ->
        var count = 0
        val seen = HashSet<String>(expected.size)
        zip.entries().asSequence().forEach { e ->
          check()
          require(!e.isDirectory && seen.add(e.name)) { "Unexpected/duplicate entry in derived $label: ${e.name}" }
          val want = requireNotNull(expected[e.name]) { "Unexpected entry in derived $label: ${e.name}" }
          require(Sig(e.crc, e.size, e.compressedSize, e.method) == want) {
            "Entry mismatch in derived $label: ${e.name}"
          }
          count++
        }
        require(count == expected.size) { "Entry count mismatch in derived $label ($count != ${expected.size})" }
      }
    }
    verifyArchive(light, expectedLight, "light")
    verifyArchive(dark, expectedDark, "dark")
  }

  private class Selector(
    val name: String,
    val files: Set<String>,
    val palette: Boolean,
  )
  private class Plan(val flattened: List<Selector>, val retained: Int)

  private fun plan(zip: ZipFile, check: () -> Unit, limits: IconPackLimits): Plan {
    require(zip.size() in 1..limits.maxEntries) { "Icon archive entry limit" }
    val entries = LinkedHashMap<String, ZipEntry>()
    val groups = LinkedHashMap<String, MutableSet<String>>()
    zip.entries().asSequence().forEach { entry ->
      check()
      require(entries.put(entry.name, entry) == null) { "Duplicate icon archive entry: ${entry.name}" }
      if (!entry.isDirectory && entry.name.startsWith(FANCY)) {
        val relative = entry.name.removePrefix(FANCY)
        val slash = relative.indexOf('/')
        if (slash > 0) groups.getOrPut(relative.substring(0, slash)) { linkedSetOf() } += entry.name
      }
    }
    fun read(name: String, limit: Int): ByteArray? {
      val entry = entries[name]?.takeIf { !it.isDirectory && it.size in 0..limit.toLong() } ?: return null
      return zip.getInputStream(entry).use { input ->
        val output = ByteArrayOutputStream(entry.size.toInt().coerceAtLeast(32))
        val buffer = ByteArray(16 * 1024)
        while (true) {
          check()
          val count = input.read(buffer)
          if (count < 0) break
          require(output.size().toLong() + count <= limit) { "Icon archive entry changed while reading" }
          output.write(buffer, 0, count)
        }
        output.toByteArray()
      }
    }
    // System frontends can ignore a flat override; their explicit descriptors stay authoritative.
    val systemNames = read(SystemIconFallbackManifest.PATH, SystemIconFallbackManifest.MAX_BYTES)
      ?.let { SystemIconFallbackManifest.decode(it).names }.orEmpty()
    val nonDirectoryPaths = entries.values.filterNot { it.isDirectory }.map { it.name }
    val competing = competingNames(nonDirectoryPaths)
    val generation = read(IconGenerationManifest.PATH, IconGenerationManifest.MAX_BYTES)?.let { bytes ->
      runCatching { IconGenerationManifest.decode(bytes) }.getOrNull()
    }
    val foreignProtected = protectedForeignNames(nonDirectoryPaths, generation)
    val flattened = ArrayList<Selector>()
    val maskCache = NativePaletteIcon.ValidatedMaskCache()
    var retained = 0
    for ((name, files) in groups) {
      check()
      val selector = if (name in systemNames || requiresDescriptor(name) || name in competing ||
        name in foreignProtected || "$FANCY$name/manifest.xml" !in files) null
        else recognize(name, files, ::read, maskCache)
      if (selector == null) retained++ else flattened += selector
    }
    return Plan(flattened, retained)
  }

  /**
   * Packages launching through a foreign class (e.g. `xyz.nextalone.nnngram/org.telegram.messenger.DefaultIcon`
   * or `org.telegram.messenger.beta/org.telegram.messenger.DefaultIcon`) must keep their `fancy_icons/`
   * descriptor intact in static light/dark copies; otherwise HyperOS Launcher falls through to a bare
   * foreign MAML program (like `fancy_icons/org.telegram.messenger.DefaultIcon/`) before checking flat PNGs.
   */
  private fun protectedForeignNames(
    paths: Collection<String>,
    generation: IconGenerationManifest?,
  ): Set<String> {
    val allOwners = hashSetOf<String>()
    for (path in paths) {
      CustomIconResources.owner(path)?.let(allOwners::add)
    }
    val protected = hashSetOf<String>()
    for (owner in allOwners) {
      val separator = owner.indexOf('#')
      if (separator <= 0 || separator >= owner.lastIndex) continue
      val pkg = owner.substring(0, separator)
      val cls = owner.substring(separator + 1)
      if (cls in allOwners || cls.startsWith("org.telegram.")) {
        protected += pkg
        protected += owner
      }
    }
    generation?.activeLauncherTargets?.forEach { flattened ->
      val component = IconPackComponent.parse(flattened) ?: return@forEach
      if (ForeignLauncherClasses.needsArchiveShield(component, allOwners)) {
        protected += component.packageName
        nativeLauncherActivityName(component)?.let(protected::add)
      }
    }
    return protected
  }

  /**
   * Phone companions get a descriptor even for equal artwork ([NativeRecommendedIconCompletion]);
   * their frontends can ignore a flat PNG. Activity names start with the package name.
   */
  private fun requiresDescriptor(name: String) = RecommendedPackageIcons.PHONE_TARGETS.any { target ->
    name == target || name.startsWith("$target.") || name.startsWith("$target#")
  }

  /**
   * Names another resource can serve once the selector is gone: static layer pairs, other
   * densities, root PNGs, animated programs and night MAML. Home may prefer any of them to the
   * default PNG, which only the day/night pair of a flattened selector replaces.
   */
  private fun competingNames(paths: Collection<String>): Set<String> {
    val names = HashSet<String>()
    for (path in paths) {
      val night = path.startsWith(NIGHT_ROOT)
      val parts = path.removePrefix(NIGHT_ROOT).split('/')
      val name = when {
        parts.size == 1 -> parts[0].removeSuffix(PNG).takeIf { it.length < parts[0].length }
        parts[0] == "res" && parts.size >= 3 && parts[1].startsWith("drawable") ->
          if (parts.size > 3) parts[2]
          else parts[2].removeSuffix(PNG).takeIf {
            it.length < parts[2].length && path != "$DAY$it$PNG" && path != "$NIGHT$it$PNG"
          }
        parts.size >= 3 && parts[0] in PROGRAMS && (night || "${parts[0]}/" != FANCY) -> parts[1]
        else -> null
      }
      if (!name.isNullOrEmpty()) names += name
    }
    return names
  }

  private fun recognize(
    name: String,
    files: Set<String>,
    read: (String, Int) -> ByteArray?,
    maskCache: NativePaletteIcon.ValidatedMaskCache,
  ): Selector? {
    if (!validNativeIconName(name)) return null
    val day = read("$DAY$name.png", MAX_IMAGE_BYTES) ?: return null
    val night = read("$NIGHT$name.png", MAX_IMAGE_BYTES) ?: return null
    val root = "$FANCY$name"
    val manifest = read("$root/manifest.xml", MAX_MANIFEST_BYTES) ?: return null
    val maskPath = "$root/mask.png"
    val bgPath = "$root/bg.png"
    val hasMask = maskPath in files
    val hasBg = bgPath in files
    if (hasMask != hasBg) return null
    val identical = day.contentEquals(night)
    val hasNight = "$root/night.png" in files
    val legacyExpanded = identical && hasNight
    val compact = identical && !legacyExpanded
    val expectedFiles = if (hasMask) {
      if (compact) setOf("$root/manifest.xml", "$root/day.png", maskPath, bgPath)
      else setOf("$root/manifest.xml", "$root/day.png", "$root/night.png", maskPath, bgPath)
    } else {
      if (compact) setOf("$root/manifest.xml", "$root/day.png")
      else setOf("$root/manifest.xml", "$root/day.png", "$root/night.png")
    }
    if (files != expectedFiles) return null
    val fancyDay = read("$root/day.png", MAX_IMAGE_BYTES) ?: return null
    if (!fancyDay.contentEquals(day)) return null
    if (!compact) {
      val fancyNight = read("$root/night.png", MAX_IMAGE_BYTES) ?: return null
      if (!fancyNight.contentEquals(night)) return null
    }
    if (!hasMask) {
      val size = try { NativeDayNightIcon.pngSize(day) } catch (_: IllegalArgumentException) { return null }
      val nightSize = try { NativeDayNightIcon.pngSize(night) } catch (_: IllegalArgumentException) { return null }
      if (nightSize != size) return null
      if (!NativeDayNightIcon.manifest(size, compact).contentEquals(manifest)) return null
      return Selector(name, files, palette = false)
    }
    val mask = read(maskPath, MAX_IMAGE_BYTES) ?: return null
    val background = read(bgPath, MAX_IMAGE_BYTES) ?: return null
    if (!NativePaletteIcon.recognizes(name, manifest, day, night, mask, background,
        legacyExpanded = legacyExpanded, maskCache = maskCache)) return null
    return Selector(name, files, palette = true)
  }
}
