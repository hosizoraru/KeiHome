# Native Themes import compatibility

Verified on HyperOS `emulator-5580`, 2026-11-04. APKs are local research inputs,
excluded from source control. The version names below identify test fixtures;
production does not select a contract by an OEM version number.

| Fixture | Form factor | Local APK | SHA-256 | Resolved and reflected roles |
| --- | --- | --- | --- | --- |
| 11.5.4.0 / 11540 | Phone | `.artifacts/inputs/themes/thememanager.apk` | `089429477c7b33784e306a419e8684651bcad86f480e060cfb9bb8ed389a8659` | 13 / 13 (+ AI utils) |
| 11.5.4.1 / 11541 | Phone | `.artifacts/inputs/themes/Themes-11541.apk` | `65db2e6521e3059a36e2e4fab3a97f31ab711a0dbd483235088079ace1f44fc3` | 13 / 13 (+ AI utils) |
| 11.5.6.0 / 11560 | Phone | `.artifacts/inputs/themes/Themes-11560.apk` | `cbae7d380763a4d7844c33a53852ac4b4e77bee7b70a86646e142b79fca047fa` | 13 / 13 (+ AI utils) |
| 11.6.0.0 / 11600 | Phone | `.artifacts/inputs/themes/Themes-11600.apk` | `60020e69a2c8aa8adc98e1fa4fc81bcef5a1f1637a56860f49f967bf85119f68` | 13 / 13 (+ AI utils) |
| 11.6.2.2 / 11622 | Phone | `.artifacts/inputs/themes/Themes-11622.apk` | `9898efd265886aad1aa50dddbfc5977dc13450c77c1021f009ee75d6699c1ec4` | 13 / 13 (+ AI utils) |
| 11.6.5.0 / 11650 | Phone | `.artifacts/inputs/themes/Themes-11650.apk` | `46c34957cc406cedf7b20d0328c79c4df131e8a3a966a6ca6762228af5f1e67f` | 13 / 13 (+ AI utils) |
| 11.6.7.0 / 11670 | Phone | `.artifacts/inputs/themes/Themes-11670.apk` | `c4745e92cfac5c3c6a020cc606429da4c9e2cca197f6fa94d4cbab7d03faa36c` | 13 / 13 (+ AI utils) |
| 11.6.7.1 / 11671 | Phone | `.artifacts/inputs/themes/Themes-11671.apk` | `723d7237323283c2e2bbbba46b67c9aee224b32476d559e0690ba85291ba00f6` | 13 / 13 (+ AI utils) |
| 91.3.0.0-HD / 91300 | Pad | `.artifacts/inputs/themes/ThemesPad-91300.apk` | `77e5f4ea358b1e094c654c483a787fcdebcf0ff011b80ab87069d1b3f8f58d75` | 13 / 13 (+ AI utils) |
| 80.8.4.0 / 80840 | Fold | `.artifacts/inputs/themes/ThemesFold-80840.apk` | `1507b6bb0a775f8b34ae73f67097eb723aa33c6c90cfa6d66f343184f4bc844d` | 13 / 13 (no AI utils) |
| 80.8.6.0 / 80860 | Fold | `.artifacts/inputs/themes/ThemesFold-80860.apk` | `413c16ab3a67fb0726fd1fe1f616954297225db0aa645f9bffb7f77931d780d1` | 13 / 13 (+ AI utils) |
| 80.8.9.1 / 80891 | Fold | `.artifacts/inputs/themes/ThemesFold-80891.apk` | `0d8540989653e32131cc189581780dbbd2e35e43e0cb75fdc6311791320391ba` | 13 / 13 (+ AI utils) |
| 80.9.6.0 / 80960 | Fold | `.artifacts/inputs/themes/ThemesFold-80960.apk` | `a70c21fa153194130bbe9f91854300304dacd085299888095cbab9fd2e8a3b7c` | 13 / 13 (+ AI utils) |
| 81.0.3.0 / 81030 | Fold | `.artifacts/inputs/themes/ThemesFold-81030.apk` | `9784d11ad1e0d47e969470ef49ac0a59c8a5b98a1a41a32b4019b3a6eac16298` | 13 / 13 (+ AI utils) |

All fourteen retained APK signatures verify with the same MIUI certificate SHA-256:
`c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025`.

## Production contract

`ThemeImportProfile` uses DexKit structural method signatures, call-graph
relationships, and string anchors (`theme-import-roles-v4:`) to resolve all 13
roles (`rights`, `downloadRights`, `apply`, `removeObserver`, `detailReady`,
`validate`, `parent`, `inner`, `registry`, `iconContext`, `controllerManager`,
`lookup`, and `appContext`) without hardcoding obfuscated internal class names
or OEM version tables. It rejects missing or ambiguous roles, verifies the full
`HostContract` (classloader identity, constructors, and `LiveData`/`Observer`
signatures) eagerly in the host loader, and invalidates cached entries when the
installed APK identity or contract verification fails.

