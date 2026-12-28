---
trigger: always_on
description: KeiHome-specific Antigravity workflow cues (global rules live in ~/.gemini/config/GEMINI.md).
---

# KeiHome Antigravity Rules

- **Scoped Search**: Locate Kotlin/resource symbols with `git grep -n` or `grep -rn` scoped strictly to `app/src/`, `build-logic/`, or `docs/`—never recursive `grep` on `app/`, `build/`, or `.artifacts/`.
- **Focused Verification**: Prefer `python3 scripts/checks.py` for focused local checks, and route device deployment / API 102 hot reload / Phone & Pad visual QA through `keihome-device-validation` with explicit `NotificationTimeoutSeconds` on every `adb` and Gradle call.
- **Bounded Device Inspection**: Prefer `python3 scripts/device-inspect.py` (`devices`, `status`, `logcat`, `lspd-log [--kind verbose|modules]`, `prefs [--storage ce|de]`, `app-logs`, `tombstones`, `screenshot [--display primary|secondary|rear]`) over ad-hoc `adb shell su -c ... | grep` or raw `logcat` / `screencap` commands.
