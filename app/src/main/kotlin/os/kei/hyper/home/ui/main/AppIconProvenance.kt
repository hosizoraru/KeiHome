package os.kei.hyper.home.ui.main

import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.VectorDrawable
import android.os.Process
import android.os.UserManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import os.kei.hyper.home.data.IconCapabilityStatus
import os.kei.hyper.home.data.InstalledIconCapability
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.iconpack.CustomIconSelection
import os.kei.hyper.home.iconpack.ExtraIcon
import os.kei.hyper.home.iconpack.IconMappingRule
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.iconpack.RecommendedPackageIcons
import os.kei.hyper.home.xposed.MonochromeMaskQuality

internal enum class IconResourceFormat {
  PALETTE_MAML,
  DAY_NIGHT_MAML,
  LAYER_ANIMATING,
  ANIMATING,
  FANCY_MAML,
  LAYERED_STATIC,
  STATIC_PNG,
  APK_NATIVE,
}

internal enum class IconOriginKind {
  PRESERVED_ORIGINAL,
  CUSTOM_ICON,
  EXTRA_ICON,
  COLOR_OS_DYNAMIC,
  PERFECT_COMPLETION,
  SYSTEM_FALLBACK,
  PACK_REDRAWN,
  APK_MONET_ADAPTED,
  APK_ORIGINAL,
}

internal enum class KeiHomeTriggeredRule {
  PRESERVED_ORIGINAL,
  CUSTOM_ICON_REPLACEMENT,
  EXTRA_ICON_COMPLETION,
  RECOMMENDED_MAPPING,
  FOREIGN_CLASS_SHIELD,
  PERFECT_FALLBACK_COMPLETION,
  SYSTEM_FALLBACK_COMPLETION,
  COLOR_OS_DYNAMIC_PORT,
  UNCOVERED_APK_MONET_WRAP,
  GENERIC_MONET_SYNTHESIS,
  MONET_FULL_BLEED_INSET,
  ICON_SHAPE_MASK,
  STATIC_APPEARANCE_DUAL_COPY,
  MONOCHROME_QUALITY_GUARD,
}

internal data class AppIconProvenance(
  val origin: IconOriginKind,
  val resourceFormat: IconResourceFormat,
  val matchedNativeName: String? = null,
  val customSelection: CustomIconSelection? = null,
  val systemFallback: SystemIconFallback? = null,
  val extraIcon: ExtraIcon? = null,
  val maskIdentity: String? = null,
  val mappedRule: IconMappingRule? = null,
  val rules: List<KeiHomeTriggeredRule> = emptyList(),
) {
  val isKeiHomeEnhanced: Boolean
    get() = origin != IconOriginKind.PACK_REDRAWN && origin != IconOriginKind.APK_ORIGINAL ||
      rules.isNotEmpty()
}

