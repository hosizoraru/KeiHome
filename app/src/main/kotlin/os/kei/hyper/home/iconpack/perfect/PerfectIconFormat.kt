package os.kei.hyper.home.iconpack.perfect

import java.io.File
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import os.kei.hyper.home.iconpack.IconPackArchive
import os.kei.hyper.home.iconpack.IconPackException
import os.kei.hyper.home.iconpack.validNativeIconName
import os.kei.hyper.home.xposed.LocalStaticImageValidator

internal data class PerfectIconBlob(val path: String, val sha: String, val size: Long, val source: String = path)

internal data class StaticLayerPair(
  val background: PerfectIconBlob,
  val foreground: PerfectIconBlob,
) {
  val isCustom: Boolean
    get() = background.source.startsWith(PerfectCustomStatic.SOURCE_PREFIX) ||
      foreground.source.startsWith(PerfectCustomStatic.SOURCE_PREFIX)

  fun toList(): List<PerfectIconBlob> = listOf(background, foreground)
}

internal data class StaticIconEntry(
  val id: String,
  val flat: PerfectIconBlob? = null,
  val layers: StaticLayerPair? = null,
) {
  init { require(flat != null || layers != null) }

  fun dayBlobs(): List<PerfectIconBlob> = flat?.let(::listOf) ?: requireNotNull(layers).toList()

  fun nightInputs(): List<PerfectIconBlob>? {
    if (layers?.isCustom == true) return null
    return when {
      flat != null -> {
        val sourcePrefix = flat.source.removeSuffix(".png")
        val sameTheme = layers != null &&
          layers.background.source == "$sourcePrefix/0.png" &&
          layers.foreground.source == "$sourcePrefix/1.png"
        if (sameTheme) listOf(flat, layers.background, layers.foreground) else listOf(flat)
      }
      layers != null -> layers.toList()
      else -> null
    }
  }

  fun allBlobs(): List<PerfectIconBlob> = buildList(3) {
    flat?.let(::add)
    layers?.let { add(it.background); add(it.foreground) }
  }
}

internal data class DynamicIconGroup(
  val id: String,
  val resources: Map<String, PerfectIconBlob>,
  val quietOnly: Boolean = false,
)

internal data class PerfectIconPlan(
  val staticIcons: Map<String, StaticIconEntry>,
  val dynamicGroups: Map<String, DynamicIconGroup>,
  val staticIds: Set<String>,
  val dynamicIds: Set<String>,
  val rejectedDynamic: Map<String, String> = emptyMap(),
  val rejectedStatic: Map<String, String> = emptyMap(),
  val ignoredUpstreamCount: Int = 0,
) {
  val hasLayerDirectory: Boolean get() = dynamicGroups.isNotEmpty()
  val isEmpty: Boolean get() = staticIcons.isEmpty() && dynamicGroups.isEmpty()

  fun allBlobs(): Sequence<PerfectIconBlob> = sequence {
    staticIcons.values.forEach { yieldAll(it.allBlobs()) }
    dynamicGroups.values.forEach { yieldAll(it.resources.values) }
  }

  /** Materialized archive-path view for stable publication hashing and test inspection. */
  val files: Map<String, PerfectIconBlob> by lazy(LazyThreadSafetyMode.NONE) {
    sortedMapOf<String, PerfectIconBlob>().apply {
      staticIcons.forEach { (id, entry) ->
        entry.flat?.let { put("res/drawable-xxhdpi/$id.png", it) }
        entry.layers?.let {
          put("res/drawable-xxhdpi/$id/0.png", it.background)
          put("res/drawable-xxhdpi/$id/1.png", it.foreground)
        }
      }
      dynamicGroups.forEach { (id, group) ->
        group.resources.forEach { (relative, blob) ->
          put("layer_animating_icons/$id/$relative", blob)
        }
      }
    }
  }
}

