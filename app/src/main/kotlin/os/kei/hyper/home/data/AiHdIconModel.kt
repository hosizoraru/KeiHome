package os.kei.hyper.home.data

import java.io.File
import java.io.RandomAccessFile
import org.json.JSONArray
import org.json.JSONObject

internal data class TaiyiIconIsrAsset(
  val rootPath: String,
  val configFile: String,
  val configName: String,
  val parentRuntime: String?,
  val parentConfigPresent: Boolean,
  val pluginId: String,
  val pluginVersion: Int,
  val pluginFile: String,
  val modelId: String,
  val modelVersion: Int,
  val modelFile: String,
  val modelBytes: Long,
) {
  fun toJson(): JSONObject = JSONObject().apply {
    put("rootPath", rootPath)
    put("configFile", configFile)
    put("configName", configName)
    put("parentRuntime", parentRuntime ?: JSONObject.NULL)
    put("parentConfigPresent", parentConfigPresent)
    put("pluginId", pluginId)
    put("pluginVersion", pluginVersion)
    put("pluginFile", pluginFile)
    put("modelId", modelId)
    put("modelVersion", modelVersion)
    put("modelFile", modelFile)
    put("modelBytes", modelBytes)
  }

  companion object {
    fun fromJson(json: JSONObject?): TaiyiIconIsrAsset? {
      if (json == null) return null
      val configName = json.optString("configName").takeIf { it.isNotEmpty() } ?: return null
      val pluginId = json.optString("pluginId").takeIf { it.isNotEmpty() } ?: return null
      val modelId = json.optString("modelId").takeIf { it.isNotEmpty() } ?: return null
      return TaiyiIconIsrAsset(
        rootPath = json.optString("rootPath"),
        configFile = json.optString("configFile"),
        configName = configName,
        parentRuntime = json.optString("parentRuntime").takeIf { it.isNotEmpty() && it != "null" },
        parentConfigPresent = json.optBoolean("parentConfigPresent", true),
        pluginId = pluginId,
        pluginVersion = json.optInt("pluginVersion", 1),
        pluginFile = json.optString("pluginFile"),
        modelId = modelId,
        modelVersion = json.optInt("modelVersion", 1),
        modelFile = json.optString("modelFile"),
        modelBytes = json.optLong("modelBytes", 0L),
      )
    }
  }
}

internal data class LegacyVendorFallbackAsset(
  val libPath: String,
  val modelPath: String,
  val modelBytes: Long,
) {
  fun toJson(): JSONObject = JSONObject().apply {
    put("libPath", libPath)
    put("modelPath", modelPath)
    put("modelBytes", modelBytes)
  }

  companion object {
    fun fromJson(json: JSONObject?): LegacyVendorFallbackAsset? {
      if (json == null) return null
      val libPath = json.optString("libPath").takeIf { it.isNotEmpty() } ?: return null
      val modelPath = json.optString("modelPath").takeIf { it.isNotEmpty() } ?: return null
      return LegacyVendorFallbackAsset(
        libPath = libPath,
        modelPath = modelPath,
        modelBytes = json.optLong("modelBytes", 0L),
      )
    }
  }
}

internal data class AiHdIconSystemEntry(
  val packageName: String,
  val sizeBytes: Long,
  val lastModifiedMs: Long,
  val widthPx: Int = 0,
  val heightPx: Int = 0,
) {
  fun toJson(): JSONObject = JSONObject().apply {
    put("packageName", packageName)
    put("sizeBytes", sizeBytes)
    put("lastModifiedMs", lastModifiedMs)
    put("widthPx", widthPx)
    put("heightPx", heightPx)
  }

  companion object {
    fun fromJson(json: JSONObject?): AiHdIconSystemEntry? {
      if (json == null) return null
      val pkg = json.optString("packageName").takeIf { it.isNotEmpty() } ?: return null
      return AiHdIconSystemEntry(
        packageName = pkg,
        sizeBytes = json.optLong("sizeBytes", 0L).coerceAtLeast(0L),
        lastModifiedMs = json.optLong("lastModifiedMs", 0L).coerceAtLeast(0L),
        widthPx = json.optInt("widthPx", 0).coerceAtLeast(0),
        heightPx = json.optInt("heightPx", 0).coerceAtLeast(0),
      )
    }
  }
}

