package os.kei.hyper.home.ui.components

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.concurrent.ConcurrentHashMap
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.toImageVector

private data class CachedSymbolKey(
  val symbol: VariableSymbol,
  val weight: Float,
  val defaultSizeDp: Float,
)

private val cachedSymbolVectors = ConcurrentHashMap<CachedSymbolKey, ImageVector>()

/**
 * Returns a process-cached [ImageVector] for APIs that strictly require [ImageVector] (navigation
 * items, popup items, badges). Preserves the 28.dp OS4 Glass toolbar default size when callers
 * omit an explicit size modifier while keeping item identity stable across recompositions.
 */
internal fun VariableSymbol.toCachedImageVector(
  weight: Float = defaultWeight,
  defaultSize: Dp = 28.dp,
): ImageVector = cachedSymbolVectors.computeIfAbsent(
  CachedSymbolKey(this, weight, defaultSize.value),
) { toImageVector(weight = weight, defaultSize = defaultSize) }
