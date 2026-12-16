// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.e1

import com.vowstar.ditdah.protocol.*
import java.lang.foreign.Arena
import java.nio.file.{Files, Path}
import me.jiuyang.syntheke.{generator => synGenerator, *}
import me.jiuyang.syntheke.circt.Elaborator
import me.jiuyang.syntheke.zaozi.{zaozi, ZaoziProbeContract}
import me.jiuyang.zaozi.*
import me.jiuyang.zaozi.default.{*, given}
import me.jiuyang.zaozi.reftpe.*
import me.jiuyang.zaozi.valuetpe.*
import org.llvm.mlir.scalalib.capi.ir.{Block, Context}
import upickle.default.{writeJs, Writer}

case class DitDahE1SocClkParam(frequencyHz: Long = 50000000L) extends Parameter
given upickle.default.ReadWriter[DitDahE1SocClkParam] = upickle.default.macroRW
class DitDahE1SocClkLayers(p: DitDahE1SocClkParam) extends LayerInterface(p):
  def layers = Seq.empty
class DitDahE1SocClkProbe(p: DitDahE1SocClkParam) extends DVBundle[DitDahE1SocClkParam, DitDahE1SocClkLayers](p)
class DitDahE1SocClkIO(p: DitDahE1SocClkParam) extends HWBundle(p):
  val in = Flipped(new ClockBundle)
  val a  = Aligned(new ClockBundle)
  val b  = Aligned(new ClockBundle)
@generator
object DitDahE1SocClkDist extends Generator[DitDahE1SocClkParam, DitDahE1SocClkLayers, DitDahE1SocClkIO, DitDahE1SocClkProbe]:
  override def moduleName(p: DitDahE1SocClkParam): String = "DitDahE1SocClkDist"
  def architecture(p: DitDahE1SocClkParam) =
    val io = summon[Interface[DitDahE1SocClkIO]]
    io.a.clock := io.in.clock
    io.b.clock := io.in.clock

case class DitDahE1SocRstParam(activeHigh: Boolean = true, synchronous: Boolean = true) extends Parameter
given upickle.default.ReadWriter[DitDahE1SocRstParam] = upickle.default.macroRW
class DitDahE1SocRstLayers(p: DitDahE1SocRstParam) extends LayerInterface(p):
  def layers = Seq.empty
class DitDahE1SocRstProbe(p: DitDahE1SocRstParam) extends DVBundle[DitDahE1SocRstParam, DitDahE1SocRstLayers](p)
class DitDahE1SocRstIO(p: DitDahE1SocRstParam) extends HWBundle(p):
  val in = Flipped(new ResetBundle)
  val a  = Aligned(new ResetBundle)
  val b  = Aligned(new ResetBundle)
@generator
object DitDahE1SocRstDist extends Generator[DitDahE1SocRstParam, DitDahE1SocRstLayers, DitDahE1SocRstIO, DitDahE1SocRstProbe]:
  override def moduleName(p: DitDahE1SocRstParam): String = "DitDahE1SocRstDist"
  def architecture(p: DitDahE1SocRstParam) =
    val io = summon[Interface[DitDahE1SocRstIO]]
    io.a.reset := io.in.reset
    io.b.reset := io.in.reset

case class DitDahE1AxiLiteRouterParameter(
    addressBits: Int = 32,
    dataBits: Int = 32,
    sramBase: Long = 0x00000000L,
    sramSize: Long = 0x00040000L,
    mmioBase: Long = 0x10000000L,
    mmioSize: Long = 0x00001000L,
    enableFormalLayers: Boolean = false
) extends Parameter:
  require(addressBits == 32, s"AXI4-Lite router requires 32-bit address bus, got $addressBits")
  require(dataBits == 32, s"AXI4-Lite router requires 32-bit data bus, got $dataBits")
  require(sramSize > 0L && mmioSize > 0L, "AXI4-Lite router region sizes must be positive")
  private val sramEnd = BigInt(sramBase) + BigInt(sramSize)
  private val mmioEnd = BigInt(mmioBase) + BigInt(mmioSize)
  private val limit = BigInt(1) << addressBits
  require(
    sramBase >= 0L && sramEnd <= limit && mmioBase >= 0L && mmioEnd <= limit,
    "AXI4-Lite router regions must fit in 32-bit address space"
  )
  require(
    sramEnd <= BigInt(mmioBase) || mmioEnd <= BigInt(sramBase),
    "AXI4-Lite router regions must not overlap"
  )

given upickle.default.ReadWriter[DitDahE1AxiLiteRouterParameter] = upickle.default.macroRW

class DitDahE1AxiLiteRouterLayers(parameter: DitDahE1AxiLiteRouterParameter)
    extends LayerInterface(parameter):
  def layers =
    if parameter.enableFormalLayers then Seq(DitDahE1LayerSchema.formalLayer) else Seq.empty

class DitDahE1AxiLiteRouterProbe(parameter: DitDahE1AxiLiteRouterParameter)
    extends DVBundle[DitDahE1AxiLiteRouterParameter, DitDahE1AxiLiteRouterLayers](parameter)

class DitDahE1AxiLiteRouterIO(parameter: DitDahE1AxiLiteRouterParameter)
    extends HWBundle(parameter):
  val clock  = Flipped(new ClockBundle)
  val reset  = Flipped(new ResetBundle)
  val master = Flipped(new Axi4LiteBundle(parameter.addressBits, parameter.dataBits))
  val sram   = Aligned(new Axi4LiteBundle(parameter.addressBits, parameter.dataBits))
  val mmio   = Aligned(new Axi4LiteBundle(parameter.addressBits, parameter.dataBits))

