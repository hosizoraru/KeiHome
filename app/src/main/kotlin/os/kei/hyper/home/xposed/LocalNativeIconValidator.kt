package os.kei.hyper.home.xposed

import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import os.kei.hyper.home.iconpack.BoundedPackXml
import os.kei.hyper.home.iconpack.IconPackArchive
import os.kei.hyper.home.iconpack.IconPackException
import os.kei.hyper.home.iconpack.IconPackLimits
import os.kei.hyper.home.iconpack.IconRasterHeader
import os.kei.hyper.home.iconpack.NativeMamlPair
import os.kei.hyper.home.iconpack.NativeMamlCalendarPair
import os.kei.hyper.home.iconpack.NativePaletteIcon

/** Admission for local, image-only icon modules. Unknown MAML programs remain ineligible. */
internal object LocalNativeIconValidator {
  private const val IMAGE_LIMIT = LocalStaticImageValidator.IMAGE_LIMIT
  private const val PAIR_XML_LIMIT = LocalMamlXmlValidator.PAIR_XML_LIMIT
  private val limits = IconPackLimits(maxInputBytes = ConvertedIconArchive.MAX_BYTES)

  internal fun validClockBinding(attrs: Map<String, String>): Boolean =
    LocalMamlXmlValidator.validClockBinding(attrs)

  fun validate(file: File) {
    // Single-pass central-directory ZIP bounds/collision checks + single content/CRC read pass.
    if (!file.isFile || file.length() !in 1..limits.maxInputBytes) {
      throw IconPackException("Archive size limit exceeded")
    }
    ZipFile(file).use { zip ->
      if (zip.size() !in 1..limits.maxEntries) throw IconPackException("Archive entry limit exceeded")
      val allNames = HashSet<String>(zip.size())
      val paths = LinkedHashSet<String>(zip.size())
      val directories = HashSet<String>()
      var expandedBytes = 0L
      val entries = zip.entries()
      while (entries.hasMoreElements()) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
        val entry = entries.nextElement()
        IconPackArchive.validatePath(entry.name)
        val normalized = entry.name.removeSuffix("/")
        if (!allNames.add(normalized)) throw IconPackException("Duplicate archive path: $normalized")
        if (entry.method != ZipEntry.STORED && entry.method != ZipEntry.DEFLATED) {
          throw IconPackException("Unsupported ZIP compression")
        }
        if (entry.size < 0 || entry.size > limits.maxEntryBytes || entry.compressedSize < 0 ||
          entry.size > maxOf(1L, entry.compressedSize) * limits.maxCompressionRatio ||
          entry.size > limits.maxExpandedBytes - expandedBytes
        ) throw IconPackException("Archive expansion limit exceeded")
        expandedBytes += entry.size
        if (entry.isDirectory) {
          if (entry.size != 0L) throw IconPackException("Corrupt ZIP directory")
          zip.getInputStream(entry).use { input ->
            if (input.read() != -1) throw IconPackException("Corrupt ZIP directory")
          }
          directories += normalized
        } else {
          paths += entry.name
        }
      }
      for (name in allNames) {
        var slash = name.indexOf('/')
        while (slash >= 0) {
          if (name.substring(0, slash) in paths) throw IconPackException("Archive file/directory collision")
          slash = name.indexOf('/', slash + 1)
        }
      }
      if (paths.any { it in directories }) throw IconPackException("Archive file/directory collision")
      require("icons" !in paths && !("AndroidManifest.xml" in paths && "resources.arsc" in paths)) {
        "Expected a standalone local icons module"
      }
      val fancyPaths = paths.asSequence().filter { it.startsWith("fancy_icons/") }
        .groupBy { it.substringAfter('/').substringBefore('/') }
      val verifiedEntries = ConcurrentHashMap.newKeySet<String>(paths.size)
      val totalVerifiedBytes = AtomicLong(0L)
      fun readFrom(sourceZip: ZipFile, path: String, limit: Long): ByteArray {
        val entry = requireNotNull(sourceZip.getEntry(path))
        val effectiveLimit = minOf(limit, limits.maxEntryBytes)
        require(entry.size in 1..effectiveLimit) { "Local icon entry size limit: $path" }
        val bytes = sourceZip.getInputStream(entry).use { it.readNBytes((effectiveLimit + 1).toInt()) }
        require(bytes.size.toLong() == entry.size && CRC32().apply { update(bytes) }.value == entry.crc) {
          "Local icon integrity mismatch: $path"
        }
        if (verifiedEntries.add(path)) {
          val total = totalVerifiedBytes.addAndGet(bytes.size.toLong())
          if (total > limits.maxExpandedBytes) throw IconPackException("Archive expansion limit exceeded")
        }
        return bytes
      }
      fun read(path: String, limit: Long): ByteArray = readFrom(zip, path, limit)
      val layered = LocalLayerIconValidator.validate(paths, ::read, ::validateStaticImage)
      val templates = PairTemplates()
      val xmlCache = LocalMamlXmlValidator.ValidatedXmlCache()
      val maskCache = NativePaletteIcon.ValidatedMaskCache()

      // Phase 1: Validate metadata, transform_config.xml, and reject unsupported paths up front.
      val fancyGroupsToValidate = ArrayList<Pair<String, List<String>>>()
      val standaloneBitmaps = ArrayList<String>()
      val claimedFancy = HashSet<String>()
      for (path in paths) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
        if (path in layered) continue
        val metadata = os.kei.hyper.home.iconpack.KeiHomeArchiveMetadata.descriptor(path)
        when {
          metadata != null -> metadata.validate(read(path, metadata.maxBytes.toLong()))
          path == "transform_config.xml" -> xml(read(path, limits.maxXmlBytes.toLong()), transform = true)
          path.startsWith("fancy_icons/") -> {
            val group = path.substringAfter('/').substringBefore('/')
            if (claimedFancy.add(group)) {
              fancyGroupsToValidate += group to fancyPaths.getValue(group)
            }
          }
          (path.startsWith("res/") || path.startsWith("nightmode/res/")) &&
            (path.endsWith(".png") || path.endsWith(".webp")) -> standaloneBitmaps += path
          else -> error("Unsupported local icon resource: $path")
        }
      }