Across all fourteen retained fixtures—including fully R8-obfuscated Fold
builds—the structural resolver covers every fixture without a version-specific
branch or a broader, less selective matcher. This is evidence for these
fixtures, not a promise that every future APK has the same contract.

## Repeatable device diagnostics

`ThemeImportProfileDeviceTest` always inspects the installed Themes APK. The
optional `themesApks` instrumentation argument accepts a JSON array containing
up to 16 additional APK paths. The older `previousThemesApk` argument remains
available. Fixture versions are diagnostic metadata, not matching conditions.

Each fixture must independently resolve the complete role set. A separate
`PathClassLoader` then loads that fixture's classes, with the installed Themes
application's shared-library files as its parent. The test reflects every
resolved method and checks that the declaring class belongs to that fixture's
loader. It does not initialize or run the fixture application. The MIUI shared
libraries are necessary: a boot-only parent cannot resolve native MIUI model
dependencies and would report a misleading reflection failure.

With the matching Debug target and Android test APK installed, stage the two
older APKs as read-only files and run:

```bash
adb -s emulator-5580 shell mkdir -p /data/local/tmp/keihome-theme-profile-fixtures
adb -s emulator-5580 push .artifacts/inputs/themes/thememanager.apk /data/local/tmp/keihome-theme-profile-fixtures/11540.apk
adb -s emulator-5580 push .artifacts/inputs/themes/Themes-11541.apk /data/local/tmp/keihome-theme-profile-fixtures/11541.apk
adb -s emulator-5580 shell chmod 0444 /data/local/tmp/keihome-theme-profile-fixtures/11540.apk /data/local/tmp/keihome-theme-profile-fixtures/11541.apk
adb -s emulator-5580 shell am instrument -w -r \
  -e class os.kei.hyper.home.xposed.ThemeImportProfileDeviceTest \
  -e themesApks "'[\"/data/local/tmp/keihome-theme-profile-fixtures/11540.apk\",\"/data/local/tmp/keihome-theme-profile-fixtures/11541.apk\"]'" \
  os.kei.hyper.home.test/androidx.test.runner.AndroidJUnitRunner
```

The successful run reports `OK (2 tests)`, including rejection of an unrelated
APK. The per-fixture versions, resolved descriptors and timings are written to
the target App's `cache/theme-import-profile-diagnostics.json`. The checked run
is preserved as `three-version-device-tests.log` and `three-version-roles.json`
under `.artifacts/research/themes-11560-20261104/`.

## Live acceptance

The AVD's Themes app was updated in place from 11.5.4.1 to 11.5.6.0, keeping
native data. The new host cold-resolved all 11 roles and installed its import
and converted-icon approval hooks. No launcher-native payload reload was
needed. A new ColorOS Daylight ART+ module returned `IMPORTED` with
`convertedReady=true`; its automatic native apply completed, and the App's
applied-state card changed to Daylight, with 778 resources / 727 night resources
and 531 downloaded-fallback packages. Live import/application receipts, final Release identity, screenshots
and process continuity are recorded in that directory's `acceptance.json`.
Physical-device acceptance is separate.

## Deployment log rotation

The diagnostic APK installation coincided with LSPosed rotating its module
log. Hot reload completed, but the old deployment reader kept tailing the
previous filename. `deploy-hyperos-avd.py` now records every existing module
log's inode and byte offset, and includes newly created, replaced or truncated
streams while waiting for fresh API 102 reconciliation. Existing bytes cannot
replay an old acknowledgement. Four host regression tests cover append,
rotation, stale-log exclusion, replacement and truncation.

## Slow native results

Pending imports now request the receipt again at 15, 45, 90, 150, 240 and
360 seconds from the original request. These are status queries for the same
token/user/source/timestamp, not repeated imports or applications. Queries
remain sequential, retain consumed attempts across foreground observer
re-entry, and stop on terminal results or operation replacement. A 30-second
scheduling grace permits the final query to run under load.

Automatic queries run only while the relevant App page is observed in the
foreground. Exhausting the automatic budget leaves a neutral pending state
and a manual query action; it does not manufacture a failed theme result.
Legacy requests without a trustworthy timestamp remain manually recoverable.
Late receipts still use the original identity checks and single-use apply
receipt. Queued publications revalidate the operation before committing, and
manual/automatic query nonces strictly increase even in the same clock tick.

The English, Chinese and Japanese pending text explains that large packs may
take several minutes. Explicit native failures remain errors. Focused tests
cover foreground cancellation, replacement, clock reset, late receipt replay,
query serialization and dispatcher jitter at the final scheduled query.

