package os.kei.hyper.home.xposed

import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import os.kei.hyper.home.ui.main.GestureGlassPreview
import os.kei.hyper.home.ui.theme.KeiHomeTheme
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme

@RunWith(AndroidJUnit4::class)
class GestureGlassDeviceTest {
  @get:Rule val rule = createComposeRule()

  @Test fun previewRendersCleanlyInLightAndDarkThemesAcrossToggleStates() {
    for (dark in listOf(false, true)) {
      for (enabled in listOf(false, true)) {
        rule.setContent {
          KeiHomeTheme {
            CompositionLocalProvider(LocalKeiHomeDarkTheme provides dark) {
              GestureGlassPreview(enabled = enabled)
            }
          }
        }
        rule.waitForIdle()
      }
    }
  }

  @Test fun hyperOsViewAccepts42FloatBionicsProfileWhenSupported() {
    val setMiGlass = runCatching {
      View::class.java.getMethod("setMiGlass", FloatArray::class.java)
    }.getOrNull()
    assumeTrue("HyperOS setMiGlass API not exposed on this build", setMiGlass != null)
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val view = View(context)
    val params = HyperOsGlassProfile.create(radiusPx = 8.5f, darkIntensity = 1f)
    assertEquals(HYPEROS_GLASS_PARAM_COUNT, params.size)
    assertTrue(params.all(Float::isFinite))
    setMiGlass!!.invoke(view, params)
  }
}
