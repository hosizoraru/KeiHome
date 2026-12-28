package os.kei.hyper.home.ui.main

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.util.Locale
import os.kei.hyper.home.R
import os.kei.hyper.home.data.SplashDarkStyle
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4DropdownPreference
import os.kei.hyper.home.ui.components.Os4ExplainedSwitchPreference
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme
import os.kei.hyper.home.ui.components.os4Clickable

@Composable
internal fun SplashAppearanceSettingsCard(
  state: ThemeEffectsUiState,
  inScope: Boolean,
  onChange: (Boolean) -> Unit,
  showStatus: Boolean = true,
  scopeChecking: Boolean = false,
  scopeReadFailed: Boolean = false,
  title: Int = R.string.splash_adapt,
  summary: Int = R.string.splash_adapt_summary,
  tag: String = "splash-appearance",
  feature: DesktopFeature? = DesktopFeature.SPLASH,
  scopeMessage: Int = R.string.splash_scope,
  help: Int? = null,
  helpSummary: Int? = null,
  content: @Composable () -> Unit = {},
) {
  val issue = when {
    state.saving -> R.string.theme_effects_saving
    state.saveFailed -> R.string.theme_effects_save_failed
    state.readFailed -> R.string.theme_effects_read_failed
    scopeReadFailed -> R.string.theme_effects_framework_failed
    scopeChecking -> R.string.theme_effects_loading
    !inScope -> scopeMessage
    state.unavailable -> R.string.theme_effects_unavailable
    state.loading || state.savedChoice == null -> R.string.theme_effects_loading
    else -> null
  }
  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    val allowed = inScope && !scopeChecking && !scopeReadFailed &&
      state.canSaveThemeEffects(state.savedChoice != true)
    val description = stringResource(if (showStatus) issue ?: summary else summary)
    if (help == null) {
      SwitchPreference(title = stringResource(title), summary = description,
        checked = state.savedChoice == true, enabled = allowed,
        onCheckedChange = onChange, modifier = Modifier.testTag("$tag.switch"))
    } else {
      Os4ExplainedSwitchPreference(title = stringResource(title), summary = description,
        explanation = stringResource(help), checked = state.savedChoice == true, enabled = allowed,
        onCheckedChange = onChange, tag = "$tag.switch", helpTag = "$tag.help",
        leadSummary = helpSummary?.let { stringResource(it) } ?: description)
    }
    Os4AnimatedVisibility(visible = inScope && (state.readFailed || state.saveFailed), label = "$tag-retry") {
      BasicComponent(title = stringResource(R.string.theme_effects_resave_off),
        enabled = !scopeChecking && !scopeReadFailed && state.canSaveThemeEffects(false), onClick = { onChange(false) })
    }
    content()
    DesktopSettingProgress(if (state.saving) DesktopFeatureStatus.SAVING else DesktopFeatureStatus.ACCEPTED,
      Modifier.testTag(feature?.let { "desktop.feature.${it.name.lowercase()}.progress" } ?: "$tag.progress"))
  }
}

@Composable
internal fun SplashDarkStyleControls(
  visible: Boolean,
  state: SplashDarkStyleUiState,
  inScope: Boolean,
  scopeChecking: Boolean = false,
  scopeReadFailed: Boolean = false,
  onSelect: (SplashDarkStyle) -> Unit,
) {
  Os4AnimatedVisibility(visible = visible, label = "splash-dark-style") {
    val active = state.savedStyle ?: SplashDarkStyle.DEFAULT
    val hex = String.format(Locale.US, "#%06X", active.previewBackgroundArgb() and 0x00FFFFFF)
    val allowed = inScope && !scopeChecking && !scopeReadFailed && !state.loading && !state.saving && !state.unavailable
    val summary = when {
      state.saving -> stringResource(R.string.theme_effects_saving)
      state.saveFailed -> stringResource(R.string.theme_effects_save_failed)
      state.readFailed -> stringResource(R.string.theme_effects_read_failed)
      state.loading && state.savedStyle == null -> stringResource(R.string.theme_effects_loading)
      else -> stringResource(splashDarkStyleSummary(active), hex)
    }
    Column {
      Os4DropdownPreference(
        title = stringResource(R.string.splash_dark_style_title),
        summary = summary,
        items = SplashDarkStyle.entries.map { stringResource(splashDarkStyleLabel(it)) },
        selectedIndex = active.ordinal,
        enabled = allowed && (state.savedStyle != null || state.readFailed || state.saveFailed),
        onSelectedIndexChange = { index -> onSelect(SplashDarkStyle.entries[index]) },
        modifier = Modifier.testTag("splash-appearance.style"),
      )
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 14.dp)
          .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        SplashDarkStyle.entries.forEach { style ->
          SplashDarkStyleSwatch(
            style = style,
            selected = style == active,
            enabled = allowed && (state.savedStyle != null || state.readFailed || state.saveFailed),
            onClick = { onSelect(style) },
            modifier = Modifier.weight(1f),
          )
        }
      }
    }
  }
}

