package os.kei.hyper.home.data

import android.content.pm.ApplicationInfo
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenMiuiHomeSupportTest {
  private val validSha = "a".repeat(64)

  @Test
  fun classifiesStockNativeAndJavaAndOpenMiuiHomeVariants() {
    val installedSystem = ApplicationInfo.FLAG_INSTALLED or ApplicationInfo.FLAG_SYSTEM
    assertEquals(
      LauncherEngineKind.STOCK_NATIVE,
      OpenMiuiHomeSupport.classifyInstalledLauncher(
        defaultHomePackage = MIUI_HOME_PACKAGE,
        currentFlags = installedSystem,
        currentClassName = null,
        currentTrustedSignature = true,
        factoryIsOpenMiuiHome = false,
      ),
    )
    assertEquals(
      LauncherEngineKind.STOCK_JAVA,
      OpenMiuiHomeSupport.classifyInstalledLauncher(
        defaultHomePackage = MIUI_HOME_PACKAGE,
        currentFlags = installedSystem or ApplicationInfo.FLAG_HAS_CODE,
        currentClassName = "com.miui.home.launcher.Application",
        currentTrustedSignature = true,
        factoryIsOpenMiuiHome = false,
      ),
    )
    assertEquals(
      LauncherEngineKind.OPEN_MIUI_HOME_DATA_UPDATE,
      OpenMiuiHomeSupport.classifyInstalledLauncher(
        defaultHomePackage = MIUI_HOME_PACKAGE,
        currentFlags = installedSystem or ApplicationInfo.FLAG_HAS_CODE or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP,
        currentClassName = OPEN_MIUI_HOME_APPLICATION_CLASS,
        currentTrustedSignature = false,
        factoryIsOpenMiuiHome = false,
      ),
    )
    assertEquals(
      LauncherEngineKind.OPEN_MIUI_HOME_SYSTEM_OVERLAY,
      OpenMiuiHomeSupport.classifyInstalledLauncher(
        defaultHomePackage = MIUI_HOME_PACKAGE,
        currentFlags = installedSystem or ApplicationInfo.FLAG_HAS_CODE,
        currentClassName = OPEN_MIUI_HOME_APPLICATION_CLASS,
        currentTrustedSignature = false,
        factoryIsOpenMiuiHome = true,
      ),
    )
    assertEquals(
      LauncherEngineKind.INACTIVE_OR_OTHER,
      OpenMiuiHomeSupport.classifyInstalledLauncher(
        defaultHomePackage = POCO_LAUNCHER_PACKAGE,
        currentFlags = installedSystem,
        currentClassName = null,
        currentTrustedSignature = true,
        factoryIsOpenMiuiHome = false,
      ),
    )
  }

  @Test
  fun tripleCheckRejectsTrustedStockWithSameClassName() {
    assertFalse(
      OpenMiuiHomeSupport.isOpenMiuiHomeSignatureAndClass(
        packageName = MIUI_HOME_PACKAGE,
        flags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_HAS_CODE,
        applicationClassName = OPEN_MIUI_HOME_APPLICATION_CLASS,
        trustedStockSignature = true,
      ),
    )
  }

  @Test
  fun archiveValidationRejectsStandaloneWrongPackageTestOnlyAndMinSdk() {
    val standalone = ParsedArchiveMetadata(
      packageName = OPEN_MIUI_HOME_STANDALONE_PACKAGE,
      versionName = "8.01.03.1383-open",
      versionCode = 801031383L,
      minSdk = 35,
      flags = ApplicationInfo.FLAG_HAS_CODE,
      applicationClassName = OPEN_MIUI_HOME_APPLICATION_CLASS,
      serviceNames = setOf(OPEN_MIUI_HOME_TOUCH_SERVICE),
      certSha256 = OPEN_MIUI_HOME_OFFICIAL_CERT_SHA256,
      isTrustedStockSigner = false,
    )
    assertEquals(
      ApkArchiveRejectReason.STANDALONE_VARIANT,
      (OpenMiuiHomeSupport.validateParsedArchive(
        standalone, LauncherSwitchSlot.OPEN_MIUI_HOME, validSha, 10_000L, currentSdk = 36,
      ) as ApkValidationResult.Rejected).reason,
    )

    val wrongPkg = standalone.copy(packageName = "com.example.other")
    assertEquals(
      ApkArchiveRejectReason.WRONG_PACKAGE,
      (OpenMiuiHomeSupport.validateParsedArchive(
        wrongPkg, LauncherSwitchSlot.OPEN_MIUI_HOME, validSha, 10_000L, currentSdk = 36,
      ) as ApkValidationResult.Rejected).reason,
    )

    val testOnly = standalone.copy(
      packageName = MIUI_HOME_PACKAGE,
      flags = ApplicationInfo.FLAG_HAS_CODE or ApplicationInfo.FLAG_TEST_ONLY,
    )
    assertEquals(
      ApkArchiveRejectReason.TEST_ONLY_UNSUPPORTED,
      (OpenMiuiHomeSupport.validateParsedArchive(
        testOnly, LauncherSwitchSlot.OPEN_MIUI_HOME, validSha, 10_000L, currentSdk = 36,
      ) as ApkValidationResult.Rejected).reason,
    )

    val tooNew = standalone.copy(packageName = MIUI_HOME_PACKAGE, minSdk = 37)
    assertEquals(
      ApkArchiveRejectReason.MIN_SDK_TOO_HIGH,
      (OpenMiuiHomeSupport.validateParsedArchive(
        tooNew, LauncherSwitchSlot.OPEN_MIUI_HOME, validSha, 10_000L, currentSdk = 36,
      ) as ApkValidationResult.Rejected).reason,
    )
  }

  @Test
  fun archiveValidationAcceptsOfficialAndCustomOpenMiuiHomeAndTrustedStock() {
    val official = ParsedArchiveMetadata(
      packageName = MIUI_HOME_PACKAGE,
      versionName = "8.01.03.1383-open",
      versionCode = 801031383L,
      minSdk = 35,
      flags = ApplicationInfo.FLAG_HAS_CODE,
      applicationClassName = OPEN_MIUI_HOME_APPLICATION_CLASS,
      serviceNames = setOf(OPEN_MIUI_HOME_TOUCH_SERVICE),
      certSha256 = OPEN_MIUI_HOME_OFFICIAL_CERT_SHA256.uppercase(),
      isTrustedStockSigner = false,
    )
    val officialResult = OpenMiuiHomeSupport.validateParsedArchive(
      official, LauncherSwitchSlot.OPEN_MIUI_HOME, validSha, 20_000_000L, currentSdk = 36,
    ) as ApkValidationResult.Valid
    assertTrue(officialResult.info.isOfficialOpenMiuiHomeCert)

    val custom = official.copy(certSha256 = "0".repeat(64))
    val customResult = OpenMiuiHomeSupport.validateParsedArchive(
      custom, LauncherSwitchSlot.OPEN_MIUI_HOME, validSha, 20_000_000L, currentSdk = 36,
    ) as ApkValidationResult.Valid
    assertFalse(customResult.info.isOfficialOpenMiuiHomeCert)

    val stock = ParsedArchiveMetadata(
      packageName = MIUI_HOME_PACKAGE,
      versionName = "RELEASE-8.01.03.1383",
      versionCode = 801031383L,
      minSdk = 35,
      flags = 0,
      applicationClassName = null,
      serviceNames = emptySet(),
      certSha256 = "c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025",
      isTrustedStockSigner = true,
    )
    assertTrue(
      OpenMiuiHomeSupport.validateParsedArchive(
        stock, LauncherSwitchSlot.STOCK, validSha, 80_000_000L, currentSdk = 36,
      ) is ApkValidationResult.Valid,
    )
    assertEquals(
      ApkArchiveRejectReason.NOT_TRUSTED_STOCK,
      (OpenMiuiHomeSupport.validateParsedArchive(
        custom, LauncherSwitchSlot.STOCK, validSha, 20_000_000L, currentSdk = 36,
      ) as ApkValidationResult.Rejected).reason,
    )
  }

  @Test
  fun canHotUpgradeOpenMiuiHomeDetectsVersionSizeAndShaDifferences() {
    val openEnv = LauncherSwitchEnvironment(
      activeKind = LauncherEngineKind.OPEN_MIUI_HOME_DATA_UPDATE,
      defaultHomePackage = MIUI_HOME_PACKAGE,
      currentVersionName = "8.01.03.1383-open",
      currentVersionCode = 801031383L,
      currentIsUpdatedSystemApp = true,
      currentHasSplits = false,
      factoryVersionName = "RELEASE-8.01.03.1032",
      factoryVersionCode = 801031032L,
      factoryIsOpenMiuiHome = false,
      factoryHasSplits = false,
      standalone = null,
      currentApkSizeBytes = 7_000_000L,
    )
    val sameSlot = CachedLauncherSlot(
      slot = LauncherSwitchSlot.OPEN_MIUI_HOME,
      versionName = "8.01.03.1383-open",
      versionCode = 801031383L,
      sha256 = "1".repeat(64),
      sizeBytes = 7_000_000L,
      certSha256 = OPEN_MIUI_HOME_OFFICIAL_CERT_SHA256,
      isOfficialOpenMiuiHomeCert = true,
      source = SlotSource.IMPORTED,
      updatedAtMs = 1_000L,
    )
    assertFalse(openEnv.canHotUpgradeOpenMiuiHome(sameSlot, installedOpenSha256 = "1".repeat(64)))
    assertTrue(openEnv.canHotUpgradeOpenMiuiHome(sameSlot, installedOpenSha256 = "2".repeat(64)))
    assertTrue(openEnv.canHotUpgradeOpenMiuiHome(sameSlot.copy(sizeBytes = 7_100_000L)))
    assertTrue(openEnv.canHotUpgradeOpenMiuiHome(sameSlot.copy(versionCode = 801031384L)))
    assertFalse(openEnv.copy(activeKind = LauncherEngineKind.STOCK_NATIVE).canHotUpgradeOpenMiuiHome(sameSlot.copy(versionCode = 801031384L)))
  }

  @Test
  fun vcsRevisionParserAndSameVersionBuildDetectionDistinguish1675Releases() {
    val rc1Textproto = """
      repositories {
        system: GIT
        local_root_path: "${'$'}PROJECT_DIR"
        revision: "a37d8bfa703afe21de1e1d2c8ba4144d0caa750f"
      }
    """.trimIndent()
    val pre23Textproto = """
      repositories {
        system: GIT
        local_root_path: "${'$'}PROJECT_DIR"
        revision: "e27f89fdb357985adeb0685531e052d7d478e3f2"
      }
    """.trimIndent()
    assertEquals("a37d8bf", OpenMiuiHomeSupport.parseVcsRevisionTextproto(rc1Textproto))
    assertEquals("e27f89f", OpenMiuiHomeSupport.parseVcsRevisionTextproto(pre23Textproto))
    assertNull(OpenMiuiHomeSupport.parseVcsRevisionTextproto("revision: \"not-hex\""))
    assertNull(OpenMiuiHomeSupport.parseVcsRevisionTextproto("$rc1Textproto\n$pre23Textproto"))

    val apk = File.createTempFile("open-miui-home", ".apk")
    try {
      ZipOutputStream(apk.outputStream()).use { zip ->
        zip.putNextEntry(ZipEntry("META-INF/version-control-info.textproto"))
        zip.write(pre23Textproto.toByteArray())
        zip.closeEntry()
      }
      assertEquals("e27f89f", OpenMiuiHomeSupport.readApkVcsRevision(apk.path))
    } finally {
      apk.delete()
    }

    assertEquals(
      "8.01.03.1675-open (e27f89f)",
      OpenMiuiHomeSupport.formatOpenMiuiHomeBuildLabel("8.01.03.1675-open", 801031675L, "e27f89f"),
    )
    assertEquals(
      "8.01.03.1675-open",
      OpenMiuiHomeSupport.formatOpenMiuiHomeBuildLabel("8.01.03.1675-open", 801031675L, null),
    )

    val rc1Running = LauncherSwitchEnvironment(
      activeKind = LauncherEngineKind.OPEN_MIUI_HOME_DATA_UPDATE,
      defaultHomePackage = MIUI_HOME_PACKAGE,
      currentVersionName = "8.01.03.1675-open",
      currentVersionCode = 801031675L,
      currentIsUpdatedSystemApp = true,
      currentHasSplits = false,
      factoryVersionName = "RELEASE-8.01.03.1032",
      factoryVersionCode = 801031032L,
      factoryIsOpenMiuiHome = false,
      factoryHasSplits = false,
      standalone = null,
      currentApkSizeBytes = 11_742_537L,
      currentVcsRevision = "a37d8bf",
    )
    val sameRevSlot = CachedLauncherSlot(
      slot = LauncherSwitchSlot.OPEN_MIUI_HOME,
      versionName = "8.01.03.1675-open",
      versionCode = 801031675L,
      sha256 = "1".repeat(64),
      sizeBytes = 11_742_537L,
      certSha256 = OPEN_MIUI_HOME_OFFICIAL_CERT_SHA256,
      isOfficialOpenMiuiHomeCert = true,
      source = SlotSource.IMPORTED,
      updatedAtMs = 1_000L,
      vcsRevision = "a37d8bf",
    )
    assertFalse(rc1Running.canHotUpgradeOpenMiuiHome(sameRevSlot, installedOpenSha256 = "1".repeat(64)))
    // Even if APK sizes happened to collide, differing VCS revisions trigger hot update immediately.
    assertTrue(rc1Running.canHotUpgradeOpenMiuiHome(sameRevSlot.copy(vcsRevision = "e27f89f")))
  }
}
