package os.kei.hyper.home.ui.components

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.symbol.SymbolWeights

class Os4SymbolsTest {

  @Test
  fun cachedImageVectorReusesInstanceForSameSymbolAndParameters() {
    val first = MiuixIcons.Symbol.HomeScreen.toCachedImageVector()
    val second = MiuixIcons.Symbol.HomeScreen.toCachedImageVector()
    assertSame(first, second)
  }

  @Test
  fun cachedImageVectorSeparatesDistinctSymbolsWeightsAndSizes() {
    val homeDefault = MiuixIcons.Symbol.HomeScreen.toCachedImageVector()
    val settingsDefault = MiuixIcons.Symbol.Settings.toCachedImageVector()
    val homeLight = MiuixIcons.Symbol.HomeScreen.toCachedImageVector(weight = SymbolWeights.Light)
    val homeSmall = MiuixIcons.Symbol.HomeScreen.toCachedImageVector(defaultSize = 20.dp)

    assertNotSame(homeDefault, settingsDefault)
    assertNotSame(homeDefault, homeLight)
    assertNotSame(homeDefault, homeSmall)
  }
}