internal fun resolveAppIconProvenance(
  row: IconBrowserRow,
  source: IconBrowserSource?,
  customSelection: CustomIconSelection? = null,
  staticAppearanceEnabled: Boolean = false,
): AppIconProvenance {
  val generation = source?.generation
  val pkg = row.app.packageName
  val matchedName = row.entry?.nativeName
  val preserved = row.installed && pkg in generation?.preservedIconPackages.orEmpty()
  val customApplied = row.installed && row.entry != null && customSelection != null &&
    generation?.customIconIdentity != null && (
      source?.mappingProvenancePresent != true ||
        (matchedName != null && (matchedName in source.customAppliedNames || pkg in source.customAppliedNames))
      )
  val extraApplied = if (row.installed && row.entry != null && !row.stockModFallback) {
    if (source?.extraProvenancePresent == true) {
      matchedName != null && (matchedName in source.extraAppliedNames || pkg in source.extraAppliedNames)
    } else pkg in generation?.extraIconPackages.orEmpty()
  } else false
  val extraIcon = if (extraApplied) ExtraIcon.entries.firstOrNull { it.packageName == pkg } else null
  val colorOsDynamic = row.entry != null && !row.stockModFallback && (
    if (source?.mappingProvenancePresent == true) {
      matchedName != null && matchedName in source.dynamicPortedNames
    } else {
      row.dynamic && pkg in generation?.colorOsPackages.orEmpty()
    }
  )
  val format = if (matchedName == null) IconResourceFormat.APK_NATIVE
  else source?.resourceFormats?.get(matchedName) ?: when {
    matchedName in source?.paletteNames.orEmpty() -> IconResourceFormat.PALETTE_MAML
    row.dynamic -> IconResourceFormat.FANCY_MAML
    else -> IconResourceFormat.STATIC_PNG
  }

  val uncoveredMonet = row.uncoveredMonet ||
    (row.installed && matchedName != null && !row.stockModFallback &&
      (matchedName in source?.uncoveredMonetNames.orEmpty() || pkg in source?.uncoveredMonetNames.orEmpty()))
  val shieldedOriginal = row.shieldedOriginal ||
    (row.installed && matchedName != null && !row.stockModFallback &&
      (matchedName in source?.shieldedOriginalNames.orEmpty() || pkg in source?.shieldedOriginalNames.orEmpty()))
  val shieldedAuthored = row.installed && matchedName != null && !row.stockModFallback &&
    (matchedName in source?.shieldedAuthoredNames.orEmpty() || pkg in source?.shieldedAuthoredNames.orEmpty())
  val mappedRule = if (!preserved && !customApplied && !row.stockModFallback && matchedName != null) {
    source?.mappedRules?.get(matchedName) ?: source?.mappedRules?.get(pkg)
  } else null

  val origin = when {
    customApplied -> IconOriginKind.CUSTOM_ICON
    preserved -> IconOriginKind.PRESERVED_ORIGINAL
    extraIcon != null -> IconOriginKind.EXTRA_ICON
    colorOsDynamic -> IconOriginKind.COLOR_OS_DYNAMIC
    row.systemFallback?.isPerfect == true -> IconOriginKind.PERFECT_COMPLETION
    row.systemFallback != null -> IconOriginKind.SYSTEM_FALLBACK
    uncoveredMonet -> IconOriginKind.APK_MONET_ADAPTED
    shieldedOriginal || row.stockModFallback -> IconOriginKind.APK_ORIGINAL
    row.entry != null -> IconOriginKind.PACK_REDRAWN
    else -> IconOriginKind.APK_ORIGINAL
  }

  val rules = buildList {
    when (origin) {
      IconOriginKind.PRESERVED_ORIGINAL -> add(KeiHomeTriggeredRule.PRESERVED_ORIGINAL)
      IconOriginKind.CUSTOM_ICON -> add(KeiHomeTriggeredRule.CUSTOM_ICON_REPLACEMENT)
      IconOriginKind.EXTRA_ICON -> add(KeiHomeTriggeredRule.EXTRA_ICON_COMPLETION)
      IconOriginKind.COLOR_OS_DYNAMIC -> add(KeiHomeTriggeredRule.COLOR_OS_DYNAMIC_PORT)
      IconOriginKind.PERFECT_COMPLETION -> add(KeiHomeTriggeredRule.PERFECT_FALLBACK_COMPLETION)
      IconOriginKind.SYSTEM_FALLBACK -> add(KeiHomeTriggeredRule.SYSTEM_FALLBACK_COMPLETION)
      IconOriginKind.APK_MONET_ADAPTED -> add(KeiHomeTriggeredRule.UNCOVERED_APK_MONET_WRAP)
      IconOriginKind.PACK_REDRAWN, IconOriginKind.APK_ORIGINAL -> Unit
    }
    if (mappedRule != null) {
      add(KeiHomeTriggeredRule.RECOMMENDED_MAPPING)
    }
    if (!preserved && (shieldedOriginal || shieldedAuthored)) {
      add(KeiHomeTriggeredRule.FOREIGN_CLASS_SHIELD)
    }
    val synthesizedByKeiHome = when {
      origin == IconOriginKind.APK_MONET_ADAPTED || shieldedOriginal -> false
      source?.monetProvenancePresent == true ->
        matchedName != null && (matchedName in source.synthesizedMonetNames || pkg in source.synthesizedMonetNames)
      else -> format == IconResourceFormat.PALETTE_MAML &&
        generation?.monetUnadaptedIcons == true &&
        source.pack.colorOsProfile == null
    }
    if (synthesizedByKeiHome) {
      add(KeiHomeTriggeredRule.GENERIC_MONET_SYNTHESIS)
    }
    val actuallyInset = matchedName != null &&
      (matchedName in source?.insetMonetNames.orEmpty() || pkg in source?.insetMonetNames.orEmpty())
    if (actuallyInset) {
      add(KeiHomeTriggeredRule.MONET_FULL_BLEED_INSET)
    }
    if (!preserved && generation?.completeSystemIconConfig == true &&
      generation.iconMaskIdentity != "original" && source?.hasShapeMaskConfig != false) {
      add(KeiHomeTriggeredRule.ICON_SHAPE_MASK)
    }
    if (staticAppearanceEnabled &&
      (format == IconResourceFormat.PALETTE_MAML || format == IconResourceFormat.DAY_NIGHT_MAML) &&
      row.systemFallback == null &&
      !shieldedOriginal &&
      !shieldedAuthored &&
      pkg !in RecommendedPackageIcons.PHONE_TARGETS
    ) {
      add(KeiHomeTriggeredRule.STATIC_APPEARANCE_DUAL_COPY)
    }
    if (row.apkApp.monochromeFallbackRecommended) {
      add(KeiHomeTriggeredRule.MONOCHROME_QUALITY_GUARD)
    }
  }

  val maskIdentity = if (!preserved && generation?.completeSystemIconConfig == true &&
    generation.iconMaskIdentity != "original" && source?.hasShapeMaskConfig != false) {
    generation.iconMaskIdentity
  } else null

  return AppIconProvenance(
    origin = origin,
    resourceFormat = format,
    matchedNativeName = matchedName,
    customSelection = if (customApplied) customSelection else null,
    systemFallback = row.systemFallback,
    extraIcon = extraIcon,
    maskIdentity = maskIdentity,
    mappedRule = mappedRule,
    rules = rules,
  )
}

