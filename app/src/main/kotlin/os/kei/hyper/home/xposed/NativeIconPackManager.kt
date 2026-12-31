package os.kei.hyper.home.xposed

import os.kei.hyper.home.iconpack.IconPackBudgets
import os.kei.hyper.home.iconpack.NativeAppearanceVariants
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Binder
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Process
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.CRC32
import java.util.zip.ZipFile
import org.json.JSONObject

/**
 * Worker-only bridge for authenticated, explicit App requests in system_server. The caller owns
 * request authorization, the private-provider handoff, validation of the inner icons module, and
 * worker lifetime. Do not call from a configuration hook, Binder ingress, or the main thread.
 *
 * The Themes process resolves its own entry points with DexKit. This client verifies
 * system-app/service ownership and the public Binder protocol before native submission:
 * ThemeRuntimeDataProvider / ThemeProvider; ThemePCService / IThemePCService;
 * ThemeImportService; model.ResourceResolver; ResourceHelper.wvg (SHA-1).
 * The PC service imports into the native library; it does not apply the imported resource.
 *
 * Native importResource can block for 600,000 ms. There is deliberately no detached executor,
 * speculative retry, active-theme file write, configuration broadcast, or launcher restart here.
 * The opt-in fixed-appearance copies are the one exception: Themes itself performs their atomic
 * swap behind [syncAppearanceVariant], only for archives it registered, without a configuration change.
 */
internal object NativeIconPackManager {
  data class Identity(val title: String?, val localId: String?, val default: Boolean, val hash: String?)

  enum class ImportStatus { IMPORTED, ALREADY_IMPORTED, BUSY, UNSUPPORTED, INVALID_ARCHIVE, FAILED, UNCERTAIN }

  data class ImportResult(
    val status: ImportStatus,
    val localId: String? = null,
    val title: String? = null,
    val message: String? = null,
    /** A submitted request may have succeeded even if its reply or resource lookup failed. */
    val mayHaveImported: Boolean = false,
    /** Staging copy not removed; do not remove/reuse it or retry while completion is unknown. */
    val retainedStagePath: String? = null,
    /** Null for native imports; converted imports keep their success even if approval fails. */
    val convertedReady: Boolean? = null,
    /** Present only after origin-specific archive validation and native proof registration. */
    val convertedProof: ConvertedIconArchive.Proof? = null,
  )

  private const val THEMES = "com.android.thememanager"
  private const val RUNTIME_URI = "content://com.android.thememanager.provider/icons"
  private const val PROVIDER_URI = "content://com.android.thememanager.theme_provider"
  private const val THEME_CONTEXT = "u:object_r:theme_data_file:s0"
  private const val MAX_ARCHIVE_BYTES = IconPackBudgets.ARCHIVE_BYTES
  private const val MAX_METADATA_BYTES = 32L * 1024 * 1024
  private val stageRoot = File(ThemeAppearanceVariants.IMPORT_STAGE_ROOT)
  private val legacyStageRoot = File("/data/system/theme/.keihome-import")
  private val importing = AtomicBoolean()
  private val projection = arrayOf("local_id", "resource_name", "resource_path", "resource_hash", "online_id")

  /** Null means unavailable or changing; it must not be displayed as proof of the default theme. */
  fun identity(context: Context): Identity? = try {
    asSystemWorker {
      repeat(2) {
        checkInterrupted()
        val before = readIdentityRow(context)
        val provider = Uri.parse(PROVIDER_URI)
        checkInterrupted()
        val title = context.contentResolver.call(provider, "getUsingIconInfo", null, null)
          ?.getString("iconTitle")
        checkInterrupted()
        val defaults = context.contentResolver.call(provider, "isDefaultIcon", null, null)
          ?: return@asSystemWorker null
        if (!defaults.containsKey("defaultIcon")) return@asSystemWorker null
        val componentId = NativeIconComponentIdentity.fromProvider(before[2], before[3])
        checkInterrupted()
        if (before == readIdentityRow(context)) {
          return@asSystemWorker Identity(title.nonBlank() ?: before[1], componentId,
            defaults.getBoolean("defaultIcon"), before[3])
        }
      }
      null
    }
  } catch (e: Exception) {
    if (e is InterruptedException) Thread.currentThread().interrupt()
    null
  }

