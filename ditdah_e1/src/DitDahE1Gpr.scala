// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.e1

import me.jiuyang.zaozi.*
import me.jiuyang.zaozi.default.{*, given}
import me.jiuyang.zaozi.reftpe.*
import me.jiuyang.zaozi.valuetpe.*

class DitDahE1GprLayers(parameter: DitDahE1Parameter) extends LayerInterface(parameter):
  def layers = Seq.empty

class DitDahE1GprProbe(parameter: DitDahE1Parameter)
    extends DVBundle[DitDahE1Parameter, DitDahE1GprLayers](parameter)

class DitDahE1GprIO(parameter: DitDahE1Parameter) extends HWBundle(parameter):
  val clock = Flipped(Clock())
  val reset = Flipped(Reset())

  val raddr1 = Flipped(UInt(5))
  val rdata1 = Aligned(UInt(parameter.xlen))
  val raddr2 = Flipped(UInt(5))
  val rdata2 = Aligned(UInt(parameter.xlen))
  val raddr3 = Flipped(UInt(5))
  val rdata3 = Aligned(UInt(parameter.xlen))

  val we       = Flipped(Bool())
  val waddr    = Flipped(UInt(5))
  val wdata    = Flipped(UInt(parameter.xlen))
  val clearAll = Flipped(Bool())

@generator
object DitDahE1Gpr
    extends Generator[DitDahE1Parameter, DitDahE1GprLayers, DitDahE1GprIO, DitDahE1GprProbe]:

  override def moduleName(parameter: DitDahE1Parameter): String = "DitDahE1Gpr"

  def architecture(parameter: DitDahE1Parameter) =
    val io = summon[Interface[DitDahE1GprIO]]

    given ClockScope = ClockScope.posedge(io.clock)
    given ResetScope = ResetScope.syncActiveHigh(io.reset)

    // x1..x15; x0 has no storage and reads 0.
    val regs = Seq.tabulate(16)(_ => RegInit(0.U(parameter.xlen)))

    // Balanced 16:1 read mux on addr[3:0] with x0 and out-of-range (>=16) reading 0.
    def readMux(addr: Referable[UInt]): Node[UInt] =
      val sel = addr.asBits
      val zero = 0.U(parameter.xlen)
      val l0 = Seq(zero) ++ (1 to 15).map(i => regs(i))
      val l1 = (0 until 8).map(i => sel.bit(0).?(l0(2 * i + 1), l0(2 * i)))
      val l2 = (0 until 4).map(i => sel.bit(1).?(l1(2 * i + 1), l1(2 * i)))
      val l3 = (0 until 2).map(i => sel.bit(2).?(l2(2 * i + 1), l2(2 * i)))
      val raw = sel.bit(3).?(l3(1), l3(0))
      sel.bit(4).?(zero, raw)

    io.rdata1 := readMux(io.raddr1)
    io.rdata2 := readMux(io.raddr2)

    when(io.we & !io.waddr.asBits.bit(4)) {
      val wsel = io.waddr.asBits.bits(3, 0)
      (1 to 15).foreach { i =>
        when(wsel === i.B(4)) { regs(i) := io.wdata }
      }
    }

    // Debug read port and broadcast clear exist only for the JTAG hart.
    io.rdata3 := 0.U(parameter.xlen)
    if parameter.enableJtag then
      io.rdata3 := readMux(io.raddr3)
      when(io.clearAll) {
        (1 to 15).foreach { i =>
          regs(i) := 0.U(parameter.xlen)
        }
      }