internal enum class AiHdIconSupportState {
  NATIVE_ENABLED,
  UNLOCKED_BY_KEIHOME,
  UNLOCKABLE,
  BLOCKED_BY_STATUS_FLAG,
  UNSUPPORTED_MISSING_ASSETS,
  UNSUPPORTED_MISSING_FRAMEWORK,
}

internal data class AiHdIconEnvironmentSnapshot(
  val nativeFeatureSupported: Boolean = false,
  val unlockRequested: Boolean = false,
  val effectiveSupported: Boolean = false,
  val statusPropRaw: Int = 0,
  val frameworkAvailable: Boolean = false,
  val serviceAvailable: Boolean = false,
  val taiyiAsset: TaiyiIconIsrAsset? = null,
  val legacyFallback: LegacyVendorFallbackAsset? = null,
  val generatedEntries: List<AiHdIconSystemEntry> = emptyList(),
  val cloudBlacklist: List<String> = emptyList(),
  val secretBlacklist: List<String> = emptyList(),
  val exclusionsProbed: Boolean = false,
  val probedAtMs: Long = 0L,
) {
  val cloudDisabled: Boolean get() = (statusPropRaw and STATUS_CLOUD_DISABLED_BIT) != 0
  val secretDisabled: Boolean get() = (statusPropRaw and STATUS_SECRET_DISABLED_BIT) != 0
  val hasRuntimeAssets: Boolean get() = taiyiAsset != null || legacyFallback != null
  val canUnlock: Boolean
    get() = !nativeFeatureSupported && hasRuntimeAssets && frameworkAvailable && serviceAvailable
  val isGenerationReady: Boolean
    get() = supportState == AiHdIconSupportState.NATIVE_ENABLED ||
      supportState == AiHdIconSupportState.UNLOCKED_BY_KEIHOME
  val totalGeneratedBytes: Long get() = generatedEntries.sumOf { it.sizeBytes }

  val supportState: AiHdIconSupportState
    get() = when {
      !frameworkAvailable || !serviceAvailable -> AiHdIconSupportState.UNSUPPORTED_MISSING_FRAMEWORK
      !hasRuntimeAssets -> AiHdIconSupportState.UNSUPPORTED_MISSING_ASSETS
      (nativeFeatureSupported || effectiveSupported || unlockRequested) && (cloudDisabled || secretDisabled) ->
        AiHdIconSupportState.BLOCKED_BY_STATUS_FLAG
      nativeFeatureSupported -> AiHdIconSupportState.NATIVE_ENABLED
      effectiveSupported || unlockRequested -> AiHdIconSupportState.UNLOCKED_BY_KEIHOME
      else -> AiHdIconSupportState.UNLOCKABLE
    }

  fun encode(): String = JSONObject().apply {
    put("nativeFeatureSupported", nativeFeatureSupported)
    put("unlockRequested", unlockRequested)
    put("effectiveSupported", effectiveSupported)
    put("statusPropRaw", statusPropRaw)
    put("frameworkAvailable", frameworkAvailable)
    put("serviceAvailable", serviceAvailable)
    put("taiyiAsset", taiyiAsset?.toJson() ?: JSONObject.NULL)
    put("legacyFallback", legacyFallback?.toJson() ?: JSONObject.NULL)
    put("generatedEntries", JSONArray().apply { generatedEntries.forEach { put(it.toJson()) } })
    put("cloudBlacklist", JSONArray().apply { cloudBlacklist.forEach { put(it) } })
    put("secretBlacklist", JSONArray().apply { secretBlacklist.forEach { put(it) } })
    put("exclusionsProbed", exclusionsProbed)
    put("probedAtMs", probedAtMs)
  }.toString()

  companion object {
    const val FEATURE_NAME = "support_ai_hd_icon"
    const val STATUS_PROP = "persist.sys.theme.ai_hd_icon.status"
    const val STATUS_CLOUD_DISABLED_BIT = 0x2
    const val STATUS_SECRET_DISABLED_BIT = 0x4
    const val AI_ICON_DIR = "/data/system/theme/ai_icon"
    const val AI_ICON_TARGET_SIZE_PX = 268
    const val PACK_LOW_RES_MAX_PX = 192
    const val MAX_EXCLUSION_PACKAGES = 2048
    const val LEGACY_VENDOR_LIB = "/vendor/lib64/libAIHDIcon.so"
    const val LEGACY_VENDOR_MODEL = "/vendor/data/model/realesr_8850_fp16_qnn2.33.0.minn"
    val DEFAULT_TAIYI_ROOTS = listOf(
      "/mi_ext/product/ai/taiyi",
      "/product/ai/taiyi",
      "/data/user_de/0/com.xiaomi.aiservice/taiyi",
    )

    fun decode(raw: String?): AiHdIconEnvironmentSnapshot? {
      if (raw.isNullOrBlank()) return null
      return runCatching {
        val json = JSONObject(raw)
        val entriesJson = json.optJSONArray("generatedEntries")
        val entries = buildList {
          if (entriesJson != null) {
            for (index in 0 until entriesJson.length()) {
              AiHdIconSystemEntry.fromJson(entriesJson.optJSONObject(index))?.let(::add)
            }
          }
        }
        fun decodePackageList(key: String): List<String> {
          val arr = json.optJSONArray(key) ?: return emptyList()
          return buildList {
            for (index in 0 until minOf(arr.length(), MAX_EXCLUSION_PACKAGES)) {
              val pkg = arr.optString(index)
              if (NavigationBackdropPreferences.validPackage(pkg)) add(pkg)
            }
          }.distinct().sorted()
        }
        AiHdIconEnvironmentSnapshot(
          nativeFeatureSupported = json.optBoolean("nativeFeatureSupported", false),
          unlockRequested = json.optBoolean("unlockRequested", false),
          effectiveSupported = json.optBoolean("effectiveSupported", false),
          statusPropRaw = json.optInt("statusPropRaw", 0),
          frameworkAvailable = json.optBoolean("frameworkAvailable", false),
          serviceAvailable = json.optBoolean("serviceAvailable", false),
          taiyiAsset = TaiyiIconIsrAsset.fromJson(json.optJSONObject("taiyiAsset")),
          legacyFallback = LegacyVendorFallbackAsset.fromJson(json.optJSONObject("legacyFallback")),
          generatedEntries = entries,
          cloudBlacklist = decodePackageList("cloudBlacklist"),
          secretBlacklist = decodePackageList("secretBlacklist"),
          exclusionsProbed = json.optBoolean("exclusionsProbed", false),
          probedAtMs = json.optLong("probedAtMs", 0L),
        )
      }.getOrNull()
    }
  }
}

