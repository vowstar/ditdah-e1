# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT

import json
import re
import subprocess
from pathlib import Path

import pytest


REPO_ROOT = Path(__file__).resolve().parents[2]
TB_PATH = Path(__file__).resolve().parent / "ditdah_e1_syntheke_tb.sv"


def run_cmd(cmd, cwd=REPO_ROOT):
    return subprocess.run(
        cmd,
        cwd=cwd,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        check=False,
    )


def extract_module_header(verilog_text, module_name):
    match = re.search(
        rf"\bmodule\s+{re.escape(module_name)}\s*\((.*?)\n\);",
        verilog_text,
        flags=re.DOTALL,
    )
    assert match is not None, f"module {module_name} header not found"
    return match.group(1)


def test_syntheke_standard_elaboration_probe_contract_and_verilator(tmp_path):
    out_dir = tmp_path / "standard"
    build = run_cmd(
        [
            "build-ditdah-e1-syntheke",
            "--profile",
            "standard",
            "--verify-probe-contract",
            "--output",
            str(out_dir),
        ]
    )
    assert build.returncode == 0, build.stdout

    spec_path = out_dir / "syntheke_spec.json"
    spec = json.loads(spec_path.read_text(encoding="utf-8"))
    assert spec["topModule"] == "DitDahE1SynthekeSoc"
    assert spec["hasJtag"] is False
    assert spec["axiLite"] == {"addressBits": 32, "dataBits": 32}
    assert spec["publishedProbes"] == ["cpu#traceValid"]
    # Direct zaozi(DitDahE1Module) instantiation with zero adapter wrappers.
    assert len(spec["generators"]) == 1

    rtl_dir = out_dir / "rtl"
    soc_sv = (rtl_dir / "DitDahE1SynthekeSoc.sv").read_text(encoding="utf-8")
    core_sv = (rtl_dir / "DitDahE1.sv").read_text(encoding="utf-8")
    soc_header = extract_module_header(soc_sv, "DitDahE1SynthekeSoc")
    core_header = extract_module_header(core_sv, "DitDahE1")

    expected_ports = [
        "clock_clock",
        "reset_reset",
        "axi_aw_ready",
        "axi_aw_valid",
        "axi_aw_bits_addr",
        "axi_aw_bits_prot",
        "axi_w_ready",
        "axi_w_valid",
        "axi_w_bits_data",
        "axi_w_bits_strb",
        "axi_b_ready",
        "axi_b_valid",
        "axi_b_bits_resp",
        "axi_ar_ready",
        "axi_ar_valid",
        "axi_ar_bits_addr",
        "axi_ar_bits_prot",
        "axi_r_ready",
        "axi_r_valid",
        "axi_r_bits_data",
        "axi_r_bits_resp",
        "msip_lines",
        "mtip_lines",
        "meip_lines",
        "status_trap",
        "status_busy",
        "status_sleep",
        "status_irqPending",
    ]
    for port in expected_ports:
        assert re.search(rf"\b{re.escape(port)}\b", soc_header), f"missing {port} on Soc"
        assert re.search(rf"\b{re.escape(port)}\b", core_header), f"missing {port} on Core"

    for legacy in ("irq_software", "irq_timer", "irq_external", "irq_pending"):
        assert legacy not in soc_header
        assert legacy not in core_header

    # Compile and execute end-to-end Verilator simulation on DitDahE1SynthekeSoc.
    obj_dir = tmp_path / "obj_dir"
    verilate = run_cmd(
        [
            "verilator",
            "--binary",
            "--timing",
            "-Wno-fatal",
            "--top-module",
            "ditdah_e1_syntheke_tb",
            "--Mdir",
            str(obj_dir),
            str(TB_PATH),
            str(rtl_dir / "DitDahE1SynthekeSoc.sv"),
            str(rtl_dir / "DitDahE1.sv"),
            str(rtl_dir / "DitDahE1Gpr.sv"),
        ]
    )
    assert verilate.returncode == 0, verilate.stdout

    sim = run_cmd([str(obj_dir / "Vditdah_e1_syntheke_tb")])
    assert sim.returncode == 0, sim.stdout
    assert "SYNTHEKE_SOC_PASS" in sim.stdout
    assert "word0=0x12345678" in sim.stdout
    assert "mcause=0x8000000b" in sim.stdout


