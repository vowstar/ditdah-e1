// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.e1

import me.jiuyang.zaozi.*
import me.jiuyang.zaozi.default.{*, given}
import me.jiuyang.zaozi.ltltpe.*
import me.jiuyang.zaozi.reftpe.*
import me.jiuyang.zaozi.valuetpe.*
import org.llvm.mlir.scalalib.capi.ir.{Block, Context}

import java.lang.foreign.Arena

// Architectural trace surface consumed by the Formal layer properties.
case class DitDahE1TraceRefs(
    valid: Referable[Bool],
    trap: Referable[Bool],
    trapCause: Referable[UInt],
    rdWe: Referable[Bool],
    pc: Referable[UInt],
    nextPc: Referable[UInt],
    instr: Referable[UInt],
    rs1Addr: Referable[UInt],
    rs2Addr: Referable[UInt],
    preTrapMstatus: Referable[UInt],
    postCommitMstatus: Referable[UInt],
    irqPendingMask: Referable[UInt],
    mstatus: Referable[UInt],
    mie: Referable[UInt],
    mtvec: Referable[UInt],
    mepc: Referable[UInt],
    mtval: Referable[UInt],
    mip: Referable[UInt],
    mcause: Referable[UInt]
)

// Core retirement/CSR events mirrored into the separated Formal layer observer.
case class DitDahE1FormalCoreSignals(
    stateReset: Referable[Bool],
    stateRun: Referable[Bool],
    stateStraddle: Referable[Bool],
    stateSleep: Referable[Bool],
    stateIrq: Referable[Bool],
    debugHaltReq: Referable[Bool],
    pc: Referable[UInt],
    execNextPc: Referable[UInt],
    trapVector: Referable[UInt],
    instrReady: Referable[Bool],
    straddled32: Referable[Bool],
    selectedInstr: Referable[Bits],
    straddledInstr: Referable[Bits],
    commitEntersMem: Referable[Bool],
    commitNonMem: Referable[Bool],
    execWaitsForMem: Referable[Bool],
    execTrap: Referable[Bool],
    execTrapCause: Referable[UInt],
    execWriteRd: Referable[Bool],
    execUsesRs1: Referable[Bool],
    execUsesRs2: Referable[Bool],
    rs1Index: Referable[Bits],
    rs2Index: Referable[Bits],
    memPcReg: Referable[UInt],
    memNextPcReg: Referable[UInt],
    memInstrReg: Referable[Bits],
    memRdReg: Referable[Bits],
    fetchResponseError: Referable[Bool],
    fetchPmpFault: Referable[Bool],
    loadResponseOk: Referable[Bool],
    loadResponseError: Referable[Bool],
    storeResponseOk: Referable[Bool],
    storeResponseError: Referable[Bool],
    csrMstatus: Referable[Bits],
    csrMie: Referable[Bits],
    csrMtvec: Referable[UInt],
    csrMepc: Referable[UInt],
    csrMtval: Referable[UInt],
    csrMcause: Referable[Bits],
    irqMip: Referable[Bits],
    irqTrapPending: Referable[Bool],
    irqEnabledMask: Referable[Bits],
    postCommitMstatus: Referable[Bits],
    postCommitIrqTrapPending: Referable[Bool],
    postCommitIrqEnabledMask: Referable[Bits]
)

