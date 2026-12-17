#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT

"""Build deterministic RTL release archives and publish verified GitHub Releases."""

import argparse
import gzip
import hashlib
import json
import re
import shlex
import subprocess
import sys
import tarfile
import tempfile
import time
from dataclasses import dataclass
from pathlib import Path, PurePosixPath

REPO_ROOT = Path(__file__).resolve().parents[1]
PROFILES_PATH = REPO_ROOT / "release" / "profiles.json"
TOP_MODULE = "DitDahE1"
TAG_RE = re.compile(r"^v(?:0|[1-9][0-9]*)[.](?:0|[1-9][0-9]*)[.](?:0|[1-9][0-9]*)$")
COMMIT_RE = re.compile(r"^[0-9a-f]{40,64}$")
TAG_OBJECT_RE = re.compile(r"^[0-9a-f]{40}$")
TRACE_RE = re.compile(r"\b(?:rvfi|trace)_[A-Za-z0-9_]*\b")
VERIF_DIRECTIVE_RES = (
    re.compile(r"\b(?:assert|assume|cover)\s+property\b"),
    re.compile(r"\b(?:assert|assume|cover)\s*\("),
    re.compile(r"(?:^|[;\n])[ \t]*bind[ \t]+[A-Za-z_][A-Za-z0-9_]*\b"),
)
PRIVATE_PATH_RES = (
    re.compile(r"@\["),
    re.compile(r"/(?:home|Users|build|nix/store|github/workspace|tmp|var/tmp)/"),
    re.compile(r"[A-Za-z]:\\(?:Users|build)\\"),
)
MODULE_DECL_RE = re.compile(r"(?m)^\s*module\s+([A-Za-z_][A-Za-z0-9_]*)\b")
CONFIG_SCHEMA = {
    "resetVector": int,
    "enableTrace": bool,
    "enableFormalLayers": bool,
    "enableJtag": bool,
    "jtagIdcode": int,
    "enableC": bool,
    "enableZifencei": bool,
    "enableZmmul": bool,
    "multiplyBitsPerCycle": int,
    "fastSmallMultiply": bool,
    "isolateMultiplyOperands": bool,
    "prefetchWindowBits": int,
    "enableZba": bool,
    "enableZcb": bool,
    "pmpEntries": int,
    "enableDft": bool,
    "enableWarmReset": bool,
    "enableBootStraps": bool,
    "enableNmi": bool,
    "enableAonClock": bool,
}

MOCK_EG4_SV = """\
module EG_LOGIC_DRAM #(
  parameter INIT_FILE = "NONE",
  parameter DATA_WIDTH_W = 8,
  parameter ADDR_WIDTH_W = 4,
  parameter DATA_DEPTH_W = 16,
  parameter DATA_WIDTH_R = 8,
  parameter ADDR_WIDTH_R = 4,
  parameter DATA_DEPTH_R = 16
) (
  input  [DATA_WIDTH_W-1:0] di,
  input  [ADDR_WIDTH_W-1:0] waddr,
  input                     wclk,
  input                     we,
  output [DATA_WIDTH_R-1:0] \\do ,
  input  [ADDR_WIDTH_R-1:0] raddr
);
  reg [DATA_WIDTH_W-1:0] mem [0:DATA_DEPTH_W-1];
  always @(posedge wclk) if (we) mem[waddr] <= di;
  assign \\do = mem[raddr];
endmodule
"""

MOCK_EG4_V2005 = """\
module EG_LOGIC_DRAM #(
  parameter INIT_FILE = "NONE",
  parameter DATA_WIDTH_W = 8,
  parameter ADDR_WIDTH_W = 4,
  parameter DATA_DEPTH_W = 16,
  parameter DATA_WIDTH_R = 8,
  parameter ADDR_WIDTH_R = 4,
  parameter DATA_DEPTH_R = 16
) (
  input  [DATA_WIDTH_W-1:0] di,
  input  [ADDR_WIDTH_W-1:0] waddr,
  input                     wclk,
  input                     we,
  output [DATA_WIDTH_R-1:0] do,
  input  [ADDR_WIDTH_R-1:0] raddr
);
  reg [DATA_WIDTH_W-1:0] mem [0:DATA_DEPTH_W-1];
  always @(posedge wclk) if (we) mem[waddr] <= di;
  assign do = mem[raddr];
endmodule
"""


class ReleaseError(RuntimeError):
    pass


@dataclass(frozen=True)
class Profile:
    name: str
    description: str
    march: str
    mabi: str
    required_rtl: tuple[str, ...]
    extra_files: tuple[str, ...]
    eg4_replacement: bool
    config: dict

    def archive_stem(self, tag):
        return f"ditdah-e1-{tag}-{self.name}"

    def archive_name(self, tag):
        return f"{self.archive_stem(tag)}.tar.gz"


def is_exact_int(value):
    return type(value) is int


def is_u32(value):
    return is_exact_int(value) and 0 <= value <= 0xFFFFFFFF


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def read_json(path):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except FileNotFoundError as exc:
        raise ReleaseError(f"missing file: {path.name}") from exc
    except json.JSONDecodeError as exc:
        raise ReleaseError(f"invalid JSON in {path.name}: {exc}") from exc


