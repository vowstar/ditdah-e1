# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT

import hashlib
import json
import sys
import tarfile
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))

import package_release  # noqa: E402

TAG = "v2.0.0"
COMMIT = "a" * 40
TAG_OBJECT = "b" * 40
EPOCH = 1_700_000_000

EXPECTED_ARCHIVES = [
    f"ditdah-e1-{TAG}-minimal.tar.gz",
    f"ditdah-e1-{TAG}-sensor-hub.tar.gz",
    f"ditdah-e1-{TAG}-power-manager.tar.gz",
    f"ditdah-e1-{TAG}-fpga-prototype.tar.gz",
    f"ditdah-e1-{TAG}-full.tar.gz",
]


def top_module_sv(config, extra_line=""):
    ports = [
        "input clock_clock",
        "input reset_reset",
        "output status_trap",
        "output status_busy",
        "output status_sleep",
        "output status_irqPending",
    ]
    if config["enableAonClock"]:
        ports.append("input aonClock_clock")
    if config["enableWarmReset"]:
        ports.append("input warmReset_reset")
    if config["enableNmi"]:
        ports.extend(["input nmi_nmi", "input [31:0] nmi_nmiVector"])
    if any(
        config[k]
        for k in (
            "enableJtag",
            "enableWarmReset",
            "enableBootStraps",
            "enableNmi",
            "enableAonClock",
        )
    ):
        ports.extend(
            ["output status_halted", "output status_lockup", "output status_debugWake"]
        )
    if config["enableJtag"]:
        ports.extend(
            [
                "input jtag_tck",
                "input jtag_trstN",
                "input jtag_tms",
                "input jtag_tdi",
                "output jtag_tdo",
                "output jtag_tdoEnable",
                "output systemReset_reset",
            ]
        )
    if config["enableDft"]:
        ports.extend(["input dft_testMode", "input dft_scanEnable"])
    if config["enableBootStraps"]:
        ports.extend(
            [
                "input [31:0] boot_resetVector",
                "input boot_resethaltreq",
                "input [31:0] boot_mimpid",
            ]
        )
        if config["enableJtag"]:
            ports.append("input [31:0] boot_jtagIdcode")
    port_block = ",\n  ".join(ports)
    body = f"  {extra_line}\n" if extra_line else ""
    return f"module DitDahE1(\n  {port_block}\n);\n{body}endmodule\n"


def write_profile_input(root, profile, extra_top_line=""):
    variant = root / profile.name
    variant.mkdir(parents=True)
    config = dict(profile.config)
    (variant / "ditdah_e1_config.json").write_text(
        json.dumps(config, indent=2, sort_keys=True) + "\n", encoding="utf-8"
    )
    files = ["DitDahE1.sv", "DitDahE1Gpr.sv"]
    if config["enableJtag"]:
        files.extend(["DitDahE1DebugModule.sv", "DitDahE1JtagDtm.sv"])
    if config["enableJtag"] and config["enableDft"]:
        files.append("DitDahE1ClockMux.sv")
    (variant / "filelist.f").write_text("\n".join(files) + "\n", encoding="utf-8")
    for filename in files:
        if filename == "DitDahE1.sv":
            content = top_module_sv(config, extra_line=extra_top_line)
        else:
            module = Path(filename).stem
            content = f"module {module};\nendmodule\n"
        (variant / filename).write_text(content, encoding="utf-8")
    (variant / "DitDahE1_DV.sv").write_text(
        "module DitDahE1_DV; endmodule\n", encoding="utf-8"
    )
    (variant / "DitDahE1.dd").write_text("debug metadata\n", encoding="utf-8")


def release_fixture(tmp_path):
    input_dir = tmp_path / "inputs"
    for profile in package_release.load_profiles():
        write_profile_input(input_dir, profile)
    license_path = tmp_path / "LICENSE"
    license_path.write_text("MIT License\n", encoding="utf-8")
    return input_dir, license_path


