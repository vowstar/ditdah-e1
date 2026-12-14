// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.e1

import com.vowstar.ditdah.protocol.*
import java.nio.file.{Files, Path}
import me.jiuyang.syntheke.*
import me.jiuyang.syntheke.circt.Elaborator
import me.jiuyang.syntheke.zaozi.{zaozi, ZaoziProbeContract}
import me.jiuyang.zaozi.valuetpe.Bool
import upickle.default.{writeJs, Writer}

object StatusProtocol extends Protocol:
  type ClockRef = DomainRef[ClockDomain.type]
  final case class Facts(clock: ClockRef) derives Writer

  type Down = Endpoint[Unit, Facts]
  type Up   = Endpoint[Unit, Facts]
  type Edge = Unit

  def negotiate(down: Down, up: Up, check: Protocol.Check): Edge =
    for d <- down.facts; u <- up.facts do
      check(
        for _ <- d.clock.properties; _ <- u.clock.properties yield d.clock == u.clock,
        s"status clock domain mismatch: ${d.clock} vs ${u.clock}"
      )
    ()

  override def mapDomains(down: Down, up: Up, edge: Edge)(f: DomainMap): (Down, Up, Edge) =
    (down.map(identity, x => Facts(f(x.clock))), up.map(identity, x => Facts(f(x.clock))), edge)

  def portType(edge: Edge): ProtocolInterface.Bundle =
    ProtocolInterface.Bundle(
      Vector(
        ProtocolInterface.Field("trap", ProtocolInterface.Bool),
        ProtocolInterface.Field("busy", ProtocolInterface.Bool),
        ProtocolInterface.Field("sleep", ProtocolInterface.Bool),
        ProtocolInterface.Field("irqPending", ProtocolInterface.Bool)
      )
    )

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
  jtag: Vector[InwardBoundary[JtagProtocol.type]]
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

      val cpu = generator(cpuDef) {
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
            .map(cf => Endpoint((), StatusProtocol.Facts(cf)))
        }
        val jtag = jtagClkOpt.map { jClk =>
          inward(JtagProtocol).fixed(
            Endpoint(
              JtagProtocol.Shape(irLength = 5),
              JtagProtocol.TargetFacts(jClk, cfg.cpu.jtagIdcode, maxTckHz = Some(cfg.clockHz / 4L))
            )
          )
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
          jtag = jtag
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
      val statusBoundary = cpu.status.boundary(Endpoint((), StatusProtocol.Facts(sysClk)))(using name = "status")
      val jtagBoundaries = (cpu.jtag, jtagClkOpt) match
        case (Some(jPort), Some(jClk)) =>
          Vector(
            jPort.boundary(
              Endpoint(JtagProtocol.Shape(irLength = cfg.jtagControllerIrLength), JtagProtocol.ControllerFacts(jClk))
            )(using name = "jtag")
          )
        case _ => Vector.empty

      DitDahE1SynthekeSocPorts(
        clock = clockBoundary,
        reset = resetBoundary,
        axi = axiBoundary,
        msip = msipBoundary,
        mtip = mtipBoundary,
        meip = meipBoundary,
        status = statusBoundary,
        jtag = jtagBoundaries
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
      "Usage: syntheke-ditdah-e1 [--profile standard|jtag|compressed|full|minimal] [--top NAME] " +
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
      case other        => throw IllegalArgumentException(s"Unknown profile: $other")
    val cpuParam = baseCpuParam.copy(enableFormalLayers = enableFormalLayers)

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

    val outPath = outputDir.toAbsolutePath.normalize()
    Files.createDirectories(outPath)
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
