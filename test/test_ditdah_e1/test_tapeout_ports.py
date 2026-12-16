# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT

import cocotb
from cocotb.clock import Clock
from cocotb.triggers import ClockCycles, RisingEdge, Timer

from test_ditdah_e1 import (
    CSR_MCAUSE,
    CSR_MEPC,
    CSR_MIE,
    CSR_MIMPID,
    CSR_MSTATUS,
    CSR_MTVAL,
    CSR_MTVEC,
    EBREAK,
    MRET,
    NOP,
    WFI,
    csrrs,
    csrrw,
    i_type,
    j_type,
    pack_words,
    s_type,
    sparse_image,
)
from test_jtag import test_jtag as jtag


def init_inputs(
    dut,
    *,
    reset_vector=0x0,
    resethaltreq=0,
    mimpid=0x20260001,
    jtag_idcode=0x1E100001,
    nmi_vector=0x200,
):
    dut.reset.value = 1
    dut.warmReset_reset.value = 0
    dut.warm_loopback_en.value = 0
    dut.cg_enable.value = 0
    dut.axi_aw_ready.value = 0
    dut.axi_w_ready.value = 0
    dut.axi_b_valid.value = 0
    dut.axi_b_bits_resp.value = 0
    dut.axi_ar_ready.value = 0
    dut.axi_r_valid.value = 0
    dut.axi_r_bits_data.value = 0
    dut.axi_r_bits_resp.value = 0
    dut.msip_lines.value = 0
    dut.mtip_lines.value = 0
    dut.meip_lines.value = 0
    dut.nmi_nmi.value = 0
    dut.nmi_nmiVector.value = nmi_vector
    dut.jtag_tck.value = 0
    dut.jtag_trstN.value = 0
    dut.jtag_tms.value = 1
    dut.jtag_tdi.value = 0
    dut.dft_testMode.value = 0
    dut.dft_scanEnable.value = 0
    dut.boot_resetVector.value = reset_vector
    dut.boot_resethaltreq.value = resethaltreq
    dut.boot_mimpid.value = mimpid
    dut.boot_jtagIdcode.value = jtag_idcode


async def start_tapeout_core(
    dut,
    image,
    *,
    reset_vector=0x0,
    resethaltreq=0,
    mimpid=0x20260001,
    jtag_idcode=0x1E100001,
    nmi_vector=0x200,
    prot_log=None,
):
    init_inputs(
        dut,
        reset_vector=reset_vector,
        resethaltreq=resethaltreq,
        mimpid=mimpid,
        jtag_idcode=jtag_idcode,
        nmi_vector=nmi_vector,
    )
    cocotb.start_soon(Clock(dut.clk, 10, unit="ns").start())
    memory = jtag.AxiLiteRam(
        jtag.axil_bus(dut),
        dut.clk,
        reset=dut.axi_reset,
        size=16384,
    )
    memory.write(0, image)

    if prot_log is not None:
        async def capture_prot():
            while True:
                await RisingEdge(dut.clk)
                if int(dut.reset.value) == 0 and int(dut.warmReset_reset.value) == 0:
                    if int(dut.axi_ar_valid.value) and int(dut.axi_ar_ready.value):
                        prot_log.append(("ar", int(dut.axi_ar_bits_addr.value), int(dut.axi_ar_bits_prot.value)))
                    if int(dut.axi_aw_valid.value) and int(dut.axi_aw_ready.value):
                        prot_log.append(("aw", int(dut.axi_aw_bits_addr.value), int(dut.axi_aw_bits_prot.value)))

        cocotb.start_soon(capture_prot())

    await ClockCycles(dut.clk, 3)
    dut.reset.value = 0
    await ClockCycles(dut.clk, 2)
    return memory


async def read_reg(dtm, regno):
    await dtm.write(
        jtag.DM_COMMAND,
        jtag.CMD_ACCESS_REGISTER | jtag.CMD_SIZE_32 | jtag.CMD_TRANSFER | regno,
    )
    await jtag.wait_abstract(dtm)
    return await dtm.read(jtag.DM_DATA0)


