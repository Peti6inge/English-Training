package com.peti6inge.englishtraining.voicenotes

import com.getcapacitor.JSObject
import com.peti6inge.englishtraining.VoiceNotesPlugin
import java.util.concurrent.CopyOnWriteArrayList

/** Thread-safe bridge between [ListenService] and [VoiceNotesPlugin]. */
object VoiceNotesBridge {
  enum class Phase {
    IDLE,
    MODELS,
    LISTENING,
    RECORDING,
    TRANSCRIBING,
    ERROR,
  }

  @Volatile var phase: Phase = Phase.IDLE
  @Volatile var listening: Boolean = false
  @Volatile var miscEnabled: Boolean = false
  @Volatile var partialTranscript: String = ""
  @Volatile var lastNoteId: String? = null
  @Volatile var lastError: String? = null

  @Volatile private var plugin: VoiceNotesPlugin? = null
  private val serviceListeners = CopyOnWriteArrayList<(Phase) -> Unit>()

  fun attachPlugin(p: VoiceNotesPlugin?) {
    plugin = p
    p?.emitState()
  }

  fun updateMiscEnabled(enabled: Boolean) {
    miscEnabled = enabled
    TriggerMatcher.miscEnabled = enabled
  }

  fun addServiceListener(listener: (Phase) -> Unit) {
    serviceListeners.add(listener)
  }

  fun removeServiceListener(listener: (Phase) -> Unit) {
    serviceListeners.remove(listener)
  }

  fun setPhase(next: Phase, error: String? = null) {
    phase = next
    if (error != null) lastError = error
    serviceListeners.forEach { it.invoke(next) }
    plugin?.emitState()
  }

  fun emitPartial(text: String) {
    partialTranscript = text
    plugin?.emitPartial(text)
  }

  fun emitNoteSaved(id: String, transcript: String) {
    lastNoteId = id
    partialTranscript = ""
    plugin?.emitNoteSaved(id, transcript)
    plugin?.emitState()
  }

  fun emitModelsProgress(phase: String, percent: Int, message: String) {
    plugin?.emitModelsProgress(phase, percent, message)
  }

  fun emitModelsStatus(enReady: Boolean, frReady: Boolean, downloading: Boolean, error: String?) {
    plugin?.emitModelsStatus(enReady, frReady, downloading, error)
  }

  fun snapshot(): JSObject {
    val o = JSObject()
    o.put("phase", phase.name.lowercase())
    o.put("listening", listening)
    o.put("miscEnabled", miscEnabled)
    o.put("partial", partialTranscript)
    o.put("lastNoteId", lastNoteId)
    o.put("lastError", lastError)
    return o
  }
}