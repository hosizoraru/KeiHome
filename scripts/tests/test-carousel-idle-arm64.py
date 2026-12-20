#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Run from the repository root with Unicorn and Android NDK LLVM tools on PATH."""

from pathlib import Path
import struct, subprocess, tempfile
import unicorn as uc
from unicorn import arm64_const as arm

obj = max(
    Path("app/.cxx").rglob("carousel_idle.S.o"), key=lambda p: p.stat().st_mtime
)
symbols = {
    s.split()[2]: int(s.split()[0], 16)
    for s in subprocess.check_output(["llvm-nm", str(obj)], text=True).splitlines()
    if " kh_card_" in s
}
with tempfile.TemporaryDirectory() as tmp:
    raw = Path(tmp) / "stub"
    subprocess.run(
        [
            "llvm-objcopy",
            "--dump-section",
            f".rodata.carousel_idle={raw}",
            str(obj),
            str(Path(tmp) / "copy"),
        ],
        check=True,
    )
    code = bytearray(raw.read_bytes())
vm = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
vm.mem_map(0x10000, 0x20000)
pack = struct.pack
for name, address in [("flag", 0x12000), ("cells", 0x13000)]:
    struct.pack_into("<Q", code, symbols["kh_card_" + name], address)
vm.mem_write(0x10000, bytes(code))
null, state, widget, controller, pair = 0x14001, 0x15001, 0x16001, 0x17001, 0x18001
parent, model, context, front = 0x19001, 0x1A001, 0x1B001, null + 32
fp = 0x22000


def write(obj, offset, value, fmt="<I"):
    vm.mem_write(obj + offset, pack(fmt, value))


def run(entry, expected, x0=front):
    registers = {
        0: x0, 1: context, 2: model, 14: 0xDEAD, 15: fp - 24, 16: 11, 17: 12,
        22: null, 28: 0, 29: fp, 30: 0xBAD,
    }
    for key, value in registers.items():
        vm.reg_write(getattr(arm, f"UC_ARM64_REG_X{key}"), value)
    flags = 0xB0000000
    vm.reg_write(arm.UC_ARM64_REG_NZCV, flags)
    start, end = (0x10000 + symbols["kh_card_" + n] for n in (entry, expected))
    vm.emu_start(start, end, count=512)
    assert vm.reg_read(arm.UC_ARM64_REG_PC) == end, (entry, expected)
    assert vm.reg_read(arm.UC_ARM64_REG_NZCV) == flags
    if entry == "prepare":
        registers[1] = model
    elif expected == "page":
        registers[1] = 12
    elif expected == "resume":
        registers[1] = x0
    elif expected == "return":
        registers[15] = fp
    elif entry == "drag":
        registers[2] = front
    for key, value in registers.items():
        assert vm.reg_read(getattr(arm, f"UC_ARM64_REG_X{key}")) == value, (entry, key)


write(fp, -8, state, "<Q")
write(state, 11, widget)
write(widget, 11, controller)
write(controller, 0x73, pair)
write(pair, 7, parent)
write(pair, 11, null)
write(parent, 0x2F, 12, "<q")
write(model, 0x143, 2 * 10000002)
write(context, 0x17, model)
write(model, 0x2F, 42, "<q")
write(0x12000, 0, 1)
run("eager", "resume")
for primary in (parent, null):
    write(pair, 11, primary)
    write(widget, 11, controller)
    run("prepare", "prepared")
    write(widget, 11, model)
    run("visible", "page")
    run("eager", "skip")
    run("visible", "return", null + 48)
    write(0x12000, 0, 0)
    run("visible", "return")
    run("eager", "resume")
    write(0x12000, 0, 1)
    for other in (0, 1, null, 0xFFFFFFFE, 2 * 10000066):
        write(model, 0x143, other)
        run("visible", "return")
        run("eager", "resume")
    write(model, 0x143, 2 * 10000002)
    run("drag", "dragged")
    run("visible", "return")
    run("eager", "resume")
write(widget, 11, controller)
run("prepare", "prepared")
write(parent, 0x2F, -1, "<q")
run("prepare", "prepared")
run("eager", "resume")
write(controller, 0x73, null)
run("prepare", "prepared")
run("eager", "resume")
assert vm.mem_read(model + 0x2F, 8) == pack("<q", 42)
# Exercise the single-item host. Put the +7 field at the end of mapped
# memory. Reading the optional +11 field would fault, even if discarded.
write(0x10000, symbols["kh_card_single"], 1)
single = 0x30000 - 11
write(parent, 0x2F, 12, "<q")
write(controller, 0x57, single)
write(single, 7, parent)
run("prepare", "prepared")
write(widget, 11, model)
run("visible", "page")
run("eager", "skip")
run("drag", "dragged")
run("eager", "resume")
write(widget, 11, controller)
write(single, 7, null)
run("prepare", "prepared")
run("eager", "resume")
# Exercise the Home 1383 shifted MamlWidgetInfoModel local-id offset (0x147).
write(0x10000, symbols["kh_card_single"], 0)
write(0x10000, symbols["kh_card_id_offset"], 0x147)
write(controller, 0x73, pair)
write(pair, 7, parent)
write(pair, 11, parent)
write(model, 0x143, 0)
write(model, 0x147, 2 * 10000005)
write(widget, 11, controller)
run("prepare", "prepared")
write(widget, 11, model)
run("visible", "page")
run("eager", "skip")
run("drag", "dragged")
run("eager", "resume")
print("Carousel idle ARM64 paths passed")
