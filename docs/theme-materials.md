# Theme material compatibility

Historical `/tmp/keihome-*` evidence below was consolidated on November 1.
See the [research archive index](research/README.md) for retained inputs and
archive-member lookup.

Settings → Hook behavior contains **Preserve system materials**. The default is
off. After the system worker verifies a non-default applied icon component with
Themes' native `isDefaultIcon` contract, it asks the private App provider to enable
the preference once. The App commits the value and consumed marker together via
API 102. Injected remote preferences remain read-only. The request also works
with Monet disabled and without an open Activity; it uses the existing material
worker rather than a new polling loop.

Any explicit user choice consumes that one-time suggestion, including choosing
off before the first non-default pack. Later refreshes, pack switches, process
starts and API 102 reloads preserve manual off. Unknown/default theme identity
does not trigger a write. A failed automatic commit may retry, but cannot
overwrite an unconfirmed manual choice. Saving a preference or seeing an LSPosed
loaded target does not acknowledge that every visual surface is supported.

### Closed 1×1 folders on HyperOS Home

On supported Phone launchers, **Preserve system materials** lets an ordinary
1×1 folder use the stock background with a non-default icon pack. Home already
tracks whether it found a theme-authored 1×1 folder background. Two reads in
`FolderBackgroundWidget` previously consulted only the global default-icon
flag. With the preference enabled, the resting preview and its background
builder consult the same 1×1 decision as Home's folder blur controller. A theme
with a recognized custom folder background keeps its artwork. Home still
controls the blur support check, material style, and redraw timing.

The resolver requires both reads and the native folder decision to agree.
The offline matrix admitted 11 Phone fixtures including 0308, 0311 and 0330.
The linked ARM64 bridge passed 132 cases covering the preference, stock icon
status and custom folder backgrounds. On Xiaomi 17 Pro `pandora` with Home 0330,
the signed build `122001157` installed in place and the new launcher process
reported `1x1 folder background installed`. The [0338 compatibility check](launcher-0338-compatibility.md)
adds a twelfth Phone fixture with both reads resolved, 12 linked bridge cases,
and a pandora visual check with the same folder and icon pack.

On December 9, the first desktop page had a closed 1×1 folder named `时尚购物`
with two apps. Themes reported `defaultIcon=false` for `ColorOS · 鹅卵石 · ART+`,
whose active icon archive contained no folder image. The folder showed the
wallpaper through its glass background and retained the effect after opening
and closing it. With KeiHome's preference enabled, turning system blur off and
setting the effective material style to `-1` produced a flat background.
Restoring the original system settings reproduced the original folder pixels.

The settled folder crop was pixel-identical with **Preserve system materials**
off and on, including after cycling the native style and opening and closing
the folder in each state. This confirms visible system glass with this pack on
Home `801030330`. The visual improvement over 1.21.0 remains unverified. The
device finished on the first desktop page with the folder closed, the original
pack active, and the preference and system glass enabled. Screenshots and
measurements are in the local run directory
`.artifacts/research/small-folder-material/visual-first-page/`.

For a repeat report after the 1.22.0 release, see the
[1.21.0 case record and follow-up questions](research/2026-12-09-small-folder-blur.md).

## SystemUI

The live `miui.systemui.plugin` loader supplies the classes. DexKit locates and
checks the material capability and theme-restricted gate, their shared fields,
and direct callers. The replacement uses the original result unless the user
opts in and the original rejects the theme. In that case it reads the native
capability predicate and confirms that the HyperOS 4 host default-theme bridge is
ready and synchronized (`ensureSyncedForPluginOverride`). Theme identity, theme
ZIPs, native material mode, and downstream power-saving policy remain unchanged.

### Host default-theme bridge (HyperOS 4 Bionics / Liquid Glass)

On HyperOS 4 builds where `com.android.systemui` defines
`com.miui.systemui.controlcenter.utils.MiuiMaterialUtils`, applying any
third-party status-bar (`com.android.systemui`) or plugin
(`miui.systemui.plugin`) theme sets `ThemeUtils.defaultSysUiTheme` or
`ThemeUtils.defaultPluginTheme` to `false` (driving `ThemeUtils._defaultTheme`
to `false`), which the plugin pushes to host
`MiuiMaterialUtils.onDefaultThemeChanged(false)`.
Host `ShadeBlendBlurControllerImpl` combines `miuiMaterialUtils.isDefaultTheme`
into `isBionicsEnabled`; when it drops to `false`, the host sets
`setMiGlassBlurRadius(0, 0)`, leaving Bionics glass tiles refracting the clear,
unblurred launcher behind the panel if only the plugin gate is overridden.

