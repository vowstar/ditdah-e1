# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""Unit tests for optional minimal security-island PMP (pmpEntries=0/4/8)."""

import os

import cocotb
from cocotb.triggers import RisingEdge, with_timeout

from test_ditdah_e1 import (
    C_NOP, CSR_MCAUSE, CSR_MEPC, CSR_MTVAL, CSR_MTVEC, assert_trace, c_branch,
    c_ebreak, c_j, collect_trace, csrrs, csrrw, i_type, j_type, pack_halfwords,
    pack_words, s_type, serve_axi_reads, start_core,
    start_core_without_axi_slave,
)

CSR_PMPCFG0 = 0x3A0
CSR_PMPCFG1 = 0x3A1
CSR_PMPCFG2 = 0x3A2
CSR_PMPCFG3 = 0x3A3
CSR_PMPADDR0 = 0x3B0
CSR_PMPADDR1 = 0x3B1
CSR_PMPADDR2 = 0x3B2
CSR_PMPADDR3 = 0x3B3
CSR_PMPADDR4 = 0x3B4
CSR_PMPADDR15 = 0x3BF

PMP_R = 1 << 0
PMP_W = 1 << 1
PMP_X = 1 << 2
PMP_OFF = 0 << 3
PMP_TOR = 1 << 3
PMP_NA4 = 2 << 3
PMP_NAPOT = 3 << 3
PMP_L = 1 << 7


def napot_addr(base, size):
    assert (size >= 8) and ((size & (size - 1)) == 0)
    assert (base & (size - 1)) == 0
    return (base >> 2) | ((size >> 3) - 1)


def load_imm32(rd, value):
    low12 = value & 0xFFF
    hi20 = (value + (0x1000 if (low12 & 0x800) else 0)) & 0xFFFFF000
    imm12_signed = low12 - 0x1000 if (low12 & 0x800) else low12
    return [hi20 | (rd << 7) | 0x37, i_type(imm12_signed, rd, 0, rd)]


@cocotb.test(skip=int(os.environ.get("TEST_PMP_ENTRIES", "0")) != 0)
@cocotb.parametrize(csr=[CSR_PMPCFG0, CSR_PMPADDR0])
async def pmp_csrs_trap_when_disabled(dut, csr):
    insn = csrrs(csr, 0, 1)
    await start_core(dut, pack_words([insn]))
    event, = await with_timeout(collect_trace(dut, 1), 10, "us")
    assert_trace(event, 0, insn, trap=True, cause=1, next_pc=0)
    assert event["mcause"] == 2


