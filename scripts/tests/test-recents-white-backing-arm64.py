#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Unicorn ARM64 verification for recents_white_backing_bridge.S."""

from pathlib import Path
import struct
import sys

import unicorn as uc
from unicorn import arm64_const as arm

sys.path.insert(0, str(Path(__file__).resolve().parent))
from _common.ndk import load_asm_section

template, _ = load_asm_section(
    "recents_white_backing_bridge.S",
    ".rodata.recents_white_backing_bridge",
    lambda name: name.startswith("kh_recents_white_backing_"),
)
assert len(template) == 80, f"unexpected template size: {len(template)}"

BASE = 0x10000
STACK_MEM = 0x20000
POOL_MEM = 0x30000
HEAP_HIGH = 0x74
HEAP_BASE = HEAP_HIGH << 32
X28_HEAP = (0xA5 << 32) | HEAP_HIGH
NULL_OBJ = HEAP_BASE + 0x10000
TRUE_OBJ = NULL_OBJ + 0x20
FALSE_OBJ = NULL_OBJ + 0x30
TYPE_ARG_OBJ = HEAP_BASE + 0x12001
LAST_ARG_OBJ = HEAP_BASE + 0x14001
NEIGHBOR_SENTINEL = HEAP_BASE + 0x16001
RECENTS_RET = 0x7F00123400
OTHER_RET = 0x7F00567800
RESUME_PC = 0x7F009ABC00
INIT_ASYNC_PC = 0x18000
FPCR_SENTINEL = 0x00400000
FPSR_SENTINEL = 0x00000002  # DZC (non-IXC)

Q_SENTINELS = {i: ((0xA000 + i) << 64) | (0x5000 + i) for i in range(32)}


def enc_stur_fp(rt: int, slot: int) -> int:
    assert -256 <= slot < 0 and (slot & 7) == 0
    return 0xF80003A0 | ((slot & 0x1FF) << 12) | rt


def build_bridge(last_rt: int, last_slot: int, wb_slot: int, pool_off: int) -> bytes:
    words = list(struct.unpack("<20I", template))
    # Exact ABI offsets matching BuildRecentsWhiteBackingBridge (recents_white_backing_profile.cpp).
    words[1] = enc_stur_fp(last_rt, last_slot)
    words[7] = enc_stur_fp(16, wb_slot)
    hi = (pool_off >> 12) & 0xFFF
    lo = (pool_off & 0xFFF) >> 3
    words[8] = 0x91400360 | (hi << 10)   # add x0, x27, #hi, lsl #12
    words[9] = 0xF9400000 | (lo << 10)   # ldr x0, [x0, #lo]
    blob = bytearray(struct.pack("<20I", *words))
    struct.pack_into("<Q", blob, 0x38, RECENTS_RET)
    struct.pack_into("<Q", blob, 0x40, RESUME_PC)
    struct.pack_into("<Q", blob, 0x48, INIT_ASYNC_PC)
    return bytes(blob)


for last_slot, wb_slot, pool_off in ((-0x10, -0x28, 0x1040), (-0x18, -0x48, 0x2088)):
    bridge = build_bridge(3, last_slot, wb_slot, pool_off)
    for caller_lr, expect_false in ((RECENTS_RET, True), (OTHER_RET, False)):
        vm = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
        vm.mem_map(BASE, 0x30000)
        vm.mem_write(BASE, bridge)
        vm.mem_write(POOL_MEM + pool_off, struct.pack("<Q", TYPE_ARG_OBJ))

        fp = STACK_MEM + 0x2000
        vm.mem_write(fp, struct.pack("<QQ", fp + 0x100, caller_lr))
        vm.mem_write(fp + last_slot, struct.pack("<Q", NEIGHBOR_SENTINEL))
        vm.mem_write(fp + wb_slot, struct.pack("<Q", TRUE_OBJ))
        vm.mem_write(fp + wb_slot - 8, struct.pack("<Q", NEIGHBOR_SENTINEL))
        vm.mem_write(fp + wb_slot + 8, struct.pack("<Q", NEIGHBOR_SENTINEL))

        preserved = {
            1: 0x1111, 2: 0x2222, 3: LAST_ARG_OBJ, 4: 0x4444, 5: 0x5555,
            15: fp - 0x80, 19: 0x1919, 20: 0x2020, 22: NULL_OBJ,
            26: HEAP_BASE + 0x2000, 27: POOL_MEM, 28: X28_HEAP, 29: fp,
        }
        vm.reg_write(arm.UC_ARM64_REG_X0, 0xDEAD)
        vm.reg_write(arm.UC_ARM64_REG_X16, BASE)
        vm.reg_write(arm.UC_ARM64_REG_X17, 0xBEEF)
        vm.reg_write(arm.UC_ARM64_REG_X30, 0xCAFE)
        for r, v in preserved.items():
            vm.reg_write(getattr(arm, f"UC_ARM64_REG_X{r}"), v)
        vm.reg_write(arm.UC_ARM64_REG_FPCR, FPCR_SENTINEL)
        vm.reg_write(arm.UC_ARM64_REG_FPSR, FPSR_SENTINEL)
        for i, qv in Q_SENTINELS.items():
            vm.reg_write(getattr(arm, f"UC_ARM64_REG_Q{i}"), qv)

        vm.emu_start(BASE, INIT_ASYNC_PC, count=32)
        assert vm.reg_read(arm.UC_ARM64_REG_PC) == INIT_ASYNC_PC
        assert vm.reg_read(arm.UC_ARM64_REG_X0) == TYPE_ARG_OBJ
        assert vm.reg_read(arm.UC_ARM64_REG_X30) == RESUME_PC
        for r, v in preserved.items():
            assert vm.reg_read(getattr(arm, f"UC_ARM64_REG_X{r}")) == v, (r, caller_lr)
        assert vm.reg_read(arm.UC_ARM64_REG_FPCR) == FPCR_SENTINEL
        assert vm.reg_read(arm.UC_ARM64_REG_FPSR) == FPSR_SENTINEL
        for i, qv in Q_SENTINELS.items():
            assert vm.reg_read(getattr(arm, f"UC_ARM64_REG_Q{i}")) == qv, i

        assert struct.unpack("<Q", vm.mem_read(fp + last_slot, 8))[0] == LAST_ARG_OBJ
        want_wb = FALSE_OBJ if expect_false else TRUE_OBJ
        assert struct.unpack("<Q", vm.mem_read(fp + wb_slot, 8))[0] == want_wb
        assert struct.unpack("<Q", vm.mem_read(fp + wb_slot - 8, 8))[0] == NEIGHBOR_SENTINEL
        assert struct.unpack("<Q", vm.mem_read(fp + wb_slot + 8, 8))[0] == NEIGHBOR_SENTINEL

print(f"RecentsWhiteBacking ARM64 bridge Unicorn verification passed ({len(template)} bytes)")