## Perfect HyperOS4 import investigation

The November 20 report showed a generated HyperOS4 ZIP with original dynamic
icons, light/dark adaptation and installed-app filtering enabled. The card
showed a local pack and a system-theme operation failure. At export time the
reporter's device was a REDMI K100 Pro Max on `OS4.0.7.0.XGNCNXM`, with Home
`801029248` and KeiHome `113000647`. The supplied App archive contained process
start events. Neither supplied archive contained a matching import failure
receipt, and the reporter's ZIP was unavailable.

The same options on a Xiaomi 17 Pro with `OS4.0.8.0.XBLCNXM`, Home `801030308`
and Themes `11560` produced a native `IMPORTED` receipt with
`convertedReady=true`. The older icon-pack path from b0647 also produced that
receipt on the same phone. The installed app set and system build differ from
the report, so these runs establish compatibility for the local fixtures.

Signed b0659 regenerated the same configuration on that phone with 118
mappings, 112 installed matches and 15 dynamic icons. Updating the system import
returned `ALREADY_IMPORTED` with `convertedReady=true` and applied the verified
component. The previously applied component was then restored and matched its
pre-test SHA-256. The Home, SystemUI and `system_server` processes kept their
identities. Request-expiry and receipt-query boundaries were exercised by host
tests rather than by delaying the device import.

| Boundary | Failure and recovery |
| --- | --- |
| Local source to MTZ | Local generation and native import are distinct results. Native resource validation and packaging failures happen before submission and retain the generated ZIP for another import attempt. Preparation records the stage and exception chain. |
| MTZ handoff | The system worker checks the request deadline both before and after copying. An expired request that has never reached Themes now completes with a terminal failure and clears the pending App operation. Receipt queries advance their own nonce while the copy remains owned by the original operation. |
| Themes import | Contract resolution, staging storage and the native import reply can fail. After submission, a timeout or an ambiguous inventory leaves the same request pending reconciliation. Rechecks query the saved operation without submitting it again. |
| App receipt | A worker only marks delivery handled after the App acknowledges it. A missing acknowledgement can be replayed from the persisted receipt. Terminal errors and uncertain waits are recorded for App log export even when the original screen is gone or its wait ended. |

Device receipts and the locally generated ZIP are retained under
`.artifacts/research/perfect-system-import-20261122/`.

## Opening a saved icon pack

Themes 11.5.6.0 resolves `ViewLocalResource` using the local component ID
in the URI fragment. If that ID is absent from its library, the detail
activity tries the requested group and item indexes, which default to the
first entry. This can open an unrelated icon pack after the user removes
an older import from Themes.

KeiHome sends `-1` for both indexes so the local ID alone selects the
record. A missing ID closes the manual detail and invokes the existing
reimport guidance. The same intent is used for automatic apply, which still
requires a matching import authorization. Verified with a missing record,
a manual HyperOS4 apply, and an automatic iOS apply on Themes 11.5.6.0.

## Themes 11.6.0.0 (11600) audit and hardening (November 28)

DexSQL inspection of `com.android.thememanager` `11.6.0.0` (`versionCode=11600`,
`minSdkVersion=34`, `targetSdkVersion=35`, `compileSdkVersion=36`, 6 DEX files,
SHA-256 `60020e69a2c8aa8adc98e1fa4fc81bcef5a1f1637a56860f49f967bf85119f68`) confirmed full
compatibility across every hooked and reflected contract:

- **12 / 12 `ThemeImportProfile` roles**: All 12 roles (`rights`, `downloadRights`, `apply`,
  `detailReady`, `validate`, `parent`, `inner`, `registry`, `iconContext`, `controllerManager`,
  `lookup`, `appContext`) preserve identical descriptors and opcode counts relative to `11.5.6.0`.
  On the physical Xiaomi 17 Pro (`192.168.31.12:5325`), the installed `11.6.0.0` process already
  resolved and cached all 12 roles under `code_cache/keihome-theme-profile/`.
- **Forward-hardened `lookup` disambiguation**: `MemoryDataManager` has two `Map.get`
  `(String) -> Resource` methods (`qrj` backed by the `localId` map `p`, and `n7h` backed by the
  `onlineId` map `i`), and `qrj` previously relied on a single caller that also called
  `Resource.getLocalId()`. `ThemeImportProfile.inspect` now prefers the direct `ThemeDetailActivity`
  `"ViewLocalResource"` caller anchor (verified unique in both `11.5.6.0` and `11.6.0.0`) before
  falling back to the `Resource.getLocalId()` caller check.