def validate_config(config, context="config", expected=None):
    if not isinstance(config, dict):
        raise ReleaseError(f"{context} must be a JSON object")

    missing = sorted(set(CONFIG_SCHEMA) - set(config))
    if missing:
        raise ReleaseError(f"{context} is missing keys: {', '.join(missing)}")
    extra = sorted(set(config) - set(CONFIG_SCHEMA))
    if extra:
        raise ReleaseError(f"{context} has unknown keys: {', '.join(extra)}")

    for key, expected_type in CONFIG_SCHEMA.items():
        value = config[key]
        if type(value) is not expected_type:
            raise ReleaseError(
                f"{context} {key} has type {type(value).__name__}, expected {expected_type.__name__}"
            )

    if config["enableTrace"]:
        raise ReleaseError(f"{context} enableTrace must be False")
    if config["enableFormalLayers"]:
        raise ReleaseError(f"{context} enableFormalLayers must be False")
    reset_vector = config["resetVector"]
    if reset_vector < 0 or reset_vector > 0x7FFFFFFF or (reset_vector & 0x3) != 0:
        raise ReleaseError(
            f"{context} resetVector must be a 4-byte aligned non-negative 31-bit integer"
        )
    jtag_idcode = config["jtagIdcode"]
    if not is_u32(jtag_idcode):
        raise ReleaseError(f"{context} jtagIdcode must fit in 32 bits")
    if config["enableJtag"] and (jtag_idcode & 1) == 0:
        raise ReleaseError(
            f"{context} jtagIdcode must be odd when enableJtag is True"
        )
    if config["pmpEntries"] not in (0, 4, 8):
        raise ReleaseError(f"{context} pmpEntries must be 0, 4, or 8")
    if config["multiplyBitsPerCycle"] not in (1, 2, 4):
        raise ReleaseError(f"{context} multiplyBitsPerCycle must be 1, 2, or 4")
    prefetch = config["prefetchWindowBits"]
    if prefetch != 0 and not (3 <= prefetch <= 30):
        raise ReleaseError(
            f"{context} prefetchWindowBits must be 0 or between 3 and 30"
        )
    if config["enableZcb"] and not config["enableC"]:
        raise ReleaseError(f"{context} enableZcb requires enableC")

    if expected is not None:
        for key, expected_value in expected.items():
            if type(config[key]) is not type(expected_value) or config[key] != expected_value:
                raise ReleaseError(
                    f"{context} {key} is {config[key]!r}, expected {expected_value!r}"
                )


def load_profiles(path=PROFILES_PATH):
    data = read_json(path)
    if not isinstance(data, dict):
        raise ReleaseError("profiles manifest must be a JSON object")
    if data.get("schemaVersion") != 1 or data.get("topModule") != TOP_MODULE:
        raise ReleaseError("unsupported release profiles schema or topModule")
    raw_profiles = data.get("profiles")
    if not isinstance(raw_profiles, list) or not raw_profiles:
        raise ReleaseError("release profiles list is empty")

    profiles = []
    seen = set()
    for entry in raw_profiles:
        if not isinstance(entry, dict):
            raise ReleaseError("release profile entry must be a JSON object")
        name = entry.get("name")
        if not isinstance(name, str) or not re.fullmatch(r"[a-z0-9][a-z0-9-]*", name):
            raise ReleaseError(f"invalid release profile name: {name!r}")
        if name in seen:
            raise ReleaseError(f"duplicate release profile name: {name}")
        seen.add(name)
        config = entry.get("config")
        validate_config(config, context=f"profile {name}")
        eg4 = entry.get("eg4Replacement", False)
        if type(eg4) is not bool:
            raise ReleaseError(f"profile {name} eg4Replacement must be a bool")
        if eg4 and config["enableJtag"]:
            raise ReleaseError(f"profile {name} eg4Replacement requires enableJtag=False")
        required_rtl = entry.get("requiredRtl")
        extra_files = entry.get("extraFiles", [])
        if (
            not isinstance(required_rtl, list)
            or not all(isinstance(item, str) for item in required_rtl)
            or not isinstance(extra_files, list)
            or not all(isinstance(item, str) for item in extra_files)
        ):
            raise ReleaseError(f"profile {name} has invalid file list metadata")
        profiles.append(
            Profile(
                name=name,
                description=str(entry.get("description", "")),
                march=str(entry.get("march", "")),
                mabi=str(entry.get("mabi", "ilp32e")),
                required_rtl=tuple(required_rtl),
                extra_files=tuple(extra_files),
                eg4_replacement=eg4,
                config=dict(config),
            )
        )
    return tuple(profiles)


def asset_names(tag, profiles=None):
    selected = load_profiles() if profiles is None else profiles
    return tuple(profile.archive_name(tag) for profile in selected) + ("SHA256SUMS",)


def expected_rtl_modules(config):
    required = {"DitDahE1.sv", "DitDahE1Gpr.sv"}
    forbidden = set()
    debug_modules = {"DitDahE1DebugModule.sv", "DitDahE1JtagDtm.sv"}
    if config["enableJtag"]:
        required |= debug_modules
    else:
        forbidden |= debug_modules
    if config["enableJtag"] and config["enableDft"]:
        required.add("DitDahE1ClockMux.sv")
    else:
        forbidden.add("DitDahE1ClockMux.sv")
    return required, forbidden


