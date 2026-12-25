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
    rd: Referable[UInt],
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
    stateDebug: Referable[Bool],
    debugHaltReq: Referable[Bool],
    debugResetReq: Referable[Bool],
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
    rdIndex: Referable[Bits],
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
    postCommitIrqEnabledMask: Referable[Bits],
    pcPlus2: Referable[UInt],
    pcHalfwordHigh: Referable[Bool],
    instrCompressed: Referable[Bool],
    fetchResponseOk: Referable[Bool],
    instrAddr: Referable[UInt],
    fetchOutstanding: Referable[Bool],
    mulActive: Referable[Bool],
    debugDpc: Option[Referable[UInt]],
    commitNow: Referable[Bool],
    commitInstr: Referable[Bits],
    standardTrapCause: Referable[Bits],
    standardTrapValue: Referable[UInt],
    isCsr: Referable[Bool],
    funct3: Referable[Bits],
    csrAddr: Referable[Bits],
    csrWriteEnable: Referable[Bool],
    csrWriteData: Referable[Bits],
    execWdata: Referable[UInt],
    regAccessIllegal: Referable[Bool],
    isLoad: Referable[Bool],
    isStore: Referable[Bool],
    memAddrLow2: Referable[Bits],
    csrValid: Referable[Bool],
    mimpidVal: Referable[UInt]
)