internal data class AiHdIconAssetProbeResult(
  val taiyiAsset: TaiyiIconIsrAsset?,
  val legacyFallback: LegacyVendorFallbackAsset?,
) {
  val hasAnyRuntimeAsset: Boolean get() = taiyiAsset != null || legacyFallback != null
}

/**
 * Fail-closed probe for on-device HyperOS AI HD Icon (Taiyi `icon_isr` plugin + SoC QNN model or
 * legacy `/vendor` `libAIHDIcon.so` + `.minn` model) and `/data/system/theme/ai_icon` entries.
 */
internal object AiHdIconAssetProbe {
  fun probeAssets(
    taiyiRoots: List<File> = AiHdIconEnvironmentSnapshot.DEFAULT_TAIYI_ROOTS.map(::File),
    vendorLib: File = File(AiHdIconEnvironmentSnapshot.LEGACY_VENDOR_LIB),
    vendorModel: File = File(AiHdIconEnvironmentSnapshot.LEGACY_VENDOR_MODEL),
  ): AiHdIconAssetProbeResult {
    val taiyi = probeTaiyiRoots(taiyiRoots)
    val legacy = probeLegacyVendorFallback(vendorLib, vendorModel)
    return AiHdIconAssetProbeResult(taiyiAsset = taiyi, legacyFallback = legacy)
  }