def package(tmp_path, output_name="release", tag=TAG):
    input_dir, license_path = release_fixture(tmp_path)
    return package_release.package_release(
        input_dir,
        tmp_path / output_name,
        license_path,
        tag,
        COMMIT,
        EPOCH,
    )


def test_package_release_builds_five_scenario_archives_without_unsuffixed(tmp_path):
    archives, checksum_path = package(tmp_path)

    assert [path.name for path in archives] == EXPECTED_ARCHIVES
    assert f"ditdah-e1-{TAG}.tar.gz" not in [path.name for path in archives]

    checksum_lines = checksum_path.read_text(encoding="utf-8").splitlines()
    assert [line.split()[1] for line in checksum_lines] == EXPECTED_ARCHIVES
    assert len(list((tmp_path / "release").iterdir())) == 6

    with tarfile.open(archives[0], "r:gz") as archive:
        names = set(archive.getnames())
        root = f"ditdah-e1-{TAG}-minimal"
        assert f"{root}/DitDahE1.sv" in names
        assert f"{root}/DitDahE1Gpr.sv" in names
        assert f"{root}/MANIFEST.json" in names
        assert f"{root}/DitDahE1_DV.sv" not in names
        assert f"{root}/DitDahE1.dd" not in names
        manifest = json.load(archive.extractfile(f"{root}/MANIFEST.json"))
        assert manifest["profile"] == "minimal"
        assert manifest["top_module"] == "DitDahE1"
        assert manifest["configuration"]["enableTrace"] is False
        assert manifest["configuration"]["enableJtag"] is False

    with tarfile.open(archives[3], "r:gz") as archive:
        names = set(archive.getnames())
        root = f"ditdah-e1-{TAG}-fpga-prototype"
        assert f"{root}/DitDahE1.sv" in names
        assert f"{root}/DitDahE1Gpr.sv" in names
        assert f"{root}/fpga/DitDahE1Gpr.v" in names
        assert f"{root}/fpga/ditdah_e1.sdc" in names
        assert f"{root}/filelist.f" in names
        assert f"{root}/filelist_eg4.f" in names
        eg4_list = archive.extractfile(f"{root}/filelist_eg4.f").read().decode("utf-8").splitlines()
        assert "fpga/DitDahE1Gpr.v" in eg4_list
        assert "DitDahE1Gpr.sv" not in eg4_list
        manifest = json.load(archive.extractfile(f"{root}/MANIFEST.json"))
        assert manifest["eg4_filelist"] == eg4_list
        manifest_paths = {entry["path"] for entry in manifest["files"]}
        assert {"fpga/DitDahE1Gpr.v", "fpga/ditdah_e1.sdc", "filelist_eg4.f"}.issubset(manifest_paths)

    with tarfile.open(archives[4], "r:gz") as archive:
        names = set(archive.getnames())
        root = f"ditdah-e1-{TAG}-full"
        for expected_sv in (
            "DitDahE1.sv",
            "DitDahE1Gpr.sv",
            "DitDahE1DebugModule.sv",
            "DitDahE1JtagDtm.sv",
            "DitDahE1ClockMux.sv",
        ):
            assert f"{root}/{expected_sv}" in names
        manifest = json.load(archive.extractfile(f"{root}/MANIFEST.json"))
        assert manifest["profile"] == "full"
        assert manifest["configuration"]["enableJtag"] is True
        assert manifest["configuration"]["enableDft"] is True
        assert manifest["configuration"]["pmpEntries"] == 8


def test_package_release_is_deterministic_and_allows_dry_run_tag(tmp_path):
    input_dir, license_path = release_fixture(tmp_path)
    first, sums_first = package_release.package_release(
        input_dir, tmp_path / "first", license_path, "v0.0.0", COMMIT, EPOCH
    )
    second, sums_second = package_release.package_release(
        input_dir, tmp_path / "second", license_path, "v0.0.0", COMMIT, EPOCH
    )

    assert [path.read_bytes() for path in first] == [
        path.read_bytes() for path in second
    ]
    assert sums_first.read_bytes() == sums_second.read_bytes()


