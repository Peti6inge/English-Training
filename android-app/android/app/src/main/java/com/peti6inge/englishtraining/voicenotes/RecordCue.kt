package com.peti6inge.englishtraining.voicenotes

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/**
 * V3 cue tones: 16-bit PCM @ 44.1 kHz, ~92 % peak, notification stream at volume 1.0.
 */
object RecordCue {
  const val SAMPLE_RATE_HZ = 44_100
  const val PEAK = 0.92
  const val START_MS = 220
  const val MIC_IGNORE_MS = 340

  /** Start beep: 1046 Hz sine, 220 ms. */
  fun startBeepPcm(): ShortArray = sinePcm(frequencyHz = 1046.0, durationMs = START_MS)

  /** End: 620 Hz, 110 ms / 70 ms gap / 110 ms. */
  fun endBeepPcm(): ShortArray {
    val a = sinePcm(620.0, 110)
    val gap = ShortArray((SAMPLE_RATE_HZ * 0.070).toInt())
    val b = sinePcm(620.0, 110)
    return a + gap + b
  }

  fun playStartCue() = playPcm(startBeepPcm())

  fun playEndCue() = playPcm(endBeepPcm())

  internal fun sinePcm(frequencyHz: Double, durationMs: Int): ShortArray {
    val n = (SAMPLE_RATE_HZ * durationMs / 1000.0).toInt().coerceAtLeast(1)
    val out = ShortArray(n)
    val attack = (SAMPLE_RATE_HZ * 0.006).toInt().coerceAtLeast(1)
    val release = attack
    var phase = 0.0
    for (i in 0 until n) {
      phase += 2.0 * Math.PI * frequencyHz / SAMPLE_RATE_HZ
      val env =
        when {
          i < attack -> i.toDouble() / attack
          i > n - release -> (n - i).toDouble() / release
          else -> 1.0
        }
      val sample = Math.sin(phase) * PEAK * env
      out[i] = (sample * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
    }
    return out
  }

  private fun playPcm(pcm: ShortArray) {
    val minBuf =
      AudioTrack.getMinBufferSize(
        SAMPLE_RATE_HZ,
        AudioFormat.CHANNEL_OUT_MONO,
        AudioFormat.ENCODING_PCM_16BIT,
      )
    val track =
      AudioTrack.Builder()
        .setAudioAttributes(
          AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build(),
        )
        .setAudioFormat(
          AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE_HZ)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build(),
        )
        .setTransferMode(AudioTrack.MODE_STATIC)
        .setBufferSizeInBytes(minBuf.coerceAtLeast(pcm.size * 2))
        .build()
    track.setVolume(1.0f)
    track.write(pcm, 0, pcm.size)
    track.play()
    Thread.sleep((pcm.size * 1000L / SAMPLE_RATE_HZ) + 30L)
    track.stop()
    track.release()
  }
}