@Composable
private fun SplashDarkStyleSwatch(
  style: SplashDarkStyle,
  selected: Boolean,
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val scheme = MiuixTheme.colorScheme
  val borderColor by animateColorAsState(
    targetValue = if (selected) scheme.primary else scheme.onSurface.copy(alpha = 0.16f),
    animationSpec = Os4Motion.colorSpring(),
    label = "splash-style-border",
  )
  val labelColor by animateColorAsState(
    targetValue = if (selected) scheme.primary else scheme.onSurfaceSecondary,
    animationSpec = Os4Motion.colorSpring(),
    label = "splash-style-label",
  )
  val previewBg = Color(style.previewBackgroundArgb())
  Column(
    modifier = modifier
      .os4Clickable(enabled = enabled, role = Role.RadioButton, cornerRadius = 14.dp, onClick = onClick)
      .semantics(mergeDescendants = true) {
        role = Role.RadioButton
        this.selected = selected
      }
      .testTag("splash-appearance.style.${style.storageValue}")
      .padding(vertical = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(44.dp)
        .squircleClip(12.dp)
        .background(previewBg)
        .squircleBorder(width = if (selected) 2.dp else 1.dp, color = borderColor, cornerRadius = 12.dp),
      contentAlignment = Alignment.Center,
    ) {
      Box(
        modifier = Modifier
          .size(16.dp)
          .squircleClip(5.dp)
          .background(Color.White.copy(alpha = if (selected) 0.34f else 0.20f)),
      )
    }
    Text(
      text = stringResource(splashDarkStyleShortLabel(style)),
      color = if (enabled) labelColor else scheme.disabledOnSecondaryVariant,
      style = MiuixTheme.textStyles.footnote1,
      fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
      textAlign = TextAlign.Center,
      maxLines = 1,
    )
  }
}

private fun splashDarkStyleLabel(style: SplashDarkStyle): Int = when (style) {
  SplashDarkStyle.ENHANCED -> R.string.splash_dark_style_enhanced
  SplashDarkStyle.OLED_CHARCOAL -> R.string.splash_dark_style_charcoal
  SplashDarkStyle.MEDIUM -> R.string.splash_dark_style_medium
  SplashDarkStyle.GENTLE -> R.string.splash_dark_style_gentle
  SplashDarkStyle.WARM -> R.string.splash_dark_style_warm
}

private fun splashDarkStyleShortLabel(style: SplashDarkStyle): Int = when (style) {
  SplashDarkStyle.ENHANCED -> R.string.splash_dark_style_short_enhanced
  SplashDarkStyle.OLED_CHARCOAL -> R.string.splash_dark_style_short_charcoal
  SplashDarkStyle.MEDIUM -> R.string.splash_dark_style_short_medium
  SplashDarkStyle.GENTLE -> R.string.splash_dark_style_short_gentle
  SplashDarkStyle.WARM -> R.string.splash_dark_style_short_warm
}

private fun splashDarkStyleSummary(style: SplashDarkStyle): Int = when (style) {
  SplashDarkStyle.ENHANCED -> R.string.splash_dark_style_summary_enhanced
  SplashDarkStyle.OLED_CHARCOAL -> R.string.splash_dark_style_summary_charcoal
  SplashDarkStyle.MEDIUM -> R.string.splash_dark_style_summary_medium
  SplashDarkStyle.GENTLE -> R.string.splash_dark_style_summary_gentle
  SplashDarkStyle.WARM -> R.string.splash_dark_style_summary_warm
}
