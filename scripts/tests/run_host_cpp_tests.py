#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Compile and execute all zero-fixture KeiHome host C++ tests under ASan + UBSan.

Runs cleanly on Linux CI and macOS without Gradle, Android SDK/NDK, devices, or OEM .so fixtures.
"""
from __future__ import annotations

import argparse
from dataclasses import dataclass
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time
import zipfile

REPO = Path(__file__).resolve().parents[2]
CPP = REPO / "app/src/main/cpp"
TEST_CPP = REPO / "app/src/test/cpp"
STUBS = TEST_CPP / "stubs"
SCRIPTS_TESTS = REPO / "scripts/tests"


@dataclass(frozen=True)
class HostCppTest:
    name: str
    sources: tuple[Path, ...]
    args_runs: tuple[tuple[str, ...], ...] = ((),)
    pthread: bool = False
    no_exceptions: bool = False
    pedantic: bool = False
    extra_includes: tuple[Path, ...] = ()


TESTS: tuple[HostCppTest, ...] = (
    # Tier 1: pure zero-fixture host C++ unit tests
    HostCppTest(
        name="got_slot_patch",
        sources=(TEST_CPP / "got_slot_patch_test.cpp",),
        pthread=True,
        no_exceptions=True,
    ),
    HostCppTest(
        name="icon_dimming_profile",
        sources=(TEST_CPP / "icon_dimming_profile_test.cpp", CPP / "icon_highlight_profile.cpp"),
    ),
    HostCppTest(
        name="arm64_dart_entry_index",
        sources=(TEST_CPP / "arm64_dart_entry_index_test.cpp",),
    ),
    HostCppTest(
        name="bg_thread_priority",
        sources=(TEST_CPP / "bg_thread_priority_test.cpp", CPP / "bg_thread_priority.cpp"),
        pthread=True,
    ),
    HostCppTest(
        name="deferred_zip_release",
        sources=(TEST_CPP / "deferred_zip_release_test.cpp", CPP / "deferred_zip_release.cpp"),
        pthread=True,
    ),
    HostCppTest(
        name="launcher_glass_patch",
        sources=(TEST_CPP / "launcher_glass_patch_test.cpp", CPP / "launcher_glass_patch.cpp"),
        no_exceptions=True,
    ),
    HostCppTest(
        name="launcher_glass_policy",
        sources=(TEST_CPP / "launcher_glass_policy_test.cpp", CPP / "launcher_glass_policy.cpp"),
        pthread=True,
    ),
    HostCppTest(
        name="launcher_label_branch",
        sources=(TEST_CPP / "launcher_label_branch_test.cpp", CPP / "icon_highlight_profile.cpp"),
    ),
    HostCppTest(
        name="maml_ticker_idle_profile",
        sources=(TEST_CPP / "maml_ticker_idle_profile_test.cpp", CPP / "maml_ticker_idle_profile.cpp"),
    ),
    HostCppTest(
        name="maml_zip_share",
        sources=(TEST_CPP / "maml_zip_share_test.cpp", CPP / "maml_zip_share.cpp"),
        pthread=True,
    ),
    HostCppTest(
        name="monet_policy_server",
        sources=(TEST_CPP / "monet_policy_server_test.cpp", CPP / "launcher_glass_policy.cpp"),
        pthread=True,
        no_exceptions=True,
    ),
    HostCppTest(
        name="dock_glass_folder_snapshot",
        sources=(
            TEST_CPP / "dock_glass_folder_snapshot_test.cpp",
            CPP / "dock_glass_profile.cpp",
            CPP / "launcher_label_profile.cpp",
            CPP / "icon_highlight_profile.cpp",
        ),
    ),
    HostCppTest(
        name="dock_glass_geometry",
        sources=(SCRIPTS_TESTS / "dock-glass/test_geometry.cpp",),
        pedantic=True,
    ),
    HostCppTest(
        name="arm64_exact_patch",
        sources=(SCRIPTS_TESTS / "icon-highlight/test_exact_patch.cpp", CPP / "arm64_exact_patch.cpp"),
    ),
    HostCppTest(
        name="monet_install_readiness",
        sources=(SCRIPTS_TESTS / "icon-highlight/test_monet_readiness.cpp",),
        no_exceptions=True,
        extra_includes=(STUBS,),
    ),
    HostCppTest(
        name="monet_image_recovery_worker",
        sources=(
            SCRIPTS_TESTS / "monet-image-recovery/test_worker.cpp",
            CPP / "monet_image_recovery.cpp",
        ),
        args_runs=(("success",), ("reject",), ("hook-fail",)),
        extra_includes=(STUBS,),
    ),
    # Tier 2: hybrid resolver/state-machine C++ tests (0-arg synthetic + negative mode, zero OEM .so)
    HostCppTest(
        name="recents_white_backing",
        sources=(
            TEST_CPP / "recents_white_backing_test.cpp",
            CPP / "recents_white_backing_profile.cpp",
            CPP / "arm64_exact_patch.cpp",
            CPP / "icon_highlight_profile.cpp",
        ),
    ),
    HostCppTest(
        name="wallpaper_reconnect",
        sources=(
            TEST_CPP / "wallpaper_reconnect_test.cpp",
            CPP / "wallpaper_reconnect_hooks.cpp",
            CPP / "wallpaper_reconnect_profile.cpp",
        ),
        extra_includes=(STUBS,),
    ),
    HostCppTest(
        name="pad_dock_profile_negative",
        sources=(
            TEST_CPP / "pad_dock_profile_test.cpp",
            CPP / "pad_dock_profile.cpp",
            CPP / "icon_highlight_profile.cpp",
        ),
    ),
    HostCppTest(
        name="pad_recents_profile_negative",
        sources=(
            TEST_CPP / "pad_recents_profile_test.cpp",
            CPP / "pad_recents_profile.cpp",
            CPP / "pad_dock_profile.cpp",
            CPP / "icon_highlight_profile.cpp",
        ),
    ),
    HostCppTest(
        name="top_task_guard_profile_negative",
        sources=(
            TEST_CPP / "top_task_guard_profile_test.cpp",
            CPP / "top_task_guard_profile.cpp",
            CPP / "icon_highlight_profile.cpp",
        ),
    ),
    HostCppTest(
        name="wave2b_profile_negative",
        sources=(
            TEST_CPP / "wave2b_profile_test.cpp",
            CPP / "small_folder_scale_profile.cpp",
            CPP / "drawer_background_profile.cpp",
            CPP / "icon_highlight_profile.cpp",
        ),
    ),
    HostCppTest(
        name="wave3_profile_negative",
        sources=(
            TEST_CPP / "wave3_profile_test.cpp",
            CPP / "maml_hd_scale_profile.cpp",
            CPP / "search_capsule_profile.cpp",
            CPP / "icon_highlight_profile.cpp",
        ),
    ),
)

MONET_IDENTITY_HARNESS = r"""
#include "monet_image_identity.h"
#include <cstdio>
#include <fstream>
#include <iterator>
#include <string>
int main(int n, char** v) {
  if (n != 3) return 2;
  unsigned char digest[32];
  if (std::string(v[1]) == "library") {
    if (!HashMonetLibrary(v[2], digest)) return 3;
  } else {
    std::ifstream f(v[2], std::ios::binary);
    std::string b((std::istreambuf_iterator<char>(f)), {});
    MonetSha256(b.data(), b.size(), digest);
  }
  for (auto b : digest) std::printf("%02x", b);
  std::puts("");
}
"""


def find_compiler() -> str:
    compiler = os.environ.get("CXX") or shutil.which("clang++") or shutil.which("g++")
    if not compiler:
        raise SystemExit("No host C++ compiler (clang++/g++) found")
    return compiler


def run_monet_image_identity(compiler: str, work: Path, sanitize: bool) -> None:
    harness = work / "monet_image_identity_main.cpp"
    harness.write_text(MONET_IDENTITY_HARNESS, encoding="utf-8")
    exe = work / "monet_image_identity"
    cmd = [compiler, "-std=c++17", "-UNDEBUG", "-Wall", "-Wextra", "-Werror", "-O1", "-g"]
    if sanitize:
        cmd += ["-fno-omit-frame-pointer", "-fsanitize=address,undefined", "-fno-sanitize-recover=all"]
    cmd += ["-I", str(CPP), str(harness), str(CPP / "monet_image_identity.cpp"), "-o", str(exe)]
    subprocess.run(cmd, check=True)

    def invoke(mode: str, path: str | Path, accepted: bool = True) -> str:
        result = subprocess.run([str(exe), mode, str(path)], capture_output=True, text=True)
        if (result.returncode == 0) != accepted:
            raise AssertionError((path, result.returncode, result.stderr))
        return result.stdout.strip()

    for length in (0, 1, 3, 55, 56, 63, 64, 65, 119, 120, 127, 128, 4096, 1_000_000):
        value = bytes((i * 37 + 13) % 256 for i in range(length))
        fixture = work / "input"
        fixture.write_bytes(value)
        assert invoke("hash", fixture) == hashlib.sha256(value).hexdigest()

    library = b"\x7fELF" + bytes(range(256)) * 8
    lib = work / "libapp.so"
    lib.write_bytes(library)
    expected = hashlib.sha256(library).hexdigest()
    assert invoke("library", lib) == expected

    entry = "lib/arm64-v8a/libapp.so"
    apk = work / "example.apk"
    with zipfile.ZipFile(apk, "w") as archive:
        archive.writestr("assets/unrelated", b"other")
        archive.writestr(entry, library)
        archive.comment = b"comment"
    assert invoke("library", f"{apk}!/{entry}") == expected
    invoke("library", f"{apk}!/lib/arm64-v8a/missing.so", False)

    compressed = work / "compressed.apk"
    with zipfile.ZipFile(compressed, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        archive.writestr(entry, library)
    invoke("library", f"{compressed}!/{entry}", False)

    apk_bytes = apk.read_bytes()
    for cut in (1, 21, 64):
        broken = work / f"truncated{cut}.apk"
        broken.write_bytes(apk_bytes[:-cut])
        invoke("library", f"{broken}!/{entry}", False)

    lib.write_bytes(b"not an ELF")
    invoke("library", lib, False)


def run_case(compiler: str, case: HostCppTest, work: Path, sanitize: bool) -> None:
    exe = work / case.name
    cmd = [compiler, "-std=c++17", "-UNDEBUG", "-Wall", "-Wextra", "-Werror", "-O1", "-g"]
    if case.no_exceptions:
        cmd += ["-fno-exceptions", "-fno-rtti"]
    if case.pedantic:
        cmd += ["-Wpedantic"]
    if sanitize:
        cmd += ["-fno-omit-frame-pointer", "-fsanitize=address,undefined", "-fno-sanitize-recover=all"]
    if case.pthread:
        cmd += ["-pthread"]
    cmd += ["-I", str(CPP)]
    for inc in case.extra_includes:
        cmd += ["-I", str(inc)]
    cmd += [str(src) for src in case.sources]
    cmd += ["-o", str(exe)]
    subprocess.run(cmd, check=True)
    for argv in case.args_runs:
        result = subprocess.run(
            [str(exe), *argv],
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
        )
        if result.returncode != 0:
            if result.stdout:
                sys.stderr.write(result.stdout)
                if not result.stdout.endswith("\n"):
                    sys.stderr.write("\n")
            raise subprocess.CalledProcessError(
                result.returncode, [str(exe), *argv], output=result.stdout
            )


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--list", action="store_true", help="list registered host C++ tests")
    parser.add_argument("--filter", help="run only tests whose name contains this substring")
    parser.add_argument("--no-sanitize", action="store_true", help="disable ASan/UBSan")
    args = parser.parse_args()

    all_names = [t.name for t in TESTS] + ["monet_image_identity"]
    if args.list:
        for name in all_names:
            print(name)
        return 0

    selected = [t for t in TESTS if not args.filter or args.filter in t.name]
    run_identity = not args.filter or args.filter in "monet_image_identity"
    if not selected and not run_identity:
        raise SystemExit(f"No host C++ test matched --filter={args.filter!r}")

    compiler = find_compiler()
    sanitize = not args.no_sanitize
    started = time.monotonic()
    passed = 0
    with tempfile.TemporaryDirectory(prefix="keihome-host-cpp-") as tmp:
        work = Path(tmp)
        for case in selected:
            t0 = time.monotonic()
            run_case(compiler, case, work, sanitize)
            passed += 1
            print(f"PASS {case.name} ({time.monotonic() - t0:.2f}s)", flush=True)
        if run_identity:
            t0 = time.monotonic()
            run_monet_image_identity(compiler, work, sanitize)
            passed += 1
            print(f"PASS monet_image_identity ({time.monotonic() - t0:.2f}s)", flush=True)

    print(f"All {passed} host C++ tests passed in {time.monotonic() - started:.2f}s")
    return 0


if __name__ == "__main__":
    sys.exit(main())
