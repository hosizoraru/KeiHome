package os.kei.hyper.home.xposed

import io.github.libxposed.api.XposedInterface
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.iconpack.IconBuildInventory

class ThemeSupersededIconPrunerTest {
  private fun snapshot(
    localId: String,
    name: String? = "Pack",
    hash: String? = "1".repeat(40),
    hasNoStoreId: Boolean = true,
    inGrants: Boolean = true,
    keiHomeDescription: Boolean = true,
    buildSource: String? = null,
    lastModifiedMs: Long = 1_000L,
  ) = LocalIconSnapshot(
    localId = localId,
    name = name,
    hash = hash,
    hasNoStoreId = hasNoStoreId,
    inGrants = inGrants,
    keiHomeDescription = keiHomeDescription,
    buildSource = buildSource,
    lastModifiedMs = lastModifiedMs,
  )

  @Test fun planPreservesNonKeiHomeStoreAndThirdPartyPacks() {
    val storePack = snapshot(
      localId = "store-1",
      name = "完美图标补全计划 · HyperOS4.zip",
      hasNoStoreId = false,
      inGrants = false,
      keiHomeDescription = false,
      buildSource = null,
      lastModifiedMs = 100L,
    )
    val userThirdParty = snapshot(
      localId = "third-party-1",
      name = "完美图标补全计划 · HyperOS4.zip",
      hasNoStoreId = true,
      inGrants = false,
      keiHomeDescription = false,
      buildSource = null,
      lastModifiedMs = 100L,
    )
    val keiHomeNew = snapshot(
      localId = "keihome-new",
      name = "完美图标补全计划 · HyperOS4.zip",
      buildSource = "a".repeat(64) + ":system-fallback-v6:DEFAULT\nimported",
      lastModifiedMs = 500L,
    )
    val plan = ThemeSupersededIconPruner.plan(
      snapshots = listOf(storePack, userThirdParty, keiHomeNew),
      protectedLocalIds = setOf("keihome-new"),
    )
    assertTrue(plan.deleteLocalIds.isEmpty())
    assertEquals(setOf("store-1", "third-party-1", "keihome-new"), plan.existingLocalIds)
  }

  @Test fun planTwoPhaseLifecycleProtectsActiveAndNewThenDeletesOldAfterApply() {
    val build = "b".repeat(64) + ":system-fallback-v6:DEFAULT\nimported"
    val oldest = snapshot("id-old-1", "HyperOS4.zip", hash = "1".repeat(40), buildSource = build, lastModifiedMs = 100L)
    val active = snapshot("id-active", "HyperOS4.zip", hash = "2".repeat(40), buildSource = build, lastModifiedMs = 200L)
    val fresh = snapshot("id-fresh", "HyperOS4.zip", hash = "3".repeat(40), buildSource = build, lastModifiedMs = 300L)

    // Phase 1 (post-import, before apply): both active and fresh are protected; oldest is deleted immediately.
    val phase1 = ThemeSupersededIconPruner.plan(
      snapshots = listOf(oldest, active, fresh),
      protectedLocalIds = setOf("id-active", "id-fresh"),
      activeHash = "2".repeat(40),
    )
    assertEquals(listOf("id-old-1"), phase1.deleteLocalIds)

    // Phase 2 (post-apply): fresh is now active; previous active is deleted cleanly.
    val phase2 = ThemeSupersededIconPruner.plan(
      snapshots = listOf(active, fresh),
      protectedLocalIds = setOf("id-fresh"),
      activeHash = "3".repeat(40),
    )
    assertEquals(listOf("id-active"), phase2.deleteLocalIds)
  }

