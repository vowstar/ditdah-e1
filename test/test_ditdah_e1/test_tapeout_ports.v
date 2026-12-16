// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
`timescale 1ns/1ps

module test_tapeout_ports;
    reg clk;
    reg reset;
    reg warmReset_reset;
    reg warm_loopback_en;
    reg cg_enable;

    wire        axi_aw_valid;
    wire [31:0] axi_aw_bits_addr;
    wire [2:0]  axi_aw_bits_prot;
    reg         axi_aw_ready;
    wire        axi_w_valid;
    wire [31:0] axi_w_bits_data;
    wire [3:0]  axi_w_bits_strb;
    reg         axi_w_ready;
    reg         axi_b_valid;
    wire        axi_b_ready;
    reg  [1:0]  axi_b_bits_resp;
    wire        axi_ar_valid;
    wire [31:0] axi_ar_bits_addr;
    wire [2:0]  axi_ar_bits_prot;
    reg         axi_ar_ready;
    reg         axi_r_valid;
    wire        axi_r_ready;
    reg  [31:0] axi_r_bits_data;
    reg  [1:0]  axi_r_bits_resp;

    reg         msip_lines;
    reg         mtip_lines;
    reg         meip_lines;
    reg         nmi_nmi;
    reg  [31:0] nmi_nmiVector;

    wire        status_trap;
    wire        status_busy;
    wire        status_sleep;
    wire        status_irqPending;
    wire        status_halted;
    wire        status_lockup;
    wire        status_debugWake;

    reg         jtag_tck;
    reg         jtag_trstN;
    reg         jtag_tms;
    reg         jtag_tdi;
    wire        jtag_tdo;
    wire        jtag_tdoEnable;
    wire        systemReset_reset;

    reg         dft_testMode;
    reg         dft_scanEnable;

    reg  [31:0] boot_resetVector;
    reg         boot_resethaltreq;
    reg  [31:0] boot_mimpid;
    reg  [31:0] boot_jtagIdcode;

    // Latch-based ASIC ICG model gated by status_sleep & !status_debugWake & !status_irqPending.
    wire eff_warm_reset = warmReset_reset | (warm_loopback_en & systemReset_reset);
    wire axi_reset = reset | eff_warm_reset;
    wire cg_wakeup = status_irqPending | status_debugWake | dft_scanEnable | dft_testMode | reset | eff_warm_reset;
    wire cg_req_en = !cg_enable | !status_sleep | cg_wakeup;
    reg  cg_latch_en;
    /* verilator lint_off LATCH */
    always @(*) begin
        if (!clk) begin
            cg_latch_en = cg_req_en;
        end
    end
    /* verilator lint_on LATCH */
    wire core_clk = clk & cg_latch_en;

    reg [31:0] core_clk_edges;
    always @(posedge core_clk) begin
        core_clk_edges <= core_clk_edges + 32'd1;
    end

    initial begin
        clk = 1'b0;
        reset = 1'b1;
        warmReset_reset = 1'b0;
        warm_loopback_en = 1'b0;
        cg_enable = 1'b0;
        cg_latch_en = 1'b1;
        core_clk_edges = 32'd0;
        axi_aw_ready = 1'b0;
        axi_w_ready = 1'b0;
        axi_b_valid = 1'b0;
        axi_b_bits_resp = 2'b00;
        axi_ar_ready = 1'b0;
        axi_r_valid = 1'b0;
        axi_r_bits_data = 32'b0;
        axi_r_bits_resp = 2'b00;
        msip_lines = 1'b0;
        mtip_lines = 1'b0;
        meip_lines = 1'b0;
        nmi_nmi = 1'b0;
        nmi_nmiVector = 32'h0000_0200;
        jtag_tck = 1'b0;
        jtag_trstN = 1'b0;
        jtag_tms = 1'b1;
        jtag_tdi = 1'b0;
        dft_testMode = 1'b0;
        dft_scanEnable = 1'b0;
        boot_resetVector = 32'h0000_0000;
        boot_resethaltreq = 1'b0;
        boot_mimpid = 32'h2026_0001;
        boot_jtagIdcode = 32'h1e10_0001;
    end

    DitDahE1 u_ditdah_e1 (
        .clock_clock       (core_clk),
        .aonClock_clock    (clk),
        .reset_reset       (reset),
        .warmReset_reset   (eff_warm_reset),
        .axi_aw_valid      (axi_aw_valid),
        .axi_aw_bits_addr  (axi_aw_bits_addr),
        .axi_aw_bits_prot  (axi_aw_bits_prot),
        .axi_aw_ready      (axi_aw_ready),
        .axi_w_valid       (axi_w_valid),
        .axi_w_bits_data   (axi_w_bits_data),
        .axi_w_bits_strb   (axi_w_bits_strb),
        .axi_w_ready       (axi_w_ready),
        .axi_b_valid       (axi_b_valid),
        .axi_b_ready       (axi_b_ready),
        .axi_b_bits_resp   (axi_b_bits_resp),
        .axi_ar_valid      (axi_ar_valid),
        .axi_ar_bits_addr  (axi_ar_bits_addr),
        .axi_ar_bits_prot  (axi_ar_bits_prot),
        .axi_ar_ready      (axi_ar_ready),
        .axi_r_valid       (axi_r_valid),
        .axi_r_ready       (axi_r_ready),
        .axi_r_bits_data   (axi_r_bits_data),
        .axi_r_bits_resp   (axi_r_bits_resp),
        .msip_lines        (msip_lines),
        .mtip_lines        (mtip_lines),
        .meip_lines        (meip_lines),
        .nmi_nmi           (nmi_nmi),
        .nmi_nmiVector     (nmi_nmiVector),
        .status_trap       (status_trap),
        .status_busy       (status_busy),
        .status_sleep      (status_sleep),
        .status_irqPending (status_irqPending),
        .status_halted     (status_halted),
        .status_lockup     (status_lockup),
        .status_debugWake  (status_debugWake),
        .jtag_tck          (jtag_tck),
        .jtag_trstN        (jtag_trstN),
        .jtag_tms          (jtag_tms),
        .jtag_tdi          (jtag_tdi),
        .jtag_tdo          (jtag_tdo),
        .jtag_tdoEnable    (jtag_tdoEnable),
        .systemReset_reset (systemReset_reset),
        .dft_testMode      (dft_testMode),
        .dft_scanEnable    (dft_scanEnable),
        .boot_resetVector  (boot_resetVector),
        .boot_resethaltreq (boot_resethaltreq),
        .boot_mimpid       (boot_mimpid),
        .boot_jtagIdcode   (boot_jtagIdcode)
    );
endmodule
