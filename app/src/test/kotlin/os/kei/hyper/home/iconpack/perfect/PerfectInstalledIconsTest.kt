package os.kei.hyper.home.iconpack.perfect

import org.junit.Assert.*
import org.junit.Test
import os.kei.hyper.home.data.RecommendedIconMappings
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.RecommendedPackageIcons

class PerfectInstalledIconsTest {
  @Test fun normalSamePackageComponentsEmitQualifiedAndLegacyActivityStems() {
    val names = perfectInstalledIconNames(
      targets = listOf(
        IconPackComponent("com.example.app", "com.example.app.MainActivity"),
        IconPackComponent("com.example.fork", "com.example.fork.AliasActivity"),
      ),
      installedApps = setOf("com.example.app", "com.example.fork", "com.example.helper"),
      recommendedMappings = RecommendedIconMappings(
        telegramChannels = false,
        colorOsThemeStores = false,
        phoneCompanions = false,
        weiboLite = false,
        mtManagerCanary = false,
      ),
    )

    assertTrue("com.example.app" in names)
    assertTrue("com.example.app.MainActivity" in names)
    assertTrue("com.example.fork" in names)
    assertTrue("com.example.fork.AliasActivity" in names)
    assertTrue("com.example.helper" in names)
  }

  @Test fun foreignLauncherClassEmitsQualifiedOwnerWithoutBareForeignClass() {
    val names = perfectInstalledIconNames(
      targets = listOf(
        IconPackComponent("tw.nekomimi.nekogram", "org.telegram.messenger.DefaultIcon"),
        IconPackComponent("org.telegram.messenger.beta", "org.telegram.messenger.DefaultIcon"),
      ),
      installedApps = setOf("tw.nekomimi.nekogram", "org.telegram.messenger.beta"),
      recommendedMappings = RecommendedIconMappings(
        telegramChannels = false,
        colorOsThemeStores = false,
        phoneCompanions = false,
        weiboLite = false,
        mtManagerCanary = false,
      ),
    )

    assertTrue("tw.nekomimi.nekogram" in names)
    assertTrue("tw.nekomimi.nekogram#org.telegram.messenger.DefaultIcon" in names)
    assertTrue("org.telegram.messenger.beta" in names)
    assertTrue("org.telegram.messenger.beta#org.telegram.messenger.DefaultIcon" in names)
    assertFalse("org.telegram.messenger.DefaultIcon" in names)
  }

  @Test fun recommendedDonorKeysFollowMappingFlagsAndInstalledPackages() {
    val installed = setOf(
      "org.telegram.messenger.web",
      RecommendedPackageIcons.WEIBO_LITE,
      RecommendedPackageIcons.MT_MANAGER_CANARY,
      "com.android.phone",
    )
    val enabled = perfectInstalledIconNames(
      targets = installed.map(::IconPackComponent),
      installedApps = installed,
      recommendedMappings = RecommendedIconMappings(
        telegramChannels = true,
        colorOsThemeStores = false,
        phoneCompanions = true,
        weiboLite = true,
        mtManagerCanary = true,
      ),
    )
    assertTrue("org.telegram.messenger" in enabled)
    assertTrue("org.telegram.messenger.DefaultIcon" in enabled)
    assertTrue("org.telegram.messenger.beta" in enabled)
    assertTrue("org.telegram.messenger.web" in enabled)
    assertTrue(RecommendedPackageIcons.WEIBO in enabled)
    assertTrue(RecommendedPackageIcons.MT_MANAGER in enabled)
    assertTrue(RecommendedPackageIcons.MT_MANAGER_NATIVE_NAMES.all { it in enabled })
    assertTrue(RecommendedPackageIcons.PHONE in enabled)

    // Third-party Telegram forks must not borrow official Telegram channel donors.
    val forkOnly = perfectInstalledIconNames(
      targets = listOf(IconPackComponent("tw.nekomimi.nekogram", "org.telegram.messenger.DefaultIcon")),
      installedApps = setOf("tw.nekomimi.nekogram"),
      recommendedMappings = RecommendedIconMappings(
        telegramChannels = true,
        colorOsThemeStores = false,
        phoneCompanions = false,
        weiboLite = false,
        mtManagerCanary = false,
      ),
    )
    assertFalse("org.telegram.messenger" in forkOnly)
    assertFalse("org.telegram.messenger.DefaultIcon" in forkOnly)

    val disabled = perfectInstalledIconNames(
      targets = installed.map(::IconPackComponent),
      installedApps = installed,
      recommendedMappings = RecommendedIconMappings(
        telegramChannels = false,
        colorOsThemeStores = false,
        phoneCompanions = false,
        weiboLite = false,
        mtManagerCanary = false,
      ),
    )
    assertFalse("org.telegram.messenger" in disabled)
    assertFalse("org.telegram.messenger.DefaultIcon" in disabled)
    assertFalse(RecommendedPackageIcons.WEIBO in disabled)
    assertFalse(RecommendedPackageIcons.MT_MANAGER in disabled)
    assertTrue(RecommendedPackageIcons.MT_MANAGER_NATIVE_NAMES.none { it in disabled })
    assertFalse(RecommendedPackageIcons.PHONE in disabled)
  }
}
