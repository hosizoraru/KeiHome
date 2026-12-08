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
        "getAll" -> throw AssertionError("Unexpected getAll() copy during preference read")
        "getInt" -> (values[args[0] as String] as? Int) ?: args[1]
        "getString" -> {
          val value = values[args[0] as String] ?: return@newProxyInstance args[1]
          value as? String ?: throw ClassCastException("Expected String preference")
        }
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
    val refreshed = listOf(
      TestPresetEntry("v2:other", "m2:other", null),
      TestPresetEntry("v2:dark", "m2:dark", "v1_dark"),
    )
    assertTrue(
      resolveWallpaperPreset(
        target = WallpaperPresetBinding("v2:dark", "m2:dark"),
        current = TestPresetEntry("v2:dark", "m2:dark", "v1_dark"),
        history = refreshed,
        key = { it.key },
        mediaKey = { it.mediaKey },
        legacyKey = { it.legacyKey },
      ) is WallpaperPresetResolution.AlreadyActive,
    )
    assertEquals(
      WallpaperPresetResolution.Missing,
      resolveWallpaperPreset(
        target = WallpaperPresetBinding("v2:removed", "m2:removed"),
        current = TestPresetEntry("v2:light", "m2:light", null),
        history = refreshed,
        key = { it.key },
        mediaKey = { it.mediaKey },
        legacyKey = { it.legacyKey },
      ),
    )
    val apply = resolveWallpaperPreset(
      target = WallpaperPresetBinding("v2:dark", "m2:dark"),
      current = TestPresetEntry("v2:light", "m2:light", null),
      history = refreshed,
      key = { it.key },
      mediaKey = { it.mediaKey },
      legacyKey = { it.legacyKey },
    ) as WallpaperPresetResolution.Apply
    assertEquals("v2:dark", apply.entry.key)
    assertEquals(WallpaperPresetMatchTier.EXACT, apply.tier)
  }

  @Test fun v2IdentitySurvivesPandoraArchivingAndRuntimeDrift() {
    val presetACurrent = JSONObject("""
      {"homeInfo":{"followStatus":2,"hideParam":0,"wallpaperInfo":{"cropSubject":"/data/system/theme_magic/users/0/wallpaper/crop_subject","depthVideo":"","enableBlur":false,"enableBlurHome":false,"enableDoodle":0,"extraInfo":{},"galleryContent":"","infoType":"HOME_WALLPAPER","isAiGenerated":false,"isDepthVideo":false,"originResourcePath":"/data/user_de/0/com.miui.aod/files/templates/history/1795445456607/wallpaper_home","positionInfo":{"bottom":3796.0,"left":313.0,"matrixArr":[0.6996839,0.0,-219.00113,0.0,0.6996839,1.2207031E-4,0.0,0.0,1.0],"offset":[6.4057975E-5,-1.2207031E-4,-0.24871576,-1.7082127E-4],"orientation":1,"right":2057.0,"top":0.0,"useSquareArea":false},"resourceType":"image","sensorWallpaperPrams":{"allFrames":-1,"duration":0,"factor":0.0,"smallFrames":-1,"stiffness":10},"source":"/data/user_de/0/com.miui.aod/files/templates/current/wallpaper_home","subject":"/data/user_de/0/com.miui.aod/files/templates/current/subject","supportSubject":true,"videoType":0}},"isUpdated":false,"lastUpdate":"com.miui.aod:keyguardeditor","lockscreenInfo":{"clockInfo":{"blendColor":-5526613,"classicLine1":103,"clockBottomRatio":0.42204568,"clockDepthType":2,"clockEffect":5,"clockTopRatio":0.37288976,"clockWeight":550,"enableDiffusion":false,"fontStyle":21,"glassTransparency":0.15,"hollowStyle":1,"isAutoPrimaryColor":true,"isAutoSecondaryColor":true,"isColonShow":true,"isDarkClockArea":false,"isDiffHourMinuteColor":false,"isDoubleRow":false,"primaryColor":-1644826,"secondaryColor":-1644826,"style":1,"templateId":"all_in_one","textDark":false,"timeHeight":93.91918,"timeWidth":333.8634},"randomColorType":1,"wallpaperInfo":{"cropSubject":"/data/system/theme_magic/users/0/wallpaper/crop_subject","depthVideo":"","enableBlur":false,"enableBlurHome":false,"magicType":20000,"positionInfo":{"bottom":3796.0,"left":313.0,"matrixArr":[0.6996839,0.0,-219.00058,0.0,0.6996839,-9.765625E-4,0.0,0.0,1.0],"offset":[6.4057975E-5,-1.2207031E-4,-0.24871576,-1.7082127E-4],"orientation":1,"right":2057.0,"top":0.0,"useSquareArea":false},"resourceType":"image","sensorWallpaperPrams":{"allFrames":-1,"duration":0,"factor":0.0,"smallFrames":-1,"stiffness":10},"source":"/data/user_de/0/com.miui.aod/files/templates/current/wallpaper","supportSubject":true,"videoType":0}},"updateTemplate":1795445460823}
    """.trimIndent())
    val presetAArchived = JSONObject("""
      {"homeInfo":{"followStatus":2,"hideParam":0,"wallpaperInfo":{"cropSubject":"/data/system/theme_magic/users/0/wallpaper/crop_subject","depthVideo":"","enableBlur":false,"enableBlurHome":false,"enableDoodle":0,"extraInfo":{"loopType":"none"},"galleryContent":"","infoType":"HOME_WALLPAPER","isAiGenerated":false,"isDepthVideo":false,"originResourcePath":"/data/user_de/0/com.miui.aod/files/templates/history/1796757115943/wallpaper_home","positionInfo":{"bottom":3796.0,"left":313.0,"matrixArr":[0.6996839,0.0,-219.4,0.0,0.6996839,-0.5,0.0,0.0,1.0],"offset":[-0.0,0.0,-0.2487,-1.7E-4],"orientation":1,"right":2057.0,"top":0.0,"useSquareArea":false},"resourceType":"image","source":"/data/user_de/0/com.miui.aod/files/templates/history/1796757115943/wallpaper_home","supportSubject":true,"videoType":0}},"isUpdated":true,"lastUpdate":"other","lockscreenInfo":{"clockInfo":{"blendColor":0,"classicLine1":100,"clockBottomRatio":26.0,"clockDepthType":2,"clockEffect":5,"clockTopRatio":23.0,"clockWeight":550,"enableDiffusion":false,"fontStyle":21,"glassTransparency":0.15,"hollowStyle":1,"isAutoPrimaryColor":true,"isAutoSecondaryColor":true,"isColonShow":true,"isDarkClockArea":true,"isDiffHourMinuteColor":false,"isDoubleRow":false,"primaryColor":0,"secondaryColor":0,"style":1,"templateId":"all_in_one","textDark":true,"timeHeight":94.0,"timeWidth":334.0},"randomColorType":2,"wallpaperInfo":{"cropSubject":"/data/user_de/0/com.miui.aod/files/templates/history/1796757115943/crop_subject","depthVideo":"","enableBlur":false,"enableBlurHome":false,"magicType":30000,"positionInfo":{"bottom":3796.0,"left":313.0,"matrixArr":[0.6996839,0.0,-219.999,0.0,0.6996839,-1.4784,0.0,0.0,1.0],"offset":[0.001,-0.002,0.0,0.0],"orientation":1,"right":2057.0,"top":0.0,"useSquareArea":false},"resourceType":"image","source":"/data/user_de/0/com.miui.aod/files/templates/history/1796757115943/wallpaper","supportSubject":true,"videoType":0}},"updateTemplate":1796757999000}
    """.trimIndent())
    val fpCurrent = WallpaperPresetIdentity.fingerprint(presetACurrent, "4493d3", "4493d3", "4493d3", "4493d3")
    val fpArchived = WallpaperPresetIdentity.fingerprint(presetAArchived, "4493d3", "4493d3", "4493d3", "4493d3")
    assertTrue(fpCurrent.key.startsWith("v2:"))
    assertEquals(fpCurrent.key, fpArchived.key)
    assertEquals(fpCurrent.mediaKey, fpArchived.mediaKey)
    // Legacy v1 hashes diverged because OEM mutated auto clock colors, magicType, and matrixArr beyond rounding tolerance.
    assertNotEquals(fpCurrent.legacyKey, fpArchived.legacyKey)

    val depthBefore = JSONObject("""
      {"homeInfo":{"followStatus":2,"wallpaperInfo":{"depthVideo":"/data/user_de/0/com.miui.aod/files/templates/history/1795444808401/videoWallpaperHome","isDepthVideo":true,"magicType":100000,"resourceType":"video","source":"/data/user_de/0/com.miui.aod/files/templates/history/1795444808401/wallpaper_home","videoType":1}},"lockscreenInfo":{"clockInfo":{"clockEffect":1,"clockTopRatio":23.0,"clockWeight":420,"fontStyle":21,"hollowStyle":1,"isAutoPrimaryColor":true,"isAutoSecondaryColor":true,"style":1,"templateId":"all_in_one"},"randomColorType":1,"wallpaperInfo":{"depthVideoScreenShot":"/data/user_de/0/com.miui.aod/files/templates/history/1795444808401/depthVideoScreenshotWallpaperLock","isDepthVideo":true,"magicType":100000,"resourceType":"video","source":"/data/user_de/0/com.miui.aod/files/templates/history/1795444808401/wallpaper","videoType":1}},"updateTemplate":1795444804920}
    """.trimIndent())
    val depthAfter = JSONObject(depthBefore.toString().replace("1795444808401", "1796757333982"))
      .apply { put("updateTemplate", 1796757316354L) }
    val fpVideo1 = WallpaperPresetIdentity.fingerprint(depthBefore, "6690fd:0628df", "6690fd:0628df")
    val fpVideo2 = WallpaperPresetIdentity.fingerprint(depthAfter, "6690fd:0628df", "6690fd:0628df")
    assertEquals(fpVideo1.key, fpVideo2.key)
    assertEquals(fpVideo1.mediaKey, fpVideo2.mediaKey)
  }

  @Test fun v2IdentityDistinguishesAuthoredStyleAndCropChanges() {
    val base = JSONObject("""
      {"homeInfo":{"followStatus":0,"wallpaperInfo":{"enableBlur":false,"enableBlurHome":false,"isDepthVideo":false,"positionInfo":{"bottom":1799.0,"left":0.0,"orientation":1,"right":826.0,"top":1.0,"useSquareArea":false},"resourceType":"image","videoType":0}},"lockscreenInfo":{"clockInfo":{"clockEffect":5,"clockWeight":420,"fontStyle":21,"glassTransparency":0.15,"hollowStyle":0,"isAutoPrimaryColor":false,"isAutoSecondaryColor":true,"primaryColor":-16777216,"style":1,"templateId":"all_in_one"},"signatureInfo":{"alignment":104,"content":"Urban\nStories","templateFontType":1,"templateId":"magazine_b"},"wallpaperInfo":{"enableBlur":false,"enableBlurHome":false,"isDepthVideo":false,"positionInfo":{"bottom":1799.0,"left":0.0,"orientation":1,"right":826.0,"top":1.0,"useSquareArea":false},"resourceType":"image","supportSubject":true,"videoType":0}}}
    """.trimIndent())
    val baseFp = WallpaperPresetIdentity.fingerprint(base, "lockA", "homeA")

    val diffMedia = WallpaperPresetIdentity.fingerprint(base, "lockB", "homeA")
    assertNotEquals(baseFp.key, diffMedia.key)
    assertNotEquals(baseFp.mediaKey, diffMedia.mediaKey)

    val diffEffect = JSONObject(base.toString()).apply {
      getJSONObject("lockscreenInfo").getJSONObject("clockInfo").put("clockEffect", 0)
    }
    assertNotEquals(baseFp.key, WallpaperPresetIdentity.fingerprint(diffEffect, "lockA", "homeA").key)

    val diffManualColor = JSONObject(base.toString()).apply {
      getJSONObject("lockscreenInfo").getJSONObject("clockInfo").put("primaryColor", -1)
    }
    assertNotEquals(baseFp.key, WallpaperPresetIdentity.fingerprint(diffManualColor, "lockA", "homeA").key)

    val diffSignature = JSONObject(base.toString()).apply {
      getJSONObject("lockscreenInfo").getJSONObject("signatureInfo").put("content", "Night")
    }
    assertNotEquals(baseFp.key, WallpaperPresetIdentity.fingerprint(diffSignature, "lockA", "homeA").key)

    val diffCrop = JSONObject(base.toString()).apply {
      getJSONObject("lockscreenInfo").getJSONObject("wallpaperInfo").getJSONObject("positionInfo").put("top", 240.0)
    }
    assertNotEquals(baseFp.key, WallpaperPresetIdentity.fingerprint(diffCrop, "lockA", "homeA").key)
  }

  @Test fun threeTierPresetResolutionAndPreferencesWorkAcrossMigrations() {
    val entryA = TestPresetEntry("v2:aaa", "m2:shared", "v1_aaa")
    val entryA2 = TestPresetEntry("v2:aaa_alt_clock", "m2:shared", null)
    val entryB = TestPresetEntry("v2:bbb", "m2:unique_b", "v1_bbb")

    // Tier 1: EXACT overrides UNIQUE_MEDIA even when media is shared.
    val exact = resolveWallpaperPreset(
      target = WallpaperPresetBinding("v2:aaa", "m2:shared"),
      current = entryB,
      history = listOf(entryA2, entryA),
      key = { it.key },
      mediaKey = { it.mediaKey },
      legacyKey = { it.legacyKey },
    ) as WallpaperPresetResolution.Apply
    assertEquals(entryA, exact.entry)
    assertEquals(WallpaperPresetMatchTier.EXACT, exact.tier)

    // Tier 2: LEGACY_V1 upgrades 1.21.0 preferences cleanly.
    val legacy = resolveWallpaperPreset(
      target = WallpaperPresetBinding("v1_aaa", null),
      current = entryB,
      history = listOf(entryA2, entryA),
      key = { it.key },
      mediaKey = { it.mediaKey },
      legacyKey = { it.legacyKey },
    ) as WallpaperPresetResolution.Apply
    assertEquals(entryA, legacy.entry)
    assertEquals(WallpaperPresetMatchTier.LEGACY_V1, legacy.tier)

    // Tier 3: UNIQUE_MEDIA recovers when style key drifted and only one candidate has that media.
    val uniqueMedia = resolveWallpaperPreset(
      target = WallpaperPresetBinding("v2:old_key", "m2:unique_b"),
      current = entryA,
      history = listOf(entryB),
      key = { it.key },
      mediaKey = { it.mediaKey },
      legacyKey = { it.legacyKey },
    ) as WallpaperPresetResolution.Apply
    assertEquals(entryB, uniqueMedia.entry)
    assertEquals(WallpaperPresetMatchTier.UNIQUE_MEDIA, uniqueMedia.tier)

    // Tier 3 refuses guessing when multiple candidates share the same underlying media.
    val ambiguous = resolveWallpaperPreset(
      target = WallpaperPresetBinding("v2:old_shared", "m2:shared"),
      current = entryB,
      history = listOf(entryA, entryA2),
      key = { it.key },
      mediaKey = { it.mediaKey },
      legacyKey = { it.legacyKey },
    )
    assertEquals(WallpaperPresetResolution.Ambiguous, ambiguous)

    // Preferences read supports both legacy 1.21.0 and v2 companion keys.
    val prefs = WallpaperPresetPreferences.read(
      fakePreferences(
        mapOf(
          "light" to "v1_aaa",
          "dark" to "v2:bbb",
          "dark_media" to "m2:unique_b",
        ),
      ),
    )
    assertEquals(WallpaperPresetBinding("v1_aaa", null), prefs.light)
    assertEquals(WallpaperPresetBinding("v2:bbb", "m2:unique_b"), prefs.dark)

    // Non-String corruption on one key fails safe to null instead of throwing.
    val corrupted = WallpaperPresetPreferences.read(
      fakePreferences(mapOf("light" to 123, "dark" to "v2:bbb", "dark_media" to 456)),
    )
    assertNull(corrupted.light)
    assertEquals(WallpaperPresetBinding("v2:bbb", null), corrupted.dark)
  }

  private data class TestPresetEntry(
    val key: String,
    val mediaKey: String,
    val legacyKey: String?,
  )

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