/** Dual-engine formal SVA helpers emitted into the top-level Formal layer. */
object DitDahE1Formal:
  def safetyEnabled(enabled: Boolean)(
      body: (Arena, Context, Block, LayerTree, Seq[LayerTree], sourcecode.File, sourcecode.Line) ?=> Unit
  )(using Arena, Context, Block, Seq[LayerTree], sourcecode.File, sourcecode.Line): Unit =
    if enabled then
      layer("Formal"):
        layer("Safety"):
          body

  def assumeEnabled(enabled: Boolean)(
      body: (Arena, Context, Block, LayerTree, Seq[LayerTree], sourcecode.File, sourcecode.Line) ?=> Unit
  )(using Arena, Context, Block, Seq[LayerTree], sourcecode.File, sourcecode.Line): Unit =
    if enabled then
      layer("Formal"):
        layer("Assume"):
          body

  def livenessEnabled(enabled: Boolean)(
      body: (Arena, Context, Block, LayerTree, Seq[LayerTree], sourcecode.File, sourcecode.Line) ?=> Unit
  )(using Arena, Context, Block, Seq[LayerTree], sourcecode.File, sourcecode.Line): Unit =
    if enabled then
      layer("Formal"):
        layer("Liveness"):
          body

  def coverEnabled(enabled: Boolean)(
      body: (Arena, Context, Block, LayerTree, Seq[LayerTree], sourcecode.File, sourcecode.Line) ?=> Unit
  )(using Arena, Context, Block, Seq[LayerTree], sourcecode.File, sourcecode.Line): Unit =
    if enabled then
      layer("Formal"):
        layer("Cover"):
          body

  def safety(parameter: DitDahE1Parameter)(
      body: (Arena, Context, Block, LayerTree, Seq[LayerTree], sourcecode.File, sourcecode.Line) ?=> Unit
  )(using Arena, Context, Block, Seq[LayerTree], sourcecode.File, sourcecode.Line): Unit =
    safetyEnabled(parameter.enableFormalLayers)(body)

  def assume(parameter: DitDahE1Parameter)(
      body: (Arena, Context, Block, LayerTree, Seq[LayerTree], sourcecode.File, sourcecode.Line) ?=> Unit
  )(using Arena, Context, Block, Seq[LayerTree], sourcecode.File, sourcecode.Line): Unit =
    assumeEnabled(parameter.enableFormalLayers)(body)

  def liveness(parameter: DitDahE1Parameter)(
      body: (Arena, Context, Block, LayerTree, Seq[LayerTree], sourcecode.File, sourcecode.Line) ?=> Unit
  )(using Arena, Context, Block, Seq[LayerTree], sourcecode.File, sourcecode.Line): Unit =
    livenessEnabled(parameter.enableFormalLayers)(body)

  def cover(parameter: DitDahE1Parameter)(
      body: (Arena, Context, Block, LayerTree, Seq[LayerTree], sourcecode.File, sourcecode.Line) ?=> Unit
  )(using Arena, Context, Block, Seq[LayerTree], sourcecode.File, sourcecode.Line): Unit =
    coverEnabled(parameter.enableFormalLayers)(body)

  def assertActive(pred: Referable[Bool], label: String)(using
      Arena, Context, Block, InstanceContext, ClockScope, ResetScope,
      sourcecode.File, sourcecode.Line, sourcecode.Name.Machine
  ): Unit =
    given ClockEvent = posedge(summon[ClockScope].clock)
    Assert((summon[ResetScope].reset.asBool | pred).S, label)

  def assumeActive(pred: Referable[Bool], label: String)(using
      Arena, Context, Block, InstanceContext, ClockScope, ResetScope,
      sourcecode.File, sourcecode.Line, sourcecode.Name.Machine
  ): Unit =
    given ClockEvent = posedge(summon[ClockScope].clock)
    Assume((summon[ResetScope].reset.asBool | pred).S, label)

  def coverActive(pred: Referable[Bool], label: String)(using
      Arena, Context, Block, InstanceContext, ClockScope, ResetScope,
      sourcecode.File, sourcecode.Line, sourcecode.Name.Machine
  ): Unit =
    given ClockEvent = posedge(summon[ClockScope].clock)
    Cover((!summon[ResetScope].reset.asBool & pred).S, label)

  def assertEventually(trigger: Referable[Bool], response: Referable[Bool], label: String)(using
      Arena, Context, Block, InstanceContext, ClockScope, ResetScope,
      sourcecode.File, sourcecode.Line, sourcecode.Name.Machine
  ): Unit =
    given ClockEvent = posedge(summon[ClockScope].clock)
    Assert((trigger.S |-> eventually(response.S)), !summon[ResetScope].reset.asBool, label)

  def assertDecoupledStable(
      valid: Referable[Bool],
      ready: Referable[Bool],
      payload: Referable[Bits],
      width: Int,
      label: String,
      clear: Option[Referable[Bool]] = None
  )(using
      Arena, Context, Block, InstanceContext, ClockScope, ResetScope,
      sourcecode.File, sourcecode.Line, sourcecode.Name.Machine
  ): Unit =
    val stalled = RegInit(false.B)
    val heldPayload = Reg(Bits(width))
    stalled := valid & !ready & !clear.getOrElse(false.B)
    when(valid & !ready) { heldPayload := payload }
    assertActive(!stalled | (valid & (payload === heldPayload)), label)

  def assumeDecoupledStable(
      valid: Referable[Bool],
      ready: Referable[Bool],
      payload: Referable[Bits],
      width: Int,
      label: String,
      clear: Option[Referable[Bool]] = None
  )(using
      Arena, Context, Block, InstanceContext, ClockScope, ResetScope,
      sourcecode.File, sourcecode.Line, sourcecode.Name.Machine
  ): Unit =
    val stalled = RegInit(false.B)
    val heldPayload = Reg(Bits(width))
    stalled := valid & !ready & !clear.getOrElse(false.B)
    when(valid & !ready) { heldPayload := payload }
    assumeActive(!stalled | (valid & (payload === heldPayload)), label)

  def assumeConst(
      signal: Referable[Bits],
      width: Int,
      label: String
  )(using
      Arena, Context, Block, InstanceContext, ClockScope, ResetScope,
      sourcecode.File, sourcecode.Line, sourcecode.Name.Machine
  ): Unit =
    val seen = RegInit(false.B)
    val prev = Reg(Bits(width))
    seen := true.B
    prev := signal
    assumeActive(!seen | (signal === prev), label)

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
        val traceRdReg = RegInit(0.U(4))
        val traceRs1AddrReg = RegInit(0.U(5))
        val traceRs2AddrReg = RegInit(0.U(5))
        val traceTrapReg = RegInit(false.B)
        val traceTrapCauseReg = RegInit(0.U(4))
        val tracePreTrapMstatusReg = RegInit(CsrBits.MSTATUS_RESET.U(xlen))
        val tracePostCommitMstatusReg = RegInit(CsrBits.MSTATUS_RESET.U(xlen))
        val traceIrqPreTrapMstatusReg = RegInit(CsrBits.MSTATUS_RESET.U(xlen))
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

        when(core.stateReset | core.debugResetReq) {
          traceValidReg := false.B
          traceRdWeReg := false.B
          traceRdReg := 0.U(4)
          traceRs1AddrReg := 0.U(5)
          traceRs2AddrReg := 0.U(5)
          traceTrapReg := false.B
          traceTrapCauseReg := 0.U(4)
        }.otherwise {
          traceValidReg := false.B
          traceRdWeReg := false.B
          traceRdReg := 0.U(4)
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
            traceRdReg := 0.U(4)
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
            traceRdReg := 0.U(4)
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
            traceRdReg := 0.U(4)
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
            traceRdReg := 0.U(4)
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
            traceRdReg := 0.U(4)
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
            traceRdReg := core.memRdReg.bits(3, 0).asUInt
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
            traceRdReg := 0.U(4)
            traceRs1AddrReg := memTraceRs1AddrReg
            traceRs2AddrReg := memTraceRs2AddrReg
            traceTrapReg := false.B
            traceTrapCauseReg := 0.U(4)
          }

          when(core.commitEntersMem) {
            memTraceRs1AddrReg := core.execUsesRs1.?(core.rs1Index.asUInt, 0.U(5))
            memTraceRs2AddrReg := core.execUsesRs2.?(core.rs2Index.asUInt, 0.U(5))
          }

          when(core.commitNonMem) {
            traceValidReg := true.B
            tracePcReg := core.pc
            traceInstrReg := core.stateStraddle.?(core.straddledInstr.asUInt, core.selectedInstr.asUInt)
            tracePostCommitMstatusReg := core.postCommitMstatus.asUInt
            traceTrapReg := core.execTrap
            traceTrapCauseReg := core.execTrapCause
            traceRdWeReg := core.execWriteRd
            traceRdReg := core.rdIndex.bits(3, 0).asUInt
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
          core,
          DitDahE1TraceRefs(
            valid = traceValidReg,
            trap = traceTrapReg,
            trapCause = traceTrapCauseReg,
            rdWe = traceRdWeReg,
            rd = traceRdReg,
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

// Dual-engine properties over AXI4-Lite channels, trap/interrupt CSRs, and the
// formal trace shadow. Safety/Assume/Cover use reset-guarded single-cycle SVA
// consumable by both yosys-slang/SBY and commercial FPV; Liveness holds the
// unbounded eventually property.
object DitDahE1Sva:

  def apply(
      parameter: DitDahE1Parameter,
      io: Interface[DitDahE1IO],
      core: DitDahE1FormalCoreSignals,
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
    val xlen = parameter.xlen
    val zero = 0.B(xlen)
    val mipMask = BigInt("00000888", 16).B(xlen)
    val mipMaskInv = BigInt("fffff777", 16).B(xlen)
    val mstatusReserved = BigInt("ffffe777", 16).B(xlen)
    val mret = BigInt("30200073", 16).U(xlen)
    val maxReads = if parameter.prefetchWindowBits > 0 then 2 else 1

    val ar = io.axi.ar
    val aw = io.axi.aw
    val w  = io.axi.w
    val r  = io.axi.r
    val b  = io.axi.b

    val arFire = ar.valid & ar.ready
    val awFire = aw.valid & aw.ready
    val wFire  = w.valid & w.ready
    val rFire  = r.valid & r.ready
    val bFire  = b.valid & b.ready

    val arStalled = ar.valid & !ar.ready
    val awStalled = aw.valid & !aw.ready
    val wStalled  = w.valid & !w.ready

    val readCount = RegInit(0.U(2))
    when(arFire & !rFire) {
      readCount := (readCount + 1.U(2)).asBits.bits(1, 0).asUInt
    }
    when(rFire & !arFire) {
      readCount := (readCount - 1.U(2)).asBits.bits(1, 0).asUInt
    }

    val writeAwPending = RegInit(false.B)
    val writeWPending  = RegInit(false.B)
    when(awFire) { writeAwPending := true.B }
    when(wFire) { writeWPending := true.B }
    when(bFire) {
      writeAwPending := false.B
      writeWPending  := false.B
    }
    val writeBothAccepted = (writeAwPending | awFire) & (writeWPending | wFire)

    val busFault = trace.valid & trace.trap & (trace.trapCause === TrapCause.AXI_ERROR.U(4)) & !trace.rdWe
    val rError = r.valid & r.ready & (r.bits.resp =/= 0.U(2))
    val bError = b.valid & b.ready & (b.bits.resp =/= 0.U(2))
    val coreReadError =
      if parameter.prefetchWindowBits == 0 && !parameter.enableJtag then rError
      else (core.fetchResponseError | core.loadResponseError) & !core.debugResetReq
    val coreWriteError =
      if !parameter.enableJtag then bError
      else core.storeResponseError & !core.debugResetReq

    val prevCoreReadError = RegInit(false.B)
    val prevCoreWriteError = RegInit(false.B)
    val prevReset = RegInit(true.B)
    prevCoreReadError := coreReadError
    prevCoreWriteError := coreWriteError
    prevReset := false.B

    val fatalTrap = trace.valid & trace.trap & (trace.trapCause === TrapCause.AXI_ERROR.U(4))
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

    val csrLegalAccess =
      core.commitNonMem & core.isCsr & (core.funct3 =/= 4.B(3)) & !core.regAccessIllegal
    val misaExpected = (if parameter.enableC then 0x40000014 else 0x40000010).U(xlen)
    val roIdExpected = (core.csrAddr === CsrAddr.MIMPID.B(12)).?(core.mimpidVal, 0.U(xlen))
    val rawMemMisaligned =
      (core.isLoad & (
        (((core.funct3 === 1.B(3)) | (core.funct3 === 5.B(3))) & core.memAddrLow2.bit(0)) |
          ((core.funct3 === 2.B(3)) & (core.memAddrLow2 =/= 0.B(2)))
      )) |
        (core.isStore & (
          ((core.funct3 === 1.B(3)) & core.memAddrLow2.bit(0)) |
            ((core.funct3 === 2.B(3)) & (core.memAddrLow2 =/= 0.B(2)))
        ))

    val intrTargetPending = RegInit(false.B)
    val intrTargetPc = RegInit(0.U(xlen))
    when(trace.valid) {
      intrTargetPending := false.B
    }
    when(intrEntry) {
      intrTargetPending := true.B
      intrTargetPc := trace.nextPc
    }
    when(core.stateReset | core.debugResetReq | core.stateDebug) {
      intrTargetPending := false.B
    }

    layer("Assume"):
      DitDahE1Formal.assumeActive(
        !((readCount === 0.U(2)) & !arFire) | !r.valid,
        "assume_axi_r_only_when_outstanding"
      )
      DitDahE1Formal.assumeActive(
        !(!writeBothAccepted) | !b.valid,
        "assume_axi_b_only_when_outstanding"
      )
      DitDahE1Formal.assumeDecoupledStable(
        r.valid,
        r.ready,
        r.bits.data.asBits ## r.bits.resp.asBits,
        xlen + 2,
        "assume_axi_r_stable"
      )
      DitDahE1Formal.assumeDecoupledStable(
        b.valid,
        b.ready,
        b.bits.resp.asBits,
        2,
        "assume_axi_b_stable"
      )

    layer("Safety"):
      DitDahE1Formal.assertDecoupledStable(
        ar.valid,
        ar.ready,
        ar.bits.addr.asBits ## ar.bits.prot.asBits,
        xlen + 3,
        "axi_ar_stable"
      )
      DitDahE1Formal.assertDecoupledStable(
        aw.valid,
        aw.ready,
        aw.bits.addr.asBits ## aw.bits.prot.asBits,
        xlen + 3,
        "axi_aw_stable"
      )
      DitDahE1Formal.assertDecoupledStable(
        w.valid,
        w.ready,
        w.bits.data.asBits ## w.bits.strb.asBits,
        xlen + 4,
        "axi_w_stable"
      )

      DitDahE1Formal.assertActive(
        !core.stateReset | (!ar.valid & !aw.valid & !w.valid),
        "axi_reset_valid_low"
      )
      DitDahE1Formal.assertActive(
        !prevReset | (!ar.valid & !aw.valid & !w.valid),
        "axi_post_reset_valid_low"
      )
      DitDahE1Formal.assertActive(
        ar.valid | ((ar.bits.addr === 0.U(xlen)) & (ar.bits.prot === 0.U(3))),
        "axi_ar_idle_payload_zero"
      )
      DitDahE1Formal.assertActive(
        aw.valid | ((aw.bits.addr === 0.U(xlen)) & (aw.bits.prot === 0.U(3))),
        "axi_aw_idle_payload_zero"
      )
      DitDahE1Formal.assertActive(
        !ar.valid | ((ar.bits.prot === 3.U(3)) | (ar.bits.prot === 7.U(3))),
        "axi_ar_prot_privileged"
      )
      DitDahE1Formal.assertActive(
        !aw.valid | (aw.bits.prot === 3.U(3)),
        "axi_aw_prot_privileged"
      )
      DitDahE1Formal.assertActive(
        w.valid | ((w.bits.data === 0.U(xlen)) & (w.bits.strb === 0.U(4))),
        "axi_w_idle_payload_zero"
      )

      DitDahE1Formal.assertActive(
        !((readCount === maxReads.U(2)) & !rFire) | !ar.valid,
        "axi_outstanding_reads_bounded"
      )
      DitDahE1Formal.assertActive(
        !(writeAwPending & !bFire) | !aw.valid,
        "axi_single_outstanding_write"
      )
      DitDahE1Formal.assertActive(
        !(writeWPending & !bFire) | !w.valid,
        "axi_single_outstanding_w"
      )
      if parameter.prefetchWindowBits == 0 then
        DitDahE1Formal.assertActive(
          !(ar.valid & aw.valid) & !(ar.valid & w.valid),
          "axi_read_write_mutex"
        )
      DitDahE1Formal.assertActive(!prevCoreReadError | busFault, "axi_read_error_traps")
      DitDahE1Formal.assertActive(!prevCoreWriteError | busFault, "axi_write_error_traps")

      DitDahE1Formal.assertActive(!fatalTrap | !trace.rdWe, "fatal_trap_writes_no_rd")
      DitDahE1Formal.assertActive(!fatalTrap | (!aw.valid & !w.valid), "fatal_trap_issues_no_store")
      DitDahE1Formal.assertActive(!fatalTrap | io.status.trap, "fatal_trap_reports_trap")
      DitDahE1Formal.assertActive(!fatalTrap | io.status.busy | core.stateDebug, "fatal_trap_stays_busy")
      DitDahE1Formal.assertActive(!fatalTrap | !io.status.sleep, "fatal_trap_does_not_sleep")

      DitDahE1Formal.assertActive(
        !asleep | (!io.status.busy & !io.status.trap & !ar.valid & !aw.valid & !w.valid),
        "sleep_quiescence"
      )
      DitDahE1Formal.assertActive(
        !asleep | (
          (ar.bits.addr === 0.U(xlen)) & (ar.bits.prot === 0.U(3)) &
            (aw.bits.addr === 0.U(xlen)) & (aw.bits.prot === 0.U(3)) &
            (w.bits.data === 0.U(xlen)) & (w.bits.strb === 0.U(4))
        ),
        "sleep_idle_payload_quiescence"
      )

      DitDahE1Formal.assertActive(
        !retire | ((trace.rs1Addr < 16.U(5)) & (trace.rs2Addr < 16.U(5))),
        "rv32e_retire_regs_in_range"
      )
      DitDahE1Formal.assertActive(!(trace.valid & trace.trap & trace.rdWe), "trace_trap_writes_no_rd")
      DitDahE1Formal.assertActive(!(trace.valid & !trace.trap) | (trace.trapCause === 0.U(4)), "trace_retire_zero_cause")
      DitDahE1Formal.assertActive(!(trace.valid & trace.rdWe) | (trace.rd =/= 0.U(4)), "trace_rd_we_nonzero_rd")
      DitDahE1Formal.assertActive(
        !io.status.irqPending | (io.msip.lines.asBits.bit(0) | io.mtip.lines.asBits.bit(0) | io.meip.lines.asBits.bit(0)),
        "irq_pending_requires_line"
      )

      DitDahE1Formal.assertActive(!trapEntry | !trace.mstatus.asBits.bit(3), "trap_entry_clears_mie")
      DitDahE1Formal.assertActive(
        !trapEntry | (trace.mstatus.asBits.bit(7) === trace.preTrapMstatus.asBits.bit(3)),
        "trap_entry_saves_mie"
      )
      DitDahE1Formal.assertActive(
        !trapEntry | (trace.mstatus.asBits.bits(12, 11) === 3.B(2)),
        "trap_entry_sets_mpp"
      )
      DitDahE1Formal.assertActive(!trapEntry | (trace.mepc === trace.pc), "trap_entry_saves_pc")
      DitDahE1Formal.assertActive(!trapEntry | (trace.nextPc === trace.mtvec), "trap_entry_vectors")

      DitDahE1Formal.assertActive(
        !mretRetire | (trace.postCommitMstatus.asBits.bit(3) === trace.preTrapMstatus.asBits.bit(7)),
        "mret_restores_mie"
      )
      DitDahE1Formal.assertActive(!mretRetire | trace.postCommitMstatus.asBits.bit(7), "mret_sets_mpie")
      DitDahE1Formal.assertActive(
        !mretRetire | (trace.postCommitMstatus.asBits.bits(12, 11) === 3.B(2)),
        "mret_keeps_mpp"
      )
      DitDahE1Formal.assertActive(!mretRetire | (trace.nextPc === trace.mepc), "mret_returns_to_mepc")

      DitDahE1Formal.assertActive(
        trace.mip.asBits.bit(3) === io.msip.lines.asBits.bit(0),
        "mip_mirrors_software_irq"
      )
      DitDahE1Formal.assertActive(
        trace.mip.asBits.bit(7) === io.mtip.lines.asBits.bit(0),
        "mip_mirrors_timer_irq"
      )
      DitDahE1Formal.assertActive(
        trace.mip.asBits.bit(11) === io.meip.lines.asBits.bit(0),
        "mip_mirrors_external_irq"
      )
      DitDahE1Formal.assertActive((trace.mip.asBits & mipMaskInv) === zero, "mip_reserved_zero")

      DitDahE1Formal.assertActive(!intrEntry | (trace.mtval === 0.U(xlen)), "interrupt_entry_zero_mtval")
      DitDahE1Formal.assertActive(
        !intrEntry | ((trace.irqPendingMask.asBits & mipMaskInv) === zero),
        "interrupt_mask_reserved_zero"
      )
      DitDahE1Formal.assertActive(
        !intrEntry | ((trace.irqPendingMask.asBits & mipMask) =/= zero),
        "interrupt_mask_nonzero"
      )
      DitDahE1Formal.assertActive(
        !intrEntry | ((trace.irqPendingMask.asBits & ~trace.mie.asBits) === zero),
        "interrupt_mask_enabled"
      )
      DitDahE1Formal.assertActive(
        !(intrEntry & maskExternal) | (trace.mcause === BigInt("8000000b", 16).U(xlen)),
        "interrupt_external_priority"
      )
      DitDahE1Formal.assertActive(
        !(intrEntry & !maskExternal & maskSoftware) |
          (trace.mcause === BigInt("80000003", 16).U(xlen)),
        "interrupt_software_priority"
      )
      DitDahE1Formal.assertActive(
        !(intrEntry & !maskExternal & !maskSoftware) |
          (maskTimer & (trace.mcause === BigInt("80000007", 16).U(xlen))),
        "interrupt_timer_priority"
      )

      DitDahE1Formal.assertActive(
        !core.stateReset | (core.csrMstatus === CsrBits.MSTATUS_RESET.B(xlen)),
        "mstatus_reset_value_mpp_m_mode"
      )
      DitDahE1Formal.assertActive(
        (core.csrMstatus & mstatusReserved) === zero,
        "mstatus_reserved_zero_always"
      )
      DitDahE1Formal.assertActive(
        core.csrMstatus.bits(CsrBits.MSTATUS_MPP_HIGH, CsrBits.MSTATUS_MPP_LOW) === 3.B(2),
        "mstatus_mpp_always_m_mode"
      )
      DitDahE1Formal.assertActive(
        (core.csrMie & mipMaskInv) === zero,
        "mie_reserved_zero_always"
      )
      DitDahE1Formal.assertActive(
        core.csrMtvec.asBits.bits(1, 0) === 0.B(2),
        "mtvec_mode_direct_always"
      )
      DitDahE1Formal.assertActive(
        !trace.valid | ((trace.mstatus.asBits & mstatusReserved) === zero),
        "mstatus_reserved_zero"
      )
      DitDahE1Formal.assertActive(
        !trace.valid | (trace.mstatus.asBits.bits(12, 11) === 3.B(2)),
        "mstatus_mpp_legal"
      )
      DitDahE1Formal.assertActive(
        !(csrLegalAccess & !core.csrValid) | (
          core.execTrap &
            (core.standardTrapCause === StandardCause.ILLEGAL_INSTRUCTION.B(xlen)) &
            (core.standardTrapValue === core.commitInstr.asUInt)
        ),
        "unimplemented_csr_traps"
      )
      DitDahE1Formal.assertActive(
        !(csrLegalAccess & (core.csrAddr === CsrAddr.MISA.B(12))) |
          (!core.execTrap & (core.execWdata === misaExpected) & (core.postCommitMstatus === core.csrMstatus)),
        "mrw_misa_read_write_no_trap"
      )
      DitDahE1Formal.assertActive(
        !(csrLegalAccess & (core.csrAddr === CsrAddr.MIP.B(12))) |
          (!core.execTrap & (core.execWdata === core.irqMip.asUInt) & (core.postCommitMstatus === core.csrMstatus)),
        "mrw_mip_read_write_no_trap"
      )
      DitDahE1Formal.assertActive(
        !(csrLegalAccess & (core.csrAddr.bits(11, 10) === 3.B(2)) & core.csrWriteEnable) | (
          core.execTrap &
            (core.standardTrapCause === StandardCause.ILLEGAL_INSTRUCTION.B(xlen)) &
            (core.standardTrapValue === core.commitInstr.asUInt)
        ),
        "ro_csr_write_traps"
      )
      DitDahE1Formal.assertActive(
        !(csrLegalAccess & (core.csrAddr.bits(11, 10) === 3.B(2)) & core.csrValid & !core.csrWriteEnable) |
          (!core.execTrap & (core.execWdata === roIdExpected)),
        "ro_csr_id_read_no_trap"
      )
      DitDahE1Formal.assertActive(
        !(csrLegalAccess & (core.csrAddr === CsrAddr.MSTATUSH.B(12))) |
          (!core.execTrap & (core.execWdata === 0.U(xlen)) & (core.postCommitMstatus === core.csrMstatus)),
        "mstatush_mrw_read_zero_no_trap"
      )
      DitDahE1Formal.assertActive(
        !(core.commitNow & core.regAccessIllegal) | (
          core.execTrap & !core.execWaitsForMem & !core.execWriteRd &
            (core.execTrapCause === TrapCause.RV32E_REGISTER.U(4)) &
            (core.standardTrapCause === StandardCause.ILLEGAL_INSTRUCTION.B(xlen)) &
            (core.standardTrapValue === core.commitInstr.asUInt)
        ),
        "rv32e_illegal_reg_trap_priority"
      )
      val rv32eRegTrap = trapEntry & (trace.trapCause === TrapCause.RV32E_REGISTER.U(4))
      DitDahE1Formal.assertActive(
        !rv32eRegTrap | (
          (trace.mcause === StandardCause.ILLEGAL_INSTRUCTION.U(xlen)) &
            (trace.mtval === trace.instr)
        ),
        "rv32e_reg_trap_priority_and_mtval"
      )
      DitDahE1Formal.assertActive(
        !trace.valid | (trace.nextPc.asBits.bits(parameter.pcAlignmentBits - 1, 0) === 0.B(parameter.pcAlignmentBits)),
        "trace_next_pc_aligned"
      )
      DitDahE1Formal.assertActive(
        !intrEntry | (trace.instr === 0.U(xlen)),
        "interrupt_trace_zero_instr"
      )
      DitDahE1Formal.assertActive(
        !(trace.valid & !intrEntry & intrTargetPending) | (trace.pc === intrTargetPc),
        "interrupt_target_pc_lands"
      )
      DitDahE1Formal.assertActive(
        !(core.isLoad & core.isStore) & !(core.loadResponseOk & core.storeResponseOk),
        "load_store_mutex"
      )

      // Fast 2-cycle WFI IRQ wake bound (core wakes on the immediate next cycle).
      DitDahE1Formal.assertActive(wfiCounter < 2.U(4), "wfi_wake_bounded")

      // Inductive alignment and multiply-fetch invariants for unbounded proofs.
      DitDahE1Formal.assertActive(
        core.pc.asBits.bits(parameter.pcAlignmentBits - 1, 0) === 0.B(parameter.pcAlignmentBits),
        "pc_aligned"
      )
      DitDahE1Formal.assertActive(
        core.csrMepc.asBits.bits(parameter.pcAlignmentBits - 1, 0) === 0.B(parameter.pcAlignmentBits),
        "mepc_aligned"
      )
      core.debugDpc.foreach { dpc =>
        DitDahE1Formal.assertActive(
          dpc.asBits.bits(parameter.pcAlignmentBits - 1, 0) === 0.B(parameter.pcAlignmentBits),
          "dpc_aligned"
        )
      }
      if parameter.enableZmmul then
        DitDahE1Formal.assertActive(
          !core.mulActive | (!core.fetchOutstanding & (core.stateRun | core.stateStraddle)),
          "mul_active_fetch_idle"
        )

      val prevStraddleBusFault = RegInit(false.B)
      val prevStraddlePmpFault = RegInit(false.B)
      val prevRunFetchFault = RegInit(false.B)
      val prevFetchPc = RegInit(0.U(xlen))
      val prevFetchPcPlus2 = RegInit(0.U(xlen))
      prevStraddleBusFault := core.stateStraddle & core.fetchResponseError & !core.debugResetReq
      prevStraddlePmpFault := core.stateStraddle & core.fetchPmpFault & !core.debugResetReq
      prevRunFetchFault := core.stateRun & (core.fetchPmpFault | core.fetchResponseError) & !core.debugResetReq
      prevFetchPc := core.pc
      prevFetchPcPlus2 := core.pcPlus2

      DitDahE1Formal.assertActive(
        !prevStraddleBusFault | (
          (core.csrMcause === StandardCause.INSTRUCTION_ACCESS_FAULT.B(xlen)) &
            (core.csrMepc === prevFetchPc) &
            (core.csrMtval === prevFetchPcPlus2)
        ),
        "straddle_bus_fault_mtval_pc_plus_2"
      )
      DitDahE1Formal.assertActive(
        !prevStraddlePmpFault | (
          (core.csrMepc === prevFetchPc) &
            (core.csrMtval === prevFetchPcPlus2)
        ),
        "straddle_pmp_fault_epc_tval"
      )
      DitDahE1Formal.assertActive(
        !prevRunFetchFault | (
          (core.csrMepc === prevFetchPc) &
            (core.csrMtval === prevFetchPc)
        ),
        "run_fetch_fault_epc_tval"
      )
      DitDahE1Formal.assertActive(
        !(core.stateRun & core.pcHalfwordHigh & core.instrCompressed & core.fetchResponseOk) |
          (!core.fetchResponseError & !core.fetchPmpFault),
        "rvc16_high_half_no_next_word_fault_leak"
      )
      DitDahE1Formal.assertActive(
        (!core.stateStraddle | (core.instrAddr === core.pcPlus2)) &
          (!core.stateRun | (core.instrAddr === (core.pc.asBits.bits(xlen - 1, 2) ## 0.B(2)).asUInt)),
        "straddle_addr_exact"
      )

    layer("Liveness"):
      DitDahE1Formal.assertEventually(sleepWithIrq, !asleep, "wfi_eventually_wakes")

    layer("Cover"):
      DitDahE1Formal.coverActive(coreReadError, "cover_axi_read_error")
      DitDahE1Formal.coverActive(coreWriteError, "cover_axi_write_error")
      DitDahE1Formal.coverActive(fatalTrap, "cover_fatal_trap")
      DitDahE1Formal.coverActive(asleep, "cover_sleep")
      DitDahE1Formal.coverActive(arStalled, "cover_axi_ar_stalled")
      DitDahE1Formal.coverActive(awStalled, "cover_axi_aw_stalled")
      DitDahE1Formal.coverActive(wStalled, "cover_axi_w_stalled")
      DitDahE1Formal.coverActive(readCount =/= 0.U(2), "cover_axi_read_outstanding")
      DitDahE1Formal.coverActive(writeAwPending | writeWPending, "cover_axi_write_pending")
      DitDahE1Formal.coverActive(arFire & rFire, "cover_axi_ar_r_same_cycle")
      DitDahE1Formal.coverActive(awFire & bFire, "cover_axi_aw_b_same_cycle")
      DitDahE1Formal.coverActive(retire & (trace.rs1Addr =/= 0.U(5)), "cover_retire_uses_rs1")
      DitDahE1Formal.coverActive(trapEntry, "cover_trap_entry")
      DitDahE1Formal.coverActive(mretRetire, "cover_mret_retire")
      DitDahE1Formal.coverActive(intrEntry, "cover_interrupt_entry")
      DitDahE1Formal.coverActive(intrEntry & maskExternal, "cover_interrupt_external")
      DitDahE1Formal.coverActive(intrEntry & !maskExternal & maskSoftware, "cover_interrupt_software")
      DitDahE1Formal.coverActive(intrEntry & !maskExternal & !maskSoftware, "cover_interrupt_timer")
      DitDahE1Formal.coverActive(sleepWithIrq, "cover_sleep_with_irq")
      DitDahE1Formal.coverActive(core.stateReset, "cover_mstatus_reset_state")
      DitDahE1Formal.coverActive(
        csrLegalAccess & (core.csrAddr === CsrAddr.MSTATUS.B(12)) & core.csrWriteEnable &
          (core.csrWriteData.bits(CsrBits.MSTATUS_MPP_HIGH, CsrBits.MSTATUS_MPP_LOW) =/= 3.B(2)),
        "cover_mstatus_write_non_mmode_mpp"
      )
      DitDahE1Formal.coverActive(
        csrLegalAccess & !core.csrValid,
        "cover_unimplemented_csr_trap"
      )
      DitDahE1Formal.coverActive(
        csrLegalAccess & (core.csrAddr === CsrAddr.MISA.B(12)) & !core.csrWriteEnable,
        "cover_mrw_misa_read"
      )
      DitDahE1Formal.coverActive(
        csrLegalAccess & (core.csrAddr === CsrAddr.MISA.B(12)) & core.csrWriteEnable,
        "cover_mrw_misa_write"
      )
      DitDahE1Formal.coverActive(
        csrLegalAccess & (core.csrAddr === CsrAddr.MIP.B(12)) & !core.csrWriteEnable,
        "cover_mrw_mip_read"
      )
      DitDahE1Formal.coverActive(
        csrLegalAccess & (core.csrAddr === CsrAddr.MIP.B(12)) & core.csrWriteEnable,
        "cover_mrw_mip_write"
      )
      DitDahE1Formal.coverActive(
        csrLegalAccess & (core.csrAddr.bits(11, 10) === 3.B(2)) & core.csrWriteEnable,
        "cover_ro_csr_write_trap"
      )
      DitDahE1Formal.coverActive(
        csrLegalAccess & (core.csrAddr.bits(11, 10) === 3.B(2)) & core.csrValid & !core.csrWriteEnable,
        "cover_ro_csr_id_read"
      )
      DitDahE1Formal.coverActive(
        csrLegalAccess & (core.csrAddr === CsrAddr.MSTATUSH.B(12)) & !core.csrWriteEnable,
        "cover_mstatush_read"
      )
      DitDahE1Formal.coverActive(
        csrLegalAccess & (core.csrAddr === CsrAddr.MSTATUSH.B(12)) & core.csrWriteEnable,
        "cover_mstatush_write"
      )
      DitDahE1Formal.coverActive(
        core.commitNow & core.regAccessIllegal,
        "cover_rv32e_reg_trap"
      )
      DitDahE1Formal.coverActive(
        core.commitNow & core.regAccessIllegal & rawMemMisaligned,
        "cover_rv32e_reg_preempts_mem_misalign"
      )
      DitDahE1Formal.coverActive(
        core.stateRun & (core.fetchPmpFault | core.fetchResponseError) & !core.debugResetReq,
        "cover_run_fetch_fault"
      )
      DitDahE1Formal.coverActive(
        trace.valid & !intrEntry & intrTargetPending,
        "cover_interrupt_target_pc_lands"
      )
      if parameter.prefetchWindowBits > 0 then
        DitDahE1Formal.coverActive(readCount === 2.U(2), "cover_prefetch_dual_outstanding")
      if parameter.enableJtag then
        DitDahE1Formal.coverActive(core.stateDebug, "cover_debug_halted")
        DitDahE1Formal.coverActive(core.debugResetReq, "cover_debug_reset_req")
      if parameter.enableC then
        DitDahE1Formal.coverActive(
          core.stateStraddle & core.fetchResponseError & !core.debugResetReq,
          "cover_straddle_bus_fault"
        )
        DitDahE1Formal.coverActive(
          core.stateRun & core.pcHalfwordHigh & core.instrCompressed & core.fetchResponseOk,
          "cover_rvc16_high_half_ok"
        )
        if parameter.pmpEntries > 0 then
          DitDahE1Formal.coverActive(
            core.stateStraddle & core.fetchPmpFault & !core.debugResetReq,
            "cover_straddle_pmp_fault"
          )
