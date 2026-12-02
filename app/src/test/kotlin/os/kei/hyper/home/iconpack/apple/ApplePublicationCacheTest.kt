package os.kei.hyper.home.iconpack.apple

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ApplePublicationCacheTest {
  @get:Rule val temporary = TemporaryFolder()

  @Test fun parsesOncePerStampAndInvalidatesOnPublicationOrDeletion() {
    val file = temporary.newFile("current.json")
    var parses = 0
    val cache = ApplePublicationCache(file) { parses++; JSONObject(it.readText()) }
    fun write(id: Int, modified: Long) {
      file.writeText("""{"id":$id}""")
      assertTrue(file.setLastModified(modified))
    }
    write(1, 10_000)
    assertEquals(1, cache.read()?.getInt("id"))
    assertSame(cache.read(), cache.read())
    assertEquals(1, parses)
    write(2, 20_000)
    assertEquals(2, cache.read()?.getInt("id"))
    write(33, 20_000)
    assertEquals(33, cache.read()?.getInt("id"))
    write(44, 20_000)
    cache.invalidate()
    assertEquals(44, cache.read()?.getInt("id"))
    assertTrue(file.delete())
    assertNull(cache.read())
    write(55, 20_000)
    assertEquals(55, cache.read()?.getInt("id"))
    assertEquals(5, parses)
  }
}
