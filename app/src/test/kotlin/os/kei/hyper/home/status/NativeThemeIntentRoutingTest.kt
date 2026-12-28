package os.kei.hyper.home.status

import org.junit.Assert.assertEquals
import org.junit.Test
import os.kei.hyper.home.status.ThemeActivityAvailability.*

class NativeThemeIntentRoutingTest {
  @Test fun onlyPrivateEnabledDetailWithExportedEnabledSplitUsesPadBridge() {
    val detail = IconPackImportProtocol.THEME_DETAIL_ACTIVITY
    assertEquals(detail, resolveNativeDetailActivityClass(EXPORTED_ENABLED, MISSING))
    assertEquals(detail, resolveNativeDetailActivityClass(EXPORTED_ENABLED, EXPORTED_ENABLED))
    assertEquals(detail, resolveNativeDetailActivityClass(MISSING, MISSING))
    assertEquals(detail, resolveNativeDetailActivityClass(MISSING, EXPORTED_ENABLED))
    assertEquals(detail, resolveNativeDetailActivityClass(DISABLED, EXPORTED_ENABLED))
    assertEquals(detail, resolveNativeDetailActivityClass(PRIVATE_ENABLED, PRIVATE_ENABLED))
    assertEquals(detail, resolveNativeDetailActivityClass(PRIVATE_ENABLED, DISABLED))
    assertEquals(detail, resolveNativeDetailActivityClass(PRIVATE_ENABLED, MISSING))
    assertEquals(IconPackImportProtocol.PAD_SPLIT_ACTIVITY,
      resolveNativeDetailActivityClass(PRIVATE_ENABLED, EXPORTED_ENABLED))
  }

  @Test fun globalRequiresAnAbsentCnActivityAndAnExportedEnabledLegacyDetail() {
    for (detail in ThemeActivityAvailability.entries) {
      for (legacy in ThemeActivityAvailability.entries) {
        val global = detail == MISSING && legacy == EXPORTED_ENABLED
        assertEquals(global, isGlobalLegacyThemes(detail, legacy))
        assertEquals(when {
          global -> IconPackImportProtocol.GLOBAL_THEME_DETAIL_ACTIVITY
          detail == PRIVATE_ENABLED -> IconPackImportProtocol.PAD_SPLIT_ACTIVITY
          else -> IconPackImportProtocol.THEME_DETAIL_ACTIVITY
        }, resolveNativeDetailActivityClass(detail, EXPORTED_ENABLED, legacy))
      }
    }
  }
}
