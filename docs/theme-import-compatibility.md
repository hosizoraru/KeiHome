# Native Themes import compatibility

The matrix covers 28 APKs. All 28 CN Phone, Pad, Fold and Global fixtures have
isolated device reflection evidence on `hongkong` (`27` previously also verified
on `yingtian`); `ThemesPad 91.3.2.0-HD` and Global live runtime execution are
theoretical. APKs are local research inputs, excluded from source control.
The version names below identify test fixtures; production does not select a
contract by an OEM version number.

| Fixture | Form factor | Local APK | SHA-256 | Contract evidence |
| --- | --- | --- | --- | --- |
| 11.5.4.0 / 11540 | Phone | `.artifacts/inputs/themes/thememanager.apk` | `089429477c7b33784e306a419e8684651bcad86f480e060cfb9bb8ed389a8659` | 13 / 13 (+ AI utils) |
| 11.5.4.1 / 11541 | Phone | `.artifacts/inputs/themes/Themes-11541.apk` | `65db2e6521e3059a36e2e4fab3a97f31ab711a0dbd483235088079ace1f44fc3` | 13 / 13 (+ AI utils) |
| 11.5.6.0 / 11560 | Phone | `.artifacts/inputs/themes/Themes-11560.apk` | `cbae7d380763a4d7844c33a53852ac4b4e77bee7b70a86646e142b79fca047fa` | 13 / 13 (+ AI utils) |
| 11.6.0.0 / 11600 | Phone | `.artifacts/inputs/themes/Themes-11600.apk` | `60020e69a2c8aa8adc98e1fa4fc81bcef5a1f1637a56860f49f967bf85119f68` | 13 / 13 (+ AI utils) |
| 11.6.2.2 / 11622 | Phone | `.artifacts/inputs/themes/Themes-11622.apk` | `9898efd265886aad1aa50dddbfc5977dc13450c77c1021f009ee75d6699c1ec4` | 13 / 13 (+ AI utils) |
| 11.6.5.0 / 11650 | Phone | `.artifacts/inputs/themes/Themes-11650.apk` | `46c34957cc406cedf7b20d0328c79c4df131e8a3a966a6ca6762228af5f1e67f` | 13 / 13 (+ AI utils) |
| 11.6.7.0 / 11670 | Phone | `.artifacts/inputs/themes/Themes-11670.apk` | `c4745e92cfac5c3c6a020cc606429da4c9e2cca197f6fa94d4cbab7d03faa36c` | 13 / 13 (+ AI utils) |
| 11.6.7.1 / 11671 | Phone | `.artifacts/inputs/themes/Themes-11671.apk` | `723d7237323283c2e2bbbba46b67c9aee224b32476d559e0690ba85291ba00f6` | 13 / 13 (+ AI utils) |
| 91.0.7.0-HD / 91070 | Pad | `.artifacts/inputs/themes/ThemesPad-91070.apk` | `e55558cfbc2b4da00dd56cbc1673d356dd2f6f99e7efdb8a608ceb4fc4f93a6f` | 13 / 13 (+ AI utils, Pad bridge) |
| 91.1.3.0-HD / 91130 | Pad | `.artifacts/inputs/themes/ThemesPad-91130.apk` | `7f6f8a33ceb40527d642d88759a9d85b69c24ffeb0e2432d7f4617993341fb2b` | 13 / 13 (+ AI utils, Pad bridge) |
| 91.1.4.0-HD / 91140 | Pad | `.artifacts/inputs/themes/ThemesPad-91140.apk` | `892beace5d878a2e0102e6995ced01ccbde2b559e307a8223761ab51726eb19b` | 13 / 13 (+ AI utils, Pad bridge) |
| 91.1.6.0-HD / 91160 | Pad | `.artifacts/inputs/themes/ThemesPad-91160.apk` | `3b3a9cc888639ce224d9a72326c2532d7318c34850914dd1b2c6016c575be38e` | 13 / 13 (+ AI utils, Pad bridge) |
| 91.1.9.0-HD / 91190 | Pad | `.artifacts/inputs/themes/ThemesPad-91190.apk` | `aa12d0b449bf34e5f8437db8f5690bab30ddf95122351042098ff8cad5e4e340` | 13 / 13 (+ AI utils, Pad bridge) |
| 91.2.1.0-HD / 91210 | Pad | `.artifacts/inputs/themes/ThemesPad-91210.apk` | `ef915fe57f81bc19696c41f9289b55a689bd506f143e002337dd70d5b21b2b71` | 13 / 13 (+ AI utils, Pad bridge) |
| 91.2.4.0-HD / 91240 | Pad | `.artifacts/inputs/themes/ThemesPad-91240.apk` | `efc80a18323b1dfe7eee6394a33f60529d4e5772862ea980766dceea262074a0` | 13 / 13 (+ AI utils, Pad bridge) |
| 91.2.7.1-HD / 91271 | Pad | `.artifacts/inputs/themes/ThemesPad-91271.apk` | `2957c00580516be16ca702aecefa9095bc73cb1766b3e9671211d0b9f534bb60` | 13 / 13 (+ AI utils, Pad bridge) |
| 91.3.0.0-HD / 91300 | Pad | `.artifacts/inputs/themes/ThemesPad-91300.apk` | `77e5f4ea358b1e094c654c483a787fcdebcf0ff011b80ab87069d1b3f8f58d75` | 13 / 13 (+ AI utils, Pad bridge) |
| 91.3.2.0-HD / 91320 | Pad | `.artifacts/inputs/themes/ThemesPad-91320.apk` | `98c67fa998228e36d6c36f463d495b61eb596ea3c1507af0759fec262b67471d` | 13 / 13 (+ AI utils, Pad bridge, theoretical) |
| 80.8.4.0 / 80840 | Fold | `.artifacts/inputs/themes/ThemesFold-80840.apk` | `1507b6bb0a775f8b34ae73f67097eb723aa33c6c90cfa6d66f343184f4bc844d` | 13 / 13 (no AI utils) |
| 80.8.6.0 / 80860 | Fold | `.artifacts/inputs/themes/ThemesFold-80860.apk` | `413c16ab3a67fb0726fd1fe1f616954297225db0aa645f9bffb7f77931d780d1` | 13 / 13 (+ AI utils) |
| 80.8.9.1 / 80891 | Fold | `.artifacts/inputs/themes/ThemesFold-80891.apk` | `0d8540989653e32131cc189581780dbbd2e35e43e0cb75fdc6311791320391ba` | 13 / 13 (+ AI utils) |
| 80.9.6.0 / 80960 | Fold | `.artifacts/inputs/themes/ThemesFold-80960.apk` | `a70c21fa153194130bbe9f91854300304dacd085299888095cbab9fd2e8a3b7c` | 13 / 13 (+ AI utils) |
| 81.0.3.0 / 81030 | Fold | `.artifacts/inputs/themes/ThemesFold-81030.apk` | `9784d11ad1e0d47e969470ef49ac0a59c8a5b98a1a41a32b4019b3a6eac16298` | 13 / 13 (+ AI utils) |
| 3.4.1.25-global / 3040125 | Global | `.artifacts/inputs/themes/ThemesGlobal-3040125.apk` | `e37ca1de7bce2b386296d2a83446b93cea72038397a83685dd08194bb4a65889` | 21 / 21 (theoretical, no AI utils) |
| 3.4.1.31-global / 3040131 | Global | `.artifacts/inputs/themes/ThemesGlobal-3040131.apk` | `8954a37184dbb98a5da00faf9f4b9d4d6baa14e3c50d8f19ea8c10f71ca0344e` | 21 / 21 (theoretical, no AI utils) |
| 3.4.8.36-global / 3040836 | Global | `.artifacts/inputs/themes/ThemesGlobal-3040836.apk` | `847e6625293a3c80630e53b7df15a3b37cebfa3de22fec9f7a3db51e6820a9d1` | 21 / 21 (theoretical, no AI utils) |
| 3.4.8.40-global / 3040840 | Global | `.artifacts/inputs/themes/ThemesGlobal-3040840.apk` | `5c91f31ef6aee6fdbd3d1d44e6783b9b3d4f54154b49cbcfadb203bf851d7c4a` | 21 / 21 (theoretical, no AI utils) |
| 3.4.9.7-global / 3040907 | Global | `.artifacts/inputs/themes/ThemesGlobal-3040907.apk` | `f5930c6cd961a78fcb9e16299a237d05673c4d28c7fc79378c610ed69ce6b331` | 21 / 21 (theoretical, no AI utils) |

