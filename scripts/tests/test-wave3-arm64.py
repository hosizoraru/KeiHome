#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Unicorn ARM64 verification for Wave 3 bridges (maml_hd_scale.S & search_capsule.S)."""
import math
import struct
import subprocess
import tempfile
from pathlib import Path
from unicorn import Uc, UC_ARCH_ARM64, UC_MODE_ARM, UC_HOOK_INTR
from unicorn.arm64_const import (
    UC_ARM64_REG_D0, UC_ARM64_REG_D1,
    UC_ARM64_REG_X0, UC_ARM64_REG_X1, UC_ARM64_REG_X2, UC_ARM64_REG_X8,
    UC_ARM64_REG_X15, UC_ARM64_REG_X19, UC_ARM64_REG_X22, UC_ARM64_REG_X29,
    UC_ARM64_REG_X30, UC_ARM64_REG_PC,
)

ROOT = Path(__file__).resolve().parents[2]
NDK_BIN = Path(
    sorted(Path.home().glob("Library/Android/sdk/ndk/*/toolchains/llvm/prebuilt/*/bin"))[-1]
)
CC = str(sorted(NDK_BIN.glob("aarch64-linux-android*-clang"))[-1])
LLVM_NM = str(NDK_BIN / "llvm-nm")
LLVM_OBJCOPY = str(NDK_BIN / "llvm-objcopy")

CODE_BASE = 0x10000
DATA_BASE = 0x20000
STACK_BASE = 0x30000
RET_SENTINEL = 0x18000


def load_section(asm_src: str, section: str, prefix: str):
    with tempfile.TemporaryDirectory() as tmp:
        obj = Path(tmp) / "obj.o"
        raw = Path(tmp) / "raw.bin"
        subprocess.run([CC, "-c", asm_src, "-o", str(obj)], check=True)
        syms = {
            line.split()[2]: int(line.split()[0], 16)
            for line in subprocess.check_output([LLVM_NM, str(obj)], text=True).splitlines()
            if f" {prefix}" in line
        }
        subprocess.run(
            [LLVM_OBJCOPY, "--dump-section", f"{section}={raw}", str(obj), str(Path(tmp) / "copy")],
            check=True,
        )
        return bytearray(raw.read_bytes()), syms


def f64_to_u64(v: float) -> int:
    return struct.unpack("<Q", struct.pack("<d", v))[0]


def u64_to_f64(v: int) -> float:
    return struct.unpack("<d", struct.pack("<Q", v))[0]


def test_maml_hd_scale():
    blob, syms = load_section(
        str(ROOT / "app/src/main/cpp/maml_hd_scale.S"), ".rodata.maml_hd_scale", "kh_mhd_"
    )
    assert len(blob) <= 4096
    mode_addr = DATA_BASE
    struct.pack_into("<Q", blob, syms["kh_mhd_mode_ptr"], mode_addr)

    mu = Uc(UC_ARCH_ARM64, UC_MODE_ARM)
    mu.mem_map(CODE_BASE, 0x30000)
    mu.mem_write(CODE_BASE, bytes(blob))

    cases = [
        (0, 160.0, 160.0),
        (1, 160.0, 240.0),
        (2, 160.0, 320.0),
        (3, 160.0, 0.0),
    ]
    quiet_end = CODE_BASE + syms["kh_mhd_quiet_resume"]
    for mode, inp, exp in cases:
        mu.mem_write(mode_addr, struct.pack("<I", mode))
        mu.reg_write(UC_ARM64_REG_D0, f64_to_u64(inp))
        mu.reg_write(UC_ARM64_REG_X19, 0x123456789ABCDEF0)
        mu.reg_write(UC_ARM64_REG_X30, RET_SENTINEL)
        mu.emu_start(CODE_BASE + syms["kh_mhd_root"], RET_SENTINEL, count=64)
        assert mu.reg_read(UC_ARM64_REG_PC) == RET_SENTINEL
        got = u64_to_f64(mu.reg_read(UC_ARM64_REG_D0))
        assert math.isclose(got, exp, abs_tol=1e-9), f"root mode={mode}: got {got}, expected {exp}"
        assert mu.reg_read(UC_ARM64_REG_X19) == 0x123456789ABCDEF0

        mu.reg_write(UC_ARM64_REG_D0, f64_to_u64(999.0))
        mu.reg_write(UC_ARM64_REG_D1, f64_to_u64(inp))
        mu.reg_write(UC_ARM64_REG_X19, 0xFEDCBA9876543210)
        mu.emu_start(CODE_BASE + syms["kh_mhd_quiet"], quiet_end, count=64)
        assert mu.reg_read(UC_ARM64_REG_PC) == quiet_end
        got_q = u64_to_f64(mu.reg_read(UC_ARM64_REG_D0))
        assert math.isclose(got_q, exp, abs_tol=1e-9), f"quiet mode={mode}: got {got_q}, expected {exp}"
        assert mu.reg_read(UC_ARM64_REG_X19) == 0xFEDCBA9876543210

    print(f"MamlHdScale ARM64 Unicorn passed ({len(blob)} bytes)")


