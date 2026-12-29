#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Unicorn ARM64 verification for pad_recents_bridge.S stubs + release APK parity."""

from pathlib import Path
import argparse
import hashlib
import struct
import sys
import zipfile
import unicorn as uc
from unicorn import arm64_const as arm

sys.path.insert(0, str(Path(__file__).resolve().parent))
from _common.ndk import load_asm_section

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--apk", type=Path, help="verify exact .rodata.pad_recents bytes in APK")
parser.add_argument("library", nargs="?", type=Path, help="optional stripped/unstripped .so path")
args = parser.parse_args()

_code, symbols = load_asm_section(
    "pad_recents_bridge.S", ".rodata.pad_recents", lambda name: name.startswith("kh_pr_")
)
template = bytes(_code)

assert len(template) <= 4096, f"pad_recents_bridge exceeds 4 KiB page: {len(template)}"
print(f"pad_recents_bridge size: {len(template)} bytes (<= 4096)")

if args.library is not None:
    so_bytes = args.library.read_bytes()
    assert template in so_bytes, f"template bytes missing from {args.library}"
    print(f"Library parity OK: {args.library.name} contains exact .rodata.pad_recents "
          f"(sha256={hashlib.sha256(template).hexdigest()[:16]})")
elif args.apk is not None:
    with zipfile.ZipFile(args.apk) as zf:
        so_bytes = zf.read("lib/arm64-v8a/libkeihome_hyos_lsp.so")
    assert template in so_bytes, f"template bytes missing from {args.apk.name}"
    print(f"APK parity OK: {args.apk.name} contains exact .rodata.pad_recents "
          f"(sha256={hashlib.sha256(template).hexdigest()[:16]})")

BASE = 0x10000
DATA = 0x12000
ENABLED_ADDR = DATA + 0x00
REV_ADDR = DATA + 0x08
APPLIED_ADDR = DATA + 0x10
STACK_TOP = 0x22000
CALLER_FP = 0x22400
RET_PC = 0x18000
LAYOUT_CFG_RET = 0x19000
HOME_RET = 0x19400
REFRESH_LT_PC = 0x1A000
FALL_PC = 0x1B000
TAKE_PC = 0x1B100
STORE_NEXT_PC = 0x1B200
MEM_COORDS_NEXT_PC = 0x1B300
MEM_SIDE_NEXT_PC = 0x1B400
PAD_OVL_VIS_NEXT_PC = 0x1B500
FOLD_CLEAR_SHRINK_PC = 0x1B600
FOLD_CLEAR_RENDER_PC = 0x1B700
FOLD_CLEAR_COORDS_NEXT_PC = 0x1B800
DOCK_HIDE_FALL_PC = 0x1B900
DOCK_HIDE_TAKE_PC = 0x1BA00
HEAP_HIGH = 0x74
HEAP_BASE = HEAP_HIGH << 32
X28_HEAP = (0xA5 << 32) | HEAP_HIGH
OBJ_MEM = HEAP_BASE + 0x14000
NULL_OBJ = HEAP_BASE + 0x30000
TRUE_OBJ = NULL_OBJ + 0x20   # bit 4 == 0
FALSE_OBJ = NULL_OBJ + 0x30  # bit 4 == 1
SENTINEL_OBJ = HEAP_BASE + 0x30040
RC_THIS = HEAP_BASE + 0x40001  # tagged HeapObject (raw = 0x74_0004_0000)
CTX_OBJ = HEAP_BASE + 0x41001  # tagged closure context
RH_OBJ = HEAP_BASE + 0x42001   # tagged RotationHelper._instance
RX_OBJ = HEAP_BASE + 0x43001   # tagged RxInt currentScreenRotation
THREAD_MEM = 0x50000
STATICS_MEM = 0x51000
POOL_MEM = 0x60000
RC_ROT_OFF = 0x103
RH_SLOT = 0x100
SENTINEL_OFF = 0x40
FPCR_SENTINEL = 0x00400000
FPSR_SENTINEL = 0x00000002
Q_CALLEE_SAVED = {i: ((0xD000 + i) << 64) | (0x2000 + i) for i in range(8, 16)}


def enc_b(from_pc: int, to_pc: int) -> int:
    delta = (to_pc - from_pc) // 4
    assert -(1 << 25) <= delta < (1 << 25)
    return 0x14000000 | (delta & 0x03FFFFFF)


