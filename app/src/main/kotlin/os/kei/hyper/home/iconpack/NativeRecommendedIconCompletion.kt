package os.kei.hyper.home.iconpack

import android.content.Context
import os.kei.hyper.home.data.RecommendedIconMappings
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.File

/** Keep native channel closures intact; render closed pairs when no native donor is available. */
internal object NativeRecommendedIconCompletion {
  fun additions(context: Context, pack: IconPackDescriptor, targets: List<IconPackComponent>, size: Int,
    maskPolicy: IconMaskPolicy?, preserved: Set<String>, recommendedMappings: RecommendedIconMappings,
    packageMappingExclusions: Set<String>, nativeArchive: File, limits: IconPackLimits,
    check: () -> Unit,
    mappingProvenance: MappingProvenance.Recorder? = null): Map<String, ByteArray> {
    if (!recommendedMappings.telegramChannels && !recommendedMappings.phoneCompanions &&
      !recommendedMappings.weiboLite) return emptyMap()
    val resolver = IconMappingResolver(pack, recommendedMappings, packageMappingExclusions)
    fun existing(target: IconPackComponent) = resolver.exactMatch(target)
    val wanted = linkedMapOf<IconPackComponent, IconMappingRule>()
    for (target in targets) {
      if (target.packageName in preserved) continue
      val own = existing(target)
      val pkgDonor = resolver.packageDonor(target, own)
      if (pkgDonor != null) {
        wanted.putIfAbsent(target, pkgDonor.rule)
        continue
      }
      if (TelegramChannelIcons.isDefaultTarget(target) && own == null &&
        resolver.telegram.donor(target, true, null) != null &&
        !(target.className == null && targets.any {
          it.packageName == target.packageName && it.className != null && existing(it) != null
        })) {
        wanted.putIfAbsent(target, IconMappingRule.TELEGRAM_CHANNEL)
      }
    }
    if (wanted.isEmpty()) return emptyMap()
    val wantedList = wanted.keys.toList()
    val native = resolver.telegram.nativeAdditions(nativeArchive, wantedList, ::existing, limits, check)
    val output = LinkedHashMap(native.resources)
    val written = native.names.toMutableSet()
    for (name in native.names) {
      mappingProvenance?.recordRule(name, IconMappingRule.TELEGRAM_CHANNEL)
    }
    val remaining = wantedList.filter { (nativeLauncherActivityName(it) ?: it.packageName) !in written }
    if (remaining.isEmpty()) return output
    val renderer = IconPackRenderer(context)
    renderer.open(pack, false, maskPolicy = maskPolicy, clipOutput = false,
      preservedPackages = preserved, recommendedMappings = recommendedMappings).use { day ->
      renderer.open(pack, true, maskPolicy = maskPolicy, clipOutput = false,
        preservedPackages = preserved, recommendedMappings = recommendedMappings).use { night ->
        fun png(session: IconPackRenderer.Session, target: IconPackComponent): ByteArray? {
          val raw = session.renderTarget(null, target, size, check) ?: return null
          val bitmap = session.maskOutput(raw)
          return try { ByteArrayOutputStream().use { bytes ->
            check()
            require(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes))
            bytes.toByteArray()
          } } finally { bitmap.recycle() }
        }
        for (target in remaining) {
          check()
          val light = png(day, target) ?: continue
          val dark = png(night, target) ?: continue
          val rule = wanted[target]
          val requiresDescriptor = target.packageName in RecommendedPackageIcons.PHONE_TARGETS ||
            ForeignLauncherClasses.foreignClass(target) != null
          for (name in listOfNotNull(nativeLauncherActivityName(target), target.packageName).distinct()) {
            if (!written.add(name)) continue
            output.putAll(NativeDayNightIcon.artworkEntries(name, light, dark,
              requiresNativeDescriptor = requiresDescriptor))
            if (rule != null) mappingProvenance?.recordRule(name, rule)
          }
        }
      }
    }
    return output
  }
}