/** Source-data paths and bounded validation for the pzcn repository snapshot.
 * Static layers and resource selection are specified from retained source inputs in
 * docs/perfect-icons-provenance.md; native destination configuration lives separately.
 */
internal object PerfectIconFormat {
  const val MAX_BLOB = 32 * 1024 * 1024
  const val MAX_XML = 1024 * 1024
  const val MAX_FILES = 100_000
  const val MAX_PACK = 512L * 1024 * 1024

  fun safePath(path: String) {
    require(!path.endsWith('/')) { "Unsafe archive path" }
    try {
      IconPackArchive.validatePath(path)
    } catch (failure: IconPackException) {
      throw IllegalArgumentException(failure.message, failure)
    }
  }

  fun id(value: String): Boolean = validNativeIconName(value)

  fun style(value: String) {
    require(value.isEmpty() || (value != "common" && value.length <= 128 &&
      value != "." && value != ".." && !value.startsWith('.') &&
      value.none { it.code < 32 || it in "/\\\u007f" })) { "Invalid Perfect Icons style" }
  }

  fun sha(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-1")
    digest.update("blob ${bytes.size}\u0000".toByteArray(Charsets.US_ASCII))
    return digest.digest(bytes).joinToString("") { "%02x".format(it) }
  }

  fun sha(file: File): String {
    val digest = MessageDigest.getInstance("SHA-1")
    digest.update("blob ${file.length()}\u0000".toByteArray(Charsets.US_ASCII))
    file.inputStream().buffered().use { input ->
      val buffer = ByteArray(32 * 1024)
      while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
      }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
  }

  fun staticGroups(blobs: List<PerfectIconBlob>): Map<String, List<PerfectIconBlob>> =
    blobs.filter {
      val parts = it.path.split('/')
      parts.size == 2 && id(parts[0]) && parts[1] in setOf("0.png", "1.png")
    }.groupBy { it.path.substringBefore('/') }.filterValues { group ->
      group.size == 2 && group.map { it.path.substringAfter('/') }.toSet() == setOf("0.png", "1.png")
    }

