#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""yosys-slang + SymbiYosys runner for embedded DitDahE1 Formal/{Assume,Safety,Cover} layers."""

from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
from time import monotonic

REPO_ROOT = Path(__file__).resolve().parents[1]

SYNC_RESET_SV = """\
module ditdah_formal_sync_reset(
  input logic clock,
  input logic reset
);
  reg f_init = 1'b1;
  always @(posedge clock) begin
    f_init <= 1'b0;
    if (f_init) assume (reset);
    else assume (!reset);
  end
endmodule
"""

DTM_WRAP_SV = """\
module ditdah_formal_dtm_wrap(
  input logic tms,
  input logic tdi,
  input logic trstN,
  input logic responseToggle,
  input logic [6:0] responseAddr,
  input logic [31:0] responseData,
  input logic [1:0] responseOp
);
  reg tck = 1'b0;
  always @($global_clock) tck <= !tck;
  reg reset = 1'b1;
  always @(posedge tck) reset <= 1'b0;
  DitDahE1JtagDtm dut (
    .tck(tck), .reset(reset), .tms(tms), .tdi(tdi), .trstN(trstN),
    .responseToggle(responseToggle), .responseAddr(responseAddr),
    .responseData(responseData), .responseOp(responseOp)
  );
endmodule
"""

DTM_BBOX_SV = """\
module DitDahE1JtagDtm(
  input         tck,
  input         reset,
  input         tms,
  input         tdi,
  input         trstN,
  output        tdo,
  output        tdoEnable,
  output        requestToggle,
  output [6:0]  requestAddr,
  output [31:0] requestData,
  output [1:0]  requestOp,
  input         responseToggle,
  input  [6:0]  responseAddr,
  input  [31:0] responseData,
  input  [1:0]  responseOp
);
  (* anyseq *) wire        f_tdo;
  (* anyseq *) wire        f_tdoEnable;
  (* anyseq *) wire        f_requestToggle;
  (* anyseq *) wire [6:0]  f_requestAddr;
  (* anyseq *) wire [31:0] f_requestData;
  (* anyseq *) wire [1:0]  f_requestOp;
  assign tdo           = f_tdo;
  assign tdoEnable     = f_tdoEnable;
  assign requestToggle = f_requestToggle;
  assign requestAddr   = f_requestAddr;
  assign requestData   = f_requestData;
  assign requestOp     = f_requestOp;
endmodule
"""


def resolve_slang_so() -> str:
    slang_so = os.environ.get("SLANG_SO")
    if not slang_so or not Path(slang_so).is_file():
        raise SystemExit(
            "SLANG_SO is not set or does not point to slang.so; run inside "
            "'nix develop' so the yosys-slang plugin is available."
        )
    return slang_so


def default_engine() -> str:
    if shutil.which("bitwuzla"):
        return "smtbmc bitwuzla"
    return "smtbmc z3"


def formal_jobs(default: int = 4) -> int:
    raw = os.environ.get("FORMAL_JOBS", str(default))
    try:
        return max(1, min(8, int(raw)))
    except ValueError:
        return default


def _read_list(path: Path) -> list[str]:
    if not path.is_file():
        return []
    return [line.strip() for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]


def count_declared_properties(formal_dir: Path, top: str, *, top_only: bool = False) -> dict[str, int]:
    pattern = re.compile(r"^\s*([A-Za-z_][A-Za-z0-9_$]*):\s*\n?\s*(assert|assume|cover)\s+property", re.M)
    counts = {"assert": 0, "assume": 0, "cover": 0}
    for sv in sorted(formal_dir.glob("*_Formal_*.sv")):
        if sv.name.endswith("_Formal_Liveness.sv"):
            continue
        if top_only and not sv.name.startswith(f"{top}_Formal_"):
            continue
        for _, kind in pattern.findall(sv.read_text(encoding="utf-8")):
            counts[kind] += 1
    return counts


def strip_sv_properties(text: str, labels: set[str]) -> str:
    """Remove named SVA property statements so internal boundaries carry no circular assumes."""
    out = text
    for label in sorted(labels):
        pattern = re.compile(
            rf"^\s*{re.escape(label)}:\s*(?:assume|assert|cover)\s+property\s*\(.*?;[^\n]*$",
            re.M | re.S,
        )
        new_out, count = pattern.subn(f"  // stripped internal property: {label}", out)
        if count == 0:
            raise RuntimeError(f"Expected property '{label}' was not found to strip")
        out = new_out
    return out