def read_filelist(variant_dir, filename="filelist.f", allowed_suffixes=(".sv",)):
    path = variant_dir / filename
    if path.is_symlink():
        raise ReleaseError(f"symlink is not allowed in release input: {filename}")
    try:
        lines = path.read_text(encoding="utf-8").splitlines()
    except FileNotFoundError as exc:
        raise ReleaseError(f"missing file: {path.name}") from exc

    entries = []
    for line_number, raw_line in enumerate(lines, start=1):
        line = raw_line.split("#", 1)[0].strip()
        if not line:
            continue
        fields = shlex.split(line)
        if len(fields) != 1:
            raise ReleaseError(f"{filename}:{line_number} must contain one path")
        entry = Path(fields[0])
        if (
            entry.is_absolute()
            or ".." in entry.parts
            or entry.suffix not in allowed_suffixes
        ):
            raise ReleaseError(f"unsafe RTL path in {filename}: {entry}")
        if (
            entry.name.endswith("_DV.sv")
            or "_Formal" in entry.name
            or "-Formal" in entry.name
            or entry.name.startswith(("layers-", "ref_"))
        ):
            raise ReleaseError(f"verification collateral is not releasable: {entry}")
        if entry in entries:
            raise ReleaseError(f"duplicate RTL path in {filename}: {entry}")
        entries.append(entry)

    if not entries:
        raise ReleaseError(f"{filename} contains no RTL files")
    return entries


def audit_text(path, text):
    if TRACE_RE.search(text):
        raise ReleaseError(f"trace collateral is not releasable: {path.name}")
    for pattern in VERIF_DIRECTIVE_RES:
        if pattern.search(text):
            raise ReleaseError(
                f"verification directive is not releasable: {path.name}"
            )
    for pattern in PRIVATE_PATH_RES:
        if pattern.search(text):
            raise ReleaseError(f"source path leaked into release input: {path.name}")


def parse_top_ports(top_sv_text):
    match = re.search(
        r"(?ms)^\s*module\s+DitDahE1\s*\((.*?)\)\s*;",
        top_sv_text,
    )
    if match is None:
        return None
    header = match.group(1)
    header = re.sub(r"//.*", "", header)
    header = re.sub(r"/\*.*?\*/", "", header, flags=re.DOTALL)
    ports = set()
    for item in header.split(","):
        cleaned = item.strip()
        if not cleaned:
            continue
        ident = re.search(r"([A-Za-z_][A-Za-z0-9_]*)\s*$", cleaned)
        if ident:
            ports.add(ident.group(1))
    return ports


def audit_top_ports(variant_name, config, top_sv_text):
    ports = parse_top_ports(top_sv_text)
    if ports is None:
        raise ReleaseError(
            f"{variant_name} {TOP_MODULE}.sv is missing a parseable module {TOP_MODULE}(...) port list"
        )
    has_ext_status = any(
        config[k]
        for k in (
            "enableJtag",
            "enableWarmReset",
            "enableBootStraps",
            "enableNmi",
            "enableAonClock",
        )
    )
    port_rules = (
        (config["enableAonClock"], ("aonClock_clock",)),
        (config["enableWarmReset"], ("warmReset_reset",)),
        (config["enableNmi"], ("nmi_nmi", "nmi_nmiVector")),
        (has_ext_status, ("status_halted", "status_lockup", "status_debugWake")),
        (
            config["enableJtag"],
            (
                "jtag_tck",
                "jtag_trstN",
                "jtag_tms",
                "jtag_tdi",
                "jtag_tdo",
                "jtag_tdoEnable",
                "systemReset_reset",
            ),
        ),
        (config["enableDft"], ("dft_testMode", "dft_scanEnable")),
        (
            config["enableBootStraps"],
            ("boot_resetVector", "boot_resethaltreq", "boot_mimpid"),
        ),
        (config["enableBootStraps"] and config["enableJtag"], ("boot_jtagIdcode",)),
    )
    for enabled, names in port_rules:
        if enabled:
            missing = sorted(set(names) - ports)
            if missing:
                raise ReleaseError(
                    f"{variant_name} DitDahE1 missing expected ports: {', '.join(missing)}"
                )
        else:
            unexpected = sorted(set(names) & ports)
            if unexpected:
                raise ReleaseError(
                    f"{variant_name} DitDahE1 has unexpected ports: {', '.join(unexpected)}"
                )


