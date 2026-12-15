# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""Unit tests for the optional RISC-V Zcb extension (and illegal-when-disabled)."""

import os

import cocotb
from cocotb.triggers import with_timeout

from test_ditdah_e1 import (
    assert_trace, collect_trace, i_type, pack_halfwords, pack_words, start_core,
)


def c_lbu(rd_p, rs1_p, uimm):
    return (0b100000 << 10) | ((rs1_p & 7) << 7) | ((uimm & 1) << 6) | (((uimm >> 1) & 1) << 5) | ((rd_p & 7) << 2) | 0b00


def c_lhu(rd_p, rs1_p, uimm):
    assert uimm in (0, 2)
    return (0b100001 << 10) | ((rs1_p & 7) << 7) | (0 << 6) | (((uimm >> 1) & 1) << 5) | ((rd_p & 7) << 2) | 0b00


def c_lh(rd_p, rs1_p, uimm):
    assert uimm in (0, 2)
    return (0b100001 << 10) | ((rs1_p & 7) << 7) | (1 << 6) | (((uimm >> 1) & 1) << 5) | ((rd_p & 7) << 2) | 0b00


def c_sb(rs2_p, rs1_p, uimm):
    return (0b100010 << 10) | ((rs1_p & 7) << 7) | ((uimm & 1) << 6) | (((uimm >> 1) & 1) << 5) | ((rs2_p & 7) << 2) | 0b00


def c_sh(rs2_p, rs1_p, uimm):
    assert uimm in (0, 2)
    return (0b100011 << 10) | ((rs1_p & 7) << 7) | (0 << 6) | (((uimm >> 1) & 1) << 5) | ((rs2_p & 7) << 2) | 0b00


def c_unary(rd_p, op3):
    return (0b100111 << 10) | ((rd_p & 7) << 7) | (0b11 << 5) | ((op3 & 7) << 2) | 0b01


def c_zext_b(rd_p): return c_unary(rd_p, 0)
def c_sext_b(rd_p): return c_unary(rd_p, 1)
def c_zext_h(rd_p): return c_unary(rd_p, 2)
def c_sext_h(rd_p): return c_unary(rd_p, 3)
def c_not(rd_p):    return c_unary(rd_p, 5)


def c_mul(rd_p, rs2_p):
    return (0b100111 << 10) | ((rd_p & 7) << 7) | (0b10 << 5) | ((rs2_p & 7) << 2) | 0b01


