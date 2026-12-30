#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Generate bounded instruction contracts from external, independently decoded ELFs.

Symbols are an offline audit oracle only. The generated runtime data contains no
ELF identity, symbol names, absolute addresses, RVAs or extracted function bodies.
The resolver scans executable mappings and decodes every relevant branch target.
"""
import argparse
import hashlib
import json
from pathlib import Path
import struct
import sys
sys.dont_write_bytecode = True
from elf_reader import Elf

# Function-relative spans for the reviewed ABI, not image offsets. Most complete
# function sizes come from the independent debug symbol file. Anonymous closure
# entry offsets are cross-checked by the complete emitted contract and callers.
ROLES = [
    ('Has', 'ShortcutIconGetxController._hasMonochromeLayer'),
    ('Should', 'ShortcutIconGetxController.shouldUseMonochrome'),
    ('Update', 'ShortcutIconGetxController._updateMonochromeState'),
    ('Resource', 'Resources.getMonochromeResId'),
    ('Init', 'ShortcutIconGetxController._initMonochromeState'),
    ('UpdateCallback', None), ('ResourceProbe', None),
    ('OneByteEquals', None), ('TwoByteEquals', None),
    ('GenericEquals', '_StringBase.=='),
    ('OneByteAllocateFast', 'allocateOneByteString'),
    ('PackageGetter', 'ShortcutInfoModel.getPackageName'),
    ('WidgetPackageGetter', 'ShortcutInfoModel.getWidgetPkgName'),
    ('IconBuild', 'IconWidget.buildIconDrawable'),
    ('IconQueryCallback', None),
    ('FolderBuild', 'FolderPreviewIcon.build'),
    ('FolderFallback', 'FolderPreviewIcon._buildFallbackIcon'),
    ('LoadIcon', '_MonochromeIconWidgetState._loadIcon'),
    ('PutIfAbsent', None), ('ClosureAllocateFast', None),
    ('ContextAllocateFast', None),
    ('ResourcesOf', 'ResourcesManager.of'),
    ('CreateResources', 'ResourcesManager._createResources'),
    ('AppTypeFromStr', 'FrbAppType.fromStr'),
    ('AppTypeBridge', 'RustLibApiImpl.crateContentResResourcesFrbAppTypeFromStr'),
    ('AppTypeEncodeCallback', None), ('EncodeString', None),
    ('Utf8Convert', 'Utf8Encoder.convert'),
    ('Utf8FillPrefix', '_Utf8Encoder._fillBuffer'),
    ('CacheQuery', 'IconCacheV2.getDesktopIconImage'),
    ('DeleteIcon', 'DeleteIconContainer._buildNormalOrMonochromeIcon'),
    ('PreviewUpdate', 'IconCustomizePreviewGetxController._updateMonochromeState'),
    ('AppIconBuild', 'AppIcon.build'),
    ('PairSubIcon', None),
    ('ConfirmIcon', 'AppDeleteConfirmAlertWidget._buildNormalOrMonochromeIcon'),
]
ROLE_IDS = {n: i for i, (n, _) in enumerate(ROLES)}
OPTIONAL_ROLES = {'DeleteIcon', 'IconQueryCallback', 'CacheQuery', 'PreviewUpdate', 'AppIconBuild', 'PairSubIcon', 'ConfirmIcon'}


def branch(pc, w):
    if w & 0x7c000000 == 0x14000000:
        mask, shift, bits = 0x03ffffff, 0, 26
    elif w & 0xff000010 == 0x54000000 or w & 0x7e000000 == 0x34000000:
        mask, shift, bits = 0x00ffffe0, 5, 19
    elif w & 0x7e000000 == 0x36000000:
        mask, shift, bits = 0x0007ffe0, 5, 14
    else:
        return None
    imm = (w & mask) >> shift
    return pc + ((imm ^ (1 << (bits - 1))) - (1 << (bits - 1))) * 4, mask


def canonical(words, base, scope_size=None):
    """Keep opcodes/registers/layout/CFG; relocate only decoded external edges,
    PP slots and static-table slots. Preserve repeated-slot identity locally.
    Short prefixes retain branches local to their complete function scope.
    External edges are authenticated by the closed dependency graph. This
    algorithm is mirrored (and fixture-checked) in selection_profile.cpp.
    """
    out = list(words)
    pools, statics = [], []

    def ordinal(values, value):
        if value not in values:
            values.append(value)
        assert len(values) <= 256
        return values.index(value) + 1

    for i, w in enumerate(words):
        b = branch(base + 4*i, w)
        if b and not base <= b[0] < base + (scope_size or 4*len(words)):
            out[i] = w & ~b[1]
        # LDR Xt, [PP, #slot]; low VM reserved slots remain exact.
        pointer_load = w & 0xffc003e0 == 0xf9400360
        double_load = w & 0xffc003e0 == 0xfd400360
        if (pointer_load or double_load) and ((w >> 10) & 4095)*8 >= 256:
            out[i] = (w & ~0x003ffc00) | ordinal(pools, ((w >> 10) & 4095)*8) << 10
        if i + 1 == len(words):
            continue
        next_word = words[i+1]
        reg = w & 31
        # ADD Xt, PP, #page, LSL #12; LDR Xd, [Xt, #slot].
        pointer_pair = next_word & 0xffc003e0 == 0xf9400000 | reg << 5
        double_pair = next_word & 0xffc003e0 == 0xfd400000 | reg << 5
        if w & 0xffc003e0 == 0x91400360 and (pointer_pair or double_pair):
            slot = ((w >> 10) & 4095)*4096 + ((next_word >> 10) & 4095)*8
            assert 256 <= slot <= 0x200000
            out[i] = w & ~0x003ffc00
            out[i+1] = (next_word & ~0x003ffc00) | ordinal(pools, slot) << 10
        # LDR Xt, [THR, #0x78]; LDR Xt, [Xt, #static_slot] or STR Xv, [Xt, #static_slot].
        if w & ~31 == 0xf9403f40 and (
            next_word & 0xffc003ff == 0xf9400000 | reg << 5 | reg or
            next_word & 0xffc003e0 == 0xf9000000 | reg << 5
        ):
            out[i+1] = (next_word & ~0x003ffc00) | ordinal(statics, (next_word >> 10) & 4095) << 10
    return struct.pack('<' + 'I'*len(out), *out)


class Fixture:
    def __init__(self, library, debug):
        self.library = Path(library)
        self.elf = Elf(self.library.read_bytes())
        self.symbols = [(v, s, n) for v, s, n, _, _ in Elf(Path(debug).read_bytes()).symbols() if s]
        self.sizes = {v: s for v, s, _ in self.symbols}
        self.names = {v: n for v, _, n in self.symbols}
        self.incoming = {}
        for p in self.elf.loads:
            if p[0] != 1 or not p[1] & 1:
                continue
            for i, (w,) in enumerate(struct.iter_unpack('<I', self.elf.read(p[3], p[5]))):
                pc = p[3] + i*4
                b = branch(pc, w)
                if b:
                    self.incoming.setdefault(b[0], []).append((pc, w & 0xfc000000 == 0x94000000))
        self.roles = {}
        for role, name in ROLES:
            if name:
                found = {(v, s) for v, s, n in self.symbols if n == name}
                if not found and role in OPTIONAL_ROLES:
                    continue
                assert len(found) == 1, (role, found)
                self.roles[role] = next(iter(found))
        # Cache/preview paths are accepted only when their actual bodies call
        # the same String-taking Should role. Other cache implementations are
        # dependencies, not alternative direct-caller contracts.
        for role in ('CacheQuery', 'PreviewUpdate', 'DeleteIcon', 'AppIconBuild', 'ConfirmIcon'):
            if role not in self.roles:
                continue
            start, size = self.roles[role]
            if not any(start <= pc < start + size and link
                       for pc, link in self.incoming[self.roles['Should'][0]]):
                del self.roles[role]
        self.roles['OneByteAllocateFast'] = (self.roles['OneByteAllocateFast'][0], 120)
        self.roles['Utf8FillPrefix'] = (self.roles['Utf8FillPrefix'][0], 168)
        for role, size in [('OneByteEquals', 176), ('TwoByteEquals', 172)]:
            found = {(v, s) for v, s, n in self.symbols if n == 'String.==' and s == size}
            assert len(found) == 1
            self.roles[role] = next(iter(found))
        for role, offset, size in [('ContextAllocateFast', 20, 164), ('ClosureAllocateFast', 100, 76), ('PutIfAbsent', 116, 632)]:
            self.roles[role] = (self.call_target(self.roles['Has'][0] + offset), size)
        for role, callee, offset, exclude, size in [
            ('UpdateCallback', 'Update', 52, 'Init', 188),
            ('ResourceProbe', 'Resource', 36, 'LoadIcon', 120),
            ('IconQueryCallback', 'Should', 144, 'FolderFallback', 788),
        ]:
            start, length = self.roles[exclude]
            excluded = [(start, length)]
            if role == 'IconQueryCallback':
                excluded += [self.roles[r] for r in ('CacheQuery', 'PreviewUpdate', 'DeleteIcon', 'AppIconBuild', 'ConfirmIcon') if r in self.roles]
            callers = [pc for pc, link in self.incoming[self.roles[callee][0]] if link and
                       not any(a <= pc < a+s for a, s in excluded)]
            if role == 'IconQueryCallback' and 'AppIconBuild' in self.roles:
                assert len(callers) == 1, ('PairSubIcon', callers)
                self.roles['PairSubIcon'] = (callers[0] - 0x2c, 0x170)
                continue
            if not callers and role == 'IconQueryCallback':
                assert 'CacheQuery' in self.roles and 'PreviewUpdate' in self.roles
                continue
            assert len(callers) == 1, (role, callers)
            self.roles[role] = (callers[0] - offset, size)
        start, length = self.roles['AppTypeBridge']
        self.roles['AppTypeEncodeCallback'] = (start+length, 184)
        self.roles['EncodeString'] = (self.call_target(start+length+100), 72)
        self.by_address = {v: ROLE_IDS[n] for n, (v, _) in self.roles.items()}

    def words(self, address, size):
        assert 0 < size <= 8192 and size % 4 == 0
        return list(struct.unpack('<'+'I'*(size//4), self.elf.read(address, size)))

    def call_target(self, pc):
        w = self.words(pc, 4)[0]
        assert w & 0xfc000000 == 0x94000000
        return branch(pc, w)[0]


def emit(fixtures):
    bodies, body_ids, patterns = [], {}, []

    def add_body(f, address, size, scope_size, root=False):
        key = (f, address, size, scope_size, root)
        if key in body_ids:
            return body_ids[key]
        assert size <= scope_size and scope_size % 4 == 0 and scope_size // 4 <= 65535
        f.elf.read(address, scope_size)
        result = len(bodies)
        body_ids[key] = result
        bodies.append(None)  # reserve before following cycles
        assert sum(node[0] is f for node in body_ids) <= 1024, "dependency graph budget"
        words = f.words(address, size)
        digest = hashlib.sha256(canonical(words, address, scope_size)).digest()
        edges = []
        for i, w in enumerate(words):
            b = branch(address+4*i, w)
            if not b or address <= b[0] < address+scope_size:
                continue
            target = b[0]
            if target in f.by_address:
                edges.append((i, f.by_address[target], 0))
            else:
                scope = f.sizes.get(target, 128 if root else 32)
                length = scope if root else min(scope, 32)
                child = add_body(f, target, length, scope)
                edges.append((i, -1, child))
        bodies[result] = (len(words), digest, scope_size // 4, tuple(edges))
        return result

    evidence = []
    for f in fixtures:
        ev = {'path': str(f.library), 'sha256': hashlib.sha256(f.elf.data).hexdigest(), 'roles': {}, 'incoming': {}}
        for role, _ in ROLES:
            if role not in f.roles:
                continue
            address, size = f.roles[role]
            body = add_body(f, address, size, size, root=True)
            p = (ROLE_IDS[role], tuple(f.words(address, 16)), body,
                 (role == "Should" and "DeleteIcon" in f.roles) or
                 (role == "LoadIcon" and "ConfirmIcon" in f.roles))
            if p not in patterns:
                patterns.append(p)
            ev['roles'][role] = {'rva': address, 'size': size}
        for role in ['Has', 'Should', 'Update', 'Resource']:
            ev['incoming'][role] = f.incoming[f.roles[role][0]]
            cached = 'CacheQuery' in f.roles and 'PreviewUpdate' in f.roles
            expected = (3 + int('DeleteIcon' in f.roles) + int('AppIconBuild' in f.roles) + int('PairSubIcon' in f.roles) + int('ConfirmIcon' in f.roles)) if role == 'Should' and cached else 1 if role == 'Resource' and cached else 2
            assert len(ev['incoming'][role]) == expected and all(link for _, link in ev['incoming'][role]), role
        evidence.append(ev)

    # Deduplicate closed graphs by partition refinement. Unlike recursive
    # hashes, this also handles cycles and ignores fixture discovery addresses.
    def partition(colors=None):
        ids, result = {}, []
        for count, digest, scope, edges in bodies:
            shape = tuple((i, role, colors[child] if colors is not None and role < 0 else 0)
                          for i, role, child in edges)
            key = (count, digest, scope, shape)
            result.append(ids.setdefault(key, len(ids)))
        return result
    colors = partition()
    for _ in range(len(bodies) + 1):
        refined = partition(colors)
        if refined == colors:
            break
        colors = refined
    else:
        raise AssertionError("graph partition did not converge")
    compact = [None] * (max(colors) + 1)
    for i, (count, digest, scope, edges) in enumerate(bodies):
        compact[colors[i]] = (count, digest, scope,
            tuple((at, role, colors[child] if role < 0 else 0)
                  for at, role, child in edges))
    bodies = compact
    patterns = list(dict.fromkeys((role, prefix, colors[body], fourth) for role, prefix, body, fourth in patterns))
    assert len(bodies) <= 65535

    out = ['// SPDX-License-Identifier: Apache-2.0',
           '// Generated by generate_contracts.py. No image RVAs or identity whitelist.',
           '// Every external branch targets a role or an authenticated closed dependency graph.',
           'enum Role : size_t { ' + ', '.join('k'+n for n, _ in ROLES) + ', kPatternCount };']
    edge_data = []
    starts = []
    for count, digest, scope, edges in bodies:
        starts.append(len(edge_data)); edge_data.extend(edges)
    out += ['constexpr Edge kEdges[] = {']
    out += [f'    {{{i}, {role}, {child}}},' for i, role, child in edge_data]
    out += ['};', 'constexpr Body kBodies[] = {']
    assert len(edge_data) <= 65535
    for start, (count, digest, scope, edges) in zip(starts, bodies):
        dg = ','.join(f'0x{x:02x}' for x in digest)
        out.append(f'    {{{count}, {scope}, {{{dg}}}, {start}, {len(edges)}}},')
    out += ['};', 'constexpr Pattern kPatterns[] = {']
    for role, prefix, body, fourth in patterns:
        body = str(body) + (", true" if fourth else "")
        words = ','.join(f'0x{x:08x}u' for x in prefix)
        out.append(f'    {{k{ROLES[role][0]}, {{{words}}}, {body}}},')
    out += ['};', '']
    return '\n'.join(out), evidence


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--fixture', nargs=2, action='append', required=True, metavar=('LIBAPP', 'DEBUG_ELF'))
    parser.add_argument('--output', type=Path,
                        default=Path(__file__).resolve().parents[3]/'app/src/main/cpp/monet_selection_patterns.h')
    parser.add_argument('--evidence', type=Path, required=True, help='external temporary JSON; contains audit RVAs')
    args = parser.parse_args()
    data, evidence = emit([Fixture(*f) for f in args.fixture])
    args.output.write_text(data)
    args.evidence.write_text(json.dumps(evidence, indent=2)+'\n')
    print(f'generated {args.output}; audit evidence {args.evidence}')


if __name__ == '__main__':
    main()
