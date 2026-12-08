package os.kei.hyper.home.iconpack

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import androidx.annotation.StringRes
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppDisplayStorage

/** Visual style for KeiHome's curated extra dark icons. */
internal enum class ExtraIconStyle(
  val storageValue: String,
  val assetDir: String?,
) {
  /** Redesigned 24-artwork dark pack matching official ColorOS Classic ART+ (#2F2F2F -> #121212). */
  COLOR_OS_CLASSIC_ART_PLUS("coloros_classic_art_plus", "extra-icons/coloros-classic-art-plus"),
  /** Redesigned 24-artwork pack matching official ColorOS Daylight ART+ gradients & white glyphs. */
  COLOR_OS_DAYLIGHT_ART_PLUS("coloros_daylight_art_plus", "extra-icons/coloros-daylight-art-plus"),
  /** Redesigned 24-artwork pack matching official ColorOS Night Shadow ART+ (#0F0F0F & white monoline). */
  COLOR_OS_NIGHT_SHADOW_ART_PLUS("coloros_nightshadow_art_plus", "extra-icons/coloros-nightshadow-art-plus"),
  /** Redesigned 24-artwork pack matching official ColorOS Material ART+ sculpted freeform icons. */
  COLOR_OS_MATERIAL_ART_PLUS("coloros_material_art_plus", "extra-icons/coloros-material-art-plus"),
  /** Redesigned 24-artwork pack matching official ColorOS Pebble ART+ matte plates & rounded lines. */
  COLOR_OS_PEBBLE_ART_PLUS("coloros_pebble_art_plus", "extra-icons/coloros-pebble-art-plus"),
  /** Legacy dynamic synthesis from the installed APK's foreground and a dark gradient plate. */
  CLASSIC_ADAPTIVE("classic_adaptive", null),
  ;

  val isLightToned: Boolean
    get() = this == COLOR_OS_DAYLIGHT_ART_PLUS || this == COLOR_OS_MATERIAL_ART_PLUS || this == COLOR_OS_PEBBLE_ART_PLUS

  val isDedicatedDark: Boolean
    get() = !isLightToned

  companion object {
    val DEFAULT: ExtraIconStyle = COLOR_OS_CLASSIC_ART_PLUS

    fun fromStorage(value: String?): ExtraIconStyle =
      entries.firstOrNull { it.storageValue == value } ?: DEFAULT
  }
}

