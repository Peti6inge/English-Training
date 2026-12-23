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
  fun matchesPrendsUneNoteAtEnd() {
    val m = TriggerMatcher.matchAtEnd("d'accord prends une note")
    assertNotNull(m)
    assertEquals("prends une note", m.phrase)
  }

  @Test
  fun fuzzyPrendsNoteTypo() {
    val m = TriggerMatcher.matchAtEnd("ok prend une note")
    assertNotNull(m)
    assertEquals("prend une note", m.phrase)
  }

  @Test
  fun miscDisabledRejectsBareNote() {
    assertNull(TriggerMatcher.matchAtEnd("juste note"))
  }

  @Test
  fun miscEnabledAcceptsBareNote() {
    TriggerMatcher.miscEnabled = true
    val m = TriggerMatcher.matchAtEnd("euh note")
    assertNotNull(m)
    assertEquals("note", m.phrase)
  }

  @Test
  fun normalizeStripsAccentsAndPunctuation() {
    assertEquals("prenez une note", TriggerMatcher.normalize("Prenez, une note!"))
    assertEquals("prendre une note", TriggerMatcher.normalize("préndre une note"))
  }
}