// Formal layer SVA helpers aligned to Layer("Formal", Seq(Safety, Assume, Cover, Liveness)).
object DitDahE1Formal:
  def apply(
      parameter: DitDahE1Parameter,
      io: Interface[DitDahE1IO],
      core: DitDahE1FormalCoreSignals
  )(
      using Arena,
      Context,
      Block,
      Seq[LayerTree],
      sourcecode.File,
      sourcecode.Line,
      sourcecode.Name.Machine,
      InstanceContext,
      ClockScope,
      ResetScope,
      TypeImpl
  ): Unit =
    if parameter.enableFormalLayers then
      layer("Formal"):
        val xlen = parameter.xlen
        val traceValidReg = RegInit(false.B)
        val tracePcReg = RegInit(0.U(xlen))
        val traceNextPcReg = RegInit(0.U(xlen))
        val traceInstrReg = RegInit(0.U(xlen))
        val traceRdWeReg = RegInit(false.B)
        val traceRs1AddrReg = RegInit(0.U(5))
        val traceRs2AddrReg = RegInit(0.U(5))
        val traceTrapReg = RegInit(false.B)
        val traceTrapCauseReg = RegInit(0.U(4))
        val tracePreTrapMstatusReg = RegInit(0.U(xlen))
        val tracePostCommitMstatusReg = RegInit(0.U(xlen))
        val traceIrqPreTrapMstatusReg = RegInit(0.U(xlen))
        val traceIrqPendingMaskReg = RegInit(0.U(xlen))
        val memTraceRs1AddrReg = RegInit(0.U(5))
        val memTraceRs2AddrReg = RegInit(0.U(5))

        tracePreTrapMstatusReg := core.csrMstatus.asUInt
        tracePostCommitMstatusReg := core.csrMstatus.asUInt

        when(
          (core.stateSleep & core.irqTrapPending & !core.debugHaltReq) |
            (core.loadResponseOk & core.irqTrapPending) |
            (core.storeResponseOk & core.irqTrapPending)
        ) {
          traceIrqPreTrapMstatusReg := core.csrMstatus.asUInt
          traceIrqPendingMaskReg := core.irqEnabledMask.asUInt
        }
        when(core.commitNonMem & !core.execTrap & core.postCommitIrqTrapPending) {
          traceIrqPreTrapMstatusReg := core.postCommitMstatus.asUInt
          traceIrqPendingMaskReg := core.postCommitIrqEnabledMask.asUInt
        }

        when(!core.stateReset) {
          traceValidReg := false.B
          traceRdWeReg := false.B
          traceRs1AddrReg := 0.U(5)
          traceRs2AddrReg := 0.U(5)
          traceTrapReg := false.B
          traceTrapCauseReg := 0.U(4)

          when(core.stateSleep & core.irqTrapPending & !core.debugHaltReq) {
            traceValidReg := true.B
            tracePcReg := core.pc
            traceNextPcReg := core.trapVector
            traceInstrReg := 0.U(xlen)
            traceRdWeReg := false.B
            traceRs1AddrReg := 0.U(5)
            traceRs2AddrReg := 0.U(5)
            traceTrapReg := true.B
            traceTrapCauseReg := TrapCause.INTERRUPT.U(4)
            tracePreTrapMstatusReg := core.csrMstatus.asUInt
          }

          when(core.stateIrq & core.csrMcause.bit(xlen - 1)) {
            traceValidReg := true.B
            tracePcReg := core.csrMepc
            traceNextPcReg := core.trapVector
            traceInstrReg := 0.U(xlen)
            traceRdWeReg := false.B
            traceRs1AddrReg := 0.U(5)
            traceRs2AddrReg := 0.U(5)
            traceTrapReg := true.B
            traceTrapCauseReg := TrapCause.INTERRUPT.U(4)
            tracePreTrapMstatusReg := traceIrqPreTrapMstatusReg
          }

          when(core.fetchResponseError | core.fetchPmpFault) {
            traceValidReg := true.B
            tracePcReg := core.pc
            traceNextPcReg := core.trapVector
            traceInstrReg := 0.U(xlen)
            traceRdWeReg := false.B
            traceRs1AddrReg := 0.U(5)
            traceRs2AddrReg := 0.U(5)
            traceTrapReg := true.B
            traceTrapCauseReg := core.fetchPmpFault.?(TrapCause.PMP_FETCH_FAULT.U(4), TrapCause.AXI_ERROR.U(4))
          }

          when(core.loadResponseError) {
            traceValidReg := true.B
            tracePcReg := core.memPcReg
            traceNextPcReg := core.trapVector
            traceInstrReg := core.memInstrReg.asUInt
            traceRdWeReg := false.B
            traceRs1AddrReg := 0.U(5)
            traceRs2AddrReg := 0.U(5)
            traceTrapReg := true.B
            traceTrapCauseReg := TrapCause.AXI_ERROR.U(4)
          }

          when(core.storeResponseError) {
            traceValidReg := true.B
            tracePcReg := core.memPcReg
            traceNextPcReg := core.trapVector
            traceInstrReg := core.memInstrReg.asUInt
            traceRdWeReg := false.B
            traceRs1AddrReg := 0.U(5)
            traceRs2AddrReg := 0.U(5)
            traceTrapReg := true.B
            traceTrapCauseReg := TrapCause.AXI_ERROR.U(4)
          }

          when(core.loadResponseOk) {
            traceValidReg := true.B
            tracePcReg := core.memPcReg
            traceNextPcReg := core.memNextPcReg
            traceInstrReg := core.memInstrReg.asUInt
            traceRdWeReg := core.memRdReg =/= 0.B(5)
            traceRs1AddrReg := memTraceRs1AddrReg
            traceRs2AddrReg := memTraceRs2AddrReg
            traceTrapReg := false.B
            traceTrapCauseReg := 0.U(4)
          }

          when(core.storeResponseOk) {
            traceValidReg := true.B
            tracePcReg := core.memPcReg
            traceNextPcReg := core.memNextPcReg
            traceInstrReg := core.memInstrReg.asUInt
            traceRdWeReg := false.B
            traceRs1AddrReg := memTraceRs1AddrReg
            traceRs2AddrReg := memTraceRs2AddrReg
            traceTrapReg := false.B
            traceTrapCauseReg := 0.U(4)
          }

          when(core.stateStraddle) {
            when(core.instrReady & !core.execWaitsForMem) {
              traceValidReg := true.B
              tracePcReg := core.pc
              traceNextPcReg := core.execNextPc
              traceInstrReg := core.straddledInstr.asUInt
            }
          }.otherwise {
            when(core.stateRun & core.instrReady & !core.straddled32 & !core.execWaitsForMem) {
              traceValidReg := true.B
              tracePcReg := core.pc
              traceNextPcReg := core.execNextPc
              traceInstrReg := core.selectedInstr.asUInt
            }
          }

          when(core.commitEntersMem) {
            memTraceRs1AddrReg := core.execUsesRs1.?(core.rs1Index.asUInt, 0.U(5))
            memTraceRs2AddrReg := core.execUsesRs2.?(core.rs2Index.asUInt, 0.U(5))
          }

          when(core.commitNonMem) {
            tracePostCommitMstatusReg := core.postCommitMstatus.asUInt
            traceTrapReg := core.execTrap
            traceTrapCauseReg := core.execTrapCause
            traceRdWeReg := core.execWriteRd
            traceRs1AddrReg := (core.execUsesRs1 & !core.execTrap).?(core.rs1Index.asUInt, 0.U(5))
            traceRs2AddrReg := (core.execUsesRs2 & !core.execTrap).?(core.rs2Index.asUInt, 0.U(5))
            traceNextPcReg := core.execTrap.?(core.trapVector, core.execNextPc)
          }
        }

        val mstatusWire = Wire(UInt(xlen))
        val mieWire = Wire(UInt(xlen))
        val mtvecWire = Wire(UInt(xlen))
        val mepcWire = Wire(UInt(xlen))
        val mtvalWire = Wire(UInt(xlen))
        val mipWire = Wire(UInt(xlen))
        val mcauseWire = Wire(UInt(xlen))
        mstatusWire := core.csrMstatus.asUInt
        mieWire := core.csrMie.asUInt
        mtvecWire := core.csrMtvec
        mepcWire := core.csrMepc
        mtvalWire := core.csrMtval
        mipWire := core.irqMip.asUInt
        mcauseWire := core.csrMcause.asUInt

        DitDahE1Sva(
          parameter,
          io,
          DitDahE1TraceRefs(
            valid = traceValidReg,
            trap = traceTrapReg,
            trapCause = traceTrapCauseReg,
            rdWe = traceRdWeReg,
            pc = tracePcReg,
            nextPc = traceNextPcReg,
            instr = traceInstrReg,
            rs1Addr = traceRs1AddrReg,
            rs2Addr = traceRs2AddrReg,
            preTrapMstatus = tracePreTrapMstatusReg,
            postCommitMstatus = tracePostCommitMstatusReg,
            irqPendingMask = traceIrqPendingMaskReg,
            mstatus = mstatusWire,
            mie = mieWire,
            mtvec = mtvecWire,
            mepc = mepcWire,
            mtval = mtvalWire,
            mip = mipWire,
            mcause = mcauseWire
          )
        )

