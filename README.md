# DitDah-E1

DitDah-E1 (formerly DitDah32) is a two-stage, single-issue RV32E processor for always-on controllers, security islands and PHY control. It has 16 integer registers and one AXI4-Lite port for instructions and data. [Design objectives](doc/commercial_objectives.md)

<p align="center">
  <a href="https://github.com/vowstar/ditdah-e1/issues/2#issuecomment-6982396350"><img src="https://github.com/user-attachments/assets/98bf037e-0950-44de-aae4-5fcff4102fd4" alt="Filled 7 nm layout of the RV32E multiply and prefetch configuration" width="640"></a>
</p>

| Measured 7 nm implementation (C off) | Result |
| --- | ---: |
| Routed standard-cell area | 869.638 µm² |
| Shortest passing clock period at 0.75 V, 25 °C (typical) | 1.425 ns |
| Core power at 500 MHz, excluding external memory | 367.7 µW |
| One validated CoreMark iteration, zero memory wait states | 665,163 cycles |

The pictured layout predates v1.7.0 and uses its default feature set. Timing uses parasitics extracted after metal fill. The power estimate uses switching activity from the validated CoreMark iteration in gate-level simulation. [Pictured implementation and measurements](https://github.com/vowstar/ditdah-e1/issues/2#issuecomment-6982396350) · [7 nm implementation with C](https://github.com/vowstar/ditdah-e1/issues/2#issuecomment-7005801650)

## Microarchitecture

[![DitDah-E1 microarchitecture showing WFI sleep clock-enable, optional RVC/Zcb decode, optional M-mode PMP and the shared AXI4-Lite port](doc/ditdah_e1_microarchitecture.drawio.svg)](doc/microarchitecture.md)

| Build profile | Core features | Instruction fetch |
| --- | --- | --- |
| Default | RV32E, Zicsr, Zba, Zmmul | Sequential prefetch in the aligned 64 KiB window containing the reset vector |
| Compressed | Default plus C (Zca) | Same as default |
| Full | Compressed plus Zcb, Zifencei (`FENCE.I`), 8-entry PMP, JTAG debug, DFT and wakeup interfaces | Same as default |
| Minimal | RV32E, Zicsr | Demand reads only |

On one validated CoreMark iteration, default firmware took 665,163 cycles with zero memory wait states. Compressed firmware took 727,703 cycles and reduced the code section from 10,496 to 7,652 bytes. The same uncompressed binary took 665,163 cycles on both cores. With two read and write wait states, compressed firmware finished in 1,489,816 cycles and default firmware in 1,684,171.

All profiles use the `ilp32e` ABI and support machine-mode traps, software, timer and external interrupts, `MRET`, WFI sleep quiescence (synchronous `!coreSleeping` clock-enable and zero-toggle idle AXI payloads) and fast 2-cycle WFI IRQ wake. Optional switches add `Zcb` code-density decode (`enableZcb`, `--zcb`: `c.lbu/lhu/lh/sb/sh`, `c.zext.b`, `c.not` and `c.mul` with `Zmmul`) and 4- or 8-entry M-mode PMP (`pmpEntries`, `--pmp-entries 0|4|8`: TOR/NA4/NAPOT and lock across fetch, prefetch, load and store). Map the prefetch window to side-effect-free executable memory. [Instruction set](doc/instruction_table.md) · [Microarchitecture](doc/microarchitecture.md) · [Commercial objectives](doc/commercial_objectives.md)

## Build and verify

```sh
nix develop
OUTPUT_DIR=result/production build-ditdah-e1
OUTPUT_DIR=result/minimal build-ditdah-e1 --minimal
make verify-smoke
make verify-signoff
```

`--c` enables compressed instructions (`Zca`), `--zcb` adds `Zcb` (implies `--c`), and `--pmp-entries 0|4|8` enables optional M-mode PMP. Use `--c --zifencei --jtag` to generate the full profile. JTAG implements a single-hart RISC-V Debug 1.0 subset. Secure the debug port and set a device ID with `--jtag-idcode ID`. [Verification](doc/verification.md) · [Debug support and limits](doc/open_gaps.md)

## RTL releases

Releases deliver synthesizable SystemVerilog (`.sv`) archives (`DitDahE1` top module) for five scenario profiles defined in `release/profiles.json`, plus `SHA256SUMS`. Every archive omits verification trace ports and assertions, includes `filelist.f`, `ditdah_e1_config.json`, `MANIFEST.json`, and `LICENSE`, and targets `-mabi=ilp32e`.

| Archive suffix | Scenario | `-march` |
| --- | --- | --- |
| `-minimal` | Small peripheral controller: RV32E + Zicsr, demand fetch | `rv32e_zicsr` |
| `-sensor-hub` | Small-ROM sensor controller: RV32EC + Zba/Zmmul/Zcb, 64 KiB prefetch | `rv32ec_zicsr_zba_zmmul_zcb` |
| `-power-manager` | Always-on wakeup controller: RV32EC, PMP4, warm reset, AON clock, straps, NMI | `rv32ec_zicsr` |
| `-fpga-prototype` | Board bring-up: RV32E + Zba/Zmmul, 64 KiB prefetch, EG4 GPR filelist and SDC | `rv32e_zicsr_zba_zmmul` |
| `-full` | Full integration: RV32EC + Zifencei/Zba/Zmmul/Zcb, PMP8, JTAG, DFT, wakeup, clock mux | `rv32ec_zicsr_zifencei_zba_zmmul_zcb` |

For Anlogic EG4 in `-fpga-prototype`, compile `filelist_eg4.f` instead of `filelist.f` (substituting `fpga/DitDahE1Gpr.v` for `DitDahE1Gpr.sv`), supply `EG_LOGIC_DRAM`, and adapt `fpga/ditdah_e1.sdc`. Upgrading from v1.7.0: unsuffixed and `-fpga` map to `-fpga-prototype`, `-minimal` to `-minimal`, `-compressed` to `-sensor-hub`, and `-jtag`/`-full` to `-full` (review new PMP, DFT and wakeup ports). Verify downloads with `sha256sum -c SHA256SUMS`.

## License

The project uses the [MIT license](LICENSE). Vendored components retain their [upstream licenses](doc/third_party.md).

## Credits

- Core and debug design draws on [DitDah-E2](https://github.com/vowstar/ditdah-e2), [Ibex](https://github.com/lowRISC/ibex), [Rocket Chip](https://github.com/chipsalliance/rocket-chip) and the [RISC-V Debug Specification](https://github.com/riscv/riscv-debug-spec).
- Verification draws on [PicoRV32](https://github.com/YosysHQ/picorv32), [riscv-formal and NERV](https://github.com/YosysHQ/riscv-formal), [riscv-arch-test](https://github.com/riscv-non-isa/riscv-arch-test), [Spike](https://github.com/riscv-software-src/riscv-isa-sim) and [Sail-RISCV](https://github.com/riscv/sail-riscv).
- The hardware generator and toolchain use [Zaozi](https://github.com/xinpian-tech/zaozi), [LLVM](https://github.com/llvm/llvm-project) and [CIRCT](https://github.com/llvm/circt). Build and packaging draw on [T1](https://github.com/chipsalliance/t1), [UART_Zaozi](https://github.com/vowstar/uart_zaozi) and [mvn-trace-forge](https://github.com/Avimitin/mvn-trace-forge).
