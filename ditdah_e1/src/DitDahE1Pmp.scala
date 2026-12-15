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
