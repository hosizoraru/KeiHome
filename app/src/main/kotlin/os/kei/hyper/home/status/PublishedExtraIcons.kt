package os.kei.hyper.home.status

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import java.util.zip.ZipFile
import os.kei.hyper.home.iconpack.ColorOsFallbackRenderer
import os.kei.hyper.home.iconpack.CustomIconResources
import os.kei.hyper.home.iconpack.ExtraIcon
import os.kei.hyper.home.iconpack.ExtraIconStyle
import os.kei.hyper.home.iconpack.ForeignLauncherClasses
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.IconPackException
import os.kei.hyper.home.iconpack.NativeAdaptiveIconMask
import os.kei.hyper.home.iconpack.NativeDayNightIcon
import os.kei.hyper.home.iconpack.NativeIconShapeConfig
import os.kei.hyper.home.iconpack.NativeLayerViewport
import os.kei.hyper.home.iconpack.NativeMamlPair
import os.kei.hyper.home.iconpack.NativePaletteIcon
import os.kei.hyper.home.iconpack.PublishedDarkIconDimming
import os.kei.hyper.home.iconpack.nativeLauncherActivityName
import os.kei.hyper.home.iconpack.nativeLauncherIconNames
import os.kei.hyper.home.iconpack.validNativeIconName

/** Replaces the night branch of static icons while keeping existing day artwork and palette masks. */
internal object PublishedExtraIcons {
  private const val MAX_IMAGE = 4 * 1024 * 1024
  private const val DRAWABLE = "res/drawable-xxhdpi/"
  private val paletteFiles = setOf("manifest.xml", "day.png", "night.png", "mask.png", "bg.png")
  private val ordinary = Regex("(?:res/drawable(?:-[A-Za-z0-9-]+)*/)?([^/]+)\\.(?:png|webp)")
  private val layeredStatic = Regex("res/drawable(?:-[A-Za-z0-9-]+)*/([^/]+)/([01])\\.(?:png|webp)")

  fun replacements(
    context: Context, archive: ZipFile, targets: List<IconPackComponent>, packages: Set<String>,
    check: () -> Unit,
  ): Map<String, ByteArray> {
    val paths = archive.entries().asSequence().filterNot { it.isDirectory }.map { it.name }.toSet()
    return replacements(context, paths, { path, limit -> archive.readBounded(path, limit) }, targets, packages, check)
  }

