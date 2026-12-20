package com.peti6inge.englishtraining.voicenotes

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Persists captured PCM notes as WAV + JSON index under private storage. */
class RecordingStore(context: Context) {
  data class Entry(
    val id: String,
    val createdAtMs: Long,
    val transcript: String,
    val triggerPhrase: String,
    val durationMs: Int,
    val wavFile: File,
  )

  private val root = File(context.filesDir, "voice-notes/recordings").also { it.mkdirs() }
  private val indexFile = File(root, "index.json")

  fun list(): List<Entry> {
    val arr = readIndex()
    val out = ArrayList<Entry>(arr.length())
    for (i in 0 until arr.length()) {
      parseEntry(arr.getJSONObject(i))?.let { out.add(it) }
    }
    return out.sortedByDescending { it.createdAtMs }
  }

  fun get(id: String): Entry? = list().firstOrNull { it.id == id }

  fun save(
    pcm16: ShortArray,
    sampleRateHz: Int,
    transcript: String,
    triggerPhrase: String,
  ): Entry {
    val id = UUID.randomUUID().toString()
    val createdAtMs = System.currentTimeMillis()
    val wav = File(root, "$id.wav")
    writeWav(wav, pcm16, sampleRateHz)
    val durationMs = (pcm16.size * 1000L / sampleRateHz).toInt()
    val obj =
      JSONObject()
        .put("id", id)
        .put("createdAtMs", createdAtMs)
        .put("transcript", transcript)
        .put("triggerPhrase", triggerPhrase)
        .put("durationMs", durationMs)
        .put("wav", wav.name)
    val index = readIndex()
    index.put(obj)
    writeIndex(index)
    return Entry(id, createdAtMs, transcript, triggerPhrase, durationMs, wav)
  }

  fun delete(id: String): Boolean {
    val index = readIndex()
    var removed = false
    val next = JSONArray()
    for (i in 0 until index.length()) {
      val obj = index.getJSONObject(i)
      if (obj.getString("id") == id) {
        File(root, obj.optString("wav", "$id.wav")).delete()
        removed = true
      } else {
        next.put(obj)
      }
    }
    if (removed) writeIndex(next)
    return removed
  }

  fun clear() {
    list().forEach { it.wavFile.delete() }
    writeIndex(JSONArray())
  }

  private fun parseEntry(obj: JSONObject): Entry? {
    return try {
      val id = obj.getString("id")
      val wav = File(root, obj.getString("wav"))
      if (!wav.isFile) return null
      Entry(
        id = id,
        createdAtMs = obj.getLong("createdAtMs"),
        transcript = obj.optString("transcript", ""),
        triggerPhrase = obj.optString("triggerPhrase", ""),
        durationMs = obj.optInt("durationMs", 0),
        wavFile = wav,
      )
    } catch (_: Exception) {
      null
    }
  }

  private fun readIndex(): JSONArray {
    if (!indexFile.isFile) return JSONArray()
    return try {
      JSONArray(indexFile.readText())
    } catch (_: Exception) {
      JSONArray()
    }
  }

  private fun writeIndex(arr: JSONArray) {
    indexFile.writeText(arr.toString())
  }

  companion object {
    fun writeWav(file: File, samples: ShortArray, sampleRateHz: Int) {
      val dataBytes = samples.size * 2
      val total = 36 + dataBytes
      val buffer = ByteBuffer.allocate(total + 8).order(ByteOrder.LITTLE_ENDIAN)
      buffer.put("RIFF".toByteArray())
      buffer.putInt(total)
      buffer.put("WAVE".toByteArray())
      buffer.put("fmt ".toByteArray())
      buffer.putInt(16)
      buffer.putShort(1)
      buffer.putShort(1)
      buffer.putInt(sampleRateHz)
      buffer.putInt(sampleRateHz * 2)
      buffer.putShort(2)
      buffer.putShort(16)
      buffer.put("data".toByteArray())
      buffer.putInt(dataBytes)
      for (s in samples) buffer.putShort(s)
      file.outputStream().use { it.write(buffer.array(), 0, buffer.position()) }
    }
  }
}