STRADDLE_PROVE_BASE_LABELS = {
    "pc_aligned",
    "mepc_aligned",
    "straddle_bus_fault_mtval_pc_plus_2",
    "straddle_pmp_fault_epc_tval",
    "run_fetch_fault_epc_tval",
    "rvc16_high_half_no_next_word_fault_leak",
    "straddle_addr_exact",
}


def keep_sv_properties(text: str, labels: set[str]) -> str:
    """Keep only named SVA assert properties for standalone inductive proofs."""
    pattern = re.compile(
        r"^([ \t]*([A-Za-z_][A-Za-z0-9_$]*):\s*assert\s+property\s*\(.*?;[^\n]*)$",
        re.M | re.S,
    )
    found: set[str] = set()

    def repl(match: re.Match[str]) -> str:
        label = match.group(2)
        if label in labels:
            found.add(label)
            return match.group(1)
        return f"  // omitted non-target property: {label}"

    out = pattern.sub(repl, text)
    missing = labels - found
    if missing:
        raise RuntimeError(f"Expected properties not found to keep: {sorted(missing)}")
    return out


def collect_formal_sources(
    rtl_dir: Path,
    top: str,
    *,
    include_safety: bool = True,
    include_assume: bool = True,
    include_cover: bool = False,
    top_assume_only: bool = False,
    top_only: bool = False,
    exclude_modules: set[str] | None = None,
    exclude_assume_modules: set[str] | None = None,
) -> tuple[list[Path], list[Path]]:
    """Return (rtl_files, formal_files) from separated Formal-layer outputs."""
    rtl_files = [rtl_dir / name for name in _read_list(rtl_dir / "filelist.f")]
    formal_dir = rtl_dir / "formal"
    selected: list[str] = []
    excluded = exclude_modules or set()
    excl_assume = excluded | (exclude_assume_modules or set())

    def filter_top(names: list[str]) -> list[str]:
        return [n for n in names if n.startswith(f"{top}_") or n.startswith(f"layers-{top}-")]

    def filter_excl(names: list[str], mods: set[str]) -> list[str]:
        if not mods:
            return names
        return [
            n
            for n in names
            if not any(n.startswith(f"{m}_") or n.startswith(f"layers-{m}-") for m in mods)
        ]

    if include_safety:
        safety = filter_excl(_read_list(formal_dir / "safety.f"), excluded)
        selected.extend(filter_top(safety) if top_only else safety)
    if include_assume:
        assumes = filter_excl(_read_list(formal_dir / "assume.f"), excl_assume)
        if top_assume_only or top_only:
            assumes = filter_top(assumes)
        selected.extend(assumes)
    if include_cover:
        covers = filter_excl(_read_list(formal_dir / "cover.f"), excluded)
        selected.extend(filter_top(covers) if top_only else covers)

    formal_files = [formal_dir / name for name in dict.fromkeys(selected)]
    return rtl_files, formal_files