`SystemUiHostMaterialBridge` prevents this plugin/host split-brain in `hostInitialization`
(before plugin loading completes and across API 102 hot reloads):

- **Host hooks & cold adoption**: Intercepts
  `MiuiMaterialUtils.onDefaultThemeChanged(boolean)` (recording the last raw OEM
  boolean after the host call completes, while promoting to `true` only when
  `preserve_system_materials` is on and host `MiBlurCompat.getBackgroundBlurOpened(Context)`
  is `true`) and `ControlCenterContentController.updateContent*()` (resyncing the direct
  `StateFlowImpl` write whenever opt-in or an active override requires it). On API 102
  hot reload or late initialization, it reads the initialized `@SysUISingleton`
  `MiuiMaterialUtils` instance through `SystemUiStatusBarOwnerPriority` without invoking
  `Provider.get()`, syncing as soon as opt-in is enabled (or clearing a stale `true`
  inherited across reload when `preserve_system_materials` is off and `ThemeUtils` is non-default).
- **Orderly toggle & real-theme restoration**: Preference updates coalesce onto
  a single reusable main-thread runnable (cancelled before state export on
  `retire()`). Enabling syncs host blur **before** refreshing started Control
  Center views; disabling refreshes started Control Center views **before**
  synchronizing the authoritative real default-theme boolean from
  `ThemeUtils.defaultPluginTheme && ThemeUtils.defaultSysUiTheme` (never from
  a stale host `StateFlow`), even if an optional Control Center view refresh fails.
- **Fail-closed invariant**: Once `MiuiMaterialUtils` is present in the host,
  if bridge resolution misses its contract, host `MiBlurCompat.getBackgroundBlurOpened`
  cannot be verified, no live `MiuiMaterialUtils` instance has been observed/adopted,
  host blur capability turns off (rechecked on every gate override), or a runtime bridge hook
  degrades, the plugin `MATERIAL_ID` gate returns the original `false` (and explicitly
  restores the real default theme if plugin capability rejects while overridden) so
  Bionics never activates against a zero-radius host blur buffer.

Because host `MiuiMaterialUtils.isDefaultTheme` is shared by `ShadeBlendBlurControllerImpl`,
`NotificationMaterialStateInteractor`, and `QSDetailContent$Adapter`, keeping
materials enabled also allows those host material surfaces to follow `preserve_system_materials`,
while `ThemeUtils` flags and `MiuiThemeUtils.sDefaultSysUiTheme` remain untouched.

Profile work runs on an owned worker. Configuration, drawing and preference
callbacks do not parse DEX, query providers or wait for that worker. API 102
replacement releases old closures, and retirement rejects in-flight callbacks
or a worker that has not actually exited.

Changing a boolean alone does not invalidate every retained material view:

- Standalone volume marks the verified native reinitialization flag on its
  actual next `showH`. The original code waits until the panel is neither
  showing nor animating, then rebuilds it.
- Control Center reuses its actual STARTED owner, current material mode and
  existing child dispatch. Small tiles also update their native resources and
  current icon state, including the native cleanup branch on opt-out. A pending
  icon update finishes first; no queue, lifecycle state or configuration is
  fabricated.
- Slider holders restore their native progress and track drawables before the
  original blend update, once per holder and preference revision. The native
  glass path removes those drawables; clearing blend alone leaves an empty
  progress bar. Existing progress, disabled state and mirror behavior stay native.
- Real small tiles fill a missing background-geometry cache through the original
  state/resource selector and setter. A mutable native GradientDrawable supplies
  the outline; existing backgrounds, detail-transition fake icons and custom
  non-gradient shapes are not replaced.

These optional refresh contracts are resolved separately. An unknown contract
leaves that surface's original refresh behavior intact.

The host notification shade, host notification glass and every Wi-Fi/Bluetooth
detail row are separate paths. This implementation does not globally change
`ThemeUtils`, pretend that custom resources are stock, or unlock every animation.

## Launcher

Both supplied launcher images have a narrower icon-highlight condition:

```text
!BlurUtilities.isMaterialDisabled() && DeviceConfig.isDefaultIcon
```

