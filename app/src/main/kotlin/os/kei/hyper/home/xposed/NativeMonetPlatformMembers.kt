package os.kei.hyper.home.xposed

import android.app.ActivityManager
import android.content.Context
import android.net.LocalSocket
import android.os.UserHandle
import java.io.FileDescriptor

/** Cache boot-class members only. User, UID, ownership and process results stay live. */
internal object NativeMonetPlatformMembers {
  val activityManagerService by lazy { ActivityManager::class.java.getMethod("getService") }
  val configuration by lazy { Class.forName("android.app.IActivityManager").getMethod("getConfiguration") }
  val currentUser by lazy { ActivityManager::class.java.getMethod("getCurrentUser") }
  val contextUser by lazy { Context::class.java.getMethod("getUserId") }

  fun forUser(context: Context, user: Int): Context =
    if (contextUser.invoke(context) == user) context
    else userContext.invoke(context, userHandle.invoke(null, user), 0) as Context

  val socketConstructor by lazy {
    LocalSocket::class.java.getConstructor(FileDescriptor::class.java)
  }
  val userHandle by lazy {
    UserHandle::class.java.getMethod("of", Int::class.javaPrimitiveType)
  }
  val userContext by lazy {
    Context::class.java.getMethod("createContextAsUser", UserHandle::class.java,
      Int::class.javaPrimitiveType)
  }
  val enabledProfiles by lazy {
    android.os.UserManager::class.java.getMethod("getEnabledProfiles", Int::class.javaPrimitiveType)
  }
  val userInfoHandle by lazy {
    Class.forName("android.content.pm.UserInfo").getMethod("getUserHandle")
  }
}
