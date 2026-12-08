package os.kei.hyper.home.iconpack

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.zip.CRC32
import java.util.zip.Inflater

/**
 * Lock-free, positional (`pread64`) ZIP reader backed by a single [FileChannel].
 *
 * Parses the Central Directory once on open (supporting standard ZIP and ZIP64) and precomputes
 * an O(1) index of `fancy_icons/<name>/nightmode/` directories. Multiple threads may read entries
 * concurrently without opening duplicate FDs or reparsing the Central Directory.
 */
internal class ChannelZipArchive private constructor(
  private val channel: FileChannel,
  private val entries: Map<String, Entry>,
  private val fancyNightDirNames: Set<String>,
) : Closeable {
  internal data class Entry(
    val name: String,
    val method: Int,
    val crc: Long,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val localHeaderOffset: Long,
    val isDirectory: Boolean,
  )

  val isOpen: Boolean
    get() = channel.isOpen

  fun contains(path: String): Boolean = path in entries

  fun entryNames(): Set<String> = entries.keys

  fun entrySize(path: String): Long = entries[path]?.uncompressedSize ?: -1L

  fun hasFancyNightDir(nativeName: String): Boolean = nativeName in fancyNightDirNames

  /** Reads [path] using lock-free positional I/O, returning null if absent or invalid. */
  fun readEntryOrNull(path: String, maxBytes: Int, check: () -> Unit = {}): ByteArray? {
    check()
    if (runCatching { IconPackArchive.validatePath(path) }.isFailure) return null
    val entry = entries[path] ?: return null
    if (entry.isDirectory) return null
    return readEntry(entry, maxBytes, check)
  }

  /** Reads [path] using lock-free positional I/O, enforcing bounds and path validation. */
  fun readEntry(path: String, maxBytes: Int, check: () -> Unit = {}): ByteArray {
    check()
    IconPackArchive.validatePath(path)
    val entry = entries[path] ?: throw IconPackException("Missing archive entry: $path")
    if (entry.isDirectory) throw IconPackException("Archive entry is a directory: $path")
    return readEntry(entry, maxBytes, check)
  }

  private fun readEntry(entry: Entry, maxBytes: Int, check: () -> Unit): ByteArray {
    if (entry.uncompressedSize !in 0..maxBytes.toLong()) {
      throw IconPackException("Archive entry exceeds size limit: ${entry.name}")
    }
    if (entry.compressedSize < 0) {
      throw IconPackException("Invalid compressed size: ${entry.name}")
    }
    val lfh = ByteArray(30)
    readFullyAt(channel, entry.localHeaderOffset, lfh)
    val lfhBuf = ByteBuffer.wrap(lfh).order(ByteOrder.LITTLE_ENDIAN)
    if (lfhBuf.getInt(0) != SIG_LOCAL_FILE_HEADER) {
      throw IconPackException("Corrupt ZIP local file header: ${entry.name}")
    }
    val nameLen = lfhBuf.getShort(26).toInt() and 0xFFFF
    val extraLen = lfhBuf.getShort(28).toInt() and 0xFFFF
    val dataOffset = entry.localHeaderOffset + 30L + nameLen + extraLen

    val payload = when (entry.method) {
      METHOD_STORED -> {
        if (entry.compressedSize != entry.uncompressedSize) {
          throw IconPackException("Stored entry size mismatch: ${entry.name}")
        }
        val size = entry.uncompressedSize.toInt()
        val out = ByteArray(size)
        var pos = 0
        while (pos < size) {
          check()
          val chunk = minOf(READ_CHUNK_BYTES, size - pos)
          val n = channel.read(ByteBuffer.wrap(out, pos, chunk), dataOffset + pos)
          if (n <= 0) throw IconPackException("Unexpected EOF reading ${entry.name}")
          pos += n
        }
        out
      }
      METHOD_DEFLATED -> {
        inflateAt(dataOffset, entry, maxBytes, check)
      }
      else -> throw IconPackException("Unsupported ZIP compression method ${entry.method}: ${entry.name}")
    }

    if (payload.size.toLong() != entry.uncompressedSize) {
      throw IconPackException("Uncompressed size mismatch: ${entry.name}")
    }
    val crc = CRC32().apply { update(payload) }.value
    if (crc != entry.crc) {
      throw IconPackException("CRC mismatch reading ${entry.name}")
    }
    return payload
  }

  private fun inflateAt(dataOffset: Long, entry: Entry, maxBytes: Int, check: () -> Unit): ByteArray {
    val inflater = Inflater(true)
    val inBuf = ByteArray(READ_CHUNK_BYTES)
    val outBuf = ByteArray(READ_CHUNK_BYTES)
    val output = ByteArrayOutputStream(entry.uncompressedSize.toInt().coerceIn(0, 64 * 1024))
    var remaining = entry.compressedSize
    var offset = dataOffset
    try {
      while (!inflater.finished()) {
        check()
        if (inflater.needsInput()) {
          if (remaining <= 0L) break
          val toRead = minOf(inBuf.size.toLong(), remaining).toInt()
          val n = channel.read(ByteBuffer.wrap(inBuf, 0, toRead), offset)
          if (n <= 0) throw IconPackException("Unexpected EOF inflating ${entry.name}")
          offset += n
          remaining -= n
          inflater.setInput(inBuf, 0, n)
        }
        val count = try {
          inflater.inflate(outBuf)
        } catch (failure: Exception) {
          throw IconPackException("Corrupt deflated entry: ${entry.name}")
        }
        if (count > 0) {
          if (output.size() + count > maxBytes) {
            throw IconPackException("Inflated archive entry exceeds size limit: ${entry.name}")
          }
          output.write(outBuf, 0, count)
        } else if (inflater.needsDictionary()) {
          throw IconPackException("Encrypted or dictionary entry unsupported: ${entry.name}")
        } else if (remaining <= 0L && inflater.needsInput()) {
          break
        }
      }
      return output.toByteArray()
    } finally {
      inflater.end()
    }
  }

  override fun close() {
    val _ = runCatching { channel.close() }
  }

  companion object {
    private const val SIG_LOCAL_FILE_HEADER = 0x04034B50
    private const val SIG_CENTRAL_DIRECTORY = 0x02014B50
    private const val SIG_EOCD = 0x06054B50
    private const val SIG_ZIP64_EOCD_LOCATOR = 0x07064B50
    private const val SIG_ZIP64_EOCD = 0x06064B50
    private const val METHOD_STORED = 0
    private const val METHOD_DEFLATED = 8
    private const val READ_CHUNK_BYTES = 32 * 1024
    private const val MAX_CENTRAL_DIR_BYTES = 32 * 1024 * 1024

    fun open(file: File): ChannelZipArchive {
      val channel = FileChannel.open(file.toPath(), StandardOpenOption.READ)
      try {
        val fileSize = channel.size()
        if (fileSize < 22L) throw IconPackException("Not a valid ZIP archive")

        val searchSize = minOf(fileSize, 65557L).toInt()
        val tailOffset = fileSize - searchSize
        val tail = ByteArray(searchSize)
        readFullyAt(channel, tailOffset, tail)
        val tailBuf = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)

        var eocdPos = -1
        for (i in searchSize - 22 downTo 0) {
          if (tailBuf.getInt(i) == SIG_EOCD) {
            val commentLen = tailBuf.getShort(i + 20).toInt() and 0xFFFF
            if (i + 22 + commentLen == searchSize) {
              eocdPos = i
              break
            }
          }
        }
        if (eocdPos < 0) throw IconPackException("Missing ZIP end-of-central-directory record")

        var cdSize = tailBuf.getInt(eocdPos + 12).toLong() and 0xFFFFFFFFL
        var cdOffset = tailBuf.getInt(eocdPos + 16).toLong() and 0xFFFFFFFFL
        val eocdAbsOffset = tailOffset + eocdPos

        // ZIP64 support when EOCD carries sentinel values.
        if (cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) {
          val locatorOffset = eocdAbsOffset - 20L
          if (locatorOffset < 0L) throw IconPackException("Corrupt ZIP64 locator")
          val locator = ByteArray(20)
          readFullyAt(channel, locatorOffset, locator)
          val locBuf = ByteBuffer.wrap(locator).order(ByteOrder.LITTLE_ENDIAN)
          if (locBuf.getInt(0) != SIG_ZIP64_EOCD_LOCATOR) {
            throw IconPackException("Missing ZIP64 locator signature")
          }
          val zip64EocdOffset = locBuf.getLong(8)
          val zip64Eocd = ByteArray(56)
          readFullyAt(channel, zip64EocdOffset, zip64Eocd)
          val z64Buf = ByteBuffer.wrap(zip64Eocd).order(ByteOrder.LITTLE_ENDIAN)
          if (z64Buf.getInt(0) != SIG_ZIP64_EOCD) {
            throw IconPackException("Missing ZIP64 EOCD signature")
          }
          cdSize = z64Buf.getLong(40)
          cdOffset = z64Buf.getLong(48)
        }

        if (cdSize < 0 || cdSize > MAX_CENTRAL_DIR_BYTES || cdOffset < 0 ||
          cdOffset > fileSize || cdSize > fileSize - cdOffset) {
          throw IconPackException("ZIP central directory out of bounds")
        }

        val cdBytes = ByteArray(cdSize.toInt())
        readFullyAt(channel, cdOffset, cdBytes)
        val cdBuf = ByteBuffer.wrap(cdBytes).order(ByteOrder.LITTLE_ENDIAN)

        val entries = HashMap<String, Entry>()
        val fancyNightDirs = HashSet<String>()
        var cursor = 0
        while (cursor + 46 <= cdBytes.size) {
          if (cdBuf.getInt(cursor) != SIG_CENTRAL_DIRECTORY) {
            throw IconPackException("Corrupt ZIP central directory entry")
          }
          val method = cdBuf.getShort(cursor + 10).toInt() and 0xFFFF
          val crc = cdBuf.getInt(cursor + 16).toLong() and 0xFFFFFFFFL
          var compSize = cdBuf.getInt(cursor + 20).toLong() and 0xFFFFFFFFL
          var uncompSize = cdBuf.getInt(cursor + 24).toLong() and 0xFFFFFFFFL
          val nameLen = cdBuf.getShort(cursor + 28).toInt() and 0xFFFF
          val extraLen = cdBuf.getShort(cursor + 30).toInt() and 0xFFFF
          val commentLen = cdBuf.getShort(cursor + 32).toInt() and 0xFFFF
          var localOffset = cdBuf.getInt(cursor + 42).toLong() and 0xFFFFFFFFL

          val nameStart = cursor + 46
          val extraStart = nameStart + nameLen
          val nextCursor = extraStart + extraLen + commentLen
          if (nextCursor > cdBytes.size) throw IconPackException("Truncated ZIP central directory")

          if (uncompSize == 0xFFFFFFFFL || compSize == 0xFFFFFFFFL || localOffset == 0xFFFFFFFFL) {
            var ep = extraStart
            val extraEnd = extraStart + extraLen
            while (ep + 4 <= extraEnd) {
              val headerId = cdBuf.getShort(ep).toInt() and 0xFFFF
              val dataSize = cdBuf.getShort(ep + 2).toInt() and 0xFFFF
              ep += 4
              if (headerId == 0x0001 && ep + dataSize <= extraEnd) {
                var fp = ep
                if (uncompSize == 0xFFFFFFFFL && fp + 8 <= ep + dataSize) {
                  uncompSize = cdBuf.getLong(fp); fp += 8
                }
                if (compSize == 0xFFFFFFFFL && fp + 8 <= ep + dataSize) {
                  compSize = cdBuf.getLong(fp); fp += 8
                }
                if (localOffset == 0xFFFFFFFFL && fp + 8 <= ep + dataSize) {
                  localOffset = cdBuf.getLong(fp)
                }
                break
              }
              ep += dataSize
            }
          }

          if (localOffset !in 0 until fileSize) {
            throw IconPackException("ZIP local header offset out of bounds")
          }
          val name = String(cdBytes, nameStart, nameLen, Charsets.UTF_8)
          val isDir = name.endsWith("/")
          entries[name] = Entry(name, method, crc, compSize, uncompSize, localOffset, isDir)
          if (!isDir && name.startsWith("fancy_icons/")) {
            val slash = name.indexOf('/', startIndex = 12)
            if (slash > 12 && name.regionMatches(slash + 1, "nightmode/", 0, 10)) {
              fancyNightDirs.add(name.substring(12, slash))
            }
          }
          cursor = nextCursor
        }
        return ChannelZipArchive(channel, entries, fancyNightDirs)
      } catch (failure: Throwable) {
        val _ = runCatching { channel.close() }
        if (failure is IconPackException || failure is IOException) throw failure
        throw IconPackException("Failed to open ZIP archive: ${failure.message}")
      }
    }

    private fun readFullyAt(channel: FileChannel, offset: Long, dst: ByteArray) {
      var pos = 0
      while (pos < dst.size) {
        val n = channel.read(ByteBuffer.wrap(dst, pos, dst.size - pos), offset + pos)
        if (n <= 0) throw IconPackException("Unexpected EOF in ZIP archive")
        pos += n
      }
    }
  }
}

