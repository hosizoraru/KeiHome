package os.kei.hyper.home.data

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.util.AtomicFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tencent.mmkv.MMKV
import io.github.libxposed.service.HookedTarget
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import os.kei.hyper.home.status.FrameworkSnapshot
import os.kei.hyper.home.status.FrameworkTarget

@RunWith(AndroidJUnit4::class)
class LocalStoragePersistenceDeviceTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  @Test fun logPreferenceMigrationRetainsLaterMmkvChoiceAfterReopen() {
    val id = "logs_probe_${UUID.randomUUID()}"
    val legacy = context.getSharedPreferences(id, 0)
    legacy.edit().putString("level", "WARN").commit()
    try {
      val first = AppLocalStorage.migrate(context, id, id)
      assertEquals("WARN", first.getString("level", null))
      assertTrue(first.encode("level", "DEBUG"))
      first.sync()
      first.close()
      legacy.edit().putString("level", "ERROR").commit()
      val reopened = AppLocalStorage.migrate(context, id, id)
      assertEquals("DEBUG", reopened.getString("level", null))
      assertEquals("ERROR", legacy.getString("level", null))
    } finally {
      AppLocalStorage.open(context, id).close()
      MMKV.removeStorage(id)
      context.deleteSharedPreferences(id)
    }
  }

  @Test fun migratesTypedValuesOnceAndKeepsSubsequentChoicesAfterReopen() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val name = "mmkv_migration_probe_${UUID.randomUUID()}"
    val legacy = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    val set = setOf("day", "night", "材料")
    assertTrue(legacy.edit().putBoolean("auto_apply_icons", false).putInt("browser_sort", 3)
      .putLong("large", Long.MAX_VALUE).putFloat("ratio", 1.25f).putString("color_os_style", "pebble")
      .putString("unicode", "灵感").putStringSet("set", set).commit())
    var store: MMKV? = null
    try {
      store = AppDisplayStorage.open(context, name, name)
      assertEquals(false, store.getBoolean("auto_apply_icons", true))
      assertEquals(3, store.getInt("browser_sort", -1))
      assertEquals(Long.MAX_VALUE, store.getLong("large", 0))
      assertEquals(1.25f, store.getFloat("ratio", 0f), 0f)
      assertEquals("pebble", store.getString("color_os_style", null))
      assertEquals("灵感", store.getString("unicode", null))
      assertEquals(set, store.getStringSet("set", null))
      store.encode("color_os_style", "classic")
      store.sync()
      store.close()
      store = null
      assertTrue(legacy.edit().putString("color_os_style", "outdated").commit())
      store = AppDisplayStorage.open(context, name, name)
      assertEquals("classic", store.getString("color_os_style", null))
      assertEquals("outdated", legacy.getString("color_os_style", null))
    } finally {
      store?.close()
      MMKV.removeStorage(name)
      context.deleteSharedPreferences(name)
    }
  }

  private fun withIsolatedMmkvStore(block: (String) -> Unit) {
    val id = "onboarding_test_${UUID.randomUUID()}"
    try { block(id) } finally {
      AppLocalStorage.open(context, id).close()
      MMKV.removeStorage(id)
    }
  }

  @Test fun freshProgressResumesAndCompletionSurvivesAnotherInstance() = withIsolatedMmkvStore { id ->
    val before = AppPreferences.get(context).state.value
    val fresh = OnboardingPreferences(context, id, existingConfiguration = false)
    assertEquals(0, fresh.state.value)
    fresh.visit(3)
    assertEquals(3, OnboardingPreferences(context, id, existingConfiguration = true).state.value)
    fresh.complete()
    fresh.visit(2)
    assertEquals(OnboardingPreferences.COMPLETE,
      OnboardingPreferences(context, id, existingConfiguration = false).state.value)
    assertEquals(before, AppPreferences.get(context).state.value)
  }

  @Test fun bootstrapDistinguishesFreshAndExistingMmkvOrLegacyXml() {
    val root = File(context.cacheDir, "onboarding_bootstrap_${UUID.randomUUID()}")
    val probe = object : ContextWrapper(context) {
      override fun getFilesDir() = File(root, "files")
      override fun getApplicationInfo() = ApplicationInfo(context.applicationInfo).apply { dataDir = root.path }
    }
    try {
      withIsolatedMmkvStore { id -> assertEquals(0, OnboardingPreferences(probe, id).state.value) }
      val mmkv = File(probe.filesDir, "mmkv/app_display_v1")
      mmkv.parentFile!!.mkdirs()
      mmkv.writeText("existing")
      withIsolatedMmkvStore { id -> assertEquals(OnboardingPreferences.COMPLETE, OnboardingPreferences(probe, id).state.value) }
      mmkv.delete()
      val xml = File(root, "shared_prefs/app_display.xml")
      xml.parentFile!!.mkdirs()
      xml.writeText("<map/>")
      withIsolatedMmkvStore { id -> assertEquals(OnboardingPreferences.COMPLETE, OnboardingPreferences(probe, id).state.value) }
    } finally { root.deleteRecursively() }
  }

  @Test fun malformedStoredProgressReturnsToWelcomeAndRejectsInvalidVisits() = withIsolatedMmkvStore { id ->
    AppLocalStorage.open(context, id).encode("progress_v1", Int.MAX_VALUE)
    val store = OnboardingPreferences(context, id, existingConfiguration = true)
    assertEquals(0, store.state.value)
    assertThrows(IllegalArgumentException::class.java) { store.visit(-1) }
    assertThrows(IllegalArgumentException::class.java) { store.visit(OnboardingPreferences.PAGE_COUNT) }
  }

  @Test fun pageRevisionIsDurableAcrossNewPreferenceInstancesAndIgnoresLegacyCompactChoice() =
    withIsolatedMmkvStore { storageId ->
      val storage = AppLocalStorage.open(context, storageId)
      val revision = PackGuidancePreferences.CURRENT_REVISION
      storage.encode("compact_pack_hints", false)
      PackGuidancePreferences(context, storageId).markSeen(PackGuidancePage.APPLE, revision - 1)
      val reopened = PackGuidancePreferences(context, storageId)
      assertFalse(reopened.hasSeen(PackGuidancePage.APPLE))
      reopened.markSeen(PackGuidancePage.APPLE)
      assertTrue(PackGuidancePreferences(context, storageId).hasSeen(PackGuidancePage.APPLE))
      assertFalse(PackGuidancePreferences(context, storageId).hasSeen(PackGuidancePage.PERFECT))
      assertFalse(storage.decodeBool("compact_pack_hints", true))
      storage.encode("compact_pack_hints", true)
      assertTrue(PackGuidancePreferences(context, storageId).hasSeen(PackGuidancePage.APPLE))
      assertFalse(PackGuidancePreferences(context, storageId).hasSeen(PackGuidancePage.IMPORTED))
    }

  private val scoped = FrameworkSnapshot("Test", 102, true, null, null)

  private fun withIsolatedActivationStore(block: (String) -> Unit) {
    val id = "activation_test_${UUID.randomUUID()}"
    try { block(id) } finally { AtomicFile(File(context.noBackupFilesDir, id)).delete() }
  }

  @Test fun skipAndProcessRecreationDoNotCompleteButRealBootChangeDoes() = withIsolatedActivationStore { id -> runBlocking {
    val first = InitialActivationPreferences(context, id) { 42 }
    first.observe(scoped)
    assertEquals(InitialActivationStatus.REBOOT_REQUIRED, first.state.value)
    val guideId = "${id}_guide"
    try {
      OnboardingPreferences(context, guideId, existingConfiguration = false).complete()
      val restored = InitialActivationPreferences(context, id) { 42 }
      restored.observe(scoped)
      assertEquals(InitialActivationStatus.REBOOT_REQUIRED, restored.state.value)
      val rebooted = InitialActivationPreferences(context, id) { 43 }
      rebooted.observe(null)
      assertEquals(InitialActivationStatus.COMPLETE, rebooted.state.value)
      val upgraded = InitialActivationPreferences(context, id) { null }
      upgraded.observe(scoped)
      assertEquals(InitialActivationStatus.COMPLETE, upgraded.state.value)
    } finally {
      AppLocalStorage.open(context, guideId).close()
      com.tencent.mmkv.MMKV.removeStorage(guideId)
    }
  } }

  @Test fun alreadyLoadedOlderGenerationDoesNotAskExistingUsersToReboot() = withIsolatedActivationStore { id -> runBlocking {
    val preferences = InitialActivationPreferences(context, id) { null }
    preferences.observe(scoped.copy(target = FrameworkTarget(HookedTarget.State.STALE, 109000394)))
    assertEquals(InitialActivationStatus.COMPLETE, preferences.state.value)
  } }

  @Test fun unknownBootAndFailedTargetDoNotClaimARebootWasObserved() = withIsolatedActivationStore { id -> runBlocking {
    val unknown = InitialActivationPreferences(context, id) { null }
    unknown.observe(scoped.copy(target = FrameworkTarget(HookedTarget.State.FAILED, 109000394)))
    assertEquals(InitialActivationStatus.UNKNOWN, unknown.state.value)
    val known = InitialActivationPreferences(context, id) { 42 }
    known.observe(scoped)
    assertEquals(InitialActivationStatus.REBOOT_REQUIRED, known.state.value)
  } }

  @Test fun rebootsBeforeScopeAuthorizationDoNotFulfilFirstActivation() = withIsolatedActivationStore { id -> runBlocking {
    InitialActivationPreferences(context, id) { 42 }.observe(scoped.copy(systemInScope = false))
    val beforeGrant = InitialActivationPreferences(context, id) { 43 }
    beforeGrant.observe(scoped)
    assertEquals(InitialActivationStatus.REBOOT_REQUIRED, beforeGrant.state.value)
    val afterGrant = InitialActivationPreferences(context, id) { 44 }
    afterGrant.observe(null)
    assertEquals(InitialActivationStatus.COMPLETE, afterGrant.state.value)
  } }

  @Test fun nativeUpgradeNoticePersistsIndependentlyFromReadingNotes() {
    val id = "release_notes_test_${UUID.randomUUID()}"
    try {
      ReleaseNotesPreferences(context, id, "1.10.0", false)
      val upgrade = ReleaseNotesPreferences(context, id, "1.11.0", true)
      assertEquals("1.11.0", upgrade.state.value.restartReminderVersion)
      upgrade.acknowledge()
      val reopened = ReleaseNotesPreferences(context, id, "1.11.0+g1234567.b9999", true)
      assertEquals("", reopened.state.value.pendingVersion)
      assertEquals("1.11.0", reopened.state.value.restartReminderVersion)
      reopened.acknowledgeRestart("1.11.0")
      assertEquals("", ReleaseNotesPreferences(context, id, "1.11.0", true).state.value.restartReminderVersion)
    } finally {
      AppLocalStorage.open(context, id).close()
      MMKV.removeStorage(id)
    }
  }

  @Test fun pendingUpgradeAndAcknowledgmentSurviveReopeningWithoutChangingAppSettings() {
    val id = "release_notes_test_${UUID.randomUUID()}"
    val before = AppPreferences.get(context).state.value
    fun store(version: String, updated: Boolean) = ReleaseNotesPreferences(
      context, id, version, updated, listOf("1.6.0", "1.5.0", "1.4.0"),
    )
    try {
      assertTrue(store("1.4.0", false).state.value.pendingVersions.isEmpty())
      val updated = store("1.7.0", true)
      assertEquals(listOf("1.6.0", "1.5.0"), updated.state.value.pendingVersions)
      assertEquals(updated.state.value, store("1.7.0", true).state.value)
      updated.acknowledge()
      assertEquals("", store("1.7.0", true).state.value.pendingVersion)
      assertEquals("", store("1.7.0+g7654321.b9999", true).state.value.pendingVersion)
      assertEquals(before, AppPreferences.get(context).state.value)
    } finally {
      AppLocalStorage.open(context, id).close()
      MMKV.removeStorage(id)
    }
  }

  @Test fun unfinishedGuideSuppressesOnlyLegacyBootstrapButPreservesKnownPrefixChanges() {
    val id = "release_notes_test_${UUID.randomUUID()}"
    try {
      fun store(version: String, updated: Boolean) = ReleaseNotesPreferences(
        context, id, version, updated, allowLegacyUpgrade = false,
      )
      assertEquals("", store("1.6.0", true).state.value.pendingVersion)
      assertEquals("1.7.0", store("1.7.0", true).state.value.pendingVersion)
      assertEquals("1.7.0", store("1.7.0+g1234567.b9999", true).state.value.pendingVersion)
    } finally {
      AppLocalStorage.open(context, id).close()
      MMKV.removeStorage(id)
    }
  }

  @Test fun release19UpgradeAcknowledgesOnceWhileFreshInstallSkipsChangelog() {
    val storageId = "release_notes_test_${UUID.randomUUID()}"
    val freshId = "release_notes_test_${UUID.randomUUID()}"
    val before = AppPreferences.get(context).state.value
    try {
      ReleaseNotesPreferences(context, storageId, "1.8.0", updatedInstallation = false)
      val upgrade = ReleaseNotesPreferences(context, storageId, "1.9.0+g1234567.b0001", updatedInstallation = true)
      assertEquals(listOf("1.9.0"), upgrade.state.value.pendingVersions)
      assertEquals("1.9.0", ReleaseNotesPreferences(context, storageId, "1.9.0+g1234567.b0002", true).state.value.pendingVersion)
      upgrade.acknowledge()
      assertEquals("", ReleaseNotesPreferences(context, storageId, "1.9.0+g7654321.b9999", true).state.value.pendingVersion)
      val fresh = ReleaseNotesPreferences(context, freshId, "1.9.0", updatedInstallation = false,
        allowLegacyUpgrade = false).state.value
      assertEquals("1.9.0", fresh.readThrough)
      assertEquals("", fresh.pendingVersion)
      assertEquals(before, AppPreferences.get(context).state.value)
    } finally {
      for (id in listOf(storageId, freshId)) {
        AppLocalStorage.open(context, id).close()
        MMKV.removeStorage(id)
      }
    }
  }
}
