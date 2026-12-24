# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT

import os

import cocotb
from cocotb.triggers import ClockCycles, RisingEdge, with_timeout

from test_ditdah_e1 import (
    CSR_MEPC, CSR_MIE, CSR_MISA, CSR_MSTATUS, CSR_MTVEC, assert_trace, b_type,
    collect_trace, csrrs, csrrw, i_type, j_type, pack_words, r_type, s_type,
    start_core,
)


@cocotb.test()
@cocotb.parametrize(bad_insn=[
    i_type(0, 2, 0x2, 17, 0x03),
    s_type(0, 17, 2, 0x2),
])
async def rv32e_reg_priority_over_misaligned_mem(dut, bad_insn):
    words = [i_type(0x101, 0, 0, 2), bad_insn]
    await start_core(dut, pack_words(words))
    events = await with_timeout(collect_trace(dut, 2), 10, "us")
    assert_trace(events[1], 4, bad_insn, trap=True, cause=3, next_pc=0)
    assert (events[1]["mcause"], events[1]["mtval"]) == (2, bad_insn)


@cocotb.test()
async def base_profile_csrs(dut):
    words = [csrrs(CSR_MISA, 0, 1), i_type(7, 0, 0, 2),
             csrrw(CSR_MEPC, 2, 0), csrrs(CSR_MEPC, 0, 3)]
    await start_core(dut, pack_words(words))
    events = await with_timeout(collect_trace(dut, len(words)), 10, "us")
    assert_trace(events[0], 0, words[0], rd=1, rd_wdata=0x40000010)
    assert_trace(events[3], 12, words[3], rd=3, rd_wdata=4)


@cocotb.test()
async def compressed_encoding_traps(dut):
    word = 0x12340001
    await start_core(dut, pack_words([word]))
    event, = await with_timeout(collect_trace(dut, 1), 10, "us")
    assert_trace(event, 0, word, trap=True, cause=1, next_pc=0)
    assert (event["mcause"], event["mtval"]) == (2, 1)


@cocotb.test()
@cocotb.parametrize(transfer=[
    b_type(2, 0, 0, 0),
    j_type(2, 1),
    i_type(7, 0, 0, 1, opcode=0x67),
])
async def misaligned_transfer(dut, transfer):
    fallthrough = b_type(2, 0, 0, 1)
    await start_core(dut, pack_words([fallthrough, transfer]))
    before, fault = await with_timeout(collect_trace(dut, 2), 10, "us")
    assert_trace(before, 0, fallthrough, next_pc=4)
    assert_trace(fault, 4, transfer, trap=True, cause=9, next_pc=0)
    assert (fault["mcause"], fault["mtval"], fault["mepc"]) == (0, 6, 4)


@cocotb.test(skip=os.environ.get("TEST_MINIMAL") != "1")
@cocotb.parametrize(insn=[r_type(1, 0, 0, 0, 1), r_type(0x10, 0, 0, 2, 1)])
async def minimal_arithmetic_extensions_trap(dut, insn):
    await start_core(dut, pack_words([insn]))
    event, = await with_timeout(collect_trace(dut, 1), 10, "us")
    assert_trace(event, 0, insn, trap=True, cause=1, next_pc=0)


@cocotb.test()
async def wfi_one_cycle_sync_reset_recovers_cleanly(dut):
    # Program reads mtvec/mstatus/mie at boot, then sets non-zero values and enters WFI.
    words = [
        csrrs(CSR_MTVEC, 0, 1),     # 0x00: x1 = mtvec (0 after reset)
        csrrs(CSR_MSTATUS, 0, 2),   # 0x04: x2 = mstatus (0x1800 after reset)
        csrrs(CSR_MIE, 0, 3),       # 0x08: x3 = mie (0 after reset)
        i_type(0x40, 0, 0, 4),      # 0x0c
        csrrw(CSR_MTVEC, 4, 0),     # 0x10: mtvec = 0x40
        i_type(8, 0, 0, 4),         # 0x14
        csrrw(CSR_MSTATUS, 4, 0),   # 0x18: mstatus.MIE = 1 (0x1808)
        csrrw(CSR_MIE, 4, 0),       # 0x1c: mie.MSIE = 1 (0x8)
        0x10500073,                 # 0x20: WFI -> enters sleep
    ]
    await start_core(dut, pack_words(words))
    boot_ev = await with_timeout(collect_trace(dut, len(words)), 10, "us")
    assert boot_ev[0]["rd_wdata"] == 0
    assert boot_ev[1]["rd_wdata"] == 0x1800
    assert boot_ev[2]["rd_wdata"] == 0
    assert boot_ev[6]["mstatus"] == 0x1808
    await ClockCycles(dut.clk, 4)
    assert int(dut.status_sleep.value) == 1

    # Assert a single-cycle synchronous reset mid-sleep; core must reset cleanly!
    dut.reset.value = 1
    await RisingEdge(dut.clk)
    dut.reset.value = 0
    await RisingEdge(dut.clk)
    assert int(dut.status_sleep.value) == 0

    reboot_ev = await with_timeout(collect_trace(dut, 3), 10, "us")
    assert_trace(reboot_ev[0], 0x00, words[0], rd=1, rd_wdata=0)
    assert_trace(reboot_ev[1], 0x04, words[1], rd=2, rd_wdata=0x1800)
    assert_trace(reboot_ev[2], 0x08, words[2], rd=3, rd_wdata=0)
