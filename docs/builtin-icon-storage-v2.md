# Built-in icon storage v2: lossless overhaul and external-pack hatch

This design record follows the **2026-12-08** empirical audit after expanding
local ColorOS built-in inputs from `575` to `1,285` packages (`bizVersion=70117`).
The active path (**Option A**) keeps all five ColorOS styles and all built-in
assets inside a single signed APK while eliminating pre-baked storage bloat and
generalizing the built-in store for upcoming multi-style KeiHome completion-only
packs. The external single-file `.kicons` dual-backend (**Option B**) is
documented and kept structurally unblocked as a future escape hatch if additional
built-in styles exceed acceptable APK budgets.

---

## 1. Empirical baseline (`1.21.0+g0625c43.b1182`, 2026-12-08)

Signed KeiOS Release APK (`126,952,171` bytes / `121.07 MiB`):

| Entry / Component | APK Stored/Compressed | Uncompressed | Notes |
| --- | ---: | ---: | --- |
| `assets/builtin-icon-store/objects.kicons` | `100,479,814 B` (`95.83 MiB`) | `95.83 MiB` | `STORED`, 5,833 raw-DEFLATE objects across 11 ColorOS profiles (`79.1%` of APK) |
| `assets/apple-system-icons/` | `10,696,354 B` (`10.20 MiB`) | `10.22 MiB` | 38 × `1024×1024` lossless WebP |
| `classes*.dex` | `8,414,320 B` (`8.02 MiB`) | `8.02 MiB` | Application and Xposed hooks |
| `lib/` (`arm64-v8a`) | `2,079,936 B` (`1.98 MiB`) | `1.98 MiB` | Native `.so` libraries |
| `resources.arsc` | `1,704,168 B` (`1.63 MiB`) | `1.63 MiB` | Resource table |
| `assets/builtin-icon-store/catalog.json` | `1,423,560 B` (`1.36 MiB`) | `2.97 MiB` | 21,139 path mappings |
| `assets/apple-dynamic-icons/` | `974,591 B` (`0.93 MiB`) | `0.94 MiB` | 10 × `1024×1024` lossless WebP + metadata |
| `assets/extra-icons/` | `658,460 B` (`0.63 MiB`) | `0.63 MiB` | 5 styles × 24 × `240×240` WebP |
| `res/`, `licenses/`, `dexopt/`, other | `~0.37 MiB` | `~0.77 MiB` | Metadata & misc assets |

### Four structural bloat sources inside `objects.kicons` (`95.83 MiB`)

Measuring the referenced `1×1` ColorOS source layers (`86` firmware presets =
`7.02 MiB` + `1,263` runtime packages = `40.19 MiB`; actual referenced PNGs across
all 11 packs = `40.08 MiB`) showed that pre-baking 11 independent ZIP archives
expanded `40.08 MiB` of source art by **`2.43×`** to `97.19 MiB`:

1. **Pre-baked fallback mask clones (`35.85 MiB`)**: `scripts/import-coloros-icons.py`
   bakes per-style masks at build time. Only **21** exclusive Pebble redraws
   (`0.24 MiB`) and **506** exclusive Material redraws (`9.99 MiB`) differ from
   Classic; the remaining **1,177** Pebble fallbacks (`22.09 MiB`) and **691**
   Material fallbacks (`13.76 MiB`) defeat cross-profile SHA-256 deduplication.
   (`Daylight` exclusive redraws are only 5 PNGs / `0.16 MiB`; `Night Shadow`
   exclusives are 102 PNGs / `0.57 MiB`.)
2. **Duplicated offline audit manifests (`5.46 MiB` compressed / `28.30 MiB` raw)**:
   11 copies of `coloros-source-manifest.json` embed build-time `source_files`
   provenance (17,603 files), `allApps_names`, `resource_arrays`, and `limits`.
   `ColorOsPackProfile.parse()` only consumes `style`, `art`, `fallback`, `component`,
   `monochrome`, `dynamic_source`, and 3 `runtime` booleans — which compresses to
   **`0.31 MiB`** (`-94.3%`).