  /**
   * [validatedMtzPath] must name a stable, system-owned regular file copied through the caller's
   * authenticated private-provider handoff. App-supplied raw paths are not this API's input.
   * The input is left alone. Only a generated staging copy is offered to Themes.
   *
   * Native ThemeImportService extracts under ResourceResolver.getDownloadFolder(), independently
   * of the input's parent, and ignores failure to delete its input. Our 0755/0644 staging therefore
   * allows Themes UID 6101 (queried at runtime) to read without granting write access or chown.
   * restorecon verifies theme_data_file:s0, not the category-labelled .runtime directory.
   *
   * Success returns the Icon component's localId, not its Compound parent's ID. The caller opens
   * ThemeDetailActivity with ViewLocalResource://view.local.resource#<localId> and String extra
   * REQUEST_RESOURCE_CODE=icons. Native UI owns application and confirmation.
   * InterruptedException escapes only before native submission, allowing the caller to discard
   * its pre-submit receipt. After submission, interruption returns an owned UNCERTAIN result.
   */
  fun importIcons(context: Context, validatedMtzPath: String, convertedOrigin: String? = null): ImportResult {
    if (!importing.compareAndSet(false, true)) return ImportResult(ImportStatus.BUSY)
    var stage: File? = null
    var submitted = false
    var completed = false
    try {
      return asSystemWorker {
        ThemePcBridge.verifyInstalledContract(context)
        val staged = copyToStage(File(validatedMtzPath))
        stage = staged.file
        val archive = inspectArchive(staged.file, precomputedOuter = staged.outer)
        ThemePcBridge.withNativeImporter(context) { pc ->
          val before = localIcons(pc)
          val existing = matches(before, archive)
          if (existing.size > 1) throw IOException("Multiple native Icon records match this archive")
          existing.singleOrNull()?.let {
            return@withNativeImporter approveConverted(pc, checkNotNull(stage), archive, convertedOrigin,
              ImportResult(ImportStatus.ALREADY_IMPORTED, it.localId, it.name))
          }
          checkInterrupted()
          NativeIconImportStorage.checkAvailable(checkNotNull(stage).length(), stageRoot.usableSpace)
          // Set before transact: transport failure can occur after the native worker accepted it.
          submitted = true
          val reply = ThemePcBridge.pcRequest(pc, 2, checkNotNull(stage).path)
          if (reply.opt("code") != "1") throw IOException("Native import rejected or timed out: $reply")
          completed = true
          val found = matches(localIcons(pc), archive)
          val oldIds = before.mapTo(HashSet()) { it.localId }
          val added = found.filter { it.localId !in oldIds }
          val imported = added.singleOrNull() ?: found.singleOrNull()
            ?: throw IOException("Native import completed but its Icon localId is not uniquely observable")
          approveConverted(pc, checkNotNull(stage), archive, convertedOrigin,
            ImportResult(ImportStatus.IMPORTED, imported.localId, imported.name, mayHaveImported = true))
        }
      }
    } catch (e: Exception) {
      if (e is InterruptedException) {
        Thread.currentThread().interrupt()
        if (!submitted) throw e
      }
      val retained = stage?.path?.takeIf { submitted && !completed }
      return ImportResult(
        status = when {
          submitted -> ImportStatus.UNCERTAIN
          e is ThemePcBridge.UnsupportedContract -> ImportStatus.UNSUPPORTED
          e is InvalidArchive -> ImportStatus.INVALID_ARCHIVE
          else -> ImportStatus.FAILED
        },
        message = formatImportFailureMessage(e),
        mayHaveImported = submitted,
        retainedStagePath = retained,
      )
    } finally {
      if (!submitted || completed) stage?.let(::removeOwnStage)
      importing.set(false)
    }
  }

  /**
   * Reconcile a persisted operation without submitting another import. The original handoff must
   * remain stable and system-owned until the caller records a terminal result. Native library
   * lookup uses transaction 5 over an owned private-action service binding. Converted outputs
   * additionally register approval; reconciliation never submits native import transaction 2.
   * Missing/ambiguous records are not proof of failure (the native inventory is capped at 700).
   * Cleanup is confined to a matching, system-owned .keihome-import/<UUID>/icons.mtz copy.
   */
  fun reconcile(context: Context, systemOwnedOriginalPath: String, retainedStagePath: String?,
    convertedOrigin: String? = null): ImportResult {
    fun uncertain(message: String) = ImportResult(ImportStatus.UNCERTAIN, message = message.take(512),
      mayHaveImported = true, retainedStagePath = retainedStagePath)
    if (!importing.compareAndSet(false, true)) return uncertain("Native icon operation still running")
    try {
      return asSystemWorker {
        ThemePcBridge.verifyInstalledContract(context)
        val original = File(systemOwnedOriginalPath)
        requireOwnedFile(original)
        val archive = inspectArchive(original)
        val confirmed = ThemePcBridge.withNativeImporter(context) { pc ->
          val found = matches(localIcons(pc), archive)
          val icon = found.singleOrNull() ?: return@withNativeImporter uncertain(
            if (found.isEmpty()) "Imported Icon is not yet observable in the native library"
            else "Multiple native Icon records match this archive")
          val result = ImportResult(ImportStatus.IMPORTED, icon.localId, icon.name, mayHaveImported = true)
          if (convertedOrigin == null) result else {
            // The private original is not Themes-readable. Use a fresh owned proof copy; a
            // retained import stage remains untouched until its association has been confirmed.
            var proof: File? = null
            try {
              proof = copyToStage(original).file
              approveConverted(pc, proof, archive, convertedOrigin, result)
            } catch (failure: Exception) {
              grantUnavailable(result, failure)
            } finally { proof?.let(::removeOwnStage) }
          }
        }
        if (confirmed.status != ImportStatus.IMPORTED) return@asSystemWorker confirmed
        var retained = retainedStagePath
        var cleanupMessage: String? = null
        if (retained != null) {
          try {
            cleanupReconciledStage(original, archive, retained)
            retained = null
          } catch (failure: Exception) {
            if (failure is InterruptedException) Thread.currentThread().interrupt()
            cleanupMessage = "Icon import confirmed; staging cleanup pending: ${failure.message}".take(512)
          }
        }
        confirmed.copy(message = listOfNotNull(confirmed.message, cleanupMessage).joinToString("; ")
          .takeIf { it.isNotEmpty() }?.take(512), retainedStagePath = retained)
      }
    } catch (failure: Exception) {
      if (failure is InterruptedException) Thread.currentThread().interrupt()
      return uncertain(formatImportFailureMessage(failure))
    } finally {
      importing.set(false)
    }
  }

  /** A persisted success needs only owned-file cleanup, never another query or grant registration. */
  fun cleanupConfirmedImport(systemOwnedOriginalPath: String, retainedStagePath: String) = asSystemWorker {
    val original = File(systemOwnedOriginalPath)
    requireOwnedFile(original)
    cleanupReconciledStage(original, inspectArchive(original), retainedStagePath)
  }

