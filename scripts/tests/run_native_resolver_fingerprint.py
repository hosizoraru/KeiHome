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
    "drawer_background_profile.cpp",
    "icon_dimming_profile.cpp",
    "icon_highlight_profile.cpp",
    "launcher_glass_material_profile.cpp",
    "launcher_label_profile.cpp",
    "maml_hd_scale_profile.cpp",
    "maml_icon_update_profile.cpp",
    "maml_ticker_idle_profile.cpp",
    "maml_zip_release_profile.cpp",
    "maml_zip_share_profile.cpp",
    "monet_image_identity.cpp",
    "monet_image_recovery_resolver.cpp",
    "monet_tint_profile.cpp",
    "monochrome_gate_resolver.cpp",
    "pad_dock_profile.cpp",
    "pad_recents_profile.cpp",
    "recents_white_backing_profile.cpp",
    "search_capsule_profile.cpp",
    "selection_profile.cpp",
    "small_folder_material_profile.cpp",
    "small_folder_scale_profile.cpp",
    "top_task_guard_profile.cpp",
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


def run_once(binary: Path, dart: str, launcher: str, maml: str, *, dump_patches: bool = False) -> tuple[dict[str, str], dict[str, float]]:
    args = [str(binary)]
    if dump_patches:
        args.append("--dump-patches")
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
    # Linked worktrees share the main checkout's captures when none are local.
    root = REPO_ROOT
    if not (root / ".artifacts/inputs").exists() and (root / ".git").is_file():
        common = subprocess.check_output(
            ["git", "rev-parse", "--path-format=absolute", "--git-common-dir"], cwd=root, text=True)
        root = Path(common.strip()).parent
    launchers_root = root / ".artifacts/inputs/launchers"
    # The selection inventory omits tablet builds.
    captured = sorted(p.parent.name for p in launchers_root.glob("*/libapp.so"))
    for name in dict.fromkeys([*names, *captured]):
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
                p = root / rel_path
                if p.is_file():
                    label = f"{prefix}:{p.parent.name}/{p.name}"
                    images.append((label, "-", "-", str(p)))
    return images


def check_no_overlap(name: str, values: dict[str, str]) -> int:
    inline = ("monet_tint.", "monet_selection.", "monet_image_recovery.",
              "wallpaper_reconnect.", "zip_release.", "zip_share.")
    libraries: dict[str, list[tuple[int, int, str]]] = {}
    for key, value in values.items():
        if key.startswith("patch."):
            _, lib, site = key.split(".", 2)
            rva, width = value.split(":")
            start = int(rva, 16)
            libraries.setdefault(lib, []).append((start, start + int(width), site))
    failures = 0
    for lib, sites in libraries.items():
        sites.sort()
        for i, (start, end, site) in enumerate(sites):
            for j in range(i - 1, -1, -1):
                prev, prev_end, other = sites[j]
                if start - prev >= 32:
                    break
                if prev_end > start:
                    print(f"ERROR [{name}] {lib} overlap: {other}@{prev:#x} and {site}@{start:#x}")
                    failures += 1
                elif start - prev >= 16 and ((prev_end - prev == 16 and other.startswith(inline)) or
                                             (end - start == 16 and site.startswith(inline))):
                    print(f"WARNING [{name}] {lib} inline guard: {other} and {site} are {start-prev}B apart")
    return failures


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--image", nargs=4, action="append", default=[],
                        metavar=("NAME", "DART_SO", "LAUNCHER_SO", "MAML_SO"),
                        help="use '-' to omit any library")
    parser.add_argument("--all-inventory", action="store_true",
                        help="run all captured launcher & MAML fixtures under .artifacts/inputs/")
    parser.add_argument("--dump-patches", action="store_true")
    parser.add_argument("--check-no-overlap", action="store_true")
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
                values, timings = run_once(binary, dart, launcher, maml,
                                           dump_patches=args.dump_patches or args.check_no_overlap)
                if first_values is None:
                    first_values = values
                elif values != first_values:
                    failures += 1
                    print(f"ERROR [{name}]: non-deterministic output across repeats!")
                for k, v in timings.items():
                    samples.setdefault(k, []).append(v)
            assert first_values is not None
            if args.check_no_overlap:
                failures += check_no_overlap(name, first_values)
                if first_values.get("dart.pad_dock_recent_max.mismatch") == "1":
                    failures += 1
                    print(f"ERROR [{name}] Pad Dock recent-max sites disagree")
            results[name] = {k: v for k, v in first_values.items() if not k.startswith("patch.")}
            medians = {k: statistics.median(vs) for k, vs in samples.items()}
            summary = ", ".join(f"{k}={v:.2f}ms" for k, v in medians.items())
            print(f"[{name}] {summary}")
            if args.dump_patches:
                for key, value in first_values.items():
                    if key.startswith("patch."):
                        print(f"{key}={value}")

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
