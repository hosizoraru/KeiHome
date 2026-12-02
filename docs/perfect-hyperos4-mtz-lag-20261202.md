# Perfect HyperOS4 MTZ lag report (2026-12-02)

## Scope

A user reported that the `完美图标补全计划-HyperOS4` MTZ (PerfectIconsPacker,
SHA-256 `396677cf…f2099661`, 87.2 MiB) makes the phone lag. The pack was imported
manually through KeiHome and applied on a Xiaomi 15 (`dada`, HyperOS
`OS4.0.5.0.XOCCNXM`, Home `801029262`) running KeiHome `1.19.2+g49806a1.b0973`.
The applied `/data/system/theme/icons` (`18d8732f…`, 8,309 entries, 121.9 MiB)
records the MTZ hash in `keihome-build-source.txt`. The static day/night option
was off for this import.

Finding 1 is fixed in Home by a native hook; see
[Shared ZIP directory](#shared-zip-directory). Finding 2 is fixed at publication;
see [Frame-rate normalization](#frame-rate-normalization). Receipts are in
`.artifacts/research/perfect-hyperos4-lag-20261202/`.

## Finding 1: every MAML icon keeps a full copy of the archive index

Home's `librust_maml_sdk.so` bundles `zip-0.6.6`. Each MAML icon is built with
`fromZip(/data/system/theme/icons, innerPath)`. Its `ZipResourceLoader` owns an
`Arc<Mutex<Option<ZipArchive<BufReader<File>>>>>`, so each loader calls
`ZipArchive::new` and parses the **whole** central directory. The parsed
`Shared { files: Vec<ZipFileData>, names_map: HashMap<String, usize> }` is never
shared between loaders.

At 01:16, with the pack applied, Home's native heap was 670 MB resident plus
554 MB swapped. Its `[anon:scudo:secondary]` mappings contained exactly 272
blocks of 1,432 KiB and 272 blocks of 532 KiB. For N = 8,309 entries:

- `Vec<ZipFileData>`: 8,309 × 176 B plus header = 358 pages = 1,432 KiB.
- `HashMap<String, usize>`: 16,384 buckets × 32 B + control bytes plus header =
  133 pages = 532 KiB.

Each entry also owns three name strings (`file_name`, `file_name_raw` and the map
key, average 51.6 bytes each). One loader therefore holds about 3.8 MB. With
272 loaders that is about 1 GB, most of Home's native heap. Home's PSS, including
swap, rose from about 540 MB at 01:06 to 1.48 GB at 01:16. A Themes apply at
01:10 fell between the two samples. The system then had about 250 MB free
and 7 GB of swap in use, and `kswapd0` used 40% of a CPU. KeiHome's
`KeiZipRelease` worker had spent 2.7 s of CPU freeing these indexes.

### Call path

The following comes from Home's `libapp.so` strings and the `.gnu_debugdata`
symbols of the pulled `librust_maml_sdk.so`. Offsets are in that SDK image.

1. **Dart.** Each icon instance creates its own MAML widget: workspace, folder
   cover and drawer copies are separate. `MamlIconWidget` and `_FancyIconState`
   call `MamlAppWidget.fromZip`. The retain path (`_buildAndRetain fromRetaining`)
   is keyed by widget ID, and `MamlIconCache` stores snapshots. Neither shares
   loaders between instances.
2. **FFI entry.** The widget calls `init_maml` with
   `MamlInfo { id, path: "/data/system/theme/icons", inner_path: Some("fancy_icons/<key>") }`.
   `init_maml::{closure#4}` runs as a tokio blocking task on the
   `maml-init-runti` threads and calls `MamlView::new` (`0x514f78`).
3. **`MamlView::new`.** It inlines `ZipResourceLoader` construction. The
   loader's `dyn ResourceLoader` vtable (`0x697ec0`) is referenced only here.
   The loader gets its own `Arc<Mutex<Option<ZipArchive<BufReader<File>>>>>`,
   and `MamlView::new` calls `ZipResourceLoader::init` eagerly at `0x5154f4`.
4. **`ZipResourceLoader::init` (`0x51afcc`).** If the loader's own slot is
   empty, it runs `File::open(path)`, then `BufReader::with_capacity(0x10000)`,
   then `ZipArchive::new` (`0x51b4d4`), and stores the result in that slot.
   There is no lookup keyed by path or file identity. The only other caller of
   `ZipArchive::new` is the error-recovery reinitialization in `get_bytes`.
5. **`ZipResourceLoader::finish` (`0x51b248`).** It drops the archive only when
   the view is finished. A retained or visible view keeps its index.

`zip-0.6.6`'s `ZipArchive` already shares `Arc<Shared>` between clones, but the
SDK never clones an archive across loaders. The loader looks designed for
self-contained MAML packages: a widget archive whose manifest sits at the zip
root. Theme icons reuse it with `inner_path` pointing into the whole theme
archive.

`init_maml maml_new done` logged 95 creations between 01:00 and 01:26:

- `elapsed_ms`: median 28, p90 38, max 57.
- The same `inner_path` was created repeatedly. For example, the DeskClock layer
  was created 9 times and `io.github.mhub.app.MainActivity` 7 times.

The cost scales as MAML loaders × archive entries:

- **Loaders.** 162 of 312 launcher packages have a KeiHome-generated
  `fancy_icons` day/night or palette selector (445 manifests). Each selector
  appears on the workspace, in folder previews and in the drawer. Only 3 of the
  162 also have layer artwork from the pack.
- **Entries.** The pack contributes 2,473 layer pairs, but only about 147 match
  installed apps. Keeping only installed targets would leave about 2,969 of the
  8,309 entries. KeiHome's own selectors already account for 1,364 of those.

## Finding 2: authored animations keep Home rendering at 120 fps

Stock HyperOS4 `dynamicicons` declares `frameRate="0"` on all 10 roots and raises
the rate only around `back_home_*`. KeiHome's own programs (`NativeMamlPair`)
follow the same pattern. The pack's third-party `layer_animating_icons` declare a
non-zero **root** rate instead:

- `com.tencent.mm`: 120.
- QQ, QQ Music, NetEase Cloud Music, Mi Music, Apple Music, Baidu Maps, Telegram
  and Play Store: 60.

The first applied archive had 29 such programs, including `bg`/`fg` canvas roots
of the Baidu Maps and Amap layers. The archive that KeiHome 1.20.0 regenerated
at 01:58 has 37. `root-framerates.txt` lists only the `<Icon>` roots.
`LocalLayerIconValidator` admits any root rate in 0..120.

On the device, after the last input (01:22:51), Home logged
`updateRefreshInterval:8ms` for one MAML and `16ms` for seven others. None of
them returned to 0. With no input for 15–118 s and Home focused:

- SurfaceFlinger showed 126 Home frames in 1.03 s (about 120 fps).
- A 20 s simpleperf sample measured about 1.04 cores of Home CPU:
  - `1.raster` 75%, mostly Impeller, Vulkan and scudo;
  - `1.ui` 16%, of which 17% was in `librust_maml_sdk.so` tick, render and Folme.

## Archive-only options (no Home hook)

`scripts/index_model.py` in the receipts models the zip-0.6.6 index:

- 176 B per `ZipFileData`;
- 33 B per hashbrown bucket, at power-of-two capacity;
- three heap copies of each name, rounded to scudo's 16 B classes.

It gives 3.69 MiB per view for the applied archive, or about 1,003 MiB over
272 views. That matches the measured heap. View counts for the static option
assume the observed share of layer-animation creations (29 of 95).

| Archive | Entries | Views | Modeled index |
| --- | ---: | ---: | ---: |
| As applied | 8,309 | 272 | 1,003 MiB |
| Imported resource trees limited to installed targets | 2,969 | 272 | 365 MiB |
| Static day/night selectors (existing option) | 6,570 | about 83 | 228 MiB |
| Both | 1,605 | about 83 | 61 MiB |

- **Lossless.** The applied archive already has no directory entries. Entry
  names are Home's lookup keys, and every entry has a consumer.
- **Frame-rate normalization is a lossless, archive-only fix.** See
  [Frame-rate normalization](#frame-rate-normalization).
- **Trade-offs.**
  - Installed-only scope needs regeneration when an app is installed later.
    `PackageChangeObserver` currently feeds only the UI and Monet.
  - Static selectors switch appearance by archive swap and rebuild Home at
    screen-off.
- **Hook only.** The per-view parse itself can be removed only in Home.

## Fix directions

1. **Share the index in Home (native).** Implemented; see [Shared ZIP directory](#shared-zip-directory).
2. **Shrink what Home must parse (publication).** Options:
   - Static day/night selectors (the existing opt-in option) lower the loader
     count.
   - Installed-only scope for imported resource trees lowers the entry count, at
     the cost of coverage for apps installed later.
3. **Normalize root frame rates (publication).** Implemented; see below.

## Frame-rate normalization

[LayerProgramIdleRate](../app/src/main/kotlin/os/kei/hyper/home/iconpack/LayerProgramIdleRate.kt)
runs as the last handoff stage, after dimming and Monet, on every
`(nightmode/)layer_animating_icons/<name>/<n>/fancy/manifest.xml`. It rewrites a
program only when its picture can change solely through lifecycle triggers:

- the root rate is a literal 1..120;
- the updaters are timer or appearance updaters, and no attribute reads a time
  variable;
- motion is limited to spring `FolmeCommand`s (`-2,damping,response`) and keyframe
  `play(a,b)` commands, and only `back_home_finish` starts motion;
- each `FolmeConfig` has a unique name and uses only `name`, `property`, `ease`
  and `fromSpeed`, so delays, callbacks and unknown attributes are excluded;
- every keyframe track is commanded at `init`.

Time-driven, Lottie, function, binder and rate-controlled programs are left
unchanged. The rewrite does the following:

- The root `frameRate` becomes 0.
- `back_home_start` raises the source rate.
- `back_home_finish` raises the source rate, then lowers it once the motion has
  settled, plus 250 ms. Settling is taken as the spring decaying to 1%
  (`response × max(1.05, 4.6 / (2π·damping))`) or the keyframe range.
- Triggers containing `resume` keep their authored commands without a rate
  write. `resume` can arrive alongside `back_home_finish`, and a later
  `rate="0"` write would cut the animation short.
- The remaining triggers set 0 immediately. The rewrite adds a `pause` trigger
  if the program has none.

A program is also left unchanged when `back_home_start` or `back_home_finish`
shares a trigger with another action or appears in a second trigger, when
`resume` shares a trigger with `pause` or `back_home_cancel`, when motion
exceeds the 30 s window budget (including the 250 ms settle margin), or when a
command, keyframe track or keyframe `Item` carries an attribute outside the
ones that bound its timing (`delay`, `condition`, `loop` or easing, for
example).

All added commands are `FrameRateCommand`s, which local admission already
accepts. The build source gains `layer-idle-rate-3`, so applied MTZ, native ZIP
and generated Perfect archives report an update.

### Home lifecycle that decides the design

The Home 9262 logs and the SDK disassembly show:

- `back_home_start`, `back_home_finish` and `resume` arrive at the same
  millisecond, and only on a transition view that Home creates for each return
  and destroys 0.5–0.7 s later.
- Persistent desktop, folder and thumbnail views only receive `init`,
  `present`, `resume` and `pause`.
- `FrameRateCommand::do_perform` writes one rate slot on the root
  (`root+0x4e8`) and requests one root token: the last write wins. A later
  command does not cancel an earlier delayed one.

### Rejected designs, measured on the phone

The tests used the 1.20.0 archive (`c3097136…`). Each variant was installed with
an atomic rename and the same owner, mode and SELinux context, Home was
restarted, and the page holding the WeChat and QQ icons was measured after at
least 12 s without input. The back-home recording opened WeChat's main screen
and returned home. Motion curves compare the icon crop with its final frame.

| Variant | Idle Home frames in 10 s | `1.raster` / `1.ui` CPU | Back-home animation |
| --- | ---: | --- | --- |
| Original | about 1,200 (121 fps) | 98% / 15% | Smooth: difference 13.2 → 1.6 over 0.5 s |
| Root rate 0 only | 7 | 2% / 1% | Lost: start pose held, then a single jump |
| `FramerateController` windows | about 1,200 (121 fps) | 100% / 13% | Not measured |
| `FrameRateCommand` with delayed lowering on every trigger | 12 | 2% / 1% | Cut: the `init` window lowered 185 ms after finish, then a jump |
| **Shipped design** | 14 | 2% / 2% | Smooth: difference 14.7 → 1.85 over 0.5 s |

Why the rejected designs failed:

- **Root rate 0 only.** Folme needs ticks to draw its steps.
- **`FramerateController` windows.** A controller paused mid-window kept its
  token at 60 fps after resume. Seven of these MAMLs stayed at `16ms` while
  visible.
- **Delayed lowering on every trigger.** The transition view's `init` window was
  scheduled 15 ms before its finish, so it cut the animation.

With the shipped design no MAML stayed below a 1000 ms refresh interval after a
return home. The original archive was restored byte for byte (SHA-256 and mtime
unchanged). After the restore, Home rendered at 121 fps again. Motion curves and
icon strips are in `device-experiment/` in the receipts.

### JVM evidence

- `LayerProgramIdleRateTest` covers the rewrite, dimmed programs, idempotence,
  local admission and the conservative rejections.
- With `KEIHOME_LOCAL_ICON_ARCHIVE`, the same test rewrites a real archive. On
  the 1.20.0 archive it rewrote 37 of 37 continuous programs. All 19 changed
  icon groups pass `LocalNativeIconValidator` before and after. All 79 layer
  programs match the variant tested on the phone.

### Limits

- A return home starting within the finish window of a previous return on the
  same view could be shortened. Home 9262 uses a new transition view for each
  return, so this was not observed.
- The memory cost of Finding 1 is unchanged.
- Device acceptance covered Home 9262 runtime behavior with an atomically
  swapped archive. It did not cover an installed KeiHome build: the phone has
  KeiOS-signed 1.20.0, and no release signing was available.

## Shared ZIP directory

[maml_zip_share.cpp](../app/src/main/cpp/maml_zip_share.cpp) hooks
`ZipArchive<BufReader<File>>::new` in `librust_maml_sdk.so`. Readers of the same
unchanged theme file share one `Arc<Shared>`. zip-0.6.6 already shares `Shared`
between clones of an archive. Every reader keeps its own descriptor and buffer.

### Hook

- **Resolution.**
  [maml_zip_share_profile.cpp](../app/src/main/cpp/maml_zip_share_profile.cpp)
  never matches the 755-instruction constructor body. It authenticates two
  strictly bounded Rust `ZipArchive<BufReader<File>>` layouts (and fails closed
  on any other shape):
  - **`kReaderFirst`** (`BufReader` at `+0x00`, `Arc<Shared>` at `+0x30`):
    - `BufReader::with_capacity(0x10000)` zeroes pos/filled/cap as three `u64`s
      with `fd` at `+0x28`;
    - `new(x0 = result, x1 = reader)` is followed by `ldr x8, [result]` and
      `cbz` on `Err`;
    - the fall-through Ok path drops `Option<ZipArchive>`, whose glue
      atomically decrements `Arc<Shared>` at `+0x30` and tail-calls `drop_slow`.
  - **`kSharedFirst`** (`Arc<Shared>` at `+0x00`, `BufReader` at `+0x08`, used
    by Xiaomi 17 Pro `pandora` `OS4.0.8.0` and older outlined builds):
    - `BufReader::with_capacity(0x10000)` zeroes pos/cap plus a `bool` byte at
      `+0x20` and `fd` at `+0x28`;
    - `new(x0 = result, x1 = reader)` is followed by `ldrb w8, [result+0x28]`,
      `cmp w8, #2`, and `b.ne ok_pc`;
    - the Ok path drops `Option<ZipArchive>`, whose glue verifies the same
      niche byte `2` at `+0x28`, drops `BufReader` at `+0x08` (inline or via an
      exact 3-word outlined helper), atomically decrements `Arc<Shared>` at
      `+0x00`, and tail-calls `drop_slow` (inline or via an exact 3-word load
      helper).
  - Every matching site must name the same constructor, `drop_slow`, and
    layout, with both targets starting with an ordinary frame.
- **Release root.** When `ResolveMamlZipRelease` matches, its `drop_slow` must
  be the drop glue's tail call. On an SDK that resolver does not know, the drop
  glue's `drop_slow` is used as-is: the cache drops its reference exactly as
  that glue does (strong decrement, acquire fence, `drop_slow`).
- **Installation.** It is installed after the release resolution, whether that
  matched or not, as long as exactly one Rust MAML image is loaded.
- **Cache.** It holds at most four entries. The key is `fstat` (device, inode,
  size, mtime, ctime) plus the path, read through `/proc/self/fd`. Only files
  under `/data/system/theme/`, `/product/media/theme/` and
  `/system/media/theme/` are shared.
- **Hit.** The reader is moved into `Ok(ZipArchive)` and the cached `Arc`
  gains one strong reference.
- **Miss.** The original constructor runs. The result is cached only if the
  file identity is unchanged after parsing.
- **Replacement.** A new file at the same path evicts the old entry; views that
  still hold it keep that directory alive. An evicted entry is released through
  the authenticated `drop_slow`, so the deferred cleanup still applies.
- **Off switch.** `kh_maml_zip_share_enabled` is a private diagnostic gate, like
  `kh_maml_zip_release_enabled`.

### Phone acceptance

Setup: Xiaomi 15, Home 9262, the 1.20.0-regenerated pack (`c282ebf0…`, 5,354
entries). KeiHome `b1018` was compared with `b1019`, which adds this hook.
Each run restarted Home, opened the WeChat page and stayed idle for 25 s.

| | Without sharing | Shared directory |
| --- | ---: | ---: |
| Home RSS | 1.93 GB | 771 MB |
| Native heap PSS | 1,501 MB | 349 MB |
| Per-view index blocks (924 KiB + 268 KiB) | 465 + 465 (about 554 MB) | 0 |
| `maml_new` after restart | 412 views, median 20 ms, 9.9 s total | 432 views, median 0 ms, 0.24 s total |

Other observations:

- The log showed `call_sites=2`. Four concurrent first opens produced one
  insert and three raced parses; every later open hit.
- Neither run logged a MAML load failure, and the crash buffer was empty.
- Folder open/close and Settings → Home created six more views with the same
  Home PID.
- Icons rendered normally. The idle WeChat page drew 7 frames in 10 s.

### SDK coverage

All four distinct `librust_maml_sdk.so` builds on this machine use zip-0.6.6.
The AVD copies were extracted from the LZ4-compressed EROFS `system_ext` of the
HyperOS 4 AVD images.

| SDK | SHA-256 | rustc commit | Release resolver | Share resolver |
| --- | --- | --- | --- | --- |
| Xiaomi 15 `dada` OS4.0.5.0.XOCCNXM | `7b545965…` | `ded5c06c` | matched | constructor `0x51b4d4`, 2 sites (`reader-first`) |
| HyperOS 4 AVD r6.2 (also the main AVD image) | `a428c566…` | `ded5c06c` | matched | constructor `0x51bac8`, 2 sites (`reader-first`) |
| Standalone copy, 11.4 MB with `.symtab` | `9a483d6c…` | `ded5c06c` | not matched | constructor `0x4ced08`, 2 sites (`reader-first`), root from drop glue |
| Xiaomi 17 Pro `pandora` OS4.0.8.0.XBLCNXM | `82f65d03…` | — | matched | constructor `0x4fce8c`, 2 sites (`shared-first`) |
| HyperOS 4 AVD r2 | `98380636…` | `ac68faa2` | not matched | `shared-first` layout (unretested locally; requires exact drop-glue & helper match) |

Physical Xiaomi 17 Pro (`pandora`, `OS4.0.8.0.XBLCNXM`) ships the same
`kSharedFirst` layout with machine-outlined drop helpers (`Arc<Shared>` at `+0`,
`BufReader` at `+8`, `Err`/`None` niche byte `2` at `+0x28`). Authenticating
that second layout and its exact 3-word outlined helpers extends sharing to
Xiaomi 17 Pro while staying fail-closed on unknown layouts and non-MAML widget
SDKs (`libnative_widget_sdk.so`).

### Home versions

The hook lives in the framework SDK, so the Home APK only matters through how
it reaches that SDK. Eleven Home builds, 8.01.02.4371 through 8.01.03.311
(including 9248/9258/9259/9261/9263), were checked:

- **Loading.** Every build loads `librust_maml_sdk.so` as a `DT_NEEDED` of
  `libapp_launcher.so`, which is the load event that installs the hook. None
  bundles its own copy.
- **Icon path.** Every build still references `init_maml` and
  `/data/system/theme/icons`, which is under a shared prefix.
- **FFI names.** Every SDK export name each build references exists in the
  phone SDK and the AVD r6.2 SDK. Both of those resolve with the release
  resolver matched.
- **Older SDKs.** From 8.01.02.7722 on, Home references exports the standalone
  SDK lacks (`set_image_priority_callback`, later `apply_widget_scale` and
  `set_dart_cancel_timer_callback`). From 8.01.02.8565 on, it also references
  exports r2 lacks. Those two SDKs therefore ship with older Home builds.

The receipt is `.artifacts/research/maml-zip-share-20261202/launcher-ffi.json`.
None of these builds was run on a device; only 9262 was.

### Evidence and limits

- `scripts/tests/maml-zip-share/run.py` reproduces the resolver and ownership
  checks on every SDK above. The supported SDKs are checked with both the given
  and the derived release root, and r2 must be rejected. The receipt is
  `.artifacts/research/maml-zip-share-20261202/results.json`.
- Not yet observed on the device:
  - eviction after a theme switch (the host test covers same-path replacement);
  - the Pad path (the hook follows the release hook's Phone-only gate);
  - Home builds other than 9262 at runtime (the static check above covers 11 builds);
  - the derived-root path, which only the standalone SDK uses; the phone takes
    the matched-root path.