  fun authorizeAutoApply(context: Context, token: String, localId: String): Boolean = asSystemWorker {
    ThemePcBridge.verifyInstalledContract(context)
    ThemePcBridge.withNativeImporter(context) { pc ->
      ThemePcBridge.grantTransact(
        binder = pc,
        code = ThemeIconImportRuntime.AUTHORIZE_AUTO_APPLY,
        write = { data -> data.writeString(token); data.writeString(localId) },
        read = { reply -> reply.readInt() == 1 },
      )
    }
  }

  /**
   * Asks Themes' guarded bridge to delete superseded KeiHome-owned icon packs while strictly
   * protecting [keepLocalIds], [activeLocalId], [activeHash], and all non-KeiHome themes.
   */
  fun pruneSupersededIcons(
    context: Context,
    keepLocalIds: Set<String>,
    activeLocalId: String?,
    activeHash: String?,
  ): SupersededPruneResult {
    if (!importing.compareAndSet(false, true)) return SupersededPruneResult()
    try {
      return asSystemWorker {
        ThemePcBridge.verifyInstalledContract(context)
        val boundedKeep = keepLocalIds.filter { it.isNotBlank() && it.length <= 128 }.take(64)
        ThemePcBridge.withNativeImporter(context) { pc ->
          ThemePcBridge.grantTransact(
            binder = pc,
            code = ThemeIconImportRuntime.PRUNE_SUPERSEDED_ICONS,
            unsupportedMessage = "Superseded icon cleanup bridge unavailable",
            write = { data ->
              data.writeInt(boundedKeep.size)
              for (id in boundedKeep) data.writeString(id)
              data.writeString(activeLocalId?.take(128).orEmpty())
              data.writeString(activeHash?.take(128).orEmpty())
            },
            read = { reply ->
              if (reply.readInt() != 1) {
                throw IOException(reply.readString() ?: "Themes rejected superseded icon cleanup")
              }
              val deletedCount = reply.readInt().coerceIn(0, 700)
              val deleted = LinkedHashSet<String>(deletedCount)
              repeat(deletedCount) { reply.readString()?.takeIf { it.isNotBlank() }?.let(deleted::add) }
              val prunedGrants = reply.readInt()
              val prunedVariants = reply.readInt()
              val existingCount = reply.readInt().coerceIn(0, 700)
              val existing = LinkedHashSet<String>(existingCount)
              repeat(existingCount) { reply.readString()?.takeIf { it.isNotBlank() }?.let(existing::add) }
              SupersededPruneResult(
                deletedLocalIds = deleted,
                prunedGrants = prunedGrants,
                prunedVariants = prunedVariants,
                remainingExistingLocalIds = existing,
              )
            },
          )
        }
      }
    } finally {
      importing.set(false)
    }
  }

  data class AppearanceVariants(val digests: ConvertedAppearanceVariants, val flattened: Int, val paletteFlattened: Int)

  /**
   * Derives fixed light and dark copies of a completed converted import from its system-owned
   * original. Both copies pass the origin's admission. [beforeThemes] must durably record their
   * digests for the framework validator before Themes receives Themes-readable staging copies.
   * Failure leaves the imported, system-following archive untouched.
   */
  fun registerAppearanceVariants(context: Context, systemOwnedOriginalPath: String, localId: String,
    proof: ConvertedIconArchive.Proof, beforeThemes: (ConvertedAppearanceVariants) -> Unit,
  ): AppearanceVariants = asSystemWorker {
    ThemePcBridge.verifyInstalledContract(context)
    val original = File(systemOwnedOriginalPath)
    requireOwnedFile(original)
    ensureStageRoot()
    val folder = File(stageRoot, UUID.randomUUID().toString())
    Os.mkdir(folder.path, 0x1c0) // 0700 until both copies are validated and labelled.
    val primary = File(folder, "primary.icons")
    val light = File(folder, "light.icons")
    val dark = File(folder, "dark.icons")
    try {
      restoreThemeLabel(folder)
      val primarySha1 = MessageDigest.getInstance("SHA-1")
      val primarySha256 = MessageDigest.getInstance("SHA-256")
      ZipFile(original).use { zip ->
        val entry = zip.getEntry("icons") ?: throw InvalidArchive("Missing icons module")
        if (entry.size !in 1..MAX_ARCHIVE_BYTES) throw InvalidArchive("Icons module size limit")
        zip.getInputStream(entry).use { input ->
          withOwnedFd(Os.open(primary.path, OsConstants.O_WRONLY or OsConstants.O_CREAT or
            OsConstants.O_EXCL or OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC, 0x180)) { fd ->
            java.io.BufferedOutputStream(FileOutputStream(fd), 65536).use { output ->
              val buffer = ByteArray(64 * 1024)
              var copied = 0L
              while (true) {
                checkInterrupted()
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                copied += count
                if (copied > entry.size) throw InvalidArchive("Icons module grew while extracting")
                output.write(buffer, 0, count)
                primarySha1.update(buffer, 0, count)
                primarySha256.update(buffer, 0, count)
              }
              if (copied != entry.size) throw InvalidArchive("Incomplete icons module")
            }
          }
        }
      }
      val primaryDigests = ConvertedIconArchive.Digests(
        ConvertedIconArchive.hex(primarySha1.digest()),
        ConvertedIconArchive.hex(primarySha256.digest()),
      )
      if (primaryDigests != proof.icons) {
        throw InvalidArchive("Imported icons no longer match the converted proof")
      }
      val result = NativeAppearanceVariants.write(
        primary, light, dark, check = ::checkInterrupted, verifyDerived = true,
      )
      val lightDigest = ConvertedIconArchive.digest(light)
      val darkDigest = ConvertedIconArchive.digest(dark)
      if (proof.icons.sha256 == lightDigest.sha256 ||
        proof.icons.sha256 == darkDigest.sha256 ||
        (result.paletteFlattened == 0 && lightDigest.sha256 == darkDigest.sha256)
      ) {
        throw NativeAppearanceVariants.NothingToFlatten()
      }
      val digests = ConvertedAppearanceVariants(proof.icons.sha256, lightDigest.sha256, darkDigest.sha256)
      digests.validate()
      beforeThemes(digests)
      for (file in listOf(light, dark)) {
        restoreThemeLabel(file)
        Os.chmod(file.path, 0x1a4) // 0644: Themes copies these into its own storage.
      }
      Os.chmod(folder.path, 0x1ed)
      ThemePcBridge.withNativeImporter(context) { pc ->
        ThemePcBridge.grantTransact(
          binder = pc,
          code = ThemeIconImportRuntime.REGISTER_APPEARANCE_VARIANTS,
          unsupportedMessage = "Fixed-appearance bridge unavailable",
          write = { data ->
            listOf(
              localId, proof.icons.sha1, proof.icons.sha256,
              light.path, lightDigest.sha1, lightDigest.sha256,
              dark.path, darkDigest.sha1, darkDigest.sha256,
            ).forEach(data::writeString)
            data.writeInt(if (result.paletteFlattened > 0) 1 else 0)
          },
          read = { reply ->
            if (reply.readInt() != 1) throw IOException(reply.readString() ?: "Themes rejected appearance copies")
          },
        )
      }
      AppearanceVariants(digests, result.flattened, result.paletteFlattened)
    } finally {
      for (file in listOf(primary, light, dark)) { val _ = runCatching { file.delete() } }
      val _ = runCatching { folder.delete() }
    }
  }