async def write_reg(dtm, regno, value):
    await dtm.write(jtag.DM_DATA0, value)
    await dtm.write(
        jtag.DM_COMMAND,
        jtag.CMD_ACCESS_REGISTER | jtag.CMD_SIZE_32 | jtag.CMD_TRANSFER | jtag.CMD_WRITE | regno,
    )
    await jtag.wait_abstract(dtm)


@cocotb.test()
async def privileged_axprot_and_ndmreset_export(dut):
    """Verify awprot==3, arprot==3 (data) / 7 (inst), and systemReset_reset reflects ndmreset."""
    prog = [
        i_type(0x100, 0, 0x0, 1),          # addi x1, x0, 0x100
        i_type(0x5A, 0, 0x0, 2),           # addi x2, x0, 0x5A
        s_type(0, 2, 1, 0x2),              # sw x2, 0(x1)
        i_type(0, 1, 0x2, 3, 0x03),        # lw x3, 0(x1)
        j_type(0, 0),                      # loop
    ]
    prot_log = []
    memory = await start_tapeout_core(dut, pack_words(prog), prot_log=prot_log)
    await ClockCycles(dut.clk, 40)

    ar_inst = [p for kind, addr, p in prot_log if kind == "ar" and addr < 0x100]
    ar_data = [p for kind, addr, p in prot_log if kind == "ar" and addr == 0x100]
    aw_data = [p for kind, addr, p in prot_log if kind == "aw" and addr == 0x100]
    assert ar_inst and all(p == 7 for p in ar_inst), f"Expected inst arprot=7, got {ar_inst}"
    assert ar_data and all(p == 3 for p in ar_data), f"Expected data arprot=3, got {ar_data}"
    assert aw_data and all(p == 3 for p in aw_data), f"Expected data awprot=3, got {aw_data}"
    assert memory.read_dword(0x100, byteorder="little") == 0x5A

    # Assert dmcontrol.ndmreset via JTAG and verify systemReset_reset output toggles cleanly.
    dtm = jtag.JtagDtm(dut)
    await dtm.reset()
    await dtm.scan_ir(dtm.IR_DMI)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE)
    await Timer(1, unit="ns")
    assert int(dut.systemReset_reset.value) == 0

    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE | (1 << 1))
    await ClockCycles(dut.clk, 4)
    await Timer(1, unit="ns")
    assert int(dut.systemReset_reset.value) == 1

    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE)
    await ClockCycles(dut.clk, 4)
    await Timer(1, unit="ns")
    assert int(dut.systemReset_reset.value) == 0


@cocotb.test()
async def dft_reset_bypass_and_tck_mux(dut):
    """Verify testMode=0 keeps normal reset sync while testMode=1 bypasses reset sync and muxes jtag.tck."""
    init_inputs(dut)
    cocotb.start_soon(Clock(dut.clk, 10, unit="ns").start())

    # Normal mode (testMode=0): reset synchronizer holds released_value high after reset drops
    # until 2 clock edges pass.
    dut.reset.value = 1
    dut.dft_testMode.value = 0
    dut.dft_scanEnable.value = 0
    await ClockCycles(dut.clk, 2)
    dut.reset.value = 0
    await Timer(1, unit="ns")
    assert int(dut.u_ditdah_e1.debugModule.released_value.value) == 1, "Sync reset must stay held immediately after reset drop"
    await ClockCycles(dut.clk, 3)
    await Timer(1, unit="ns")
    assert int(dut.u_ditdah_e1.debugModule.released_value.value) == 0

    # Test mode (testMode=1): DebugClockReset.release immediately follows raw reset asynchronously.
    dut.dft_testMode.value = 1
    dut.reset.value = 1
    await Timer(1, unit="ns")
    assert int(dut.u_ditdah_e1.debugModule.released_value.value) == 1
    assert int(dut.u_ditdah_e1.debugDtm.released_value.value) == 1
    assert int(dut.u_ditdah_e1.debugDtm.released_value_0.value) == 1

    dut.reset.value = 0
    await Timer(1, unit="ns")
    assert int(dut.u_ditdah_e1.debugModule.released_value.value) == 0
    assert int(dut.u_ditdah_e1.debugDtm.released_value.value) == 0
    assert int(dut.u_ditdah_e1.debugDtm.released_value_0.value) == 0

    # With jtag_tck held low and testMode=1, clkMux routes system clock into DitDahE1JtagDtm.
    dut.jtag_tck.value = 0
    dut.jtag_trstN.value = 0  # trstN must also be bypassed in testMode=1!
    dut.jtag_tms.value = 0
    await ClockCycles(dut.clk, 2)
    await Timer(1, unit="ns")
    assert int(dut.u_ditdah_e1.debugDtm.state.value) == 1, (
        f"Expected TAP state to advance to RTI (1) on system clock when testMode=1, got {int(dut.u_ditdah_e1.debugDtm.state.value)}"
    )