All 28 APKs share the MIUI signing certificate with SHA-256 digest
`c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025`.

## Themes Pad 91.3.2.0-HD (91320) audit & 28-version verification (December 30)

DexSQL and `aapt2` Manifest diff of `com.android.thememanager` `91.3.2.0-HD`
(`versionCode=91320`, `minSdkVersion=34`, `targetSdkVersion=35`,
`compileSdkVersion=36`, 6 DEX files, `72,338,775` bytes, SHA-256
`98c67fa998228e36d6c36f463d495b61eb596ea3c1507af0759fec262b67471d`, MIUI V3.0
signing cert `c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025`,
retained at `.artifacts/inputs/themes/ThemesPad-91320.apk`) against
`91.3.0.0-HD` (`91300`) confirmed full zero-code-change compatibility:

- **Bytecode & Manifest diff (`91300` -> `91320`)**:
  - Across all core contract classes (`ThemeDetailActivity`,
    `PadTransToSplitActivity`, `IconPadSettingActivity`, `ThemePCService`,
    `IThemePCService$Stub`, `ThemeProvider`, `ThemeRuntimeDataProvider`,
    `ResourceRightsHelper`, `ResourceApplyHelper`, `DrmService`,
    `ApplyValidateThemeTask`, `ApplyThemeTask`, `ThemeApplyUtils`,
    `ThemeStatus`, `ResourceContextManager`, `AppInnerContext`,
    `ThemeController`, `ResourceDataManager`, `MemoryDataManager`,
    `AppContextManager`, `androidx.lifecycle.*`, `Resource`/`RelatedResource`/
    `ApplyThemeInfo`/`ResourceContext`/`ResourceResolver`, and all
    `aiicon.*`/`iconisr.*`/`com.miui.icon.*` classes), only **3 methods**
    changed:
    1. `ResourceHelper.lv5` (`68 -> 69` opcodes): replaces manual `URLDecoder`
       zip-slip check with `PathSafetyUtils.q(File, String)` canonical-path
       containment + `SecurityTrackHelper.zy("security_zip_resource", ...)`.
    2. `ThemeImportManager.fu4` (`9 -> 24` opcodes) and `o1t` (`70 -> 85`
       opcodes): prepend `ThemeLogger.ld6` persistent file logging before the
       unchanged `action_resource_import_fail` /
       `action_resource_import_complete` broadcasts.
  - All 7 core Manifest components (`ThemeDetailActivity` `exported=false`,
    `PadTransToSplitActivity` `exported=true` `LAUNCH_MULTIPLE`,
    `IconPadSettingActivity` `exported=true`, `ThemePCService`, `ThemeProvider`,
    `ThemeRuntimeDataProvider`, `MiuiModIconService`) are semantically
    identical (only theme style resource IDs shifted by `+1`).
  - All 13 / 13 `ThemeImportProfile` (`theme-import-roles-v4:`) role
    descriptors match `91300` 1:1 (including `detailReady = ThemeDetailActivity.cfr`).
