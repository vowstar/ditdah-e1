// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.e1

import me.jiuyang.zaozi.*
import me.jiuyang.zaozi.default.{*, given}
import me.jiuyang.zaozi.reftpe.*
import me.jiuyang.zaozi.valuetpe.*

@generator
object DitDahE1JtagDtm
    extends Generator[DitDahE1Parameter, DitDahE1DebugLayers, JtagDtmIO, DitDahE1DebugProbe]:

  override def moduleName(parameter: DitDahE1Parameter): String = "DitDahE1JtagDtm"

  def architecture(parameter: DitDahE1Parameter) =
    val io = summon[Interface[JtagDtmIO]]

    val tckEff: Ref[Clock] =
      if parameter.enableDft then
        val clkMux = DitDahE1ClockMux.instantiate(parameter)
        clkMux.io.clk0 := io.tck
        clkMux.io.clk1 := io.scanClock.get
        clkMux.io.sel  := io.testMode.get
        val muxed = Wire(new DebugClockReset.ClockSignal)
        muxed.value := clkMux.io.clkOut
        muxed.value
      else io.tck

    val reset = Wire(new DebugClockReset.Signal)
    val trstActive = io.testMode.map(tm => !io.trstN & !tm).getOrElse(!io.trstN)
    reset.value := (io.reset.asBool | trstActive).asReset
    val tapReset = DebugClockReset.release(tckEff, reset.value, io.testMode)
    given ClockScope = ClockScope.posedge(tckEff)
    given ResetScope = ResetScope.asyncActiveHigh(tapReset)
    val state = RegInit(0.U(4))
    val irShift = RegInit(1.B(5))
    val drShift = RegInit(0.B(41))
    val activeInstruction = ClockScope.negedge(tckEff) {
      val ir = RegInit(1.U(5))
      when(state === 0.U(4)) { ir := 1.U(5) }
      when(state === 15.U(4)) { ir := irShift.asUInt }
      ir
    }
    val transitions = Seq((1, 0), (1, 2), (3, 9), (4, 5), (4, 5), (6, 8), (6, 7), (4, 8),
      (1, 2), (10, 0), (11, 12), (11, 12), (13, 15), (13, 14), (11, 15), (1, 2))
    for ((low, high), index) <- transitions.zipWithIndex do
      when(state === index.U(4)) { state := io.tms.?(high.U(4), low.U(4)) }
    when(state === 10.U(4)) { irShift := 1.B(5) }
    when(state === 11.U(4)) { irShift := io.tdi.asBits ## irShift.bits(4, 1) }
    val stickyStatus = RegInit(0.U(2))
    val outstanding = RegInit(false.B)
    val responseData = RegInit(0.U(32))
    val address = RegInit(0.U(7))
    val dtmcs = 0.B(17) ## 1.B(3) ## stickyStatus.asBits ## 7.B(6) ## 1.B(4)
    val idcodeBits = Wire(Bits(41))
    idcodeBits := io.idcode
      .map(id => 0.B(9) ## id.asBits.bits(31, 1) ## 1.B(1))
      .getOrElse(parameter.jtagIdcode.B(41))
    val bridgeReset = DebugClockReset.release(tckEff, io.reset, io.testMode)
    val launch = Wire(Bool())
    val acknowledged = Wire(Bool())
    val available = Wire(Bool())
    val bridgeBusy = Wire(Bool())
    ResetScope.asyncActiveHigh(bridgeReset) {
      val toggle = RegInit(false.B)
      val payload = RegInit(0.B(41))
      val busy = RegInit(false.B)
      val ackMeta = RegInit(false.B)
      val ackSync = RegInit(false.B)
      ackMeta := io.responseToggle
      ackSync := ackMeta
      available := !busy & !bridgeReset.asBool
      acknowledged := busy & (ackSync === toggle)
      bridgeBusy := busy
      when(launch) {
        payload := drShift
        toggle := !toggle
        busy := true.B
      }
      when(acknowledged) { busy := false.B }
      io.requestToggle := toggle
      io.requestAddr := payload.bits(40, 34).asUInt
      io.requestData := payload.bits(33, 2).asUInt
      io.requestOp := payload.bits(1, 0).asUInt
    }
    val completing = acknowledged & outstanding
    val completionStatus = (io.responseOp === 1.U(2)).?(2.U(2), io.responseOp)
    val captureStatus = (stickyStatus =/= 0.U(2)).?(stickyStatus, (outstanding & !completing).?(3.U(2),
      completing.?(completionStatus, 0.U(2))))
    when(completing) {
      outstanding := false.B
      address := io.responseAddr
      responseData := io.responseData
      when((stickyStatus === 0.U(2)) & (completionStatus =/= 0.U(2))) { stickyStatus := completionStatus }
    }
    when(state === 3.U(4)) {
      drShift := 0.B(41)
      when(activeInstruction === 1.U(5)) { drShift := idcodeBits }
      when(activeInstruction === 16.U(5)) { drShift := 0.B(9) ## dtmcs }
      when(activeInstruction === 17.U(5)) {
        drShift := address.asBits ## completing.?(io.responseData, responseData).asBits ## captureStatus.asBits
        when(captureStatus =/= 0.U(2)) { stickyStatus := captureStatus.asBits.bit(1).?(captureStatus, 2.U(2)) }
      }
    }
    when(state === 4.U(4)) {
      drShift := 0.B(40) ## io.tdi.asBits
      when((activeInstruction === 1.U(5)) | (activeInstruction === 16.U(5))) { drShift := 0.B(9) ## io.tdi.asBits ## drShift.bits(31, 1) }
      when(activeInstruction === 17.U(5)) { drShift := io.tdi.asBits ## drShift.bits(40, 1) }
    }
    val operation = drShift.bits(1, 0).asUInt
    val attempt = (state === 8.U(4)) & (activeInstruction === 17.U(5)) & (stickyStatus === 0.U(2)) &
      ((operation === 1.U(2)) | (operation === 2.U(2)))
    launch := attempt & !outstanding & available
    when((state === 8.U(4)) & (activeInstruction === 17.U(5)) & (stickyStatus === 0.U(2)) & (operation === 3.U(2))) {
      stickyStatus := DmiOp.FAILED.U(2)
    }
    when(attempt) {
      when(outstanding | !available) { stickyStatus := 3.U(2) }
      when(launch) {
        outstanding := true.B
        address := drShift.bits(40, 34).asUInt
      }
    }
    when((state === 8.U(4)) & (activeInstruction === 16.U(5)) & drShift.bit(16)) { stickyStatus := 0.U(2) }
    when((state === 0.U(4)) | ((state === 8.U(4)) & (activeInstruction === 16.U(5)) & drShift.bit(17))) {
      outstanding := false.B
      stickyStatus := 0.U(2)
      responseData := 0.U(32)
      address := 0.U(7)
    }
    val tdo = ClockScope.negedge(tckEff) {
      val value = RegInit(false.B)
      value := (state === 11.U(4)).?(irShift.bit(0), (state === 4.U(4)) & drShift.bit(0))
      value
    }
    io.tdo := tdo
    io.tdoEnable := (state === 4.U(4)) | (state === 11.U(4))

    DitDahE1Formal.assume(parameter):
      ResetScope.asyncActiveHigh(bridgeReset) {
        val seenResp = RegInit(false.B)
        val prevRespToggle = RegInit(false.B)
        val prevRespAddr = RegInit(0.U(7))
        val prevRespData = RegInit(0.U(32))
        val prevRespOp = RegInit(0.U(2))
        seenResp := true.B
        prevRespToggle := io.responseToggle
        prevRespAddr := io.responseAddr
        prevRespData := io.responseData
        prevRespOp := io.responseOp
        val respUnchanged = seenResp & (io.responseToggle === prevRespToggle)
        DitDahE1Formal.assumeActive(
          !respUnchanged | (
            (io.responseAddr === prevRespAddr) &
              (io.responseData === prevRespData) &
              (io.responseOp === prevRespOp)
          ),
          "dtm_assume_resp_stable"
        )
      }

    DitDahE1Formal.safety(parameter):
      val prevTapReset = RegInit(true.B)
      val prevState = RegInit(0.U(4))
      val prevTms = RegInit(true.B)
      val prevIr = RegInit(1.U(5))
      val prevSticky = RegInit(0.U(2))
      val prevOutstanding = RegInit(false.B)
      val tmsHist = RegInit(0.B(5))
      prevTapReset := false.B
      prevState := state
      prevTms := io.tms
      prevIr := activeInstruction
      prevSticky := stickyStatus
      prevOutstanding := outstanding
      tmsHist := tmsHist.bits(3, 0) ## io.tms.asBits

      val expectedNextState = Wire(UInt(4))
      expectedNextState := 0.U(4)
      for ((low, high), index) <- transitions.zipWithIndex do
        when(prevState === index.U(4)) {
          expectedNextState := prevTms.?(high.U(4), low.U(4))
        }

      DitDahE1Formal.assertActive(
        !prevTapReset | (
          (state === 0.U(4)) & (activeInstruction === 1.U(5)) &
            !outstanding & (stickyStatus === 0.U(2))
        ),
        "dtm_reset_tap_state_clean"
      )
      DitDahE1Formal.assertActive(
        prevTapReset | (state === expectedNextState),
        "dtm_tap_transitions"
      )
      DitDahE1Formal.assertActive(
        !(tmsHist === 0x1f.B(5)) | (state === 0.U(4)),
        "dtm_tms_five_ones_resets"
      )
      DitDahE1Formal.assertActive(
        io.tdoEnable === ((state === 4.U(4)) | (state === 11.U(4))),
        "dtm_tdo_enable_shift_only"
      )
      DitDahE1Formal.assertActive(
        !(!prevTapReset & (prevState === 0.U(4))) | (
          (activeInstruction === 1.U(5)) & !outstanding & (stickyStatus === 0.U(2))
        ),
        "dtm_tlr_clears_state"
      )
      DitDahE1Formal.assertActive(
        !(!prevTapReset & (prevState === 10.U(4))) | (irShift === 1.B(5)),
        "dtm_capture_ir_loads_one"
      )
      DitDahE1Formal.assertActive(
        !(!prevTapReset & (prevState === 3.U(4)) & (prevIr === 1.U(5))) |
          (drShift === idcodeBits),
        "dtm_capture_idcode"
      )
      DitDahE1Formal.assertActive(
        !(!prevTapReset & (prevState === 3.U(4)) & (prevIr === 16.U(5))) | (
          (drShift.bits(40, 32) === 0.B(9)) &
            (drShift.bits(11, 10) === prevSticky.asBits) &
            ((drShift.bits(31, 0) & BigInt("fffff3ff", 16).B(32)) === BigInt("00001071", 16).B(32))
        ),
        "dtm_capture_dtmcs"
      )
      DitDahE1Formal.assertActive(
        stickyStatus =/= 1.U(2),
        "dtm_sticky_status_legal"
      )
      DitDahE1Formal.assertActive(
        !outstanding | ((io.requestOp === 1.U(2)) | (io.requestOp === 2.U(2))),
        "dtm_outstanding_valid_op"
      )

      ResetScope.asyncActiveHigh(bridgeReset) {
        val prevBridgeReset = RegInit(true.B)
        val prevReqToggle = RegInit(false.B)
        val prevReqAddr = RegInit(0.U(7))
        val prevReqData = RegInit(0.U(32))
        val prevReqOp = RegInit(0.U(2))
        val prevLaunchState = RegInit(0.U(4))
        val prevLaunchIr = RegInit(1.U(5))
        val prevLaunchSticky = RegInit(0.U(2))
        val prevLaunchOut = RegInit(false.B)
        prevBridgeReset := false.B
        prevReqToggle := io.requestToggle
        prevReqAddr := io.requestAddr
        prevReqData := io.requestData
        prevReqOp := io.requestOp
        prevLaunchState := state
        prevLaunchIr := activeInstruction
        prevLaunchSticky := stickyStatus
        prevLaunchOut := outstanding

        DitDahE1Formal.assertActive(
          !prevBridgeReset | (!bridgeBusy & !io.requestToggle & (io.requestOp === 0.U(2))),
          "dtm_reset_bridge_clean"
        )
        val reqUnchanged = !prevBridgeReset & (io.requestToggle === prevReqToggle)
        DitDahE1Formal.assertActive(
          !reqUnchanged | (
            (io.requestAddr === prevReqAddr) &
              (io.requestData === prevReqData) &
              (io.requestOp === prevReqOp)
          ),
          "dtm_dmi_req_stable"
        )
        val reqToggled = !prevBridgeReset & (io.requestToggle =/= prevReqToggle)
        DitDahE1Formal.assertActive(
          !reqToggled | (
            (prevLaunchState === 8.U(4)) &
              (prevLaunchIr === 17.U(5)) &
              (prevLaunchSticky === 0.U(2)) &
              !prevLaunchOut &
              ((io.requestOp === 1.U(2)) | (io.requestOp === 2.U(2)))
          ),
          "dtm_dmi_req_legal_launch"
        )
      }

    DitDahE1Formal.cover(parameter):
      DitDahE1Formal.coverActive(launch & (operation === 1.U(2)), "dtm_cover_launch_read")
      DitDahE1Formal.coverActive(launch & (operation === 2.U(2)), "dtm_cover_launch_write")
      DitDahE1Formal.coverActive(completing, "dtm_cover_complete")
      DitDahE1Formal.coverActive(stickyStatus === 3.U(2), "dtm_cover_busy_sticky")
      DitDahE1Formal.coverActive(
        (state === 8.U(4)) & (activeInstruction === 16.U(5)) & drShift.bit(16) & (stickyStatus =/= 0.U(2)),
        "dtm_cover_dmireset"
      )
      DitDahE1Formal.coverActive((state === 15.U(4)) & (irShift === 17.B(5)), "dtm_cover_ir_update_dmi")