3. **Pre-baked Classic night gradient & dim (`+6.56 MiB`)**: Raw `rec_night.png`
   files total `7.04 MiB`, doubling to `13.60 MiB` after baking the vertical
   `#383838 -> #151515` gradient and `214/255` lighting filter.
4. **Raw-DEFLATE PNGs vs. lossless WebP (`-46.8%` measured)**:
   - Re-packing existing PNGs with `Pillow(optimize=True, compress_level=9)`
     (100-item stratified sample) gave **`-1.0%`** (slightly larger), confirming
     why plain PNG recompression was previously abandoned.
   - Stratified benchmarks across `objects.kicons` PNGs (`88.95 MiB` total):
     - `cwebp -lossless -z 6` (306 samples): **`-42.1%`** (`~51.54 MiB`).
     - `cwebp -lossless -z 9` (306 samples): **`-48.4%`** (`~45.94 MiB`, 201/201 RGBA exact).
     - **`cwebp -lossless -exact -z 9`** (201 samples): **`-46.8%`** (`~47.34 MiB`,
       saves **`~41.61 MiB`**, **201/201** RGBA pixel-exact). `-exact` is mandatory
       so transparent pixels (`alpha == 0`) retain their RGB bytes (`1.66 MiB` delta
       vs. non-exact).

---

## 2. Active target architecture: Option A (Single-APK Built-in Storage v2)

Keep **all 5 ColorOS styles**, **runtime fallback**, **Extra Icons**, and **Apple
built-in assets** offline inside one APK, targeting **`~25–37 MiB`** for ColorOS
assets (**`~49–61 MiB`** total Release APK, down from `121.07 MiB`).

### 2.1 Container & encoding (`objects.kicons` + `catalog.json` schema 2)

- **Lossless WebP with `-exact`**: Encode static icons (`res/drawable/*`,
  `res/drawable-night/*`) and `coloros-monochrome/*` using
  `cwebp -lossless -exact -z 9` (`240×240` RGBA).
- **Keep small byte-passthrough PNGs unchanged**: `coloros-dynamic/*` (9 files,
  `55 KiB`) and `coloros-mask.png` (3 files, `5 KiB`) remain `.png` so
  `NativeColorOsDynamicIcon`, `IconPackHandoff.colorOsDynamicEntries`, and Xposed
  `ConvertedIconArchive.validate` / `GeneratedNativeIconValidator` contracts stay
  untouched.
- **Per-object `STORED` vs. `DEFLATED` (`catalog.json` schema 2)**:
  `pack-builtin-icons.py` and `BuiltinIconPackStore` must allow per-object storage
  method (`STORED` for already-compressed `.webp`/`.png`; `DEFLATED` for XML/JSON)
  so runtime `BuiltinIconPackStore.read()` performs direct positional reads without
  a wasted `Inflater(true)` pass on WebP blobs. Maintain integer object indices in
  `catalog.json` so 21,139 path entries do not repeat 64-hex SHA-256 strings.
- **Slim runtime manifests**: Full provenance manifests stay in `.artifacts/`
  for host verification; packed profiles inline only runtime fields, including
  explicit `runtimeLight` / `runtimeDark` / `runtimeMonochrome` booleans. A
  parity test must prove 100% field equality with `ColorOsPackProfile.parse()` on
  every legacy manifest so official APK dark/Monet precedence never regresses.

### 2.2 Canonical unmasked layers & on-device composition rules

Inspecting `scripts/import-coloros-icons.py:69,526-541` establishes strict
geometric boundaries that prevent naive single-bitmap sharing:

- **`Pebble` (`foreground_scale = 1.0`)**: Never mask an already Classic-masked
  bitmap (rounded corners differ and double-antialiasing darkens edges). Store
  **unmasked** Classic day composites once and apply each style's `coloros-mask.png`
  on-device via `DST_IN` in `IconPackPreviewRepository` and `IconPackExporter`
  (saves `~22.09 MiB` raw PNG / `~11.4 MiB` WebP with zero geometric drift).
