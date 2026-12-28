package os.kei.hyper.home.ui.main

import android.app.Application
import android.os.Build
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import os.kei.hyper.home.R
import os.kei.hyper.home.data.SupportedLaunchers
import os.kei.hyper.home.status.StaticScopeUiState
import os.kei.hyper.home.status.planStaticScope
import os.kei.hyper.home.status.readStaticScopeDeclaration
import os.kei.hyper.home.ui.theme.KeiHomeTheme

class ScopeAuthorizationUiTest {
  private val compose = createComposeRule()
  @get:Rule val rules: org.junit.rules.TestRule =
    org.junit.rules.RuleChain.outerRule(ForegroundComposeHostRule()).around(compose)
  private val app = ApplicationProvider.getApplicationContext<Application>()
  private val names = listOf("system", "com.miui.home", "com.android.thememanager",
    "com.android.systemui", "com.android.intentresolver", "com.miui.securitycenter", "com.android.settings")
  private fun ready() = StaticScopeUiState(connected = true,
    plan = planStaticScope(names, names.toSet(), true) { true })

  @Test fun initialBindingAndPlanReadDoNotShowAnUnavailableSummary() {
    val state = mutableStateOf(StaticScopeUiState(checking = true))
    compose.setContent { KeiHomeTheme {
      ScopeAuthorizationPage(state.value, names, emptyMap(), false, false, {}, {}, {})
    } }
    compose.onNodeWithText(app.getString(R.string.runtime_checking)).assertIsDisplayed()
    compose.onNodeWithText(app.getString(R.string.scope_page_disconnected)).assertDoesNotExist()
    compose.runOnIdle { state.value = StaticScopeUiState(connected = true, checking = true) }
    compose.onNodeWithText(app.getString(R.string.runtime_checking)).assertIsDisplayed()
    compose.runOnIdle { state.value = ready() }
    compose.onNodeWithText(app.getString(R.string.scope_page_ready)).assertIsDisplayed()
  }

  @Test fun settingsRouteOpensTheDedicatedPageAndItsToolbar() {
    val store = ViewModelStore()
    val model = ViewModelProvider(store,
      ViewModelProvider.AndroidViewModelFactory(app))[HomeViewModel::class.java]
    try {
      compose.setContent { KeiHomeTheme {
        SettingsDestinationScreen(model, SettingsSection.HOOK.route, {}, {}, {})
      } }
      compose.onNodeWithTag("scope.page.summary").assertIsDisplayed()
      compose.onNodeWithTag("scope.page.refresh").assertIsDisplayed()
      compose.onNodeWithText(app.getString(R.string.scope_check)).assertDoesNotExist()
      compose.onNodeWithTag("scope.page.manager").performScrollTo().assertIsDisplayed()
    } finally { compose.runOnIdle { store.clear() } }
  }

  @Test fun refreshUpdatesVersionNameEvenWhenVersionCodeStaysTheSame() {
    val versions = mutableStateOf(mapOf("com.miui.home" to ScopeTargetVersion("8.01.02.8593", 8593L)))
    var refreshed = 0
    compose.setContent { KeiHomeTheme {
      ScopeAuthorizationPage(ready(), names, versions.value, false, false, {}, {
        refreshed++
        versions.value = mapOf("com.miui.home" to ScopeTargetVersion("8.01.02.8593-r2", 8593L))
      }, {})
    } }
    compose.onNodeWithText(app.getString(R.string.scope_page_ready)).assertIsDisplayed()
    compose.onNodeWithText("8.01.02.8593").performScrollTo().assertIsDisplayed()
    compose.onNodeWithTag("scope.page.refresh").assertIsDisplayed().performClick()
    compose.onNodeWithText("8.01.02.8593-r2").assertIsDisplayed()
    compose.onNodeWithText("8.01.02.8593").assertDoesNotExist()
    compose.onNodeWithText(app.getString(R.string.scope_check)).assertDoesNotExist()
    compose.runOnIdle { assertEquals(1, refreshed) }
  }