def audit_variant(input_dir, profile):
    raw_variant_dir = input_dir / profile.name
    variant_dir = raw_variant_dir.resolve()
    if not variant_dir.is_dir():
        raise ReleaseError(f"missing release profile input: {profile.name}")

    config_path = variant_dir / "ditdah_e1_config.json"
    if config_path.is_symlink():
        raise ReleaseError(f"symlink config is not allowed: {profile.name}")
    config = read_json(config_path)
    validate_config(config, context=f"{profile.name} config", expected=profile.config)

    rtl_entries = read_filelist(variant_dir)
    rtl_names = {entry.as_posix() for entry in rtl_entries}
    required_by_cfg, forbidden_by_cfg = expected_rtl_modules(config)
    required = required_by_cfg | set(profile.required_rtl)
    missing_rtl = sorted(required - rtl_names)
    if missing_rtl:
        raise ReleaseError(
            f"{profile.name} filelist is missing: {', '.join(missing_rtl)}"
        )
    unexpected = sorted(forbidden_by_cfg & rtl_names)
    if unexpected:
        raise ReleaseError(
            f"{profile.name} filelist contains forbidden RTL: {', '.join(unexpected)}"
        )

    declared_modules = set()
    top_text = None
    for entry in rtl_entries:
        raw_path = variant_dir / entry
        if raw_path.is_symlink():
            raise ReleaseError(f"symlink RTL file is not allowed: {entry}")
        path = raw_path.resolve()
        try:
            path.relative_to(variant_dir)
        except ValueError as exc:
            raise ReleaseError(f"RTL path escapes profile directory: {entry}") from exc
        if not path.is_file():
            raise ReleaseError(f"missing RTL file: {entry}")
        text = path.read_text(encoding="utf-8")
        audit_text(path, text)
        modules = MODULE_DECL_RE.findall(text)
        if entry.stem not in modules:
            raise ReleaseError(
                f"{profile.name} RTL file {entry} does not declare module {entry.stem}"
            )
        overlap = declared_modules & set(modules)
        if overlap:
            raise ReleaseError(
                f"{profile.name} duplicate module definitions: {', '.join(sorted(overlap))}"
            )
        declared_modules.update(modules)
        if entry.as_posix() == f"{TOP_MODULE}.sv":
            top_text = text

    if top_text is not None:
        audit_top_ports(profile.name, config, top_text)
    audit_text(config_path, config_path.read_text(encoding="utf-8"))
    return variant_dir, config, rtl_entries


def manifest_files(root, paths):
    return [
        {
            "path": path.relative_to(root).as_posix(),
            "sha256": sha256(path),
            "size": path.stat().st_size,
        }
        for path in sorted(paths, key=lambda item: item.relative_to(root).as_posix())
    ]


def write_archive(root, archive_path, epoch):
    with archive_path.open("wb") as raw_file:
        with gzip.GzipFile(
            filename="",
            mode="wb",
            compresslevel=9,
            fileobj=raw_file,
            mtime=epoch,
        ) as gzip_file:
            with tarfile.open(
                fileobj=gzip_file, mode="w", format=tarfile.USTAR_FORMAT
            ) as archive:
                paths = [
                    root,
                    *sorted(
                        root.rglob("*"),
                        key=lambda path: path.relative_to(root).as_posix(),
                    ),
                ]
                for path in paths:
                    if path.is_symlink() or not (path.is_dir() or path.is_file()):
                        raise ReleaseError(f"unsupported archive member: {path.name}")
                    arcname = Path(root.name) / path.relative_to(root)
                    info = archive.gettarinfo(str(path), arcname.as_posix())
                    info.uid = 0
                    info.gid = 0
                    info.uname = "root"
                    info.gname = "root"
                    info.mtime = epoch
                    info.mode = 0o755 if path.is_dir() else 0o644
                    if path.is_file():
                        with path.open("rb") as source:
                            archive.addfile(info, source)
                    else:
                        archive.addfile(info)


def stage_variant(input_dir, output_dir, license_path, tag, commit, epoch, profile):
    variant_dir, config, rtl_entries = audit_variant(input_dir, profile)
    asset_stem = profile.archive_stem(tag)
    archive_path = output_dir / profile.archive_name(tag)

    with tempfile.TemporaryDirectory(prefix="ditdah-e1-release-") as temporary:
        root = Path(temporary) / asset_stem
        root.mkdir()
        copied = []
        for entry in rtl_entries:
            destination = root / entry
            destination.parent.mkdir(parents=True, exist_ok=True)
            destination.write_bytes((variant_dir / entry).read_bytes())
            copied.append(destination)

        filelist_path = root / "filelist.f"
        filelist_path.write_text(
            "".join(f"{entry.as_posix()}\n" for entry in rtl_entries),
            encoding="utf-8",
        )
        copied.append(filelist_path)

        config_path = root / "ditdah_e1_config.json"
        config_path.write_text(
            json.dumps(config, indent=2, sort_keys=True) + "\n", encoding="utf-8"
        )
        copied.append(config_path)

        license_destination = root / "LICENSE"
        license_destination.write_bytes(license_path.read_bytes())
        copied.append(license_destination)

        root_resolved = root.resolve()
        for extra in profile.extra_files:
            extra_rel = Path(extra)
            if extra_rel.is_absolute() or ".." in extra_rel.parts:
                raise ReleaseError(f"unsafe release extra file path: {extra}")
            raw_source = REPO_ROOT / extra_rel
            if raw_source.is_symlink():
                raise ReleaseError(f"symlink release file is not allowed: {extra}")
            source = raw_source.resolve()
            try:
                source.relative_to(REPO_ROOT.resolve())
            except ValueError as exc:
                raise ReleaseError(f"release file escapes repository: {extra}") from exc
            if not source.is_file():
                raise ReleaseError(f"missing release file: {extra}")
            audit_text(source, source.read_text(encoding="utf-8"))
            destination = (root / extra_rel).resolve()
            try:
                destination.relative_to(root_resolved)
            except ValueError as exc:
                raise ReleaseError(f"release file escapes archive root: {extra}") from exc
            destination.parent.mkdir(parents=True, exist_ok=True)
            destination.write_bytes(source.read_bytes())
            copied.append(destination)

        eg4_filelist = None
        if profile.eg4_replacement:
            if "fpga/DitDahE1Gpr.v" not in profile.extra_files:
                raise ReleaseError(
                    f"{profile.name} eg4Replacement requires fpga/DitDahE1Gpr.v in extraFiles"
                )
            eg4_entries = [
                Path("fpga/DitDahE1Gpr.v") if entry.as_posix() == "DitDahE1Gpr.sv" else entry
                for entry in rtl_entries
            ]
            eg4_filelist = [entry.as_posix() for entry in eg4_entries]
            eg4_path = root / "filelist_eg4.f"
            eg4_path.write_text(
                "".join(f"{name}\n" for name in eg4_filelist),
                encoding="utf-8",
            )
            copied.append(eg4_path)

        manifest = {
            "commit": commit,
            "configuration": config,
            "files": manifest_files(root, copied),
            "license": "MIT",
            "mabi": profile.mabi,
            "march": profile.march,
            "profile": profile.name,
            "release": tag,
            "rtl_filelist": [entry.as_posix() for entry in rtl_entries],
            "schema_version": 2,
            "top_module": TOP_MODULE,
            "variant": profile.name,
        }
        if eg4_filelist is not None:
            manifest["eg4_filelist"] = eg4_filelist
        manifest_path = root / "MANIFEST.json"
        manifest_path.write_text(
            json.dumps(manifest, indent=2, sort_keys=True) + "\n",
            encoding="utf-8",
        )
        write_archive(root, archive_path, epoch)
    return archive_path


