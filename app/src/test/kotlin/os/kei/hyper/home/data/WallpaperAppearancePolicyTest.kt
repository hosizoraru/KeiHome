package os.kei.hyper.home.data

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperAppearancePolicyTest {
  @Test fun existingInstallsKeepTheOriginalStrength() {
    assertEquals(0.25f, WallpaperDimStrengths().effectiveAmount(WallpaperDimScene.HOME, 0f), 0f)
    assertEquals(0.25f, WallpaperDimStrengths().effectiveAmount(WallpaperDimScene.LOCK, 0f), 0f)
    assertEquals(0.25f, WallpaperDimStrengths().effectiveAmount(WallpaperDimScene.AOD, 0f), 0f)
    assertNull(WallpaperDimStrengths().aod)
  }

  @Test fun eachSurfaceKeepsTheStrongerOfTheUserAndSystemRequests() {
    val followLock = WallpaperDimStrengths(home = 18, lock = 55)
    assertEquals(0.18f, followLock.effectiveAmount(WallpaperDimScene.HOME, 0.12f), 0f)
    assertEquals(0.40f, followLock.effectiveAmount(WallpaperDimScene.HOME, 0.40f), 0f)
    assertEquals(0.55f, followLock.effectiveAmount(WallpaperDimScene.LOCK, 0.40f), 0f)
    assertEquals(0.55f, followLock.effectiveAmount(WallpaperDimScene.AOD, 0.40f), 0f)
    assertEquals(0.65f, followLock.effectiveAmount(WallpaperDimScene.LOCK, 0.65f), 0f)
    assertEquals(0.40f, WallpaperDimStrengths.Off.effectiveAmount(WallpaperDimScene.AOD, 0.40f), 0f)

    val customAod = followLock.copy(aod = 70)
    assertEquals(0.70f, customAod.effectiveAmount(WallpaperDimScene.AOD, 0.40f), 0f)
    assertEquals(0.55f, customAod.effectiveAmount(WallpaperDimScene.LOCK, 0.40f), 0f)
  }

  @Test fun colorOsUsesOneStrengthAndRetainsHyperOsValues() {
    val custom = WallpaperDimStrengths(home = 18, lock = 55, aod = 70)
    val colorOs = custom.copy(style = WallpaperDimStyle.COLOR_OS)
    assertEquals(0.24f, colorOs.effectiveAmount(WallpaperDimScene.HOME, 0f), 0f)
    assertEquals(0.24f, colorOs.effectiveAmount(WallpaperDimScene.LOCK, 0f), 0f)
    assertEquals(0.24f, colorOs.effectiveAmount(WallpaperDimScene.AOD, 0f), 0f)
    assertEquals(0.4f, colorOs.effectiveAmount(WallpaperDimScene.AOD, 0.4f), 0f)
    assertEquals(custom, colorOs.copy(style = WallpaperDimStyle.HYPER_OS))
  }

  @Test fun preferenceKeyFilterIncludesAodAndExcludesLowContrast() {
    assertTrue(WallpaperDimmingPreferences.affectsDimming(null))
    assertTrue(WallpaperDimmingPreferences.affectsDimming("aod_percent"))
    assertFalse(WallpaperDimmingPreferences.affectsDimming(WallpaperDimmingPreferences.LOW_CONTRAST))
    assertFalse(WallpaperDimmingPreferences.affectsLockOrAodDimming("home_percent"))
    assertTrue(WallpaperDimmingPreferences.affectsLockOrAodDimming("lock_percent"))
    assertTrue(WallpaperDimmingPreferences.affectsLockOrAodDimming("aod_percent"))
  }

  @Test fun preferencesPreserveFollowLockMigrationAndClampAod() {
    val legacy = fakePreferences(mapOf("home_percent" to 18, "lock_percent" to 42))
    val migrated = WallpaperDimmingPreferences.strengths(legacy)
    assertEquals(18, migrated.home)
    assertEquals(42, migrated.lock)
    assertNull(migrated.aod)
    assertEquals(42, migrated.resolvedAod)

    val custom = WallpaperDimmingPreferences.strengths(
      fakePreferences(mapOf("home_percent" to 10, "lock_percent" to 30, "aod_percent" to 150)),
    )
    assertEquals(100, custom.aod)
    assertEquals(100, custom.resolvedAod)
  }

  private fun fakePreferences(values: Map<String, Any?>): SharedPreferences =
    Proxy.newProxyInstance(
      SharedPreferences::class.java.classLoader,
      arrayOf(SharedPreferences::class.java),
    ) { _, method, args ->
      when (method.name) {
        "contains" -> values.containsKey(args[0] as String)
        "getInt" -> (values[args[0] as String] as? Int) ?: args[1]
        "getString" -> (values[args[0] as String] as? String) ?: args[1]
        "getBoolean" -> (values[args[0] as String] as? Boolean) ?: args[1]
        else -> null
      }
    } as SharedPreferences

  @Test fun overlayDimAlphaPreservesCombinedBrightnessOverPlatformBaseline() {
    assertEquals(0f, wallpaperOverlayDimAlpha(0f, 0f), 1e-6f)
    assertEquals(0.25f, wallpaperOverlayDimAlpha(0.25f, 0f), 1e-6f)
    assertEquals(0f, wallpaperOverlayDimAlpha(0.40f, 0.40f), 1e-6f)
    assertEquals(0f, wallpaperOverlayDimAlpha(0.25f, 0.40f), 1e-6f)
    // Platform baseline 40% leaves 60% brightness; target 55% leaves 45%, so overlay needs 1 - 45/60 = 0.25.
    assertEquals(0.25f, wallpaperOverlayDimAlpha(0.55f, 0.40f), 1e-6f)
    assertEquals(1f, wallpaperOverlayDimAlpha(1f, 0f), 1e-6f)
    assertEquals(0f, wallpaperOverlayDimAlpha(1f, 1f), 1e-6f)
  }

  @Test fun survivesSystemArchivingAndSubpixelCropDrift() {
    val live = preset("current", "-0.00024414062", 5)
    val archived = preset("history/1795443527960", "-0.00036621094", 5)
    assertEquals(key(live), key(archived))
  }

  @Test fun distinguishesReusedSlotsAndDifferentPresetEdits() {
    val original = preset("history/123", "0", 5)
    assertNotEquals(key(original), WallpaperPresetIdentity.key(original, "lock", "other desktop"))
    assertNotEquals(key(original), key(preset("history/123", "0", 0)))
    assertNotEquals(key(original), key(preset("history/123", "-23", 5)))
  }

  @Test fun skipsAnAlreadyActiveOrMissingPresetAndUsesTheLatestMatchingRow() {
    val refreshed = listOf(28L to "other", 47L to "dark")
    assertNull(wallpaperPresetToApply("dark", "dark", refreshed) { it.second })
    assertNull(wallpaperPresetToApply("removed", "light", refreshed) { it.second })
    assertEquals(47L to "dark", wallpaperPresetToApply("dark", "light", refreshed) { it.second })
  }

  private fun key(config: JSONObject) = WallpaperPresetIdentity.key(config, "lock", "home")

  private fun preset(directory: String, translation: String, effect: Int): JSONObject {
    val base = "/data/user_de/0/com.miui.aod/files/templates/$directory"
    val subject = if (directory == "current") "/data/system/theme_magic/users/0/wallpaper/crop_subject"
      else "$base/crop_subject"
    return JSONObject("""
      {
        "updateTemplate": ${if (directory == "current") 1 else 2},
        "lockscreenInfo": {
          "clockInfo": { "clockEffect": $effect },
          "wallpaperInfo": {
            "source": "$base/wallpaper",
            "originResourcePath": "$base/wallpaper",
            "cropSubject": "$subject",
            "positionInfo": { "matrixArr": [0.6996839,0,-219.00089,0,0.6996839,$translation,0,0,1] }
          }
        },
        "homeInfo": {
          "wallpaperInfo": {
            "source": "$base/wallpaper_home",
            "isDepthVideo": true,
            "depthVideo": "$base/videoWallpaperHome"
          }
        }
      }
    """.trimIndent())
  }
}
