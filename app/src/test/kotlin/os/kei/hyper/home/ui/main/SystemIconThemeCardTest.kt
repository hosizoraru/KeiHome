package os.kei.hyper.home.ui.main

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.status.EnrichmentStageState
import os.kei.hyper.home.status.RuntimeStatusUiState
import os.kei.hyper.home.status.SystemIconThemeReport

class SystemIconThemeCardTest {
  private val completeTheme = SystemIconThemeReport(
    source = SystemIconThemeReport.Source.THEME,
    title = "Perfect Icons · Hyper.zip",
    archivePath = "/data/system/theme/icons",
    resourceCount = 557,
    nightResourceCount = 508,
    complete = true,
    revision = "rev-1",
  )

  private val defaultTheme = SystemIconThemeReport(
    source = SystemIconThemeReport.Source.DEFAULT,
    title = null,
    archivePath = null,
    resourceCount = 0,
    nightResourceCount = 0,
    complete = true,
    revision = "default",
  )

  @Test fun toneDistinguishesCheckingErrorReadyAndWarningStates() {
    assertEquals(
      StatusTone.CHECKING,
      resolveSystemIconThemeTone(RuntimeStatusUiState(checking = true), theme = null),
    )
    assertEquals(
      StatusTone.CHECKING,
      resolveSystemIconThemeTone(
        RuntimeStatusUiState(checking = false, themeState = EnrichmentStageState.LOADING),
        theme = null,
      ),
    )
    assertEquals(
      StatusTone.ERROR,
      resolveSystemIconThemeTone(RuntimeStatusUiState(readFailed = true), theme = null),
    )
    assertEquals(
      StatusTone.READY,
      resolveSystemIconThemeTone(RuntimeStatusUiState(), theme = completeTheme),
    )
    assertEquals(
      StatusTone.READY,
      resolveSystemIconThemeTone(RuntimeStatusUiState(), theme = defaultTheme),
    )
    assertEquals(
      StatusTone.WARNING,
      resolveSystemIconThemeTone(RuntimeStatusUiState(timedOut = true), theme = null),
    )
    assertEquals(
      StatusTone.WARNING,
      resolveSystemIconThemeTone(RuntimeStatusUiState(), theme = completeTheme.copy(complete = false)),
    )
    assertEquals(
      StatusTone.WARNING,
      resolveSystemIconThemeTone(
        RuntimeStatusUiState(),
        theme = defaultTheme.copy(source = SystemIconThemeReport.Source.UNAVAILABLE),
      ),
    )
  }

  @Test fun metricTrayHidesForDefaultZeroInventoryAndUnavailableStates() {
    assertTrue(shouldShowPackHeroMetricTray(completeTheme, colorOsFallbackCount = 0))
    assertFalse(shouldShowPackHeroMetricTray(defaultTheme, colorOsFallbackCount = 0))
    assertFalse(shouldShowPackHeroMetricTray(theme = null, colorOsFallbackCount = 0))
    assertFalse(shouldShowPackHeroMetricTray(completeTheme.copy(complete = false), colorOsFallbackCount = 0))
    assertTrue(shouldShowPackHeroMetricTray(theme = null, colorOsFallbackCount = 12))
  }

  @Test fun metricColumnsAvoidOrphanRowsAcrossPhonePadAndLargeFont() {
    assertEquals(2, resolvePackHeroMetricColumns(metricCount = 2, maxWidth = 360.dp, fontScale = 1.0f))
    assertEquals(3, resolvePackHeroMetricColumns(metricCount = 3, maxWidth = 360.dp, fontScale = 1.0f))
    assertEquals(2, resolvePackHeroMetricColumns(metricCount = 4, maxWidth = 360.dp, fontScale = 1.0f))
    assertEquals(4, resolvePackHeroMetricColumns(metricCount = 4, maxWidth = 560.dp, fontScale = 1.0f))
    assertEquals(1, resolvePackHeroMetricColumns(metricCount = 3, maxWidth = 360.dp, fontScale = 1.35f))
    assertEquals(1, resolvePackHeroMetricColumns(metricCount = 3, maxWidth = 240.dp, fontScale = 1.0f))
    assertEquals(1, resolvePackHeroMetricColumns(metricCount = 1, maxWidth = 360.dp, fontScale = 1.0f))
  }
}
