package os.kei.hyper.home.status

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeStatusReportTest {
  private fun accepted(retirement: String? = null) = kotlinx.coroutines.runBlocking {
    val waiter = RuntimeStatusInbox.register(request)
    try {
      assertTrue(RuntimeStatusInbox.accept(ready.encode(), retirement = retirement, now = ready.checkedAtElapsed))
      waiter.core.await().report
    } finally {
      RuntimeStatusInbox.unregister(waiter)
    }
  }

  @Test fun invalidAndUnregisteredReportsCannotPublishState() {
    assertFalse(RuntimeStatusInbox.accept(ready.encode(), now = ready.checkedAtElapsed))
    for (report in listOf(ready.copy(userId = 1), ready.copy(checkedAtElapsed = 99_999))) {
      val waiter = RuntimeStatusInbox.register(request)
      try {
        assertFalse(RuntimeStatusInbox.accept(report.encode(), now = ready.checkedAtElapsed))
        assertEquals(ClientQueryFailure.REPORT_INVALID, kotlinx.coroutines.runBlocking { waiter.core.await().clientFailure })
      } finally {
        RuntimeStatusInbox.unregister(waiter)
      }
    }
  }

  @Test fun retirementDiagnosticsAreOptionalAndDoNotChangeLegacyReports() {
    val sample = RetirementSnapshot(4, 12, RetirementSnapshot.Maintenance.REQUESTED)
    assertEquals(sample, RetirementSnapshot.decode(sample.encode()))
    assertEquals(ready.copy(retirement = sample), accepted(sample.encode()))
    assertEquals(ready.encode(), ready.copy(retirement = sample).encode())
    for (invalid in listOf(null, "", "1|0|REQUESTED|", "-1|1|NONE", "17|2|NONE",
      "3|-1|RUNNING", "3|${Long.MAX_VALUE}|NONE", "0|2|UNKNOWN")) {
      assertNull(RetirementSnapshot.decode(invalid))
      assertEquals(ready, accepted(invalid))
    }
  }


  @Test fun drawerIdleReceiptIsIndependentAndStrict() {
    val report = ready.copy(launcherCapabilities = LauncherRuntimeCapabilities.DRAWER_IDLE,
      launcherAppearance = null, launcherDrawerIdleEnabled = false)
    val restored = requireNotNull(RuntimeStatusReport.decode(report.encode()))
    assertTrue(restored.acknowledgesDrawerIdle(false))
    assertFalse(restored.acknowledgesDrawerIdle(true))
    assertFalse(restored.acknowledgesDrawerBlur(false))
    assertNull(restored.launcherAppearance)
    assertNull(RuntimeStatusReport.decode(report.encode().dropLast(1) + "2"))
    assertNull(RuntimeStatusReport.decode(report.encode().substringBeforeLast('|')))
  }
  @Test fun carouselIdleReceiptIsIndependentAndStrict() {
    val report = ready.copy(launcherCapabilities = LauncherRuntimeCapabilities.CAROUSEL_IDLE,
      launcherAppearance = null, launcherCarouselIdleEnabled = false)
    val restored = requireNotNull(RuntimeStatusReport.decode(report.encode()))
    assertNull(restored.launcherDrawerIdleEnabled)
    assertTrue(restored.acknowledgesCarouselIdle(false))
    assertFalse(restored.acknowledgesCarouselIdle(true))
    assertFalse(restored.acknowledgesDrawerBlur(false))
    assertNull(restored.launcherAppearance)
    assertNull(RuntimeStatusReport.decode(report.encode().dropLast(1) + "2"))
    assertNull(RuntimeStatusReport.decode(report.encode().substringBeforeLast('|')))
  }

  @Test fun unsignedCapabilityWordNeverAliasesMissingAndRejectsOverflow() {
    for ((bits, wire) in listOf(
      null to "-1", 0 to "0", Int.MAX_VALUE to "2147483647",
      Int.MIN_VALUE to "2147483648", -2 to "4294967294", -1 to "4294967295",
    )) {
      val report = ready.copy(launcherCapabilities = bits)
      assertEquals(wire, report.encode().split('|')[19])
      assertEquals(report, RuntimeStatusReport.decode(report.encode()))
    }
    for (invalid in listOf("", "-2", "-2147483648", "4294967296", "18446744073709551615", "x")) {
      val fields = ready.encode().split('|').toMutableList()
      fields[19] = invalid
      assertNull(RuntimeStatusReport.decode(fields.joinToString("|")))
    }
    assertTrue(formatStatusLogLine(ready.copy(launcherCapabilities = -1)).contains("capabilities=0xffffffff"))
    assertTrue(formatStatusLogLine(ready.copy(launcherCapabilities = Int.MIN_VALUE)).contains("capabilities=0x80000000"))
  }

  @Test fun schema24RequiresTickerReceiptAndAllowsAbsentPadZone() {
    for (enabled in listOf(false, true)) {
      val report = ready.copy(launcherCapabilities = Int.MIN_VALUE, launcherMamlTickerIdleEnabled = enabled)
      val wire = report.encode()
      val fields = wire.split('|')
      assertEquals(40, fields.size)
      assertEquals("24", fields.first())
      assertEquals("-1", fields[38])
      assertEquals(if (enabled) "1" else "0", fields[39])
      assertEquals(report, RuntimeStatusReport.decode(wire))
      assertTrue(report.acknowledgesMamlTickerIdle(enabled))
      assertFalse(report.acknowledgesMamlTickerIdle(!enabled))
      assertFalse(report.acknowledgesMamlTickerIdle(null))
      assertFalse(report.copy(launcherCapabilities = Int.MAX_VALUE).acknowledgesMamlTickerIdle(enabled))
      val withDock = report.copy(launcherCapabilities = -1, launcherPadDockTriggerZone = 0)
      assertEquals(withDock, RuntimeStatusReport.decode(withDock.encode()))
      assertNull(RuntimeStatusReport.decode(wire.substringBeforeLast('|')))
      assertNull(RuntimeStatusReport.decode(wire.replaceFirst("24|", "23|").substringBeforeLast('|')))
      for ((index, value) in listOf(39 to "-1", 39 to "2", 38 to "-2", 38 to "1048576", 37 to "2")) {
        assertNull(RuntimeStatusReport.decode(fields.toMutableList().apply { set(index, value) }.joinToString("|")))
      }
    }
  }

  @Test fun padDockReceiptAndBootActiveCapabilityAreStrictAndSchema17Safe() {
    val choice = os.kei.hyper.home.data.PadDockChoice(
      enabled = true, recentCount = 10, compactSpacing = false, showSearchIcon = true, showXiaoaiIcon = false,
      pillPadding = os.kei.hyper.home.data.PadDockPillPadding.SPACIOUS,
      floatingDock = true,
    )
    val inactiveBoot = ready.copy(
      launcherCapabilities = LauncherRuntimeCapabilities.PAD_DOCK or LauncherRuntimeCapabilities.PAD_DOCK_FLOATING,
      launcherPadDockOptions = choice.options,
    )
    val decodedInactive = requireNotNull(RuntimeStatusReport.decode(inactiveBoot.encode()))
    assertEquals(choice.options, decodedInactive.launcherPadDockOptions)
    assertTrue(decodedInactive.acknowledgesPadDock(choice))
    assertFalse(decodedInactive.acknowledgesPadDock(choice.copy(recentCount = 3)))
    assertFalse(decodedInactive.acknowledgesPadDock(choice.copy(pillPadding = os.kei.hyper.home.data.PadDockPillPadding.COMPACT)))
    assertEquals(false, decodedInactive.isPadDockBootActive())
    assertEquals(false, decodedInactive.isPadDockFloatingBootActive())

    // Legacy resident launcher without PAD_DOCK_FLOATING still ACKs with bit 8 stripped.
    val legacyBoot = ready.copy(
      launcherCapabilities = LauncherRuntimeCapabilities.PAD_DOCK or LauncherRuntimeCapabilities.PAD_DOCK_ACTIVE,
      launcherPadDockOptions = choice.options and os.kei.hyper.home.data.PadDockOptions.FLOATING_BIT.inv(),
    )
    assertTrue(legacyBoot.acknowledgesPadDock(choice))
    assertNull(legacyBoot.isPadDockFloatingBootActive())

    val activeBoot = inactiveBoot.copy(
      launcherCapabilities = LauncherRuntimeCapabilities.PAD_DOCK or
        LauncherRuntimeCapabilities.PAD_DOCK_ACTIVE or
        LauncherRuntimeCapabilities.PAD_DOCK_FLOATING or
        LauncherRuntimeCapabilities.PAD_DOCK_FLOATING_ACTIVE,
    )
    val decodedActive = requireNotNull(RuntimeStatusReport.decode(activeBoot.encode()))
    assertEquals(true, decodedActive.isPadDockBootActive())
    assertEquals(true, decodedActive.isPadDockFloatingBootActive())
    assertTrue(decodedActive.acknowledgesPadDock(choice))
    val custom = choice.copy(floatingTriggerLandscapeMask = 0x387)
    val receipt = activeBoot.copy(launcherPadDockTriggerZone = custom.triggerZoneWire)
    val wire = receipt.encode()
    assertEquals(39, wire.split('|').size)
    assertTrue(wire.startsWith("23|"))
    assertTrue(wire.endsWith("|-1|${custom.triggerZoneWire}"))
    assertEquals(receipt, RuntimeStatusReport.decode(wire))
    assertNull(RuntimeStatusReport.decode(wire.substringBeforeLast('|') + "|1048576"))
    assertNull(RuntimeStatusReport.decode(wire.replace("|-1|${custom.triggerZoneWire}", "|2|0")))
    assertTrue(receipt.acknowledgesPadDock(custom))
    assertFalse(receipt.acknowledgesPadDock(choice))
    assertTrue(receipt.acknowledgesPadDock(choice, true))
    assertFalse(activeBoot.acknowledgesPadDock(custom))
    assertTrue(activeBoot.acknowledgesLegacyClampedPadDock(custom))

    // PAD_DOCK_ACTIVE without PAD_DOCK, or FLOATING/FLOATING_ACTIVE without prerequisites, are rejected.
    assertFalse(LauncherRuntimeCapabilities.isValid(LauncherRuntimeCapabilities.PAD_DOCK_ACTIVE))
    assertFalse(LauncherRuntimeCapabilities.isValid(LauncherRuntimeCapabilities.PAD_DOCK_FLOATING))
    assertFalse(LauncherRuntimeCapabilities.isValid(
      LauncherRuntimeCapabilities.PAD_DOCK or LauncherRuntimeCapabilities.PAD_DOCK_FLOATING or
        LauncherRuntimeCapabilities.PAD_DOCK_FLOATING_ACTIVE,
    ))
    val tablet = inactiveBoot.copy(launcherPadDockOptions = os.kei.hyper.home.data.PadDockOptions.forTablet(choice))
    assertTrue(tablet.acknowledgesPadDock(choice, isTabletDevice = true))
    assertFalse(tablet.copy(launcherCapabilities = 0).acknowledgesPadDock(choice, isTabletDevice = true))
    assertFalse(tablet.acknowledgesPadDock(choice))
    assertFalse(tablet.acknowledgesPadDock(choice.copy(recentCount = 3), isTabletDevice = true))
    val legacyClamped = activeBoot.copy(
      launcherPadDockOptions = os.kei.hyper.home.data.PadDockOptions.clampLegacy12Bit(choice.options),
    )
    assertTrue(legacyClamped.acknowledgesLegacyClampedPadDock(choice))
    assertFalse(activeBoot.acknowledgesLegacyClampedPadDock(choice))
    assertFalse(legacyClamped.acknowledgesLegacyClampedPadDock(choice.copy(recentCount = 3)))
    assertFalse(legacyClamped.copy(launcherPadDockOptions = choice.copy(compactSpacing = true).options)
      .acknowledgesLegacyClampedPadDock(choice))

    val emptyFallbackChoice = choice.copy(recentCount = 3, emptyRecentFallback = true)
    val legacy14Bit = activeBoot.copy(
      launcherPadDockOptions = os.kei.hyper.home.data.PadDockOptions.stripEmptyFallback(emptyFallbackChoice.options),
    )
    assertTrue(legacy14Bit.acknowledgesLegacyClampedPadDock(emptyFallbackChoice))
    assertFalse(activeBoot.copy(launcherPadDockOptions = emptyFallbackChoice.options)
      .acknowledgesLegacyClampedPadDock(emptyFallbackChoice))
    val bothExtended = choice.copy(recentCount = 8, emptyRecentFallback = true)
    assertTrue(activeBoot.copy(
      launcherPadDockOptions = os.kei.hyper.home.data.PadDockOptions.stripEmptyFallback(bothExtended.options),
    ).acknowledgesLegacyClampedPadDock(bothExtended))
    assertTrue(activeBoot.copy(
      launcherPadDockOptions = os.kei.hyper.home.data.PadDockOptions.clampLegacy12Bit(bothExtended.options),
    ).acknowledgesLegacyClampedPadDock(bothExtended))
    for (invalid in listOf(0x2006, 0x3fff, 0x7fff, 0x8000)) {
      assertNull(RuntimeStatusReport.decode(inactiveBoot.encode().substringBeforeLast('|') + "|$invalid"))
    }
    assertNull(RuntimeStatusReport.decode(inactiveBoot.encode().substringBeforeLast('|')))
  }

  @Test fun wave2bReceiptsAreIndependentAndStrictAcrossSchemas19And20() {
    val sfs = ready.copy(
      launcherCapabilities = LauncherRuntimeCapabilities.SMALL_FOLDER_SCALE,
      launcherSmallFolderScalePct = 110,
    )
    val decodedSfs = requireNotNull(RuntimeStatusReport.decode(sfs.encode()))
    assertEquals(110, decodedSfs.launcherSmallFolderScalePct)
    assertNull(decodedSfs.launcherDrawerBgOptions)
    assertTrue(decodedSfs.acknowledgesSmallFolderScale(os.kei.hyper.home.data.SmallFolderScaleChoice(110)))
    assertFalse(decodedSfs.acknowledgesSmallFolderScale(os.kei.hyper.home.data.SmallFolderScaleChoice(100)))
    assertNull(RuntimeStatusReport.decode(sfs.encode().substringBeforeLast('|') + "|84"))

    val dbgChoice = os.kei.hyper.home.data.DrawerBackgroundChoice(unlockBlur = true, blurRadiusDp = 80)
    val dbg = ready.copy(
      launcherCapabilities = LauncherRuntimeCapabilities.DRAWER_BACKGROUND,
      launcherDrawerBgOptions = dbgChoice.options,
    )
    val decodedDbg = requireNotNull(RuntimeStatusReport.decode(dbg.encode()))
    assertNull(decodedDbg.launcherSmallFolderScalePct)
    assertEquals(dbgChoice.options, decodedDbg.launcherDrawerBgOptions)
    assertTrue(decodedDbg.acknowledgesDrawerBackground(dbgChoice))
    assertFalse(decodedDbg.acknowledgesDrawerBackground(dbgChoice.copy(blurRadiusDp = 40)))
    assertNull(RuntimeStatusReport.decode(dbg.encode().substringBeforeLast('|') + "|18"))
    assertNull(RuntimeStatusReport.decode(dbg.encode().substringBeforeLast('|') + "|256"))
  }

  @Test fun wave3ReceiptsAreIndependentAndStrictAcrossSchemas21And22() {
    val mhdChoice = os.kei.hyper.home.data.MamlHdScaleChoice(os.kei.hyper.home.data.MamlHdScaleMode.ULTRA_2X)
    val mhd = ready.copy(
      launcherCapabilities = LauncherRuntimeCapabilities.MAML_HD_SCALE,
      launcherMamlHdScaleMode = mhdChoice.wireValue,
    )
    val decodedMhd = requireNotNull(RuntimeStatusReport.decode(mhd.encode()))
    assertEquals(2, decodedMhd.launcherMamlHdScaleMode)
    assertNull(decodedMhd.launcherSearchCapsuleEnabled)
    assertTrue(decodedMhd.acknowledgesMamlHdScale(mhdChoice))
    assertFalse(decodedMhd.acknowledgesMamlHdScale(os.kei.hyper.home.data.MamlHdScaleChoice()))
    assertNull(RuntimeStatusReport.decode(mhd.encode().substringBeforeLast('|') + "|4"))

    val scChoice = os.kei.hyper.home.data.SearchCapsuleChoice(
      os.kei.hyper.home.data.SearchCapsuleMode.CUSTOM_APP, "com.android.chrome",
    )
    val sc = ready.copy(
      launcherCapabilities = LauncherRuntimeCapabilities.SEARCH_CAPSULE,
      launcherSearchCapsuleEnabled = true,
    )
    val decodedSc = requireNotNull(RuntimeStatusReport.decode(sc.encode()))
    assertNull(decodedSc.launcherMamlHdScaleMode)
    assertEquals(true, decodedSc.launcherSearchCapsuleEnabled)
    assertTrue(decodedSc.acknowledgesSearchCapsule(scChoice))
    assertFalse(decodedSc.acknowledgesSearchCapsule(os.kei.hyper.home.data.SearchCapsuleChoice()))
    assertNull(RuntimeStatusReport.decode(sc.encode().substringBeforeLast('|') + "|2"))
  }

  @Test fun transitionCapabilitiesRequireIndividualAcknowledgements() {
    val report = ready.copy(launcherCapabilities = LauncherRuntimeCapabilities.FOLDER_BLUR or
      LauncherRuntimeCapabilities.DRAWER_BLUR, launcherFolderBlurEnabled = false,
      launcherDrawerBlurEnabled = true)
    val restored = requireNotNull(RuntimeStatusReport.decode(report.encode()))
    assertTrue(restored.acknowledgesFolderBlur(false))
    assertFalse(restored.acknowledgesFolderBlur(true))
    assertTrue(restored.acknowledgesDrawerBlur(true))
    assertFalse(restored.acknowledgesDrawerBlur(false))
    assertFalse(ready.acknowledgesFolderBlur(false))
    assertNull(RuntimeStatusReport.decode(report.encode().dropLast(1) + "2"))
    assertNull(RuntimeStatusReport.decode(report.encode() + "|1"))
  }

  @Test fun inboxLogsSanitizedStatusChangesWithoutRepeatingObservations() {
    val unavailable = ready.copy(nativeState = NativeRuntimeState.UNAVAILABLE,
      detail = "broker\nbusy\u0000again\u2028later\u2029now", launcherCapabilities = 0)
    val summary = "Launcher runtime UNAVAILABLE user=${ready.userId} module=${ready.moduleVersion}" +
      " pid=9700 start=3210 capabilities=0x0 detail=broker busy again later now"
    assertEquals(summary, formatStatusLogLine(unavailable))
    val logged = mutableListOf<String>()
    var acceptLogs = false
    val record: (String) -> Boolean = {
      if (acceptLogs) {
        logged += it
        true
      } else false
    }
    RuntimeStatusInbox.resetLogForTests()
    try {
      assertEquals(ready, accepted())
      // Filtered-out entries must not suppress logging once the level enables them.
      RuntimeStatusInbox.logStatusChange(ready, record)
      assertTrue(logged.isEmpty())
      acceptLogs = true
      RuntimeStatusInbox.logStatusChange(ready, record)
      RuntimeStatusInbox.logStatusChange(ready.copy(checkedAtElapsed = ready.checkedAtElapsed + 1L), record)
      RuntimeStatusInbox.logStatusChange(unavailable, record)
      RuntimeStatusInbox.logStatusChange(unavailable, record)
      RuntimeStatusInbox.logStatusChange(ready, record)
      assertEquals(listOf(formatStatusLogLine(ready), summary, formatStatusLogLine(ready)), logged)
      assertEquals(
        "Launcher runtime READY user=${ready.userId} module=${ready.moduleVersion}" +
          " pid=9700 start=3210 capabilities=0x4000 nativeStale=true",
        formatStatusLogLine(ready.copy(launcherCapabilities = LauncherRuntimeCapabilities.RECENTS_WHITE_BACKING),
          nativeStale = true),
      )
      assertEquals(
        "Launcher runtime READY user=${ready.userId} module=${ready.moduleVersion} pid=9700 start=3210",
        formatStatusLogLine(ready, nativeStale = false),
      )

      val themeLogged = mutableListOf<String>()
      var acceptThemes = false
      val recordTheme: (String) -> Boolean = {
        if (acceptThemes) {
          themeLogged += it
          true
        } else false
      }
      val fullMaskTheme = SystemIconThemeReport(
        source = SystemIconThemeReport.Source.THEME,
        title = "Private Title",
        archivePath = "/data/system/theme/icons",
        resourceCount = 42,
        nightResourceCount = 12,
        complete = true,
        revision = "rev:1",
        localId = "secret-local-id",
        staticAppearanceMode = SystemIconThemeReport.StaticAppearanceMode.LIGHT,
        maskKind = SystemIconThemeReport.MaskKind.FULL_MASK,
      )
      RuntimeStatusInbox.logThemeChange(fullMaskTheme, recordTheme)
      assertTrue(themeLogged.isEmpty())
      acceptThemes = true
      RuntimeStatusInbox.logThemeChange(fullMaskTheme, recordTheme)
      RuntimeStatusInbox.logThemeChange(fullMaskTheme.copy(revision = "rev:2"), recordTheme)
      val legacyTheme = fullMaskTheme.copy(maskKind = SystemIconThemeReport.MaskKind.LEGACY)
      RuntimeStatusInbox.logThemeChange(legacyTheme, recordTheme)
      assertEquals(
        listOf(
          "Active icon theme source=THEME resources=42 night=12 mask=FULL_MASK static=LIGHT complete=true",
          "Active icon theme source=THEME resources=42 night=12 mask=LEGACY static=LIGHT complete=true",
        ),
        themeLogged,
      )
      assertFalse(themeLogged.any { it.contains("Private Title") || it.contains("secret-local-id") || it.contains("/data/") })
    } finally {
      RuntimeStatusInbox.resetLogForTests()
    }
  }

  @Test fun schemaTwelveAppendsLabelBadgeAckWithoutMovingOlderFields() {
    for (style in listOf(null) + os.kei.hyper.home.data.LauncherGlassStyle.entries.map { it.nativeValue }) {
      val report = ready.copy(launcherGlassAvailable = true, launcherGlassStyle = style,
        launcherIconDimmingActive = true, launcherIconDimmingBrightness = 204,
        launcherMamlZipShareEnabled = true, launcherMamlZipReleaseEnabled = false,
        launcherBgThreadPriorityEnabled = true, launcherLabelBadgeDimmingActive = true)
      val fields = report.encode().split('|')
      assertEquals(27, fields.size)
      assertEquals("12", fields[0])
      assertEquals(ready.encode().split('|').subList(1, 17), fields.subList(1, 17))
      assertEquals("1", fields[17])
      assertEquals((style ?: -1).toString(), fields[18])
      assertEquals("-1", fields[19])
      assertEquals("-1", fields[20])
      assertEquals("1", fields[21])
      assertEquals("204", fields[22])
      assertEquals("1", fields[23])
      assertEquals("0", fields[24])
      assertEquals("1", fields[25])
      assertEquals("1", fields[26])
      assertEquals(report, RuntimeStatusReport.decode(report.encode()))
    }
    assertEquals(listOf("0", "-1", "-1", "-1", "-1", "-1", "-1", "-1", "-1", "-1"), ready.encode().split('|').takeLast(10))
    for ((schema, size) in listOf(
      "1" to 11, "2" to 12, "3" to 13, "4" to 16, "5" to 17,
      "6" to 19, "7" to 20, "8" to 21, "9" to 23, "10" to 25, "11" to 26,
    )) {
      val old = ready.encode().split('|').take(size).toMutableList().apply { this[0] = schema }.joinToString("|")
      assertEquals(ready, RuntimeStatusReport.decode(old))
      assertFalse(RuntimeStatusReport.decode(old)!!.launcherGlassAvailable)
      assertNull(RuntimeStatusReport.decode(old)!!.launcherGlassStyle)
      assertNull(RuntimeStatusReport.decode(old)!!.launcherCapabilities)
      assertNull(RuntimeStatusReport.decode(old)!!.launcherSearchGlassStyle)
      assertNull(RuntimeStatusReport.decode(old)!!.launcherIconDimmingActive)
      assertNull(RuntimeStatusReport.decode(old)!!.launcherIconDimmingBrightness)
      assertNull(RuntimeStatusReport.decode(old)!!.launcherMamlZipShareEnabled)
      assertNull(RuntimeStatusReport.decode(old)!!.launcherMamlZipReleaseEnabled)
      assertNull(RuntimeStatusReport.decode(old)!!.launcherBgThreadPriorityEnabled)
      assertNull(RuntimeStatusReport.decode(old)!!.launcherLabelBadgeDimmingActive)
      assertNull(RuntimeStatusReport.decode(old)!!.supportsLauncherCapability(LauncherRuntimeCapabilities.DOCK))
      assertNull(RuntimeStatusReport.decode(old + "|0"))
      assertNull(RuntimeStatusReport.decode(old.substringBeforeLast('|')))
    }
    assertNull(RuntimeStatusReport.decode(ready.copy(launcherIconDimmingActive = false,
      launcherIconDimmingBrightness = 204).encode()))
    assertNull(RuntimeStatusReport.decode(ready.copy(launcherIconDimmingActive = true,
      launcherIconDimmingBrightness = 127).encode()))
    val ack = ready.copy(launcherCapabilities = LauncherRuntimeCapabilities.ICON_DIMMING,
      launcherIconDimmingActive = true, launcherIconDimmingBrightness = 204)
    assertTrue(ack.acknowledgesIconDimming(true, 204))
    assertFalse(ack.acknowledgesIconDimming(true, 200))
    assertFalse(ack.acknowledgesIconDimming(false, 255))
  }

  @Test fun capabilitiesAllowZeroAndRequireKnownBitsAndAResidentLauncherIdentity() {
    assertEquals(8192, LauncherRuntimeCapabilities.PERSISTENT_CHANNEL)
    assertEquals(16384, LauncherRuntimeCapabilities.RECENTS_WHITE_BACKING)
    assertEquals(1 shl 22, LauncherRuntimeCapabilities.PAD_DOCK)
    assertEquals(1 shl 23, LauncherRuntimeCapabilities.PAD_DOCK_ACTIVE)
    assertEquals(1 shl 24, LauncherRuntimeCapabilities.PAD_DOCK_FLOATING)
    assertEquals(1 shl 25, LauncherRuntimeCapabilities.PAD_DOCK_FLOATING_ACTIVE)
    assertEquals(1 shl 26, LauncherRuntimeCapabilities.PAD_RECENTS)
    assertEquals(1 shl 27, LauncherRuntimeCapabilities.SMALL_FOLDER_SCALE)
    assertEquals(1 shl 28, LauncherRuntimeCapabilities.DRAWER_BACKGROUND)
    assertEquals(1 shl 29, LauncherRuntimeCapabilities.MAML_HD_SCALE)
    assertEquals(1 shl 30, LauncherRuntimeCapabilities.SEARCH_CAPSULE)
    assertEquals(Int.MIN_VALUE, LauncherRuntimeCapabilities.MAML_TICKER_IDLE)
    assertEquals(-1, LauncherRuntimeCapabilities.KNOWN)
    val constrainedBits = intArrayOf(
      LauncherRuntimeCapabilities.LABELS,
      LauncherRuntimeCapabilities.DOCK,
      LauncherRuntimeCapabilities.GLASS,
      LauncherRuntimeCapabilities.DOCK_LAYOUT,
      LauncherRuntimeCapabilities.GLASS_PAIR,
      LauncherRuntimeCapabilities.DOCK_HORIZONTAL_PADDING,
      LauncherRuntimeCapabilities.APPEARANCE,
      LauncherRuntimeCapabilities.INDEPENDENT_TITLES,
      LauncherRuntimeCapabilities.PAD_DOCK,
      LauncherRuntimeCapabilities.PAD_DOCK_ACTIVE,
      LauncherRuntimeCapabilities.PAD_DOCK_FLOATING,
      LauncherRuntimeCapabilities.PAD_DOCK_FLOATING_ACTIVE,
    )
    val unconstrainedMask = LauncherRuntimeCapabilities.KNOWN and constrainedBits.fold(0, Int::or).inv()
    for (mask in 0 until (1 shl constrainedBits.size)) {
      var constrained = 0
      for (i in constrainedBits.indices) {
        if (mask and (1 shl i) != 0) constrained = constrained or constrainedBits[i]
      }
      val expectedValid =
        (constrained and (1 shl 23) == 0 || constrained and (1 shl 22) != 0) &&
        (constrained and (1 shl 24) == 0 || constrained and (1 shl 22) != 0) &&
        (constrained and (1 shl 25) == 0 ||
          constrained and ((1 shl 24) or (1 shl 23)) == ((1 shl 24) or (1 shl 23))) &&
        (constrained and (1 shl 21) == 0 || constrained and 65536 != 0) &&
        (constrained and 65536 == 0 || constrained and 4 != 0) &&
        (constrained and 64 == 0 || constrained and 16 != 0) &&
        (constrained and 128 == 0 || constrained and 40 == 40)
      assertEquals("isValid mismatch for $constrained", expectedValid, LauncherRuntimeCapabilities.isValid(constrained))
      assertEquals(
        "isValid mismatch with unconstrained bits for $constrained",
        expectedValid,
        LauncherRuntimeCapabilities.isValid(constrained or unconstrainedMask),
      )
    }
    val sampled = buildSet {
      add(0)
      add(LauncherRuntimeCapabilities.KNOWN)
      for (bit in 0..31) {
        add(1 shl bit)
        add(LauncherRuntimeCapabilities.KNOWN and (1 shl bit).inv())
      }
      add(LauncherRuntimeCapabilities.DOCK or LauncherRuntimeCapabilities.DOCK_LAYOUT or LauncherRuntimeCapabilities.DOCK_HORIZONTAL_PADDING)
      add(LauncherRuntimeCapabilities.PAD_DOCK or LauncherRuntimeCapabilities.PAD_DOCK_ACTIVE)
      add(LauncherRuntimeCapabilities.PAD_DOCK or LauncherRuntimeCapabilities.PAD_DOCK_ACTIVE or
        LauncherRuntimeCapabilities.PAD_DOCK_FLOATING or LauncherRuntimeCapabilities.PAD_DOCK_FLOATING_ACTIVE)
      add(LauncherRuntimeCapabilities.GLASS or LauncherRuntimeCapabilities.GLASS_PAIR)
      add(LauncherRuntimeCapabilities.LABELS or LauncherRuntimeCapabilities.APPEARANCE or LauncherRuntimeCapabilities.INDEPENDENT_TITLES)
    }
    for (bits in sampled) {
      val report = ready.copy(launcherCapabilities = bits)
      if (LauncherRuntimeCapabilities.isValid(bits))
        assertEquals(report, RuntimeStatusReport.decode(report.encode()))
      else assertNull("Extension capability needs its base capabilities: $bits", RuntimeStatusReport.decode(report.encode()))
    }
    for (bits in listOf(Int.MIN_VALUE or 64, 64, 65, 128, 65536,
      LauncherRuntimeCapabilities.PAD_DOCK_ACTIVE,
      LauncherRuntimeCapabilities.PAD_DOCK_FLOATING, LauncherRuntimeCapabilities.PAD_DOCK_FLOATING_ACTIVE))
      assertNull(RuntimeStatusReport.decode(ready.copy(launcherCapabilities = bits).encode()))
    val recentsReport = ready.copy(launcherCapabilities = LauncherRuntimeCapabilities.RECENTS_WHITE_BACKING)
    assertEquals(true, recentsReport.supportsLauncherCapability(LauncherRuntimeCapabilities.RECENTS_WHITE_BACKING))
    assertEquals(false, ready.copy(launcherCapabilities = 16383)
      .supportsLauncherCapability(LauncherRuntimeCapabilities.RECENTS_WHITE_BACKING))
    for (unbound in listOf(
      ready.copy(launcherPid = null, launcherStartTicks = null),
      ready.copy(launcherPid = 0), ready.copy(launcherStartTicks = 0),
      ready.copy(launcherPid = -1), ready.copy(launcherStartTicks = -1),
    )) {
      for (bits in listOf(0, 8)) {
        assertNull(RuntimeStatusReport.decode(unbound.copy(launcherCapabilities = bits).encode()))
        assertEquals(null, unbound.copy(launcherCapabilities = bits).supportsLauncherCapability(8))
      }
    }
  }

  @Test fun diagnosticOnlyZeroCapabilitiesRemainDistinctFromAnUnknownGreeting() {
    val zero = ready.copy(nativeState = NativeRuntimeState.UNAVAILABLE,
      detail = NativeRuntimeDiagnostic.MONET_CAPABILITY_UNAVAILABLE, launcherCapabilities = 0)
    val decoded = requireNotNull(RuntimeStatusReport.decode(zero.encode()))
    assertEquals(zero, decoded)
    assertEquals(0, decoded.launcherCapabilities)
    assertTrue(decoded.hasMissingMonetCapability)
    for (bit in listOf(1, 2, 4, 8, 16, 32, 64))
      assertEquals(false, decoded.supportsLauncherCapability(bit))

    val unknown = zero.copy(launcherCapabilities = null)
    assertEquals(unknown, RuntimeStatusReport.decode(unknown.encode()))
    assertNull(RuntimeStatusReport.decode(unknown.encode())!!.launcherCapabilities)
    assertNull(unknown.supportsLauncherCapability(LauncherRuntimeCapabilities.DOCK))
    assertEquals("-1", unknown.encode().split('|')[19])
    assertEquals("0", zero.encode().split('|')[19])
    assertEquals("-1", zero.encode().split('|')[20])
    assertEquals(unknown, RuntimeStatusReport.decode(zero.encode().split('|').take(19).toMutableList()
      .apply { this[0] = "6" }.joinToString("|")))
  }

  @Test fun capabilitiesRemainIndependentOfMonetReadinessAndLegacyGlassBoolean() {
    val report = ready.copy(nativeState = NativeRuntimeState.UNAVAILABLE,
      launcherCapabilities = LauncherRuntimeCapabilities.DOCK)
    assertEquals(report, RuntimeStatusReport.decode(report.encode()))
    assertEquals(true, report.supportsLauncherCapability(LauncherRuntimeCapabilities.DOCK))
    assertEquals(false, report.supportsLauncherCapability(LauncherRuntimeCapabilities.GLASS))
    assertEquals(null, report.copy(nativeState = NativeRuntimeState.INACTIVE_USER)
      .supportsLauncherCapability(LauncherRuntimeCapabilities.DOCK))
  }

  @Test fun launcherGlassAvailabilityIsIndependentOfMonetAndNeverAnAckByItself() {
    val report = ready.copy(nativeState = NativeRuntimeState.UNAVAILABLE, launcherPid = null,
      launcherStartTicks = null, launcherGlassAvailable = true)
    assertEquals(report, RuntimeStatusReport.decode(report.encode()))
    assertFalse(report.acknowledgesLauncherGlass(os.kei.hyper.home.data.LauncherGlassStyle.SYSTEM))
    for (style in os.kei.hyper.home.data.LauncherGlassStyle.entries) {
      val accepted = report.copy(launcherGlassStyle = style.nativeValue)
      assertEquals(accepted, RuntimeStatusReport.decode(accepted.encode()))
      assertTrue(accepted.acknowledgesLauncherGlass(style))
      assertFalse(accepted.acknowledgesLauncherGlass(null))
      assertFalse(accepted.copy(launcherGlassAvailable = false).acknowledgesLauncherGlass(style))
      assertFalse(accepted.copy(nativeState = NativeRuntimeState.INACTIVE_USER).acknowledgesLauncherGlass(style))
      assertFalse(accepted.acknowledgesLauncherGlass(
        os.kei.hyper.home.data.LauncherGlassStyle.entries[(style.ordinal + 1) % 3]))
    }
  }

  @Test fun malformedOrContradictoryGlassFieldsCannotBecomeAnAcceptedStyle() {
    for (available in listOf("-1", "2", "true", "")) {
      assertNull(RuntimeStatusReport.decode(ready.encode().split('|').toMutableList()
        .apply { this[17] = available }.joinToString("|")))
    }
    for (style in listOf("-2", "3", "2147483648", "")) {
      assertNull(RuntimeStatusReport.decode(ready.copy(launcherGlassAvailable = true).encode().split('|')
        .toMutableList().apply { this[18] = style }.joinToString("|")))
    }
    for (style in 0..2)
      assertNull(RuntimeStatusReport.decode(ready.copy(launcherGlassStyle = style).encode()))
    assertNull(RuntimeStatusReport.decode(ready.encode().split('|').dropLast(1).joinToString("|")))
    assertNull(RuntimeStatusReport.decode(ready.encode() + "|0"))
  }

  @Test fun oldCapabilityFailuresRemainDistinctFromAnUnreachableLauncher() {
    val missing = ready.copy(nativeState = NativeRuntimeState.UNAVAILABLE, launcherPid = null,
      launcherStartTicks = null, detail = NativeRuntimeDiagnostic.MONET_CAPABILITY_UNAVAILABLE)
    val legacy = missing.encode().split('|').take(11).toMutableList().apply { this[0] = "1" }.joinToString("|")
    assertTrue(RuntimeStatusReport.decode(legacy)!!.hasMissingMonetCapability)
    assertTrue(RuntimeStatusReport.decode(missing.encode())!!.hasMissingMonetCapability)
    assertFalse(missing.copy(detail = "endpoint: deadline exceeded").hasMissingMonetCapability)
    assertFalse(ready.copy(detail = missing.detail).hasMissingMonetCapability)
  }

  @Test fun dockAckHasItsOwnIdentityEvenWhenMonetIsUnavailable() {
    val report = ready.copy(nativeState = NativeRuntimeState.UNAVAILABLE, launcherPid = null,
      launcherStartTicks = null, dockGlassEnabled = true, dockGlassPid = 9701, dockGlassStartTicks = 3211, dockGlassCornerStyle = 1)
    assertEquals(report, RuntimeStatusReport.decode(report.encode()))
    assertEquals(report.copy(dockGlassEnabled = false),
      RuntimeStatusReport.decode(report.copy(dockGlassEnabled = false).encode()))
    assertNull(RuntimeStatusReport.decode(report.copy(dockGlassPid = null).encode()))
    assertNull(RuntimeStatusReport.decode(report.copy(dockGlassStartTicks = null).encode()))
    assertNull(RuntimeStatusReport.decode(report.copy(dockGlassEnabled = null).encode()))
    assertNull(RuntimeStatusReport.decode(report.encode().split('|').toMutableList()
      .apply { this[13] = "2" }.joinToString("|")))
    val v3 = ready.encode().split('|').take(13).toMutableList().apply { this[0] = "3" }.joinToString("|")
    assertEquals(ready, RuntimeStatusReport.decode(v3))
  }

  @Test fun dockStyleRequiresAnExactCompleteAckAndV4CanOnlyAcknowledgeRounded() {
    val choice = os.kei.hyper.home.data.DockGlassChoice(
      enabled = true,
      cornerStyle = os.kei.hyper.home.data.DockGlassCornerStyle.RECENTS,
      verticalPaddingDp = os.kei.hyper.home.data.DockGlassChoice.LEGACY_WIRE_VERTICAL_PADDING_DP,
    )
    val report = ready.copy(dockGlassEnabled = true, dockGlassPid = 9701,
      dockGlassStartTicks = 3211, dockGlassCornerStyle = 1)
    for (style in 0..1) for (enabled in listOf(false, true)) {
      val observation = report.copy(dockGlassCornerStyle = style, dockGlassEnabled = enabled)
      assertEquals(observation, RuntimeStatusReport.decode(observation.encode()))
    }
    assertTrue(report.acknowledgesDockGlass(choice))
    assertFalse(report.copy(dockGlassCornerStyle = 0).acknowledgesDockGlass(choice))
    assertFalse(report.copy(dockGlassEnabled = false).acknowledgesDockGlass(choice))
    assertFalse(report.copy(dockGlassPid = null).acknowledgesDockGlass(choice))
    assertFalse(report.copy(dockGlassCornerStyle = null).acknowledgesDockGlass(choice))
    assertFalse(report.acknowledgesDockGlass(null))
    for (style in listOf(null, -1, 5)) {
      assertNull(RuntimeStatusReport.decode(report.copy(dockGlassCornerStyle = style).encode()))
    }
    assertNull(RuntimeStatusReport.decode(ready.copy(dockGlassCornerStyle = 1).encode()))
    val legacy = report.encode().split('|').take(16).toMutableList().apply { this[0] = "4" }.joinToString("|")
    val decoded = RuntimeStatusReport.decode(legacy)!!
    assertEquals(report.copy(dockGlassCornerStyle = 0), decoded)
    assertFalse(decoded.acknowledgesDockGlass(choice))
    assertTrue(decoded.acknowledgesDockGlass(choice.copy(cornerStyle = os.kei.hyper.home.data.DockGlassCornerStyle.ROUNDED)))
    val noDockV4 = ready.encode().split('|').take(16).toMutableList().apply { this[0] = "4" }.joinToString("|")
    assertEquals(ready, RuntimeStatusReport.decode(noDockV4))
  }

  @Test fun rawDockGeometryRoundTripsWithoutChangingTheSchemaAndAckChecksEveryActiveField() {
    val choice = os.kei.hyper.home.data.DockGlassChoice(true,
      os.kei.hyper.home.data.DockGlassCornerStyle.CUSTOM, 0, -48, 64, -16)
    val report = ready.copy(dockGlassEnabled = true, dockGlassPid = 9000,
      dockGlassStartTicks = 123L, dockGlassCornerStyle = choice.options)
    assertEquals(report, RuntimeStatusReport.decode(report.encode()))
    assertEquals("12", report.encode().substringBefore('|'))
    assertTrue(report.acknowledgesDockGlass(choice))
    for (different in listOf(choice.copy(verticalPaddingDp = 32),
      choice.copy(verticalOffsetDp = 96), choice.copy(customRadiusDp = 24), choice.copy(horizontalPaddingDeltaDp = 24),
      choice.copy(cornerStyle = os.kei.hyper.home.data.DockGlassCornerStyle.PAD))) {
      assertFalse(report.acknowledgesDockGlass(different))
    }
    for (invalid in listOf(5, 1 or (34 shl 3), 4 or (65 shl 9),
      1 or (24 shl 9), 1 or (97 shl 16), 25 shl 24, 1 shl 30)) {
      assertNull(RuntimeStatusReport.decode(report.copy(dockGlassCornerStyle = invalid).encode()))
    }
    val legacy = report.copy(dockGlassCornerStyle = 1)
    val legacyChoice = os.kei.hyper.home.data.DockGlassChoice(
      enabled = true,
      cornerStyle = os.kei.hyper.home.data.DockGlassCornerStyle.RECENTS,
      verticalPaddingDp = os.kei.hyper.home.data.DockGlassChoice.LEGACY_WIRE_VERTICAL_PADDING_DP,
    )
    assertTrue(legacy.acknowledgesDockGlass(legacyChoice))
    assertFalse(legacy.acknowledgesDockGlass(os.kei.hyper.home.data.DockGlassChoice(true)))
    assertFalse(legacy.acknowledgesDockGlass(legacyChoice.copy(verticalPaddingDp = 0)))
    assertFalse(legacy.acknowledgesDockGlass(legacyChoice.copy(verticalOffsetDp = 1)))
  }

  @Test fun appearanceAckRequiresCurrentLabelSupportAndValidBits() {
    val withOptions = ready.copy(launcherCapabilities = 65540, launcherLabelMode = 2, launcherAppearance = 14)
    assertEquals(withOptions, RuntimeStatusReport.decode(withOptions.encode()))
    val titles = withOptions.copy(launcherCapabilities = 65540 or LauncherRuntimeCapabilities.INDEPENDENT_TITLES)
    for (options in 0..256) {
      val valid = options < 256 && options and 3 != 3 && options and 48 != 48
      val report = titles.copy(launcherAppearance = options)
      assertEquals(if (valid) report else null, RuntimeStatusReport.decode(report.encode()))
      val legacy = withOptions.copy(launcherAppearance = options)
      assertEquals(if (valid && options < 16) legacy else null, RuntimeStatusReport.decode(legacy.encode()))
    }
    assertNull(RuntimeStatusReport.decode(withOptions.copy(launcherLabelMode = null).encode()))
    assertNull(RuntimeStatusReport.decode(withOptions.copy(launcherCapabilities = 4).encode()))
  }

  @Test fun labelAcknowledgementsRoundTripAndOldReportsRemainReadable() {
    for (mode in 0..2) {
      val report = ready.copy(launcherLabelMode = mode)
      assertEquals(report, RuntimeStatusReport.decode(report.encode()))
    }
    val legacy = ready.encode().split('|').take(12).toMutableList().apply { this[0] = "2" }.joinToString("|")
    assertEquals(ready, RuntimeStatusReport.decode(legacy))
    assertNull(RuntimeStatusReport.decode(ready.copy(launcherLabelMode = 3).encode()))
  }

  private val request = RuntimeStatusRequest("6ad7c033-914d-4adc-b7a9-794be04328ad", 0, 100_000)
  private val ready = RuntimeStatusReport(
    request.id, request.userId, 123, 100_500, NativeRuntimeState.READY,
    launcherPid = 9700, launcherStartTicks = 3210,
    refresh = IconRefreshReceipt(55, 1_793_373_931_000),
  )

  @Test
  fun readyObservationRoundTripsWithActualProcessAndCallbackReceipt() {
    assertEquals(ready, RuntimeStatusReport.decode(ready.encode()))
  }

  @Test
  fun iconThemeInventoryTravelsWithTheAuthenticatedObservation() {
    val theme = SystemIconThemeReport(SystemIconThemeReport.Source.THEME, "Day | Night : icons",
      "/data/system/theme/icons", 40, 12, true, "source-inode:3")
    val report = ready.copy(iconTheme = theme)
    assertEquals(report, RuntimeStatusReport.decode(report.encode()))
    val legacy = ready.encode().split('|').take(11).toMutableList().apply { this[0] = "1" }.joinToString("|")
    assertEquals(ready, RuntimeStatusReport.decode(legacy))
    assertNull(SystemIconThemeReport.decode(theme.copy(nightResourceCount = 41).encode()))
  }

  @Test
  fun failureKeepsItsReasonButDoesNotInheritAnOldSuccessfulIdentity() {
    val failed = ready.copy(nativeState = NativeRuntimeState.UNAVAILABLE,
      launcherPid = null, launcherStartTicks = null, refresh = null, detail = "peer | timeout\nreason")
    val decoded = RuntimeStatusReport.decode(failed.encode())!!
    assertEquals(failed, decoded)
    assertNull(decoded.launcherPid)
    assertNull(decoded.launcherStartTicks)
  }

  @Test
  fun readinessRequiresACompleteProcessIdentity() {
    assertNull(RuntimeStatusReport.decode(ready.copy(launcherPid = null).encode()))
    assertNull(RuntimeStatusReport.decode(ready.copy(launcherStartTicks = null).encode()))
  }

  @Test
  fun staleAndForeignRepliesCannotSatisfyTheCurrentRequest() {
    assertTrue(ready.matches(request, 101_000))
    assertFalse(ready.copy(requestId = "previous-request").matches(request, 101_000))
    assertFalse(ready.copy(userId = 10).matches(request, 101_000))
    assertFalse(ready.copy(checkedAtElapsed = 99_999).matches(request, 101_000))
    assertFalse(ready.matches(request, 100_499))
    assertFalse(ready.matches(request, request.startedAtElapsed + RuntimeStatusRequest.REQUEST_LIFETIME_MS + 1))
    assertFalse(ready.matches(request, ready.checkedAtElapsed + RuntimeStatusReport.FRESHNESS_MS + 1))
  }

  @Test
  fun cachedReadinessExpiresAndCannotSurviveAResetElapsedClock() {
    assertTrue(ready.isFresh(ready.checkedAtElapsed + RuntimeStatusReport.FRESHNESS_MS))
    assertFalse(ready.isFresh(ready.checkedAtElapsed + RuntimeStatusReport.FRESHNESS_MS + 1))
    assertFalse(ready.isFresh(100))
  }

  @Test
  fun requestsDoNotReplayAfterExpiryOrWithAFutureClock() {
    assertTrue(request.isPending(request.startedAtElapsed))
    assertTrue(request.isPending(request.startedAtElapsed + RuntimeStatusRequest.REQUEST_LIFETIME_MS))
    assertFalse(request.isPending(request.startedAtElapsed + RuntimeStatusRequest.REQUEST_LIFETIME_MS + 1))
    assertFalse(request.isPending(request.startedAtElapsed - 1))
    assertFalse(request.copy(startedAtElapsed = -1).isPending(0))
  }

  @Test
  fun unsupportedAndMalformedReceiptsDoNotBecomeReadiness() {
    assertNull(RuntimeStatusReport.decode(null))
    assertNull(RuntimeStatusReport.decode(""))
    assertNull(RuntimeStatusReport.decode("999|" + ready.encode().substringAfter('|')))
    assertNull(RuntimeStatusReport.decode(ready.encode().replace("READY", "RUNNING")))
    assertNull(RuntimeStatusReport.decode(ready.encode() + "|extra"))
    assertNull(RuntimeStatusReport.decode(ready.encode() + "not base64!"))
  }

  @Test
  fun launcherRestartOutcomeMapsRestartedAndNoProcessToSent() {
    assertEquals(LauncherRestartControl.SENT, LauncherRestartControl.resultCodeForOutcome("restarted"))
    assertEquals(LauncherRestartControl.SENT, LauncherRestartControl.resultCodeForOutcome("restarted uid=0"))
    assertEquals(LauncherRestartControl.SENT, LauncherRestartControl.resultCodeForOutcome("no launcher process"))
    assertEquals(LauncherRestartControl.UNAVAILABLE, LauncherRestartControl.resultCodeForOutcome("skipped"))
    assertEquals(LauncherRestartControl.UNAVAILABLE, LauncherRestartControl.resultCodeForOutcome("failed"))
    assertTrue(LauncherRestartControl.valid(deadline = 1_500L, now = 1_000L))
    assertFalse(LauncherRestartControl.valid(deadline = 1_000L, now = 1_000L))
    assertFalse(LauncherRestartControl.valid(deadline = 10_000L, now = 1_000L))
  }

  @Test
  fun padRecentsSchema18RoundTripsWithAndWithoutPadDockAck() {
    val withDock = ready.copy(
      launcherCapabilities = LauncherRuntimeCapabilities.PAD_DOCK or LauncherRuntimeCapabilities.PAD_RECENTS,
      launcherPadDockOptions = 15,
      launcherPadRecentsEnabled = true,
    )
    val encodedWithDock = withDock.encode()
    assertTrue(encodedWithDock.startsWith("18|"))
    assertEquals(withDock, RuntimeStatusReport.decode(encodedWithDock))
    assertTrue(withDock.acknowledgesPadRecents(os.kei.hyper.home.data.PadRecentsChoice(enabled = true)))
    assertFalse(withDock.acknowledgesPadRecents(os.kei.hyper.home.data.PadRecentsChoice(enabled = false)))

    val withoutDock = ready.copy(
      launcherCapabilities = LauncherRuntimeCapabilities.PAD_RECENTS,
      launcherPadDockOptions = null,
      launcherPadRecentsEnabled = false,
    )
    val encodedWithoutDock = withoutDock.encode()
    assertTrue(encodedWithoutDock.startsWith("18|"))
    assertEquals(withoutDock, RuntimeStatusReport.decode(encodedWithoutDock))
    assertTrue(withoutDock.acknowledgesPadRecents(os.kei.hyper.home.data.PadRecentsChoice(enabled = false)))
    assertFalse(
      withoutDock.copy(launcherCapabilities = 0)
        .acknowledgesPadRecents(os.kei.hyper.home.data.PadRecentsChoice(enabled = false)),
    )
  }
}
