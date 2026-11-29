package os.kei.hyper.home.iconpack.monet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.PreservedIconResources

class MonetCandidatePlannerTest {
  @Test
  fun planArchiveProtectsLiveDynamicAndAdmitsStaticAnimatingAndForeignRoots() {
    val paths = setOf(
      "animating_icons/com.app.authored/0.png",
      "nightmode/fancy_icons/com.app.nightfancy/manifest.xml",
      "layer_animating_icons/com.android.deskclock/0/quiet/quietImage.png",
      "layer_animating_icons/com.app.liveweather/0/fancy/manifest.xml",
      "layer_animating_icons/com.app.bounce/0/quiet/quietImage.png",
      "res/drawable-xxhdpi/com.neoruaa.meilox#com.ljyh.mei.MainActivity.png",
      "res/drawable-xxhdpi/com.app.excluded.png",
    )
    val files = mapOf(
      "layer_animating_icons/com.app.liveweather/0/fancy/manifest.xml" to "<Icon><Var expression=\"#weather\"/></Icon>".toByteArray(),
    )
    val targets = listOf(
      IconPackComponent("com.neoruaa.meilox", "com.ljyh.mei.MainActivity"),
      IconPackComponent("com.app.multi", "com.app.multi.A"),
      IconPackComponent("com.app.multi", "com.app.multi.B"),
    )
    val excluded = PreservedIconResources(setOf("com.app.excluded"), emptyList())

    val plan = MonetCandidatePlanner.planArchive(
      paths = paths,
      enabled = true,
      excluded = excluded,
      generatedPaletteNames = emptySet(),
      targets = targets,
      read = { path, _ -> files[path] },
    )

    assertTrue("com.app.authored" in plan.protectedNames)
    assertTrue("com.app.nightfancy" in plan.protectedNames)
    assertTrue("com.android.deskclock" in plan.protectedNames)
    assertTrue("com.app.liveweather" in plan.protectedNames)
    assertFalse("com.app.bounce" in plan.protectedNames)
    assertTrue("com.app.bounce" in plan.staticAnimatingNames)
    assertTrue("com.app.bounce" in plan.candidates)
    assertFalse("com.app.excluded" in plan.candidates)
    assertEquals(
      "com.neoruaa.meilox",
      plan.foreignPackageRoots["com.neoruaa.meilox#com.ljyh.mei.MainActivity"],
    )
    assertEquals(
      "com.neoruaa.meilox",
      MonetCandidatePlanner.resolveMirrorPackageRoot(
        "com.neoruaa.meilox#com.ljyh.mei.MainActivity",
        plan,
        excluded,
        emptySet(),
      ),
    )
    assertNull(
      MonetCandidatePlanner.resolveMirrorPackageRoot(
        "com.neoruaa.meilox#com.ljyh.mei.MainActivity",
        plan,
        excluded,
        setOf("com.neoruaa.meilox"),
      ),
    )
  }

  @Test
  fun planUncoveredTargetsEnforcesOwnershipMultiActivityAndLiveExclusions() {
    val paths = setOf(
      "res/drawable-xxhdpi/com.covered.app.png",
    )
    val targets = listOf(
      IconPackComponent("com.covered.app", "com.covered.app.Main"),
      IconPackComponent("com.preserved.app", "com.preserved.app.Main"),
      IconPackComponent("com.android.calendar", "com.android.calendar.Launch"),
      IconPackComponent("com.single.foreign", "org.other.MainActivity"),
      IconPackComponent("com.multi.app", "com.multi.app.First"),
      IconPackComponent("com.multi.app", "com.multi.app.Second"),
    )
    val excluded = PreservedIconResources(setOf("com.preserved.app"), emptyList())

    val planned = MonetCandidatePlanner.planUncoveredTargets(paths, targets, excluded)

    assertEquals(3, planned.size)
    // Single-activity foreign class writes package-owned pkg#class and pkg, never bare org.other.MainActivity.
    assertEquals("com.single.foreign", planned[0].target.packageName)
    assertEquals(
      listOf("com.single.foreign#org.other.MainActivity", "com.single.foreign"),
      planned[0].namesToWrite,
    )
    // Multi-activity package writes activity-specific names only (no shared bare package name).
    assertEquals(listOf("com.multi.app.First"), planned[1].namesToWrite)
    assertEquals(listOf("com.multi.app.Second"), planned[2].namesToWrite)
  }
}
