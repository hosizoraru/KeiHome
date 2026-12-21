# SPDX-License-Identifier: Apache-2.0
"""Cross-platform Android NDK LLVM toolchain discovery and ARM64 .S section loader."""
from __future__ import annotations

import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import tempfile

REPO = Path(__file__).resolve().parents[3]
CPP_DIR = REPO / "app/src/main/cpp"
DEFAULT_API = 37


def _sdk_roots() -> list[Path]:
    roots: list[Path] = []
    for key in ("ANDROID_SDK_ROOT", "ANDROID_HOME"):
        val = os.environ.get(key)
        if val:
            roots.append(Path(val).expanduser())
    props = REPO / "local.properties"
    if props.is_file():
        for line in props.read_text(encoding="utf-8", errors="ignore").splitlines():
            if line.strip().startswith("sdk.dir="):
                raw = line.split("=", 1)[1].strip()
                raw = raw.replace("\\:", ":").replace("\\ ", " ").replace("\\\\", "\\")
                sdk = Path(raw).expanduser()
                roots.append(sdk if sdk.is_absolute() else REPO / sdk)
    roots.extend((Path.home() / "Library/Android/sdk", Path.home() / "Android/Sdk"))
    return roots


def _ndk_candidates(explicit: str | Path | None = None) -> list[Path]:
    if explicit:
        return [Path(explicit).expanduser().resolve()]
    for env_key in ("NDK_DIR", "ANDROID_NDK_HOME", "ANDROID_NDK_ROOT"):
        val = os.environ.get(env_key)
        if val:
            return [Path(val).expanduser().resolve()]
    found = {
        p.resolve()
        for sdk in _sdk_roots()
        if (sdk / "ndk").is_dir()
        for p in (sdk / "ndk").glob("*")
        if p.is_dir()
    }
    return sorted(
        found,
        key=lambda p: tuple(int(n) for n in re.findall(r"\d+", p.name)),
        reverse=True,
    )


def ndk_toolchain(
    api: int = DEFAULT_API,
    *,
    explicit: str | Path | None = None,
    required_tools: tuple[str, ...] = ("llvm-nm", "llvm-objcopy", "llvm-objdump", "ld.lld"),
) -> tuple[Path, Path]:
    """Return (ndk_root, llvm_bin_dir) on macOS or Linux without hardcoded user paths."""
    host = {"Darwin": "darwin", "Linux": "linux"}.get(platform.system())
    if host is None:
        raise RuntimeError("This host runner supports macOS and Linux.")
    clang_names = (f"aarch64-linux-android{api}-clang", f"aarch64-linux-android{api}-clang++")
    for ndk in _ndk_candidates(explicit):
        prebuilt_root = ndk / "toolchains/llvm/prebuilt"
        if not prebuilt_root.is_dir():
            continue
        for prebuilt in sorted(prebuilt_root.glob(f"{host}-*")):
            tools = prebuilt / "bin"
            needed = (*clang_names, *required_tools)
            if all((tools / name).is_file() and os.access(tools / name, os.X_OK) for name in needed):
                return ndk, tools
    raise RuntimeError(
        f"No usable Android NDK with API {api} LLVM tools found; set NDK_DIR or ANDROID_SDK_ROOT."
    )


def find_clang(tools: Path, *, cpp: bool = False, preferred_api: int = DEFAULT_API) -> Path:
    suffix = "clang++" if cpp else "clang"
    preferred = tools / f"aarch64-linux-android{preferred_api}-{suffix}"
    if preferred.is_file():
        return preferred
    matches = sorted(
        tools.glob(f"aarch64-linux-android*-{suffix}"),
        key=lambda p: tuple(int(n) for n in re.findall(r"\d+", p.name)),
    )
    if matches:
        return matches[-1]
    raise FileNotFoundError(f"No aarch64-linux-android*-{suffix} under {tools}")


def find_llvm_tool(name: str, *, explicit_ndk: str | Path | None = None) -> str:
    try:
        _, tools = ndk_toolchain(explicit=explicit_ndk, required_tools=(name,))
        return str(tools / name)
    except RuntimeError:
        on_path = shutil.which(name)
        if on_path:
            return on_path
        raise


def load_asm_section(
    asm_file: str | Path,
    section: str,
    symbol_predicate,
) -> tuple[bytearray, dict[str, int]]:
    """Assemble an app/src/main/cpp/*.S file in a scratch dir and extract (bytes, symbols).

    Avoids depending on prebuilt Gradle app/.cxx artifacts so ARM64 Unicorn tests run cleanly
    from a fresh checkout on both macOS and Linux.
    """
    src = Path(asm_file)
    if not src.is_absolute():
        src = CPP_DIR / src
    if not src.is_file():
        raise FileNotFoundError(f"ARM64 assembly source not found: {src}")
    _, tools = ndk_toolchain(required_tools=("llvm-nm", "llvm-objcopy"))
    cc = find_clang(tools, cpp=False)
    nm = tools / "llvm-nm"
    objcopy = tools / "llvm-objcopy"
    with tempfile.TemporaryDirectory(prefix="keihome-arm64-asm-") as tmp:
        tmp_path = Path(tmp)
        obj = tmp_path / f"{src.stem}.o"
        raw = tmp_path / "section.bin"
        copy_out = tmp_path / "copy.o"
        subprocess.run(
            [str(cc), "-c", "-I", str(CPP_DIR), str(src), "-o", str(obj)],
            check=True,
        )
        nm_out = subprocess.check_output([str(nm), str(obj)], text=True)
        symbols: dict[str, int] = {}
        for line in nm_out.splitlines():
            parts = line.split()
            if len(parts) >= 3 and symbol_predicate(parts[2]):
                symbols[parts[2]] = int(parts[0], 16)
        subprocess.run(
            [str(objcopy), "--dump-section", f"{section}={raw}", str(obj), str(copy_out)],
            check=True,
        )
        return bytearray(raw.read_bytes()), symbols
