# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT

import cocotb
from cocotb.triggers import ClockCycles, RisingEdge, Timer, with_timeout

from test_ditdah_e1 import (
    AXI_ERROR_CAUSE, AXI_OKAY, AXI_SLVERR, NOP, accept_axi_read_request, assert_trace,
    collect_trace, i_type, j_type, pack_words, r_type, send_axi_read_response,
    start_core,
    start_core_without_axi_slave,
)


@cocotb.test()
async def wrong_path_error_does_not_trap(dut):
    await start_core_without_axi_slave(dut)
    traces = cocotb.start_soon(collect_trace(dut, 2))
    await accept_axi_read_request(dut, 0, 7)
    await accept_axi_read_request(dut, 4, 7)
    jump = j_type(64, 0)
    await send_axi_read_response(dut, jump)
    await accept_axi_read_request(dut, 64, 7)
    await send_axi_read_response(dut, 0, resp=AXI_SLVERR)
    await ClockCycles(dut.clk, 3)
    await Timer(1, unit="ns")
    assert not int(dut.axi_ar_valid.value)
    add = i_type(7, 0, 0, 1)
    await send_axi_read_response(dut, add)
    branch, target = await with_timeout(traces, 10, "us")
    assert_trace(branch, 0, jump, next_pc=64)
    assert_trace(target, 64, add, rd=1, rd_wdata=7)


@cocotb.test()
async def fault_on_requested_prefetch(dut):
    await start_core_without_axi_slave(dut)
    traces = cocotb.start_soon(collect_trace(dut, 2))
    await accept_axi_read_request(dut, 0, 7)
    await accept_axi_read_request(dut, 4, 7)
    await send_axi_read_response(dut, i_type(3, 0, 0, 1))
    await send_axi_read_response(dut, 0, resp=AXI_SLVERR)
    first, fault = await with_timeout(traces, 10, "us")
    assert first["rd_wdata"] == 3
    assert (fault["pc"], fault["trap"], fault["cause"]) == (4, 1, AXI_ERROR_CAUSE)
    assert (fault["mcause"], fault["mtval"], fault["mepc"]) == (1, 4, 4)


@cocotb.test()
async def stalled_ar_stays_valid_on_stale_prefetch_response(dut):
    await start_core_without_axi_slave(dut)
    traces = cocotb.start_soon(collect_trace(dut, 2))
    await accept_axi_read_request(dut, 0, 7)
    await accept_axi_read_request(dut, 4, 7)
    jump = j_type(64, 0)
    await send_axi_read_response(dut, jump)
    dut.axi_ar_ready.value = 0
    for _ in range(10):
        await Timer(1, unit="ns")
        if int(dut.axi_ar_valid.value) == 1:
            break
        await RisingEdge(dut.clk)
    assert int(dut.axi_ar_valid.value) == 1
    assert int(dut.axi_ar_bits_addr.value) == 64
    assert int(dut.axi_ar_bits_prot.value) == 7
    dut.axi_r_bits_data.value = NOP
    dut.axi_r_bits_resp.value = AXI_OKAY
    dut.axi_r_valid.value = 1
    await Timer(1, unit="ns")
    assert int(dut.axi_r_ready.value) == 1
    await RisingEdge(dut.clk)
    await Timer(1, unit="ns")
    dut.axi_r_valid.value = 0
    dut.axi_r_bits_data.value = 0
    for _ in range(3):
        assert int(dut.axi_ar_valid.value) == 1
        assert int(dut.axi_ar_bits_addr.value) == 64
        assert int(dut.axi_ar_bits_prot.value) == 7
        await RisingEdge(dut.clk)
        await Timer(1, unit="ns")
    dut.axi_ar_ready.value = 1
    await RisingEdge(dut.clk)
    await Timer(1, unit="ns")
    dut.axi_ar_ready.value = 0
    add = i_type(7, 0, 0, 1)
    await send_axi_read_response(dut, add)
    branch, target = await with_timeout(traces, 10, "us")
    assert_trace(branch, 0, jump, next_pc=64)
    assert_trace(target, 64, add, rd=1, rd_wdata=7)


@cocotb.test()
async def shift_add_addressing(dut):
    words = [i_type(-1, 0, 0, 1), i_type(13, 0, 0, 2)]
    words.extend(r_type(0x10, 2, 1, funct3, 3) for funct3 in (2, 4, 6))
    words.append(r_type(0x10, 2, 16, 2, 3))
    await start_core(dut, pack_words(words))
    events = await with_timeout(collect_trace(dut, len(words)), 10, "us")
    for i, value in enumerate((11, 9, 5), start=2):
        assert_trace(events[i], i * 4, words[i], rd=3, rd_wdata=value)
    assert_trace(events[-1], 20, words[-1], trap=True, cause=3)
