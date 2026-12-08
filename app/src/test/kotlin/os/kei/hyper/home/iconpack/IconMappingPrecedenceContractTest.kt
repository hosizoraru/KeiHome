package os.kei.hyper.home.iconpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.data.RecommendedIconMappings

/**
 * Parameterized precedence contract for the shared icon resolver.
 *
 * One pack and one target set are fed through every comparison class the renderer depends on:
 * caller-selected entries, exact ownership, recommended donors, label fallback, missing-resource
 * fallback, and a layered/dynamic artwork counterexample that must survive selection untouched.
 */
class IconMappingPrecedenceContractTest {
  private fun res(name: String) = IconPackArtwork.Resource(IconDrawableName(name, "drawable"))

  private fun layered(name: String) = IconPackArtwork.Archive(
    variants = listOf(IconArchiveVariant("drawable/$name.png", IconResourceQualifiers("drawable"))),
    layers = listOf(listOf(IconArchiveVariant("drawable/${name}_fg.png", IconResourceQualifiers("drawable")))),
    snapshot = true,
  )

  private fun pack(vararg entries: IconPackEntry) = IconPackDescriptor(
    id = "apk:os.test.icons",
    displayName = "Contract Pack",
    format = IconPackFormat.INSTALLED_APK,
    source = IconPackSource.Installed("os.test.icons", 1, 100),
    entries = entries.toList(),
  )

  /** Stands in for the device-backed label matcher; it applies no guards of its own on purpose. */
  private fun labelMatcher(vararg pairs: Pair<String, IconPackEntry>) =
    IconNameMatcher { target -> pairs.firstOrNull { it.first == target.packageName }?.second }

  private val phoneDonor = IconPackEntry("phone",
    component = IconPackComponent(RecommendedPackageIcons.PHONE),
    light = res("phone"), dark = res("phone"))
  private val telegramDonor = IconPackEntry("tg",
    component = IconPackComponent("org.telegram.messenger"),
    light = res("tg_day"), dark = res("tg_night"))
  private val ownedEntry = IconPackEntry("owned",
    component = IconPackComponent("com.example.owned"),
    light = res("owned"), dark = res("owned"))
  private val labelEntry = IconPackEntry("label",
    component = IconPackComponent("com.example.label"),
    light = res("label"), dark = res("label"))
  private val dynamicLabelEntry = IconPackEntry("dynamic",
    component = IconPackComponent("com.example.dynamic"),
    light = layered("dynamic"), dark = layered("dynamic"))
  private val callerSelection = IconPackEntry("custom",
    component = IconPackComponent("com.android.server.telecom"),
    light = res("custom"), dark = res("custom"))

  private val basePack = pack(phoneDonor, telegramDonor, ownedEntry)
  private val telecom = IconPackComponent("com.android.server.telecom")
  private val beta = IconPackComponent("org.telegram.messenger.beta", "org.telegram.messenger.DefaultIcon")

  @Test fun callerSelectionOutranksDonorsAndLabelFallback() {
    val resolver = IconMappingResolver(basePack, RecommendedIconMappings(),
      nameMatcher = labelMatcher(telecom.packageName to labelEntry))
    val resolved = requireNotNull(resolver.resolve(telecom, dark = false,
      existing = callerSelection, useExplicitExisting = true))
    assertEquals(IconMappingRule.EXACT_MATCH, resolved.rule)
    assertEquals("custom", resolved.entry.key)
  }

  @Test fun exactOwnershipOutranksDonorsAndLabelFallback() {
    val resolver = IconMappingResolver(basePack, RecommendedIconMappings(),
      nameMatcher = labelMatcher("com.example.owned" to labelEntry))
    val resolved = requireNotNull(resolver.resolve(IconPackComponent("com.example.owned"), dark = false))
    assertEquals(IconMappingRule.EXACT_MATCH, resolved.rule)
    assertEquals("owned", resolved.entry.key)
  }

  @Test fun companionDonorOutranksLabelFallback() {
    val resolver = IconMappingResolver(basePack, RecommendedIconMappings(),
      nameMatcher = labelMatcher(telecom.packageName to labelEntry))
    val resolved = requireNotNull(resolver.resolve(telecom, dark = false))
    assertEquals(IconMappingRule.PHONE_COMPANION, resolved.rule)
    assertEquals("phone", resolved.entry.key)
  }

  @Test fun telegramDonorOutranksLabelFallback() {
    val resolver = IconMappingResolver(basePack, RecommendedIconMappings(),
      nameMatcher = labelMatcher(beta.packageName to labelEntry))
    val resolved = requireNotNull(resolver.resolve(beta, dark = true))
    assertEquals(IconMappingRule.TELEGRAM_CHANNEL, resolved.rule)
    assertEquals("tg", resolved.entry.key)
  }

  @Test fun telegramDonorOutranksLabelFallbackInLightMode() {
    val resolver = IconMappingResolver(basePack, RecommendedIconMappings(),
      nameMatcher = labelMatcher(beta.packageName to labelEntry))
    val resolved = requireNotNull(resolver.resolve(beta, dark = false))
    assertEquals(IconMappingRule.TELEGRAM_CHANNEL, resolved.rule)
    assertEquals("tg", resolved.entry.key)
  }