  fun plan(
    base: List<PerfectIconBlob>,
    themed: List<PerfectIconBlob>,
    commonDynamic: List<PerfectIconBlob>,
    themedDynamic: List<PerfectIconBlob>,
    options: PerfectIconOptions,
    installed: Set<String>,
    custom: List<PerfectIconBlob> = emptyList(),
  ): PerfectIconPlan {
    fun selected(name: String) = !options.installedOnly || name in installed
    val ignoredIds = hashSetOf<String>()
    (base + themed).forEach { blob ->
      val parts = blob.path.split('/')
      if (parts.size == 2 && parts[1] in setOf("0.png", "1.png") && !id(parts[0])) {
        ignoredIds += parts[0]
      }
    }
    themed.filter { '/' !in it.path && it.path.endsWith(".png") }.forEach { blob ->
      val name = blob.path.removeSuffix(".png")
      if (!id(name)) ignoredIds += name
    }
    if (options.dynamic) {
      (commonDynamic + themedDynamic).forEach { blob ->
        if ('/' in blob.path) {
          val dir = blob.path.substringBefore('/')
          if (!id(dir) && dir.isNotEmpty()) ignoredIds += dir
        }
      }
    }
    val customPairs = staticGroups(custom)
    val pairs = staticGroups(base).toMutableMap().apply {
      putAll(staticGroups(themed))
      putAll(customPairs)
    }
    val layerPairs = sortedMapOf<String, StaticLayerPair>()
    val flats = sortedMapOf<String, PerfectIconBlob>()
    pairs.filterKeys(::selected).forEach { (name, layers) ->
      val bg = layers.first { it.path.endsWith("/0.png") }
      val fg = layers.first { it.path.endsWith("/1.png") }
      layerPairs[name] = StaticLayerPair(bg, fg)
    }
    // Single-image style resources are independent of the static-layer chain.
    themed.filter { '/' !in it.path && it.path.endsWith(".png") }.forEach {
      val name = it.path.removeSuffix(".png")
      if (id(name) && selected(name) && name !in customPairs) {
        flats[name] = it
      }
    }
    val staticIcons = sortedMapOf<String, StaticIconEntry>()
    (layerPairs.keys + flats.keys).forEach { name ->
      staticIcons[name] = StaticIconEntry(name, flat = flats[name], layers = layerPairs[name])
    }
    val staticIds = staticIcons.keys.toSortedSet()
    val dynamicGroups = sortedMapOf<String, DynamicIconGroup>()
    val dynamicIds = sortedSetOf<String>()
    if (options.dynamic) {
      fun groups(blobs: List<PerfectIconBlob>) = blobs.filter {
        '/' in it.path && id(it.path.substringBefore('/'))
      }.groupBy { it.path.substringBefore('/') }.filterValues { resources ->
        resources.any { it.path.substringAfter('/') == "config.xml" }
      }
      val dynamic = groups(commonDynamic).toMutableMap().apply { putAll(groups(themedDynamic)) }
      dynamic.filterKeys(::selected).forEach { (name, resources) ->
        dynamicIds += name
        val map = sortedMapOf<String, PerfectIconBlob>()
        resources.forEach { map[it.path.substringAfter('/')] = it }
        dynamicGroups[name] = DynamicIconGroup(name, map)
      }
    }
    var fileCount = 0
    var totalBytes = 0L
    staticIcons.values.forEach { entry ->
      entry.allBlobs().forEach { blob ->
        fileCount++
        totalBytes += blob.size
      }
    }
    dynamicGroups.values.forEach { group ->
      group.resources.values.forEach { blob ->
        fileCount++
        totalBytes += blob.size
      }
    }
    require(fileCount <= MAX_FILES) { "Perfect Icons file limit exceeded" }
    require(totalBytes <= MAX_PACK) { "Perfect Icons pack exceeds 512 MiB" }
    staticIds.removeAll(dynamicIds)
    return PerfectIconPlan(staticIcons, dynamicGroups, staticIds, dynamicIds, ignoredUpstreamCount = ignoredIds.size)
  }

  /** Validate PNG structure and dimensions through the shared native admission validator. */
  fun png(bytes: ByteArray, square: Boolean) {
    LocalStaticImageValidator.validatePng(bytes, square)
  }

  /** Validate static raster envelope through the shared native admission validator. */
  fun raster(bytes: ByteArray) {
    LocalStaticImageValidator.validate(bytes)
  }

  internal data class XmlElement(val name: String, val attributes: Map<String, String>, val depth: Int)
  internal data class Xml(
    val root: String,
    val variables: Map<String, String>,
    val elements: List<XmlElement>,
  )

