---
trigger: always_on
description: KeiHome-specific Antigravity workflow cues (global rules live in ~/.gemini/config/GEMINI.md).
---

# KeiHome Antigravity Rules

- **Scoped Search**: Locate Kotlin/resource symbols with `git grep -n` or `grep -rn` scoped strictly to `app/src/`, `build-logic/`, or `docs/`—never recursive `grep` on `app/`, `build/`, or `.artifacts/`.
- **Focused Verification**: Prefer `python3 scripts/checks.py` for focused local checks, and route device deployment / API 102 hot reload / Phone & Pad visual QA through `keihome-device-validation` with explicit `NotificationTimeoutSeconds` on every `adb` and Gradle call.
