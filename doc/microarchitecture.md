# DitDahE1 Microarchitecture

![DitDah-E1 microarchitecture](ditdah_e1_microarchitecture.drawio.svg)

## Overview

DitDahE1 implements RV32E in two in-order stages. Compressed fetch and decode are optional.

- IF: instruction fetch and instruction-buffer maintenance.
- EX/WB: decode, execute, memory access, trap decision, and register writeback.

The design favors small area and simple verification over throughput. There is
no speculation beyond the next sequential fetch, and no architectural commit
from a killed instruction.

## Pipeline State

The architectural state is:

- `pc`: current instruction PC.
- `x[0..15]`: RV32E integer register file.
- minimal M-mode CSRs for trap and interrupt handling.
- sleep state entered by WFI.

Microarchitectural state may include:

- fetch word buffer,
- buffered halfword valid bits,
- decoded instruction fields,
- pending data request state,
- AXI boundary arbitration state.

Microarchitectural state must not be externally visible except through the
documented AXI and trace interfaces.

## AXI Boundary

The external memory boundary is one shared AXI-style master port. The initial
implementation uses a single-beat AXI4-Lite compatible subset.

The core keeps a small compact internal request/response shape:

- IF asks for one aligned 32-bit instruction word.
- LSU asks for one load or store.
- A 2:1 boundary arbiter translates those internal requests to one AXI
  valid/ready port.

This keeps AXI timing, response, and future interconnect details out of the
decode and execute logic. IF and LSU remain separate inside the core while
sharing one external memory master.

## IF Stage

Instruction memory is byte addressed and little-endian. With C disabled, taken
branches and jumps require a four-byte-aligned target. With C enabled,
instructions can start at either halfword.

The IF stage fetches aligned 32-bit words through the shared AXI read channel:

- `axi_ar_bits_addr` is the aligned word address.
- `axi_ar_valid` stays asserted until `axi_ar_ready`.
- `axi_ar_bits_prot` marks fetch requests as instruction accesses.
- `axi_r_ready` accepts one 32-bit response for the accepted request.
- `pc[1]` selects the lower or upper halfword.
- If the selected halfword has low bits not equal to `2'b11`, the instruction is
  16 bits and advances PC by 2.
- If the selected halfword has low bits equal to `2'b11`, the instruction is 32
  bits and advances PC by 4.
- A 32-bit instruction at `pc[1] = 1` straddles two aligned fetch words and needs
  the next word before decode.

## EX/WB Stage

EX/WB consumes at most one decoded instruction at a time and produces at most one
architectural commit.

The stage performs:

- RV32E decode.
- Optional compressed instruction decode.
- ALU and branch decisions, with optional Zba shift-and-add addressing.
- Optional Zmmul with one, two, or four multiplier bits per cycle.
- Load/store request generation and response handling.
- Register writeback.
- Trap detection.

With prefetch disabled each fetch waits for the previous transaction. `--prefetch-window-bits N`
allows sequential reads in the aligned 2^N-byte region containing the reset
vector. The default window is 64 KiB. This region must hold side-effect-free executable memory. The core
can have two AXI reads outstanding and expects responses in order. With C it
can reuse the upper halfword of a fetched word. Stores invalidate matching
instruction data. With Zifencei enabled, FENCE.I discards buffered instruction data.

With Zmmul enabled, `--fast-small-multiply` adds a 9-bit unsigned fast path
for MUL. All four multiply instructions retain full 32-bit operand semantics.
`--isolate-multiply-operands` holds the multiplier inputs at zero during unrelated instructions.

## Register File

The register file has 16 entries of 32 bits.

- x0 reads as zero.
- Writes to x0 are ignored.
- x1 through x15 are writable.
- Any instruction that refers to x16 through x31 is illegal.

## Load/Store Unit

The LSU issues one request at a time into the internal IF/LSU-to-AXI arbiter.
When an LSU request is selected, request control must remain stable until the
relevant AXI address and data handshakes complete.

All initial load/store AXI accesses are single aligned 32-bit word transfers:

- byte and halfword loads read the containing word and select lanes internally;
- byte and halfword stores drive `axi_w_bits_strb` for the affected byte lanes;
- store address and data channels may be accepted independently, but the
  instruction commits only after the write response;
- load instructions commit only after the read response.

Fetch, load, and store non-OKAY AXI responses trap as recoverable access faults
per `doc/memory_fault_contract.md`, suppressing register writeback on faulting
loads and normal store commit on faulting stores.

Misaligned access policy:

- halfword access requires `addr[0] == 0`,
- word access requires `addr[1:0] == 0`,
- misaligned access traps before a data AXI request is issued.

## Trap Handling

Standard instruction, CSR, and interrupt traps use direct machine-mode trap
entry. Trap entry writes `mepc`, `mcause`, `mtval`, and the relevant `mstatus`
fields, redirects `pc` to `mtvec.BASE`, and emits one trap trace item. `MRET`
returns to `mepc` and restores `mstatus.MIE` from `mstatus.MPIE`.

AXI non-OKAY response errors are recoverable RISC-V access faults per
`doc/memory_fault_contract.md`. The core writes `mcause` (1 for fetch, 5 for
load, 7 for store), `mtval`, `mepc`, updates `mstatus`, redirects `pc` to
`mtvec`, and pulses `status_trap` for one cycle. The handler may `MRET` back to
`mepc`.

WFI commits, advances `pc` to the following instruction, enters sleep, deasserts
`status_busy`, asserts `status_sleep`, and stops issuing fetch requests until an
individually enabled interrupt is pending. If global `mstatus.MIE` is set on
wake, the core takes the interrupt trap before fetching the following
instruction.

Trap causes:

- illegal instruction,
- unsupported extension,
- RV32E register index violation,
- misaligned instruction target,
- misaligned load,
- misaligned store,
- AXI response error,
- environment call,
- breakpoint.

CSR state:

- `mstatus`: `MIE`, `MPIE`, and `MPP` are implemented for M-mode trap entry.
- `mie`: software, timer, and external interrupt enables are implemented.
- `mip`: software, timer, and external pending bits reflect top-level IRQ
  inputs.
- `mtvec`, `mepc`, `mcause`, `mtval`, and `mscratch` are read/write machine
  CSRs.
- ID CSRs (`mvendorid`, `marchid`, `mimpid`, `mhartid`) are read-only;
  `mstatush`, `misa`, and `mip` are MRW with hardwired fields (writes ignored).

## Optional Debug

`enableJtag=true` adds a TCK-domain TAP/DTM, toggle-based DMI crossing, and a
core-clock Debug Module. Halt waits for fetch or memory completion; abstract
memory commands reuse the shared AXI-Lite port only while halted. DCSR/DPC,
machine-mode EBREAK, resume, reset, halt-on-reset, and one-instruction step are
implemented. `enableJtag=false` elaborates none of this state or interface.
TDO changes on falling TCK edges. `jtag_tdoEnable` enables the pad driver during IR and DR shifts.

## Trace Equivalence Boundary

RTL and reference model equivalence is architectural trace equivalence. In
verification builds (`--trace`), the `DV` layer emits one trace item for each
committed or trapping instruction, consumed by cocotb, JSONL trace comparison,
RVFI-lite, and riscv-formal.
