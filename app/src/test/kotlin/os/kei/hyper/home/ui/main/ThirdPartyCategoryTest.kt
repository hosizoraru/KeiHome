package os.kei.hyper.home.ui.main

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThirdPartyCategoryTest {
  @Test fun categoriesPartitionTheCatalogWithoutEmptyOrOversizedGroups() {
    val groups = thirdPartyComponents.groupBy { it.category }
    assertEquals(NoticeCategory.entries.toSet(), groups.keys)
    assertTrue(groups.values.all { it.size in 2..10 })
    val keys = groups.values.flatten().map { it.key }
    assertEquals(thirdPartyComponents.size, keys.size)
    assertEquals(keys.size, keys.toSet().size)
  }

  @Test fun categoryRoutesAreDistinctFromComponentAndLicenseRoutes() {
    assertEquals(NoticeCategory.entries.size, NoticeCategory.entries.distinctBy { it.key }.size)
    for (category in NoticeCategory.entries) {
      assertEquals(category, noticeCategoryForRoute("notices/category/${category.key}"))
    }
    for (route in listOf("notices", "notices/category/unknown", "notices/category/system/extra",
      "component/dexkit", "license/gpl")) {
      assertNull(noticeCategoryForRoute(route))
    }
  }

  @Test fun groupingPreservesReferenceAndLicenseIdentities() {
    val dexkit = thirdPartyComponents.first { it.key == "dexkit" }
    assertEquals(NoticeCategory.SYSTEM, dexkit.category)
    assertEquals(listOf("dexkit-apache", "dexkit-lgpl", "gpl", "dexkit-source"), dexkit.licenseKeys)
    val history = thirdPartyComponents.filter { it.kind == AttributionKind.HISTORY }
    assertTrue(history.all { it.category == NoticeCategory.REFERENCES })
    assertEquals(listOf("lsplt"), history.first { it.key == "lsplt" }.licenseKeys)
    assertEquals(NoticeCategory.IMAGES, thirdPartyComponents.first { it.key == "perfect-icons" }.category)
  }

  @Test fun componentAndLicenseRoutesAreUniqueAndWellFormed() {
    assertEquals(thirdPartyComponents.size, thirdPartyComponents.distinctBy { it.key }.size)
    assertEquals(bundledLicenses.size, bundledLicenses.distinctBy { it.key }.size)
    for (component in thirdPartyComponents) {
      assertEquals(component, thirdPartyComponentForRoute("component/${component.key}"))
      assertTrue(component.source.startsWith("https://"))
      for (key in component.licenseKeys) {
        assertTrue(component.name, bundledLicenseForRoute("license/$key") != null)
      }
    }
    assertEquals(AttributionKind.HISTORY, thirdPartyComponents.first { it.key == "lsplt" }.kind)
  }

  @Test fun malformedAndDuplicateBundledDependencyMetadataIsRejected() {
    for (text in listOf("", "only-one-field", "group\tname\t", "g\ta\t1\ng\ta\t2\n")) {
      assertTrue(text, runCatching { parseBundledDependencies(text) }.isFailure)
    }
    assertEquals(listOf(BundledDependency("g", "a", "1")), parseBundledDependencies("g\ta\t1\n"))
  }
}