  @Test fun disconnectedAndFailedReadsNeverPresentStaleGrantsAsCurrent() {
    val state = mutableStateOf(ready().copy(connected = false))
    compose.setContent { KeiHomeTheme {
      ScopeAuthorizationPage(state.value, names, emptyMap(), false, false, {}, {}, {})
    } }
    compose.onNodeWithText(app.getString(R.string.scope_page_disconnected)).assertIsDisplayed()
    compose.onAllNodesWithText(app.getString(R.string.scope_granted)).assertCountEquals(0)
    compose.runOnIdle { state.value = ready().copy(readFailed = true) }
    compose.onNodeWithText(app.getString(R.string.scope_page_read_failed)).assertIsDisplayed()
    compose.onAllNodesWithText(app.getString(R.string.scope_granted)).assertCountEquals(0)
  }

  @Test fun absentUnknownAndUnsupportedTargetsHaveDistinctStates() {
    val partial = planStaticScope(names, setOf("system", "com.miui.home"), true) {
      when (it) {
        "com.android.settings" -> false
        "com.miui.securitycenter" -> null
        else -> true
      }
    }
    val state = mutableStateOf(StaticScopeUiState(connected = true, plan = partial))
    compose.setContent { KeiHomeTheme {
      ScopeAuthorizationPage(state.value, names, emptyMap(), false, false, {}, {}, {})
    } }
    compose.onNodeWithTag("scope.target.com.android.settings").performScrollTo()
    compose.onNodeWithText(app.getString(R.string.scope_absent)).assertIsDisplayed()
    compose.onNodeWithText(app.getString(R.string.scope_unknown)).assertExists()
    compose.runOnIdle {
      state.value = ready().copy(plan = planStaticScope(names, names.toSet(), false) { true })
    }
    compose.onNodeWithTag("scope.target.system").performScrollTo()
    compose.onNodeWithText(app.getString(R.string.scope_not_supported)).assertIsDisplayed()
    compose.onNodeWithTag("scope.page.summary").performScrollTo()
    compose.onNodeWithText(app.getString(R.string.scope_page_unsupported)).assertIsDisplayed()
  }

