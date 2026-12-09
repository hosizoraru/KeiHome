# MIUIX aae541d3 snapshot

KeiHome moved from `0.9.5-02da3840-SNAPSHOT` to `0.9.5-aae541d3-SNAPSHOT`
on December 9, 2026. Publish run 633 succeeded for
`aae541d36e6c2bffa89a263dd5da1ace993ac6f7`. The comparison covers 21 commits.
At the time of the audit, `main` was one Dokka update ahead of the published
snapshot. [Publish run](https://github.com/compose-miuix-ui/miuix/actions/runs/47983301441)
· [Upstream comparison](https://github.com/compose-miuix-ui/miuix/compare/02da3840...aae541d3)

| Upstream change | KeiHome integration |
| --- | --- |
| Backdrop recording now draws content internally. The trailing lambda draws an underlay. | The top-bar, Glass interaction and segmented-tab tests used the removed `drawContent()` callback in five places. Content-only scenes use `rememberLayerBackdrop()`. Scenes with a colored underlay pass `backgroundColor`, including the white control scene. The production page recorder already supplies its opaque background through this API. |
| Backdrop consumers exclude their own draw node and skip traversal after detachment. | Page chrome and the moving Liquid Glass lens inherit these guards. The lens still samples the separate tabs layer. Inline segmented controls still use their local surface source. |
| The Glass popup example removes decoration from its anchor button. | The shared cascading menu uses a transparent fill and disables the anchor's stroke and shadow. The popup surface still owns its material, and the button still owns the anchor bounds, click handling and accessibility role. |
| MIUIX revises light/dark container colors, Monet mapping, wide-dialog motion and bottom-sheet header blur on short scrolls. | `KeiHomeTheme` applies the user's dark-style adjustment to the resolved colors. Dialog and sheet wrappers delegate rendering and motion to Glass. Overscroll clipping keeps the upstream default. |

Gradle resolved all nine Android MIUIX modules to `20261208.040705-1`.
The signed release APK contains the same version across all nine, the updated
notices, AndroidX Compose runtime 1.13.1, Kotlin 2.5.0 and Coroutines 1.11.0.
The app JVM suite passed 2,585 tests and skipped six optional fixtures. The
instrumented tests compiled. Phone and Pad visual acceptance was not run.
Release lint reported zero errors; the seven additional warnings suggest
`0.9.5-rc05` for the seven direct dependencies pinned to this snapshot.

The local comparison, dependency resolution, tests and build evidence are in
`.artifacts/research/miuix-aae541d3/`.
