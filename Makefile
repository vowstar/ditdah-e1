# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT

.PHONY: audit-ci-action-refs audit-ci-github-auth audit-ci-publish-readiness audit-ci-remote audit-ci-remote-preflight audit-completion audit-gaps audit-jtag-ppa audit-tools audit-trace-config build build-formal-layers build-jtag build-syntheke build-trace bench bench-score ci-remote-closure ci-remote-dispatch ci-remote-publish coverage formal formal-jtag formal-layers package-release signoff-coverage test test-jtag test-model test-isa test-scripts test-syntheke test-isa-rtl verify verify-ci-smoke verify-compliance verify-iss verify-riscv-dv verify-rvfi verify-rvfi-lite verify-sail-highmem verify-sail-matrix verify-sail-smoke verify-smoke verify-rtl verify-signoff verify-spike-highmem verify-spike-rv32e-strict verify-spike-smoke verify-spike-matrix clean

BENCH_FREQ_MHZ ?= 100
BENCH_COREMARK_ITERATIONS ?= 200
BENCH_DHRYSTONE_RUNS ?= 100000
CI_ACTION_REF_ARGS ?=
CI_GITHUB_AUTH_ARGS ?=
CI_PUBLISH_READINESS_ARGS ?=
CI_REMOTE_PREFLIGHT_ARGS ?=
CI_REMOTE_ARGS ?=
CI_REMOTE_DISPATCH_ARGS ?= --profiles smoke ci-evidence --wait
CI_REMOTE_CLOSURE_ARGS ?=
CI_REMOTE_PUBLISH_ARGS ?=
RELEASE_TAG ?= $(shell git describe --tags --exact-match 2>/dev/null)

audit-tools:
	python3 scripts/tool_availability_audit.py --out-dir result/verification

audit-ci-publish-readiness:
	python3 scripts/ci_publish_readiness.py --out-dir result/verification $(CI_PUBLISH_READINESS_ARGS)

audit-ci-action-refs:
	python3 scripts/ci_action_ref_audit.py --out-dir result/verification $(CI_ACTION_REF_ARGS)

audit-ci-github-auth:
	python3 scripts/ci_github_auth_audit.py --out-dir result/verification $(CI_GITHUB_AUTH_ARGS)

audit-ci-remote-preflight:
	python3 scripts/ci_remote_preflight.py --out-dir result/verification $(CI_REMOTE_PREFLIGHT_ARGS)

audit-ci-remote:
	python3 scripts/ci_remote_evidence.py --out-dir result/verification $(CI_REMOTE_ARGS)

ci-remote-dispatch:
	python3 scripts/ci_remote_dispatch.py --out-dir result/verification $(CI_REMOTE_DISPATCH_ARGS)

ci-remote-closure:
	python3 scripts/ci_remote_closure.py --out-dir result/verification $(CI_REMOTE_CLOSURE_ARGS)

ci-remote-publish:
	python3 scripts/ci_remote_publish.py --out-dir result/verification $(CI_REMOTE_PUBLISH_ARGS)

audit-gaps: audit-tools
	python3 scripts/open_gap_audit.py --out-dir result/verification

audit-trace-config:
	python3 scripts/trace_config_audit.py --out-dir result/verification

audit-jtag-ppa: audit-trace-config
	python3 scripts/jtag_ppa_audit.py --out-dir result/verification

audit-completion:
	python3 scripts/completion_audit.py --out-dir result/verification

build:
	build-ditdah-e1 --no-trace

build-trace:
	build-ditdah-e1 --trace

.PHONY: build-rv32ec-trace
build-rv32ec-trace:
	build-ditdah-e1 --minimal --c --trace

build-jtag:
	OUTPUT_DIR=result/jtag build-ditdah-e1 --no-trace --jtag

build-syntheke:
	build-ditdah-e1-syntheke --profile standard --output result/syntheke

package-release:
	@test -n "$(RELEASE_TAG)" || (echo "RELEASE_TAG is required" >&2; exit 2)
	nix build .#release-inputs --no-write-lock-file --out-link result/release-inputs
	nix develop .#release --no-write-lock-file --command python3 scripts/package_release.py \
		--tag "$(RELEASE_TAG)" \
		--input-dir result/release-inputs \
		--out-dir result/release \
		--verify

