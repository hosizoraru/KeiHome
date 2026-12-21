package os.kei.hyper.home.xposed

import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import javax.tools.ToolProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemUiHostMaterialBridgeTest {
  private class HookRecord(val method: Method, val id: String, val hooker: XposedInterface.Hooker)

  private class HostHarness(
    val hostClassLoader: ClassLoader,
    val utils: Any,
    val contentController: Any,
    val app: Any?,
    val hooks: MutableMap<Method, HookRecord> = linkedMapOf(),
  ) {
    fun invokeOnDefaultThemeChanged(value: Boolean) {
      val method = utils.javaClass.getDeclaredMethod("onDefaultThemeChanged", Boolean::class.javaPrimitiveType)
      val hooked = hooks[method]
      if (hooked == null) {
        method.invoke(utils, value)
        return
      }
      val chain = chain(method, utils, arrayOf(value))
      val _ = hooked.hooker.intercept(chain)
    }

    fun invokeUpdateContent() {
      val method = contentController.javaClass.declaredMethods.single { it.name.startsWith("updateContent") }
      val hooked = hooks[method]
      if (hooked == null) {
        method.invoke(contentController)
        return
      }
      val chain = chain(method, contentController, emptyArray())
      val _ = hooked.hooker.intercept(chain)
    }

    fun currentDefaultTheme(): Boolean =
      utils.javaClass.getDeclaredField("isDefaultTheme").getBoolean(utils)

    fun recordedCalls(): List<Boolean> {
      @Suppress("UNCHECKED_CAST")
      return utils.javaClass.getDeclaredField("calls").get(utils) as List<Boolean>
    }

    fun setDirectDefaultTheme(value: Boolean) {
      utils.javaClass.getDeclaredMethod("directSet", Boolean::class.javaPrimitiveType).invoke(utils, value)
    }

    fun setThrowOnNextSetter(shouldThrow: Boolean) {
      utils.javaClass.getDeclaredField("throwOnSetter").setBoolean(utils, shouldThrow)
    }

    private fun chain(method: Method, thisObj: Any, args: Array<Any>): XposedInterface.Chain =
      Proxy.newProxyInstance(
        XposedInterface.Chain::class.java.classLoader,
        arrayOf(XposedInterface.Chain::class.java),
      ) { _, call, callArgs ->
        when (call.name) {
          "getThisObject" -> thisObj
          "getArg" -> args[callArgs[0] as Int]
          "getArgs" -> args.toList()
          "proceed" -> {
            val overrideArgs = (callArgs?.firstOrNull() as? Array<*>) ?: args
            method.invoke(thisObj, *overrideArgs)
          }
          else -> error("Unsupported chain method: ${call.name}")
        }
      } as XposedInterface.Chain
  }

  private fun xposed(): XposedInterface =
    Proxy.newProxyInstance(
      XposedInterface::class.java.classLoader,
      arrayOf(XposedInterface::class.java),
    ) { _, method, _ ->
      when (method.name) {
        "log" -> Unit
        else -> error("Unexpected XposedInterface call: ${method.name}")
      }
    } as XposedInterface

  private fun withCompiledHost(
    includeContentController: Boolean = true,
    includeProvider: Boolean = true,
    includeBlurCompat: Boolean = true,
    initialDefaultTheme: Boolean = false,
    action: (HostHarness) -> Unit,
  ) {
    val directory = Files.createTempDirectory("host-material-bridge")
    try {
      val sources = mutableListOf(
        directory.resolve("MiuiMaterialUtils.java") to """
          package com.miui.systemui.controlcenter.utils;
          import java.util.ArrayList;
          import java.util.List;
          public class MiuiMaterialUtils {
            public boolean isDefaultTheme = $initialDefaultTheme;
            public boolean throwOnSetter = false;
            public final List<Boolean> calls = new ArrayList<>();
            public void onDefaultThemeChanged(boolean value) {
              if (throwOnSetter) {
                throw new IllegalStateException("setter failure");
              }
              calls.add(value);
              isDefaultTheme = value;
            }
            public void directSet(boolean value) {
              isDefaultTheme = value;
            }
          }
        """.trimIndent(),
      )
      if (includeBlurCompat) {
        sources += directory.resolve("MiBlurCompat.java") to """
          package com.miui.systemui.util;
          import android.content.Context;
          public class MiBlurCompat {
            public static boolean blurOpened = true;
            public static boolean getBackgroundBlurOpened(Context context) { return blurOpened; }
          }
        """.trimIndent()
      }
      if (includeContentController) {
        sources += directory.resolve("ControlCenterContentController.java") to """
          package com.miui.systemui.controlcenter.container;
          import com.miui.systemui.controlcenter.utils.MiuiMaterialUtils;
          public class ControlCenterContentController {
            private final MiuiMaterialUtils miuiMaterialUtils;
            public ControlCenterContentController(MiuiMaterialUtils utils) { this.miuiMaterialUtils = utils; }
            public void updateContent$1() {
              miuiMaterialUtils.directSet(false);
            }
          }
        """.trimIndent()
      } else {
        sources += directory.resolve("ControlCenterContentController.java") to """
          package com.miui.systemui.controlcenter.container;
          public class ControlCenterContentController {}
        """.trimIndent()
      }
      sources += directory.resolve("TestApp.java") to """
        package fixture.host;
        import com.miui.systemui.controlcenter.utils.MiuiMaterialUtils;
        public class TestApp {
          public interface Provider<T> { T get(); }
          public static class Ready implements Provider<MiuiMaterialUtils> {
            public volatile Object instance;
            public Ready(Object value) { instance = value; }
            public MiuiMaterialUtils get() { throw new AssertionError("provider.get must not run"); }
          }
          public static class SysUIComponent {
            public final Provider<MiuiMaterialUtils> miuiMaterialUtilsProvider;
            public SysUIComponent(MiuiMaterialUtils u) { miuiMaterialUtilsProvider = new Ready(u); }
          }
          public final SysUIComponent component;
          public TestApp(MiuiMaterialUtils u) { component = new SysUIComponent(u); }
        }
      """.trimIndent()

      val files = sources.map { (path, content) ->
        Files.writeString(path, content)
        path.toString()
      }.toTypedArray()
      assertEquals(
        0,
        ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", directory.toString(), *files),
      )

      URLClassLoader(arrayOf<URL>(directory.toUri().toURL()), javaClass.classLoader).use { loader ->
        val utilsClass = loader.loadClass("com.miui.systemui.controlcenter.utils.MiuiMaterialUtils")
        val utils = utilsClass.getConstructor().newInstance()
        val controllerClass =
          loader.loadClass("com.miui.systemui.controlcenter.container.ControlCenterContentController")
        val controller = if (includeContentController) {
          controllerClass.getConstructor(utilsClass).newInstance(utils)
        } else {
          controllerClass.getConstructor().newInstance()
        }
        val app = if (includeProvider) {
          loader.loadClass("fixture.host.TestApp").getConstructor(utilsClass).newInstance(utils)
        } else {
          Any()
        }
        action(HostHarness(loader, utils, controller, app))
      }
    } finally {
      Files.walk(directory).use { paths ->
        paths.sorted(Comparator.reverseOrder()).forEach(Files::delete)
      }
    }
  }

  @Test fun olderHostWithoutMiuiMaterialUtilsNeedsNoBridge() {
    URLClassLoader(emptyArray(), javaClass.classLoader).use { emptyLoader ->
      val enabled = AtomicBoolean(true)
      val init = SystemUiInitialization { _, _, _, failure -> throw failure }
      val bridge = SystemUiHostMaterialBridge(
        xposed = xposed(),
        hostClassLoader = emptyLoader,
        lifecycle = ThemeCompatibilityLifecycle(),
        replace = { _, _, _ -> error("No host hooks expected without MiuiMaterialUtils") },
        optionalGuard = { SystemUiHookGuard { failure -> throw failure } },
        enabled = enabled,
        onBridgeDegraded = { error("Must not degrade") },
      )
      assertTrue(bridge.initialize(init) { Any() })
      assertFalse(bridge.isBridgeRequired)
      assertTrue(bridge.isBridgeHealthy)
      assertTrue(bridge.ensureSyncedForPluginOverride(null))
    }
  }

  @Test fun coldAdoptionInterceptSyncHotReloadCleanupAndClearWorkEndToEnd() {
    withCompiledHost(initialDefaultTheme = false) { harness ->
      val enabled = AtomicBoolean(true)
      var degraded = 0
      val bridge = SystemUiHostMaterialBridge(
        xposed = xposed(),
        hostClassLoader = harness.hostClassLoader,
        lifecycle = ThemeCompatibilityLifecycle(),
        replace = { method, id, hooker ->
          harness.hooks[method] = HookRecord(method, id, hooker)
        },
        optionalGuard = { SystemUiHookGuard { failure -> throw failure } },
        enabled = enabled,
        onBridgeDegraded = { degraded++ },
        capabilityCheck = { true },
      )
      val init = SystemUiInitialization { _, _, _, failure -> throw failure }
      // Unavailable Application defers initialization without counting as failure, then succeeds.
      assertFalse(bridge.initialize(init) { null })
      assertTrue(bridge.initialize(init) { harness.app })
      assertTrue(bridge.isBridgeRequired)
      assertTrue(bridge.isBridgeHealthy)
      assertTrue(bridge.hasHostBlurReader)
      // Cold adoption immediately promotes _isDefaultTheme to true when enabled.
      assertTrue(harness.currentDefaultTheme())
      assertTrue(bridge.ensureSyncedForPluginOverride(null))

      // Incoming false from MiuiDefaultThemeControllerImpl is rewritten to true, and internal syncs
      // do not clobber the captured OEM false state.
      harness.invokeOnDefaultThemeChanged(false)
      assertTrue(harness.currentDefaultTheme())
      assertEquals(listOf(true, true), harness.recordedCalls())

      // Direct ControlCenterContentController.updateContent$1 write is immediately corrected to true.
      harness.invokeUpdateContent()
      assertTrue(harness.currentDefaultTheme())
      assertEquals(listOf(true, true, true), harness.recordedCalls())

      bridge.clear()
      assertFalse(bridge.isBridgeHealthy)
      assertFalse(bridge.ensureSyncedForPluginOverride(null))

      // Simulated API 102 hot reload: new generation starts with host stuck at stale true,
      // disabled=false, and authoritative ThemeUtils reader reporting false (third-party theme active).
      val reloadEnabled = AtomicBoolean(false)
      harness.setDirectDefaultTheme(true)
      val callsBeforeReloadInit = harness.recordedCalls().size
      val reloadedBridge = SystemUiHostMaterialBridge(
        xposed = xposed(),
        hostClassLoader = harness.hostClassLoader,
        lifecycle = ThemeCompatibilityLifecycle(),
        replace = { method, id, hooker ->
          harness.hooks[method] = HookRecord(method, id, hooker)
        },
        optionalGuard = { SystemUiHookGuard { failure -> throw failure } },
        enabled = reloadEnabled,
        onBridgeDegraded = { degraded++ },
        capabilityCheck = { true },
      )
      // Disabled generation leaves OEM direct updateContent writes untouched when not overridden.
      assertTrue(reloadedBridge.initialize(SystemUiInitialization { _, _, _, failure -> throw failure }) { harness.app })
      assertEquals(callsBeforeReloadInit, harness.recordedCalls().size)
      harness.invokeUpdateContent()
      assertFalse(harness.currentDefaultTheme())
      assertEquals(callsBeforeReloadInit, harness.recordedCalls().size)

      // syncInitialPolicy restores stale `true` back to real `false` once ThemeUtils attaches.
      harness.setDirectDefaultTheme(true)
      reloadedBridge.attachRealDefaultThemeReader { false }
      reloadedBridge.syncInitialPolicy()
      assertFalse(harness.currentDefaultTheme())

      // Enable via ON_START started sync, then turn off: restores false without needing plugin emit.
      reloadEnabled.set(true)
      reloadedBridge.syncForStartedControlCenter()
      assertTrue(harness.currentDefaultTheme())
      reloadEnabled.set(false)
      assertTrue(reloadedBridge.syncNow())
      assertFalse(harness.currentDefaultTheme())
      assertEquals(0, degraded)
    }
  }

  @Test fun capabilityChangesAndPluginRejectionNeverLeaveHostStuckAtTrue() {
    withCompiledHost(initialDefaultTheme = false) { harness ->
      val enabled = AtomicBoolean(true)
      var capable = false
      val bridge = SystemUiHostMaterialBridge(
        xposed = xposed(),
        hostClassLoader = harness.hostClassLoader,
        lifecycle = ThemeCompatibilityLifecycle(),
        replace = { method, id, hooker ->
          harness.hooks[method] = HookRecord(method, id, hooker)
        },
        optionalGuard = { SystemUiHookGuard { failure -> throw failure } },
        enabled = enabled,
        onBridgeDegraded = { error("Must not degrade") },
        capabilityCheck = { capable },
      )
      bridge.attachRealDefaultThemeReader { false }
      assertTrue(bridge.initialize(SystemUiInitialization { _, _, _, failure -> throw failure }) { harness.app })
      assertFalse(harness.currentDefaultTheme())

      // While host blur is disabled, raw=false stays false and ensureSyncedForPluginOverride rejects.
      harness.invokeOnDefaultThemeChanged(false)
      assertFalse(harness.currentDefaultTheme())
      assertFalse(bridge.ensureSyncedForPluginOverride(null))

      // When host blur turns on, override succeeds; when blur subsequently turns OFF,
      // production ensureSyncedForPluginOverride must recheck capability and restore false immediately.
      capable = true
      assertTrue(bridge.ensureSyncedForPluginOverride(null))
      assertTrue(harness.currentDefaultTheme())

      capable = false
      assertFalse(bridge.ensureSyncedForPluginOverride(null))
      assertFalse(harness.currentDefaultTheme())

      // If host blur is still on but the plugin capability predicate rejects (Super Power Save / etc.),
      // restoreRealDefaultThemeIfNeeded must explicitly restore real `false` (never reapply `true`).
      capable = true
      assertTrue(bridge.ensureSyncedForPluginOverride(null))
      assertTrue(harness.currentDefaultTheme())
      bridge.restoreRealDefaultThemeIfNeeded()
      assertFalse(harness.currentDefaultTheme())
    }
  }

  @Test fun missingHostBlurReaderOrSetterFailureFailsClosed() {
    // Missing MiBlurCompat.getBackgroundBlurOpened denies promotion on bridge-requiring hosts.
    withCompiledHost(includeBlurCompat = false) { harness ->
      val bridge = SystemUiHostMaterialBridge(
        xposed = xposed(),
        hostClassLoader = harness.hostClassLoader,
        lifecycle = ThemeCompatibilityLifecycle(),
        replace = { method, id, hooker ->
          harness.hooks[method] = HookRecord(method, id, hooker)
        },
        optionalGuard = { SystemUiHookGuard { failure -> throw failure } },
        enabled = AtomicBoolean(true),
        onBridgeDegraded = {},
      )
      bridge.attachRealDefaultThemeReader { false }
      assertTrue(bridge.initialize(SystemUiInitialization { _, _, _, failure -> throw failure }) { harness.app })
      assertFalse(bridge.hasHostBlurReader)
      assertFalse(bridge.ensureSyncedForPluginOverride(null))
      assertFalse(harness.currentDefaultTheme())
    }

    // Throwing setter inside chain.proceed must not publish confirmed true or suppress later syncs.
    withCompiledHost(includeProvider = false) { harness ->
      val bridge = SystemUiHostMaterialBridge(
        xposed = xposed(),
        hostClassLoader = harness.hostClassLoader,
        lifecycle = ThemeCompatibilityLifecycle(),
        replace = { method, id, hooker ->
          harness.hooks[method] = HookRecord(method, id, hooker)
        },
        optionalGuard = { SystemUiHookGuard { failure -> throw failure } },
        enabled = AtomicBoolean(true),
        onBridgeDegraded = {},
        capabilityCheck = { true },
      )
      assertTrue(bridge.initialize(SystemUiInitialization { _, _, _, failure -> throw failure }) { Any() })
      harness.setThrowOnNextSetter(true)
      assertThrows(java.lang.reflect.InvocationTargetException::class.java) {
        harness.invokeOnDefaultThemeChanged(false)
      }
      assertFalse(harness.currentDefaultTheme())
      assertFalse(bridge.ensureSyncedForPluginOverride(null))

      harness.setThrowOnNextSetter(false)
      harness.invokeOnDefaultThemeChanged(false)
      assertTrue(harness.currentDefaultTheme())
      assertTrue(bridge.ensureSyncedForPluginOverride(null))
    }
  }

  @Test fun antiSplitBrainFailsClosedOnContractDriftMissingSingletonAndRuntimeTrip() {
    // 1. Contract drift in ControlCenterContentController -> requiresHostBridge=true, unhealthy -> false.
    withCompiledHost(includeContentController = false) { harness ->
      val failures = mutableListOf<String>()
      val bridge = SystemUiHostMaterialBridge(
        xposed = xposed(),
        hostClassLoader = harness.hostClassLoader,
        lifecycle = ThemeCompatibilityLifecycle(),
        replace = { _, _, _ -> },
        optionalGuard = { SystemUiHookGuard {} },
        enabled = AtomicBoolean(true),
        onBridgeDegraded = {},
      )
      val init = SystemUiInitialization { feature, _, _, failure ->
        failures += "$feature:${failure.javaClass.simpleName}"
      }
      assertFalse(bridge.initialize(init) { harness.app })
      assertTrue(bridge.isBridgeRequired)
      assertFalse(bridge.isBridgeHealthy)
      assertFalse(bridge.ensureSyncedForPluginOverride(null))
      assertEquals(1, failures.size)
    }

    // 2. Runtime guard trip inside updateContent$1 degrades bridge and triggers onBridgeDegraded.
    withCompiledHost { harness ->
      var degraded = 0
      var reported = 0
      val bridge = SystemUiHostMaterialBridge(
        xposed = xposed(),
        hostClassLoader = harness.hostClassLoader,
        lifecycle = ThemeCompatibilityLifecycle(),
        replace = { method, id, hooker ->
          harness.hooks[method] = HookRecord(method, id, hooker)
        },
        optionalGuard = { SystemUiHookGuard { reported++ } },
        enabled = AtomicBoolean(true),
        onBridgeDegraded = { degraded++ },
        capabilityCheck = { error("boom") },
      )
      assertTrue(bridge.initialize(SystemUiInitialization { _, _, _, failure -> throw failure }) { Any() })
      harness.invokeUpdateContent()
      assertFalse(harness.currentDefaultTheme())
      assertFalse(bridge.isBridgeHealthy)
      assertFalse(bridge.ensureSyncedForPluginOverride(null))
      assertEquals(1, reported)
      assertEquals(1, degraded)
    }
  }
}
