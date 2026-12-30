package os.kei.hyper.home.ui.main

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherBuildVersionsTest {
  private fun read(
    lock: String?,
    flutter: String = "3.38.3-mi-1.17.31-beta1",
    info: String? = null,
    nativeLibs: Map<String, Pair<ByteArray, Boolean>> = emptyMap(),
  ): LauncherBuildVersions {
    val apk = File.createTempFile("launcher", ".apk")
    try {
      ZipOutputStream(apk.outputStream()).use { zip ->
        fun asset(name: String, value: String) {
          zip.putNextEntry(ZipEntry("assets/flutter_assets/assets/debug/$name"))
          zip.write(value.toByteArray())
          zip.closeEntry()
        }
        asset("flutter-version.txt", flutter)
        if (info != null) asset("build_info.txt", info)
        if (lock != null) asset("pubspec.lock.txt", lock)
        for ((entryPath, payload) in nativeLibs) {
          val (bytes, stored) = payload
          val entry = ZipEntry(entryPath)
          if (stored) {
            entry.method = ZipEntry.STORED
            entry.size = bytes.size.toLong()
            entry.compressedSize = bytes.size.toLong()
            entry.crc = CRC32().apply { update(bytes) }.value
          }
          zip.putNextEntry(entry)
          zip.write(bytes)
          zip.closeEntry()
        }
      }
      return LauncherBuildVersions.read(apk.path)
    } finally {
      apk.delete()
    }
  }

  /** Synthesizes a minimal valid ELF64 LE object with `.text` and `.rodata` sections. */
  private fun minimalElf64(rodata: ByteArray, text: ByteArray = ByteArray(128)): ByteArray {
    val shstrtab = "\u0000.text\u0000.rodata\u0000.shstrtab\u0000".toByteArray(Charsets.US_ASCII)
    val textOff = 64L
    val rodataOff = textOff + text.size
    val shstrOff = rodataOff + rodata.size
    val shOff = shstrOff + shstrtab.size

    val header = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN).apply {
      put(0, 0x7f.toByte()); put(1, 'E'.code.toByte()); put(2, 'L'.code.toByte()); put(3, 'F'.code.toByte())
      put(4, 2.toByte()) // ELF64
      put(5, 1.toByte()) // little-endian
      put(6, 1.toByte())
      putLong(40, shOff)
      putShort(58, 64.toShort()) // e_shentsize
      putShort(60, 4.toShort())  // e_shnum: NULL, .text, .rodata, .shstrtab
      putShort(62, 3.toShort())  // e_shstrndx
    }.array()

    fun shdr(nameOff: Int, type: Int, offset: Long, size: Long): ByteArray =
      ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN).apply {
        putInt(0, nameOff)
        putInt(4, type)
        putLong(24, offset)
        putLong(32, size)
      }.array()

    return ByteArrayOutputStream().apply {
      write(header)
      write(text)
      write(rodata)
      write(shstrtab)
      write(shdr(0, 0, 0L, 0L))
      write(shdr(1, 1, textOff, text.size.toLong()))
      write(shdr(7, 1, rodataOff, rodata.size.toLong()))
      write(shdr(15, 3, shstrOff, shstrtab.size.toLong()))
    }.toByteArray()
  }

  @Test fun revisionsRequireIndependentUniqueFullHashes() {
    val main = "HyperLauncher current commit hash: " + "1ef34ec0".repeat(5)
    val ui = "HyperLauncherUI current commit hash: " + "6d3ede98".repeat(5)
    val result = read(null, info = "$ui\r\n$main")
    assertEquals("1ef34ec0", result.launcherRevision)
    assertEquals("6d3ede98", result.uiRevision)
    assertEquals(read(null), read(null, info = "$main\n$main\n$ui/extra"))
    assertEquals(read(null), read(null, info = "$main\n" + "x".repeat(4096)))
  }

  @Test fun onlyDirectVersionsOfNamedPackagesAreExposed() {
    val lock = """
      packages:
        hyperos:
          description:
            version: "9.9.9"
          version: "4.1.38"
        hyper_theme:
          version: '1.42.0'
        rust_maml_sdk:
          version: 0.2.42
        flutter_rust_bridge:
          version: "2.7.0"
        other:
          version: 999
      sdks:
        hyper_theme:
          version: 123
    """.trimIndent()
    assertEquals(
      LauncherBuildVersions(
        flutter = "3.38.3-mi-1.17.31-beta1",
        hyperTheme = "1.42.0",
        hyperOs = "4.1.38",
        rustMamlSdk = "0.2.42",
        flutterRustBridge = "2.7.0",
      ),
      read(lock.replace("\n", "\r\n")),
    )
  }

  @Test fun unavailableAssetsAndAmbiguousOrUnsafeFieldsAreIndependent() {
    assertEquals(read(null), read("x".repeat(256 * 1024 + 1)))
    assertEquals(LauncherBuildVersions(hyperTheme = "1.38.5"), read(
      "packages:\n  hyperos:\n    version: 1\n  hyperos:\n    version: 2\n" +
        "  hyper_theme:\n    version: 1.38.5\n  rust_maml_sdk:\n    version: 0.2/path", "x".repeat(129)))
    assertEquals(LauncherBuildVersions(), LauncherBuildVersions.read("/missing/launcher.apk"))
  }

  @Test fun storedElfRodataExtractsLauncherRustSdksAndIgnoresTextSectionDecoys() {
    val prefix = "/root/.cargo/registry/src/artifactory.d.xiaomi.net-f4df41f4f89fc5a0"
    val decoyText = "$prefix/hyper_os_ui-9.9.99999999/src/lib.rs\u0000".toByteArray()
    val appLauncherRodata = listOf(
      "$prefix/hyper_os_accessibility-1.7.20261116/src/lib.rs",
      "$prefix/hyper_os_app-1.7.20261116/src/lib.rs",
      "$prefix/hyper_os_ui-1.7.20261116/src/lib.rs",
      "$prefix/engine_platform-1.7.20261116/src/lib.rs",
      "$prefix/engine_protocol-1.7.20261116/src/lib.rs",
      "$prefix/hyper_theme-1.8.0/src/lib.rs",
      "/root/.cargo/registry/src/pkgs.d.xiaomi.net-756aa16d39ea3a71/flutter_rust_bridge-2.7.0/src/lib.rs",
    ).joinToString("\u0000", prefix = "\u0000", postfix = "\u0000").toByteArray()
    val widgetRodata = listOf(
      "$prefix/hyper_os_app-3.9.20261102/src/lib.rs",
      "$prefix/hyper_os_appwidget-3.9.20261102/src/lib.rs",
    ).joinToString("\u0000", prefix = "\u0000", postfix = "\u0000").toByteArray()
    val resourcesRodata = "\u0000$prefix/hyper_os_bundle-1.7.20260709/src/lib.rs\u0000".toByteArray()

    val result = read(
      lock = null,
      nativeLibs = mapOf(
        "lib/arm64-v8a/libapp_launcher.so" to (minimalElf64(appLauncherRodata, decoyText) to true),
        "lib/arm64-v8a/libnative_widget_sdk.so" to (minimalElf64(widgetRodata) to true),
        "lib/arm64-v8a/libresources_frb.so" to (minimalElf64(resourcesRodata) to false),
      ),
    )

    assertEquals("1.7.20261116", result.hyperOsRustSdk)
    assertEquals(3, result.hyperOsRustSdkCount)
    assertEquals("1.7.20261116", result.engineRustSdk)
    assertEquals(2, result.engineRustSdkCount)
    assertEquals("3.9.20261102", result.widgetRustSdk)
    assertEquals(2, result.widgetRustSdkCount)
    assertEquals("1.7.20260709", result.resourcesRustSdk)
    assertEquals("2.7.0", result.flutterRustBridge)
    assertEquals(3, result.nativeRustLibraries.size)
    assertTrue(result.hasRustSdkInfo)
  }

  @Test fun mixedHyperOsCrateVersionsArePreservedWithoutLoss() {
    val prefix = "/root/.cargo/registry/src/artifactory.d.xiaomi.net-f4df41f4f89fc5a0"
    val rodata = "\u0000$prefix/hyper_os_app-1.7.20261106/a.rs\u0000$prefix/hyper_os_ui-1.7.20261116/b.rs\u0000".toByteArray()
    val result = read(
      lock = null,
      nativeLibs = mapOf("lib/arm64-v8a/libapp_launcher.so" to (minimalElf64(rodata) to true)),
    )
    assertEquals("1.7.20261106 / 1.7.20261116", result.hyperOsRustSdk)
    assertEquals(2, result.hyperOsRustSdkCount)
  }

  @Test fun systemFlutterLibraryReadsEngineAndDartFromRodata() {
    val rodata = ("\u0000noise\u00003.38.3-mi-1.17.30\u0000other\u0000" +
      "3.10.1 (stable) (Mon Nov 9 17:44:33 2026 +0800) on \"android_arm64\"\u0000").toByteArray()
    val so = File.createTempFile("libhyper_os_flutter", ".so")
    try {
      so.writeBytes(minimalElf64(rodata))
      val runtime = SystemRuntimeVersions.read(listOf(so.path))
      assertEquals("3.38.3-mi-1.17.30", runtime.flutterEngine)
      assertEquals("3.10.1", runtime.dartSdk)
      assertNull(SystemRuntimeVersions.read(listOf("/missing/libhyper_os_flutter.so")).flutterEngine)
    } finally {
      so.delete()
    }
  }

  @Test fun environmentReportIncludesVerifiedRuntimeAndRustSdkFields() {
    val details = AboutDeviceDetails(
      marketName = "Xiaomi 17 Pro",
      launcherVersion = "RELEASE-8.01.03.1029-261123-12081903-R",
      rustVersion = "3.9.0",
      launcherBuild = LauncherBuildVersions(
        flutter = "3.38.3-mi-1.17.31-beta1",
        hyperTheme = "1.42.0",
        hyperOs = "4.1.38",
        rustMamlSdk = "0.2.42",
        launcherRevision = "1ef34ec0",
        uiRevision = "6d3ede98",
        flutterRustBridge = "2.7.0",
        hyperOsRustSdk = "1.7.20261116",
        hyperOsRustSdkCount = 9,
        engineRustSdk = "1.7.20261116",
        engineRustSdkCount = 2,
        widgetRustSdk = "3.9.20261102",
        widgetRustSdkCount = 4,
        resourcesRustSdk = "1.7.20260709",
      ),
      launcherVersionCode = 801031029L,
      launcherCompileSdk = 36,
      securityPatch = "2026-11-01",
      kernelVersion = "6.12",
      systemRuntime = SystemRuntimeVersions("3.38.3-mi-1.17.30", "3.10.1"),
    )
    val report = formatEnvironmentReport(
      appName = "KeiHome",
      moduleVersion = "1.23.0 (123001399)",
      packageName = "os.kei.hyper.home",
      details = details,
      deviceCodename = "pandora",
      deviceModel = "25098PN5AC",
      systemBuild = "OS4.0.10.0.XBLCNXM",
      androidRelease = "17",
      androidSdk = 37,
    )
    for (expected in listOf(
      "KeiHome 1.23.0 (123001399)",
      "System Flutter engine: 3.38.3-mi-1.17.30",
      "System Dart SDK: 3.10.1",
      "Launcher: RELEASE-8.01.03.1029-261123-12081903-R (801031029), compileSdk=36",
      "HyperOS Rust SDK: 1.7.20261116 (9 crates)",
      "Engine Rust SDK: 1.7.20261116",
      "Widget Rust SDK: 3.9.20261102 (4 crates)",
      "Resources Rust SDK: 1.7.20260709",
      "flutter_rust_bridge: 2.7.0",
    )) {
      assertTrue("Missing '$expected' in:\n$report", report.contains(expected))
    }
  }

  @Test fun installedVersionUsesTheSameLastBuildTokenAsFrameworkHero() {
    assertEquals("Home 8593", compactLauncherVersion("RELEASE-6.01.02.0000-07231848-8593"))
    assertEquals("Home 9239", compactLauncherVersion("4.39.0.9239-10161513"))
    assertEquals("Home 9239", compactLauncherVersion("4.39.0.8593-9239"))
    assertEquals("Home 9263", compactLauncherVersion("RELEASE-8.01.02.9263-261013-11192009-R"))
    assertEquals("Home 311", compactLauncherVersion("RELEASE-8.01.03.311-261102-11302004-R"))
    assertEquals("Home 330", compactLauncherVersion("RELEASE-8.01.03.330-261102-11241730-R"))
    assertEquals("Home 338", compactLauncherVersion("RELEASE-8.01.03.338-261102-11302144-R"))
    assertEquals("Home 339", compactLauncherVersion("RELEASE-8.01.03.339-261102-12021927-R"))
    assertEquals("Home 343", compactLauncherVersion("RELEASE-8.01.03.343-261102-12071722-R"))
    assertEquals("Home 344", compactLauncherVersion("RELEASE-8.01.03.344-261102-12221729-R"))
    assertEquals("Home 1029", compactLauncherVersion("RELEASE-8.01.03.1029-261123-12081903-R"))
    assertEquals("Home 1032", compactLauncherVersion("RELEASE-8.01.03.1032-261123-12102056-R"))
    assertEquals("Home 1036", compactLauncherVersion("RELEASE-8.01.03.1036-261123-12141725-R"))
    assertEquals("Home 1052", compactLauncherVersion("RELEASE-8.01.03.1052-261123-12221900-R"))
    assertEquals("Home 1383", compactLauncherVersion("RELEASE-8.01.03.1383-261215-12181020-R"))
    assertEquals("Home 1675", compactLauncherVersion("RELEASE-8.01.03.1675-261221-12281611-R"))
    assertEquals("OpenMiuiHome 1675", compactLauncherVersion("8.01.03.1675-open"))
  }

  @Test fun openMiuiHomeVcsRevisionAppearsInBuildInfoAndEnvironmentReport() {
    val apk = File.createTempFile("open-home-1675", ".apk")
    try {
      ZipOutputStream(apk.outputStream()).use { zip ->
        zip.putNextEntry(ZipEntry("META-INF/version-control-info.textproto"))
        zip.write(
          """
          repositories {
            system: GIT
            revision: "e27f89fdb357985adeb0685531e052d7d478e3f2"
          }
          """.trimIndent().toByteArray(),
        )
        zip.closeEntry()
      }
      val parsed = LauncherBuildVersions.read(apk.path)
      assertNull(parsed.launcherRevision)
      assertEquals("e27f89f", parsed.vcsRevision)

      val report = formatEnvironmentReport(
        appName = "KeiHome",
        moduleVersion = "1.25.0 (125001619)",
        packageName = "os.kei.hyper.home",
        details = AboutDeviceDetails(
          marketName = "Xiaomi 17 Pro",
          launcherVersion = "8.01.03.1675-open",
          rustVersion = null,
          launcherPackage = "com.miui.home",
          launcherBuild = parsed,
          launcherVersionCode = 801031675L,
          launcherCompileSdk = 37,
        ),
        deviceCodename = "hongkong",
        deviceModel = "M610BB",
        systemBuild = "OS4.0.100.4.XFRCNXM",
        androidRelease = "17",
        androidSdk = 37,
      )
      assertTrue(report.contains("Launcher revision: e27f89f"))
      assertTrue(!report.contains("HyperLauncher: e27f89f"))
    } finally {
      apk.delete()
    }
  }

  @Test fun buildExtractionUsesDigitBoundariesRatherThanTruncatingLongNumbers() {
    assertEquals("Home 8593", compactLauncherVersion("4.39.0.8593-20261111"))
    assertEquals("Home 12345", compactLauncherVersion("release-12345"))
    assertNull(compactLauncherVersion("release-123456-20261111"))
  }

  @Test fun aShortNumericVersionIsUsefulWithoutABuildToken() {
    assertEquals("Home 4.39.0", compactLauncherVersion("4.39.0"))
    assertEquals("Home 6.1", compactLauncherVersion(" 6.1 "))
  }

  @Test fun unknownOrLongUnstructuredVersionsNeverBecomeAGiantPill() {
    for (value in listOf(null, "", "  ", "unknown", "RELEASE", "vendor-release-with-no-build".repeat(20),
      "4.39.0.12.12.12.12", "123456789")) {
      assertNull(value, compactLauncherVersion(value))
    }
  }

  @Test fun anArbitrarilyLongVersionWithABuildStillProducesAShortLabel() {
    val version = "very-long-vendor-release-".repeat(50) + "9239"
    assertEquals("Home 9239", compactLauncherVersion(version))
  }
}
