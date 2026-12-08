# Development scripts

Run these commands from the repository root. Each script's `--help` or linked guide documents its inputs and prerequisites.

| Task | Where to start |
| --- | --- |
| List focused checks | `python3 scripts/checks.py --list` |
| Preview a check | `python3 scripts/checks.py i18n` |
| Run the localization audit | `python3 scripts/checks.py i18n --run` |
| Run stdlib script & curation checks | `python3 scripts/checks.py scripts-stdlib --run` |
| Run ColorOS tool unit checks | `python3 scripts/checks.py coloros-tools --run` |
| Sync & audit ColorOS runtime icons | `uv run --with pillow --with resvg-py python scripts/sync-coloros-resources.py sync --serial emulator-5574` |
| Build local ColorOS built-in packs | [`prepare-coloros-builtins.py`](prepare-coloros-builtins.py) · [Package icon refresh](../docs/package-icon-refresh.md) |
| Generate branding assets | [`export-brand-icon.py`](export-brand-icon.py) · [Branding guide](../docs/branding/README.md) |
| Package built-in icons | [`pack-builtin-icons.py`](pack-builtin-icons.py) · [Built-in icon storage](../docs/builtin-icon-storage.md) |
| Deploy to HyperOS AVD & check health | [`deploy-hyperos-avd.py`](deploy-hyperos-avd.py) · [`hyperos_avd_health.py`](hyperos_avd_health.py) · [Testing guide](../docs/testing.md) |
| Capture Baseline Profile on AVD | [`generate-baseline-profile-device.py`](generate-baseline-profile-device.py) (`-Pkeihome.allowUtpBaselineProfile=true`) · [UI performance](../docs/ui-performance.md) |
| Verify launcher cold boot | [`check-launcher-cold-boot.py`](check-launcher-cold-boot.py) · [Testing guide](../docs/testing.md) |
| Bounded ADB inspection (`devices` / `status` / `logcat` / `lspd-log` / `prefs` / `screenshot`) | [`device-inspect.py`](device-inspect.py) · Tests in [`tests/test_device_inspect.py`](tests/test_device_inspect.py) |
| Validate a device or release candidate | [Testing guide](../docs/testing.md) · [Icon-pack release checks](../docs/release-iconpack-acceptance.md) |

[`tests/`](tests/) contains focused harnesses and fixtures. Historical investigation notes and retained research outputs live under [`docs/research/`](../docs/research/README.md). Use an explicitly selected device for device checks and keep generated output and local evidence under `.artifacts/`.

[Project overview](../docs/README.md) · [Project structure](../docs/project-structure.md) · [CI](../docs/ci.md)