- **`Material` (`foreground_scale = 0.8375`)**: `MaterialStyle` scales the
  background + mask to `0.8375` (`201px`) and foreground to `0.8375²` (`169px`).
  Therefore `Material` fallbacks **cannot** be derived from a single flattened
  Classic bitmap; if eliminating `Material`'s `13.76 MiB` fallback clone pool,
  store canonical unmasked `recfg` + `recbg` (with `scale_fg` flags) and run the
  two-layer composition on-device, paired with a bounded pixel-parity test
  accounting for Pillow vs. Android Skia ±1 LSB interpolation differences.
- **`Classic` night (`rec_night`)**: Optionally compose `rec_night` + `#383838 -> #151515`
  gradient + `LightingColorFilter(0xD6D6D6, 0)` on-device to save an additional
  `~3.4 MiB` in WebP while keeping identical visual output.

### 2.3 WebP & upgrade-continuity code touchpoints

1. `ColorOsPackProfile.kt:57`: widen `coloros-monochrome/[a-z0-9_]+\\.png` to
   `\.(?:png|webp)`.
2. `IconPackPreviewRepository.kt:445,687` & `IconPackExporter.kt:372`: replace
   `GeneratedIconPng.squareSize(bytes)` (PNG-only signature) with
   `IconRasterHeader.read(...)` (already validates lossless `VP8L` WebP) + square
   `1..512` check.
3. `StatusIconPackDestination.kt:54,131`: route through `IconPackRepository`
   instead of instantiating `BuiltinIconPackStore(assets)` directly, and add
   `style/appearance/art/title` fallback resolution matching
   `IconPackCatalogState.kt:224-237` so existing users do not lose the Status card
   link before updating their applied theme.
4. `CustomIconGeometry.kt:14`: fix the latent bug where
   `it.sourceId.startsWith("builtin:")` misses 64-hex built-in `pack.id` values
   stored by `CustomIconStore`.
5. Update hardcoded `.png` assertions in `BuiltinIconPackStoreDeviceTest.kt:163`,
   `ColorOsPackProfileTest.kt`, `scripts/tests/test_import_coloros_icons.py`, and
   `scripts/tests/test_pack_builtin_icons.py`.

### 2.4 Unified built-in assets & future KeiHome completion packs

Storage v2 covers **all built-in icon assets**, not ColorOS alone:

- Audit `app/src/main/assets/extra-icons/` (`0.63 MiB`, 5 styles × 24 × `240×240`
  WebP), `apple-system-icons/` (`10.20 MiB`), and `apple-dynamic-icons/` (`0.93 MiB`)
  for lossless WebP alignment, `noCompress` efficiency, and deduplication without
  lowering resolution or altering decoded pixels.
- **Extensibility for upcoming multi-style KeiHome completion-only packs**:
  KeiHome plans to evolve `ExtraIcons` (`KeiHome 额外补全`) into richer,
  multi-style **completion-only** built-in packs (`KeiHome 图标包`, used strictly
  as icon completion sources rather than standalone primary packs). Ensure schema 2
  `catalog.json` and `BuiltinIconPack` carry clean pack metadata (`family`,
  `role = PRIMARY | COMPLETION_ONLY`, `styleKey`, `revision`) and keep
  `BuiltinIconPackStore` decoupled from ColorOS-only naming so future built-in
  completion packs reuse the same deduplicated `objects.kicons` pool and
  preview/export pipeline cleanly (without adding speculative UI before the
  product design is finalized).

---

## 3. Reserved escape hatch: Option B (Single-File External `.kicons`)

Option B is **not built in v2 Phase 1** (single-APK built-ins remain the active
shipping path), but storage v2 preserves every boundary needed so external
loading can be added cleanly if new built-in styles push the APK too high again:

- **Self-contained single-file `.kicons`**: Embed `catalog.json` inside a
  single `.kicons` container alongside `revision` and a pinned **Ed25519**
  signature (since external files bypass APK signature verification).
