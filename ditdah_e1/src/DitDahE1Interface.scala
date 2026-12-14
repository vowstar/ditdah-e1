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

class StatusBundle extends Bundle:
  val trap       = Aligned(Bool())
  val busy       = Aligned(Bool())
  val sleep      = Aligned(Bool())
  val irqPending = Aligned(Bool())

class DitDahE1IO(parameter: DitDahE1Parameter) extends HWBundle(parameter):
  val clock  = Flipped(new ClockBundle)
  val reset  = Flipped(new ResetBundle)
  val axi    = Aligned(new Axi4LiteBundle(parameter.xlen, parameter.xlen))
  val msip   = Flipped(new IrqLinesBundle(1))
  val mtip   = Flipped(new IrqLinesBundle(1))
  val meip   = Flipped(new IrqLinesBundle(1))
  val status = Aligned(new StatusBundle)
  val jtag   = Option.when(parameter.enableJtag)(Flipped(new JtagBundle))