- **28-version instrumentation on `hongkong` (`emulator-5584`, `OS4.0.100.1`, SDK 37)**:
  - All 27 non-installed APKs (including `ThemesPad-91320.apk`) were staged
    **read-only** (`0444`) and **never installed**.
    `ThemeImportProfileDeviceTest` passed `OK (2 tests)` in `16.888s` across
    all **28 / 28 APKs** (`8` Phone + `5` Fold + `5` Global + `10` Pad),
    resolving `13 / 13` roles, `HostContract`, `MiuiAiHdIconUtils`, and Pad
    split/icons Manifest & `PadTransToSplitActivity.onCreate` checks on
    `ThemesPad-91320.apk` (`348ms`) while rejecting an unrelated APK.
    `ThemeProviderInputStreamDeviceTest` passed `OK (7 tests)` in `0.055s`.
    Staged fixtures and `os.kei.hyper.home.test` were cleaned up.
  - **Boundary note**: `91.3.2.0-HD` (`91320`) verification is **theoretical**
    (DexSQL bytecode/Manifest diff + isolated `PathClassLoader` contract
    reflection on `hongkong`, without installing `91320` on a Pad device).

## Global 3.4.x-global theoretical adaptation

Global targets SDK 36 and keeps the CN provider contracts (`ThemeProvider` and
`ThemeRuntimeDataProvider`). Its separate `theme-import-roles-global-v1:` cache
holds 21 roles while preserving `theme-import-roles-v4:` untouched for all 22
CN_PC builds. Structural DexKit resolution follows call graphs and signatures
across R8 renames (`util/l0` -> `o0`, `util/c1` -> `g1`, `activity/r` -> `s`,
`ThemeDetailActivity.y1` -> `K0`).