  fun replacements(
    context: Context,
    paths: Set<String>,
    read: (String, Int) -> ByteArray?,
    targets: List<IconPackComponent>,
    packages: Set<String>,
    check: () -> Unit,
    shapeOverride: NativeAdaptiveIconMask? = null,
    useExplicitShape: Boolean = false,
    fixedDark: Boolean = false,
    extraStyle: ExtraIconStyle = ExtraIconStyle.DEFAULT,
    onApplied: ((String) -> Unit)? = null,
    colorOsStyle: String = "classic",
    colorOsMask: Bitmap? = null,
    useStyleGeometry: Boolean = false,
    dimLightTonedNight: Boolean = false,
    onReplaced: ((Collection<String>, Set<String>) -> Unit)? = null,
  ): Map<String, ByteArray> {
    if (packages.isEmpty()) return emptyMap()
    val selected = ExtraIcon.entries.filter { it.packageName in packages }
      .associateWith { icon -> targets.filter(icon::accepts) }
      .filterValues { it.isNotEmpty() }
    if (selected.isEmpty()) return emptyMap()
    val renderer = ColorOsFallbackRenderer(context, style = colorOsStyle, useStyleGeometry = useStyleGeometry)
    val wantedOwners = hashSetOf<String>()
    for ((_, applications) in selected) {
      for (target in applications) {
        wantedOwners.addAll(nativeLauncherIconNames(target))
      }
    }
    val byOwner = hashMapOf<String, MutableList<String>>()
    for (path in paths) {
      val owner = CustomIconResources.owner(path) ?: continue
      if (owner in wantedOwners) byOwner.getOrPut(owner) { mutableListOf() }.add(path)
    }
    val shape = if (useExplicitShape) shapeOverride else (
      IconMaskPolicy.fromConfig(read(NativeIconShapeConfig.PATH, NativeIconShapeConfig.MAX_BYTES))
        ?: IconMaskPolicy.forceHyperOs4().resolve(null)
      )
    return buildMap {
      for ((icon, applications) in selected) {
        val written = hashSetOf<String>()
        for (target in applications) {
          val foreign = ForeignLauncherClasses.foreignClass(target)
          // Never touch or overwrite a bare foreign activity class owned by another upstream app.
          val aliases = nativeLauncherIconNames(target).filterNot { foreign != null && it == foreign }
          val existing = aliases.filter { it in byOwner }
          // Uncovered apps need BOTH their qualified activity name and (when single-activity) their
          // package root so Settings, Recents, Notifications, and foreign-class Launcher lookups match.
          val names = existing.ifEmpty {
            buildList {
              nativeLauncherActivityName(target)?.let(::add)
              if (applications.size == 1 || isEmpty()) add(target.packageName)
            }.distinct()
          }.filterNot(written::contains)
          val rendered = mutableMapOf<Int, ByteArray?>()
          val plans = names.map { name ->
            plan(read, name, byOwner[name].orEmpty(), shape, check) {
              renderer.renderExtra(icon, target, 192, shape, original = true, check = check)?.toPng()
            }
          }
          // A component must keep authored programs reachable through all of its aliases.
          if (plans.any { it == null }) continue
          for (plan in plans.filterNotNull()) {
            if (plan.size !in rendered) {
              val rawDark = renderer.renderExtra(
                icon, target, plan.size, shape, extraStyle = extraStyle, colorOsMask = colorOsMask, check = check,
              )?.toPng()
              rendered[plan.size] = if (rawDark != null && dimLightTonedNight && extraStyle.isLightToned) {
                PublishedDarkIconDimming.dimPngBytes(rawDark)
              } else rawDark
            }
            val dark = rendered[plan.size] ?: continue
            val entries = when {
              plan.palette != null -> {
                val (mask, background) = plan.palette
                val dayForPalette = if (fixedDark) dark else plan.day
                NativePaletteIcon.entries(plan.name, dayForPalette, dark, mask, background,
                  legacyExpanded = onReplaced == null && "fancy_icons/${plan.name}/night.png" in paths,
                  legacyScalarBinders = plan.legacyScalarBinders)
              }
              fixedDark -> NativeDayNightIcon.artworkEntries(
                plan.name, dark, dark, requiresNativeDescriptor = plan.hasFancy || plan.hasLayered,
              )
              plan.nightPath != null -> buildMap {
                if (plan.flat.isNotEmpty() || "$DRAWABLE${plan.name}.png" in paths) {
                  put("nightmode/$DRAWABLE${plan.name}.png", dark)
                }
                put(plan.nightPath, dark)
              }
              else -> NativeDayNightIcon.entries(plan.name, plan.day, dark)
            }
            val filtered = entries.filterKeys {
              it.startsWith("fancy_icons/") || it !in paths || it.startsWith("nightmode/") || fixedDark
            }
            putAll(filtered)
            if (plan.palette != null || fixedDark || plan.nightPath == null) {
              val replaced = buildList {
                if (plan.palette != null || fixedDark || plan.nightPath == null) addAll(plan.fancyPaths)
                addAll(plan.layeredPaths)
              }
              if (replaced.isNotEmpty()) onReplaced?.invoke(replaced, filtered.keys)
            } else if (plan.layeredPaths.isNotEmpty()) {
              onReplaced?.invoke(plan.layeredPaths, filtered.keys)
            }
            for (path in plan.flat) {
              val base = path.removePrefix("nightmode/")
              if (fixedDark) put(base, dark)
              put("nightmode/$base", dark)
            }
            written.add(plan.name)
            onApplied?.invoke(plan.name)
          }
        }
      }
    }
  }

  private data class Plan(
    val name: String,
    val day: ByteArray,
    val size: Int,
    val flat: List<String>,
    val layeredPaths: List<String>,
    val fancyPaths: List<String>,
    val nightPath: String?,
    val palette: Pair<ByteArray, ByteArray>?,
    val legacyScalarBinders: Boolean,
    val hasFancy: Boolean,
    val hasLayered: Boolean,
  )

