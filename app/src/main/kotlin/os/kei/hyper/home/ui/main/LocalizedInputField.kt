package os.kei.hyper.home.ui.main

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.R
import os.kei.hyper.home.ui.components.os4Clickable
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SearchBarDefaults
import top.yukonga.miuix.kmp.basic.SearchClearButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * MIUIX-styled editing with localized icons and page-owned query lifetime.
 * Collapsing changes focus only; the public InputField also clears its query.
 */
@Composable
internal fun LocalizedInputField(
  query: String,
  onQueryChange: (String) -> Unit,
  onSearch: (String) -> Unit,
  expanded: Boolean,
  onExpandedChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
  label: String = "",
  enabled: Boolean = true,
  textStyle: TextStyle? = null,
  color: Color = MiuixTheme.colorScheme.surfaceContainerHigh,
  leadingIcon: @Composable (() -> Unit)? = null,
  trailingIcon: @Composable (() -> Unit)? = null,
  interactionSource: MutableInteractionSource? = null,
) {
  val source = interactionSource ?: remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  val focusRequester = remember { FocusRequester() }
  val focusManager = LocalFocusManager.current
  LaunchedEffect(expanded, enabled) {
    if (expanded && enabled) focusRequester.requestFocus()
    else if (focused) focusManager.clearFocus()
  }
  val dark = os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme.current
  val resolvedColor = if (!dark && color == MiuixTheme.colorScheme.surfaceContainerHigh) {
    MiuixTheme.colorScheme.surfaceContainer
  } else {
    color
  }
  val borderColor = when {
    focused -> MiuixTheme.colorScheme.primary.copy(alpha = if (dark) 0.55f else 0.45f)
    !dark -> Color(0xFF1F2430).copy(alpha = 0.10f)
    else -> Color.Transparent
  }
  BasicTextField(
    value = query,
    onValueChange = onQueryChange,
    modifier = modifier.focusRequester(focusRequester)
      .onFocusChanged { onExpandedChange(it.isFocused) }
      .semantics { contentDescription = label },
    enabled = enabled,
    singleLine = true,
    textStyle = MiuixTheme.textStyles.main.copy(fontWeight = FontWeight.Medium)
      .merge(textStyle).copy(color = MiuixTheme.colorScheme.onSurface),
    cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    keyboardActions = KeyboardActions(onSearch = { onSearch(query) }),
    interactionSource = source,
    decorationBox = { input ->
      Row(
        Modifier
          .fillMaxWidth()
          .background(resolvedColor, CircleShape)
          .then(
            if (borderColor.alpha > 0.01f) {
              Modifier.border(if (focused) 1.dp else 0.5.dp, borderColor, CircleShape)
            } else {
              Modifier
            },
          )
          .heightIn(min = SearchBarDefaults.InputFieldMinHeight),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Crossfade(
          targetState = leadingIcon != null,
          animationSpec = tween(150),
          label = "input-leading-icon",
        ) { hasCustomLeading ->
          if (hasCustomLeading) {
            leadingIcon?.invoke()
          } else {
            Icon(
              modifier = Modifier.padding(
                start = SearchBarDefaults.LeadingIconStartPadding,
                end = SearchBarDefaults.LeadingIconEndPadding,
              ),
              imageVector = MiuixIcons.Symbol.Search.toCachedImageVector(),
              tint = MiuixTheme.colorScheme.onSurfaceContainerHigh,
              contentDescription = null,
            )
          }
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
          if (query.isEmpty() && !expanded) Text(label,
            style = MiuixTheme.textStyles.main.merge(textStyle),
            color = MiuixTheme.colorScheme.onSurfaceContainerHigh)
          input()
        }
        if (trailingIcon != null) trailingIcon() else AnimatedVisibility(
          visible = query.isNotEmpty(), enter = fadeIn(), exit = fadeOut(),
        ) {
          val clear = stringResource(R.string.search_clear_text)
          val clearBounds = Modifier.padding(horizontal = 4.dp).size(48.dp)
          if (enabled) {
            SearchClearButton(onClick = { onQueryChange("") }, modifier = clearBounds,
              contentDescription = clear)
          } else {
            // MIUIX's clear button does not expose a disabled state.
            Icon(
              modifier = clearBounds.clip(CircleShape)
                .os4Clickable(enabled = false, role = Role.Button, onClickLabel = clear) {}
                .padding(12.dp),
              imageVector = MiuixIcons.Symbol.Close1.toCachedImageVector(),
              tint = MiuixTheme.colorScheme.onSurfaceContainerHighest,
              contentDescription = clear,
            )
          }
        }
      }
    },
  )
}
