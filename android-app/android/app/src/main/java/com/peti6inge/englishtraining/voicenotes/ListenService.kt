package com.peti6inge.englishtraining.voicenotes

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KaldiModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.peti6inge.englishtraining.MainActivity
import com.peti6inge.englishtraining.R
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.sqrt
/**
 * Foreground microphone service: FR Kaldi streaming trigger + offline transcription, V3 cues.
 * Also supports a one-shot capture (ACTION_CAPTURE_ONCE) used by the English Learning
 * "take a note" voice command: records immediately, without waiting for the FR trigger.
 */
class ListenService : Service() {
  companion object {
    const val ACTION_START = "com.peti6inge.englishtraining.voicenotes.START"
    const val ACTION_STOP = "com.peti6inge.englishtraining.voicenotes.STOP"
    const val ACTION_TOGGLE = "com.peti6inge.englishtraining.voicenotes.TOGGLE"
    const val ACTION_CAPTURE_ONCE = "com.peti6inge.englishtraining.voicenotes.CAPTURE_ONCE"
    const val EXTRA_TRIGGER_PHRASE = "triggerPhrase"
    const val DEFAULT_ONE_SHOT_TRIGGER = "take a note"
    private const val TAG = "ListenService"
    private const val CHANNEL_ID = "voice_notes_listen"
    private const val NOTIFICATION_ID = 87
    private const val SAMPLE_RATE = 16_000
    private const val MAX_RECORD_MS = 120_000L
    private const val CHUNK_MS = 100
    /** One-shot without the FR model: energy-based end of speech (RMS of 16-bit PCM). */
    private const val ENERGY_SPEECH_RMS = 700.0
    private const val ENERGY_END_SILENCE_MS = 1_500L
    /** One-shot without the FR model: give up if nothing is said within this delay. */
    private const val ENERGY_NO_SPEECH_MS = 8_000L

    @Volatile var instance: ListenService? = null
  }

  private enum class MicPhase { TRIGGER, CAPTURE }

  private var downloader: ModelDownloader? = null
  private var recordingStore: RecordingStore? = null
  private var onlineRecognizer: OnlineRecognizer? = null
  private var offlineRecognizer: OfflineRecognizer? = null
  private var audioRecord: AudioRecord? = null
  private var worker: Thread? = null
  @Volatile private var running = false
  @Volatile private var micPhase = MicPhase.TRIGGER
  private val capturePcm = CopyOnWriteArrayList<Short>()
  private var lastTriggerPhrase = ""
  private var captureStartedAt = 0L
  private var ignoreMicUntilMs = 0L