@pytest.mark.parametrize(
    "bad_tag",
    ["ci-deadbeef", "v01.2.3", "v1.2", "v1.2.3-rc1", "1.2.3", "v1.2.3+meta"],
)
def test_strict_semver_tag_validation(tmp_path, bad_tag):
    input_dir, license_path = release_fixture(tmp_path)
    with pytest.raises(package_release.ReleaseError, match="invalid release tag"):
        package_release.package_release(
            input_dir, tmp_path / "out", license_path, bad_tag, COMMIT, EPOCH
        )


@pytest.mark.parametrize(
    "profile_name,key,value,match",
    [
        ("minimal", "enableTrace", True, "enableTrace"),
        ("minimal", "enableFormalLayers", True, "enableFormalLayers"),
        ("minimal", "pmpEntries", 3, "pmpEntries"),
        ("minimal", "resetVector", 2, "resetVector"),
        ("minimal", "enableDft", "false", "type str"),
        ("minimal", "multiplyBitsPerCycle", 3, "multiplyBitsPerCycle"),
        ("minimal", "prefetchWindowBits", 2, "prefetchWindowBits"),
        ("minimal", "enableZcb", True, "enableZcb"),
        ("full", "jtagIdcode", 2, "jtagIdcode must be odd"),
        ("sensor-hub", "enableZcb", False, "enableZcb"),
        ("power-manager", "pmpEntries", 8, "pmpEntries"),
        ("power-manager", "enableWarmReset", False, "enableWarmReset"),
        ("fpga-prototype", "enableC", True, "enableC"),
        ("full", "enableDft", False, "enableDft"),
        ("full", "enableZifencei", False, "enableZifencei"),
    ],
)
def test_strict_config_audit_rejects_invalid_and_mismatched_values(
    tmp_path, profile_name, key, value, match
):
    inputs, license_path = release_fixture(tmp_path)
    path = inputs / profile_name / "ditdah_e1_config.json"
    config = json.loads(path.read_text(encoding="utf-8"))
    config[key] = value
    path.write_text(json.dumps(config), encoding="utf-8")
    with pytest.raises(package_release.ReleaseError, match=match):
        package_release.package_release(
            inputs, tmp_path / "out", license_path, TAG, COMMIT, EPOCH
        )


def test_config_audit_rejects_unknown_and_missing_keys(tmp_path):
    inputs, license_path = release_fixture(tmp_path)
    path = inputs / "minimal" / "ditdah_e1_config.json"
    config = json.loads(path.read_text(encoding="utf-8"))
    config["unexpectedKnob"] = True
    path.write_text(json.dumps(config), encoding="utf-8")
    with pytest.raises(package_release.ReleaseError, match="unknown keys"):
        package_release.package_release(
            inputs, tmp_path / "out", license_path, TAG, COMMIT, EPOCH
        )

    del config["unexpectedKnob"]
    del config["enableAonClock"]
    path.write_text(json.dumps(config), encoding="utf-8")
    with pytest.raises(package_release.ReleaseError, match="missing keys"):
        package_release.package_release(
            inputs, tmp_path / "out", license_path, TAG, COMMIT, EPOCH
        )


