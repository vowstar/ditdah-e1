// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// End-to-end Verilator smoke testbench for the Syntheke-elaborated
// DitDahE1SynthekeSoc top-level module. Verifies native Clock/Reset,
// AXI4-Lite instruction/data transactions, WFI sleep, MEIP wake,
// interrupt handler execution, and status_trap reporting.

`timescale 1ns / 1ps

module ditdah_e1_syntheke_tb;
  localparam int MEM_WORDS = 256;

  logic        clock = 1'b0;
  logic        reset = 1'b1;

  logic        axi_aw_valid;
  logic [31:0] axi_aw_bits_addr;
  logic [2:0]  axi_aw_bits_prot;
  logic        axi_aw_ready;
  logic        axi_w_valid;
  logic [31:0] axi_w_bits_data;
  logic [3:0]  axi_w_bits_strb;
  logic        axi_w_ready;
  logic        axi_b_valid;
  logic        axi_b_ready;
  logic [1:0]  axi_b_bits_resp;
  logic        axi_ar_valid;
  logic [31:0] axi_ar_bits_addr;
  logic [2:0]  axi_ar_bits_prot;
  logic        axi_ar_ready;
  logic        axi_r_valid;
  logic        axi_r_ready;
  logic [31:0] axi_r_bits_data;
  logic [1:0]  axi_r_bits_resp;

  logic        msip_lines = 1'b0;
  logic        mtip_lines = 1'b0;
  logic        meip_lines = 1'b0;
  logic        status_trap;
  logic        status_busy;
  logic        status_sleep;
  logic        status_irqPending;

  DitDahE1SynthekeSoc dut (
    .clock_clock(clock),
    .reset_reset(reset),
    .axi_aw_valid(axi_aw_valid),
    .axi_aw_bits_addr(axi_aw_bits_addr),
    .axi_aw_bits_prot(axi_aw_bits_prot),
    .axi_aw_ready(axi_aw_ready),
    .axi_w_valid(axi_w_valid),
    .axi_w_bits_data(axi_w_bits_data),
    .axi_w_bits_strb(axi_w_bits_strb),
    .axi_w_ready(axi_w_ready),
    .axi_b_valid(axi_b_valid),
    .axi_b_ready(axi_b_ready),
    .axi_b_bits_resp(axi_b_bits_resp),
    .axi_ar_valid(axi_ar_valid),
    .axi_ar_bits_addr(axi_ar_bits_addr),
    .axi_ar_bits_prot(axi_ar_bits_prot),
    .axi_ar_ready(axi_ar_ready),
    .axi_r_valid(axi_r_valid),
    .axi_r_ready(axi_r_ready),
    .axi_r_bits_data(axi_r_bits_data),
    .axi_r_bits_resp(axi_r_bits_resp),
    .msip_lines(msip_lines),
    .mtip_lines(mtip_lines),
    .meip_lines(meip_lines),
    .status_trap(status_trap),
    .status_busy(status_busy),
    .status_sleep(status_sleep),
    .status_irqPending(status_irqPending)
  );

  logic [31:0] mem [0:MEM_WORDS-1];
  always #5 clock = ~clock;

  // Single-outstanding AXI4-Lite read responder.
  logic        r_pending = 1'b0;
  assign axi_ar_ready = !reset && !r_pending;

  always @(posedge clock) begin
    if (reset) begin
      r_pending       <= 1'b0;
      axi_r_valid     <= 1'b0;
      axi_r_bits_data <= 32'd0;
      axi_r_bits_resp <= 2'b00;
    end else begin
      if (axi_ar_valid && axi_ar_ready) begin
        r_pending       <= 1'b1;
        axi_r_valid     <= 1'b1;
        axi_r_bits_data <= mem[axi_ar_bits_addr[9:2]];
        axi_r_bits_resp <= 2'b00;
      end else if (axi_r_valid && axi_r_ready) begin
        r_pending   <= 1'b0;
        axi_r_valid <= 1'b0;
      end
    end
  end

  // Independent AW/W AXI4-Lite write responder.
  logic        aw_seen = 1'b0;
  logic        w_seen  = 1'b0;
  logic [31:0] aw_addr_q = 32'd0;
  logic [31:0] w_data_q  = 32'd0;
  logic [3:0]  w_strb_q  = 4'd0;

  assign axi_aw_ready = !reset && !aw_seen && !axi_b_valid;
  assign axi_w_ready  = !reset && !w_seen && !axi_b_valid;

  always @(posedge clock) begin
    if (reset) begin
      aw_seen         <= 1'b0;
      w_seen          <= 1'b0;
      axi_b_valid     <= 1'b0;
      axi_b_bits_resp <= 2'b00;
    end else begin
      if (axi_b_valid && axi_b_ready) begin
        axi_b_valid <= 1'b0;
      end
      if (axi_aw_valid && axi_aw_ready) begin
        aw_seen   <= 1'b1;
        aw_addr_q <= axi_aw_bits_addr;
      end
      if (axi_w_valid && axi_w_ready) begin
        w_seen   <= 1'b1;
        w_data_q <= axi_w_bits_data;
        w_strb_q <= axi_w_bits_strb;
      end
      if ((aw_seen || (axi_aw_valid && axi_aw_ready)) &&
          (w_seen  || (axi_w_valid  && axi_w_ready))) begin
        logic [31:0] a;
        logic [31:0] d;
        logic [3:0]  s;
        logic [31:0] cur;
        a = aw_seen ? aw_addr_q : axi_aw_bits_addr;
        d = w_seen  ? w_data_q  : axi_w_bits_data;
        s = w_seen  ? w_strb_q  : axi_w_bits_strb;
        cur = mem[a[9:2]];
        if (s[0]) cur[7:0]   = d[7:0];
        if (s[1]) cur[15:8]  = d[15:8];
        if (s[2]) cur[23:16] = d[23:16];
        if (s[3]) cur[31:24] = d[31:24];
        mem[a[9:2]]     <= cur;
        aw_seen         <= 1'b0;
        w_seen          <= 1'b0;
        axi_b_valid     <= 1'b1;
        axi_b_bits_resp <= 2'b00;
      end
    end
  end

  int unsigned cycles = 0;
  bit saw_sleep = 1'b0;
  bit saw_irq_pending = 1'b0;

  initial begin
    for (int i = 0; i < MEM_WORDS; i++) mem[i] = 32'h0000_0013; // nop

    // 0x000: lui  x1, 0x12345      -> x1 = 0x12345000
    mem[0]  = 32'h1234_50b7;
    // 0x004: addi x1, x1, 0x678    -> x1 = 0x12345678
    mem[1]  = 32'h6780_8093;
    // 0x008: addi x2, x0, 0x100    -> x2 = 0x100
    mem[2]  = 32'h1000_0113;
    // 0x00c: sw   x1, 0(x2)        -> mem[0x100] = 0x12345678
    mem[3]  = 32'h0011_2023;
    // 0x010: addi x3, x0, 0x40     -> mtvec = 0x40
    mem[4]  = 32'h0400_0193;
    // 0x014: csrrw x0, mtvec, x3
    mem[5]  = 32'h3051_9073;
    // 0x018: lui  x4, 0x1          -> 0x1000
    mem[6]  = 32'h0000_1237;
    // 0x01c: addi x4, x4, -0x800   -> 0x800 (MEIE)
    mem[7]  = 32'h8002_0213;
    // 0x020: csrrw x0, mie, x4
    mem[8]  = 32'h3042_1073;
    // 0x024: addi x5, x0, 8        -> mstatus.MIE = 1
    mem[9]  = 32'h0080_0293;
    // 0x028: csrrw x0, mstatus, x5
    mem[10] = 32'h3002_9073;
    // 0x02c: wfi
    mem[11] = 32'h1050_0073;
    // 0x030: jal  x0, 0            -> idle fallback
    mem[12] = 32'h0000_006f;

    // 0x040 (word 16): external interrupt handler
    // 0x040: csrrs x6, mcause, x0
    mem[16] = 32'h3420_2373;
    // 0x044: sw   x6, 4(x2)        -> mem[0x104] = 0x8000000b
    mem[17] = 32'h0061_2223;
    // 0x048: ebreak                -> triggers status_trap
    mem[18] = 32'h0010_0073;
    // 0x04c: jal  x0, 0
    mem[19] = 32'h0000_006f;

    repeat (6) @(posedge clock);
    reset <= 1'b0;

    for (cycles = 0; cycles < 500; cycles++) begin
      @(posedge clock);
      if (status_sleep && !saw_sleep) begin
        saw_sleep = 1'b1;
        meip_lines <= 1'b1;
      end
      if (status_irqPending) begin
        saw_irq_pending = 1'b1;
      end
      if (mem[65] == 32'h8000_000b) begin
        meip_lines <= 1'b0;
      end
      if (status_trap && mem[65] == 32'h8000_000b) begin
        if (mem[64] !== 32'h1234_5678) begin
          $display("FAIL: mem[0x100]=0x%08x expected 0x12345678", mem[64]);
          $fatal(1);
        end
        if (!saw_sleep || !saw_irq_pending) begin
          $display("FAIL: saw_sleep=%0d saw_irq_pending=%0d", saw_sleep, saw_irq_pending);
          $fatal(1);
        end
        $display("SYNTHEKE_SOC_PASS cycles=%0d word0=0x%08x mcause=0x%08x", cycles, mem[64], mem[65]);
        $finish;
      end
    end

    $display("FAIL: timeout cycles=%0d mem[0x100]=0x%08x mem[0x104]=0x%08x sleep=%0d irqPending=%0d trap=%0d",
             cycles, mem[64], mem[65], saw_sleep, saw_irq_pending, status_trap);
    $fatal(1);
  end
endmodule
