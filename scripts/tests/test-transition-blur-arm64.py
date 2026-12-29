# SPDX-License-Identifier: Apache-2.0
"""Run with uv run --with unicorn python scripts/tests/test-transition-blur-arm64.py.
Requires the Android NDK llvm tools on PATH and a built transition_blur.S.o.
"""
from pathlib import Path
import struct
import sys

import unicorn as uc
from unicorn import arm64_const as arm

sys.path.insert(0, str(Path(__file__).resolve().parent))
from _common.ndk import load_asm_section

base = 0x10000
HEAP_HIGH = 0x74
HEAP_BASE = HEAP_HIGH << 32
X28_HEAP = (0xA5 << 32) | HEAP_HIGH
NULL_OBJ = HEAP_BASE + 0x10000
THREAD_OBJ = HEAP_BASE + 0x20000
FPCR_SENTINEL = 0x00400000
FPSR_SENTINEL = 0x00000002
Q_SENTINELS = {i: ((0xB000 + i) << 64) | (0x3000 + i) for i in range(1, 32)}

code, symbols = load_asm_section(
    "transition_blur.S", ".rodata.transition_blur", lambda name: name.startswith("kh_")
)

vm = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
vm.mem_map(base, 0x10000)
# Patch production displaced load at kh_blur_start: `ldur d0, [x29, #-0x10]` (transition_blur_hooks.cpp:41).
struct.pack_into("<I", code, symbols["kh_blur_start"], 0xFC5F03A0)
struct.pack_into("<Q", code, symbols["kh_blur_flag"], 0x12000)
struct.pack_into("<Q", code, symbols["kh_folder_flag"], 0x12008)
struct.pack_into("<Q", code, symbols["kh_folder_state"], 0x13000)
# Replace the clock reads with deterministic ticks and frequency.
for offset in range(0, len(code), 4):
    word, = struct.unpack_from("<I", code, offset)
    if word in (0xd53be04e, 0xd53be00e):
        ticks = 1000 if word == 0xd53be04e else 3200
        struct.pack_into("<I", code, offset, 0xd280000e + ticks * 32)
vm.mem_write(base, bytes(code))
blur_back = base + symbols["kh_blur_back"]
skip = base + symbols["kh_folder_skip"]
resume = base + symbols["kh_folder_back"]


def stop(machine, pc, size, data):
    if pc in (blur_back, skip, resume):
        machine.emu_stop()


vm.hook_add(uc.UC_HOOK_CODE, stop)


def check_blur(progress, enabled):
    vm.mem_write(0x12000, struct.pack("<I", enabled))
    fp = 0x16000
    vm.mem_write(fp - 0x10, struct.pack("<d", progress))
    registers = {
        arm.UC_ARM64_REG_X0: 0x1111, arm.UC_ARM64_REG_X1: 0x14000,
        arm.UC_ARM64_REG_X15: 0x17000, arm.UC_ARM64_REG_X16: 998,
        arm.UC_ARM64_REG_X17: 88, arm.UC_ARM64_REG_X22: NULL_OBJ,
        arm.UC_ARM64_REG_X26: THREAD_OBJ, arm.UC_ARM64_REG_X28: X28_HEAP,
        arm.UC_ARM64_REG_X29: fp, arm.UC_ARM64_REG_NZCV: 0xA0000000,
        arm.UC_ARM64_REG_FPCR: FPCR_SENTINEL,
    }
    for reg, value in registers.items():
        vm.reg_write(reg, value)
    vm.reg_write(arm.UC_ARM64_REG_FPSR, FPSR_SENTINEL)
    vm.reg_write(arm.UC_ARM64_REG_D0, struct.unpack("<Q", struct.pack("<d", 99.0))[0])
    for i, qv in Q_SENTINELS.items():
        vm.reg_write(getattr(arm, f"UC_ARM64_REG_Q{i}"), qv)
    vm.emu_start(base + symbols["kh_blur_start"], base + len(code), count=64)
    assert vm.reg_read(arm.UC_ARM64_REG_PC) == blur_back, (progress, enabled)
    assert all(vm.reg_read(reg) == value for reg, value in registers.items())
    if not enabled:
        assert vm.reg_read(arm.UC_ARM64_REG_FPSR) == FPSR_SENTINEL
    for i, qv in Q_SENTINELS.items():
        assert vm.reg_read(getattr(arm, f"UC_ARM64_REG_Q{i}")) == qv, i
    result, = struct.unpack("<d", struct.pack("<Q", vm.reg_read(arm.UC_ARM64_REG_D0)))
    assert result == (int(progress * 8) / 8 if enabled else progress), (progress, enabled, result)


for enabled in (0, 1):
    for progress in (0.0, 0.125, 0.31, 0.375, 0.88, 1.0):
        check_blur(progress, enabled)


def check(progress, expected, enabled=1, style=1, param=2):
    vm.mem_write(0x12008, struct.pack("<I", enabled))
    vm.mem_write(0x14023, struct.pack("<I", param))
    registers = {arm.UC_ARM64_REG_X1: 0x14000, arm.UC_ARM64_REG_X2: style,
                 arm.UC_ARM64_REG_X15: 0x17000, arm.UC_ARM64_REG_NZCV: 0xa0000000,
                 arm.UC_ARM64_REG_X16: 998, arm.UC_ARM64_REG_X17: 88,
                 arm.UC_ARM64_REG_X13: 23, arm.UC_ARM64_REG_X14: 24,
                 arm.UC_ARM64_REG_X22: NULL_OBJ, arm.UC_ARM64_REG_X26: THREAD_OBJ,
                 arm.UC_ARM64_REG_X28: X28_HEAP, arm.UC_ARM64_REG_FPCR: FPCR_SENTINEL}
    for reg, value in registers.items():
        vm.reg_write(reg, value)
    vm.reg_write(arm.UC_ARM64_REG_FPSR, FPSR_SENTINEL)
    for i, qv in Q_SENTINELS.items():
        vm.reg_write(getattr(arm, f"UC_ARM64_REG_Q{i}"), qv)
    vm.reg_write(arm.UC_ARM64_REG_D0, struct.unpack("<Q", struct.pack("<d", progress))[0])
    vm.emu_start(base + symbols["kh_folder_start"], base + len(code), count=100)
    assert vm.reg_read(arm.UC_ARM64_REG_PC) == expected, progress
    assert all(vm.reg_read(reg) == value for reg, value in registers.items())
    if not enabled:
        assert vm.reg_read(arm.UC_ARM64_REG_FPSR) == FPSR_SENTINEL
    for i, qv in Q_SENTINELS.items():
        assert vm.reg_read(getattr(arm, f"UC_ARM64_REG_Q{i}")) == qv, i
    result, = struct.unpack("<d", struct.pack("<Q", vm.reg_read(arm.UC_ARM64_REG_D0)))
    assert result == (int(progress * 8) / 8 if enabled else progress)


for value, target in [(0, resume), (.31, resume), (.35, skip), (.4, resume), (.39, skip),
                      (.31, resume), (1, resume), (1, resume), (.875, resume), (.88, skip)]:
    check(value, target)
check(.88, resume, style=2)
check(.88, resume, style=2, param=3)
check(.88, resume, param=0)
check(.88, resume, param=NULL_OBJ & 0xFFFFFFFF)
check(.88, resume)
check(.88, resume, enabled=0)
check(.88, resume)
vm.mem_write(0x13020, bytes(8))
check(.88, resume)
print("Transition & folder blur ARM64 branch checks passed")
