package os.kei.hyper.home.status

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import os.kei.hyper.home.iconpack.*

class AdaptivePublicationTest {
  @get:Rule val temp = TemporaryFolder()
  private val pkg = "os.test.app"
  private val names = setOf(pkg, "$pkg.MainActivity")
  private val first = CustomIconSelection(pkg, "App", AdaptiveEdit.SOURCE, "Edit", "CIRCLE:79",
    "token", "a".repeat(64), 50)
  private val second = first.copy(sourceEntry = "SYSTEM:90", digest = "b".repeat(64))

  private fun publication(key: String, item: CustomIconSelection, icons: Map<String, ByteArray>) =
    AdaptivePublication(temp.root, key, listOf(AdaptivePublication.Edit(item, icons)), IconPackLimits())

  private fun archive(contents: Map<String, ByteArray>): File = temp.newFile().also { file ->
    ZipOutputStream(file.outputStream()).use { zip ->
      for ((path, data) in contents) {
        zip.putNextEntry(ZipEntry(path))
        zip.write(data)
        zip.closeEntry()
      }
    }
  }

  private fun assertContents(file: File, expected: Map<String, ByteArray>) {
    ZipFile(file).use { zip ->
      assertEquals(expected.size, zip.size())
      assertEquals(expected.keys, zip.entries().asSequence().map { it.name }.toSet())
      for ((path, bytes) in expected) {
        assertArrayEquals(path, bytes, zip.getInputStream(zip.getEntry(path)).use { it.readBytes() })
      }
    }
  }

  @Test fun boundsAndUnknownSelections() {
    assertEquals(AdaptiveEdit(AdaptiveShape.CIRCLE, 79), AdaptiveEdit.from(first))
    assertNull(AdaptiveEdit.from(first.copy(sourceId = "other")))
    for (bad in listOf("CIRCLE:64", "HYPER:121", "UNKNOWN:80", "CIRCLE:90:80")) {
      assertNull(AdaptiveEdit.from(first.copy(sourceEntry = bad)))
    }
    assertNotEquals(AdaptivePublication.fingerprint("abc", "d"), AdaptivePublication.fingerprint("ab", "cd"))
  }

  @Test fun onlyUnrelatedProvenanceCanSurviveAnEdit() {
    val other = MappingProvenance.Snapshot(shieldedOriginal = setOf("another.app"),
      shieldedAuthored = setOf("other.app#foreign.Class"), extraApplied = setOf("extra.app"))
    fun safe(proof: MappingProvenance.Snapshot) = AdaptivePublication.independentOwners(pkg, names, proof)
    assertTrue(safe(other))
    for (owner in names + setOf("$pkg#foreign.Class", "other.app#$pkg.MainActivity")) {
      assertFalse(safe(other.copy(shieldedOriginal = setOf(owner))))
      assertFalse(safe(other.copy(shieldedAuthored = setOf(owner))))
      assertFalse(safe(other.copy(extraApplied = setOf(owner))))
    }
  }

  @Test fun compareWithFullArchiveOnTwoSavedEdits() {
    val source = System.getenv("KEIHOME_LOCAL_ICON_ARCHIVE")?.let(::File)
    val from = System.getenv("KEIHOME_EDIT_ARCHIVE")?.let(::File)
    val to = System.getenv("KEIHOME_EDIT_SECOND")?.let(::File)
    org.junit.Assume.assumeTrue(source != null && from != null && to != null)
    val before = CustomIconResources.retarget(CustomIconStore.readResources(requireNotNull(from)), names)
    val after = CustomIconResources.retarget(CustomIconStore.readResources(requireNotNull(to)), names)
    assertNotEquals(sha256(from), sha256(to))
    val limits = IconPackLimits()
    val previous = first.copy(digest = sha256(from))
    val next = second.copy(digest = sha256(to), sourceEntry = "CIRCLE:108")
    fun full(item: CustomIconSelection, files: Map<String, ByteArray>): File {
      val output = temp.newFile()
      val manifest = IconGenerationManifest(
        customIconIdentity = CustomIconSnapshot(listOf(item), emptyMap()).identity,
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
      )
      val mapping = MappingProvenance.Snapshot(customApplied = names, shapedNames = names,
        customDigests = mapOf(pkg to item.digest))
      RawIconArchive.write(requireNotNull(source), output,
        replacements = files + mapOf(IconGenerationManifest.PATH to manifest.encode(),
          MappingProvenance.PATH to MappingProvenance.encode(mapping)), maxOutputBytes = limits.maxInputBytes)
      return output
    }
    val base = full(previous, before)
    val expected = full(next, after)
    val output = temp.newFile()
    publication("fixture", previous, before).remember(base, sha256(base)) {}
    assertTrue(publication("fixture", next, after).patch(output) {})
    ZipFile(output).use { actual ->
      ZipFile(expected).use { reference ->
        assertEquals(reference.size(), actual.size())
        for (entry in reference.entries()) {
          val a = reference.getInputStream(entry).use { it.readBytes() }
          val b = actual.getInputStream(actual.getEntry(entry.name)).use { it.readBytes() }
          assertArrayEquals(entry.name, a, b)
        }
      }
    }
  }