bench:
	python3 scripts/build_benchmarks.py --out-dir result/bench

bench-score: build
	python3 scripts/run_bench_sim.py --isa rv32e_zba_zmmul --pipelined-reads \
		--coremark-iterations $(BENCH_COREMARK_ITERATIONS) \
		--dhrystone-runs $(BENCH_DHRYSTONE_RUNS) \
		--frequency-mhz $(BENCH_FREQ_MHZ)

coverage:
	python3 scripts/rv32ec_coverage.py --out-dir result/coverage

formal:
	python3 scripts/run_formal.py --depth 24

formal-layers:
	python3 scripts/formal_layers_sby.py --suite all --out-dir result/formal/layers

formal-jtag: build-jtag
	python3 scripts/run_jtag_formal.py --depth 32

# Emits separated Formal/{Assume,Safety,Cover,Liveness} SVA collateral into
# result/formal-layers/formal/ while keeping the core RTL clean.
build-formal-layers:
	OUTPUT_DIR=$(CURDIR)/result/formal-layers build-ditdah-e1 --minimal --c --no-trace --formal-layers

verify-rvfi-lite: build-rv32ec-trace
	python3 scripts/run_rvfi_lite.py --depth 24

verify-rvfi: build-rv32ec-trace
	python3 scripts/run_rvfi.py --depth 24

verify-riscv-dv: build-rv32ec-trace
	python3 scripts/run_riscv_dv.py --config test/riscv_dv/ditdah_e1_rv32ec.yaml

verify-compliance:
	OUTPUT_DIR=result/compliance/rtl build-ditdah-e1 --c --trace
	python3 scripts/run_compliance.py --rtl-dir result/compliance/rtl

signoff-coverage: build-rv32ec-trace
	python3 scripts/run_signoff_coverage.py

test-model:
	python3 -m pytest test/test_model

test-isa:
	python3 -m pytest test/test_isa

test-scripts:
	python3 -m pytest test/test_scripts

test-syntheke:
	python3 -m pytest test/test_syntheke

test-jtag: build-jtag
	$(MAKE) -C test/test_jtag

.PHONY: test-jtag-prefetch test-jtag-straddle test-tapeout-ports
test-jtag-prefetch:
	OUTPUT_DIR=result/$@ build-ditdah-e1 --jtag --prefetch-window-bits 6 --zba --zifencei --zmmul --multiply-bits 4 --fast-small-multiply
	$(MAKE) -C test/test_jtag MODULE=test_jtag_prefetch \
		VERILOG_DIR=$(abspath result/$@) SIM_BUILD=$(abspath result/$@/sim_build) \
		COCOTB_RESULTS_FILE=$(abspath result/$@/results.xml)

test-jtag-straddle:
	OUTPUT_DIR=result/$@ build-ditdah-e1 --no-trace --c --jtag --prefetch-window-bits 6 --zba --zifencei --zmmul --multiply-bits 4 --fast-small-multiply
	$(MAKE) -C test/test_jtag MODULE=test_jtag_straddle \
		VERILOG_DIR=$(abspath result/$@) SIM_BUILD=$(abspath result/$@/sim_build) \
		COCOTB_RESULTS_FILE=$(abspath result/$@/results.xml)

test-tapeout-ports:
	OUTPUT_DIR=result/$@ build-ditdah-e1 --no-trace --jtag --dft --warm-reset --boot-straps --nmi --aon-clock --c
	$(MAKE) -C test/test_ditdah_e1 DUT=test_tapeout_ports TOPLEVEL=test_tapeout_ports MODULE=test_tapeout_ports \
		VERILOG_DIR=$(abspath result/$@) SIM_BUILD=$(abspath result/$@/sim_build) \
		COCOTB_RESULTS_FILE=$(abspath result/$@/results.xml)

