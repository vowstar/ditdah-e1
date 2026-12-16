// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.e1

import com.vowstar.ditdah.protocol.{Axi4LiteBundle, ClockBundle, IrqLinesBundle, JtagBundle, ResetBundle}
import me.jiuyang.zaozi.*
import me.jiuyang.zaozi.default.{*, given}
import me.jiuyang.zaozi.valuetpe.*

object DitDahE1LayerSchema:
  val formalLayer: Layer = Layer(
    "Formal",
    Seq(Layer("Safety"), Layer("Assume"), Layer("Cover"), Layer("Liveness"))
  )

class DitDahE1Layers(parameter: DitDahE1Parameter) extends LayerInterface(parameter):
  def layers = Seq(Layer("DV")) ++
    (if parameter.enableFormalLayers then Seq(DitDahE1LayerSchema.formalLayer) else Seq.empty)

class StatusBundle(parameter: DitDahE1Parameter) extends Bundle:
  val trap       = Aligned(Bool())
  val busy       = Aligned(Bool())
  val sleep      = Aligned(Bool())
  val irqPending = Aligned(Bool())
  val halted     = Option.when(parameter.hasExtendedStatus)(Aligned(Bool()))
  val lockup     = Option.when(parameter.hasExtendedStatus)(Aligned(Bool()))
  val debugWake  = Option.when(parameter.hasExtendedStatus)(Aligned(Bool()))

class DftBundle extends Bundle:
  val testMode   = Aligned(Bool())
  val scanEnable = Aligned(Bool())

class BootStrapBundle(parameter: DitDahE1Parameter) extends Bundle:
  val resetVector  = Aligned(UInt(parameter.xlen))
  val resethaltreq = Aligned(Bool())
  val mimpid       = Aligned(UInt(parameter.xlen))
  val jtagIdcode   = Option.when(parameter.enableJtag)(Aligned(UInt(32)))

class NmiBundle(parameter: DitDahE1Parameter) extends Bundle:
  val nmi       = Aligned(Bool())
  val nmiVector = Aligned(UInt(parameter.xlen))

class DitDahE1IO(parameter: DitDahE1Parameter) extends HWBundle(parameter):
  val clock       = Flipped(new ClockBundle)
  val aonClock    = Option.when(parameter.enableAonClock)(Flipped(new ClockBundle))
  val reset       = Flipped(new ResetBundle)
  val warmReset   = Option.when(parameter.enableWarmReset)(Flipped(new ResetBundle))
  val axi         = Aligned(new Axi4LiteBundle(parameter.xlen, parameter.xlen))
  val msip        = Flipped(new IrqLinesBundle(1))
  val mtip        = Flipped(new IrqLinesBundle(1))
  val meip        = Flipped(new IrqLinesBundle(1))
  val nmi         = Option.when(parameter.enableNmi)(Flipped(new NmiBundle(parameter)))
  val status      = Aligned(new StatusBundle(parameter))
  val jtag        = Option.when(parameter.enableJtag)(Flipped(new JtagBundle))
  val systemReset = Option.when(parameter.enableJtag)(Aligned(new ResetBundle))
  val dft         = Option.when(parameter.enableDft)(Flipped(new DftBundle))
  val boot        = Option.when(parameter.enableBootStraps)(Flipped(new BootStrapBundle(parameter)))