- **`KiconsObjectSource` dual backend inside `BuiltinIconPackStore`**:
  Abstract positional reads behind `KiconsObjectSource` (`AssetFileDescriptor`
  for APK built-ins vs. `FileChannel` for `noBackupFilesDir/coloros-store/*.kicons`).
  Keep callers (`IconPackRepository`, `IconPackSource.Builtin`, preview/export,
  `IconPackHandoff`) unaware of the backing medium.
- **Distribution model**:
  - Allow whole-file replacement (for Lite APKs or out-of-band pack updates) or
    at most a single-step overlay against the installed APK base SHA-256 (never
    multi-hop client-side delta chains, and never split-pack core+extension merging).
  - Start with offline **SAF `.kicons` import** + "Restore built-in" (zero
    network/DMCA/mirror risk); if online delivery is later needed, support
    user-supplied/channel single-file HTTPS URLs reusing
    `PerfectGitNetworkOptions` (proxy/mirror settings) and `AppleHttpTransport`
    (bounded cancellable streaming) with Ed25519 verification. Never hardcode a
    proprietary OEM GitHub CDN or replicate `PerfectIcons`'s `~8k–11k` LOC JGit
    synchronizer.
- **Mandatory prerequisites before shipping any Lite APK without bundled ColorOS**:
  1. `IconPackRepository.invalidateBuiltins()` + catalog refresh propagation.
  2. Gate `colorOsForOtherPacks` in `IconPackUpdateNotice.kt:132,140` and
     `SystemIconFallbackCard.kt:380-401` so an absent `coloros-runtime-fallback`
     does not leave users stuck in a permanent update-banner loop.
  3. Gate `MonetDestinationScreen.kt:331-370` Inspiration (`coloros-classic-art-on`).
  4. Bundle 5 tiny static placeholder style thumbnails for `ColorOsSettings.kt:55-96`
     and convert `PackActionFab.kt` into Import/Download when local assets are absent.
  5. Separate "not downloaded" from "non-ColorOS" in `CustomIconGeometry.kt:23-25`.
  6. Store downloaded packs in `noBackupFilesDir/coloros-store/` (never
     `cacheDir/builtin-icon-packs`, which `IconPackRepository.kt:81` deletes on scan)
     and wire them into `CacheOverview` / `CacheStorageChart`.

---

## 4. Explicitly rejected approaches

- **Re-optimizing PNGs only**: measured `-1.0%` size change (`Pillow optimize=True, level=9`).
- **Cloning `PerfectIconGit` JGit sparse sync for ColorOS**: `~8k–11k LOC`, rejects
  3xx Release/CDN redirects (`PerfectIconGitHttp.kt:134`), wrong sharing model
  for 5 tightly coupled ColorOS styles, and unacceptable DMCA/CDN-abuse risk on a
  public repository.
- **Hybrid built-in core (~86 firmware presets) + online extension merging**:
  breaks single immutable `builtinKey -> id` receipts and adds full network +
  dual-layer merge state complexity just to shave ~20 MiB after v2 deduplication.

---

## 5. Implemented v2 results (Phase 1–3 complete, 2026-12-08)

Signed KeiOS Release APK (`app-release.apk`, `versionCode 121001188`):
**`64,075,251 B` (`61.11 MiB`)**, down **`-59.96 MiB` (`-49.5%`)** from `121.07 MiB` (`126,952,171 B`), with all five ColorOS styles, ART+ on/off, `coloros-runtime-fallback`, `extra-icons/`, and `apple-*` offline inside one APK:

| Entry / Component | APK Stored / Compressed | Uncompressed | Notes |
| --- | ---: | ---: | --- |
| `assets/builtin-icon-store/objects.kicons` | `38,385,598 B` (`36.61 MiB`) | `36.61 MiB` | `STORED`; 4,690 objects (4,649 `STORED` WebP/PNG + 41 `DEFLATED` XML/JSON) |
| `assets/builtin-icon-store/catalog.json` | `624,469 B` (`0.60 MiB`) | `1,729,745 B` | Schema 2; integer `objectId` indices + `family`/`role`/`styleKey`/`revision`/`legacyIds` |
| `assets/apple-system-icons/` | `10,696,354 B` (`10.20 MiB`) | `10,712,806 B` | `STORED` via `noCompress("webp")` (kept in Git; `prepare-apple-system-icons.py` uses `-z 9`) |
| `assets/apple-dynamic-icons/` | `974,591 B` (`0.93 MiB`) | `980,682 B` | `STORED` via `noCompress("webp")` (kept in Git) |
| `assets/extra-icons/` | `658,460 B` (`0.63 MiB`) | `658,460 B` | `STORED` via `noCompress("webp")` (lossy `VP8`/`VP8X` preserved) |

