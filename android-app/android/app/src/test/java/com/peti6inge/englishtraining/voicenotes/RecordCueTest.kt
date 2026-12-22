package com.peti6inge.englishtraining.voicenotes

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecordCueTest {
  @Test
  fun v3StartBeepLength() {
    val pcm = RecordCue.startBeepPcm()
    val expected = (RecordCue.SAMPLE_RATE_HZ * RecordCue.START_MS / 1000.0).toInt()
    assertEquals(expected, pcm.size)
    assertTrue(pcm.any { it != 0.toShort() })
  }

  @Test
  fun v3EndDoubleBeep() {
    val pcm = RecordCue.endBeepPcm()
    assertTrue(pcm.size > RecordCue.startBeepPcm().size)
  }

  @Test
  fun micIgnoreWindow() {
    assertEquals(340, RecordCue.MIC_IGNORE_MS)
  }
}