  @Test fun planDeduplicatesPandoraRealWorldScenarioKeepingDistinctPacks() {
    val hyperOs4Src = "b331abc6" + "0".repeat(56) + ":system-fallback-v6:DEFAULT\nimported"
    val hyperSrc = "932f2d64" + "0".repeat(56) + ":system-fallback-v6:DEFAULT\nimported"
    val basePerfectSrc = "e0013c56" + "0".repeat(56) + ":system-fallback-v6:DEFAULT\nimported"
    val colorOsSrc = "coloros:classic:SYSTEM:64b42586:system-fallback-v6:DEFAULT\nbuiltin"

    val items = listOf(
      snapshot("b512947e", "完美图标补全计划 · HyperOS4.zip", hash = "a".repeat(40), buildSource = hyperOs4Src, lastModifiedMs = 700L),
      snapshot("d964d845", "完美图标补全计划 · HyperOS4.zip", hash = "b".repeat(40), buildSource = hyperOs4Src, lastModifiedMs = 600L),
      snapshot("d6fb7781", "完美图标补全计划 · Hyper.zip", hash = "c".repeat(40), buildSource = hyperSrc, lastModifiedMs = 500L),
      snapshot("5ccb37fc", "完美图标补全计划 · Hyper.zip", hash = "d".repeat(40), buildSource = hyperSrc, lastModifiedMs = 400L),
      snapshot("e5ba7df2", "完美图标补全计划 · Hyper.zip", hash = "e".repeat(40), buildSource = hyperSrc, lastModifiedMs = 300L),
      snapshot("bc39048e", "完美图标补全计划", hash = "f".repeat(40), buildSource = basePerfectSrc, lastModifiedMs = 200L),
      snapshot("1402d6b8", "ColorOS · 经典 · ART+", hash = "9".repeat(40), buildSource = colorOsSrc, lastModifiedMs = 100L),
    )
    val plan = ThemeSupersededIconPruner.plan(
      snapshots = items,
      protectedLocalIds = setOf("b512947e"),
      activeHash = "a".repeat(40),
    )
    assertEquals(setOf("d964d845", "5ccb37fc", "e5ba7df2"), plan.deleteLocalIds.toSet())
    val survivors = plan.existingLocalIds - plan.deleteLocalIds.toSet()
    assertEquals(setOf("b512947e", "d6fb7781", "bc39048e", "1402d6b8"), survivors)
  }

  @Test fun planMergesRegeneratedPerfectPackByTitleColorOsByStyleAndInstalledApkByPackage() {
    val perfectOld = snapshot(
      localId = "perfect-old",
      name = "完美图标补全计划 · HyperOS4.zip",
      hash = "1".repeat(40),
      buildSource = "a".repeat(64) + ":system-fallback-v6:DEFAULT\nimported",
      lastModifiedMs = 100L,
    )
    val perfectRegenerated = snapshot(
      localId = "perfect-new",
      name = "完美图标补全计划 · HyperOS4.zip",
      hash = "2".repeat(40),
      buildSource = "b".repeat(64) + ":system-fallback-v6:DEFAULT\nimported",
      lastModifiedMs = 200L,
    )
    val colorOsClassicOld = snapshot(
      localId = "cos-classic-old",
      name = "ColorOS · 经典",
      hash = "3".repeat(40),
      buildSource = "coloros:classic:SYSTEM:1111:system-fallback-v6:DEFAULT\nbuiltin",
      lastModifiedMs = 100L,
    )
    val colorOsClassicArt = snapshot(
      localId = "cos-classic-art",
      name = "ColorOS · 经典 · ART+",
      hash = "4".repeat(40),
      buildSource = "coloros:classic:DARK:2222:system-fallback-v6:DEFAULT\nbuiltin",
      lastModifiedMs = 200L,
    )
    val colorOsInspiration = snapshot(
      localId = "cos-insp",
      name = "ColorOS · 灵感",
      hash = "5".repeat(40),
      buildSource = "coloros:inspiration:SYSTEM:3333:system-fallback-v6:DEFAULT\nbuiltin",
      lastModifiedMs = 150L,
    )
    val apkOld = snapshot(
      localId = "apk-old",
      name = "Pure Icons v1",
      hash = "6".repeat(40),
      buildSource = "installed:com.example.pure:system-fallback-v6:DEFAULT\ncom.example.pure:1:100",
      lastModifiedMs = 100L,
    )
    val apkNew = snapshot(
      localId = "apk-new",
      name = "Pure Icons v2",
      hash = "7".repeat(40),
      buildSource = "installed:com.example.pure:system-fallback-v6:DEFAULT\ncom.example.pure:2:200",
      lastModifiedMs = 200L,
    )

    val plan = ThemeSupersededIconPruner.plan(
      snapshots = listOf(
        perfectOld, perfectRegenerated,
        colorOsClassicOld, colorOsClassicArt, colorOsInspiration,
        apkOld, apkNew,
      ),
      protectedLocalIds = setOf("perfect-new"),
    )
    assertEquals(setOf("perfect-old", "cos-classic-old", "apk-old"), plan.deleteLocalIds.toSet())
  }

