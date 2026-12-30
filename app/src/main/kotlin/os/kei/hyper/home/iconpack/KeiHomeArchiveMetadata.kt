package os.kei.hyper.home.iconpack

import os.kei.hyper.home.iconpack.monet.PublishedGenericMonet

/**
 * Single source of truth for KeiHome's top-level archive metadata manifests (`keihome-*.txt`).
 *
 * Shared by [os.kei.hyper.home.xposed.LocalNativeIconValidator],
 * [os.kei.hyper.home.xposed.ConvertedIconArchive], and [os.kei.hyper.home.status.IconPackHandoffs]
 * so new provenance/metadata manifests can never silently drift out of validator allowlists
 * or get mirrored into `nightmode/`.
 */
internal object KeiHomeArchiveMetadata {
  data class Entry(
    val path: String,
    val maxBytes: Int,
    val decode: (ByteArray) -> Any?,
  ) {
    fun validate(bytes: ByteArray) {
      val _decoded = decode(bytes)
      check(_decoded != null || bytes.isNotEmpty())
    }
  }

  private val entries: Map<String, Entry> = listOf(
    Entry(PerfectNightManifest.PATH, PerfectNightManifest.MAX_BYTES, PerfectNightManifest::decode),
    Entry(IconBuildInventory.SOURCE_PATH, 4096) { IconBuildInventory.decodeSource(it) },
    Entry(IconGenerationManifest.PATH, IconGenerationManifest.MAX_BYTES) { IconGenerationManifest.decode(it) },
    Entry(IconThemeMetadata.PATH, 4096) { requireNotNull(IconThemeMetadata.decode(it)) { "Invalid theme metadata" } },
    Entry(SystemIconFallbackManifest.PATH, SystemIconFallbackManifest.MAX_BYTES) {
      SystemIconFallbackManifest.decode(it)
    },
    Entry(PublishedGenericMonet.PROVENANCE_MANIFEST_PATH, PublishedGenericMonet.MAX_UNCOVERED_MANIFEST_BYTES) {
      requireNotNull(PublishedGenericMonet.decodeProvenance(it)) { "Invalid Monet provenance manifest" }
    },
    Entry(PublishedGenericMonet.UNCOVERED_MANIFEST_PATH, PublishedGenericMonet.MAX_UNCOVERED_MANIFEST_BYTES) {
      PublishedGenericMonet.decodeUncoveredNames(it)
    },
    Entry(MappingProvenance.PATH, MappingProvenance.MAX_BYTES) {
      requireNotNull(MappingProvenance.decode(it)) { "Invalid mapping provenance manifest" }
    },
  ).associateBy { it.path }

  fun descriptor(path: String): Entry? = entries[path]

  fun isMetadataPath(path: String): Boolean = path in entries || path == IconBuildInventory.NAMES_PATH
}
