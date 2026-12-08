package os.kei.hyper.home.iconpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.data.RecommendedIconMappings

class IconMappingResolverTest {
  private fun art(name: String) = IconPackArtwork.Resource(IconDrawableName(name, "drawable"))
  private fun pack(vararg entries: IconPackEntry) = IconPackDescriptor(
    id = "apk:os.test.icons",
    displayName = "Test Pack",
    format = IconPackFormat.INSTALLED_APK,
    source = IconPackSource.Installed("os.test.icons", 1, 100),
    entries = entries.toList(),
  )

  @Test fun enforcesStrictPrecedenceAndIsolatesThirdPartyTelegramForks() {
    val telegramDay = art("tg_day")
    val telegramNight = art("tg_night")
    val weiboArt = art("weibo")
    val phoneArt = art("phone")
    val entries = arrayOf(
      IconPackEntry("tg", component = IconPackComponent("org.telegram.messenger"), light = telegramDay, dark = telegramNight),
      IconPackEntry("weibo", component = IconPackComponent(RecommendedPackageIcons.WEIBO), light = weiboArt, dark = weiboArt),
      IconPackEntry("phone", component = IconPackComponent(RecommendedPackageIcons.PHONE), light = phoneArt, dark = phoneArt),
    )
    val resolver = IconMappingResolver(pack(*entries), RecommendedIconMappings())

    // Official Beta channel borrows from official Store with TELEGRAM_CHANNEL rule.
    val beta = IconPackComponent("org.telegram.messenger.beta", "org.telegram.messenger.DefaultIcon")
    val betaRes = requireNotNull(resolver.resolve(beta, dark = true))
    assertEquals(IconMappingRule.TELEGRAM_CHANNEL, betaRes.rule)
    assertEquals("tg", betaRes.entry.key)

    // Third-party fork Nnngram is NEVER mapped to official Telegram.
    val nnngram = IconPackComponent("xyz.nextalone.nnngram", "org.telegram.messenger.DefaultIcon")
    assertNull(resolver.resolve(nnngram, dark = false))
    assertNull(resolver.resolve(nnngram, dark = true))
    assertTrue(ForeignLauncherClasses.isThirdPartyTelegramFork(nnngram))
    assertEquals("org.telegram.messenger.DefaultIcon", ForeignLauncherClasses.foreignClass(nnngram))
    assertTrue(ForeignLauncherClasses.needsArchiveShield(nnngram, emptySet()))

    // Official Store's own legacy activity is NOT a foreign class.
    assertNull(ForeignLauncherClasses.foreignClass(
      IconPackComponent("org.telegram.messenger", "org.telegram.ui.LaunchActivity")))
    assertNull(ForeignLauncherClasses.foreignClass(
      IconPackComponent("org.telegram.messenger", ".DefaultIcon")))
    // Official Beta's DefaultIcon belongs to org.telegram.messenger, so it needs shielding when bare collides.
    assertEquals("org.telegram.messenger.DefaultIcon", ForeignLauncherClasses.foreignClass(beta))
    assertFalse(ForeignLauncherClasses.needsArchiveShield(beta, emptySet()))
    assertTrue(ForeignLauncherClasses.needsArchiveShield(beta, setOf("org.telegram.messenger.DefaultIcon")))

    // Companion rules report exact rule identity.
    val weiboLiteRes = requireNotNull(resolver.resolve(IconPackComponent(RecommendedPackageIcons.WEIBO_LITE), dark = false))
    assertEquals(IconMappingRule.WEIBO_LITE, weiboLiteRes.rule)
    val telecomRes = requireNotNull(resolver.resolve(IconPackComponent("com.android.server.telecom"), dark = false))
    assertEquals(IconMappingRule.PHONE_COMPANION, telecomRes.rule)

    // Disabling mappings suppresses all donor rules without affecting exact matches.
    val disabled = IconMappingResolver(pack(*entries), RecommendedIconMappings.NONE)
    assertNull(disabled.resolve(beta, dark = true))
    assertNull(disabled.resolve(IconPackComponent(RecommendedPackageIcons.WEIBO_LITE), dark = false))
    assertNull(disabled.resolve(IconPackComponent("com.android.server.telecom"), dark = false))
    assertEquals(IconMappingRule.EXACT_MATCH,
      disabled.resolve(IconPackComponent("org.telegram.messenger"), dark = false)?.rule)
  }