- A declared `ThemePCService` locks the CN route even when disabled. Only the
  absence of both that service and CN `module.detail.view.ThemeDetailActivity`
  allows an enabled, exported, permissionless `ThemeService` with the Themes
  UID. The guarded Binder forwards import (`2`) and list (`5`) only; internal
  pruning deletes (`6`) solely through the private in-process adapter.
- `GlobalThemePcAdapter` imports system-owned staged archives through the theme
  controller (`basemodule.unzip.g.E`, verifying the written `Resource` localId
  since `g.E` returns `null` on normal imports), copies the mutable icon list
  under the manager monitor (`s.W(false,false,false)`), holds the same monitor
  on `s.f(id)` lookups, and synchronously refreshes both `icons` and `theme`
  indexes after import or deletion (because `s.z` leaves `s.g` stale).
- Only authenticated KeiHome local icon requests retain `"icons"` in
  `activity.ThemeDetailActivity` (`detailKeepCode`). Mismatched or missing IDs
  are rejected at `detailLocalLookup` (`Y1`) and cancelled at `detailReady`
  (`W1`). Global falls back to the launcher intent for general icon browsing
  because its bare `ThemeTabActivity` requires `REQUEST_PAGE_GROUPS`. Converted
  icon grants constrain `applyDirect` (`o0.j`) to icons; automatic apply
  pre-checks `persist.sys.miui_optimization`, observes `MutableLiveData<Boolean>`
  `Boolean.TRUE` once per token/activity across recreations, and cancels
  immediately if `ApplyThemeTask.onPreExecute` is never entered or cancelled.