@cocotb.test(skip=os.environ.get("TEST_ZCB") != "1")
async def zcb_loads_stores_unary_and_mul(dut):
    has_zmmul = os.environ.get("TEST_ZMMUL", "1") != "0"
    # x8 = base addr 0x100, x9 = 0x1234_8090, x10 = 7
    setup = pack_words([
        i_type(0x100, 0, 0, 8),            # 0x00: addi x8, x0, 0x100
        0x123484b7,                        # 0x04: lui  x9, 0x12348
        i_type(0x090, 9, 0, 9),            # 0x08: addi x9, x9, 0x090 -> x9 = 0x12348090
        i_type(7, 0, 0, 10),               # 0x0c: addi x10, x0, 7
    ])
    halfs = [
        c_sh(1, 0, 0),                     # 0x10: c.sh x9, 0(x8) -> mem[0x100..0x101] = 0x8090
        c_sb(2, 0, 2),                     # 0x12: c.sb x10, 2(x8) -> mem[0x102] = 0x07
        c_sb(1, 0, 3),                     # 0x14: c.sb x9, 3(x8) -> mem[0x103] = 0x90
        c_lbu(3, 0, 0),                    # 0x16: c.lbu x11, 0(x8) -> 0x90
        c_lbu(4, 0, 2),                    # 0x18: c.lbu x12, 2(x8) -> 0x07
        c_lbu(5, 0, 3),                    # 0x1a: c.lbu x13, 3(x8) -> 0x90
        c_lhu(3, 0, 0),                    # 0x1c: c.lhu x11, 0(x8) -> 0x00008090
        c_lh(4, 0, 0),                     # 0x1e: c.lh  x12, 0(x8) -> 0xffff8090
        c_lh(5, 0, 2),                     # 0x20: c.lh  x13, 2(x8) -> 0xffff9007
        c_zext_b(4),                       # 0x22: c.zext.b x12 -> 0x00000090
        c_not(2),                          # 0x24: c.not x10 -> ~7 = 0xfffffff8
    ]
    if has_zmmul:
        halfs.extend([
            c_mul(2, 5),                   # 0x26: c.mul x10, x13 (pc[1]==1 halfword-high)
            c_mul(5, 2),                   # 0x28: c.mul x13, x10 (pc[1]==0 halfword-low)
        ])
    await start_core(dut, setup + pack_halfwords(halfs))
    events = await with_timeout(collect_trace(dut, 4 + len(halfs)), 20, "us")
    ev = events[4:]
    assert_trace(ev[3],  0x16, halfs[3],  length=2, rd=11, rd_wdata=0x00000090)
    assert_trace(ev[4],  0x18, halfs[4],  length=2, rd=12, rd_wdata=0x00000007)
    assert_trace(ev[5],  0x1a, halfs[5],  length=2, rd=13, rd_wdata=0x00000090)
    assert_trace(ev[6],  0x1c, halfs[6],  length=2, rd=11, rd_wdata=0x00008090)
    assert_trace(ev[7],  0x1e, halfs[7],  length=2, rd=12, rd_wdata=0xffff8090)
    assert_trace(ev[8],  0x20, halfs[8],  length=2, rd=13, rd_wdata=0xffff9007)
    assert_trace(ev[9],  0x22, halfs[9],  length=2, rd=12, rd_wdata=0x00000090)
    assert_trace(ev[10], 0x24, halfs[10], length=2, rd=10, rd_wdata=0xfffffff8)
    if has_zmmul:
        expected_m1 = (0xfffffff8 * 0xffff9007) & 0xffffffff
        expected_m2 = (0xffff9007 * expected_m1) & 0xffffffff
        assert_trace(ev[11], 0x26, halfs[11], length=2, rd=10, rd_wdata=expected_m1)
        assert_trace(ev[12], 0x28, halfs[12], length=2, rd=13, rd_wdata=expected_m2)


@cocotb.test(skip=os.environ.get("TEST_ZCB") != "1")
@cocotb.parametrize(bad_insn=[
    0x8c40,       # c.sh reserved bit6=1
    c_sext_b(1),  # c.sext.b requires Zbb (absent)
    c_zext_h(1),  # c.zext.h requires Zbb (absent)
    c_sext_h(1),  # c.sext.h requires Zbb (absent)
    0x9cf1,       # c.zext.w (RV64-only, illegal on RV32)
    0x9cf9,       # reserved unary op 6
    0x9cfd,       # reserved unary op 7
])
async def zcb_reserved_and_zbb_dependent_encodings_trap(dut, bad_insn):
    await start_core(dut, pack_halfwords([bad_insn, 0x0001]))
    event, = await with_timeout(collect_trace(dut, 1), 10, "us")
    assert_trace(event, 0, bad_insn, length=2, trap=True, cause=1, next_pc=0)
    assert (event["mcause"], event["mtval"]) == (2, bad_insn)


@cocotb.test(skip=(os.environ.get("TEST_ZCB") != "1") or (os.environ.get("TEST_ZMMUL", "1") != "0"))
async def zcb_c_mul_traps_without_zmmul(dut):
    insn = c_mul(1, 2)
    await start_core(dut, pack_halfwords([insn, 0x0001]))
    event, = await with_timeout(collect_trace(dut, 1), 10, "us")
    assert_trace(event, 0, insn, length=2, trap=True, cause=1, next_pc=0)
    assert (event["mcause"], event["mtval"]) == (2, insn)


@cocotb.test(skip=os.environ.get("TEST_ZCB") == "1")
@cocotb.parametrize(zcb_insn=[
    c_lbu(0, 1, 0),
    c_lhu(0, 1, 0),
    c_lh(0, 1, 0),
    c_sb(0, 1, 0),
    c_sh(0, 1, 0),
    c_zext_b(1),
    c_sext_b(1),
    c_zext_h(1),
    c_sext_h(1),
    c_not(1),
    c_mul(1, 2),
])
async def zcb_traps_when_disabled(dut, zcb_insn):
    await start_core(dut, pack_halfwords([zcb_insn, 0x0001]))
    event, = await with_timeout(collect_trace(dut, 1), 10, "us")
    assert event["trap"] == 1
    assert event["mcause"] == 2