def run_slang_sby_task(
    *,
    work_dir: Path,
    rtl_dir: Path,
    top: str,
    tag: str,
    mode: str,
    depth: int,
    expect_pass: bool = True,
    engine: str | None = None,
    include_safety: bool = True,
    include_assume: bool = True,
    include_cover: bool = False,
    top_assume_only: bool = False,
    top_only: bool = False,
    exclude_modules: set[str] | None = None,
    exclude_assume_modules: set[str] | None = None,
    strip_assume_labels: dict[str, set[str]] | None = None,
    keep_safety_labels: dict[str, set[str]] | None = None,
    rtl_files_override: list[Path] | None = None,
    mutated_files: dict[str, str] | None = None,
    reset_signal: str = "reset_reset",
    clock_signal: str = "clock_clock",
    wrap_top: str | None = None,
    wrap_sv_text: str | None = None,
    extra_script_lines: list[str] | None = None,
    multiclock: bool = False,
) -> dict:
    """Run one yosys-slang SBY task over separated RTL + Formal-layer files."""
    t0 = monotonic()
    slang_so = resolve_slang_so()
    chosen_engine = engine or default_engine()
    task_root = work_dir / f"slang_{tag}"
    shutil.rmtree(task_root, ignore_errors=True)
    task_root.mkdir(parents=True, exist_ok=True)
    excluded = exclude_modules or set()
    excl_assume = excluded | (exclude_assume_modules or set())
    strip_labels = strip_assume_labels or {}
    keep_labels = keep_safety_labels or {}

    rtl_files, formal_files = collect_formal_sources(
        rtl_dir,
        top,
        include_safety=include_safety,
        include_assume=include_assume,
        include_cover=include_cover,
        top_assume_only=top_assume_only,
        top_only=top_only,
        exclude_modules=excluded,
        exclude_assume_modules=exclude_assume_modules,
    )
    if rtl_files_override is not None:
        rtl_files = list(rtl_files_override)

    formal_dir = rtl_dir / "formal"
    mutated_files = mutated_files or {}
    staged_rtl: list[Path] = []
    for src in rtl_files:
        if src.name in mutated_files:
            dst = task_root / src.name
            dst.write_text(mutated_files[src.name], encoding="utf-8")
            staged_rtl.append(dst)
        else:
            staged_rtl.append(src)

    staged_formal: list[Path] = []
    for src in formal_files:
        text = src.read_text(encoding="utf-8")
        modified = False
        if (top_only and src.name.startswith(f"layers-{top}-")) or (
            top_assume_only and src.name == f"layers-{top}-Formal-Assume.sv"
        ):
            text = (
                "\n".join(
                    line
                    for line in text.splitlines()
                    if not line.lstrip().startswith("`include ") or f"layers-{top}-Formal.sv" in line
                )
                + "\n"
            )
            modified = True
        elif src.name.startswith("layers-") and (excluded or (src.name.endswith("-Assume.sv") and excl_assume)):
            drop_mods = excl_assume if src.name.endswith("-Assume.sv") else excluded
            text = (
                "\n".join(
                    line
                    for line in text.splitlines()
                    if not any(f"layers-{m}-" in line for m in drop_mods)
                )
                + "\n"
            )
            modified = True
        if src.name in strip_labels:
            text = strip_sv_properties(text, strip_labels[src.name])
            modified = True
        if src.name in keep_labels:
            text = keep_sv_properties(text, keep_labels[src.name])
            modified = True
        if modified:
            dst = task_root / src.name
            dst.write_text(text, encoding="utf-8")
            staged_formal.append(dst)
        else:
            staged_formal.append(src)

    included_layers: set[str] = set()
    for src in staged_formal:
        if src.name.startswith("layers-"):
            for m in re.finditer(r'`include\s+"([^"]+)"', src.read_text(encoding="utf-8")):
                included_layers.add(m.group(1))
    top_formal = [src for src in staged_formal if src.name not in included_layers]
    extra_layer_headers = [src for src in staged_formal if src.name in included_layers]
    header_files: list[Path] = []
    if formal_dir.is_dir():
        for hdr in sorted(formal_dir.glob("layers-*-Formal.sv")):
            if any(hdr.name.startswith(f"layers-{m}-") for m in excluded):
                continue
            if excluded:
                text = (
                    "\n".join(
                        line
                        for line in hdr.read_text(encoding="utf-8").splitlines()
                        if not any(f"layers-{m}-" in line for m in excluded)
                    )
                    + "\n"
                )
                dst = task_root / hdr.name
                dst.write_text(text, encoding="utf-8")
                header_files.append(dst)
            else:
                header_files.append(hdr)

    all_slang_inputs: list[Path] = [*staged_rtl, *top_formal]
    extra_files: list[Path] = []
    script_lines = [f"plugin -i {slang_so}"]

    if wrap_top and wrap_sv_text:
        wrap_sv = task_root / f"{wrap_top}.sv"
        wrap_sv.write_text(wrap_sv_text, encoding="utf-8")
        extra_files.append(wrap_sv)
        script_lines.append(
            f"read_slang --single-unit --top {top} -I . " + " ".join(p.name for p in all_slang_inputs)
        )
        script_lines.append(f"read_verilog -formal -sv {wrap_sv.name}")
        script_lines.append(f"prep -top {wrap_top}")
    else:
        reset_sv = task_root / "ditdah_formal_sync_reset.sv"
        reset_sv.write_text(
            SYNC_RESET_SV
            + f"bind {top} ditdah_formal_sync_reset u_ditdah_formal_sync_reset "
            + f"(.clock({clock_signal}), .reset({reset_signal}));\n",
            encoding="utf-8",
        )
        all_slang_inputs.append(reset_sv)
        script_lines.append(
            f"read_slang --single-unit --top {top} -I . " + " ".join(p.name for p in all_slang_inputs)
        )
        script_lines.append(f"prep -top {top}")

    if extra_script_lines:
        script_lines.extend(extra_script_lines)
    if mode in ("bmc", "prove") and not include_cover:
        script_lines.append("chformal -cover -remove")

    options_lines = [f"mode {mode}", f"depth {depth}", "vcd off"]
    if multiclock:
        options_lines.append("multiclock on")

    sby_files = list(dict.fromkeys([*all_slang_inputs, *extra_files, *extra_layer_headers, *header_files]))
    sby_path = task_root / f"{tag}.sby"
    sby_path.write_text(
        "[options]\n"
        + "\n".join(options_lines)
        + "\n\n[engines]\n"
        + f"{chosen_engine}\n"
        + "\n[script]\n"
        + "\n".join(script_lines)
        + "\n\n[files]\n"
        + "\n".join(str(p.resolve()) for p in sby_files)
        + "\n",
        encoding="utf-8",
    )

    sby_cmd = ["sby", "-f"]
    yosys_bin = shutil.which("yosys")
    if yosys_bin:
        sby_cmd.extend(["--yosys", yosys_bin])
    smtbmc_bin = shutil.which("yosys-smtbmc")
    if smtbmc_bin:
        sby_cmd.extend(["--smtbmc", smtbmc_bin])
    sby_cmd.append(str(sby_path))

    proc = subprocess.run(sby_cmd, cwd=task_root, capture_output=True, text=True, check=False)
    elapsed = round(monotonic() - t0, 2)
    status_path = task_root / tag / "status"
    status_word = status_path.read_text(encoding="utf-8").split()[0] if status_path.is_file() else "ERROR"
    traces = sorted((task_root / tag / "engine_0").glob("trace*.yw"))

    if expect_pass:
        ok = proc.returncode == 0 and status_word == "PASS"
    else:
        ok = proc.returncode == 2 and status_word == "FAIL" and bool(traces)

    failed_assert = None
    for line in proc.stdout.splitlines():
        m = re.search(r"failed assertion (\S+)", line)
        if m:
            failed_assert = m.group(1)
            break

    result = {
        "tag": tag,
        "top": top,
        "mode": mode,
        "depth": depth,
        "engine": chosen_engine,
        "expect_pass": expect_pass,
        "solver_status": status_word,
        "status": ("PASS" if expect_pass else "CAUGHT") if ok else "FAIL",
        "seconds": elapsed,
        "traces": len(traces),
    }
    if failed_assert:
        result["failed_assertion"] = failed_assert
    if not ok:
        result["stdout_tail"] = proc.stdout[-2000:]
        result["stderr_tail"] = proc.stderr[-800:]
    return result


