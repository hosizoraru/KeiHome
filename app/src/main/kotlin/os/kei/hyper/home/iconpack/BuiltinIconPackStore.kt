package os.kei.hyper.home.iconpack

import android.content.res.AssetFileDescriptor
import android.content.res.AssetManager
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import org.json.JSONArray
import org.json.JSONObject

internal enum class BuiltinPackRole { PRIMARY, COMPLETION_ONLY, FALLBACK }

internal data class BuiltinPackSummary(
  val key: String,
  val id: String,
  val family: String,
  val role: BuiltinPackRole,
  val styleKey: String = "",
  val revision: String = "",
  val legacyIds: Set<String> = emptySet(),
)

internal interface KiconsReadSession : Closeable {
  fun readRange(offset: Long, length: Int, check: () -> Unit): ByteArray
}

internal interface KiconsObjectSource {
  fun exists(): Boolean
  fun catalogBytes(maxBytes: Long, check: () -> Unit): ByteArray
  fun blobLength(): Long
  fun openSession(): KiconsReadSession
  fun readRange(offset: Long, length: Int, check: () -> Unit): ByteArray =
    openSession().use { it.readRange(offset, length, check) }
}

private class AssetKiconsObjectSource(
  private val assets: AssetManager,
  private val root: String,
) : KiconsObjectSource {
  override fun exists(): Boolean = "catalog.json" in assets.list(root).orEmpty()

  override fun catalogBytes(maxBytes: Long, check: () -> Unit): ByteArray =
    assets.open("$root/catalog.json").use { input ->
      ByteArrayOutputStream().also { copyBounded(input, it, maxBytes, check) }.toByteArray()
    }

  override fun blobLength(): Long = assets.openFd("$root/objects.kicons").use { it.length }

  override fun openSession(): KiconsReadSession {
    val descriptor = assets.openFd("$root/objects.kicons")
    val input = try {
      descriptor.createInputStream()
    } catch (failure: Throwable) {
      descriptor.close()
      throw failure
    }
    return AssetKiconsReadSession(descriptor, input)
  }

  private class AssetKiconsReadSession(
    private val descriptor: AssetFileDescriptor,
    private val input: FileInputStream,
  ) : KiconsReadSession {
    override fun readRange(offset: Long, length: Int, check: () -> Unit): ByteArray {
      val buffer = ByteArray(length)
      val target = ByteBuffer.wrap(buffer)
      val start = descriptor.startOffset + offset
      while (target.hasRemaining()) {
        check()
        val count = input.channel.read(target, start + target.position())
        if (count <= 0) throw IconPackException("Truncated builtin object")
      }
      return buffer
    }

    override fun close() {
      try {
        input.close()
      } finally {
        descriptor.close()
      }
    }
  }
}

/** Signed APK assets, shared across profiles. No persistent copy, open FD, or decoded-byte cache.
 * Catalog identity is the original ZIP digest, with optional legacyIds for seamless upgrades. */