@cocotb.test(skip=int(os.environ.get("TEST_PMP_ENTRIES", "0")) == 0)
async def pmp_load_store_fetch_enforcement_and_lock(dut):
    trap_handler = 0x0C0
    cfg_locked = (0x8B << 24) | (0x00 << 16) | (0x98 << 8) | 0x91
    cfg_lui, cfg_addi = load_imm32(2, cfg_locked)

    words = [
        i_type(trap_handler, 0, 0, 1),          # 0x00: x1 = 0x0c0
        csrrw(CSR_MTVEC, 1, 0),                 # 0x04: mtvec = 0x0c0
        i_type(PMP_NA4 | PMP_W, 0, 0, 2),       # 0x08: WARL (R=0, W=1)
        csrrw(CSR_PMPCFG0, 2, 0),               # 0x0c
        csrrs(CSR_PMPCFG0, 0, 3),               # 0x10: x3 == PMP_NA4
        i_type(0x200 >> 2, 0, 0, 2),            # 0x14: pmpaddr0 = 0x80
        csrrw(CSR_PMPADDR0, 2, 0),              # 0x18
        i_type(napot_addr(0x210, 16), 0, 0, 2), # 0x1c: pmpaddr1 = NAPOT 16B @ 0x210
        csrrw(CSR_PMPADDR1, 2, 0),              # 0x20
        i_type(0x220 >> 2, 0, 0, 2),            # 0x24: pmpaddr2 = 0x88 (TOR lower)
        csrrw(CSR_PMPADDR2, 2, 0),              # 0x28
        i_type(0x240 >> 2, 0, 0, 2),            # 0x2c: pmpaddr3 = 0x90 (TOR upper)
        csrrw(CSR_PMPADDR3, 2, 0),              # 0x30
        cfg_lui,                                # 0x34
        cfg_addi,                               # 0x38
        csrrw(CSR_PMPCFG0, 2, 0),               # 0x3c: lock entries 0,1,3
        csrrw(CSR_PMPCFG0, 0, 0),               # 0x40: ignored (locked)
        csrrw(CSR_PMPADDR0, 0, 0),              # 0x44: ignored (locked)
        csrrw(CSR_PMPADDR2, 0, 0),              # 0x48: ignored (TOR-locked via entry 3)
        csrrs(CSR_PMPCFG0, 0, 4),               # 0x4c: x4 == cfg_locked
        csrrs(CSR_PMPADDR0, 0, 5),              # 0x50: x5 == 0x80
        csrrs(CSR_PMPADDR2, 0, 6),              # 0x54: x6 == 0x88
        i_type(0x200, 0, 0, 7),                 # 0x58: x7 = 0x200
        i_type(0, 7, 2, 8, opcode=0x03),        # 0x5c: lw x8, 0(x7) -> ALLOWED
        s_type(0, 8, 7, 2),                     # 0x60: sw x8, 0(x7) -> STORE FAULT
        i_type(0x14, 7, 2, 9, opcode=0x03),     # 0x64: lw x9, 0x14(x7) -> LOAD FAULT
        s_type(0x20, 1, 7, 2),                  # 0x68: sw x1, 0x20(x7) -> ALLOWED
        i_type(0x20, 7, 2, 10, opcode=0x03),    # 0x6c: lw x10, 0x20(x7) -> ALLOWED
        j_type(0x220 - 0x70, 0),                # 0x70: jal x0, 0x220 -> FETCH FAULT
    ]
    while len(words) < (trap_handler // 4):
        words.append(0x00000013)
    words.extend([
        csrrs(0x342, 0, 11),
        csrrs(0x343, 0, 12),
        csrrs(0x341, 0, 13),
        i_type(4, 13, 0, 14),
        csrrw(0x341, 14, 0),
        0x30200073,
    ])
    while len(words) < (0x200 // 4):
        words.append(0x00000013)
    words.append(0xCAFEBABE)

    await start_core(dut, pack_words(words))
    events = await with_timeout(collect_trace(dut, 48), 30, "us")

    assert next(e for e in events if e["pc"] == 0x10 and not e["trap"])["rd_wdata"] == PMP_NA4
    assert next(e for e in events if e["pc"] == 0x4c and not e["trap"])["rd_wdata"] == cfg_locked
    assert next(e for e in events if e["pc"] == 0x50 and not e["trap"])["rd_wdata"] == (0x200 >> 2)
    assert next(e for e in events if e["pc"] == 0x54 and not e["trap"])["rd_wdata"] == (0x220 >> 2)
    assert next(e for e in events if e["pc"] == 0x5c and not e["trap"])["rd_wdata"] == 0xCAFEBABE
    sw_fault = next(e for e in events if e["pc"] == 0x60 and e["trap"])
    assert (sw_fault["mcause"], sw_fault["mtval"], sw_fault["cause"]) == (7, 0x200, 12)
    lw_fault = next(e for e in events if e["pc"] == 0x64 and e["trap"])
    assert (lw_fault["mcause"], lw_fault["mtval"], lw_fault["cause"]) == (5, 0x214, 11)
    assert next(e for e in events if e["pc"] == 0x6c and not e["trap"])["rd_wdata"] == trap_handler
    fetch_fault = next(e for e in events if e["pc"] == 0x220 and e["trap"])
    assert (fetch_fault["mcause"], fetch_fault["mtval"], fetch_fault["cause"]) == (1, 0x220, 10)


@cocotb.test(skip=int(os.environ.get("TEST_PMP_ENTRIES", "0")) == 0)
async def pmp_entry0_tor_priority_and_napot_all_ones(dut):
    # Test:
    # 1. Entry 0 TOR [0, 0x100) unlocked (L=0, R=W=X=0) overrides entry 1 NAPOT all-1s (L=1, R=X=1, no W)!
    #    In M-mode, a matching entry with L=0 grants access regardless of R/W/X, AND priority goes to lowest index!
    #    So store to 0x080 (matches entry 0 TOR L=0) SUCCEEDS, while store to 0x200 (misses entry 0, hits entry 1 all-1s L=1 R+X) FAULTS!
    # 2. Also verify unimplemented pmpcfg1..3 / pmpaddr4..15 read/write WARL-0 when pmpEntries == 4.
    pmp_entries = int(os.environ.get("TEST_PMP_ENTRIES", "0"))
    cfg0 = ((PMP_L | PMP_NAPOT | PMP_R | PMP_X) << 8) | PMP_TOR  # entry0=TOR L=0, entry1=NAPOT L=1 R|X
    cfg_lui, cfg_addi = load_imm32(2, cfg0)
    words = [
        i_type(0x0A0, 0, 0, 1),                 # 0x00: mtvec = 0x0A0
        csrrw(CSR_MTVEC, 1, 0),                 # 0x04
        # Write 0xffffffff to unimplemented upper CSRs to check WARL-0 on pmp4
        i_type(-1, 0, 0, 3),                    # 0x08: x3 = 0xffffffff
        csrrw(CSR_PMPCFG2, 3, 0),               # 0x0c
        csrrs(CSR_PMPCFG2, 0, 4),               # 0x10: x4 == 0
        csrrw(CSR_PMPADDR15, 3, 0),             # 0x14
        csrrs(CSR_PMPADDR15, 0, 5),             # 0x18: x5 == 0
        csrrw(CSR_PMPCFG1, 3, 0),               # 0x1c
        csrrs(CSR_PMPCFG1, 0, 6),               # 0x20: x6 == 0 (on pmp4)
        csrrw(CSR_PMPADDR4, 3, 0),              # 0x24
        csrrs(CSR_PMPADDR4, 0, 7),              # 0x28: x7 == 0 (on pmp4)
        # Program entry 0 TOR upper = 0x100 >> 2, entry 1 NAPOT all-1s = 0xffffffff
        i_type(0x100 >> 2, 0, 0, 2),            # 0x2c
        csrrw(CSR_PMPADDR0, 2, 0),              # 0x30
        csrrw(CSR_PMPADDR1, 3, 0),              # 0x34: pmpaddr1 = 0xffffffff (all-1s covers full 4 GiB!)
        cfg_lui,                                # 0x38
        cfg_addi,                               # 0x3c
        csrrw(CSR_PMPCFG0, 2, 0),               # 0x40
        # Store to 0x080: hits entry 0 (TOR [0, 0x100), L=0) -> ALLOWED (overrides locked entry 1!)
        i_type(0x080, 0, 0, 8),                 # 0x44
        s_type(0, 1, 8, 2),                     # 0x48: sw x1, 0(x8) -> ALLOWED
        i_type(0, 8, 2, 9, opcode=0x03),        # 0x4c: lw x9, 0(x8) -> 0x0A0
        # Store to 0x200: misses entry 0, hits entry 1 (all-1s NAPOT L=1 R|X, no W) -> STORE FAULT (mcause=7)
        i_type(0x200, 0, 0, 10),                # 0x50
        s_type(0, 1, 10, 2),                    # 0x54: sw x1, 0(x10) -> FAULT!
    ]
    await start_core(dut, pack_words(words))
    events = await with_timeout(collect_trace(dut, len(words)), 20, "us")
    assert events[4]["rd_wdata"] == 0
    assert events[6]["rd_wdata"] == 0
    if pmp_entries == 4:
        assert events[8]["rd_wdata"] == 0
        assert events[10]["rd_wdata"] == 0
    assert events[18]["trap"] == 0
    assert events[19]["rd_wdata"] == 0x0A0
    assert events[21]["trap"] == 1
    assert (events[21]["mcause"], events[21]["mtval"]) == (7, 0x200)


@cocotb.test(skip=int(os.environ.get("TEST_PMP_ENTRIES", "0")) == 0)
async def pmp_csrw_no_speculative_fetch_leak(dut):
    # Verify ZERO AXI AR read is ever issued to a newly PMP-locked next PC after csrw:
    # - Case A (held & hit): lw at 0x14 lets 0x18 prefetch into `held`, then
    #   csrw pmpcfg0 at 0x18 locks 0x1c -> suppressHeldChain blocks `chain` (zero AR ever).
    # - Case B (1-WS fetchArFire): jal to 0x28 lets pre-retirement speculative prefetch
    #   of 0x2c be discarded via `stale`; zero AR is issued after csrw commits.
    cfg0 = (PMP_L | PMP_NA4) | ((PMP_L | PMP_NA4) << 8)
    words = [
        i_type(0x040, 0, 0, 1),                 # 0x00: mtvec = 0x40
        csrrw(CSR_MTVEC, 1, 0),                 # 0x04
        i_type(0x01C >> 2, 0, 0, 2),            # 0x08: pmpaddr0 = 0x01c >> 2
        csrrw(CSR_PMPADDR0, 2, 0),              # 0x0c
        i_type(PMP_L | PMP_NA4, 0, 0, 2),       # 0x10: x2 = L | NA4 | 0
        i_type(0, 0, 2, 3, opcode=0x03),        # 0x14: lw x3, 0(x0) -> holds 0x18 in prefetch buffer
        csrrw(CSR_PMPCFG0, 2, 0),               # 0x18: held&hit csrw pmpcfg0 locks 0x1c!
        0x00000013,                             # 0x1c: MUST NEVER be fetched on AXI AR!
        i_type(0x02C >> 2, 0, 0, 4),            # 0x20: (unused)
    ]
    while len(words) < (0x040 // 4):
        words.append(0x00000013)
    # Trap handler at 0x40: verify first fault, then test Case B (jal -> fetchArFire csrw)
    words.extend([
        i_type(0x02C >> 2, 0, 0, 4),            # 0x40: pmpaddr1 = 0x02c >> 2
        csrrw(CSR_PMPADDR1, 4, 0),              # 0x44
        *load_imm32(5, cfg0),                   # 0x48..0x4c: x5 = entry0 + entry1 locked
        j_type(0x028 - 0x50, 0),                # 0x50: jal x0, 0x28 (no prefetch!)
    ])
    words[0x28 // 4] = csrrw(CSR_PMPCFG0, 5, 0) # 0x28: fetchArFire csrw pmpcfg0 locks 0x2c!
    words[0x2C // 4] = 0x00000013               # 0x2c: MUST NEVER be fetched on AXI AR!

    await start_core(dut, pack_words(words))
    leaked_ar = []
    seen_case_b_csrw = False
    faults = set()
    for _ in range(160):
        await RisingEdge(dut.clk)
        if int(dut.trace_valid.value) and int(dut.trace_pc.value) == 0x28:
            seen_case_b_csrw = True
        if int(dut.axi_ar_valid.value):
            addr = int(dut.axi_ar_bits_addr.value)
            # Case A (held & hit): 0x1c must NEVER be requested on any cycle.
            # Case B (1-WS fetchArFire): 0x2c must NEVER be requested after csrw commits.
            if addr == 0x1C or (seen_case_b_csrw and addr == 0x2C):
                leaked_ar.append(addr)
        if int(dut.trace_valid.value) and int(dut.trace_trap.value):
            pc = int(dut.trace_pc.value)
            if pc in (0x1C, 0x2C):
                assert int(dut.trace_mcause.value) == 1
                assert int(dut.trace_mtval.value) == pc
                faults.add(pc)
                if faults == {0x1C, 0x2C}:
                    break
    assert faults == {0x1C, 0x2C}, f"Expected both PMP fetch faults, got {faults}"
    assert not leaked_ar, f"Speculative AXI AR leaked to PMP-denied address: {leaked_ar}"


@cocotb.test(skip=(int(os.environ.get("TEST_PMP_ENTRIES", "0")) == 0) or (os.environ.get("TEST_COMPRESSED") != "1"))
async def pmp_straddled_32bit_fetch_fault_reports_pc_plus_2(dut):
    # Place a 32-bit instruction starting at 0x2e (halfword-high, allowed) whose
    # upper halfword lies at 0x30 (PMP-denied NA4). Must fault with mcause=1, mtval=0x30!
    setup = [
        i_type(0x060, 0, 0, 1),                 # 0x00: mtvec = 0x60
        csrrw(CSR_MTVEC, 1, 0),                 # 0x04
        i_type(0x030 >> 2, 0, 0, 2),            # 0x08: pmpaddr0 = 0x30 >> 2
        csrrw(CSR_PMPADDR0, 2, 0),              # 0x0c
        i_type(PMP_L | PMP_NA4, 0, 0, 2),       # 0x10: cfg0 = L | NA4 | 0 (denies 0x30..0x33)
        csrrw(CSR_PMPCFG0, 2, 0),               # 0x14
        j_type(0x02E - 0x18, 0),                # 0x18: jal x0, 0x2e (halfword-aligned!)
    ]
    image = bytearray(pack_words(setup))
    image.extend(b"\x01\x00" * ((0x2E - len(image)) // 2))  # c.nop padding up to 0x2e
    # At 0x2e: 32-bit addi x3, x0, 5 (straddles 0x2e..0x31!)
    straddle_word = i_type(5, 0, 0, 3)
    image.extend(pack_halfwords([straddle_word & 0xFFFF, (straddle_word >> 16) & 0xFFFF]))

    await start_core(dut, bytes(image))
    events = await with_timeout(collect_trace(dut, 8), 20, "us")
    fault = events[7]
    assert fault["trap"] == 1
    assert (fault["pc"], fault["mcause"], fault["mtval"], fault["cause"]) == (0x2E, 1, 0x30, 10)


@cocotb.test(skip=int(os.environ.get("TEST_PMP_ENTRIES", "0")) != 8)
async def pmp8_upper_bank_enforcement(dut):
    words = [
        i_type(0x040, 0, 0, 1),
        csrrw(CSR_MTVEC, 1, 0),
        i_type(0x300 >> 2, 0, 0, 2),
        csrrw(CSR_PMPADDR4, 2, 0),
        i_type(PMP_L | PMP_NA4, 0, 0, 2),
        csrrw(CSR_PMPCFG1, 2, 0),
        csrrs(CSR_PMPCFG1, 0, 3),
        i_type(0x300, 0, 0, 4),
        i_type(0, 4, 2, 5, opcode=0x03),
    ]
    await start_core(dut, pack_words(words))
    events = await with_timeout(collect_trace(dut, len(words)), 10, "us")
    assert events[6]["rd_wdata"] == (PMP_L | PMP_NA4)
    assert events[8]["trap"] == 1
    assert (events[8]["mcause"], events[8]["mtval"], events[8]["cause"]) == (5, 0x300, 11)


@cocotb.test(skip=(int(os.environ.get("TEST_PMP_ENTRIES", "0")) == 0) or (os.environ.get("TEST_COMPRESSED") != "1"))
@cocotb.parametrize(kind=["c_j", "c_beqz_taken", "c_ebreak", "c_beqz_fallthrough"])
async def pmp_rvc16_at_0xffe_denied_and_slverr_no_leak_and_fallthrough(dut, kind):
    if kind == "c_j":
        hi_insn = c_j(5, 0x0F80 - 0x0FFE)
        x8_init = 0
        count = 10
    elif kind == "c_beqz_taken":
        hi_insn = c_branch(6, 8, 0x0F80 - 0x0FFE)
        x8_init = 0
        count = 10
    elif kind == "c_ebreak":
        hi_insn = c_ebreak()
        x8_init = 0
        count = 12
    else:
        hi_insn = c_branch(6, 8, 0x0F80 - 0x0FFE)
        x8_init = 1
        count = 13
    words = {
        0x0000: i_type(0x040, 0, 0, 1),
        0x0004: csrrw(CSR_MTVEC, 1, 0),
        0x0008: i_type(0x1000 >> 2, 0, 0, 2),
        0x000C: csrrw(CSR_PMPADDR0, 2, 0),
        0x0010: i_type(PMP_L | PMP_NA4, 0, 0, 2),
        0x0014: csrrw(CSR_PMPCFG0, 2, 0),
        0x0018: i_type(x8_init, 0, 0, 8),
        0x001C: j_type(0x0FFE - 0x001C, 0),
        0x0FFC: ((hi_insn & 0xFFFF) << 16) | C_NOP,
        0x0F80: i_type(0x5A, 0, 0, 9),
        0x0F84: j_type(0, 0),
        0x0040: csrrs(CSR_MEPC, 0, 10),
        0x0044: csrrs(CSR_MTVAL, 0, 11),
        0x0048: csrrs(CSR_MCAUSE, 0, 12),
        0x004C: j_type(0, 0),
    }
    ar_log = []
    await start_core_without_axi_slave(dut)
    responder = cocotb.start_soon(
        serve_axi_reads(dut, words, slverr_addrs={0x1000}, ar_log=ar_log)
    )
    try:
        events = await with_timeout(collect_trace(dut, count), 20, "us")
    finally:
        responder.kill()
    assert 0x1000 not in ar_log, f"PMP-denied 0x1000 must never be requested on AXI AR: {ar_log}"
    at_ffe = events[8]
    if kind in ("c_j", "c_beqz_taken"):
        assert (at_ffe["pc"], at_ffe["len"], at_ffe["trap"], at_ffe["next_pc"]) == (0x0FFE, 2, 0, 0x0F80)
        assert (events[9]["pc"], events[9]["trap"], events[9]["rd"], events[9]["rd_wdata"]) == (0x0F80, 0, 9, 0x5A)
    elif kind == "c_ebreak":
        assert (at_ffe["pc"], at_ffe["len"], at_ffe["trap"], at_ffe["cause"], at_ffe["mcause"]) == (0x0FFE, 2, 1, 2, 3)
        assert (at_ffe["mepc"], at_ffe["next_pc"]) == (0x0FFE, 0x0040)
        assert (events[9]["rd_wdata"], events[11]["rd_wdata"]) == (0x0FFE, 3)
    else:
        assert (at_ffe["pc"], at_ffe["len"], at_ffe["trap"], at_ffe["next_pc"]) == (0x0FFE, 2, 0, 0x1000)
        fault = events[9]
        assert (fault["pc"], fault["trap"], fault["cause"]) == (0x1000, 1, 10)
        assert (fault["mepc"], fault["mtval"], fault["mcause"]) == (0x1000, 0x1000, 1)
        assert (events[10]["rd_wdata"], events[11]["rd_wdata"], events[12]["rd_wdata"]) == (0x1000, 0x1000, 1)


@cocotb.test(skip=(int(os.environ.get("TEST_PMP_ENTRIES", "0")) == 0) or (os.environ.get("TEST_COMPRESSED") != "1"))
async def pmp_straddled_32bit_wraparound_0xfffffffe_fault(dut):
    straddle_word = i_type(5, 0, 0, 4)
    words = {
        0x0000: i_type(0x040, 0, 0, 1),
        0x0004: csrrw(CSR_MTVEC, 1, 0),
        0x0008: csrrw(CSR_PMPADDR0, 0, 0),
        0x000C: i_type(PMP_L | PMP_NA4, 0, 0, 2),
        0x0010: csrrw(CSR_PMPCFG0, 2, 0),
        0x0014: i_type(-2, 0, 0, 3),
        0x0018: i_type(0, 3, 0, 0, opcode=0x67),
        0xFFFF_FFFC: ((straddle_word & 0xFFFF) << 16) | C_NOP,
        0x0040: csrrs(CSR_MEPC, 0, 5),
        0x0044: csrrs(CSR_MTVAL, 0, 6),
        0x0048: csrrs(CSR_MCAUSE, 0, 7),
        0x004C: j_type(0, 0),
    }
    ar_log = []
    await start_core_without_axi_slave(dut)
    responder = cocotb.start_soon(
        serve_axi_reads(
            dut,
            words,
            slverr_fn=lambda addr, seen: addr == 0x0000_0000 and (0xFFFF_FFFC in seen),
            ar_log=ar_log,
        )
    )
    try:
        events = await with_timeout(collect_trace(dut, 11), 20, "us")
    finally:
        responder.kill()
    wrap_idx = ar_log.index(0xFFFF_FFFC)
    assert 0x0000_0000 not in ar_log[wrap_idx + 1:], (
        f"PMP-denied wraparound 0x0000_0000 must not leak onto AXI AR: {ar_log}"
    )
    fault = events[7]
    assert fault["trap"] == 1
    assert (fault["pc"], fault["next_pc"], fault["cause"]) == (0xFFFF_FFFE, 0x0040, 10)
    assert (fault["mepc"], fault["mtval"], fault["mcause"]) == (0xFFFF_FFFE, 0x0000_0000, 1)
    assert fault["mem_addr"] == 0x0000_0000
    assert (events[8]["rd_wdata"], events[9]["rd_wdata"], events[10]["rd_wdata"]) == (0xFFFF_FFFE, 0x0000_0000, 1)
