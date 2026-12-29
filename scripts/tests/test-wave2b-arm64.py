#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Unicorn ARM64 verification for small_folder_scale.S and drawer_background.S."""
from pathlib import Path
import math
import struct
import sys
import unicorn as uc
from unicorn import arm64_const as arm

sys.path.insert(0, str(Path(__file__).resolve().parent))
from _common.ndk import load_asm_section


def d2u(v: float) -> int:
    return struct.unpack("<Q", struct.pack("<d", v))[0]


def u2d(v: int) -> float:
    return struct.unpack("<d", struct.pack("<Q", v))[0]


def load_section(asm_src: str, section: str, prefix: str):
    return load_asm_section(Path(asm_src).name, section, lambda name: name.startswith(prefix))


# 1. SmallFolderScale bridge verification
code, syms = load_section("app/src/main/cpp/small_folder_scale.S", ".rodata.small_folder_scale", "kh_sfs_")
assert len(code) <= 4096
BASE, DATA, OBJ = 0x10000, 0x12000, 0x20001  # tagged Dart object
PCT_ADDR = DATA + 0x00
struct.pack_into("<Q", code, syms["kh_sfs_pct_ptr"], PCT_ADDR)

vm = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
vm.mem_map(BASE, 0x20000)
vm.mem_write(BASE, bytes(code))

FPCR_SENTINEL = 0x00400000
FPSR_SENTINEL = 0x00000002
Q_SENTINELS = {i: ((0xE000 + i) << 64) | (0x1000 + i) for i in range(32)}

for pct in (0, 84, 85, 95, 100, 105, 115, 116):
    vm.mem_write(PCT_ADDR, struct.pack("<I", pct))
    # Box W/H = 78.0, Preview W/H = 57.85
    for off, val in ((0x0f, 78.0), (0x17, 78.0), (0x1f, 57.85), (0x27, 57.85)):
        vm.mem_write(OBJ + off, struct.pack("<d", val))
    vm.reg_write(arm.UC_ARM64_REG_X1, OBJ)
    vm.reg_write(arm.UC_ARM64_REG_X30, 0x33330)
    vm.reg_write(arm.UC_ARM64_REG_FPCR, FPCR_SENTINEL)
    vm.reg_write(arm.UC_ARM64_REG_FPSR, FPSR_SENTINEL)
    for qi, qv in Q_SENTINELS.items():
        vm.reg_write(getattr(arm, f"UC_ARM64_REG_Q{qi}"), qv)
    vm.emu_start(BASE + syms["kh_sfs_entry"], BASE + syms["kh_sfs_orig"], count=64)
    assert vm.reg_read(arm.UC_ARM64_REG_PC) == BASE + syms["kh_sfs_orig"]
    assert vm.reg_read(arm.UC_ARM64_REG_X1) == OBJ
    assert vm.reg_read(arm.UC_ARM64_REG_X30) == 0x33330
    assert vm.reg_read(arm.UC_ARM64_REG_FPCR) == FPCR_SENTINEL
    active = 85 <= pct <= 115 and pct != 100
    if not active:
        assert vm.reg_read(arm.UC_ARM64_REG_FPSR) == FPSR_SENTINEL
    for qi in range(2 if active else 0, 32):
        assert vm.reg_read(getattr(arm, f"UC_ARM64_REG_Q{qi}")) == Q_SENTINELS[qi], (pct, qi)
    scale = (pct * 0.01) if active else 1.0
    for off, orig in ((0x0f, 78.0), (0x17, 78.0), (0x1f, 57.85), (0x27, 57.85)):
        got = struct.unpack("<d", vm.mem_read(OBJ + off, 8))[0]
        assert math.isclose(got, orig * scale, rel_tol=1e-9), (pct, hex(off), got, orig * scale)

print(f"SmallFolderScale ARM64 Unicorn passed ({len(code)} bytes)")