def run_tool(command, cwd, archive_name):
    try:
        completed = subprocess.run(
            command,
            cwd=cwd,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            check=False,
        )
    except FileNotFoundError as exc:
        raise ReleaseError(
            f"required verification tool is missing: {command[0]}"
        ) from exc
    if completed.returncode != 0:
        output = completed.stdout[-4000:].strip()
        raise ReleaseError(f"{command[0]} rejected {archive_name}:\n{output}")


def inspect_tar_members(archive, expected_root):
    members = archive.getmembers()
    if not members:
        raise ReleaseError("release archive is empty")
    seen = set()
    for member in members:
        name = member.name
        if name in seen:
            raise ReleaseError(f"duplicate archive member: {name}")
        seen.add(name)
        path = PurePosixPath(name)
        if path.is_absolute() or ".." in path.parts or not path.parts:
            raise ReleaseError(f"unsafe archive member path: {name}")
        if path.parts[0] != expected_root:
            raise ReleaseError(f"unexpected archive root member: {name}")
        if not (member.isdir() or member.isfile()):
            raise ReleaseError(f"unsupported archive member type: {name}")
    return members


def verify_extracted_manifest(root):
    manifest_path = root / "MANIFEST.json"
    if not manifest_path.is_file() or manifest_path.is_symlink():
        raise ReleaseError("release archive is missing MANIFEST.json")
    manifest = read_json(manifest_path)
    if not isinstance(manifest, dict):
        raise ReleaseError("MANIFEST.json must be a JSON object")
    listed = manifest.get("files")
    if not isinstance(listed, list) or not listed:
        raise ReleaseError("MANIFEST.json files must be a non-empty list")
    root_resolved = root.resolve()
    expected_paths = set()
    for entry in listed:
        if not isinstance(entry, dict):
            raise ReleaseError("MANIFEST.json file entry must be a JSON object")
        rel_path = entry.get("path")
        if not isinstance(rel_path, str) or not rel_path:
            raise ReleaseError("MANIFEST.json file entry is missing a valid path")
        posix_rel = PurePosixPath(rel_path)
        if posix_rel.is_absolute() or ".." in posix_rel.parts or rel_path == "MANIFEST.json":
            raise ReleaseError(f"MANIFEST.json contains unsafe path: {rel_path}")
        if rel_path in expected_paths:
            raise ReleaseError(f"MANIFEST.json contains duplicate path: {rel_path}")
        expected_digest = entry.get("sha256")
        if not isinstance(expected_digest, str) or not re.fullmatch(r"[0-9a-f]{64}", expected_digest):
            raise ReleaseError(f"MANIFEST.json has invalid sha256 for {rel_path}")
        expected_size = entry.get("size", entry.get("size_bytes"))
        if not is_exact_int(expected_size) or expected_size < 0:
            raise ReleaseError(f"MANIFEST.json has invalid size for {rel_path}")
        raw_target = root / rel_path
        if raw_target.is_symlink():
            raise ReleaseError(f"MANIFEST.json references symlink: {rel_path}")
        target = raw_target.resolve()
        try:
            target.relative_to(root_resolved)
        except ValueError as exc:
            raise ReleaseError(f"MANIFEST.json path escapes archive root: {rel_path}") from exc
        if not target.is_file():
            raise ReleaseError(f"manifest references missing file: {rel_path}")
        if sha256(target) != expected_digest:
            raise ReleaseError(f"manifest hash mismatch for {rel_path}")
        if target.stat().st_size != expected_size:
            raise ReleaseError(f"manifest size mismatch for {rel_path}")
        expected_paths.add(rel_path)

    actual_paths = {
        path.relative_to(root).as_posix()
        for path in root.rglob("*")
        if path.is_file() and path.name != "MANIFEST.json"
    }
    if actual_paths != expected_paths:
        extra = sorted(actual_paths - expected_paths)
        missing = sorted(expected_paths - actual_paths)
        raise ReleaseError(
            f"archive file set differs from manifest (extra={extra}, missing={missing})"
        )