@generator
object DitDahE1AxiLiteRouter
    extends Generator[
      DitDahE1AxiLiteRouterParameter,
      DitDahE1AxiLiteRouterLayers,
      DitDahE1AxiLiteRouterIO,
      DitDahE1AxiLiteRouterProbe
    ]:
  override def moduleName(parameter: DitDahE1AxiLiteRouterParameter): String =
    "DitDahE1AxiLiteRouter"

  private def inRegion(addr: Referable[UInt], base: Long, size: Long)(using
      Arena, Context, Block, InstanceContext,
      sourcecode.File, sourcecode.Line, sourcecode.Name.Machine
  ): Referable[Bool] =
    val end = BigInt(base) + BigInt(size)
    val loOk = if base == 0L then true.B else addr >= BigInt(base).U(32)
    val hiOk = if end >= (BigInt(1) << 32) then true.B else addr < end.U(32)
    loOk & hiOk

  def architecture(parameter: DitDahE1AxiLiteRouterParameter) =
    val io = summon[Interface[DitDahE1AxiLiteRouterIO]]
    given ClockScope = ClockScope.posedge(io.clock.clock)
    given ResetScope = ResetScope.syncActiveHigh(io.reset.reset)

    val m = io.master
    val s0 = io.sram
    val s1 = io.mmio

    // Read path: single-outstanding AR -> R with DECERR responder on unmapped addresses.
    val rBusy = RegInit(false.B)
    val rSel = RegInit(false.B) // false = sram, true = mmio
    val rDecerr = RegInit(false.B)

    val arHitSram = inRegion(m.ar.bits.addr, parameter.sramBase, parameter.sramSize)
    val arHitMmio = inRegion(m.ar.bits.addr, parameter.mmioBase, parameter.mmioSize)
    val arAnyHit = arHitSram | arHitMmio

    s0.ar.valid := !rBusy & m.ar.valid & arHitSram
    s0.ar.bits.addr := s0.ar.valid.?(m.ar.bits.addr, 0.U(32))
    s0.ar.bits.prot := s0.ar.valid.?(m.ar.bits.prot, 0.U(3))

    s1.ar.valid := !rBusy & m.ar.valid & arHitMmio
    s1.ar.bits.addr := s1.ar.valid.?(m.ar.bits.addr, 0.U(32))
    s1.ar.bits.prot := s1.ar.valid.?(m.ar.bits.prot, 0.U(3))

    m.ar.ready := !rBusy & (
      (arHitSram & s0.ar.ready) |
        (arHitMmio & s1.ar.ready) |
        !arAnyHit
    )

    m.r.valid := rBusy & (rDecerr | rSel.?(s1.r.valid, s0.r.valid))
    m.r.bits.data := (rBusy & !rDecerr).?(rSel.?(s1.r.bits.data, s0.r.bits.data), 0.U(32))
    m.r.bits.resp := rBusy.?(rDecerr.?(3.U(2), rSel.?(s1.r.bits.resp, s0.r.bits.resp)), 0.U(2))
    s0.r.ready := rBusy & !rDecerr & !rSel & m.r.ready
    s1.r.ready := rBusy & !rDecerr & rSel & m.r.ready

    when(!rBusy & m.ar.valid & m.ar.ready) {
      rBusy := true.B
      rSel := arHitMmio
      rDecerr := !arAnyHit
    }
    when(rBusy & m.r.valid & m.r.ready) {
      rBusy := false.B
      rDecerr := false.B
    }

    // Write path: track AW and W independently so slaves may wait for AWVALID && WVALID.
    val wAwDone = RegInit(false.B)
    val wWDone  = RegInit(false.B)
    val wSel    = RegInit(false.B) // false = sram, true = mmio
    val wDecerr = RegInit(false.B)
    val wActive = wAwDone | wWDone
    val wIdle   = !wAwDone & !wWDone
    val wWaitB  = wAwDone & wWDone

    val awHitSram = inRegion(m.aw.bits.addr, parameter.sramBase, parameter.sramSize)
    val awHitMmio = inRegion(m.aw.bits.addr, parameter.mmioBase, parameter.mmioSize)
    val awAnyHit  = awHitSram | awHitMmio

    val wTargetSram   = wActive.?(!wDecerr & !wSel, m.aw.valid & awHitSram)
    val wTargetMmio   = wActive.?(!wDecerr & wSel, m.aw.valid & awHitMmio)
    val wTargetDecerr = wActive.?(wDecerr, m.aw.valid & !awAnyHit)

    s0.aw.valid := !wAwDone & m.aw.valid & wTargetSram & awHitSram
    s0.aw.bits.addr := s0.aw.valid.?(m.aw.bits.addr, 0.U(32))
    s0.aw.bits.prot := s0.aw.valid.?(m.aw.bits.prot, 0.U(3))

    s1.aw.valid := !wAwDone & m.aw.valid & wTargetMmio & awHitMmio
    s1.aw.bits.addr := s1.aw.valid.?(m.aw.bits.addr, 0.U(32))
    s1.aw.bits.prot := s1.aw.valid.?(m.aw.bits.prot, 0.U(3))

    m.aw.ready := !wAwDone & (
      (wTargetSram & awHitSram & s0.aw.ready) |
        (wTargetMmio & awHitMmio & s1.aw.ready) |
        wTargetDecerr
    )

    s0.w.valid := !wWDone & m.w.valid & wTargetSram
    s0.w.bits.data := s0.w.valid.?(m.w.bits.data, 0.U(32))
    s0.w.bits.strb := s0.w.valid.?(m.w.bits.strb, 0.U(4))

    s1.w.valid := !wWDone & m.w.valid & wTargetMmio
    s1.w.bits.data := s1.w.valid.?(m.w.bits.data, 0.U(32))
    s1.w.bits.strb := s1.w.valid.?(m.w.bits.strb, 0.U(4))

    m.w.ready := !wWDone & (
      (wTargetSram & s0.w.ready) |
        (wTargetMmio & s1.w.ready) |
        wTargetDecerr
    )

    m.b.valid := wWaitB & (wDecerr | wSel.?(s1.b.valid, s0.b.valid))
    m.b.bits.resp := wWaitB.?(wDecerr.?(3.U(2), wSel.?(s1.b.bits.resp, s0.b.bits.resp)), 0.U(2))
    s0.b.ready := wWaitB & !wDecerr & !wSel & m.b.ready
    s1.b.ready := wWaitB & !wDecerr & wSel & m.b.ready

    val mAwFire = m.aw.valid & m.aw.ready
    val mWFire  = m.w.valid & m.w.ready
    when(wIdle & (mAwFire | mWFire)) {
      wSel := awHitMmio
      wDecerr := !awAnyHit
    }
    when(mAwFire) {
      wAwDone := true.B
    }
    when(mWFire) {
      wWDone := true.B
    }
    when(wWaitB & m.b.valid & m.b.ready) {
      wAwDone := false.B
      wWDone := false.B
      wDecerr := false.B
    }

    DitDahE1Formal.assumeEnabled(parameter.enableFormalLayers):
      DitDahE1Formal.assumeDecoupledStable(
        m.ar.valid, m.ar.ready, m.ar.bits.addr.asBits ## m.ar.bits.prot.asBits, 35,
        "router_assume_master_ar_stable"
      )
      DitDahE1Formal.assumeDecoupledStable(
        m.aw.valid, m.aw.ready, m.aw.bits.addr.asBits ## m.aw.bits.prot.asBits, 35,
        "router_assume_master_aw_stable"
      )
      DitDahE1Formal.assumeDecoupledStable(
        m.w.valid, m.w.ready, m.w.bits.data.asBits ## m.w.bits.strb.asBits, 36,
        "router_assume_master_w_stable"
      )
      for (name, slv) <- Seq(("sram", s0), ("mmio", s1)) do
        DitDahE1Formal.assumeDecoupledStable(
          slv.r.valid, slv.r.ready, slv.r.bits.data.asBits ## slv.r.bits.resp.asBits, 34,
          s"router_assume_${name}_r_stable"
        )
        DitDahE1Formal.assumeDecoupledStable(
          slv.b.valid, slv.b.ready, slv.b.bits.resp.asBits, 2,
          s"router_assume_${name}_b_stable"
        )

    DitDahE1Formal.safetyEnabled(parameter.enableFormalLayers):
      val prevReset = RegInit(true.B)
      prevReset := false.B
      DitDahE1Formal.assertActive(
        !prevReset | (
          !m.r.valid & !m.b.valid & !rBusy & wIdle
        ),
        "router_reset_valid_low"
      )
      DitDahE1Formal.assertActive(!wWaitB | (!s0.aw.valid & !s1.aw.valid & !s0.w.valid & !s1.w.valid), "router_waitb_blocks_aw_w")

      // One-hot decode across slave ports.
      DitDahE1Formal.assertActive(!(s0.ar.valid & s1.ar.valid), "router_ar_sel_onehot0")
      DitDahE1Formal.assertActive(!(s0.aw.valid & s1.aw.valid), "router_aw_sel_onehot0")
      DitDahE1Formal.assertActive(!(s0.w.valid & s1.w.valid), "router_w_sel_onehot0")
      DitDahE1Formal.assertActive(!(s0.r.ready & s1.r.ready), "router_r_ready_onehot0")
      DitDahE1Formal.assertActive(!(s0.b.ready & s1.b.ready), "router_b_ready_onehot0")
      DitDahE1Formal.assertActive(
        !(!rBusy & m.ar.valid & arAnyHit) | (s0.ar.valid ^ s1.ar.valid),
        "router_mapped_ar_selects_one"
      )
      DitDahE1Formal.assertActive(
        !(wIdle & m.aw.valid & awAnyHit) | (s0.aw.valid ^ s1.aw.valid),
        "router_mapped_aw_selects_one"
      )

      // Address range legality & DECERR routing on unmapped addresses.
      DitDahE1Formal.assertActive(
        !s0.ar.valid | inRegion(s0.ar.bits.addr, parameter.sramBase, parameter.sramSize),
        "router_sram_ar_range_legal"
      )
      DitDahE1Formal.assertActive(
        !s1.ar.valid | inRegion(s1.ar.bits.addr, parameter.mmioBase, parameter.mmioSize),
        "router_mmio_ar_range_legal"
      )
      DitDahE1Formal.assertActive(
        !s0.aw.valid | inRegion(s0.aw.bits.addr, parameter.sramBase, parameter.sramSize),
        "router_sram_aw_range_legal"
      )
      DitDahE1Formal.assertActive(
        !s1.aw.valid | inRegion(s1.aw.bits.addr, parameter.mmioBase, parameter.mmioSize),
        "router_mmio_aw_range_legal"
      )
      DitDahE1Formal.assertActive(
        !(!rBusy & m.ar.valid & !arAnyHit) | (!s0.ar.valid & !s1.ar.valid),
        "router_unmapped_ar_blocks_slaves"
      )
      DitDahE1Formal.assertActive(
        !(wIdle & m.aw.valid & !awAnyHit) | (!s0.aw.valid & !s1.aw.valid & !s0.w.valid & !s1.w.valid),
        "router_unmapped_aw_blocks_slaves"
      )
      DitDahE1Formal.assertActive(
        !(rBusy & rDecerr) | (m.r.valid & (m.r.bits.resp === 3.U(2)) & !s0.r.ready & !s1.r.ready),
        "router_unmapped_r_decerr"
      )
      DitDahE1Formal.assertActive(
        !(wWaitB & wDecerr) | (m.b.valid & (m.b.bits.resp === 3.U(2)) & !s0.b.ready & !s1.b.ready),
        "router_unmapped_b_decerr"
      )

      // AW/W/B/AR/R handshake stability on every router output channel.
      DitDahE1Formal.assertDecoupledStable(
        m.r.valid, m.r.ready, m.r.bits.data.asBits ## m.r.bits.resp.asBits, 34,
        "router_master_r_stable"
      )
      DitDahE1Formal.assertDecoupledStable(
        m.b.valid, m.b.ready, m.b.bits.resp.asBits, 2,
        "router_master_b_stable"
      )
      for (name, slv) <- Seq(("sram", s0), ("mmio", s1)) do
        DitDahE1Formal.assertDecoupledStable(
          slv.ar.valid, slv.ar.ready, slv.ar.bits.addr.asBits ## slv.ar.bits.prot.asBits, 35,
          s"router_${name}_ar_stable"
        )
        DitDahE1Formal.assertDecoupledStable(
          slv.aw.valid, slv.aw.ready, slv.aw.bits.addr.asBits ## slv.aw.bits.prot.asBits, 35,
          s"router_${name}_aw_stable"
        )
        DitDahE1Formal.assertDecoupledStable(
          slv.w.valid, slv.w.ready, slv.w.bits.data.asBits ## slv.w.bits.strb.asBits, 36,
          s"router_${name}_w_stable"
        )

    DitDahE1Formal.coverEnabled(parameter.enableFormalLayers):
      DitDahE1Formal.coverActive(s0.ar.valid & s0.ar.ready, "router_cover_read_sram")
      DitDahE1Formal.coverActive(s1.ar.valid & s1.ar.ready, "router_cover_read_mmio")
      DitDahE1Formal.coverActive(rBusy & rDecerr & m.r.valid & m.r.ready, "router_cover_read_decerr")
      DitDahE1Formal.coverActive(s0.b.valid & s0.b.ready, "router_cover_write_sram")
      DitDahE1Formal.coverActive(s1.b.valid & s1.b.ready, "router_cover_write_mmio")
      DitDahE1Formal.coverActive(wWaitB & wDecerr & m.b.valid & m.b.ready, "router_cover_write_decerr")
      DitDahE1Formal.coverActive(s0.ar.valid & !s0.ar.ready, "router_cover_sram_ar_stalled")
      DitDahE1Formal.coverActive(s1.aw.valid & !s1.aw.ready, "router_cover_mmio_aw_stalled")
      DitDahE1Formal.coverActive(s0.aw.valid & s0.w.valid & s0.aw.ready & s0.w.ready, "router_cover_concurrent_aw_w_sram")
      DitDahE1Formal.coverActive(!wAwDone & wWDone & s0.aw.valid & s0.aw.ready, "router_cover_w_before_aw_sram")
      DitDahE1Formal.coverActive(s1.aw.valid & s1.w.valid & s1.aw.ready & s1.w.ready, "router_cover_concurrent_aw_w_mmio")

