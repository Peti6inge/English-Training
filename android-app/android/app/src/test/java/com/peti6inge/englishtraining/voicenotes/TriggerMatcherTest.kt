package com.peti6inge.englishtraining.voicenotes

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TriggerMatcherTest {
  @BeforeTest
  fun resetMisc() {
    TriggerMatcher.miscEnabled = false
  }

  @AfterTest
  fun cleanup() {
    TriggerMatcher.miscEnabled = false
  }

  @Test
  fun matchesTakeNoteAtEnd() {
    val m = TriggerMatcher.matchAtEnd("okay take note")
    assertNotNull(m)
    assertEquals("take note", m.phrase)
  }

  @Test
  fun fuzzyTakeNoteTypo() {
    val m = TriggerMatcher.matchAtEnd("hey tak note")
    assertNotNull(m)
    assertEquals("take note", m.phrase)
  }

  @Test
  fun miscDisabledRejectsBareNote() {
    assertNull(TriggerMatcher.matchAtEnd("just note"))
  }

  @Test
  fun miscEnabledAcceptsBareNote() {
    TriggerMatcher.miscEnabled = true
    val m = TriggerMatcher.matchAtEnd("uh note")
    assertNotNull(m)
    assertEquals("note", m.phrase)
  }

  @Test
  fun normalizeStripsPunctuation() {
    assertEquals("take note", TriggerMatcher.normalize("Take, Note!"))
  }
}