@cocotb.test()
async def warm_reset_preserves_dm_and_resets_core_to_boot_vector(dut):
    """Verify warmReset keeps dmactive and data0 alive while resetting PC to runtime boot_resetVector."""
    boot_vec = 0x100
    prog = [
        i_type(0x200, 0, 0x0, 1),          # addi x1, x0, 0x200
        i_type(0x11, 0, 0x0, 2),           # addi x2, x0, 0x11
        s_type(0, 2, 1, 0x2),              # sw x2, 0(x1)
        j_type(0, 0),                      # loop
    ]
    image = sparse_image([(boot_vec, pack_words(prog))])
    memory = await start_tapeout_core(dut, image, reset_vector=boot_vec)
    await ClockCycles(dut.clk, 40)
    assert memory.read_dword(0x200, byteorder="little") == 0x11

    # Establish active JTAG debug session and stash a sentinel in DM DATA0.
    dtm = jtag.JtagDtm(dut)
    await dtm.reset()
    await dtm.scan_ir(dtm.IR_DMI)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE)
    await dtm.write(jtag.DM_DATA0, 0xCAFEBABE)
    assert await dtm.read(jtag.DM_DATA0) == 0xCAFEBABE

    # Update runtime boot_resetVector to 0x140 and place a different program there.
    new_vec = 0x140
    prog2 = [
        i_type(0x200, 0, 0x0, 1),
        i_type(0x77, 0, 0x0, 2),
        s_type(0, 2, 1, 0x2),
        j_type(0, 0),
    ]
    memory.write(new_vec, pack_words(prog2))
    dut.boot_resetVector.value = new_vec

    # Pulse warmReset_reset while keeping cold reset == 0.
    dut.warmReset_reset.value = 1
    await ClockCycles(dut.clk, 3)
    dut.warmReset_reset.value = 0
    await ClockCycles(dut.clk, 40)

    # Core executed from new runtime resetVector, AND DM survived warm reset intact!
    assert memory.read_dword(0x200, byteorder="little") == 0x77
    assert (await dtm.read(jtag.DM_CONTROL)) & jtag.DM_ACTIVE == jtag.DM_ACTIVE
    assert await dtm.read(jtag.DM_DATA0) == 0xCAFEBABE
    dmstatus = await dtm.read(jtag.DM_STATUS)
    assert dmstatus & (1 << 19), f"Expected allhavereset set after warm reset, dmstatus=0x{dmstatus:x}"