  private fun probeTaiyiRoots(roots: List<File>): TaiyiIconIsrAsset? {
    for (root in roots) {
      val configDir = File(root, "config")
      val configs = configDir.listFiles { file ->
        file.isFile && file.name.endsWith(".json", ignoreCase = true)
      }?.sortedBy { it.name } ?: continue
      for (configFile in configs) {
        val asset = parseIconIsrConfig(root, configFile, roots)
        if (asset != null) return asset
      }
    }
    return null
  }

  private fun parseIconIsrConfig(
    configRoot: File,
    configFile: File,
    allRoots: List<File>,
  ): TaiyiIconIsrAsset? {
    val text = runCatching {
      if (configFile.length() !in 2L..65_536L) return null
      configFile.readText(Charsets.UTF_8)
    }.getOrNull() ?: return null
    val json = runCatching { JSONObject(text) }.getOrNull() ?: return null
    if (json.optString("api") != "icon_isr") return null
    if (json.optBoolean("disabled", false)) return null

    val configName = json.optString("name").trim().ifEmpty { configFile.nameWithoutExtension }
    val parent = json.optString("parent").trim().takeIf { it.isNotEmpty() }
    val parentPresent = if (parent == null) {
      true
    } else {
      findActiveConfig(allRoots, parent)
    }
    if (!parentPresent) return null

    val pluginJson = json.optJSONObject("plugin") ?: return null
    val pluginId = pluginJson.optString("id").trim()
    val pluginVersion = pluginJson.optInt("version", -1)
    if (pluginId.isEmpty() || pluginVersion < 0) return null
    val pluginFile = findVersionedPayload(
      roots = prioritizeRoot(configRoot, allRoots),
      subdir = "plugin",
      id = pluginId,
      version = pluginVersion,
      validExtensions = listOf(".taiyi", ".apk"),
    ) ?: return null

    val modelsJson = json.optJSONArray("models") ?: return null
    if (modelsJson.length() == 0) return null
    var primaryModelId = ""
    var primaryModelVersion = 0
    var primaryModelFile: File? = null
    for (index in 0 until modelsJson.length()) {
      val item = modelsJson.optJSONObject(index) ?: continue
      val required = item.optBoolean("required", true)
      val id = item.optString("id").trim()
      val version = item.optInt("version", -1)
      if (id.isEmpty() || version < 0) {
        if (required) return null else continue
      }
      val payload = findVersionedPayload(
        roots = prioritizeRoot(configRoot, allRoots),
        subdir = "model",
        id = id,
        version = version,
        validExtensions = listOf(".taiyi.model", ".minn", ".dlc", ".bin", ".model"),
      )
      if (payload == null) {
        if (required) return null else continue
      }
      if (primaryModelFile == null) {
        primaryModelId = id
        primaryModelVersion = version
        primaryModelFile = payload
      }
    }
    val resolvedModel = primaryModelFile ?: return null
    return TaiyiIconIsrAsset(
      rootPath = configRoot.absolutePath,
      configFile = configFile.absolutePath,
      configName = configName,
      parentRuntime = parent,
      parentConfigPresent = true,
      pluginId = pluginId,
      pluginVersion = pluginVersion,
      pluginFile = pluginFile.absolutePath,
      modelId = primaryModelId,
      modelVersion = primaryModelVersion,
      modelFile = resolvedModel.absolutePath,
      modelBytes = resolvedModel.length(),
    )
  }

  private fun prioritizeRoot(primary: File, all: List<File>): List<File> =
    listOf(primary) + all.filterNot { it.absolutePath == primary.absolutePath }

  private fun findActiveConfig(roots: List<File>, name: String): Boolean {
    for (root in roots) {
      val file = File(File(root, "config"), "$name.json")
      if (!file.isFile || file.length() !in 2L..65_536L) continue
      val json = runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrNull() ?: continue
      if (!json.optBoolean("disabled", false)) return true
    }
    return false
  }

  private fun findVersionedPayload(
    roots: List<File>,
    subdir: String,
    id: String,
    version: Int,
    validExtensions: List<String>,
  ): File? {
    for (root in roots) {
      val versionDir = File(File(File(root, subdir), id), version.toString())
      val candidates = versionDir.listFiles { file ->
        file.isFile && file.length() > 0L && validExtensions.any { ext ->
          file.name.endsWith(ext, ignoreCase = true)
        }
      }?.sortedBy { it.name } ?: continue
      if (candidates.isNotEmpty()) return candidates.first()
    }
    return null
  }

