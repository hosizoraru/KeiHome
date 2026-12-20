package os.kei.hyper.home.status

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import os.kei.hyper.home.data.AiHdIconEnvironmentSnapshot
import os.kei.hyper.home.data.AiHdIconOemRules
import os.kei.hyper.home.iconpack.AiHdIconLocalStore
import os.kei.hyper.home.iconpack.GeneratedIconPng
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.NativeDayNightIcon
import os.kei.hyper.home.iconpack.nativeLauncherIconNames

/**
 * Stage 3.5 inside [IconPackHandoffs.prepare] (before Stage 4 shape masking, Stage 4.5 dark
 * dimming, and Stage 5 Generic Monet): detects low-resolution (`<= 192px` square) flat raster PNGs
 * for installed apps in any converted or native icon pack, upscales uncached entries in one NPU
 * batch through `system_server` -> `ThemePcBridge` -> Taiyi `IconIsrAbility` to `268x268`, and
 * preserves byte-parity with known static [NativeDayNightIcon] MAML manifests.
 *
 * Strictly skips layered directories (`res/drawable-xxhdpi/<name>/`), `layer_animating_icons/`,
 * `animating_icons/`, unknown authored `fancy_icons/` MAML, custom icons, and already-HD entries.
 * Fails soft so pack generation never fails if the NPU bridge is unavailable.
 */
internal object PublishedAiHdPackEnhancement {
  private const val DAY_PREFIX = "res/drawable-xxhdpi/"
  private const val NIGHT_PREFIX = "nightmode/res/drawable-xxhdpi/"
  private const val FANCY_PREFIX = "fancy_icons/"
  private const val LAYER_ANIM_PREFIX = "layer_animating_icons/"
  private const val ANIM_PREFIX = "animating_icons/"
  private const val MAX_PNG_BYTES = 4 * 1024 * 1024
  // Smaller chunks keep each Themes Binder transact short for fast cancellation & API 102 reloads.
  private const val MAX_BATCH_CHUNK = 32
  private val HEX_DIGITS = charArrayOf(
    '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f',
  )

  internal data class CandidateIcon(
    val nativeName: String,
    val dayPath: String,
    val nightPath: String?,
    val hasFancyManifest: Boolean,
    val fancyCompact: Boolean?,
    val sourceSize: Int,
  )

  internal data class EnhancementReport(
    val enhancedIcons: Int = 0,
    val cacheHits: Int = 0,
    val npuUpscaled: Int = 0,
  )

  /** Pure candidate planner (JVM-testable without Android/Binder dependencies). */
  internal fun planCandidates(
    allPaths: Set<String>,
    installedTargetNames: Set<String>,
    excludedNames: Set<String>,
    read: (path: String, limit: Int) -> ByteArray?,
    check: () -> Unit = {},
  ): List<CandidateIcon> {
    val layeredStems = HashSet<String>()
    for (path in allPaths) {
      when {
        path.startsWith(LAYER_ANIM_PREFIX) -> {
          val stem = path.removePrefix(LAYER_ANIM_PREFIX).substringBefore('/')
          if (stem.isNotEmpty()) layeredStems.add(stem)
        }
        path.startsWith(ANIM_PREFIX) -> {
          val stem = path.removePrefix(ANIM_PREFIX).substringBefore('/')
          if (stem.isNotEmpty()) layeredStems.add(stem)
        }
        path.startsWith(DAY_PREFIX) -> {
          val tail = path.removePrefix(DAY_PREFIX)
          if ('/' in tail) layeredStems.add(tail.substringBefore('/'))
        }
        path.startsWith(NIGHT_PREFIX) -> {
          val tail = path.removePrefix(NIGHT_PREFIX)
          if ('/' in tail) layeredStems.add(tail.substringBefore('/'))
        }
      }
    }

    val result = ArrayList<CandidateIcon>()
    for (path in allPaths) {
      check()
      if (!path.startsWith(DAY_PREFIX) || !path.endsWith(".png")) continue
      val tail = path.removePrefix(DAY_PREFIX)
      if ('/' in tail) continue
      val stem = tail.removeSuffix(".png")
      if (stem !in installedTargetNames || stem in excludedNames || stem in layeredStems) continue
      if (os.kei.hyper.home.iconpack.monet.MonetCandidatePlanner.LIVE_DYNAMIC_PREFIXES.any { prefix ->
          stem == prefix || stem.startsWith("$prefix#")
        }
      ) continue

      val dayBytes = read(path, MAX_PNG_BYTES) ?: continue
      val (dayW, dayH) = GeneratedIconPng.peekPngDimensions(dayBytes) ?: continue
      if (dayW != dayH || !AiHdIconOemRules.isPackRasterLowRes(dayW, dayH)) continue
      val daySize = dayW

      val nightPath = "$NIGHT_PREFIX$stem.png".takeIf { it in allPaths }
      if (nightPath != null) {
        val nightBytes = read(nightPath, MAX_PNG_BYTES) ?: continue
        val (nightW, nightH) = GeneratedIconPng.peekPngDimensions(nightBytes) ?: continue
        if (nightW != daySize || nightH != daySize) continue
      }

      val fancyManifestPath = "$FANCY_PREFIX$stem/manifest.xml"
      val hasFancy = fancyManifestPath in allPaths
      var fancyCompact: Boolean? = null
      if (hasFancy) {
        val manifestBytes = read(fancyManifestPath, 64 * 1024) ?: continue
        fancyCompact = when {
          manifestBytes.contentEquals(NativeDayNightIcon.manifest(daySize, compact = true)) -> true
          manifestBytes.contentEquals(NativeDayNightIcon.manifest(daySize, compact = false)) -> false
          else -> continue // Authored third-party MAML or NativePaletteIcon: never mutate.
        }
      }

      result.add(
        CandidateIcon(
          nativeName = stem,
          dayPath = path,
          nightPath = nightPath,
          hasFancyManifest = hasFancy,
          fancyCompact = fancyCompact,
          sourceSize = daySize,
        ),
      )
    }
    return result
  }

