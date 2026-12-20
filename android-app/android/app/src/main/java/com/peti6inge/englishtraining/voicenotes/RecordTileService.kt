package com.peti6inge.englishtraining.voicenotes

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat

/** Quick-settings tile to start/stop background voice-note listening. */
class RecordTileService : TileService() {
  override fun onStartListening() {
    super.onStartListening()
    refresh()
    VoiceNotesBridge.addServiceListener(::onPhase)
  }

  override fun onStopListening() {
    VoiceNotesBridge.removeServiceListener(::onPhase)
    super.onStopListening()
  }

  override fun onClick() {
    unlockAndRun {
      val intent =
        Intent(this, ListenService::class.java).setAction(ListenService.ACTION_TOGGLE)
      ContextCompat.startForegroundService(this, intent)
      refresh()
    }
  }

  private fun onPhase(@Suppress("UNUSED_PARAMETER") phase: VoiceNotesBridge.Phase) {
    refresh()
  }

  private fun refresh() {
    val tile = qsTile ?: return
    val active = VoiceNotesBridge.listening
    tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
    tile.label = if (active) "Notes vocales ON" else "Notes vocales"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      tile.subtitle =
        when (VoiceNotesBridge.phase) {
          VoiceNotesBridge.Phase.RECORDING -> "Enregistrement…"
          VoiceNotesBridge.Phase.TRANSCRIBING -> "Transcription…"
          VoiceNotesBridge.Phase.MODELS -> "Modèles…"
          VoiceNotesBridge.Phase.LISTENING -> "Écoute"
          else -> null
        }
    }
    tile.updateTile()
  }
}