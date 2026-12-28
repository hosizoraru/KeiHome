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
OPTIONAL_ROLES = [
    ('SnappedUpdate', '_SnappedRawImage.updateRenderObject'),
    ('SnappedCreate', '_SnappedRawImage.createRenderObject'),
    ('SnappedRenderSet', '_RenderSnappedRawImage.image='),
    ('SnappedRenderDispose', '_RenderSnappedRawImage.dispose'),
]
ALL_ROLES = ROLES + OPTIONAL_ROLES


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
        if name == "RenderImage.dispose" and len(matches) > 1:
            matches = [m for m in matches if m[1] == 0x4c]
        if name == "_RenderSnappedRawImage.dispose" and len(matches) > 1:
            matches = [m for m in matches if m[1] == 0x38]
        if name == "Image.dispose" and len(matches) > 1:
            # Exclude unrelated Image classes by requiring a call from RenderImage.
            start, size = self.role("RenderImage.dispose")
            calls = {start + i * 4 + ((w << 6 & 0xffffffff) - (1 << 32 if w & 0x2000000 else 0)) // 16
                     for i, (w,) in enumerate(struct.iter_unpack("<I", self.read(start, size)))
                     if w & 0xfc000000 == 0x94000000}
            matches = [m for m in matches if m[0] in calls]
        assert len(matches) == 1, (name, matches)
        if name == "UninstallAppHelper._buildShortCutDoBoomAnim":
            # Anchor the 64-word guard window structurally when a spill-heavy
            # compiler moves the clone call out of the original prologue: locate
            # the unique `b.ne <anchor>` landing on `movn x17, #imm; ldr x2, [x29, x17]`
            # inside `[calls[0] - 0xfc, calls[0] - 0xd0]`.
            start, length = matches[0]
            clone, _ = self.role("Image.clone")
            words = struct.unpack("<" + "I" * (length // 4), self.read(start, length))
            calls = [i*4 for i, w in enumerate(words)
                     if w & 0xfc000000 == 0x94000000 and
                     start + i*4 + (((w & 0x3ffffff) ^ 0x2000000) - 0x2000000)*4 == clone]
            if calls and calls[0] >= 0x100:
                lo = max(0, calls[0] - 0xfc)
                hi = calls[0] - 0xd0
                anchors = []
                for off in range(lo, hi + 1, 4):
                    idx = off // 4
                    if (idx + 1 < len(words) and
                            (words[idx] & 0xffe0001f) == 0x92800011 and
                            words[idx + 1] == 0xf8716ba2):
                        for j in range(max(0, idx - 6), idx):
                            wj = words[j]
                            if (wj & 0xff00001f) == 0x54000001:
                                imm19 = (wj >> 5) & 0x7ffff
                                if imm19 & 0x40000:
                                    imm19 -= 0x80000
                                if j + imm19 == idx:
                                    anchors.append(off)
                                    break
                assert len(anchors) == 1 and anchors[0] + 0x100 <= length, (
                    self.path, hex(calls[0]), [hex(a) for a in anchors])
                return start + anchors[0], 0x100
        return matches[0]


def normalize(words, role, tail_indices=()):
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
    for tail_index in tail_indices:
        assert role == 'GuardedClone' and words[tail_index] & 0xfc000000 == 0x14000000
        out[tail_index] &= 0xfc000000
    if role == 'RawUpdate':
        assert words[15] & 0xffe0001f == 0xd2800011
        out[15] &= 0xffe0001f  # RenderImage CID independently tied to allocator
    if role == 'SnappedUpdate':
        assert words[14] & 0xffe0001f == 0xd2800011
        out[14] &= 0xffe0001f  # _RenderSnappedRawImage CID independently tied to allocator
    if role in ('RawUpdate', 'RawCreate'):
        for i in range(2, len(words) - 2):
            if (words[i] & 0xffe0001f == 0xd2800011
                    and words[i-2] & 0xfffffc1f == 0xf85ff001
                    and words[i-1] == 0xd34c7c21
                    and words[i+1] == 0xeb11003f
                    and words[i+2] & 0xff00001f == 0x54000000):
                out[i] &= 0xffe0001f  # Alignment devirtualized CID check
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
        roles_to_emit = list(ROLES)
        opt_present = [name in f.symbols for _, name in OPTIONAL_ROLES]
        assert all(opt_present) or not any(opt_present), (f.path, opt_present)
        if all(opt_present):
            roles_to_emit.extend(OPTIONAL_ROLES)
        for role, name in roles_to_emit:
            pc, size = f.role(name)
            if role == 'GuardedClone':
                size = 0x100
            assert 16 <= size <= 2048 and size % 4 == 0
            words = struct.unpack('<'+'I'*(size//4), f.read(pc, size))
            tail_index, tail_digest = 65535, bytes(32)
            tail_indices = []
            if role == 'GuardedClone':
                for i, word in enumerate(words):
                    if word & 0xfc000000 != 0x14000000:
                        continue
                    target = pc + i*4 + (((word & 0x3ffffff) ^ 0x2000000) - 0x2000000)*4
                    if pc <= target < pc + size:
                        continue
                    if tail_index != 65535:
                        # Every external tail branch must target the same verified helper.
                        assert target == previous_tail
                        tail_indices.append(i)
                        continue
                    previous_tail = target
                    tail_index = i
                    tail_indices.append(i)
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
            normalized = normalize(words, role, tail_indices)
            assert normalized[:2] == list(words[:2]), (role, 'prefix[0..1] must stay pool-independent')
            digest = hashlib.sha256(struct.pack('<'+'I'*len(words), *normalized)).digest()
            shape = (role, len(words), tuple(normalized[:4]), digest, tail_index, tail_digest)
            if shape not in patterns: patterns.append(shape)
            row['roles'][role] = {'rva': pc, 'size': size}
        evidence.append(row)
    order = {r: i for i, (r, _) in enumerate(ALL_ROLES)}
    lines = ['// SPDX-License-Identifier: Apache-2.0',
             '// Generated by scripts/tests/monet-image-recovery/generate_contracts.py.',
             '// Instruction families only; no launcher RVAs or whole-ELF allowlist.',
             'enum Role { '+', '.join('k'+r for r, _ in ALL_ROLES)+', kRoleCount };',
             f'constexpr unsigned kRequiredRoleCount = {len(ROLES)};',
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