      fun validateFancyGroup(sourceZip: ZipFile, groupName: String, groupList: List<String>) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
        fun localRead(p: String, limit: Long) = readFrom(sourceZip, p, limit)
        val groupSet = groupList.toSet()
        val validatedInGroup = HashSet<String>(groupList.size)
        fun bitmap(p: String) {
          if (validatedInGroup.add(p)) validateStaticImage(localRead(p, IMAGE_LIMIT))
        }
        val manifestPath = "fancy_icons/$groupName/manifest.xml"
        if (manifestPath in groupSet) {
          val bytes = localRead(manifestPath, limits.maxXmlBytes.toLong())
          val pair = templates.parse(bytes)
          val calendar = if (pair == null) templates.calendar(bytes) else null
          val images = pair?.let { setOf(it.light, it.dark) } ?: calendar?.images
          if (images != null) {
            val base = "fancy_icons/$groupName/"
            for (name in images) {
              val artwork = base + name
              require(artwork in paths) { "Missing closed native image: $artwork" }
              bitmap(artwork)
            }
          } else {
            val base = "fancy_icons/$groupName/"
            var handledByGenerated = false
            if ("${base}mask.png" in groupSet) {
              try {
                GeneratedNativeIconValidator.validate(groupName, paths, groupSet, maskCache, ::localRead)
                for (entryPath in groupSet) {
                  if (entryPath.endsWith(".png")) validatedInGroup += entryPath
                }
                handledByGenerated = true
              } catch (verification: Exception) {
                if (verification is InterruptedException) throw verification
                try {
                  xmlCache.validate(bytes) { xml(it, transform = false) }
                  handledByGenerated = true
                } catch (failure: Exception) {
                  if (failure !is IconPackException && failure !is IllegalArgumentException) throw failure
                  failure.addSuppressed(verification)
                  throw IllegalArgumentException("Ineligible local icon manifest: $manifestPath", failure)
                }
              }
            }
            if (!handledByGenerated) {
              try {
                xmlCache.validate(bytes) { xml(it, transform = false) }
              } catch (failure: Exception) {
                if (failure !is IconPackException && failure !is IllegalArgumentException) throw failure
                try {
                  GeneratedNativeIconValidator.validate(groupName, paths, groupSet, maskCache, ::localRead)
                } catch (verification: Exception) {
                  if (verification is InterruptedException) throw verification
                  failure.addSuppressed(verification)
                  throw IllegalArgumentException("Ineligible local icon manifest: $manifestPath", failure)
                }
              }
            }
          }
          validatedInGroup += manifestPath
        }
        for (p in groupList) {
          if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
          if (p in layered || p in validatedInGroup) continue
          when {
            p.endsWith("/manifest.xml") -> {
              val parts = p.split('/')
              require(parts.size == 3) { "Unexpected local manifest location" }
              error("Unexpected nested local icon manifest: $p")
            }
            p.endsWith(".png") || p.endsWith(".webp") -> bitmap(p)
            else -> error("Unsupported local icon resource: $p")
          }
        }
      }

      // Phase 2: Validate fancy_icons groups and standalone rasters (parallel on large packs).
      val totalUnits = fancyGroupsToValidate.size + standaloneBitmaps.size
      val workers = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 6)
      if (totalUnits < 64) {
        for ((groupName, groupList) in fancyGroupsToValidate) {
          validateFancyGroup(zip, groupName, groupList)
        }
        for (p in standaloneBitmaps) {
          if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
          validateStaticImage(read(p, IMAGE_LIMIT))
        }
      } else {
        val ownedThreads = ConcurrentHashMap.newKeySet<Thread>()
        val pool = Executors.newFixedThreadPool(workers) { r ->
          Thread(r, "KeiHomeValidateWorker").apply {
            isDaemon = true
            contextClassLoader = ClassLoader.getSystemClassLoader()
            ownedThreads.add(this)
          }
        }
        try {
          val futures = (0 until workers).map { workerIdx ->
            pool.submit(Callable {
              ZipFile(file).use { workerZip ->
                var gIdx = workerIdx
                while (gIdx < fancyGroupsToValidate.size) {
                  val (groupName, groupList) = fancyGroupsToValidate[gIdx]
                  validateFancyGroup(workerZip, groupName, groupList)
                  gIdx += workers
                }
                var bIdx = workerIdx
                while (bIdx < standaloneBitmaps.size) {
                  if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
                  validateStaticImage(readFrom(workerZip, standaloneBitmaps[bIdx], IMAGE_LIMIT))
                  bIdx += workers
                }
              }
            })
          }
          try {
            for (future in futures) {
              if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
              try {
                future.get()
              } catch (e: ExecutionException) {
                throw e.cause ?: e
              }
            }
          } catch (failure: Throwable) {
            futures.forEach { it.cancel(true) }
            throw failure
          }
        } finally {
          val interrupted = Thread.interrupted()
          try {
            pool.shutdownNow()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            val remainingPool = (deadline - System.nanoTime()).coerceAtLeast(0L)
            if (remainingPool > 0L) {
              try { pool.awaitTermination(remainingPool, TimeUnit.NANOSECONDS) } catch (_: InterruptedException) {}
            }
            for (thread in ownedThreads) {
              val remaining = (deadline - System.nanoTime()).coerceAtLeast(0L)
              if (thread.isAlive && thread !== Thread.currentThread() && remaining > 0L) {
                try { TimeUnit.NANOSECONDS.timedJoin(thread, remaining) } catch (_: InterruptedException) {}
              }
            }
          } finally {
            if (interrupted) Thread.currentThread().interrupt()
          }
        }
      }
      require(verifiedEntries.size == paths.size) { "Unverified local icon archive entry" }
      require(paths.any { it.endsWith(".png") || it.endsWith(".webp") }) { "No local icon artwork" }
    }
  }

  /** Per-validation cache of exact bytes, including non-matches; never caches artwork admission. */
  internal class PairTemplates(
    private val parser: (ByteArray) -> NativeMamlPair? = { bytes ->
      NativeMamlPair.parse(bytes) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
      }
    },
  ) {
    private class Key(val bytes: ByteArray) {
      override fun equals(other: Any?) = other is Key && bytes.contentEquals(other.bytes)
      override fun hashCode() = bytes.contentHashCode()
    }
    private data class Proof(val pair: NativeMamlPair?, val calendar: NativeMamlCalendarPair?)
    private val entries = linkedMapOf<Key, Proof>()

    fun parse(bytes: ByteArray): NativeMamlPair? = proof(bytes)?.pair
    fun calendar(bytes: ByteArray): NativeMamlCalendarPair? = proof(bytes)?.calendar

    private fun proof(bytes: ByteArray): Proof? {
      if (bytes.size > PAIR_XML_LIMIT) return null
      val key = Key(bytes)
      synchronized(entries) {
        entries[key]?.let { return it }
      }
      val pair = parser(bytes)
      val calendar = if (pair == null) NativeMamlCalendarPair.parse(bytes) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
      } else null
      val proof = Proof(pair, calendar)
      synchronized(entries) {
        if (entries.size == 32 && !entries.containsKey(key)) entries.remove(entries.keys.first())
        entries[Key(bytes.copyOf())] = proof
      }
      return proof
    }
  }

  private fun xml(bytes: ByteArray, transform: Boolean) =
    LocalMamlXmlValidator.validate(bytes, limits, transform)

  internal fun validateStaticImage(bytes: ByteArray) =
    LocalStaticImageValidator.validate(bytes)
}
