package os.kei.hyper.home.data

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiHdIconModelTest {

  private fun writeTaiyiFixture(
    root: File,
    configName: String,
    parent: String?,
    pluginId: String,
    pluginVersion: Int,
    pluginFilename: String,
    modelId: String,
    modelVersion: Int,
    modelFilename: String,
    disabled: Boolean = false,
    writeParent: Boolean = true,
    writePlugin: Boolean = true,
    writeModel: Boolean = true,
  ) {
    val configDir = File(root, "config").apply { mkdirs() }
    val parentField = if (parent != null) """"parent": "$parent",""" else ""
    File(configDir, "$configName.json").writeText(
      """
      {
        $parentField
        "api": "icon_isr",
        "name": "$configName",
        "version": 4,
        "plugin": { "id": "$pluginId", "version": $pluginVersion, "required": true },
        "models": [ { "id": "$modelId", "version": $modelVersion, "required": true } ],
        "disabled": $disabled
      }
      """.trimIndent(),
    )
    if (parent != null && writeParent) {
      File(configDir, "$parent.json").writeText("""{ "name": "$parent", "disabled": false }""")
    }
    if (writePlugin) {
      val dir = File(root, "plugin/$pluginId/$pluginVersion").apply { mkdirs() }
      File(dir, pluginFilename).writeBytes(ByteArray(128) { 0x5A })
    }
    if (writeModel) {
      val dir = File(root, "model/$modelId/$modelVersion").apply { mkdirs() }
      File(dir, modelFilename).writeBytes(ByteArray(2048) { 0x2C })
    }
  }

  private fun minimalPngHeader(width: Int, height: Int): ByteArray =
    ByteBuffer.allocate(33).order(ByteOrder.BIG_ENDIAN).apply {
      putInt(0x89504e47.toInt())
      putInt(0x0d0a1a0a)
      putInt(13)
      putInt(0x49484452)
      putInt(width)
      putInt(height)
    }.array()

  @Test
  fun probeAssets_detectsPandora8850AndLegacyVendor() {
    val tmp = createTempDirectory("ai-hd-pandora").toFile()
    try {
      val miExtRoot = File(tmp, "mi_ext_taiyi")
      writeTaiyiFixture(
        root = miExtRoot,
        configName = "icon_isr_qcom_8850_fp16",
        parent = "qcom_qnn_v2_36_0_v81",
        pluginId = "icon_isr",
        pluginVersion = 1,
        pluginFilename = "plugin-icon_isr-icon_isr-1.taiyi",
        modelId = "icon_isr_model_qcom_8850",
        modelVersion = 1,
        modelFilename = "icon_isr_model_qcom_8850-1.taiyi.model",
      )
      val vendorLib = File(tmp, "libAIHDIcon.so").apply { writeBytes(ByteArray(64) { 1 }) }
      val vendorModel = File(tmp, "realesr_8850.minn").apply { writeBytes(ByteArray(512) { 2 }) }

      val result = AiHdIconAssetProbe.probeAssets(
        taiyiRoots = listOf(miExtRoot, File(tmp, "missing_product")),
        vendorLib = vendorLib,
        vendorModel = vendorModel,
      )
      assertTrue(result.hasAnyRuntimeAsset)
      val taiyi = result.taiyiAsset
      assertNotNull(taiyi)
      assertEquals("icon_isr_qcom_8850_fp16", taiyi!!.configName)
      assertEquals("qcom_qnn_v2_36_0_v81", taiyi.parentRuntime)
      assertEquals("icon_isr", taiyi.pluginId)
      assertEquals("icon_isr_model_qcom_8850", taiyi.modelId)
      assertEquals(2048L, taiyi.modelBytes)
      assertNotNull(result.legacyFallback)
      assertEquals(512L, result.legacyFallback!!.modelBytes)
    } finally {
      tmp.deleteRecursively()
    }
  }

  @Test
  fun probeAssets_detectsHongkong8950AndBixi8750() {
    val tmp = createTempDirectory("ai-hd-variants").toFile()
    try {
      val root8950 = File(tmp, "taiyi_8950")
      writeTaiyiFixture(
        root = root8950,
        configName = "icon_isr_qcom_8950_fp16",
        parent = "qcom_qnn_v2_47_0_v85",
        pluginId = "icon_isr_89",
        pluginVersion = 1,
        pluginFilename = "plugin-icon-icon_qnn_89-1.taiyi",
        modelId = "icon_isr_model_qcom_8950",
        modelVersion = 1,
        modelFilename = "icon_isr_model_qcom_8950-1.taiyi.model",
      )
      val probe8950 = AiHdIconAssetProbe.probeAssets(
        taiyiRoots = listOf(root8950),
        vendorLib = File(tmp, "none.so"),
        vendorModel = File(tmp, "none.minn"),
      )
      assertEquals("icon_isr_qcom_8950_fp16", probe8950.taiyiAsset?.configName)
      assertEquals("icon_isr_89", probe8950.taiyiAsset?.pluginId)
      assertNull(probe8950.legacyFallback)

      val root8750 = File(tmp, "taiyi_8750")
      writeTaiyiFixture(
        root = root8750,
        configName = "icon_isr_qcom_8750_fp16",
        parent = "qcom_qnn_v2_33_0_v79",
        pluginId = "icon_isr",
        pluginVersion = 1,
        pluginFilename = "plugin-icon_isr-icon_isr-1.taiyi",
        modelId = "icon_isr_model_qcom_8750",
        modelVersion = 1,
        modelFilename = "icon_isr_model_qcom_8750-1.taiyi.model",
      )
      val probe8750 = AiHdIconAssetProbe.probeAssets(
        taiyiRoots = listOf(root8750),
        vendorLib = File(tmp, "none.so"),
        vendorModel = File(tmp, "none.minn"),
      )
      assertEquals("icon_isr_qcom_8750_fp16", probe8750.taiyiAsset?.configName)
      assertTrue(probe8750.hasAnyRuntimeAsset)
    } finally {
      tmp.deleteRecursively()
    }
  }

  @Test
  fun probeAssets_failsClosedOnIncompleteOrDisabledAssets() {
    val tmp = createTempDirectory("ai-hd-failclosed").toFile()
    try {
      // 1. Empty roots (e.g. yingtian XRING Pad)
      val emptyProbe = AiHdIconAssetProbe.probeAssets(
        taiyiRoots = listOf(File(tmp, "empty")),
        vendorLib = File(tmp, "no.so"),
        vendorModel = File(tmp, "no.minn"),
      )
      assertFalse(emptyProbe.hasAnyRuntimeAsset)

      // 2. Disabled JSON
      val disabledRoot = File(tmp, "disabled")
      writeTaiyiFixture(
        root = disabledRoot,
        configName = "icon_isr_qcom_8750_fp16",
        parent = "qnn",
        pluginId = "icon_isr",
        pluginVersion = 1,
        pluginFilename = "p.taiyi",
        modelId = "m",
        modelVersion = 1,
        modelFilename = "m.taiyi.model",
        disabled = true,
      )
      assertNull(AiHdIconAssetProbe.probeAssets(listOf(disabledRoot), File(tmp, "x"), File(tmp, "y")).taiyiAsset)

      // 3. Missing parent runtime config
      val missingParentRoot = File(tmp, "missing_parent")
      writeTaiyiFixture(
        root = missingParentRoot,
        configName = "icon_isr_qcom_8750_fp16",
        parent = "qnn_missing",
        pluginId = "icon_isr",
        pluginVersion = 1,
        pluginFilename = "p.taiyi",
        modelId = "m",
        modelVersion = 1,
        modelFilename = "m.taiyi.model",
        writeParent = false,
      )
      assertNull(AiHdIconAssetProbe.probeAssets(listOf(missingParentRoot), File(tmp, "x"), File(tmp, "y")).taiyiAsset)

      // 4. Missing plugin binary
      val missingPluginRoot = File(tmp, "missing_plugin")
      writeTaiyiFixture(
        root = missingPluginRoot,
        configName = "icon_isr_qcom_8750_fp16",
        parent = null,
        pluginId = "icon_isr",
        pluginVersion = 1,
        pluginFilename = "p.taiyi",
        modelId = "m",
        modelVersion = 1,
        modelFilename = "m.taiyi.model",
        writePlugin = false,
      )
      assertNull(AiHdIconAssetProbe.probeAssets(listOf(missingPluginRoot), File(tmp, "x"), File(tmp, "y")).taiyiAsset)

      // 5. Missing required model binary
      val missingModelRoot = File(tmp, "missing_model")
      writeTaiyiFixture(
        root = missingModelRoot,
        configName = "icon_isr_qcom_8750_fp16",
        parent = null,
        pluginId = "icon_isr",
        pluginVersion = 1,
        pluginFilename = "p.taiyi",
        modelId = "m",
        modelVersion = 1,
        modelFilename = "m.taiyi.model",
        writeModel = false,
      )
      assertNull(AiHdIconAssetProbe.probeAssets(listOf(missingModelRoot), File(tmp, "x"), File(tmp, "y")).taiyiAsset)
    } finally {
      tmp.deleteRecursively()
    }
  }

  @Test
  fun supportState_andJsonRoundTrip_coverAllTransitions() {
    val dummyTaiyi = TaiyiIconIsrAsset(
      rootPath = "/mi_ext/product/ai/taiyi",
      configFile = "/mi_ext/product/ai/taiyi/config/icon_isr_qcom_8750_fp16.json",
      configName = "icon_isr_qcom_8750_fp16",
      parentRuntime = "qcom_qnn_v2_33_0_v79",
      parentConfigPresent = true,
      pluginId = "icon_isr",
      pluginVersion = 1,
      pluginFile = "/mi_ext/product/ai/taiyi/plugin/icon_isr/1/plugin-icon_isr-icon_isr-1.taiyi",
      modelId = "icon_isr_model_qcom_8750",
      modelVersion = 1,
      modelFile = "/mi_ext/product/ai/taiyi/model/icon_isr_model_qcom_8750/1/m.taiyi.model",
      modelBytes = 2_400_000L,
    )
    val base = AiHdIconEnvironmentSnapshot(
      frameworkAvailable = true,
      serviceAvailable = true,
      taiyiAsset = dummyTaiyi,
      generatedEntries = listOf(AiHdIconSystemEntry("com.example.demo", 12_345L, 1700000000L, 268, 268)),
      probedAtMs = 987654321L,
    )

    assertEquals(AiHdIconSupportState.UNLOCKABLE, base.supportState)
    assertTrue(base.canUnlock)
    assertFalse(base.isGenerationReady)

    val nativeEnabled = base.copy(nativeFeatureSupported = true, effectiveSupported = true)
    assertEquals(AiHdIconSupportState.NATIVE_ENABLED, nativeEnabled.supportState)
    assertFalse(nativeEnabled.canUnlock)
    assertTrue(nativeEnabled.isGenerationReady)

    val unlocked = base.copy(
      unlockRequested = true,
      effectiveSupported = true,
      cloudBlacklist = listOf("com.cloud.excluded"),
      secretBlacklist = listOf("com.debug.excluded"),
      exclusionsProbed = true,
    )
    assertEquals(AiHdIconSupportState.UNLOCKED_BY_KEIHOME, unlocked.supportState)
    assertTrue(unlocked.isGenerationReady)

    // Unlock requested but not actually active over Binder must stay UNLOCKABLE (fail-closed honesty).
    val requestedButInactive = base.copy(unlockRequested = true, effectiveSupported = false)
    assertEquals(AiHdIconSupportState.UNLOCKABLE, requestedButInactive.supportState)
    assertFalse(requestedButInactive.isGenerationReady)

    val cloudBlocked = nativeEnabled.copy(statusPropRaw = AiHdIconEnvironmentSnapshot.STATUS_CLOUD_DISABLED_BIT)
    assertEquals(AiHdIconSupportState.BLOCKED_BY_STATUS_FLAG, cloudBlocked.supportState)
    assertFalse(cloudBlocked.isGenerationReady)

    val secretBlocked = unlocked.copy(statusPropRaw = AiHdIconEnvironmentSnapshot.STATUS_SECRET_DISABLED_BIT)
    assertEquals(AiHdIconSupportState.BLOCKED_BY_STATUS_FLAG, secretBlocked.supportState)

    val missingAssets = base.copy(taiyiAsset = null, legacyFallback = null)
    assertEquals(AiHdIconSupportState.UNSUPPORTED_MISSING_ASSETS, missingAssets.supportState)
    assertFalse(missingAssets.canUnlock)

    val missingFramework = base.copy(frameworkAvailable = false)
    assertEquals(AiHdIconSupportState.UNSUPPORTED_MISSING_FRAMEWORK, missingFramework.supportState)

    val encoded = unlocked.encode()
    val decoded = AiHdIconEnvironmentSnapshot.decode(encoded)
    assertEquals(unlocked, decoded)
    assertNull(AiHdIconEnvironmentSnapshot.decode(""))
    assertNull(AiHdIconEnvironmentSnapshot.decode("{not-json"))
  }

  @Test
  fun readPngDimensions_andOemRules_enforceBounds() {
    val tmp = createTempDirectory("ai-hd-png").toFile()
    try {
      val valid = File(tmp, "com.demo.app.png").apply { writeBytes(minimalPngHeader(268, 268)) }
      val bad = File(tmp, "bad.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
      assertEquals(268 to 268, AiHdIconAssetProbe.readPngDimensions(valid))
      assertNull(AiHdIconAssetProbe.readPngDimensions(bad))

      val entries = AiHdIconAssetProbe.listGeneratedIcons(tmp)
      assertEquals(1, entries.size)
      assertEquals("com.demo.app", entries.single().packageName)
      assertEquals(268, entries.single().widthPx)
    } finally {
      tmp.deleteRecursively()
    }

    assertEquals(38, AiHdIconOemRules.HARDCODED_BLACKLIST.size)
    assertTrue("com.miui.gallery" in AiHdIconOemRules.HARDCODED_BLACKLIST)
    assertFalse(AiHdIconOemRules.isPackRasterLowRes(0, 0))
    assertTrue(AiHdIconOemRules.isPackRasterLowRes(144, 144))
    assertTrue(AiHdIconOemRules.isPackRasterLowRes(192, 192))
    assertFalse(AiHdIconOemRules.isPackRasterLowRes(193, 193))
    assertFalse(AiHdIconOemRules.isPackRasterLowRes(268, 268))

    assertTrue(AiHdIconOemRules.isApkBitmapLowRes(144, 480, 384))
    assertFalse(AiHdIconOemRules.isApkBitmapLowRes(384, 480, 384))
    assertTrue(AiHdIconOemRules.isApkBitmapLowRes(512, 0, 384))

    assertTrue(AiHdIconOemRules.isUserInstalledApp("/data/app/~~abc/com.demo/base.apk", 0))
    assertFalse(AiHdIconOemRules.isUserInstalledApp("/system/app/Demo/Demo.apk", 0))
    assertFalse(AiHdIconOemRules.isUserInstalledApp("/data/app/~~abc/com.demo/base.apk", AiHdIconOemRules.FLAG_SYSTEM))
    assertFalse(
      AiHdIconOemRules.isUserInstalledApp(
        "/data/app/~~abc/com.demo/base.apk",
        AiHdIconOemRules.FLAG_UPDATED_SYSTEM_APP,
      ),
    )

    val cloudExcluded = AiHdIconOemRules.assessEligibility(
      packageName = "com.cloud.app",
      isUserInstalled = true,
      devAllowed = true,
      hasLauncherAlias = false,
      isAdaptiveOrVectorOrNull = false,
      bitmapWidthPx = 144,
      bitmapDensity = 480,
      hdThresholdPx = 416,
      cloudBlacklist = setOf("com.cloud.app"),
    )
    assertFalse(cloudExcluded.eligible)
    assertEquals(AiHdIconExcludeReason.CLOUD_BLACKLIST, cloudExcluded.excludeReason)

    val secretExcluded = AiHdIconOemRules.assessEligibility(
      packageName = "com.secret.app",
      isUserInstalled = true,
      devAllowed = true,
      hasLauncherAlias = false,
      isAdaptiveOrVectorOrNull = false,
      bitmapWidthPx = 144,
      bitmapDensity = 480,
      hdThresholdPx = 416,
      secretBlacklist = setOf("com.secret.app"),
    )
    assertFalse(secretExcluded.eligible)
    assertEquals(AiHdIconExcludeReason.SECRET_BLACKLIST, secretExcluded.excludeReason)

    val aliasExcluded = AiHdIconOemRules.assessEligibility(
      packageName = "com.alias.app",
      isUserInstalled = true,
      devAllowed = true,
      hasLauncherAlias = true,
      isAdaptiveOrVectorOrNull = false,
      bitmapWidthPx = 144,
      bitmapDensity = 480,
      hdThresholdPx = 416,
    )
    assertFalse(aliasExcluded.eligible)
    assertEquals(AiHdIconExcludeReason.MULTIPLE_ALIASES, aliasExcluded.excludeReason)

    val runtimeSkipped = AiHdIconOemRules.assessEligibility(
      packageName = "com.future.oem.rule",
      isUserInstalled = true,
      devAllowed = true,
      hasLauncherAlias = false,
      isAdaptiveOrVectorOrNull = false,
      bitmapWidthPx = 144,
      bitmapDensity = 480,
      hdThresholdPx = 416,
      oemSkipped = true,
    )
    assertFalse(runtimeSkipped.eligible)
    assertEquals(AiHdIconExcludeReason.OEM_SKIPPED, runtimeSkipped.excludeReason)

    val eligible = AiHdIconOemRules.assessEligibility(
      packageName = "com.lowres.app",
      isUserInstalled = true,
      devAllowed = true,
      hasLauncherAlias = false,
      isAdaptiveOrVectorOrNull = false,
      bitmapWidthPx = 144,
      bitmapDensity = 480,
      hdThresholdPx = 416,
    )
    assertTrue(eligible.eligible)
    assertNull(eligible.excludeReason)
  }
}