@cocotb.test()
async def resethaltreq_and_boot_straps(dut):
    """Verify resethaltreq=1 halts at runtime resetVector before insn 0 and mimpid/idcode straps take effect."""
    boot_vec = 0x180
    custom_mimpid = 0x2026ABCD
    custom_idcode = 0x5A3C0001
    # Place a store at boot_vec that must NOT execute while resethaltreq holds core halted.
    prog = [
        i_type(0x300, 0, 0x0, 1),          # addi x1, x0, 0x300
        csrrs(CSR_MIMPID, 0, 2),           # csrr x2, mimpid
        s_type(0, 2, 1, 0x2),              # sw x2, 0(x1)
        j_type(0, 0),                      # loop
    ]
    image = sparse_image([(boot_vec, pack_words(prog))])
    memory = await start_tapeout_core(
        dut,
        image,
        reset_vector=boot_vec,
        resethaltreq=1,
        mimpid=custom_mimpid,
        jtag_idcode=custom_idcode,
    )
    await ClockCycles(dut.clk, 15)
    await Timer(1, unit="ns")
    assert int(dut.status_halted.value) == 1, "Core must halt immediately on resethaltreq=1"
    assert memory.read_dword(0x300, byteorder="little") == 0, "Instruction 0 must not execute while halted"

    dtm = jtag.JtagDtm(dut)
    await dtm.reset()
    await dtm.scan_ir(dtm.IR_IDCODE)
    idcode = await dtm.scan_dr(0, 32)
    assert idcode == custom_idcode, f"Expected strapped IDCODE 0x{custom_idcode:x}, got 0x{idcode:x}"

    await dtm.scan_ir(dtm.IR_DMI)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE)
    await jtag.wait_status(dtm, jtag.STATUS_ALL_HALTED)

    dpc = await read_reg(dtm, jtag.CSR_DPC)
    dcsr = await read_reg(dtm, jtag.CSR_DCSR)
    mimpid_dbg = await read_reg(dtm, CSR_MIMPID)
    assert dpc == boot_vec, f"Expected dpc=0x{boot_vec:x}, got 0x{dpc:x}"
    assert ((dcsr >> 6) & 7) == 5, f"Expected dcsr.cause=5 (RESET_HALT), got {(dcsr >> 6) & 7}"
    assert mimpid_dbg == custom_mimpid, f"Expected debug mimpid=0x{custom_mimpid:x}, got 0x{mimpid_dbg:x}"

    # Release resethaltreq and resume; core reads mimpid CSR and stores it to 0x300.
    dut.boot_resethaltreq.value = 0
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE | jtag.DM_RESUME_REQ)
    await jtag.wait_status(dtm, jtag.STATUS_ALL_RUNNING)
    await ClockCycles(dut.clk, 40)
    assert memory.read_dword(0x300, byteorder="little") == custom_mimpid


@cocotb.test()
async def nmi_bypasses_mie_and_returns_cleanly(dut):
    """Verify nmi fires when mstatus.MIE==0, jumps to nmiVector, saves mepc/mcause, and returns via mret."""
    nmi_vec = 0x200
    # Main program at 0x0: ensure MIE=0, spin writing x4=1 until NMI sets x5=0x55, then store results.
    main_prog = [
        csrrw(CSR_MSTATUS, 0, 0),          # 0x00: mstatus = 0 (MIE=0)
        csrrw(CSR_MIE, 0, 0),              # 0x04: mie = 0
        i_type(0x300, 0, 0x0, 1),          # 0x08: x1 = 0x300
        NOP,                               # 0x0C
        NOP,                               # 0x10
        s_type(0, 5, 1, 0x2),              # 0x14: sw x5, 0(x1)
        s_type(4, 6, 1, 0x2),              # 0x18: sw x6, 4(x1) (mcause)
        s_type(8, 7, 1, 0x2),              # 0x1C: sw x7, 8(x1) (mepc)
        j_type(0, 0),                      # 0x20: loop
    ]
    nmi_handler = [
        i_type(0x55, 0, 0x0, 5),           # x5 = 0x55
        csrrs(CSR_MCAUSE, 0, 6),           # x6 = mcause
        csrrs(CSR_MEPC, 0, 7),             # x7 = mepc
        MRET,                              # return to main
    ]
    image = sparse_image([(0x0, pack_words(main_prog)), (nmi_vec, pack_words(nmi_handler))])
    memory = await start_tapeout_core(dut, image, nmi_vector=nmi_vec)

    await ClockCycles(dut.clk, 6)
    dut.nmi_nmi.value = 1
    await ClockCycles(dut.clk, 2)
    dut.nmi_nmi.value = 0
    await ClockCycles(dut.clk, 80)

    assert memory.read_dword(0x300, byteorder="little") == 0x55, "NMI handler must execute even with MIE==0"
    assert memory.read_dword(0x304, byteorder="little") == 0x80000000, "Expected NMI mcause=0x80000000"
    saved_mepc = memory.read_dword(0x308, byteorder="little")
    assert 0x0 <= saved_mepc <= 0x20, f"Unexpected NMI mepc=0x{saved_mepc:x}"


