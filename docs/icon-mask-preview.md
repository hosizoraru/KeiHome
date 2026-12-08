# Icon masks and preview parity

Icon packs -> More settings -> Icon mask owns the 4-state `IconMaskMode`
selector (`AUTO`, `HYPER_OS4`, `CUSTOM`, `OFF`), custom XML import, remove-custom
action, and a dynamic comparison card. `AUTO` remains active by default.
Importing or comparing a mask does not apply a theme.

## Selection and preservation

`IconMaskPolicy` takes one immutable snapshot (`snapshot(context, modeOverride)`)
on a worker:

- `AUTO`: uses an imported custom mask when present; otherwise completes missing
  or style-only ColorOS `transform_config.xml` shapes with HyperOS 4 (`defaultPath`),
  while keeping genuine third-party full masks.
- `HYPER_OS4`: forces `FORCE_HYPER_OS4_IDENTITY` across exported icons,
  uncovered fallbacks, ExtraIcons, CustomIcons, Monet, and runtime snapshots
  even when the pack ships its own `ConfigIconMask`.
- `CUSTOM`: applies an imported custom mask (falling back to `AUTO` if cleared).
- `OFF`: keeps the pack's own `ConfigIconMask` and disables system-mask
  completion/overrides (though already-transparent artwork cannot be un-baked).

`CustomIconMaskStore` uses an app-private atomic record and bounded SAF reads.
Only a direct, unambiguous `IconTransform/Config[name=ConfigIconMask]` path is
imported from `transform_config.xml`; other transformation instructions are not
executed. XML, canonical SVG commands, finite in-viewport geometry and a
nonempty filled region are validated before replacing the previous record.
Invalid files leave the previous mask intact.

## One final compositor

The proposed APK/native archive preview uses the same selected contract as
publication. Full-mask clipping is an alpha intersection, without a white
background, color removal, padding or rescaling. Source density is retained.
Configuration and mask decisions are cached per source and policy, outside the
per-icon draw loop. Import, restore and the master switch invalidate preview
state and generation notices.

Static Perfect Icons dark conversion retains uncropped intermediate images.
The final mask belongs to the preview compositor or the native theme loader;
export must not bake that same edge into a PNG and then apply it a second time.
Static-render cache revision 3 separates older cropped intermediates.
Authored dynamic resources remain native resources.

Current-theme previews read the XML actually published in that theme. Pending
private mask settings are not substituted. Generation manifest schema 6 records
the policy identity, including a canonical custom-path digest. Schemas 1-5
remain readable; changing the effective policy requires regeneration and
reapplication to update the active theme.

The UI displays the compositor's alpha without adding a second rounded
rectangle, neutral backplate or inset. This applies to compact day/night pairs,
the Applications inspection sheet and Perfect previews. A square reference in
mask comparison remains square when that is what its source defines; display
wrappers must not silently apply a different mask.

Style thumbnails observe the preview repository revision, so clearing after a
mask import/reset restarts mounted loads. The applied-completion thumbnail uses
the published-theme repository and theme preview identity, independently of
pending settings. Mask-comparison samples explicitly ignore the user's
preserved-app list so app selection cannot defeat an A/B mask comparison.
Unmodified app artwork independently uses the stock native mask, with the
retained HyperOS 4 path when the native mask is unavailable.

## Comparison

The child page shows a unified dynamic sample comparison (an uncovered
full-bleed app icon alongside a covered entry from a locally available
localized/deduplicated pack selector) across 2 columns (`Original`, `HyperOS 4`)
or 3 columns (adding `Custom` when imported), with a light/dark preview toggle.
Comparison overrides are ephemeral; they neither change the saved choice nor
start a download. Special legacy programs remain preserved and are identified
in the explanation. Intrinsic transparency in a source image cannot be restored
by another mask.

## Dynamic resource boundary

Dynamic resources are checked against native layer configuration, root
`config.xml`, declared layer directories, quiet images, fancy manifests and
their referenced resource closure. Legacy root-quiet and valid fancy-only
variants retain their compatibility paths. Screenshot descriptions inform
format research; they are not permission to copy a packer's implementation or
to reject all historical layouts.

Focused test and device receipts are retained under
`.artifacts/research/icon-mask-20261112/`. Device captures validate the Phone AVD;
they do not establish physical-device acceptance.

## Original application previews and published shapes

APK bitmap artwork needs a final outer shape just like adaptive artwork. The
original preview repository now applies the immutable product default shape on
its workers. When browsing an applied theme, unmapped applications use that
published theme's shape, read through the bounded native-config cache. Shape
identity is part of the original-bitmap cache key; switching themes cannot reuse
a bitmap clipped for a different mask.

The shared preview image uses published shape data for colored artwork as well
as Monet recoloring. Monochrome eligibility is still inspected before clipping:
rounding a full-color bitmap must not turn it into an eligible monochrome mask.
Alpha intersection is reused, without a white matte or repeated alpha
multiplication. The mask comparison page keeps its deliberate unprocessed
reference and is not globally rounded by a UI-only modifier.
