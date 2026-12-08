package os.kei.hyper.home.ui.main

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.iconpack.ColorOsGenerationProgress
import os.kei.hyper.home.iconpack.ColorOsGenerationStage
import os.kei.hyper.home.iconpack.apple.AppleGenerationProgress
import os.kei.hyper.home.iconpack.apple.AppleGenerationStage
import os.kei.hyper.home.status.NativeIconImportReport

class IconPackOperationProgressTest {
  @Test fun nativeStagesUseMeasuredCountsWithinOrderedMilestones() {
    var progress = IconPackOperationProgress(IconPackOperation.SYSTEM_IMPORT, IconPackStep.APPLICATIONS, 0)
    for (stage in ColorOsGenerationStage.entries) {
      val start = ColorOsGenerationProgress(stage, 0, 10).operationProgress(progress, false)
      val middle = ColorOsGenerationProgress(stage, 5, 10, "example.app").operationProgress(start, false)
      val end = ColorOsGenerationProgress(stage, 10, 10).operationProgress(middle, false)
      assertTrue(start.percent >= progress.percent)
      assertTrue(middle.percent in start.percent..end.percent)
      assertEquals("example.app", middle.item)
      assertEquals(5, middle.done)
      assertEquals(10, middle.total)
      progress = end
    }
    assertEquals(91, progress.percent)
  }

  @Test fun appleGenerationReservesRoomForSystemPreparationOnlyWhenNeeded() {
    val published = AppleGenerationProgress(AppleGenerationStage.PUBLISHED)
    val standalone = published.operationProgress(IconPackOperation.GENERATE)
    assertEquals(100, standalone.percent)
    assertFalse(standalone.cancellable)
    val intermediate = published.operationProgress(IconPackOperation.SYSTEM_IMPORT)
    assertEquals(39, intermediate.percent)
    val preparing = ColorOsGenerationProgress(ColorOsGenerationStage.APPLICATIONS)
      .operationProgress(intermediate, true)
    assertEquals(40, preparing.percent)
    val packaged = ColorOsGenerationProgress(ColorOsGenerationStage.PACKAGING, 1, 1)
      .operationProgress(preparing, true)
    assertEquals(91, packaged.percent)
  }

  @Test fun nativeCopyCompletionMakesRoomForValidationAndResourceCompletion() {
    val plan = IconPackGenerationProgressPlan(nativeArchive = true)
    val start = IconPackOperationProgress(IconPackOperation.SYSTEM_IMPORT, IconPackStep.APPLICATIONS, 0)
    val copied = ColorOsGenerationProgress(ColorOsGenerationStage.COPYING_NATIVE, 26672, 26672, inKiB = true)
      .operationProgress(start, false, plan)
    val validating = ColorOsGenerationProgress(ColorOsGenerationStage.VALIDATING_NATIVE)
      .operationProgress(copied, false, plan)
    val completing = ColorOsGenerationProgress(ColorOsGenerationStage.COMPLETING_NATIVE)
      .operationProgress(validating, false, plan)
    assertEquals(IconPackStep.COPYING_NATIVE, copied.step)
    assertEquals(26672, copied.done)
    assertTrue(copied.inKiB)
    assertEquals(IconPackStep.VALIDATING_FILE, validating.step)
    assertEquals(0, validating.total)
    assertEquals(IconPackStep.COMPLETING_NATIVE, completing.step)
    assertTrue(completing.measuredPercent > validating.measuredPercent)
  }

  @Test fun largeNativePalettePacksAdvanceLinearlyThroughDerivationAndWriting() {
    val plan = IconPackGenerationProgressPlan(nativeArchive = true, monet = true)
    val start = IconPackOperationProgress(IconPackOperation.SYSTEM_IMPORT, IconPackStep.APPLICATIONS, 0)
    fun render(stage: ColorOsGenerationStage, done: Int, total: Int,
      previous: IconPackOperationProgress = start) =
      ColorOsGenerationProgress(stage, done, total).operationProgress(previous, false, plan)

    val beginning = render(ColorOsGenerationStage.MONET, 0, 13452)
    val first = render(ColorOsGenerationStage.MONET, 33, 13452)
    val halfway = render(ColorOsGenerationStage.MONET, 6726, 13452)
    val end = render(ColorOsGenerationStage.MONET, 13452, 13452)
    assertTrue(first.measuredPercent > beginning.measuredPercent)
    assertTrue(end.percent - beginning.percent > 30)
    assertEquals((beginning.measuredPercent + end.measuredPercent) / 2f, halfway.measuredPercent, 0.001f)
    val writing = render(ColorOsGenerationStage.MONET_WRITING, 10000, 67600, end)
    assertTrue(writing.measuredPercent > end.measuredPercent)
    assertEquals(10000, writing.done)
    assertEquals(67600, writing.total)
    val packaging = render(ColorOsGenerationStage.PACKAGING, 1, 1, writing)
    assertEquals(91, packaging.percent)
  }

  @Test fun systemReceiptControlsWaitingAndCompletion() {
    val original = IconPacksUiState(nativeImporting = "source")
    val stale = original.copy(nativeResult = NativeIconImportReport("token", 0, "other", "UNCERTAIN"))
    assertEquals(IconPackStep.SYSTEM_IMPORT, iconPackProgress(stale, null, false, null)?.step)
    val waiting = original.copy(nativeResult = NativeIconImportReport("token", 0, "source", "UNCERTAIN"))
    assertEquals(IconPackStep.WAITING_FOR_SYSTEM, iconPackProgress(waiting, null, false, null)?.step)
    assertEquals(94, iconPackProgress(waiting, null, false, null)?.percent)
    assertEquals(97, iconPackProgress(IconPacksUiState(), null, false, IconPackStep.APPLYING)?.percent)
    assertEquals(100, iconPackProgress(IconPacksUiState(), null, false, IconPackStep.COMPLETE)?.percent)
    assertNull(iconPackProgress(IconPacksUiState(), null, false, null))
  }

  @Test fun abandonPendingImportOnlyOpensAfterTimeoutOrLoss() {
    assertTrue(canAbandonPendingImport(null, "IMPORTING", frameworkConnected = true, nowElapsed = 5_000L))
    assertTrue(canAbandonPendingImport(1_000L, "IMPORTING", frameworkConnected = true, nowElapsed = 500L))
    assertFalse(canAbandonPendingImport(1_000L, "IMPORTING", frameworkConnected = true, nowElapsed = 60_000L))
    assertFalse(canAbandonPendingImport(1_000L, "UNCERTAIN", frameworkConnected = true, nowElapsed = 59_000L))
    assertTrue(canAbandonPendingImport(1_000L, "UNCERTAIN", frameworkConnected = true, nowElapsed = 61_000L))
    assertTrue(canAbandonPendingImport(1_000L, "IMPORTING", frameworkConnected = false, nowElapsed = 31_000L))
    assertTrue(canAbandonPendingImport(1_000L, "IMPORTING", frameworkConnected = true, nowElapsed = 601_000L))
  }
}