/** Paint choices and bundled asset keys for KeiHome's extra dark icons. */
internal enum class ExtraIcon(
  val packageName: String,
  val label: String,
  val top: Int,
  val bottom: Int,
  val assetName: String,
  val tint: Int? = null,
  val activity: String? = null,
  @param:StringRes val labelRes: Int = 0,
  val flatArtwork: ExtraFlatArtwork? = null,
  val applicationIconOnly: Boolean = false,
  val adaptiveArtwork: ExtraAdaptiveArtwork? = null,
) {
  SCENE("com.omarea.vtools", "Scene", 0xff29333a.toInt(), 0xff171c24.toInt(),
    assetName = "scene", activity = "com.omarea.vtools.activities.ActivityMain"),
  MT("bin.mt.plus", "MT Manager", 0xff303743.toInt(), 0xff1b2029.toInt(),
    assetName = "mt", labelRes = R.string.extra_icons_mt),
  MT_CANARY("bin.mt.plus.canary", "MT Manager Canary", 0xff303743.toInt(), 0xff1b2029.toInt(),
    assetName = "mt", labelRes = R.string.extra_icons_mt_canary),
  LIB_CHECKER("com.absinthe.libchecker", "LibChecker", 0xff3c2c57.toInt(), 0xff241a38.toInt(),
    assetName = "libchecker"),
  KERNEL_SU("me.weishu.kernelsu", "KernelSU", 0xff34363a.toInt(), 0xff1d1e22.toInt(),
    assetName = "kernelsu", tint = 0xffe2e4e8.toInt()),
  UPDATER("top.yukonga.updater.kmp", "Updater", 0xff264674.toInt(), 0xff17263e.toInt(),
    assetName = "updater", tint = 0xffd7e9ff.toInt()),
  MEILOX("com.neoruaa.meilox", "MeiloX", 0xff423039.toInt(), 0xff291e27.toInt(),
    assetName = "meilox"),
  DOWNLOADS("com.android.providers.downloads.ui", "Downloads", 0xff2f4226.toInt(), 0xff19251a.toInt(),
    assetName = "downloads", tint = 0xffd8f7ae.toInt(), labelRes = R.string.extra_icons_downloads,
    flatArtwork = ExtraFlatArtwork.LIGHT_MARK),
  DOWNLOAD_PROVIDER("com.android.providers.downloads", "Download Manager", 0xff283c33.toInt(),
    0xff162820.toInt(), assetName = "download_provider", tint = 0xffc8f3ac.toInt(),
    labelRes = R.string.extra_icons_download_provider,
    flatArtwork = ExtraFlatArtwork.LIGHT_MARK, applicationIconOnly = true),
  WALLET("com.mipay.wallet", "Wallet", 0xff363146.toInt(), 0xff201c2d.toInt(),
    assetName = "wallet", labelRes = R.string.extra_icons_wallet, flatArtwork = ExtraFlatArtwork.WALLET_CARD),
  XIAOMI_COMMUNITY("com.xiaomi.vipaccount", "Xiaomi Community", 0xff502c29.toInt(), 0xff2c1b1d.toInt(),
    assetName = "xiaomi_community", tint = 0xffffeee8.toInt(), labelRes = R.string.extra_icons_xiaomi_community,
    flatArtwork = ExtraFlatArtwork.LIGHT_MARK),
  SERVICES_FEEDBACK("com.miui.miservice", "Services & feedback", 0xff24394c.toInt(), 0xff17232e.toInt(),
    assetName = "services_feedback", labelRes = R.string.extra_icons_services_feedback,
    flatArtwork = ExtraFlatArtwork.BLUE_BUBBLE),
  IT_HOME("com.ruanmei.ithome", "IT Home", 0xff512c33.toInt(), 0xff2d1d25.toInt(),
    assetName = "it_home", labelRes = R.string.extra_icons_it_home),
  SHIZUKU("moe.shizuku.privileged.api", "Shizuku", 0xff2c3b5b.toInt(), 0xff1b2339.toInt(),
    assetName = "shizuku"),
  KEYGUARD("com.artemchep.keyguard", "Keyguard", 0xff363758.toInt(), 0xff202135.toInt(),
    assetName = "keyguard"),
  KEY_ATTESTATION("io.github.vvb2060.keyattestation", "Key Attestation",
    0xff34434e.toInt(), 0xff1e2833.toInt(), assetName = "key_attestation", tint = 0xffd9e9f0.toInt(),
    labelRes = R.string.extra_icons_key_attestation, adaptiveArtwork = ExtraAdaptiveArtwork.KEY_ATTESTATION),
  VPN_HOTSPOT("be.mygod.vpnhotspot", "VPN Hotspot", 0xff304551.toInt(), 0xff192832.toInt(),
    assetName = "vpn_hotspot", labelRes = R.string.extra_icons_vpn_hotspot,
    adaptiveArtwork = ExtraAdaptiveArtwork.VPN_HOTSPOT),
  MUSIC("com.miui.player", "Music", 0xff243e3f.toInt(), 0xff162729.toInt(),
    assetName = "music", labelRes = R.string.extra_icons_music, flatArtwork = ExtraFlatArtwork.MUSIC_MARK),
  SALT_PLAYER("com.salt.music", "Salt Player", 0xff40364c.toInt(), 0xff261f32.toInt(),
    assetName = "salt_player"),
  ANYWHERE("com.absinthe.anywhere_", "Anywhere-", 0xff343c4e.toInt(), 0xff1d2433.toInt(),
    assetName = "anywhere", activity = "com.absinthe.anywhere_.MainAliasActivity"),
  LOW_LEVEL_DETECTOR("net.imknown.android.forefrontinfo", "LowLevelDetector",
    0xff304237.toInt(), 0xff192920.toInt(), assetName = "low_level_detector",
    labelRes = R.string.extra_icons_low_level_detector),
  FILEYAN("com.mgenware.fileyan", "Fileyan", 0xff354355.toInt(), 0xff1e2939.toInt(),
    assetName = "fileyan", labelRes = R.string.extra_icons_fileyan,
    adaptiveArtwork = ExtraAdaptiveArtwork.FILEYAN),
  DEV_CHECK("flar2.devcheck", "DevCheck", 0xff32433c.toInt(), 0xff1b2926.toInt(),
    assetName = "dev_check"),
  UU_REMOTE("com.netease.uuremote", "UU Remote", 0xff352c51.toInt(), 0xff211a36.toInt(),
    assetName = "uu_remote", labelRes = R.string.extra_icons_uu_remote),
  OPEN_DISPLAY("com.peetzweg.opendisplay", "OpenDisplay", 0xff35394b.toInt(), 0xff212535.toInt(),
    assetName = "open_display", flatArtwork = ExtraFlatArtwork.OPEN_DISPLAY);

  fun accepts(target: IconPackComponent): Boolean =
    target.packageName == packageName &&
      (activity == null || target.className == null || activity == target.className)
}