object StatusProtocol extends Protocol:
  type ClockRef = DomainRef[ClockDomain.type]
  final case class Shape(extended: Boolean = false) derives Writer
  final case class Facts(clock: ClockRef) derives Writer

  type Down = Endpoint[Shape, Facts]
  type Up   = Endpoint[Shape, Facts]
  type Edge = Shape

  def negotiate(down: Down, up: Up, check: Protocol.Check): Edge =
    check(down.params == up.params, s"status shape mismatch: ${down.params} vs ${up.params}")
    for d <- down.facts; u <- up.facts do
      check(
        for _ <- d.clock.properties; _ <- u.clock.properties yield d.clock == u.clock,
        s"status clock domain mismatch: ${d.clock} vs ${u.clock}"
      )
    down.params

  override def mapDomains(down: Down, up: Up, edge: Edge)(f: DomainMap): (Down, Up, Edge) =
    (down.map(identity, x => Facts(f(x.clock))), up.map(identity, x => Facts(f(x.clock))), edge)

  def portType(edge: Edge): ProtocolInterface.Bundle =
    val base = Vector(
      ProtocolInterface.Field("trap", ProtocolInterface.Bool),
      ProtocolInterface.Field("busy", ProtocolInterface.Bool),
      ProtocolInterface.Field("sleep", ProtocolInterface.Bool),
      ProtocolInterface.Field("irqPending", ProtocolInterface.Bool)
    )
    val ext =
      if edge.extended then
        Vector(
          ProtocolInterface.Field("halted", ProtocolInterface.Bool),
          ProtocolInterface.Field("lockup", ProtocolInterface.Bool),
          ProtocolInterface.Field("debugWake", ProtocolInterface.Bool)
        )
      else Vector.empty
    ProtocolInterface.Bundle(base ++ ext)

