#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Unicorn ARM64 verification for top_task_guard_bridge.S + release APK parity."""

from pathlib import Path
import hashlib
import struct
import subprocess
import tempfile
import zipfile
import unicorn as uc
from unicorn import arm64_const as arm

NDK_BIN = Path("/Users/voyager/Library/Android/sdk/ndk/30.0.16248370/toolchains/llvm/prebuilt/darwin-x86_64/bin")
LLVM_NM = str(NDK_BIN / "llvm-nm") if (NDK_BIN / "llvm-nm").exists() else "llvm-nm"
LLVM_OBJCOPY = str(NDK_BIN / "llvm-objcopy") if (NDK_BIN / "llvm-objcopy").exists() else "llvm-objcopy"

obj = max(
    Path("app/.cxx").rglob("top_task_guard_bridge.S.o"),
    key=lambda p: p.stat().st_mtime,
)
symbols = {
    s.split()[2]: int(s.split()[0], 16)
    for s in subprocess.check_output([LLVM_NM, str(obj)], text=True).splitlines()
    if " kh_top_task_guard_" in s
}

with tempfile.TemporaryDirectory() as tmp:
    raw = Path(tmp) / "stub"
    subprocess.run(
        [
            LLVM_OBJCOPY,
            "--dump-section",
            f".rodata.top_task_guard={raw}",
            str(obj),
            str(Path(tmp) / "copy"),
        ],
        check=True,
    )
    template = raw.read_bytes()

assert 0 < len(template) <= 4096, f"top_task_guard_bridge size out of range: {len(template)}"

release_apks = sorted(
    Path("app/build/outputs/apk/release").glob("*.apk"),
    key=lambda p: p.stat().st_mtime,
)
if release_apks:
    apk_path = release_apks[-1]
    with zipfile.ZipFile(apk_path) as zf:
        so_bytes = zf.read("lib/arm64-v8a/libkeihome_hyos_lsp.so")
    assert template in so_bytes, f"template bytes missing from {apk_path.name}"
    print(
        f"APK parity OK: {apk_path.name} contains exact .rodata.top_task_guard "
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
):
    # Populate old_entry (80 B) and new_entry (80 B).
    vm.mem_write(OLD_ENTRY, b"\x00" * 0x50)
    vm.mem_write(NEW_ENTRY, b"\x00" * 0x50)
    vm.mem_write(OLD_ENTRY + 0x3C, struct.pack("<I", old_display_id))
    vm.mem_write(OLD_ENTRY + 0x40, struct.pack("<I", old_act_type))
    vm.mem_write(NEW_ENTRY + 0x00, struct.pack("<Q", new_base_pkg))
    vm.mem_write(NEW_ENTRY + 0x18, struct.pack("<Q", new_action))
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
    old_act_type=1,
    new_act_type=1,
    new_base_pkg=0x18,
    new_action=0x28,
    expect_skip=False,
)

print(f"TopTaskGuard ARM64 bridge Unicorn verification passed (7 cases, {len(template)} bytes <= 4096)")