  /**
   * Stops fixed copies of [primary] after an import made without them. Themes first restores the
   * primary if one of its copies is applied, so the active archive keeps its approval.
   */
  fun unregisterAppearanceVariants(context: Context, primary: ConvertedIconArchive.Digests): AppearanceSync =
    asSystemWorker {
      ThemePcBridge.verifyInstalledContract(context)
      ThemePcBridge.withNativeImporter(context) { pc ->
        ThemePcBridge.grantTransact(
          binder = pc,
          code = ThemeIconImportRuntime.UNREGISTER_APPEARANCE_VARIANTS,
          unsupportedMessage = "Fixed-appearance bridge unavailable",
          write = { data -> data.writeString(primary.sha1); data.writeString(primary.sha256) },
          read = { reply -> AppearanceSync(reply.readString() ?: "unknown", null) },
        )
      }
    }

  data class AppearanceSync(val status: String, val prepared: AppearanceFastSwap.State?) {
    /** Themes replaced the archive itself, after Home may already have reloaded its icons. */
    val replaced get() = status.startsWith("applied")
    /**
     * The swap added or removed flattened MAML selectors (`primary <-> light/dark`, including
     * post-apply replacement, post-reboot recovery, Monet pause/resume, and opt-out unregistration).
     * Home's running engine cannot switch MAML widgets to static PNGs in place and would render
     * flattened icons blank until it rebuilds.
     */
    val structural get() = replaced && (
      status.contains(ThemeAppearanceVariants.FROM_PRIMARY) ||
        status.contains(ThemeAppearanceVariants.STRUCTURAL_CHANGE) ||
        status.startsWith("applied primary")
      )
  }

  /**
   * Asks Themes to make the active icons archive match the system appearance when it is one of
   * the registered copies, and to stage the opposite copy for the next pre-dispatch swap.
   */
  fun syncAppearanceVariant(context: Context, night: Boolean, paletteEnabled: Boolean): AppearanceSync = asSystemWorker {
    ThemePcBridge.verifyInstalledContract(context)
    ThemePcBridge.withNativeImporter(context) { pc ->
      ThemePcBridge.grantTransact(
        binder = pc,
        code = ThemeIconImportRuntime.SYNC_APPEARANCE_VARIANT,
        unsupportedMessage = "Fixed-appearance bridge unavailable",
        write = { data ->
          data.writeInt(if (night) 1 else 0)
          data.writeInt(if (paletteEnabled) 1 else 0)
        },
        read = { reply ->
          val status = reply.readString() ?: "unknown"
          val prepared = if (reply.readInt() != 1) null else {
            val activeNight = reply.readInt() == 1
            val activeKey = AppearanceFileKey.of(reply.createLongArray())
            val stagedPath = reply.readString()
            val stagedNight = reply.readInt() == 1
            val stagedKey = AppearanceFileKey.of(reply.createLongArray())
            if (activeKey == null || stagedKey == null || stagedPath == null) null
            else AppearanceFastSwap.State(activeKey, activeNight, stagedPath, stagedKey, stagedNight)
          }
          AppearanceSync(status, prepared)
        },
      )
    }
  }

  sealed interface AppearancePrimaryQueryResult {
    data class Known(val status: ThemeAppearanceVariants.ActiveAppearanceStatus) : AppearancePrimaryQueryResult
    data object Unavailable : AppearancePrimaryQueryResult
  }

