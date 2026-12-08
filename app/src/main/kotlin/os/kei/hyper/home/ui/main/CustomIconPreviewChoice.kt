package os.kei.hyper.home.ui.main

import os.kei.hyper.home.data.RecommendedIconMappings
import os.kei.hyper.home.iconpack.ForeignLauncherClasses
import os.kei.hyper.home.iconpack.IconMappingResolver
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackEntry

internal data class CustomIconPreviewChoice(val match: IconPackEntry?, val examples: List<IconPackEntry>)

/** Preview matching never infers package ownership from a filename prefix. */
internal fun customIconPreviewChoice(pack: IconPackDescriptor, target: IconPackComponent): CustomIconPreviewChoice {
  val resolver = IconMappingResolver(pack, RecommendedIconMappings.NONE.copy(colorOsThemeStores = true))
  val samePackage = resolver.effectivePack.entries.filter { it.component?.packageName == target.packageName }
    .singleOrNull()?.takeIf { ForeignLauncherClasses.isolatedForeignClass(target) == null }
  val match = resolver.exactMatch(target) ?: samePackage
  if (match != null) return CustomIconPreviewChoice(match, listOf(match))
  val preferred = listOf("com.android.settings", "com.android.contacts", "com.android.camera")
    .mapNotNull { name -> pack.entries.firstOrNull { it.component?.packageName == name || it.nativeName == name } }
  return CustomIconPreviewChoice(null, (preferred + pack.entries.take(3)).distinctBy { it.key }.take(3))
}
