# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT

import cocotb
from cocotb.triggers import ClockCycles, RisingEdge

import test_jtag as jtag
from test_ditdah_e1.test_ditdah_e1 import (
    CSR_MCAUSE, CSR_MEPC, CSR_MIE, CSR_MSTATUS, CSR_MTVEC,
    accept_axi_read_request, csrrw, i_type, send_axi_read_response,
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


@cocotb.test()
async def debug_read_waits_for_speculative_fetch(dut):
    dut.jtag_tck.value = 0
    dut.jtag_trstN.value = 0
    dut.jtag_tms.value = 1
    dut.jtag_tdi.value = 0
    await start_core_without_axi_slave(dut)
    await accept_axi_read_request(dut, 0, 6)
    await accept_axi_read_request(dut, 4, 6)
    await send_axi_read_response(dut, 0x10500073)
    await ClockCycles(dut.clk, 2)
    assert int(dut.status_sleep.value)

    dtm = jtag.JtagDtm(dut)
    await dtm.reset()
    await dtm.scan_ir(dtm.IR_DMI)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE | jtag.DM_HALT_REQ)
    await jtag.wait_status(dtm, jtag.STATUS_ALL_HALTED)
    await dtm.write(jtag.DM_DATA1, 0x100)
    await dtm.write(jtag.DM_COMMAND, jtag.CMD_ACCESS_MEMORY | jtag.CMD_SIZE_32)
    assert await dtm.read(jtag.DM_ABSTRACTCS) & (1 << 12)
    assert not int(dut.axi_ar_valid.value)

    await send_axi_read_response(dut, 0, resp=2)
    await accept_axi_read_request(dut, 0x100, 2)
    await send_axi_read_response(dut, 0x12345678)
    await jtag.wait_abstract(dtm)
    assert await dtm.read(jtag.DM_DATA0) == 0x12345678


@cocotb.test()
async def sleep_halt_beats_simultaneous_irq(dut):
    dut.jtag_tck.value = 0
    dut.jtag_trstN.value = 0
    dut.jtag_tms.value = 1
    dut.jtag_tdi.value = 0
    dut.msip_lines.value = 0
    dut.mtip_lines.value = 0
    dut.meip_lines.value = 0
    await start_core_without_axi_slave(dut)

    # Program mtvec=0x40, mstatus.MIE=1 (8), mie.MSIE=1 (8), then WFI at 0x14.
    prog = [
        (0x00, i_type(0x40, 0, 0, 1)),
        (0x04, csrrw(CSR_MTVEC, 1, 0)),
        (0x08, i_type(8, 0, 0, 1)),
        (0x0C, csrrw(CSR_MSTATUS, 1, 0)),
        (0x10, csrrw(CSR_MIE, 1, 0)),
        (0x14, 0x10500073),
    ]
    for addr, insn in prog:
        await accept_axi_read_request(dut, addr, 6)
        await send_axi_read_response(dut, insn)
    # Drain the already-offered speculative prefetch for 0x18 before sleep quiesces.
    await ClockCycles(dut.clk, 2)
    assert int(dut.status_sleep.value) == 0
    await accept_axi_read_request(dut, 0x18, 6)
    await send_axi_read_response(dut, 0x00000013)
    await ClockCycles(dut.clk, 2)
    assert int(dut.status_sleep.value) == 1
    assert int(dut.axi_ar_valid.value) == 0

    dtm = jtag.JtagDtm(dut)
    await dtm.reset()
    await dtm.scan_ir(dtm.IR_DMI)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE)

    # Fire MSIP on the exact cycle debugHaltReq asserts while sleeping.
    async def inject_simultaneous_irq():
        while True:
            await RisingEdge(dut.clk)
            if int(dut.u_ditdah_e1.debugModule.haltReq.value) == 1:
                dut.msip_lines.value = 1
                break

    watcher = cocotb.start_soon(inject_simultaneous_irq())
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE | jtag.DM_HALT_REQ)
    await watcher
    await jtag.wait_status(dtm, jtag.STATUS_ALL_HALTED)
    dut.msip_lines.value = 0

    dpc = await read_csr(dtm, jtag.CSR_DPC)
    dcsr = await read_csr(dtm, jtag.CSR_DCSR)
    mepc = await read_csr(dtm, CSR_MEPC)
    mcause = await read_csr(dtm, CSR_MCAUSE)
    mstatus = await read_csr(dtm, CSR_MSTATUS)
    assert dpc == 0x18, f"Expected dpc=0x18 (WFI next PC), got 0x{dpc:x}"
    assert ((dcsr >> 6) & 7) == 3, f"Expected halt cause HALT_REQUEST (3), got {(dcsr >> 6) & 7}"
    assert mepc == 0, f"mepc must be untouched when haltReq beats IRQ, got 0x{mepc:x}"
    assert mcause == 0, f"mcause must be untouched when haltReq beats IRQ, got 0x{mcause:x}"
    assert mstatus == 0x1808, f"mstatus must be untouched (0x1808), got 0x{mstatus:x}"


@cocotb.test()
async def debug_step_halts_on_fetch_error(dut):
    dut.jtag_tck.value = 0
    dut.jtag_trstN.value = 0
    dut.jtag_tms.value = 1
    dut.jtag_tdi.value = 0
    await start_core_without_axi_slave(dut)

    # Accept initial fetch at 0x0 and return NOP so core advances cleanly, then halt.
    await accept_axi_read_request(dut, 0, 6)
    await send_axi_read_response(dut, 0x00000013)

    dtm = jtag.JtagDtm(dut)
    await dtm.reset()
    await dtm.scan_ir(dtm.IR_DMI)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE | jtag.DM_HALT_REQ)
    # Drain any pending AR while halting.
    for _ in range(10):
        await RisingEdge(dut.clk)
        if int(dut.axi_ar_valid.value):
            dut.axi_ar_ready.value = 1
            await RisingEdge(dut.clk)
            dut.axi_ar_ready.value = 0
            await send_axi_read_response(dut, 0x00000013)
            break
    await jtag.wait_status(dtm, jtag.STATUS_ALL_HALTED)

    # Program mtvec=0x40, dpc=0x80, dcsr.step=1, then resume.
    await write_csr(dtm, CSR_MTVEC, 0x40)
    await write_csr(dtm, jtag.CSR_DPC, 0x80)
    dcsr = await read_csr(dtm, jtag.CSR_DCSR)
    await write_csr(dtm, jtag.CSR_DCSR, dcsr | (1 << 2))
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE | jtag.DM_RESUME_REQ)

    # Return SLVERR on the stepped fetch at 0x80.
    await accept_axi_read_request(dut, 0x80, 6)
    await send_axi_read_response(dut, 0, resp=2)

    await jtag.wait_status(dtm, jtag.STATUS_ALL_HALTED)
    assert not int(dut.axi_ar_valid.value), "Must halt before fetching trap handler"
    assert await read_csr(dtm, jtag.CSR_DPC) == 0x40
    assert ((await read_csr(dtm, jtag.CSR_DCSR)) >> 6) & 7 == 4
    assert await read_csr(dtm, CSR_MCAUSE) == 1
    assert await read_csr(dtm, CSR_MEPC) == 0x80
