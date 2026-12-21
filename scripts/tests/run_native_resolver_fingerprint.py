#!/usr/bin/env python3
"""Build and run KeiHome's unified native resolver fingerprint & timing harness.

Runs every production Dart (libapp.so) and Rust (libapp_launcher.so,
librust_maml_sdk.so) structural resolver in a single host binary, printing
deterministic key=value fingerprints and per-resolver timings.

Use --record before a scan-strategy/indexing refactor and --baseline after to
prove zero behavior drift across all captured launcher builds while measuring
exact before/after latency changes.
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import statistics
import subprocess
import sys
import tempfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
CPP_DIR = REPO_ROOT / "app" / "src" / "main" / "cpp"
TEST_CPP = REPO_ROOT / "app" / "src" / "test" / "cpp" / "native_resolver_fingerprint_test.cpp"

RESOLVER_SOURCES = [
    "carousel_idle_profile.cpp",
    "dock_glass_profile.cpp",
    "dock_glass_refresh.cpp",
    "icon_dimming_profile.cpp",
    "icon_highlight_profile.cpp",
    "launcher_glass_material_profile.cpp",
    "launcher_label_profile.cpp",
    "maml_icon_update_profile.cpp",
    "maml_zip_release_profile.cpp",
    "maml_zip_share_profile.cpp",
    "monet_image_identity.cpp",
    "monet_image_recovery_resolver.cpp",
    "monet_tint_profile.cpp",
    "monochrome_gate_resolver.cpp",
    "recents_white_backing_profile.cpp",
    "selection_profile.cpp",
    "small_folder_material_profile.cpp",
    "transition_blur_profile.cpp",
    "wallpaper_reconnect_profile.cpp",
]


def build_binary(output: Path, *, sanitize: bool = False) -> None:
    compiler = os.environ.get("CXX") or shutil.which("clang++") or shutil.which("g++")
    if compiler is None:
        raise SystemExit("no host C++ compiler found")
    cmd = [
        compiler,
        "-std=c++17",
        "-O2",
        "-Wall",
        "-Wextra",
        "-Werror",
        f"-I{CPP_DIR}",
    ]
    if sanitize:
        cmd += ["-fsanitize=address,undefined", "-fno-omit-frame-pointer", "-fno-sanitize-recover=all"]
    cmd.append(str(TEST_CPP))
    cmd.extend(str(CPP_DIR / src) for src in RESOLVER_SOURCES)
    cmd += ["-o", str(output)]
    subprocess.run(cmd, check=True)


def run_once(binary: Path, dart: str, launcher: str, maml: str) -> tuple[dict[str, str], dict[str, float]]:
    args = [str(binary)]
    if dart != "-":
        args += ["--dart", dart]
    if launcher != "-":
        args += ["--launcher", launcher]
    if maml != "-":
        args += ["--maml", maml]
    proc = subprocess.run(args, check=True, capture_output=True, text=True)
    values: dict[str, str] = {}
    for line in proc.stdout.splitlines():
        k, sep, v = line.partition("=")
        if sep:
            values[k] = v
    timings: dict[str, float] = {}
    for line in proc.stderr.splitlines():
        if line.startswith("timing."):
            k, sep, v = line[len("timing."):].partition("=")
            if sep:
                timings[k] = float(v)
    return values, timings


def discover_inventory() -> list[tuple[str, str, str, str]]:
    inv_path = REPO_ROOT / "scripts" / "tests" / "monet-selection" / "fixture_inventory.json"
    names = json.loads(inv_path.read_text(encoding="utf-8"))
    if isinstance(names, dict):
        names = names.get("fixtures", [])
    images: list[tuple[str, str, str, str]] = []
    launchers_root = REPO_ROOT / ".artifacts" / "inputs" / "launchers"
    for name in names:
        d = launchers_root / name
        dart = d / "libapp.so"
        if not dart.is_file():
            continue
        launcher = d / "libapp_launcher.so"
        images.append((
            name,
            str(dart),
            str(launcher) if launcher.is_file() else "-",
            "-",
        ))
    maml_path = REPO_ROOT / "scripts" / "tests" / "maml-zip-release" / "fixtures.json"
    if maml_path.is_file():
        maml_data = json.loads(maml_path.read_text(encoding="utf-8"))
        for key, prefix in (("framework_sdks", "maml"), ("negative_launcher_sdks", "maml-neg")):
            for rel_path in maml_data.get(key, []):
                p = REPO_ROOT / rel_path
                if p.is_file():
                    label = f"{prefix}:{p.parent.name}/{p.name}"
                    images.append((label, "-", "-", str(p)))
    return images


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--image", nargs=4, action="append", default=[],
                        metavar=("NAME", "DART_SO", "LAUNCHER_SO", "MAML_SO"),
                        help="use '-' to omit any library")
    parser.add_argument("--all-inventory", action="store_true",
                        help="run all captured launcher & MAML fixtures under .artifacts/inputs/")
    parser.add_argument("--record", type=Path)
    parser.add_argument("--baseline", type=Path)
    parser.add_argument("--repeat", type=int, default=1,
                        help="repeat each image N times and report median timings")
    parser.add_argument("--sanitize", action="store_true",
                        help="build with ASan/UBSan")
    args = parser.parse_args()

    targets = [tuple(x) for x in args.image]
    if args.all_inventory:
        targets.extend(discover_inventory())
    if not targets:
        raise SystemExit("pass --all-inventory or at least one --image")

    failures = 0
    results: dict[str, dict[str, str]] = {}
    with tempfile.TemporaryDirectory() as tmp:
        binary = Path(tmp) / "native_resolver_fingerprint_test"
        build_binary(binary, sanitize=args.sanitize)
        for name, dart, launcher, maml in targets:
            samples: dict[str, list[float]] = {}
            first_values: dict[str, str] | None = None
            for _ in range(max(1, args.repeat)):
                values, timings = run_once(binary, dart, launcher, maml)
                if first_values is None:
                    first_values = values
                elif values != first_values:
                    failures += 1
                    print(f"ERROR [{name}]: non-deterministic output across repeats!")
                for k, v in timings.items():
                    samples.setdefault(k, []).append(v)
            assert first_values is not None
            results[name] = first_values
            medians = {k: statistics.median(vs) for k, vs in samples.items()}
            summary = ", ".join(f"{k}={v:.2f}ms" for k, v in medians.items())
            print(f"[{name}] {summary}")

    if args.record:
        args.record.parent.mkdir(parents=True, exist_ok=True)
        args.record.write_text(json.dumps(results, indent=2, sort_keys=True) + "\n", encoding="utf-8")
        print(f"Recorded baseline for {len(results)} targets to {args.record}")
    elif args.baseline:
        baseline = json.loads(args.baseline.read_text(encoding="utf-8"))
        for name, values in results.items():
            if name not in baseline:
                failures += 1
                print(f"MISSING in baseline: {name}")
                continue
            for k in sorted(set(values) | set(baseline[name])):
                if values.get(k) != baseline[name].get(k):
                    failures += 1
                    print(f"DIFF [{name}] {k}: baseline={baseline[name].get(k)} current={values.get(k)}")

    print("PASS" if failures == 0 else f"FAIL ({failures})")
    return 0 if failures == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
