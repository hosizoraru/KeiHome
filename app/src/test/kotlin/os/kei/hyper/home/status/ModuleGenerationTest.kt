package os.kei.hyper.home.status

import io.github.libxposed.service.HookedTarget.State
import io.github.libxposed.service.HotReloadResult.Status
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.xposed.isTransientRuntimeAuthorityFailure
import os.kei.hyper.home.xposed.ownsReloadableJava
import os.kei.hyper.home.xposed.isPassiveSystemWorker
import os.kei.hyper.home.xposed.supportsRetiredCollectionHint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleGenerationTest {
  private val currentVersion = BuildConfig.VERSION_CODE.toLong()

  @Test fun activeJavaOwnersMatchTheStaticScope() {
    for (process in listOf("com.miui.securitycenter", "com.miui.securitycenter:ui", "tv.danmaku.bili",
      "com.android.settings", "com.android.systemui", "com.android.thememanager", "com.android.intentresolver"))
      assertTrue(process, ownsReloadableJava(process, 10324))
    for (process in listOf("com.miui.securitycenter:cache", "com.miui.securitycenter:remote",
      "com.miui.securitycenter.cache", "com.miui.securitycenter.bootaware",
      "com.miui.securitycenter.remote", "com.miui.securitycenter.power",
      "com.miui.securitycenter.uniauth", "com.android.thememanager.aiicon",
      "com.android.settings:provider", "com.android.settings:remote",
      "tv.danmaku.bili:download", "tv.danmaku.bili:web", "com.miui.home", "system:ui", "unrelated"))
      assertFalse(process, ownsReloadableJava(process, 1000))
    assertTrue(ownsReloadableJava("system", 1000))
    assertTrue(ownsReloadableJava("system_server", 1000))
    assertFalse(ownsReloadableJava("system", 10324))
  }

  @Test fun retiredCollectionHintsCoverQuietAppHostsAndSystemServer() {
    for (process in listOf("com.android.systemui", "com.android.settings", "com.android.thememanager",
      "com.miui.securitycenter", "com.miui.securitycenter:ui", "com.android.intentresolver:chooser"))
      assertTrue(process, supportsRetiredCollectionHint(process))
    for (process in listOf("system", "system_server"))
      assertTrue(process, supportsRetiredCollectionHint(process))
    for (process in listOf("", "tv.danmaku.bili", "tv.danmaku.bili:download"))
      assertFalse(process, supportsRetiredCollectionHint(process))
  }

  @Test fun passiveSystemWorkersRetireWithoutBecomingAutoRecoveryTargets() {
    for (process in listOf("com.miui.securitycenter:cache", "com.miui.securitycenter:remote",
      "com.miui.securitycenter.cache", "com.miui.securitycenter.bootaware",
      "com.miui.securitycenter.remote", "com.miui.securitycenter.power",
      "com.miui.securitycenter.uniauth")) {
      assertTrue(isPassiveSystemWorker(process, 1000))
      assertFalse(isPassiveSystemWorker(process, 10342))
      assertFalse(shouldRecoverJavaTarget(process, 1000, State.FAILED, 0))
    }
    for (process in listOf("system", "com.miui.home", "com.miui.securitycenter:ui", "tv.danmaku.bili"))
      assertFalse(isPassiveSystemWorker(process, 1000))
  }

  @Test fun transientRuntimeAuthorityFailureIsDetected() {
    assertTrue(isTransientRuntimeAuthorityFailure(IllegalArgumentException("Unknown authority os.kei.hyper.home.runtime")))
    assertFalse(isTransientRuntimeAuthorityFailure(IllegalArgumentException("Unsupported argument")))
    assertFalse(isTransientRuntimeAuthorityFailure(IllegalStateException("Unknown authority os.kei.hyper.home.runtime")))
  }

  @Test fun recoveryHonorsFrameworkState() {
    assertTrue(shouldRecoverTarget(State.FAILED))
    assertTrue(shouldRecoverTarget(State.STALE))
    assertFalse(shouldRecoverTarget(State.UP_TO_DATE))
    assertFalse(shouldRecoverTarget(State.RELOADING))
  }

  @Test fun recoverySkipsOptionalBilibiliInBackgroundAndDetectsStaleLoadedVersions() {
    assertTrue(shouldRecoverJavaTarget("system", 1000, State.STALE, userId = 0, currentVersion - 1, currentVersion))
    assertTrue(shouldRecoverJavaTarget("system", 1000, State.UP_TO_DATE, userId = 0, currentVersion - 1, currentVersion))
    assertFalse(shouldRecoverJavaTarget("system", 1000, State.UP_TO_DATE, userId = 0, currentVersion, currentVersion))
    assertTrue(shouldRecoverJavaTarget("com.android.thememanager", 10123, State.FAILED, userId = 0, currentVersion - 1, currentVersion))
    assertFalse(shouldRecoverJavaTarget("tv.danmaku.bili", 10346, State.STALE, userId = 0, currentVersion - 1, currentVersion))
    assertFalse(shouldRecoverJavaTarget("tv.danmaku.bili", 10346, State.FAILED, userId = 0, currentVersion - 1, currentVersion))
    assertFalse(shouldRecoverJavaTarget("tv.danmaku.bili:download", 10346, State.STALE, userId = 0, currentVersion - 1, currentVersion))
    assertFalse(shouldRecoverJavaTarget("tv.danmaku.bili:web", 10346, State.FAILED, userId = 0, currentVersion - 1, currentVersion))
    assertFalse(shouldRecoverJavaTarget("com.android.settings", 1010324, State.STALE, userId = 0, currentVersion - 1, currentVersion))
  }

  @Test fun retryPolicyOnlyRetriesUncertainCallbacksAndNullMessageRefusals() {
    assertTrue(shouldRetryHotReload(completed = false, status = null, message = null))
    assertTrue(shouldRetryHotReload(completed = true, status = Status.FAILED, message = null))
    assertFalse(shouldRetryHotReload(completed = true, status = Status.SUCCEEDED, message = null))
    assertFalse(shouldRetryHotReload(completed = true, status = Status.FAILED, message = "HookFailedError"))
    assertFalse(shouldRetryHotReload(completed = true, status = Status.UNSUPPORTED, message = null))
    assertFalse(shouldRetryHotReload(completed = true, status = Status.IN_PROGRESS, message = null))
    assertFalse(shouldRetryHotReload(completed = true, status = Status.PROCESS_DIED, message = null))
  }

  @Test fun recoveryBudgetSurvivesProcessRestartAndResetsForANewInstallation() {
    assertEquals(3, retriesForUpdate(100, 100, 3))
    assertEquals(0, retriesForUpdate(101, 100, 3))
  }

  @Test fun pendingTargetsTrackCoreHostsOnlyWhileBilibiliTracksSeparateHintFlag() {
    assertNull(pendingCoreTarget("tv.danmaku.bili", 10669, 10346, 0, State.RELOADING, currentVersion - 1, currentVersion))
    assertNull(pendingCoreTarget("tv.danmaku.bili:web", 1931, 10346, 0, State.FAILED, currentVersion - 1, currentVersion))
    assertNull(pendingCoreTarget("tv.danmaku.bili:download", 32472, 10346, 0, State.STALE, currentVersion - 1, currentVersion))
    assertNull(pendingCoreTarget("com.miui.securitycenter:cache", 900, 1000, 0, State.FAILED, currentVersion - 1, currentVersion))
    assertNull(pendingCoreTarget("com.miui.home", 800, 10149, 0, State.STALE, currentVersion - 1, currentVersion))
    assertNull(pendingCoreTarget("system", 3920, 1000, 0, State.UP_TO_DATE, currentVersion, currentVersion))

    val staleSystem = pendingCoreTarget("system", 3920, 1000, 0, State.UP_TO_DATE, currentVersion - 1, currentVersion)
    assertNotNull(staleSystem)
    assertEquals(State.STALE, staleSystem?.state)
    assertNotNull(pendingCoreTarget("com.android.systemui", 6355, 10235, 0, State.FAILED, currentVersion, currentVersion))

    assertTrue(isBilibiliTargetPending("tv.danmaku.bili", 10346, 0, State.FAILED, currentVersion - 1, currentVersion))
    assertTrue(isBilibiliTargetPending("tv.danmaku.bili:web", 10346, 0, State.RELOADING, currentVersion - 1, currentVersion))
    assertFalse(isBilibiliTargetPending("tv.danmaku.bili", 10346, 0, State.UP_TO_DATE, currentVersion, currentVersion))
    assertFalse(isBilibiliTargetPending("tv.danmaku.bili", 1010346, 0, State.FAILED, currentVersion - 1, currentVersion))
  }
}
