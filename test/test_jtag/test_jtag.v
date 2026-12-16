// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
`timescale 1ns/1ps

module test_jtag;
    reg clk;
    reg reset;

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

    reg  msip_lines;
    reg  mtip_lines;
    reg  meip_lines;
    wire status_trap;
    wire status_busy;
    wire status_sleep;
    wire status_irqPending;
    wire status_halted;
    wire status_lockup;
    wire status_debugWake;
    wire systemReset_reset;

    reg  jtag_tck;
    reg  jtag_tms;
    reg  jtag_tdi;
    wire jtag_tdo;
    wire jtag_tdoEnable;
    reg  jtag_trstN;

    initial begin
        clk = 1'b0;
        reset = 1'b1;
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
        jtag_tck = 1'b0;
        jtag_tms = 1'b1;
        jtag_tdi = 1'b0;
        jtag_trstN = 1'b0;
    end

    DitDahE1 u_ditdah_e1 (
        .clock_clock         (clk),
        .reset_reset         (reset),
        .axi_aw_valid        (axi_aw_valid),
        .axi_aw_bits_addr    (axi_aw_bits_addr),
        .axi_aw_bits_prot    (axi_aw_bits_prot),
        .axi_aw_ready        (axi_aw_ready),
        .axi_w_valid         (axi_w_valid),
        .axi_w_bits_data     (axi_w_bits_data),
        .axi_w_bits_strb     (axi_w_bits_strb),
        .axi_w_ready         (axi_w_ready),
        .axi_b_valid         (axi_b_valid),
        .axi_b_ready         (axi_b_ready),
        .axi_b_bits_resp     (axi_b_bits_resp),
        .axi_ar_valid        (axi_ar_valid),
        .axi_ar_bits_addr    (axi_ar_bits_addr),
        .axi_ar_bits_prot    (axi_ar_bits_prot),
        .axi_ar_ready        (axi_ar_ready),
        .axi_r_valid         (axi_r_valid),
        .axi_r_ready         (axi_r_ready),
        .axi_r_bits_data     (axi_r_bits_data),
        .axi_r_bits_resp     (axi_r_bits_resp),
        .msip_lines          (msip_lines),
        .mtip_lines          (mtip_lines),
        .meip_lines          (meip_lines),
        .status_trap         (status_trap),
        .status_busy         (status_busy),
        .status_sleep        (status_sleep),
        .status_irqPending   (status_irqPending),
        .status_halted       (status_halted),
        .status_lockup       (status_lockup),
        .status_debugWake    (status_debugWake),
        .systemReset_reset   (systemReset_reset),
        .jtag_tck            (jtag_tck),
        .jtag_tms            (jtag_tms),
        .jtag_tdi            (jtag_tdi),
        .jtag_tdo            (jtag_tdo),
        .jtag_tdoEnable      (jtag_tdoEnable),
        .jtag_trstN          (jtag_trstN)
    );
endmodule