internal object ExtraIcons {
  const val KEY = "extra_icon_packages"
  const val STYLE_KEY = "extra_icon_style"
  private val supported = ExtraIcon.entries.mapTo(hashSetOf()) { it.packageName }

  fun normalize(packages: Set<String>): Set<String> = packages.intersect(supported)

  fun read(preferences: SharedPreferences): Set<String> =
    normalize(runCatching { preferences.getStringSet(KEY, null) }.getOrNull().orEmpty())

  fun readStyle(preferences: SharedPreferences): ExtraIconStyle =
    ExtraIconStyle.fromStorage(runCatching { preferences.getString(STYLE_KEY, null) }.getOrNull())

  fun snapshot(context: Context): Set<String> = read(AppDisplayStorage.open(context))

  fun snapshotStyle(context: Context): ExtraIconStyle = readStyle(AppDisplayStorage.open(context))

  fun renderBundled(
    context: Context,
    icon: ExtraIcon,
    style: ExtraIconStyle,
    sizePx: Int,
    mask: NativeAdaptiveIconMask? = null,
    colorOsMask: Bitmap? = null,
    check: () -> Unit = {},
  ): Bitmap? {
    val dir = style.assetDir ?: return null
    require(sizePx in 1..512)
    check()
    val decoded = runCatching {
      context.assets.open("$dir/${icon.assetName}.webp").use { input ->
        BitmapFactory.decodeStream(input, null, BitmapFactory.Options().apply {
          inPreferredConfig = Bitmap.Config.ARGB_8888
        })
      }
    }.getOrNull() ?: return null
    check()
    val scaled = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    try {
      val canvas = Canvas(scaled)
      canvas.drawBitmap(
        decoded,
        null,
        Rect(0, 0, sizePx, sizePx),
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
      )
      if (colorOsMask != null && !colorOsMask.isRecycled) {
        canvas.drawBitmap(
          colorOsMask,
          null,
          Rect(0, 0, sizePx, sizePx),
          Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
          },
        )
      }
    } catch (failure: Throwable) {
      scaled.recycle()
      throw failure
    } finally {
      decoded.recycle()
    }
    return try {
      IconMaskPolicy.clipIfExceeds(scaled, mask, check).also { if (it !== scaled) scaled.recycle() }
    } catch (failure: Throwable) {
      scaled.recycle()
      throw failure
    }
  }
}
