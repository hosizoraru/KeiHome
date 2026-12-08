package os.kei.buildlogic

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.gradle.testfixtures.ProjectBuilder
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.buildlogic.assets.PrepareBuiltinIconStore
import os.kei.buildlogic.assets.VerifyBuiltinIconStore

class BuiltinIconStoreTasksTest {
  private fun withTempDir(block: (Path) -> Unit) {
    val root = Files.createTempDirectory("builtin-store-task-test")
    try {
      block(root)
    } finally {
      Files.walk(root).sorted(Comparator.reverseOrder()).use { paths ->
        paths.forEach(Files::deleteIfExists)
      }
    }
  }

  private fun writeZip(path: Path, entries: List<Pair<String, Pair<Int, ByteArray>>>) {
    Files.createDirectories(path.parent)
    ZipOutputStream(Files.newOutputStream(path)).use { zip ->
      for ((name, spec) in entries) {
        val (method, payload) = spec
        val entry = ZipEntry(name).apply {
          this.method = method
          if (method == ZipEntry.STORED) {
            size = payload.size.toLong()
            compressedSize = payload.size.toLong()
            crc = CRC32().apply { update(payload) }.value
          }
        }
        zip.putNextEntry(entry)
        zip.write(payload)
        zip.closeEntry()
      }
    }
  }

  @Test fun prepareSkipsWithoutOptionalPacksAndFailsWhenRequired() = withTempDir { root ->
    val project = ProjectBuilder.builder().withProjectDir(root.toFile()).build()
    val outputDir = root.resolve("out").toFile()
    val dummyScript = root.resolve("pack.py").apply { Files.writeString(this, "#!/usr/bin/env python3\n") }

    val optional = project.tasks.register("prepOptional", PrepareBuiltinIconStore::class.java) { task ->
      task.requirePacks.set(false)
      task.generator.set(dummyScript.toFile())
      task.outputDirectory.set(outputDir)
    }.get()
    optional.prepare()
    assertTrue(Files.notExists(outputDir.toPath().resolve("builtin-icon-store")))

    val required = project.tasks.register("prepRequired", PrepareBuiltinIconStore::class.java) { task ->
      task.requirePacks.set(true)
      task.generator.set(dummyScript.toFile())
      task.outputDirectory.set(outputDir)
    }.get()
    val error = assertThrows(IllegalStateException::class.java) { required.prepare() }
    assertTrue(error.message.orEmpty().contains("keihome.generatedAssetsDir"))
  }

  @Test fun verifyAcceptsCleanApksAndRejectsMissingOrCompressedStores() = withTempDir { root ->
    val project = ProjectBuilder.builder().withProjectDir(root.toFile()).build()
    val apkDir = root.resolve("apks")
    val assetsDir = root.resolve("assets")
    Files.createDirectories(apkDir)
    Files.createDirectories(assetsDir)

    val apkFile = apkDir.resolve("app-test.apk")
    writeZip(apkFile, listOf("AndroidManifest.xml" to (ZipEntry.DEFLATED to byteArrayOf(1, 2, 3))))

    val verify = project.tasks.register("verifyStore", VerifyBuiltinIconStore::class.java) { task ->
      task.apkDirectory.set(apkDir.toFile())
      task.generatedAssets.set(assetsDir.toFile())
    }.get()
    // Clean checkout: neither APK nor generated assets contain builtin-icon-store.
    verify.verify()

    val storeBytes = byteArrayOf(10, 20, 30, 40)
    val catalogBytes = """{"schema":2,"blobBytes":${storeBytes.size}}""".toByteArray()
    val generatedStore = assetsDir.resolve("builtin-icon-store")
    Files.createDirectories(generatedStore)
    Files.write(generatedStore.resolve("objects.kicons"), storeBytes)
    Files.write(generatedStore.resolve("catalog.json"), catalogBytes)

    // Generated store present, APK omits it -> fail.
    assertThrows(IllegalStateException::class.java) { verify.verify() }

    // Stored uncompressed at matching size + schema 2 catalog present -> pass.
    writeZip(
      apkFile,
      listOf(
        "assets/builtin-icon-store/catalog.json" to (ZipEntry.DEFLATED to catalogBytes),
        "assets/builtin-icon-store/objects.kicons" to (ZipEntry.STORED to storeBytes),
      ),
    )
    verify.verify()

    // Schema 1 catalog or mismatched blobBytes -> fail.
    writeZip(
      apkFile,
      listOf(
        "assets/builtin-icon-store/catalog.json" to (ZipEntry.DEFLATED to """{"schema":1,"blobBytes":4}""".toByteArray()),
        "assets/builtin-icon-store/objects.kicons" to (ZipEntry.STORED to storeBytes),
      ),
    )
    assertThrows(IllegalStateException::class.java) { verify.verify() }

    writeZip(
      apkFile,
      listOf(
        "assets/builtin-icon-store/catalog.json" to (ZipEntry.DEFLATED to """{"schema":2,"blobBytes":999}""".toByteArray()),
        "assets/builtin-icon-store/objects.kicons" to (ZipEntry.STORED to storeBytes),
      ),
    )
    assertThrows(IllegalStateException::class.java) { verify.verify() }

    // Deflated objects.kicons -> fail.
    writeZip(
      apkFile,
      listOf(
        "assets/builtin-icon-store/catalog.json" to (ZipEntry.DEFLATED to catalogBytes),
        "assets/builtin-icon-store/objects.kicons" to (ZipEntry.DEFLATED to storeBytes),
      ),
    )
    assertThrows(IllegalStateException::class.java) { verify.verify() }
  }
}
