#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Unicorn ARM64 verification for pad_dock_bridge.S with optional Release .so or APK parity."""

from pathlib import Path
import argparse
import hashlib
import math
import struct
import sys
import zipfile
import unicorn as uc
from unicorn import arm64_const as arm

sys.path.insert(0, str(Path(__file__).resolve().parent))
from _common.ndk import load_asm_section

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--apk", type=Path, help="verify exact .rodata.pad_dock bytes in APK")
parser.add_argument("library", nargs="?", type=Path, help="optional stripped/unstripped .so path")
args = parser.parse_args()

code, symbols = load_asm_section(
    "pad_dock_bridge.S", ".rodata.pad_dock", lambda name: name.startswith("kh_pad_")
)
template = bytes(code)

assert len(template) <= 4096, f"pad_dock_bridge exceeds 4 KiB page: {len(template)}"
if args.library is not None:
    library = args.library.read_bytes()
    offset = library.index(template)
    code = bytearray(library[offset:offset + len(template)])
    print(f"Release bridge matches ({len(code)} bytes)", flush=True)
elif args.apk is not None:
    with zipfile.ZipFile(args.apk) as zf:
        so_bytes = zf.read("lib/arm64-v8a/libkeihome_hyos_lsp.so")
    assert template in so_bytes, f"template bytes missing from {args.apk.name}"
    print(f"APK parity OK: {args.apk.name} contains exact .rodata.pad_dock "
          f"(sha256={hashlib.sha256(template).hexdigest()[:16]})")

BASE = 0x10000
DATA = 0x12000
BOOT_ADDR = DATA + 0x00
OPTS_ADDR = DATA + 0x08
FLOATING_BOOT_ADDR = DATA + 0x10
TABLET_ADDR = DATA + 0x18
STACK_TOP = 0x22000
RET_PC = 0x18000
HEAP_HIGH = 0x74
HEAP_BASE = HEAP_HIGH << 32
X28_HEAP = (0xA5 << 32) | HEAP_HIGH
NULL_OBJ = HEAP_BASE + 0x30000
TRUE_OBJ = NULL_OBJ + 0x20   # bit 4 == 0
FALSE_OBJ = NULL_OBJ + 0x30  # bit 4 == 1
FPCR_SENTINEL = 0x00400000
FPSR_SENTINEL = 0x00000002
Q_CALLEE_SAVED = {i: ((0xC000 + i) << 64) | (0x4000 + i) for i in range(8, 16)}

struct.pack_into("<Q", code, symbols["kh_pad_tablet_recent_ptr"], TABLET_ADDR)
struct.pack_into("<Q", code, symbols["kh_pad_boot_ptr"], BOOT_ADDR)
struct.pack_into("<Q", code, symbols["kh_pad_opts_ptr"], OPTS_ADDR)
struct.pack_into("<Q", code, symbols["kh_pad_floating_boot_ptr"], FLOATING_BOOT_ADDR)
ZONE_ADDR, DENSITY_RET = DATA + 0x20, 0x18400
HIDDEN_VIEW_ADDR = DATA + 0x28
BLOCKED_BIT = 1 << 20
struct.pack_into("<Q", code, symbols["kh_pad_zone_ptr"], ZONE_ADDR)
struct.pack_into("<Q", code, symbols["kh_pad_density_ret"], DENSITY_RET)
struct.pack_into("<Q", code, symbols["kh_pad_hidden_view_ptr"], HIDDEN_VIEW_ADDR)
assert len(code) <= 4096, f"pad_dock_bridge exceeds 4 KiB page: {len(code)}"

vm = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
vm.mem_map(BASE, 0x20000)
# Map Dart heap exclusively >4 GiB so missing `x28, lsl #32` faults.
vm.mem_map(HEAP_BASE + 0x30000, 0x50000)
vm.mem_write(BASE, bytes(code))
vm.mem_write(ZONE_ADDR, struct.pack("<I", 0))
vm.mem_write(HIDDEN_VIEW_ADDR, struct.pack("<Q", 0))

# Saved caller frame at STACK_TOP: [x29_caller, x30_caller=RET_PC]
CALLER_FP = 0x22400
vm.mem_write(STACK_TOP, struct.pack("<QQ", CALLER_FP, RET_PC))


def set_state(boot_active: int, options: int, floating_boot_active: int = 0):
    vm.mem_write(BOOT_ADDR, struct.pack("<I", boot_active))
    vm.mem_write(OPTS_ADDR, struct.pack("<I", options))
    vm.mem_write(FLOATING_BOOT_ADDR, struct.pack("<I", floating_boot_active))