/**
 * Bounded refcounted LRU pool of [ChannelZipArchive] handles.
 *
 * Never closes an open [FileChannel] while any worker holds a [Lease]; retired archives close
 * automatically as soon as the last active reader exits its `use {}` block.
 */
internal class ChannelZipArchivePool(private val maxOpen: Int = 4) {
  init { require(maxOpen > 0) }

  private data class Key(val path: String, val length: Long, val lastModified: Long, val generation: Long)

  internal class Pooled(val archive: ChannelZipArchive) {
    var activeUsers = 0
    var retired = false
  }

  inner class Lease internal constructor(private val pooled: Pooled) : Closeable {
    val archive: ChannelZipArchive get() = pooled.archive
    private var released = false

    override fun close() {
      val toClose = synchronized(lock) {
        if (released) return
        released = true
        pooled.activeUsers--
        if (pooled.retired && pooled.activeUsers == 0) pooled.archive else null
      }
      toClose?.close()
    }
  }

  private val lock = Any()
  private var generation = 0L
  private val entries = LinkedHashMap<Key, Pooled>(maxOpen + 1, 0.75f, true)

  fun acquire(file: File): Lease {
    val absPath = file.absolutePath
    val fileLen = file.length()
    val fileMod = file.lastModified()
    val toCloseStale = mutableListOf<ChannelZipArchive>()
    val key = synchronized(lock) {
      val k = Key(absPath, fileLen, fileMod, generation)
      entries[k]?.let { existing ->
        if (!existing.retired && existing.archive.isOpen) {
          existing.activeUsers++
          return Lease(existing)
        }
        // Evict closed/poisoned channel (e.g. after ClosedByInterruptException) before reopening.
        entries.remove(k)
        existing.retired = true
        if (existing.activeUsers == 0) toCloseStale += existing.archive
      }
      k
    }
    toCloseStale.forEach { val _ = runCatching { it.close() } }
    val opened = ChannelZipArchive.open(file)
    val toClose = mutableListOf<ChannelZipArchive>()
    val lease = synchronized(lock) {
      if (key.generation != generation) {
        val transient = Pooled(opened).apply { activeUsers = 1; retired = true }
        return@synchronized Lease(transient)
      }
      entries[key]?.let { existing ->
        if (!existing.retired && existing.archive.isOpen) {
          existing.activeUsers++
          toClose += opened
          return@synchronized Lease(existing)
        }
        entries.remove(key)
        existing.retired = true
        if (existing.activeUsers == 0) toClose += existing.archive
      }
      val pooled = Pooled(opened).apply { activeUsers = 1 }
      entries[key] = pooled
      while (entries.size > maxOpen) {
        val iterator = entries.entries.iterator()
        val eldest = iterator.next()
        if (eldest.value === pooled) break
        iterator.remove()
        eldest.value.retired = true
        if (eldest.value.activeUsers == 0) toClose += eldest.value.archive
      }
      Lease(pooled)
    }
    toClose.forEach { val _ = runCatching { it.close() } }
    return lease
  }

  fun clear() {
    val toClose = synchronized(lock) {
      generation++
      val closable = mutableListOf<ChannelZipArchive>()
      for (pooled in entries.values) {
        pooled.retired = true
        if (pooled.activeUsers == 0) closable += pooled.archive
      }
      entries.clear()
      closable
    }
    toClose.forEach { it.close() }
  }
}
