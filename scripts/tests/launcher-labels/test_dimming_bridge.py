#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Exercise the linked phone label/badge color stores and account for Dart allocations."""
import argparse
from pathlib import Path
import struct

from elftools.elf.elffile import ELFFile
from unicorn import Uc, UC_ARCH_ARM64, UC_MODE_ARM
from unicorn import arm64_const as reg

CODE, DATA = 0x100000, 0x200000
THREAD, SOURCE, TOP, FRAME, ENABLE = [DATA + step * 0x1000 for step in range(1, 6)]
END = CODE + 0x2000
COLOR_TAG = (0x543 << 12) | 0x368


def load(path):
    with path.open('rb') as stream:
        elf = ELFFile(stream)
        symbols = {s.name: s['st_value'] for s in elf.get_section_by_name('.symtab').iter_symbols()}
        text = elf.get_section_by_name('.text')
        start, end = symbols['kh_icon_dim_template'], symbols['kh_icon_dim_end']
        contents = text.data()[start - text['sh_addr']:end - text['sh_addr']]
        return contents, {key: CODE + value - start for key, value in symbols.items() if start <= value < end}


def exercise(image, name, enabled, color, expected, allocation, *, full=False, tag=COLOR_TAG):
    template, symbols = image
    role, register, slot, resume = {
        'label_color': ('title', reg.UC_ARM64_REG_X1, -40, 176),
        'badge_text': ('digit', reg.UC_ARM64_REG_X0, -48, 184),
        'badge_background': ('background', reg.UC_ARM64_REG_X0, -32, 192),
    }[name]
    u = Uc(UC_ARCH_ARM64, UC_MODE_ARM)
    u.mem_map(CODE, 0x4000)
    u.mem_map(DATA, 0x8000)
    u.mem_write(CODE, template)
    def put(address, value):
        u.mem_write(address, struct.pack('<Q', value))
    def get(address):
        return struct.unpack('<Q', bytes(u.mem_read(address, 8)))[0]
    config = symbols['kh_icon_dim_config']
    for offset, value in [(16, COLOR_TAG), (168, ENABLE), (resume, END)]:
        put(config + offset, value)
    put(ENABLE, int(enabled))
    put(THREAD + 96, TOP)
    put(THREAD + 104, TOP + (16 if full else 256))
    def pack(tag, rgb):
        return struct.pack('<QddddII', tag, 0.75, *rgb, 0x4001, 0x1001)
    u.mem_write(SOURCE, pack(tag, color))
    registers = {reg.UC_ARM64_REG_X9: 11, reg.UC_ARM64_REG_X10: 22,
                 reg.UC_ARM64_REG_X15: FRAME - 0x200, reg.UC_ARM64_REG_X22: 0x1001,
                 reg.UC_ARM64_REG_X26: THREAD, reg.UC_ARM64_REG_X29: FRAME,
                 reg.UC_ARM64_REG_Q30: 0x321234567890abcd, reg.UC_ARM64_REG_Q31: 0x7fff12345678,
                 reg.UC_ARM64_REG_NZCV: 0xb0000000}
    for r, value in registers.items():
        u.reg_write(r, value)
    u.reg_write(register, SOURCE + 1)
    u.emu_start(symbols['kh_dim_' + name], END, count=120)
    assert u.reg_read(reg.UC_ARM64_REG_PC) == END
    assert all(u.reg_read(r) == value for r, value in registers.items())
    assert get(THREAD + 96) == TOP + allocation
    dest = TOP if allocation else SOURCE
    assert u.reg_read(register) == get(FRAME + slot) == dest + 1
    assert bytes(u.mem_read(dest, 48)) == pack(tag, expected)
    if role != 'digit':
        assert bytes(u.mem_read(SOURCE, 48)) == pack(tag, color)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('library', type=Path, help='Unstripped linked arm64 library')
    image = load(parser.parse_args().library)
    bright, dark = (1., 0.5, 0.25), (0.25, 0.125, 0.25)
    scaled = tuple(component * 0.875 for component in bright)
    for name in ('label_color', 'badge_text', 'badge_background'):
        exercise(image, name, False, bright, bright, 0)
        exercise(image, name, True, bright, scaled, 0 if name == 'badge_text' else 48)
        if name != 'badge_text':
            exercise(image, name, True, bright, bright, 0, full=True)
            exercise(image, name, True, bright, bright, 0, tag=COLOR_TAG + 0x1000)
    exercise(image, 'label_color', True, dark, dark, 0)
    print('Passed color, alpha, allocation, register, stack and fallback checks for all three stores')