.PHONY: test-default test-compressed test-zcb test-zcb-nozmmul test-pmp4 test-c-pmp4 test-pmp8 test-rv32e test-zifencei test-zmmul test-prefetch
test-default: PROFILE_TESTS = test_rv32e,test_zmmul,test_fetch_window,test_fence_i,test_pmp,test_zcb
test-compressed: PROFILE_OPTIONS = --c
test-compressed: PROFILE_TESTS = test_compressed,test_zmmul,test_fetch_window,test_zcb
test-zcb: PROFILE_OPTIONS = --c --zcb
test-zcb: PROFILE_TESTS = test_zcb,test_compressed,test_zmmul,test_fetch_window
test-zcb: export TEST_ZCB = 1
test-zcb-nozmmul: PROFILE_OPTIONS = --minimal --c --zcb
test-zcb-nozmmul: PROFILE_TESTS = test_zcb
test-zcb-nozmmul: export TEST_ZCB = 1
test-zcb-nozmmul: export TEST_ZMMUL = 0
test-pmp4: PROFILE_OPTIONS = --pmp-entries 4
test-pmp4: PROFILE_TESTS = test_pmp,test_rv32e,test_zmmul,test_fetch_window
test-pmp4: export TEST_PMP_ENTRIES = 4
test-c-pmp4: PROFILE_OPTIONS = --c --pmp-entries 4
test-c-pmp4: PROFILE_TESTS = test_pmp
test-c-pmp4: export TEST_PMP_ENTRIES = 4
test-c-pmp4: export TEST_COMPRESSED = 1
test-pmp8: PROFILE_OPTIONS = --pmp-entries 8
test-pmp8: PROFILE_TESTS = test_pmp,test_rv32e,test_zmmul,test_fetch_window
test-pmp8: export TEST_PMP_ENTRIES = 8
.PHONY: test-full
test-full: PROFILE_OPTIONS = --c --zifencei --jtag
test-full: PROFILE_TESTS = test_compressed,test_zmmul,test_fetch_window,test_fence_i
test-full: export TEST_ZIFENCEI = 1
test-full: export TEST_JTAG_PORTS = 1
test-default test-compressed test-zcb test-zcb-nozmmul test-pmp4 test-c-pmp4 test-pmp8 test-full:
	OUTPUT_DIR=result/$@ build-ditdah-e1 --trace $(PROFILE_OPTIONS)
	$(MAKE) -C test/test_ditdah_e1 MODULE=$(PROFILE_TESTS) \
		VERILOG_DIR=$(abspath result/$@) SIM_BUILD=$(abspath result/$@/sim_build) \
		COCOTB_RESULTS_FILE=$(abspath result/$@/results.xml)

test-prefetch: ISA_OPTIONS = --zba --prefetch-window-bits 6 --zmmul --fast-small-multiply --isolate-multiply-operands --zifencei
test-prefetch: ISA_TEST = test_prefetch,test_zmmul,test_rv32e,test_fence_i
test-prefetch: export TEST_ZIFENCEI = 1
MULTIPLY_BITS ?= 1
test-zmmul: ISA_OPTIONS = --zmmul --multiply-bits $(MULTIPLY_BITS)
test-zmmul: ISA_TEST = test_zmmul
test-rv32e: export TEST_MINIMAL = 1
test-rv32e test-zifencei: ISA_TEST = test_rv32e,test_fence_i
test-zifencei: ISA_OPTIONS = --zifencei
test-zifencei: export TEST_ZIFENCEI = 1
test-rv32e test-zifencei test-zmmul test-prefetch:
	OUTPUT_DIR=result/$@ build-ditdah-e1 --minimal --trace $(ISA_OPTIONS)
	$(MAKE) -C test/test_ditdah_e1 MODULE=$(ISA_TEST) \
		VERILOG_DIR=$(abspath result/$@) SIM_BUILD=$(abspath result/$@/sim_build) \
		COCOTB_RESULTS_FILE=$(abspath result/$@/results.xml)

test-isa-rtl: test-isa build-rv32ec-trace
	python3 scripts/rv32ec_isa_regress.py --out-dir result/isa
	python3 scripts/run_rtl_isa_matrix.py --isa-dir result/isa --out-dir result/rtl_trace/isa_artifacts

test: test-model test-isa test-scripts test-syntheke build-formal-layers bench build-rv32ec-trace
	$(MAKE) -C test/test_ditdah_e1

