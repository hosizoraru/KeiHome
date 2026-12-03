#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Offline structural contracts; symbols are an oracle, never a runtime lookup."""
import argparse
import hashlib
import io
import json
import lzma
from pathlib import Path
import struct
import sys
sys.dont_write_bytecode = True
from elftools.elf.elffile import ELFFile

ROLES = [('Clone', 'Image.clone'), ('Dispose', 'Image.dispose'),
         ('RawUpdate', 'RawImage.updateRenderObject'), ('RawCreate', 'RawImage.createRenderObject'),
         ('RenderSet', 'RenderImage.image='), ('RenderDispose', 'RenderImage.dispose'),
         ('GuardedClone', 'UninstallAppHelper._buildShortCutDoBoomAnim')]


class Fixture:
    def __init__(self, path):
        self.path = Path(path).resolve()
        self.data = self.path.read_bytes()
        self.elf = ELFFile(io.BytesIO(self.data))
        assert self.elf['e_machine'] == 'EM_AARCH64'
        self.segments = [(s['p_vaddr'], s.data()) for s in self.elf.iter_segments()
                         if s['p_type'] == 'PT_LOAD']
        debug = ELFFile(io.BytesIO(lzma.decompress(self.elf.get_section_by_name('.gnu_debugdata').data())))
        self.symbols = {}
        for s in debug.get_section_by_name('.symtab').iter_symbols():
            if s['st_size']:
                self.symbols.setdefault(s.name, []).append((s['st_value'], s['st_size']))

    def read(self, pc, size):
        for start, data in self.segments:
            if start <= pc and pc + size <= start + len(data):
                return data[pc-start:pc-start+size]
        raise ValueError(f'unmapped {pc:x}+{size:x}')

    def role(self, name):
        matches = self.symbols[name]
        assert len(matches) == 1, (name, matches)
        return matches[0]


def normalize(words, role, tail_index=65535):
    out = list(words)
    for i, w in enumerate(words):
        if w & 0xfc000000 == 0x94000000:
            out[i] = w & 0xfc000000
        if w & 0xffc003e0 == 0x91400360 and i + 1 < len(words):
            nxt = words[i+1]
            if nxt & 0xffc003e0 == 0xf9400000 | (w & 31) << 5:
                out[i] = w & ~0x003ffc00
                out[i+1] = nxt & ~0x003ffc00
        if w & 0xffc003e0 == 0xf9400360 and (w >> 10 & 4095)*8 >= 256:
            out[i] = w & ~0x003ffc00
    for i in range(len(words) - 2):
        reg = words[i] & 31
        if (reg not in (27, 31) and
            words[i] & 0xffc003ff == (0x91400360 | reg) and
            words[i+1] & 0xffc07fff == (0xa940141e | reg << 5) and
            words[i+2] == 0xd63f03c0):
            out[i] = words[i] & ~0x003ffc00
            out[i+1] = words[i+1] & 0xffc07fff
        if (i+3 < len(words) and reg not in (27, 31) and
            words[i] & 0xffc003ff == 0x91400360 | reg and
            words[i+1] & 0xffc003ff == 0x91000000 | reg << 5 | reg and
            words[i+2] == 0xa940141e | reg << 5 and
            words[i+3] == 0xd63f03c0):
            out[i] = words[i] & ~0x003ffc00
            out[i+1] = words[i+1] & ~0x003ffc00
    if tail_index != 65535:
        assert role == 'GuardedClone' and words[tail_index] & 0xfc000000 == 0x14000000
        out[tail_index] &= 0xfc000000
    if role == 'RawUpdate':
        assert words[15] & 0xffe0001f == 0xd2800011
        out[15] &= 0xffe0001f  # RenderImage CID independently tied to allocator
    if role == 'GuardedClone':
        checks = [i for i in range(2, len(words)-2)
                  if words[i] & 0xffe0001f == 0xd2800011
                  and words[i-2:i] == (0xf85ff004, 0xd34c7c84)
                  and words[i+1] == 0xeb11009f
                  and words[i+2] & 0xff00001f == 0x54000000]
        assert len(checks) == 1, 'review Image CID comparison'
        out[checks[0]] &= 0xffe0001f  # Image CID tied to clone allocator and cast
    return out


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--library', type=Path, action='append', required=True)
    p.add_argument('--output', type=Path, required=True)
    p.add_argument('--evidence', type=Path, required=True)
    a = p.parse_args()
    patterns, evidence = [], []
    for path in a.library:
        f = Fixture(path)
        row = {'library': str(f.path), 'sha256': hashlib.sha256(f.data).hexdigest(), 'roles': {}}
        for role, name in ROLES:
            pc, size = f.role(name)
            if role == 'GuardedClone': size = 0x100
            assert 16 <= size <= 2048 and size % 4 == 0
            words = struct.unpack('<'+'I'*(size//4), f.read(pc, size))
            tail_index, tail_digest = 65535, bytes(32)
            if role == 'GuardedClone':
                for i, word in enumerate(words):
                    if word & 0xfc000000 != 0x14000000:
                        continue
                    target = pc + i*4 + (((word & 0x3ffffff) ^ 0x2000000) - 0x2000000)*4
                    if pc <= target < pc + size:
                        continue
                    assert tail_index == 65535, 'review multiple external clone-prefix tails'
                    tail_index = i
                    tail = f.read(target, 32)
                    for op in struct.unpack('<8I', tail):
                        assert not (
                            op & 0x7c000000 == 0x14000000 or
                            op & 0xff000010 == 0x54000000 or
                            op & 0x7e000000 in (0x34000000, 0x36000000) or
                            op & 0x1f000000 == 0x10000000 or
                            op & 0x3b000000 == 0x18000000
                        ), 'review position-dependent clone-return prefix'
                    tail_digest = hashlib.sha256(tail).digest()
            normalized = normalize(words, role, tail_index)
            digest = hashlib.sha256(struct.pack('<'+'I'*len(words), *normalized)).digest()
            shape = (role, len(words), tuple(normalized[:4]), digest, tail_index, tail_digest)
            if shape not in patterns: patterns.append(shape)
            row['roles'][role] = {'rva': pc, 'size': size}
        evidence.append(row)
    order = {r: i for i, (r, _) in enumerate(ROLES)}
    lines = ['// SPDX-License-Identifier: Apache-2.0',
             '// Generated by scripts/tests/monet-image-recovery/generate_contracts.py.',
             '// Instruction families only; no launcher RVAs or whole-ELF allowlist.',
             'enum Role { '+', '.join('k'+r for r, _ in ROLES)+', kRoleCount };',
             'constexpr Pattern kPatterns[] = {']
    for role, count, prefix, digest, tail_index, tail_digest in sorted(patterns, key=lambda x: (order[x[0]], x[1], x[3], x[4], x[5])):
        lines.append('    {k%s, %d, {%s},\n     {%s}, %d, {%s}},' % (role, count,
            ', '.join(f'0x{w:08x}u' for w in prefix), ', '.join(f'0x{b:02x}' for b in digest),
            tail_index, ', '.join(f'0x{b:02x}' for b in tail_digest)))
    lines.append('};\n')
    a.output.write_text('\n'.join(lines))
    a.evidence.write_text(json.dumps(evidence, indent=2)+'\n')
    print(f'{len(patterns)} recovery shapes across {len(evidence)} external ELFs')


if __name__ == '__main__': main()