  internal fun targetNativeNames(targets: Collection<IconPackComponent>): Set<String> {
    val names = HashSet<String>(targets.size * 2)
    for (target in targets) {
      names.add(target.packageName)
      nativeLauncherIconNames(target).forEach(names::add)
    }
    return names
  }

  suspend fun apply(
    context: Context,
    overlay: HandoffArchiveOverlay,
    targets: Collection<IconPackComponent>,
    excludedNames: Set<String>,
    targetSizePx: Int = AiHdIconEnvironmentSnapshot.AI_ICON_TARGET_SIZE_PX,
    check: () -> Unit = {},
  ): EnhancementReport {
    val installedNames = targetNativeNames(targets)
    if (installedNames.isEmpty()) return EnhancementReport()
    val allPaths = overlay.paths()
    val candidates = planCandidates(
      allPaths = allPaths,
      installedTargetNames = installedNames,
      excludedNames = excludedNames,
      read = { path, limit -> overlay.read(path, limit, check) },
      check = check,
    )
    if (candidates.isEmpty()) return EnhancementReport()

    val shaByPath = LinkedHashMap<String, String>(candidates.size * 2)
    val bytesBySha = LinkedHashMap<String, ByteArray>()
    val upscaledBySha = HashMap<String, ByteArray>()
    var cacheHits = 0

    for (candidate in candidates) {
      check()
      val paths = listOfNotNull(candidate.dayPath, candidate.nightPath)
      for (path in paths) {
        val bytes = overlay.read(path, MAX_PNG_BYTES, check) ?: continue
        val sha = sha256Hex(bytes)
        shaByPath[path] = sha
        if (sha !in upscaledBySha && sha !in bytesBySha) {
          val cached = AiHdIconLocalStore.readPackUpscale(context, sha, targetSizePx)
          if (cached != null) {
            upscaledBySha[sha] = cached
            cacheHits++
          } else {
            bytesBySha[sha] = bytes
          }
        }
      }
    }

    var npuUpscaled = 0
    if (bytesBySha.isNotEmpty()) {
      val chunks = bytesBySha.entries.chunked(MAX_BATCH_CHUNK)
      for (chunk in chunks) {
        check()
        val produced = runNpuChunk(context, chunk, targetSizePx, check)
        for ((sha, pngBytes) in produced) {
          AiHdIconLocalStore.writePackUpscale(context, sha, targetSizePx, pngBytes, trim = false)
          upscaledBySha[sha] = pngBytes
          npuUpscaled++
        }
        if (produced.isEmpty()) break // Bridge unavailable on this device: fail soft immediately.
      }
      bytesBySha.clear()
      if (npuUpscaled > 0) {
        AiHdIconLocalStore.trimPackUpscaleCache(context)
      }
    }

    var enhancedIcons = 0
    val staged = LinkedHashMap<String, ByteArray>()
    for (candidate in candidates) {
      check()
      val daySha = shaByPath[candidate.dayPath] ?: continue
      val newDay = upscaledBySha[daySha] ?: continue
      val newNight = if (candidate.nightPath != null) {
        val nightSha = shaByPath[candidate.nightPath] ?: continue
        upscaledBySha[nightSha] ?: continue
      } else null

      val newSize = runCatching { GeneratedIconPng.squareSize(newDay) }.getOrNull() ?: continue
      if (newNight != null) {
        val nightSize = runCatching { GeneratedIconPng.squareSize(newNight) }.getOrNull() ?: continue
        if (nightSize != newSize) continue
      }

      staged[candidate.dayPath] = newDay
      if (candidate.nightPath != null && newNight != null) {
        staged[candidate.nightPath] = newNight
      }
      if (candidate.hasFancyManifest && candidate.fancyCompact != null) {
        val root = "$FANCY_PREFIX${candidate.nativeName}"
        staged["$root/day.png"] = newDay
        if (!candidate.fancyCompact && newNight != null) {
          staged["$root/night.png"] = newNight
        }
        staged["$root/manifest.xml"] = NativeDayNightIcon.manifest(newSize, candidate.fancyCompact)
      }
      enhancedIcons++
    }
    if (staged.isNotEmpty()) {
      overlay.putSpooled(staged, check)
    }
    return EnhancementReport(
      enhancedIcons = enhancedIcons,
      cacheHits = cacheHits,
      npuUpscaled = npuUpscaled,
    )
  }

