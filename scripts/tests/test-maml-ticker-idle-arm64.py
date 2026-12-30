#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Exercise the copied sleep and wake entries with a compressed Dart heap."""
from struct import pack, pack_into

import unicorn as uc
from unicorn import arm64_const as arm

from _common.ndk import load_asm_section

code, symbols = load_asm_section(
    "maml_ticker_idle.S", ".rodata.maml_ticker_idle", lambda name: name.startswith("kh_mti_")
)
assert symbols["kh_mti_start"] == 0 and symbols["kh_mti_end"] == len(code) <= 4096
BASE, FLAG, PP, FP = 0x100000, 0x200000, 0x300000, 0x408000
CALL, EXIT, SCHEDULE, RETURN = BASE+0x2000, BASE+0x3000, BASE+0x4000, BASE+0x5000
ROOT, ORIGIN, MARK = 0x17000100, 0x16000100, 0x12000100
READY_OFFSET, CID = 0x51510, 0x1807
HEAP = 0xA500000000
NULL = HEAP+0x1001
TRUE, FALSE, LATE, READY = NULL+32, NULL+48, NULL+64, NULL+96
(ticker, root, ctx, state, interval, painter, origin, notifier, listeners, mark, render,
 handle, layer, owner, future, element) = [HEAP+0x2001+i*0x100 for i in range(16)]
parents = [render] + [HEAP+0x4001+i*0x100 for i in range(9)]
vm = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
for addr, size in ((BASE, 0x6000), (FLAG, 4096), (PP, 0x60000),
                   (FP-0x8000, 0x10000), (HEAP, 0x5000)):
    vm.mem_map(addr, size)


def put(addr, value, fmt="I"):
    vm.mem_write(addr, pack("<"+fmt, value & (0xffffffff if fmt == "I" else 0xffffffffffffffff)))


def branch(pc, dest, link=False):
    return (0x94000000 if link else 0x14000000) | (((dest-pc) >> 2) & 0x3ffffff)


for name, value in (("flag", FLAG), ("root", ROOT), ("origin", ORIGIN), ("mark", MARK),
                    ("return", RETURN), ("ready", READY_OFFSET), ("cid", CID)):
    pack_into("<I" if name in ("ready", "cid") else "<Q", code, symbols["kh_mti_"+name], value)
off = symbols["kh_mti_schedule"]
pack_into("<I", code, off, branch(BASE+off, SCHEDULE))
vm.mem_write(BASE, bytes(code))
put(CALL, branch(CALL, BASE+symbols["kh_mti_tick"], True))
put(EXIT, branch(EXIT, BASE+symbols["kh_mti_paint"]))
put(PP+0x40, LATE, "Q")
put(PP+READY_OFFSET, READY, "Q")
x = [getattr(arm, f"UC_ARM64_REG_X{i}") for i in range(31)]
q = [getattr(arm, f"UC_ARM64_REG_Q{i}") for i in range(32)]
cases = 0


def graph(hops=1):
    put(FLAG, 1)
    for obj, fields in (
        (ticker, {7: future, 11: FALSE, 0x13: root, 0x17: NULL}),
        (root, {0x17: ctx}), (ctx, {0xf: state}),
        (state, {0xf: element, 0x1b: painter, 0x23: notifier, 0x27: interval,
                 0x3f: ticker, 0x47: READY}),
        (interval, {0x27: 16*2}), (painter, {0x2b: origin, 0x33: FALSE}),
        (origin, {0x17: state}), (notifier, {0xf: listeners}),
        (listeners, {11: 8, 15: mark, 19: NULL, 23: NULL, 27: NULL}),
        (mark, {0x17: render}), (render, {-1: CID << 12 | 0x91c, 0x1b: owner, 0x6b: painter}),
        (handle, {11: layer}), (layer, {0x2b: NULL}),
    ):
        for offset, value in fields.items():
            put(obj+offset, value)
    for obj, pc in ((root, ROOT), (origin, ORIGIN), (mark, MARK)):
        put(obj+0x1f, pc, "Q")
    put(notifier+7, 1, "Q")
    for i, node in enumerate(parents):
        put(node+0x13, parents[i+1] if i < hops else NULL)
        put(node+0x1b, owner)
        put(node+0x2f, FALSE)
        put(node+0x33, handle if i == hops else NULL)
        put(node+0x3f, TRUE)