  @Test fun callerSelectionStillSuppressesTelegramDonorInLightMode() {
    val resolver = IconMappingResolver(basePack, RecommendedIconMappings(),
      nameMatcher = labelMatcher(beta.packageName to labelEntry))
    val selected = IconPackEntry("custom-beta", component = beta, light = res("custom_beta"), dark = res("custom_beta"))
    val resolved = requireNotNull(resolver.resolve(beta, dark = false,
      existing = selected, useExplicitExisting = true))
    assertEquals(IconMappingRule.EXACT_MATCH, resolved.rule)
    assertEquals("custom-beta", resolved.entry.key)
  }

  @Test fun labelFallbackAppliesOnlyWhenNothingElseMatches() {
    val resolver = IconMappingResolver(basePack, RecommendedIconMappings(),
      nameMatcher = labelMatcher("com.example.label" to labelEntry))
    val resolved = requireNotNull(resolver.resolve(IconPackComponent("com.example.label"), dark = false))
    assertEquals(IconMappingRule.SYSTEM_APP_NAME, resolved.rule)
    assertEquals("label", resolved.entry.key)
  }

  @Test fun uncoveredTargetWithoutLabelFallbackResolvesToNull() {
    val resolver = IconMappingResolver(basePack, RecommendedIconMappings(),
      nameMatcher = labelMatcher("com.example.other" to labelEntry))
    assertNull(resolver.resolve(IconPackComponent("com.example.missing"), dark = false))
  }

  @Test fun labelFallbackNeverAppliesToThirdPartyTelegramForks() {
    val fork = IconPackComponent("xyz.nextalone.nnngram", "org.telegram.messenger.DefaultIcon")
    val resolver = IconMappingResolver(basePack, RecommendedIconMappings(),
      nameMatcher = labelMatcher(fork.packageName to labelEntry))
    assertNull(resolver.resolve(fork, dark = false))
    assertNull(resolver.resolve(fork, dark = true))
  }

  @Test fun selectionPreservesLayeredDynamicArtworkIdentity() {
    val resolver = IconMappingResolver(basePack, RecommendedIconMappings(),
      nameMatcher = labelMatcher("com.example.dynamic" to dynamicLabelEntry))
    val byLabel = requireNotNull(resolver.resolve(IconPackComponent("com.example.dynamic"), dark = false))
    assertEquals(IconMappingRule.SYSTEM_APP_NAME, byLabel.rule)
    assertSame(dynamicLabelEntry, byLabel.entry)
    val labelArtwork = byLabel.entry.artwork(darkMode = false)
    assertTrue(labelArtwork is IconPackArtwork.Archive)
    val archive = labelArtwork as IconPackArtwork.Archive
    assertTrue(archive.snapshot)
    assertEquals(1, archive.layers.size)

    val donorResolver = IconMappingResolver(basePack, RecommendedIconMappings())
    val byDonor = requireNotNull(donorResolver.resolve(telecom, dark = false))
    assertSame(phoneDonor.light, byDonor.entry.artwork(darkMode = false))
  }

  @Test fun contestedForeignClassesAreIsolatedInOwnedAndLabelResolution() {
    val chrome = IconPackComponent("com.android.chrome", "com.google.android.apps.chrome.Main")
    val chromeBeta = IconPackComponent("com.chrome.beta", "com.google.android.apps.chrome.Main")
    val bareForeign = IconPackEntry("bare", nativeName = "com.google.android.apps.chrome.Main",
      light = res("chrome"), dark = res("chrome"))
    val ownedBeta = IconPackEntry("owned-beta", nativeName = "com.chrome.beta",
      light = res("beta"), dark = res("beta"))
    val contested = ForeignLauncherClasses.contestedForeignClasses(listOf(chrome, chromeBeta))
    val packWithBare = pack(bareForeign, ownedBeta)

    // Caller supplies bare foreign entry as explicit existing; resolver must reject it for chrome and isolate nameMatch.
    val chromeResolver = IconMappingResolver(packWithBare, RecommendedIconMappings(),
      nameMatcher = labelMatcher(chrome.packageName to labelEntry), contestedForeignClasses = contested)
    assertNull(chromeResolver.resolve(chrome, dark = false))
    assertNull(chromeResolver.resolve(chrome, dark = false, existing = bareForeign, useExplicitExisting = true))

    // Chrome Beta still resolves its own package-level entry cleanly without inheriting bare foreign class.
    val betaResolver = IconMappingResolver(packWithBare, RecommendedIconMappings(),
      nameMatcher = labelMatcher(chromeBeta.packageName to labelEntry), contestedForeignClasses = contested)
    val resolvedBeta = requireNotNull(betaResolver.resolve(chromeBeta, dark = false,
      existing = bareForeign, useExplicitExisting = true))
    assertEquals(IconMappingRule.EXACT_MATCH, resolvedBeta.rule)
    assertEquals("owned-beta", resolvedBeta.entry.key)
  }
}