def test_search_capsule():
    blob, syms = load_section(
        str(ROOT / "app/src/main/cpp/search_capsule.S"), ".rodata.search_capsule", "kh_sc_"
    )
    assert len(blob) <= 4096
    enabled_addr = DATA_BASE
    efd_addr = DATA_BASE + 8
    struct.pack_into("<Q", blob, syms["kh_sc_enabled_ptr"], enabled_addr)
    struct.pack_into("<Q", blob, syms["kh_sc_efd_ptr"], efd_addr)

    mu = Uc(UC_ARCH_ARM64, UC_MODE_ARM)
    mu.mem_map(CODE_BASE, 0x30000)
    mu.mem_write(CODE_BASE, bytes(blob))

    syscalls = []

    def on_intr(uc, intno, _):
        nr = uc.reg_read(UC_ARM64_REG_X8)
        fd = uc.reg_read(UC_ARM64_REG_X0)
        buf = uc.reg_read(UC_ARM64_REG_X1)
        cnt = uc.reg_read(UC_ARM64_REG_X2)
        val = struct.unpack("<Q", uc.mem_read(buf, 8))[0]
        syscalls.append((nr, fd, cnt, val))
        uc.reg_write(UC_ARM64_REG_X0, 8)

    mu.hook_add(UC_HOOK_INTR, on_intr)
    orig_end = CODE_BASE + syms["kh_sc_orig_resume"]
    dart_sp = STACK_BASE + 0x8000

    # Case 1: disabled -> executes stp x29, x30, [x15, #-0x10]! and reaches kh_sc_orig_resume
    mu.mem_write(enabled_addr, struct.pack("<I", 0))
    mu.mem_write(efd_addr, struct.pack("<i", 42))
    mu.reg_write(UC_ARM64_REG_X15, dart_sp)
    mu.reg_write(UC_ARM64_REG_X29, 0x1111222233334444)
    mu.reg_write(UC_ARM64_REG_X30, RET_SENTINEL)
    mu.reg_write(UC_ARM64_REG_X22, 0x5555666677778888)
    mu.emu_start(CODE_BASE + syms["kh_sc_entry"], orig_end, count=64)
    assert mu.reg_read(UC_ARM64_REG_PC) == orig_end
    assert syscalls == []
    assert mu.reg_read(UC_ARM64_REG_X15) == dart_sp - 0x10
    saved_fp, saved_lr = struct.unpack("<QQ", mu.mem_read(dart_sp - 0x10, 16))
    assert saved_fp == 0x1111222233334444 and saved_lr == RET_SENTINEL

    # Case 2: enabled, but eventfd == -1 -> safe fallback to orig_end
    mu.mem_write(enabled_addr, struct.pack("<I", 1))
    mu.mem_write(efd_addr, struct.pack("<i", -1))
    mu.reg_write(UC_ARM64_REG_X15, dart_sp)
    mu.reg_write(UC_ARM64_REG_X29, 0xAAAABBBBCCCCDDDD)
    mu.reg_write(UC_ARM64_REG_X30, RET_SENTINEL)
    mu.emu_start(CODE_BASE + syms["kh_sc_entry"], orig_end, count=64)
    assert mu.reg_read(UC_ARM64_REG_PC) == orig_end
    assert syscalls == []
    assert mu.reg_read(UC_ARM64_REG_X15) == dart_sp - 0x10

    # Case 3: enabled + valid eventfd=42 -> write(42, &1, 8) via svc #0, returns Dart null (x22)
    mu.mem_write(enabled_addr, struct.pack("<I", 1))
    mu.mem_write(efd_addr, struct.pack("<i", 42))
    mu.reg_write(UC_ARM64_REG_X15, dart_sp)
    mu.reg_write(UC_ARM64_REG_X1, 0x1010101010101010)
    mu.reg_write(UC_ARM64_REG_X2, 0x2020202020202020)
    mu.reg_write(UC_ARM64_REG_X8, 0x8080808080808080)
    mu.reg_write(UC_ARM64_REG_X22, 0x5555666677778888)
    mu.reg_write(UC_ARM64_REG_X30, RET_SENTINEL)
    mu.emu_start(CODE_BASE + syms["kh_sc_entry"], RET_SENTINEL, count=64)
    assert mu.reg_read(UC_ARM64_REG_PC) == RET_SENTINEL
    assert syscalls == [(64, 42, 8, 1)], f"unexpected syscalls: {syscalls}"
    assert mu.reg_read(UC_ARM64_REG_X0) == 0x5555666677778888
    assert mu.reg_read(UC_ARM64_REG_X1) == 0x1010101010101010
    assert mu.reg_read(UC_ARM64_REG_X2) == 0x2020202020202020
    assert mu.reg_read(UC_ARM64_REG_X8) == 0x8080808080808080
    assert mu.reg_read(UC_ARM64_REG_X15) == dart_sp

    print(f"SearchCapsule ARM64 Unicorn passed ({len(blob)} bytes)")


if __name__ == "__main__":
    test_maml_hd_scale()
    test_search_capsule()