final case class DitDahE1SynthekeSocConfig(
  moduleName: String = "DitDahE1SynthekeSoc",
  cpu: DitDahE1Parameter = DitDahE1SynthekeSoc.standardParameter,
  clockHz: Long = 50000000L,
  jtagTckHz: Long = 5000000L,
  memRegions: Vector[AddressRange] = Vector(
    AddressRange("sram", BigInt("00000000", 16), BigInt("00040000", 16))
  ),
  memBoundaryDataBits: Option[Int] = None,
  memSeparateClockHz: Option[Long] = None,
  msipTrigger: IrqTrigger = IrqTrigger.LevelHigh,
  mtipTrigger: IrqTrigger = IrqTrigger.LevelHigh,
  meipTrigger: IrqTrigger = IrqTrigger.LevelHigh,
  jtagControllerIrLength: Int = 5,
  publishTraceProbe: Boolean = false
)

final case class DitDahE1SynthekeSocPorts(
  clock: InwardBoundary[ClockProtocol.type],
  reset: InwardBoundary[ResetProtocol.type],
  axi: OutwardBoundary[Axi4LiteProtocol.type],
  msip: InwardBoundary[InterruptProtocol.type],
  mtip: InwardBoundary[InterruptProtocol.type],
  meip: InwardBoundary[InterruptProtocol.type],
  status: OutwardBoundary[StatusProtocol.type],
  jtag: Vector[InwardBoundary[JtagProtocol.type]],
  systemReset: Vector[OutwardBoundary[ResetProtocol.type]] = Vector.empty
)

