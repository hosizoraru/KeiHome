#!/usr/bin/env python3
"""Link only production material assembly and policy for host ARM64 execution."""
from contextlib import contextmanager
from pathlib import Path
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[3]
CPP = ROOT / "app/src/main/cpp"
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from _common.ndk import find_clang, ndk_toolchain


@contextmanager
def standalone_payload(ndk=None):
    _, tools = ndk_toolchain(explicit=ndk, required_tools=())
    compiler = find_clang(tools, cpp=True, preferred_api=26)
    with tempfile.TemporaryDirectory(prefix="keihome-material-arm64-") as directory:
        output = Path(directory) / "libmaterial_test.so"
        subprocess.run([
            str(compiler), "-shared", "-fPIC", "-O2", "-g", "-nostdlib",
            "-fno-exceptions", "-fno-rtti", "-fno-stack-protector",
            "-mno-outline-atomics", "-mbranch-protection=standard",
            "-Wl,-Bsymbolic,--no-undefined,--pack-dyn-relocs=none",
            "-I", str(CPP), str(CPP / "launcher_glass_material_bridge.S"),
            str(CPP / "launcher_glass_policy.cpp"), "-o", str(output),
        ], check=True)
        yield output