- **Bytecode & Manifest verification**:
  - `ResourceApplyHelper.toq` keeps all 11 parameters with `args[8]` (`withRelateResource`) gating
    `ApplyThemeInfo.getRelatedCodeSet()`.
  - `ThemePCService` keeps a single non-static `Binder` field (`k`), `IThemePCService$Stub.onTransact`
    keeps codes `2` (`importResource`) and `5` (`getLocalResources`), and `ThemePCService.ld6` / `qrj`
    preserve the JSON import/inventory schema.
  - `ApplyThemeTask.n5r1` still emits `ThemeStatus.status = 98` (`0x62`) on completion and launches
    `ApplyValidateThemeTask`, whose instance fields still contain one `Set` (`zy`) and one `Resource` (`toq`).
  - `ThemeDetailActivity.v0af` retains `ViewLocalResource` fragment lookup and `-1` group/index handling;
    `ThemeTabActivity`, `ThemeRuntimeDataProvider` (`com.android.thememanager.provider`), and
    `ThemeProvider` (`com.android.thememanager.theme_provider`) remain exported in the manifest.

## Import bridge coexistence, rebind recovery, and diagnostics (November 30)

Investigating user reports of persistent `onNullBinding` failures alongside third-party closed-source
Themes Xposed modules (such as ThemeKit) identified five structural weaknesses along the
`ThemePcBridge` <-> `ThemeIconImportRuntime` path, resolved without dirty workarounds:

- **Private-action priority isolation (`keihome.theme.icon_import.bind.v2`)**:
  `ThemeIconImportRuntime` now hooks `ThemePCService.onBind(Intent)` at
  `XposedInterface.PRIORITY_HIGHEST` (`2147483647`, above default `50` and legacy Xposed/YukiHookAPI
  `10000`). Only KeiHome's exclusive `PRIVATE_ACTION` short-circuits directly to the guarded Binder;
  all other intents call `chain.proceed()` untouched so co-installed Themes modules remain unaffected
  and cannot shadow or overwrite KeiHome's private bind to `null`.
- **Fail-closed diagnostic Binder (`IThemeImportBridgeDiagnostic.v1`)**:
  If `ThemeImportProfile.resolve`, non-bridge hook installation, or `resolveNativePcBinder` fails,
  KeiHome never permits import (`2`), inventory (`5`), or grant opcodes, and installs
  `ThemeImportDiagnosticRuntime` on `ThemePCService.onBind` (authenticated strictly to `SYSTEM_UID`)
  so `ThemePcBridge` reports the exact Themes version and failure cause instead of an opaque
  `onNullBinding`.
- **Resilient native Binder resolution & multi-process profile cache**:
  `resolveNativePcBinder` walks superclasses up to `Service`, inspects both `IBinder` and
  `IInterface` (`.asBinder()`) fields, and deduplicates by identity. `ThemeImportProfile` removes the
  `mkdirs()` TOCTOU race and writes cache files via per-PID atomic rename so cache I/O races across
  Themes sub-processes never discard a verified profile.
- **Pre-action transient rebind retry & clean error labels**:
  `ThemePcBridge.withNativeImporter` retries transient pre-action `onNullBinding`, pre-connect
  disconnect, and `Themes import bridge retired` errors up to 3 times (`250 ms` / `500 ms` backoff)
  while guaranteeing `action` never runs more than once. `NativeIconPackManager.formatImportFailureMessage`
  replaces R8-minified exception names (such as `wp5:`) with stable diagnostic labels.

## Themes 11.6.2.2 (11622) audit, hardening, and 5-version verification (December 3)

DexSQL inspection of `com.android.thememanager` `11.6.2.2` (`versionCode=11622`,
`minSdkVersion=34`, `targetSdkVersion=35`, `compileSdkVersion=36`, 6 DEX files,
SHA-256 `9898efd265886aad1aa50dddbfc5977dc13450c77c1021f009ee75d6699c1ec4`,
signing cert `c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025`, retained at
`.artifacts/inputs/themes/Themes-11622.apk`) against `11.6.0.0` (`11600`) confirmed full
compatibility and surfaced targeted runtime hardening:

- **Bytecode & manifest diff (`11600` -> `11622`)**:
  - 11 of the 12 previous `ThemeImportProfile` roles have 100% identical `opcode_hex`.
  - The sole changed role (`downloadRights`, `DrmService.k`) grew from 236 to 263 opcodes only to
    add an early return after `copy MILanPro rights` and a trailing `DrmRightsLogger` telemetry
    call; its signature, `GettingRightsResponse(int)` constructor, and `RIGHTS_SUCCESS = 100000`
    are unchanged.
  - `ThemePCService`, `IThemePCService$Stub` (opcodes `2`/`5`), `ThemeProvider.call`,
    `ThemeRuntimeDataProvider.query`, `ThemeDetailActivity` (`onCreate`/`v0af`/`yqrt`),
    `ApplyValidateThemeTask` fields (1 `Set`, 1 `Resource`), and manifest `exported="true"`
    contracts are unchanged.