  @Test fun mrmDescriptionBuildSourceAndPendingPruneParsersValidateFormat() {
    val keiHomeMrm = """{"titles":{"fallback":"完美图标"},"descriptions":{"fallback":"Local icon import by KeiHome. Artwork: 完美图标."}}"""
    val foreignMrm = """{"titles":{"fallback":"Other"},"descriptions":{"fallback":"Downloaded from Mi Store"}}"""
    assertTrue(ThemeSupersededIconPruner.hasKeiHomeMrmDescription(keiHomeMrm))
    assertEquals("完美图标", ThemeSupersededIconPruner.readMrmTitle(keiHomeMrm))
    assertFalse(ThemeSupersededIconPruner.hasKeiHomeMrmDescription(foreignMrm))

    val tmpZip = Files.createTempFile("keihome-pruner-", ".mrc").toFile()
    try {
      ZipOutputStream(tmpZip.outputStream()).use { zos ->
        zos.putNextEntry(ZipEntry(IconBuildInventory.SOURCE_PATH))
        zos.write("installed:com.example.pack:system-fallback-v6:DEFAULT\ncom.example.pack:1:100".toByteArray())
        zos.closeEntry()
      }
      assertEquals(
        "installed:com.example.pack:system-fallback-v6:DEFAULT\ncom.example.pack:1:100",
        ThemeSupersededIconPruner.readBuildSourceFromArchive(tmpZip),
      )
    } finally {
      tmpZip.delete()
    }

    val pending = PendingPostApplyPrune("local-new", "local-old", 1_700_000_000_000L)
    assertEquals(pending, PendingPostApplyPrune.decode(pending.encode()))
    val noPrev = PendingPostApplyPrune("local-new", null, 1_700_000_000_000L)
    assertEquals(noPrev, PendingPostApplyPrune.decode(noPrev.encode()))
    assertNull(PendingPostApplyPrune.decode("{}"))
  }

  @Test fun convertedIconApprovalsPruneRemovesDeletedAndOrphansWhileKeepingProtected() {
    val g1 = sampleGrant("local-1", "1")
    val g2 = sampleGrant("local-2", "2")
    val g3 = sampleGrant("local-3", "3")
    val persisted = mutableMapOf("local-1" to g1, "local-2" to g2, "local-3" to g3)
    val approvals = ConvertedIconApprovals()
    approvals.load { persisted.toMap() }
    assertEquals(3, approvals.entries().size)

    val removed = approvals.prune(
      keep = { grant -> grant.localId == "local-2" },
      read = { persisted.toMap() },
      persist = { updated ->
        persisted.clear()
        persisted.putAll(updated)
      },
    )
    assertEquals(2, removed)
    assertEquals(setOf("local-2"), persisted.keys)
    assertNotNull(approvals.entry("local-2"))
    assertNull(approvals.entry("local-1"))
    assertNull(approvals.entry("local-3"))
  }

  @Test fun convertedIconRuntimePruneStaleRegistrationsProtectsActiveStaticCopyAndItsPrimary() {
    val activeDarkSha = "d".repeat(64)
    val activePrimarySha = "a".repeat(64)
    val stalePrimarySha = "b".repeat(64)
    val orphanPrimarySha = "c".repeat(64)

    val activeReg = sampleRegistration("00000000-0000-0000-0000-000000000001", "local-active", activePrimarySha)
    val staleReg = sampleRegistration("00000000-0000-0000-0000-000000000002", "local-stale", stalePrimarySha)
    val orphanReg = sampleRegistration("00000000-0000-0000-0000-000000000003", "local-orphan", orphanPrimarySha)

    val storedRegs = mutableListOf(activeReg, staleReg, orphanReg)
    val storedVariants = mutableListOf(
      ConvertedAppearanceVariants(activePrimarySha, "e".repeat(64), activeDarkSha),
      ConvertedAppearanceVariants(stalePrimarySha, "f".repeat(64), "9".repeat(64)),
    )

    val fakeXposed = Proxy.newProxyInstance(
      XposedInterface::class.java.classLoader,
      arrayOf(XposedInterface::class.java),
    ) { _, _, _ -> null } as XposedInterface

    val activeFile = Files.createTempFile("keihome-active-icons-", ".zip").toFile()
    try {
      activeFile.writeBytes(byteArrayOf(1, 2, 3, 4))
      val runtime = ConvertedIconRuntime(
        xposed = fakeXposed,
        storage = object : ConvertedIconValidationStorage {
          override fun read(): List<ConvertedIconValidationRegistration> = storedRegs.toList()
          override fun write(values: Collection<ConvertedIconValidationRegistration>) {
            storedRegs.clear()
            storedRegs.addAll(values)
          }
        },
        hashIcons = { activeDarkSha },
        appearanceStorage = object : ConvertedAppearanceVariantStorage {
          override fun read(): List<ConvertedAppearanceVariants> = storedVariants.toList()
          override fun write(values: List<ConvertedAppearanceVariants>) {
            storedVariants.clear()
            storedVariants.addAll(values)
          }
        },
      )
      runtime.loadRegistrations()
      runtime.loadAppearanceVariants()

      // Even if local-active was mistakenly passed in deletedLocalIds, activeFile's SHA-256 matches
      // activeDarkSha -> its primary registration and appearance variant MUST be protected!
      val removed = runtime.pruneStaleRegistrations(
        deletedLocalIds = setOf("local-active", "local-stale"),
        existingLocalIds = setOf("local-active"),
        protectedLocalIds = emptySet(),
        activeIconsPath = activeFile.path,
      )
      assertEquals(2, removed)
      assertEquals(listOf("local-active"), storedRegs.map { it.localId })
      assertEquals(listOf(activePrimarySha), storedVariants.map { it.primary })
    } finally {
      activeFile.delete()
    }
  }