  /** True while a one-shot capture (English Learning "take a note") owns the current recording. */
  @Volatile private var oneShotActive = false
  /** True when the one-shot started the service itself (continuous FR listening was off). */
  @Volatile private var oneShotStandalone = false
  private var energySpeechSeen = false
  private var energyLastVoiceMs = 0L

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    instance = this
    downloader = ModelDownloader(this)
    recordingStore = RecordingStore(this)
    ensureChannel()
    VoiceNotesBridge.miscEnabled = TriggerMatcher.miscEnabled
  }

  override fun onDestroy() {
    if (oneShotActive) {
      oneShotActive = false
      VoiceNotesBridge.completeOneShot(null, "Service d'écoute arrêté")
    }
    stopListeningInternal()
    releaseRecognizers()
    instance = null
    super.onDestroy()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_STOP -> {
        if (oneShotActive) {
          oneShotActive = false
          VoiceNotesBridge.completeOneShot(null, "Enregistrement interrompu")
        }
        stopListeningInternal()
      }
      ACTION_TOGGLE ->
        if (running) stopListeningInternal() else startListeningInternal()
      ACTION_CAPTURE_ONCE ->
        startCaptureOnce(intent.getStringExtra(EXTRA_TRIGGER_PHRASE) ?: DEFAULT_ONE_SHOT_TRIGGER)
      else -> startListeningInternal()
    }
    return START_STICKY
  }

  private fun startListeningInternal() {
    if (running) return
    running = true
    VoiceNotesBridge.listening = true
    startForegroundCompat(buildNotification(getString(R.string.voice_notes_notif_listen)))
    if (downloader?.areModelsReady() != true) {
      VoiceNotesBridge.setPhase(VoiceNotesBridge.Phase.MODELS)
      downloader?.ensureAll(
        object : ModelDownloader.Listener {
          override fun onStatus(status: ModelDownloader.Status) {
            if (status.frReady) {
              try {
                initRecognizers()
                startMicLoop()
              } catch (t: Throwable) {
                fail(t)
              }
            } else if (status.lastError != null) {
              fail(IllegalStateException(status.lastError))
            }
          }
        })
      return
    }
    try {
      initRecognizers()
      startMicLoop()
    } catch (t: Throwable) {
      fail(t)
    }
  }

  /**
   * One-shot capture: jump straight into [MicPhase.CAPTURE] (start beep, record until
   * end of speech / max duration, end beep, save). Works with or without the FR model.
   */
  private fun startCaptureOnce(triggerPhrase: String) {
    // The pending caller keeps its own callback; a concurrent request is ignored.
    if (oneShotActive) return
    val continuousActive = running && VoiceNotesBridge.listening && worker?.isAlive == true && audioRecord != null
    if (running && VoiceNotesBridge.listening && micPhase == MicPhase.CAPTURE) {
      VoiceNotesBridge.completeOneShot(null, "Un enregistrement de note est déjà en cours")
      return
    }
    // Continuous listening still downloading its FR model: no mic loop yet.
    if (running && VoiceNotesBridge.listening) {
      VoiceNotesBridge.completeOneShot(null, "Écoute Notes vocales pas encore prête")
      return
    }
    oneShotActive = true
    lastTriggerPhrase = triggerPhrase.ifBlank { DEFAULT_ONE_SHOT_TRIGGER }

    if (continuousActive) {
      // Reuse the running continuous loop: it is waiting for the FR trigger.
      oneShotStandalone = false
      beginCapture()
      return
    }

    oneShotStandalone = true
    running = true
    startForegroundCompat(buildNotification(getString(R.string.voice_notes_notif_record)))
    // The FR model is optional here: it only provides endpoint detection + local transcript.
    if (downloader?.isFrOfflineReady() == true) {
      try {
        initRecognizers()
      } catch (t: Throwable) {
        Log.w(TAG, "FR model unavailable for one-shot capture, using energy endpoint", t)
        releaseRecognizers()
      }
    }
    try {
      beginCapture()
      startMicLoop()
    } catch (t: Throwable) {
      Log.e(TAG, "One-shot capture failed to start", t)
      oneShotActive = false
      VoiceNotesBridge.completeOneShot(null, t.message ?: "Micro indisponible")
      stopListeningInternal()
    }
  }

  private fun beginCapture() {
    Thread({ RecordCue.playStartCue() }, "voice-notes-cue").start()
    micPhase = MicPhase.CAPTURE
    capturePcm.clear()
    captureStartedAt = System.currentTimeMillis()
    ignoreMicUntilMs = captureStartedAt + RecordCue.MIC_IGNORE_MS
    energySpeechSeen = false
    energyLastVoiceMs = captureStartedAt
    VoiceNotesBridge.setPhase(VoiceNotesBridge.Phase.RECORDING)
    updateNotification(getString(R.string.voice_notes_notif_record))
  }

  private fun stopListeningInternal() {
    running = false
    VoiceNotesBridge.listening = false
    worker?.interrupt()
    worker = null
    stopAudioRecord()
    micPhase = MicPhase.TRIGGER
    capturePcm.clear()
    VoiceNotesBridge.setPhase(VoiceNotesBridge.Phase.IDLE)
    stopForeground(STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  private fun fail(t: Throwable) {
    Log.e(TAG, "ListenService error", t)
    VoiceNotesBridge.setPhase(VoiceNotesBridge.Phase.ERROR, t.message)
    stopListeningInternal()
  }

  private fun startMicLoop() {
    if (!(oneShotActive && oneShotStandalone)) {
      VoiceNotesBridge.setPhase(VoiceNotesBridge.Phase.LISTENING)
    }
    val minBuf = AudioRecord.getMinBufferSize(
      SAMPLE_RATE,
      AudioFormat.CHANNEL_IN_MONO,
      AudioFormat.ENCODING_PCM_16BIT,
    )
    val bufferSamples = (SAMPLE_RATE * CHUNK_MS) / 1000
    audioRecord =
      AudioRecord(
        MediaRecorder.AudioSource.VOICE_RECOGNITION,
        SAMPLE_RATE,
        AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT,
        minBuf.coerceAtLeast(bufferSamples * 2 * 2),
      )
    check(audioRecord?.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord init failed" }
    audioRecord?.startRecording()
    worker =
      Thread(
          {
            processMic(bufferSamples)
          },
          "voice-notes-mic",
        )
        .also { it.start() }
  }

  private fun processMic(bufferSamples: Int) {
    val online = onlineRecognizer
    val stream = online?.createStream()
    val buffer = ShortArray(bufferSamples)
    try {
      while (running && !Thread.interrupted()) {
        val read = audioRecord?.read(buffer, 0, buffer.size) ?: break
        if (read <= 0) continue
        val chunk = buffer.copyOf(read)
        when (micPhase) {
          MicPhase.TRIGGER ->
            if (online != null && stream != null) processTriggerChunk(online, stream, chunk)
          MicPhase.CAPTURE -> processCaptureChunk(chunk, online, stream)
        }
      }
    } finally {
      stream?.release()
    }
  }

  private fun processTriggerChunk(
    online: OnlineRecognizer,
    stream: com.k2fsa.sherpa.onnx.OnlineStream,
    chunk: ShortArray,
  ) {
    feedStream(stream, chunk)
    while (online.isReady(stream)) online.decode(stream)
    val text = online.getResult(stream).text.trim()
    if (text.isNotEmpty()) VoiceNotesBridge.emitPartial(text)
    val match = TriggerMatcher.matchAtEnd(text)
    if (match != null) {
      lastTriggerPhrase = match.phrase
      beginCapture()
      online.reset(stream)
    }
    if (online.isEndpoint(stream)) online.reset(stream)
  }

  private fun processCaptureChunk(
    chunk: ShortArray,
    online: OnlineRecognizer?,
    stream: com.k2fsa.sherpa.onnx.OnlineStream?,
  ) {
    val now = System.currentTimeMillis()
    val keep = now >= ignoreMicUntilMs
    if (keep) {
      for (s in chunk) capturePcm.add(s)
    }
    val endpoint: Boolean
    if (online != null && stream != null) {
      feedStream(stream, chunk)
      while (online.isReady(stream)) online.decode(stream)
      endpoint = online.isEndpoint(stream) && capturePcm.size > SAMPLE_RATE / 2
    } else {
      endpoint = energyEndpoint(chunk, now, keep)
    }
    val elapsed = now - captureStartedAt
    if (endpoint || elapsed >= MAX_RECORD_MS) {
      val wasOneShot = oneShotActive
      val standalone = wasOneShot && oneShotStandalone
      finishCapture(wasOneShot, standalone)
      stream?.let { online?.reset(it) }
      if (standalone) {
        // Free the microphone right away so English Learning can resume.
        running = false
        stopAudioRecord()
        micPhase = MicPhase.TRIGGER
      } else {
        micPhase = MicPhase.TRIGGER
        VoiceNotesBridge.setPhase(VoiceNotesBridge.Phase.LISTENING)
        updateNotification(getString(R.string.voice_notes_notif_listen))
      }
    }
  }

  /** Fallback end-of-speech detection when the FR streaming model is not loaded. */
  private fun energyEndpoint(chunk: ShortArray, now: Long, keep: Boolean): Boolean {
    if (keep && chunk.isNotEmpty()) {
      var sum = 0.0
      for (s in chunk) sum += s.toDouble() * s.toDouble()
      val rms = sqrt(sum / chunk.size)
      if (rms >= ENERGY_SPEECH_RMS) {
        energySpeechSeen = true
        energyLastVoiceMs = now
      }
    }
    if (energySpeechSeen) return now - energyLastVoiceMs >= ENERGY_END_SILENCE_MS
    return now - captureStartedAt >= ENERGY_NO_SPEECH_MS
  }

  private fun finishCapture(wasOneShot: Boolean, standalone: Boolean) {
    Thread({ RecordCue.playEndCue() }, "voice-notes-cue-end").start()
    val pcm = ShortArray(capturePcm.size)
    for (i in capturePcm.indices) pcm[i] = capturePcm[i]
    capturePcm.clear()
    if (pcm.isEmpty()) {
      if (wasOneShot) {
        oneShotActive = false
        VoiceNotesBridge.completeOneShot(null, "Aucun audio capturé")
        if (standalone) stopStandaloneLater()
      }
      return
    }
    Thread(
        {
          transcribeAndSave(pcm, wasOneShot, standalone)
        },
        "voice-notes-transcribe",
      )
      .start()
  }

  private fun transcribeAndSave(pcm: ShortArray, wasOneShot: Boolean, standalone: Boolean) {
    var saved: RecordingStore.Entry? = null
    var error: String? = null
    try {
      VoiceNotesBridge.setPhase(VoiceNotesBridge.Phase.TRANSCRIBING)
      var text = ""
      // Local FR transcription only if the offline model is already present; otherwise the
      // .wav is still saved (empty transcript) and the 21h routine transcribes it.
      if (offlineRecognizer != null || downloader?.isFrOfflineReady() == true) {
        try {
          val offline = offlineRecognizer ?: initOfflineRecognizer()
          offlineRecognizer = offline
          val oStream = offline.createStream()
          val floats = FloatArray(pcm.size) { pcm[it] / 32768.0f }
          oStream.acceptWaveform(floats, SAMPLE_RATE)
          offline.decode(oStream)
          text = offline.getResult(oStream).text.trim()
          oStream.release()
        } catch (t: Throwable) {
          if (!wasOneShot) throw t
          Log.w(TAG, "One-shot local transcription failed, saving audio only", t)
          text = ""
        }
      } else if (!wasOneShot) {
        check(false) { "FR model missing" }
      }
      val entry =
        recordingStore?.save(
          pcm,
          SAMPLE_RATE,
          text,
          lastTriggerPhrase,
        )
      if (entry == null) {
        error = "Sauvegarde impossible"
      } else {
        saved = entry
        VoiceNotesBridge.emitNoteSaved(entry.id, entry.transcript)
      }
      VoiceNotesBridge.setPhase(
        if (standalone) VoiceNotesBridge.Phase.IDLE else VoiceNotesBridge.Phase.LISTENING,
      )
    } catch (t: Throwable) {
      Log.e(TAG, "Transcription failed", t)
      error = t.message ?: "Transcription échouée"
      VoiceNotesBridge.setPhase(VoiceNotesBridge.Phase.ERROR, t.message)
      if (!standalone) VoiceNotesBridge.setPhase(VoiceNotesBridge.Phase.LISTENING)
    } finally {
      if (wasOneShot) {
        oneShotActive = false
        VoiceNotesBridge.completeOneShot(saved, if (saved == null) error ?: "Note non enregistrée" else null)
      }
      if (standalone) stopStandaloneLater()
    }
  }

  /** Stops a service that was started only for a one-shot capture (continuous listening was off). */
  private fun stopStandaloneLater() {
    oneShotStandalone = false
    if (VoiceNotesBridge.listening) return
    running = false
    stopAudioRecord()
    stopForeground(STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  private fun feedStream(stream: com.k2fsa.sherpa.onnx.OnlineStream, chunk: ShortArray) {
    val samples = FloatArray(chunk.size) { chunk[it] / 32768.0f }
    stream.acceptWaveform(samples, SAMPLE_RATE)
  }

  private fun initRecognizers() {
    if (onlineRecognizer == null) onlineRecognizer = buildOnlineRecognizer()
    if (offlineRecognizer == null) offlineRecognizer = initOfflineRecognizer()
  }

  private fun initOfflineRecognizer(): OfflineRecognizer {
    val dir = VoiceNotesModels.frOfflineDir(filesDir)
    check(downloader?.verifyFrOfflineDir(dir) == true) { "FR model missing" }
    val config =
      OfflineRecognizerConfig(
        featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80, dither = 0.0f),
        modelConfig =
          OfflineModelConfig(
            kaldi = KaldiModelConfig(modelDir = dir.absolutePath),
            numThreads = 2,
          ),
      )
    return OfflineRecognizer(assetManager = null, config = config)
  }

  private fun buildOnlineRecognizer(): OnlineRecognizer {
    val dir = VoiceNotesModels.frOfflineDir(filesDir)
    check(downloader?.verifyFrOfflineDir(dir) == true) { "FR model missing" }
    val modelConfig =
      OnlineModelConfig(
        kaldi = KaldiModelConfig(modelDir = dir.absolutePath),
        numThreads = 2,
      )
    val config =
      OnlineRecognizerConfig(
        featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80, dither = 0.0f),
        modelConfig = modelConfig,
        endpointConfig =
          EndpointConfig(
            rule1 = EndpointRule(false, 2.4f, 0.0f),
            rule2 = EndpointRule(true, 1.2f, 0.0f),
            rule3 = EndpointRule(false, 0.0f, 20.0f),
          ),
        enableEndpoint = true,
      )
    return OnlineRecognizer(assetManager = null, config = config)
  }

  private fun releaseRecognizers() {
    onlineRecognizer?.release()
    offlineRecognizer?.release()
    onlineRecognizer = null
    offlineRecognizer = null
  }

  private fun stopAudioRecord() {
    try {
      audioRecord?.stop()
    } catch (_: Exception) {
    }
    audioRecord?.release()
    audioRecord = null
  }

  private fun ensureChannel() {
    val mgr = getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel =
        NotificationChannel(CHANNEL_ID, getString(R.string.voice_notes_channel), NotificationManager.IMPORTANCE_LOW)
      mgr.createNotificationChannel(channel)
    }
  }

  private fun buildNotification(text: String): Notification {
    val open =
      PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val stopIntent = Intent(this, ListenService::class.java).setAction(ACTION_STOP)
    val stopPending =
      PendingIntent.getService(
        this,
        1,
        stopIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_et)
      .setContentTitle(getString(R.string.voice_notes_notif_title))
      .setContentText(text)
      .setContentIntent(open)
      .setOngoing(true)
      .addAction(0, getString(R.string.voice_notes_action_stop), stopPending)
      .build()
  }

  private fun updateNotification(text: String) {
    val mgr = getSystemService(NotificationManager::class.java)
    mgr.notify(NOTIFICATION_ID, buildNotification(text))
  }

  private fun startForegroundCompat(notification: Notification) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      startForeground(
        NOTIFICATION_ID,
        notification,
        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
      )
    } else {
      startForeground(NOTIFICATION_ID, notification)
    }
  }
}