@pytest.mark.parametrize(
    "snippet,match",
    [
        ("// @[/source/DitDahE1.scala:1]", "source path leaked"),
        ("// " + "/" + "home/example/project/file.scala", "source path leaked"),
        ("wire trace_pc;", "trace collateral"),
        ("wire rvfi_valid;", "trace collateral"),
        ("assert property (@(posedge clock_clock) 1'b1);", "verification directive"),
        ("assume property (@(posedge clock_clock) 1'b1);", "verification directive"),
        ("cover property (@(posedge clock_clock) 1'b1);", "verification directive"),
        ("bind DitDahE1 DitDahE1_DV dv_inst ();", "verification directive"),
    ],
)
def test_audit_text_blocks_leaks_and_verification_directives(tmp_path, snippet, match):
    inputs, license_path = release_fixture(tmp_path)
    profile = next(p for p in package_release.load_profiles() if p.name == "minimal")
    (inputs / "minimal" / "DitDahE1.sv").write_text(
        top_module_sv(profile.config, extra_line=snippet), encoding="utf-8"
    )
    with pytest.raises(package_release.ReleaseError, match=match):
        package_release.package_release(
            inputs, tmp_path / "out", license_path, TAG, COMMIT, EPOCH
        )


@pytest.mark.parametrize(
    "collateral",
    ["DitDahE1_DV.sv", "DitDahE1_Formal.sv", "layers-DitDahE1-Formal-Safety.sv"],
)
def test_package_release_rejects_verification_collateral(tmp_path, collateral):
    inputs, license_path = release_fixture(tmp_path)
    (inputs / "minimal" / "filelist.f").write_text(
        f"DitDahE1.sv\nDitDahE1Gpr.sv\n{collateral}\n", encoding="utf-8"
    )
    with pytest.raises(package_release.ReleaseError, match="verification collateral"):
        package_release.package_release(
            inputs, tmp_path / "out", license_path, TAG, COMMIT, EPOCH
        )


def test_package_release_enforces_module_and_port_membership(tmp_path):
    inputs, license_path = release_fixture(tmp_path)
    (inputs / "minimal" / "filelist.f").write_text(
        "DitDahE1.sv\nDitDahE1Gpr.sv\nDitDahE1ClockMux.sv\n", encoding="utf-8"
    )
    (inputs / "minimal" / "DitDahE1ClockMux.sv").write_text(
        "module DitDahE1ClockMux;\nendmodule\n", encoding="utf-8"
    )
    with pytest.raises(package_release.ReleaseError, match="forbidden RTL"):
        package_release.package_release(
            inputs, tmp_path / "out", license_path, TAG, COMMIT, EPOCH
        )

    inputs2, license2 = release_fixture(tmp_path / "case2")
    (inputs2 / "full" / "filelist.f").write_text(
        "DitDahE1.sv\nDitDahE1Gpr.sv\nDitDahE1DebugModule.sv\nDitDahE1JtagDtm.sv\n",
        encoding="utf-8",
    )
    with pytest.raises(package_release.ReleaseError, match="DitDahE1ClockMux.sv"):
        package_release.package_release(
            inputs2, tmp_path / "out2", license2, TAG, COMMIT, EPOCH
        )

    inputs3, license3 = release_fixture(tmp_path / "case3")
    profile_min = next(p for p in package_release.load_profiles() if p.name == "minimal")
    bad_cfg = dict(profile_min.config)
    bad_cfg["enableDft"] = True
    (inputs3 / "minimal" / "DitDahE1.sv").write_text(
        top_module_sv(bad_cfg), encoding="utf-8"
    )
    with pytest.raises(package_release.ReleaseError, match="unexpected ports"):
        package_release.package_release(
            inputs3, tmp_path / "out3", license3, TAG, COMMIT, EPOCH
        )


def test_failed_repackage_preserves_previous_assets(tmp_path):
    input_dir, license_path = release_fixture(tmp_path)
    output_dir = tmp_path / "release"
    archives, checksum_path = package_release.package_release(
        input_dir, output_dir, license_path, TAG, COMMIT, EPOCH
    )
    previous = {path.name: path.read_bytes() for path in [*archives, checksum_path]}

    config_path = input_dir / "full" / "ditdah_e1_config.json"
    config = json.loads(config_path.read_text(encoding="utf-8"))
    config["enableTrace"] = True
    config_path.write_text(json.dumps(config), encoding="utf-8")

    with pytest.raises(package_release.ReleaseError, match="enableTrace"):
        package_release.package_release(
            input_dir, output_dir, license_path, TAG, COMMIT, EPOCH
        )
    assert {path.name: path.read_bytes() for path in output_dir.iterdir()} == previous