- **Unambiguous `LiveData.removeObserver` role (`theme-import-roles-v3:`)**:
  - DexSQL confirmed that obfuscated `androidx.lifecycle.LiveData` declares two `(Observer) -> void`
    methods (`h` with literal `"removeObserver"` and `x2` with literal `"observeForever"`), so the
    old signature-only fallback in `NativeIconAutoApply` could invoke `observeForever` during
    cleanup or API 102 retirement.
  - `ThemeImportProfile` now resolves `"removeObserver"` as its 13th role (bumping the cache
    identity prefix to `theme-import-roles-v3:` so warm `v2` caches automatically re-inspect),
    requires `downloadRights` to invoke `GettingRightsResponse.<init>`, and fails closed when
    `lookup` matches multiple `ViewLocalResource` callers.
- **Auto-apply, appearance-variant, and bridge hardening**:
  - `NativeIconAutoApply` uses the resolved `removeObserver` method, validates the observer contract
    and attaches the observer before consuming the single-use ticket under a shared lock, switches
    deferred callbacks to a single main-thread `Handler` with `WeakReference` capture, and
    deduplicates status-`98` completion. `ThemeIconImportRuntime.retire()` cancels pending
    `detailReady` posts both when closing admission and after draining admitted hooks.
  - `IconPackImportMonitor` passes the request's user-scoped `Context` to `authorizeAutoApply` and
    rolls back only what a failed appearance registration changed (restoring replaced or evicted
    entries in `ConvertedIconRuntime` without deleting a previously working registration).
  - `ThemeAppearanceVariants` writes content-addressed `<sha256>.icons` copies before atomic
    receipt persistence (falling back to legacy `light.icons`/`dark.icons`), verifies active-file
    identity in `sync()` before updating `known` or `Prepared`, and ages out fresh preview exports
    after 60 s instead of sweeping them immediately.
  - `ThemePcBridge.verifyPcBinder` classifies dead binders, empty post-death descriptors, and
    `RemoteException` during `interfaceDescriptor` or `READ_DIAGNOSTIC` as retryable transport
    failures; `ConvertedIconGrants.validates` aligns field/null checks with `ThemeConvertedGuard`.
- **5-version real-device verification (`pandora` / Xiaomi 17 Pro `OS4.0.8.0.XBLCNXM`, SDK 37)**:
  - `ThemeImportProfileDeviceTest` passed `OK (2 tests)` in `2.114s` across all 5 real MIUI Themes
    APKs (`11.5.4.0/11540`, `11.5.4.1/11541`, `11.5.6.0/11560`, `11.6.0.0/11600`, and live
    installed `11.6.2.2/11622`), resolving all 13 roles (including `LiveData.h(Observer)` as
    `removeObserver`, `260–494 ms` per APK) and rejecting an unrelated APK.
  - Note: live icon-pack import and auto-apply were not triggered on `pandora` to preserve the
    device's active theme and launcher state; API 102 hot reload of `com.android.thememanager`
    `11.6.2.2` (`11622`) was verified in place after installing the clean Release APK.

## Themes 11.6.5.0 (11650) & 11.6.7.0 (11670) audit and 7-version verification (December 20)

DexSQL inspection of `com.android.thememanager` `11.6.7.0` (`versionCode=11670`,
`minSdkVersion=34`, `targetSdkVersion=35`, `compileSdkVersion=36`, 6 DEX files, `78,596,338` bytes,
SHA-256 `c4745e92cfac5c3c6a020cc606429da4c9e2cca197f6fa94d4cbab7d03faa36c`, signing cert
`c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025`, retained at
`.artifacts/inputs/themes/Themes-11670.apk`) against `11.6.5.0` (`11650`, SHA-256
`46c34957cc406cedf7b20d0328c79c4df131e8a3a966a6ca6762228af5f1e67f`, pulled from `hongkong` Phone
AVD and retained at `.artifacts/inputs/themes/Themes-11650.apk`):