  private fun sampleGrant(localId: String, hexDigit: String) = ConvertedIconGrant(
    proof = ConvertedIconArchive.Proof(
      origin = ConvertedIconArchive.LOCAL_NATIVE,
      archive = ConvertedIconArchive.Digests(hexDigit.repeat(40), hexDigit.repeat(64)),
      icons = ConvertedIconArchive.Digests(hexDigit.repeat(40), hexDigit.repeat(64)),
    ),
    localId = localId,
    parentLocalId = "parent-$localId",
  )

  private fun sampleRegistration(token: String, localId: String, iconsSha256: String) =
    ConvertedIconValidationRegistration(
      token = token,
      userId = 0,
      localId = localId,
      proof = ConvertedIconArchive.Proof(
        origin = ConvertedIconArchive.LOCAL_NATIVE,
        archive = ConvertedIconArchive.Digests("1".repeat(40), "2".repeat(64)),
        icons = ConvertedIconArchive.Digests("3".repeat(40), iconsSha256),
      ),
    )

  @Test fun themeBridgeDispatcherRejectsRawDeleteOpcodeNonSystemUidAndRetiredGate() {
    val unsafe = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as sun.misc.Unsafe
    val fakeParcel = unsafe.allocateInstance(android.os.Parcel::class.java) as android.os.Parcel
    val fakeContext = unsafe.allocateInstance(android.content.ContextWrapper::class.java) as android.content.Context
    val fakeNative = Proxy.newProxyInstance(
      android.os.IBinder::class.java.classLoader,
      arrayOf(android.os.IBinder::class.java),
    ) { _, _, _ -> false } as android.os.IBinder

    val gate = ThemeIconImportGate(isMainThread = { false })
    var callerUid = ThemeBridgeDispatcher.SYSTEM_UID
    val dispatcher = ThemeBridgeDispatcher(
      gate = gate,
      isGrantsReady = { true },
      registerConverted = { _, _, _, _ -> },
      registeredContent = { _, _, _ -> File("/dev/null") },
      authorizeAutoApply = { _, _, _ -> false },
      appearance = { error("unused") },
      log = { _, _, _ -> },
      callingUid = { callerUid },
    )

    // Raw native deleteResources opcode 6 must NEVER be directly exposed over the bridge.
    org.junit.Assert.assertThrows(SecurityException::class.java) {
      dispatcher.dispatch(fakeNative, fakeContext, ThemeSupersededIconPruner.DELETE_RESOURCES_OPCODE, fakeParcel, fakeParcel, 0)
    }

    // Non-system UID must be rejected on PRUNE_SUPERSEDED_ICONS.
    callerUid = 10_123
    org.junit.Assert.assertThrows(SecurityException::class.java) {
      dispatcher.dispatch(fakeNative, fakeContext, ThemeIconImportRuntime.PRUNE_SUPERSEDED_ICONS, fakeParcel, fakeParcel, 0)
    }

    // Retired gate must reject PRUNE_SUPERSEDED_ICONS even for SYSTEM_UID.
    callerUid = ThemeBridgeDispatcher.SYSTEM_UID
    assertTrue(gate.retire {})
    org.junit.Assert.assertThrows(SecurityException::class.java) {
      dispatcher.dispatch(fakeNative, fakeContext, ThemeIconImportRuntime.PRUNE_SUPERSEDED_ICONS, fakeParcel, fakeParcel, 0)
    }
  }
}