  @Test fun exactPackageAndActivityPatchPreservesUnrelatedBytes() {
    val local = mapOf("res/drawable-xxhdpi/custom.icon.png" to byteArrayOf(5, 4, 3))
    val resources = CustomIconResources.retarget(local, names)
    val original = resources.mapValues { it.value + 1.toByte() }
    fun contents(item: CustomIconSelection, icons: Map<String, ByteArray>) = icons + mapOf(
      "res/drawable-xxhdpi/other.app.png" to byteArrayOf(1, 3, 7),
      IconGenerationManifest.PATH to IconGenerationManifest(
        customIconIdentity = CustomIconSnapshot(listOf(item), emptyMap()).identity,
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
      ).encode(),
      MappingProvenance.PATH to MappingProvenance.encode(MappingProvenance.Snapshot(
        shieldedOriginal = setOf("other.app"), extraApplied = setOf("extra.app"),
        customApplied = names, shapedNames = names, customDigests = mapOf(pkg to item.digest))),
    )
    val file = archive(contents(first, original))
    val seed = publication("base", first, original)
    seed.remember(file, sha256(file)) {}
    fun patch(key: String, payload: Map<String, ByteArray>, out: File = temp.newFile()) =
      publication(key, second, payload).patch(out) {}
    assertFalse(patch("new-targets", resources))
    assertFalse(patch("base", resources - resources.keys.first()))
    val out = temp.newFile()
    assertTrue(patch("base", resources, out))
    assertContents(out, contents(second, resources))
    File(temp.root, "adaptive-base.zip").appendBytes(byteArrayOf(1))
    assertFalse(patch("base", resources))
  }

  @Test fun reuseWithPreservedIconsRequiresTheSameExclusionsAndCleanArchive() {
    val keep = "os.keep.app"
    val alias = "$keep.Disabled"
    fun exclusions(activity: String) = PreservedIconResources(setOf(keep),
      listOf(requireNotNull(IconPackComponent.parse("$keep/$activity"))))
    val preserved = exclusions(alias)
    fun plan(item: CustomIconSelection, exclusions: PreservedIconResources?) = AdaptivePublication(
      temp.root, "preserve", listOf(AdaptivePublication.Edit(item, names.associate {
        "res/drawable-xxhdpi/$it.png" to item.sourceEntry.toByteArray()
      })), IconPackLimits(), exclusions)
    fun seed(manifestPackages: Set<String> = setOf(keep), extra: String? = null) {
      val file = archive(buildMap {
        for (name in names) put("res/drawable-xxhdpi/$name.png", first.sourceEntry.toByteArray())
        extra?.let { put(it, byteArrayOf(7)) }
        put(IconGenerationManifest.PATH, IconGenerationManifest(
          preservedIconPackages = manifestPackages,
          customIconIdentity = CustomIconSnapshot(listOf(first), emptyMap()).identity,
          schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        ).encode())
        put(MappingProvenance.PATH, MappingProvenance.encode(MappingProvenance.Snapshot(
          customApplied = names, shapedNames = names, customDigests = mapOf(pkg to first.digest))))
      })
      plan(first, preserved).remember(file, sha256(file)) {}
    }
    seed()
    assertTrue(plan(second, preserved).patch(temp.newFile()) {})
    assertFalse(plan(second, null).patch(temp.newFile()) {})
    assertFalse(plan(second, exclusions("$keep.Renamed")).patch(temp.newFile()) {})
    assertFalse(plan(second, exclusions("$pkg.MainActivity")).patch(temp.newFile()) {})
    seed(manifestPackages = emptySet())
    assertFalse(plan(second, preserved).patch(temp.newFile()) {})
    for (residue in listOf("res/drawable-xxhdpi/$keep.png", "nightmode/res/drawable-xxhdpi/$alias/0.png",
        "fancy_icons/$keep#foreign.Main/manifest.xml")) {
      seed(extra = residue)
      assertFalse(residue, plan(first, preserved).patch(temp.newFile()) {})
      assertFalse(residue, plan(second, preserved).patch(temp.newFile()) {})
    }
  }

