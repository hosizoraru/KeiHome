package os.kei.hyper.home.xposed

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherRebuildScheduleTest {
  @Test fun aSwitchWhileTheScreenIsOffRebuildsAfterTheDelay() {
    val schedule = LauncherRebuildSchedule(delayMs = 100)
    assertEquals(100L, schedule.archiveReplaced(interactive = false))
    assertTrue(schedule.due(interactive = false))
  }

  @Test fun interactiveSwitchWaitsThroughAnInterruptedSleepAndRebuildsOnce() {
    val schedule = LauncherRebuildSchedule(delayMs = 100)
    assertNull(schedule.archiveReplaced(interactive = true))
    assertFalse(schedule.due(interactive = true))
    assertEquals(100L, schedule.screenOff())
    // PowerManager can wake before the screen-on broadcast reaches the worker.
    assertFalse(schedule.due(interactive = true))
    assertTrue(schedule.pending)
    assertEquals(100L, schedule.screenOff())
    assertTrue(schedule.due(interactive = false))
    assertFalse(schedule.due(interactive = false))
    assertNull(schedule.screenOff())
  }

  @Test fun noChangeMeansNoRebuild() {
    val schedule = LauncherRebuildSchedule()
    assertNull(schedule.screenOff())
    assertNull(schedule.screenOn())
    assertFalse(schedule.due(interactive = false))
  }

  @Test fun aFailedRebuildIsRetriedAtTheNextScreenOff() {
    val schedule = LauncherRebuildSchedule(delayMs = 100)
    schedule.archiveReplaced(interactive = false)
    assertTrue(schedule.due(interactive = false))
    schedule.retry()
    assertEquals(100L, schedule.screenOff())
  }

  @Test fun structuralPrimaryToStaticSwapRebuildsImmediatelyWhenUnlockedOrOnLockScreen() {
    // Post-apply and post-reboot primary -> static swaps remove flattened MAML selectors;
    // Home must rebuild immediately even when interactive or behind keyguard so icons never blank.
    val schedule = LauncherRebuildSchedule(delayMs = 100)
    assertEquals(0L, schedule.archiveReplaced(interactive = true, structural = true))
    assertTrue(schedule.structuralPending)
    assertTrue(schedule.due(interactive = true))
    assertFalse(schedule.pending)
    assertFalse(schedule.structuralPending)
  }

  @Test fun structuralSwapWhileAsleepRebuildsImmediatelyAndSurvivesScreenWake() {
    val schedule = LauncherRebuildSchedule(delayMs = 100)
    assertEquals(0L, schedule.archiveReplaced(interactive = false, structural = true))
    assertEquals(0L, schedule.screenOn())
    assertTrue(schedule.due(interactive = true))
    assertFalse(schedule.pending)
  }

  @Test fun structuralSwapSurvivesScreenOffBeforeRunning() {
    val schedule = LauncherRebuildSchedule(delayMs = 100)
    assertEquals(0L, schedule.archiveReplaced(interactive = true, structural = true))
    assertEquals(0L, schedule.screenOff())
    assertTrue(schedule.due(interactive = false))
    assertFalse(schedule.pending)
  }

  @Test fun ordinarySwitchCannotDowngradePendingStructuralRebuild() {
    val schedule = LauncherRebuildSchedule(delayMs = 100)
    assertEquals(0L, schedule.archiveReplaced(interactive = true, structural = true))
    assertEquals(0L, schedule.archiveReplaced(interactive = true, structural = false))
    assertTrue(schedule.structuralPending)
    assertTrue(schedule.due(interactive = true))
  }

  @Test fun failedStructuralRebuildFallsBackToNextScreenOffWithoutSpinning() {
    val schedule = LauncherRebuildSchedule(delayMs = 100)
    assertEquals(0L, schedule.archiveReplaced(interactive = true, structural = true))
    assertTrue(schedule.due(interactive = true))
    schedule.retry()
    assertTrue(schedule.pending)
    assertFalse(schedule.structuralPending)
    assertFalse(schedule.due(interactive = true))
    assertNull(schedule.screenOn())
    assertEquals(100L, schedule.screenOff())
    assertTrue(schedule.due(interactive = false))
  }

  @Test fun ordinarySwitchCanceledByScreenOnWaitsForNextScreenOff() {
    val schedule = LauncherRebuildSchedule(delayMs = 100)
    assertEquals(100L, schedule.archiveReplaced(interactive = false, structural = false))
    assertNull(schedule.screenOn())
    assertFalse(schedule.due(interactive = true))
    assertTrue(schedule.pending)
    assertEquals(100L, schedule.screenOff())
    assertTrue(schedule.due(interactive = false))
  }

  @Test fun launcherIconBatchFiltersMultiOrSuspendedEntriesAndAlternatesOrderPerProfile() {
    fun entry(name: String, suspended: Boolean = false) = LauncherIconBatch.Entry(name, suspended)
    val batch = LauncherIconBatch()
    val eligible = batch.eligible(listOf(
      entry("b.app"), entry("a.app"),
      entry("multi.app"), entry("multi.app"),
      entry("paused.app", suspended = true),
    ))
    assertEquals(listOf("a.app", "b.app"), eligible.toList())

    val packages = setOf("c", "a", "b")
    val first = batch.order(0, packages)
    val second = batch.order(0, packages)
    val third = batch.order(0, packages)
    assertArrayEquals(arrayOf("c", "b", "a"), first)
    assertArrayEquals(arrayOf("a", "b", "c"), second)
    assertArrayEquals(first, third)

    val perProfile = LauncherIconBatch()
    val pair = setOf("a", "b")
    assertArrayEquals(arrayOf("b", "a"), perProfile.order(0, pair))
    assertArrayEquals(arrayOf("b", "a"), perProfile.order(999, pair))
    assertArrayEquals(arrayOf("a", "b"), perProfile.order(0, pair))
    assertArrayEquals(arrayOf("a", "b"), perProfile.order(999, pair))
  }

  @Test fun launcherTaskReturnRestoresOnlyExactUncoveredReplacementHome() {
    val home = LauncherTask(10, 0, true)
    val app = LauncherTask(20, 0, false)
    val other = LauncherTask(30, 0, false)
    val replacement = LauncherTask(40, 0, true)
    val desktop = listOf(home, app, other)
    val uncovered = listOf(app, other, replacement)

    assertEquals(40, replacementHome(desktop, uncovered, 0))
    assertNull(replacementHome(desktop, listOf(replacement, app), 0))
    assertNull(replacementHome(desktop, listOf(app, home), 0))
    assertNull(replacementHome(desktop + replacement, uncovered, 0))
    assertNull(replacementHome(desktop, listOf(app, replacement.copy(id = -1)), 0))

    assertNull(replacementHome(listOf(app, home), uncovered, 0))
    assertNull(replacementHome(desktop, listOf(other, app, replacement), 0))
    assertNull(replacementHome(desktop, listOf(app.copy(id = 99), replacement), 0))

    assertNull(replacementHome(desktop, uncovered, 10))
    assertNull(replacementHome(desktop, listOf(app, replacement.copy(user = 10)), 0))
    assertNull(replacementHome(desktop, uncovered + replacement.copy(id = 45), 0))
    assertNull(replacementHome(desktop, listOf(app), 0))
    assertNull(replacementHome(listOf(home), uncovered, 0))
    assertNull(replacementHome(emptyList(), uncovered, 0))

    val secondaryHome = LauncherTask(90, 10, true)
    assertEquals(40, replacementHome(desktop, uncovered + secondaryHome, 0))
    val dualApp = LauncherTask(21, 999, false)
    assertEquals(40, replacementHome(listOf(home, dualApp, other), listOf(dualApp, other, replacement), 0))
    assertEquals(HomeRestoreOutcome.WAIT to null, replacementHomeState(desktop, listOf(app), 0))
    assertEquals(HomeRestoreOutcome.WAIT to null, replacementHomeState(desktop, listOf(app, home), 0))
    assertEquals(HomeRestoreOutcome.ABORT to null, replacementHomeState(desktop, listOf(other, app, replacement), 0))
  }

  private interface FakeExtraConfigInterface
  private open class FakeBaseMiuiConfig(@JvmField var themeChangedFlags: Long) : FakeExtraConfigInterface
  private class FakeDerivedMiuiConfig(flags: Long) : FakeBaseMiuiConfig(flags)

  @Test fun systemServerProfileResolvesInterfaceAndHierarchyThemeChangedFlags() {
    val preResolvedFromInterface = SystemServerProfile.resolveThemeChangedFlagsField(
      FakeExtraConfigInterface::class.java,
      FakeExtraConfigInterface::class.java.classLoader,
    )
    assertNull(preResolvedFromInterface)
    assertTrue(SystemServerProfile.hasIconThemeChangedFlag(FakeBaseMiuiConfig(8L), preResolvedFromInterface))
    assertTrue(SystemServerProfile.hasIconThemeChangedFlag(FakeDerivedMiuiConfig(0x18L), preResolvedFromInterface))
    assertFalse(SystemServerProfile.hasIconThemeChangedFlag(FakeBaseMiuiConfig(0x10L), preResolvedFromInterface))
    assertFalse(SystemServerProfile.hasIconThemeChangedFlag(FakeBaseMiuiConfig(2_097_152L), preResolvedFromInterface))
    assertFalse(SystemServerProfile.hasIconThemeChangedFlag(FakeBaseMiuiConfig(0L), preResolvedFromInterface))
    assertFalse(SystemServerProfile.hasIconThemeChangedFlag(null, preResolvedFromInterface))

    val field = SystemServerProfile.findFieldInHierarchy(FakeDerivedMiuiConfig::class.java, "themeChangedFlags")
    assertNotNull(field)
    assertTrue(SystemServerProfile.hasIconThemeChangedFlag(FakeDerivedMiuiConfig(8L), field))
    assertFalse(SystemServerProfile.hasIconThemeChangedFlag(FakeDerivedMiuiConfig(4L), field))
  }
}
