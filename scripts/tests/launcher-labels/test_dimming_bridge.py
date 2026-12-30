#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Exercise linked ARM64 foreground, widget and mounted refresh bridges."""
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


def exercise(image, name, enabled, color, expected, allocation, *,
             full=False, overflow=False, tag=COLOR_TAG):
    template, symbols = image
    role, register, slot, resume = {
        'label_color': ('title', reg.UC_ARM64_REG_X1, -40, 176),
        'badge_text': ('digit', reg.UC_ARM64_REG_X0, -48, 184),
        'badge_background': ('background', reg.UC_ARM64_REG_X0, -32, 192),
        'badge_text_stateful': ('stateful_digit', reg.UC_ARM64_REG_X0, 0, 184),
        'badge_background_stateful': ('stateful_background', reg.UC_ARM64_REG_X2, -16, 192),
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
    start_top = 0xffffffffffffffe0 if overflow else TOP
    put(THREAD + 96, start_top)
    put(THREAD + 104, 0xffffffffffffffff if overflow else TOP + (16 if full else 256))
    def pack(tag, rgb):
        return struct.pack('<QddddII', tag, 0.75, *rgb, 0x4001, 0x1001)
    u.mem_write(SOURCE, pack(tag, color))
    style = DATA + 0x6000
    registers = {reg.UC_ARM64_REG_X9: 11, reg.UC_ARM64_REG_X10: 22,
                 reg.UC_ARM64_REG_X15: FRAME - 0x200, reg.UC_ARM64_REG_X22: 0x1001,
                 reg.UC_ARM64_REG_X26: THREAD, reg.UC_ARM64_REG_X29: FRAME,
                 reg.UC_ARM64_REG_Q30: 0x321234567890abcd, reg.UC_ARM64_REG_Q31: 0x7fff12345678,
                 reg.UC_ARM64_REG_NZCV: 0xb0000000}
    if slot == 0:
        registers[reg.UC_ARM64_REG_X1] = style + 1
    for r, value in registers.items():
        u.reg_write(r, value)
    u.reg_write(register, SOURCE + 1)
    u.emu_start(symbols['kh_dim_' + name], END, count=120)
    assert u.reg_read(reg.UC_ARM64_REG_PC) == END
    assert all(u.reg_read(r) == value for r, value in registers.items())
    assert get(THREAD + 96) == start_top + allocation
    dest = TOP if allocation else SOURCE
    if slot == 0:
        stored = struct.unpack('<I', bytes(u.mem_read(style + 12, 4)))[0]
        assert u.reg_read(register) == dest + 1
        assert stored == ((dest + 1) & 0xffffffff)
    else:
        assert u.reg_read(register) == get(FRAME + slot) == dest + 1
    assert bytes(u.mem_read(dest, 48)) == pack(tag, expected)
    if role != 'digit':
        assert bytes(u.mem_read(SOURCE, 48)) == pack(tag, color)


POOL, FT = DATA + 0x6000, DATA + 0x7000
NULL, SENTINEL = 0x1001, 0x2001


class Bridge:
    def __init__(self, image):
        template, self.symbols = image
        self.u = Uc(UC_ARCH_ARM64, UC_MODE_ARM)
        self.u.mem_map(CODE, 0x4000)
        self.u.mem_map(DATA, 0x8000)
        self.u.mem_write(CODE, template)
        self.config = self.symbols['kh_icon_dim_config']
        self.put(POOL + 0x40, SENTINEL)
        self.regs(x22=NULL, x26=THREAD, x27=POOL, x29=FRAME)

    def regs(self, **values):
        for name, value in values.items():
            self.u.reg_write(getattr(reg, 'UC_ARM64_REG_' + name.upper()), value)

    def x(self, number):
        return self.u.reg_read(getattr(reg, f'UC_ARM64_REG_X{number}'))

    def put(self, addr, value, size=8):
        self.u.mem_write(addr, value.to_bytes(size, 'little'))

    def get(self, addr, size=8):
        return int.from_bytes(self.u.mem_read(addr, size), 'little')

    def run(self, name, stop=END):
        self.u.emu_start(self.symbols['kh_icon_dim_' + name], stop, count=256)
        assert self.u.reg_read(reg.UC_ARM64_REG_PC) == stop


def big(image):
    alpha = 0x3fd0000000000000
    for enabled, bits, room, child in (
            (1, alpha, 256, SOURCE+1), (0, alpha, 256, SOURCE+1),
            (1, 0, 256, SOURCE+1), (1, alpha, 32, SOURCE+1),
            (1, alpha, 256, NULL), (1, alpha, 256, SENTINEL)):
        b = Bridge(image)
        for i, value in enumerate((ENABLE, ENABLE+8, COLOR_TAG, 0x1268, 0x2268, 8, 16)):
            b.put(b.config + i*8, value)
        for addr, value in ((ENABLE, enabled), (ENABLE+8, bits), (THREAD+96, TOP),
                            (THREAD+104, TOP+room), (POOL+8, 0x4001), (POOL+16, 0x5001),
                            (FRAME, FRAME+64), (FRAME+8, END)):
            b.put(addr, value)
        b.regs(x0=child, x19=19, x20=20, x21=21, x23=23, x24=24, x25=25, x28=28)
        saved = [b.x(i) for i in range(19, 29)]
        b.run('big')
        assert [b.x(i) for i in range(19, 29)] == saved
        assert (b.x(15), b.x(29), b.x(30)) == (FRAME+16, FRAME+64, END)
        if enabled and bits and room > 112 and child == SOURCE+1:
            assert b.x(0) == TOP+81 and b.get(THREAD+96) == TOP+112
            assert b.get(TOP) == COLOR_TAG and b.get(TOP+8) == bits
            assert b.get(TOP+40, 4) == 0x4001 and b.get(TOP+60, 4) == 0x5001
            assert b.get(TOP+56, 4) == TOP+1
            assert b.get(TOP+92, 4) == child and b.get(TOP+96, 4) == TOP+49
        else:
            assert b.x(0) == child and b.get(THREAD+96) == TOP


def mounted(image):
    heap_hi = 0x70
    heap = heap_hi << 32
    b = Bridge(image)
    b.u.mem_map(heap + DATA, 0x8000)
    hnull, hsent = heap + DATA + 0x101, heap + DATA + 0x201
    b.put(POOL + 0x40, hsent)
    b.regs(x22=hnull, x28=heap_hi)
    done, back = 'refresh_phase1_done', 'refresh_loop_back'
    iterator, active, data = heap + TOP + 1, heap + TOP + 129, heap + TOP + 257
    one, two, other = heap + SOURCE + 1, heap + SOURCE + 65, heap + SOURCE + 129
    for off, value in ((112, 0x80), (200, 0x88), (208, END+0x134), (216, END+0xec),
                       (224, END+0x314), (232, END+0x440)):
        b.put(b.config+off, value)
    for addr, value in ((THREAD+0x78, FT), (FT+0x88, active), (POOL+0x80, one),
                        (FRAME-0x88, active), (FRAME-0x90, data), (FRAME-0x98, iterator),
                        (FRAME-0xa0, 7), (FRAME-0xc0, 0xdeadbeef), (FRAME-0xc8, hnull),
                        (iterator+0x17, 0x100000003)):
        b.put(addr, value)
    b.regs(x4=iterator, x7=0xdead, nzcv=0x80000000)
    b.run(done, END+0x134)
    b.run(back, END+0xec)
    b.regs(nzcv=0)
    b.put(active+0xf, data & 0xffffffff, 4)
    for slot, valid, invalid in (
            (FT+0x88, active, (0, 42, hnull, hsent)),
            (active+0x13, 2, (0, 1, 0xfffffffe)),
            (active+0xf, data & 0xffffffff, (0, 42, hnull & 0xffffffff, hsent & 0xffffffff)),
            (data+0xb, 2, (0, 1, 0xfffffffe))):
        size = 8 if slot == FT+0x88 else 4
        for bad in invalid:
            b.put(slot, bad, size)
            b.regs(nzcv=0)
            b.run(done, END+0x440)
            assert b.get(FRAME-0x88) == active and b.get(iterator+0x17) == 0x100000003
        b.put(slot, valid, size)

    for obj, cid in ((one, 90), (two, 91), (other, 92)):
        b.put(obj-1, cid << 12)
    tags = [data, 42, hnull, hsent, other, one, two]
    b.put(active+0x13, (len(tags)+1)*2, 4)
    b.put(data+0xb, len(tags)*2, 4)
    for i, elem in enumerate(tags + [one]):
        b.put(data+0xf+4*i, elem & 0xffffffff, 4)

    # Non-heap / null / sentinel icon_id_pp must safely bail to folders without dereference.
    for bad_pp in (0, 42, hnull, hsent):
        b.put(POOL+0x80, bad_pp)
        b.put(FRAME-0x88, active)
        b.regs(x4=iterator, x7=0xdead, nzcv=0)
        b.run(done, END+0x440)
        assert b.x(4) == iterator and b.x(7) == b.get(FRAME-0xa0) == 7
    b.put(POOL+0x80, one)
    b.put(FRAME-0x88, active)
    b.put(FRAME-0xc0, 0xdeadbeef)

    b.regs(x4=iterator, x7=0xdead, nzcv=0)
    b.run(done, END+0x314)

    def check(tag, count, index):
        assert [b.get(FRAME-off) for off in (0x88, 0x90, 0x98, 0xc0, 0xc8)] == [hnull, data, iterator, hnull, tag]
        assert b.get(FRAME-0xb8) == len(tags) and b.get(FRAME-0xa0) == b.x(7) == count
        assert b.get(iterator+0x17) == index and b.get(iterator+0x1f, 4) == (hnull & 0xffffffff)
        assert b.x(10) == tag

    check(one, 7, 6)
    # Simulate a moving GC and the launcher's register reloads after notification.
    old = data
    data += 256
    b.u.mem_write(data-1, bytes(b.u.mem_read(old-1, 64)))
    b.put(old+0xf+24, hnull & 0xffffffff, 4)
    b.put(FRAME-0x90, data)
    b.regs(x1=len(tags), x2=iterator, x4=0, x7=8)
    b.run(back, END+0x314)
    check(two, 8, 7)
    b.regs(x1=len(tags), x2=iterator, x4=0, x7=9)
    b.run(back, END+0x440)
    assert b.x(4) == iterator and b.x(7) == b.get(FRAME-0xa0) == 9


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('library', type=Path, help='Unstripped linked arm64 library')
    image = load(parser.parse_args().library)
    bright, dark = (1., 0.5, 0.25), (0.25, 0.125, 0.25)
    scaled = tuple(component * 0.875 for component in bright)
    for name in ('label_color', 'badge_text', 'badge_background',
                 'badge_text_stateful', 'badge_background_stateful'):
        exercise(image, name, False, bright, bright, 0)
        exercise(image, name, True, bright, scaled, 0 if name == 'badge_text' else 48)
        if name != 'badge_text':
            exercise(image, name, True, bright, bright, 0, full=True)
            exercise(image, name, True, bright, bright, 0, overflow=True)
            exercise(image, name, True, bright, bright, 0, tag=COLOR_TAG + 0x1000)
    exercise(image, 'label_color', True, dark, dark, 0)
    print('Passed color, alpha, allocation, overflow, register, stack and fallback checks for all five stores')
    big(image)
    mounted(image)
    print('Passed big widget and mounted refresh checks')
