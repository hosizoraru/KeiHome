package os.kei.hyper.home.ui.main

import org.junit.Assert.*
import org.junit.Test
import os.kei.hyper.home.iconpack.*
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.IconPackEntry

class CustomIconSelectionUiTest {
  private fun pack(vararg entries: IconPackEntry) = IconPackDescriptor("test", "Test", IconPackFormat.APK,
    IconPackSource.Installed("test", 1, 0), entries.toList())

  @Test fun exactActivityWinsOverThePackageFallback() {
    val generic = IconPackEntry("generic", component = IconPackComponent("com.target"))
    val exact = IconPackEntry("activity", component = IconPackComponent("com.target", "com.target.Main"))
    val choice = customIconPreviewChoice(pack(generic, exact), exact.component!!)
    assertEquals(exact, choice.match)
    assertEquals(listOf(exact), choice.examples)
  }

  @Test fun namespacedActivityWinsWhileLegacyNativeNamesRemainCompatible() {
    val other = IconPackEntry("foreign", nativeName = "foreign.launcher.Main")
    val owned = IconPackEntry("owned", nativeName = "com.target#foreign.launcher.Main")
    assertEquals(owned, customIconPreviewChoice(pack(other, owned),
      IconPackComponent("com.target", "foreign.launcher.Main")).match)
    assertEquals(other, customIconPreviewChoice(pack(other), IconPackComponent("com.target", "foreign.launcher.Main")).match)
  }

  @Test fun similarPrefixesAreSamplesAndNeverClaimDirectCoverage() {
    val unrelated = IconPackEntry("other", nativeName = "com.target.other")
    val choice = customIconPreviewChoice(pack(unrelated), IconPackComponent("com.target"))
    assertNull(choice.match)
    assertEquals(listOf(unrelated), choice.examples)
  }

  @Test fun uncoveredPacksUseConsistentRepresentativeAppsBeforeArbitraryEntries() {
    val random = IconPackEntry("random", nativeName = "com.random")
    val examples = listOf("com.android.settings", "com.android.contacts", "com.android.camera")
      .map { IconPackEntry(it, nativeName = it) }
    assertEquals(examples, customIconPreviewChoice(pack(random, *examples.toTypedArray()),
      IconPackComponent("com.target")).examples)
  }

  private val packages = mapOf("com.example.system" to true, "com.android.user" to false)
  private fun app(pkg: String, system: Boolean, activity: String) =
    PreservedIconApp(pkg, pkg, 1, 0, "", 0, activeLauncherClass = activity, systemApp = system)

  @Test fun unknownOwnersRemainInAllOnly() {
    assertTrue(customIconMatchesOrigin(null, 0))
    assertFalse(customIconMatchesOrigin(null, 1))
    assertFalse(customIconMatchesOrigin(null, 2))
  }

  @Test fun explicitFlagsDriveUserAndSystemScopes() {
    assertTrue(customIconMatchesOrigin(false, 1))
    assertFalse(customIconMatchesOrigin(true, 1))
    assertTrue(customIconMatchesOrigin(true, 2))
    assertFalse(customIconMatchesOrigin(false, 2))
  }

  @Test fun packagePrefixesDoNotOverrideInstalledMetadata() {
    val origins = CustomIconOrigins(packages, emptyList())
    assertEquals(false, origins.system(IconPackEntry("user", component = IconPackComponent("com.android.user"))))
    assertEquals(true, origins.system(IconPackEntry("system", nativeName = "com.example.system#Launcher")))
    assertNull(origins.system(IconPackEntry("unknown", nativeName = "com.android.missing")))
  }

  @Test fun hiddenPackagesCanBeClassifiedWithoutVisibleAppRows() {
    assertEquals(true, CustomIconOrigins(packages, emptyList())
      .system(IconPackEntry("hidden", nativeName = "com.example.system")))
  }

  @Test fun declaredLauncherAliasesAreClassifiedButUnrelatedNamesAreNot() {
    val origins = CustomIconOrigins(packages, listOf(app("com.example.system", true, "vendor.launcher.Real")))
    assertEquals(true, origins.system(IconPackEntry("alias", nativeName = "vendor.launcher.Real")))
    assertNull(origins.system(IconPackEntry("alias", nativeName = "vendor.launcher.Other")))
  }

  @Test fun ambiguousActivityNamesDoNotChooseAnArbitraryOwner() {
    val origins = CustomIconOrigins(packages, listOf(app("com.example.system", true, "shared.Main"),
      app("com.android.user", false, "shared.Main")))
    assertNull(origins.system(IconPackEntry("alias", nativeName = "shared.Main")))
  }

  @Test fun dualActivityPackageDoesNotCrossMatchUnmatchedLauncherActivity() {
    val people = IconPackEntry("people", component = IconPackComponent("com.android.contacts",
      "com.android.contacts.activities.PeopleActivity"))
    val dialer = IconPackEntry("dialer", component = IconPackComponent("com.android.contacts",
      "com.android.contacts.activities.TwelveKeyDialer"))
    val onlyPeople = pack(people)
    val singleSamePkg = customIconPreviewChoice(onlyPeople,
      IconPackComponent("com.android.contacts", "com.android.contacts.activities.Other"))
    assertEquals(people, singleSamePkg.match)
    val bothActivities = pack(people, dialer)
    assertEquals(dialer, customIconPreviewChoice(bothActivities, dialer.component!!).match)
    assertNull(customIconPreviewChoice(bothActivities,
      IconPackComponent("com.android.contacts", "com.android.contacts.activities.Other")).match)
  }
}