def verify_archive(archive_path):
    expected_root = archive_path.name.removesuffix(".tar.gz")
    with tempfile.TemporaryDirectory(prefix="ditdah-e1-release-check-") as temporary:
        temporary_path = Path(temporary)
        with tarfile.open(archive_path, mode="r:gz") as archive:
            inspect_tar_members(archive, expected_root)
            archive.extractall(temporary_path, filter="data")
        root = temporary_path / expected_root
        verify_extracted_manifest(root)

        for path in sorted(root.rglob("*")):
            if path.is_file():
                audit_text(path, path.read_text(encoding="utf-8"))

        commands = (
            [
                "iverilog",
                "-g2012",
                "-tnull",
                "-s",
                TOP_MODULE,
                "-f",
                "filelist.f",
            ],
            [
                "verilator",
                "--lint-only",
                "--top-module",
                TOP_MODULE,
                "--Mdir",
                str(temporary_path / "obj_dir"),
                "-f",
                "filelist.f",
            ],
        )
        for command in commands:
            run_tool(command, root, archive_path.name)

        eg4_filelist = root / "filelist_eg4.f"
        if eg4_filelist.is_file():
            eg4_entries = read_filelist(
                root, filename="filelist_eg4.f", allowed_suffixes=(".sv", ".v")
            )
            eg4_names = [entry.as_posix() for entry in eg4_entries]
            if "DitDahE1Gpr.sv" in eg4_names:
                raise ReleaseError(
                    f"{archive_path.name} filelist_eg4.f must exclude DitDahE1Gpr.sv"
                )
            if "fpga/DitDahE1Gpr.v" not in eg4_names or f"{TOP_MODULE}.sv" not in eg4_names:
                raise ReleaseError(
                    f"{archive_path.name} filelist_eg4.f is missing required EG4 files"
                )
            mock_sv = temporary_path / "mock_eg4_sv.v"
            mock_v2005 = temporary_path / "mock_eg4_v2005.v"
            mock_sv.write_text(MOCK_EG4_SV, encoding="utf-8")
            mock_v2005.write_text(MOCK_EG4_V2005, encoding="utf-8")
            eg4_commands = (
                [
                    "iverilog",
                    "-g2012",
                    "-tnull",
                    "-s",
                    TOP_MODULE,
                    "-f",
                    "filelist_eg4.f",
                    str(mock_sv),
                ],
                [
                    "iverilog",
                    "-g2005",
                    "-tnull",
                    "-s",
                    "DitDahE1Gpr",
                    "fpga/DitDahE1Gpr.v",
                    str(mock_v2005),
                ],
                [
                    "verilator",
                    "--lint-only",
                    "--top-module",
                    TOP_MODULE,
                    "--Mdir",
                    str(temporary_path / "obj_dir_eg4"),
                    "-f",
                    "filelist_eg4.f",
                    str(mock_sv),
                ],
            )
            for command in eg4_commands:
                run_tool(command, root, f"{archive_path.name} (filelist_eg4.f)")


def package_release(
    input_dir,
    output_dir,
    license_path,
    tag,
    commit,
    epoch,
    verify=False,
    profiles_path=PROFILES_PATH,
):
    if not TAG_RE.fullmatch(tag):
        raise ReleaseError(f"invalid release tag: {tag}")
    if not COMMIT_RE.fullmatch(commit):
        raise ReleaseError(f"invalid commit digest: {commit}")
    if epoch < 0 or epoch > 0xFFFFFFFF:
        raise ReleaseError(f"invalid source date epoch: {epoch}")
    if not license_path.is_file() or license_path.is_symlink():
        raise ReleaseError(f"missing license: {license_path}")

    profiles = load_profiles(profiles_path)
    output_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(
        prefix="ditdah-e1-release-output-", dir=output_dir.parent
    ) as temporary:
        temporary_output = Path(temporary)
        temporary_archives = [
            stage_variant(
                input_dir,
                temporary_output,
                license_path,
                tag,
                commit,
                epoch,
                profile,
            )
            for profile in profiles
        ]

        if verify:
            for archive_path in temporary_archives:
                verify_archive(archive_path)

        temporary_checksum = temporary_output / "SHA256SUMS"
        temporary_checksum.write_text(
            "".join(f"{sha256(path)}  {path.name}\n" for path in temporary_archives),
            encoding="utf-8",
        )

        archives = []
        for temporary_archive in temporary_archives:
            destination = output_dir / temporary_archive.name
            temporary_archive.replace(destination)
            archives.append(destination)
        checksum_path = output_dir / temporary_checksum.name
        temporary_checksum.replace(checksum_path)
    return archives, checksum_path


