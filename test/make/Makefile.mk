# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT

TOPLEVEL_LANG = verilog

ifndef SIM
ifeq ($(shell command -v verilator >/dev/null 2>&1 && echo yes),yes)
# The DV trace surface lives in CIRCT layer("DV") bind collateral; resolving it
# needs SystemVerilog bind support, which Icarus Verilog 12 lacks. Verilator
# supports bind, so it is preferred over Icarus for the open-source flow.
SIM := verilator
else ifeq ($(shell command -v iverilog >/dev/null 2>&1 && echo yes),yes)
SIM := icarus
$(warning WARNING: Using Icarus Verilog, which cannot resolve the DV layer bind. Prefer Verilator.)
else
$(error No supported open-source simulator found. Install Verilator or Icarus and ensure it is in PATH)
endif
endif

WAVES ?= 1

ifeq ($(strip $(DUT)),)
$(error DUT is not set)
endif

ifeq ($(strip $(DUT_DIR)),)
$(error DUT_DIR is not set)
endif

ifeq ($(strip $(TOPLEVEL)),)
$(error TOPLEVEL is not set)
endif

ifeq ($(strip $(MODULE)),)
$(error MODULE is not set)
endif

ifeq ($(strip $(VERILOG_TEST_SOURCES)),)
$(error VERILOG_TEST_SOURCES is not set)
endif

ifeq ($(strip $(VERILOG_DIR)),)
$(error VERILOG_DIR is not set)
endif

ifeq ($(strip $(VERILOG_SOURCES)),)
$(error VERILOG_SOURCES is not set)
endif

COCOTB_HDL_TIMEUNIT = 1ns
COCOTB_HDL_TIMEPRECISION = 1ps

ifeq ($(SIM), icarus)
COMPILE_ARGS += -g2012 -Dfunctional -DSIMULATION
PLUSARGS += -fst -Dfunctional -DSIMULATION
else ifeq ($(SIM), verilator)
COMPILE_ARGS += \
	-CFLAGS "-std=c++20 -fcoroutines" \
	-Wno-SELRANGE \
	-Wno-WIDTH \
	-Wno-BLKANDNBLK \
	-Wno-MINTYPMAXDLY \
	--bbox-unsup \
	--timing \
	-Dfunctional \
	-DSIMULATION

ifeq ($(WAVES), 1)
COMPILE_ARGS += --trace-fst
endif

ifeq ($(HDL_COVERAGE), 1)
COMPILE_ARGS += --coverage
SIM_ARGS += +verilator+coverage+file+$(DUT_DIR)/$(SIM_BUILD)/coverage.dat
endif
endif

include $(shell cocotb-config --makefiles)/Makefile.sim

CUSTOM_COMPILE_DEPS += $(DUT_DIR)/$(SIM_BUILD)/sim.fl

$(DUT_DIR)/$(SIM_BUILD)/sim.fl: $(VERILOG_SOURCES) | $(SIM_BUILD)
	@{ for f in $(VERILOG_SOURCES); do printf '%s\n' "$$f"; done; } > $@

test: sim
	@grep -i 'failed' $(DUT_DIR)/results.xml && exit 1 || exit 0

clean::
	@rm -f $(DUT_DIR)/$(SIM_BUILD)/sim.fl
	@rm -f $(DUT_DIR)/*.log
	@rm -f $(DUT_DIR)/*.xml
	@rm -f $(DUT_DIR)/*.fst
	@rm -f $(DUT_DIR)/*.gtkw
	@rm -rf $(DUT_DIR)/__pycache__

.PHONY: test
