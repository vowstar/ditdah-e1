# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT

import cocotb
from cocotb.triggers import with_timeout

from test_ditdah_e1 import (
    AXI_ERROR_CAUSE, C_NOP, CSR_MCAUSE, CSR_MEPC, CSR_MTVAL, CSR_MTVEC,
    accept_axi_read_request, assert_trace, c_branch, c_ebreak, c_j, c_li, c_lw,
    collect_trace, csrrs, csrrw, i_type, j_type, pack_halfwords, pack_words,
    r_type, send_axi_read_response, serve_axi_reads, start_core,
    start_core_without_axi_slave,
)


@cocotb.test()
async def compressed_and_straddled_arithmetic(dut):
    setup = c_li(1, 7)
    mul = r_type(1, 1, 1, 0, 2)
    shift_add = r_type(0x10, 1, 2, 2, 3)
    await start_core(dut, pack_halfwords([setup]) + pack_words([mul, shift_add]))
    first, second, third = await with_timeout(collect_trace(dut, 3), 10, "us")
    assert_trace(first, 0, setup, length=2, rd=1, rd_wdata=7)
    assert_trace(second, 2, mul, rd=2, rd_wdata=49)
    assert_trace(third, 6, shift_add, rd=3, rd_wdata=105)


@cocotb.test()
async def prefetched_word_and_reused_halfword(dut):
    await start_core_without_axi_slave(dut)
    trace = cocotb.start_soon(collect_trace(dut, 3))
    await accept_axi_read_request(dut, 0, 7)
    await accept_axi_read_request(dut, 4, 7)
    insns = [c_li(i, i) for i in (1, 2, 3)]
    await send_axi_read_response(dut, (insns[1] << 16) | insns[0])
    await send_axi_read_response(dut, insns[2])
    for i, event in enumerate(await with_timeout(trace, 10, "us")):
        assert_trace(event, 2 * i, insns[i], length=2, rd=i + 1, rd_wdata=i + 1)


@cocotb.test()
async def redirected_fetch_with_back_to_back_responses(dut):
    await start_core_without_axi_slave(dut)
    events = cocotb.start_soon(collect_trace(dut, 2))
    await accept_axi_read_request(dut, 0, 7)
    await accept_axi_read_request(dut, 4, 7)
    jump = j_type(16, 0)
    await send_axi_read_response(dut, jump)
    await accept_axi_read_request(dut, 16, 7)
    await send_axi_read_response(dut, c_li(1, 1))
    target = c_li(2, 7)
    await send_axi_read_response(dut, target)
    first, second = await with_timeout(events, 10, "us")
    assert_trace(first, 0, jump, next_pc=16)
    assert_trace(second, 16, target, length=2, rd=2, rd_wdata=7)


@cocotb.test()
@cocotb.parametrize(via_fallthrough=[False, True])
async def straddled_32bit_0xffe_to_0x1000_axi_slverr(dut, via_fallthrough):
    straddle_word = i_type(5, 0, 0, 3)
    if via_fallthrough:
        words = {
            0x0000: i_type(0x040, 0, 0, 1),
            0x0004: csrrw(CSR_MTVEC, 1, 0),
            0x0008: i_type(0x080, 0, 0, 8),
            0x000C: j_type(0x0FFC - 0x000C, 0),
            0x0080: 0x1234_5678,
            0x0FFC: ((straddle_word & 0xFFFF) << 16) | c_lw(8, 8, 0),
            0x0040: csrrs(CSR_MEPC, 0, 4),
            0x0044: csrrs(CSR_MTVAL, 0, 5),
            0x0048: csrrs(CSR_MCAUSE, 0, 6),
            0x004C: j_type(0, 0),
        }
        fault_idx = 5
    else:
        words = {
            0x0000: i_type(0x040, 0, 0, 1),
            0x0004: csrrw(CSR_MTVEC, 1, 0),
            0x0008: j_type(0x0FFE - 0x0008, 0),
            0x0FFC: ((straddle_word & 0xFFFF) << 16) | C_NOP,
            0x0040: csrrs(CSR_MEPC, 0, 4),
            0x0044: csrrs(CSR_MTVAL, 0, 5),
            0x0048: csrrs(CSR_MCAUSE, 0, 6),
            0x004C: j_type(0, 0),
        }
        fault_idx = 3
    await start_core_without_axi_slave(dut)
    responder = cocotb.start_soon(serve_axi_reads(dut, words, slverr_addrs={0x1000}))
    try:
        events = await with_timeout(collect_trace(dut, fault_idx + 4), 20, "us")
    finally:
        responder.kill()
    fault = events[fault_idx]
    assert fault["trap"] == 1
    assert (fault["pc"], fault["next_pc"], fault["cause"]) == (0x0FFE, 0x0040, AXI_ERROR_CAUSE)
    assert (fault["mepc"], fault["mtval"], fault["mcause"]) == (0x0FFE, 0x1000, 1)
    assert fault["mem_addr"] == 0x1000
    assert (
        events[fault_idx + 1]["rd_wdata"],
        events[fault_idx + 2]["rd_wdata"],
        events[fault_idx + 3]["rd_wdata"],
    ) == (0x0FFE, 0x1000, 1)


