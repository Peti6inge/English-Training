package com.peti6inge.englishtraining.voicenotes

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecordCueTest {
  @Test
  fun v3RecordStartMatchesWebMicOn() {
    assertEquals(880.0, RecordCue.recordStart.startHz)
    assertEquals(1175.0, RecordCue.recordStart.endHz)
    assertEquals(120, RecordCue.recordStart.durationMs)
    assertEquals(0.18, RecordCue.recordStart.volume)
  }

  @Test
  fun v3RecordStopMatchesWebMicOff() {
    assertEquals(1175.0, RecordCue.recordStop.startHz)
    assertEquals(740.0, RecordCue.recordStop.endHz)
    assertEquals(100, RecordCue.recordStop.durationMs)
    assertEquals(0.14, RecordCue.recordStop.volume)
  }

  @Test
  fun synthesizeProducesExpectedLength() {
    val pcm = RecordCue.synthesizePcm16(RecordCue.triggerAck)
    assertEquals(RecordCue.triggerAck.sampleCount, pcm.size)
    assertTrue(pcm.any { it != 0.toShort() })
  }
}