def test_verify_release_dir_detects_tampered_checksum_or_extra_files(tmp_path):
    archives, checksum_path = package(tmp_path)
    release_dir = tmp_path / "release"
    digests = package_release.verify_release_dir(release_dir, TAG)
    assert set(digests) == {*EXPECTED_ARCHIVES, "SHA256SUMS"}

    original = checksum_path.read_text(encoding="utf-8")
    checksum_path.write_text("0" * 64 + f"  {EXPECTED_ARCHIVES[0]}\n", encoding="utf-8")
    with pytest.raises(package_release.ReleaseError, match="SHA256SUMS"):
        package_release.verify_release_dir(release_dir, TAG)

    checksum_path.write_text(original, encoding="utf-8")
    (release_dir / "extra.txt").write_text("oops", encoding="utf-8")
    with pytest.raises(package_release.ReleaseError, match="missing, extra"):
        package_release.verify_release_dir(release_dir, TAG)


def test_render_release_notes_includes_all_five_profiles_and_migration_table():
    notes = package_release.render_release_notes(TAG)
    for archive_name in EXPECTED_ARCHIVES:
        assert f"`{archive_name}`" in notes
    assert "Migration from v1.7.0 to v2.0.0" in notes
    assert "| v1.7.0 archive | v2.0.0 replacement | Notes |" in notes
    assert "ditdah-e1-v1.7.0.tar.gz" in notes
    assert "filelist_eg4.f" in notes
    assert "sha256sum -c SHA256SUMS" in notes

    next_notes = package_release.render_release_notes("v2.1.0")
    assert "Migration from v1.7.0 to v2.1.0" in next_notes
    assert "| v1.7.0 archive | v2.1.0 replacement | Notes |" in next_notes


def test_publish_release_verifies_tag_uploads_and_undrafts(tmp_path, monkeypatch):
    package(tmp_path)
    release_dir = tmp_path / "release"
    expected = package_release.verify_release_dir(release_dir, TAG)
    notes = package_release.render_release_notes(TAG)
    title = f"DitDah-E1 {TAG}"

    state = {
        "created": False,
        "draft": True,
        "assets": [],
        "patched": False,
    }

    def fake_gh_json(*args):
        endpoint = args[0]
        if endpoint == f"repos/owner/ditdah-e1/git/ref/tags/{TAG}":
            return {"object": {"type": "tag", "sha": TAG_OBJECT}}
        if endpoint == "repos/owner/ditdah-e1/releases":
            if not state["created"]:
                return [[]]
            return [[{"id": 42, "tag_name": TAG, "name": title, "body": notes, "draft": state["draft"]}]]
        if endpoint == "repos/owner/ditdah-e1/releases/42/assets":
            return [state["assets"]]
        if endpoint == "repos/owner/ditdah-e1/releases/42" and "--method" in args:
            state["draft"] = False
            state["patched"] = True
            return {"id": 42, "tag_name": TAG, "draft": False}
        raise AssertionError(f"unexpected gh_json args: {args}")

    class DummyResult:
        returncode = 0
        stdout = ""
        stderr = ""

    def fake_run(cmd, **kwargs):
        if cmd[:3] == ["gh", "release", "create"]:
            state["created"] = True
            return DummyResult()
        if cmd[:3] == ["gh", "release", "upload"]:
            for arg in cmd[6:]:
                name = Path(arg).name
                digest = "sha256:" + hashlib.sha256(Path(arg).read_bytes()).hexdigest()
                state["assets"].append({"name": name, "state": "uploaded", "digest": digest})
            return DummyResult()
        raise AssertionError(f"unexpected subprocess cmd: {cmd}")

    monkeypatch.setattr(package_release, "gh_json", fake_gh_json)
    monkeypatch.setattr(package_release.subprocess, "run", fake_run)

    published = package_release.publish_release(
        release_dir, TAG, "owner/ditdah-e1", TAG_OBJECT
    )
    assert published["draft"] is False
    assert state["patched"] is True
    assert {a["name"]: a["digest"] for a in state["assets"]} == expected

    # Refuses to overwrite an already-published release
    with pytest.raises(package_release.ReleaseError, match="already published"):
        package_release.publish_release(
            release_dir, TAG, "owner/ditdah-e1", TAG_OBJECT
        )