  @Test fun alternateTwoEditsWithoutRollingBackTheOtherPackage() {
    val other = "os.test.second"
    val otherNames = setOf(other, "$other.Launcher")
    fun edit(pkg: String, aliases: Set<String>, c: Char): AdaptivePublication.Edit {
      val item = first.copy(packageName = pkg, digest = c.toString().repeat(64))
      return AdaptivePublication.Edit(item, aliases.flatMap { name ->
        listOf("", "nightmode/").map { mode ->
          "${mode}res/drawable-xxhdpi/$name.png" to "$mode$name$c".toByteArray()
        }
      }.toMap())
    }
    val a = edit(pkg, names, 'a')
    val b = edit(other, otherNames, 'b')
    val newA = edit(pkg, names, 'c')
    val newB = edit(other, otherNames, 'd')
    fun plan(vararg items: AdaptivePublication.Edit) =
      AdaptivePublication(temp.root, "multi", items.toList(), IconPackLimits())
    fun full(x: AdaptivePublication.Edit, y: AdaptivePublication.Edit): Map<String, ByteArray> {
      val selected = listOf(x.selection, y.selection)
      val proof = MappingProvenance.Snapshot(customApplied = names + otherNames, shapedNames = names + otherNames,
        customDigests = selected.associate { it.packageName to it.digest })
      val manifest = IconGenerationManifest(schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        customIconIdentity = CustomIconSnapshot(selected, emptyMap()).identity)
      return x.replacements + y.replacements + mapOf(
        "res/drawable-xxhdpi/unrelated.app.png" to byteArrayOf(3, 7, 8),
        MappingProvenance.PATH to MappingProvenance.encode(proof),
        IconGenerationManifest.PATH to manifest.encode(),
      )
    }
    fun seed(contents: Map<String, ByteArray>) {
      val file = archive(contents)
      plan(a, b).remember(file, sha256(file)) {}
    }
    fun advance(x: AdaptivePublication.Edit, y: AdaptivePublication.Edit) {
      val output = temp.newFile()
      val next = plan(y, x)
      assertTrue(next.patch(output) {})
      assertContents(output, full(x, y))
      next.remember(output, sha256(output)) {}
    }
    seed(full(a, b) + (IconGenerationManifest.PATH to full(newA, b).getValue(IconGenerationManifest.PATH)))
    assertFalse(plan(newA, b).patch(temp.newFile()) {})
    val mapping = MappingProvenance.PATH
    seed(full(a, b) + (mapping to (full(a, b).getValue(mapping) + "custom-digest\tbad\n".toByteArray())))
    assertFalse(plan(newA, b).patch(temp.newFile()) {})
    seed(full(a, b))
    assertThrows(kotlinx.coroutines.CancellationException::class.java) {
      plan(newA, b).patch(temp.newFile()) { throw kotlinx.coroutines.CancellationException("cancel during digest") }
    }
    assertFalse(plan(a, b, b).patch(temp.newFile()) {})
    assertFalse(plan(a, AdaptivePublication.Edit(b.selection.copy(sourceId = "pack"), b.replacements))
      .patch(temp.newFile()) {})
    assertFalse(plan(newA, newB).patch(temp.newFile()) {})
    assertFalse(plan(newA).patch(temp.newFile()) {})
    assertFalse(plan(a, edit(other, otherNames + pkg, 'd')).patch(temp.newFile()) {})
    // Swapping aliases keeps the same name union and must still invalidate the cache.
    assertFalse(plan(edit(pkg, setOf(pkg, "$other.Launcher"), 'c'),
      edit(other, setOf(other, "$pkg.MainActivity"), 'b')).patch(temp.newFile()) {})
    advance(a, b)
    advance(newA, b)
    advance(newA, newB)
    advance(a, newB)
    advance(a, b)
  }

  @Test fun singleIconRefreshAcceptsExactPackageAndBoundedUserRequestOnly() {
    fun valid(name: String = "com.example.app", serial: Long = 0, deadline: Long = 2500) =
      SingleIconRefresh.valid(name, serial, deadline, now = 500)
    assertTrue(valid())
    assertTrue(valid(serial = 23, deadline = 501))
    assertFalse(valid(serial = -1))
    assertFalse(valid(deadline = 500))
    assertFalse(valid(deadline = 2501))
    listOf("", "*", "com.example.*", " com.example.app", "com.example.app/Activity",
      "com.example.app,com.example.other", "a." + "a".repeat(222)).forEach { assertFalse(valid(it)) }
  }
}
