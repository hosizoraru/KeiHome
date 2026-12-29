# SPDX-License-Identifier: Apache-2.0
"""Run from the repository root with Unicorn and Android NDK LLVM tools on PATH."""

from pathlib import Path
import struct, sys
import unicorn as uc
from unicorn import arm64_const as arm

sys.path.insert(0, str(Path(__file__).resolve().parent))
from _common.ndk import load_asm_section

code, symbols = load_asm_section(
    "transition_blur.S", ".rodata.drawer_idle", lambda name: name.startswith("kh_idle_")
)
HEAP_HIGH = 0x74
HEAP_BASE = HEAP_HIGH << 32
X28_HEAP = (0xA5 << 32) | HEAP_HIGH
NULL_OBJ = HEAP_BASE + 0x20000
TRUE_OBJ = NULL_OBJ + 0x20
FALSE_OBJ = NULL_OBJ + 0x30
STATE_OBJ = HEAP_BASE + 0x24001
WIDGET_OBJ = HEAP_BASE + 0x25001
TAG_OBJ = HEAP_BASE + 0x26001
CACHE_OBJ = HEAP_BASE + 0x26501
FPCR_SENTINEL = 0x00400000
FPSR_SENTINEL = 0x00000002

vm = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
vm.mem_map(0x10000, 0x10000)
# Keep Dart heap exclusively in high >4 GiB memory so missing `x28, lsl #32` faults.
vm.mem_map(HEAP_BASE + 0x20000, 0x10000)
struct.pack_into("<Q", code, symbols["kh_idle_flag"], 0x12000)
struct.pack_into("<I", code, 0, 0x910082C2)
vm.mem_write(0x10000, bytes(code))
for tag, enabled, cid, expected in [
    (b"drawer_0_mamlIcon_com.app", 1, 94, FALSE_OBJ),
    (b"drawer_0_mamlIcon_com.app", 0, 94, TRUE_OBJ),
    (b"drawer_0_mamlIcon_com.app", 1, 95, TRUE_OBJ),
    (b"mamlIcon", 1, 94, TRUE_OBJ),
    (b"folder_icon", 1, 94, TRUE_OBJ),
    (b"drawer", 1, 94, TRUE_OBJ),
    (b"drawer_12_mamlIcon_pkg", 1, 94, FALSE_OBJ),
    (b"drawer_0123456789_mamlIcon_x", 1, 94, FALSE_OBJ),
    (b"drawer_01234567890_mamlIcon_x", 1, 94, TRUE_OBJ),
    (b"drawer_1_mamlIcon_", 1, 94, TRUE_OBJ),
    (b"drawer_x_mamlIcon_com.app", 1, 94, TRUE_OBJ),
    (b"drawer_1_mamlIconXcom.app", 1, 94, TRUE_OBJ),
    (b"recommend_mamlIcon_com.android.settings", 1, 94, FALSE_OBJ),
    (b"recommend_mamlIcon_com.android.settings", 0, 94, TRUE_OBJ),
    (b"recommend_mamlIcon_", 1, 94, TRUE_OBJ),
    (b"recommended_other_tag", 1, 94, TRUE_OBJ),
    (b"recommend_maml", 1, 94, TRUE_OBJ),
    (None, 1, 94, TRUE_OBJ),  # tag == NULL_OBJ
    (2, 1, 94, TRUE_OBJ),     # tag == untagged Smi
]:
    vm.mem_write(0x12000, struct.pack("<I", enabled))
    vm.mem_write(STATE_OBJ + 0x0B, struct.pack("<I", WIDGET_OBJ & 0xFFFFFFFF))
    if tag is None:
        tag_ptr = NULL_OBJ
    elif isinstance(tag, int):
        tag_ptr = tag
    else:
        tag_ptr = TAG_OBJ
        vm.mem_write(TAG_OBJ - 1, struct.pack("<QQ", cid << 12, len(tag) * 2) + tag)
    vm.mem_write(WIDGET_OBJ + 0x23, struct.pack("<I", tag_ptr & 0xFFFFFFFF))
    # A different global key must never influence a drawer or regular tag.
    vm.mem_write(WIDGET_OBJ + 0x63, struct.pack("<I", CACHE_OBJ & 0xFFFFFFFF))
    cache = b"drawer_1_mamlIcon_com.app"
    vm.mem_write(CACHE_OBJ - 1, struct.pack("<QQ", 94 << 12, len(cache) * 2) + cache)
    vm.reg_write(arm.UC_ARM64_REG_X1, STATE_OBJ)
    vm.reg_write(arm.UC_ARM64_REG_X15, 0x17000)
    vm.reg_write(arm.UC_ARM64_REG_X22, NULL_OBJ)
    vm.reg_write(arm.UC_ARM64_REG_X28, X28_HEAP)
    vm.reg_write(arm.UC_ARM64_REG_NZCV, 0xB0000000)
    vm.reg_write(arm.UC_ARM64_REG_FPCR, FPCR_SENTINEL)
    vm.reg_write(arm.UC_ARM64_REG_FPSR, FPSR_SENTINEL)
    vm.emu_start(0x10000, 0x10000 + symbols["kh_idle_back"], count=200)
    assert vm.reg_read(arm.UC_ARM64_REG_PC) == 0x10000 + symbols["kh_idle_back"]
    assert vm.reg_read(arm.UC_ARM64_REG_X2) == expected
    assert vm.reg_read(arm.UC_ARM64_REG_X15) == 0x17000
    assert vm.reg_read(arm.UC_ARM64_REG_X22) == NULL_OBJ
    assert vm.reg_read(arm.UC_ARM64_REG_X28) == X28_HEAP
    assert vm.reg_read(arm.UC_ARM64_REG_NZCV) == 0xB0000000
    assert vm.reg_read(arm.UC_ARM64_REG_FPCR) == FPCR_SENTINEL
    assert vm.reg_read(arm.UC_ARM64_REG_FPSR) == FPSR_SENTINEL
print("Drawer stub passed")
