---
trigger: glob
globs: "app/src/main/kotlin/os/kei/hyper/home/ui/**/*.kt"
description: MIUIX OS4 Glass, adaptive Pad layout, and visual QA reminders when editing KeiHome UI files.
---

# KeiHome UI & MIUIX Rules

- Follow [docs/miuix-os4-playbook.md](../../docs/miuix-os4-playbook.md) and [docs/pad-adaptive-ui.md](../../docs/pad-adaptive-ui.md); reuse existing `Os4*` chrome, sheets, and backdrop pipelines instead of raw Material modals or ad-hoc shapes.
- Preserve existing `testTag` values and verify affected UI tests (`checks.py`) plus compact Phone / wide Pad rendering when layout or navigation changes.