def test_syntheke_full_profile_with_jtag_elaborates_and_lints(tmp_path):
    out_dir = tmp_path / "full"
    build = run_cmd(
        [
            "build-ditdah-e1-syntheke",
            "--profile",
            "full",
            "--output",
            str(out_dir),
        ]
    )
    assert build.returncode == 0, build.stdout

    spec = json.loads((out_dir / "syntheke_spec.json").read_text(encoding="utf-8"))
    assert spec["hasJtag"] is True

    rtl_dir = out_dir / "rtl"
    soc_sv = (rtl_dir / "DitDahE1SynthekeSoc.sv").read_text(encoding="utf-8")
    soc_header = extract_module_header(soc_sv, "DitDahE1SynthekeSoc")
    for port in (
        "jtag_tck",
        "jtag_trstN",
        "jtag_tms",
        "jtag_tdi",
        "jtag_tdo",
        "jtag_tdoEnable",
        "systemReset_reset",
        "status_halted",
        "status_lockup",
        "status_debugWake",
    ):
        assert re.search(rf"\b{re.escape(port)}\b", soc_header), f"missing {port}"

    lint = run_cmd(
        [
            "verilator",
            "--lint-only",
            "--timing",
            "-Wno-fatal",
            "--top-module",
            "DitDahE1SynthekeSoc",
            str(rtl_dir / "DitDahE1SynthekeSoc.sv"),
            str(rtl_dir / "DitDahE1.sv"),
            str(rtl_dir / "DitDahE1Gpr.sv"),
            str(rtl_dir / "DitDahE1JtagDtm.sv"),
            str(rtl_dir / "DitDahE1DebugModule.sv"),
        ]
    )
    assert lint.returncode == 0, lint.stdout


def test_syntheke_formal_layers_are_separated_from_sim_rtl(tmp_path):
    out_dir = tmp_path / "formal_layers"
    build = run_cmd(
        [
            "build-ditdah-e1-syntheke",
            "--profile",
            "minimal",
            "--formal-layers",
            "--output",
            str(out_dir),
        ]
    )
    assert build.returncode == 0, build.stdout

    rtl_dir = out_dir / "rtl"
    sim_filelist = (rtl_dir / "filelist.f").read_text(encoding="utf-8").splitlines()
    assert sim_filelist
    assert all("Formal" not in entry for entry in sim_filelist), sim_filelist
    assert all("_DV.sv" not in entry and "-DV.sv" not in entry for entry in sim_filelist), sim_filelist
    assert not list(rtl_dir.glob("*_Formal*.dd"))
    assert not list(rtl_dir.glob("*_DV.sv"))
    assert not list(rtl_dir.glob("layers-*-DV.sv"))

    formal_dir = rtl_dir / "formal"
    assert formal_dir.is_dir()
    base_entries = (formal_dir / "base.f").read_text(encoding="utf-8").splitlines()
    assert "DitDahE1_Formal.sv" in base_entries
    for list_name in ("filelist.f", "assume.f", "safety.f", "cover.f", "liveness.f"):
        entries = (formal_dir / list_name).read_text(encoding="utf-8").splitlines()
        assert entries, f"empty {list_name}"
        if list_name != "filelist.f":
            assert "DitDahE1_Formal.sv" in entries, f"{list_name} must be self-contained"
        for entry in entries:
            assert (formal_dir / entry).is_file(), f"missing {entry}"


@pytest.mark.parametrize("profile", ["standard", "jtag", "routed"])
def test_formal_layers_supports_prefetch_jtag_and_routed(tmp_path, profile):
    out_dir = tmp_path / profile
    build = run_cmd(
        [
            "build-ditdah-e1-syntheke",
            "--profile",
            profile,
            "--formal-layers",
            "--output",
            str(out_dir),
        ]
    )
    assert build.returncode == 0, build.stdout
    formal_dir = out_dir / "rtl" / "formal"
    assert (formal_dir / "DitDahE1_Formal_Safety.sv").is_file()
    if profile == "jtag":
        assert (formal_dir / "DitDahE1JtagDtm_Formal_Safety.sv").is_file()
        assert (formal_dir / "DitDahE1DebugModule_Formal_Safety.sv").is_file()
    if profile == "routed":
        assert (formal_dir / "DitDahE1AxiLiteRouter_Formal_Safety.sv").is_file()


@pytest.mark.parametrize(
    ("negative_case", "expected_message"),
    [
        ("axi-width-mismatch", "AXI4-Lite data width mismatch"),
        ("address-overlap", "overlapping AXI4-Lite address regions"),
        ("clock-domain-mismatch", "AXI4-Lite clock domain mismatch"),
        ("irq-trigger-mismatch", "IRQ trigger mismatch"),
        ("jtag-ir-mismatch", "JTAG shape mismatch"),
        ("jtag-clock-too-fast", "JTAG TCK frequency"),
    ],
)
def test_syntheke_negative_protocol_checks_fail(tmp_path, negative_case, expected_message):
    out_dir = tmp_path / negative_case
    result = run_cmd(
        [
            "syntheke-ditdah-e1",
            "--mode",
            "negotiate",
            "--negative-test",
            negative_case,
            "--output",
            str(out_dir),
        ]
    )
    assert result.returncode != 0, f"{negative_case} unexpectedly succeeded:\n{result.stdout}"
    assert expected_message in result.stdout, result.stdout
