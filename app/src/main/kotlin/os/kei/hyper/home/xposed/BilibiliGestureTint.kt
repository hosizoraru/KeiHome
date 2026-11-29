package os.kei.hyper.home.xposed

import android.app.Activity
import android.app.BroadcastOptions
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.view.Display
import os.kei.hyper.home.BuildConfig

internal const val BILIBILI_FOOTER_TINT_ACTION = "os.kei.hyper.home.BILIBILI_FOOTER_TINT"

/** Bilibili-process IPC publisher for footer-sampled gesture handle tint. */
internal class BilibiliGestureTint(private val activity: Activity) {
  private val token = Binder()
  private var last: Int? = null

  fun publish(color: Int?) {
    if (last == color || activity.display?.displayId != Display.DEFAULT_DISPLAY) return
    val intent = Intent(BILIBILI_FOOTER_TINT_ACTION)
      .setPackage(SystemUiThemeCompatibilityRuntime.PACKAGE_NAME)
      .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY or Intent.FLAG_RECEIVER_FOREGROUND)
      .putExtras(Bundle().apply { putBinder("session", token) })
      .putExtra("build", BuildConfig.VERSION_CODE)
      .putExtra("activity", activity.javaClass.name)
    if (color != null) intent.putExtra("color", color)
    activity.sendBroadcast(
      intent,
      null,
      BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),
    )
    last = color
  }
}