- **Verification & boundary receipts (December 28)**:
  - **Local JVM & R8 Release**: `./gradlew --offline :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease`
    passed (`2,777` unit tests completed, `0` failed, `9` optional external
    fixtures skipped, including `GlobalThemeImportTest`,
    `NativeThemeIntentRoutingTest`, `PadThemeDetailBridgeTest`,
    `ThemeImportBridgeTest`, and `ThemeImportProfileCacheTest`), along with
    `lintVitalRelease`, `minifyReleaseWithR8`, and `verifyReleaseBuiltinIconStore`.
  - **27-version instrumentation on `yingtian` Pad AVD (`emulator-5582`, `OS4.0.100.1`, SDK 37)**:
    All 26 non-installed APKs (including the 5 Global APKs) were staged
    **read-only** (`0444`) and **never installed**. `ThemeImportProfileDeviceTest`
    passed `OK (2 tests)` in `25.711s` across all **27 / 27 APKs** (`8` Phone +
    `5` Fold + `9` Pad + `5` Global), verifying `13 / 13` roles on all 22 `CN_PC`
    APKs, `21 / 21` roles (`778ms`–`1779ms`) on all 5 `GLOBAL` APKs, full
    isolated `PathClassLoader` `HostContract` reflection, `ThemeService` /
    `ThemeDetailActivity` / `ThemeProvider` / `ThemeRuntimeDataProvider`
    Manifest contracts, `ApplyValidateThemeTask` fields, and unrelated APK
    rejection. `ThemeProviderInputStreamDeviceTest` passed `OK (7 tests)` in
    `0.06s`. Staged fixtures and `os.kei.hyper.home.test` were cleaned up.
  - **Minified Release API 102 hot reload on `yingtian` and `hongkong`**:
    - `yingtian` (`emulator-5582`): `deploy-hyperos-avd.py` upgraded
      `125001512 -> 125001513` (`9 / 9` observed targets succeeded, `failed=0`,
      `unknown=0`, critical PIDs unchanged, `tombstones delta == 0`); live
      `ThemesPad 91.3.0.0-HD` (PID `29287`) hot-reloaded in place on warm `v4`
      cache with zero warnings.
    - `hongkong` (`emulator-5584`): `deploy-hyperos-avd.py` upgraded
      `125001508 -> 125001513` (`9 / 9` observed targets succeeded, `failed=0`,
      `unknown=0`, critical PIDs unchanged, `tombstones delta == 0`); live
      `Themes 11.6.7.1` (PID `20298`) hot-reloaded in place on warm `v4` cache
      with zero warnings.
  - **Boundary note**: Global `3.4.1.25-global`–`3.4.9.7-global` adaptation is
    **theoretical**—verified via DexSQL bytecode audit, isolated
    `PathClassLoader` contract reflection + Manifest cross-assertions on all
    five archives, and obfuscated JVM tests (`GlobalHost`), without live
    import, apply, cancellation, or deletion execution on a physical Xiaomi
    Global ROM device. Physical device `pandora` remained untouched.

## CN_PC production contract

`ThemeImportProfile` uses DexKit structural method signatures, call-graph
relationships, and string anchors (`theme-import-roles-v4:`) to resolve all 13
roles (`rights`, `downloadRights`, `apply`, `removeObserver`, `detailReady`,
`validate`, `parent`, `inner`, `registry`, `iconContext`, `controllerManager`,
`lookup`, and `appContext`) without hardcoding obfuscated internal class names
or OEM version tables. It rejects missing or ambiguous roles, verifies the full
`HostContract` (classloader identity, constructors, and `LiveData`/`Observer`
signatures) eagerly in the host loader, and invalidates cached entries when the
installed APK identity or contract verification fails.

Across all twenty-two retained fixtures—spanning Phone, Pad HD, and fully
R8-obfuscated Fold builds—the structural resolver covers every fixture without a
version-specific branch or a broader, less selective matcher. This is evidence
for these fixtures, not a promise that every future APK has the same contract.

## Repeatable device diagnostics

`ThemeImportProfileDeviceTest` always inspects the installed Themes APK. The
optional `themesApks` instrumentation argument accepts a JSON array containing
up to 64 additional APK paths. The older `previousThemesApk` argument remains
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

## Themes Pad 91.0.7.0-HD–91.3.0.0-HD (91070–91300) adaptation, Pad detail bridge & 22-version verification (December 27)