def render_release_notes(tag, profiles=None):
    selected = load_profiles() if profiles is None else profiles
    lines = [
        "Synthesizable SystemVerilog (`.sv`) RTL archives for DitDah-E1 (`DitDahE1` top module). All profiles omit verification trace ports and assertions.",
        "",
        "| Download | Scenario | Compiler flags |",
        "| --- | --- | --- |",
    ]
    for profile in selected:
        flags = f"`-march={profile.march} -mabi={profile.mabi}`"
        lines.append(
            f"| `{profile.archive_name(tag)}` | {profile.description} | {flags} |"
        )
    lines.extend(
        [
            "",
            "### Integration notes",
            "",
            "- Archives deliver SystemVerilog (`.sv`); Verilog-2001 compatibility and physical signoff are not claimed.",
            "- When prefetch is enabled (`prefetchWindowBits=16`), map the aligned 64 KiB window containing the reset vector to side-effect-free executable memory.",
            "- For Anlogic EG4 in `-fpga-prototype`, compile `filelist_eg4.f` instead of `filelist.f` (substituting `fpga/DitDahE1Gpr.v` for `DitDahE1Gpr.sv`), supply the vendor `EG_LOGIC_DRAM` primitive, and adapt `fpga/ditdah_e1.sdc` to your top-level clock net.",
            "- In `-full`, replace the placeholder `jtagIdcode=1` (or drive `boot_jtagIdcode`) with a device-specific odd 32-bit IDCODE before tapeout.",
            "- Download `SHA256SUMS` beside the archives and run `sha256sum -c SHA256SUMS`.",
            "",
            f"### Migration from v1.7.0 to {tag}",
            "",
            f"| v1.7.0 archive | {tag} replacement | Notes |",
            "| --- | --- | --- |",
            f"| `ditdah-e1-v1.7.0.tar.gz` | `ditdah-e1-{tag}-fpga-prototype.tar.gz` | Same core configuration via `filelist.f` |",
            f"| `ditdah-e1-v1.7.0-fpga.tar.gz` | `ditdah-e1-{tag}-fpga-prototype.tar.gz` | Use `filelist_eg4.f` and `fpga/ditdah_e1.sdc` |",
            f"| `ditdah-e1-v1.7.0-minimal.tar.gz` | `ditdah-e1-{tag}-minimal.tar.gz` | Same RV32E + Zicsr demand-fetch core |",
            f"| `ditdah-e1-v1.7.0-compressed.tar.gz` | `ditdah-e1-{tag}-sensor-hub.tar.gz` | Adds `Zcb` on top of compressed default core |",
            f"| `ditdah-e1-v1.7.0-jtag.tar.gz` | `ditdah-e1-{tag}-full.tar.gz` | Review new PMP, DFT, warm-reset, AON-clock, strap, and NMI ports |",
            f"| `ditdah-e1-v1.7.0-full.tar.gz` | `ditdah-e1-{tag}-full.tar.gz` | Review new Zcb, PMP8, DFT, wakeup, and clock-mux ports |",
            "",
        ]
    )
    return "\n".join(lines)


def verify_release_dir(directory, tag, profiles=None):
    selected = load_profiles() if profiles is None else profiles
    names = asset_names(tag, selected)
    entries = list(directory.iterdir())
    if {path.name for path in entries} != set(names) or any(
        path.is_symlink() or not path.is_file() for path in entries
    ):
        raise ReleaseError("release directory contains missing, extra, or non-regular files")
    expected_sums = "".join(
        f"{sha256(directory / name)}  {name}\n" for name in names[:-1]
    )
    if (directory / "SHA256SUMS").read_text(encoding="utf-8") != expected_sums:
        raise ReleaseError("SHA256SUMS does not match release archives")
    return {name: "sha256:" + sha256(directory / name) for name in names}


def gh_json(*args):
    completed = subprocess.run(
        ["gh", "api", *args],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
        check=False,
    )
    if completed.returncode != 0:
        raise ReleaseError(completed.stderr.strip() or f"gh api failed: {' '.join(args)}")
    return json.loads(completed.stdout)


def require_tag(repo, tag, tag_object):
    ref = gh_json(f"repos/{repo}/git/ref/tags/{tag}")["object"]
    if ref.get("type") != "tag" or ref.get("sha") != tag_object:
        raise ReleaseError("remote tag differs from the verified signed tag object")


def find_release(repo, tag):
    pages = gh_json(f"repos/{repo}/releases", "--paginate", "--slurp")
    return next(
        (release for page in pages for release in page if release.get("tag_name") == tag),
        None,
    )


def release_assets(repo, release_id):
    pages = gh_json(f"repos/{repo}/releases/{release_id}/assets", "--paginate", "--slurp")
    assets = {}
    for page in pages:
        for asset in page:
            name = asset["name"]
            if name in assets or asset.get("state") != "uploaded" or not asset.get("digest"):
                raise ReleaseError(f"incomplete, duplicate, or undigested release asset: {name}")
            assets[name] = asset["digest"]
    return assets


