package os.kei.hyper.home.data

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LauncherSwitchStoreTest {
  private lateinit var tempRoot: File

  @Before
  fun setUp() {
    tempRoot = Files.createTempDirectory("keihome-switch-store").toFile()
    LauncherSwitchHandoffs.clearForTests()
  }

  @After
  fun tearDown() {
    LauncherSwitchHandoffs.clearForTests()
    tempRoot.deleteRecursively()
  }

  @Test
  fun streamWithSha256EnforcesMaxSizeAndComputesExactDigest() {
    val payload = "OpenMiuiHome-APK-Payload".toByteArray()
    val outFile = File(tempRoot, "sample.apk")
    val result = LauncherSwitchStore.streamWithSha256(ByteArrayInputStream(payload), outFile, 1024L)
    assertNotNull(result)
    assertEquals(payload.size.toLong(), result!!.first)
    assertEquals(LauncherSwitchStore.computeFileSha256(outFile), result.second)

    val rejected = LauncherSwitchStore.streamWithSha256(ByteArrayInputStream(payload), outFile, 4L)
    assertNull(rejected)
  }

  @Test
  fun journalPersistsLastSwitchedSlotAndExpiresStalePending() {
    LauncherSwitchStore.recordLastSwitched(tempRoot, LauncherSwitchSlot.OPEN_MIUI_HOME)
    LauncherSwitchStore.recordPending(
      tempRoot,
      PendingSwitchJournal("req-1", LauncherSwitchSlot.OPEN_MIUI_HOME, 801031383L, startedAtMs = 1_000L),
    )

    val fresh = LauncherSwitchStore.readSnapshot(tempRoot, nowWallMs = 5_000L)
    assertEquals(LauncherSwitchSlot.OPEN_MIUI_HOME, fresh.lastSwitchedSlot)
    assertEquals("req-1", fresh.pending?.requestId)

    val expired = LauncherSwitchStore.readSnapshot(tempRoot, nowWallMs = 200_000L)
    assertEquals(LauncherSwitchSlot.OPEN_MIUI_HOME, expired.lastSwitchedSlot)
    assertNull(expired.pending)

    LauncherSwitchStore.clearPending(tempRoot, "req-1")
    assertNull(LauncherSwitchStore.readSnapshot(tempRoot, nowWallMs = 5_000L).pending)
  }

  @Test
  fun completePendingPersistsTargetSlotOnSuccessAndPrunesStaleOtaCapturedStock() {
    LauncherSwitchStore.recordPending(
      tempRoot,
      PendingSwitchJournal("req-ok", LauncherSwitchSlot.OPEN_MIUI_HOME, 801031383L, startedAtMs = 1_000L),
    )
    LauncherSwitchStore.completePending(tempRoot, "req-ok", succeeded = true)
    val after = LauncherSwitchStore.readSnapshot(tempRoot, nowWallMs = 5_000L)
    assertEquals(LauncherSwitchSlot.OPEN_MIUI_HOME, after.lastSwitchedSlot)
    assertNull(after.pending)

    // Simulate a pre-OTA captured stock APK (v1052) when factory image upgraded to v1383.
    val apk = LauncherSwitchStore.slotApkFile(tempRoot, LauncherSwitchSlot.STOCK)
    apk.parentFile!!.mkdirs()
    apk.writeBytes(ByteArray(32) { 1 })
    val meta = CachedLauncherSlot(
      slot = LauncherSwitchSlot.STOCK,
      versionName = "8.01.03.1052",
      versionCode = 801031052L,
      sha256 = "a".repeat(64),
      sizeBytes = 32L,
      certSha256 = null,
      isOfficialOpenMiuiHomeCert = false,
      source = SlotSource.CAPTURED,
      updatedAtMs = 1_000L,
    )
    LauncherSwitchStore.slotMetaFile(tempRoot, LauncherSwitchSlot.STOCK)
      .writeText(LauncherSwitchStore.encodeSlotMeta(meta))
    assertNotNull(LauncherSwitchStore.readSlot(tempRoot, LauncherSwitchSlot.STOCK))

    assertTrue(LauncherSwitchStore.pruneStaleCapturedStock(tempRoot, 801031383L, factoryIsOpenMiuiHome = false))
    assertNull(LauncherSwitchStore.readSlot(tempRoot, LauncherSwitchSlot.STOCK))
  }

  @Test
  fun handoffTokensAreSingleUseBoundedAndRejectTraversal() {
    val slotApk = LauncherSwitchStore.slotApkFile(tempRoot, LauncherSwitchSlot.OPEN_MIUI_HOME)
    slotApk.parentFile!!.mkdirs()
    slotApk.writeText("fake-apk-bytes")

    val validToken = "0123456789abcdef0123456789abcdef"
    LauncherSwitchHandoffs.registerForTests(validToken, LauncherSwitchSlot.OPEN_MIUI_HOME, expiresAtElapsed = 10_000L)
    val resolved = LauncherSwitchHandoffs.resolveFile(tempRoot, validToken, nowElapsedMs = 5_000L)
    assertEquals(slotApk.canonicalFile, resolved)

    // Single-use: second resolution must fail.
    assertThrows(IllegalArgumentException::class.java) {
      LauncherSwitchHandoffs.resolveFile(tempRoot, validToken, nowElapsedMs = 5_000L)
    }

    // Expired token must fail.
    val expiredToken = "fedcba9876543210fedcba9876543210"
    LauncherSwitchHandoffs.registerForTests(expiredToken, LauncherSwitchSlot.OPEN_MIUI_HOME, expiresAtElapsed = 4_000L)
    assertThrows(IllegalArgumentException::class.java) {
      LauncherSwitchHandoffs.resolveFile(tempRoot, expiredToken, nowElapsedMs = 5_000L)
    }

    // Traversal / malformed tokens must fail.
    assertThrows(IllegalArgumentException::class.java) {
      LauncherSwitchHandoffs.resolveFile(tempRoot, "../escape", nowElapsedMs = 5_000L)
    }
    assertTrue(LauncherSwitchHandoffs.validToken(validToken))
  }

  @Test
  fun journalTracksBootCountToDistinguishRebootRevertFromSameBootOverwrite() {
    LauncherSwitchStore.recordLastSwitched(tempRoot, LauncherSwitchSlot.OPEN_MIUI_HOME, bootCount = 12)
    val snapshot = LauncherSwitchStore.readSnapshot(tempRoot, nowWallMs = 5_000L)
    assertEquals(12, snapshot.lastSwitchedBootCount)

    val openSlot = CachedLauncherSlot(
      slot = LauncherSwitchSlot.OPEN_MIUI_HOME,
      versionName = "8.01.03.1383-open",
      versionCode = 801031383L,
      sha256 = "b".repeat(64),
      sizeBytes = 7_000_000L,
      certSha256 = OPEN_MIUI_HOME_OFFICIAL_CERT_SHA256,
      isOfficialOpenMiuiHomeCert = true,
      source = SlotSource.IMPORTED,
      updatedAtMs = 1_000L,
    )
    val stockEnv = LauncherSwitchEnvironment(
      activeKind = LauncherEngineKind.STOCK_NATIVE,
      defaultHomePackage = MIUI_HOME_PACKAGE,
      currentVersionName = "RELEASE-8.01.03.1383",
      currentVersionCode = 801031383L,
      currentIsUpdatedSystemApp = true,
      currentHasSplits = false,
      factoryVersionName = "RELEASE-8.01.03.1032",
      factoryVersionCode = 801031032L,
      factoryIsOpenMiuiHome = false,
      factoryHasSplits = false,
      standalone = null,
    )
    val withSlot = snapshot.copy(openMiuiHomeSlot = openSlot)
    // Same boot count -> external overwrite, not reboot revert.
    assertFalse(LauncherSwitchStore.isRevertedAfterReboot(withSlot, stockEnv, currentBootCount = 12))
    // Incremented boot count -> genuine reboot revert.
    assertTrue(LauncherSwitchStore.isRevertedAfterReboot(withSlot, stockEnv, currentBootCount = 13))
    // Unknown legacy boot count -> conservatively surface reminder.
    assertTrue(LauncherSwitchStore.isRevertedAfterReboot(withSlot.copy(lastSwitchedBootCount = null), stockEnv, currentBootCount = 13))
  }

  @Test
  fun slotMetadataRoundTripsOptionalVcsRevisionWithBackwardCompatibility() {
    val withRev = CachedLauncherSlot(
      slot = LauncherSwitchSlot.OPEN_MIUI_HOME,
      versionName = "8.01.03.1675-open",
      versionCode = 801031675L,
      sha256 = "c".repeat(64),
      sizeBytes = 14_532_432L,
      certSha256 = OPEN_MIUI_HOME_OFFICIAL_CERT_SHA256,
      isOfficialOpenMiuiHomeCert = true,
      source = SlotSource.IMPORTED,
      updatedAtMs = 2_000L,
      vcsRevision = "e27f89f",
    )
    val decoded = LauncherSwitchStore.decodeSlotMeta(
      LauncherSwitchStore.encodeSlotMeta(withRev),
      LauncherSwitchSlot.OPEN_MIUI_HOME,
    )
    assertEquals(withRev, decoded)

    val withoutRev = withRev.copy(vcsRevision = null)
    val decodedLegacy = LauncherSwitchStore.decodeSlotMeta(
      LauncherSwitchStore.encodeSlotMeta(withoutRev),
      LauncherSwitchSlot.OPEN_MIUI_HOME,
    )
    assertEquals(withoutRev, decodedLegacy)
  }
}
