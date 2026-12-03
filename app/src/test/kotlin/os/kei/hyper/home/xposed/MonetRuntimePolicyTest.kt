package os.kei.hyper.home.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.status.NativeRuntimeDiagnostic

class MonetRuntimePolicyTest {
  @Test fun unavailableDiagnosticPreservesCapabilityFailureAndCombinesTransportReasons() {
    val statusOnly = NativeMonetGreeting(NativeMonetProcessIdentity(42, 100L), 0)
    assertEquals(NativeRuntimeDiagnostic.MONET_CAPABILITY_UNAVAILABLE,
      composeUnavailableDiagnostic(0, statusOnly, "transport failed", "broker busy", "install failed"))
    assertEquals("Foreground user unavailable",
      composeUnavailableDiagnostic(null, statusOnly, "transport failed", "broker busy", "install failed"))
    assertEquals("transport failed; broker busy; install failed",
      composeUnavailableDiagnostic(0, null, "transport failed", "broker busy", "install failed"))
    assertEquals("broker inactive; install failed",
      composeUnavailableDiagnostic(0, null, "broker inactive", "broker inactive", "install failed"))
    assertEquals("broker busy",
      composeUnavailableDiagnostic(0, null, "   ", " broker busy ", ""))
    assertEquals(256, composeUnavailableDiagnostic(0, null, "x".repeat(300), null, null)?.length)
    assertNull(composeUnavailableDiagnostic(0, null, "", null, null))
  }

  @Test fun failedProbeRetainsKnownBadSourceWithoutDenyingNewUnknownResources() {
    assertEquals(setOf("bad"), retainedUnusableMasks(
      mapOf("bad" to LauncherMaskStatus.UNKNOWN, "new" to LauncherMaskStatus.UNKNOWN),
      setOf("bad"), setOf("bad", "new"),
    ))
  }

  @Test fun usableOrAbsentResourceClearsOldDenial() {
    for (state in listOf(LauncherMaskStatus.USABLE, LauncherMaskStatus.ABSENT)) {
      assertEquals(emptySet<String>(), retainedUnusableMasks(mapOf("app" to state), setOf("app"), setOf("app")))
    }
  }

  @Test fun changedOrRemovedSourceDoesNotReuseOldResult() {
    assertEquals(setOf("bad"), retainedUnusableMasks(
      mapOf("bad" to LauncherMaskStatus.UNUSABLE, "updated" to LauncherMaskStatus.UNKNOWN),
      setOf("updated", "removed"), emptySet(),
    ))
  }

  private val baseline = MonetColorSynchronizer.Publication(
    colors = IconColors(0xffccccff.toInt(), 0xff202030.toInt()),
    denied = setOf("com.example.themed"),
    process = NativeMonetProcessIdentity(42, 100L),
    theme = ActiveIconTheme.Signature(0, emptyList(), true, true),
    userId = 0,
  )

  @Test fun firstPublicationAndJavaReloadReconcilePackageSources() {
    assertTrue(baseline.needsPackageRefresh(null))
  }

  @Test fun anyPaletteColorChangeRebuildsForMamlAndNativeIcons() {
    assertTrue(baseline.copy(colors = baseline.colors.copy(foreground = 0xffddffdd.toInt()))
      .needsPackageRefresh(baseline))
    assertTrue(baseline.copy(colors = baseline.colors.copy(background = 0xff203020.toInt()))
      .needsPackageRefresh(baseline))
    assertFalse(baseline.needsPackageRefresh(baseline))
  }

  @Test fun changedFallbackOrThemeSourcesStillReloadPackages() {
    assertTrue(baseline.copy(denied = emptySet()).needsPackageRefresh(baseline))
    assertTrue(baseline.copy(theme = baseline.theme!!.copy(revision = 1))
      .needsPackageRefresh(baseline))
  }

  @Test fun userAndNativeOwnerChangesStillReloadPackages() {
    assertTrue(baseline.copy(userId = 10).needsPackageRefresh(baseline))
    assertTrue(baseline.copy(process = NativeMonetProcessIdentity(43, 100L))
      .needsPackageRefresh(baseline))
    assertTrue(baseline.copy(process = NativeMonetProcessIdentity(42, 200L))
      .needsPackageRefresh(baseline))
  }

  private fun mask(draw: (Int, Int) -> Int) = IntArray(96 * 96) { draw(it % 96, it / 96) }
  private fun unusable(pixels: IntArray, bitmap: Boolean = true) =
    MonochromeMaskQuality.isUnusable(pixels, 96, 96, bitmap)

  @Test fun rejectsEmptyAndUniformOpaqueLayers() {
    assertTrue(unusable(IntArray(96 * 96)))
    assertTrue(unusable(IntArray(96 * 96) { 0xff112233.toInt() }, bitmap = false))
  }

  @Test fun rejectsPaddedFullColorArtWhoseAlphaLosesAllInteriorDetail() {
    val pixels = mask { x, y ->
      if (x in 22..73 && y in 22..73 &&
        !(x < 27 && y < 27 || x > 68 && y < 27 || x < 27 && y > 68 || x > 68 && y > 68)
      ) 0xff000000.toInt() or (x * 3 shl 16) or (y * 3 shl 8) else 0
    }
    assertTrue(unusable(pixels))
    assertFalse(unusable(pixels, bitmap = false))
  }

  @Test fun preservesCutoutGlyphAndSingleColorSilhouette() {
    val shape = mask { x, y -> if (x in 22..73 && y in 22..73) 0xff000000.toInt() else 0 }
    assertFalse(unusable(shape))
    val cutout = mask { x, y ->
      if (x in 22..73 && y in 22..73 && !(x in 42..46 && y in 45..49))
        0xff000000.toInt() or (x * 3 shl 16) or (y * 3 shl 8) else 0
    }
    assertFalse(unusable(cutout))
  }

  @Test fun preservesSparseColoredLogoAndSmallAntialiasColorNoise() {
    assertFalse(unusable(mask { x, y ->
      if (x in 22..73 && y in 22..73 && (x + y) % 4 != 0)
        0xff000000.toInt() or (x * 3 shl 16) or (y * 3 shl 8) else 0
    }))
    assertFalse(unusable(mask { x, y ->
      if (x in 22..73 && y in 22..73) 0xff000000.toInt() or ((x + y) % 16) else 0
    }))
  }
}