  private fun plan(
    read: (String, Int) -> ByteArray?,
    name: String,
    owned: List<String>,
    shape: NativeAdaptiveIconMask?,
    check: () -> Unit,
    original: () -> ByteArray?,
  ): Plan? {
    check()
    if (!validNativeIconName(name)) return null
    val flat = owned.filter { ordinary.matches(it.removePrefix("nightmode/")) }
    val layered = owned.filter { layeredStatic.matches(it.removePrefix("nightmode/")) }
    val root = "fancy_icons/$name/"
    val fancy = owned.filter { it.startsWith(root) }
    if (owned.any { it !in flat && it !in layered && it !in fancy }) return null
    val manifest = read(root + "manifest.xml", 32 * 1024)
    val authoredPair = try { manifest?.let { NativeMamlPair.parse(it, check) } }
      catch (_: IconPackException) { null }
    val day = read(root + (authoredPair?.light ?: "day.png"), MAX_IMAGE)
      ?: read("$DRAWABLE$name.png", MAX_IMAGE)
      ?: flat.firstOrNull { !it.startsWith("nightmode/") }?.let { read(it, MAX_IMAGE) }
      ?: composeLayeredDay(layered, read, shape, check)
      ?: (if (owned.isEmpty()) original() else null) ?: return null
    val size = try { NativeDayNightIcon.pngSize(day) } catch (_: IllegalArgumentException) { return null }
    if (size !in 32..512) return null
    val compact = manifest?.contentEquals(NativeDayNightIcon.manifest(size, true)) == true
    val pair = authoredPair ?: if (manifest?.contentEquals(NativeDayNightIcon.manifest(size, false)) == true)
      NativeMamlPair("day.png", "night.png") else null
    val mask = read(root + "mask.png", MAX_IMAGE)
    val background = read(root + "bg.png", MAX_IMAGE)
    val palette = if (manifest != null && mask != null && background != null &&
      fancy.all { it.removePrefix(root) in paletteFiles } &&
      NativePaletteIcon.recognizes(name, manifest, day,
        read(root + "night.png", MAX_IMAGE) ?: day, mask, background)) mask to background else null
    val compactResources = compact && fancy.all { it.removePrefix(root) in setOf("day.png", "manifest.xml") }
    if (fancy.isNotEmpty() && palette == null && !compactResources &&
      (pair == null || fancy.any { it.removePrefix(root) !in setOf("manifest.xml", pair.light, pair.dark) })) return null
    val nightPath = pair?.takeIf { it.light != it.dark }?.let { root + it.dark }
    return Plan(
      name = name,
      day = day,
      size = size,
      flat = flat,
      layeredPaths = layered,
      fancyPaths = fancy,
      nightPath = nightPath,
      palette = palette,
      legacyScalarBinders = palette != null && manifest!!.decodeToString().contains("#palette_enabled"),
      hasFancy = fancy.isNotEmpty(),
      hasLayered = layered.isNotEmpty(),
    )
  }

  private fun composeLayeredDay(
    layered: List<String>,
    read: (String, Int) -> ByteArray?,
    shape: NativeAdaptiveIconMask?,
    check: () -> Unit,
  ): ByteArray? {
    val dayLayered = layered.filterNot { it.startsWith("nightmode/") }
    if (dayLayered.isEmpty()) return null
    val layer0Path = dayLayered.firstOrNull { it.endsWith("/0.png") || it.endsWith("/0.webp") } ?: return null
    val dir = layer0Path.substringBeforeLast('/')
    val layer1Path = dayLayered.firstOrNull { it == "$dir/1.png" || it == "$dir/1.webp" } ?: return null
    val bytes0 = read(layer0Path, MAX_IMAGE) ?: return null
    val bytes1 = read(layer1Path, MAX_IMAGE) ?: return null
    check()
    val size = 192
    val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    try {
      val bounds = Rect(0, 0, size, size)
      val layerBounds = NativeLayerViewport.bounds(bounds)
      val canvas = Canvas(out)
      val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
      for (bytes in listOf(bytes0, bytes1)) {
        check()
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        try { canvas.drawBitmap(decoded, null, layerBounds, paint) } finally { decoded.recycle() }
      }
      val finalBitmap = IconMaskPolicy.clipIfExceeds(out, shape, check)
      return finalBitmap.toPng()
    } catch (failure: Throwable) {
      out.recycle()
      if (failure is InterruptedException) throw failure
      return null
    }
  }

  private fun ZipFile.readBounded(path: String, limit: Int): ByteArray? {
    val entry = getEntry(path) ?: return null
    if (entry.size !in 1..limit.toLong()) return null
    return getInputStream(entry).use { it.readNBytes(limit + 1) }.takeIf { it.size <= limit }
  }

  private fun Bitmap.toPng(): ByteArray = try {
    ByteArrayOutputStream().also { check(compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
  } finally {
    recycle()
  }
}