  /**
   * Returns the authoritative primary SHA-256 when `/data/system/theme/icons` is a flattened
   * fixed-appearance copy (`light.icons` or `dark.icons`), or null when unmanaged.
   */
  fun activeAppearancePrimarySha256(context: Context): String? =
    when (val res = activeAppearanceStatus(context)) {
      is AppearancePrimaryQueryResult.Known -> res.status.primarySha256?.takeIf {
        res.status.mode == os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.LIGHT ||
          res.status.mode == os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.DARK
      }
      AppearancePrimaryQueryResult.Unavailable -> null
    }

  /** Queries the active static-appearance variant state; never collapses transient failures into NONE. */
  fun activeAppearanceStatus(context: Context): AppearancePrimaryQueryResult = try {
    asSystemWorker {
      ThemePcBridge.verifyInstalledContract(context)
      ThemePcBridge.withNativeImporter(context, bindTimeoutMs = 2_000L, retry = false) { pc ->
        ThemePcBridge.grantTransactOrNull(
          binder = pc,
          code = ThemeIconImportRuntime.OPEN_APPEARANCE_PRIMARY,
          write = { it.writeInt(2) },
          read = { reply ->
            when (reply.readInt()) {
              2 -> {
                val modeName = reply.readString()
                val sha = reply.readString()?.takeIf { it.length == 64 }
                val nightCount = reply.readInt()
                val appliedAt = reply.readLong()
                val mode = modeName?.let {
                  runCatching {
                    os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.valueOf(it)
                  }.getOrNull()
                } ?: os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.NONE
                AppearancePrimaryQueryResult.Known(
                  ThemeAppearanceVariants.ActiveAppearanceStatus(mode, sha, nightCount, appliedAt),
                )
              }
              1 -> {
                val sha = reply.readString()?.takeIf { it.length == 64 }
                AppearancePrimaryQueryResult.Known(
                  ThemeAppearanceVariants.ActiveAppearanceStatus(
                    mode = if (sha != null) os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.LIGHT
                    else os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.NONE,
                    primarySha256 = sha,
                    primaryNightCount = -1,
                    appliedAtMillis = 0L,
                  ),
                )
              }
              0 -> AppearancePrimaryQueryResult.Known(
                ThemeAppearanceVariants.ActiveAppearanceStatus(
                  mode = os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.NONE,
                  primarySha256 = null,
                  primaryNightCount = -1,
                  appliedAtMillis = 0L,
                ),
              )
              else -> null
            }
          },
        )
      }
    } ?: AppearancePrimaryQueryResult.Unavailable
  } catch (failure: Exception) {
    if (failure is InterruptedException) Thread.currentThread().interrupt()
    AppearancePrimaryQueryResult.Unavailable
  }

  /**
   * Asks Themes to filter only [selectionNames] from the verified primary archive into a
   * temporary `theme_data_file` archive in [ThemeAppearanceVariants.STAGING_DIR] (outside
   * `/data/system/theme/`). Caller deletes it.
   */
  fun exportAppearancePrimaryPreview(
    context: Context,
    expectedPrimarySha256: String,
    selectionNames: Set<String>,
  ): File? = try {
    if (selectionNames.isEmpty() || selectionNames.size > 16_384) null
    else asSystemWorker {
      ThemePcBridge.verifyInstalledContract(context)
      ThemePcBridge.withNativeImporter(context, bindTimeoutMs = 2_000L, retry = false) { pc ->
        ThemePcBridge.grantTransactOrNull(
          binder = pc,
          code = ThemeIconImportRuntime.OPEN_APPEARANCE_PRIMARY,
          write = { data ->
            data.writeInt(1)
            data.writeString(expectedPrimarySha256)
            data.writeInt(selectionNames.size)
            for (name in selectionNames) data.writeString(name)
          },
          read = { reply ->
            if (reply.readInt() != 1) return@grantTransactOrNull null
            val stagedPath = reply.readString() ?: return@grantTransactOrNull null
            val file = File(stagedPath)
            if (file.parentFile?.path == ThemeAppearanceVariants.STAGING_DIR &&
              file.name.startsWith("${ThemeAppearanceVariants.STAGED_PREFIX}preview-") &&
              file.name.endsWith(".tmp") && file.isFile) file
            else null
          },
        )
      }
    }
  } catch (failure: Exception) {
    if (failure is InterruptedException) Thread.currentThread().interrupt()
    null
  }

  private fun approveConverted(pc: IBinder, stage: File, archive: Archive, origin: String?,
    result: ImportResult): ImportResult {
    if (origin == null) return result
    return try {
      require(ConvertedIconArchive.supportsOrigin(origin)) { "Unapproved conversion origin" }
      // Avoid duplicate 400 MB extraction/inspection in system_server: Themes' guarded
      // ConvertedIconGrants.register performs the authoritative fail-closed ConvertedIconArchive.inspect
      // on stage and rejects any mismatch before granting approval.
      val proof = ConvertedIconArchive.Proof(origin, archive.archive, archive.icons)
      ThemePcBridge.grantTransact(
        binder = pc,
        code = ThemeIconImportRuntime.REGISTER_CONVERTED,
        unsupportedMessage = "Converted icon eligibility bridge unavailable",
        write = { data ->
          listOf(
            origin, stage.path, requireNotNull(result.localId),
            proof.archive.sha1, proof.archive.sha256, proof.icons.sha1, proof.icons.sha256,
          ).forEach(data::writeString)
        },
        read = { reply ->
          if (reply.readInt() != 1) throw IOException(reply.readString() ?: "Converted approval rejected")
          result.copy(convertedReady = true, convertedProof = proof)
        },
      )
    } catch (failure: Exception) { grantUnavailable(result, failure) }
  }