  private suspend fun runNpuChunk(
    context: Context,
    entries: List<Map.Entry<String, ByteArray>>,
    targetSizePx: Int,
    check: () -> Unit,
  ): Map<String, ByteArray> {
    val token = AiHdIconHandoffStorage.newToken()
    val inFile = AiHdIconHandoffStorage.upscaleInputFile(context, token)
    val outFile = AiHdIconHandoffStorage.upscaleOutputFile(context, token)
    return try {
      writeInputZip(inFile, entries)
      val result = AiHdIconClient.upscalePackBatch(context, token, targetSizePx)
      if (!result.ok || !outFile.isFile) {
        AppLogStore.record(
          context,
          AppLogStore.Level.WARN,
          "AI HD icon Stage 3.5 NPU batch failed: ok=${result.ok} succeeded=${result.succeeded} failed=${result.failed} detail=${result.detail}",
        )
        return emptyMap()
      }
      val decoded = readOutputZip(outFile, targetSizePx, check)
      AppLogStore.record(
        context,
        AppLogStore.Level.INFO,
        "AI HD icon Stage 3.5 NPU batch completed: requested=${entries.size} produced=${decoded.size} failed=${result.failed} target=${targetSizePx}px",
      )
      decoded
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      AppLogStore.record(
        context,
        AppLogStore.Level.WARN,
        "AI HD icon Stage 3.5 NPU batch exception: ${failure.javaClass.simpleName}: ${failure.message}",
      )
      emptyMap()
    } finally {
      AiHdIconHandoffStorage.cleanupToken(context, token)
    }
  }

  private fun writeInputZip(file: File, entries: List<Map.Entry<String, ByteArray>>) {
    val crc = CRC32()
    ZipOutputStream(file.outputStream().buffered()).use { zip ->
      for ((sha, bytes) in entries) {
        crc.reset()
        crc.update(bytes)
        val entry = ZipEntry("$sha.png").apply {
          method = ZipEntry.STORED
          size = bytes.size.toLong()
          compressedSize = bytes.size.toLong()
          this.crc = crc.value
        }
        zip.putNextEntry(entry)
        zip.write(bytes)
        zip.closeEntry()
      }
    }
  }

  private fun readOutputZip(file: File, expectedSizePx: Int, check: () -> Unit): Map<String, ByteArray> {
    val out = HashMap<String, ByteArray>()
    val buf = ByteArray(8192)
    ZipInputStream(file.inputStream().buffered()).use { zip ->
      var entry = zip.nextEntry
      while (entry != null) {
        check()
        val name = entry.name
        if (!entry.isDirectory && '/' !in name && '\\' !in name && name.endsWith(".png")) {
          val sha = name.removeSuffix(".png")
          val bytes = readBoundedZipEntry(zip, buf, MAX_PNG_BYTES)
          val size = bytes?.let { runCatching { GeneratedIconPng.squareSize(it) }.getOrNull() }
          if (bytes != null && size == expectedSizePx) {
            out[sha] = bytes
          }
        }
        zip.closeEntry()
        entry = zip.nextEntry
      }
    }
    return out
  }

  private fun readBoundedZipEntry(zip: ZipInputStream, buf: ByteArray, limit: Int): ByteArray? {
    val out = ByteArrayOutputStream(32 * 1024)
    var total = 0
    while (true) {
      val read = zip.read(buf)
      if (read < 0) break
      total += read
      if (total > limit) return null
      out.write(buf, 0, read)
    }
    return out.toByteArray()
  }

  private fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    val chars = CharArray(digest.size * 2)
    for (i in digest.indices) {
      val b = digest[i].toInt() and 0xFF
      chars[i * 2] = HEX_DIGITS[b ushr 4]
      chars[i * 2 + 1] = HEX_DIGITS[b and 0x0F]
    }
    return String(chars)
  }
}
