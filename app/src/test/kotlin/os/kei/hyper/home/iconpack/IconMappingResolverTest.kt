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

  @Test fun mappingProvenanceManifestRoundTripsDeterministically() {
    val recorder = MappingProvenance.Recorder()
    recorder.shieldedOriginal += "xyz.nextalone.nnngram"
    recorder.shieldedOriginal += "xyz.nextalone.nnngram#org.telegram.messenger.DefaultIcon"
    recorder.shieldedAuthored += "org.telegram.messenger.beta"
    recorder.recordRule("org.telegram.messenger.beta", IconMappingRule.TELEGRAM_CHANNEL)
    recorder.recordRule("com.weico.international", IconMappingRule.WEIBO_LITE)
    recorder.recordRule("com.example.exact", IconMappingRule.EXACT_MATCH) // exact matches are omitted

    val snapshot = recorder.snapshot()
    val encoded = MappingProvenance.encode(snapshot)
    val decoded = requireNotNull(MappingProvenance.decode(encoded))
    assertEquals(snapshot, decoded)
    assertFalse("com.example.exact" in decoded.mappedRules)
    assertEquals(IconMappingRule.TELEGRAM_CHANNEL, decoded.mappedRules["org.telegram.messenger.beta"])
    assertEquals(IconMappingRule.WEIBO_LITE, decoded.mappedRules["com.weico.international"])
    assertTrue("xyz.nextalone.nnngram" in decoded.shieldedOriginal)
    assertTrue("org.telegram.messenger.beta" in decoded.shieldedAuthored)
  }
}