  @Test fun largeTextLongVersionsAndManagerRemainReachable() {
    var managerOpened = 0
    val longVersion = "8.01.02.9239-261013-11081915-RELEASE"
    compose.setContent { KeiHomeTheme {
      CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
        ScopeAuthorizationPage(ready(), names,
          mapOf("com.miui.home" to ScopeTargetVersion(longVersion, 82349332L)),
          false, false, {}, {}, { managerOpened++ })
      }
    } }
    compose.onNodeWithText(longVersion).performScrollTo().assertIsDisplayed()
    compose.onNodeWithTag("scope.page.manager").performScrollTo()
    compose.onNodeWithText(app.getString(R.string.scope_open_manager)).assertIsDisplayed().performClick()
    compose.onNodeWithText(app.getString(R.string.scope_runtime_note)).performScrollTo().assertIsDisplayed()
    compose.onNodeWithTag("scope.page.refresh").assertIsDisplayed()
    compose.runOnIdle { assertEquals(1, managerOpened) }
  }

  @Test fun versionReaderMatchesInstalledPackagesAndVirtualSystem() = runBlocking {
    val declared = readStaticScopeDeclaration(app)
    val versions = readScopeTargetVersions(app, declared)
    assertEquals(declared.toSet(), versions.keys)
    assertEquals(ScopeTargetVersion(Build.VERSION.RELEASE, Build.VERSION.SDK_INT.toLong()), versions["system"])
    val supportedLaunchers = setOf("com.miui.home", "com.mi.android.globallauncher")
    val systemMask = android.content.pm.ApplicationInfo.FLAG_SYSTEM or
      android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
    fun singleSignerSha256(pkg: String): ByteArray? = try {
      val signers = app.packageManager.getPackageInfo(
        pkg, android.content.pm.PackageManager.PackageInfoFlags.of(
          android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES.toLong(),
        ),
      ).signingInfo?.apkContentsSigners
      if (signers?.size == 1) java.security.MessageDigest.getInstance("SHA-256").digest(signers[0].toByteArray())
      else null
    } catch (_: Exception) { null }
    val platformDigest = singleSignerSha256("android")
    val xiaomiDigest = "c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025"
      .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    fun trustedLauncher(name: String, appInfo: android.content.pm.ApplicationInfo?): Boolean {
      if (appInfo == null || appInfo.flags and android.content.pm.ApplicationInfo.FLAG_INSTALLED == 0 || !appInfo.enabled) {
        return false
      }
      if (appInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0 &&
          appInfo.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0) return true
      val digest = singleSignerSha256(name) ?: return false
      return digest.contentEquals(xiaomiDigest) || (platformDigest != null && digest.contentEquals(platformDigest))
    }
    for (name in declared.filterNot { it == "system" }) {
      val expected = try {
        val info = app.packageManager.getPackageInfo(name, 0)
        if (name in supportedLaunchers && !trustedLauncher(name, info.applicationInfo)) {
          ScopeTargetVersion(null, null)
        } else {
          ScopeTargetVersion(info.versionName?.trim()?.takeIf(String::isNotEmpty), info.longVersionCode)
        }
      } catch (_: Exception) { ScopeTargetVersion(null, null) }
      assertEquals(name, expected, versions[name])
    }
  }

  @Test fun unavailableFrameworkBridgeOffersManualEntryInsteadOfADeadEnd() {
    org.junit.Assume.assumeTrue(app.packageManager.getLaunchIntentForPackage("org.lsposed.manager") == null)
    org.junit.Assume.assumeTrue(app.packageManager.getLaunchIntentForPackage("org.matrix.vector.manager") == null)
    class UnavailableBridge(base: android.content.Context) : android.content.ContextWrapper(base) {
      override fun sendOrderedBroadcast(
        intent: android.content.Intent, permission: String?, options: android.os.Bundle?,
        receiver: android.content.BroadcastReceiver?, scheduler: android.os.Handler?,
        initialCode: Int, initialData: String?, initialExtras: android.os.Bundle?,
      ) {
        throw SecurityException("Unavailable framework entry")
      }
    }
    compose.setContent {
      KeiHomeTheme {
        val base = androidx.compose.ui.platform.LocalContext.current
        val unavailable = androidx.compose.runtime.remember(base) { UnavailableBridge(base) }
        os.kei.hyper.home.ui.components.KeiHomeScaffold { padding ->
          androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(padding)) {
            CompositionLocalProvider(androidx.compose.ui.platform.LocalContext provides unavailable) {
              val action = rememberFrameworkManagerAction()
              top.yukonga.miuix.kmp.basic.TextButton(
                "Open",
                modifier = androidx.compose.ui.Modifier.testTag("framework-open"),
                onClick = action,
              )
            }
          }
        }
      }
    }
    compose.onNodeWithTag("framework-open").performClick()
    val copy = app.getString(R.string.framework_entry_copy)
    compose.waitUntil(timeoutMillis = 5_000) {
      compose.onAllNodesWithText(copy).fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithText(app.getString(R.string.framework_entry_help,
      os.kei.hyper.home.status.FrameworkManagerProtocol.DIAL_CODE)).assertIsDisplayed()
    compose.onNodeWithText(app.getString(R.string.framework_entry_dial)).assertIsDisplayed()
    if (androidx.test.platform.app.InstrumentationRegistry.getArguments()
        .getString("keihomeTestScreenshots") == "true"
    ) {
      val screenshot = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        .uiAutomation.takeScreenshot()
      try {
        java.io.File(app.cacheDir, "framework-manager-help.png").outputStream().use {
          screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
      } finally {
        screenshot.recycle()
      }
    }
    compose.onNodeWithText(app.getString(R.string.logs_cancel)).performClick()
    compose.onNodeWithText(copy).assertDoesNotExist()
  }
}