@cocotb.test()
@cocotb.parametrize(kind=["c_j", "c_beqz_taken", "c_ebreak", "c_beqz_fallthrough"])
async def rvc16_at_0xffe_axi_slverr_no_leak_and_fallthrough(dut, kind):
    if kind == "c_j":
        hi_insn = c_j(5, 0x0F80 - 0x0FFE)
        x8_init = 0
        count = 6
    elif kind == "c_beqz_taken":
        hi_insn = c_branch(6, 8, 0x0F80 - 0x0FFE)
        x8_init = 0
        count = 6
    elif kind == "c_ebreak":
        hi_insn = c_ebreak()
        x8_init = 0
        count = 8
    else:
        hi_insn = c_branch(6, 8, 0x0F80 - 0x0FFE)
        x8_init = 1
        count = 9
    words = {
        0x0000: i_type(0x040, 0, 0, 1),
        0x0004: csrrw(CSR_MTVEC, 1, 0),
        0x0008: i_type(x8_init, 0, 0, 8),
        0x000C: j_type(0x0FFE - 0x000C, 0),
        0x0FFC: ((hi_insn & 0xFFFF) << 16) | C_NOP,
        0x0F80: i_type(0x5A, 0, 0, 9),
        0x0F84: j_type(0, 0),
        0x0040: csrrs(CSR_MEPC, 0, 10),
        0x0044: csrrs(CSR_MTVAL, 0, 11),
        0x0048: csrrs(CSR_MCAUSE, 0, 12),
        0x004C: j_type(0, 0),
    }
    await start_core_without_axi_slave(dut)
    responder = cocotb.start_soon(serve_axi_reads(dut, words, slverr_addrs={0x1000}))
    try:
        events = await with_timeout(collect_trace(dut, count), 20, "us")
    finally:
        responder.kill()
    at_ffe = events[4]
    if kind in ("c_j", "c_beqz_taken"):
        assert (at_ffe["pc"], at_ffe["len"], at_ffe["trap"], at_ffe["next_pc"]) == (0x0FFE, 2, 0, 0x0F80)
        assert (events[5]["pc"], events[5]["trap"], events[5]["rd"], events[5]["rd_wdata"]) == (0x0F80, 0, 9, 0x5A)
    elif kind == "c_ebreak":
        assert (at_ffe["pc"], at_ffe["len"], at_ffe["trap"], at_ffe["cause"], at_ffe["mcause"]) == (0x0FFE, 2, 1, 2, 3)
        assert (at_ffe["mepc"], at_ffe["next_pc"]) == (0x0FFE, 0x0040)
        assert (events[5]["rd_wdata"], events[7]["rd_wdata"]) == (0x0FFE, 3)
    else:
        assert (at_ffe["pc"], at_ffe["len"], at_ffe["trap"], at_ffe["next_pc"]) == (0x0FFE, 2, 0, 0x1000)
        fault = events[5]
        assert (fault["pc"], fault["trap"], fault["cause"]) == (0x1000, 1, AXI_ERROR_CAUSE)
        assert (fault["mepc"], fault["mtval"], fault["mcause"]) == (0x1000, 0x1000, 1)
        assert (events[6]["rd_wdata"], events[7]["rd_wdata"], events[8]["rd_wdata"]) == (0x1000, 0x1000, 1)


@cocotb.test()
async def straddled_32bit_wraparound_0xfffffffe_axi_slverr(dut):
    straddle_word = i_type(5, 0, 0, 4)
    words = {
        0x0000: i_type(0x040, 0, 0, 1),
        0x0004: csrrw(CSR_MTVEC, 1, 0),
        0x0008: i_type(-2, 0, 0, 3),
        0x000C: i_type(0, 3, 0, 0, opcode=0x67),
        0xFFFF_FFFC: ((straddle_word & 0xFFFF) << 16) | C_NOP,
        0x0040: csrrs(CSR_MEPC, 0, 5),
        0x0044: csrrs(CSR_MTVAL, 0, 6),
        0x0048: csrrs(CSR_MCAUSE, 0, 7),
        0x004C: j_type(0, 0),
    }
    await start_core_without_axi_slave(dut)
    responder = cocotb.start_soon(
        serve_axi_reads(
            dut,
            words,
            slverr_fn=lambda addr, seen: addr == 0x0000_0000 and (0xFFFF_FFFC in seen),
        )
    )
    try:
        events = await with_timeout(collect_trace(dut, 8), 20, "us")
    finally:
        responder.kill()
    fault = events[4]
    assert fault["trap"] == 1
    assert (fault["pc"], fault["next_pc"], fault["cause"]) == (0xFFFF_FFFE, 0x0040, AXI_ERROR_CAUSE)
    assert (fault["mepc"], fault["mtval"], fault["mcause"]) == (0xFFFF_FFFE, 0x0000_0000, 1)
    assert fault["mem_addr"] == 0x0000_0000
    assert (events[5]["rd_wdata"], events[6]["rd_wdata"], events[7]["rd_wdata"]) == (0xFFFF_FFFE, 0x0000_0000, 1)
