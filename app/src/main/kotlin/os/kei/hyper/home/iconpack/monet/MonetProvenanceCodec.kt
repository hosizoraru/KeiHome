package os.kei.hyper.home.iconpack.monet

import os.kei.hyper.home.iconpack.validNativeIconName

/**
 * Pure-JVM codec for Monet synthesis provenance and legacy uncovered-name manifests stored inside
 * generated icon archives.
 */
internal object MonetProvenanceCodec {
  const val UNCOVERED_MANIFEST_PATH = "keihome-uncovered-monet.txt"
  const val PROVENANCE_MANIFEST_PATH = "keihome-monet-provenance.txt"
  const val MAX_MANIFEST_BYTES = 8 * 1024 * 1024
  private const val HEADER = "KeiHomeMonetProvenance1"

  data class MonetProvenance(
    val uncovered: Set<String> = emptySet(),
    val synthesized: Set<String> = emptySet(),
    val inset: Set<String> = emptySet(),
  )

  class ProvenanceRecorder(
    val uncovered: MutableSet<String> = linkedSetOf(),
    val synthesized: MutableSet<String> = linkedSetOf(),
    val inset: MutableSet<String> = linkedSetOf(),
  ) {
    fun snapshot(): MonetProvenance = MonetProvenance(uncovered.toSet(), synthesized.toSet(), inset.toSet())
  }

  fun encodeProvenance(provenance: MonetProvenance): ByteArray = buildList {
    add(HEADER)
    provenance.uncovered.asSequence().filter(::validNativeIconName).sorted().distinct()
      .forEach { add("uncovered\t$it") }
    provenance.synthesized.asSequence().filter(::validNativeIconName).sorted().distinct()
      .forEach { add("synthesized\t$it") }
    provenance.inset.asSequence().filter(::validNativeIconName).sorted().distinct()
      .forEach { add("inset\t$it") }
  }.joinToString("\n", postfix = "\n").toByteArray(Charsets.UTF_8)

  fun decodeProvenance(bytes: ByteArray): MonetProvenance? {
    if (bytes.isEmpty() || bytes.size > MAX_MANIFEST_BYTES) return null
    val lines = bytes.toString(Charsets.UTF_8).lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    if (lines.firstOrNull() != HEADER) return null
    val uncovered = linkedSetOf<String>()
    val synthesized = linkedSetOf<String>()
    val inset = linkedSetOf<String>()
    for (line in lines.drop(1)) {
      val parts = line.split('\t')
      if (parts.size != 2 || !validNativeIconName(parts[1])) continue
      when (parts[0]) {
        "uncovered" -> uncovered += parts[1]
        "synthesized" -> synthesized += parts[1]
        "inset" -> inset += parts[1]
      }
    }
    return MonetProvenance(uncovered, synthesized, inset)
  }

  fun encodeUncoveredNames(names: Set<String>): ByteArray {
    val valid = names.asSequence().filter(::validNativeIconName).sorted().distinct().toList()
    return valid.joinToString("\n", postfix = if (valid.isEmpty()) "" else "\n")
      .toByteArray(Charsets.UTF_8)
  }

  fun decodeUncoveredNames(bytes: ByteArray): Set<String> {
    if (bytes.isEmpty() || bytes.size > MAX_MANIFEST_BYTES) return emptySet()
    return bytes.toString(Charsets.UTF_8).lineSequence()
      .map { it.trim() }
      .filter { it.isNotEmpty() && validNativeIconName(it) }
      .toSet()
  }
}