DexSQL and `aapt2` Manifest inspection of eight newly archived Xiaomi Pad HD APKs
(`91.0.7.0-HD/91070`, `91.1.3.0-HD/91130`, `91.1.4.0-HD/91140`, `91.1.6.0-HD/91160`,
`91.1.9.0-HD/91190`, `91.2.1.0-HD/91210`, `91.2.4.0-HD/91240`, and `91.2.7.1-HD/91271`; all
`minSdkVersion=34`, `targetSdkVersion=35`, `compileSdkVersion=36`, MIUI signing cert
`c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025`, retained at
`.artifacts/inputs/themes/ThemesPad-*.apk`) alongside live `91.3.0.0-HD/91300` revealed a
critical Pad-wide Activity export difference affecting all nine Pad versions:

- **Bytecode & Manifest findings across all 9 Pad versions (`91070`–`91300`)**:
  - All 9 Pad APKs keep unobfuscated internal class names (`ThemeImportProfile` v4 resolves
    `13 / 13` roles—`detailReady` is `ThemeDetailActivity.cv06` on `91070` and `cfr` on
    `91130`–`91300`—and `IThemePCService$Stub` opcodes `1..6`, `ThemeProvider`,
    `ThemeRuntimeDataProvider`, `ApplyValidateThemeTask` fields, and `MiuiAiHdIconUtils` /
    `MiuiModIconService` match across all 9). Minor OEM evolution (`DrmService.k` `239 -> 236 -> 263`
    ops; `ai_hd_icon_cloud`/`cloudBlacklist` and `IconIsrAbility.gvn7()` pre-warm introduced in
    `91210`) requires no version branches.
  - **Pad-wide `ThemeDetailActivity` non-exported contract**: Unlike all 8 Phone APKs and all 5
    Fold APKs (where `ThemeDetailActivity` is `exported="true"`), **all 9 Pad APKs** set
    `com.android.thememanager.module.detail.view.ThemeDetailActivity` to `exported="false"` (no
    `<intent-filter>`), while exporting `com.android.thememanager.settings.PadTransToSplitActivity`
    (`exported="true"`, `launchMode="LAUNCH_MULTIPLE"`, owning `ViewLocalResource://view.local.resource`)
    and `com.android.thememanager.settings.icon.activity.IconPadSettingActivity` (`exported="true"`,
    owning `ViewLocalResource://view.local.large.device.resource/icons`).
  - `PadTransToSplitActivity.v(Intent)` (`g1(Intent)` on `91070`) only dispatches
    `REQUEST_BUY_EVENT=true`, `fonts`, and `theme`, silently returning without `finish()` for
    `REQUEST_RESOURCE_CODE="icons"`. Consequently, KeiHome's previous explicit launch of
    `ThemeDetailActivity` threw `SecurityException` on every HyperOS Pad for both manual
    "View / Apply in Themes" and automatic native icon-pack apply.
- **Capability-based Pad routing & authenticated host bridge**:
  - `IconPackImportProtocol` now classifies `ThemeDetailActivity` and `PadTransToSplitActivity`
    using `PackageManager.MATCH_DISABLED_COMPONENTS` (`ThemeActivityAvailability`:
    `EXPORTED_ENABLED` / `PRIVATE_ENABLED` / `DISABLED` / `MISSING`), routing to
    `PadTransToSplitActivity` **only** when `ThemeDetailActivity` is `PRIVATE_ENABLED` and
    `PadTransToSplitActivity` is `EXPORTED_ENABLED` (keeping Phone/Fold and genuinely disabled
    components strictly untouched), and centralizing `buildNativeDetailIntent` and auto-apply token
    validators with one-way `xposed -> status` dependencies.
  - `ThemeIconImportRuntime` optionally hooks `PadTransToSplitActivity.onCreate(Bundle)`
    (`keihome.theme.pad.detail_bridge.v1`, skipping cleanly on `ClassNotFoundException` for
    Phone/Fold and isolating `LinkageError`/`Exception` so core import/DRM hooks never roll back).
    The hook follows API 102 `gate.enter()` admission discipline (cancelling recognized KeiHome
    launches cleanly during retirement tear-down so the translucent activity never hangs),
    authenticates callers strictly by `launchedFromPackage == BuildConfig.APPLICATION_ID` +
    `launchedFromUid == getPackageUid(BuildConfig.APPLICATION_ID, 0)`, validates `extrasReadable`
    before payload classification, enforces a strict canonical URI and extra allowlist (including
    `-1`/`-1` index sentinels and validated optional `keihome.AUTO_APPLY_TOKEN`), reconstructs a
    fresh sanitized `ThemeDetailActivity` intent with `Intent.FLAG_ACTIVITY_FORWARD_RESULT`, and
    always calls `finish()` in `finally`.
  - `openSystemThemesIcons(context)` (now shared with `ColorOsSettings.HyperOsPackCard`) checks
    `isPadDetailSplitActive(pm)` and resolves package-pinned
    `ViewLocalResource://view.local.large.device.resource/icons` (`IconPadSettingActivity`,
    component-pinned before launch) on Pad before falling back to `ThemeTabActivity` -> launcher
    intent -> toast.
