package os.kei.hyper.home.iconpack

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.Deflater
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BuiltinIconPackStoreTest {
  @get:Rule val temporary = TemporaryFolder()

  private fun sha256(bytes: ByteArray): String =
    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

  private fun rawDeflate(bytes: ByteArray): ByteArray {
    val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
    return try {
      deflater.setInput(bytes)
      deflater.finish()
      val out = ByteArrayOutputStream()
      val buf = ByteArray(256)
      while (!deflater.finished()) {
        val count = deflater.deflate(buf)
        if (count > 0) out.write(buf, 0, count)
      }
      out.toByteArray()
    } finally {
      deflater.end()
    }
  }

  private fun buildStore(
    catalogJson: String,
    blob: ByteArray,
  ): BuiltinIconPackStore {
    val blobFile = java.io.File(temporary.newFolder(), "objects.kicons").apply { writeBytes(blob) }
    val catalogBytes = catalogJson.toByteArray(Charsets.UTF_8)
    val source = object : KiconsObjectSource {
      override fun exists(): Boolean = true
      override fun catalogBytes(maxBytes: Long, check: () -> Unit): ByteArray {
        check()
        if (catalogBytes.size.toLong() > maxBytes) throw IconPackException("Catalog too large")
        return catalogBytes
      }

      override fun blobLength(): Long = blobFile.length()

      override fun openSession(): KiconsReadSession = object : KiconsReadSession {
        private val stream = blobFile.inputStream()
        private val channel = stream.channel

        override fun readRange(offset: Long, length: Int, check: () -> Unit): ByteArray {
          check()
          channel.position(offset)
          val out = ByteArray(length)
          val input = java.nio.ByteBuffer.wrap(out)
          while (input.hasRemaining()) {
            check()
            if (channel.read(input) <= 0) throw IconPackException("Truncated blob")
          }
          return out
        }

        override fun close() = stream.close()
      }
    }
    return BuiltinIconPackStore(source)
  }

  @Test fun readsSchema2StoredAndDeflatedObjectsWithMetadataAndLegacyIds() {
    val storedWebp = "RIFF\u0010\u0000\u0000\u0000WEBPVP8L\u0004\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
    val xmlRaw = "<resources><item component=\"ComponentInfo{com.example/Main}\" drawable=\"app\"/></resources>".toByteArray()
    val xmlDeflated = rawDeflate(xmlRaw)
    val blob = storedWebp + xmlDeflated
    val legacyId = "a".repeat(64)
    val catalogJson = """
      {
        "schema": 2,
        "blobBytes": ${blob.size},
        "blobSha256": "${sha256(blob)}",
        "objects": [
          [0, ${storedWebp.size}, ${storedWebp.size}, 0, "${sha256(storedWebp)}"],
          [${storedWebp.size}, ${xmlDeflated.size}, ${xmlRaw.size}, 8, "${sha256(xmlRaw)}"]
        ],
        "packs": [
          {
            "key": "coloros-classic-art-on",
            "id": "${"b".repeat(64)}",
            "family": "coloros",
            "role": "PRIMARY",
            "styleKey": "classic",
            "revision": "rev-70117",
            "legacyIds": ["$legacyId"],
            "paths": {
              "res/drawable-xxhdpi/app.webp": 0,
              "appfilter.xml": 1
            }
          },
          {
            "key": "coloros-runtime-fallback",
            "id": "${"c".repeat(64)}",
            "family": "coloros",
            "role": "FALLBACK",
            "paths": {
              "appfilter.xml": 1
            }
          },
          {
            "key": "keihome-classic-completion",
            "id": "${"d".repeat(64)}",
            "family": "keihome",
            "role": "COMPLETION_ONLY",
            "styleKey": "classic",
            "paths": {
              "appfilter.xml": 1
            }
          }
        ]
      }
    """.trimIndent()

    val store = buildStore(catalogJson, blob)
    val summaries = store.listSummaries()
    assertEquals(3, summaries.size)
    assertEquals(BuiltinPackRole.PRIMARY, summaries[0].role)
    assertEquals(setOf(legacyId), summaries[0].legacyIds)
    assertEquals(BuiltinPackRole.FALLBACK, summaries[1].role)
    assertEquals(BuiltinPackRole.COMPLETION_ONLY, summaries[2].role)

    val primary = store.list().single { it.key == "coloros-classic-art-on" }
    primary.openReadSession().use { session ->
      assertArrayEquals(storedWebp, primary.read("res/drawable-xxhdpi/app.webp", 1024, session) {})
      assertArrayEquals(xmlRaw, primary.read("appfilter.xml", 1024, session) {})
    }
    assertThrows(IconPackException::class.java) { primary.read("../outside", 1024) }
    assertThrows(IconPackException::class.java) { primary.read("appfilter.xml", 4) }

    store.invalidate()
    assertEquals(3, store.list().size)
  }

  @Test fun detectsCorruptedObjectDigestAndUnsupportedSchema() {
    val payload = "corrupt".toByteArray()
    val badDigestCatalog = """
      {
        "schema": 2,
        "blobBytes": ${payload.size},
        "blobSha256": "${sha256(payload)}",
        "objects": [[0, ${payload.size}, ${payload.size}, 0, "${"f".repeat(64)}"]],
        "packs": [{"key": "broken", "id": "${"1".repeat(64)}", "paths": {"res/drawable/a.webp": 0}}]
      }
    """.trimIndent()
    val pack = buildStore(badDigestCatalog, payload).list().single()
    assertThrows(IconPackException::class.java) { pack.read("res/drawable/a.webp", 1024) }

    val badSchemaStore = buildStore("""{"schema":1,"objects":{},"packs":[]}""", byteArrayOf())
    assertThrows(IllegalArgumentException::class.java) { badSchemaStore.list() }
  }
}
