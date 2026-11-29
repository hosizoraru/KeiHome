package os.kei.hyper.home.iconpack.monet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MonetProvenanceCodecTest {
  @Test
  fun provenanceRoundTripsSortedDistinctValidNamesAndRejectsInvalidHeaders() {
    val input = MonetProvenanceCodec.MonetProvenance(
      uncovered = setOf("com.z.app", "com.a.app", "../bad"),
      synthesized = setOf("com.b.app", "com.b.app"),
      inset = setOf("com.c.app"),
    )
    val encoded = MonetProvenanceCodec.encodeProvenance(input)
    val decoded = MonetProvenanceCodec.decodeProvenance(encoded)
    assertEquals(
      MonetProvenanceCodec.MonetProvenance(
        uncovered = setOf("com.a.app", "com.z.app"),
        synthesized = setOf("com.b.app"),
        inset = setOf("com.c.app"),
      ),
      decoded,
    )
    assertNull(MonetProvenanceCodec.decodeProvenance(ByteArray(0)))
    assertNull(MonetProvenanceCodec.decodeProvenance("WrongHeader\nuncovered\tcom.a.app\n".toByteArray()))
  }

  @Test
  fun legacyUncoveredNamesRoundTripAndFilterInvalidEntries() {
    val encoded = MonetProvenanceCodec.encodeUncoveredNames(setOf("com.b.app", "com.a.app", "bad/name"))
    assertEquals("com.a.app\ncom.b.app\n", encoded.toString(Charsets.UTF_8))
    assertEquals(setOf("com.a.app", "com.b.app"), MonetProvenanceCodec.decodeUncoveredNames(encoded))
    assertEquals(emptySet<String>(), MonetProvenanceCodec.decodeUncoveredNames(ByteArray(0)))
  }
}
