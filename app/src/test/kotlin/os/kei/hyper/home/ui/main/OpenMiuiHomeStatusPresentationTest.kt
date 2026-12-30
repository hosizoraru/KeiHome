package os.kei.hyper.home.ui.main

import io.github.libxposed.service.HookedTarget
import org.junit.Assert.assertEquals
import org.junit.Test
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.data.MIUI_HOME_PACKAGE
import os.kei.hyper.home.status.FrameworkSnapshot
import os.kei.hyper.home.status.FrameworkTarget
import os.kei.hyper.home.status.NativeRuntimeState
import os.kei.hyper.home.status.RuntimeStatusReport
import os.kei.hyper.home.status.RuntimeStatusUiState

class OpenMiuiHomeStatusPresentationTest {
  private val version = BuildConfig.VERSION_CODE.toLong()

  @Test
  fun desktopConnectionShowsCalmReadyOpenMiuiHomeState() {
    val snapshot = FrameworkSnapshot(
      name = "LSPosed",
      apiVersion = 102,
      systemInScope = true,
      target = FrameworkTarget(HookedTarget.State.UP_TO_DATE, version),
      launcherTarget = null,
      grantedScope = setOf("system", MIUI_HOME_PACKAGE),
      activeLauncherPackage = MIUI_HOME_PACKAGE,
      openMiuiHomeActive = true,
    )
    val runtime = RuntimeStatusUiState(
      report = RuntimeStatusReport(
        requestId = "r1",
        userId = 0,
        moduleVersion = version,
        nativeState = NativeRuntimeState.UNAVAILABLE,
        checkedAtElapsed = 1_000L,
      ),
    )
    val presentation = desktopConnectionPresentation(
      framework = FrameworkUiState(connected = true, snapshot = snapshot),
      runtime = runtime,
      now = 2_000L,
      installedVersion = version,
    )
    assertEquals(DesktopConnectionStatus.OPEN_MIUI_HOME, presentation.primary)
    assertEquals(StatusTone.READY, presentation.tone)

    // Explicit launcher Java fault must not be masked by OpenMiuiHome active state.
    val failedSnapshot = snapshot.copy(launcherTarget = FrameworkTarget(HookedTarget.State.FAILED, version))
    val failedPresentation = desktopConnectionPresentation(
      framework = FrameworkUiState(connected = true, snapshot = failedSnapshot),
      runtime = runtime,
      now = 2_000L,
      installedVersion = version,
    )
    assertEquals(DesktopConnectionStatus.FAILED, failedPresentation.primary)
    assertEquals(StatusTone.ERROR, failedPresentation.tone)
  }

  @Test
  fun moduleStatusShowsOpenMiuiHomeActiveEvenWhenNativeReadFailed() {
    val snapshot = FrameworkSnapshot(
      name = "LSPosed",
      apiVersion = 102,
      systemInScope = true,
      target = FrameworkTarget(HookedTarget.State.UP_TO_DATE, version),
      launcherTarget = null,
      grantedScope = setOf("system", MIUI_HOME_PACKAGE),
      activeLauncherPackage = MIUI_HOME_PACKAGE,
      openMiuiHomeActive = true,
    )
    val frameworkCard = frameworkCardState(connected = true, readFailed = false, snapshot = snapshot)
    val runtimeCard = runtimeCardState(RuntimeStatusUiState(readFailed = true), now = 2_000L, installedVersion = version)
    val status = moduleStatusPresentation(frameworkCard, runtimeCard)
    assertEquals(R.string.runtime_open_miui_home_active, status.title)
    assertEquals(StatusTone.READY, status.tone)
  }

  @Test
  fun compactLauncherVersionFormatsOpenMiuiHomeLabel() {
    assertEquals("OpenMiuiHome 1383", compactLauncherVersion("8.01.03.1383-open"))
    assertEquals("OpenMiuiHome 1383", compactLauncherVersion("8.01.03.1383", openMiuiHome = true))
    assertEquals("Home 1383", compactLauncherVersion("RELEASE-8.01.03.1383-261201-R"))
  }
}
