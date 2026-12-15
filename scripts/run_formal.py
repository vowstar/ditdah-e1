#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""Run local DitDahE1 formal safety checks via the embedded Formal SVA layers."""

import argparse
import json
import subprocess
import sys
import time
from pathlib import Path


REPO_ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser(description="Run DitDahE1 local formal safety checks")
    parser.add_argument("--out-dir", type=Path, default=REPO_ROOT / "result" / "formal")
    parser.add_argument("--depth", type=int, default=24)
    args = parser.parse_args()

    out_dir = args.out_dir if args.out_dir.is_absolute() else REPO_ROOT / args.out_dir
    out_dir.mkdir(parents=True, exist_ok=True)

    layers_report = out_dir / "layers_minimal.json"
    log_path = out_dir / "formal_layers.log"
    cmd = [
        sys.executable,
        "scripts/formal_layers_sby.py",
        "--suite",
        "core-minimal",
        "--core-depth",
        str(args.depth),
        "--out-dir",
        str(out_dir / "layers_minimal"),
        "--report",
        str(layers_report),
    ]
    start = time.monotonic()
    with log_path.open("w", encoding="utf-8") as log_file:
        completed = subprocess.run(
            cmd,
            cwd=REPO_ROOT,
            stdout=log_file,
            stderr=subprocess.STDOUT,
            check=False,
        )
    duration = round(time.monotonic() - start, 3)

    status = "pass" if completed.returncode == 0 else "fail"
    summary = {}
    if layers_report.is_file():
        summary = json.loads(layers_report.read_text(encoding="utf-8")).get("summary", {})
    report = {
        "depth": args.depth,
        "engine": "yosys-slang+sby",
        "status": status,
        "summary": summary,
        "steps": [
            {
                "command": cmd,
                "duration_seconds": duration,
                "log": str(log_path.relative_to(REPO_ROOT)),
                "returncode": completed.returncode,
                "status": status,
            }
        ],
    }
    report_path = out_dir / "formal.json"
    report_path.write_text(json.dumps(report, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    print(f"formal {status}: {report_path.relative_to(REPO_ROOT)}")
    return 0 if status == "pass" else 1


if __name__ == "__main__":
    raise SystemExit(main())