internal class BuiltinIconPackStore(
  private val source: KiconsObjectSource,
  private val limits: IconPackLimits = IconPackLimits(),
) {
  constructor(
    assets: AssetManager,
    limits: IconPackLimits = IconPackLimits(),
    root: String = ROOT,
  ) : this(AssetKiconsObjectSource(assets, root), limits)
  private data class ObjectEntry(
    val digest: String,
    val offset: Long,
    val compressed: Int,
    val bytes: Int,
    val method: Int,
  )

  private var cached: List<BuiltinIconPack>? = null
  private var cachedSummaries: List<BuiltinPackSummary>? = null

  @Synchronized
  fun invalidate() {
    cached = null
    cachedSummaries = null
  }

  @Synchronized
  fun listSummaries(check: () -> Unit = {}): List<BuiltinPackSummary> {
    check()
    cachedSummaries?.let { return it }
    cached?.let { packs ->
      return packs.map {
        BuiltinPackSummary(it.key, it.id, it.family, it.role, it.styleKey, it.revision, it.legacyIds)
      }.also { cachedSummaries = it }
    }
    if (!source.exists()) return emptyList()
    val catalog = parseAndVerifyCatalogHeader(check)
    val rows = catalog.getJSONArray("packs")
    require(rows.length() <= limits.maxStoredPacks)
    val keys = hashSetOf<String>()
    val summaries = (0 until rows.length()).map { index ->
      check()
      val row = rows.getJSONObject(index)
      parsePackSummary(row, keys)
    }
    check()
    return summaries.also { cachedSummaries = it }
  }

  @Synchronized
  fun list(check: () -> Unit = {}): List<BuiltinIconPack> {
    check()
    cached?.let { return it }
    if (!source.exists()) return emptyList()
    val catalog = parseAndVerifyCatalogHeader(check)
    val blobBytes = catalog.getLong("blobBytes")
    val encoded = catalog.getJSONArray("objects")
    require(encoded.length() <= limits.maxEntries)
    val objects = ArrayList<ObjectEntry>(encoded.length())
    for (index in 0 until encoded.length()) {
      check()
      val row = encoded.getJSONArray(index)
      require(row.length() == 5)
      val offset = row.getLong(0)
      val compressed = row.getLong(1)
      val raw = row.getLong(2)
      val method = row.getInt(3)
      val digest = row.getString(4)
      require(DIGEST.matches(digest))
      require(method == METHOD_STORED || method == METHOD_DEFLATED) { "Unsupported builtin object method" }
      require(offset >= 0 && raw in 0..limits.maxEntryBytes && compressed <= blobBytes && offset <= blobBytes - compressed)
      if (method == METHOD_STORED) {
        require(compressed == raw && raw in 1..limits.maxEntryBytes) { "Invalid STORED builtin object bounds" }
      } else {
        require(compressed in 1..limits.maxEntryBytes && raw <= compressed * limits.maxCompressionRatio)
      }
      objects += ObjectEntry(digest, offset, compressed.toInt(), raw.toInt(), method)
    }
    val rows = catalog.getJSONArray("packs")
    require(rows.length() <= limits.maxStoredPacks)
    val keys = hashSetOf<String>()
    val profiles = (0 until rows.length()).map { index ->
      check()
      val row = rows.getJSONObject(index)
      val summary = parsePackSummary(row, keys)
      val paths = row.getJSONObject("paths")
      require(paths.length() in 1..limits.maxEntries)
      var expanded = 0L
      val entries = linkedMapOf<String, ObjectEntry>()
      for (path in paths.keys()) {
        check()
        IconPackArchive.validatePath(path)
        val objectId = paths.getInt(path)
        require(objectId in objects.indices) { "Missing shared object" }
        val entry = objects[objectId]
        expanded += entry.bytes
        require(expanded <= limits.maxExpandedBytes)
        entries[path] = entry
      }
      for (path in entries.keys) {
        var slash = path.indexOf('/')
        while (slash >= 0) {
          require(path.substring(0, slash) !in entries) { "Builtin path collision" }
          slash = path.indexOf('/', slash + 1)
        }
      }
      BuiltinIconPack(
        key = summary.key,
        id = summary.id,
        paths = entries.keys.toSet(),
        family = summary.family,
        role = summary.role,
        styleKey = summary.styleKey,
        revision = summary.revision,
        legacyIds = summary.legacyIds,
        sessionOpener = source::openSession,
      ) { path, maxBytes, session, cancelled ->
        val entry = entries[path] ?: throw IconPackException("Missing builtin entry: $path")
        read(entry, maxBytes, session, cancelled)
      }
    }
    check()
    cachedSummaries = profiles.map {
      BuiltinPackSummary(it.key, it.id, it.family, it.role, it.styleKey, it.revision, it.legacyIds)
    }
    return profiles.also { cached = it }
  }

  private fun parseAndVerifyCatalogHeader(check: () -> Unit): JSONObject {
    val bytes = source.catalogBytes(16L * 1024 * 1024, check)
    val catalog = JSONObject(bytes.toString(Charsets.UTF_8))
    require(catalog.getInt("schema") == 2) { "Unsupported builtin catalog" }
    val blobBytes = catalog.getLong("blobBytes")
    require(blobBytes in 1..limits.maxStoredBytes)
    require(DIGEST.matches(catalog.getString("blobSha256")))
    require(source.blobLength() == blobBytes) { "Builtin blob size changed" }
    return catalog
  }

  private fun parsePackSummary(row: JSONObject, keys: MutableSet<String>): BuiltinPackSummary {
    val key = row.getString("key")
    val id = row.getString("id")
    require(KEY.matches(key) && keys.add(key) && DIGEST.matches(id))
    val family = row.optString("family", if (key.startsWith("coloros-")) "coloros" else "builtin")
    require(FAMILY.matches(family)) { "Invalid builtin family" }
    val role = BuiltinPackRole.valueOf(row.optString("role", if (key == "coloros-runtime-fallback") "FALLBACK" else "PRIMARY"))
    val styleKey = row.optString("styleKey", "")
    require(STYLE_KEY.matches(styleKey)) { "Invalid builtin styleKey" }
    val revision = row.optString("revision", "")
    require(revision.length <= 128 && revision.none { it.code < 32 || it.code == 127 }) { "Invalid builtin revision" }
    val legacyArray = row.optJSONArray("legacyIds") ?: JSONArray()
    require(legacyArray.length() <= MAX_LEGACY_IDS) { "Too many builtin legacy IDs" }
    val legacyIds = (0 until legacyArray.length()).mapTo(linkedSetOf()) { i ->
      legacyArray.getString(i).also { require(DIGEST.matches(it)) { "Invalid builtin legacy ID" } }
    }
    return BuiltinPackSummary(key, id, family, role, styleKey, revision, legacyIds)
  }

  private fun read(
    entry: ObjectEntry,
    maxBytes: Int,
    session: KiconsReadSession?,
    check: () -> Unit,
  ): ByteArray {
    check()
    if (entry.bytes > maxBytes) throw IconPackException("Builtin entry size limit exceeded")
    val payload = if (session != null) {
      session.readRange(entry.offset, entry.compressed, check)
    } else {
      source.readRange(entry.offset, entry.compressed, check)
    }
    val decoded = if (entry.method == METHOD_STORED) {
      payload
    } else {
      val inflater = Inflater(true)
      try {
        InflaterInputStream(ByteArrayInputStream(payload), inflater).use { input ->
          val output = ByteArrayOutputStream(minOf(entry.bytes, 64 * 1024))
          copyBounded(input, output, entry.bytes.toLong(), check)
          if (!inflater.finished() || inflater.bytesRead != payload.size.toLong() || output.size() != entry.bytes) {
            throw IconPackException("Corrupt builtin object")
          }
          output.toByteArray()
        }
      } finally {
        inflater.end()
      }
    }
    check()
    if (HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(decoded)) != entry.digest) {
      throw IconPackException("Builtin object checksum mismatch")
    }
    return decoded
  }

  private companion object {
    const val ROOT = "builtin-icon-store"
    const val METHOD_STORED = 0
    const val METHOD_DEFLATED = 8
    const val MAX_LEGACY_IDS = 16
    val DIGEST = Regex("[0-9a-f]{64}")
    val KEY = Regex("[a-z0-9-]{1,128}")
    val FAMILY = Regex("[a-z0-9-]{1,64}")
    val STYLE_KEY = Regex("(?:[a-z0-9_-]{1,64})?")
  }
}

internal class BuiltinIconPack(
  val key: String,
  val id: String,
  val paths: Set<String>,
  val family: String = "",
  val role: BuiltinPackRole = BuiltinPackRole.PRIMARY,
  val styleKey: String = "",
  val revision: String = "",
  val legacyIds: Set<String> = emptySet(),
  private val sessionOpener: (() -> KiconsReadSession)? = null,
  private val reader: (String, Int, KiconsReadSession?, () -> Unit) -> ByteArray,
) {
  constructor(
    key: String,
    id: String,
    paths: Set<String>,
    reader: (String, Int, () -> Unit) -> ByteArray,
  ) : this(
    key = key,
    id = id,
    paths = paths,
    reader = { path, maxBytes, _, check -> reader(path, maxBytes, check) },
  )

  fun openReadSession(): KiconsReadSession? = sessionOpener?.invoke()

  fun read(path: String, maxBytes: Int, check: () -> Unit = {}): ByteArray =
    read(path, maxBytes, session = null, check = check)

  fun read(path: String, maxBytes: Int, session: KiconsReadSession?, check: () -> Unit = {}): ByteArray {
    IconPackArchive.validatePath(path)
    return reader(path, maxBytes, session, check)
  }
}
