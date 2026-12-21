package os.kei.hyper.home.xposed

import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.util.concurrent.atomic.AtomicInteger

/** Reusable API 102 [XposedInterface.HookHandle] test double for JVM hook-lifecycle suites. */
internal class FakeHookHandle(
  private val idValue: String = "fake-hook",
  private val executable: Executable = Any::class.java.getDeclaredMethod("toString"),
  private val failUnhook: Boolean = false,
  private val onUnhook: () -> Unit = {},
  private val onReplace: (XposedInterface.Hooker) -> XposedInterface.HookHandle? = { null },
) : XposedInterface.HookHandle {
  val unhookCount = AtomicInteger(0)
  val replaceCount = AtomicInteger(0)
  val unhooked: Boolean
    get() = unhookCount.get() > 0

  override fun getExecutable(): Executable = executable

  override fun getId(): String = idValue

  override fun unhook() {
    unhookCount.incrementAndGet()
    if (failUnhook) throw IllegalStateException("unhook failed for $idValue")
    onUnhook()
  }

  override fun replaceHook(hooker: XposedInterface.Hooker): XposedInterface.HookHandle {
    replaceCount.incrementAndGet()
    return onReplace(hooker) ?: this
  }
}