Only the theme-result tail is replaced. The native material-disabled branch
remains outside the patch. The resolver checks the linked material predicates,
theme-setting writer, receiver/field relationships and stroke consumer. Runtime
resolution does not use a version/RVA allowlist. The 7722 and 8593 binaries are
offline test inputs, not a claim about all future launchers.

The bridge replays the original field read and returns either its result or
canonical Dart true. It makes no Dart calls, writes no heap objects, retains no
managed references and does not change shared theme identity. The exact 16-byte
detour is installed only before the fresh image executes. Existing running
isolates are not repatched.

The system worker sends a separate authenticated material command over the
existing native channel. It does not alter Monet's policy layout or require
Monet to be enabled. Native feature capabilities are advertised independently;
a highlight-only endpoint cannot report Monet ready. The native worker checks a
45-second lease and returns the opt-in to off if its owner stops renewing.
This is not a hard timeout: synchronous Binder channel acquisition can delay
maintenance while system_server is blocked. Renewals do not trigger icon
sweeps; a changed acknowledged choice can request the existing package refresh.

Java preferences, monitor ownership and policy delivery support API 102 hot
reload. Updating machine code still needs a development native load, distinct
from ordinary preference/theme changes.

## Evidence and boundaries

The independent SystemUI comparison temporarily removed HyperMusicCover's
SystemUI scope: that module also unconditionally intercepts the same material
gate. Its effects cannot be counted as KeiHome validation. The user's scope is
restored after the comparison.

Release 1793454003 exercised volume on/off/on with a nonempty plugin-theme
fixture. The view changed between glass and solid native backgrounds. Launcher
9685/start 3565, SystemUI 16699/start 2311047 and system-server 8810/start 2708
were unchanged, including the preceding API 102 Java reload.

That build also applied Arcticons through Themes' native Icon detail. The
launcher and Dock displayed the pack's artwork without a launcher replacement.
The worker-side converted-rights hash took 11 ms. This does not close the
historical watchdog or disposed-image investigation.

Release 1793454007 passed Java API 102 reload with launcher 29116/start 2930413,
SystemUI 7121/start 3462801 and system-server 8810/start 2708 unchanged.
After a separate development SystemUI restart to load the isolated fixture,
SystemUI 13339/start 4431890 remained unchanged through the final comparison;
launcher and system-server remained unchanged as well. Control Center restored
both brightness and nonzero music-volume fills on opt-out. Standalone volume
switched between solid and glass. The follow-up cold opt-in restored round
small-tile geometry on the first open, and the captured full panel retained
round tiles, filled sliders and glass surfaces. Two APP_SCOUT_WARNING reports
remain recorded. The first captured main in the host battery Compose
recomposition, not in a KeiHome hook; this single stack does not establish the
cause of the delayed frame.

Evidence: `/tmp/keihome-theme-research/material-fixture/` and the versioned
deployment folders. Synthetic component fixtures establish specific contracts;
they are not acceptance of arbitrary full community themes.

## Xiaomi 17 Pro, November 3

Release `1.1.0+g376b3bc.b0123` / `101000123` was installed on the physical
`pandora` device running `OS4.0.5.0.XBLCNXM`, Home
`RELEASE-8.01.02.8593-260918-10241550-R`, and LSPosed `2.2.1-log (7939)`.
The rebooted launcher reported installed native selection, Monet and highlight
capabilities. Matching native ELF build IDs and bounded reads of the capability
flags confirmed this in launcher 6594/start 2584. The SystemUI material resolver
found its shared predicate and 24 callers; splash and native Themes import
hooks also loaded.

The update retained the native payload byte for byte. API 102 replaced Java
hooks while launcher 6594, SystemUI 6553 and system_server 4178 kept their start
identities. Manual off/on reached SystemUI and the native material flag changed
`1 → 0 → 1`, with matching acknowledgements from the system worker. Control
Center and volume were reopened and visually inspected. The physical device
kept its default icon component and its original enabled material choice; this
does not establish a full-theme visual comparison on the phone.

On the HyperOS AVD, the already applied non-default ColorOS component caused a
single automatic enablement. After manual off, an icon-library refresh and
settings re-entry preserved off. Seven focused preference tests also cover
persistence, explicit off before a suggestion, concurrent requests and failed
automatic/manual commits. Local evidence is under
`.artifacts/research/physical-20261103/`.