  private fun probeLegacyVendorFallback(lib: File, model: File): LegacyVendorFallbackAsset? {
    if (!lib.isFile || lib.length() <= 0L) return null
    if (!model.isFile || model.length() <= 0L) return null
    return LegacyVendorFallbackAsset(
      libPath = lib.absolutePath,
      modelPath = model.absolutePath,
      modelBytes = model.length(),
    )
  }

  fun listGeneratedIcons(dir: File = File(AiHdIconEnvironmentSnapshot.AI_ICON_DIR)): List<AiHdIconSystemEntry> {
    val files = dir.listFiles { file ->
      file.isFile && file.name.endsWith(".png", ignoreCase = true) && file.length() > 0L
    } ?: return emptyList()
    return files.mapNotNull { file ->
      val pkg = file.name.removeSuffix(".png")
      if (!NavigationBackdropPreferences.validPackage(pkg)) return@mapNotNull null
      val dims = readPngDimensions(file)
      AiHdIconSystemEntry(
        packageName = pkg,
        sizeBytes = file.length(),
        lastModifiedMs = file.lastModified().coerceAtLeast(0L),
        widthPx = dims?.first ?: 0,
        heightPx = dims?.second ?: 0,
      )
    }.sortedByDescending { it.lastModifiedMs }
  }

  /** Reads width/height from a PNG IHDR chunk in 24 bytes without decoding pixels. */
  internal fun readPngDimensions(file: File): Pair<Int, Int>? = runCatching {
    if (file.length() < 24L) return@runCatching null
    val header = ByteArray(24)
    RandomAccessFile(file, "r").use { raf ->
      if (raf.read(header) != 24) return@runCatching null
    }
    if (header[0] != 0x89.toByte() || header[1] != 0x50.toByte() ||
      header[2] != 0x4E.toByte() || header[3] != 0x47.toByte() ||
      header[12] != 'I'.code.toByte() || header[13] != 'H'.code.toByte() ||
      header[14] != 'D'.code.toByte() || header[15] != 'R'.code.toByte()
    ) {
      return@runCatching null
    }
    val w = ((header[16].toInt() and 0xFF) shl 24) or
      ((header[17].toInt() and 0xFF) shl 16) or
      ((header[18].toInt() and 0xFF) shl 8) or
      (header[19].toInt() and 0xFF)
    val h = ((header[20].toInt() and 0xFF) shl 24) or
      ((header[21].toInt() and 0xFF) shl 16) or
      ((header[22].toInt() and 0xFF) shl 8) or
      (header[23].toInt() and 0xFF)
    if (w in 1..4096 && h in 1..4096) w to h else null
  }.getOrNull()
}

internal enum class AiHdIconExcludeReason {
  BLACKLIST,
  CLOUD_BLACKLIST,
  SECRET_BLACKLIST,
  DEVELOPER_OPT_OUT,
  MULTIPLE_ALIASES,
  OEM_SKIPPED,
}

/**
 * Mirrors HyperOS `IconCustomizer.isNeedSuperResolution` + `MiuiAiHdIconManager.d2ok` rules so the
 * KeiHome UI can classify installed user apps into generated / eligible / already-HD / excluded.
 */
internal object AiHdIconOemRules {
  const val META_ALLOW_SYSTEM_HD_ICON = "com.xiaomi.ALLOW_SYSTEM_HD_ICON"
  const val HD_THRESHOLD_DP = 128f
  const val FLAG_SYSTEM = 0x1
  const val FLAG_UPDATED_SYSTEM_APP = 0x80

  internal data class EligibilityAssessment(
    val eligible: Boolean,
    val alreadyHd: Boolean = false,
    val excludeReason: AiHdIconExcludeReason? = null,
  )