Implemented choices vs. exploratory plan notes:
- **Lossless WebP encoder**: Switched `scripts/import-coloros-icons.py` to 12-core parallel Pillow (`lossless=True, exact=True, quality=100, method=6`) with disk caching under `.artifacts/generated/webp-lossless-cache/` (`4,637` unique images), matching `cwebp -lossless -exact -z 9` byte efficiency while eliminating subprocess overhead.
- **Pragmatic on-device composition scope**: Shipped single-layer unmasked sharing (`--unmasked-rectangle-fallback` on `classic`, `daylight`, `pebble`, and `coloros-runtime-fallback`) paired with `coloros-source-manifest.json` schema 2 (`109–178 KiB` per pack, full provenance retained in `.artifacts/generated/coloros-manifests/`) and sRGB `DST_IN` masking via `coloros-mask.png` inside `IconPackPreviewRepository`. Omitted `Material` 2-layer synthesis and `Classic rec_night` runtime synthesis per YAGNI/ROI triage.
- **Upgrade continuity & FD reuse**: Recorded all 11 v1 `2026-12-08` ZIP SHA-256 digests in `legacyIds`, wired matching across `IconBuildInventory.matchesSourceIdentity`, `IconPackUpdateNotice`, `IconPackCatalogState`, `StatusIconPackDestination`, `ActiveIconPackPresentation`, `ColorOsSettings`, `MonetDestinationScreen`, and `CustomIconGeometry`, and added `reuseBuiltinFd` (`KiconsReadSession`) for batch export in `IconPackExporter`.
- **Verification**: `checks.py` (`i18n`, `117` stdlib script tests, `55` ColorOS tool tests), `:build-logic:check :app:testDebugUnitTest :app:lintDebug` (`2,547` JVM unit tests), clean-checkout CI `:app:assembleDebug` without `.artifacts/`, and `:app:assembleRelease :app:lintRelease` + APK inspection all passed.
- **Physical device acceptance (`pandora` / `192.168.31.48:5325`, `25098PN5AC` / Xiaomi 17 Pro, Android 17 / API 37, `OS4.0.8.0.XBLCNXM`, `com.miui.home` `801030330`)**:
  - **In-place upgrade (`121001182 -> 121001188`)**: `adb install -r` succeeded (`firstInstallTime` preserved at `2026-12-04 06:47:19`). Status preserved active `ColorOS · 经典 · ART+` (`覆盖 205 个应用`), routed directly to `ColorOS · 经典` (`✓ 应用`) with zero false update banner, and kept `/data/user/0/os.kei.hyper.home/cache` free of `builtin-icon-packs/`.
  - **Multi-style previews & masking**: Light/dark previews for all five styles (`经典`, `彩昼`, `夜影`, `材料`, `鹅卵石`) plus `ART+` on/off toggle rendered cleanly with crisp on-device `DST_IN` squircle/Pebble curves and zero square bleed or double-clipping.
  - **End-to-end export & live apply**: Generated and applied `ColorOS · 鹅卵石 · ART+` (`版本 1.21.0-261208.1256`, `覆盖 204 个应用`, `图标资源 581`, `夜间适配 556`, `ColorOS 兜底 69`, `回退 · 默认 47`) to live HyperOS Home screens (Dock, folders, and third-party apps) cleanly; KeiHome PID `18956` logcat reported zero errors/checksum failures and LSPosed loaded `libkeihome_hyos_lsp.so` cleanly in launcher PID `21525` with SystemUI/Launcher API 102 refresh receipts.