// Temporal properties over the AXI channels, the trap and interrupt CSR
// transitions, and the formal trace shadow. Emitted into separated
// Formal.{Assume,Safety,Liveness,Cover} sublayers so the production module
// stays assertion-free and simulation builds never load formal layers.
object DitDahE1Sva:

  def apply(
      parameter: DitDahE1Parameter,
      io: Interface[DitDahE1IO],
      trace: DitDahE1TraceRefs
  )(
      using Arena,
      Context,
      Block,
      LayerTree,
      Seq[LayerTree],
      sourcecode.File,
      sourcecode.Line,
      sourcecode.Name.Machine,
      InstanceContext,
      ClockScope,
      ResetScope,
      TypeImpl
  ): Unit =
    val clockEvent = posedge(summon[ClockScope].clock)
    given ClockEvent = clockEvent

    val xlen = parameter.xlen
    val zero = 0.B(xlen)
    val mipMask = BigInt("00000888", 16).B(xlen)
    val mipMaskInv = BigInt("fffff777", 16).B(xlen)
    val mstatusReserved = BigInt("ffffe777", 16).B(xlen)
    val mret = BigInt("30200073", 16).U(xlen)

    val ar = io.axi.ar
    val aw = io.axi.aw
    val w  = io.axi.w
    val r  = io.axi.r
    val b  = io.axi.b

    val arFire = ar.valid & ar.ready
    val awFire = aw.valid & aw.ready
    val rFire  = r.valid & r.ready
    val bFire  = b.valid & b.ready

    val arAddrPast = RegInit(0.U(xlen))
    val arProtPast = RegInit(0.U(3))
    val awAddrPast = RegInit(0.U(xlen))
    val awProtPast = RegInit(0.U(3))
    val wDataPast  = RegInit(0.U(xlen))
    val wStrbPast  = RegInit(0.U(4))
    arAddrPast := ar.bits.addr
    arProtPast := ar.bits.prot
    awAddrPast := aw.bits.addr
    awProtPast := aw.bits.prot
    wDataPast  := w.bits.data
    wStrbPast  := w.bits.strb

    val arStalled = ar.valid & !ar.ready
    val awStalled = aw.valid & !aw.ready
    val wStalled  = w.valid & !w.ready

    val readOutstanding = RegInit(false.B)
    when(arFire & !rFire) {
      readOutstanding := true.B
    }
    when(rFire & !arFire) {
      readOutstanding := false.B
    }

    val writePending = RegInit(false.B)
    when(awFire & !bFire) {
      writePending := true.B
    }
    when(bFire & !awFire) {
      writePending := false.B
    }

    val busFault = trace.valid & trace.trap & (trace.trapCause === 7.U(4)) & !trace.rdWe
    val rError = r.valid & r.ready & (r.bits.resp =/= 0.U(2))
    val bError = b.valid & b.ready & (b.bits.resp =/= 0.U(2))
    val fatalTrap = trace.valid & trace.trap & (trace.trapCause === 7.U(4))
    val asleep = io.status.sleep
    val retire = trace.valid & !trace.trap
    val trapEntry = trace.valid & trace.trap
    val mretRetire = retire & (trace.instr === mret)
    val intrEntry = trapEntry & trace.mcause.asBits.bit(xlen - 1)
    val maskExternal = trace.irqPendingMask.asBits.bit(11)
    val maskSoftware = trace.irqPendingMask.asBits.bit(3)
    val maskTimer = trace.irqPendingMask.asBits.bit(7)

    val sleepWithIrq = asleep & io.status.irqPending
    val wfiCounter = RegInit(0.U(4))
    when(sleepWithIrq) {
      wfiCounter := (wfiCounter + 1.U(4)).asBits.bits(3, 0).asUInt
    }.otherwise {
      wfiCounter := 0.U(4)
    }

    layer("Assume"):
      Assume(
        always((!readOutstanding & !arFire).S |-> (!r.valid).S),
        "assume_axi_r_only_when_outstanding"
      )
      Assume(
        always((!writePending & !awFire).S |-> (!b.valid).S),
        "assume_axi_b_only_when_outstanding"
      )

    layer("Safety"):
      Assert(
        always(arStalled.S |=> (ar.valid & (ar.bits.addr === arAddrPast) & (ar.bits.prot === arProtPast)).S),
        "axi_ar_stable"
      )
      Assert(
        always(awStalled.S |=> (aw.valid & (aw.bits.addr === awAddrPast) & (aw.bits.prot === awProtPast)).S),
        "axi_aw_stable"
      )
      Assert(
        always(wStalled.S |=> (w.valid & (w.bits.data === wDataPast) & (w.bits.strb === wStrbPast)).S),
        "axi_w_stable"
      )
      Assert(always((readOutstanding & !rFire).S |-> (!ar.valid).S), "axi_single_outstanding_read")
      Assert(always((writePending & !bFire).S |-> (!aw.valid).S), "axi_single_outstanding_write")
      Assert(always(rError.S |=> busFault.S), "axi_read_error_traps")
      Assert(always(bError.S |=> busFault.S), "axi_write_error_traps")

      Assert(always(fatalTrap.S |-> (!trace.rdWe).S), "fatal_trap_writes_no_rd")
      Assert(always(fatalTrap.S |-> (!aw.valid & !w.valid).S), "fatal_trap_issues_no_store")
      Assert(always(fatalTrap.S |-> io.status.trap.S), "fatal_trap_reports_trap")
      Assert(always(fatalTrap.S |-> io.status.busy.S), "fatal_trap_stays_busy")
      Assert(always(fatalTrap.S |-> (!io.status.sleep).S), "fatal_trap_does_not_sleep")

      Assert(
        always(
          asleep.S |-> (!io.status.busy & !io.status.trap &
            !ar.valid & !aw.valid & !w.valid).S
        ),
        "sleep_quiescence"
      )

      Assert(
        always(retire.S |-> ((trace.rs1Addr < 16.U(5)) & (trace.rs2Addr < 16.U(5))).S),
        "rv32e_retire_regs_in_range"
      )

      Assert(always(trapEntry.S |-> (!trace.mstatus.asBits.bit(3)).S), "trap_entry_clears_mie")
      Assert(
        always(trapEntry.S |-> (trace.mstatus.asBits.bit(7) === trace.preTrapMstatus.asBits.bit(3)).S),
        "trap_entry_saves_mie"
      )
      Assert(
        always(trapEntry.S |-> (trace.mstatus.asBits.bits(12, 11) === 3.B(2)).S),
        "trap_entry_sets_mpp"
      )
      Assert(always(trapEntry.S |-> (trace.mepc === trace.pc).S), "trap_entry_saves_pc")
      Assert(always(trapEntry.S |-> (trace.nextPc === trace.mtvec).S), "trap_entry_vectors")

      Assert(
        always(
          mretRetire.S |-> (trace.postCommitMstatus.asBits.bit(3) === trace.preTrapMstatus.asBits.bit(7)).S
        ),
        "mret_restores_mie"
      )
      Assert(always(mretRetire.S |-> trace.postCommitMstatus.asBits.bit(7).S), "mret_sets_mpie")
      Assert(
        always(mretRetire.S |-> (trace.postCommitMstatus.asBits.bits(12, 11) === 3.B(2)).S),
        "mret_keeps_mpp"
      )
      Assert(always(mretRetire.S |-> (trace.nextPc === trace.mepc).S), "mret_returns_to_mepc")

      Assert(always((trace.mip.asBits.bit(3) === io.msip.lines.asBits.bit(0)).S), "mip_mirrors_software_irq")
      Assert(always((trace.mip.asBits.bit(7) === io.mtip.lines.asBits.bit(0)).S), "mip_mirrors_timer_irq")
      Assert(always((trace.mip.asBits.bit(11) === io.meip.lines.asBits.bit(0)).S), "mip_mirrors_external_irq")
      Assert(always(((trace.mip.asBits & mipMaskInv) === zero).S), "mip_reserved_zero")

      Assert(always(intrEntry.S |-> (trace.mtval === 0.U(xlen)).S), "interrupt_entry_zero_mtval")
      Assert(
        always(intrEntry.S |-> ((trace.irqPendingMask.asBits & mipMaskInv) === zero).S),
        "interrupt_mask_reserved_zero"
      )
      Assert(
        always(intrEntry.S |-> ((trace.irqPendingMask.asBits & mipMask) =/= zero).S),
        "interrupt_mask_nonzero"
      )
      Assert(
        always(intrEntry.S |-> ((trace.irqPendingMask.asBits & ~trace.mie.asBits) === zero).S),
        "interrupt_mask_enabled"
      )
      Assert(
        always((intrEntry & maskExternal).S |-> (trace.mcause === BigInt("8000000b", 16).U(xlen)).S),
        "interrupt_external_priority"
      )
      Assert(
        always(
          (intrEntry & !maskExternal & maskSoftware).S |->
            (trace.mcause === BigInt("80000003", 16).U(xlen)).S
        ),
        "interrupt_software_priority"
      )
      Assert(
        always(
          (intrEntry & !maskExternal & !maskSoftware).S |->
            (maskTimer & (trace.mcause === BigInt("80000007", 16).U(xlen))).S
        ),
        "interrupt_timer_priority"
      )

      Assert(
        always(trace.valid.S |-> ((trace.mstatus.asBits & mstatusReserved) === zero).S),
        "mstatus_reserved_zero"
      )
      Assert(
        always(
          trace.valid.S |-> ((trace.mstatus.asBits.bits(12, 11) === 0.B(2)) |
            (trace.mstatus.asBits.bits(12, 11) === 3.B(2))).S
        ),
        "mstatus_mpp_legal"
      )

      Assert(always((wfiCounter < 8.U(4)).S), "wfi_wake_bounded")

    layer("Liveness"):
      Assert(always(sleepWithIrq.S |-> eventually((!asleep).S)), "wfi_eventually_wakes")

    layer("Cover"):
      Cover(rError.S, "cover_axi_read_error")
      Cover(bError.S, "cover_axi_write_error")
      Cover(fatalTrap.S, "cover_fatal_trap")
      Cover(asleep.S, "cover_sleep")
      Cover(arStalled.S, "cover_axi_ar_stalled")
      Cover(awStalled.S, "cover_axi_aw_stalled")
      Cover(wStalled.S, "cover_axi_w_stalled")
      Cover(readOutstanding.S, "cover_axi_read_outstanding")
      Cover(writePending.S, "cover_axi_write_pending")
      Cover((arFire & rFire).S, "cover_axi_ar_r_same_cycle")
      Cover((awFire & bFire).S, "cover_axi_aw_b_same_cycle")
      Cover((retire & (trace.rs1Addr =/= 0.U(5))).S, "cover_retire_uses_rs1")
      Cover(trapEntry.S, "cover_trap_entry")
      Cover(mretRetire.S, "cover_mret_retire")
      Cover(intrEntry.S, "cover_interrupt_entry")
      Cover((intrEntry & maskExternal).S, "cover_interrupt_external")
      Cover((intrEntry & !maskExternal & maskSoftware).S, "cover_interrupt_software")
      Cover((intrEntry & !maskExternal & !maskSoftware).S, "cover_interrupt_timer")
      Cover(sleepWithIrq.S, "cover_sleep_with_irq")
