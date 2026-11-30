package os.kei.hyper.home.ui.main

import java.text.Collator
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import os.kei.hyper.home.iconpack.ExtraIcon

class ExtraIconsListStateTest {
  private val collator: Collator = Collator.getInstance(Locale.US)

  private fun entry(
    icon: ExtraIcon,
    displayName: String = icon.label,
    enabled: Boolean = true,
    installed: Boolean = true,
    customized: Boolean = false,
    preserved: Boolean = false,
  ) = ExtraIconListEntry(
    icon = icon,
    displayName = displayName,
    enabled = enabled,
    installed = installed,
    customized = customized,
    preserved = preserved,
  )

  @Test
  fun defaultSortPlacesInstalledFirstThenCuratedOrderAndSupportsReverse() {
    val entries = listOf(
      entry(ExtraIcon.SCENE, installed = false),
      entry(ExtraIcon.MT, installed = true),
      entry(ExtraIcon.LIB_CHECKER, installed = false),
      entry(ExtraIcon.UPDATER, installed = true),
    )

    val forward = projectExtraIcons(
      entries = entries,
      query = "",
      filter = ExtraIconsFilter(),
      sort = ExtraIconsSort.DEFAULT,
      reverse = false,
      collator = collator,
    )
    assertEquals(
      listOf(ExtraIcon.MT, ExtraIcon.UPDATER, ExtraIcon.SCENE, ExtraIcon.LIB_CHECKER),
      forward.all.map { it.icon },
    )

    val reversed = projectExtraIcons(
      entries = entries,
      query = "",
      filter = ExtraIconsFilter(),
      sort = ExtraIconsSort.DEFAULT,
      reverse = true,
      collator = collator,
    )
    assertEquals(
      listOf(ExtraIcon.LIB_CHECKER, ExtraIcon.SCENE, ExtraIcon.UPDATER, ExtraIcon.MT),
      reversed.all.map { it.icon },
    )
  }

  @Test
  fun sortModesByNamePackageAndEnabledWithReverse() {
    val entries = listOf(
      entry(ExtraIcon.SCENE, displayName = "Zeta", enabled = false, installed = true),
      entry(ExtraIcon.MT, displayName = "Alpha", enabled = true, installed = false),
      entry(ExtraIcon.UPDATER, displayName = "Beta", enabled = true, installed = true),
    )

    val byName = projectExtraIcons(entries, "", ExtraIconsFilter(), ExtraIconsSort.NAME, false, collator)
    assertEquals(listOf(ExtraIcon.MT, ExtraIcon.UPDATER, ExtraIcon.SCENE), byName.all.map { it.icon })

    val byPkg = projectExtraIcons(entries, "", ExtraIconsFilter(), ExtraIconsSort.PACKAGE, false, collator)
    // bin.mt.plus < com.omarea.vtools < top.yukonga.updater.kmp
    assertEquals(listOf(ExtraIcon.MT, ExtraIcon.SCENE, ExtraIcon.UPDATER), byPkg.all.map { it.icon })

    val byEnabled = projectExtraIcons(entries, "", ExtraIconsFilter(), ExtraIconsSort.ENABLED, false, collator)
    // enabled + installed (Updater) -> enabled + uninstalled (MT) -> disabled (Scene)
    assertEquals(listOf(ExtraIcon.UPDATER, ExtraIcon.MT, ExtraIcon.SCENE), byEnabled.all.map { it.icon })

    val byEnabledReverse = projectExtraIcons(entries, "", ExtraIconsFilter(), ExtraIconsSort.ENABLED, true, collator)
    assertEquals(listOf(ExtraIcon.SCENE, ExtraIcon.MT, ExtraIcon.UPDATER), byEnabledReverse.all.map { it.icon })
  }

  @Test
  fun queryAndFiltersCombineAndPartitionTabsWithCounts() {
    val entries = listOf(
      entry(ExtraIcon.SCENE, displayName = "场景工具", enabled = true, installed = true, customized = false, preserved = false),
      entry(ExtraIcon.MT, displayName = "MT 管理器", enabled = false, installed = true, customized = true, preserved = false),
      entry(ExtraIcon.SALT_PLAYER, displayName = "Salt Player", enabled = true, installed = false, customized = false, preserved = true),
      entry(ExtraIcon.DEV_CHECK, displayName = "DevCheck", enabled = false, installed = false, customized = false, preserved = false),
    )

    val queryHit = projectExtraIcons(entries, "  scene ", ExtraIconsFilter(), ExtraIconsSort.DEFAULT, false, collator)
    assertEquals(listOf(ExtraIcon.SCENE), queryHit.all.map { it.icon })
    assertEquals(listOf(1, 1, 0), queryHit.counts)

    val installedEffective = projectExtraIcons(
      entries,
      "",
      ExtraIconsFilter(ExtraIconsInstallFilter.INSTALLED, ExtraIconsOverrideFilter.EFFECTIVE),
      ExtraIconsSort.DEFAULT,
      false,
      collator,
    )
    assertEquals(listOf(ExtraIcon.SCENE), installedEffective.all.map { it.icon })
    assertEquals(listOf(1, 1, 0), installedEffective.counts)

    val overridden = projectExtraIcons(
      entries,
      "",
      ExtraIconsFilter(ExtraIconsInstallFilter.ALL, ExtraIconsOverrideFilter.OVERRIDDEN),
      ExtraIconsSort.DEFAULT,
      false,
      collator,
    )
    assertEquals(listOf(ExtraIcon.MT, ExtraIcon.SALT_PLAYER), overridden.all.map { it.icon })
    assertEquals(listOf(ExtraIcon.SALT_PLAYER), overridden.itemsFor(ExtraIconsView.ENABLED).map { it.icon })
    assertEquals(listOf(ExtraIcon.MT), overridden.itemsFor(ExtraIconsView.DISABLED).map { it.icon })
    assertEquals(listOf(2, 1, 1), overridden.counts)
  }

  @Test
  fun batchPackageHelpersNormalizeAndHandleSubsets() {
    val installed = setOf(ExtraIcon.SCENE.packageName, ExtraIcon.MT.packageName)
    val initial = setOf(ExtraIcon.SALT_PLAYER.packageName, "com.example.unknown")

    assertEquals(
      setOf(ExtraIcon.SALT_PLAYER.packageName, ExtraIcon.SCENE.packageName, ExtraIcon.MT.packageName),
      enableInstalledExtraIcons(initial, installed),
    )
    assertEquals(emptySet<String>(), disableUninstalledExtraIcons(initial, installed))
    assertEquals(
      setOf(ExtraIcon.SCENE.packageName),
      disableUninstalledExtraIcons(setOf(ExtraIcon.SCENE.packageName, ExtraIcon.SALT_PLAYER.packageName), installed),
    )
    assertEquals(ExtraIcon.entries.size, enableAllExtraIcons().size)
    assertEquals(emptySet<String>(), disableAllExtraIcons())
  }
}