internal enum class ApkDrawableKind { ADAPTIVE_LAYERED, VECTOR, BITMAP, OTHER }

internal enum class ApkMonochromeLayerKind { VECTOR, BITMAP, OTHER, NONE }

internal data class InstalledApkIconDiagnostics(
  val drawableKind: ApkDrawableKind,
  val hasBackgroundLayer: Boolean,
  val hasForegroundLayer: Boolean,
  val monochromeLayerKind: ApkMonochromeLayerKind,
  val monochromeUsable: Boolean?,
  val apkNightMode: IconCapabilityStatus,
  val apkMonochrome: IconCapabilityStatus,
  val versionName: String?,
  val versionCode: Long,
  val targetSdkVersion: Int,
  val minSdkVersion: Int,
  val activityClassName: String?,
  val iconResourceHex: String?,
)

internal suspend fun inspectInstalledApkIcon(
  context: Context,
  apkApp: InstalledIconCapability,
): InstalledApkIconDiagnostics? = withContext(Dispatchers.IO) {
  try {
    val caller = currentCoroutineContext()
    caller.ensureActive()
    val appContext = context.applicationContext
    val pm = appContext.packageManager
    val user = appContext.getSystemService(UserManager::class.java)
      ?.getUserForSerialNumber(apkApp.userId) ?: return@withContext null
    val personal = user == Process.myUserHandle()
    val activities = appContext.getSystemService(LauncherApps::class.java)
      ?.getActivityList(apkApp.packageName, user).orEmpty()
    val entry = apkApp.componentName?.let { cls ->
      activities.firstOrNull { it.componentName.className == cls }
    } ?: activities.firstOrNull()
    val pkgInfo = if (personal) {
      try { pm.getPackageInfo(apkApp.packageName, PackageManager.PackageInfoFlags.of(0)) }
      catch (_: PackageManager.NameNotFoundException) { null }
    } else null
    val appInfo = entry?.activityInfo?.applicationInfo ?: pkgInfo?.applicationInfo ?: return@withContext null
    val iconId = entry?.activityInfo?.iconResource?.takeIf { it != 0 } ?: appInfo.icon
    val lightConfig = Configuration(appContext.resources.configuration).apply {
      uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
    }
    val drawable: Drawable? = if (iconId != 0) {
      try {
        val res = pm.getResourcesForApplication(appInfo, lightConfig)
        res.getDrawableForDensity(iconId, res.displayMetrics.densityDpi, null)
      } catch (_: Throwable) { null }
    } else null
    caller.ensureActive()

    val drawableKind = when (drawable) {
      is AdaptiveIconDrawable -> ApkDrawableKind.ADAPTIVE_LAYERED
      is VectorDrawable -> ApkDrawableKind.VECTOR
      is BitmapDrawable -> ApkDrawableKind.BITMAP
      else -> ApkDrawableKind.OTHER
    }
    val adaptive = drawable as? AdaptiveIconDrawable
    val monoDrawable = adaptive?.monochrome
    val monoKind = when {
      monoDrawable == null -> ApkMonochromeLayerKind.NONE
      MonochromeMaskQuality.containsBitmapDrawable(monoDrawable) -> ApkMonochromeLayerKind.BITMAP
      monoDrawable is VectorDrawable -> ApkMonochromeLayerKind.VECTOR
      else -> ApkMonochromeLayerKind.OTHER
    }
    val monoUsable: Boolean? = if (monoDrawable == null) null else {
      val size = 96
      val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
      try {
        monoDrawable.setBounds(0, 0, size, size)
        monoDrawable.draw(Canvas(bitmap))
        val pixels = IntArray(size * size)
        bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
        !MonochromeMaskQuality.isUnusable(
          pixels, size, size,
          bitmap = MonochromeMaskQuality.containsBitmapDrawable(monoDrawable),
        )
      } catch (_: Throwable) {
        null
      } finally {
        bitmap.recycle()
      }
    }
    InstalledApkIconDiagnostics(
      drawableKind = drawableKind,
      hasBackgroundLayer = adaptive?.background != null,
      hasForegroundLayer = adaptive?.foreground != null,
      monochromeLayerKind = monoKind,
      monochromeUsable = monoUsable,
      apkNightMode = apkApp.nightMode,
      apkMonochrome = apkApp.monochrome,
      versionName = pkgInfo?.versionName?.takeIf { it.isNotBlank() },
      versionCode = pkgInfo?.longVersionCode ?: apkApp.versionCode,
      targetSdkVersion = appInfo.targetSdkVersion,
      minSdkVersion = appInfo.minSdkVersion,
      activityClassName = entry?.componentName?.shortClassName ?: apkApp.componentName,
      iconResourceHex = iconId.takeIf { it != 0 }?.let { "0x${it.toUInt().toString(16)}" },
    )
  } catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
  } catch (_: Throwable) {
    null
  }
}

internal fun maskIdentitySummary(identity: String): String = when {
  identity == IconMaskPolicy.DEFAULT_IDENTITY ||
    identity == IconMaskPolicy.FORCE_HYPER_OS4_IDENTITY -> "HyperOS 4"
  identity.startsWith("custom-") -> identity.removePrefix("custom-").take(8)
  else -> identity
}
