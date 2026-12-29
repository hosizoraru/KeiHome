#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Exercise the two AOT update calls using the built ARM64 object and Unicorn."""

import struct
import sys
from pathlib import Path

import unicorn as uc
from unicorn import arm64_const as arm

sys.path.insert(0, str(Path(__file__).resolve().parent))
from _common.ndk import load_asm_section

_raw_code, offsets = load_asm_section(
    "maml_icon_update.S",
    ".rodata.maml_icon_update",
    lambda name: name.startswith("kh_update_") or name.startswith("kh_cover_"),
)
code = bytes(_raw_code)

base = 0x10000
HEAP_HIGH = 0x74
heap = HEAP_HIGH << 32
X28_HEAP = (0xA5 << 32) | HEAP_HIGH
FPCR_SENTINEL = 0x00400000
FPSR_SENTINEL = 0x00000002
null, state, widget, proxy, weak = (heap + n for n in (0x20001, 0x21001, 0x22001, 0x23001, 0x24001))


def pointer(vm, owner, offset, value):
    vm.mem_write(owner + offset, struct.pack("<I", value & 0xFFFFFFFF))


def exercise(clock=False, old=False, shifted_flag=False, extended=False, expected_hit=False, **changes):
    vm = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
    vm.mem_map(base, 0x2000)
    vm.mem_map(heap + 0x20000, 0x6000)
    vm.mem_write(base, code)
    timer = 0x3B if old else 0x3F
    flag_off = 0x2F if shifted_flag else 0x33
    vm.mem_write(base + offsets["kh_update_clock"], struct.pack("<I", 0xB8400030 | timer << 12))
    vm.mem_write(base + offsets["kh_update_clock_flag"], struct.pack("<I", 0xB8400211 | flag_off << 12))
    pointer(vm, state, 11, changes.get("widget", widget))
    pointer(vm, state, 31, changes.get("proxy", proxy))
    pointer(vm, proxy, 19, changes.get("weak", weak))
    pointer(vm, weak, 7, changes.get("target", state))
    pointer(vm, proxy, 15, changes.get("flag", null + 48))
    if extended:
        pointer(vm, widget, 27, weak)
        pointer(vm, widget, 35, state)
        pointer(vm, proxy, 23, changes.get("first", weak))
        pointer(vm, proxy, 27, changes.get("second", state))
    # Poison the other isClock layout so using a fixed flag offset always fails.
    pointer(vm, widget, 0x33 if shifted_flag else 0x2F, null + 32)
    pointer(vm, widget, flag_off, changes.get("is_clock", null + 48))
    # Poison the other layout so using a fixed timer offset always fails.
    pointer(vm, state, 0x3F if old else 0x3B, weak)
    pointer(vm, state, timer, changes.get("timer", null))
    before = vm.mem_read(heap + 0x20000, 0x6000)
    registers = {1: state, 15: 0x1870, 22: null, 28: X28_HEAP, 29: 0x1790, 30: base + 0x800}
    for i, value in registers.items():
        vm.reg_write(getattr(arm, f"UC_ARM64_REG_X{i}"), value)
    vm.reg_write(arm.UC_ARM64_REG_FPCR, FPCR_SENTINEL)
    vm.reg_write(arm.UC_ARM64_REG_FPSR, FPSR_SENTINEL)
    entry = offsets["kh_update_clock" if clock else "kh_update_proxy"]
    if extended:
        entry = offsets["kh_update_fields"]
    fallback = offsets["kh_update_refresh" if clock else "kh_update_sync"]
    end = registers[30] if expected_hit else base + fallback
    vm.emu_start(base + entry, end, count=40)
    assert vm.reg_read(arm.UC_ARM64_REG_PC) == end
    if expected_hit:
        assert vm.reg_read(arm.UC_ARM64_REG_X0) == null
    for i, value in registers.items():
        assert vm.reg_read(getattr(arm, f"UC_ARM64_REG_X{i}")) == value
    assert vm.reg_read(arm.UC_ARM64_REG_FPCR) == FPCR_SENTINEL
    assert vm.reg_read(arm.UC_ARM64_REG_FPSR) == FPSR_SENTINEL
    assert vm.mem_read(heap + 0x20000, 0x6000) == before


exercise(expected_hit=True)
for key in ("widget", "proxy", "weak", "target", "flag"):
    exercise(**{key: null})
exercise(extended=True, expected_hit=True)
for key in ("widget", "proxy", "weak", "target", "flag", "first", "second"):
    exercise(extended=True, **{key: null})
exercise(extended=True, first=state)
exercise(extended=True, second=weak)
exercise(target=widget)
exercise(flag=null + 32)
for legacy in (False, True):
    for shifted in (False, True):
        exercise(clock=True, old=legacy, shifted_flag=shifted, expected_hit=True)
        exercise(clock=True, old=legacy, shifted_flag=shifted, timer=proxy)
        exercise(clock=True, old=legacy, shifted_flag=shifted, is_clock=null + 32)
        exercise(clock=True, old=legacy, shifted_flag=shifted, is_clock=null)
        exercise(clock=True, old=legacy, shifted_flag=shifted, widget=null)
print("MAML update guards passed")


def cover(visibility):
    # Execute exactly the replacement load used by the Home 1029 pool.
    pool, fp, lookup, wrapper = 0x40000, 0x30000, 0x13000, 0x14000
    vm = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
    vm.mem_map(base, 0x40000)
    vm.mem_write(base, code)
    vm.reg_write(arm.UC_ARM64_REG_X22, null)
    vm.reg_write(arm.UC_ARM64_REG_X27, pool)
    vm.reg_write(arm.UC_ARM64_REG_X28, X28_HEAP)
    vm.reg_write(arm.UC_ARM64_REG_X29, fp)
    vm.reg_write(arm.UC_ARM64_REG_X3, proxy)
    vm.reg_write(arm.UC_ARM64_REG_X2, state)
    vm.reg_write(arm.UC_ARM64_REG_FPCR, FPCR_SENTINEL)
    vm.reg_write(arm.UC_ARM64_REG_FPSR, FPSR_SENTINEL)
    vm.mem_write(fp - 24, struct.pack("<QQQ", weak, visibility, state))
    vm.mem_write(pool + 0x63F0, struct.pack("<Q", widget))
    vm.mem_write(base + offsets["kh_cover_child"], struct.pack("<I", 0xF971FB60))
    for label, address in (("kh_cover_read", lookup), ("kh_cover_wrapper", wrapper)):
        pc = base + offsets[label]
        vm.mem_write(pc, struct.pack("<I", 0x14000000 | (address - pc) // 4))
    hidden = visibility == null + 48
    end = wrapper if hidden else lookup
    vm.emu_start(base + offsets["kh_cover_start"], end, count=20)
    assert vm.reg_read(arm.UC_ARM64_REG_PC) == end
    assert vm.reg_read(arm.UC_ARM64_REG_X2) == (state if hidden else proxy)
    assert vm.reg_read(arm.UC_ARM64_REG_X28) == X28_HEAP
    assert vm.reg_read(arm.UC_ARM64_REG_FPCR) == FPCR_SENTINEL
    assert vm.reg_read(arm.UC_ARM64_REG_FPSR) == FPSR_SENTINEL
    assert vm.mem_read(fp - 24, 24) == struct.pack("<QQQ", weak, visibility, widget if hidden else state)


for value in (null + 48, null + 32, null, widget):
    cover(value)
print("Live and hidden MAML covers passed")
