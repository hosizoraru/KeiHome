package os.kei.hyper.home.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import os.kei.hyper.home.data.AppPreferences
import os.kei.hyper.home.data.AppPreferencesState

/**
 * Collects a narrowed slice of [AppPreferences] with a remembered initial value so Compose lint
 * (`StateFlowValueCalledInComposition`) and recomposition scopes stay minimal.
 */
@Composable
internal fun <T> AppPreferences.collectState(selector: (AppPreferencesState) -> T): State<T> {
  val slice = remember(this, selector) { select(selector) to selector(state.value) }
  return slice.first.collectAsStateWithLifecycle(initialValue = slice.second)
}
