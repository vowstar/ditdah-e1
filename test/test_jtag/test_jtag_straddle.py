# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""JTAG debug halt and single-step tests across RVC straddled 0xFFE -> 0x1000 fetches."""

import cocotb
from cocotb.triggers import RisingEdge, Timer

import test_jtag as jtag
from test_ditdah_e1.test_ditdah_e1 import (
    AXI_SLVERR, C_NOP, CSR_MCAUSE, CSR_MEPC, CSR_MTVAL, CSR_MTVEC, NOP,
    accept_axi_read_request, i_type, is_one, j_type, send_axi_read_response,
    start_core_without_axi_slave,
)


async def read_csr(dtm, csr):
    await dtm.write(
        jtag.DM_COMMAND,
        jtag.CMD_ACCESS_REGISTER | jtag.CMD_SIZE_32 | jtag.CMD_TRANSFER | csr,
    )
    await jtag.wait_abstract(dtm)
    return await dtm.read(jtag.DM_DATA0)


async def write_csr(dtm, csr, value):
    await dtm.write(jtag.DM_DATA0, value)
    await dtm.write(
        jtag.DM_COMMAND,
        jtag.CMD_ACCESS_REGISTER | jtag.CMD_SIZE_32 | jtag.CMD_TRANSFER | jtag.CMD_WRITE | csr,
    )
    await jtag.wait_abstract(dtm)


async def drain_to_stalled_ar(dut, words_by_addr, stop_addr, max_cycles=120):
    pending = []
    dut.axi_ar_ready.value = 0
    dut.axi_r_valid.value = 0
    dut.axi_r_bits_data.value = 0
    dut.axi_r_bits_resp.value = 0
    for _ in range(max_cycles):
        if pending:
            dut.axi_r_valid.value = 1
            dut.axi_r_bits_data.value = words_by_addr.get(pending[0], NOP) & 0xFFFF_FFFF
            dut.axi_r_bits_resp.value = 0
        else:
            dut.axi_r_valid.value = 0
            dut.axi_r_bits_data.value = 0
            dut.axi_r_bits_resp.value = 0

        await Timer(1, unit="ns")
        ar_valid = is_one(dut.axi_ar_valid)
        ar_addr = int(dut.axi_ar_bits_addr.value) if ar_valid else None
        if ar_valid and ar_addr == stop_addr and not pending:
            dut.axi_ar_ready.value = 0
            return

        ar_ready = 1 if (ar_valid and ar_addr != stop_addr and len(pending) < 2) else 0
        dut.axi_ar_ready.value = ar_ready
        await Timer(1, unit="ns")

        ar_fire = bool(ar_ready and is_one(dut.axi_ar_valid))
        r_fire = bool(pending and is_one(dut.axi_r_ready))
        await RisingEdge(dut.clk)
        await Timer(1, unit="ns")
        if r_fire:
            pending.pop(0)
        if ar_fire:
            pending.append(ar_addr)
    raise AssertionError(f"timed out waiting for stalled AR at 0x{stop_addr:08x}")


