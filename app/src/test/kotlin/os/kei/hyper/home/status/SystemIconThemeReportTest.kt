package os.kei.hyper.home.status

import org.junit.Assert.*
import org.junit.Test

class SystemIconThemeReportTest {
  @Test fun snapshotKeySurvivesTheRuntimeTransport() {
    val report = SystemIconThemeReport(
      SystemIconThemeReport.Source.THEME,
      "ColorOS",
      "/data/system/theme/icons",
      4,
      2,
      true,
      "revision",
      "local",
      "hash",
      "a".repeat(64),
      "2.3:night | \u7248",
      SystemIconThemeReport.StaticAppearanceMode.LIGHT,
      1_700_000_000_000L,
      SystemIconThemeReport.MaskKind.FULL_MASK,
    )
    assertEquals(14, report.encode().split(':').size)
    assertEquals(report, SystemIconThemeReport.decode(report.encode()))
  }

  @Test fun absentVersionAndInvalidFieldCountsStayUnambiguous() {
    val report = SystemIconThemeReport(SystemIconThemeReport.Source.DEFAULT, null, null, 0, 0, true, "old")
    assertEquals(report, SystemIconThemeReport.decode(report.encode()))
    val fields = report.encode().split(':')
    for (count in listOf(0, 6, 8)) {
      assertNull(SystemIconThemeReport.decode(fields.take(count).joinToString(":")))
    }
    assertNull(SystemIconThemeReport.decode(report.encode() + ":"))
    assertNull(SystemIconThemeReport.decode(fields.take(10).joinToString(":") + ":%%%"))
    assertNull(SystemIconThemeReport.decode(report.copy(resourceCount = 1, nightResourceCount = 2).encode()))
  }

  @Test fun appliedTimestampIsParsedFromPrimaryRevisionStamp() {
    val expected = java.time.Instant.parse("2026-11-27T02:35:12Z").toEpochMilli()
    val theme = SystemIconThemeReport(
      SystemIconThemeReport.Source.THEME,
      "Perfect",
      "/data/system/theme/icons",
      12,
      4,
      true,
      "ino=123:9876:2026-11-27T02:35:12Z:3;mod:0::3",
    )
    assertEquals(expected, theme.appliedAtMillis)
    assertNull(theme.copy(source = SystemIconThemeReport.Source.DEFAULT).appliedAtMillis)
    assertNull(theme.copy(revision = "legacy-revision").appliedAtMillis)
  }

  private val inventory = SystemIconThemeReport(SystemIconThemeReport.Source.THEME,
    "Original theme", "/data/system/theme/icons", 0, 0, false, "revision", version = "15.0.231111")

  @Test fun unavailableProviderPreservesActualPartialModuleLabels() {
    val result = inventory.withIdentity(null, null, null, null)
    assertEquals(inventory, result)
    assertFalse(result.complete)
  }

  @Test fun providerIdentityAddsAssociationWithoutDiscardingSourceVersion() {
    val result = inventory.withIdentity("Localized title", "local-id", false, "digest")
    assertEquals("Localized title", result.title)
    assertEquals(inventory.version, result.version)
    assertEquals("local-id", result.localId)
    assertEquals("digest", result.nativeHash)
  }

  @Test fun providerDefaultMustNotReuseLabelsFromAThemeModule() {
    val result = inventory.copy(maskKind = SystemIconThemeReport.MaskKind.FULL_MASK)
      .withIdentity(null, "default", true, null)
    assertEquals(SystemIconThemeReport.Source.DEFAULT, result.source)
    assertNull(result.title)
    assertNull(result.version)
    assertEquals(SystemIconThemeReport.MaskKind.UNKNOWN, result.maskKind)
  }

  @Test fun decodePreservesBackwardCompatibilityAcrossLegacyFieldCountsAndAppliedOverride() {
    val full = SystemIconThemeReport(
      source = SystemIconThemeReport.Source.THEME,
      title = "Pebble",
      archivePath = "/data/system/theme/icons",
      resourceCount = 10,
      nightResourceCount = 4,
      complete = true,
      revision = "ino=1:2:2026-01-01T00:00:00Z:1",
      localId = "local",
      nativeHash = "hash",
      previewKey = "b".repeat(64),
      version = "1.0",
      staticAppearanceMode = SystemIconThemeReport.StaticAppearanceMode.PAUSED_PRIMARY,
      appliedAtMillisOverride = 1_750_000_000_000L,
      maskKind = SystemIconThemeReport.MaskKind.LEGACY,
    )
    assertEquals(1_750_000_000_000L, full.appliedAtMillis)
    val fields = full.encode().split(':')
    assertEquals(14, fields.size)
    assertEquals(
      full.copy(
        localId = null,
        nativeHash = null,
        previewKey = null,
        version = null,
        staticAppearanceMode = SystemIconThemeReport.StaticAppearanceMode.NONE,
        appliedAtMillisOverride = null,
        maskKind = SystemIconThemeReport.MaskKind.UNKNOWN,
      ),
      SystemIconThemeReport.decode(fields.take(7).joinToString(":")),
    )
    assertEquals(
      full.copy(
        previewKey = null,
        version = null,
        staticAppearanceMode = SystemIconThemeReport.StaticAppearanceMode.NONE,
        appliedAtMillisOverride = null,
        maskKind = SystemIconThemeReport.MaskKind.UNKNOWN,
      ),
      SystemIconThemeReport.decode(fields.take(9).joinToString(":")),
    )
    assertEquals(
      full.copy(
        version = null,
        staticAppearanceMode = SystemIconThemeReport.StaticAppearanceMode.NONE,
        appliedAtMillisOverride = null,
        maskKind = SystemIconThemeReport.MaskKind.UNKNOWN,
      ),
      SystemIconThemeReport.decode(fields.take(10).joinToString(":")),
    )
    assertEquals("1.0", SystemIconThemeReport.decode(fields.take(11).joinToString(":"))?.version)
    assertEquals(SystemIconThemeReport.StaticAppearanceMode.PAUSED_PRIMARY,
      SystemIconThemeReport.decode(fields.take(12).joinToString(":"))?.staticAppearanceMode)
    assertNull(SystemIconThemeReport.decode(fields.take(12).joinToString(":"))?.appliedAtMillisOverride)
    assertEquals(SystemIconThemeReport.MaskKind.UNKNOWN,
      SystemIconThemeReport.decode(fields.take(13).joinToString(":"))?.maskKind)
    assertEquals(full, SystemIconThemeReport.decode(full.encode()))
    for (kind in listOf(SystemIconThemeReport.MaskKind.FULL_MASK, SystemIconThemeReport.MaskKind.NONE)) {
      val variant = full.copy(maskKind = kind)
      assertEquals(variant, SystemIconThemeReport.decode(variant.encode()))
    }
  }
}