final case class DitDahE1SynthekeRoutedSocPorts(
  clock: InwardBoundary[ClockProtocol.type],
  reset: InwardBoundary[ResetProtocol.type],
  sram: OutwardBoundary[Axi4LiteProtocol.type],
  mmio: OutwardBoundary[Axi4LiteProtocol.type],
  msip: InwardBoundary[InterruptProtocol.type],
  mtip: InwardBoundary[InterruptProtocol.type],
  meip: InwardBoundary[InterruptProtocol.type],
  status: OutwardBoundary[StatusProtocol.type]
)

object DitDahE1SynthekeSoc:
  val minimalParameter: DitDahE1Parameter = DitDahE1Parameter(
    enableC = false,
    enableZba = false,
    enableZmmul = false,
    enableZifencei = false,
    multiplyBitsPerCycle = 1,
    fastSmallMultiply = false,
    isolateMultiplyOperands = false,
    prefetchWindowBits = 0
  )

  val standardParameter: DitDahE1Parameter = minimalParameter.copy(
    enableZba = true,
    enableZmmul = true,
    multiplyBitsPerCycle = 4,
    fastSmallMultiply = true,
    isolateMultiplyOperands = true,
    prefetchWindowBits = 16
  )

  val traceValidContract: ZaoziProbeContract[Bool] = ZaoziProbeContract[Bool]()

  val cpuDef: GeneratorDefinition[DitDahE1Parameter] = zaozi(DitDahE1Module)
  val routerDef: GeneratorDefinition[DitDahE1AxiLiteRouterParameter] = zaozi(DitDahE1AxiLiteRouter)
  val clkDistDef: GeneratorDefinition[DitDahE1SocClkParam] = zaozi(DitDahE1SocClkDist)
  val rstDistDef: GeneratorDefinition[DitDahE1SocRstParam] = zaozi(DitDahE1SocRstDist)

  def buildRouted(
    cfg: DitDahE1SynthekeSocConfig,
    routerParam: DitDahE1AxiLiteRouterParameter
  ): Wrapper[DitDahE1SynthekeRoutedSocPorts] =
    wrapper(cfg.moduleName) {
      val sysClk = ClockDomain.Properties(frequencyHz = cfg.clockHz).declare
      val sysRst = ResetDomain.Properties(activeHigh = true, synchronous = true, clock = sysClk).declare
      val rstShape = ResetProtocol.Shape(activeHigh = true, synchronous = true)
      val axiShape = Axi4LiteProtocol.Shape(addressBits = cfg.cpu.xlen, dataBits = cfg.cpu.xlen)
      val sramRegion = Vector(AddressRange("sram", BigInt(routerParam.sramBase), BigInt(routerParam.sramSize)))
      val mmioRegion = Vector(AddressRange("mmio", BigInt(routerParam.mmioBase), BigInt(routerParam.mmioSize)))

      val clkDist = synGenerator(clkDistDef) {
        val in = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val a  = outward(ClockProtocol).derive(in)(Right(_))
        val b  = outward(ClockProtocol).derive(in)(Right(_))
        parameters { edge => edge(in).frequencyHz.toRight("missing clock").map(DitDahE1SocClkParam(_)) }
        (in = in, a = a, b = b)
      }
      val rstDist = synGenerator(rstDistDef) {
        val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val a  = outward(ResetProtocol).derive(in)(Right(_))
        val b  = outward(ResetProtocol).derive(in)(Right(_))
        parameters { edge => val r = edge(in); Right(DitDahE1SocRstParam(r.activeHigh, r.synchronous)) }
        (in = in, a = a, b = b)
      }

      val cpu = synGenerator(cpuDef) {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = outward(Axi4LiteProtocol).fixed(Endpoint(axiShape, Axi4LiteProtocol.MasterFacts(sysClk, sysRst)))
        val msip = inward(InterruptProtocol).fixed(
          Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh)))
        )
        val mtip = inward(InterruptProtocol).fixed(
          Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh)))
        )
        val meip = inward(InterruptProtocol).fixed(
          Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh)))
        )
        val status = outward(StatusProtocol).fixed(
          Endpoint(StatusProtocol.Shape(cfg.cpu.hasExtendedStatus), StatusProtocol.Facts(sysClk))
        )
        parameters { _ => Right(cfg.cpu) }
        (clock = clock, reset = reset, axi = axi, msip = msip, mtip = mtip, meip = meip, status = status)
      }

      val router = synGenerator(routerDef) {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val master = inward(Axi4LiteProtocol).fixed(
          Endpoint(axiShape, Axi4LiteProtocol.SlaveFacts(sysClk, sysRst, sramRegion ++ mmioRegion))
        )
        val sram = outward(Axi4LiteProtocol).fixed(Endpoint(axiShape, Axi4LiteProtocol.MasterFacts(sysClk, sysRst)))
        val mmio = outward(Axi4LiteProtocol).fixed(Endpoint(axiShape, Axi4LiteProtocol.MasterFacts(sysClk, sysRst)))
        parameters { _ => Right(routerParam) }
        (clock = clock, reset = reset, master = master, sram = sram, mmio = mmio)
      }

      cpu.clock     <-- clkDist.a
      router.clock  <-- clkDist.b
      cpu.reset     <-- rstDist.a
      router.reset  <-- rstDist.b
      router.master <-- cpu.axi

      val clockBoundary = clkDist.in.boundary(Endpoint((), sysClk))(using name = "clock")
      val resetBoundary = rstDist.in.boundary(Endpoint(rstShape, sysRst))(using name = "reset")

      val sramBoundary = router.sram.boundary(
        Endpoint(axiShape, Axi4LiteProtocol.SlaveFacts(sysClk, sysRst, sramRegion))
      )(using name = "sram")
      val mmioBoundary = router.mmio.boundary(
        Endpoint(axiShape, Axi4LiteProtocol.SlaveFacts(sysClk, sysRst, mmioRegion))
      )(using name = "mmio")
      val msipBoundary = cpu.msip.boundary(
        Endpoint(1, InterruptProtocol.SourceFacts(sysClk, sysRst, trigger = cfg.msipTrigger))
      )(using name = "msip")
      val mtipBoundary = cpu.mtip.boundary(
        Endpoint(1, InterruptProtocol.SourceFacts(sysClk, sysRst, trigger = cfg.mtipTrigger))
      )(using name = "mtip")
      val meipBoundary = cpu.meip.boundary(
        Endpoint(1, InterruptProtocol.SourceFacts(sysClk, sysRst, trigger = cfg.meipTrigger))
      )(using name = "meip")
      val statusBoundary = cpu.status.boundary(
        Endpoint(StatusProtocol.Shape(cfg.cpu.hasExtendedStatus), StatusProtocol.Facts(sysClk))
      )(using name = "status")

      DitDahE1SynthekeRoutedSocPorts(
        clock = clockBoundary,
        reset = resetBoundary,
        sram = sramBoundary,
        mmio = mmioBoundary,
        msip = msipBoundary,
        mtip = mtipBoundary,
        meip = meipBoundary,
        status = statusBoundary
      )
    }

  def build(cfg: DitDahE1SynthekeSocConfig): Wrapper[DitDahE1SynthekeSocPorts] =
    wrapper(cfg.moduleName) {
      val sysClk = ClockDomain.Properties(frequencyHz = cfg.clockHz).declare
      val sysRst = ResetDomain.Properties(activeHigh = true, synchronous = true, clock = sysClk).declare
      val memClkOpt = cfg.memSeparateClockHz.map(hz => ClockDomain.Properties(frequencyHz = hz).declare)
      val memRstOpt = memClkOpt.map(c => ResetDomain.Properties(activeHigh = true, synchronous = true, clock = c).declare)
      val memClk: DomainRef[ClockDomain.type] = memClkOpt.getOrElse(sysClk)
      val memRst: DomainRef[ResetDomain.type] = memRstOpt.getOrElse(sysRst)
      val jtagClkOpt = Option.when(cfg.cpu.enableJtag)(ClockDomain.Properties(frequencyHz = cfg.jtagTckHz).declare)

      val rstShape = ResetProtocol.Shape(activeHigh = true, synchronous = true)
      val axiShape = Axi4LiteProtocol.Shape(addressBits = cfg.cpu.xlen, dataBits = cfg.cpu.xlen)
      val memAxiShape = axiShape.copy(dataBits = cfg.memBoundaryDataBits.getOrElse(axiShape.dataBits))

      val cpu = synGenerator(cpuDef) {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = outward(Axi4LiteProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(axiShape, Axi4LiteProtocol.MasterFacts(cf, rf)))
            case _ => Left("DitDahE1 AXI4-Lite master requires bound clock and reset domains")
        }
        val msip = inward(InterruptProtocol).fixed(
          Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh)))
        )
        val mtip = inward(InterruptProtocol).fixed(
          Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh)))
        )
        val meip = inward(InterruptProtocol).fixed(
          Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh)))
        )
        val status = outward(StatusProtocol).derive(clock) { c =>
          c.facts.toRight("DitDahE1 status requires bound clock domain")
            .map(cf => Endpoint(StatusProtocol.Shape(cfg.cpu.hasExtendedStatus), StatusProtocol.Facts(cf)))
        }
        val jtag = jtagClkOpt.map { jClk =>
          inward(JtagProtocol).fixed(
            Endpoint(
              JtagProtocol.Shape(irLength = 5),
              JtagProtocol.TargetFacts(jClk, cfg.cpu.jtagIdcode, maxTckHz = Some(cfg.clockHz / 4L))
            )
          )
        }
        val systemReset = Option.when(cfg.cpu.enableJtag) {
          outward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        }
        if cfg.publishTraceProbe then
          probe("traceValid", traceValidContract.from(DitDahE1Module)((_, dv) => Some(dv.trace_valid)))

        parameters { edge =>
          for
            _ <- edge(clock).frequencyHz.toRight("DitDahE1 requires bound clock frequency")
            r = edge(reset)
            _ <- Either.cond(r.activeHigh && r.synchronous, (), s"DitDahE1 requires active-high synchronous reset, got $r")
            a = edge(axi)
            _ <- Either.cond(a.addressBits == cfg.cpu.xlen, (), s"DitDahE1 requires ${cfg.cpu.xlen}-bit address bus, got ${a.addressBits}")
            _ <- Either.cond(a.dataBits == cfg.cpu.xlen, (), s"DitDahE1 requires ${cfg.cpu.xlen}-bit data bus, got ${a.dataBits}")
          yield cfg.cpu
        }
        (
          clock = clock,
          reset = reset,
          axi = axi,
          msip = msip,
          mtip = mtip,
          meip = meip,
          status = status,
          jtag = jtag,
          systemReset = systemReset
        )
      }

      val clockBoundary = cpu.clock.boundary(Endpoint((), sysClk))(using name = "clock")
      val resetBoundary = cpu.reset.boundary(Endpoint(rstShape, sysRst))(using name = "reset")
      val axiBoundary = cpu.axi.boundary(
        Endpoint(memAxiShape, Axi4LiteProtocol.SlaveFacts(memClk, memRst, cfg.memRegions))
      )(using name = "axi")
      val msipBoundary = cpu.msip.boundary(
        Endpoint(1, InterruptProtocol.SourceFacts(sysClk, sysRst, trigger = cfg.msipTrigger))
      )(using name = "msip")
      val mtipBoundary = cpu.mtip.boundary(
        Endpoint(1, InterruptProtocol.SourceFacts(sysClk, sysRst, trigger = cfg.mtipTrigger))
      )(using name = "mtip")
      val meipBoundary = cpu.meip.boundary(
        Endpoint(1, InterruptProtocol.SourceFacts(sysClk, sysRst, trigger = cfg.meipTrigger))
      )(using name = "meip")
      val statusBoundary = cpu.status.boundary(
        Endpoint(StatusProtocol.Shape(cfg.cpu.hasExtendedStatus), StatusProtocol.Facts(sysClk))
      )(using name = "status")
      val jtagBoundaries = (cpu.jtag, jtagClkOpt) match
        case (Some(jPort), Some(jClk)) =>
          Vector(
            jPort.boundary(
              Endpoint(JtagProtocol.Shape(irLength = cfg.jtagControllerIrLength), JtagProtocol.ControllerFacts(jClk))
            )(using name = "jtag")
          )
        case _ => Vector.empty
      val systemResetBoundaries = cpu.systemReset match
        case Some(srPort) =>
          Vector(srPort.boundary(Endpoint(rstShape, sysRst))(using name = "systemReset"))
        case None => Vector.empty

      DitDahE1SynthekeSocPorts(
        clock = clockBoundary,
        reset = resetBoundary,
        axi = axiBoundary,
        msip = msipBoundary,
        mtip = mtipBoundary,
        meip = meipBoundary,
        status = statusBoundary,
        jtag = jtagBoundaries,
        systemReset = systemResetBoundaries
      )
    }

  def exportSpec(
    cfg: DitDahE1SynthekeSocConfig,
    resolved: ResolvedDesign[DitDahE1SynthekeSocPorts]
  ): ujson.Obj =
    val axiEdge = resolved.edge(_.axi).value
    val publishedProbes = resolved.probes(traceValidContract).map(_.id.toString)
    ujson.Obj(
      "topModule" -> ujson.Str(cfg.moduleName),
      "clockHz"   -> ujson.Num(cfg.clockHz.toDouble),
      "hasJtag"   -> ujson.Bool(resolved.ports.jtag.nonEmpty),
      "axiLite" -> ujson.Obj(
        "addressBits" -> ujson.Num(axiEdge.addressBits),
        "dataBits"    -> ujson.Num(axiEdge.dataBits)
      ),
      "memoryMap"       -> writeJs(axiEdge.regions),
      "publishedProbes" -> ujson.Arr.from(publishedProbes.map(ujson.Str(_))),
      "topology"        -> writeJs(resolved.spec),
      "domains"         -> Export.domains(resolved),
      "edges"           -> ujson.Arr.from(resolved.edges.map(writeJs(_))),
      "plan"            -> Export.plan(resolved),
      "generators"      -> ujson.Arr.from(resolved.generatorModules.map(writeJs(_))),
      "cpuParameter"    -> writeJs(cfg.cpu)
    )