def test_publish_release_rejects_dry_run_tag_and_moved_remote_tag(tmp_path, monkeypatch):
    package(tmp_path)
    release_dir = tmp_path / "release"

    with pytest.raises(package_release.ReleaseError, match="dry-run"):
        package_release.publish_release(
            release_dir, "v0.0.0", "owner/ditdah-e1", TAG_OBJECT
        )

    monkeypatch.setattr(
        package_release,
        "gh_json",
        lambda *args: {"object": {"type": "tag", "sha": "c" * 40}},
    )
    with pytest.raises(package_release.ReleaseError, match="remote tag differs"):
        package_release.publish_release(
            release_dir, TAG, "owner/ditdah-e1", TAG_OBJECT
        )


def test_audit_top_ports_rejects_unparseable_top_module_header(tmp_path):
    inputs, license_path = release_fixture(tmp_path)
    (inputs / "minimal" / "DitDahE1.sv").write_text(
        "module DitDahE1;\nendmodule\n", encoding="utf-8"
    )
    with pytest.raises(package_release.ReleaseError, match="parseable module DitDahE1"):
        package_release.package_release(
            inputs, tmp_path / "out", license_path, TAG, COMMIT, EPOCH
        )


def test_verify_extracted_manifest_fails_closed_on_missing_or_malformed_manifest(tmp_path):
    root = tmp_path / "extracted"
    root.mkdir()
    sample = root / "DitDahE1.sv"
    sample.write_text("module DitDahE1(input clock_clock);\nendmodule\n", encoding="utf-8")

    # Missing MANIFEST.json
    with pytest.raises(package_release.ReleaseError, match="missing MANIFEST.json"):
        package_release.verify_extracted_manifest(root)

    # Non-list files
    manifest_path = root / "MANIFEST.json"
    manifest_path.write_text(json.dumps({"files": "not-a-list"}), encoding="utf-8")
    with pytest.raises(package_release.ReleaseError, match="non-empty list"):
        package_release.verify_extracted_manifest(root)

    # Missing sha256
    manifest_path.write_text(
        json.dumps({"files": [{"path": "DitDahE1.sv", "size": sample.stat().st_size}]}),
        encoding="utf-8",
    )
    with pytest.raises(package_release.ReleaseError, match="invalid sha256"):
        package_release.verify_extracted_manifest(root)

    # Missing size
    digest = package_release.sha256(sample)
    manifest_path.write_text(
        json.dumps({"files": [{"path": "DitDahE1.sv", "sha256": digest}]}),
        encoding="utf-8",
    )
    with pytest.raises(package_release.ReleaseError, match="invalid size"):
        package_release.verify_extracted_manifest(root)

    # Hash mismatch
    manifest_path.write_text(
        json.dumps(
            {
                "files": [
                    {
                        "path": "DitDahE1.sv",
                        "sha256": "0" * 64,
                        "size": sample.stat().st_size,
                    }
                ]
            }
        ),
        encoding="utf-8",
    )
    with pytest.raises(package_release.ReleaseError, match="hash mismatch"):
        package_release.verify_extracted_manifest(root)


