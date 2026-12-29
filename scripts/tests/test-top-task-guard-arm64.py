#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Unicorn ARM64 verification for top_task_guard_bridge.S + release APK parity."""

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
parser.add_argument("--apk", type=Path, help="verify exact .rodata.top_task_guard bytes in APK")
parser.add_argument("library", nargs="?", type=Path, help="optional stripped/unstripped .so path")
args = parser.parse_args()

_code, symbols = load_asm_section(
    "top_task_guard_bridge.S",
    ".rodata.top_task_guard",
    lambda name: name.startswith("kh_top_task_guard_"),
)
template = bytes(_code)

assert 0 < len(template) <= 4096, f"top_task_guard_bridge size out of range: {len(template)}"

if args.library is not None:
    so_bytes = args.library.read_bytes()
    assert template in so_bytes, f"template bytes missing from {args.library}"
    print(
        f"Library parity OK: {args.library.name} contains exact .rodata.top_task_guard "
        f"({len(template)} B, sha256={hashlib.sha256(template).hexdigest()[:16]})"
    )
elif args.apk is not None:
    with zipfile.ZipFile(args.apk) as zf:
        so_bytes = zf.read("lib/arm64-v8a/libkeihome_hyos_lsp.so")
    assert template in so_bytes, f"template bytes missing from {args.apk.name}"
    print(
        f"APK parity OK: {args.apk.name} contains exact .rodata.top_task_guard "
        f"({len(template)} B, sha256={hashlib.sha256(template).hexdigest()[:16]})"
    )

BASE = 0x10000
OLD_ENTRY = 0x20000
FRAME_X29 = 0x24000
NEW_ENTRY = FRAME_X29 - 0x60

vm = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
vm.mem_map(BASE, 0x20000)
vm.mem_write(BASE, template)

NONE_NICHE = (1 << 64) - 1  # Rust Option<String> None (-1)


def run_case(
    name: str,
    *,
    old_display_id: int,
    old_act_type: int,
    new_act_type: int,
    new_base_pkg: int,
    new_action: int,
    expect_skip: bool,
    new_display_id: int | None = None,
):
    if new_display_id is None:
        new_display_id = old_display_id
    # Populate old_entry (80 B) and new_entry (80 B).
    vm.mem_write(OLD_ENTRY, b"\x00" * 0x50)
    vm.mem_write(NEW_ENTRY, b"\x00" * 0x50)
    vm.mem_write(OLD_ENTRY + 0x3C, struct.pack("<I", old_display_id))
    vm.mem_write(OLD_ENTRY + 0x40, struct.pack("<I", old_act_type))
    vm.mem_write(NEW_ENTRY + 0x00, struct.pack("<Q", new_base_pkg))
    vm.mem_write(NEW_ENTRY + 0x18, struct.pack("<Q", new_action))
    vm.mem_write(NEW_ENTRY + 0x3C, struct.pack("<I", new_display_id))
    vm.mem_write(NEW_ENTRY + 0x40, struct.pack("<I", new_act_type))

    preserved = {
        19: 0x0,
        20: OLD_ENTRY,
        21: 0x21212121,
        22: 0x22222222,
        29: FRAME_X29,
        30: 0x30303030,
    }
    vm.reg_write(arm.UC_ARM64_REG_X8, 0xDEADBEEF)
    vm.reg_write(arm.UC_ARM64_REG_X9, 0x99999999)
    vm.reg_write(arm.UC_ARM64_REG_SP, FRAME_X29 - 0x100)
    vm.reg_write(arm.UC_ARM64_REG_FPCR, 0x00400000)
    vm.reg_write(arm.UC_ARM64_REG_FPSR, 0x00000002)
    for r, v in preserved.items():
        vm.reg_write(getattr(arm, f"UC_ARM64_REG_X{r}"), v)

    start = BASE + symbols["kh_top_task_guard_entry"]
    expected_end = BASE + symbols[
        "kh_top_task_guard_skip" if expect_skip else "kh_top_task_guard_allow"
    ]
    vm.emu_start(start, expected_end, count=32)
    pc = vm.reg_read(arm.UC_ARM64_REG_PC)
    assert pc == expected_end, (name, hex(pc), hex(expected_end))
    for r, v in preserved.items():
        assert vm.reg_read(getattr(arm, f"UC_ARM64_REG_X{r}")) == v, (name, r)
    assert vm.reg_read(arm.UC_ARM64_REG_SP) == FRAME_X29 - 0x100, name
    assert vm.reg_read(arm.UC_ARM64_REG_X9) == 0x99999999, name
    assert vm.reg_read(arm.UC_ARM64_REG_FPCR) == 0x00400000, name
    assert vm.reg_read(arm.UC_ARM64_REG_FPSR) == 0x00000002, name
    if not expect_skip:
        assert vm.reg_read(arm.UC_ARM64_REG_W8) == old_display_id, (
            name,
            vm.reg_read(arm.UC_ARM64_REG_W8),
            old_display_id,
        )


# 1. Sparse onTaskDescriptionChanged over HOME task -> SKIP!
run_case(
    "sparse_over_home",
    old_display_id=0,
    old_act_type=2,
    new_act_type=0,
    new_base_pkg=NONE_NICHE,
    new_action=NONE_NICHE,
    expect_skip=True,
)
# 2. Sparse onTaskDescriptionChanged over STANDARD app task -> SKIP!
run_case(
    "sparse_over_standard",
    old_display_id=2,
    old_act_type=1,
    new_act_type=0,
    new_base_pkg=NONE_NICHE,
    new_action=NONE_NICHE,
    expect_skip=True,
)
# 3. Existing entry already UNDEFINED (0) -> ALLOW!
run_case(
    "old_undefined",
    old_display_id=3,
    old_act_type=0,
    new_act_type=0,
    new_base_pkg=NONE_NICHE,
    new_action=NONE_NICHE,
    expect_skip=False,
)
# 4. Incoming entry has populated top_activity_type (HOME=2) -> ALLOW!
run_case(
    "new_has_act_type",
    old_display_id=0,
    old_act_type=2,
    new_act_type=2,
    new_base_pkg=NONE_NICHE,
    new_action=NONE_NICHE,
    expect_skip=False,
)
# 5. Incoming entry has base_pkg = Some(...) -> ALLOW!
run_case(
    "new_has_base_pkg",
    old_display_id=1,
    old_act_type=2,
    new_act_type=0,
    new_base_pkg=0x10,
    new_action=NONE_NICHE,
    expect_skip=False,
)
# 6. Incoming entry has base_intent_action = Some(...) -> ALLOW!
run_case(
    "new_has_action",
    old_display_id=4,
    old_act_type=2,
    new_act_type=0,
    new_base_pkg=NONE_NICHE,
    new_action=0x20,
    expect_skip=False,
)
# 7. Full RunningTaskInfo update (standard app on display 2 -> 0) -> ALLOW!
run_case(
    "full_update",
    old_display_id=2,
    new_display_id=0,
    old_act_type=1,
    new_act_type=1,
    new_base_pkg=0x18,
    new_action=0x28,
    expect_skip=False,
)
# 8. Sparse update across display migration (display 2 -> 0) -> ALLOW!
run_case(
    "cross_display_migration",
    old_display_id=2,
    new_display_id=0,
    old_act_type=1,
    new_act_type=0,
    new_base_pkg=NONE_NICHE,
    new_action=NONE_NICHE,
    expect_skip=False,
)

print(f"TopTaskGuard ARM64 bridge Unicorn verification passed (8 cases, {len(template)} bytes <= 4096)")