- **Verification & boundary receipts**:
  - **Local JVM & R8 Release**: `coloros-dark` + all `Theme*`/`Native*`/`Pad*` unit tests
    (including new `NativeThemeIntentRoutingTest` and `PadThemeDetailBridgeTest`) and
    `:app:assembleRelease` (`minifyReleaseWithR8`, `lintVitalRelease`,
    `verifyReleaseBuiltinIconStore`) all passed.
  - **22-version instrumentation on `yingtian` Pad AVD (`emulator-5582`, `OS4.0.100.1`, SDK 37)**:
    Historical Phone, Fold, and Pad APKs were staged **read-only** as fixtures and **never
    installed**. `ThemeImportProfileDeviceTest` passed `OK (2 tests)` in `19.442s` across all
    **22 / 22 APKs** (`8` Phone + `5` Fold + `9` Pad), verifying `13 / 13` roles, `HostContract`,
    Manifest `exported`/`enabled`/`permission`/`launchMode` cross-assertions (`padRoute=true`,
    `padCls=true`, `padIcons=true` on all 9 Pad APKs; `false` on all 13 Phone/Fold APKs), and
    live `PackageManager.resolveActivity(PAD_ICONS_URI) -> IconPadSettingActivity` on installed
    `91.3.0.0-HD`. `ThemeProviderInputStreamDeviceTest` passed `OK (7 tests)` in `0.048s`.
  - **Minified Release API 102 hot reload & live checks on `yingtian` (Pad) and `hongkong` (Phone)**:
    - `yingtian` (`emulator-5582`): `deploy-hyperos-avd.py` upgraded `124001472 -> 124001473`
      (`7 / 7` observed targets succeeded, `failed=0, unknown=0`, critical PIDs unchanged,
      `tombstones delta == 0`). Live `ThemesPad 91.3.0.0-HD` (PID `31354`) rebuilt
      `theme-import-roles-v4:` and installed all hooks (including `PadTransToSplitActivity.onCreate`)
      with zero warnings. Launching `PAD_ICONS_URI` pinned to `com.android.thememanager` resumed
      `IconPadSettingActivity`; an untrusted shell (UID 2000) launch to `PadTransToSplitActivity`
      was rejected and did not forward to non-exported `ThemeDetailActivity`.
    - `hongkong` (`emulator-5584`): `deploy-hyperos-avd.py` upgraded `124001471 -> 124001473`
      (`10 / 10` observed targets succeeded, `failed=0, unknown=0`). Live `11.6.7.1` (PID `18445`)
      hot-reloaded in place with zero Pad bridge warnings and preserved its active icon pack.
  - **Boundary note**: Pad versions `91.0.7.0-HD`–`91.2.7.1-HD` were verified theoretically via
    DexSQL + isolated `PathClassLoader` reflection + Manifest cross-assertions without installing
    historical APKs; on live `yingtian` (`91.3.0.0-HD`), end-to-end MTZ import + freeform
    auto-apply mutation was not triggered so the AVD's default icon state stayed untouched.