  private fun grantUnavailable(result: ImportResult, failure: Exception): ImportResult {
    if (failure is InterruptedException) Thread.currentThread().interrupt()
    return result.copy(convertedReady = false,
      message = "Imported; converted local apply unavailable: ${failure.message}".take(512))
  }

  private fun requireOwnedFile(file: File) {
    if (!file.isAbsolute || file.canonicalFile != file.absoluteFile) throw IOException("Noncanonical operation path")
    val stat = Os.lstat(file.path)
    if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_uid != Process.myUid() ||
      stat.st_mode and 0x12 != 0 || stat.st_size !in 1..MAX_ARCHIVE_BYTES) {
      throw IOException("Expected bounded system-owned operation file without shared write access")
    }
  }

  private fun cleanupReconciledStage(original: File, archive: Archive, path: String) {
    checkInterrupted()
    val stage = File(path)
    val folder = stage.parentFile ?: throw IOException("Invalid retained stage path")
    val stageRootForPath = when (folder.parentFile) {
      stageRoot -> stageRoot
      legacyStageRoot -> legacyStageRoot
      else -> throw IOException("Retained stage is outside the owned import path")
    }
    if (!stage.isAbsolute || stage.name != "icons.mtz" ||
      UUID.fromString(folder.name).toString() != folder.name || stage.canonicalFile != stage.absoluteFile ||
      stage.canonicalFile == original.canonicalFile) throw IOException("Retained stage is outside the owned import path")
    for (directory in listOf(stageRootForPath, folder)) {
      val stat = try { Os.lstat(directory.path) } catch (failure: ErrnoException) {
        if (failure.errno == OsConstants.ENOENT) return // Already cleaned by an earlier reconciliation.
        throw failure
      }
      if (!OsConstants.S_ISDIR(stat.st_mode) || stat.st_uid != Process.myUid() ||
        stat.st_mode and 0x12 != 0 || directory.canonicalFile != directory) {
        throw IOException("Unsafe retained stage directory")
      }
    }
    val exists = try { Os.lstat(stage.path); true } catch (failure: ErrnoException) {
      if (failure.errno != OsConstants.ENOENT) throw failure
      false
    }
    if (exists) {
      requireOwnedFile(stage)
      if (inspectArchive(stage) != archive) throw IOException("Retained stage does not match the original MTZ")
      checkInterrupted()
      if (!stage.delete()) throw IOException("Could not remove the confirmed staging copy")
    }
    // Never recursively remove contents or change permissions/labels during reconciliation.
    if (!folder.delete()) throw IOException("Could not remove the staging directory")
    if (stageRootForPath == legacyStageRoot) { val _ = runCatching { legacyStageRoot.delete() } }
  }

  /**
   * Removes legacy KeiHome staging files/directories left under `/data/system/theme/` by earlier
   * releases so `miui.drm.ThemeReceiver` cannot flag them as illegal theme components and reset
   * the active theme. Any legacy import directory referenced by a still-pending journal is skipped.
   */
  fun cleanupLegacyThemeDirectoryArtifacts(
    importsDirectory: File = File("/data/system/keihome-icon-imports"),
  ): Int = asSystemWorker {
    val myUid = Process.myUid()
    cleanupLegacyThemeDirectoryArtifacts(
      themeDir = File("/data/system/theme"),
      legacyImportDir = legacyStageRoot,
      protectedStageDirs = collectPendingRetainedStageDirs(importsDirectory),
      isRegularFile = { file ->
        try { OsConstants.S_ISREG(Os.lstat(file.path).st_mode) } catch (_: ErrnoException) { false }
      },
      isOwnedDirectory = { dir ->
        try {
          val stat = Os.lstat(dir.path)
          OsConstants.S_ISDIR(stat.st_mode) && stat.st_uid == myUid && dir.canonicalFile == dir
        } catch (_: Exception) { false }
      },
      isOwnedRegularFile = { file ->
        try {
          val stat = Os.lstat(file.path)
          OsConstants.S_ISREG(stat.st_mode) && stat.st_uid == myUid && file.canonicalFile == file
        } catch (_: Exception) { false }
      },
    )
  }

  internal fun cleanupLegacyThemeDirectoryArtifacts(
    themeDir: File,
    legacyImportDir: File,
    protectedStageDirs: Set<File>,
    isRegularFile: (File) -> Boolean,
    isOwnedDirectory: (File) -> Boolean,
    isOwnedRegularFile: (File) -> Boolean,
  ): Int {
    var removed = 0
    if (themeDir.isDirectory) {
      for (file in themeDir.listFiles().orEmpty()) {
        if (ThemeAppearanceVariants.isLegacyThemeAppearanceFile(file.name) && isRegularFile(file)) {
          if (runCatching { file.delete() }.getOrDefault(false)) removed++
        }
      }
    }
    if (isOwnedDirectory(legacyImportDir)) {
      for (child in legacyImportDir.listFiles().orEmpty()) {
        if (!isUuidDirectoryName(child.name) || !isOwnedDirectory(child)) continue
        if (child in protectedStageDirs) continue
        for (staged in child.listFiles().orEmpty()) {
          if (isLegacyImportStageFileName(staged.name) && isOwnedRegularFile(staged)) {
            if (runCatching { staged.delete() }.getOrDefault(false)) removed++
          }
        }
        if (runCatching { child.delete() }.getOrDefault(false)) removed++
      }
      if (runCatching { legacyImportDir.delete() }.getOrDefault(false)) removed++
    }
    return removed
  }

  private fun collectPendingRetainedStageDirs(importsDirectory: File): Set<File> {
    if (!importsDirectory.isDirectory) return emptySet()
    val protectedDirs = HashSet<File>()
    for (file in importsDirectory.listFiles { _, name -> name.endsWith(".json") }.orEmpty()) {
      if (!isUuidDirectoryName(file.name.removeSuffix(".json"))) continue
      val stage = runCatching {
        val json = JSONObject(file.readText(Charsets.UTF_8))
        val stagePath = json.optString("stage").takeIf { it.isNotBlank() && it != "null" } ?: return@runCatching null
        val report = os.kei.hyper.home.status.NativeIconImportReport.decode(json.optString("report"))
        if (report == null || report.pending) File(stagePath).parentFile else null
      }.getOrNull()
      if (stage != null) protectedDirs += stage
    }
    return protectedDirs
  }

  private fun isUuidDirectoryName(name: String): Boolean =
    runCatching { UUID.fromString(name).toString() == name }.getOrDefault(false)

  private fun isLegacyImportStageFileName(name: String): Boolean =
    name == "icons.mtz" || name == "primary.icons" || name == "light.icons" || name == "dark.icons" ||
      (name.startsWith("keihome-converted-") && name.endsWith(".icons"))

  private fun readIdentityRow(context: Context): List<String?> {
    checkInterrupted()
    return context.contentResolver.query(Uri.parse(RUNTIME_URI), projection, null, null, null)?.use { cursor ->
      if (cursor.count != 1 || !cursor.moveToFirst()) throw IOException("Missing native icon identity")
      projection.map { cursor.getString(cursor.getColumnIndexOrThrow(it)).nonBlank() }
    } ?: throw IOException("Native icon identity provider unavailable")
  }

  private data class NativeIcon(val localId: String, val name: String?, val hash: String?, val parentHash: String?)
  private data class Archive(val archive: ConvertedIconArchive.Digests, val icons: ConvertedIconArchive.Digests) {
    val hash: String get() = archive.sha1
    val iconHash: String get() = icons.sha1
  }
  private data class StagedCopy(val file: File, val outer: ConvertedIconArchive.Digests)

  private fun localIcons(binder: IBinder): List<NativeIcon> {
    val reply = ThemePcBridge.pcRequest(binder, 5, "Icon") // Case-sensitive component stamp, not "icons" or "Compound".
    if (reply.opt("code") != "1") throw IOException("Native Icon inventory failed")
    val rows = reply.getJSONObject("value").getJSONArray("localResources")
    if (rows.length() > 700) throw ThemePcBridge.UnsupportedContract("Unexpected native Icon inventory contract")
    return List(rows.length()) { index ->
      val row = rows.getJSONObject(index)
      NativeIcon(row.string("localId") ?: throw IOException("Native Icon has no localId"),
        row.string("name"), row.string("hash"), row.string("parentHash"))
    }.also { rowsList ->
      if (rowsList.map { it.localId }.toSet().size != rowsList.size) throw IOException("Duplicate native Icon localId")
    }
  }

  private fun matches(icons: List<NativeIcon>, archive: Archive): List<NativeIcon> = icons.filter {
    it.hash.equals(archive.iconHash, ignoreCase = true) && it.parentHash.equals(archive.hash, ignoreCase = true)
  }

  private fun copyToStage(source: File): StagedCopy {
    if (!source.isAbsolute || source.canonicalFile != source.absoluteFile) throw InvalidArchive("Noncanonical handoff path")
    withOwnedFd(Os.open(source.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC, 0)) { fd ->
      FileInputStream(fd).use { input ->
        val stat = Os.fstat(fd)
        if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_uid != Process.myUid() ||
          stat.st_size !in 1..MAX_ARCHIVE_BYTES) throw InvalidArchive("Expected bounded system-owned handoff file")
        ensureStageRoot()
        val folder = File(stageRoot, UUID.randomUUID().toString())
        Os.mkdir(folder.path, 0x1c0) // 0700 until both the copy and its label are ready.
        val target = File(folder, "icons.mtz")
        val outerSha1 = MessageDigest.getInstance("SHA-1")
        val outerSha256 = MessageDigest.getInstance("SHA-256")
        try {
          restoreThemeLabel(folder)
          withOwnedFd(Os.open(target.path, OsConstants.O_WRONLY or OsConstants.O_CREAT or
            OsConstants.O_EXCL or OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC, 0x180)) { outFd ->
            FileOutputStream(outFd).use { output ->
              val buffer = ByteArray(64 * 1024)
              var copied = 0L
              while (true) {
                checkInterrupted()
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                copied += count
                if (copied > stat.st_size) throw InvalidArchive("Handoff file changed while staging")
                output.write(buffer, 0, count)
                outerSha1.update(buffer, 0, count)
                outerSha256.update(buffer, 0, count)
              }
              if (copied != stat.st_size) throw InvalidArchive("Incomplete handoff file")
              output.fd.sync()
            }
          }
          restoreThemeLabel(target)
          Os.chmod(target.path, 0x1a4) // 0644: Themes is a different UID; no world/group write.
          Os.chmod(folder.path, 0x1ed) // 0755
          return StagedCopy(
            target,
            ConvertedIconArchive.Digests(
              ConvertedIconArchive.hex(outerSha1.digest()),
              ConvertedIconArchive.hex(outerSha256.digest()),
            ),
          )
        } catch (e: Exception) {
          removeOwnStage(target)
          throw e
        }
      }
    }
  }

  // Android's FileInput/OutputStream(FileDescriptor) do not own/close their supplied descriptor.
  private inline fun <T> withOwnedFd(fd: FileDescriptor, action: (FileDescriptor) -> T): T =
    AutoCloseable { Os.close(fd) }.use { action(fd) }

  private fun ensureStageRoot() {
    try {
      Os.mkdir(stageRoot.path, 0x1ed)
    } catch (e: ErrnoException) {
      if (e.errno != OsConstants.EEXIST) throw e
    }
    val stat = Os.lstat(stageRoot.path)
    if (!OsConstants.S_ISDIR(stat.st_mode) || stat.st_uid != Process.myUid() ||
      stageRoot.canonicalFile != stageRoot) throw IOException("Unsafe native import staging directory")
    Os.chmod(stageRoot.path, 0x1ed)
    restoreThemeLabel(stageRoot)
  }

  private fun restoreThemeLabel(file: File) {
    val selinux = Class.forName("android.os.SELinux")
    if (selinux.getMethod("restorecon", String::class.java).invoke(null, file.path) != true ||
      selinux.getMethod("getFileContext", String::class.java).invoke(null, file.path) != THEME_CONTEXT) {
      throw IOException("Native staging path lacks theme_data_file:s0")
    }
  }

  /** Recheck the outer envelope only. Never unpack/re-encode the validated native icons/MAML module. */
  private fun inspectArchive(file: File, precomputedOuter: ConvertedIconArchive.Digests? = null): Archive {
    if (file.length() !in 1..MAX_ARCHIVE_BYTES) throw InvalidArchive("MTZ size limit")
    val outer = precomputedOuter ?: file.inputStream().use { digest(it, MAX_ARCHIVE_BYTES) }
    var iconsDigests: ConvertedIconArchive.Digests? = null
    try {
      ZipFile(file).use { zip ->
        if (zip.size() !in 2..1024) throw InvalidArchive("MTZ entry limit")
        val seen = HashSet<String>()
        var metadataBytes = 0L
        zip.entries().asSequence().forEach { entry ->
          checkInterrupted()
          val name = entry.name
          val allowed = name == "description.xml" || name == "icons" ||
            (name == "preview/" && entry.isDirectory) ||
            Regex("preview/[A-Za-z0-9_-][A-Za-z0-9_.-]*\\.(png|jpg|jpeg|webp)").matches(name)
          if (!allowed || !seen.add(name)) throw InvalidArchive("Unexpected or duplicate MTZ entry: $name")
          val limit = if (name == "icons") MAX_ARCHIVE_BYTES else MAX_METADATA_BYTES
          if (entry.size !in 0..limit || (!entry.isDirectory && entry.size == 0L)) throw InvalidArchive("Invalid MTZ entry size")
          if (name != "icons") {
            metadataBytes += entry.size
            if (metadataBytes > MAX_METADATA_BYTES) throw InvalidArchive("MTZ metadata size limit")
          }
          val crc = CRC32()
          val entryDigests = zip.getInputStream(entry).use { digest(it, entry.size, crc) }
          if (crc.value != entry.crc) throw InvalidArchive("MTZ entry CRC mismatch")
          if (name == "icons") iconsDigests = entryDigests
        }
        if ("description.xml" !in seen || iconsDigests == null) throw InvalidArchive("Missing icons-only MTZ envelope")
      }
    } catch (e: IOException) {
      throw InvalidArchive(e.message ?: "Unreadable MTZ")
    }
    return Archive(outer, checkNotNull(iconsDigests))
  }

  private fun digest(input: java.io.InputStream, limit: Long, crc: CRC32? = null): ConvertedIconArchive.Digests =
    ConvertedIconArchive.digest(
      input = input,
      limit = limit,
      crc = crc,
      onLimitExceeded = { InvalidArchive("MTZ expanded size limit") },
      onLengthMismatch = { InvalidArchive("MTZ entry length mismatch") },
    )

  private fun removeOwnStage(file: File) {
    // Only paths created by this invocation reach here; never recursively delete user/native data.
    val _ = runCatching { file.delete() }
    val _ = runCatching { file.parentFile?.delete() }
  }

  private fun checkInterrupted() {
    if (Thread.currentThread().isInterrupted) throw InterruptedException("Native icon request interrupted")
  }

  private inline fun <T> asSystemWorker(action: () -> T): T {
    if (Process.myUid() != 1000) throw ThemePcBridge.UnsupportedContract("Requires the existing system module")
    if (Looper.myLooper() == Looper.getMainLooper()) throw IllegalStateException("Requires a worker thread")
    checkInterrupted()
    val token = Binder.clearCallingIdentity()
    try { return action() } finally { Binder.restoreCallingIdentity(token) }
  }

  private fun String?.nonBlank(): String? = this?.takeIf { it.isNotBlank() }
  private fun JSONObject.string(key: String): String? = (opt(key) as? String).nonBlank()
  internal class InvalidArchive(message: String) : IOException(message)

  /** Avoid leaking R8-minified internal exception class names (e.g. `wp5: ...`) into user reports. */
  internal fun formatImportFailureMessage(failure: Exception): String {
    val label = when (failure) {
      is ThemePcBridge.UnsupportedContract -> "UnsupportedContract"
      is InvalidArchive -> "InvalidArchive"
      else -> {
        val name = failure.javaClass.name
        if (name.startsWith("java.") || name.startsWith("android.")) failure.javaClass.simpleName
        else "ImportError"
      }
    }
    val detail = failure.message?.replace('\n', ' ')?.replace('\r', ' ')?.trim().orEmpty()
    return (if (detail.isNotEmpty()) "$label: $detail" else label).take(512)
  }
}
