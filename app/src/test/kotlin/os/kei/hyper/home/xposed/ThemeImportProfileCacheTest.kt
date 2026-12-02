package os.kei.hyper.home.xposed

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.luckypray.dexkit.util.DexSignUtil

class ThemeImportProfileCacheTest {
  @get:Rule val tmp = TemporaryFolder()
  private val apk by lazy { tmp.newFile("base.apk").also { file ->
    ZipOutputStream(file.outputStream()).use { zip ->
      zip.putNextEntry(ZipEntry("classes.dex"))
      zip.write(1)
    }
  } }
  private val cache by lazy { tmp.newFolder("cache") }
  private val index get() = File(cache, "fast-identity-v1.json")
  private val loader = javaClass.classLoader!!
  private val method = String::class.java.getDeclaredMethod("isEmpty")
  private val proof = listOf("rights", "downloadRights", "apply", "detailReady", "validate", "parent",
    "inner", "registry", "iconContext", "controllerManager", "lookup", "appContext")
    .associateWith { DexSignUtil.getDescriptor(method) }
  private var inspections = 0

  private fun load() = ThemeImportProfile.resolveInstalled(loader, apk, cache, inspectRoles = { _, _ ->
    inspections++
    proof
  })

  private fun assertWarm() {
    val profile = ThemeImportProfile.resolveInstalled(loader, apk, cache,
      stamp = { error("Unexpected ZIP scan") }, inspectRoles = { _, _ -> error("Unexpected inspection") })
    proof.keys.forEach { assertEquals(method, profile[it]) }
  }

  @Test fun validatedFastIdentitySkipsZipAndInspection() {
    load()
    assertWarm()
    assertEquals(1, inspections)
  }

  private fun assertMetadataMiss() {
    var scans = 0
    ThemeImportProfile.resolveInstalled(loader, apk, cache, stamp = {
      scans++
      "updated-stamp-$inspections"
    }, inspectRoles = { _, _ -> inspections++; proof })
    assertEquals(1, scans)
    assertWarm()
  }

  @Test fun sizeAndModificationTimeIndependentlyInvalidateIndex() {
    load()
    val oldTime = apk.lastModified()
    apk.appendBytes(byteArrayOf(0))
    assertTrue(apk.setLastModified(oldTime))
    assertMetadataMiss()
    assertTrue(apk.setLastModified(oldTime + 4000))
    assertMetadataMiss()
    assertEquals(3, inspections)
  }

  @Test fun corruptIndexRecoversFromZipAndExistingProfile() {
    load()
    index.writeText("{")
    load()
    assertWarm()
    assertEquals(1, inspections)
  }

  @Test fun corruptIncompleteAndUnreflectableProfilesAreRebuilt() {
    load()
    val target = File(cache, JSONObject(index.readText()).getString("cacheKey") + ".json")
    target.writeText("{")
    load()
    for (invalid in listOf(null, "Ljava/lang/String;->isEmpty()I", "Ljava/lang/Object;->getClass()Ljava/lang/Class;")) {
      val data = JSONObject(target.readText())
      val roles = data.getJSONObject("roles")
      if (invalid == null) roles.remove("lookup") else roles.put("lookup", invalid)
      target.writeText(data.toString())
      load()
      assertWarm()
    }
    assertEquals(5, inspections)
  }
}
