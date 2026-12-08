# Shared built-in icon resources

Built-in profiles share identical files while retaining their original path
names, source manifests, image bytes and original ZIP identities. The app reads
individual objects directly from APK assets. Browsing and previews need no
extracted pack or whole shared archive in `cacheDir`; native handoff generates
its existing temporary icons/MTZ module only when requested.

## Build inputs and format

User-owned, ignored originals stay under
`.artifacts/generated/assets/builtin-icon-packs/*.zip`. The existing ColorOS
generation/capture scripts and their full source provenance remain unchanged.
`PrepareBuiltinIconStore` replaces their packaging with these generated assets:

- `builtin-icon-store/objects.kicons`: a standard ZIP of independent per-object
  `STORED` (PNG/WebP/JPEG >= 12B) or raw-`DEFLATED` (XML/JSON/empty) objects
  named `objects/<SHA-256>`. This asset is **STORED in the outer APK**, enforced
  by `androidResources.noCompress`, so its offsets remain seekable.
- `builtin-icon-store/catalog.json`: schema 2, `blobBytes`, `blobSha256`,
  ordered `objects` array (`[relative payload offset, stored bytes, raw bytes,
  method, sha256]`), and each profile's original ZIP digest (`id`), `family`,
  `role` (`PRIMARY` | `COMPLETION_ONLY` | `FALLBACK`), `styleKey`, `revision`,
  `legacyIds`, plus original-path-to-integer-objectId mapping. This small index
  uses ordinary outer-APK compression.

The build uses stdlib-only `scripts/pack-builtin-icons.py`. It sorts its inputs
and objects, preserves every file's complete bytes, verifies stored objects
before publication, enforces Android store limits (`MAX_PACKS = 32`,
`MAX_ENTRIES = 100,000`, `MAX_COMPRESSION_RATIO = 512`, `MAX_CATALOG_BYTES = 16 MiB`,
`MAX_LEGACY_IDS = 16`),
and never changes the originals. Before packing, `scripts/prepare-coloros-builtins.py`
verifies `oplus-framework-res.apk` SHA-256, slim-vs-full manifest parity,
live classic dynamic templates, `coloros-runtime-fallback` entries (`<= 4,500`),
and compact `coloros-source-manifest.json` sizes (`<= 8 MiB`, actual slim runtime
manifests `109–178 KiB`). Profiles must be classic
appfilter archives (including dark-only `res/xml-night/appfilter.xml` completion
packs); imported APK/MTZ/native modules keep their existing readers.
Other local assets, including HyperOS fallback profiles, retain their paths.
Builds without optional OEM pack inputs skip Python and have an empty catalog.
With those inputs, Python 3.11+ is required at build time. There is no new
Android library, JNI codec, or host-process initialization.

Variant assembly checks the final APK for the catalog and the uncompressed
object entry at its generated size. Checking merged asset bytes alone cannot
detect a change in outer ZIP compression. Builds without a catalog and object
store still pass this check.

## Reader, bounds and ownership

`BuiltinIconPackStore` validates the catalog schema (`2`), names, family/role/
styleKey/revision/`legacyIds` bounds, paths, file/parent collisions, integer
object references, storage method (`STORED` or `DEFLATED`), lengths, offset
arithmetic and existing expansion bounds. By default, single-read calls open
`AssetFileDescriptor`, perform bounded positional reads at
`asset.startOffset + object.offset`, pass through `STORED` payloads or inflate
raw-`DEFLATED` objects, verify exact length and SHA-256, then close the
descriptor. Batch export (`IconPackExporter`) passes `reuseBuiltinFd = true` to
reuse a scoped `KiconsReadSession` across layers.

Descriptors retain the catalog, metadata, `legacyIds`, and object references, not
open descriptors, copied archives or decoded-image byte caches. Single-preview
calls keep independent short-lived descriptors safe across concurrent previews.
Cancellation is checked during catalog parsing, positional reads and inflation.
`IconPackRepository.listBuiltins()` exposes `BuiltinPackRole.PRIMARY` packs and
filters `runtimeFallback()` by `BuiltinPackRole.FALLBACK`.

`IconPackSource.Builtin` shares the existing appfilter/description parser with
imports. Static rendering, ColorOS masks/provenance, official icon preference
and dynamic calendar/clock handoff use the same path-based bytes. The launcher
continues receiving the existing validated native module format; it does not
read or decompress this shared asset. API 102 preferences/ACK and injected
OEM-owned storage contracts are unchanged.

## Identity and migration

Descriptor ID and `IconBuildInventory.sourceIdentity` retain each pack's SHA-256
ZIP digest, while schema 2 `legacyIds` carries prior shipped built-in ZIP
digests (including all 11 v1 `2026-12-08` IDs). `IconBuildInventory.matchesSourceIdentity`,
`IconPackUpdateNotice`, `IconPackCatalogState`, `StatusIconPackDestination`,
`ActiveIconPackPresentation`, `ColorOsSettings`, `MonetDestinationScreen`, and
`CustomIconGeometry` match both current and `legacyIds` so v1-to-v2 in-place
upgrades retain active `ColorOS · ART+` state, Status routing, and saved custom
icon geometry without false update prompts.