def publish_release(directory, tag, repo, tag_object, profiles_path=PROFILES_PATH):
    if not TAG_RE.fullmatch(tag) or tag == "v0.0.0":
        raise ReleaseError(f"refusing to publish invalid or dry-run tag: {tag}")
    if not TAG_OBJECT_RE.fullmatch(tag_object):
        raise ReleaseError(f"invalid signed tag object ID: {tag_object}")

    profiles = load_profiles(profiles_path)
    expected = verify_release_dir(directory, tag, profiles)
    title = f"DitDah-E1 {tag}"
    notes = render_release_notes(tag, profiles)

    require_tag(repo, tag, tag_object)
    release = find_release(repo, tag)
    if release is None:
        completed = subprocess.run(
            [
                "gh",
                "release",
                "create",
                tag,
                "--repo",
                repo,
                "--verify-tag",
                "--draft",
                "--title",
                title,
                "--notes",
                notes,
            ],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
            check=False,
        )
        if completed.returncode != 0:
            raise ReleaseError(completed.stderr.strip() or "gh release create failed")
        for delay in (0, 1, 2, 4, 8):
            if delay:
                time.sleep(delay)
            release = find_release(repo, tag)
            if release is not None:
                break
    if release is None:
        raise ReleaseError(f"release draft {tag} is absent from the release list")
    if not release.get("draft"):
        raise ReleaseError(f"release already published: {tag}")
    if release.get("name") != title or (release.get("body") or "").rstrip() != notes.rstrip():
        raise ReleaseError("GitHub Release draft title or notes differ from prepared text")

    assets = release_assets(repo, release["id"])
    if any(expected.get(name) != value for name, value in assets.items()):
        raise ReleaseError("GitHub Release draft contains unexpected files or digests")

    missing = sorted(expected.keys() - assets.keys())
    if missing:
        completed = subprocess.run(
            [
                "gh",
                "release",
                "upload",
                tag,
                "--repo",
                repo,
                *(str(directory / name) for name in missing),
            ],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
            check=False,
        )
        if completed.returncode != 0:
            raise ReleaseError(completed.stderr.strip() or "gh release upload failed")
        assets = release_assets(repo, release["id"])

    if assets != expected:
        raise ReleaseError("GitHub Release asset verification failed")

    require_tag(repo, tag, tag_object)
    published = gh_json(
        f"repos/{repo}/releases/{release['id']}",
        "--method",
        "PATCH",
        "-f",
        f"tag_name={tag}",
        "-F",
        "draft=false",
    )
    if published.get("draft") or published.get("tag_name") != tag:
        raise ReleaseError("GitHub did not confirm publication of the verified release")
    return published


def git_output(*args):
    completed = subprocess.run(
        ["git", *args],
        cwd=REPO_ROOT,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
        check=False,
    )
    if completed.returncode != 0:
        raise ReleaseError(completed.stderr.strip() or "git command failed")
    return completed.stdout.strip()


def main(argv=None):
    argv = sys.argv[1:] if argv is None else argv
    if argv and argv[0] == "publish":
        parser = argparse.ArgumentParser(
            prog="package_release.py publish",
            description="Verify and publish GitHub Release assets",
        )
        parser.add_argument("--tag", required=True)
        parser.add_argument("--out-dir", type=Path, required=True)
        parser.add_argument("--repo", required=True)
        parser.add_argument("--tag-object", required=True)
        parser.add_argument("--profiles", type=Path, default=PROFILES_PATH)
        args = parser.parse_args(argv[1:])
        try:
            publish_release(
                args.out_dir.resolve(),
                args.tag,
                args.repo,
                args.tag_object,
                profiles_path=args.profiles.resolve(),
            )
        except (ReleaseError, ValueError) as exc:
            print(f"release publish error: {exc}", file=sys.stderr)
            return 1
        print(f"Verified and published release assets for {args.repo} {args.tag}")
        return 0

    if argv and argv[0] == "notes":
        parser = argparse.ArgumentParser(
            prog="package_release.py notes",
            description="Print generated GitHub Release notes",
        )
        parser.add_argument("--tag", required=True)
        parser.add_argument("--profiles", type=Path, default=PROFILES_PATH)
        args = parser.parse_args(argv[1:])
        try:
            if not TAG_RE.fullmatch(args.tag):
                raise ReleaseError(f"invalid release tag: {args.tag}")
            print(render_release_notes(args.tag, load_profiles(args.profiles.resolve())))
        except (ReleaseError, ValueError) as exc:
            print(f"release notes error: {exc}", file=sys.stderr)
            return 1
        return 0

    parser = argparse.ArgumentParser(
        description="Package production RTL release profiles"
    )
    parser.add_argument("--tag", required=True)
    parser.add_argument("--commit")
    parser.add_argument("--source-date-epoch", type=int)
    parser.add_argument(
        "--input-dir", type=Path, default=REPO_ROOT / "result" / "release-inputs"
    )
    parser.add_argument(
        "--out-dir", type=Path, default=REPO_ROOT / "result" / "release"
    )
    parser.add_argument("--license", type=Path, default=REPO_ROOT / "LICENSE")
    parser.add_argument("--profiles", type=Path, default=PROFILES_PATH)
    parser.add_argument("--verify", action="store_true")
    args = parser.parse_args(argv)

    try:
        commit = args.commit or git_output("rev-parse", "HEAD")
        epoch = args.source_date_epoch
        if epoch is None:
            epoch = int(git_output("show", "-s", "--format=%ct", commit))
        archives, checksum_path = package_release(
            args.input_dir.resolve(),
            args.out_dir.resolve(),
            args.license.resolve(),
            args.tag,
            commit,
            epoch,
            verify=args.verify,
            profiles_path=args.profiles.resolve(),
        )
    except (ReleaseError, ValueError) as exc:
        print(f"release package error: {exc}", file=sys.stderr)
        return 1

    for path in [*archives, checksum_path]:
        print(path)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