- **Bytecode & manifest diff (`11650` -> `11670`)**:
  - All 13/13 `ThemeImportProfile` roles have 100% identical descriptors, access flags,
    instruction counts, and raw `opcode_hex`.
  - All 164 methods across `ThemePCService`, `IThemePCService$Stub` (opcodes `2`
    `importResource`, `5` `getLocalResources`, `6` `deleteResources`), `ThemeProvider`
    (`getUsingIconInfo`/`isDefaultIcon`), `ThemeRuntimeDataProvider` (`icons` projection),
    `ResourceRightsHelper`, `ResourceApplyHelper` (`args[8]` = `withRelateResource`),
    `DrmService` (`GettingRightsResponse(int)` + `RIGHTS_SUCCESS = 100000`),
    `ApplyValidateThemeTask` (single `Set` + single `Resource`), `ApplyThemeTask`
    (`ThemeStatus.status = 98`), and `ThemeApplyUtils` are unchanged.
  - All 163 methods across `com.android.thememanager.aiicon.*` and
    `com.xiaomi.taiyi.api.iconisr.*`, `MiuiModIconService` (`com.miui.icon.IMiuiModIcon`, return
    codes `0`/`-3`, process `com.android.thememanager.aiicon`), SharedPreferences exclusion keys
    (`ai_hd_icon_cloud`/`cloudBlacklist`, `ai_hd_icon`/`secretCodeBlacklist`), and the 38-package
    hardcoded blacklist `a9` are unchanged.
  - The sole delta in `ThemeImportManager` (`fu4`, `o1t`) adds `ThemeLogger` persistent file
    logging with no behavioral change.
- **Runtime hardening**:
  - `ThemeAiIconUpscaler.resolveAiUtilsFromClass` switched from `firstOrNull` to fail-closed
    uniqueness checks (`singleOrNull` for `loadModel`/`processBuffer`/`releaseModel`, and
    rejecting `> 1` matches for optional `isFeatureSupported`) with unit test coverage in
    `ThemeAiIconUpscalerTest`.
- **7-version AVD verification & live runtime acceptance (`hongkong` / `emulator-5584`, `OS4.0.100.1`, SDK 37)**:
  - Updated `com.android.thememanager` in place on `hongkong` from `11.6.5.0` (`11650`) to
    `11.6.7.0` (`11670`).
  - `ThemeImportProfileDeviceTest` passed `OK (2 tests)` in `4.038s` across all 7 real Themes
    APKs (`11540`..`11650` + live installed `11670`, `399–790 ms` per APK, `610 ms` on `11670`)
    and refused an unrelated APK.
  - Clean Release deployment (`124001419 -> 124001420`) succeeded via API 102 hot reload across
    all 10 observed targets (`failed=0, unknown=0`), including live `com.android.thememanager`
    `11.6.7.0` (PID `17159`: `Installed private Themes import and converted-icon approval hooks`,
    `794 ms`).
  - Live `ThemeProvider` (`getUsingIconInfo`, `isDefaultIcon`), `ThemeRuntimeDataProvider`
    (`icons`), `ThemePcBridge` (`READ_AI_ICON_EXCLUSIONS` -> `Loaded OEM AI HD icon exclusions:
    cloud=0 secret=0`), and `AiHdIcon` Taiyi NPU environment probe all succeeded on `11.6.7.0`
    with `tombstones delta == 0` and an empty crash buffer. Note: full end-to-end MTZ import +
    auto-apply mutation was not re-triggered to preserve the AVD's existing applied pack.

## Themes 11.6.7.1 (11671) audit and 9-version verification (December 27)

DexSQL inspection of `com.android.thememanager` `11.6.7.1` (`versionCode=11671`,
`minSdkVersion=34`, `targetSdkVersion=35`, `compileSdkVersion=36`, 6 DEX files, `56,529,996` bytes,
SHA-256 `723d7237323283c2e2bbbba46b67c9aee224b32476d559e0690ba85291ba00f6`, MIUI signing cert
`c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025`, pulled from `pandora` on
2026-12-27 and retained at `.artifacts/inputs/themes/Themes-11671.apk`) against `11.6.7.0`
(`11670`) confirmed full zero-regression compatibility:

- **Full-APK bytecode, string, call-graph, and manifest diff (`11670` -> `11671`)**:
  - Across all `6,779` classes and `42,226` defined methods under `com.android.thememanager.*`,
    the **only** opcode-count change is `com.android.thememanager.basemodule.analysis.plugin.AdTrackPlugin`
    (`+91` opcodes), paired with bundling `com.miui.analytics.*` (`+4` classes) and
    `com.xiaomi.analytics.*` (`+58` classes) plus compressed DEX entries and `armeabi-v7a` libs in
    the OTA build.
  - All `13 / 13` `ThemeImportProfile` roles, all `321` core contract methods (`ResourceRightsHelper`,
    `DrmService`, `ResourceApplyHelper`, `ApplyValidateThemeTask`, `ResourceHelper`,
    `AppInnerContext`, `ResourceContextManager`, `ThemeController`, `ResourceDataManager`,
    `MemoryDataManager`, `AppContextManager`, `ThemePCService`, `IThemePCService$Stub` opcodes
    `2`/`5`/`6`, `ThemeStatus`), all `25` `ThemeProvider`/`ThemeRuntimeDataProvider` methods, all
    `153` `LiveData`/`ThemeDetailActivity`/`ApplyThemeTask`/`ThemeApplyUtils`/`ThemeImportManager`
    methods, all `196` `aiicon`/`iconisr`/`MiuiModIconService`/`IMiuiModIcon` methods (including
    all `38` hardcoded blacklist strings in `MiuiAiHdIconManager.<clinit>`), all `32` inspected
    fields, and all `110` exported manifest components are 100% identical to `11.6.7.0`.