# 2. DrawerBackground bridge verification
code2, syms2 = load_section("app/src/main/cpp/drawer_background.S", ".rodata.drawer_bg", "kh_dbg_")
assert len(code2) <= 4096
OPTS_ADDR = DATA + 0x20
struct.pack_into("<Q", code2, syms2["kh_dbg_opts_ptr"], OPTS_ADDR)
vm2 = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
vm2.mem_map(BASE, 0x20000)
vm2.mem_write(BASE, bytes(code2))
NULL_OBJ = 0x30000
TRUE_OBJ, FALSE_OBJ = NULL_OBJ + 0x20, NULL_OBJ + 0x30


def run_dbg(entry, end_lbl, opts, regs=None, nzcv=0x00000000, check_fpsr=True, clobber_q=()):
    vm2.mem_write(OPTS_ADDR, struct.pack("<I", opts))
    vm2.reg_write(arm.UC_ARM64_REG_NZCV, nzcv)
    vm2.reg_write(arm.UC_ARM64_REG_FPCR, FPCR_SENTINEL)
    vm2.reg_write(arm.UC_ARM64_REG_FPSR, FPSR_SENTINEL)
    for qi, qv in Q_SENTINELS.items():
        vm2.reg_write(getattr(arm, f"UC_ARM64_REG_Q{qi}"), qv)
    if regs:
        for r, v in regs.items():
            vm2.reg_write(r, v)
    vm2.emu_start(BASE + syms2["kh_dbg_" + entry], BASE + syms2["kh_dbg_" + end_lbl], count=64)
    assert vm2.reg_read(arm.UC_ARM64_REG_PC) == BASE + syms2["kh_dbg_" + end_lbl], (entry, end_lbl, opts)
    assert vm2.reg_read(arm.UC_ARM64_REG_NZCV) == nzcv, (entry, end_lbl, opts)
    assert vm2.reg_read(arm.UC_ARM64_REG_FPCR) == FPCR_SENTINEL, (entry, end_lbl, opts)
    if check_fpsr:
        assert vm2.reg_read(arm.UC_ARM64_REG_FPSR) == FPSR_SENTINEL, (entry, end_lbl, opts)
    for qi in range(32):
        if qi not in clobber_q:
            assert vm2.reg_read(getattr(arm, f"UC_ARM64_REG_Q{qi}")) == Q_SENTINELS[qi], (entry, qi)


# High-level check (tbz w0, #4, proceed): bit0=0 preserves stock, bit0=1 forces proceed even on FALSE_OBJ.
run_dbg("hl", "hl_proceed", 0, {arm.UC_ARM64_REG_X0: TRUE_OBJ}, nzcv=0xA0000000)
run_dbg("hl", "hl_fall", 0, {arm.UC_ARM64_REG_X0: FALSE_OBJ}, nzcv=0xA0000000)
run_dbg("hl", "hl_proceed", 1, {arm.UC_ARM64_REG_X0: FALSE_OBJ}, nzcv=0xA0000000)

# Color-mode check (b.eq proceed): NZCV Z flag = bit 30 (0x40000000).
run_dbg("cm", "cm_proceed", 0, nzcv=0x40000000)  # Z=1 (Auto) -> proceed
run_dbg("cm", "cm_fall", 0, nzcv=0x00000000)     # Z=0 (Light/Dark) -> fall (NoBlur)
run_dbg("cm", "cm_proceed", 1, nzcv=0x00000000)  # Z=0 + unlock bit -> proceed!

# Blur radius multiplier (fmul d2, d0, d1): d0=dpr=3.0, stock d1=60.0.
for radius, expected_d1 in ((0, 60.0), (24, 24.0), (40, 40.0), (80, 80.0), (100, 100.0)):
    opts = (radius << 1) | 1
    run_dbg("rad", "rad_resume", opts, {
        arm.UC_ARM64_REG_D0: d2u(3.0),
        arm.UC_ARM64_REG_D1: d2u(60.0),
    }, nzcv=0x60000000, check_fpsr=False, clobber_q=(0, 1, 2))
    got_d2 = u2d(vm2.reg_read(arm.UC_ARM64_REG_D2))
    assert math.isclose(got_d2, 3.0 * expected_d1, abs_tol=1e-9), (radius, got_d2)

print(f"DrawerBackground ARM64 Unicorn passed ({len(code2)} bytes)")