@cocotb.test()
async def external_clock_gating_wakes_on_irq_nmi_and_jtag(dut):
    """Verify continuous external ICG wakes from stopped core_clk on MTIP/MEIP, 1-cycle NMI, and cold JTAG (dmactive==0)."""
    irq_vec = 0x100
    nmi_vec = 0x200
    # Program:
    # 0x00: mtvec = 0x100, mie = 0x880 (MEIE|MTIE), mstatus = 0x8 (MIE)
    # 0x18: WFI #1 (woken by MTIP -> writes 0x111 to 0x300)
    # 0x1C: WFI #2 (woken by MEIP -> writes 0x112 to 0x308)
    # 0x20: mstatus = 0 (MIE=0), WFI #3 (woken by 1-cycle NMI -> writes 0x222 to 0x304)
    # 0x28: WFI #4 (woken & halted by JTAG from dmactive==0 with cg_enable continuously 1!)
    prog = [
        i_type(irq_vec, 0, 0x0, 1),        # 0x00
        csrrw(CSR_MTVEC, 1, 0),            # 0x04
        i_type(0x880 - 0x1000, 0, 0x0, 1), # 0x08: addi -0x780 -> low 12 bits = 0x880 (MEIE|MTIE)
        csrrw(CSR_MIE, 1, 0),              # 0x0C
        i_type(8, 0, 0x0, 1),              # 0x10
        csrrw(CSR_MSTATUS, 1, 0),          # 0x14
        i_type(0x300, 0, 0x0, 2),          # 0x18
        WFI,                               # 0x1C: sleep #1 (MTIP wake)
        WFI,                               # 0x20: sleep #2 (MEIP wake)
        csrrw(CSR_MSTATUS, 0, 0),          # 0x24: disable MIE
        WFI,                               # 0x28: sleep #3 (1-cycle NMI wake)
        WFI,                               # 0x2C: sleep #4 (JTAG wake from dmactive==0)
        j_type(0, 0),                      # 0x30
    ]
    irq_handler = [
        csrrs(CSR_MCAUSE, 0, 4),           # x4 = mcause
        i_type(0x111, 0, 0x0, 3),
        s_type(0, 4, 2, 0x2),              # mem[0x300] = latest IRQ mcause
        s_type(8, 3, 2, 0x2),              # mem[0x308] = 0x111
        MRET,
    ]
    nmi_handler = [
        i_type(0x222, 0, 0x0, 3),
        s_type(4, 3, 2, 0x2),              # mem[0x304] = 0x222
        MRET,
    ]
    image = sparse_image(
        [
            (0x0, pack_words(prog)),
            (irq_vec, pack_words(irq_handler)),
            (nmi_vec, pack_words(nmi_handler)),
        ]
    )
    memory = await start_tapeout_core(dut, image, nmi_vector=nmi_vec)
    # Keep cg_enable = 1 continuously for the entire test (NO bypass!).
    dut.cg_enable.value = 1

    async def wait_stopped():
        for _ in range(80):
            await RisingEdge(dut.clk)
            if int(dut.status_sleep.value) == 1 and int(dut.status_debugWake.value) == 0:
                break
        assert int(dut.status_sleep.value) == 1
        assert int(dut.status_debugWake.value) == 0
        await ClockCycles(dut.clk, 2)
        edges_before = int(dut.core_clk_edges.value)
        await ClockCycles(dut.clk, 10)
        assert int(dut.core_clk_edges.value) == edges_before, "ICG must stop core_clk while sleeping"

    # 1. Sleep #1 -> wake via MTIP (timer IRQ).
    await wait_stopped()
    dut.mtip_lines.value = 1
    await ClockCycles(dut.clk, 3)
    dut.mtip_lines.value = 0
    await ClockCycles(dut.clk, 40)
    assert memory.read_dword(0x300, byteorder="little") == 0x80000007, "MTIP failed to wake clock-gated core"

    # 2. Sleep #2 -> wake via MEIP (external IRQ).
    await wait_stopped()
    dut.meip_lines.value = 1
    await ClockCycles(dut.clk, 3)
    dut.meip_lines.value = 0
    await ClockCycles(dut.clk, 40)
    assert memory.read_dword(0x300, byteorder="little") == 0x8000000B, "MEIP failed to wake clock-gated core"

    # 3. Sleep #3 (MIE==0) -> wake via a SINGLE 1-cycle NMI pulse!
    await wait_stopped()
    dut.nmi_nmi.value = 1
    await ClockCycles(dut.clk, 1)
    dut.nmi_nmi.value = 0
    await ClockCycles(dut.clk, 40)
    assert memory.read_dword(0x304, byteorder="little") == 0x222, "1-cycle NMI pulse failed to wake clock-gated core"

    # 4. Sleep #4 with dmactive==0 and core_clk COMPLETELY STOPPED (cg_enable STILL 1!):
    # JTAG connects cold via aonClock, activates DM, and halts the sleeping core with zero deadlock!
    await wait_stopped()
    dtm = jtag.JtagDtm(dut)
    await dtm.reset()
    await dtm.scan_ir(dtm.IR_DMI)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE)
    await ClockCycles(dut.clk, 4)
    await Timer(1, unit="ns")
    assert int(dut.status_debugWake.value) == 1, "Cold JTAG dmactive=1 must assert debugWake via aonClock"

    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE | jtag.DM_HALT_REQ)
    await jtag.wait_status(dtm, jtag.STATUS_ALL_HALTED)
    assert int(dut.status_halted.value) == 1
    assert await read_reg(dtm, jtag.CSR_DPC) == 0x30


