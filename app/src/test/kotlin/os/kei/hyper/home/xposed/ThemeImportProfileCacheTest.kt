package os.kei.hyper.home.xposed

import java.io.File
import java.security.MessageDigest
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
  private class Fixture { fun role() = Unit }
  private val method = Fixture::class.java.getDeclaredMethod("role")
  private val proof = listOf("rights", "downloadRights", "apply", "detailReady", "validate", "parent",
    "inner", "registry", "iconContext", "controllerManager", "lookup", "appContext", "removeObserver")
    .associateWith { DexSignUtil.getDescriptor(method) }
  private var inspections = 0

  private fun load(validate: (ThemeImportProfile) -> Unit = {}) = ThemeImportProfile.resolveInstalled(
    loader, apk, cache, inspectRoles = { _, _ ->
      inspections++
      proof
    }, validateContract = validate,
  )

  private fun assertWarm(validate: (ThemeImportProfile) -> Unit = {}) {
    val profile = ThemeImportProfile.resolveInstalled(loader, apk, cache,
      stamp = { error("Unexpected ZIP scan") }, inspectRoles = { _, _ -> error("Unexpected inspection") },
      validateContract = validate)
    proof.keys.forEach { assertEquals(method, profile[it]) }
  }

  @Test fun validatedFastIdentitySkipsZipAndInspection() {
    load()
    assertWarm()
    assertEquals(1, inspections)
  }

  @Test fun staleV3IndexAndProfileTriggerV4Inspection() {
    val stamp = "fixture-stamp"
    val identity = "theme-import-roles-v3:${apk.canonicalPath}:$stamp"
    val key = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
      .joinToString("") { "%02x".format(it) }
    File(cache, "$key.json").writeText(JSONObject().put("identity", identity)
      .put("roles", JSONObject(proof)).toString())
    index.writeText(JSONObject().put("canonicalPath", apk.canonicalPath).put("apkLength", apk.length())
      .put("apkLastModified", apk.lastModified()).put("cacheKey", key).put("identity", identity).toString())

    val profile = ThemeImportProfile.resolveInstalled(loader, apk, cache, stamp = { stamp }, inspectRoles = { _, _ ->
      inspections++
      proof
    }, validateContract = {})
    assertEquals(1, inspections)
    assertEquals(method, profile["removeObserver"])
    assertEquals("theme-import-roles-v4:${apk.canonicalPath}:$stamp", JSONObject(index.readText()).getString("identity"))
    assertWarm()
  }

  @Test fun bootClassDescriptorIsRejectedAndRebuilt() {
    load()
    val target = File(cache, JSONObject(index.readText()).getString("cacheKey") + ".json")
    val data = JSONObject(target.readText())
    data.getJSONObject("roles").put("lookup", "Ljava/lang/String;->isEmpty()Z")
    target.writeText(data.toString())
    load()
    assertEquals(2, inspections)
    assertWarm()
  }

  @Test fun incompatibleContractInCacheTriggersRediscovery() {
    class AltFixture { fun wrong() = Unit }
    val wrongDesc = DexSignUtil.getDescriptor(AltFixture::class.java.getDeclaredMethod("wrong"))
    val requireExpected: (ThemeImportProfile) -> Unit = { profile ->
      require(profile["lookup"] == method) { "Incompatible lookup signature" }
    }
    load(validate = requireExpected)
    val target = File(cache, JSONObject(index.readText()).getString("cacheKey") + ".json")
    val data = JSONObject(target.readText())
    data.getJSONObject("roles").put("lookup", wrongDesc)
    target.writeText(data.toString())
    load(validate = requireExpected)
    assertEquals(2, inspections)
    assertWarm(validate = requireExpected)
  }

  private fun assertMetadataMiss() {
    var scans = 0
    ThemeImportProfile.resolveInstalled(loader, apk, cache, stamp = {
      scans++
      "updated-stamp-$inspections"
    }, inspectRoles = { _, _ -> inspections++; proof }, validateContract = {})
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

  @Test fun globalAndCnKeepSeparateWarmProofsEvenAtTheSamePath() {
    load()
    val cn = index.readText()
    assertTrue(JSONObject(cn).getString("identity").startsWith("theme-import-roles-v4:"))
    val global = ThemeImportProfile.globalRoles.associateWith { DexSignUtil.getDescriptor(method) }
    repeat(2) {
      val profile = ThemeImportProfile.resolveInstalled(loader, apk, cache, ThemeImportFamily.GLOBAL,
        inspectRoles = { _, _ -> inspections++; global }, validateContract = {})
      assertEquals(ThemeImportFamily.GLOBAL, profile.family)
    }
    val identity = JSONObject(File(cache, "fast-identity-global-v1.json").readText()).getString("identity")
    assertTrue(identity.startsWith("theme-import-roles-global-v1:"))
    assertEquals(cn, index.readText())
    assertWarm()
    assertEquals(2, inspections)
  }
}
