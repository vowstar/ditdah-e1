// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.e1

import me.jiuyang.zaozi.*
import me.jiuyang.zaozi.default.{*, given}
import me.jiuyang.zaozi.reftpe.*
import me.jiuyang.zaozi.valuetpe.*
import org.llvm.mlir.scalalib.capi.ir.{Block, Context}

import java.lang.foreign.Arena

@generator
object DitDahE1Module
    extends Generator[DitDahE1Parameter, DitDahE1Layers, DitDahE1IO, DitDahE1Probe]
    with DitDahE1Pmp
    with DitDahE1Csr
    with DitDahE1DebugHart
    with DitDahE1Rvc:

  override def moduleName(parameter: DitDahE1Parameter): String = "DitDahE1"

  private def connectAxiOutputs(
      parameter: DitDahE1Parameter,
      io: Interface[DitDahE1IO],
      memAddrReg: Referable[UInt],
      memStoreDataReg: Referable[Bits],
      memStoreBeReg: Referable[UInt],
      instrAddr: Referable[UInt],
      stateLoad: Referable[Bool],
      prefetchOffer: Referable[Bool],
      prefetchAddress: Referable[UInt],
      storeAwValid: Referable[Bool],
      storeWValid: Referable[Bool],
      storeComplete: Referable[Bool],
      loadArValid: Referable[Bool],
      fetchArValid: Referable[Bool],
      prefetchAccepts: Referable[Bool],
      loadAcceptsResponse: Referable[Bool],
      fetchAcceptsResponse: Referable[Bool]
  )(
      using Arena,
      Context,
      Block,
      sourcecode.File,
      sourcecode.Line,
      sourcecode.Name.Machine,
      InstanceContext
  ): Unit =
    val axiAw = io.axi.aw
    val axiW  = io.axi.w
    val axiB  = io.axi.b
    val axiAr = io.axi.ar
    val axiR  = io.axi.r
    val rawAwAddr = (memAddrReg.asBits.bits(parameter.xlen - 1, 2) ## 0.B(2)).asUInt
    val rawArAddr = Wire(UInt(parameter.xlen))
    val rawArProt = Wire(UInt(3))
    rawArAddr := stateLoad.?(rawAwAddr, instrAddr)
    rawArProt := stateLoad.?(3.U(3), 7.U(3))
    when(prefetchOffer) {
      rawArAddr := prefetchAddress
      rawArProt := 7.U(3)
    }
    val axiArValidWire = prefetchOffer | loadArValid | fetchArValid
    axiAw.valid     := storeAwValid
    axiAw.bits.addr := storeAwValid.?(rawAwAddr, 0.U(parameter.xlen))
    axiAw.bits.prot := storeAwValid.?(3.U(3), 0.U(3))
    axiW.valid      := storeWValid
    axiW.bits.data  := storeWValid.?(memStoreDataReg.asUInt, 0.U(parameter.xlen))
    axiW.bits.strb  := storeWValid.?(memStoreBeReg, 0.U(4))
    axiB.ready      := storeComplete
    axiAr.valid     := axiArValidWire
    axiAr.bits.addr := axiArValidWire.?(rawArAddr, 0.U(parameter.xlen))
    axiAr.bits.prot := axiArValidWire.?(rawArProt, 0.U(3))
    axiR.ready      := prefetchAccepts | loadAcceptsResponse | fetchAcceptsResponse

  private def reverseBits32(v: Referable[Bits])(
      using Arena,
      Context,
      Block,
      sourcecode.File,
      sourcecode.Line,
      sourcecode.Name.Machine,
      InstanceContext
  ): Node[Bits] =
    (0 until 32).map(i => v.bits(i, i)).reduce(_ ## _)

  private def connectTrapCauseAndValue(
      parameter: DitDahE1Parameter,
      execKnown: Referable[Bool],
      csrIllegal: Referable[Bool],
      regAccessIllegal: Referable[Bool],
      targetMisaligned: Referable[Bool],
      loadMisaligned: Referable[Bool],
      storeMisaligned: Referable[Bool],
      loadPmpFault: Referable[Bool],
      storePmpFault: Referable[Bool],
      isEcall: Referable[Bool],
      isEbreak: Referable[Bool],
      isJal: Referable[Bool],
      isBranch: Referable[Bool],
      isJalr: Referable[Bool],
      immJ: Referable[UInt],
      immB: Referable[UInt],
      memAddrLow2: Referable[Bits],
      commitInstr: Referable[Bits],
      pcTarget: Referable[UInt],
      jalrTarget: Referable[UInt],
      memAddr: Referable[UInt],
      execTrapCause: Wire[UInt],
      standardTrapCause: Wire[Bits],
      standardTrapValue: Wire[UInt]
  )(
      using Arena,
      Context,
      Block,
      sourcecode.File,
      sourcecode.Line,
      sourcecode.Name.Machine,
      InstanceContext
  ): Unit =
    execTrapCause := TrapCause.NONE.U(4)
    when(!execKnown | csrIllegal) {
      execTrapCause := TrapCause.ILLEGAL.U(4)
    }
    when(regAccessIllegal) {
      execTrapCause := TrapCause.RV32E_REGISTER.U(4)
    }
    when(targetMisaligned) {
      execTrapCause := TrapCause.INSTRUCTION_MISALIGN.U(4)
    }
    when(loadMisaligned) {
      execTrapCause := TrapCause.LOAD_MISALIGN.U(4)
    }
    when(storeMisaligned) {
      execTrapCause := TrapCause.STORE_MISALIGN.U(4)
    }
    when(loadPmpFault) {
      execTrapCause := TrapCause.PMP_LOAD_FAULT.U(4)
    }
    when(storePmpFault) {
      execTrapCause := TrapCause.PMP_STORE_FAULT.U(4)
    }
    when(isEcall) {
      execTrapCause := TrapCause.ECALL.U(4)
    }
    when(isEbreak) {
      execTrapCause := TrapCause.EBREAK.U(4)
    }

    standardTrapCause := StandardCause.ILLEGAL_INSTRUCTION.B(parameter.xlen)
    when(targetMisaligned) {
      standardTrapCause := StandardCause.INSTRUCTION_MISALIGNED.B(parameter.xlen)
    }
    when(loadMisaligned) {
      standardTrapCause := StandardCause.LOAD_MISALIGNED.B(parameter.xlen)
    }
    when(storeMisaligned) {
      standardTrapCause := StandardCause.STORE_MISALIGNED.B(parameter.xlen)
    }
    when(loadPmpFault) {
      standardTrapCause := StandardCause.LOAD_ACCESS_FAULT.B(parameter.xlen)
    }
    when(storePmpFault) {
      standardTrapCause := StandardCause.STORE_ACCESS_FAULT.B(parameter.xlen)
    }
    when(isEcall) {
      standardTrapCause := StandardCause.ECALL_M.B(parameter.xlen)
    }
    when(isEbreak) {
      standardTrapCause := StandardCause.BREAKPOINT.B(parameter.xlen)
    }

    standardTrapValue := 0.U(parameter.xlen)
    when(!execKnown | csrIllegal | regAccessIllegal) {
      standardTrapValue := commitInstr.asUInt
      if !parameter.enableC then
        when(commitInstr.bits(1, 0) =/= 3.B(2)) {
          standardTrapValue := (0.B(16) ## commitInstr.bits(15, 0)).asUInt
        }
    }
    if !parameter.enableC then
      when((isJal & immJ.asBits.bit(1) | isBranch & immB.asBits.bit(1)) & !regAccessIllegal) {
        standardTrapValue := pcTarget
      }
      when(isJalr & memAddrLow2.bit(1) & !regAccessIllegal) {
        standardTrapValue := jalrTarget
      }
    when(loadMisaligned | storeMisaligned | loadPmpFault | storePmpFault) {
      standardTrapValue := memAddr
    }

  private def connectCsrUpdates(
      parameter: DitDahE1Parameter,
      stateSleep: Referable[Bool],
      debugHaltReq: Referable[Bool],
      debugResetReq: Referable[Bool],
      nmiTrapPending: Referable[Bool],
      fetchResponseError: Referable[Bool],
      fetchPmpFault: Referable[Bool],
      fetchFaultTval: Referable[UInt],
      loadResponseError: Referable[Bool],
      storeResponseError: Referable[Bool],
      loadResponseOk: Referable[Bool],
      storeResponseOk: Referable[Bool],
      commitNonMem: Referable[Bool],
      execTrap: Referable[Bool],
      csrWriteEnable: Referable[Bool],
      isMret: Referable[Bool],
      irqTrapPending: Referable[Bool],
      postCommitIrqTrapPending: Referable[Bool],
      csrAddr: Referable[Bits],
      csrWriteData: Referable[Bits],
      postCommitMstatus: Referable[Bits],
      irqCause: Referable[Bits],
      postCommitIrqCause: Referable[Bits],
      standardTrapCause: Referable[Bits],
      standardTrapValue: Referable[UInt],
      pc: Referable[UInt],
      memNextPc: Referable[UInt],
      alignedExecNextPc: Referable[UInt],
      memAddrReg: Referable[UInt],
      csrMstatus: Reg[Bits],
      csrMie: Reg[Bits],
      csrMtvec: Reg[UInt],
      csrMscratch: Reg[Bits],
      csrMepc: Reg[UInt],
      csrMcause: Reg[Bits],
      csrMtval: Reg[UInt],
      pmpStateOpt: Option[PmpState]
  )(
      using Arena,
      Context,
      Block,
      sourcecode.File,
      sourcecode.Line,
      sourcecode.Name.Machine,
      InstanceContext,
      ClockScope,
      ResetScope
  ): Unit =
    val takeSleepNmi   = stateSleep & nmiTrapPending & !debugHaltReq & !debugResetReq
    val takeMemNmi     = (loadResponseOk | storeResponseOk) & nmiTrapPending & !debugHaltReq & !debugResetReq
    val takeCommitNmi  = commitNonMem & !execTrap & nmiTrapPending & !debugResetReq
    val takeAnyNmi     = takeSleepNmi | takeMemNmi | takeCommitNmi
    val takeSleepIrq   = stateSleep & irqTrapPending & !debugHaltReq
    val takeMemIrq     = (loadResponseOk | storeResponseOk) & irqTrapPending & !debugHaltReq & !debugResetReq
    val takeCommitTrap = commitNonMem & execTrap
    val takeCommitIrq  = commitNonMem & !execTrap & postCommitIrqTrapPending
    val takeAnyTrapIrq =
      takeAnyNmi | takeSleepIrq | fetchResponseError | fetchPmpFault | loadResponseError | storeResponseError |
      takeMemIrq | takeCommitTrap | takeCommitIrq
    val commitCsrWrite = commitNonMem & !execTrap & csrWriteEnable
    val commitMret     = commitNonMem & !execTrap & isMret

    val wrMstatus  = commitCsrWrite & (csrAddr === CsrAddr.MSTATUS.B(12))
    val wrMie      = commitCsrWrite & (csrAddr === CsrAddr.MIE.B(12))
    val wrMtvec    = commitCsrWrite & (csrAddr === CsrAddr.MTVEC.B(12))
    val wrMscratch = commitCsrWrite & (csrAddr === CsrAddr.MSCRATCH.B(12))
    val wrMepc     = commitCsrWrite & (csrAddr === CsrAddr.MEPC.B(12))
    val wrMcause   = commitCsrWrite & (csrAddr === CsrAddr.MCAUSE.B(12))
    val wrMtval    = commitCsrWrite & (csrAddr === CsrAddr.MTVAL.B(12))

    when(takeAnyTrapIrq | commitMret | wrMstatus) {
      when(wrMstatus) { csrMstatus := writableMstatus(csrWriteData) }
      when(commitMret) { csrMstatus := mretMstatus(csrMstatus) }
      when(takeAnyTrapIrq) {
        csrMstatus := (takeCommitNmi | takeCommitIrq).?(trapMstatus(postCommitMstatus), trapMstatus(csrMstatus))
      }
    }
    when(wrMie) {
      csrMie := (csrWriteData & 0x888.B(parameter.xlen)).bits(parameter.xlen - 1, 0)
    }
    when(wrMtvec) {
      csrMtvec := (csrWriteData.bits(parameter.xlen - 1, 2) ## 0.B(2)).asUInt
    }
    when(wrMscratch) {
      csrMscratch := csrWriteData
    }
    when(takeAnyTrapIrq | wrMepc) {
      val nextMepc = Wire(UInt(parameter.xlen))
      nextMepc := pc
      when(wrMepc) { nextMepc := csrWriteData.asUInt }
      when(takeMemNmi | takeMemIrq) { nextMepc := memNextPc }
      when(takeCommitNmi | takeCommitIrq) { nextMepc := isMret.?(csrMepc, alignedExecNextPc) }
      when(takeSleepNmi | takeSleepIrq | fetchResponseError | fetchPmpFault | loadResponseError | storeResponseError) {
        nextMepc := pc
      }
      csrMepc := (nextMepc.asBits.bits(parameter.xlen - 1, parameter.pcAlignmentBits) ## 0.B(parameter.pcAlignmentBits)).asUInt
    }
    when(takeAnyTrapIrq | wrMcause) {
      csrMcause := standardTrapCause
      when(wrMcause) { csrMcause := csrWriteData }
      when(takeSleepIrq | takeMemIrq) { csrMcause := irqCause }
      when(fetchResponseError | fetchPmpFault) { csrMcause := 1.B(parameter.xlen) }
      when(loadResponseError) { csrMcause := 5.B(parameter.xlen) }
      when(storeResponseError) { csrMcause := 7.B(parameter.xlen) }
      when(takeCommitIrq) { csrMcause := postCommitIrqCause }
      when(takeAnyNmi) { csrMcause := BigInt("80000000", 16).B(parameter.xlen) }
    }
    when(takeAnyTrapIrq | wrMtval) {
      csrMtval := standardTrapValue
      when(wrMtval) { csrMtval := csrWriteData.asUInt }
      when(takeAnyNmi | takeSleepIrq | takeMemIrq | takeCommitIrq) { csrMtval := 0.U(parameter.xlen) }
      when(fetchResponseError | fetchPmpFault) { csrMtval := fetchFaultTval }
      when(loadResponseError | storeResponseError) { csrMtval := memAddrReg }
    }
    connectPmpWrites(commitCsrWrite, csrAddr, csrWriteData, pmpStateOpt, parameter)

  private def connectMultiply(
      parameter: DitDahE1Parameter,
      fetchResponseOk: Referable[Bool],
      coreSleeping: Referable[Bool],
      stateStraddle: Referable[Bool],
      stateRun: Referable[Bool],
      straddled32: Referable[Bool],
      isMultiply: Referable[Bool],
      regAccessIllegal: Referable[Bool],
      debugHaltReq: Referable[Bool],
      debugResetReq: Referable[Bool],
      funct3: Referable[Bits],
      rs1Data: Referable[UInt],
      rs2Data: Referable[UInt],
      fetchRequest: Wire[Bool],
      instrRdata: Wire[Bits],
      instrReady: Wire[Bool],
      execWdata: Wire[UInt]
  )(
      using Arena,
      Context,
      Block,
      sourcecode.File,
      sourcecode.Line,
      sourcecode.Name.Machine,
      InstanceContext,
      ClockScope,
      ResetScope
  ): Referable[Bool] =
    val active = RegInit(false.B)
    val count = Reg(UInt(6))
    val upper = Reg(Bits(33))
    val lower = Reg(Bits(32))
    val saveMultiplyFields = parameter.isolateMultiplyOperands && !parameter.enableC
    val instructionWord = Reg(Bits(if saveMultiplyFields then 14 else 32))
    val finished = count === 32.U(6)
    val cancel = debugHaltReq | debugResetReq
    val start = !active & fetchResponseOk & (stateStraddle | (stateRun & !straddled32)) &
      isMultiply & !regAccessIllegal & !cancel
    when(!coreSleeping) {
      when(start) {
        active := true.B
        count := 0.U(6)
        upper := 0.B(33)
        lower := rs2Data.asBits
        if parameter.fastSmallMultiply then
          val narrow = (funct3 === 0.B(3)) & ((rs1Data.asBits | rs2Data.asBits).bits(31, 9) === 0.B(23))
          when(narrow) {
            val product = if parameter.isolateMultiplyOperands then
              val smallLeft = isMultiply.?(rs1Data.asBits.bits(8, 0).asUInt, 0.U(9))
              val smallRight = isMultiply.?(rs2Data.asBits.bits(8, 0).asUInt, 0.U(9))
              smallLeft * smallRight
            else rs1Data.asBits.bits(8, 0).asUInt * rs2Data.asBits.bits(8, 0).asUInt
            lower := 0.B(14) ## product.asBits
            count := 32.U(6)
          }
        if saveMultiplyFields then
          instructionWord := instrRdata.bits(23, 20) ## instrRdata.bits(18, 15) ##
            instrRdata.bits(13, 12) ## instrRdata.bits(10, 7)
        else instructionWord := instrRdata
        instrReady := false.B
      }
      when(active) {
        fetchRequest := false.B
        if saveMultiplyFields then
          instrRdata := 1.B(7) ## 0.B(1) ## instructionWord.bits(13, 10) ##
            0.B(1) ## instructionWord.bits(9, 6) ## 0.B(1) ## instructionWord.bits(5, 4) ##
            0.B(1) ## instructionWord.bits(3, 0) ## 0x33.B(7)
        else instrRdata := instructionWord
        instrReady := finished & !cancel
        when(finished | cancel) {
          active := false.B
        }.otherwise {
          val signedLeft = (funct3 === 1.B(3)) | (funct3 === 2.B(3))
          val multiplicand = if parameter.isolateMultiplyOperands then active.?(rs1Data, 0.U(32)).asBits else rs1Data.asBits
          val sign = if parameter.isolateMultiplyOperands then signedLeft & multiplicand.bit(31)
            else signedLeft & rs1Data.asBits.bit(31)
          val bits = parameter.multiplyBitsPerCycle
          val sum = if bits == 1 then
            val term = lower.bit(0).?((sign.asBits ## sign.asBits ## multiplicand).asUInt, 0.U(34))
            val extended = (upper.bits(32, 32) ## upper).asUInt
            val subtract = (count === 31.U(6)) & (funct3 === 1.B(3))
            subtract.?(extended - term, extended + term).asBits
          else
            val lastSigned = (count === (32 - bits).U(6)) & (funct3 === 1.B(3)) & lower.bit(bits - 1)
            val digit = (lastSigned.asBits ## lower.bits(bits - 1, 0)).asSInt
            val term = (sign.asBits ## multiplicand).asSInt * digit
            val extended = ((0 to bits).map(_ => upper.bits(32, 32)).reduce(_ ## _) ## upper).asUInt
            (extended + term.asBits.asUInt).asBits
          upper := sum.bits(32 + bits, bits)
          lower := sum.bits(bits - 1, 0) ## lower.bits(31, bits)
          count := (count + bits.U(6)).asBits.bits(5, 0).asUInt
        }
      }
    }
    when(isMultiply) {
      execWdata := (funct3 === 0.B(3)).?(lower.asUInt, upper.bits(31, 0).asUInt)
    }
    active

  private def connectMemFormat(
      parameter: DitDahE1Parameter,
      isStore: Referable[Bool],
      funct3: Referable[Bits],
      memAddr: Referable[UInt],
      rs2Data: Referable[UInt],
      axiRData: Referable[UInt],
      memAddrReg: Referable[UInt],
      memFunct3Reg: Referable[UInt],
      storeData: Wire[Bits],
      storeBe: Wire[UInt],
      loadByte: Wire[Bits],
      loadHalf: Wire[Bits],
      loadWdata: Wire[Bits],
      loadMemMask: Wire[UInt]
  )(
      using Arena,
      Context,
      Block,
      sourcecode.File,
      sourcecode.Line,
      sourcecode.Name.Machine,
      InstanceContext
  ): Unit =
    storeData := 0.B(parameter.xlen)
    storeBe := 0.U(4)
    when(isStore) {
      when(funct3 === 0.B(3)) {
        when(memAddr.asBits.bits(1, 0) === 0.B(2)) {
          storeData := 0.B(24) ## rs2Data.asBits.bits(7, 0)
          storeBe := 1.U(4)
        }
        when(memAddr.asBits.bits(1, 0) === 1.B(2)) {
          storeData := 0.B(16) ## rs2Data.asBits.bits(7, 0) ## 0.B(8)
          storeBe := 2.U(4)
        }
        when(memAddr.asBits.bits(1, 0) === 2.B(2)) {
          storeData := 0.B(8) ## rs2Data.asBits.bits(7, 0) ## 0.B(16)
          storeBe := 4.U(4)
        }
        when(memAddr.asBits.bits(1, 0) === 3.B(2)) {
          storeData := rs2Data.asBits.bits(7, 0) ## 0.B(24)
          storeBe := 8.U(4)
        }
      }
      when(funct3 === 1.B(3)) {
        when(!memAddr.asBits.bit(1)) {
          storeData := 0.B(16) ## rs2Data.asBits.bits(15, 0)
          storeBe := 3.U(4)
        }
        when(memAddr.asBits.bit(1)) {
          storeData := rs2Data.asBits.bits(15, 0) ## 0.B(16)
          storeBe := 0xc.U(4)
        }
      }
      when(funct3 === 2.B(3)) {
        storeData := rs2Data.asBits
        storeBe := 0xf.U(4)
      }
    }
    loadByte := axiRData.asBits.bits(7, 0)
    when(memAddrReg.asBits.bits(1, 0) === 1.B(2)) {
      loadByte := axiRData.asBits.bits(15, 8)
    }
    when(memAddrReg.asBits.bits(1, 0) === 2.B(2)) {
      loadByte := axiRData.asBits.bits(23, 16)
    }
    when(memAddrReg.asBits.bits(1, 0) === 3.B(2)) {
      loadByte := axiRData.asBits.bits(31, 24)
    }
    loadHalf := memAddrReg.asBits.bit(1).?(axiRData.asBits.bits(31, 16), axiRData.asBits.bits(15, 0))
    loadWdata := axiRData.asBits
    when(memFunct3Reg === 0.U(3)) {
      loadWdata := loadByte.bit(7).?(0xffffff.B(24), 0.B(24)) ## loadByte
    }
    when(memFunct3Reg === 1.U(3)) {
      loadWdata := loadHalf.bit(15).?(0xffff.B(16), 0.B(16)) ## loadHalf
    }
    when(memFunct3Reg === 4.U(3)) {
      loadWdata := 0.B(24) ## loadByte
    }
    when(memFunct3Reg === 5.U(3)) {
      loadWdata := 0.B(16) ## loadHalf
    }
    loadMemMask := 0.U(4)
    when((memFunct3Reg === 0.U(3)) | (memFunct3Reg === 4.U(3))) {
      when(memAddrReg.asBits.bits(1, 0) === 0.B(2)) { loadMemMask := 1.U(4) }
      when(memAddrReg.asBits.bits(1, 0) === 1.B(2)) { loadMemMask := 2.U(4) }
      when(memAddrReg.asBits.bits(1, 0) === 2.B(2)) { loadMemMask := 4.U(4) }
      when(memAddrReg.asBits.bits(1, 0) === 3.B(2)) { loadMemMask := 8.U(4) }
    }
    when((memFunct3Reg === 1.U(3)) | (memFunct3Reg === 5.U(3))) {
      loadMemMask := memAddrReg.asBits.bit(1).?(0xc.U(4), 3.U(4))
    }
    when(memFunct3Reg === 2.U(3)) {
      loadMemMask := 0xf.U(4)
    }

  private def connectPrefetchUnit(
      parameter: DitDahE1Parameter,
      instrAddr: Referable[UInt],
      stateRun: Referable[Bool],
      fetchRequest: Referable[Bool],
      fetchOutstanding: Referable[Bool],
      memOutstanding: Referable[Bool],
      pcHalfwordHigh: Referable[Bool],
      fetchResponseOk: Referable[Bool],
      memAddrReg: Referable[UInt],
      stateStore: Referable[Bool],
      stateSleep: Referable[Bool],
      irqTrapPending: Referable[Bool],
      stateIrq: Referable[Bool],
      stateDebug: Referable[Bool],
      debugResetReq: Referable[Bool],
      debugResetNow: Referable[Bool],
      debugHaltReq: Referable[Bool],
      fetchArStalled: Referable[Bool],
      commitNow: Referable[Bool],
      isFence: Referable[Bool],
      fetchArFire: Referable[Bool],
      loadArFire: Referable[Bool],
      axiArReady: Referable[Bool],
      axiRValid: Referable[Bool],
      axiRData: Referable[UInt],
      axiRResp: Referable[UInt],
      instrRdata: Wire[Bits],
      prefetchClaim: Wire[Bool],
      specOwnsResponse: Wire[Bool],
      fetchAcceptsResponse: Wire[Bool],
      prefetchOffer: Wire[Bool],
      prefetchBusy: Wire[Bool],
      prefetchAddress: Wire[UInt],
      prefetchAccepts: Wire[Bool],
      fetchArValid: Wire[Bool],
      fetchResponseFire: Wire[Bool],
      fetchResponseError: Wire[Bool],
      coreSleeping: Referable[Bool],
      prefetchDraining: Wire[Bool],
      fetchPmpDeny: Referable[Bool],
      pmpCsrWrite: Referable[Bool],
      suppressPrefetchOffer: Referable[Bool],
      suppressHeldChain: Referable[Bool],
      pmpStateOpt: Option[PmpState],
      effectiveResetVector: Referable[UInt],
      nmiTrapPending: Referable[Bool]
  )(
      using Arena,
      Context,
      Block,
      sourcecode.File,
      sourcecode.Line,
      sourcecode.Name.Machine,
      InstanceContext,
      ClockScope,
      ResetScope
  ): Unit =
    val bits = parameter.prefetchWindowBits
    val base = if parameter.enableBootStraps then
      effectiveResetVector.asBits.bits(31, bits)
    else
      (parameter.resetVector >>> bits).B(32 - bits)
    val specFirst = RegInit(false.B)
    val offer = RegInit(false.B)
    val pending = RegInit(false.B)
    val held = RegInit(false.B)
    val stale = RegInit(false.B)
    val offset = Reg(Bits(bits - 2))
    val data = Reg(Bits(32))
    val error = Reg(Bool())
    prefetchDraining := offer | pending
    val inWindow = instrAddr.asBits.bits(31, bits) === base
    val current = instrAddr.asBits.bits(bits - 1, 2)
    val reused = Wire(Bool())
    val upper = Wire(Bits(16))
    reused := false.B
    upper := 0.B(16)
    if parameter.enableC then
      val saved = RegInit(false.B)
      val tag = Reg(Bits(bits - 2))
      val half = Reg(Bits(16))
      reused := saved & stateRun & fetchRequest & !fetchOutstanding & !fetchPmpDeny & pcHalfwordHigh & inWindow & (current === tag)
      upper := half
      val modifies = (memAddrReg.asBits.bits(31, bits) === base) & (memAddrReg.asBits.bits(bits - 1, 2) === tag)
      when(!coreSleeping) {
        when(fetchResponseOk & !reused & inWindow) {
          saved := true.B
          tag := current
          half := instrRdata.bits(31, 16)
        }
        when((stateStore & modifies) | (stateSleep & (irqTrapPending | nmiTrapPending) & !debugHaltReq) | stateIrq | stateDebug | debugResetReq | debugHaltReq | (commitNow & isFence) | pmpCsrWrite) { saved := false.B }
      }
    val hit = !reused & !fetchPmpDeny & inWindow & (offset === current) & !stale & fetchRequest & !fetchOutstanding
    val lastWord = current === ((BigInt(1) << (bits - 2)) - 1).B(bits - 2)
    val nextOffset = (current.asUInt + 1.U(bits - 2)).asBits.bits(bits - 3, 0)
    val nextPrefetchAddr = (base ## nextOffset ## 0.B(2)).asUInt
    val nextPrefetchPmpDeny = pmpCheckDeny(nextPrefetchAddr, isExec = true, isWrite = false.B, pmpStateOpt, parameter)
    val claim = hit & pending
    val chain = (claim | (held & hit & !suppressHeldChain)) & !lastWord & !nextPrefetchPmpDeny & !debugResetReq
    prefetchClaim := claim
    val issued = offer & axiArReady
    val canReceive = (pending | issued) & (specFirst | (!fetchOutstanding & !memOutstanding))
    specOwnsResponse := pending & (specFirst | (!fetchOutstanding & !memOutstanding))
    fetchAcceptsResponse := !stateIrq & (fetchOutstanding | fetchArFire) & !specOwnsResponse
    val receive = canReceive & axiRValid
    val served = hit & (held | receive)
    val fault = held.?(error, axiRResp =/= 0.U(2))
    val storeHits = (memAddrReg.asBits.bits(31, bits) === base) & (memAddrReg.asBits.bits(bits - 1, 2) === offset)
    val invalidate = (stateStore & storeHits) | (stateSleep & (irqTrapPending | nmiTrapPending) & !debugHaltReq) | stateIrq | stateDebug | debugResetReq | debugHaltReq |
      (commitNow & isFence) | pmpCsrWrite
    prefetchOffer := offer | chain
    prefetchBusy := offer
    prefetchAddress := (base ## chain.?(nextOffset, offset) ## 0.B(2)).asUInt
    prefetchAccepts := canReceive
    val irqEarlyFetchAr = stateIrq & !fetchOutstanding & !fetchPmpDeny & ((!debugHaltReq & !debugResetReq) | fetchArStalled) & !offer
    fetchArValid := (!reused & !fetchPmpDeny & fetchRequest & !fetchOutstanding & !offer & !(held & hit) & !(pending & hit)) | irqEarlyFetchAr
    fetchResponseFire := (fetchAcceptsResponse & axiRValid) | served | reused
    fetchResponseError := (fetchAcceptsResponse & axiRValid & (axiRResp =/= 0.U(2))) | (served & fault)
    when(held & hit) { instrRdata := data }
    when(reused) { instrRdata := upper ## 0.B(16) }
    when(!coreSleeping) {
      when(held & !hit & fetchRequest & !reused) { held := false.B }
      when(fetchArFire) {
        held := false.B
        when(inWindow & !lastWord & !nextPrefetchPmpDeny & !stateIrq & !suppressPrefetchOffer & !debugResetReq & (!pending | receive)) {
          offset := nextOffset
          offer := true.B
          stale := false.B
        }
      }
      when(issued) {
        offer := false.B
        pending := true.B
      }
      when(receive) {
        val holdReceive = !hit & !stale & !fetchArValid
        pending := false.B
        held := holdReceive
        when(holdReceive) {
          data := axiRData.asBits
          error := axiRResp =/= 0.U(2)
        }
      }
      when(pending & (fetchArFire | loadArFire)) { specFirst := !receive }
      when(receive) { specFirst := false.B }
      when(claim) { pending := false.B }
      when(served) { held := false.B }
      when(chain) {
        stale := false.B
        offset := nextOffset
        offer := !axiArReady
        pending := axiArReady
      }
      when(invalidate) {
        held := false.B
        stale := true.B
      }
      if parameter.enableJtag then
        when(debugResetNow) {
          specFirst := false.B
          held := false.B
          stale := false.B
        }
    }

  def architecture(parameter: DitDahE1Parameter) =
    val io = summon[Interface[DitDahE1IO]]
    val probe = summon[ProbeInterface[DitDahE1Probe]]

    // Channel locals keep the architecture method under the JVM 64 KB cap.
    val axiAw = io.axi.aw
    val axiW  = io.axi.w
    val axiB  = io.axi.b
    val axiAr = io.axi.ar
    val axiR  = io.axi.r

    given ClockScope = ClockScope.posedge(io.clock.clock)
    val aonClk: Ref[Clock] = io.aonClock.map(_.clock).getOrElse(io.clock.clock)
    val coreResetSig: Ref[Reset] =
      if parameter.enableWarmReset then
        val combined = Wire(new DebugClockReset.Signal)
        combined.value := (io.reset.reset.asBool | io.warmReset.get.reset.asBool).asReset
        combined.value
      else io.reset.reset
    given ResetScope = ResetScope.syncActiveHigh(coreResetSig)

    val debugDtm = Option.when(parameter.enableJtag)(DitDahE1JtagDtm.instantiate(parameter))
    val debugModule = Option.when(parameter.enableJtag)(DitDahE1DebugModule.instantiate(parameter))

    io.jtag.foreach { jtag =>
      val dtm = debugDtm.get
      val dm  = debugModule.get
      dtm.io.tck := jtag.tck
      dtm.io.reset := io.reset.reset
      dtm.io.tms := jtag.tms
      dtm.io.tdi := jtag.tdi
      dtm.io.trstN := jtag.trstN
      jtag.tdo := dtm.io.tdo
      jtag.tdoEnable := dtm.io.tdoEnable

      dm.io.clock := aonClk
      dm.io.reset := io.reset.reset
      dm.io.requestToggle := dtm.io.requestToggle
      dm.io.requestAddr := dtm.io.requestAddr
      dm.io.requestData := dtm.io.requestData
      dm.io.requestOp := dtm.io.requestOp
      dtm.io.responseToggle := dm.io.responseToggle
      dtm.io.responseAddr := dm.io.responseAddr
      dtm.io.responseData := dm.io.responseData
      dtm.io.responseOp := dm.io.responseOp

      io.dft.foreach { dft =>
        dtm.io.scanClock.foreach(_ := aonClk)
        dtm.io.testMode.foreach(_ := dft.testMode)
        dm.io.testMode.foreach(_ := dft.testMode)
      }
      io.boot.foreach { boot =>
        dtm.io.idcode.foreach(_ := boot.jtagIdcode.get)
        dm.io.extResetHaltReq.foreach(_ := boot.resethaltreq)
      }
      io.systemReset.foreach(_.reset := dm.io.ndmreset.asReset)
    }

    val effectiveResetVector = Wire(UInt(parameter.xlen))
    effectiveResetVector := io.boot.map { b =>
      (b.resetVector.asBits.bits(parameter.xlen - 1, parameter.pcAlignmentBits) ## 0.B(parameter.pcAlignmentBits)).asUInt
    }.getOrElse(parameter.resetVector.U(parameter.xlen))

    val pc       = RegInit(parameter.resetVector.U(parameter.xlen))
    val instrReg = RegInit(0.B(parameter.xlen))
    val fetched  = RegInit(false.B)
    val fetchOutstanding = RegInit(false.B)
    val memOutstanding = RegInit(false.B)
    val storeAwDone = RegInit(false.B)
    val storeWDone  = RegInit(false.B)
    val state    = RegInit(CoreState.RESET.U(3))
    val straddleLowHalfword = RegInit(0.B(16))
    val memInstrReg      = RegInit(0.B(parameter.xlen))
    val memLenReg        = RegInit(0.U(3))
    val memCompressedReg = Option.when(parameter.enableC)(RegInit(false.B))
    val memAddrReg       = Reg(UInt(parameter.xlen))
    val memRdReg         = Reg(Bits(4))
    val memFunct3Reg     = Reg(UInt(3))
    val memStoreDataReg  = Reg(Bits(parameter.xlen))
    val memStoreBeReg    = Reg(UInt(4))
    val irqCauseReg      = RegInit(0.B(parameter.xlen))
    val csrMstatus       = RegInit(CsrBits.MSTATUS_RESET.B(parameter.xlen))
    val csrMie           = RegInit(0.B(parameter.xlen))
    val csrMtvec         = RegInit(0.U(parameter.xlen))
    val csrMscratch      = RegInit(0.B(parameter.xlen))
    val csrMepc          = RegInit(0.U(parameter.xlen))
    val csrMcause        = RegInit(0.B(parameter.xlen))
    val csrMtval         = RegInit(0.U(parameter.xlen))
    val trapEventReg       = RegInit(false.B)
    val inTrapHandlerEntry = Option.when(parameter.hasExtendedStatus)(RegInit(false.B))
    val lockupReg          = Option.when(parameter.hasExtendedStatus)(RegInit(false.B))
    val nmiPrev            = Option.when(parameter.enableNmi && !parameter.enableAonClock)(RegInit(false.B))
    val nmiLatched         = Option.when(parameter.enableNmi && !parameter.enableAonClock)(RegInit(false.B))
    val nmiTakenToggle     = Option.when(parameter.enableNmi && parameter.enableAonClock)(RegInit(false.B))
    val nmiIrqActive       = Option.when(parameter.enableNmi)(RegInit(false.B))
    val pmpStateOpt      = createPmpState(parameter)
    val gpr = DitDahE1Gpr.instantiate(parameter)
    gpr.io.clock := io.clock.clock
    gpr.io.reset := coreResetSig
    gpr.io.raddr1 := 0.U(5)
    gpr.io.raddr2 := 0.U(5)
    gpr.io.raddr3 := 0.U(5)
    gpr.io.we := false.B
    gpr.io.waddr := 0.U(5)
    gpr.io.wdata := 0.U(parameter.xlen)
    gpr.io.clearAll := false.B

    val debugDcsr = Option.when(parameter.enableJtag)(RegInit(0x40000003.U(parameter.xlen)))
    val debugDpc = Option.when(parameter.enableJtag)(RegInit(parameter.resetVector.U(parameter.xlen)))
    val debugStepActive = Option.when(parameter.enableJtag)(RegInit(false.B))
    val debugResumeAck = Option.when(parameter.enableJtag)(RegInit(false.B))
    val debugResetAck = Option.when(parameter.enableJtag)(RegInit(false.B))
    val debugResetActive = Option.when(parameter.enableJtag)(RegInit(false.B))
    val debugResetPending = Option.when(parameter.enableJtag)(RegInit(false.B))
    val debugAbstractDone = Option.when(parameter.enableJtag)(RegInit(false.B))
    val debugAbstractError = Option.when(parameter.enableJtag)(RegInit(AbstractCommandError.NONE.U(3)))
    val debugAbstractRdata = Option.when(parameter.enableJtag)(RegInit(0.U(parameter.xlen)))
    val debugMemBusy = Option.when(parameter.enableJtag)(RegInit(false.B))
    val debugMemWrite = Option.when(parameter.enableJtag)(RegInit(false.B))
    val debugMemAddr = Option.when(parameter.enableJtag)(RegInit(0.U(parameter.xlen)))
    val debugMemSize = Option.when(parameter.enableJtag)(RegInit(0.U(3)))
    val debugMemData = Option.when(parameter.enableJtag)(RegInit(0.U(parameter.xlen)))
    val debugMemOutstanding = Option.when(parameter.enableJtag)(RegInit(false.B))
    val debugMemAwDone = Option.when(parameter.enableJtag)(RegInit(false.B))
    val debugMemWDone = Option.when(parameter.enableJtag)(RegInit(false.B))
    val fetchArStalled = Option.when(parameter.enableJtag)(RegInit(false.B))

    val stateReset        = Wire(Bool())
    val stateRun          = Wire(Bool())
    val stateTrap         = Wire(Bool())
    val stateDebug        = Wire(Bool())
    val stateStraddle     = Wire(Bool())
    val stateLoad         = Wire(Bool())
    val stateStore        = Wire(Bool())
    val stateSleep        = Wire(Bool())
    val stateIrq          = Wire(Bool())
    val pcHalfwordHigh    = Wire(Bool())
    val pcFetchAddr       = Wire(UInt(parameter.xlen))
    val instrAddr         = Wire(UInt(parameter.xlen))
    val lowerHalfwordBits = Wire(Bits(2))
    val upperHalfwordBits = Wire(Bits(2))
    val instrLowBits      = Wire(Bits(2))
    val instrCompressed   = Wire(Bool())
    val straddled32       = Wire(Bool())
    val pcPlus2           = Wire(UInt(parameter.xlen))
    val pcPlus4           = Wire(UInt(parameter.xlen))
    val sequentialPc      = Wire(UInt(parameter.xlen))
    val execNextPc        = Wire(UInt(parameter.xlen))
    val selectedHalfword  = Wire(Bits(16))
    val selectedInstr     = Wire(Bits(parameter.xlen))
    val straddledInstr    = Wire(Bits(parameter.xlen))
    val decodedInstr      = Wire(Bits(parameter.xlen))
    val cDecodedInstr     = Wire(Bits(parameter.xlen))
    val cNoWriteHint      = Wire(Bool())
    val cInsn             = Wire(Bits(16))
    val cQuadrant         = Wire(Bits(2))
    val cFunct3           = Wire(Bits(3))
    val cRdRs1            = Wire(Bits(5))
    val cRs2              = Wire(Bits(5))
    val cRdPrime          = Wire(Bits(5))
    val cRs1Prime         = Wire(Bits(5))
    val cRs2Prime         = Wire(Bits(5))
    val cShamt            = Wire(Bits(5))
    val cImm6             = Wire(Bits(parameter.xlen))
    val cAddi4spnImm      = Wire(Bits(parameter.xlen))
    val cLwImm            = Wire(Bits(parameter.xlen))
    val cLwspImm          = Wire(Bits(parameter.xlen))
    val cSwspImm          = Wire(Bits(parameter.xlen))
    val cAddi16spImm      = Wire(Bits(parameter.xlen))
    val cBranchImm        = Wire(Bits(parameter.xlen))
    val cJumpImm          = Wire(Bits(parameter.xlen))
    val commitNow         = Wire(Bool())
    val commitInstr       = Wire(Bits(parameter.xlen))
    val commitLen         = Wire(UInt(3))
    val commitCompressed  = Wire(Bool())
    val fetchRequest      = Wire(Bool())
    val fetchArValid      = Wire(Bool())
    val fetchArFire       = Wire(Bool())
    val fetchAcceptsResponse = Wire(Bool())
    val fetchResponseFire = Wire(Bool())
    val fetchResponseOk   = Wire(Bool())
    val fetchResponseError = Wire(Bool())
    val instrReady        = Wire(Bool())
    val instrRdata        = Wire(Bits(parameter.xlen))
    val loadArValid       = Wire(Bool())
    val loadArFire        = Wire(Bool())
    val loadAcceptsResponse = Wire(Bool())
    val loadResponseFire  = Wire(Bool())
    val loadResponseOk    = Wire(Bool())
    val loadResponseError = Wire(Bool())
    val storeAwValid      = Wire(Bool())
    val storeWValid       = Wire(Bool())
    val storeAwFire       = Wire(Bool())
    val storeWFire        = Wire(Bool())
    val storeBothDone     = Wire(Bool())
    val storeResponseFire = Wire(Bool())
    val storeResponseOk   = Wire(Bool())
    val storeResponseError = Wire(Bool())
    val opcode            = Wire(Bits(7))
    val rdIndex           = Wire(Bits(5))
    val rs1Index          = Wire(Bits(5))
    val rs2Index          = Wire(Bits(5))
    val funct3            = Wire(Bits(3))
    val funct7            = Wire(Bits(7))
    val shamt             = Wire(UInt(5))
    val rs1Data           = Wire(UInt(parameter.xlen))
    val rs2Data           = Wire(UInt(parameter.xlen))
    val rs2Shamt          = Wire(UInt(5))
    val imm12             = Wire(UInt(parameter.xlen))
    val immS              = Wire(UInt(parameter.xlen))
    val immB              = Wire(UInt(parameter.xlen))
    val immJ              = Wire(UInt(parameter.xlen))
    val upperImm          = Wire(UInt(parameter.xlen))
    val jalrTarget        = Wire(UInt(parameter.xlen))
    val memAddr           = Wire(UInt(parameter.xlen))
    val memAlignedAddr    = Wire(UInt(parameter.xlen))
    val storeData         = Wire(Bits(parameter.xlen))
    val storeBe           = Wire(UInt(4))
    val loadByte          = Wire(Bits(8))
    val loadHalf          = Wire(Bits(16))
    val loadWdata         = Wire(Bits(parameter.xlen))
    val loadMemMask       = Wire(UInt(4))
    val isLui             = Wire(Bool())
    val isAuipc           = Wire(Bool())
    val isJal             = Wire(Bool())
    val isJalr            = Wire(Bool())
    val isBranch          = Wire(Bool())
    val isLoad            = Wire(Bool())
    val isStore           = Wire(Bool())
    val isOpImm           = Wire(Bool())
    val isAluImm          = Wire(Bool())
    val isOpReg           = Wire(Bool())
    val isAluReg          = Wire(Bool())
    val isFence           = Wire(Bool())
    val isEcall           = Wire(Bool())
    val isEbreak          = Wire(Bool())
    val isWfi             = Wire(Bool())
    val isMret            = Wire(Bool())
    val isCsr             = Wire(Bool())
    val isCsrImm          = Wire(Bool())
    val csrAddr           = Wire(Bits(12))
    val csrOperand        = Wire(Bits(parameter.xlen))
    val csrWriteData      = Wire(Bits(parameter.xlen))
    val csrTraceWriteData = Wire(Bits(parameter.xlen))
    val csrWriteEnable    = Wire(Bool())
    val csrUsesRs1        = Wire(Bool())
    val csrIllegal        = Wire(Bool())
    val postCommitMstatus = Wire(Bits(parameter.xlen))
    val postCommitMie     = Wire(Bits(parameter.xlen))
    val irqMip            = Wire(Bits(parameter.xlen))
    val irqEnabledMask    = Wire(Bits(parameter.xlen))
    val irqSoftwareEnabled = Wire(Bool())
    val irqTimerEnabled   = Wire(Bool())
    val irqExternalEnabled = Wire(Bool())
    val irqIndividuallyPending = Wire(Bool())
    val irqTrapPending    = Wire(Bool())
    val irqCause          = Wire(Bits(parameter.xlen))
    val postCommitIrqEnabledMask = Wire(Bits(parameter.xlen))
    val postCommitIrqSoftwareEnabled = Wire(Bool())
    val postCommitIrqTimerEnabled = Wire(Bool())
    val postCommitIrqExternalEnabled = Wire(Bool())
    val postCommitIrqTrapPending = Wire(Bool())
    val postCommitIrqCause = Wire(Bits(parameter.xlen))
    val trapVector        = Wire(UInt(parameter.xlen))
    val standardTrapCause = Wire(Bits(parameter.xlen))
    val standardTrapValue = Wire(UInt(parameter.xlen))
    val isCNop            = Wire(Bool())
    val rdIllegal         = Wire(Bool())
    val rs1Illegal        = Wire(Bool())
    val rs2Illegal        = Wire(Bool())
    val execUsesRd        = Wire(Bool())
    val execUsesRs1       = Wire(Bool())
    val execUsesRs2       = Wire(Bool())
    val execKnown         = Wire(Bool())
    val execTrap          = Wire(Bool())
    val execTrapCause     = Wire(UInt(4))
    val execWdata         = Wire(UInt(parameter.xlen))
    val execWriteRd       = Wire(Bool())
    val branchTaken       = Wire(Bool())
    val loadMisaligned    = Wire(Bool())
    val storeMisaligned   = Wire(Bool())
    val execWaitsForMem   = Wire(Bool())
    val debugHaltReq      = Wire(Bool())
    val debugResumeReq    = Wire(Bool())
    val debugResetReq     = Wire(Bool())
    val debugHaltOnResetReq = Wire(Bool())
    val debugEbreak       = Wire(Bool())

    stateReset := state === CoreState.RESET.U(3)
    stateRun   := state === CoreState.RUN.U(3)
    stateTrap  := state === CoreState.TRAP.U(3)
    stateDebug := false.B
    stateStraddle := (if parameter.enableC then state === CoreState.STRADDLE.U(3) else false.B)
    stateLoad  := state === CoreState.LOAD.U(3)
    stateStore := state === CoreState.STORE.U(3)
    stateSleep := state === CoreState.SLEEP.U(3)
    stateIrq   := state === CoreState.IRQ.U(3)
    debugHaltReq := false.B
    debugResumeReq := false.B
    debugResetReq := false.B
    debugHaltOnResetReq := false.B
    debugEbreak := false.B
    if parameter.enableJtag then
      val dm = debugModule.get
      stateTrap := false.B
      stateDebug := state === CoreState.DEBUG.U(3)
      debugHaltReq := dm.io.haltReq
      debugResumeReq := dm.io.resumeReq
      debugResetReq := dm.io.resetReq | debugResetPending.get
      debugHaltOnResetReq := dm.io.haltOnResetReq
      debugResumeAck.get := false.B
      debugResetAck.get := false.B
      debugAbstractDone.get := false.B
      debugAbstractError.get := AbstractCommandError.NONE.U(3)
      dm.io.hartHalted := stateDebug
      dm.io.hartRunning := !stateDebug & !debugResetReq
      dm.io.hartResumeAck := debugResumeAck.get
      dm.io.hartResetAck := debugResetAck.get
      dm.io.abstractDone := debugAbstractDone.get
      dm.io.abstractError := debugAbstractError.get
      dm.io.abstractRdata := debugAbstractRdata.get
    pcHalfwordHigh := (if parameter.enableC then pc.asBits.bit(1) else false.B)
    pcFetchAddr := (pc.asBits.bits(parameter.xlen - 1, 2) ## 0.B(2)).asUInt

    val fetchArStalledSignal = fetchArStalled.getOrElse(false.B)
    fetchRequest := stateRun | stateStraddle
    if parameter.enableJtag then
      fetchRequest := (stateRun | stateStraddle) & ((!debugHaltReq & !debugResetReq) | fetchArStalledSignal)
    val fetchPmpDeny = pmpCheckDeny(instrAddr, isExec = true, isWrite = false.B, pmpStateOpt, parameter)
    val fetchPmpFault = fetchRequest & !fetchOutstanding & fetchPmpDeny
    val fetchFaultTval = stateStraddle.?(pcPlus2, pc)
    val pmpCsrWrite = Wire(Bool())
    pmpCsrWrite := false.B
    val suppressPrefetchOffer = Wire(Bool())
    suppressPrefetchOffer := false.B
    val suppressHeldChain = Wire(Bool())
    suppressHeldChain := false.B
    val irqEarlyFetchAr = stateIrq & !fetchOutstanding & !fetchPmpDeny & ((!debugHaltReq & !debugResetReq) | fetchArStalledSignal)
    fetchArValid := (fetchRequest & !fetchOutstanding & !fetchPmpDeny) | irqEarlyFetchAr
    fetchArFire := fetchArValid & axiAr.ready
    fetchAcceptsResponse := !stateIrq & (fetchOutstanding | fetchArFire)
    fetchResponseFire := fetchAcceptsResponse & axiR.valid
    fetchResponseError := fetchResponseFire & (axiR.bits.resp =/= 0.U(2))
    fetchResponseOk := fetchResponseFire & !fetchResponseError
    instrReady := fetchResponseOk
    // Isolate decode/GPR/ALU combinational cone when not fetching instructions.
    instrRdata := (stateRun | stateStraddle).?(axiR.bits.data.asBits, 0.B(parameter.xlen))

    val prefetchOffer = Wire(Bool())
    val specOwnsResponse = Wire(Bool())
    val prefetchBusy = Wire(Bool())
    val prefetchAddress = Wire(UInt(32))
    val prefetchAccepts = Wire(Bool())
    val prefetchClaim = Wire(Bool())
    val prefetchDraining = Wire(Bool())
    specOwnsResponse := false.B
    prefetchClaim := false.B
    prefetchOffer := false.B
    prefetchBusy := false.B
    prefetchAddress := 0.U(32)
    prefetchAccepts := false.B
    prefetchDraining := false.B
    val debugBusIdle =
      if parameter.enableJtag then
        !fetchOutstanding &
        !fetchArStalledSignal &
        !stateLoad &
        !stateStore &
        !memOutstanding &
        !storeAwDone &
        !storeWDone &
        !prefetchDraining &
        !debugMemBusy.get
      else true.B
    val debugResetNow = if parameter.enableJtag then debugResetReq & debugBusIdle else false.B
    val nmiRise = Wire(Bool())
    val nmiPending = Wire(Bool())
    nmiRise := false.B
    nmiPending := false.B
    if parameter.enableNmi && parameter.enableAonClock then
      ClockScope.posedge(aonClk) {
        val nmiPrevAon = RegInit(false.B)
        val nmiLatchedAon = RegInit(false.B)
        val nmiTakenSeenAon = RegInit(false.B)
        val riseAon = io.nmi.get.nmi & !nmiPrevAon
        val takenPendingAon = nmiTakenToggle.get =/= nmiTakenSeenAon
        nmiRise := riseAon
        nmiPending := (nmiLatchedAon & !takenPendingAon) | riseAon
        nmiPrevAon := io.nmi.get.nmi
        when(riseAon) { nmiLatchedAon := true.B }
        when(takenPendingAon) {
          nmiTakenSeenAon := nmiTakenToggle.get
          nmiLatchedAon := riseAon
        }
        when(debugResetNow) {
          nmiLatchedAon := false.B
          nmiTakenSeenAon := nmiTakenToggle.get
        }
      }
    else if parameter.enableNmi then
      nmiRise := io.nmi.get.nmi & !nmiPrev.get
      nmiPending := nmiLatched.get | nmiRise
    val nmiTrapPending =
      if parameter.enableNmi then
        if parameter.enableJtag then nmiPending & !debugStepActive.get else nmiPending
      else false.B
    val effectiveNmiVector = Wire(UInt(parameter.xlen))
    effectiveNmiVector := io.nmi.map { n =>
      (n.nmiVector.asBits.bits(parameter.xlen - 1, parameter.pcAlignmentBits) ## 0.B(parameter.pcAlignmentBits)).asUInt
    }.getOrElse(0.U(parameter.xlen))
    val coreWake = irqIndividuallyPending | debugHaltReq | debugResetReq | nmiPending
    val coreSleeping = stateSleep & !coreWake & !prefetchDraining
    if parameter.prefetchWindowBits > 0 then
      connectPrefetchUnit(
        parameter,
        instrAddr,
        stateRun,
        fetchRequest,
        fetchOutstanding,
        memOutstanding,
        pcHalfwordHigh,
        fetchResponseOk,
        memAddrReg,
        stateStore,
        stateSleep,
        irqTrapPending,
        stateIrq,
        stateDebug,
        debugResetReq,
        debugResetNow,
        debugHaltReq,
        fetchArStalledSignal,
        commitNow,
        isFence,
        fetchArFire,
        loadArFire,
        axiAr.ready,
        axiR.valid,
        axiR.bits.data,
        axiR.bits.resp,
        instrRdata,
        prefetchClaim,
        specOwnsResponse,
        fetchAcceptsResponse,
        prefetchOffer,
        prefetchBusy,
        prefetchAddress,
        prefetchAccepts,
        fetchArValid,
        fetchResponseFire,
        fetchResponseError,
        coreSleeping,
        prefetchDraining,
        fetchPmpDeny,
        pmpCsrWrite,
        suppressPrefetchOffer,
        suppressHeldChain,
        pmpStateOpt,
        effectiveResetVector,
        nmiTrapPending
      )

    loadArValid := !prefetchBusy & stateLoad & !memOutstanding
    loadArFire := loadArValid & axiAr.ready
    loadAcceptsResponse := stateLoad & (memOutstanding | loadArFire) & !specOwnsResponse
    loadResponseFire := loadAcceptsResponse & axiR.valid
    loadResponseError := loadResponseFire & (axiR.bits.resp =/= 0.U(2))
    loadResponseOk := loadResponseFire & !loadResponseError
    storeAwValid := stateStore & !storeAwDone
    storeWValid := stateStore & !storeWDone
    storeAwFire := storeAwValid & axiAw.ready
    storeWFire := storeWValid & axiW.ready
    storeBothDone := (storeAwDone | storeAwFire) & (storeWDone | storeWFire)
    val storeComplete = stateStore & storeBothDone
    storeResponseFire := storeComplete & axiB.valid
    storeResponseError := storeResponseFire & (axiB.bits.resp =/= 0.U(2))
    storeResponseOk := storeResponseFire & !storeResponseError

    lowerHalfwordBits := instrRdata.bits(1, 0)
    upperHalfwordBits := instrRdata.bits(17, 16)
    instrLowBits      := pcHalfwordHigh.?(upperHalfwordBits, lowerHalfwordBits)
    instrCompressed   := (if parameter.enableC then instrLowBits =/= 3.B(2) else false.B)
    straddled32       := pcHalfwordHigh & !instrCompressed
    selectedHalfword  := pcHalfwordHigh.?(instrRdata.bits(31, 16), instrRdata.bits(15, 0))

    pcPlus2 := (pc + 2.U(parameter.xlen)).asBits.bits(parameter.xlen - 1, 0).asUInt
    pcPlus4 := (pc + 4.U(parameter.xlen)).asBits.bits(parameter.xlen - 1, 0).asUInt
    sequentialPc := commitCompressed.?(pcPlus2, pcPlus4)
    val memNextPc = Wire(UInt(parameter.xlen))
    memNextPc := memCompressedReg.map(_.?(pcPlus2, pcPlus4)).getOrElse(pcPlus4)
    val memRdReg5 = Wire(Bits(5))
    memRdReg5 := 0.B(1) ## memRdReg
    instrAddr := stateStraddle.?(pcPlus2, pcFetchAddr)
    selectedInstr := instrCompressed.?(0.B(16) ## selectedHalfword, instrRdata)
    straddledInstr := instrRdata.bits(15, 0) ## straddleLowHalfword

    commitNow := (stateStraddle & instrReady) | (stateRun & instrReady & !straddled32)
    if parameter.enableJtag then
      commitNow := ((stateStraddle & instrReady) | (stateRun & instrReady & !straddled32)) & !debugHaltReq & !debugResetReq
    commitInstr := stateStraddle.?(straddledInstr, selectedInstr)
    commitLen := stateStraddle.?(4.U(3), instrCompressed.?(2.U(3), 4.U(3)))
    commitCompressed := commitLen === 2.U(3)

    decodeRvc(
      parameter,
      commitInstr,
      commitCompressed,
      cInsn,
      cQuadrant,
      cFunct3,
      cRdRs1,
      cRs2,
      cRdPrime,
      cRs1Prime,
      cRs2Prime,
      cShamt,
      cImm6,
      cAddi4spnImm,
      cLwImm,
      cLwspImm,
      cSwspImm,
      cAddi16spImm,
      cBranchImm,
      cJumpImm,
      cDecodedInstr,
      cNoWriteHint,
      decodedInstr
    )

    opcode   := decodedInstr.bits(6, 0)
    rdIndex  := decodedInstr.bits(11, 7)
    funct3   := decodedInstr.bits(14, 12)
    rs1Index := decodedInstr.bits(19, 15)
    rs2Index := decodedInstr.bits(24, 20)
    shamt    := decodedInstr.bits(24, 20).asUInt
    funct7   := decodedInstr.bits(31, 25)

    gpr.io.raddr1 := rs1Index.asUInt
    gpr.io.raddr2 := rs2Index.asUInt
    rs1Data := gpr.io.rdata1
    rs2Data := gpr.io.rdata2

    csrAddr := decodedInstr.bits(31, 20)
    isCsr := (opcode === 0x73.B(7)) & (funct3 =/= 0.B(3))
    isCsrImm := isCsr & funct3.bit(2)
    csrOperand := isCsr.?(isCsrImm.?(0.B(27) ## rs1Index, rs1Data.asBits), 0.B(parameter.xlen))
    // CSR write attempt per Priv Spec v1.12 §9.4: CSRRW/CSRRWI always write;
    // CSRRS/CSRRC/CSRRSI/CSRRCI do NOT write iff rs1/uimm field (insn[19:15])
    // is 0. Using rs1Index (architectural), not runtime data, keeps the
    // illegal-instruction trap on read-only CSRs spec-conformant.
    csrWriteEnable := isCsr & (
      (funct3 === 1.B(3)) |
      (funct3 === 5.B(3)) |
      ((funct3 =/= 0.B(3)) & (funct3 =/= 4.B(3)) & (rs1Index =/= 0.B(5)))
    )
    csrUsesRs1 := isCsr & !isCsrImm & (
      (funct3 === 1.B(3)) |
      (((funct3 === 2.B(3)) | (funct3 === 3.B(3))) & (rs1Index =/= 0.B(5)))
    )

    irqMip := (
      io.msip.lines.asBits.bit(0).?(8.U(parameter.xlen), 0.U(parameter.xlen)) +
      io.mtip.lines.asBits.bit(0).?(0x80.U(parameter.xlen), 0.U(parameter.xlen)) +
      io.meip.lines.asBits.bit(0).?(0x800.U(parameter.xlen), 0.U(parameter.xlen))
    ).asBits.bits(parameter.xlen - 1, 0)
    irqEnabledMask := (csrMie & irqMip).bits(parameter.xlen - 1, 0)
    irqSoftwareEnabled := irqEnabledMask.bit(CsrBits.IRQ_SOFTWARE)
    irqTimerEnabled := irqEnabledMask.bit(CsrBits.IRQ_TIMER)
    irqExternalEnabled := irqEnabledMask.bit(CsrBits.IRQ_EXTERNAL)
    irqIndividuallyPending := irqEnabledMask =/= 0.B(parameter.xlen)
    irqTrapPending := irqIndividuallyPending & csrMstatus.bit(CsrBits.MSTATUS_MIE)
    if parameter.enableJtag then
      irqTrapPending := irqIndividuallyPending & csrMstatus.bit(CsrBits.MSTATUS_MIE) & !debugStepActive.get
    irqCause := BigInt("80000007", 16).B(parameter.xlen)
    when(irqSoftwareEnabled) {
      irqCause := BigInt("80000003", 16).B(parameter.xlen)
    }
    when(irqExternalEnabled) {
      irqCause := BigInt("8000000b", 16).B(parameter.xlen)
    }
    trapVector := (csrMtvec.asBits.bits(parameter.xlen - 1, 2) ## 0.B(2)).asUInt
    val trapTargetVector = Wire(UInt(parameter.xlen))
    trapTargetVector := nmiIrqActive.map(_.?(effectiveNmiVector, trapVector)).getOrElse(trapVector)

    val csrAddrActive = Wire(Bits(12))
    csrAddrActive := isCsr.?(csrAddr, 0.B(12))
    val mimpidOpt = io.boot.map(_.mimpid)
    val (csrReadData, csrValid, csrReadOnly) =
      csrReadSignals(csrAddrActive, csrMstatus, csrMie, csrMtvec.asBits, csrMscratch, csrMepc.asBits, csrMcause, csrMtval.asBits, irqMip, parameter, pmpStateOpt, mimpidOpt)

    csrWriteData := csrReadData
    when((funct3 === 1.B(3)) | (funct3 === 5.B(3))) {
      csrWriteData := csrOperand
    }
    when((funct3 === 2.B(3)) | (funct3 === 6.B(3))) {
      csrWriteData := (csrReadData | csrOperand).bits(parameter.xlen - 1, 0)
    }
    when((funct3 === 3.B(3)) | (funct3 === 7.B(3))) {
      csrWriteData := (csrReadData & (csrOperand ^ BigInt("ffffffff", 16).B(parameter.xlen))).bits(parameter.xlen - 1, 0)
    }
    // RVFI csr_<name>_wdata reports the user-intended next value before
    // any WARL legalization, matching the RVFI convention
    // used by rvfi_csrw_check. Hardware-level WARL legalization is applied
    // separately on postCommit* and the CSR register input below.
    csrTraceWriteData := csrWriteData

    postCommitMstatus := csrMstatus
    when(csrWriteEnable & (csrAddr === CsrAddr.MSTATUS.B(12)) & !execTrap) {
      postCommitMstatus := writableMstatus(csrWriteData)
    }
    when(isMret & !execTrap) {
      postCommitMstatus := mretMstatus(csrMstatus)
    }
    postCommitMie := csrMie
    when(csrWriteEnable & (csrAddr === CsrAddr.MIE.B(12)) & !execTrap) {
      postCommitMie := (csrWriteData & 0x888.B(parameter.xlen)).bits(parameter.xlen - 1, 0)
    }
    postCommitIrqEnabledMask := (postCommitMie & irqMip).bits(parameter.xlen - 1, 0)
    postCommitIrqSoftwareEnabled := postCommitIrqEnabledMask.bit(CsrBits.IRQ_SOFTWARE)
    postCommitIrqTimerEnabled := postCommitIrqEnabledMask.bit(CsrBits.IRQ_TIMER)
    postCommitIrqExternalEnabled := postCommitIrqEnabledMask.bit(CsrBits.IRQ_EXTERNAL)
    postCommitIrqTrapPending := (postCommitIrqEnabledMask =/= 0.B(parameter.xlen)) & postCommitMstatus.bit(CsrBits.MSTATUS_MIE)
    if parameter.enableJtag then
      postCommitIrqTrapPending :=
        (postCommitIrqEnabledMask =/= 0.B(parameter.xlen)) &
        postCommitMstatus.bit(CsrBits.MSTATUS_MIE) &
        !debugStepActive.get
    postCommitIrqCause := BigInt("80000007", 16).B(parameter.xlen)
    when(postCommitIrqSoftwareEnabled) {
      postCommitIrqCause := BigInt("80000003", 16).B(parameter.xlen)
    }
    when(postCommitIrqExternalEnabled) {
      postCommitIrqCause := BigInt("8000000b", 16).B(parameter.xlen)
    }
    csrIllegal := isCsr & (!csrValid | (funct3 === 4.B(3)) | (csrWriteEnable & csrReadOnly))

    connectImmediateDecode(decodedInstr, imm12, immS, immB, immJ, upperImm)
    val isAluAddSub = (isAluImm & (funct3 === 0.B(3))) | (isAluReg & (funct3 === 0.B(3)))
    val isAluCmp    = (isAluImm | isAluReg) & ((funct3 === 2.B(3)) | (funct3 === 3.B(3)))
    val isShiftAdd  = if parameter.enableZba then
      isOpReg & (funct7 === 0x10.B(7)) & !funct3.bit(0) & (funct3 =/= 0.B(3))
    else false.B

    // Shared 32-bit add/sub/address unit plus operand-isolated 32-bit magnitude comparator.
    val aluRightUsesRs2  = (opcode === 0x33.B(7)) | (opcode === 0x63.B(7))
    val aluRightUsesImmS = opcode === 0x23.B(7)
    val aluSub = (opcode === 0x33.B(7)) & (funct3 === 0.B(3)) & funct7.bit(5)

    val aluOpA = Wire(UInt(parameter.xlen))
    aluOpA := rs1Data
    if parameter.enableZba then
      when(isShiftAdd) {
        for amount <- 1 to 3 do
          when(funct3 === (2 * amount).B(3)) {
            aluOpA := (rs1Data.asBits.bits(31 - amount, 0) ## 0.B(amount)).asUInt
          }
      }
    val aluOpB = aluRightUsesRs2.?(rs2Data, aluRightUsesImmS.?(immS, imm12))
    val aluSum = aluSub.?(
      (aluOpA - aluOpB).asBits.bits(parameter.xlen - 1, 0).asUInt,
      (aluOpA + aluOpB).asBits.bits(parameter.xlen - 1, 0).asUInt
    )
    val isCmpOp = isAluCmp | (isBranch & funct3.bit(2))
    val cmpSigned = (opcode === 0x63.B(7)).?(!funct3.bit(1), !funct3.bit(0))
    val cmpLeft  = isCmpOp.?(rs1Data.asBits, 0.B(parameter.xlen))
    val cmpRight = isCmpOp.?(aluRightUsesRs2.?(rs2Data.asBits, imm12.asBits), 0.B(parameter.xlen))
    val cmpA = ((cmpLeft.bit(31) ^ cmpSigned).asBits ## cmpLeft.bits(30, 0)).asUInt
    val cmpB = ((cmpRight.bit(31) ^ cmpSigned).asBits ## cmpRight.bits(30, 0)).asUInt
    val aluLessThan = cmpA < cmpB
    val memAddrLow2 = (rs1Data.asBits.bits(1, 0).asUInt + aluOpB.asBits.bits(1, 0).asUInt).asBits.bits(1, 0)

    // Shared 32-bit PC-relative target adder (AUIPC, BRANCH, JAL) with operand isolation.
    val usesPcAdder = isAuipc | isBranch | isJal
    val pcAdderBase = usesPcAdder.?(pc, 0.U(parameter.xlen))
    val pcAdderOffset = isAuipc.?(upperImm, isJal.?(immJ, isBranch.?(immB, 0.U(parameter.xlen))))
    val pcTarget = (pcAdderBase + pcAdderOffset).asBits.bits(parameter.xlen - 1, 0).asUInt

    jalrTarget := (aluSum.asBits.bits(parameter.xlen - 1, 1) ## 0.B(1)).asUInt
    memAddr := aluSum
    memAlignedAddr := (memAddr.asBits.bits(parameter.xlen - 1, 2) ## 0.B(2)).asUInt
    val loadAxiRData = stateLoad.?(axiR.bits.data, 0.U(parameter.xlen))
    connectMemFormat(
      parameter,
      isStore,
      funct3,
      memAddr,
      rs2Data,
      loadAxiRData,
      memAddrReg,
      memFunct3Reg,
      storeData,
      storeBe,
      loadByte,
      loadHalf,
      loadWdata,
      loadMemMask
    )
    rs2Shamt := rs2Data.asBits.bits(4, 0).asUInt

    val isShift     = Wire(Bool())
    val shiftResult = Wire(UInt(parameter.xlen))
    val isAluLogic  = Wire(Bool())
    val logicResult = Wire(UInt(parameter.xlen))
    connectShiftLogic(
      parameter,
      isAluImm,
      isAluReg,
      funct3,
      funct7,
      shamt,
      rs2Shamt,
      rs1Data,
      rs2Data,
      imm12,
      isShift,
      shiftResult,
      isAluLogic,
      logicResult
    )

    isLui    := opcode === 0x37.B(7)
    isAuipc  := opcode === 0x17.B(7)
    isJal    := opcode === 0x6f.B(7)
    isJalr   := (opcode === 0x67.B(7)) & (funct3 === 0.B(3))
    isBranch := (opcode === 0x63.B(7)) & (
      (funct3 === 0.B(3)) |
      (funct3 === 1.B(3)) |
      (funct3 === 4.B(3)) |
      (funct3 === 5.B(3)) |
      (funct3 === 6.B(3)) |
      (funct3 === 7.B(3))
    )
    isLoad := (opcode === 0x03.B(7)) & (
      (funct3 === 0.B(3)) |
      (funct3 === 1.B(3)) |
      (funct3 === 2.B(3)) |
      (funct3 === 4.B(3)) |
      (funct3 === 5.B(3))
    )
    isStore := (opcode === 0x23.B(7)) & (
      (funct3 === 0.B(3)) |
      (funct3 === 1.B(3)) |
      (funct3 === 2.B(3))
    )
    isOpImm  := opcode === 0x13.B(7)
    isAluImm := isOpImm & (
      (funct3 === 0.B(3)) |
      (funct3 === 2.B(3)) |
      (funct3 === 3.B(3)) |
      (funct3 === 4.B(3)) |
      (funct3 === 6.B(3)) |
      (funct3 === 7.B(3)) |
      ((funct3 === 1.B(3)) & (funct7 === 0.B(7))) |
      ((funct3 === 5.B(3)) & ((funct7 === 0.B(7)) | (funct7 === 0x20.B(7))))
    )
    isOpReg  := opcode === 0x33.B(7)
    isAluReg := isOpReg & (
      ((funct7 === 0.B(7)) & (
        (funct3 === 0.B(3)) |
        (funct3 === 1.B(3)) |
        (funct3 === 2.B(3)) |
        (funct3 === 3.B(3)) |
        (funct3 === 4.B(3)) |
        (funct3 === 5.B(3)) |
        (funct3 === 6.B(3)) |
        (funct3 === 7.B(3))
      )) |
      ((funct7 === 0x20.B(7)) & ((funct3 === 0.B(3)) | (funct3 === 5.B(3))))
    )
    val fenceFunction = if parameter.enableZifencei then
      funct3.asBits.bits(2, 1) === 0.B(2)
    else funct3 === 0.B(3)
    val isMultiply = if parameter.enableZmmul then
      (opcode === 0x33.B(7)) & (funct7 === 1.B(7)) & !funct3.bit(2)
    else false.B
    isFence := (opcode === 0x0f.B(7)) & fenceFunction
    isEcall  := decodedInstr === 0x00000073.B(parameter.xlen)
    isEbreak := decodedInstr === 0x00100073.B(parameter.xlen)
    isWfi    := decodedInstr === 0x10500073.B(parameter.xlen)
    isMret   := decodedInstr === 0x30200073.B(parameter.xlen)
    isCNop   := commitCompressed & (commitInstr === 1.B(parameter.xlen))
    if parameter.enableJtag then
      debugEbreak := isEbreak & debugDcsr.get.asBits.bit(15)

    rdIllegal  := rdIndex.bit(4)
    rs1Illegal := rs1Index.bit(4)
    rs2Illegal := rs2Index.bit(4)
    execUsesRd  := isLui | isAuipc | isJal | isJalr | isLoad | isAluImm | isAluReg | isShiftAdd | isMultiply | isCsr
    execUsesRs1 := isJalr | isBranch | isLoad | isStore | isAluImm | isAluReg | isShiftAdd | isMultiply | csrUsesRs1
    execUsesRs2 := isBranch | isStore | isAluReg | isShiftAdd | isMultiply
    execKnown   := isLui | isAuipc | isJal | isJalr | isBranch | isLoad | isStore | isAluImm | isAluReg | isShiftAdd | isMultiply | isFence | isEcall | isEbreak | isWfi | isMret | isCsr | isCNop

    val regAccessIllegal = (execUsesRd & rdIllegal) | (execUsesRs1 & rs1Illegal) | (execUsesRs2 & rs2Illegal)
    // Priv Spec v1.12 synchronous exception priority: illegal instruction > load/store misaligned.
    loadMisaligned := isLoad & !regAccessIllegal & (
      (((funct3 === 1.B(3)) | (funct3 === 5.B(3))) & memAddrLow2.bit(0)) |
      ((funct3 === 2.B(3)) & (memAddrLow2 =/= 0.B(2)))
    )
    storeMisaligned := isStore & !regAccessIllegal & (
      ((funct3 === 1.B(3)) & memAddrLow2.bit(0)) |
      ((funct3 === 2.B(3)) & (memAddrLow2 =/= 0.B(2)))
    )
    val dataPmpDeny = pmpCheckDeny(memAddr, isExec = false, isWrite = isStore, pmpStateOpt, parameter)
    val loadPmpFault = isLoad & !regAccessIllegal & !loadMisaligned & dataPmpDeny
    val storePmpFault = isStore & !regAccessIllegal & !storeMisaligned & dataPmpDeny
    // Target bit-1 misalignment depends only on low-bit offsets/sums, keeping the 33-bit adder off execWriteRd/ICGs.
    val rdTargetMisaligned = if parameter.enableC then false.B else
      ((isJal & immJ.asBits.bit(1)) | (isJalr & memAddrLow2.bit(1))) & !regAccessIllegal
    val targetMisaligned = if parameter.enableC then false.B else
      rdTargetMisaligned | (isBranch & branchTaken & immB.asBits.bit(1) & !regAccessIllegal)
    val instructionTrap = !execKnown | csrIllegal | regAccessIllegal | targetMisaligned
    execTrap := instructionTrap | loadMisaligned | storeMisaligned | loadPmpFault | storePmpFault | isEcall | isEbreak
    if parameter.enableJtag then
      execTrap :=
        instructionTrap |
        loadMisaligned |
        storeMisaligned |
        loadPmpFault |
        storePmpFault |
        isEcall |
        (isEbreak & !debugDcsr.get.asBits.bit(15))
    connectTrapCauseAndValue(
      parameter,
      execKnown,
      csrIllegal,
      regAccessIllegal,
      targetMisaligned,
      loadMisaligned,
      storeMisaligned,
      loadPmpFault,
      storePmpFault,
      isEcall,
      isEbreak,
      isJal,
      isBranch,
      isJalr,
      immJ,
      immB,
      memAddrLow2,
      commitInstr,
      pcTarget,
      jalrTarget,
      memAddr,
      execTrapCause,
      standardTrapCause,
      standardTrapValue
    )

    execWdata := 0.U(parameter.xlen)
    when(isLui) {
      execWdata := upperImm
    }
    when(isAuipc) {
      execWdata := pcTarget
    }
    when(isJal | isJalr) {
      execWdata := sequentialPc
    }
    when(isAluAddSub | isShiftAdd) {
      execWdata := aluSum
    }
    when(isAluCmp) {
      execWdata := aluLessThan.?(1.U(parameter.xlen), 0.U(parameter.xlen))
    }
    when(isShift) {
      execWdata := shiftResult
    }
    when(isAluLogic) {
      execWdata := logicResult
    }
    val mulActive: Referable[Bool] =
      if parameter.enableZmmul then
        connectMultiply(
          parameter,
          fetchResponseOk,
          coreSleeping,
          stateStraddle,
          stateRun,
          straddled32,
          isMultiply,
          regAccessIllegal,
          debugHaltReq,
          debugResetReq,
          funct3,
          rs1Data,
          rs2Data,
          fetchRequest,
          instrRdata,
          instrReady,
          execWdata
        )
      else false.B
    when(isCsr) {
      execWdata := csrReadData.asUInt
    }
    execWriteRd := execUsesRd & !(!execKnown | csrIllegal | regAccessIllegal | rdTargetMisaligned | loadMisaligned | loadPmpFault) &
      (rdIndex =/= 0.B(5)) & !cNoWriteHint
    execWaitsForMem := (isLoad | isStore) & !execTrap

    // Commit-cycle outcomes: a committing instruction either enters the
    // memory phase (load/store) or retires immediately (everything else).
    val commitEntersMem = commitNow & execWaitsForMem
    val commitNonMem =
      if parameter.enableJtag then commitNow & !execWaitsForMem & !debugEbreak
      else commitNow & !execWaitsForMem
    pmpCsrWrite := commitNonMem & !execTrap & csrWriteEnable & isPmpCsrAddr(csrAddr, parameter)
    suppressPrefetchOffer := (commitNonMem & (execTrap | postCommitIrqTrapPending | nmiTrapPending | isWfi | isFence)) | pmpCsrWrite
    suppressHeldChain := (isCsr & isPmpCsrAddr(csrAddr, parameter)) | isFence | isWfi | execTrap | postCommitIrqTrapPending | nmiTrapPending

    val isBranchEq = isBranch & !funct3.bit(2)
    val branchEq = (isBranchEq.?(rs1Data, 0.U(parameter.xlen))) === (isBranchEq.?(rs2Data, 0.U(parameter.xlen)))
    val branchBase = funct3.bit(2).?(aluLessThan, branchEq)
    branchTaken := isBranch & funct3.bit(0).?(!branchBase, branchBase)

    execNextPc := sequentialPc
    when((isBranch & branchTaken) | isJal) {
      execNextPc := pcTarget
    }
    when(isJalr) {
      execNextPc := jalrTarget
    }
    when(isMret) {
      execNextPc := csrMepc
    }
    val alignedExecNextPc = (execNextPc.asBits.bits(parameter.xlen - 1, parameter.pcAlignmentBits) ## 0.B(parameter.pcAlignmentBits)).asUInt

    // Quiesce idle AXI payloads to zero when valid is deasserted.
    connectAxiOutputs(
      parameter,
      io,
      memAddrReg,
      memStoreDataReg,
      memStoreBeReg,
      instrAddr,
      stateLoad,
      prefetchOffer,
      prefetchAddress,
      storeAwValid,
      storeWValid,
      storeComplete,
      loadArValid,
      fetchArValid,
      prefetchAccepts,
      loadAcceptsResponse,
      fetchAcceptsResponse
    )

    io.status.trap       := stateTrap | trapEventReg
    io.status.busy       := stateRun | stateStraddle | stateLoad | stateStore | stateIrq | (stateSleep & prefetchBusy)
    io.status.sleep      := stateSleep & !prefetchBusy
    io.status.irqPending := irqIndividuallyPending
    io.status.halted.foreach(_ := stateDebug)
    io.status.lockup.foreach(_ := lockupReg.get)
    io.status.debugWake.foreach(_ := debugModule.map(_.io.debugWake).getOrElse(false.B) | nmiPending | prefetchDraining)

    val takeSleepNmi = stateSleep & nmiTrapPending & !debugHaltReq & !debugResetReq
    val takeMemNmi = (loadResponseOk | storeResponseOk) & nmiTrapPending & !debugHaltReq & !debugResetReq
    val takeCommitNmi = commitNonMem & !execTrap & nmiTrapPending & !debugResetReq
    val takeAnyNmi = takeSleepNmi | takeMemNmi | takeCommitNmi

    when(stateReset) {
      if parameter.enableBootStraps then
        pc := effectiveResetVector
      if parameter.enableJtag then
        if parameter.enableBootStraps then
          debugDpc.get := effectiveResetVector
        if parameter.enableWarmReset then
          when(debugModule.get.io.active & !debugResetActive.get & !debugResetReq) {
            debugResetAck.get := true.B
          }
        when(debugHaltOnResetReq | debugHaltReq) {
          state := CoreState.DEBUG.U(3)
          debugDpc.get := effectiveResetVector
          debugDcsr.get := (
            debugDcsr.get.asBits.bits(31, 9) ##
            debugHaltOnResetReq.?(DebugCause.RESET_HALT.B(3), DebugCause.HALT_REQUEST.B(3)) ##
            debugDcsr.get.asBits.bits(5, 0)
          ).asUInt
        }.otherwise {
          state := CoreState.RUN.U(3)
        }
      else
        state := CoreState.RUN.U(3)
      fetchOutstanding := false.B
      memOutstanding := false.B
      storeAwDone := false.B
      storeWDone := false.B
      inTrapHandlerEntry.foreach(_ := false.B)
      lockupReg.foreach(_ := false.B)
      nmiIrqActive.foreach(_ := false.B)
    }.otherwise {
      if parameter.enableNmi && !parameter.enableAonClock then
        nmiPrev.get := io.nmi.get.nmi
        when(nmiRise) { nmiLatched.get := true.B }
        when(takeAnyNmi) { nmiLatched.get := false.B }
      if parameter.enableNmi && parameter.enableAonClock then
        when(takeAnyNmi) { nmiTakenToggle.get := !nmiTakenToggle.get }
      when(!coreSleeping) {
      trapEventReg := false.B
      if parameter.hasExtendedStatus then
        val syncTrapNow =
          fetchResponseError | fetchPmpFault | loadResponseError | storeResponseError | (commitNonMem & execTrap)
        val retireOkNow = (commitNonMem & !execTrap) | loadResponseOk | storeResponseOk
        when(syncTrapNow) {
          when(inTrapHandlerEntry.get) { lockupReg.get := true.B }
          inTrapHandlerEntry.get := true.B
        }
        when(retireOkNow) {
          inTrapHandlerEntry.get := false.B
          lockupReg.get := false.B
        }

      when(fetchArFire | prefetchClaim) {
        fetchOutstanding := true.B
      }
      when(fetchResponseFire) {
        fetchOutstanding := false.B
      }
      when(loadArFire) {
        memOutstanding := true.B
      }
      when(loadResponseFire) {
        memOutstanding := false.B
      }
      when(storeAwFire) {
        storeAwDone := true.B
      }
      when(storeWFire) {
        storeWDone := true.B
      }

      when(stateIrq) {
        state := CoreState.RUN.U(3)
        pc := trapTargetVector
        trapEventReg := true.B
        nmiIrqActive.foreach(_ := false.B)
      }

      when(stateSleep & !debugHaltReq) {
        when(debugResetReq) {
          state := CoreState.RUN.U(3)
        }.otherwise {
          when(nmiTrapPending) {
            state := CoreState.RUN.U(3)
            pc := effectiveNmiVector
            trapEventReg := true.B
            irqCauseReg := BigInt("80000000", 16).B(parameter.xlen)
          }.otherwise {
            when(irqIndividuallyPending) {
              state := CoreState.RUN.U(3)
              when(irqTrapPending) {
                // Fast WFI interrupt wake: jump directly to trapVector with zero IRQ bubble cycle.
                pc := trapVector
                trapEventReg := true.B
                irqCauseReg := irqCause
              }
            }
          }
        }
      }

      when(fetchResponseError | fetchPmpFault) {
        // Recoverable instruction access fault per doc/memory_fault_contract.md.
        pc := trapVector
        state := CoreState.IRQ.U(3)
        trapEventReg := true.B
      }

      when(loadResponseError) {
        // Recoverable load access fault per doc/memory_fault_contract.md.
        pc := trapVector
        state := CoreState.IRQ.U(3)
        trapEventReg := true.B
      }

      when(storeResponseError) {
        // Recoverable store access fault per doc/memory_fault_contract.md.
        storeAwDone := false.B
        storeWDone := false.B
        pc := trapVector
        state := CoreState.IRQ.U(3)
        trapEventReg := true.B
      }

      when(loadResponseOk) {
        instrReg := memInstrReg
        fetched  := true.B
        pc       := memNextPc
        state    := CoreState.RUN.U(3)

        gpr.io.we := memRdReg =/= 0.B(4)
        gpr.io.waddr := memRdReg5.asUInt
        gpr.io.wdata := loadWdata.asUInt

        when(irqTrapPending & !debugHaltReq & !debugResetReq) {
          pc := trapVector
          state := CoreState.IRQ.U(3)
          irqCauseReg := irqCause
        }
        when(nmiTrapPending & !debugHaltReq & !debugResetReq) {
          pc := effectiveNmiVector
          state := CoreState.IRQ.U(3)
          irqCauseReg := BigInt("80000000", 16).B(parameter.xlen)
          nmiIrqActive.foreach(_ := true.B)
        }
      }

      when(storeResponseOk) {
        storeAwDone := false.B
        storeWDone := false.B
        instrReg := memInstrReg
        fetched  := true.B
        pc       := memNextPc
        state    := CoreState.RUN.U(3)

        when(irqTrapPending & !debugHaltReq & !debugResetReq) {
          pc := trapVector
          state := CoreState.IRQ.U(3)
          irqCauseReg := irqCause
        }
        when(nmiTrapPending & !debugHaltReq & !debugResetReq) {
          pc := effectiveNmiVector
          state := CoreState.IRQ.U(3)
          irqCauseReg := BigInt("80000000", 16).B(parameter.xlen)
          nmiIrqActive.foreach(_ := true.B)
        }
      }

      when(stateStraddle) {
        when(instrReady & !debugHaltReq & !debugResetReq) {
          instrReg := straddledInstr
          fetched  := true.B
          when(!execWaitsForMem) {
            pc       := alignedExecNextPc
            state    := CoreState.RUN.U(3)
          }
        }
      }.otherwise {
        when(stateRun & instrReady & !debugHaltReq & !debugResetReq) {
          when(straddled32) {
            straddleLowHalfword := instrRdata.bits(31, 16)
            state := CoreState.STRADDLE.U(3)
          }.otherwise {
            instrReg := instrRdata
            fetched  := true.B
            when(!execWaitsForMem) {
              pc       := alignedExecNextPc
            }
          }
        }
      }

      when(commitEntersMem) {
        memInstrReg     := commitInstr
        memLenReg       := commitLen
        memCompressedReg.foreach(_ := commitCompressed)
        memAddrReg      := memAddr
        memOutstanding  := false.B
        storeAwDone     := false.B
        storeWDone      := false.B
        when(isLoad) {
          memRdReg     := rdIndex.bits(3, 0)
          memFunct3Reg := funct3.asUInt
          state := CoreState.LOAD.U(3)
        }
        when(isStore) {
          memStoreDataReg := storeData
          memStoreBeReg   := storeBe
          state := CoreState.STORE.U(3)
        }
      }

      when(commitNonMem) {
        trapEventReg := execTrap

        gpr.io.we := execWriteRd
        gpr.io.waddr := rdIndex.asUInt
        gpr.io.wdata := execWdata

        when(isMret & !execTrap) {
          pc := csrMepc
        }

        when(execTrap) {
          pc := trapVector
          state := CoreState.RUN.U(3)
        }.otherwise {
          when(isWfi) {
            state := CoreState.SLEEP.U(3)
          }
          when(postCommitIrqTrapPending) {
            val postCommitTrapVector = (csrWriteEnable & (csrAddr === CsrAddr.MTVEC.B(12))).?(
              (csrWriteData.bits(parameter.xlen - 1, 2) ## 0.B(2)).asUInt,
              trapVector
            )
            pc := postCommitTrapVector
            state := CoreState.IRQ.U(3)
            irqCauseReg := postCommitIrqCause
          }
          when(nmiTrapPending & !debugResetReq) {
            pc := effectiveNmiVector
            state := CoreState.IRQ.U(3)
            irqCauseReg := BigInt("80000000", 16).B(parameter.xlen)
            nmiIrqActive.foreach(_ := true.B)
          }
        }
      }

      connectCsrUpdates(
        parameter,
        stateSleep,
        debugHaltReq,
        debugResetReq,
        nmiTrapPending,
        fetchResponseError,
        fetchPmpFault,
        fetchFaultTval,
        loadResponseError,
        storeResponseError,
        loadResponseOk,
        storeResponseOk,
        commitNonMem,
        execTrap,
        csrWriteEnable,
        isMret,
        irqTrapPending,
        postCommitIrqTrapPending,
        csrAddr,
        csrWriteData,
        postCommitMstatus,
        irqCause,
        postCommitIrqCause,
        standardTrapCause,
        standardTrapValue,
        pc,
        memNextPc,
        alignedExecNextPc,
        memAddrReg,
        csrMstatus,
        csrMie,
        csrMtvec,
        csrMscratch,
        csrMepc,
        csrMcause,
        csrMtval,
        pmpStateOpt
      )
      }
    }

    if parameter.enableJtag then
      fetchArStalled.get := fetchArValid & !axiAr.ready
      connectDebugHart(
        parameter,
        io,
        debugModule.get.io,
        pc,
        instrReg,
        fetched,
        fetchOutstanding,
        memOutstanding,
        storeAwDone,
        storeWDone,
        state,
        straddleLowHalfword,
        memInstrReg,
        memLenReg,
        memCompressedReg,
        memNextPc,
        memAddrReg,
        memRdReg,
        memFunct3Reg,
        memStoreDataReg,
        memStoreBeReg,
        irqCauseReg,
        csrMstatus,
        csrMie,
        csrMtvec,
        csrMscratch,
        csrMepc,
        csrMcause,
        csrMtval,
        trapEventReg,
        gpr.io,
        debugDcsr.get,
        debugDpc.get,
        debugStepActive.get,
        debugResumeAck.get,
        debugResetAck.get,
        debugResetActive.get,
        debugResetPending.get,
        debugResetReq,
        debugResetNow,
        debugAbstractDone.get,
        debugAbstractError.get,
        debugAbstractRdata.get,
        debugMemBusy.get,
        debugMemWrite.get,
        debugMemAddr.get,
        debugMemSize.get,
        debugMemData.get,
        debugMemOutstanding.get,
        debugMemAwDone.get,
        debugMemWDone.get,
        stateRun,
        stateStraddle,
        stateLoad,
        stateStore,
        stateSleep,
        stateIrq,
        stateDebug,
        prefetchBusy | specOwnsResponse,
        fetchArStalledSignal,
        fetchResponseFire,
        fetchResponseError,
        fetchPmpFault,
        loadResponseOk,
        loadResponseError,
        storeResponseOk,
        storeResponseError,
        commitNow,
        commitNonMem,
        debugEbreak,
        execTrap,
        alignedExecNextPc,
        trapVector,
        trapTargetVector,
        effectiveResetVector,
        irqMip,
        pmpStateOpt,
        mimpidOpt,
        inTrapHandlerEntry,
        lockupReg,
        nmiLatched,
        nmiIrqActive
      )

    // Architectural trace shadow. Mirrors the core retire/trap timing as a
    // pure observer; lowered into the layer("DV") bind collateral so the
    // production main module is trace-free. Probes are read by the formal
    // wrapper and cocotb harness via the generated XMR macros.
    layer("DV"):
      given ClockScope = ClockScope.posedge(io.clock.clock)
      val traceValidReg      = RegInit(false.B)
      val tracePcReg         = RegInit(0.U(parameter.xlen))
      val traceNextPcReg     = RegInit(0.U(parameter.xlen))
      val traceInstrReg      = RegInit(0.U(parameter.xlen))
      val traceLenReg        = RegInit(0.U(3))
      val traceRdWeReg       = RegInit(false.B)
      val traceRdReg         = RegInit(0.U(parameter.registerIndexBits))
      val traceRdWdataReg    = RegInit(0.U(parameter.xlen))
      val traceRs1AddrReg    = RegInit(0.U(5))
      val traceRs1RdataReg   = RegInit(0.U(parameter.xlen))
      val traceRs2AddrReg    = RegInit(0.U(5))
      val traceRs2RdataReg   = RegInit(0.U(parameter.xlen))
      val traceMemAddrReg    = RegInit(0.U(parameter.xlen))
      val traceMemRmaskReg   = RegInit(0.U(4))
      val traceMemWmaskReg   = RegInit(0.U(4))
      val traceMemRdataReg   = RegInit(0.U(parameter.xlen))
      val traceMemWdataReg   = RegInit(0.U(parameter.xlen))
      val traceMemFaultReg      = RegInit(false.B)
      val traceMemFaultRmaskReg = RegInit(0.U(4))
      val traceMemFaultWmaskReg = RegInit(0.U(4))
      val traceCsrAddrReg    = RegInit(0.U(12))
      val traceCsrRmaskReg   = RegInit(0.U(parameter.xlen))
      val traceCsrWmaskReg   = RegInit(0.U(parameter.xlen))
      val traceCsrRdataReg   = RegInit(0.U(parameter.xlen))
      val traceCsrWdataReg   = RegInit(0.U(parameter.xlen))
      val traceTrapReg       = RegInit(false.B)
      val traceTrapCauseReg  = RegInit(0.U(4))
      val tracePreTrapMstatusReg = RegInit(CsrBits.MSTATUS_RESET.U(parameter.xlen))
      val tracePostCommitMstatusReg = RegInit(CsrBits.MSTATUS_RESET.U(parameter.xlen))
      val traceIrqPreTrapMstatusReg = RegInit(CsrBits.MSTATUS_RESET.U(parameter.xlen))
      val traceIrqPendingMaskReg = RegInit(0.U(parameter.xlen))
      val memTraceRs1AddrReg  = RegInit(0.U(5))
      val memTraceRs1RdataReg = RegInit(0.U(parameter.xlen))
      val memTraceRs2AddrReg  = RegInit(0.U(5))
      val memTraceRs2RdataReg = RegInit(0.U(parameter.xlen))

      tracePreTrapMstatusReg := csrMstatus.asUInt
      tracePostCommitMstatusReg := csrMstatus.asUInt

      // Preserve the exact trapMstatus input across the IRQ redirect cycle.
      when(
        (stateSleep & irqTrapPending & !debugHaltReq) |
          (loadResponseOk & irqTrapPending) |
          (storeResponseOk & irqTrapPending)
      ) {
        traceIrqPreTrapMstatusReg := csrMstatus.asUInt
        traceIrqPendingMaskReg := irqEnabledMask.asUInt
      }
      when(commitNonMem & !execTrap & postCommitIrqTrapPending) {
        traceIrqPreTrapMstatusReg := postCommitMstatus.asUInt
        traceIrqPendingMaskReg := postCommitIrqEnabledMask.asUInt
      }

      when(!stateReset) {
        traceValidReg := false.B
        traceRdWeReg := false.B
        traceRdReg := 0.U(parameter.registerIndexBits)
        traceRdWdataReg := 0.U(parameter.xlen)
        traceRs1AddrReg := 0.U(5)
        traceRs1RdataReg := 0.U(parameter.xlen)
        traceRs2AddrReg := 0.U(5)
        traceRs2RdataReg := 0.U(parameter.xlen)
        traceMemAddrReg := 0.U(parameter.xlen)
        traceMemRmaskReg := 0.U(4)
        traceMemWmaskReg := 0.U(4)
        traceMemRdataReg := 0.U(parameter.xlen)
        traceMemWdataReg := 0.U(parameter.xlen)
        traceMemFaultReg := false.B
        traceMemFaultRmaskReg := 0.U(4)
        traceMemFaultWmaskReg := 0.U(4)
        traceCsrAddrReg := 0.U(12)
        traceCsrRmaskReg := 0.U(parameter.xlen)
        traceCsrWmaskReg := 0.U(parameter.xlen)
        traceCsrRdataReg := 0.U(parameter.xlen)
        traceCsrWdataReg := 0.U(parameter.xlen)
        traceTrapReg := false.B
        traceTrapCauseReg := 0.U(4)

        when(stateSleep & (irqTrapPending | nmiTrapPending) & !debugHaltReq) {
          traceValidReg := true.B
          tracePcReg := pc
          traceNextPcReg := nmiTrapPending.?(effectiveNmiVector, trapVector)
          traceInstrReg := 0.U(parameter.xlen)
          traceLenReg := 0.U(3)
          traceRdWeReg := false.B
          traceRdReg := 0.U(parameter.registerIndexBits)
          traceRdWdataReg := 0.U(parameter.xlen)
          traceRs1AddrReg := 0.U(5)
          traceRs1RdataReg := 0.U(parameter.xlen)
          traceRs2AddrReg := 0.U(5)
          traceRs2RdataReg := 0.U(parameter.xlen)
          traceTrapReg := true.B
          traceTrapCauseReg := TrapCause.INTERRUPT.U(4)
          tracePreTrapMstatusReg := csrMstatus.asUInt
        }

        when(stateIrq & csrMcause.bit(parameter.xlen - 1)) {
          traceValidReg := true.B
          tracePcReg := csrMepc
          traceNextPcReg := trapTargetVector
          traceInstrReg := 0.U(parameter.xlen)
          traceLenReg := 0.U(3)
          traceRdWeReg := false.B
          traceRdReg := 0.U(parameter.registerIndexBits)
          traceRdWdataReg := 0.U(parameter.xlen)
          traceRs1AddrReg := 0.U(5)
          traceRs1RdataReg := 0.U(parameter.xlen)
          traceRs2AddrReg := 0.U(5)
          traceRs2RdataReg := 0.U(parameter.xlen)
          traceTrapReg := true.B
          traceTrapCauseReg := TrapCause.INTERRUPT.U(4)
          tracePreTrapMstatusReg := traceIrqPreTrapMstatusReg
        }

        when(fetchResponseError | fetchPmpFault) {
          traceValidReg := true.B
          tracePcReg := pc
          traceNextPcReg := trapVector
          traceInstrReg := 0.U(parameter.xlen)
          traceLenReg := 4.U(3)
          traceRdWeReg := false.B
          traceRdReg := 0.U(parameter.registerIndexBits)
          traceRdWdataReg := 0.U(parameter.xlen)
          traceRs1AddrReg := 0.U(5)
          traceRs1RdataReg := 0.U(parameter.xlen)
          traceRs2AddrReg := 0.U(5)
          traceRs2RdataReg := 0.U(parameter.xlen)
          traceMemAddrReg := (fetchFaultTval.asBits.bits(parameter.xlen - 1, 2) ## 0.B(2)).asUInt
          traceMemFaultReg := true.B
          traceMemFaultRmaskReg := 0.U(4)
          traceMemFaultWmaskReg := 0.U(4)
          traceCsrAddrReg := CsrAddr.MCAUSE.U(12)
          traceCsrRmaskReg := BigInt("ffffffff", 16).U(parameter.xlen)
          traceCsrWmaskReg := BigInt("ffffffff", 16).U(parameter.xlen)
          traceCsrRdataReg := csrMcause.asUInt
          traceCsrWdataReg := 1.U(parameter.xlen)
          traceTrapReg := true.B
          traceTrapCauseReg := fetchPmpFault.?(TrapCause.PMP_FETCH_FAULT.U(4), TrapCause.AXI_ERROR.U(4))
        }

        when(loadResponseError) {
          traceValidReg := true.B
          tracePcReg := pc
          traceNextPcReg := trapVector
          traceInstrReg := memInstrReg.asUInt
          traceLenReg := memLenReg
          traceRdWeReg := false.B
          traceRdReg := 0.U(parameter.registerIndexBits)
          traceRdWdataReg := 0.U(parameter.xlen)
          traceRs1AddrReg := 0.U(5)
          traceRs1RdataReg := 0.U(parameter.xlen)
          traceRs2AddrReg := 0.U(5)
          traceRs2RdataReg := 0.U(parameter.xlen)
          traceMemAddrReg := (memAddrReg.asBits.bits(parameter.xlen - 1, 2) ## 0.B(2)).asUInt
          traceMemFaultReg := true.B
          traceMemFaultRmaskReg := loadMemMask
          traceMemFaultWmaskReg := 0.U(4)
          traceCsrAddrReg := CsrAddr.MCAUSE.U(12)
          traceCsrRmaskReg := BigInt("ffffffff", 16).U(parameter.xlen)
          traceCsrWmaskReg := BigInt("ffffffff", 16).U(parameter.xlen)
          traceCsrRdataReg := csrMcause.asUInt
          traceCsrWdataReg := 5.U(parameter.xlen)
          traceTrapReg := true.B
          traceTrapCauseReg := TrapCause.AXI_ERROR.U(4)
        }

        when(storeResponseError) {
          traceValidReg := true.B
          tracePcReg := pc
          traceNextPcReg := trapVector
          traceInstrReg := memInstrReg.asUInt
          traceLenReg := memLenReg
          traceRdWeReg := false.B
          traceRdReg := 0.U(parameter.registerIndexBits)
          traceRdWdataReg := 0.U(parameter.xlen)
          traceRs1AddrReg := 0.U(5)
          traceRs1RdataReg := 0.U(parameter.xlen)
          traceRs2AddrReg := 0.U(5)
          traceRs2RdataReg := 0.U(parameter.xlen)
          traceMemAddrReg := (memAddrReg.asBits.bits(parameter.xlen - 1, 2) ## 0.B(2)).asUInt
          traceMemFaultReg := true.B
          traceMemFaultRmaskReg := 0.U(4)
          traceMemFaultWmaskReg := memStoreBeReg
          traceCsrAddrReg := CsrAddr.MCAUSE.U(12)
          traceCsrRmaskReg := BigInt("ffffffff", 16).U(parameter.xlen)
          traceCsrWmaskReg := BigInt("ffffffff", 16).U(parameter.xlen)
          traceCsrRdataReg := csrMcause.asUInt
          traceCsrWdataReg := 7.U(parameter.xlen)
          traceTrapReg := true.B
          traceTrapCauseReg := TrapCause.AXI_ERROR.U(4)
        }

        when(loadResponseOk) {
          traceValidReg := true.B
          tracePcReg := pc
          traceNextPcReg := memNextPc
          traceInstrReg := memInstrReg.asUInt
          traceLenReg := memLenReg
          traceRdWeReg := memRdReg =/= 0.B(4)
          traceRdReg := memRdReg.asUInt
          traceRdWdataReg := (memRdReg =/= 0.B(4)).?(loadWdata.asUInt, 0.U(parameter.xlen))
          traceRs1AddrReg := memTraceRs1AddrReg
          traceRs1RdataReg := memTraceRs1RdataReg
          traceRs2AddrReg := memTraceRs2AddrReg
          traceRs2RdataReg := memTraceRs2RdataReg
          traceMemAddrReg := (memAddrReg.asBits.bits(parameter.xlen - 1, 2) ## 0.B(2)).asUInt
          traceMemRmaskReg := loadMemMask
          traceMemWmaskReg := 0.U(4)
          traceMemRdataReg := axiR.bits.data
          traceMemWdataReg := 0.U(parameter.xlen)
          traceTrapReg := false.B
          traceTrapCauseReg := 0.U(4)
        }

        when(storeResponseOk) {
          traceValidReg := true.B
          tracePcReg := pc
          traceNextPcReg := memNextPc
          traceInstrReg := memInstrReg.asUInt
          traceLenReg := memLenReg
          traceRdWeReg := false.B
          traceRdReg := 0.U(parameter.registerIndexBits)
          traceRdWdataReg := 0.U(parameter.xlen)
          traceRs1AddrReg := memTraceRs1AddrReg
          traceRs1RdataReg := memTraceRs1RdataReg
          traceRs2AddrReg := memTraceRs2AddrReg
          traceRs2RdataReg := memTraceRs2RdataReg
          traceMemAddrReg := (memAddrReg.asBits.bits(parameter.xlen - 1, 2) ## 0.B(2)).asUInt
          traceMemRmaskReg := 0.U(4)
          traceMemWmaskReg := memStoreBeReg
          traceMemRdataReg := 0.U(parameter.xlen)
          traceMemWdataReg := memStoreDataReg.asUInt
          traceTrapReg := false.B
          traceTrapCauseReg := 0.U(4)
        }

        when(stateStraddle) {
          when(instrReady & !debugHaltReq & !debugResetReq) {
            when(!execWaitsForMem) {
              traceValidReg := true.B
              tracePcReg := pc
              traceNextPcReg := execNextPc
              traceInstrReg := straddledInstr.asUInt
              traceLenReg := 4.U(3)
            }
          }
        }.otherwise {
          when(stateRun & instrReady & !debugHaltReq & !debugResetReq) {
            when(!straddled32) {
              when(!execWaitsForMem) {
                traceValidReg := true.B
                tracePcReg := pc
                traceNextPcReg := execNextPc
                traceInstrReg := selectedInstr.asUInt
                traceLenReg := instrCompressed.?(2.U(3), 4.U(3))
              }
            }
          }
        }

        when(commitEntersMem) {
          memTraceRs1AddrReg := execUsesRs1.?(rs1Index.asUInt, 0.U(5))
          memTraceRs1RdataReg := execUsesRs1.?(rs1Data, 0.U(parameter.xlen))
          memTraceRs2AddrReg := execUsesRs2.?(rs2Index.asUInt, 0.U(5))
          memTraceRs2RdataReg := execUsesRs2.?(rs2Data, 0.U(parameter.xlen))
        }

        when(commitNonMem) {
          tracePostCommitMstatusReg := postCommitMstatus.asUInt
          traceTrapReg := execTrap
          traceTrapCauseReg := execTrapCause
          traceRdWeReg := execWriteRd
          traceRdReg := rdIndex.bits(3, 0).asUInt
          traceRdWdataReg := execWriteRd.?(execWdata, 0.U(parameter.xlen))
          traceRs1AddrReg := (execUsesRs1 & !execTrap).?(rs1Index.asUInt, 0.U(5))
          traceRs1RdataReg := (execUsesRs1 & !execTrap).?(rs1Data, 0.U(parameter.xlen))
          traceRs2AddrReg := (execUsesRs2 & !execTrap).?(rs2Index.asUInt, 0.U(5))
          traceRs2RdataReg := (execUsesRs2 & !execTrap).?(rs2Data, 0.U(parameter.xlen))
          traceNextPcReg := execTrap.?(trapVector, execNextPc)
          when(isCsr & !execTrap) {
            traceCsrAddrReg := csrAddr.asUInt
            traceCsrRmaskReg := BigInt("ffffffff", 16).U(parameter.xlen)
            traceCsrRdataReg := csrReadData.asUInt
            when(csrWriteEnable) {
              traceCsrWmaskReg := BigInt("ffffffff", 16).U(parameter.xlen)
              traceCsrWdataReg := csrTraceWriteData.asUInt
            }
          }
        }
      }

      probe.trace_valid           <== traceValidReg
      probe.trace_pc              <== tracePcReg
      probe.trace_next_pc         <== traceNextPcReg
      probe.trace_instr           <== traceInstrReg
      probe.trace_len             <== traceLenReg
      probe.trace_rd_we           <== traceRdWeReg
      probe.trace_rd              <== traceRdReg
      probe.trace_rd_wdata        <== traceRdWdataReg
      probe.trace_rs1_addr        <== traceRs1AddrReg
      probe.trace_rs1_rdata       <== traceRs1RdataReg
      probe.trace_rs2_addr        <== traceRs2AddrReg
      probe.trace_rs2_rdata       <== traceRs2RdataReg
      probe.trace_mem_addr        <== traceMemAddrReg
      probe.trace_mem_rmask       <== traceMemRmaskReg
      probe.trace_mem_wmask       <== traceMemWmaskReg
      probe.trace_mem_rdata       <== traceMemRdataReg
      probe.trace_mem_wdata       <== traceMemWdataReg
      probe.trace_mem_fault       <== traceMemFaultReg
      probe.trace_mem_fault_rmask <== traceMemFaultRmaskReg
      probe.trace_mem_fault_wmask <== traceMemFaultWmaskReg
      probe.trace_csr_addr        <== traceCsrAddrReg
      probe.trace_csr_rmask       <== traceCsrRmaskReg
      probe.trace_csr_wmask       <== traceCsrWmaskReg
      probe.trace_csr_rdata       <== traceCsrRdataReg
      probe.trace_csr_wdata       <== traceCsrWdataReg
      probe.trace_trap            <== traceTrapReg
      probe.trace_trap_cause      <== traceTrapCauseReg
      probe.trace_mstatus_post_commit <== tracePostCommitMstatusReg
      probe.trace_mstatus_pre_trap <== tracePreTrapMstatusReg
      probe.trace_irq_pending_mask <== traceIrqPendingMaskReg

      val traceMstatusWire = Wire(UInt(parameter.xlen))
      val traceMieWire      = Wire(UInt(parameter.xlen))
      val traceMtvecWire    = Wire(UInt(parameter.xlen))
      val traceMepcWire     = Wire(UInt(parameter.xlen))
      val traceMtvalWire    = Wire(UInt(parameter.xlen))
      val traceMipWire      = Wire(UInt(parameter.xlen))
      val traceMcauseWire   = Wire(UInt(parameter.xlen))
      traceMstatusWire := csrMstatus.asUInt
      traceMieWire := csrMie.asUInt
      traceMtvecWire := csrMtvec
      traceMepcWire := csrMepc
      traceMtvalWire := csrMtval
      traceMipWire := irqMip.asUInt
      traceMcauseWire := csrMcause.asUInt
      probe.trace_mstatus <== traceMstatusWire
      probe.trace_mie     <== traceMieWire
      probe.trace_mtvec   <== traceMtvecWire
      probe.trace_mepc    <== traceMepcWire
      probe.trace_mtval   <== traceMtvalWire
      probe.trace_mip     <== traceMipWire
      probe.trace_mcause  <== traceMcauseWire

    if parameter.enableFormalLayers then
      connectFormalLayers(
        parameter,
        io,
        pmpStateOpt,
        stateReset, stateRun, stateStraddle, stateSleep, stateIrq, stateDebug,
        debugHaltReq, debugResetReq,
        pc, execNextPc, trapVector, instrReady, straddled32,
        selectedInstr, straddledInstr, commitEntersMem, commitNonMem,
        execWaitsForMem, execTrap, execTrapCause, execWriteRd,
        execUsesRs1, execUsesRs2, rdIndex, rs1Index, rs2Index,
        memNextPc, memInstrReg, memRdReg5,
        fetchResponseError, fetchPmpFault, loadResponseOk, loadResponseError,
        storeResponseOk, storeResponseError,
        csrMstatus, csrMie, csrMtvec, csrMepc, csrMtval, csrMcause,
        irqMip, irqTrapPending, irqEnabledMask,
        postCommitMstatus, postCommitIrqTrapPending, postCommitIrqEnabledMask,
        instrAddr, fetchPmpDeny, fetchFaultTval, fetchArValid,
        pcPlus2, pcHalfwordHigh, instrCompressed, fetchResponseOk,
        fetchOutstanding, mulActive, debugDpc,
        memAddr, isStore, dataPmpDeny, loadPmpFault, storePmpFault,
        commitNow, standardTrapCause, standardTrapValue,
        csrWriteEnable, csrAddr, csrWriteData,
        commitInstr, isCsr, funct3, execWdata, regAccessIllegal, isLoad, memAddrLow2,
        csrValid, mimpidOpt.getOrElse(0.U(parameter.xlen))
      )

  private def connectImmediateDecode(
      decodedInstr: Referable[Bits],
      imm12: Wire[UInt],
      immS: Wire[UInt],
      immB: Wire[UInt],
      immJ: Wire[UInt],
      upperImm: Wire[UInt]
  )(using Arena, Context, Block, sourcecode.File, sourcecode.Line, sourcecode.Name.Machine, InstanceContext): Unit =
    imm12 := (decodedInstr.bit(31).?(0xfffff.B(20), 0.B(20)) ## decodedInstr.bits(31, 20)).asUInt
    immS := (
      decodedInstr.bit(31).?(0xfffff.B(20), 0.B(20)) ##
      decodedInstr.bits(31, 25) ##
      decodedInstr.bits(11, 7)
    ).asUInt
    immB := (
      decodedInstr.bit(31).?(0x7ffff.B(19), 0.B(19)) ##
      decodedInstr.bits(31, 31) ##
      decodedInstr.bits(7, 7) ##
      decodedInstr.bits(30, 25) ##
      decodedInstr.bits(11, 8) ##
      0.B(1)
    ).asUInt
    immJ := (
      decodedInstr.bit(31).?(0x7ff.B(11), 0.B(11)) ##
      decodedInstr.bits(31, 31) ##
      decodedInstr.bits(19, 12) ##
      decodedInstr.bits(20, 20) ##
      decodedInstr.bits(30, 21) ##
      0.B(1)
    ).asUInt
    upperImm := (decodedInstr.bits(31, 12) ## 0.B(12)).asUInt

  private def connectShiftLogic(
      parameter: DitDahE1Parameter,
      isAluImm: Referable[Bool],
      isAluReg: Referable[Bool],
      funct3: Referable[Bits],
      funct7: Referable[Bits],
      shamt: Referable[UInt],
      rs2Shamt: Referable[UInt],
      rs1Data: Referable[UInt],
      rs2Data: Referable[UInt],
      imm12: Referable[UInt],
      isShift: Wire[Bool],
      shiftResult: Wire[UInt],
      isAluLogic: Wire[Bool],
      logicResult: Wire[UInt]
  )(using Arena, Context, Block, sourcecode.File, sourcecode.Line, sourcecode.Name.Machine, InstanceContext): Unit =
    isShift := (isAluImm | isAluReg) & ((funct3 === 1.B(3)) | (funct3 === 5.B(3)))
    val shiftLeft  = funct3 === 1.B(3)
    val shiftArith = funct7.bit(5)
    val shiftAmt   = isShift.?(isAluReg.?(rs2Shamt, shamt), 0.U(5))
    val shiftIn    = isShift.?(shiftLeft.?(reverseBits32(rs1Data.asBits), rs1Data.asBits), 0.B(32))
    val shiftSign  = shiftArith & !shiftLeft & shiftIn.bit(31)
    val shiftRaw   = ((shiftSign.asBits ## shiftIn).asSInt >> shiftAmt).asBits.bits(31, 0)
    shiftResult := shiftLeft.?(reverseBits32(shiftRaw), shiftRaw).asUInt

    isAluLogic := (isAluImm | isAluReg) & ((funct3 === 4.B(3)) | (funct3 === 6.B(3)) | (funct3 === 7.B(3)))
    val logicA = isAluLogic.?(rs1Data.asBits, 0.B(parameter.xlen))
    val logicB = isAluLogic.?(isAluReg.?(rs2Data.asBits, imm12.asBits), 0.B(parameter.xlen))
    logicResult := (logicA & logicB).bits(parameter.xlen - 1, 0).asUInt
    when(funct3 === 4.B(3)) {
      logicResult := (logicA ^ logicB).bits(parameter.xlen - 1, 0).asUInt
    }
    when(funct3 === 6.B(3)) {
      logicResult := (logicA | logicB).bits(parameter.xlen - 1, 0).asUInt
    }

  private def connectFormalLayers(
      parameter: DitDahE1Parameter,
      io: Interface[DitDahE1IO],
      pmpStateOpt: Option[PmpState],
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
      memNextPc: Referable[UInt],
      memInstrReg: Referable[Bits],
      memRdReg5: Referable[Bits],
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
      instrAddr: Referable[UInt],
      fetchPmpDeny: Referable[Bool],
      fetchFaultTval: Referable[UInt],
      fetchArValid: Referable[Bool],
      pcPlus2: Referable[UInt],
      pcHalfwordHigh: Referable[Bool],
      instrCompressed: Referable[Bool],
      fetchResponseOk: Referable[Bool],
      fetchOutstanding: Referable[Bool],
      mulActive: Referable[Bool],
      debugDpc: Option[Referable[UInt]],
      memAddr: Referable[UInt],
      isStore: Referable[Bool],
      dataPmpDeny: Referable[Bool],
      loadPmpFault: Referable[Bool],
      storePmpFault: Referable[Bool],
      commitNow: Referable[Bool],
      standardTrapCause: Referable[Bits],
      standardTrapValue: Referable[UInt],
      csrWriteEnable: Referable[Bool],
      csrAddr: Referable[Bits],
      csrWriteData: Referable[Bits],
      commitInstr: Referable[Bits],
      isCsr: Referable[Bool],
      funct3: Referable[Bits],
      execWdata: Referable[UInt],
      regAccessIllegal: Referable[Bool],
      isLoad: Referable[Bool],
      memAddrLow2: Referable[Bits],
      csrValid: Referable[Bool],
      mimpidVal: Referable[UInt]
  )(using Arena, Context, Block, sourcecode.File, sourcecode.Line, sourcecode.Name.Machine, InstanceContext, ResetScope, Seq[LayerTree]): Unit =
    given ClockScope = ClockScope.posedge(io.clock.clock)
    DitDahE1Formal(
      parameter,
      io,
      DitDahE1FormalCoreSignals(
        stateReset = stateReset,
        stateRun = stateRun,
        stateStraddle = stateStraddle,
        stateSleep = stateSleep,
        stateIrq = stateIrq,
        stateDebug = stateDebug,
        debugHaltReq = debugHaltReq,
        debugResetReq = debugResetReq,
        pc = pc,
        execNextPc = execNextPc,
        trapVector = trapVector,
        instrReady = instrReady,
        straddled32 = straddled32,
        selectedInstr = selectedInstr,
        straddledInstr = straddledInstr,
        commitEntersMem = commitEntersMem,
        commitNonMem = commitNonMem,
        execWaitsForMem = execWaitsForMem,
        execTrap = execTrap,
        execTrapCause = execTrapCause,
        execWriteRd = execWriteRd,
        execUsesRs1 = execUsesRs1,
        execUsesRs2 = execUsesRs2,
        rdIndex = rdIndex,
        rs1Index = rs1Index,
        rs2Index = rs2Index,
        memPcReg = pc,
        memNextPcReg = memNextPc,
        memInstrReg = memInstrReg,
        memRdReg = memRdReg5,
        fetchResponseError = fetchResponseError,
        fetchPmpFault = fetchPmpFault,
        loadResponseOk = loadResponseOk,
        loadResponseError = loadResponseError,
        storeResponseOk = storeResponseOk,
        storeResponseError = storeResponseError,
        csrMstatus = csrMstatus,
        csrMie = csrMie,
        csrMtvec = csrMtvec,
        csrMepc = csrMepc,
        csrMtval = csrMtval,
        csrMcause = csrMcause,
        irqMip = irqMip,
        irqTrapPending = irqTrapPending,
        irqEnabledMask = irqEnabledMask,
        postCommitMstatus = postCommitMstatus,
        postCommitIrqTrapPending = postCommitIrqTrapPending,
        postCommitIrqEnabledMask = postCommitIrqEnabledMask,
        pcPlus2 = pcPlus2,
        pcHalfwordHigh = pcHalfwordHigh,
        instrCompressed = instrCompressed,
        fetchResponseOk = fetchResponseOk,
        instrAddr = instrAddr,
        fetchOutstanding = fetchOutstanding,
        mulActive = mulActive,
        debugDpc = debugDpc,
        commitNow = commitNow,
        commitInstr = commitInstr,
        standardTrapCause = standardTrapCause,
        standardTrapValue = standardTrapValue,
        isCsr = isCsr,
        funct3 = funct3,
        csrAddr = csrAddr,
        csrWriteEnable = csrWriteEnable,
        csrWriteData = csrWriteData,
        execWdata = execWdata,
        regAccessIllegal = regAccessIllegal,
        isLoad = isLoad,
        isStore = isStore,
        memAddrLow2 = memAddrLow2,
        csrValid = csrValid,
        mimpidVal = mimpidVal
      )
    )
    connectPmpFormal(
      parameter = parameter,
      pmpStateOpt = pmpStateOpt,
      instrAddr = instrAddr,
      fetchPmpDeny = fetchPmpDeny,
      fetchPmpFault = fetchPmpFault,
      fetchFaultTval = fetchFaultTval,
      fetchArValid = fetchArValid,
      memAddr = memAddr,
      isStore = isStore,
      dataPmpDeny = dataPmpDeny,
      loadPmpFault = loadPmpFault,
      storePmpFault = storePmpFault,
      commitNow = commitNow,
      commitNonMem = commitNonMem,
      execTrap = execTrap,
      execWaitsForMem = execWaitsForMem,
      execWriteRd = execWriteRd,
      standardTrapCause = standardTrapCause,
      standardTrapValue = standardTrapValue,
      csrWriteEnable = csrWriteEnable,
      csrAddr = csrAddr,
      csrWriteData = csrWriteData,
      csrMcause = csrMcause,
      csrMtval = csrMtval,
      debugResetReq = debugResetReq
    )