verify:
	python3 scripts/run_verification_campaign.py --profile full

verify-ci-smoke:
	python3 scripts/run_verification_campaign.py --profile ci-smoke

verify-signoff:
	python3 scripts/run_verification_campaign.py --profile signoff

verify-iss: test-isa build-rv32ec-trace
	python3 scripts/rv32ec_isa_regress.py --out-dir result/isa
	python3 scripts/run_rtl_isa_matrix.py --isa-dir result/isa --out-dir result/rtl_trace/isa_artifacts
	python3 scripts/run_sail_iss_smoke.py --isa-dir result/isa --out-dir result/iss/sail_matrix --all-compatible --ram-base 0x0 --memory-size 0x80100000 --clint-base 0xa0000000 --allow-low-data-memory
	python3 scripts/run_spike_rv32e_strict.py --out-dir result/iss/spike_rv32e_strict
	python3 scripts/rv32ec_isa_regress.py --out-dir result/iss/spike_artifacts --spike-compatible
	python3 scripts/run_rtl_isa_matrix.py --isa-dir result/iss/spike_artifacts --out-dir result/rtl_trace/spike_highmem_artifacts
	python3 scripts/run_spike_iss_smoke.py --isa-dir result/iss/spike_artifacts --out-dir result/iss/spike_highmem --all-compatible
	python3 scripts/rv32ec_isa_regress.py --out-dir result/iss/sail_artifacts --spike-compatible
	python3 scripts/run_rtl_isa_matrix.py --isa-dir result/iss/sail_artifacts --out-dir result/rtl_trace/sail_highmem_artifacts
	python3 scripts/run_sail_iss_smoke.py --isa-dir result/iss/sail_artifacts --out-dir result/iss/sail_highmem --all-compatible
	python3 scripts/external_iss_full_report.py --out-dir result/iss/external_iss_full

verify-spike-smoke: test-isa
	python3 scripts/run_spike_iss_smoke.py --isa-dir result/isa --out-dir result/iss/spike_smoke

verify-spike-matrix: test-isa
	python3 scripts/run_spike_iss_smoke.py --isa-dir result/isa --out-dir result/iss/spike_matrix --all-compatible

verify-spike-highmem: test-isa build-rv32ec-trace
	python3 scripts/rv32ec_isa_regress.py --out-dir result/iss/spike_artifacts --spike-compatible
	python3 scripts/run_rtl_isa_matrix.py --isa-dir result/iss/spike_artifacts --out-dir result/rtl_trace/spike_highmem_artifacts
	python3 scripts/run_spike_iss_smoke.py --isa-dir result/iss/spike_artifacts --out-dir result/iss/spike_highmem --all-compatible

verify-spike-rv32e-strict:
	python3 scripts/run_spike_rv32e_strict.py --out-dir result/iss/spike_rv32e_strict

verify-sail-smoke: test-isa
	python3 scripts/run_sail_iss_smoke.py --isa-dir result/isa --out-dir result/iss/sail_smoke

verify-sail-matrix: test-isa
	python3 scripts/run_sail_iss_smoke.py --isa-dir result/isa --out-dir result/iss/sail_matrix --all-compatible --ram-base 0x0 --memory-size 0x80100000 --clint-base 0xa0000000 --allow-low-data-memory

verify-sail-highmem: test-isa build-rv32ec-trace
	python3 scripts/rv32ec_isa_regress.py --out-dir result/iss/sail_artifacts --spike-compatible
	python3 scripts/run_rtl_isa_matrix.py --isa-dir result/iss/sail_artifacts --out-dir result/rtl_trace/sail_highmem_artifacts
	python3 scripts/run_sail_iss_smoke.py --isa-dir result/iss/sail_artifacts --out-dir result/iss/sail_highmem --all-compatible

verify-smoke:
	python3 scripts/run_verification_campaign.py --profile smoke

verify-rtl:
	python3 scripts/run_verification_campaign.py --profile rtl

clean:
	rm -rf result
	$(MAKE) -C test/test_ditdah_e1 clean || true
	$(MAKE) -C test/test_jtag clean || true
