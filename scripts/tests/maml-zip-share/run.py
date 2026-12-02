#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Shared Rust MAML ZIP directory: resolver on SDK fixtures plus host ownership tests."""
import argparse
import hashlib
import json
import lzma
import os
from pathlib import Path
import re
import struct
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[3]
HERE = Path(__file__).resolve().parent


def llvm(tool):
    ndk = os.environ.get("ANDROID_NDK_HOME")
    roots = [Path(ndk)] if ndk else sorted((Path.home() / "Library/Android/sdk/ndk").glob("*"))
    for root in reversed(roots):
        found = list(root.glob(f"toolchains/llvm/prebuilt/*/bin/{tool}"))
        if found:
            return str(found[0])
    raise SystemExit(f"{tool} not found; set ANDROID_NDK_HOME")


def symbols(path):
    """Demangled debug symbols from .gnu_debugdata: name -> RVA."""
    with tempfile.TemporaryDirectory() as scratch:
        packed = Path(scratch) / "debugdata.xz"
        subprocess.run([llvm("llvm-objcopy"), f"--dump-section=.gnu_debugdata={packed}", str(path),
                        str(Path(scratch) / "stripped")], check=True)
        debug = Path(scratch) / "debug.elf"
        debug.write_bytes(lzma.decompress(packed.read_bytes()))
        listing = subprocess.run([llvm("llvm-nm"), "-C", str(debug)], check=True,
                                 capture_output=True, text=True).stdout
    table = {}
    for line in listing.splitlines():
        parts = line.split(" ", 2)
        if len(parts) == 3 and parts[1] in "tT":
            table.setdefault(parts[2], int(parts[0], 16))
    return table


def call_sites(path, constructor):
    """RVAs of `add x0, sp` reader setups five words before each `bl constructor`."""
    data = path.read_bytes()
    phoff, = struct.unpack_from("<Q", data, 32)
    phnum, = struct.unpack_from("<H", data, 56)
    sites = []
    for i in range(phnum):
        kind, flags, offset, vaddr, _, filesz = struct.unpack_from("<IIQQQQ", data, phoff + i * 56)
        if kind != 1 or not flags & 1:
            continue
        for at in range(0, filesz - 3, 4):
            word, = struct.unpack_from("<I", data, offset + at)
            if word & 0xfc000000 != 0x94000000:
                continue
            delta = ((word & 0x03ffffff) ^ 0x02000000) - 0x02000000
            if vaddr + at + delta * 4 == constructor:
                sites.append(vaddr + at - 20)
    return sites


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--inventory", type=Path, default=HERE / "fixtures.json")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--cxx", default=os.environ.get("CXX", "clang++"))
    parser.add_argument("--ownership-only", action="store_true",
                        help="skip the SDK fixtures (.artifacts/inputs) and run only the ownership tests")
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    cpp = ROOT / "app/src/main/cpp"
    tests = ROOT / "app/src/test/cpp"
    common = [args.cxx, "-std=c++17", "-Wall", "-Wextra", "-Werror", "-I" + str(cpp)]
    resolver = args.output / "share-profile"
    subprocess.run(common + ["-O2", str(tests / "maml_zip_share_profile_test.cpp"),
                             str(cpp / "maml_zip_share_profile.cpp"), str(cpp / "maml_zip_release_profile.cpp"),
                             str(cpp / "icon_highlight_profile.cpp"), "-o", str(resolver)], check=True)
    results = []
    inventory = {} if args.ownership_only else json.loads(args.inventory.read_text())
    for name in inventory.get("rejected_sdks", []):
        path = ROOT / name
        run = subprocess.run([str(resolver), str(path), "--reject"], check=True, capture_output=True, text=True)
        row = {"image": name, "sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
               "host_test": run.stdout.strip()}
        results.append(row)
        print(json.dumps(row), flush=True)
    for name in inventory.get("framework_sdks", []):
        path = ROOT / name
        table = symbols(path)
        roots = [rva for sym, rva in table.items()
                 if re.search(r"Arc<zip::read::zip_archive::Shared>>::drop_slow$", sym)]
        opens = [rva for sym, rva in table.items()
                 if sym == "<zip::read::zip_archive::ZipArchive<std::io::buffered::bufreader::"
                           "BufReader<std::fs::File>>>::new"]
        assert len(roots) == 1 and len(opens) == 1, (name, roots, opens)
        sites = call_sites(path, opens[0])
        assert sites, name
        run = subprocess.run([str(resolver), str(path), hex(roots[0]), hex(opens[0]), *map(hex, sites)],
                             check=True, capture_output=True, text=True)
        row = {"image": name, "sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
               "drop_slow": hex(roots[0]), "constructor": hex(opens[0]),
               "call_sites": [hex(s) for s in sites], "host_test": run.stdout.strip()}
        results.append(row)
        print(json.dumps(row), flush=True)
    for sanitizer in ("address,undefined", "thread"):
        binary = args.output / ("ownership-" + sanitizer.replace(",", "-"))
        subprocess.run(common + ["-O1", "-g", "-fsanitize=" + sanitizer, "-pthread",
                                 str(tests / "maml_zip_share_test.cpp"), str(cpp / "maml_zip_share.cpp"),
                                 "-o", str(binary)], check=True)
        run = subprocess.run([str(binary)], check=True, capture_output=True, text=True)
        results.append({"ownership": sanitizer, "result": run.stdout.strip()})
        print(run.stdout.strip(), f"({sanitizer})", flush=True)
    (args.output / "results.json").write_text(json.dumps(results, indent=2) + "\n")


if __name__ == "__main__":
    main()