@cocotb.test()
async def debug_halt_and_step_mid_straddle_at_0xffe(dut):
    dut.jtag_tck.value = 0
    dut.jtag_trstN.value = 0
    dut.jtag_tms.value = 1
    dut.jtag_tdi.value = 0
    await start_core_without_axi_slave(dut)

    straddle_insn = i_type(42, 0, 0, 1)  # addi x1, x0, 42
    words = {
        0x0000: j_type(0x0FFE, 0),
        0x0FFC: ((straddle_insn & 0xFFFF) << 16) | C_NOP,
    }
    await drain_to_stalled_ar(dut, words, stop_addr=0x1000)
    assert int(dut.u_ditdah_e1.state.value) == 3, "Core must be in stateStraddle at 0xFFE"
    assert int(dut.axi_ar_valid.value) == 1
    assert int(dut.axi_ar_bits_addr.value) == 0x1000

    # Assert haltReq mid-stateStraddle while 0x1000 AR is stalled.
    dtm = jtag.JtagDtm(dut)
    await dtm.reset()
    await dtm.scan_ir(dtm.IR_DMI)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE | jtag.DM_HALT_REQ)
    for _ in range(20):
        await Timer(1, unit="ns")
        if int(dut.u_ditdah_e1.debugModule.haltReq.value) == 1:
            break
        await RisingEdge(dut.clk)
    assert int(dut.u_ditdah_e1.debugModule.haltReq.value) == 1
    assert int(dut.axi_ar_valid.value) == 1
    assert int(dut.axi_ar_bits_addr.value) == 0x1000

    # Drain the in-flight upper-halfword fetch; instruction must NOT commit.
    await accept_axi_read_request(dut, 0x1000, 7)
    await send_axi_read_response(dut, (straddle_insn >> 16) & 0xFFFF)
    await jtag.wait_status(dtm, jtag.STATUS_ALL_HALTED)

    dpc = await read_csr(dtm, jtag.CSR_DPC)
    dcsr = await read_csr(dtm, jtag.CSR_DCSR)
    x1 = await read_csr(dtm, 0x1001)
    assert dpc == 0x0FFE, f"Expected dpc=0x0ffe on mid-straddle halt, got 0x{dpc:x}"
    assert ((dcsr >> 6) & 7) == 3, f"Expected HALT_REQUEST (3), got {(dcsr >> 6) & 7}"
    assert x1 == 0, f"Straddled instruction must not commit under haltReq: x1={x1}"

    # Single-step from dpc=0x0FFE across both halfwords (0x0FFC -> 0x1000).
    await write_csr(dtm, jtag.CSR_DCSR, dcsr | (1 << 2))
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE | jtag.DM_RESUME_REQ)

    await accept_axi_read_request(dut, 0x0FFC, 7)
    await send_axi_read_response(dut, ((straddle_insn & 0xFFFF) << 16) | C_NOP)
    assert int(dut.status_halted.value) == 0, "Single-step must not halt mid-straddle"
    assert int(dut.u_ditdah_e1.state.value) == 3, "Expected stateStraddle after lower halfword"

    await accept_axi_read_request(dut, 0x1000, 7)
    await send_axi_read_response(dut, (straddle_insn >> 16) & 0xFFFF)
    await jtag.wait_status(dtm, jtag.STATUS_ALL_HALTED)

    assert await read_csr(dtm, jtag.CSR_DPC) == 0x1002
    assert ((await read_csr(dtm, jtag.CSR_DCSR)) >> 6) & 7 == 4
    assert await read_csr(dtm, 0x1001) == 42


@cocotb.test()
async def debug_step_straddle_0xffe_axi_slverr(dut):
    dut.jtag_tck.value = 0
    dut.jtag_trstN.value = 0
    dut.jtag_tms.value = 1
    dut.jtag_tdi.value = 0
    await start_core_without_axi_slave(dut)

    await accept_axi_read_request(dut, 0, 7)
    await send_axi_read_response(dut, NOP)

    dtm = jtag.JtagDtm(dut)
    await dtm.reset()
    await dtm.scan_ir(dtm.IR_DMI)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE | jtag.DM_HALT_REQ)
    for _ in range(10):
        await RisingEdge(dut.clk)
        if int(dut.axi_ar_valid.value):
            dut.axi_ar_ready.value = 1
            await RisingEdge(dut.clk)
            dut.axi_ar_ready.value = 0
            await send_axi_read_response(dut, NOP)
            break
    await jtag.wait_status(dtm, jtag.STATUS_ALL_HALTED)

    await write_csr(dtm, CSR_MTVEC, 0x0040)
    await write_csr(dtm, jtag.CSR_DPC, 0x0FFE)
    dcsr = await read_csr(dtm, jtag.CSR_DCSR)
    await write_csr(dtm, jtag.CSR_DCSR, dcsr | (1 << 2))
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE | jtag.DM_RESUME_REQ)

    straddle_insn = i_type(5, 0, 0, 1)
    await accept_axi_read_request(dut, 0x0FFC, 7)
    await send_axi_read_response(dut, ((straddle_insn & 0xFFFF) << 16) | C_NOP)
    assert int(dut.status_halted.value) == 0
    assert int(dut.u_ditdah_e1.state.value) == 3

    await accept_axi_read_request(dut, 0x1000, 7)
    await send_axi_read_response(dut, 0, resp=AXI_SLVERR)
    await jtag.wait_status(dtm, jtag.STATUS_ALL_HALTED)

    assert not int(dut.axi_ar_valid.value), "Must halt before fetching trap handler"
    assert await read_csr(dtm, jtag.CSR_DPC) == 0x0040
    assert ((await read_csr(dtm, jtag.CSR_DCSR)) >> 6) & 7 == 4
    assert await read_csr(dtm, CSR_MCAUSE) == 1
    assert await read_csr(dtm, CSR_MEPC) == 0x0FFE
    assert await read_csr(dtm, CSR_MTVAL) == 0x1000
    assert await read_csr(dtm, 0x1001) == 0
