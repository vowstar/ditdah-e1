# DitDah-E1 Commercial Positioning and Design Objectives

<!-- SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com> -->
<!-- SPDX-License-Identifier: MIT -->

## Target Role

DitDah-E1 is an ultra-low-area, ultra-low-power two-stage RV32EC microcontroller core (~10-12 kGE) designed for:

- Always-on power management units (PMU/SMC) and system boot / root-of-trust security islands inside larger SoCs.
- Sensor hubs, peripheral/DMA management controllers, and cost-sensitive IoT microcontrollers.

## Architectural Priorities

1. **Deep-sleep and standby power**: maximize clock-gating coverage across WFI sleep with clean idle bus quiescence, HVT-friendly timing slack, and fast deterministic wake latency.
2. **Code density (ROM/SRAM savings)**: minimize firmware footprint through standard compressed extensions (`C` and optional `Zcb`), since on-chip SRAM dominates total subsystem area at this core scale.
3. **Lightweight isolation and deterministic interrupts**: provide optional minimal PMP protection (4 or 8 entries) for security-island compartmentalization and low-latency, predictable interrupt entry.
4. **Zero CoreMark/MHz regression**: maintain or improve baseline CoreMark/MHz (`>= 1.3735` on zero-wait TCM) and full RV32E/RV32EC architectural compliance across every optimization.

## Explicit Non-Goals

- Do not chase clock frequencies above the MCU/AON domain (250-400 MHz is already well beyond typical deployment targets).
- Do not add caches, dynamic branch prediction, or deeper pipelines (3+ stages) that inflate area, standby power, and interrupt latency.
- Do not introduce non-standard or vendor-specific ISA extensions.
