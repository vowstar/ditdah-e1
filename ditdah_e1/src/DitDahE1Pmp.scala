// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.e1

import me.jiuyang.zaozi.*
import me.jiuyang.zaozi.default.{*, given}
import me.jiuyang.zaozi.reftpe.*
import me.jiuyang.zaozi.valuetpe.*
import org.llvm.mlir.scalalib.capi.ir.{Block, Context}

import java.lang.foreign.Arena

case class PmpState(
    cfgs: Seq[Reg[Bits]],
    addrs: Seq[Reg[Bits]]
)

trait DitDahE1Pmp:
  protected def createPmpState(parameter: DitDahE1Parameter)(
      using Arena,
      Context,
      Block,
      sourcecode.File,
      sourcecode.Line,
      sourcecode.Name.Machine,
      InstanceContext,
      ClockScope,
      ResetScope
  ): Option[PmpState] =
    Option.when(parameter.pmpEntries > 0) {
      PmpState(
        cfgs = Seq.tabulate(parameter.pmpEntries)(_ => RegInit(0.B(8))),
        addrs = Seq.tabulate(parameter.pmpEntries)(_ => RegInit(0.B(32)))
      )
    }

  protected def legalizePmpCfgByte(raw: Referable[Bits])(
      using Arena,
      Context,
      Block,
      sourcecode.File,
      sourcecode.Line,
      sourcecode.Name.Machine,
      InstanceContext
  ): Node[Bits] =
    // Priv Spec v1.12 §3.7.1: R=0,W=1 is reserved (legalized to W=0); bits [6:5] are 0.
    val r = raw.bit(0)
    val w = raw.bit(1) & r
    val x = raw.bit(2)
    val a = raw.bits(4, 3)
    val l = raw.bit(7)
    l.asBits ## 0.B(2) ## a ## x.asBits ## w.asBits ## r.asBits

  protected def isPmpCsrAddr(addr: Referable[Bits], parameter: DitDahE1Parameter)(
      using Arena,
      Context,
      Block,
      sourcecode.File,
      sourcecode.Line,
      sourcecode.Name.Machine,
      InstanceContext
  ): Referable[Bool] =
    if parameter.pmpEntries == 0 then false.B
    else
      ((addr.bits(11, 2) === (CsrAddr.PMPCFG0 >>> 2).B(10)) |
        (addr.bits(11, 4) === (CsrAddr.PMPADDR0 >>> 4).B(8)))

  protected def pmpCsrRead(
      addr: Referable[Bits],
      pmpStateOpt: Option[PmpState],
      parameter: DitDahE1Parameter
  )(
      using Arena,
      Context,
      Block,
      sourcecode.File,
      sourcecode.Line,
      sourcecode.Name.Machine,
      InstanceContext
  ): (Wire[Bits], Wire[Bool]) =
    val data = Wire(Bits(parameter.xlen))
    val valid = Wire(Bool())
    data := 0.B(parameter.xlen)
    valid := false.B
    pmpStateOpt.foreach { pmp =>
      for bank <- 0 until 4 do
        when(addr === (CsrAddr.PMPCFG0 + bank).B(12)) {
          valid := true.B
          val base = bank * 4
          if base < parameter.pmpEntries then
            val b0 = pmp.cfgs(base)
            val b1 = pmp.cfgs(base + 1)
            val b2 = pmp.cfgs(base + 2)
            val b3 = pmp.cfgs(base + 3)
            data := b3 ## b2 ## b1 ## b0
        }
      for i <- 0 until 16 do
        when(addr === (CsrAddr.PMPADDR0 + i).B(12)) {
          valid := true.B
          if i < parameter.pmpEntries then
            data := pmp.addrs(i)
        }
    }
    (data, valid)

  protected def connectPmpWrites(
      writeEnable: Referable[Bool],
      addr: Referable[Bits],
      writeData: Referable[Bits],
      pmpStateOpt: Option[PmpState],
      parameter: DitDahE1Parameter
  )(
      using Arena,
      Context,
      Block,
      sourcecode.File,
      sourcecode.Line,
      sourcecode.Name.Machine,
      InstanceContext
  ): Unit =
    pmpStateOpt.foreach { pmp =>
      val n = parameter.pmpEntries
      for bank <- 0 until (n / 4) do
        when(writeEnable & (addr === (CsrAddr.PMPCFG0 + bank).B(12))) {
          for lane <- 0 until 4 do
            val idx = bank * 4 + lane
            when(!pmp.cfgs(idx).bit(7)) {
              pmp.cfgs(idx) := legalizePmpCfgByte(writeData.bits(lane * 8 + 7, lane * 8))
            }
        }
      for i <- 0 until n do
        val nextLockedTor =
          if i + 1 < n then pmp.cfgs(i + 1).bit(7) & (pmp.cfgs(i + 1).bits(4, 3) === 1.B(2))
          else false.B
        when(writeEnable & (addr === (CsrAddr.PMPADDR0 + i).B(12)) & !pmp.cfgs(i).bit(7) & !nextLockedTor) {
          pmp.addrs(i) := writeData
        }
    }

  protected def resetPmpState(pmpStateOpt: Option[PmpState])(
      using Arena,
      Context,
      Block,
      sourcecode.File,
      sourcecode.Line,
      sourcecode.Name.Machine,
      InstanceContext
  ): Unit =
    pmpStateOpt.foreach { pmp =>
      pmp.cfgs.foreach(_ := 0.B(8))
      pmp.addrs.foreach(_ := 0.B(32))
    }

  protected def pmpCheckDeny(
      addr: Referable[UInt],
      isExec: Boolean,
      isWrite: Referable[Bool],
      pmpStateOpt: Option[PmpState],
      parameter: DitDahE1Parameter
  )(
      using Arena,
      Context,
      Block,
      sourcecode.File,
      sourcecode.Line,
      sourcecode.Name.Machine,
      InstanceContext
  ): Referable[Bool] =
    pmpStateOpt match
      case None => false.B
      case Some(pmp) =>
        val addrW = (0.B(2) ## addr.asBits.bits(31, 2)).asUInt
        val deny = Wire(Bool())
        deny := false.B
        for i <- (parameter.pmpEntries - 1) to 0 by -1 do
          val cfg = pmp.cfgs(i)
          val aMode = cfg.bits(4, 3)
          val locked = cfg.bit(7)
          val permOk =
            if isExec then cfg.bit(2)
            else isWrite.?(cfg.bit(1), cfg.bit(0))
          val entryDeny = locked & !permOk
          val p = pmp.addrs(i)
          val prevP = if i == 0 then 0.U(32) else pmp.addrs(i - 1).asUInt
          val isTor = aMode === 1.B(2)
          val isNa4 = aMode === 2.B(2)
          val isNapot = aMode === 3.B(2)
          val pPlus1 = (p.asUInt + 1.U(32)).asBits.bits(31, 0)
          val mask = isNapot.?(~(p ^ pPlus1), BigInt("ffffffff", 16).B(32))
          val matchTor = isTor & (addrW >= prevP) & (addrW < p.asUInt)
          val matchNa = (isNa4 | isNapot) & ((addrW.asBits & mask) === (p & mask))
          when(matchTor | matchNa) {
            deny := entryDeny
          }
        deny.asBits.bit(0)

  protected def connectPmpFormal(
      parameter: DitDahE1Parameter,
      pmpStateOpt: Option[PmpState],
      instrAddr: Referable[UInt],
      fetchPmpDeny: Referable[Bool],
      fetchPmpFault: Referable[Bool],
      fetchFaultTval: Referable[UInt],
      fetchArValid: Referable[Bool],
      memAddr: Referable[UInt],
      isStore: Referable[Bool],
      dataPmpDeny: Referable[Bool],
      loadPmpFault: Referable[Bool],
      storePmpFault: Referable[Bool],
      commitNow: Referable[Bool],
      commitNonMem: Referable[Bool],
      execTrap: Referable[Bool],
      execWaitsForMem: Referable[Bool],
      execWriteRd: Referable[Bool],
      standardTrapCause: Referable[Bits],
      standardTrapValue: Referable[UInt],
      csrWriteEnable: Referable[Bool],
      csrAddr: Referable[Bits],
      csrWriteData: Referable[Bits],
      csrMcause: Referable[Bits],
      csrMtval: Referable[UInt],
      debugResetReq: Referable[Bool]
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
      ResetScope
  ): Unit =
    if parameter.enableFormalLayers then
      pmpStateOpt.foreach { pmp =>
        val n = parameter.pmpEntries
        val xlen = parameter.xlen

        def computeEntries(addr: Referable[UInt], isExec: Boolean, isWrite: Referable[Bool])(using
            Arena, Context, Block, InstanceContext
        ) =
          val addrW = (0.B(2) ## addr.asBits.bits(31, 2)).asUInt
          (0 until n).map { i =>
            val cfg = pmp.cfgs(i)
            val aMode = cfg.bits(4, 3)
            val locked = cfg.bit(7)
            val permOk =
              if isExec then cfg.bit(2)
              else isWrite.?(cfg.bit(1), cfg.bit(0))
            val entryDeny = locked & !permOk
            val p = pmp.addrs(i)
            val prevP = if i == 0 then 0.U(32) else pmp.addrs(i - 1).asUInt
            val isTor = aMode === 1.B(2)
            val isNa4 = aMode === 2.B(2)
            val isNapot = aMode === 3.B(2)
            val pPlus1 = (p.asUInt + 1.U(32)).asBits.bits(31, 0)
            val mask = ~(p ^ pPlus1)
            val matchTor = isTor & (addrW >= prevP) & (addrW < p.asUInt)
            val matchNa4 = isNa4 & (addrW.asBits === p)
            val matchNapot = isNapot & ((addrW.asBits & mask) === (p & mask))
            val hit = matchTor | matchNa4 | matchNapot
            (hit, entryDeny, locked, matchTor, matchNa4, matchNapot)
          }

        DitDahE1Formal.safety(parameter):
          val seen = RegInit(false.B)
          val prevDebugResetReq = RegInit(false.B)
          val prevCfgs = Seq.tabulate(n)(_ => RegInit(0.B(8)))
          val prevAddrs = Seq.tabulate(n)(_ => RegInit(0.B(32)))
          seen := true.B
          prevDebugResetReq := debugResetReq
          for i <- 0 until n do
            prevCfgs(i) := pmp.cfgs(i)
            prevAddrs(i) := pmp.addrs(i)
          val stayActive = seen & !prevDebugResetReq

          for i <- 0 until n do
            DitDahE1Formal.assertActive(
              pmp.cfgs(i).bits(6, 5) === 0.B(2),
              s"pmp_cfg_reserved_zero_$i"
            )
            DitDahE1Formal.assertActive(
              !pmp.cfgs(i).bit(1) | pmp.cfgs(i).bit(0),
              s"pmp_cfg_warl_rw_legal_$i"
            )
            DitDahE1Formal.assertActive(
              !(stayActive & prevCfgs(i).bit(7)) | (pmp.cfgs(i) === prevCfgs(i)),
              s"pmp_lock_cfg_immutable_$i"
            )
            DitDahE1Formal.assertActive(
              !(stayActive & prevCfgs(i).bit(7)) | (pmp.addrs(i) === prevAddrs(i)),
              s"pmp_lock_addr_immutable_$i"
            )
            if i + 1 < n then
              val prevNextLockedTor =
                prevCfgs(i + 1).bit(7) & (prevCfgs(i + 1).bits(4, 3) === 1.B(2))
              DitDahE1Formal.assertActive(
                !(stayActive & prevNextLockedTor) | (pmp.addrs(i) === prevAddrs(i)),
                s"pmp_lock_tor_prev_addr_immutable_$i"
              )

          def checkChannel(
              addr: Referable[UInt],
              isExec: Boolean,
              isWrite: Referable[Bool],
              actualDeny: Referable[Bool],
              prefix: String
          )(using Arena, Context, Block, InstanceContext, ClockScope, ResetScope): Unit =
            val entries = computeEntries(addr, isExec, isWrite)
            val anyHit = entries.map(_._1).reduce(_ | _)
            DitDahE1Formal.assertActive(
              anyHit | !actualDeny,
              s"pmp_${prefix}_mmode_default_allow"
            )
            var earlierHit: Referable[Bool] = false.B
            for i <- 0 until n do
              val (hit, entryDeny, locked, _, _, _) = entries(i)
              val firstHit = hit & !earlierHit
              DitDahE1Formal.assertActive(
                !firstHit | (actualDeny === entryDeny),
                s"pmp_${prefix}_priority_entry_$i"
              )
              DitDahE1Formal.assertActive(
                !(firstHit & !locked) | !actualDeny,
                s"pmp_${prefix}_unlocked_allow_$i"
              )
              earlierHit = earlierHit | hit

          checkChannel(instrAddr, isExec = true, isWrite = false.B, fetchPmpDeny, "fetch")
          checkChannel(memAddr, isExec = false, isWrite = isStore, dataPmpDeny, "data")

          // Fetch and data PMP fault routing invariants.
          DitDahE1Formal.assertActive(!fetchPmpFault | !fetchArValid, "pmp_fetch_fault_blocks_ar")
          val prevFetchPmpFault = RegInit(false.B)
          val prevFetchFaultTval = RegInit(0.U(xlen))
          prevFetchPmpFault := fetchPmpFault & !debugResetReq
          prevFetchFaultTval := fetchFaultTval
          DitDahE1Formal.assertActive(
            !prevFetchPmpFault | (csrMcause === StandardCause.INSTRUCTION_ACCESS_FAULT.B(xlen)),
            "pmp_fetch_fault_mcause"
          )
          DitDahE1Formal.assertActive(
            !prevFetchPmpFault | (csrMtval === prevFetchFaultTval),
            "pmp_fetch_fault_mtval"
          )
          DitDahE1Formal.assertActive(
            !(commitNow & loadPmpFault) | (
              execTrap & !execWaitsForMem & !execWriteRd &
                (standardTrapCause === StandardCause.LOAD_ACCESS_FAULT.B(xlen)) &
                (standardTrapValue === memAddr)
            ),
            "pmp_load_fault_routing"
          )
          DitDahE1Formal.assertActive(
            !(commitNow & storePmpFault) | (
              execTrap & !execWaitsForMem &
                (standardTrapCause === StandardCause.STORE_ACCESS_FAULT.B(xlen)) &
                (standardTrapValue === memAddr)
            ),
            "pmp_store_fault_routing"
          )

        DitDahE1Formal.cover(parameter):
          val fetchEntries = computeEntries(instrAddr, isExec = true, isWrite = false.B)
          val dataEntries = computeEntries(memAddr, isExec = false, isWrite = isStore)
          val anyTor = (fetchEntries.map(_._4) ++ dataEntries.map(_._4)).reduce(_ | _)
          val anyNa4 = (fetchEntries.map(_._5) ++ dataEntries.map(_._5)).reduce(_ | _)
          val anyNapot = (fetchEntries.map(_._6) ++ dataEntries.map(_._6)).reduce(_ | _)
          DitDahE1Formal.coverActive(anyTor, "pmp_cover_tor_match")
          DitDahE1Formal.coverActive(anyNa4, "pmp_cover_na4_match")
          DitDahE1Formal.coverActive(anyNapot, "pmp_cover_napot_match")
          if n >= 2 then
            val prioOverride =
              (fetchEntries(0)._1 & fetchEntries(1)._1 & (fetchEntries(0)._2 =/= fetchEntries(1)._2)) |
                (dataEntries(0)._1 & dataEntries(1)._1 & (dataEntries(0)._2 =/= dataEntries(1)._2))
            DitDahE1Formal.coverActive(prioOverride, "pmp_cover_priority_override")
          DitDahE1Formal.coverActive(fetchPmpFault, "pmp_cover_fetch_fault")
          DitDahE1Formal.coverActive(commitNow & loadPmpFault, "pmp_cover_load_fault")
          DitDahE1Formal.coverActive(commitNow & storePmpFault, "pmp_cover_store_fault")
          val pmpCfg0Write = commitNonMem & !execTrap & csrWriteEnable & (csrAddr === CsrAddr.PMPCFG0.B(12))
          DitDahE1Formal.coverActive(pmpCfg0Write & pmp.cfgs(0).bit(7), "pmp_cover_lock_blocks_write")
          DitDahE1Formal.coverActive(
            pmpCfg0Write & !pmp.cfgs(0).bit(7) & !csrWriteData.bit(0) & csrWriteData.bit(1),
            "pmp_cover_warl_rw_legalized"
          )
      }