  fun xml(bytes: ByteArray): Xml {
    require(bytes.size <= MAX_XML)
    val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
      .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
      .removePrefix("\ufeff")
    require(!Regex("<!\\s*(DOCTYPE|ENTITY)", RegexOption.IGNORE_CASE).containsMatchIn(text)) { "DTD is forbidden" }
    var root = ""
    var depth = 0
    var nodes = 0
    val variables = linkedMapOf<String, String>()
    val elements = ArrayList<XmlElement>()
    val parser = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
    val handler = object : DefaultHandler() {
      override fun resolveEntity(publicId: String?, systemId: String?): InputSource =
        throw SAXException("External XML resources are forbidden")
      override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
        require(++nodes <= 100_000 && ++depth <= 64 && attributes.length <= 128) { "XML limit exceeded" }
        val name = localName?.takeIf { it.isNotEmpty() } ?: qName.orEmpty()
        elements += XmlElement(name, (0 until attributes.length).associate {
          attributes.getQName(it) to attributes.getValue(it)
        }, depth)
        if (depth == 1) root = name
        if (name == "Variable") {
          val key = attributes.getValue("name")
          val value = attributes.getValue("value")
          if (key != null && value != null) require(variables.put(key, value) == null) { "Duplicate XML variable" }
        }
      }
      override fun endElement(uri: String?, localName: String?, qName: String?) { depth-- }
      override fun error(e: org.xml.sax.SAXParseException) { throw e }
      override fun fatalError(e: org.xml.sax.SAXParseException) { throw e }
    }
    parser.contentHandler = handler
    parser.entityResolver = handler
    parser.errorHandler = handler
    parser.parse(InputSource(StringReader(text)))
    require(root.isNotEmpty())
    return Xml(root, variables, elements)
  }

  /** Quarantine corrupt static/dynamic items per-icon so one dirty upstream entry never fails a pack. */
  fun validate(plan: PerfectIconPlan, read: (PerfectIconBlob) -> ByteArray): PerfectIconPlan {
    val keptStatic = sortedMapOf<String, StaticIconEntry>()
    val rejectedStatic = plan.rejectedStatic.toSortedMap()
    for ((id, entry) in plan.staticIcons) {
      var flatError: String? = null
      val validFlat = entry.flat?.let { blob ->
        try {
          safePath("res/drawable-xxhdpi/$id.png")
          raster(read(blob))
          blob
        } catch (failure: Exception) {
          if (failure is CancellationException || failure is InterruptedException) throw failure
          flatError = failure.message ?: failure.javaClass.simpleName
          null
        }
      }
      var layersError: String? = null
      val validLayers = entry.layers?.let { pair ->
        try {
          safePath("res/drawable-xxhdpi/$id/0.png")
          safePath("res/drawable-xxhdpi/$id/1.png")
          raster(read(pair.background))
          raster(read(pair.foreground))
          pair
        } catch (failure: Exception) {
          if (failure is CancellationException || failure is InterruptedException) throw failure
          layersError = failure.message ?: failure.javaClass.simpleName
          null
        }
      }
      if (validFlat != null || validLayers != null) {
        keptStatic[id] = StaticIconEntry(id, flat = validFlat, layers = validLayers)
      } else {
        rejectedStatic[id] = listOfNotNull(layersError, flatError).firstOrNull().orEmpty()
          .ifBlank { "Invalid static artwork" }
      }
    }
    val staticIds = keptStatic.keys.toSortedSet()
    val dynamicIds = sortedSetOf<String>()
    val keptGroups = sortedMapOf<String, DynamicIconGroup>()
    val rejected = plan.rejectedDynamic.toSortedMap()
    plan.dynamicGroups.forEach { (name, group) ->
      try {
        group.resources.keys.forEach { relative -> safePath("layer_animating_icons/$name/$relative") }
        val rendering = PerfectDynamicIconValidator.validate(
          group.resources,
          preserveNativeWeather = name == "com.miui.weather2",
          iconName = name,
          read = read,
        )
        when {
          rendering == PerfectDynamicIconValidator.Rendering.QUIET -> {
            keptGroups[name] = group.copy(quietOnly = true)
            staticIds += name
          }
          rendering == PerfectDynamicIconValidator.Rendering.OTHER_PROVIDER_BACKED_FANCY && name in keptStatic -> {
            rejected[name] = "external content provider is launch-sensitive; kept static fallback"
          }
          rendering == PerfectDynamicIconValidator.Rendering.OTHER_PROVIDER_BACKED_FANCY -> {
            rejected[name] = "external content provider is launch-sensitive"
          }
          else -> {
            keptGroups[name] = group.copy(quietOnly = false)
            dynamicIds += name
          }
        }
      } catch (failure: Exception) {
        if (failure is CancellationException || failure is InterruptedException) throw failure
        rejected[name] = failure.message ?: failure.javaClass.simpleName
      }
    }
    staticIds.removeAll(dynamicIds)
    return PerfectIconPlan(keptStatic, keptGroups, staticIds, dynamicIds, rejected, rejectedStatic, plan.ignoredUpstreamCount)
  }

}