  @Test fun mtCanaryIsolatesStableLauncherArtworkUnlessMappingIsEnabled() {
    val stable = IconPackComponent("bin.mt.plus", "bin.mt.plus.MainLightIcon")
    val canary = stable.copy(packageName = "bin.mt.plus.canary")
    val alias = requireNotNull(stable.className)
    for (donor in listOf(
      IconPackEntry("component", component = stable, light = art("mt_light")),
      IconPackEntry("native", nativeName = alias, dark = art("mt_night")),
    )) {
      val source = pack(donor, IconPackEntry("package", nativeName = stable.packageName, light = art("mt_package")))
      val off = IconMappingResolver(source, RecommendedIconMappings())
      assertEquals(alias, ForeignLauncherClasses.isolatedForeignClass(canary))
      assertNull(off.index.find(canary))
      assertNull(off.resolve(canary, dark = false))
      assertEquals(donor, off.exactMatch(stable))

      val on = IconMappingResolver(source, RecommendedIconMappings(mtManagerCanary = true))
      val mapped = requireNotNull(on.resolve(canary, dark = true))
      assertEquals(IconMappingRule.MT_MANAGER_CANARY, mapped.rule)
      assertEquals(donor.key, mapped.entry.key)
      assertEquals(canary, mapped.entry.component)
      assertEquals(donor.light ?: donor.dark, mapped.entry.dark)

      val authored = IconPackEntry("canary", nativeName = canary.packageName, light = art("canary"))
      val own = IconMappingResolver(source.copy(entries = source.entries + authored),
        RecommendedIconMappings(mtManagerCanary = true))
      assertEquals(IconMappingResolution(authored, IconMappingRule.EXACT_MATCH), own.resolve(canary, dark = false))
      // Even when a caller supplies a stale bare entry, explicit resolution falls back to Canary's own entry
      // rather than leaking stable's entry or dropping Canary's dedicated artwork.
      val staleBare = IconPackEntry("stale-bare", nativeName = alias, light = art("mt_alias"))
      assertEquals(IconMappingResolution(authored, IconMappingRule.EXACT_MATCH),
        own.resolve(canary, dark = false, existing = staleBare, useExplicitExisting = true))
      val offOwn = IconMappingResolver(source, RecommendedIconMappings(mtManagerCanary = false))
      assertNull(offOwn.resolve(canary, dark = false, existing = staleBare, useExplicitExisting = true))
    }

    val preserved = PreservedIconResources(setOf(canary.packageName), listOf(canary))
    assertTrue(preserved.containsName("${canary.packageName}#$alias"))
    assertTrue(preserved.containsName(canary.packageName))
    assertFalse(preserved.containsName(alias))
    assertFalse(preserved.containsPath("res/drawable-xxhdpi/$alias.png"))
  }

  @Test fun mappingProvenanceManifestRoundTripsDeterministically() {
    val recorder = MappingProvenance.Recorder()
    recorder.shieldedOriginal += "xyz.nextalone.nnngram"
    recorder.shieldedOriginal += "xyz.nextalone.nnngram#org.telegram.messenger.DefaultIcon"
    recorder.shieldedAuthored += "org.telegram.messenger.beta"
    recorder.recordRule("org.telegram.messenger.beta", IconMappingRule.TELEGRAM_CHANNEL)
    recorder.recordRule("com.weico.international", IconMappingRule.WEIBO_LITE)
    recorder.recordRule("com.example.exact", IconMappingRule.EXACT_MATCH) // exact matches are omitted
    recorder.dynamicPorted += "com.android.deskclock"
    recorder.customApplied += "com.example.custom"

    val snapshot = recorder.snapshot()
    val encoded = MappingProvenance.encode(snapshot)
    val decoded = requireNotNull(MappingProvenance.decode(encoded))
    assertEquals(snapshot, decoded)
    assertFalse("com.example.exact" in decoded.mappedRules)
    assertEquals(IconMappingRule.TELEGRAM_CHANNEL, decoded.mappedRules["org.telegram.messenger.beta"])
    assertEquals(IconMappingRule.WEIBO_LITE, decoded.mappedRules["com.weico.international"])
    assertTrue("xyz.nextalone.nnngram" in decoded.shieldedOriginal)
    assertTrue("org.telegram.messenger.beta" in decoded.shieldedAuthored)
    assertTrue("com.android.deskclock" in decoded.dynamicPorted)
    assertTrue("com.example.custom" in decoded.customApplied)
  }

  @Test fun systemAppNameMatcherBlocksGooglePlayStoresAndSupportsTraditionalChinese() {
    for (blocked in listOf("Google Play 商店", "Google Play Store", "Google Play 服务", "快应用服务商店")) {
      assertFalse(blocked, "appmarket" in SystemAppNameMatcher.keys(blocked))
    }
    assertTrue("appmarket" in SystemAppNameMatcher.keys("應用商店"))
    assertTrue("appmarket" in SystemAppNameMatcher.keys("軟體商店"))
    assertTrue("appmarket" in SystemAppNameMatcher.keys("GetApps"))
    assertTrue("phonemanager" in SystemAppNameMatcher.keys("手機管家"))
    assertTrue("phonemanager" in SystemAppNameMatcher.keys("Security"))
    assertTrue("themestore" in SystemAppNameMatcher.keys("主題商店"))
    assertTrue("themestore" in SystemAppNameMatcher.keys("Themes"))
  }
}