  /** Exact hardcoded package blacklist from `MiuiAiHdIconManager.<clinit>()`. */
  val HARDCODED_BLACKLIST: Set<String> = setOf(
    "com.android.calendar",
    "com.android.dazhihui",
    "com.android.deskclock",
    "com.android.email",
    "com.android.providers.downloads.ui",
    "com.android.soundrecorder",
    "com.cib.cibmb",
    "com.duokan.phone.remotecontroller",
    "com.duokan.reader",
    "com.hanweb.android.zhejiang.activity",
    "com.huaxiaozhu.rider",
    "com.kingosoft.activity_kb_common",
    "com.mi.health",
    "com.mipay.wallet",
    "com.miui.calculator",
    "com.miui.compass",
    "com.miui.gallery",
    "com.miui.huanji",
    "com.miui.miservice",
    "com.miui.notes",
    "com.miui.player",
    "com.miui.securitymanager",
    "com.miui.themestore",
    "com.miui.video",
    "com.miui.virtualsim",
    "com.miui.weather2",
    "com.netease.dwrg.mi",
    "com.njh.biubiu",
    "com.tencent.qqgame.xq",
    "com.tmri.app.main",
    "com.xiaomi.gamecenter",
    "com.xiaomi.mibrain.speech",
    "com.xiaomi.scanner",
    "com.xiaomi.shop",
    "com.xiaomi.smarthome",
    "com.xiaomi.vipaccount",
    "com.xiaomi.youpin",
    "csii.com.qny",
  )

  fun isUserInstalledApp(sourceDir: String?, applicationFlags: Int): Boolean =
    sourceDir?.startsWith("/data/app/") == true &&
      (applicationFlags and FLAG_SYSTEM) == 0 &&
      (applicationFlags and FLAG_UPDATED_SYSTEM_APP) == 0

  fun isPackRasterLowRes(widthPx: Int, heightPx: Int): Boolean =
    widthPx in 1..AiHdIconEnvironmentSnapshot.PACK_LOW_RES_MAX_PX &&
      heightPx in 1..AiHdIconEnvironmentSnapshot.PACK_LOW_RES_MAX_PX

  fun isApkBitmapLowRes(bitmapWidthPx: Int, bitmapDensity: Int, thresholdPx: Int): Boolean =
    bitmapWidthPx > 0 && (bitmapDensity == 0 || bitmapWidthPx < thresholdPx)

  fun assessEligibility(
    packageName: String,
    isUserInstalled: Boolean,
    devAllowed: Boolean,
    hasLauncherAlias: Boolean,
    isAdaptiveOrVectorOrNull: Boolean,
    bitmapWidthPx: Int,
    bitmapDensity: Int,
    hdThresholdPx: Int,
    cloudBlacklist: Set<String> = emptySet(),
    secretBlacklist: Set<String> = emptySet(),
    oemSkipped: Boolean = false,
  ): EligibilityAssessment = when {
    packageName in HARDCODED_BLACKLIST ->
      EligibilityAssessment(eligible = false, excludeReason = AiHdIconExcludeReason.BLACKLIST)
    packageName in cloudBlacklist ->
      EligibilityAssessment(eligible = false, excludeReason = AiHdIconExcludeReason.CLOUD_BLACKLIST)
    packageName in secretBlacklist ->
      EligibilityAssessment(eligible = false, excludeReason = AiHdIconExcludeReason.SECRET_BLACKLIST)
    !isUserInstalled ->
      EligibilityAssessment(eligible = false, excludeReason = AiHdIconExcludeReason.OEM_SKIPPED)
    !devAllowed ->
      EligibilityAssessment(eligible = false, excludeReason = AiHdIconExcludeReason.DEVELOPER_OPT_OUT)
    hasLauncherAlias ->
      EligibilityAssessment(eligible = false, excludeReason = AiHdIconExcludeReason.MULTIPLE_ALIASES)
    isAdaptiveOrVectorOrNull || !isApkBitmapLowRes(bitmapWidthPx, bitmapDensity, hdThresholdPx) ->
      EligibilityAssessment(eligible = false, alreadyHd = true)
    oemSkipped ->
      EligibilityAssessment(eligible = false, excludeReason = AiHdIconExcludeReason.OEM_SKIPPED)
    else -> EligibilityAssessment(eligible = true)
  }
}
