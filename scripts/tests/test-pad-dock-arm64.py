#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Unicorn ARM64 verification for all 14 pad_dock_bridge.S stubs."""

from pathlib import Path
import struct
import subprocess
import tempfile
import unicorn as uc
from unicorn import arm64_const as arm

NDK_BIN = Path("/Users/voyager/Library/Android/sdk/ndk/27.1.12297006/toolchains/llvm/prebuilt/darwin-x86_64/bin")
LLVM_NM = str(NDK_BIN / "llvm-nm") if (NDK_BIN / "llvm-nm").exists() else "llvm-nm"
LLVM_OBJCOPY = str(NDK_BIN / "llvm-objcopy") if (NDK_BIN / "llvm-objcopy").exists() else "llvm-objcopy"

obj = max(
    Path("app/.cxx").rglob("pad_dock_bridge.S.o"), key=lambda p: p.stat().st_mtime
)
symbols = {
    s.split()[2]: int(s.split()[0], 16)
    for s in subprocess.check_output([LLVM_NM, str(obj)], text=True).splitlines()
    if " kh_pad_" in s
}

with tempfile.TemporaryDirectory() as tmp:
    raw = Path(tmp) / "stub"
    subprocess.run(
        [
            LLVM_OBJCOPY,
            "--dump-section",
            f".rodata.pad_dock={raw}",
            str(obj),
            str(Path(tmp) / "copy"),
        ],
        check=True,
    )
    code = bytearray(raw.read_bytes())

BASE = 0x10000
DATA = 0x12000
BOOT_ADDR = DATA + 0x00
OPTS_ADDR = DATA + 0x08
STACK_TOP = 0x22000
RET_PC = 0x18000
NULL_OBJ = 0x30000
TRUE_OBJ = NULL_OBJ + 0x20   # bit 4 == 0 (0x30020 & 0x10 == 0!)
FALSE_OBJ = NULL_OBJ + 0x30  # bit 4 == 1 (0x30030 & 0x10 == 0x10!)

struct.pack_into("<Q", code, symbols["kh_pad_boot_ptr"], BOOT_ADDR)
struct.pack_into("<Q", code, symbols["kh_pad_opts_ptr"], OPTS_ADDR)

vm = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
vm.mem_map(BASE, 0x20000)
vm.mem_write(BASE, bytes(code))

# Saved caller frame at STACK_TOP: [x29_caller, x30_caller=RET_PC]
CALLER_FP = 0x22400
vm.mem_write(STACK_TOP, struct.pack("<QQ", CALLER_FP, RET_PC))


def set_state(boot_active: int, options: int):
    vm.mem_write(BOOT_ADDR, struct.pack("<I", boot_active))
    vm.mem_write(OPTS_ADDR, struct.pack("<I", options))


def run_to_label(entry: str, expected_label: str, regs=None, check_nzcv=True):
    base_regs = {
        0: 0x1111, 1: 0x2222, 2: 0x3333, 3: 0x4444, 4: 0x5555,
        15: STACK_TOP - 0x20, 16: 0xAAAA, 17: 0xBBBB,
        22: NULL_OBJ, 26: 0x50000, 27: 0x60000, 28: 0x70000,
        29: STACK_TOP, 30: RET_PC,
    }
    if regs:
        base_regs.update(regs)
    for k, v in base_regs.items():
        vm.reg_write(getattr(arm, f"UC_ARM64_REG_X{k}"), v)
    flags = 0xA0000000
    vm.reg_write(arm.UC_ARM64_REG_NZCV, flags)
    start = BASE + symbols["kh_pad_" + entry]
    end = BASE + symbols["kh_pad_" + expected_label]
    vm.emu_start(start, end, count=64)
    assert vm.reg_read(arm.UC_ARM64_REG_PC) == end, (entry, expected_label, hex(vm.reg_read(arm.UC_ARM64_REG_PC)), hex(end))
    if check_nzcv:
        assert vm.reg_read(arm.UC_ARM64_REG_NZCV) == flags, (entry, expected_label)
    # Preserved Dart ABI registers (x22/x26/x27/x28) never change.
    for k in (22, 26, 27, 28):
        assert vm.reg_read(getattr(arm, f"UC_ARM64_REG_X{k}")) == base_regs[k], (entry, k)
    return {k: vm.reg_read(getattr(arm, f"UC_ARM64_REG_X{k}")) for k in (0, 1, 2, 4, 15, 29, 30)}


def run_return(entry: str, regs=None):
    base_regs = {
        0: 0x1111, 1: 0x2222, 2: 0x3333, 4: 0x5555,
        15: STACK_TOP, 16: 0xAAAA, 17: 0xBBBB,
        22: NULL_OBJ, 26: 0x50000, 27: 0x60000, 28: 0x70000,
        29: STACK_TOP, 30: RET_PC,
    }
    if regs:
        base_regs.update(regs)
    for k, v in base_regs.items():
        vm.reg_write(getattr(arm, f"UC_ARM64_REG_X{k}"), v)
    flags = 0xA0000000
    vm.reg_write(arm.UC_ARM64_REG_NZCV, flags)
    start = BASE + symbols["kh_pad_" + entry]
    vm.emu_start(start, RET_PC, count=64)
    assert vm.reg_read(arm.UC_ARM64_REG_PC) == RET_PC, entry
    assert vm.reg_read(arm.UC_ARM64_REG_X15) == STACK_TOP + 0x10, entry
    assert vm.reg_read(arm.UC_ARM64_REG_X29) == CALLER_FP, entry
    assert vm.reg_read(arm.UC_ARM64_REG_NZCV) == flags, entry
    return vm.reg_read(arm.UC_ARM64_REG_X0)