def run(wake, hit, *, saved_lr=RETURN, spill=painter, receiver=ticker):
    global cases
    cases += 1
    # Nine caller spills above the paint frame. x30 is scratch on paint exit.
    dart_sp = FP - (27 if wake else 20)*8
    vm.mem_write(dart_sp, bytes([0x5a])*(FP+88-dart_sp))
    put(FP-0x70, spill, "Q")
    put(FP, FP+88, "Q")
    put(FP+8, saved_lr, "Q")
    expected = {reg: 0x5a00000000+i for i, reg in enumerate(x+q)}
    expected.update({
        x[0]: NULL if wake else TRUE, x[1]: painter if wake else receiver, x[15]: dart_sp,
        x[22]: NULL, x[27]: PP, x[28]: (0x55 << 32) | (HEAP >> 32), x[29]: FP,
        arm.UC_ARM64_REG_SP: FP-0x4000, arm.UC_ARM64_REG_NZCV: 0xb0000000,
        arm.UC_ARM64_REG_FPCR: 0x400000, arm.UC_ARM64_REG_FPSR: 0x10,
    })
    for reg, value in expected.items():
        vm.reg_write(reg, value)
    heap = vm.mem_read(HEAP, 0x5000)
    stack = vm.mem_read(dart_sp, FP+88-dart_sp)
    if wake:
        expected.update({x[15]: FP+16, x[29]: FP+88, x[30]: saved_lr})
        if hit:
            expected[x[1]] = ticker
        end = SCHEDULE if hit else saved_lr
    else:
        expected[x[30]] = CALL+4
        end = CALL+4 if hit else SCHEDULE
        if hit:
            expected[x[0]] = NULL
            pack_into("<I", heap, painter+0x33-HEAP, TRUE & 0xffffffff)
    vm.emu_start(EXIT if wake else CALL, end, count=700)
    assert vm.reg_read(arm.UC_ARM64_REG_PC) == end, (cases, wake, hit)
    for reg, value in expected.items():
        assert vm.reg_read(reg) == value, (cases, reg, value, vm.reg_read(reg))
    assert vm.mem_read(dart_sp, len(stack)) == stack
    assert vm.mem_read(HEAP, len(heap)) == heap


for depth in (0, 1, 8, 9):
    graph(depth)
    run(False, depth <= 8)
for ms in (-1, 0, 1, 16, 33, 34, 100):
    graph()
    put(interval+0x27, 2*ms)
    for wake in (False, True):
        run(wake, 0 < ms < 34)

# Each invalid edge must leave the heap and stock arguments untouched.
for addr, value in (
    (ticker+7, NULL), (ticker+11, TRUE), (ticker+11, NULL), (ticker+0x17, 12),
    (ticker+0x13, NULL), (ticker+0x13, 0), (root+0x1f, ROOT+4), (root+0x17, NULL),
    (ctx+15, NULL), (state+0x3f, NULL), (state+0x3f, 0), (state+0x47, LATE),
    (state+0xf, NULL), (state+0x27, NULL), (interval+0x27, 7), (state+0x1b, LATE),
    (state+0x1b, NULL), (painter+0x2b, NULL), (origin+0x1f, ORIGIN+4),
    (origin+0x17, NULL), (origin+0x17, owner),
):
    graph()
    put(addr, value)
    run(False, False)
    run(True, False)

for addr, value in (
    (state+0x23, NULL), (notifier+7, 0), (notifier+7, 2), (notifier+11, 1),
    (notifier+15, NULL), (listeners+11, 0), (listeners+15, NULL),
    (listeners+19, mark), (listeners+27, root), (mark+0x1f, MARK+4),
    (mark+0x17, NULL), (render-1, (CID+1) << 12), (render+0x6b, owner),
    (render+0x1b, NULL), (render+0x3f, FALSE), (render+0x13, NULL),
    (render+0x13, render), (parents[1]+0x33, NULL), (handle+11, NULL),
    (layer+0x2b, owner), (parents[1]+0x1b, NULL), (parents[1]+0x1b, future),
    (parents[1]+0x3f, FALSE),
):
    graph()
    put(addr, value)
    run(False, False)
    run(True, True)  # Wake has no dependency on listeners or layer attachment.

# Unpainted RepaintBoundary (cold-start offscreen): LayerHandle != null, layer == null,
# _wasRepaintBoundary == true, same PipelineOwner, _needsPaint == true.
for depth in (0, 2, 8, 9):
    graph(depth)
    put(handle+11, NULL)
    put(parents[min(depth, len(parents)-1)]+0x2f, TRUE)
    run(False, depth <= 8)

for addr, value in (
    (parents[1]+0x2f, FALSE), (parents[1]+0x2f, NULL), (parents[1]+0x2f, LATE),
    (parents[1]+0x33, NULL), (parents[1]+0x1b, NULL), (parents[1]+0x1b, future),
    (parents[1]+0x3f, FALSE),
):
    graph()
    put(handle+11, NULL)
    put(parents[1]+0x2f, TRUE)
    put(addr, value)
    run(False, False)
    run(True, True)

graph()
put(render+0x33, element)
put(element+11, NULL)
run(False, True)
put(element+11, future)
put(future+0x2b, owner)
run(False, False)  # An attached nearer layer wins.
graph()
run(True, False, saved_lr=RETURN+4)
run(True, False, spill=NULL)
run(True, False, spill=LATE)
graph()
put(state+0x1b, owner)
run(True, False)
graph()
put(ctx+15, owner)
run(True, False)

# Revoke after parking. Make any policy read by the wake bridge fault.
graph()
run(False, True)
put(FLAG, 0)
run(False, False, receiver=0xdead0001)
vm.mem_protect(FLAG, 4096, uc.UC_PROT_NONE)
run(True, True)
put(ticker+0x17, 2)
run(True, False)
print(f"MAML detached ticker ARM64: {cases} paths passed")
