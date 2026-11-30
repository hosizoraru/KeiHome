package os.kei.hyper.home.ui.main

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import os.kei.hyper.home.R
import os.kei.hyper.home.ui.theme.KeiHomeTheme

class IconPackImportStatusBannersTest {
  @get:Rule(order = 0) val foregroundHost = ForegroundComposeHostRule()
  @get:Rule(order = 1) val rule = createComposeRule()

  @Test fun readinessBannerShowsBlockerExplanationAndActionCallbacks() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    var refreshes = 0
    var scopes = 0
    var managers = 0
    rule.setContent {
      KeiHomeTheme {
        IconPackImportReadinessCard(
          readiness = NativeIconImportReadiness.THEMES_SCOPE_MISSING,
          canRequestScope = true,
          onRefresh = { refreshes++ },
          onRequestScope = { scopes++ },
          onOpenManager = { managers++ },
        )
      }
    }
    rule.onNodeWithTag("icon-packs.import-readiness").assertIsDisplayed()
    rule.onNodeWithText(context.getString(R.string.icon_pack_scope_needed)).assertIsDisplayed()
    rule.onNodeWithTag("icon-packs.import-readiness.refresh").performClick()
    rule.onNodeWithTag("icon-packs.import-readiness.scope").performClick()
    rule.onNodeWithTag("icon-packs.import-readiness.manager").performClick()
    rule.runOnIdle {
      assertEquals(1, refreshes)
      assertEquals(1, scopes)
      assertEquals(1, managers)
    }
  }

  @Test fun failureBannerSurfacesAutoApplyIssueWithManualApplyAndDismiss() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    var dismissed = 0
    val issue = NativeAutoApplyIssue(
      token = "tok-auto",
      sourceId = "apple",
      localId = "local-apple",
      reason = NativeAutoApplyFailureReason.CANCELLED_OR_INCOMPLETE,
      detail = "ThemeDetailActivity closed early",
    )
    rule.setContent {
      KeiHomeTheme {
        IconPackImportFailureBanner(
          state = IconPacksUiState(autoApplyIssue = issue),
          result = null,
          errorText = null,
          autoApplyIssue = issue,
          manualThemeFallback = false,
          onRecheck = {},
          onDismiss = { dismissed++ },
        )
      }
    }
    rule.onNodeWithTag("icon-packs.home-import-alert").assertIsDisplayed()
    rule.onNodeWithText(context.getString(R.string.icon_pack_auto_apply_cancelled)).assertIsDisplayed()
    rule.onNodeWithText("ThemeDetailActivity closed early").assertIsDisplayed()
    rule.onNodeWithText(context.getString(R.string.pack_action_apply_short)).assertIsDisplayed()
    rule.onNodeWithTag("icon-packs.home-import-alert.dismiss").performClick()
    rule.runOnIdle { assertEquals(1, dismissed) }
  }
}
