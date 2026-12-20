package com.peti6inge.englishtraining.voicenotes

/**
 * V3 audio cue specs — aligned with web `CONFIG.AUDIO_CUES` (media-channel sine sweeps).
 * Native playback uses [android.media.AudioTrack] on STREAM_MUSIC (car Bluetooth friendly).
 */
data class CueSpec(
  val startHz: Double,
  val endHz: Double,
  val durationMs: Int,
  val volume: Double,
) {
  val sampleCount: Int
    get() = (SAMPLE_RATE_HZ * durationMs / 1000.0).toInt().coerceAtLeast(1)
}

object RecordCue {
  const val SAMPLE_RATE_HZ = 16_000

  /** Trigger detected — short ack before capture. */
  val triggerAck =
    CueSpec(startHz = 660.0, endHz = 880.0, durationMs = 80, volume = 0.16)

  /** Recording window open (same sweep as web micOn). */
  val recordStart =
    CueSpec(startHz = 880.0, endHz = 1175.0, durationMs = 120, volume = 0.18)

  /** Recording closed (same sweep as web micOff). */
  val recordStop =
    CueSpec(startHz = 1175.0, endHz = 740.0, durationMs = 100, volume = 0.14)

  /** Generate 16-bit PCM mono for [spec] (linear frequency sweep + exponential envelope). */
  fun synthesizePcm16(spec: CueSpec): ShortArray {
    val n = spec.sampleCount
    val out = ShortArray(n)
    val amp = spec.volume.coerceIn(0.0001, 1.0)
    val durSec = spec.durationMs / 1000.0
    var phase = 0.0
    for (i in 0 until n) {
      val t = if (n <= 1) 0.0 else i.toDouble() / (n - 1)
      val freq = spec.startHz + (spec.endHz - spec.startHz) * t
      phase += 2.0 * Math.PI * freq / SAMPLE_RATE_HZ
      val envT = i.toDouble() / SAMPLE_RATE_HZ
      val attack = 0.01.coerceAtMost(durSec * 0.25)
      val gain =
        when {
          envT < attack -> Math.exp(-6.0 + 6.0 * envT / attack)
          else -> Math.exp(-6.0 * (envT - attack) / (durSec - attack + 1e-6).coerceAtLeast(attack))
        } * amp
      val sample = Math.sin(phase) * gain
      out[i] = (sample * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
    }
    return out
  }
}