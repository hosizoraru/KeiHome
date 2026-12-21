package os.kei.hyper.home.xposed

import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import os.kei.hyper.home.ui.main.ForegroundComposeHostRule
import os.kei.hyper.home.ui.main.GestureGlassPreview
import os.kei.hyper.home.ui.theme.KeiHomeTheme
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme

@RunWith(AndroidJUnit4::class)
class GestureGlassDeviceTest {
  @get:Rule(order = 0) val foregroundHost = ForegroundComposeHostRule()
  @get:Rule(order = 1) val rule = createComposeRule()

  @Test fun previewRendersCleanlyInLightAndDarkThemesAcrossToggleStates() {
    var dark by mutableStateOf(false)
    var enabled by mutableStateOf(false)
    rule.setContent {
      KeiHomeTheme {
        CompositionLocalProvider(LocalKeiHomeDarkTheme provides dark) {
          GestureGlassPreview(enabled = enabled)
        }
      }
    }
    for (nextDark in listOf(false, true)) {
      for (nextEnabled in listOf(false, true)) {
        rule.runOnIdle {
          dark = nextDark
          enabled = nextEnabled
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