object DitDahE1SynthekeSocMain:
  private def usage(): Nothing =
    throw IllegalArgumentException(
      "Usage: syntheke-ditdah-e1 [--profile standard|jtag|compressed|full|minimal|routed] [--top NAME] " +
        "[--clock-hz HZ] [--jtag-tck-hz HZ] [--mode negotiate|elaborate] [--formal-layers] [--verify-probe-contract] " +
        "[--negative-test axi-width-mismatch|address-overlap|clock-domain-mismatch|irq-trigger-mismatch|jtag-ir-mismatch|jtag-clock-too-fast] " +
        "[--output dir]"
    )

  def main(args: Array[String]): Unit =
    var profile = "standard"
    var topName = "DitDahE1SynthekeSoc"
    var clockHz = 50000000L
    var jtagTckHz = 5000000L
    var mode = "elaborate"
    var negativeTest = Option.empty[String]
    var verifyProbeContract = false
    var enableFormalLayers = false
    var outputDir = Path.of("result", "syntheke")

    var i = 0
    while i < args.length do
      args(i) match
        case "--profile" if i + 1 < args.length =>
          profile = args(i + 1); i += 2
        case "--top" if i + 1 < args.length =>
          topName = args(i + 1); i += 2
        case "--clock-hz" if i + 1 < args.length =>
          clockHz = args(i + 1).toLong; i += 2
        case "--jtag-tck-hz" if i + 1 < args.length =>
          jtagTckHz = args(i + 1).toLong; i += 2
        case "--mode" if i + 1 < args.length =>
          mode = args(i + 1); i += 2
        case "--negative-test" if i + 1 < args.length =>
          negativeTest = Some(args(i + 1)); i += 2
        case "--verify-probe-contract" =>
          verifyProbeContract = true; i += 1
        case "--formal-layers" =>
          enableFormalLayers = true; i += 1
        case "--output" if i + 1 < args.length =>
          outputDir = Path.of(args(i + 1)); i += 2
        case _ => usage()

    val baseCpuParam = profile match
      case "standard"   => DitDahE1SynthekeSoc.standardParameter
      case "jtag"       => DitDahE1SynthekeSoc.standardParameter.copy(enableJtag = true)
      case "compressed" => DitDahE1SynthekeSoc.standardParameter.copy(enableC = true)
      case "full"       => DitDahE1SynthekeSoc.standardParameter.copy(enableC = true, enableZifencei = true, enableJtag = true)
      case "minimal"    => DitDahE1SynthekeSoc.minimalParameter
      case "routed"     => DitDahE1SynthekeSoc.minimalParameter.copy(enableC = true)
      case other        => throw IllegalArgumentException(s"Unknown profile: $other")
    val cpuParam = baseCpuParam.copy(enableFormalLayers = enableFormalLayers)

    val outPath = outputDir.toAbsolutePath.normalize()
    Files.createDirectories(outPath)

    if profile == "routed" then
      val routerParam = DitDahE1AxiLiteRouterParameter(enableFormalLayers = enableFormalLayers)
      val routedCfg = DitDahE1SynthekeSocConfig(
        moduleName = topName,
        cpu = cpuParam,
        clockHz = clockHz,
        jtagTckHz = jtagTckHz,
        memRegions = Vector(
          AddressRange("sram", BigInt(routerParam.sramBase), BigInt(routerParam.sramSize)),
          AddressRange("mmio", BigInt(routerParam.mmioBase), BigInt(routerParam.mmioSize))
        )
      )
      val resolvedRouted = DitDahE1SynthekeSoc.buildRouted(routedCfg, routerParam).negotiate
      require(
        resolvedRouted.pendingConnections.isEmpty,
        s"Unresolved pending connections: ${resolvedRouted.pendingConnections.map(_.checks.mkString("; ")).mkString(", ")}"
      )
      val specJson = ujson.Obj(
        "topModule" -> ujson.Str(routedCfg.moduleName),
        "clockHz" -> ujson.Num(routedCfg.clockHz.toDouble),
        "hasJtag" -> ujson.Bool(false),
        "memoryMap" -> writeJs(routedCfg.memRegions),
        "generators" -> ujson.Arr.from(resolvedRouted.generatorModules.map(writeJs(_))),
        "cpuParameter" -> writeJs(routedCfg.cpu),
        "routerParameter" -> writeJs(routerParam)
      )
      Files.writeString(outPath.resolve("syntheke_spec.json"), ujson.write(specJson, indent = 2) + "\n")
      if mode == "elaborate" then
        val mlirDir = os.Path(outPath.resolve("mlirbc"))
        os.makeDir.all(mlirDir)
        val units = os.dynamicPwd.withValue(mlirDir)(Elaborator.elaborate(Seq(resolvedRouted)))
        println(s"Elaborated ${units.size} Syntheke unit(s) into $outPath")
      else if mode == "negotiate" then
        println(s"Negotiated ${routedCfg.moduleName} into ${outPath.resolve("syntheke_spec.json")}")
      else
        usage()
      return

    val baseCfg = DitDahE1SynthekeSocConfig(
      moduleName = topName,
      cpu = cpuParam,
      clockHz = clockHz,
      jtagTckHz = jtagTckHz,
      publishTraceProbe = verifyProbeContract
    )

    val cfg = negativeTest match
      case None => baseCfg
      case Some("axi-width-mismatch") =>
        baseCfg.copy(memBoundaryDataBits = Some(64))
      case Some("address-overlap") =>
        baseCfg.copy(
          memRegions = Vector(
            AddressRange("sram0", BigInt("00000000", 16), BigInt("00010000", 16)),
            AddressRange("sram1", BigInt("00008000", 16), BigInt("00010000", 16))
          )
        )
      case Some("clock-domain-mismatch") =>
        baseCfg.copy(memSeparateClockHz = Some(25000000L))
      case Some("irq-trigger-mismatch") =>
        baseCfg.copy(meipTrigger = IrqTrigger.EdgeRising)
      case Some("jtag-ir-mismatch") =>
        baseCfg.copy(cpu = baseCfg.cpu.copy(enableJtag = true), jtagControllerIrLength = 4)
      case Some("jtag-clock-too-fast") =>
        baseCfg.copy(cpu = baseCfg.cpu.copy(enableJtag = true), jtagTckHz = clockHz)
      case Some(other) =>
        throw IllegalArgumentException(s"Unknown negative test: $other")

    val resolved = DitDahE1SynthekeSoc.build(cfg).negotiate
    require(
      resolved.pendingConnections.isEmpty,
      s"Unresolved pending connections: ${resolved.pendingConnections.map(_.checks.mkString("; ")).mkString(", ")}"
    )

    if verifyProbeContract then
      val probeDecl = DitDahE1SynthekeSoc.cpuDef.probeDeclaration(cfg.cpu)
      require(probeDecl.ports.exists(_.name == "trace_valid"), "DitDahE1Probe missing trace_valid probe port")
      val published = resolved.probes(DitDahE1SynthekeSoc.traceValidContract)
      require(
        published.map(_.id.toString) == Vector("cpu#traceValid"),
        s"Expected published probe cpu#traceValid, got ${published.map(_.id.toString)}"
      )

    val specJson = DitDahE1SynthekeSoc.exportSpec(cfg, resolved)
    Files.writeString(outPath.resolve("syntheke_spec.json"), ujson.write(specJson, indent = 2) + "\n")

    if mode == "elaborate" then
      val mlirDir = os.Path(outPath.resolve("mlirbc"))
      os.makeDir.all(mlirDir)
      val units = os.dynamicPwd.withValue(mlirDir)(Elaborator.elaborate(Seq(resolved)))
      println(s"Elaborated ${units.size} Syntheke unit(s) into $outPath")
    else if mode == "negotiate" then
      println(s"Negotiated ${cfg.moduleName} into ${outPath.resolve("syntheke_spec.json")}")
    else
      usage()