def test_publish_release_resumes_partial_draft_and_uploads_only_missing(tmp_path, monkeypatch):
    package(tmp_path)
    release_dir = tmp_path / "release"
    expected = package_release.verify_release_dir(release_dir, TAG)
    notes = package_release.render_release_notes(TAG)
    title = f"DitDah-E1 {TAG}"

    preexisting_names = EXPECTED_ARCHIVES[:2]
    state = {
        "draft": True,
        "assets": [
            {"name": name, "state": "uploaded", "digest": expected[name]}
            for name in preexisting_names
        ],
        "uploaded_batch": [],
        "patched": False,
    }

    def fake_gh_json(*args):
        endpoint = args[0]
        if endpoint == f"repos/owner/ditdah-e1/git/ref/tags/{TAG}":
            return {"object": {"type": "tag", "sha": TAG_OBJECT}}
        if endpoint == "repos/owner/ditdah-e1/releases":
            return [[{"id": 99, "tag_name": TAG, "name": title, "body": notes, "draft": state["draft"]}]]
        if endpoint == "repos/owner/ditdah-e1/releases/99/assets":
            return [state["assets"]]
        if endpoint == "repos/owner/ditdah-e1/releases/99" and "--method" in args:
            state["draft"] = False
            state["patched"] = True
            return {"id": 99, "tag_name": TAG, "draft": False}
        raise AssertionError(f"unexpected gh_json args: {args}")

    class DummyResult:
        returncode = 0
        stdout = ""
        stderr = ""

    def fake_run(cmd, **kwargs):
        if cmd[:3] == ["gh", "release", "upload"]:
            for arg in cmd[6:]:
                name = Path(arg).name
                state["uploaded_batch"].append(name)
                digest = "sha256:" + hashlib.sha256(Path(arg).read_bytes()).hexdigest()
                state["assets"].append({"name": name, "state": "uploaded", "digest": digest})
            return DummyResult()
        raise AssertionError(f"unexpected subprocess cmd: {cmd}")

    monkeypatch.setattr(package_release, "gh_json", fake_gh_json)
    monkeypatch.setattr(package_release.subprocess, "run", fake_run)

    published = package_release.publish_release(
        release_dir, TAG, "owner/ditdah-e1", TAG_OBJECT
    )
    assert published["draft"] is False
    assert state["patched"] is True
    assert sorted(state["uploaded_batch"]) == sorted(
        set(expected) - set(preexisting_names)
    )


@pytest.mark.parametrize(
    "bad_asset,match",
    [
        (
            {"name": EXPECTED_ARCHIVES[0], "state": "uploaded", "digest": "sha256:" + "0" * 64},
            "unexpected files or digests",
        ),
        (
            {"name": EXPECTED_ARCHIVES[0], "state": "starter", "digest": "sha256:" + "0" * 64},
            "incomplete, duplicate, or undigested",
        ),
    ],
)
def test_publish_release_rejects_mismatched_or_incomplete_draft_asset(
    tmp_path, monkeypatch, bad_asset, match
):
    package(tmp_path)
    release_dir = tmp_path / "release"
    notes = package_release.render_release_notes(TAG)
    title = f"DitDah-E1 {TAG}"
    patched = []

    def fake_gh_json(*args):
        endpoint = args[0]
        if endpoint == f"repos/owner/ditdah-e1/git/ref/tags/{TAG}":
            return {"object": {"type": "tag", "sha": TAG_OBJECT}}
        if endpoint == "repos/owner/ditdah-e1/releases":
            return [[{"id": 77, "tag_name": TAG, "name": title, "body": notes, "draft": True}]]
        if endpoint == "repos/owner/ditdah-e1/releases/77/assets":
            return [[bad_asset]]
        if "--method" in args:
            patched.append(args)
            return {"id": 77, "tag_name": TAG, "draft": False}
        raise AssertionError(f"unexpected gh_json args: {args}")

    monkeypatch.setattr(package_release, "gh_json", fake_gh_json)
    with pytest.raises(package_release.ReleaseError, match=match):
        package_release.publish_release(
            release_dir, TAG, "owner/ditdah-e1", TAG_OBJECT
        )
    assert patched == []