def retarget_tbz_plus8(word: int) -> int:
    return (word & 0xFFF8001F) | (2 << 5)


code = bytearray(template)
struct.pack_into("<Q", code, symbols["kh_pr_enabled_ptr"], ENABLED_ADDR)
struct.pack_into("<Q", code, symbols["kh_pr_rev_ptr"], REV_ADDR)
struct.pack_into("<Q", code, symbols["kh_pr_applied_ptr"], APPLIED_ADDR)
struct.pack_into("<Q", code, symbols["kh_pr_layout_cfg_ret"], LAYOUT_CFG_RET)

# Link screen_aware: original `tbnz w1, #4, +0x18` (0x372000c1).
MOV_X17_ROT = 0xD2800011 | ((RC_ROT_OFF & 0xFFFF) << 5)
RC_SLOT = 0x40
RC_STATIC_LDR = 0xF9400000 | ((RC_SLOT // 8) << 10) | (16 << 5) | 16      # ldr x16, [x16, #RC_SLOT]
RH_STATIC_LDR = 0xF9400000 | ((RH_SLOT // 8) << 10) | (16 << 5) | 16      # ldr x16, [x16, #RH_SLOT]
RH_SENTINEL_LDR = 0xF9400000 | ((SENTINEL_OFF // 8) << 10) | (27 << 5) | 17  # ldr x17, [x27, #SENTINEL_OFF]
struct.pack_into("<I", code, symbols["kh_pr_screen_aware_orig"], retarget_tbz_plus8(0x372000C1))
struct.pack_into("<I", code, symbols["kh_pr_mem_coords_rot_mov"], MOV_X17_ROT)
struct.pack_into("<I", code, symbols["kh_pr_pad_ovl_rot_mov"], MOV_X17_ROT)
struct.pack_into("<I", code, symbols["kh_pr_fold_clear_rot_mov"], MOV_X17_ROT)
struct.pack_into("<I", code, symbols["kh_pr_rc_static_ldr"], RC_STATIC_LDR)
struct.pack_into("<I", code, symbols["kh_pr_rc_rot_mov"], MOV_X17_ROT)
struct.pack_into("<I", code, symbols["kh_pr_rh_static_ldr"], RH_STATIC_LDR)
struct.pack_into("<I", code, symbols["kh_pr_rh_sentinel_ldr"], RH_SENTINEL_LDR)
struct.pack_into("<I", code, symbols["kh_pr_screen_aware_pad"], enc_b(BASE + symbols["kh_pr_screen_aware_pad"], FALL_PC))
struct.pack_into("<I", code, symbols["kh_pr_screen_aware_phone"], enc_b(BASE + symbols["kh_pr_screen_aware_phone"], TAKE_PC))
struct.pack_into("<I", code, symbols["kh_pr_tail_refresh_layout"], enc_b(BASE + symbols["kh_pr_tail_refresh_layout"], REFRESH_LT_PC))
struct.pack_into("<I", code, symbols["kh_pr_mem_coords_resume"], enc_b(BASE + symbols["kh_pr_mem_coords_resume"], MEM_COORDS_NEXT_PC))
struct.pack_into("<I", code, symbols["kh_pr_mem_side_resume"], enc_b(BASE + symbols["kh_pr_mem_side_resume"], MEM_SIDE_NEXT_PC))
struct.pack_into("<I", code, symbols["kh_pr_pad_ovl_vis_resume"], enc_b(BASE + symbols["kh_pr_pad_ovl_vis_resume"], PAD_OVL_VIS_NEXT_PC))
struct.pack_into("<I", code, symbols["kh_pr_fold_clear_gate_shrink"], enc_b(BASE + symbols["kh_pr_fold_clear_gate_shrink"], FOLD_CLEAR_SHRINK_PC))
struct.pack_into("<I", code, symbols["kh_pr_fold_clear_gate_render"], enc_b(BASE + symbols["kh_pr_fold_clear_gate_render"], FOLD_CLEAR_RENDER_PC))
struct.pack_into("<I", code, symbols["kh_pr_fold_clear_coords_resume"], enc_b(BASE + symbols["kh_pr_fold_clear_coords_resume"], FOLD_CLEAR_COORDS_NEXT_PC))
struct.pack_into("<I", code, symbols["kh_pr_recents_dock_hide_fall"], enc_b(BASE + symbols["kh_pr_recents_dock_hide_fall"], DOCK_HIDE_FALL_PC))
struct.pack_into("<I", code, symbols["kh_pr_recents_dock_hide_take"], enc_b(BASE + symbols["kh_pr_recents_dock_hide_take"], DOCK_HIDE_TAKE_PC))

# Slot 0: force_fall (`tbnz w1, #4, +0x18` -> 0x372000c1)
s0 = symbols["kh_pr_branch_table"] + 0 * 24
struct.pack_into("<I", code, s0 + 0x08, 0x35000050)  # cbnz w16, +8
struct.pack_into("<I", code, s0 + 0x0C, retarget_tbz_plus8(0x372000C1))
struct.pack_into("<I", code, s0 + 0x10, enc_b(BASE + s0 + 0x10, FALL_PC))
struct.pack_into("<I", code, s0 + 0x14, enc_b(BASE + s0 + 0x14, TAKE_PC))

# Slot 70: force_take (`tbz w1, #4, +0x74` -> 0x362003a1, DesktopState.handleEvent GestureHolding)
s51 = symbols["kh_pr_branch_table"] + 70 * 24
struct.pack_into("<I", code, s51 + 0x08, 0x35000070)  # cbnz w16, +12
struct.pack_into("<I", code, s51 + 0x0C, retarget_tbz_plus8(0x362003A1))
struct.pack_into("<I", code, s51 + 0x10, enc_b(BASE + s51 + 0x10, FALL_PC))
struct.pack_into("<I", code, s51 + 0x14, enc_b(BASE + s51 + 0x14, TAKE_PC))

# Slot 71 (last slot of 72): force_take_when_off (`tbnz w0, #4, +0x188` -> 0x372005c0, RecentsState.onEnter)
s53 = symbols["kh_pr_branch_table"] + 71 * 24
struct.pack_into("<I", code, s53 + 0x08, 0x34000070)  # cbz w16, +12
struct.pack_into("<I", code, s53 + 0x0C, retarget_tbz_plus8(0x372005C0))
struct.pack_into("<I", code, s53 + 0x10, enc_b(BASE + s53 + 0x10, FALL_PC))
struct.pack_into("<I", code, s53 + 0x14, enc_b(BASE + s53 + 0x14, TAKE_PC))

# Store slot 0: `stur w3, [x2, #0x1b]` (0xb801b043)
st0 = symbols["kh_pr_store_table"] + 0 * 24
struct.pack_into("<I", code, st0 + 0x0C, 0x910082C0 | 3)  # add x3, x22, #0x20
struct.pack_into("<I", code, st0 + 0x10, 0xB801B043)      # stur w3, [x2, #0x1b]
struct.pack_into("<I", code, st0 + 0x14, enc_b(BASE + st0 + 0x14, STORE_NEXT_PC))

# Store slot 1: `stur x1, [x29, #-0x30]` (0xf81d03a1)
st1 = symbols["kh_pr_store_table"] + 1 * 24
struct.pack_into("<I", code, st1 + 0x0C, 0x910082C0 | 1)  # add x1, x22, #0x20
struct.pack_into("<I", code, st1 + 0x10, 0xF81D03A1)      # stur x1, [x29, #-0x30]
struct.pack_into("<I", code, st1 + 0x14, enc_b(BASE + st1 + 0x14, STORE_NEXT_PC))

vm = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
vm.mem_map(BASE, 0x20000)
vm.mem_map(THREAD_MEM, 0x20000)
# Map Dart heap exclusively >4 GiB so missing `x28, lsl #32` faults.
vm.mem_map(HEAP_BASE + 0x10000, 0x40000)
vm.mem_write(BASE, bytes(code))
vm.mem_write(THREAD_MEM + 0x78, struct.pack("<Q", STATICS_MEM))
vm.mem_write(POOL_MEM + SENTINEL_OFF, struct.pack("<Q", SENTINEL_OBJ))
vm.mem_write(CTX_OBJ + 0x13, struct.pack("<I", RC_THIS & 0xFFFFFFFF))
vm.mem_write(STATICS_MEM + RC_SLOT, struct.pack("<Q", RC_THIS))
vm.mem_write(STATICS_MEM + RH_SLOT, struct.pack("<Q", RH_OBJ))
vm.mem_write(RH_OBJ + 0x0F, struct.pack("<I", RX_OBJ & 0xFFFFFFFF))


def set_rotation(rot_int: int):
    # Dart Smi encoding: rot_int << 1 (0=0°, 2=90°, 4=180°, 6=270°)
    smi = rot_int << 1
    vm.mem_write(RC_THIS + RC_ROT_OFF, struct.pack("<I", smi))
    vm.mem_write(RX_OBJ + 0x13, struct.pack("<I", smi))


set_rotation(0)


def set_state(enabled: int, rev: int = 0, applied: int = 0):
    vm.mem_write(ENABLED_ADDR, struct.pack("<I", enabled))
    vm.mem_write(REV_ADDR, struct.pack("<I", rev))
    vm.mem_write(APPLIED_ADDR, struct.pack("<I", applied))


def run(start_off: int, stop_pc: int, regs=None, check_nzcv=True, check_fpsr=True, saved_lr=RET_PC):
    vm.mem_write(STACK_TOP, struct.pack("<QQ", CALLER_FP, saved_lr))
    vm.mem_write(STACK_TOP - 8, struct.pack("<Q", RC_THIS))
    vm.mem_write(STACK_TOP - 0x20, struct.pack("<Q", RC_THIS))
    base_regs = {
        0: FALSE_OBJ, 1: FALSE_OBJ, 2: OBJ_MEM, 3: FALSE_OBJ, 4: 0x5555,
        15: STACK_TOP - 0x40, 16: 0xAAAA, 17: 0xBBBB,
        22: NULL_OBJ, 26: THREAD_MEM, 27: POOL_MEM, 28: X28_HEAP,
        29: STACK_TOP, 30: saved_lr,
    }
    if regs:
        base_regs.update(regs)
    for k, v in base_regs.items():
        vm.reg_write(getattr(arm, f"UC_ARM64_REG_X{k}"), v)
    flags = 0xA0000000
    vm.reg_write(arm.UC_ARM64_REG_NZCV, flags)
    vm.reg_write(arm.UC_ARM64_REG_FPCR, FPCR_SENTINEL)
    vm.reg_write(arm.UC_ARM64_REG_FPSR, FPSR_SENTINEL)
    for qi, qv in Q_CALLEE_SAVED.items():
        vm.reg_write(getattr(arm, f"UC_ARM64_REG_Q{qi}"), qv)
    vm.emu_start(BASE + start_off, stop_pc, count=64)
    pc = vm.reg_read(arm.UC_ARM64_REG_PC)
    assert pc == stop_pc, (hex(start_off), hex(pc), hex(stop_pc))
    if check_nzcv:
        assert vm.reg_read(arm.UC_ARM64_REG_NZCV) == flags, hex(start_off)
    assert vm.reg_read(arm.UC_ARM64_REG_FPCR) == FPCR_SENTINEL, hex(start_off)
    if check_fpsr:
        assert vm.reg_read(arm.UC_ARM64_REG_FPSR) == FPSR_SENTINEL, hex(start_off)
    for qi, qv in Q_CALLEE_SAVED.items():
        assert vm.reg_read(getattr(arm, f"UC_ARM64_REG_Q{qi}")) == qv, (hex(start_off), qi)
    for k in (22, 26, 27, 28):
        assert vm.reg_read(getattr(arm, f"UC_ARM64_REG_X{k}")) == base_regs[k]
    return {k: vm.reg_read(getattr(arm, f"UC_ARM64_REG_X{k}")) for k in (0, 1, 2, 3, 15, 29, 30)}


# 1. Branch slots: force_fall (slot 0), force_take (slot 70), force_take_when_off (slot 71)
set_state(0)
run(s0, FALL_PC, {1: TRUE_OBJ})
run(s0, TAKE_PC, {1: FALSE_OBJ})
run(s51, TAKE_PC, {1: TRUE_OBJ})
run(s51, FALL_PC, {1: FALSE_OBJ})
run(s53, TAKE_PC, {0: TRUE_OBJ})   # disabled -> force belowScreen() even when gesture nav is on!
run(s53, TAKE_PC, {0: FALSE_OBJ})

set_state(1)
run(s0, FALL_PC, {1: TRUE_OBJ})
run(s0, FALL_PC, {1: FALSE_OBJ})   # forced fallthrough -> Pad!
run(s51, TAKE_PC, {1: TRUE_OBJ})
run(s51, TAKE_PC, {1: FALSE_OBJ})  # forced take -> skip GestureHolding alpha=0.0 fade!
run(s53, FALL_PC, {0: TRUE_OBJ})   # enabled + gesture nav -> show Pad Dock in Recents!
run(s53, TAKE_PC, {0: FALSE_OBJ})  # enabled + 3-button nav -> keep native hide!

# 2. Store slots (compressed 32-bit + 64-bit frame slot)
set_state(0)
vm.mem_write(OBJ_MEM, b"\x00" * 64)
run(st0, STORE_NEXT_PC, {2: OBJ_MEM, 3: FALSE_OBJ})
assert struct.unpack_from("<I", vm.mem_read(OBJ_MEM + 0x1B, 4))[0] == (FALSE_OBJ & 0xFFFFFFFF)
run(st1, STORE_NEXT_PC, {1: FALSE_OBJ})
assert struct.unpack_from("<Q", vm.mem_read(STACK_TOP - 0x30, 8))[0] == FALSE_OBJ

set_state(1)
run(st0, STORE_NEXT_PC, {2: OBJ_MEM, 3: FALSE_OBJ})
assert struct.unpack_from("<I", vm.mem_read(OBJ_MEM + 0x1B, 4))[0] == (TRUE_OBJ & 0xFFFFFFFF)
run(st1, STORE_NEXT_PC, {1: FALSE_OBJ})
assert struct.unpack_from("<Q", vm.mem_read(STACK_TOP - 0x30, 8))[0] == TRUE_OBJ

# 3. Caller-guarded DeviceConfig.getScreenAwareDeviceType
set_state(0)
run(symbols["kh_pr_screen_aware"], TAKE_PC, {1: FALSE_OBJ}, saved_lr=LAYOUT_CFG_RET)
run(symbols["kh_pr_screen_aware"], TAKE_PC, {1: FALSE_OBJ}, saved_lr=HOME_RET)

set_state(1)
# LayoutConfig caller gets Pad (FALL_PC), Home caller still gets Phone (TAKE_PC)!
run(symbols["kh_pr_screen_aware"], FALL_PC, {1: FALSE_OBJ}, check_nzcv=False, saved_lr=LAYOUT_CFG_RET)
run(symbols["kh_pr_screen_aware"], TAKE_PC, {1: FALSE_OBJ}, check_nzcv=False, saved_lr=HOME_RET)

# 4. Live-switch tail-calls: sync_start (frameless ret) & sync_epilogue (framed epilogue)
set_state(1, rev=5, applied=5)
out = run(symbols["kh_pr_sync_start"], RET_PC, {0: NULL_OBJ, 1: RC_THIS, 15: STACK_TOP}, check_nzcv=False)
assert out[0] == NULL_OBJ and out[15] == STACK_TOP and out[29] == STACK_TOP
out = run(symbols["kh_pr_sync_epilogue"], RET_PC, {0: NULL_OBJ, 1: 0x9999}, check_nzcv=False)
assert out[0] == NULL_OBJ and out[15] == STACK_TOP + 0x10 and out[29] == CALLER_FP

set_state(1, rev=6, applied=5)
out = run(symbols["kh_pr_sync_start"], REFRESH_LT_PC, {0: NULL_OBJ, 1: RC_THIS, 15: STACK_TOP}, check_nzcv=False)
assert out[1] == RC_THIS and out[15] == STACK_TOP and out[29] == STACK_TOP and out[30] == RET_PC
assert struct.unpack("<I", vm.mem_read(APPLIED_ADDR, 4))[0] == 6

set_state(0, rev=7, applied=6)
out = run(symbols["kh_pr_sync_epilogue"], REFRESH_LT_PC, {0: NULL_OBJ, 1: 0x9999}, check_nzcv=False)
assert out[1] == RC_THIS and out[15] == STACK_TOP + 0x10 and out[29] == CALLER_FP and out[30] == RET_PC
assert struct.unpack("<I", vm.mem_read(APPLIED_ADDR, 4))[0] == 7

# 5. MemoryInfo top-start placement (kh_pr_mem_coords & kh_pr_mem_side)
POS_OBJ = OBJ_MEM + 1   # Dart tagged HeapObject (odd address -> raw = OBJ_MEM)
BOXED_MARGIN = 0x44441
SENTINEL = 0xDEADBEEF

# Disabled (enabled=0): preserve stock Phone top (46.67) and margin (16.0) in .end (#0x17), leaving .start (#0xb) untouched
set_state(0)
vm.mem_write(OBJ_MEM, b"\x00" * 64)
vm.mem_write(OBJ_MEM + 0x0C, struct.pack("<I", SENTINEL))  # [POS_OBJ, #0x0b] (.start)
vm.mem_write(STACK_TOP - 0x48, struct.pack("<d", 16.0))
vm.reg_write(arm.UC_ARM64_REG_D0, struct.unpack("<Q", struct.pack("<d", 46.67))[0])
run(symbols["kh_pr_mem_coords"], MEM_COORDS_NEXT_PC, {0: POS_OBJ}, check_nzcv=True)
assert struct.unpack("<d", vm.mem_read(OBJ_MEM + 0x10, 8))[0] == 46.67
assert struct.unpack("<d", struct.pack("<Q", vm.reg_read(arm.UC_ARM64_REG_D0)))[0] == 16.0

run(symbols["kh_pr_mem_side"], MEM_SIDE_NEXT_PC, {0: POS_OBJ, 1: BOXED_MARGIN}, check_nzcv=True)
assert struct.unpack("<I", vm.mem_read(OBJ_MEM + 0x18, 4))[0] == BOXED_MARGIN   # [POS_OBJ, #0x17] (.end)
assert struct.unpack("<I", vm.mem_read(OBJ_MEM + 0x0C, 4))[0] == SENTINEL       # [POS_OBJ, #0x0b] (.start) untouched

# Enabled (enabled=1): portrait -> top = 34.5 dp; landscape (rot=1/3) -> top = 14.5 dp;
# start margin = orig + 8.0 (24.0 portrait / 54.0 landscape), stored into .start (#0xb) leaving .end (#0x17) untouched
set_state(1)
set_rotation(0)
vm.mem_write(OBJ_MEM, b"\x00" * 64)
vm.mem_write(OBJ_MEM + 0x18, struct.pack("<I", SENTINEL))
vm.mem_write(STACK_TOP - 0x48, struct.pack("<d", 16.0))
vm.reg_write(arm.UC_ARM64_REG_D0, struct.unpack("<Q", struct.pack("<d", 46.67))[0])
run(symbols["kh_pr_mem_coords"], MEM_COORDS_NEXT_PC, {0: POS_OBJ}, check_nzcv=False, check_fpsr=False)
assert struct.unpack("<d", vm.mem_read(OBJ_MEM + 0x10, 8))[0] == 34.5
assert struct.unpack("<d", struct.pack("<Q", vm.reg_read(arm.UC_ARM64_REG_D0)))[0] == 24.0

# Landscape 90° (rot=1) and 270° (rot=3): top = 12.7 dp, cutout margin preserved (46.0 -> 54.0)
for land_rot in (1, 3):
    set_rotation(land_rot)
    vm.mem_write(STACK_TOP - 0x48, struct.pack("<d", 46.0))
    vm.reg_write(arm.UC_ARM64_REG_D0, struct.unpack("<Q", struct.pack("<d", 0.0))[0])
    run(symbols["kh_pr_mem_coords"], MEM_COORDS_NEXT_PC, {0: POS_OBJ}, check_nzcv=False, check_fpsr=False)
    assert struct.unpack("<d", vm.mem_read(OBJ_MEM + 0x10, 8))[0] == 12.7
    assert struct.unpack("<d", struct.pack("<Q", vm.reg_read(arm.UC_ARM64_REG_D0)))[0] == 54.0

run(symbols["kh_pr_mem_side"], MEM_SIDE_NEXT_PC, {0: POS_OBJ, 1: BOXED_MARGIN}, check_nzcv=True)
assert struct.unpack("<I", vm.mem_read(OBJ_MEM + 0x0C, 4))[0] == BOXED_MARGIN   # [POS_OBJ, #0x0b] (.start)
assert struct.unpack("<I", vm.mem_read(OBJ_MEM + 0x18, 4))[0] == SENTINEL       # [POS_OBJ, #0x17] (.end) untouched

# 6. Landscape unrotated root RecentsPadButtonsOverlay visibility gate (kh_pr_pad_ovl_vis)
set_state(0)
set_rotation(1)
run(symbols["kh_pr_pad_ovl_vis"], PAD_OVL_VIS_NEXT_PC, {0: TRUE_OBJ}, check_nzcv=True)
assert struct.unpack("<Q", vm.mem_read(STACK_TOP - 0x18, 8))[0] == TRUE_OBJ

set_state(1)
for rot, expect in ((0, TRUE_OBJ), (2, TRUE_OBJ), (1, FALSE_OBJ), (3, FALSE_OBJ)):
    set_rotation(rot)
    run(symbols["kh_pr_pad_ovl_vis"], PAD_OVL_VIS_NEXT_PC, {0: TRUE_OBJ}, check_nzcv=False)
    assert struct.unpack("<Q", vm.mem_read(STACK_TOP - 0x18, 8))[0] == expect

# 7. Landscape rotated _buildFoldDockClearContainer gate (kh_pr_fold_clear_gate) & coords (kh_pr_fold_clear_coords)
def run_fold_gate(stop_pc: int, w0_val: int, check_nzcv: bool = False):
    vm.mem_write(STACK_TOP, struct.pack("<QQ", CALLER_FP, RET_PC))
    vm.mem_write(STACK_TOP - 8, struct.pack("<Q", CTX_OBJ))
    base_regs = {
        0: w0_val, 1: FALSE_OBJ, 2: OBJ_MEM, 3: FALSE_OBJ, 4: 0x5555,
        15: STACK_TOP - 0x40, 16: 0xAAAA, 17: 0xBBBB,
        22: NULL_OBJ, 26: THREAD_MEM, 27: POOL_MEM, 28: X28_HEAP,
        29: STACK_TOP, 30: RET_PC,
    }
    for k, v in base_regs.items():
        vm.reg_write(getattr(arm, f"UC_ARM64_REG_X{k}"), v)
    flags = 0xA0000000
    vm.reg_write(arm.UC_ARM64_REG_NZCV, flags)
    vm.reg_write(arm.UC_ARM64_REG_FPCR, FPCR_SENTINEL)
    vm.reg_write(arm.UC_ARM64_REG_FPSR, FPSR_SENTINEL)
    vm.emu_start(BASE + symbols["kh_pr_fold_clear_gate"], stop_pc, count=64)
    assert vm.reg_read(arm.UC_ARM64_REG_PC) == stop_pc
    if check_nzcv:
        assert vm.reg_read(arm.UC_ARM64_REG_NZCV) == flags
    assert vm.reg_read(arm.UC_ARM64_REG_FPCR) == FPCR_SENTINEL
    assert vm.reg_read(arm.UC_ARM64_REG_FPSR) == FPSR_SENTINEL
    assert vm.reg_read(arm.UC_ARM64_REG_X28) == X28_HEAP

set_state(0)
set_rotation(0)
run_fold_gate(FOLD_CLEAR_RENDER_PC, FALSE_OBJ, check_nzcv=True)  # bit 4 == 1 -> tbnz taken (render)
run_fold_gate(FOLD_CLEAR_SHRINK_PC, TRUE_OBJ, check_nzcv=True)   # bit 4 == 0 -> fallthrough (shrink)

set_state(1)
for rot in (0, 2):
    set_rotation(rot)
    run_fold_gate(FOLD_CLEAR_SHRINK_PC, FALSE_OBJ)  # portrait -> always shrink
for rot in (1, 3):
    set_rotation(rot)
    run_fold_gate(FOLD_CLEAR_RENDER_PC, FALSE_OBJ)  # landscape + !hidden -> render rotated Clear All pill
    run_fold_gate(FOLD_CLEAR_SHRINK_PC, TRUE_OBJ)   # landscape + hidden -> shrink

# kh_pr_fold_clear_coords: disabled preserves (0.0 / 40.0); enabled sets top=20.0, end=+8.0 (48.0)
set_state(0)
vm.mem_write(OBJ_MEM, b"\x00" * 64)
vm.mem_write(STACK_TOP - 0x70, struct.pack("<d", 40.0))
vm.reg_write(arm.UC_ARM64_REG_D0, struct.unpack("<Q", struct.pack("<d", 0.0))[0])
run(symbols["kh_pr_fold_clear_coords"], FOLD_CLEAR_COORDS_NEXT_PC, {0: POS_OBJ}, check_nzcv=True)
assert struct.unpack("<d", vm.mem_read(OBJ_MEM + 0x10, 8))[0] == 0.0
assert struct.unpack("<d", struct.pack("<Q", vm.reg_read(arm.UC_ARM64_REG_D0)))[0] == 40.0

set_state(1)
vm.mem_write(STACK_TOP - 0x70, struct.pack("<d", 40.0))
vm.reg_write(arm.UC_ARM64_REG_D0, struct.unpack("<Q", struct.pack("<d", 0.0))[0])
run(symbols["kh_pr_fold_clear_coords"], FOLD_CLEAR_COORDS_NEXT_PC, {0: POS_OBJ}, check_nzcv=True, check_fpsr=False)
assert struct.unpack("<d", vm.mem_read(OBJ_MEM + 0x10, 8))[0] == 20.0
assert struct.unpack("<d", struct.pack("<Q", vm.reg_read(arm.UC_ARM64_REG_D0)))[0] == 48.0

# 8. RecentsState.onEnter#hide with landscape Pad Dock hiding (kh_pr_recents_dock_hide)
set_state(0)
set_rotation(0)
run(symbols["kh_pr_recents_dock_hide"], DOCK_HIDE_TAKE_PC, {0: TRUE_OBJ}, check_nzcv=True)  # OFF -> always belowScreen

set_state(1)
for rot, w0, expect in (
    (0, TRUE_OBJ, DOCK_HIDE_FALL_PC),   # portrait + gesture nav -> show Pad Dock in Recents
    (0, FALSE_OBJ, DOCK_HIDE_TAKE_PC),  # portrait + 3-button nav -> hide Pad Dock
    (2, TRUE_OBJ, DOCK_HIDE_FALL_PC),   # 180° + gesture nav -> show Pad Dock
    (1, TRUE_OBJ, DOCK_HIDE_TAKE_PC),   # 90° landscape -> hide portrait Pad Dock!
    (3, TRUE_OBJ, DOCK_HIDE_TAKE_PC),   # 270° landscape -> hide portrait Pad Dock!
):
    set_rotation(rot)
    run(symbols["kh_pr_recents_dock_hide"], expect, {0: w0}, check_nzcv=False)

# KEYCODE_APP_SWITCH from landscape app into portrait Recents: rc.curRotation == 0 wins over RotationHelper == 1!
vm.mem_write(RC_THIS + RC_ROT_OFF, struct.pack("<I", 0))
vm.mem_write(RX_OBJ + 0x13, struct.pack("<I", 2))
run(symbols["kh_pr_recents_dock_hide"], DOCK_HIDE_FALL_PC, {0: TRUE_OBJ}, check_nzcv=False)

# Fallback to RotationHelper._instance when RecentsViewController static slot is null / sentinel (or 7722..0343)
vm.mem_write(STATICS_MEM + RC_SLOT, struct.pack("<Q", NULL_OBJ))
run(symbols["kh_pr_recents_dock_hide"], DOCK_HIDE_TAKE_PC, {0: TRUE_OBJ}, check_nzcv=False)  # RH=1 -> hide
vm.mem_write(RX_OBJ + 0x13, struct.pack("<I", 0))
run(symbols["kh_pr_recents_dock_hide"], DOCK_HIDE_FALL_PC, {0: TRUE_OBJ}, check_nzcv=False)  # RH=0 -> show

# Uninitialized sentinel / null RotationHelper._instance safely treated as portrait
vm.mem_write(STATICS_MEM + RH_SLOT, struct.pack("<Q", SENTINEL_OBJ))
run(symbols["kh_pr_recents_dock_hide"], DOCK_HIDE_FALL_PC, {0: TRUE_OBJ}, check_nzcv=False)
vm.mem_write(STATICS_MEM + RH_SLOT, struct.pack("<Q", NULL_OBJ))
run(symbols["kh_pr_recents_dock_hide"], DOCK_HIDE_FALL_PC, {0: TRUE_OBJ}, check_nzcv=False)
vm.mem_write(STATICS_MEM + RC_SLOT, struct.pack("<Q", RC_THIS))
vm.mem_write(STATICS_MEM + RH_SLOT, struct.pack("<Q", RH_OBJ))

print("All Pad Recents ARM64 Unicorn tests passed!")