@cocotb.test()
async def warm_reset_ndmreset_loopback_no_oscillation(dut):
    """Verify warmReset = ext_warm | ndmreset_o has zero oscillation on odd/even widths and no false ndmreset_o or premature haveReset."""
    boot_vec = 0x100
    prog = [
        i_type(0x280, 0, 0x0, 1),          # addi x1, x0, 0x280
        i_type(0x33, 0, 0x0, 2),           # addi x2, x0, 0x33
        s_type(0, 2, 1, 0x2),              # sw x2, 0(x1)
        j_type(0, 0),                      # loop
    ]
    image = sparse_image([(boot_vec, pack_words(prog))])
    memory = await start_tapeout_core(dut, image, reset_vector=boot_vec)
    dut.warm_loopback_en.value = 1
    await ClockCycles(dut.clk, 30)
    assert memory.read_dword(0x280, byteorder="little") == 0x33

    dtm = jtag.JtagDtm(dut)
    await dtm.reset()
    await dtm.scan_ir(dtm.IR_DMI)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE)

    # 1. External warmReset pulses (3 cycles odd, 4 cycles even) must NEVER pulse systemReset_reset
    # nor prematurely set allhavereset while warmReset_reset is still high.
    for width in (3, 4):
        await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE | (1 << 28))  # ackhavereset
        dmstatus = await dtm.read(jtag.DM_STATUS)
        assert (dmstatus & (1 << 19)) == 0
        dut.warmReset_reset.value = 1
        for _ in range(width):
            await RisingEdge(dut.clk)
            await Timer(1, unit="ns")
            assert int(dut.systemReset_reset.value) == 0, "External warmReset must never pulse ndmreset_o"
        # While warmReset is still asserted, allhavereset must still be 0.
        dmstatus_held = await dtm.read(jtag.DM_STATUS)
        assert (dmstatus_held & (1 << 19)) == 0, "haveReset must not assert while warmReset is still high"
        dut.warmReset_reset.value = 0
        await ClockCycles(dut.clk, 6)
        dmstatus_after = await dtm.read(jtag.DM_STATUS)
        assert dmstatus_after & (1 << 19), "haveReset must assert after warmReset releases"

    # 2. Assert dmcontrol.ndmreset=1 looped back into warmReset for odd (5) and even (6) cycle counts:
    # must stay cleanly asserted with zero oscillation, preserve dmactive, and reboot to boot_resetVector.
    for hold_cycles, sentinel in ((5, 0x44), (6, 0x55)):
        prog_new = [
            i_type(0x280, 0, 0x0, 1),
            i_type(sentinel, 0, 0x0, 2),
            s_type(0, 2, 1, 0x2),
            j_type(0, 0),
        ]
        memory.write(boot_vec, pack_words(prog_new))
        await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE | (1 << 1))
        for _ in range(hold_cycles):
            await RisingEdge(dut.clk)
            await Timer(1, unit="ns")
            assert int(dut.systemReset_reset.value) == 1, "ndmreset_o must stay stably asserted without oscillation"
        await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE)
        await ClockCycles(dut.clk, 40)
        assert int(dut.systemReset_reset.value) == 0
        assert (await dtm.read(jtag.DM_CONTROL)) & jtag.DM_ACTIVE == jtag.DM_ACTIVE
        assert memory.read_dword(0x280, byteorder="little") == sentinel


