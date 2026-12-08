package os.kei.hyper.home.iconpack

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.IdentityHashMap

/**
 * Single-owner disk staging for derived entries. Only offsets and lengths survive each batch.
 * Small repeated templates (e.g. shared manifest.xml and bg.png plates across thousands of icons)
 * are content-deduplicated across batches and cached in a strictly bounded RAM table so repeated
 * reads avoid disk seeks.
 */
internal class SpoolIconEntries private constructor(
  private val file: File,
  private val storage: RandomAccessFile,
  private val limits: IconPackLimits,
) : Closeable {
  private data class Slice(val offset: Long, val length: Int, val cached: ByteArray? = null)

  private class BlobKey(val bytes: ByteArray) {
    private val hash: Int = bytes.contentHashCode()
    override fun hashCode(): Int = hash
    override fun equals(other: Any?): Boolean = other is BlobKey && bytes.contentEquals(other.bytes)
  }

  private val entries = linkedMapOf<String, Slice>()
  private val smallDedupe = HashMap<BlobKey, Slice>(64)
  private var smallCachedBytes = 0L
  private var end = 0L
  val count: Int get() = entries.size
  val names: Set<String> get() = entries.keys
  val sizes: Map<String, Long> get() = entries.mapValues { it.value.length.toLong() }
  val isEmpty: Boolean get() = entries.isEmpty()
  private val writeBuffer = ByteArray(STREAM_BUFFER_BYTES)
  private var expanded = 0L

  fun sizeOf(name: String): Long? = entries[name]?.length?.toLong()

  fun append(layers: Map<String, ByteArray>, check: () -> Unit) {
    writeEntries(layers, allowOverwrite = false, check = check)
  }

  fun putAll(layers: Map<String, ByteArray>, check: () -> Unit) {
    writeEntries(layers, allowOverwrite = true, check = check)
  }

  fun remove(name: String) {
    entries.remove(name)?.let { removed -> expanded -= removed.length }
  }

  operator fun contains(name: String): Boolean = name in entries

  private fun writeEntries(layers: Map<String, ByteArray>, allowOverwrite: Boolean, check: () -> Unit) {
    if (layers.isEmpty()) return
    var newKeys = 0
    var replacedBytes = 0L
    var incomingBytes = 0L
    for ((name, payload) in layers) {
      check()
      val existing = entries[name]
      require(allowOverwrite || existing == null) { "Duplicate generated icon entry: $name" }
      if (payload.size.toLong() > limits.maxEntryBytes)
        throw IconPackException("Generated icon entry size limit exceeded")
      if (existing == null) {
        newKeys++
      } else {
        replacedBytes += existing.length.toLong()
      }
      incomingBytes += payload.size.toLong()
    }
    if (entries.size.toLong() + newKeys > limits.maxEntries)
      throw IconPackException("Generated icon entry limit exceeded")
    val deltaBytes = incomingBytes - replacedBytes
    if (deltaBytes > limits.maxExpandedBytes - expanded)
      throw IconPackException("Generated icon archive byte budget exceeded")

    val written = IdentityHashMap<ByteArray, Slice>()
    val stagedEntries = ArrayList<Pair<String, Slice>>(layers.size)
    val stagedDedupe = HashMap<BlobKey, Slice>()
    var stagedDedupeBytes = 0L
    val batchStart = end
    var batchOffset = 0L
    var buffered = 0
    var seeked = false

    fun flushBuffer() {
      if (buffered == 0) return
      if (!seeked) {
        storage.seek(batchStart)
        seeked = true
      }
      storage.write(writeBuffer, 0, buffered)
      buffered = 0
    }

    fun writePayload(payload: ByteArray) {
      if (payload.isEmpty()) return
      if (payload.size >= writeBuffer.size) {
        flushBuffer()
        if (!seeked) {
          storage.seek(batchStart)
          seeked = true
        }
        storage.write(payload)
      } else {
        if (buffered + payload.size > writeBuffer.size) flushBuffer()
        payload.copyInto(writeBuffer, destinationOffset = buffered)
        buffered += payload.size
      }
    }

    try {
      for ((name, payload) in layers) {
        check()
        val slice = written[payload] ?: run {
          if (payload.size <= MAX_DEDUPE_BLOB_BYTES) {
            val key = BlobKey(payload)
            (smallDedupe[key] ?: stagedDedupe[key])?.let { existing ->
              written[payload] = existing
              return@run existing
            }
            val copy = if (smallDedupe.size + stagedDedupe.size < MAX_DEDUPE_BLOBS &&
              smallCachedBytes + stagedDedupeBytes + payload.size <= MAX_DEDUPE_RAM_BYTES) payload.copyOf() else null
            writePayload(payload)
            val created = Slice(batchStart + batchOffset, payload.size, copy)
            batchOffset += payload.size
            if (copy != null) {
              stagedDedupe[BlobKey(copy)] = created
              stagedDedupeBytes += copy.size
            }
            written[payload] = created
            created
          } else {
            writePayload(payload)
            val created = Slice(batchStart + batchOffset, payload.size)
            batchOffset += payload.size
            written[payload] = created
            created
          }
        }
        stagedEntries += name to slice
      }
      flushBuffer()
    } catch (failure: Throwable) {
      if (seeked) {
        val _ = runCatching { storage.setLength(batchStart) }
      }
      throw failure
    }

    if (stagedDedupe.isNotEmpty()) {
      smallDedupe.putAll(stagedDedupe)
      smallCachedBytes += stagedDedupeBytes
    }
    for ((name, slice) in stagedEntries) {
      entries[name] = slice
    }
    expanded += deltaBytes
    end = batchStart + batchOffset
  }

  fun read(name: String): ByteArray {
    val slice = entries.getValue(name)
    slice.cached?.let { return it }
    storage.seek(slice.offset)
    return ByteArray(slice.length).also(storage::readFully)
  }

  override fun close() {
    smallDedupe.clear()
    smallCachedBytes = 0L
    try {
      storage.close()
    } finally {
      Files.deleteIfExists(file.toPath())
    }
  }

  companion object {
    private const val STREAM_BUFFER_BYTES = 64 * 1024
    private const val MAX_DEDUPE_BLOB_BYTES = 16 * 1024
    private const val MAX_DEDUPE_BLOBS = 128
    private const val MAX_DEDUPE_RAM_BYTES = 2 * 1024 * 1024L

    fun open(directory: File, limits: IconPackLimits = IconPackLimits()): SpoolIconEntries {
      val file = File.createTempFile("icon-entries-", ".spool", directory)
      try {
        return SpoolIconEntries(file, RandomAccessFile(file, "rw"), limits)
      } catch (failure: Throwable) {
        if (!file.delete()) failure.addSuppressed(java.io.IOException("Unable to remove icon staging"))
        throw failure
      }
    }
  }
}
