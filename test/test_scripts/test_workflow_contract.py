# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT

import re
from pathlib import Path

import yaml


ROOT = Path(__file__).resolve().parents[2]
PINNED_SHA_RE = re.compile(r"^[^/\s]+/[^@\s]+@[0-9a-f]{40}$")
RELEASE_KEY = "7EFD3BB0CF1513009738D02CAD4E34A8385E3E52"


def test_verification_workflow_contains_required_ci_contract():
    workflow = yaml.safe_load(
        (ROOT / ".github" / "workflows" / "verification.yml").read_text(encoding="utf-8")
    )

    jobs = workflow["jobs"]
    assert {"smoke", "full", "signoff", "spike-matrix", "ci-evidence"}.issubset(jobs)

    permissions = workflow["permissions"]
    assert permissions["contents"] == "read"
    assert permissions["actions"] == "read"

    dispatch_options = workflow[True]["workflow_dispatch"]["inputs"]["profile"]["options"]
    assert {"smoke", "full", "signoff", "spike-matrix", "ci-evidence"}.issubset(
        dispatch_options
    )

    smoke_run = "\n".join(str(step.get("run", "")) for step in jobs["smoke"]["steps"])
    full_run = "\n".join(str(step.get("run", "")) for step in jobs["full"]["steps"])
    signoff_run = "\n".join(str(step.get("run", "")) for step in jobs["signoff"]["steps"])
    ci_evidence_run = "\n".join(
        str(step.get("run", "")) for step in jobs["ci-evidence"]["steps"]
    )
    assert "make verify-ci-smoke" in smoke_run
    assert "make verify" in full_run
    assert "make verify-signoff" in signoff_run
    assert "make audit-ci-remote" in ci_evidence_run
    assert "make audit-gaps" in ci_evidence_run

    signoff_artifact_paths = next(
        step for step in jobs["signoff"]["steps"] if "upload-artifact" in step.get("uses", "")
    )["with"]["path"]
    ci_evidence_artifact_paths = next(
        step
        for step in jobs["ci-evidence"]["steps"]
        if "upload-artifact" in step.get("uses", "")
    )["with"]["path"]
    assert "result/verification/**" in signoff_artifact_paths
    assert "result/riscv_dv/**" in signoff_artifact_paths
    assert "result/iss/**" in signoff_artifact_paths
    assert "result/verification/**" in ci_evidence_artifact_paths


def test_release_workflow_enforces_signed_tag_pinned_actions_and_verified_publish():
    workflow = yaml.safe_load(
        (ROOT / ".github" / "workflows" / "release.yml").read_text(encoding="utf-8")
    )

    trigger = workflow[True]
    assert trigger["push"]["tags"] == ["v*"]
    assert "workflow_dispatch" in trigger
    assert workflow["permissions"]["contents"] == "read"
    assert set(workflow["jobs"]) == {"build", "publish"}

    build = workflow["jobs"]["build"]
    publish = workflow["jobs"]["publish"]
    assert build["runs-on"] == "ubuntu-24.04"
    assert publish["runs-on"] == "ubuntu-24.04"
    assert publish["needs"] == "build"
    assert publish["if"] == "github.event_name == 'push' && github.ref_type == 'tag'"
    assert publish["permissions"] == {"contents": "write"}

    for job in (build, publish):
        for step in job["steps"]:
            uses = step.get("uses")
            if uses:
                assert PINNED_SHA_RE.fullmatch(uses), f"unpinned action: {uses}"
                if uses.startswith("actions/checkout@"):
                    assert step["with"]["persist-credentials"] is False

    step_names = [step["name"] for step in build["steps"]]
    verify_idx = step_names.index("Verify Release Source")
    nix_idx = step_names.index("Install Nix")
    assert verify_idx < nix_idx

    verify_step = build["steps"][verify_idx]
    assert verify_step["env"]["RELEASE_KEY"] == RELEASE_KEY
    assert "git verify-tag --raw" in verify_step["run"]
    assert "VALIDSIG" in verify_step["run"]
    assert "version=v0.0.0" in verify_step["run"]

    build_run = "\n".join(str(step.get("run", "")) for step in build["steps"])
    assert "reuse lint" in build_run
    assert "test_package_release.py" in build_run
    assert "test_workflow_contract.py" in build_run
    assert "nix build -L .#release-inputs" in build_run
    assert "scripts/package_release.py" in build_run
    assert "--verify" in build_run

    cache_step = next(
        step for step in build["steps"] if "cache-nix-action" in step.get("uses", "")
    )
    assert (
        cache_step["with"]["save"]
        == "${{ github.event_name == 'workflow_dispatch' && github.ref_name == github.event.repository.default_branch }}"
    )

    download_step = next(
        step for step in publish["steps"] if "download-artifact" in step.get("uses", "")
    )
    assert download_step["with"]["artifact-ids"] == "${{ needs.build.outputs.artifact-id }}"

    publish_run = "\n".join(str(step.get("run", "")) for step in publish["steps"])
    assert "scripts/package_release.py publish" in publish_run
    assert '--tag-object "$TAG_OBJECT"' in publish_run


def test_release_cache_is_scoped_to_trusted_default_branch_updates():
    workflow = yaml.safe_load(
        (ROOT / ".github" / "workflows" / "release-cache.yml").read_text(
            encoding="utf-8"
        )
    )

    trigger = workflow[True]
    assert trigger["push"]["branches"] == ["main"]
    assert {
        "flake.nix",
        "flake.lock",
        "release/profiles.json",
        "ditdah_e1/**",
        "fpga/**",
        "scripts/package_release.py",
    }.issubset(trigger["push"]["paths"])
    assert workflow["permissions"]["contents"] == "read"
    assert workflow["permissions"]["actions"] == "write"

    warm = workflow["jobs"]["warm"]
    assert warm["runs-on"] == "ubuntu-24.04"
    for step in warm["steps"]:
        uses = step.get("uses")
        if uses:
            assert PINNED_SHA_RE.fullmatch(uses), f"unpinned action: {uses}"
            if uses.startswith("actions/checkout@"):
                assert step["with"]["persist-credentials"] is False

    cache_step = next(
        step for step in warm["steps"] if "cache-nix-action" in step.get("uses", "")
    )
    assert cache_step["with"]["gc-max-store-size-linux"] == "14G"
    assert cache_step["with"]["purge"] is True
    warm_run = "\n".join(str(step.get("run", "")) for step in warm["steps"])
    assert "nix build -L .#release-inputs" in warm_run
    assert "reuse lint" in warm_run
    assert "--tag v0.0.0" in warm_run
    assert "--verify" in warm_run


def test_release_cache_writer_and_reader_share_source_sensitive_keys():
    workflows = {
        name: yaml.safe_load((ROOT / ".github/workflows" / name).read_text(encoding="utf-8"))
        for name in ("release.yml", "release-cache.yml")
    }
    keys = []
    for workflow in workflows.values():
        for job in workflow["jobs"].values():
            for step in job["steps"]:
                if "cache-nix-action" in step.get("uses", ""):
                    keys.append(step["with"]["primary-key"])
    assert len(keys) == 2
    assert keys[0] == keys[1]
    for pattern in (
        "runner.os",
        "runner.arch",
        "ubuntu-24.04",
        "release/profiles.json",
        "ditdah_e1/**",
        "fpga/**",
        "scripts/package_release.py",
    ):
        assert pattern in keys[0]