@cocotb.test()
async def lockup_status_single_fault_vs_double_fault_and_recovery(dut):
    """Verify status_lockup stays 0 on a recoverable trap, asserts on double fault, and clears on warm reset and debug resume."""
    handler_vec = 0x80
    recoverable_prog = [
        i_type(handler_vec, 0, 0x0, 1),    # 0x00: x1 = 0x80
        csrrw(CSR_MTVEC, 1, 0),            # 0x04: mtvec = 0x80
        0x00000000,                        # 0x08: illegal instruction (single recoverable trap)
        j_type(0, 0),                      # 0x0C
    ]
    recoverable_handler = [
        i_type(0x240, 0, 0x0, 2),          # 0x80: x2 = 0x240
        i_type(0x42, 0, 0x0, 3),           # 0x84: x3 = 0x42
        s_type(0, 3, 2, 0x2),              # 0x88: sw x3, 0(x2)
        j_type(0, 0),                      # 0x8C: loop safely
    ]
    safe_boot = [
        i_type(0x244, 0, 0x0, 2),
        i_type(0x7E, 0, 0x0, 3),
        s_type(0, 3, 2, 0x2),
        j_type(0, 0),
    ]
    image = sparse_image(
        [
            (0x0, pack_words(recoverable_prog)),
            (handler_vec, pack_words(recoverable_handler)),
            (0x100, pack_words(safe_boot)),
            (0x140, pack_words([0x00000000, 0x00000000])),
        ]
    )
    memory = await start_tapeout_core(dut, image, reset_vector=0x0)
    await ClockCycles(dut.clk, 40)
    await Timer(1, unit="ns")
    assert memory.read_dword(0x240, byteorder="little") == 0x42
    assert int(dut.status_lockup.value) == 0, "Single recoverable trap must not assert status_lockup"

    # Trigger double fault: boot at 0x140 (illegal instruction), mtvec resets to 0x0; overwrite 0x0 with illegal.
    memory.write(0x0, pack_words([0x00000000, 0x00000000]))
    dut.boot_resetVector.value = 0x140
    dut.warmReset_reset.value = 1
    await ClockCycles(dut.clk, 3)
    dut.warmReset_reset.value = 0
    await ClockCycles(dut.clk, 20)
    await Timer(1, unit="ns")
    assert int(dut.status_lockup.value) == 1, "Expected status_lockup=1 on trap-at-mtvec double fault"

    # Recovery path 1: warm reset to valid program clears status_lockup.
    dut.boot_resetVector.value = 0x100
    dut.warmReset_reset.value = 1
    await ClockCycles(dut.clk, 3)
    dut.warmReset_reset.value = 0
    await ClockCycles(dut.clk, 30)
    await Timer(1, unit="ns")
    assert int(dut.status_lockup.value) == 0, "Warm reset must clear status_lockup"
    assert memory.read_dword(0x244, byteorder="little") == 0x7E

    # Recovery path 2: re-enter double fault, halt via JTAG, redirect dpc to valid code, and resume.
    dut.boot_resetVector.value = 0x140
    dut.warmReset_reset.value = 1
    await ClockCycles(dut.clk, 3)
    dut.warmReset_reset.value = 0
    await ClockCycles(dut.clk, 20)
    await Timer(1, unit="ns")
    assert int(dut.status_lockup.value) == 1

    dtm = jtag.JtagDtm(dut)
    await dtm.reset()
    await dtm.scan_ir(dtm.IR_DMI)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE | jtag.DM_HALT_REQ)
    await jtag.wait_status(dtm, jtag.STATUS_ALL_HALTED)
    await write_reg(dtm, jtag.CSR_DPC, 0x100)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE | jtag.DM_RESUME_REQ)
    await jtag.wait_status(dtm, jtag.STATUS_ALL_RUNNING)
    await ClockCycles(dut.clk, 20)
    await Timer(1, unit="ns")
    assert int(dut.status_lockup.value) == 0, "Debug resume must clear status_lockup"