def build_core_profile(out_dir: Path, flags: list[str]) -> float:
    t0 = monotonic()
    env = dict(os.environ, OUTPUT_DIR=str(out_dir))
    subprocess.run(
        ["build-ditdah-e1", "--no-trace", "--formal-layers", *flags],
        cwd=REPO_ROOT,
        env=env,
        check=True,
        stdout=subprocess.DEVNULL,
    )
    return round(monotonic() - t0, 2)


def build_syntheke_routed(out_dir: Path) -> float:
    t0 = monotonic()
    subprocess.run(
        ["build-ditdah-e1-syntheke", "--profile", "routed", "--formal-layers", "--output", str(out_dir)],
        cwd=REPO_ROOT,
        check=True,
        stdout=subprocess.DEVNULL,
    )
    return round(monotonic() - t0, 2)


def mutate_once(path: Path, pattern: str, replacement: str, *, regex: bool = False) -> dict[str, str]:
    text = path.read_text(encoding="utf-8")
    if regex:
        mutated, count = re.subn(pattern, replacement, text, count=1)
    else:
        count = text.count(pattern)
        mutated = text.replace(pattern, replacement, 1)
    if count == 0 or mutated == text:
        raise RuntimeError(f"Negative mutation pattern not found in {path}: {pattern!r}")
    return {path.name: mutated}