# --- Inert mode (boot_active == 0): ALL 12 stubs preserve original behavior ---
set_state(0, 0x3F)

# 1. ctrl_to: tbz w1, #4, pad
run_to_label("ctrl_to", "ctrl_to_pad", {1: TRUE_OBJ})
run_to_label("ctrl_to", "ctrl_to_fall", {1: FALSE_OBJ})

# 2. compute_show: tbnz w4, #4, check
run_to_label("compute_show", "compute_show_true", {4: TRUE_OBJ})
run_to_label("compute_show", "compute_show_check", {4: FALSE_OBJ})

# 3. show_normal: tbz w2, #4, false
run_to_label("show_normal", "show_normal_false", {2: TRUE_OBJ})
run_to_label("show_normal", "show_normal_fall", {2: FALSE_OBJ})

# 4. dispatch: tbnz w1, #4, phone
run_to_label("dispatch", "dispatch_fold", {1: TRUE_OBJ})
run_to_label("dispatch", "dispatch_phone", {1: FALSE_OBJ})

# 5. hs_is_pad: mov x29, x15 then orig
out = run_to_label("hs_is_pad", "hs_is_pad_orig", {15: STACK_TOP, 29: 0x9999})
assert out[29] == STACK_TOP

# 6. dc_is_pad: sub x15, x15, #0x10 then resume
out = run_to_label("dc_is_pad", "dc_is_pad_resume", {15: STACK_TOP})
assert out[15] == STACK_TOP - 0x10

# 7. hotseat_mode: tbnz w1, #4, fold
run_to_label("hotseat_mode", "hotseat_mode_true", {1: TRUE_OBJ})
run_to_label("hotseat_mode", "hotseat_mode_fold", {1: FALSE_OBJ})

# 8. large_dock_item: tbnz w0, #4, fold
run_to_label("large_dock_item", "large_dock_item_true", {0: TRUE_OBJ})
run_to_label("large_dock_item", "large_dock_item_fold", {0: FALSE_OBJ})

# 9. item_spacing: tbnz w0, #4, 8
run_to_label("item_spacing", "item_spacing_16", {0: TRUE_OBJ})
run_to_label("item_spacing", "item_spacing_8", {0: FALSE_OBJ})

# 10. recommend_max: tbz w0, #4, pad
run_to_label("recommend_max", "recommend_max_pad", {0: TRUE_OBJ})
run_to_label("recommend_max", "recommend_max_zero", {0: FALSE_OBJ})

# 11. show_search: sub x15, x15, #0x10 then resume
out = run_to_label("show_search", "show_search_resume", {15: STACK_TOP})
assert out[15] == STACK_TOP - 0x10

# 12. show_xiaoai: sub x15, x15, #0x8 then resume
out = run_to_label("show_xiaoai", "show_xiaoai_resume", {15: STACK_TOP})
assert out[15] == STACK_TOP - 0x8

# 13-14. mount_closing & mount_normal: tbnz w1, #4, skip
run_to_label("mount_closing", "mount_closing_mount", {1: TRUE_OBJ})
run_to_label("mount_closing", "mount_closing_skip", {1: FALSE_OBJ})
run_to_label("mount_normal", "mount_normal_mount", {1: TRUE_OBJ})
run_to_label("mount_normal", "mount_normal_skip", {1: FALSE_OBJ})

# --- Active mode (boot_active == 1): all 10 core gates + all 64 option combinations ---
set_state(1, 0x0F)
run_to_label("ctrl_to", "ctrl_to_pad", {1: FALSE_OBJ})
run_to_label("compute_show", "compute_show_true", {4: FALSE_OBJ})
run_to_label("show_normal", "show_normal_false", {2: FALSE_OBJ})
run_to_label("dispatch", "dispatch_fold", {1: FALSE_OBJ})
assert run_return("hs_is_pad", {15: STACK_TOP, 29: 0x9999}) == TRUE_OBJ
assert run_return("dc_is_pad", {15: STACK_TOP}) == TRUE_OBJ
run_to_label("hotseat_mode", "hotseat_mode_true", {1: FALSE_OBJ})
run_to_label("large_dock_item", "large_dock_item_true", {0: FALSE_OBJ})
run_to_label("mount_closing", "mount_closing_mount", {1: FALSE_OBJ})
run_to_label("mount_normal", "mount_normal_mount", {1: FALSE_OBJ})

for opts in range(64):
    set_state(1, opts)
    recent = (opts >> 1) & 3
    compact = (opts >> 3) & 1
    search = (opts >> 4) & 1
    xiaoai = (opts >> 5) & 1

    run_to_label("item_spacing", "item_spacing_8" if compact else "item_spacing_16", {0: TRUE_OBJ})
    assert run_return("recommend_max", {0: FALSE_OBJ}) == recent, (opts, recent)
    assert run_return("show_search") == (TRUE_OBJ if search else FALSE_OBJ), (opts, search)
    assert run_return("show_xiaoai") == (TRUE_OBJ if xiaoai else FALSE_OBJ), (opts, xiaoai)

print("Pad Dock ARM64 bridge Unicorn verification passed (14 stubs x inert + all 64 option states)")