- **Expanded multi-version device contract test**:
  - Extended `ThemeImportProfileDeviceTest` to reflectively verify `ThemePCService.onBind(Intent)`
    (`IBinder`), `ApplyValidateThemeTask` unique non-static `Set` + `Resource` fields,
    `ThemeStatus(String)` + public `int status`, and `ThemeAiIconUpscaler.resolveAiUtilsFromClass`
    on every fixture APK in addition to the 13 DexKit roles.
  - Copied `ThemesPad-91300.apk` (`91.3.0.0-HD / 91300`, SHA-256
    `77e5f4ea358b1e094c654c483a787fcdebcf0ff011b80ab87069d1b3f8f58d75`, from `yingtian` Pad AVD)
    into `.artifacts/inputs/themes/ThemesPad-91300.apk` so all 9 retained fixtures (8 Phone + 1 Pad
    HD) are tested together.
- **9-version AVD verification & live runtime acceptance (`hongkong` `emulator-5584` + read-only `pandora`)**:
  - Updated `com.android.thememanager` in place on `hongkong` from `11.6.7.0` (`11670`) to
    `11.6.7.1` (`11671`).
  - `ThemeImportProfileDeviceTest` passed `OK (2 tests)` in `17.348s` across all 9 APKs
    (`11540`..`11670` + `91300` + live installed `11671`, resolving `13 / 13` roles and
    `MiuiAiHdIconUtils` on every APK—including Pad `91300`'s obfuscated `ThemeDetailActivity.cfr`
    vs Phone `yqrt`—and rejecting an unrelated APK). `ThemeProviderInputStreamDeviceTest` passed
    `OK (7 tests)` in `0.144s`.
  - Clean Release deployment on `hongkong` (`124001467 -> 124001468`) succeeded via API 102 hot
    reload across all `10 / 10` observed targets (`failed=0, unknown=0`), including live
    `com.android.thememanager` `11.6.7.1` (PID `28062`: `Loaded 13 method roles in 218ms`,
    `Installed private Themes import and converted-icon approval hooks`) and
    `com.android.thememanager.aiicon` (PID `9013`), with `tombstones delta == 0`.
  - Live `ThemeProvider` (`getUsingIconInfo`, `isDefaultIcon`), `ThemeRuntimeDataProvider`
    (`icons`), and live `ThemePcBridge` (`READ_AI_ICON_EXCLUSIONS` ->
    `Loaded OEM AI HD icon exclusions: cloud=0 secret=0`) all succeeded on `hongkong` `11.6.7.1`.
  - Read-only physical-device check on `pandora` (`OS4.0.10.0.XBLCNXM`, live `11.6.7.1` PID `3495`)
    confirmed cached `theme-import-roles-v3` (`13 / 13` roles) and working `ThemeProvider` /
    `ThemeRuntimeDataProvider` with zero theme or layout mutation. Note: end-to-end MTZ import +
    auto-apply mutation was not re-triggered on `hongkong` or `pandora` to preserve existing active
    icon packs.

## Themes Fold 80.8.4.0–81.0.3.0 (80840–81030) theoretical adaptation & 14-version v4 verification (December 27)

DexSQL inspection of five Xiaomi Fold `com.android.thememanager` APKs (`80.8.4.0/80840`,
`80.8.6.0/80860`, `80.8.9.1/80891`, `80.9.6.0/80960`, and `81.0.3.0/81030`; all
`minSdkVersion=34`, `targetSdkVersion=35`, `compileSdkVersion=35`, MIUI signing cert
`c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025`, archived under
`.artifacts/inputs/themes/ThemesFold-*.apk`) revealed aggressive R8 class-name obfuscation
relative to Phone/Pad builds and drove a structural resolver rewrite (`theme-import-roles-v4:`):