def main() -> int:
    parser = argparse.ArgumentParser(description="Run yosys-slang SBY prove/cover/mutation gate over Formal layers")
    parser.add_argument("--out-dir", type=Path, default=REPO_ROOT / "result" / "formal" / "layers")
    parser.add_argument("--suite", choices=("all", "core-minimal", "units", "rvc-straddle"), default="all")
    parser.add_argument("--core-depth", type=int, default=14)
    parser.add_argument("--jobs", type=int, default=formal_jobs())
    parser.add_argument("--report", type=Path, default=None)
    args = parser.parse_args()

    out_dir = args.out_dir if args.out_dir.is_absolute() else REPO_ROOT / args.out_dir
    rtl_root = out_dir / "rtl"
    work_dir = out_dir / "sby"
    rtl_root.mkdir(parents=True, exist_ok=True)
    work_dir.mkdir(parents=True, exist_ok=True)

    t_all = monotonic()
    build_times: dict[str, float] = {}
    declared: dict[str, dict[str, int]] = {}
    tasks: list[dict] = []

    if args.suite == "rvc-straddle":
        c_pmp4_min_dir = rtl_root / "c_pmp4_minimal"
        c_pmp4_full_dir = rtl_root / "c_pmp4_prefetch"
        c_pmp4_jtag_dir = rtl_root / "c_pmp4_jtag"
        build_times["c_pmp4_minimal"] = build_core_profile(
            c_pmp4_min_dir, ["--minimal", "--c", "--pmp-entries", "4"]
        )
        build_times["c_pmp4_prefetch"] = build_core_profile(
            c_pmp4_full_dir, ["--c", "--pmp-entries", "4"]
        )
        build_times["c_pmp4_jtag"] = build_core_profile(
            c_pmp4_jtag_dir,
            ["--minimal", "--c", "--pmp-entries", "4", "--prefetch-window-bits", "6", "--jtag"],
        )
        declared["c_pmp4_minimal"] = count_declared_properties(c_pmp4_min_dir / "formal", "DitDahE1")
        declared["c_pmp4_prefetch"] = count_declared_properties(c_pmp4_full_dir / "formal", "DitDahE1")
        declared["c_pmp4_jtag"] = count_declared_properties(c_pmp4_jtag_dir / "formal", "DitDahE1")
        tasks.extend(
            [
                dict(
                    work_dir=work_dir, rtl_dir=c_pmp4_min_dir, top="DitDahE1",
                    tag="straddle_min_prove", mode="prove", depth=4,
                    include_assume=False, top_only=True,
                    keep_safety_labels={"DitDahE1_Formal_Safety.sv": STRADDLE_PROVE_BASE_LABELS},
                ),
                dict(
                    work_dir=work_dir, rtl_dir=c_pmp4_full_dir, top="DitDahE1",
                    tag="straddle_prefetch_prove", mode="prove", depth=4,
                    include_assume=False, top_only=True,
                    keep_safety_labels={
                        "DitDahE1_Formal_Safety.sv": STRADDLE_PROVE_BASE_LABELS | {"mul_active_fetch_idle"}
                    },
                ),
                dict(
                    work_dir=work_dir, rtl_dir=c_pmp4_jtag_dir, top="DitDahE1",
                    tag="straddle_jtag_prove", mode="prove", depth=4,
                    include_assume=False, top_only=True,
                    exclude_modules={"DitDahE1JtagDtm", "DitDahE1DebugModule"},
                    mutated_files={"DitDahE1JtagDtm.sv": DTM_BBOX_SV},
                    keep_safety_labels={
                        "DitDahE1_Formal_Safety.sv": STRADDLE_PROVE_BASE_LABELS | {"dpc_aligned"}
                    },
                ),
                dict(
                    work_dir=work_dir, rtl_dir=c_pmp4_min_dir, top="DitDahE1",
                    tag="straddle_min_cover", mode="cover", depth=args.core_depth,
                    include_safety=False, include_cover=True,
                ),
                dict(
                    work_dir=work_dir, rtl_dir=c_pmp4_min_dir, top="DitDahE1",
                    tag="neg_straddle_addr", mode="bmc", depth=6, expect_pass=False,
                    include_assume=False, top_only=True,
                    keep_safety_labels={"DitDahE1_Formal_Safety.sv": STRADDLE_PROVE_BASE_LABELS},
                    mutated_files=mutate_once(
                        c_pmp4_min_dir / "DitDahE1.sv",
                        r"assign instrAddr = stateStraddle \? [^;]+;",
                        "assign instrAddr = pcFetchAddr;",
                        regex=True,
                    ),
                ),
            ]
        )
    elif args.suite == "core-minimal":
        minimal_dir = rtl_root / "minimal"
        build_times["minimal"] = build_core_profile(minimal_dir, ["--minimal", "--c"])
        declared["minimal"] = count_declared_properties(minimal_dir / "formal", "DitDahE1")
        tasks.extend(
            [
                dict(work_dir=work_dir, rtl_dir=minimal_dir, top="DitDahE1", tag="core_minimal_bmc", mode="bmc", depth=args.core_depth),
                dict(work_dir=work_dir, rtl_dir=minimal_dir, top="DitDahE1", tag="core_minimal_cover", mode="cover", depth=args.core_depth, include_safety=False, include_cover=True),
                dict(
                    work_dir=work_dir,
                    rtl_dir=minimal_dir,
                    top="DitDahE1",
                    tag="neg_core_axi_ar_drop",
                    mode="bmc",
                    depth=8,
                    expect_pass=False,
                    mutated_files=mutate_once(
                        minimal_dir / "DitDahE1.sv",
                        r"assign axi_ar_valid_0 = ([^;]+);",
                        r"assign axi_ar_valid_0 = (\1) & ~msip_lines;",
                        regex=True,
                    ),
                ),
            ]
        )
    else:
        # Elaborate unit & SoC RTL targets needed for units and all suites.
        jtag_dir = rtl_root / "jtag"
        routed_out = rtl_root / "routed"
        routed_dir = routed_out / "rtl"
        build_times["jtag"] = build_core_profile(jtag_dir, ["--minimal", "--c", "--jtag"])
        build_times["routed"] = build_syntheke_routed(routed_out)

        declared["DitDahE1AxiLiteRouter"] = count_declared_properties(
            routed_dir / "formal", "DitDahE1AxiLiteRouter", top_only=True
        )
        declared["DitDahE1DebugModule"] = count_declared_properties(
            jtag_dir / "formal", "DitDahE1DebugModule", top_only=True
        )
        declared["DitDahE1JtagDtm"] = count_declared_properties(
            jtag_dir / "formal", "DitDahE1JtagDtm", top_only=True
        )

        # Standalone unbounded k-induction proofs + cover + negative mutations for units.
        tasks.extend(
            [
                dict(
                    work_dir=work_dir, rtl_dir=routed_dir, top="DitDahE1AxiLiteRouter",
                    tag="router_prove", mode="prove", depth=12, top_only=True,
                    rtl_files_override=[routed_dir / "DitDahE1AxiLiteRouter.sv"],
                ),
                dict(
                    work_dir=work_dir, rtl_dir=routed_dir, top="DitDahE1AxiLiteRouter",
                    tag="router_cover", mode="cover", depth=12, top_only=True,
                    include_safety=False, include_cover=True,
                    rtl_files_override=[routed_dir / "DitDahE1AxiLiteRouter.sv"],
                ),
                dict(
                    work_dir=work_dir, rtl_dir=routed_dir, top="DitDahE1AxiLiteRouter",
                    tag="neg_router_onehot", mode="bmc", depth=6, top_only=True, expect_pass=False,
                    rtl_files_override=[routed_dir / "DitDahE1AxiLiteRouter.sv"],
                    mutated_files=mutate_once(
                        routed_dir / "DitDahE1AxiLiteRouter.sv",
                        r"assign mmio_ar_valid_0 = [^;]+;",
                        "assign mmio_ar_valid_0 = master_ar_valid;",
                        regex=True,
                    ),
                ),
                dict(
                    work_dir=work_dir, rtl_dir=jtag_dir, top="DitDahE1DebugModule",
                    tag="dm_prove", mode="prove", depth=16, top_only=True,
                    clock_signal="clock", reset_signal="reset",
                    rtl_files_override=[jtag_dir / "DitDahE1DebugModule.sv"],
                    extra_script_lines=["async2sync"],
                ),
                dict(
                    work_dir=work_dir, rtl_dir=jtag_dir, top="DitDahE1DebugModule",
                    tag="dm_cover", mode="cover", depth=16, top_only=True,
                    clock_signal="clock", reset_signal="reset",
                    include_safety=False, include_cover=True,
                    rtl_files_override=[jtag_dir / "DitDahE1DebugModule.sv"],
                    extra_script_lines=["async2sync"],
                ),
                dict(
                    work_dir=work_dir, rtl_dir=jtag_dir, top="DitDahE1DebugModule",
                    tag="neg_dm_inactive_halt", mode="bmc", depth=6, top_only=True, expect_pass=False,
                    clock_signal="clock", reset_signal="reset",
                    rtl_files_override=[jtag_dir / "DitDahE1DebugModule.sv"],
                    extra_script_lines=["async2sync"],
                    mutated_files=mutate_once(
                        jtag_dir / "DitDahE1DebugModule.sv",
                        "assign _haltReq_output = dmactive & haltRequest;",
                        "assign _haltReq_output = 1'b1;",
                    ),
                ),
                dict(
                    work_dir=work_dir, rtl_dir=jtag_dir, top="DitDahE1JtagDtm",
                    tag="dtm_prove", mode="prove", depth=20, top_only=True,
                    rtl_files_override=[jtag_dir / "DitDahE1JtagDtm.sv"],
                    wrap_top="ditdah_formal_dtm_wrap", wrap_sv_text=DTM_WRAP_SV,
                    extra_script_lines=["clk2fflogic"], multiclock=True,
                ),
                dict(
                    work_dir=work_dir, rtl_dir=jtag_dir, top="DitDahE1JtagDtm",
                    tag="dtm_cover", mode="cover", depth=190, top_only=True,
                    include_safety=False, include_cover=True,
                    rtl_files_override=[jtag_dir / "DitDahE1JtagDtm.sv"],
                    wrap_top="ditdah_formal_dtm_wrap", wrap_sv_text=DTM_WRAP_SV,
                    extra_script_lines=["clk2fflogic"], multiclock=True,
                ),
                dict(
                    work_dir=work_dir, rtl_dir=jtag_dir, top="DitDahE1JtagDtm",
                    tag="neg_dtm_tdo_enable", mode="bmc", depth=10, top_only=True, expect_pass=False,
                    rtl_files_override=[jtag_dir / "DitDahE1JtagDtm.sv"],
                    wrap_top="ditdah_formal_dtm_wrap", wrap_sv_text=DTM_WRAP_SV,
                    extra_script_lines=["clk2fflogic"], multiclock=True,
                    mutated_files=mutate_once(
                        jtag_dir / "DitDahE1JtagDtm.sv",
                        r"assign _tdoEnable_output = [^;]+;",
                        "assign _tdoEnable_output = 1'b1;",
                        regex=True,
                    ),
                ),
            ]
        )

        if args.suite == "all":
            core_profiles = [
                ("default", []),
                ("prefetch", ["--minimal", "--c", "--prefetch-window-bits", "6", "--zifencei"]),
                ("pmp4", ["--minimal", "--pmp-entries", "4"]),
                ("zcb", ["--minimal", "--c", "--zcb"]),
            ]
            profile_dirs: dict[str, Path] = {"jtag": jtag_dir}
            for pname, flags in core_profiles:
                pdir = rtl_root / pname
                build_times[pname] = build_core_profile(pdir, flags)
                profile_dirs[pname] = pdir
                declared[f"core_{pname}"] = count_declared_properties(pdir / "formal", "DitDahE1")
                tasks.append(
                    dict(
                        work_dir=work_dir, rtl_dir=pdir, top="DitDahE1",
                        tag=f"core_{pname}_bmc", mode="bmc", depth=args.core_depth,
                    )
                )
                tasks.append(
                    dict(
                        work_dir=work_dir, rtl_dir=pdir, top="DitDahE1",
                        tag=f"core_{pname}_cover", mode="cover", depth=args.core_depth,
                        include_safety=False, include_cover=True,
                    )
                )

            # JTAG-enabled full core (DTM blackboxed for full DM->core reachability) + routed SoC.
            declared["core_jtag"] = count_declared_properties(jtag_dir / "formal", "DitDahE1")
            declared["syntheke_routed"] = count_declared_properties(routed_dir / "formal", "DitDahE1SynthekeSoc")
            tasks.extend(
                [
                    dict(
                        work_dir=work_dir, rtl_dir=profile_dirs["prefetch"], top="DitDahE1",
                        tag="straddle_prefetch_prove", mode="prove", depth=4,
                        include_assume=False, top_only=True,
                        keep_safety_labels={"DitDahE1_Formal_Safety.sv": STRADDLE_PROVE_BASE_LABELS},
                    ),
                    dict(
                        work_dir=work_dir, rtl_dir=jtag_dir, top="DitDahE1",
                        tag="core_jtag_bmc", mode="bmc", depth=args.core_depth,
                        top_assume_only=True,
                        exclude_modules={"DitDahE1JtagDtm"},
                        mutated_files={"DitDahE1JtagDtm.sv": DTM_BBOX_SV},
                    ),
                    dict(
                        work_dir=work_dir, rtl_dir=jtag_dir, top="DitDahE1",
                        tag="core_jtag_cover", mode="cover", depth=args.core_depth,
                        top_assume_only=True,
                        include_safety=False, include_cover=True,
                        exclude_modules={"DitDahE1JtagDtm"},
                        mutated_files={"DitDahE1JtagDtm.sv": DTM_BBOX_SV},
                    ),
                    dict(
                        work_dir=work_dir, rtl_dir=routed_dir, top="DitDahE1SynthekeSoc",
                        tag="syntheke_routed_bmc", mode="bmc", depth=args.core_depth,
                        exclude_assume_modules={"DitDahE1"},
                        strip_assume_labels={
                            "DitDahE1AxiLiteRouter_Formal_Assume.sv": {
                                "router_assume_master_ar_stable",
                                "router_assume_master_aw_stable",
                                "router_assume_master_w_stable",
                            }
                        },
                    ),
                    # Core negative mutation controls: AXI stability, idle payload, prefetch, PMP WARL.
                    dict(
                        work_dir=work_dir, rtl_dir=profile_dirs["default"], top="DitDahE1",
                        tag="neg_core_axi_ar_drop", mode="bmc", depth=8, expect_pass=False,
                        mutated_files=mutate_once(
                            profile_dirs["default"] / "DitDahE1.sv",
                            r"assign axi_ar_valid_0 = ([^;]+);",
                            r"assign axi_ar_valid_0 = (\1) & ~msip_lines;",
                            regex=True,
                        ),
                    ),
                    dict(
                        work_dir=work_dir, rtl_dir=profile_dirs["default"], top="DitDahE1",
                        tag="neg_core_idle_payload", mode="bmc", depth=6, expect_pass=False,
                        mutated_files=mutate_once(
                            profile_dirs["default"] / "DitDahE1.sv",
                            r"assign axi_ar_bits_prot_0 = axi_ar_valid_0 \? ([^;]+) : 3'h0;",
                            r"assign axi_ar_bits_prot_0 = axi_ar_valid_0 ? \1 : 3'h6;",
                            regex=True,
                        ),
                    ),
                    dict(
                        work_dir=work_dir, rtl_dir=profile_dirs["pmp4"], top="DitDahE1",
                        tag="neg_pmp_warl_rw", mode="bmc", depth=10, expect_pass=False,
                        mutated_files=mutate_once(
                            profile_dirs["pmp4"] / "DitDahE1.sv",
                            "csrWriteData[1] & csrWriteData[0]",
                            "csrWriteData[1]",
                        ),
                    ),
                    dict(
                        work_dir=work_dir, rtl_dir=profile_dirs["zcb"], top="DitDahE1",
                        tag="neg_zcb_wfi_quiescence", mode="bmc", depth=10, expect_pass=False,
                        mutated_files=mutate_once(
                            profile_dirs["zcb"] / "DitDahE1.sv",
                            "assign status_busy_0 =",
                            "assign status_busy_0 = 1'b1 |",
                        ),
                    ),
                ]
            )

    workers = max(1, min(args.jobs, len(tasks)))
    if workers <= 1 or len(tasks) <= 1:
        results = [run_slang_sby_task(**spec) for spec in tasks]
    else:
        with ThreadPoolExecutor(max_workers=workers) as pool:
            futs = [pool.submit(run_slang_sby_task, **spec) for spec in tasks]
            results = [f.result() for f in futs]

    for r in results:
        extra = f" [{r['failed_assertion']}]" if "failed_assertion" in r else ""
        print(
            f"[{r['status']:6s}] {r['tag']:24s} {r['mode']:5s} d={r['depth']:3d} "
            f"{r['seconds']:6.2f}s{extra}",
            flush=True,
        )

    passed = sum(1 for r in results if r["expect_pass"] and r["status"] == "PASS")
    expected_pass = sum(1 for r in results if r["expect_pass"])
    caught = sum(1 for r in results if not r["expect_pass"] and r["status"] == "CAUGHT")
    expected_caught = sum(1 for r in results if not r["expect_pass"])
    ok = passed == expected_pass and caught == expected_caught

    report = {
        "suite": args.suite,
        "status": "pass" if ok else "fail",
        "engine": default_engine(),
        "core_depth": args.core_depth,
        "total_seconds": round(monotonic() - t_all, 2),
        "build_seconds": build_times,
        "declared_properties": declared,
        "summary": {
            "proof_and_cover_passed": passed,
            "proof_and_cover_total": expected_pass,
            "mutations_caught": caught,
            "mutations_total": expected_caught,
        },
        "tasks": results,
    }
    report_path = args.report or (out_dir / "formal_layers_sby.json")
    report_path.parent.mkdir(parents=True, exist_ok=True)
    report_path.write_text(json.dumps(report, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    print(
        f"formal-layers-sby {report['status']}: "
        f"{passed}/{expected_pass} proofs+covers, {caught}/{expected_caught} mutations caught "
        f"in {report['total_seconds']}s -> {report_path}",
        flush=True,
    )
    if not ok:
        for r in results:
            if r["status"] == "FAIL":
                print(f"--- FAIL {r['tag']} ---", file=sys.stderr)
                print(r.get("stdout_tail", ""), file=sys.stderr)
                print(r.get("stderr_tail", ""), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
