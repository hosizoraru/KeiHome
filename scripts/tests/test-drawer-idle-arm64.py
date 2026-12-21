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
vm = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
vm.mem_map(0x10000, 0x10000)
struct.pack_into("<Q", code, symbols["kh_idle_flag"], 0x12000)
struct.pack_into("<I", code, 0, 0x910082C2)
vm.mem_write(0x10000, bytes(code))
for tag, enabled, cid, expected in [
    (b"drawer_0_mamlIcon_com.app", 1, 94, 48),
    (b"drawer_0_mamlIcon_com.app", 0, 94, 32),
    (b"drawer_0_mamlIcon_com.app", 1, 95, 32),
    (b"mamlIcon", 1, 94, 32),
    (b"folder_icon", 1, 94, 32),
    (b"drawer", 1, 94, 32),
    (b"drawer_12_mamlIcon_pkg", 1, 94, 48),
    (b"drawer_0123456789_mamlIcon_x", 1, 94, 48),
    (b"drawer_01234567890_mamlIcon_x", 1, 94, 32),
    (b"drawer_1_mamlIcon_", 1, 94, 32),
    (b"drawer_x_mamlIcon_com.app", 1, 94, 32),
    (b"drawer_1_mamlIconXcom.app", 1, 94, 32),
    (b"recommend_mamlIcon_com.android.settings", 1, 94, 48),
    (b"recommend_mamlIcon_com.android.settings", 0, 94, 32),
    (b"recommend_mamlIcon_", 1, 94, 32),
    (b"recommended_other_tag", 1, 94, 32),
    (b"recommend_maml", 1, 94, 32),
]:
    vm.mem_write(0x12000, struct.pack("<I", enabled))
    vm.mem_write(0x1400C, struct.pack("<I", 0x15001))
    vm.mem_write(0x15024, struct.pack("<I", 0x16001))
    # A different global key must never influence a drawer or regular tag.
    vm.mem_write(0x15064, struct.pack("<I", 0x16501))
    cache = b"drawer_1_mamlIcon_com.app"
    vm.mem_write(0x16500, struct.pack("<QQ", 94 << 12, len(cache) * 2) + cache)
    vm.mem_write(0x16000, struct.pack("<QQ", cid << 12, len(tag) * 2) + tag)
    vm.reg_write(arm.UC_ARM64_REG_X1, 0x14001)
    vm.reg_write(arm.UC_ARM64_REG_X15, 0x17000)
    vm.reg_write(arm.UC_ARM64_REG_NZCV, 0xB0000000)
    vm.emu_start(0x10000, 0x10000 + symbols["kh_idle_back"], count=200)
    assert vm.reg_read(arm.UC_ARM64_REG_PC) == 0x10000 + symbols["kh_idle_back"]
    assert vm.reg_read(arm.UC_ARM64_REG_X2) == expected
    assert vm.reg_read(arm.UC_ARM64_REG_X15) == 0x17000
    assert vm.reg_read(arm.UC_ARM64_REG_NZCV) == 0xB0000000
print("Drawer stub passed")