- **Fold R8 obfuscation findings**:
  - Seventeen internal ThemeManager classes (`ResourceRightsHelper`, `ResourceApplyHelper`,
    `DrmService`, `GettingRightsResponse`, `ResourceContext`, `NewResourceContext`,
    `ResourceHelper`, `ResourceContextManager`, `AppInnerContext`, `ThemeController`,
    `ResourceDataManager`, `MemoryDataManager`, `AppContextManager`, `ApplyValidateThemeTask`,
    etc.) plus `androidx.lifecycle.MutableLiveData` (`androidx.lifecycle.fti`) and
    `androidx.lifecycle.Observer` (`androidx.lifecycle.jp0y`) are renamed across all five Fold
    builds.
  - Stable kept anchors across all 14 builds include `Resource`, `RelatedResource`,
    `ResourceResolver`, `ApplyThemeInfo`, `ThemeStatus`, `ThemeDetailActivity`, `ThemePCService`,
    `IThemePCService$Stub` (opcodes `2`/`5`/`6`), `ThemeProvider`, `ThemeRuntimeDataProvider`,
    `androidx.lifecycle.LiveData`, `ResourceContext.{getNewResourceContext,setNewResourceContext,getResourceCode}`,
    and (on `80.8.6.0`–`81.0.3.0`) `MiuiAiHdIconUtils` & `MiuiModIconService`.
  - Fold `80.8.4.0` (`80840`) predates AI HD Icons entirely (no `aiicon`/`iconisr` classes or
    `MiuiModIconService`), exposing a cold-start fail-open condition in `AiHdIconSystemRuntime`
    that is now fixed fail-closed (see `docs/ai-hd-icons.md`).
- **Structural `theme-import-roles-v4:` resolver & eager `HostContract`**:
  - `ThemeImportProfile.inspect()` replaces hardcoded internal class names with DexKit 2.3.1
    `searchPackages(...)` + exact-package checks, pure-metadata parameter-type queries (avoiding
    full-APK `kMethodUsingString` warmup), direct call-graph propagation from `rights.invokes`
    (`parent`, `controllerManager`) and `apply.invokes` (`iconContext`, `registry`, `inner`), and
    forward `ThemeDetailActivity` `"ViewLocalResource"` resolution for `lookup`.
  - `ThemeImportProfile.verifyContract(loader)` eagerly validates all 13 reflected methods via
    `HostDescriptorReflector`, verifies all 15 host classes belong to the host `ClassLoader`,
    resolves declared constructors (`ThemeController`, `ResourceResolver`,
    `GettingRightsResponse`, `ThemeStatus`, `MutableLiveData`) with `isAccessible = true` for
    package-private R8 types, and resolves `LiveData.observe` plus the single-abstract-method
    `Observer` callback method.
  - `ThemeIconImportRuntime`, `ThemeConvertedGuard`, `ConvertedIconGrants`, and
    `NativeIconAutoApply` consume `HostContract` directly with zero hardcoded obfuscated class
    names. `ThemeIconImportRuntime` initializes `contract`/`grants` eagerly in its constructor
    and opens `HookGroup(xposed, oldHooks)` before preflight so API 102 hot-reload failures roll
    back cleanly. `ThemeImportProfile.resolveInstalled()` also runs `validateContract` before
    accepting cached entries or persisting fresh ones, preventing poisoned caches from sticking in
    diagnostic mode.
- **Verification & theoretical scope**:
  - **Local JVM & R8 Release**: targeted unit tests (`ThemeImportProfileCacheTest`,
    `NativeIconAutoApplyTest` with separate-package obfuscated `FoldHost` fixture,
    `ThemeAiIconUpscalerTest`, `AiHdIconServiceAvailabilityTest`) plus `:app:assembleRelease`
    (`minifyReleaseWithR8`, `lintVitalRelease`, `verifyReleaseBuiltinIconStore`) all passed.
  - **14-version instrumentation on `hongkong` (`emulator-5584`, `OS4.0.100.1`, SDK 37)**:
    Fold APKs were staged **read-only** as fixtures and **never installed** on Phone/Pad devices.
    `ThemeImportProfileDeviceTest` passed `OK (2 tests)` across all 14 APKs (`8` Phone + `1` Pad
    HD + `5` Fold), resolving `13 / 13` roles and passing `verifyContract(loader)`,
    `ThemePCService.onBind`, and `ApplyValidateThemeTask` field checks on every APK (`aiUtils=false`
    on `80.8.4.0`, `true` on the other 13), while rejecting an unrelated APK.
    `ThemeProviderInputStreamDeviceTest` passed `OK (7 tests)`.
  - **Minified Release API 102 hot reload & live `v4` cache migration (`hongkong`)**:
    Deployed Release `124001470 -> 124001471` via `deploy-hyperos-avd.py` (`9 / 9` observed
    targets succeeded, `failed=0, unknown=0`, critical PIDs preserved, `tombstones delta == 0`).
    Waking live `com.android.thememanager` `11.6.7.1` (PID `18445`) rebuilt `fast-identity-v1.json`
    to `theme-import-roles-v4:` (`Loaded 13 method roles in 675ms`,
    `Installed private Themes import and converted-icon approval hooks`).
  - **Boundary note**: Fold adaptation is **theoretical**—verified via DexSQL bytecode audit,
    isolated `PathClassLoader` contract reflection on all five Fold APKs, and separate-package
    obfuscated JVM tests, without live execution on physical Xiaomi Fold hardware.
