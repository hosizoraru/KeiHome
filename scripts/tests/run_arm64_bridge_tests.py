#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Run standalone ARM64 .S bridge Unicorn tests and optional Release APK/.so parity."""
from __future__ import annotations

import argparse
import hashlib
import importlib.util
from pathlib import Path
import subprocess
import sys
import time
import zipfile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
sys.path.insert(0, str(HERE))
from _common.ndk import load_asm_section

BRIDGE_SCRIPTS: tuple[str, ...] = (
    "test-recents-white-backing-arm64.py",
    "test-transition-blur-arm64.py",
    "test-drawer-idle-arm64.py",
    "test-carousel-idle-arm64.py",
    "test-maml-icon-update-arm64.py",
    "test-maml-ticker-idle-arm64.py",
    "test-pad-dock-arm64.py",
    "test-pad-recents-arm64.py",
    "test-top-task-guard-arm64.py",
    "test-wave2b-arm64.py",
    "test-wave3-arm64.py",
)

# All 15 relocation-free .rodata.* bridge templates compiled into libkeihome_hyos_lsp.so.
# (The remaining 3 .rodata.* templates — dock_glass_payload.S, launcher_glass_material_bridge.S,
# and launcher_label_bridge.S — contain linker-resolved internal relocations and are verified
# against linked .so outputs by their dedicated suites under scripts/tests/{dock-glass,launcher-glass,launcher-labels}/.)
RODATA_TEMPLATES: tuple[tuple[str, str], ...] = (
    ("carousel_idle.S", ".rodata.carousel_idle"),
    ("drawer_background.S", ".rodata.drawer_bg"),
    ("icon_highlight_bridge.S", ".rodata.icon_highlight_bridge"),
    ("maml_hd_scale.S", ".rodata.maml_hd_scale"),
    ("maml_icon_update.S", ".rodata.maml_icon_update"),
    ("maml_ticker_idle.S", ".rodata.maml_ticker_idle"),
    ("pad_dock_bridge.S", ".rodata.pad_dock"),
    ("pad_recents_bridge.S", ".rodata.pad_recents"),
    ("recents_white_backing_bridge.S", ".rodata.recents_white_backing_bridge"),
    ("search_capsule.S", ".rodata.search_capsule"),
    ("small_folder_material_bridge.S", ".rodata.small_folder_material"),
    ("small_folder_scale.S", ".rodata.small_folder_scale"),
    ("top_task_guard_bridge.S", ".rodata.top_task_guard"),
    ("transition_blur.S", ".rodata.transition_blur"),
    ("transition_blur.S", ".rodata.drawer_idle"),
)


def verify_binary_parity(so_bytes: bytes, label: str) -> None:
    for asm_file, section in RODATA_TEMPLATES:
        blob, _ = load_asm_section(asm_file, section, lambda _name: False)
        template = bytes(blob)
        if not template:
            raise AssertionError(f"empty template extracted for {asm_file} {section}")
        if template not in so_bytes:
            raise AssertionError(
                f"PARITY FAILURE: {asm_file} ({section}, {len(template)} B) missing from {label}"
            )
        digest = hashlib.sha256(template).hexdigest()[:16]
        print(f"PARITY OK {asm_file} {section} ({len(template)} B, sha256={digest})", flush=True)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--list", action="store_true", help="list registered bridge tests")
    parser.add_argument("--filter", help="run only scripts whose name contains this substring")
    parser.add_argument("--apk", type=Path, help="verify all 15 relocation-free .rodata.* templates in APK")
    parser.add_argument("--so", type=Path, help="verify all 15 relocation-free .rodata.* templates in .so")
    parser.add_argument("--parity-only", action="store_true", help="skip Unicorn scripts, run parity only")
    args = parser.parse_args()

    if args.list:
        for script in BRIDGE_SCRIPTS:
            print(script)
        return 0

    if not args.parity_only and importlib.util.find_spec("unicorn") is None:
        raise SystemExit(
            "unicorn is not installed in this Python interpreter. Run with:\n"
            "  uv run --with-requirements scripts/tests/requirements-emulation.txt "
            "python3 scripts/tests/run_arm64_bridge_tests.py"
        )

    started = time.monotonic()
    ran = 0
    if not args.parity_only:
        selected = [s for s in BRIDGE_SCRIPTS if not args.filter or args.filter in s]
        if not selected:
            raise SystemExit(f"No ARM64 bridge test matched --filter={args.filter!r}")
        for script in selected:
            t0 = time.monotonic()
            subprocess.run([sys.executable, str(HERE / script)], cwd=REPO, check=True)
            ran += 1
            print(f"PASS {script} ({time.monotonic() - t0:.2f}s)", flush=True)

    if args.apk is not None:
        with zipfile.ZipFile(args.apk) as zf:
            so_bytes = zf.read("lib/arm64-v8a/libkeihome_hyos_lsp.so")
        verify_binary_parity(so_bytes, args.apk.name)
    if args.so is not None:
        verify_binary_parity(args.so.read_bytes(), args.so.name)

    elapsed = time.monotonic() - started
    print(f"ARM64 bridge suite passed ({ran} Unicorn scripts in {elapsed:.2f}s)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