The first scan removes only `cache/builtin-icon-packs`, the old regenerable
per-version copies. It does not touch `noBackupFilesDir/icon-packs`, app settings,
active native snapshots or OEM resources. New previews read immutable APK
assets, so private-cache eviction does not require recreating whole packs.

## Verification checkpoint

- **2026-12-08 v2 physical-device acceptance (`pandora` `192.168.31.48:5325`, `25098PN5AC`, `OS4.0.8.0.XBLCNXM`, `com.miui.home` `801030330`)**:
  In-place Release upgrade `121001182 -> 121001188` preserved active `ColorOS · 经典 · ART+` (`覆盖 205 个应用`) with zero false update banner, direct Status routing, and no `cache/builtin-icon-packs/` extraction. Verified light/dark previews across all 5 ColorOS styles plus `ART+` off/on, and applied `ColorOS · 鹅卵石 · ART+` (`覆盖 204 个应用`, `图标资源 581`, `夜间适配 556`) end-to-end onto live HyperOS Home screens with zero logcat errors and clean `libkeihome_hyos_lsp.so` / API 102 reload receipts.
- **2026-12-08 v2 Schema 2 (`bizVersion=70117`, 1,285 ColorOS packages)**:
  11 profiles (10 `PRIMARY` + 1 `FALLBACK`), `4,690` unique objects (`4,649`
  `STORED` lossless WebP/PNG + `41` `DEFLATED` XML/JSON) packed into
  `objects.kicons` = **`38,385,598 B` (`36.61 MiB`, `STORED`)** and
  `catalog.json` = `1,729,745 B` raw / **`624,469 B` (`0.60 MiB`) compressed**.
  Signed Release APK drops from **`121.07 MiB`** (`126,952,171 B`) to
  **`61.11 MiB`** (`64,075,251 B`, **`-59.96 MiB` / `-49.5%`**), verified by
  `checks.py` (`i18n`, `117` stdlib script tests, `55` ColorOS tool tests),
  `2,547` host JVM tests (`:build-logic:check`, `:app:testDebugUnitTest`),
  `:app:lintDebug`, clean-checkout `:app:assembleDebug` without `.artifacts/`,
  and `:app:assembleRelease :app:lintRelease`.
- **2026-12-08 v1 baseline (`bizVersion=70117`, 1,285 ColorOS packages)**:
  11 profiles (10 selectable and one hidden `coloros-runtime-fallback`), **21,139**
  path references, and **5,833** unique original objects (**124,178,436** raw unique
  bytes). Independent original ZIPs total **244,137,542** bytes (`232.8 MiB`); the
  deduplicated `objects.kicons` payload was **100,479,814** bytes (`95.8 MiB`) and
  the uncompressed `catalog.json` index was **3,118,518** bytes (`3.0 MiB`).
- **Historical 2026-11-04 baseline (575 ColorOS packages)**:
  11 profiles, 11,826 path references, and 3,121 unique original objects
  (89,675,089 raw bytes). Independent original ZIPs totaled 125,157,499 bytes;
  the shared `objects.kicons` payload was 52,911,031 bytes and `catalog.json` was
  1,733,564 bytes.

The final APK's actual stored contribution includes both entries; lossless WebP
uses exact RGBA preservation (`Pillow lossless=True, exact=True, quality=100,
method=6`), byte-equivalent in ratio to `cwebp -lossless -exact -z 9`.

Host tests cover byte-exact per-path roundtrips, cross-profile deduplication,
determinism and unchanged originals, optional empty input, unsafe/duplicate
paths, rejected input formats and failed-build publication. Focused JVM tests
cover archive parsing, update identity, catalog sorting and cache accounting.

HyperOS AVD `emulator-5580`, launcher 8593:

- Android reads and SHA-verifies all 3,121 unique objects / 89,675,089 original
  bytes through actual APK offsets, including XML/templates and static images.
- All selectable profiles render concurrent day/night previews; no pack copy
  is created. Concurrent catalog requests receive the same completed result.
- A reconstructed legacy Classic ART+ archive produces the same parsed entries
  and ColorOS provenance, and 28 sampled day/night previews match pixel-for-pixel.
- Cancellation/oversize/path rejection and subsequent retries work; the full
  object sweep does not leave descriptors open.
- Five separate ColorOS priority diagnostics verify official day/night and
  Monet precedence, opt-in scoping, exact supplied native resource preservation,
  and admissible whole-catalog handoff.

Device measurements in Debug are functional diagnostics, not a Release speedup
or physical power claim. The full object sweep took approximately 1.5–1.7 seconds
in the recorded runs; a cold full-profile parse includes JIT/XML/provenance work.
Release UI/native apply acceptance, artifact metadata, screenshots, cache
measurement and process identities are recorded separately in
`.artifacts/research/shared-builtins-20261104/acceptance.json`.

This checkpoint does not test a physical phone. For the **v2 storage overhaul
plan** (`cwebp -lossless -exact -z 9` benchmarked at **`-46.8%`**, `STORED`
per-object reads without double DEFLATE, slim runtime manifests, deduplicated
unmasked layers, generalization across all built-in assets, and the reserved
single-file external `.kicons` Option B escape hatch), see
[built-in icon storage v2](builtin-icon-storage-v2.md).
