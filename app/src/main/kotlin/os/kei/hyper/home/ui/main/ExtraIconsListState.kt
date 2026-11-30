package os.kei.hyper.home.ui.main

import java.text.Collator
import os.kei.hyper.home.iconpack.ExtraIcon
import os.kei.hyper.home.iconpack.ExtraIcons

internal enum class ExtraIconsView {
  ALL,
  ENABLED,
  DISABLED,
}

internal enum class ExtraIconsInstallFilter {
  ALL,
  INSTALLED,
  NOT_INSTALLED,
}

internal enum class ExtraIconsOverrideFilter {
  ALL,
  EFFECTIVE,
  OVERRIDDEN,
}

internal enum class ExtraIconsSort {
  DEFAULT,
  NAME,
  PACKAGE,
  ENABLED,
}

internal data class ExtraIconsFilter(
  val install: ExtraIconsInstallFilter = ExtraIconsInstallFilter.ALL,
  val overrideStatus: ExtraIconsOverrideFilter = ExtraIconsOverrideFilter.ALL,
) {
  val isActive: Boolean
    get() = install != ExtraIconsInstallFilter.ALL || overrideStatus != ExtraIconsOverrideFilter.ALL
}

internal data class ExtraIconListEntry(
  val icon: ExtraIcon,
  val displayName: String,
  val enabled: Boolean,
  val installed: Boolean,
  val customized: Boolean,
  val preserved: Boolean,
) {
  val overridden: Boolean
    get() = customized || preserved
}

internal data class ExtraIconsProjection(
  val all: List<ExtraIconListEntry>,
  val enabled: List<ExtraIconListEntry>,
  val disabled: List<ExtraIconListEntry>,
) {
  val counts: List<Int>
    get() = listOf(all.size, enabled.size, disabled.size)

  fun itemsFor(view: ExtraIconsView): List<ExtraIconListEntry> = when (view) {
    ExtraIconsView.ALL -> all
    ExtraIconsView.ENABLED -> enabled
    ExtraIconsView.DISABLED -> disabled
  }
}

internal fun projectExtraIcons(
  entries: List<ExtraIconListEntry>,
  query: String,
  filter: ExtraIconsFilter,
  sort: ExtraIconsSort,
  reverse: Boolean,
  collator: Collator,
): ExtraIconsProjection {
  val term = query.trim()
  val filtered = entries.filter { entry ->
    val matchesInstall = when (filter.install) {
      ExtraIconsInstallFilter.ALL -> true
      ExtraIconsInstallFilter.INSTALLED -> entry.installed
      ExtraIconsInstallFilter.NOT_INSTALLED -> !entry.installed
    }
    val matchesOverride = when (filter.overrideStatus) {
      ExtraIconsOverrideFilter.ALL -> true
      ExtraIconsOverrideFilter.EFFECTIVE -> !entry.overridden
      ExtraIconsOverrideFilter.OVERRIDDEN -> entry.overridden
    }
    val matchesQuery = term.isEmpty() ||
      entry.displayName.contains(term, ignoreCase = true) ||
      entry.icon.label.contains(term, ignoreCase = true) ||
      entry.icon.packageName.contains(term, ignoreCase = true)
    matchesInstall && matchesOverride && matchesQuery
  }
  val sorted = filtered.sortedWith { a, b ->
    val order = when (sort) {
      ExtraIconsSort.DEFAULT -> {
        b.installed.compareTo(a.installed).takeIf { it != 0 }
          ?: a.icon.ordinal.compareTo(b.icon.ordinal)
      }
      ExtraIconsSort.NAME -> collator.compare(a.displayName, b.displayName)
      ExtraIconsSort.PACKAGE -> a.icon.packageName.compareTo(b.icon.packageName, ignoreCase = true)
      ExtraIconsSort.ENABLED -> {
        b.enabled.compareTo(a.enabled).takeIf { it != 0 }
          ?: b.installed.compareTo(a.installed).takeIf { it != 0 }
          ?: collator.compare(a.displayName, b.displayName)
      }
    }
    val tied = order.takeIf { it != 0 }
      ?: collator.compare(a.displayName, b.displayName).takeIf { it != 0 }
      ?: a.icon.packageName.compareTo(b.icon.packageName, ignoreCase = true)
    if (reverse) -tied.compareTo(0) else tied.compareTo(0)
  }
  val enabledList = ArrayList<ExtraIconListEntry>(sorted.size)
  val disabledList = ArrayList<ExtraIconListEntry>(sorted.size)
  sorted.forEach { entry ->
    if (entry.enabled) enabledList.add(entry) else disabledList.add(entry)
  }
  return ExtraIconsProjection(all = sorted, enabled = enabledList, disabled = disabledList)
}

internal fun enableInstalledExtraIcons(
  current: Set<String>,
  installedPackages: Set<String>,
): Set<String> = ExtraIcons.normalize(current + installedPackages)

internal fun disableUninstalledExtraIcons(
  current: Set<String>,
  installedPackages: Set<String>,
): Set<String> = ExtraIcons.normalize(current.intersect(installedPackages))

internal fun enableAllExtraIcons(): Set<String> =
  ExtraIcon.entries.mapTo(linkedSetOf()) { it.packageName }

internal fun disableAllExtraIcons(): Set<String> = emptySet()