@cocotb.test()
async def warm_reset_during_abstract_command_clears_busy_and_reports_cmderr(dut):
    """Verify warmReset during an in-flight DM abstract command clears abstractBusy and sets cmderr=4 without wedging DM."""
    prog = [
        i_type(0x100, 0, 0x0, 1),
        j_type(0, 0),
    ]
    memory = await start_tapeout_core(dut, pack_words(prog), reset_vector=0x0)
    await ClockCycles(dut.clk, 15)

    dtm = jtag.JtagDtm(dut)
    await dtm.reset()
    await dtm.scan_ir(dtm.IR_DMI)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE | jtag.DM_HALT_REQ)
    await jtag.wait_status(dtm, jtag.STATUS_ALL_HALTED)

    # Pause AXI read responses so an abstract memory read stays in-flight (abstractBusy==1).
    memory.read_if.r_channel.pause = True
    await dtm.write(jtag.DM_DATA1, 0x00000100)
    await dtm.write(
        jtag.DM_COMMAND,
        jtag.CMD_ACCESS_MEMORY | jtag.CMD_SIZE_32,
    )
    abstractcs = await dtm.read(jtag.DM_ABSTRACTCS)
    assert abstractcs & (1 << 12), f"Expected abstractcs.busy=1 while AXI R is paused, got 0x{abstractcs:x}"

    # Pulse warmReset while the abstract command is active, then release AXI pause.
    dut.warmReset_reset.value = 1
    await ClockCycles(dut.clk, 3)
    memory.read_if.r_channel.pause = False
    dut.warmReset_reset.value = 0
    await ClockCycles(dut.clk, 10)

    abstractcs_after = await dtm.read(jtag.DM_ABSTRACTCS)
    assert (abstractcs_after & (1 << 12)) == 0, f"warmReset must clear abstractcs.busy, got 0x{abstractcs_after:x}"
    cmderr = (abstractcs_after >> 8) & 0x7
    assert cmderr == 4, f"Expected cmderr=4 (HALT_OR_RESUME) after warmReset mid-command, got {cmderr}"

    # Clear cmderr (W1C), re-halt, and verify subsequent abstract command succeeds cleanly.
    await dtm.write(jtag.DM_ABSTRACTCS, 0x7 << 8)
    await dtm.write(jtag.DM_CONTROL, jtag.DM_ACTIVE | jtag.DM_HALT_REQ)
    await jtag.wait_status(dtm, jtag.STATUS_ALL_HALTED)
    dpc = await read_reg(dtm, jtag.CSR_DPC)
    assert dpc in (0x0, 0x4), f"Expected clean post-recovery abstract dpc read, got 0x{dpc:x}"
