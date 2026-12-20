package com.peti6inge.englishtraining.voicenotes

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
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
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.peti6inge.englishtraining.MainActivity
import com.peti6inge.englishtraining.R
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
/**
 * Foreground microphone service: EN streaming trigger ASR, FR offline transcription, V3 cues.
 */
class ListenService : Service() {
  companion object {
    const val ACTION_START = "com.peti6inge.englishtraining.voicenotes.START"
    const val ACTION_STOP = "com.peti6inge.englishtraining.voicenotes.STOP"
    const val ACTION_TOGGLE = "com.peti6inge.englishtraining.voicenotes.TOGGLE"
    private const val TAG = "ListenService"
    private const val CHANNEL_ID = "voice_notes_listen"
    private const val NOTIFICATION_ID = 87
    private const val SAMPLE_RATE = 16_000
    private const val MAX_RECORD_MS = 120_000L
    private const val CHUNK_MS = 100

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
    stopListeningInternal()
    releaseRecognizers()
    instance = null
    super.onDestroy()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_STOP -> stopListeningInternal()
      ACTION_TOGGLE ->
        if (running) stopListeningInternal() else startListeningInternal()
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
            if (status.enReady && status.frReady) {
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
    VoiceNotesBridge.setPhase(VoiceNotesBridge.Phase.LISTENING)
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
    val online = onlineRecognizer ?: return
    val stream = online.createStream()
    val buffer = ShortArray(bufferSamples)
    try {
      while (running && !Thread.interrupted()) {
        val read = audioRecord?.read(buffer, 0, buffer.size) ?: break
        if (read <= 0) continue
        val chunk = buffer.copyOf(read)
        when (micPhase) {
          MicPhase.TRIGGER -> processTriggerChunk(online, stream, chunk)
          MicPhase.CAPTURE -> processCaptureChunk(chunk, online, stream)
        }
      }
    } finally {
      stream.release()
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
      playCue(RecordCue.triggerAck)
      playCue(RecordCue.recordStart)
      online.reset(stream)
      micPhase = MicPhase.CAPTURE
      capturePcm.clear()
      captureStartedAt = System.currentTimeMillis()
      VoiceNotesBridge.setPhase(VoiceNotesBridge.Phase.RECORDING)
      updateNotification(getString(R.string.voice_notes_notif_record))
    }
    if (online.isEndpoint(stream)) online.reset(stream)
  }

  private fun processCaptureChunk(
    chunk: ShortArray,
    online: OnlineRecognizer,
    stream: com.k2fsa.sherpa.onnx.OnlineStream,
  ) {
    for (s in chunk) capturePcm.add(s)
    feedStream(stream, chunk)
    while (online.isReady(stream)) online.decode(stream)
    val elapsed = System.currentTimeMillis() - captureStartedAt
    val endpoint = online.isEndpoint(stream) && capturePcm.size > SAMPLE_RATE / 2
    if (endpoint || elapsed >= MAX_RECORD_MS) {
      finishCapture()
      online.reset(stream)
      micPhase = MicPhase.TRIGGER
      VoiceNotesBridge.setPhase(VoiceNotesBridge.Phase.LISTENING)
      updateNotification(getString(R.string.voice_notes_notif_listen))
    }
  }

  private fun finishCapture() {
    playCue(RecordCue.recordStop)
    val pcm = ShortArray(capturePcm.size)
    for (i in capturePcm.indices) pcm[i] = capturePcm[i]
    capturePcm.clear()
    if (pcm.isEmpty()) return
    Thread(
        {
          transcribeAndSave(pcm)
        },
        "voice-notes-transcribe",
      )
      .start()
  }

  private fun transcribeAndSave(pcm: ShortArray) {
    try {
      VoiceNotesBridge.setPhase(VoiceNotesBridge.Phase.TRANSCRIBING)
      val offline = offlineRecognizer ?: initOfflineRecognizer()
      val oStream = offline.createStream()
      val floats = FloatArray(pcm.size) { pcm[it] / 32768.0f }
      oStream.acceptWaveform(floats, SAMPLE_RATE)
      offline.decode(oStream)
      val text = offline.getResult(oStream).text.trim()
      oStream.release()
      val entry =
        recordingStore?.save(
          pcm,
          SAMPLE_RATE,
          text,
          lastTriggerPhrase,
        ) ?: return
      VoiceNotesBridge.emitNoteSaved(entry.id, entry.transcript)
      VoiceNotesBridge.setPhase(VoiceNotesBridge.Phase.LISTENING)
    } catch (t: Throwable) {
      Log.e(TAG, "Transcription failed", t)
      VoiceNotesBridge.setPhase(VoiceNotesBridge.Phase.ERROR, t.message)
      VoiceNotesBridge.setPhase(VoiceNotesBridge.Phase.LISTENING)
    }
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
    val dir = VoiceNotesModels.enTriggerDir(filesDir)
    check(downloader?.verifyEnTriggerDir(dir) == true) { "EN trigger model missing" }
    fun p(name: String) = File(dir, name).absolutePath
    val modelConfig =
      OnlineModelConfig(
        transducer =
          OnlineTransducerModelConfig(
            encoder = p("encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx"),
            decoder = p("decoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx"),
            joiner = p("joiner-epoch-99-avg-1-chunk-16-left-128.int8.onnx"),
          ),
        tokens = p("tokens.txt"),
        bpeVocab = p("bpe.model"),
        modelType = "zipformer2",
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

  private fun playCue(spec: CueSpec) {
    val pcm = RecordCue.synthesizePcm16(spec)
    val minBuf =
      AudioTrack.getMinBufferSize(
        RecordCue.SAMPLE_RATE_HZ,
        AudioFormat.CHANNEL_OUT_MONO,
        AudioFormat.ENCODING_PCM_16BIT,
      )
    val track =
      AudioTrack.Builder()
        .setAudioAttributes(
          AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build(),
        )
        .setAudioFormat(
          AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(RecordCue.SAMPLE_RATE_HZ)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build(),
        )
        .setTransferMode(AudioTrack.MODE_STATIC)
        .setBufferSizeInBytes(minBuf.coerceAtLeast(pcm.size * 2))
        .build()
    track.write(pcm, 0, pcm.size)
    track.play()
    val waitMs = spec.durationMs + 40L
    Thread.sleep(waitMs)
    track.stop()
    track.release()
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