def run_to_label(entry: str, expected_label: str, regs=None, check_nzcv=True, check_fpsr=False):
    base_regs = {
        0: 0x1111, 1: 0x2222, 2: 0x3333, 3: 0x4444, 4: 0x5555,
        15: STACK_TOP - 0x20, 16: 0xAAAA, 17: 0xBBBB,
        22: NULL_OBJ, 26: 0x50000, 27: 0x60000, 28: X28_HEAP,
        29: STACK_TOP, 30: RET_PC,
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
    start = BASE + symbols["kh_pad_" + entry]
    end = BASE + symbols["kh_pad_" + expected_label]
    vm.emu_start(start, end, count=128)
    assert vm.reg_read(arm.UC_ARM64_REG_PC) == end, (entry, expected_label, hex(vm.reg_read(arm.UC_ARM64_REG_PC)), hex(end))
    if check_nzcv:
        assert vm.reg_read(arm.UC_ARM64_REG_NZCV) == flags, (entry, expected_label)
    assert vm.reg_read(arm.UC_ARM64_REG_FPCR) == FPCR_SENTINEL, (entry, expected_label)
    if check_fpsr:
        assert vm.reg_read(arm.UC_ARM64_REG_FPSR) == FPSR_SENTINEL, (entry, expected_label)
    for qi, qv in Q_CALLEE_SAVED.items():
        assert vm.reg_read(getattr(arm, f"UC_ARM64_REG_Q{qi}")) == qv, (entry, expected_label, qi)
    # Preserved Dart ABI registers (x22/x26/x27/x28) never change.
    for k in (22, 26, 27, 28):
        assert vm.reg_read(getattr(arm, f"UC_ARM64_REG_X{k}")) == base_regs[k], (entry, k)
    return {k: vm.reg_read(getattr(arm, f"UC_ARM64_REG_X{k}")) for k in (0, 1, 2, 3, 4, 15, 16, 17, 26, 27, 28, 29, 30)}


def run_return(entry: str, regs=None):
    base_regs = {
        0: 0x1111, 1: 0x2222, 2: 0x3333, 4: 0x5555,
        15: STACK_TOP, 16: 0xAAAA, 17: 0xBBBB,
        22: NULL_OBJ, 26: 0x50000, 27: 0x60000, 28: X28_HEAP,
        29: STACK_TOP, 30: RET_PC,
    }
    if regs:
        base_regs.update(regs)
    for k, v in base_regs.items():
        vm.reg_write(getattr(arm, f"UC_ARM64_REG_X{k}"), v)
    flags = 0xA0000000
    vm.reg_write(arm.UC_ARM64_REG_NZCV, flags)
    vm.reg_write(arm.UC_ARM64_REG_FPCR, FPCR_SENTINEL)
    vm.reg_write(arm.UC_ARM64_REG_FPSR, FPSR_SENTINEL)
    start = BASE + symbols["kh_pad_" + entry]
    vm.emu_start(start, RET_PC, count=64)
    assert vm.reg_read(arm.UC_ARM64_REG_PC) == RET_PC, entry
    assert vm.reg_read(arm.UC_ARM64_REG_X15) == STACK_TOP + 0x10, entry
    assert vm.reg_read(arm.UC_ARM64_REG_X29) == CALLER_FP, entry
    assert vm.reg_read(arm.UC_ARM64_REG_NZCV) == flags, entry
    assert vm.reg_read(arm.UC_ARM64_REG_FPCR) == FPCR_SENTINEL, entry
    assert vm.reg_read(arm.UC_ARM64_REG_FPSR) == FPSR_SENTINEL, entry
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

# 15-22. Interaction, Hero animation, menu width, and cancel-uninstall inert paths.
set_state(0, 0xFF)
run_to_label("handle_down", "handle_down_fall", {0: TRUE_OBJ})
run_to_label("handle_down", "handle_down_skip", {0: FALSE_OBJ})
run_to_label("hit_test", "hit_test_fall", {0: TRUE_OBJ})
run_to_label("hit_test", "hit_test_skip", {0: FALSE_OBJ})
run_to_label("build_tag", "build_tag_fall", {0: TRUE_OBJ})
run_to_label("build_tag", "build_tag_skip", {0: FALSE_OBJ})
run_to_label("cell_width_fold", "cell_width_fold_pad", {0: TRUE_OBJ})
run_to_label("cell_width_fold", "cell_width_fold_fall", {0: FALSE_OBJ})
run_to_label("cell_width_pad", "cell_width_pad_fall", {1: TRUE_OBJ})
run_to_label("cell_width_pad", "cell_width_pad_skip", {1: FALSE_OBJ})
run_to_label("cancel_uninstall", "cancel_uninstall_pad", {0: TRUE_OBJ})
run_to_label("cancel_uninstall", "cancel_uninstall_phone", {0: FALSE_OBJ})
run_to_label("handle_pan_down", "handle_pan_down_fall", {1: TRUE_OBJ})
run_to_label("handle_pan_down", "handle_pan_down_skip", {1: FALSE_OBJ})
run_to_label("ovl_hs_type", "ovl_hs_type_pad", {1: TRUE_OBJ})
run_to_label("ovl_hs_type", "ovl_hs_type_normal", {1: FALSE_OBJ})
run_to_label("ovl_hs_skip", "ovl_hs_skip_take", {0: TRUE_OBJ})
run_to_label("ovl_hs_skip", "ovl_hs_skip_fall", {0: FALSE_OBJ})
run_to_label("pair_in_dock", "pair_in_dock_true", {1: TRUE_OBJ})
run_to_label("pair_in_dock", "pair_in_dock_fold", {1: FALSE_OBJ})

# start_app (test both x0 and x4 register encodings) and start_app_pre (-0x8 and -0x18).
vm.mem_write(STACK_TOP - 0x20, struct.pack("<Q", FALSE_OBJ))
vm.mem_write(STACK_TOP - 0x08, struct.pack("<Q", 0xCAFE0008))
vm.mem_write(STACK_TOP - 0x18, struct.pack("<Q", 0xCAFE0018))
for rt in (0, 4):
    vm.mem_write(BASE + symbols["kh_pad_start_app_true"], struct.pack("<I", 0x910082C0 | rt))
    vm.mem_write(BASE + symbols["kh_pad_start_app_orig"], struct.pack("<I", 0xF85E03A0 | rt))
    vm.ctl_flush_tb()
    set_state(0, 0xFF)
    out = run_to_label("start_app", "start_app_resume", {0: 0x1111, 4: 0x4444})
    assert out[rt] == FALSE_OBJ, (rt, hex(out[rt]))
    set_state(1, 0x0F)
    out = run_to_label("start_app", "start_app_resume", {0: 0x1111, 4: 0x4444})
    assert out[rt] == TRUE_OBJ, (rt, hex(out[rt]))

for word, expected_x2 in ((0xF85F83A2, 0xCAFE0008), (0xF85E83A2, 0xCAFE0018)):
    vm.mem_write(BASE + symbols["kh_pad_start_app_pre_orig"], struct.pack("<I", word))
    vm.ctl_flush_tb()
    set_state(0, 0xFF)
    out = run_to_label("start_app_pre", "start_app_pre_resume", {0: FALSE_OBJ, 2: 0x2222})
    assert out[0] == FALSE_OBJ and out[2] == expected_x2
    set_state(1, 0x0F)
    out = run_to_label("start_app_pre", "start_app_pre_resume", {0: FALSE_OBJ, 2: 0x2222})
    assert out[0] == TRUE_OBJ and out[2] == expected_x2

# --- Active mode (boot_active == 1): all core + polish gates + all 256 option combinations ---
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
run_to_label("handle_down", "handle_down_fall", {0: FALSE_OBJ})
run_to_label("hit_test", "hit_test_fall", {0: FALSE_OBJ})
run_to_label("build_tag", "build_tag_fall", {0: FALSE_OBJ})
run_to_label("cell_width_fold", "cell_width_fold_pad", {0: FALSE_OBJ})
run_to_label("cell_width_pad", "cell_width_pad_fall", {1: FALSE_OBJ})
run_to_label("cancel_uninstall", "cancel_uninstall_pad", {0: FALSE_OBJ})
run_to_label("handle_pan_down", "handle_pan_down_fall", {1: FALSE_OBJ})
run_to_label("ovl_hs_type", "ovl_hs_type_pad", {1: FALSE_OBJ})
run_to_label("ovl_hs_skip", "ovl_hs_skip_take", {0: FALSE_OBJ})
run_to_label("pair_in_dock", "pair_in_dock_true", {1: FALSE_OBJ})


def d2u(val: float) -> int:
    return struct.unpack("<Q", struct.pack("<d", val))[0]


def u2d(val: int) -> float:
    return struct.unpack("<d", struct.pack("<Q", val))[0]


# 23-24. HotseatLayoutCalculator.calculate Site A (height floor) & Site B (concentric hpad).
vm.mem_write(STACK_TOP - 0x08, struct.pack("<Q", 0xABCD1234))

# Inert mode leaves d4, [x29, #-0x40], d6, [x29, #-0x28], and NZCV untouched.
set_state(0, 0x0F)
vm.mem_write(STACK_TOP - 0x40, struct.pack("<d", 55.0))
vm.reg_write(arm.UC_ARM64_REG_D4, d2u(55.0))
vm.reg_write(arm.UC_ARM64_REG_D6, d2u(45.6))
out = run_to_label("calc_height", "calc_height_resume", check_nzcv=True)
assert out[0] == 0xABCD1234
assert math.isclose(u2d(vm.reg_read(arm.UC_ARM64_REG_D4)), 55.0)
assert math.isclose(struct.unpack("<d", vm.mem_read(STACK_TOP - 0x40, 8))[0], 55.0)

vm.reg_write(arm.UC_ARM64_REG_D6, d2u(3.05))
vm.reg_write(arm.UC_ARM64_REG_D7, d2u(11.0))
run_to_label("calc_hpad", "calc_hpad_resume", check_nzcv=True)
assert math.isclose(struct.unpack("<d", vm.mem_read(STACK_TOP - 0x28, 8))[0], 3.05)

# Active mode across all 4 padding presets: 0=11dp, 1=8dp, 2=14dp, 3=system(no floor).
for pad_mode, expected_vpad in ((0, 11.0), (1, 8.0), (2, 14.0), (3, None)):
    set_state(1, (pad_mode << 6) | 0x0F)
    scaled_icon = 45.6
    stock_h = 55.0
    vm.mem_write(STACK_TOP - 0x40, struct.pack("<d", stock_h))
    vm.reg_write(arm.UC_ARM64_REG_D4, d2u(stock_h))
    vm.reg_write(arm.UC_ARM64_REG_D6, d2u(scaled_icon))
    out = run_to_label("calc_height", "calc_height_resume", check_nzcv=False)
    assert out[0] == 0xABCD1234
    want_h = stock_h if expected_vpad is None else max(stock_h, scaled_icon + 2.0 * expected_vpad)
    got_h = u2d(vm.reg_read(arm.UC_ARM64_REG_D4))
    stored_h = struct.unpack("<d", vm.mem_read(STACK_TOP - 0x40, 8))[0]
    assert math.isclose(got_h, want_h, abs_tol=1e-9), (pad_mode, got_h, want_h)
    assert math.isclose(stored_h, want_h, abs_tol=1e-9), (pad_mode, stored_h, want_h)

    vpad = (got_h - scaled_icon) / 2.0
    side_gap = 3.05
    vm.reg_write(arm.UC_ARM64_REG_D6, d2u(side_gap))
    vm.reg_write(arm.UC_ARM64_REG_D7, d2u(vpad))
    run_to_label("calc_hpad", "calc_hpad_resume", check_nzcv=False)
    got_hpad = struct.unpack("<d", vm.mem_read(STACK_TOP - 0x28, 8))[0]
    want_hpad = side_gap if expected_vpad is None else max(side_gap, vpad - side_gap)
    assert math.isclose(got_hpad, want_hpad, abs_tol=1e-9), (pad_mode, got_hpad, want_hpad)
    if expected_vpad is not None:
        assert math.isclose(side_gap + got_hpad, expected_vpad, abs_tol=1e-9)

# 27. GridController.hotSeatsMarginBottom offset (bits 9..11: 0, -8, -4, +4, +8, +12, +16, +20 dp).
margin_deltas = (0.0, -8.0, -4.0, 4.0, 8.0, 12.0, 16.0, 20.0)
# Inert mode preserves d0 = d2 and NZCV even when non-zero bits 9..11 are set.
set_state(0, (5 << 9) | 0x0F)
vm.reg_write(arm.UC_ARM64_REG_D2, d2u(14.5))
run_to_label("margin_bottom", "margin_bottom_resume", check_nzcv=True)
assert math.isclose(u2d(vm.reg_read(arm.UC_ARM64_REG_D0)), 14.5, abs_tol=1e-9)
# Active mode across all 8 steps + clamp floor >= 0.0 (preserving NZCV on all paths).
for step, delta in enumerate(margin_deltas):
    set_state(1, (step << 9) | 0x0F)
    for base_margin in (2.0, 18.5):
        vm.reg_write(arm.UC_ARM64_REG_D2, d2u(base_margin))
        run_to_label("margin_bottom", "margin_bottom_resume", check_nzcv=True)
        got = u2d(vm.reg_read(arm.UC_ARM64_REG_D0))
        want = max(0.0, base_margin + delta)
        assert math.isclose(got, want, abs_tol=1e-9), (step, base_margin, got, want)

for boot, tablet in [(0, 0), (0, 1), (1, 0)]:
    vm.mem_write(TABLET_ADDR, struct.pack("<I", tablet))
    hashes = set()
    for recent in range(11):
        set_state(boot, 0xff9 | ((recent & 3) << 1) | ((recent >> 2) << 12))
        for obj in (TRUE_OBJ, FALSE_OBJ):
            if boot or (tablet and obj == TRUE_OBJ and recent != 3):
                assert run_return("recommend_max", {0: obj}) == recent
            else:
                label = "recommend_max_pad" if obj == TRUE_OBJ else "recommend_max_zero"
                assert run_to_label("recommend_max", label, {0: obj})[0] == obj
        for dest in (2, 3):
            addr = BASE + symbols["kh_pad_tasks_hash_orig"]
            vm.mem_write(addr, struct.pack("<I", 0xaa0003e0 | dest))
            vm.ctl_remove_cache(BASE, BASE + len(code))
            out = run_to_label("tasks_hash", "tasks_hash_resume", {0: 0x1fffffff})
            expected = 0x1fffffff ^ ((recent ^ 3) << 26 if boot or tablet else 0)
            assert out[0] == out[dest] == expected <= 0x3fffffff
            if recent == 3:
                assert out[0] == 0x1fffffff
            hashes.add(out[0])
    assert len(hashes) == (11 if boot or tablet else 1)

for opts in range(512):
    set_state(1, opts, 0)
    recent = (opts >> 1) & 3
    compact = (opts >> 3) & 1
    search = (opts >> 4) & 1
    xiaoai = (opts >> 5) & 1

    run_to_label("item_spacing", "item_spacing_8" if compact else "item_spacing_16", {0: TRUE_OBJ})
    assert run_return("recommend_max", {0: FALSE_OBJ}) == recent, (opts, recent)
    assert run_return("show_search") == (TRUE_OBJ if search else FALSE_OBJ), (opts, search)
    assert run_return("show_xiaoai") == (TRUE_OBJ if xiaoai else FALSE_OBJ), (opts, xiaoai)

# --- Phase B: B1 initializes DockStateManager under Phase A boot_active; B2..B8 strictly gated by floating_boot_active ---
set_state(0, 0x1FF, 0)
run_to_label("b1_addon_init", "b1_addon_init_proceed", {1: TRUE_OBJ})
run_to_label("b1_addon_init", "b1_addon_init_fall", {1: FALSE_OBJ})

set_state(1, 0x1FF, 0)
# B1 is active whenever Phase A Pad Dock is boot-active (even with floating_boot_active == 0):
run_to_label("b1_addon_init", "b1_addon_init_proceed", {1: FALSE_OBJ})
# B2..B8 remain inert when floating_boot_active == 0:
run_to_label("b2_create_win", "b2_create_win_proceed", {1: TRUE_OBJ})
run_to_label("b2_create_win", "b2_create_win_fall", {1: FALSE_OBJ})
run_to_label("b3_safe_area", "b3_safe_area_fall", {0: TRUE_OBJ})
run_to_label("b3_safe_area", "b3_safe_area_skip", {0: FALSE_OBJ})
run_to_label("b4_skip_pre", "b4_skip_pre_check", {1: TRUE_OBJ})
run_to_label("b4_skip_pre", "b4_skip_pre_fall", {1: FALSE_OBJ})
run_to_label("b5_start_mode", "b5_start_mode_defer", {1: TRUE_OBJ})
run_to_label("b5_start_mode", "b5_start_mode_fall", {1: FALSE_OBJ})
run_to_label("b6_dock_exists", "b6_dock_exists_fall", {1: TRUE_OBJ})
run_to_label("b6_dock_exists", "b6_dock_exists_skip", {1: FALSE_OBJ})
run_to_label("b7_has_floating", "b7_has_floating_fall", {1: TRUE_OBJ})
run_to_label("b7_has_floating", "b7_has_floating_fallback", {1: FALSE_OBJ})
run_to_label("b8_track_anim", "b8_track_anim_fall", {1: TRUE_OBJ})
run_to_label("b8_track_anim", "b8_track_anim_skip", {1: FALSE_OBJ})
run_to_label("b9_qs_horiz", "b9_qs_horiz_proceed", {1: TRUE_OBJ})
run_to_label("b9_qs_horiz", "b9_qs_horiz_fall", {1: FALSE_OBJ})
run_to_label("b10_qs_set", "b10_qs_set_fall", {1: TRUE_OBJ})
run_to_label("b10_qs_set", "b10_qs_set_skip", {1: FALSE_OBJ})
run_to_label("b11_non_gest", "b11_non_gest_fall", {1: TRUE_OBJ})
run_to_label("b11_non_gest", "b11_non_gest_skip", {1: FALSE_OBJ})
run_to_label("b12_vel_enabled", "b12_vel_enabled_fall", {2: TRUE_OBJ})
run_to_label("b12_vel_enabled", "b12_vel_enabled_skip", {2: FALSE_OBJ})

# B13. GlobalHotseatWindowManager.isDockGestureEnabled desktop guard:
# Map Dart Thread (x26), field_table_values_ ([x26, #0x78]), ObjectPool (x27) in low mem,
# and Dart Heap objects exclusively in high memory (`HEAP_BASE`).
DART_MEM = 0x50000
vm.mem_map(DART_MEM, 0x14000)
THREAD_PTR = 0x50000
FIELD_TABLE = 0x54000
POOL_PTR = 0x60000
SENTINEL_OBJ = HEAP_BASE + 0x30060
GMSM_RAW = HEAP_BASE + 0x64000
GMSM_TAGGED = GMSM_RAW | 1  # Dart heap object pointer (low bit == 1)

vm.mem_write(THREAD_PTR + 0x78, struct.pack("<Q", FIELD_TABLE))
vm.mem_write(POOL_PTR + 0x40, struct.pack("<Q", SENTINEL_OBJ))

for slot_off, fld_off in ((0x2DF0, 0x2F), (0x2800, 0x2B)):
    slot_word = 0xF9400210 | ((slot_off >> 3) << 10)
    fld_word = 0xB8400210 | ((fld_off & 0x1FF) << 12)
    vm.mem_write(BASE + symbols["kh_pad_b13_gmsm_slot"], struct.pack("<I", slot_word))
    vm.mem_write(BASE + symbols["kh_pad_b13_gmsm_field"], struct.pack("<I", fld_word))
    vm.ctl_flush_tb()

    # Inert when floating_boot_active == 0 (preserves NZCV and stock tbnz w0, #4):
    set_state(1, 0x1FF, 0)
    run_to_label("b13_dock_gest", "b13_dock_gest_fall", {0: TRUE_OBJ, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=True, check_fpsr=True)
    run_to_label("b13_dock_gest", "b13_dock_gest_false", {0: FALSE_OBJ, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=True, check_fpsr=True)

    # Active when floating_boot_active == 1:
    set_state(1, 0x1FF, 1)
    # 1) !_isWindowReady (w0 == FALSE_OBJ) always returns false even if in-app:
    vm.mem_write(FIELD_TABLE + slot_off, struct.pack("<Q", GMSM_TAGGED))
    vm.mem_write(GMSM_TAGGED + fld_off, struct.pack("<I", TRUE_OBJ & 0xFFFFFFFF))
    run_to_label("b13_dock_gest", "b13_dock_gest_false", {0: FALSE_OBJ, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=True, check_fpsr=True)
    # 2) In-app mode (shouldShowGestureModeAppWidget == TRUE_OBJ): falls through to stock flow:
    run_to_label("b13_dock_gest", "b13_dock_gest_fall", {0: TRUE_OBJ, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False, check_fpsr=True)
    # 3) Desktop / Recents mode (shouldShowGestureModeAppWidget == FALSE_OBJ): returns false!
    vm.mem_write(GMSM_TAGGED + fld_off, struct.pack("<I", FALSE_OBJ & 0xFFFFFFFF))
    run_to_label("b13_dock_gest", "b13_dock_gest_false", {0: TRUE_OBJ, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False, check_fpsr=True)
    # 4) Null / uninitialized sentinel / untagged Smi / null field table: fail-safe returns false!
    for bad_obj in (NULL_OBJ, SENTINEL_OBJ, GMSM_RAW):
        vm.mem_write(FIELD_TABLE + slot_off, struct.pack("<Q", bad_obj))
        run_to_label("b13_dock_gest", "b13_dock_gest_false", {0: TRUE_OBJ, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False, check_fpsr=True)
    vm.mem_write(THREAD_PTR + 0x78, struct.pack("<Q", 0))
    run_to_label("b13_dock_gest", "b13_dock_gest_false", {0: TRUE_OBJ, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False, check_fpsr=True)
    vm.mem_write(THREAD_PTR + 0x78, struct.pack("<Q", FIELD_TABLE))

# Active when floating_boot_active == 1: bypasses B1..B12 gates regardless of FALSE_OBJ!
set_state(1, 0x1FF, 1)
run_to_label("b1_addon_init", "b1_addon_init_proceed", {1: FALSE_OBJ})
run_to_label("b2_create_win", "b2_create_win_proceed", {1: FALSE_OBJ})
run_to_label("b3_safe_area", "b3_safe_area_fall", {0: FALSE_OBJ})
run_to_label("b4_skip_pre", "b4_skip_pre_check", {1: FALSE_OBJ})
run_to_label("b5_start_mode", "b5_start_mode_defer", {1: FALSE_OBJ})
run_to_label("b6_dock_exists", "b6_dock_exists_fall", {1: FALSE_OBJ})
run_to_label("b7_has_floating", "b7_has_floating_fall", {1: FALSE_OBJ})
run_to_label("b8_track_anim", "b8_track_anim_fall", {1: FALSE_OBJ})
run_to_label("b9_qs_horiz", "b9_qs_horiz_proceed", {1: FALSE_OBJ})
run_to_label("b10_qs_set", "b10_qs_set_fall", {1: FALSE_OBJ})
run_to_label("b11_non_gest", "b11_non_gest_fall", {1: FALSE_OBJ})
run_to_label("b12_vel_enabled", "b12_vel_enabled_fall", {2: FALSE_OBJ})

# B3's density-derived cache must always receive stock height.
set_state(1, 0x1FF, 1)
vm.mem_write(STACK_TOP + 8, struct.pack("<Q", DENSITY_RET))
run_to_label("b3_safe_area", "b3_safe_area_skip", {0: TRUE_OBJ}, check_nzcv=True)
vm.mem_write(STACK_TOP + 8, struct.pack("<Q", RET_PC))

for active in (0, 1):
    set_state(1, 0x1FF, active)
    for blocked in (0, 1):
        vm.mem_write(ZONE_ADDR, struct.pack("<I", (0x078 | BLOCKED_BIT) if blocked else 0x078))
        for value in (TRUE_OBJ, FALSE_OBJ):
            normal = value == FALSE_OBJ and (not active or not blocked)
            run_to_label("b15_start_gest", "b15_normal" if normal else "b15_fall", {0: value}, check_nzcv=True)
            if active and blocked:
                run_to_label("b3_safe_area", "b3_safe_area_skip", {0: value}, check_nzcv=True)
                run_to_label("b4_skip_pre", "b4_skip_pre_check" if value == TRUE_OBJ
                             else "b4_skip_pre_fall", {1: value}, check_nzcv=True)
                run_to_label("b5_start_mode", "b5_start_mode_defer" if value == TRUE_OBJ
                             else "b5_start_mode_fall", {1: value}, check_nzcv=True)
                run_to_label("b13_dock_gest", "b13_dock_gest_false", {0: value}, check_nzcv=True)

# B14. Use distinct tagged objects in high >4 GiB heap and independent portrait/landscape masks.
POINT, STATE, TRACKER, DIMS, DC, RX, MINT = (HEAP_BASE + off for off in range(0x65001, 0x6C001, 0x1000))
DC_SLOT = FIELD_TABLE + 0x2F80
vm.mem_write(STACK_TOP - 0x10, struct.pack("<Q", STATE))
vm.mem_write(BASE + symbols["kh_pad_b14_dc_slot"], struct.pack("<I", 0xF9400210 | (0x2F80 << 7)))
for field, offset in (("rot_field", 0x47), ("tracker_field", 0x17), ("dims_field", 0x27),
                      ("rx_val", 0x13)):
    vm.mem_write(BASE + symbols["kh_pad_b14_" + field], struct.pack("<I", 0xB8400210 | (offset << 12)))


def tap(zone, rot, home, x, y, expected_allowed, *, active=1, dims=(100., 200.), mint=False, corrupt=None,
        initial_blocked=None):
    set_state(1, 0x1FF, active)
    if initial_blocked is None:
        initial_blocked = expected_allowed if active and zone != 0 else 0
    vm.mem_write(ZONE_ADDR, struct.pack("<I", zone | (BLOCKED_BIT if initial_blocked else 0)))
    vm.mem_write(POINT + 7, struct.pack("<dd", x, y))
    vm.mem_write(STATE + 0x47, struct.pack("<I", (MINT & 0xFFFFFFFF) if mint else rot * 2))
    vm.mem_write(MINT + 7, struct.pack("<q", rot))
    vm.mem_write(STATE + 0x17, struct.pack("<I", TRACKER & 0xFFFFFFFF))
    vm.mem_write(TRACKER + 0x27, struct.pack("<I", DIMS & 0xFFFFFFFF))
    vm.mem_write(DIMS + 7, struct.pack("<dd", *dims))
    vm.mem_write(DC_SLOT, struct.pack("<Q", DC))
    vm.mem_write(DC + hr, struct.pack("<I", RX & 0xFFFFFFFF))
    vm.mem_write(RX + 0x13, struct.pack("<I", ((TRUE_OBJ if home else FALSE_OBJ) | 1) & 0xFFFFFFFF))
    if corrupt:
        if corrupt[0] == DC_SLOT:
            vm.mem_write(corrupt[0], struct.pack("<Q", corrupt[1]))
        else:
            vm.mem_write(corrupt[0], struct.pack("<I", corrupt[1] & 0xFFFFFFFF))
    regs = {0: POINT, 15: STACK_TOP - 0x40, 16: 123, 17: 456, 26: THREAD_PTR, 27: POOL_PTR, 28: X28_HEAP}
    out = run_to_label("b14_tap_down", "b14_resume", regs, check_nzcv=True, check_fpsr=(active == 0))
    assert all(out[r] == v for r, v in regs.items())
    assert vm.reg_read(arm.UC_ARM64_REG_D0) == struct.unpack("<Q", struct.pack("<d", x))[0]
    state_word = struct.unpack("<I", vm.mem_read(ZONE_ADDR, 4))[0]
    actual_allowed = 0 if (state_word & BLOCKED_BIT) else 1
    assert (state_word & 0xFFFFF) == zone, (hex(state_word), hex(zone))
    assert actual_allowed == expected_allowed, (hex(zone), rot, home, x, y, corrupt, hex(state_word))


for hr in (0xD3, 0xD7):
    vm.mem_write(BASE + symbols["kh_pad_b14_hr_field"], struct.pack("<I", 0xB8400210 | (hr << 12)))
    vm.ctl_flush_tb()
    tap(0xFFFFF, 0, False, 0, 0, 1, active=0, initial_blocked=0)
    tap(0, 0, False, 0, 0, 1, initial_blocked=0)
    tap(0, 0, False, 0, 0, 1, initial_blocked=1)  # Defensive: stale bit 20 on zone 0 clears cleanly.
    for rot in range(4):
        width = 200 if rot % 2 else 100
        for home in (False, True):
            for mask in (0, 0x387, 0x303, 0x3FF, 0x007, 0x380):
                zone = (mask << 10 | (mask ^ 1023)) if width == 100 else ((mask ^ 1023) << 10 | mask)
                for i in range(-1, 12):
                    pos = i * width / 10
                    x, y = pos, 33
                    # HyperOS adjustPointerEventPosition transforms only landscape rotations 1 and 3;
                    # rotation 2 (upside-down portrait) keeps raw X unchanged under both home modes.
                    if not home and rot == 1:
                        x, y = 44, pos
                    elif not home and rot == 3:
                        x, y = 44, 200 - pos
                    tap(zone, rot, home, x, y, mask >> min(9, max(0, i)) & 1, mint=bool(i % 2),
                        dims=(200., 100.) if home else (100., 200.))
            for bad in (math.nan, math.inf, -math.inf):
                tap(0xFFFFF, rot, home, bad, bad, 1)
    for bad in (0, -1, math.nan, math.inf):
        tap(0xFFFFF, 0, False, 0, 0, 1, dims=(bad, 200.))
        tap(0xFFFFF, 0, False, 0, 0, 1, dims=(100., bad))
    for bad in (NULL_OBJ, SENTINEL_OBJ, 2):
        for field in (STATE + 0x17, TRACKER + 0x27):
            tap(0xFFFFF, 0, False, 0, 0, 1, corrupt=(field, bad))
        if bad != 2:
            tap(0xFFFFF, 0, False, 0, 0, 1, corrupt=(STATE + 0x47, bad))
        for field in (DC_SLOT, DC + hr, RX + 0x13):
            tap(1 << 10, 1, True, 100, 0, 0, corrupt=(field, bad))

# B14 atomic CAS race test: concurrent CommitPadDockCommand replacing zone (to 0 or another zone)
# between B14's initial load and its ldaxr must prevent B14 from latching stale bit 20.
b14_start = BASE + symbols["kh_pad_b14_tap_down"]
b14_end = BASE + symbols["kh_pad_b14_resume"]
ldaxr_pc = None
for off in range(symbols["kh_pad_b14_tap_down"], symbols["kh_pad_b14_resume"], 4):
    w = struct.unpack_from("<I", code, off)[0]
    if (w & 0xFFFFFC00) == 0x885FFC00:  # ldaxr wt, [xn]
        ldaxr_pc = BASE + off
        break
assert ldaxr_pc is not None, "ldaxr missing in B14 CAS loop"
for concurrent_zone in (0, 0x001):
    set_state(1, 0x1FF, 1)
    vm.mem_write(ZONE_ADDR, struct.pack("<I", 0xFFFFF))
    vm.mem_write(POINT + 7, struct.pack("<dd", 50.0, 33.0))
    vm.mem_write(STATE + 0x47, struct.pack("<I", 0))
    vm.mem_write(STATE + 0x17, struct.pack("<I", TRACKER & 0xFFFFFFFF))
    vm.mem_write(TRACKER + 0x27, struct.pack("<I", DIMS & 0xFFFFFFFF))
    vm.mem_write(DIMS + 7, struct.pack("<dd", 100.0, 200.0))
    injected = [False]

    def _race_hook(uc_inst, address, size, user_data):
        if not injected[0]:
            injected[0] = True
            uc_inst.mem_write(ZONE_ADDR, struct.pack("<I", concurrent_zone))

    hook_id = vm.hook_add(uc.UC_HOOK_CODE, _race_hook, begin=ldaxr_pc, end=ldaxr_pc)
    vm.ctl_flush_tb()
    try:
        regs = {0: POINT, 15: STACK_TOP - 0x40, 16: 123, 17: 456, 26: THREAD_PTR, 27: POOL_PTR, 28: X28_HEAP}
        run_to_label("b14_tap_down", "b14_resume", regs, check_nzcv=True)
    finally:
        vm.hook_del(hook_id)
        vm.ctl_flush_tb()
    assert injected[0]
    assert struct.unpack("<I", vm.mem_read(ZONE_ADDR, 4))[0] == concurrent_zone
vm.mem_write(ZONE_ADDR, struct.pack("<I", 0))

# --- B16..B19: Phase B hidden Floating Dock idle-guard bridges ---
LMC_SLOT = FIELD_TABLE + 0x2DC0
LMC_OBJ = HEAP_BASE + 0x70001
LAPTOP_RX = HEAP_BASE + 0x71001
OVERLAY_VIEW = HEAP_BASE + 0x72001
RENDER_VIEW = HEAP_BASE + 0x73001
FLUTTER_VIEW = HEAP_BASE + 0x74001


def set_hidden_view(val: int):
    vm.mem_write(HIDDEN_VIEW_ADDR, struct.pack("<Q", val))


def get_hidden_view() -> int:
    return struct.unpack("<Q", vm.mem_read(HIDDEN_VIEW_ADDR, 8))[0]


vm.mem_write(BASE + symbols["kh_pad_b16_lmc_slot"], struct.pack("<I", 0xF9400210 | ((0x2DC0 >> 3) << 10)))
vm.mem_write(BASE + symbols["kh_pad_b16_rx_val"], struct.pack("<I", 0xB8400210 | (0x13 << 12)))

# B16. createHotseatWindow (mov x2, x0 before RxObjectMixin.value=):
for lap_off in (0x6F, 0x73, 0x77, 0x7B):
    vm.mem_write(BASE + symbols["kh_pad_b16_laptop_field"], struct.pack("<I", 0xB8400210 | (lap_off << 12)))
    vm.ctl_flush_tb()
    vm.mem_write(LMC_SLOT, struct.pack("<Q", LMC_OBJ))
    vm.mem_write(LMC_OBJ + lap_off, struct.pack("<I", LAPTOP_RX & 0xFFFFFFFF))
    vm.mem_write(LAPTOP_RX + 0x13, struct.pack("<I", (FALSE_OBJ | 1) & 0xFFFFFFFF))
    vm.mem_write(OVERLAY_VIEW + 7, struct.pack("<q", 1))

    # Inert (floating_boot_active == 0): preserves hidden_view, NZCV, FPSR, replays mov x2, x0.
    set_state(1, 0x1FF, 0)
    set_hidden_view(99)
    out = run_to_label("b16_create_win", "b16_create_resume",
                       {0: OVERLAY_VIEW, 2: 0xDEAD, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=True, check_fpsr=True)
    assert out[2] == OVERLAY_VIEW and get_hidden_view() == 99

    # Active + isLaptopMode == false + viewId == 1 -> seeds 1.
    set_state(1, 0x1FF, 1)
    set_hidden_view(0)
    out = run_to_label("b16_create_win", "b16_create_resume",
                       {0: OVERLAY_VIEW, 2: 0xDEAD, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False, check_fpsr=True)
    assert out[2] == OVERLAY_VIEW and get_hidden_view() == 1

    # Active + isLaptopMode == true (alpha=1.0) or untagged Smi -> clears to 0 (fail-open).
    for laptop_val in ((TRUE_OBJ | 1), FALSE_OBJ & ~1, NULL_OBJ, SENTINEL_OBJ):
        set_hidden_view(7)
        vm.mem_write(LAPTOP_RX + 0x13, struct.pack("<I", laptop_val & 0xFFFFFFFF))
        out = run_to_label("b16_create_win", "b16_create_resume",
                           {0: OVERLAY_VIEW, 2: 0xDEAD, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False, check_fpsr=True)
        assert out[2] == OVERLAY_VIEW and get_hidden_view() == 0, hex(laptop_val)
    vm.mem_write(LAPTOP_RX + 0x13, struct.pack("<I", (FALSE_OBJ | 1) & 0xFFFFFFFF))

    # Active + signed viewId <= 0 (0 or -1) -> clears to 0 (never suppresses V:0 or stores negative).
    for bad_vid in (0, -1, -42):
        set_hidden_view(7)
        vm.mem_write(OVERLAY_VIEW + 7, struct.pack("<q", bad_vid))
        run_to_label("b16_create_win", "b16_create_resume",
                     {0: OVERLAY_VIEW, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False, check_fpsr=True)
        assert get_hidden_view() == 0, bad_vid
    vm.mem_write(OVERLAY_VIEW + 7, struct.pack("<q", 1))

    # Active + null/sentinel/untagged OverlayViewLight or LMC chain -> fail-open clears to 0.
    for bad_obj in (NULL_OBJ, SENTINEL_OBJ, OVERLAY_VIEW & ~1):
        set_hidden_view(7)
        run_to_label("b16_create_win", "b16_create_resume",
                     {0: bad_obj, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False, check_fpsr=True)
        assert get_hidden_view() == 0
    for bad_obj in (NULL_OBJ, SENTINEL_OBJ, LMC_OBJ & ~1):
        set_hidden_view(7)
        vm.mem_write(LMC_SLOT, struct.pack("<Q", bad_obj))
        run_to_label("b16_create_win", "b16_create_resume",
                     {0: OVERLAY_VIEW, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False, check_fpsr=True)
        assert get_hidden_view() == 0
    vm.mem_write(LMC_SLOT, struct.pack("<Q", LMC_OBJ))
    for bad_obj in (NULL_OBJ, SENTINEL_OBJ, LAPTOP_RX & ~1):
        set_hidden_view(7)
        vm.mem_write(LMC_OBJ + lap_off, struct.pack("<I", bad_obj & 0xFFFFFFFF))
        run_to_label("b16_create_win", "b16_create_resume",
                     {0: OVERLAY_VIEW, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False, check_fpsr=True)
        assert get_hidden_view() == 0
    vm.mem_write(LMC_OBJ + lap_off, struct.pack("<I", LAPTOP_RX & 0xFFFFFFFF))
    vm.mem_write(THREAD_PTR + 0x78, struct.pack("<Q", 0))
    set_hidden_view(7)
    run_to_label("b16_create_win", "b16_create_resume",
                 {0: OVERLAY_VIEW, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False, check_fpsr=True)
    assert get_hidden_view() == 0
    vm.mem_write(THREAD_PTR + 0x78, struct.pack("<Q", FIELD_TABLE))

# B17. closeHotseatWindow (unconditional post-remove join ldur x0, [x29, #-0x8]):
vm.mem_write(STACK_TOP - 0x08, struct.pack("<Q", 0xCAFEBABE))
set_state(1, 0x1FF, 0)
set_hidden_view(5)
out = run_to_label("b17_close_win", "b17_close_resume", {0: 0}, check_nzcv=True, check_fpsr=True)
assert out[0] == 0xCAFEBABE and get_hidden_view() == 5
set_state(1, 0x1FF, 1)
out = run_to_label("b17_close_win", "b17_close_resume", {0: 0}, check_nzcv=True, check_fpsr=True)
assert out[0] == 0xCAFEBABE and get_hidden_view() == 0

# B18. setWindowAlpha (both -0x8 modern and -0x30 legacy stack slots):
for ldur_word, slot_off in ((0xFC5F83A0, -0x08), (0xFC5D03A0, -0x30)):
    vm.mem_write(BASE + symbols["kh_pad_b18_set_alpha_orig"], struct.pack("<I", ldur_word))
    vm.ctl_flush_tb()
    vm.mem_write(OVERLAY_VIEW + 7, struct.pack("<q", 3))
    vm.mem_write(STACK_TOP + slot_off, struct.pack("<d", 0.0))

    # Inert leaves hidden_view untouched, loads d0, preserves NZCV and FPSR.
    set_state(1, 0x1FF, 0)
    set_hidden_view(99)
    vm.reg_write(arm.UC_ARM64_REG_D0, d2u(0.5))
    run_to_label("b18_set_alpha", "b18_set_alpha_resume",
                 {1: OVERLAY_VIEW, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=True, check_fpsr=True)
    assert math.isclose(u2d(vm.reg_read(arm.UC_ARM64_REG_D0)), 0.0) and get_hidden_view() == 99

    # Active: +0.0 and -0.0 hide (store viewId=3); >0, <0, NaN, Inf all clear to 0 (fail-open).
    set_state(1, 0x1FF, 1)
    for alpha, want in (
        (0.0, 3), (-0.0, 3), (1.0, 0), (0.0001, 0), (-0.1, 0), (1.5, 0),
        (float("nan"), 0), (float("inf"), 0), (float("-inf"), 0),
    ):
        set_hidden_view(0 if want else 3)
        vm.mem_write(STACK_TOP + slot_off, struct.pack("<d", alpha))
        run_to_label("b18_set_alpha", "b18_set_alpha_resume",
                     {1: OVERLAY_VIEW, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False)
        assert get_hidden_view() == want, (slot_off, alpha, get_hidden_view(), want)

    # Active + alpha=0.0 + bad viewId (0, -1) or bad x1 (null/sentinel/untagged) -> clears to 0.
    vm.mem_write(STACK_TOP + slot_off, struct.pack("<d", 0.0))
    for bad_vid in (0, -1):
        set_hidden_view(3)
        vm.mem_write(OVERLAY_VIEW + 7, struct.pack("<q", bad_vid))
        run_to_label("b18_set_alpha", "b18_set_alpha_resume",
                     {1: OVERLAY_VIEW, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False)
        assert get_hidden_view() == 0
    vm.mem_write(OVERLAY_VIEW + 7, struct.pack("<q", 3))
    for bad_obj in (NULL_OBJ, SENTINEL_OBJ, OVERLAY_VIEW & ~1):
        set_hidden_view(3)
        run_to_label("b18_set_alpha", "b18_set_alpha_resume",
                     {1: bad_obj, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False)
        assert get_hidden_view() == 0

# B19. RendererBinding.drawFrame + 0x314 (both 0x5f legacy and 0x6b modern RenderView.flutterView):
for fv_off in (0x5F, 0x6B):
    vm.mem_write(BASE + symbols["kh_pad_b19_fv_field"], struct.pack("<I", 0xB8400210 | (fv_off << 12)))
    vm.ctl_flush_tb()
    vm.mem_write(STACK_TOP - 0x80, struct.pack("<Q", RENDER_VIEW))
    vm.mem_write(RENDER_VIEW + fv_off, struct.pack("<I", FLUTTER_VIEW & 0xFFFFFFFF))
    vm.mem_write(FLUTTER_VIEW + 7, struct.pack("<q", 1))

    # 1) Hot path (_dirtyViewIds non-empty, x1 != 0): immediate jump to nonempty, preserves NZCV/x16/x17/FPSR.
    set_state(1, 0x1FF, 1)
    set_hidden_view(1)
    out = run_to_label("b19_draw_frame", "b19_nonempty",
                       {1: 1, 16: 0x1234, 17: 0x5678, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=True, check_fpsr=True)
    assert out[16] == 0x1234 and out[17] == 0x5678

    # 2) Inert (floating_boot_active == 0, x1 == 0): composite, preserves NZCV/FPSR.
    set_state(1, 0x1FF, 0)
    run_to_label("b19_draw_frame", "b19_composite",
                 {1: 0, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=True, check_fpsr=True)

    # 3) Active + hidden_view == 0 (visible Floating Dock, x1 == 0): fast-path composite, preserves NZCV/FPSR.
    set_state(1, 0x1FF, 1)
    set_hidden_view(0)
    run_to_label("b19_draw_frame", "b19_composite",
                 {1: 0, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=True, check_fpsr=True)

    # 4) Active + hidden_view == 1 + viewId == 1: SKIP compositeFrame!
    set_hidden_view(1)
    run_to_label("b19_draw_frame", "b19_skip",
                 {1: 0, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False, check_fpsr=True)

    # 5) Active + hidden_view == 1 + viewId == 0 (Launcher) or 2 (other overlay): composite normally!
    for other_vid in (0, 2, -1):
        vm.mem_write(FLUTTER_VIEW + 7, struct.pack("<q", other_vid))
        run_to_label("b19_draw_frame", "b19_composite",
                     {1: 0, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False, check_fpsr=True)
    vm.mem_write(FLUTTER_VIEW + 7, struct.pack("<q", 1))

    # 6) Corrupt renderView or flutterView (null/sentinel/untagged): fail-safe composite!
    for bad_rv in (NULL_OBJ, SENTINEL_OBJ, RENDER_VIEW & ~1):
        vm.mem_write(STACK_TOP - 0x80, struct.pack("<Q", bad_rv))
        run_to_label("b19_draw_frame", "b19_composite",
                     {1: 0, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False, check_fpsr=True)
    vm.mem_write(STACK_TOP - 0x80, struct.pack("<Q", RENDER_VIEW))
    for bad_fv in (NULL_OBJ, SENTINEL_OBJ, FLUTTER_VIEW & ~1):
        vm.mem_write(RENDER_VIEW + fv_off, struct.pack("<I", bad_fv & 0xFFFFFFFF))
        run_to_label("b19_draw_frame", "b19_composite",
                     {1: 0, 26: THREAD_PTR, 27: POOL_PTR}, check_nzcv=False, check_fpsr=True)
    vm.mem_write(RENDER_VIEW + fv_off, struct.pack("<I", FLUTTER_VIEW & 0xFFFFFFFF))
set_hidden_view(0)
print(f"pad_dock_bridge size={len(template)} bytes (limit 4096)")

# --- 29-31 + bit-14 emptyRecentFallback bridges (calc_pre, calc_widen, calc_height, calc_hpad, calc_icon_clamp) ---
EMPTY_FALLBACK_BIT = 1 << 14
BOXED_DOUBLE_RAW = HEAP_BASE + 0x6C000
BOXED_DOUBLE = BOXED_DOUBLE_RAW | 1
GRID_CFG_RAW = HEAP_BASE + 0x6D000
GRID_CFG = GRID_CFG_RAW | 1
ICON_METRICS_RAW = HEAP_BASE + 0x6E000
ICON_METRICS = ICON_METRICS_RAW | 1
DEFAULT_SIZE_RAW = HEAP_BASE + 0x6F000
DEFAULT_SIZE = DEFAULT_SIZE_RAW | 1


def write_f64(addr: int, val: float):
    vm.mem_write(addr, struct.pack("<d", val))


def read_f64(addr: int) -> float:
    return struct.unpack("<d", vm.mem_read(addr, 8))[0]


def read_u64(addr: int) -> int:
    return struct.unpack("<Q", vm.mem_read(addr, 8))[0]


def setup_calc_pre(total_offset: float, qsb: float, default_w: float, items_w: float, max_w: float):
    write_f64(BOXED_DOUBLE + 7, total_offset)
    write_f64(STACK_TOP - 0x38, qsb)
    write_f64(STACK_TOP - 0x28, default_w)
    write_f64(STACK_TOP - 0x20, items_w)
    write_f64(STACK_TOP - 0x30, max_w)
    vm.mem_write(STACK_TOP - 0x40, struct.pack("<Q", 0xDEADBEEF12345678))


# 29a. kh_pad_calc_pre: inert mode never writes [fp-0x40], loads d0, preserves NZCV.
set_state(0, EMPTY_FALLBACK_BIT | 0x0F)
setup_calc_pre(0.0, 0.0, 62.0, 5 * 62.0, 402.0)
run_to_label("calc_pre", "calc_pre_resume", {0: BOXED_DOUBLE}, check_nzcv=True)
assert read_u64(STACK_TOP - 0x40) == 0xDEADBEEF12345678
assert math.isclose(u2d(vm.reg_read(arm.UC_ARM64_REG_D0)), 0.0, abs_tol=1e-12)

# 29b. Active + bit 14 OFF: clears [fp-0x40], preserves d0 and NZCV.
set_state(1, 0x0F)
setup_calc_pre(0.0, 0.0, 62.0, 5 * 62.0, 402.0)
run_to_label("calc_pre", "calc_pre_resume", {0: BOXED_DOUBLE}, check_nzcv=True)
assert read_u64(STACK_TOP - 0x40) == 0

# 29c. Active + bit 14 ON: stashes packed (n << 32 | f32(maxWidth - 4.0)), handles 1-ULP rounding.
set_state(1, EMPTY_FALLBACK_BIT | 0x0F)
for n, dw, mw in ((2, 62.0, 350.0), (5, 58.3, 402.0), (16, 40.0, 800.0)):
    for eps in (0.0, 1e-12, -1e-12):
        setup_calc_pre(0.0, 0.0, dw, n * dw + eps, mw)
        run_to_label("calc_pre", "calc_pre_resume", {0: BOXED_DOUBLE}, check_nzcv=False)
        packed = read_u64(STACK_TOP - 0x40)
        got_n = packed >> 32
        got_budget = struct.unpack("<f", struct.pack("<I", packed & 0xFFFFFFFF))[0]
        assert got_n == n, (n, eps, got_n)
        assert math.isclose(got_budget, mw - 4.0, rel_tol=1e-6), (mw, got_budget)
        assert math.isclose(u2d(vm.reg_read(arm.UC_ARM64_REG_D0)), 0.0, abs_tol=1e-12)

# 29d. kh_pad_calc_pre rejection / fail-closed guards (NaN, Inf, <=0, divider, QSB, n<2, n>16, f32 overflow).
nan = float("nan")
inf = float("inf")
neg_inf = float("-inf")
for case in (
    (17.0, 0.0, 62.0, 310.0, 402.0),      # divider present
    (-1.0, 0.0, 62.0, 310.0, 402.0),      # negative totalOffset
    (nan, 0.0, 62.0, 310.0, 402.0),       # NaN totalOffset
    (inf, 0.0, 62.0, 310.0, 402.0),       # +Inf totalOffset
    (0.0, 48.0, 62.0, 310.0, 402.0),      # QSB active
    (0.0, nan, 62.0, 310.0, 402.0),       # NaN QSB
    (0.0, 0.0, 0.0, 310.0, 402.0),        # zero defaultW
    (0.0, 0.0, -0.0, 310.0, 402.0),       # -0.0 defaultW
    (0.0, 0.0, -62.0, 310.0, 402.0),      # negative defaultW
    (0.0, 0.0, nan, 310.0, 402.0),        # NaN defaultW
    (0.0, 0.0, inf, 310.0, 402.0),        # +Inf defaultW
    (0.0, 0.0, 62.0, 0.0, 402.0),         # zero itemsW
    (0.0, 0.0, 62.0, -62.0, 402.0),       # negative itemsW
    (0.0, 0.0, 62.0, nan, 402.0),         # NaN itemsW
    (0.0, 0.0, 62.0, inf, 402.0),         # +Inf itemsW
    (0.0, 0.0, 62.0, 62.0, 402.0),        # n == 1 (_calcMinOneItemBgParams)
    (0.0, 0.0, 62.0, 17 * 62.0, 1200.0),  # n == 17 (> 16)
    (0.0, 0.0, 62.0, 310.0, 4.0),         # targetBudget == 0.0
    (0.0, 0.0, 62.0, 310.0, 3.0),         # targetBudget < 0.0
    (0.0, 0.0, 62.0, 310.0, nan),         # NaN maxWidth
    (0.0, 0.0, 62.0, 310.0, inf),         # +Inf maxWidth
    (0.0, 0.0, 62.0, 310.0, neg_inf),     # -Inf maxWidth
    (0.0, 0.0, 62.0, 310.0, 1e300),       # f32 overflow -> Inf
):
    setup_calc_pre(*case)
    run_to_label("calc_pre", "calc_pre_resume", {0: BOXED_DOUBLE}, check_nzcv=False)
    assert read_u64(STACK_TOP - 0x40) == 0, f"calc_pre should have rejected {case}"

# 30. kh_pad_calc_widen unit & rejection tests.
def setup_calc_widen(
    packed: int,
    scale: float,
    base_cell_w: float,
    dock_cell_w: float,
    icon_size: float,
    default_w: float,
    default_h: float,
):
    vm.mem_write(STACK_TOP - 0x40, struct.pack("<Q", packed))
    write_f64(STACK_TOP - 0x30, scale)
    write_f64(STACK_TOP - 0x20, base_cell_w)
    vm.mem_write(STACK_TOP - 0x10, struct.pack("<Q", DEFAULT_SIZE))
    write_f64(DEFAULT_SIZE + 7, default_w)
    write_f64(DEFAULT_SIZE + 0x0F, default_h)
    write_f64(GRID_CFG + 0x2B, dock_cell_w)
    vm.mem_write(GRID_CFG + 0x6B, struct.pack("<I", ICON_METRICS & 0xFFFFFFFF))
    write_f64(ICON_METRICS + 0x17, icon_size)


def pack_pre(n: int, budget: float) -> int:
    return (n << 32) | struct.unpack("<I", struct.pack("<f", budget))[0]


# Inert mode preserves base_cell_w, loads w1 = ICON_METRICS, preserves x0 and NZCV.
set_state(0, EMPTY_FALLBACK_BIT | 0x0F)
setup_calc_widen(pack_pre(4, 398.0), 1.0, 64.0, 88.0, 57.2, 64.0, 64.0)
out = run_to_label("calc_widen", "calc_widen_resume", {0: GRID_CFG, 28: X28_HEAP}, check_nzcv=True, check_fpsr=True)
assert out[0] == GRID_CFG and (out[1] & 0xFFFFFFFF) == (ICON_METRICS & 0xFFFFFFFF)
assert math.isclose(read_f64(STACK_TOP - 0x20), 64.0)

# Active rejection guards: bit 14 OFF, packed==0, scale!=1.0, non-finite/<=0 fields, tight budget, dockCellW<=baseW.
set_state(1, 0x0F)
setup_calc_widen(pack_pre(4, 398.0), 1.0, 64.0, 88.0, 57.2, 64.0, 64.0)
run_to_label("calc_widen", "calc_widen_resume", {0: GRID_CFG, 28: X28_HEAP}, check_nzcv=True, check_fpsr=True)
assert math.isclose(read_f64(STACK_TOP - 0x20), 64.0)

set_state(1, EMPTY_FALLBACK_BIT | 0x0F)
for bad in (
    (0, 1.0, 64.0, 88.0, 57.2, 64.0, 64.0),                   # packed == 0
    (pack_pre(4, 398.0), 0.92, 64.0, 88.0, 57.2, 64.0, 64.0), # scale < 1.0
    (pack_pre(4, 398.0), nan, 64.0, 88.0, 57.2, 64.0, 64.0),  # scale == NaN
    (pack_pre(4, 398.0), 1.0, 64.0, nan, 57.2, 64.0, 64.0),   # dockCellW == NaN
    (pack_pre(4, 398.0), 1.0, 64.0, inf, 57.2, 64.0, 64.0),   # dockCellW == Inf
    (pack_pre(4, 398.0), 1.0, 64.0, 0.0, 57.2, 64.0, 64.0),   # dockCellW == 0
    (pack_pre(4, 398.0), 1.0, 64.0, 60.0, 57.2, 64.0, 64.0),  # dockCellW <= baseW
    (pack_pre(4, 398.0), 1.0, 64.0, 88.0, nan, 64.0, 64.0),   # iconSize == NaN
    (pack_pre(4, 398.0), 1.0, 64.0, 88.0, 0.0, 64.0, 64.0),   # iconSize == 0
    (pack_pre(4, 398.0), 1.0, 64.0, 88.0, 57.2, 64.0, nan),   # defaultH == NaN
    (pack_pre(4, 70.0), 1.0, 64.0, 88.0, 57.2, 64.0, 64.0),   # budget <= iconSize + 2*vPad
):
    setup_calc_widen(*bad)
    out = run_to_label("calc_widen", "calc_widen_resume", {0: GRID_CFG, 28: X28_HEAP}, check_nzcv=False)
    assert out[0] == GRID_CFG and (out[1] & 0xFFFFFFFF) == (ICON_METRICS & 0xFFFFFFFF)
    assert math.isclose(read_f64(STACK_TOP - 0x20), bad[2]), f"calc_widen should have skipped {bad}"

# 31. kh_pad_calc_icon_clamp unit tests (inert, bit 14 OFF, bit 14 ON above/below iconSize).
write_f64(STACK_TOP - 0x10, 57.2)
for boot, opts, raw_icon, want_icon, nzcv_ok in (
    (0, EMPTY_FALLBACK_BIT | 0x0F, 68.0, 68.0, True),
    (1, 0x0F, 68.0, 68.0, True),
    (1, EMPTY_FALLBACK_BIT | 0x0F, 68.0, 57.2, True),
    (1, EMPTY_FALLBACK_BIT | 0x0F, 45.6, 45.6, True),
):
    set_state(boot, opts)
    vm.reg_write(arm.UC_ARM64_REG_D2, d2u(raw_icon))
    run_to_label("calc_icon_clamp", "calc_icon_clamp_resume", check_nzcv=nzcv_ok)
    got_icon = u2d(vm.reg_read(arm.UC_ARM64_REG_D0))
    assert math.isclose(got_icon, want_icon, abs_tol=1e-9), (boot, opts, raw_icon, got_icon, want_icon)

# End-to-end geometry pipeline test across screen widths (360dp, 412dp), n=2..6, all 4 pillPadding modes.
pad_floors = {0: 11.0, 1: 8.0, 2: 14.0, 3: 0.0}
for screen_w in (360.0, 412.0):
    max_w = screen_w - 10.0
    target_budget = max_w - 4.0
    icon_size = 57.2
    default_w = 64.0
    default_h = 64.0
    for dock_cols, dock_cell_w in ((4, (screen_w - 28.0) / 4.0), (5, (screen_w - 28.0) / 5.0)):
        for n in (2, 3, 4, 5, 6):
            for pad_mode, vpad_floor in pad_floors.items():
                opts = EMPTY_FALLBACK_BIT | (pad_mode << 6) | 0x0F
                set_state(1, opts)

                # Stage 1: kh_pad_calc_pre
                setup_calc_pre(0.0, 0.0, default_w, n * default_w, max_w)
                run_to_label("calc_pre", "calc_pre_resume", {0: BOXED_DOUBLE}, check_nzcv=False)
                packed = read_u64(STACK_TOP - 0x40)
                assert (packed >> 32) == n

                # Stage 2: kh_pad_calc_widen (unshrunk only when n*default_w <= max_w)
                scale = 1.0 if n * default_w <= max_w else max_w / (n * default_w)
                base_cell_w = default_w * scale
                setup_calc_widen(packed, scale, base_cell_w, dock_cell_w, icon_size, default_w, default_h)
                run_to_label("calc_widen", "calc_widen_resume", {0: GRID_CFG, 28: X28_HEAP}, check_nzcv=False)
                cell_w = read_f64(STACK_TOP - 0x20)
                assert cell_w >= base_cell_w - 1e-9

                # Stage 3: HotSeatsConstants2.calcScaledIconSize clamp (stock upscales proportionally to cell_w)
                raw_scaled_icon = icon_size * (cell_w / default_w)
                write_f64(STACK_TOP - 0x10, icon_size)
                vm.reg_write(arm.UC_ARM64_REG_D2, d2u(raw_scaled_icon))
                run_to_label("calc_icon_clamp", "calc_icon_clamp_resume", check_nzcv=True)
                scaled_icon = u2d(vm.reg_read(arm.UC_ARM64_REG_D0))
                assert scaled_icon <= icon_size + 1e-9

                # Stage 4: kh_pad_calc_height
                stock_h = default_h * scale
                vm.mem_write(STACK_TOP - 0x08, struct.pack("<Q", 0xABCD1234))
                write_f64(STACK_TOP - 0x28, icon_size)
                write_f64(STACK_TOP - 0x40, stock_h)
                vm.reg_write(arm.UC_ARM64_REG_D4, d2u(stock_h))
                vm.reg_write(arm.UC_ARM64_REG_D6, d2u(raw_scaled_icon))
                run_to_label("calc_height", "calc_height_resume", check_nzcv=False)
                cell_h = u2d(vm.reg_read(arm.UC_ARM64_REG_D4))
                clamped_d6 = u2d(vm.reg_read(arm.UC_ARM64_REG_D6))
                assert math.isclose(clamped_d6, scaled_icon, abs_tol=1e-9)

                # Stage 5: kh_pad_calc_hpad
                vpad = (cell_h - clamped_d6) / 2.0
                cell_side_gap = (cell_w - clamped_d6) / 2.0
                vm.mem_write(STACK_TOP - 0x10, struct.pack("<Q", DEFAULT_SIZE))
                write_f64(DEFAULT_SIZE + 7, default_w)
                vm.reg_write(arm.UC_ARM64_REG_D5, d2u(cell_w))
                vm.reg_write(arm.UC_ARM64_REG_D6, d2u(cell_side_gap))
                vm.reg_write(arm.UC_ARM64_REG_D7, d2u(vpad))
                run_to_label("calc_hpad", "calc_hpad_resume", check_nzcv=False)
                bg_hpad = read_f64(STACK_TOP - 0x28)
                assert bg_hpad >= 0.0

                w_bg = n * cell_w + 2.0 * bg_hpad
                if scale == 1.0 and cell_w > default_w:
                    assert w_bg <= target_budget + 1e-3, (
                        screen_w, dock_cols, n, pad_mode, cell_w, bg_hpad, w_bg, target_budget
                    )
                    assert w_bg < max_w < screen_w
                # On standard 412dp phone with 4 icons (4-col) or 5 icons (5-col) and standard 11dp pad,
                # cell_w should match full dock_cell_w cleanly.
                if screen_w == 412.0 and n == dock_cols and pad_mode == 0:
                    assert math.isclose(cell_w, dock_cell_w, abs_tol=1e-3), (dock_cols, cell_w, dock_cell_w)
                    assert math.isclose(clamped_d6, icon_size, abs_tol=1e-9)

print(f"Pad Dock ARM64 bridge Unicorn verification passed ({len(code)} bytes <= 4096, inert + phone + tablet + both hash layouts + trigger zones + 512 option states + 8 margin steps + empty-recent fallback)")
