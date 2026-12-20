package os.kei.hyper.home.xposed

import android.content.Context
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.File

/**
 * Guarded Binder dispatcher exposed by [ThemeIconImportRuntime] over Themes' private `onBind`
 * action. Authenticates system UID (`1000`), enforces [ThemeIconImportGate] admission, decodes the
 * six `GRANT_DESCRIPTOR` extension opcodes, and forwards only opcodes `2` and `5` to the native
 * `IThemePCService` Binder.
 */
internal class ThemeBridgeDispatcher(
  private val gate: ThemeIconImportGate,
  private val isGrantsReady: () -> Boolean,
  private val registerConverted: (Context, path: String, localId: String, ConvertedIconArchive.Proof) -> Unit,
  private val registeredContent: (Context, localId: String, ConvertedIconArchive.Digests) -> File,
  private val authorizeAutoApply: (Context, token: String, localId: String) -> Boolean,
  private val appearance: (Context) -> ThemeAppearanceVariants,
  private val log: (priority: Int, message: String, failure: Throwable?) -> Unit,
  private val callingUid: () -> Int = { Binder.getCallingUid() },
  private val pruneSupersededIcons: (
    native: IBinder,
    context: Context,
    keepLocalIds: Set<String>,
    activeLocalId: String?,
    activeHash: String?,
  ) -> SupersededPruneResult = { _, _, _, _, _ -> SupersededPruneResult() },
  private val upscaleAiIconBatch: (
    context: Context,
    inputFd: ParcelFileDescriptor,
    outputFd: ParcelFileDescriptor,
    targetSizePx: Int,
  ) -> ThemeAiIconUpscaler.BatchResult = { _, input, output, _ ->
    runCatching { input.close() }
    runCatching { output.close() }
    ThemeAiIconUpscaler.BatchResult(false, 0, 0, "AI icon upscaler unavailable")
  },
  private val readAiIconExclusions: (Context) -> ThemeAiIconUpscaler.OemExclusions = {
    ThemeAiIconUpscaler.OemExclusions()
  },
) {
  private val activeLongTxThreads =
    java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Thread, Boolean>())

  fun interruptActiveLongTransactions() {
    for (thread in activeLongTxThreads) {
      thread.interrupt()
    }
  }

  private inline fun <T> runInterruptibleLongTx(block: () -> T): T {
    val thread = Thread.currentThread()
    activeLongTxThreads.add(thread)
    return try {
      block()
    } finally {
      activeLongTxThreads.remove(thread)
      Thread.interrupted()
    }
  }

  fun createBinder(native: IBinder, context: Context): IBinder = object : Binder() {
    init { attachInterface(null, ThemeIconImportRuntime.PC_DESCRIPTOR) }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
      dispatch(native, context, code, data, reply, flags)
  }

  internal fun dispatch(
    native: IBinder,
    context: Context,
    code: Int,
    data: Parcel,
    reply: Parcel?,
    flags: Int,
  ): Boolean {
    if (!gate.enter()) throw SecurityException("Themes import bridge retired")
    try {
      // onBind runs on the service main thread and cannot authenticate its client. Enforce
      // ownership at every transaction, including descriptor queries, before exposing data.
      if (callingUid() != SYSTEM_UID) throw SecurityException("Themes import bridge requires system UID")
      return when (code) {
        IBinder.INTERFACE_TRANSACTION -> {
          requireNotNull(reply).writeString(ThemeIconImportRuntime.PC_DESCRIPTOR)
          true
        }
        ThemeIconImportRuntime.REGISTER_CONVERTED -> handleRegisterConverted(context, data, reply, flags)
        ThemeIconImportRuntime.AUTHORIZE_AUTO_APPLY -> handleAuthorizeAutoApply(context, data, reply, flags)
        ThemeIconImportRuntime.REGISTER_APPEARANCE_VARIANTS ->
          handleRegisterAppearanceVariants(context, data, reply, flags)
        ThemeIconImportRuntime.UNREGISTER_APPEARANCE_VARIANTS ->
          handleUnregisterAppearanceVariants(context, data, reply, flags)
        ThemeIconImportRuntime.SYNC_APPEARANCE_VARIANT ->
          handleSyncAppearanceVariant(context, data, reply, flags)
        ThemeIconImportRuntime.OPEN_APPEARANCE_PRIMARY ->
          handleOpenAppearancePrimary(context, data, reply, flags)
        ThemeIconImportRuntime.PRUNE_SUPERSEDED_ICONS ->
          handlePruneSupersededIcons(native, context, data, reply, flags)
        ThemeIconImportRuntime.UPSCALE_AI_ICON_BATCH ->
          handleUpscaleAiIconBatch(context, data, reply, flags)
        ThemeIconImportRuntime.READ_AI_ICON_EXCLUSIONS ->
          handleReadAiIconExclusions(context, data, reply, flags)
        2, 5 -> native.transact(code, data, reply, flags)
        else -> throw SecurityException("Unsupported Themes import bridge transaction")
      }
    } finally {
      gate.leave()
    }
  }

  private fun handleRegisterConverted(context: Context, data: Parcel, reply: Parcel?, flags: Int): Boolean {
    val out = requireSyncGrant(flags, data, reply, "Converted registration requires a synchronous reply")
    val origin = readBoundedString(data)
    val path = readBoundedString(data)
    val localId = readBoundedString(data)
    val proof = ConvertedIconArchive.Proof(
      origin,
      ConvertedIconArchive.Digests(readBoundedString(data), readBoundedString(data)),
      ConvertedIconArchive.Digests(readBoundedString(data), readBoundedString(data)),
    )
    require(data.dataAvail() == 0)
    try {
      check(isGrantsReady()) { "Converted approval hooks unavailable" }
      registerConverted(context, path, localId, proof)
      out.writeNoException()
      out.writeInt(1)
    } catch (failure: Exception) {
      if (failure is InterruptedException) Thread.currentThread().interrupt()
      out.writeNoException()
      out.writeInt(0)
      out.writeString(formatFailure(failure))
    }
    return true
  }

  private fun handleAuthorizeAutoApply(context: Context, data: Parcel, reply: Parcel?, flags: Int): Boolean {
    val out = requireSyncGrant(flags, data, reply)
    val token = requireNotNull(data.readString())
    val local = requireNotNull(data.readString())
    require(data.dataAvail() == 0)
    val accepted = authorizeAutoApply(context, token, local)
    out.writeNoException()
    out.writeInt(if (accepted) 1 else 0)
    return true
  }

  private fun handleRegisterAppearanceVariants(context: Context, data: Parcel, reply: Parcel?, flags: Int): Boolean {
    val out = requireSyncGrant(flags, data, reply)
    val localId = readBoundedString(data)
    val primary = ConvertedIconArchive.Digests(readBoundedString(data), readBoundedString(data))
    val lightPath = readBoundedString(data)
    val light = ConvertedIconArchive.Digests(readBoundedString(data), readBoundedString(data))
    val darkPath = readBoundedString(data)
    val dark = ConvertedIconArchive.Digests(readBoundedString(data), readBoundedString(data))
    val paletteFlattened = data.readInt() == 1
    require(data.dataAvail() == 0)
    try {
      check(isGrantsReady()) { "Converted approval hooks unavailable" }
      val content = registeredContent(context, localId, primary)
      appearance(context).register(
        localId, primary, content, File(lightPath), light, File(darkPath), dark, paletteFlattened,
      )
      log(Log.INFO, "Registered fixed-appearance icons for $localId", null)
      out.writeNoException()
      out.writeInt(1)
    } catch (failure: Exception) {
      if (failure is InterruptedException) Thread.currentThread().interrupt()
      out.writeNoException()
      out.writeInt(0)
      out.writeString(formatFailure(failure))
    }
    return true
  }

  private fun handleUnregisterAppearanceVariants(context: Context, data: Parcel, reply: Parcel?, flags: Int): Boolean {
    val out = requireSyncGrant(flags, data, reply)
    val primary = ConvertedIconArchive.Digests(readBoundedString(data), readBoundedString(data))
    require(data.dataAvail() == 0)
    val status = try {
      check(isGrantsReady()) { "Converted approval hooks unavailable" }
      appearance(context).unregister(primary).status
    } catch (failure: Exception) {
      if (failure is InterruptedException) Thread.currentThread().interrupt()
      log(Log.WARN, "Fixed-appearance icon removal failed", failure)
      "failed ${failure.javaClass.simpleName}"
    }
    out.writeNoException()
    out.writeString(status)
    return true
  }

  private fun handleSyncAppearanceVariant(context: Context, data: Parcel, reply: Parcel?, flags: Int): Boolean {
    val out = requireSyncGrant(flags, data, reply)
    val night = data.readInt() == 1
    val palette = data.readInt() == 1
    require(data.dataAvail() == 0)
    val result = try {
      appearance(context).sync(night, palette)
    } catch (failure: Exception) {
      if (failure is InterruptedException) Thread.currentThread().interrupt()
      log(Log.WARN, "Fixed-appearance icon swap failed", failure)
      ThemeAppearanceVariants.SyncResult("failed ${failure.javaClass.simpleName}", null)
    }
    out.writeNoException()
    out.writeString(result.status)
    val prepared = result.prepared
    out.writeInt(if (prepared == null) 0 else 1)
    if (prepared != null) {
      out.writeInt(if (prepared.activeNight) 1 else 0)
      out.writeLongArray(prepared.activeKey.toLongArray())
      out.writeString(prepared.stagedPath)
      out.writeInt(if (prepared.stagedNight) 1 else 0)
      out.writeLongArray(prepared.stagedKey.toLongArray())
    }
    return true
  }

  private fun handleOpenAppearancePrimary(context: Context, data: Parcel, reply: Parcel?, flags: Int): Boolean {
    val out = requireSyncGrant(flags, data, reply)
    val mode = data.readInt()
    val exportPreview = mode == 1
    val queryStatus = mode == 2
    val expectedSha256 = if (exportPreview) requireNotNull(data.readString()) else null
    val selectionNames = if (exportPreview) {
      val count = data.readInt()
      require(count in 1..16_384)
      HashSet<String>(count).apply {
        repeat(count) { add(requireNotNull(data.readString())) }
      }
    } else null
    require(data.dataAvail() == 0)
    if (queryStatus) {
      val status = try {
        appearance(context).activeAppearanceStatus()
      } catch (failure: Exception) {
        if (failure is InterruptedException) Thread.currentThread().interrupt()
        log(Log.WARN, "Active appearance status unavailable", failure)
        null
      }
      out.writeNoException()
      if (status == null) {
        out.writeInt(0)
      } else {
        out.writeInt(2)
        out.writeString(status.mode.name)
        out.writeString(status.primarySha256)
        out.writeInt(status.primaryNightCount)
        out.writeLong(status.appliedAtMillis)
      }
      return true
    }
    val result = try {
      if (!exportPreview) appearance(context).activePrimarySha256()
      else appearance(context).exportActivePrimaryPreview(
        requireNotNull(expectedSha256),
        requireNotNull(selectionNames),
      )
    } catch (failure: Exception) {
      if (failure is InterruptedException) Thread.currentThread().interrupt()
      log(Log.WARN, "Primary appearance preview unavailable", failure)
      null
    }
    out.writeNoException()
    if (result == null) {
      out.writeInt(0)
    } else {
      out.writeInt(1)
      out.writeString(result)
    }
    return true
  }

  private fun handlePruneSupersededIcons(
    native: IBinder,
    context: Context,
    data: Parcel,
    reply: Parcel?,
    flags: Int,
  ): Boolean {
    val out = requireSyncGrant(flags, data, reply)
    val keepCount = data.readInt()
    require(keepCount in 0..64)
    val keepLocalIds = LinkedHashSet<String>(keepCount)
    repeat(keepCount) {
      val id = requireNotNull(data.readString())
      require(id.length in 1..128)
      keepLocalIds += id
    }
    val activeLocalId = requireNotNull(data.readString()).also { require(it.length <= 128) }.takeIf { it.isNotEmpty() }
    val activeHash = requireNotNull(data.readString()).also { require(it.length <= 128) }.takeIf { it.isNotEmpty() }
    require(data.dataAvail() == 0)
    try {
      check(isGrantsReady()) { "Converted approval hooks unavailable" }
      val result = runInterruptibleLongTx {
        pruneSupersededIcons(native, context, keepLocalIds, activeLocalId, activeHash)
      }
      out.writeNoException()
      out.writeInt(1)
      out.writeInt(result.deletedLocalIds.size)
      for (id in result.deletedLocalIds) out.writeString(id)
      out.writeInt(result.prunedGrants)
      out.writeInt(result.prunedVariants)
      out.writeInt(result.remainingExistingLocalIds.size)
      for (id in result.remainingExistingLocalIds) out.writeString(id)
    } catch (failure: Exception) {
      if (failure is InterruptedException) Thread.currentThread().interrupt()
      log(Log.WARN, "Superseded Themes icon cleanup failed", failure)
      out.writeNoException()
      out.writeInt(0)
      out.writeString(formatFailure(failure))
    }
    return true
  }

  private fun handleUpscaleAiIconBatch(
    context: Context,
    data: Parcel,
    reply: Parcel?,
    flags: Int,
  ): Boolean {
    val out = requireSyncGrant(flags, data, reply, "AI icon upscale requires a synchronous reply")
    val inputFd = requireNotNull(
      data.readParcelable(ParcelFileDescriptor::class.java.classLoader, ParcelFileDescriptor::class.java),
    ) { "Missing input descriptor" }
    val outputFd = try {
      requireNotNull(
        data.readParcelable(ParcelFileDescriptor::class.java.classLoader, ParcelFileDescriptor::class.java),
      ) { "Missing output descriptor" }
    } catch (failure: Throwable) {
      try { inputFd.close() } catch (_: Throwable) {}
      throw failure
    }
    val targetSizePx = data.readInt()
    require(data.dataAvail() == 0)
    val result = try {
      runInterruptibleLongTx {
        upscaleAiIconBatch(context, inputFd, outputFd, targetSizePx)
      }
    } finally {
      try { inputFd.close() } catch (_: Throwable) {}
      try { outputFd.close() } catch (_: Throwable) {}
    }
    out.writeNoException()
    out.writeInt(if (result.ok) 1 else 0)
    out.writeInt(result.succeeded)
    out.writeInt(result.failed)
    if (!result.ok) {
      out.writeString(result.error?.take(240) ?: "AI icon upscale failed")
    }
    return true
  }

  private fun handleReadAiIconExclusions(
    context: Context,
    data: Parcel,
    reply: Parcel?,
    flags: Int,
  ): Boolean {
    val out = requireSyncGrant(flags, data, reply, "AI icon exclusions require a synchronous reply")
    require(data.dataAvail() == 0)
    val exclusions = runCatching { readAiIconExclusions(context) }
      .getOrDefault(ThemeAiIconUpscaler.OemExclusions())
    out.writeNoException()
    out.writeInt(1)
    out.writeStringList(exclusions.cloudBlacklist)
    out.writeStringList(exclusions.secretBlacklist)
    return true
  }

  private fun requireSyncGrant(
    flags: Int,
    data: Parcel,
    reply: Parcel?,
    message: String = "Synchronous reply required",
  ): Parcel {
    require(flags and IBinder.FLAG_ONEWAY == 0 && reply != null) { message }
    data.enforceInterface(ThemeIconImportRuntime.GRANT_DESCRIPTOR)
    return reply
  }

  private fun readBoundedString(data: Parcel): String =
    requireNotNull(data.readString()).also { require(it.length in 1..4096) }

  internal companion object {
    const val SYSTEM_UID = 1000

    /**
     * Fail-closed diagnostic Binder returned when Themes-side contract resolution or native PC
     * Binder discovery fails. Exposes only [ThemeIconImportRuntime.READ_DIAGNOSTIC] to [SYSTEM_UID];
     * rejects every import, inventory, and grant opcode.
     */
    fun createDiagnosticBinder(
      gate: ThemeIconImportGate,
      reason: String,
      callingUid: () -> Int = { Binder.getCallingUid() },
    ): IBinder = object : Binder() {
      init { attachInterface(null, ThemeIconImportRuntime.DIAGNOSTIC_DESCRIPTOR) }

      override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
        dispatchDiagnostic(gate, reason, code, data, reply, flags, callingUid)
    }

    internal fun dispatchDiagnostic(
      gate: ThemeIconImportGate,
      reason: String,
      code: Int,
      data: Parcel,
      reply: Parcel?,
      flags: Int,
      callingUid: () -> Int = { Binder.getCallingUid() },
    ): Boolean {
      if (!gate.enter()) throw SecurityException("Themes import bridge retired")
      try {
        if (callingUid() != SYSTEM_UID) throw SecurityException("Themes import bridge requires system UID")
        return when (code) {
          IBinder.INTERFACE_TRANSACTION -> {
            requireNotNull(reply).writeString(ThemeIconImportRuntime.DIAGNOSTIC_DESCRIPTOR)
            true
          }
          ThemeIconImportRuntime.READ_DIAGNOSTIC -> {
            require(flags and IBinder.FLAG_ONEWAY == 0 && reply != null) {
              "Diagnostic status requires a synchronous reply"
            }
            data.enforceInterface(ThemeIconImportRuntime.DIAGNOSTIC_DESCRIPTOR)
            require(data.dataAvail() == 0)
            reply.writeNoException()
            reply.writeString(reason.take(320))
            true
          }
          else -> throw SecurityException("Themes import bridge unavailable")
        }
      } finally {
        gate.leave()
      }
    }

    internal fun formatFailure(failure: Throwable, fallbackLabel: String = "ThemesBridgeError"): String {
      val name = failure.javaClass.name
      val label = if (name.startsWith("java.") || name.startsWith("android.")) {
        failure.javaClass.simpleName
      } else {
        fallbackLabel
      }
      val detail = failure.message?.replace('\n', ' ')?.replace('\r', ' ')?.trim().orEmpty()
      return (if (detail.isNotEmpty()) "$label: $detail" else label).take(240)
    }
  }
}
