package com.peti6inge.englishtraining.voicenotes

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Persists captured PCM notes as WAV + TXT + JSON meta under private storage. */
class RecordingStore(context: Context) {
  data class Entry(
    val id: String,
    val createdAtMs: Long,
    val transcript: String,
    val triggerPhrase: String,
    val durationMs: Int,
    val wavFile: File,
    val txtFile: File,
    val metaFile: File,
    val driveSyncStatus: String,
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
    val txt = File(root, "$id.txt")
    val meta = File(root, "$id.json")
    writeWav(wav, pcm16, sampleRateHz)
    txt.writeText(transcript)
    val durationMs = (pcm16.size * 1000L / sampleRateHz).toInt()
    val driveSyncStatus = "pending"
    val metaJson =
      JSONObject()
        .put("id", id)
        .put("createdAtMs", createdAtMs)
        .put("transcript", transcript)
        .put("triggerPhrase", triggerPhrase)
        .put("durationMs", durationMs)
        .put("driveSyncStatus", driveSyncStatus)
        .put("sampleRateHz", sampleRateHz)
    meta.writeText(metaJson.toString(2))
    val indexRow =
      JSONObject()
        .put("id", id)
        .put("createdAtMs", createdAtMs)
        .put("transcript", transcript)
        .put("triggerPhrase", triggerPhrase)
        .put("durationMs", durationMs)
        .put("wav", wav.name)
        .put("txt", txt.name)
        .put("meta", meta.name)
        .put("driveSyncStatus", driveSyncStatus)
    val index = readIndex()
    index.put(indexRow)
    writeIndex(index)
    return Entry(id, createdAtMs, transcript, triggerPhrase, durationMs, wav, txt, meta, driveSyncStatus)
  }

  fun setDriveSyncStatus(id: String, status: String): Boolean {
    val index = readIndex()
    var ok = false
    for (i in 0 until index.length()) {
      val obj = index.getJSONObject(i)
      if (obj.getString("id") == id) {
        obj.put("driveSyncStatus", status)
        File(root, obj.optString("meta", "$id.json")).takeIf { it.isFile }?.let { metaFile ->
          try {
            val meta = JSONObject(metaFile.readText())
            meta.put("driveSyncStatus", status)
            metaFile.writeText(meta.toString(2))
          } catch (_: Exception) {
            /* ignore */
          }
        }
        ok = true
        break
      }
    }
    if (ok) writeIndex(index)
    return ok
  }

  fun delete(id: String): Boolean {
    val index = readIndex()
    var removed = false
    val next = JSONArray()
    for (i in 0 until index.length()) {
      val obj = index.getJSONObject(i)
      if (obj.getString("id") == id) {
        File(root, obj.optString("wav", "$id.wav")).delete()
        File(root, obj.optString("txt", "$id.txt")).delete()
        File(root, obj.optString("meta", "$id.json")).delete()
        removed = true
      } else {
        next.put(obj)
      }
    }
    if (removed) writeIndex(next)
    return removed
  }

  fun clear() {
    list().forEach {
      it.wavFile.delete()
      it.txtFile.delete()
      it.metaFile.delete()
    }
    writeIndex(JSONArray())
  }

  private fun parseEntry(obj: JSONObject): Entry? {
    return try {
      val id = obj.getString("id")
      val wav = File(root, obj.getString("wav"))
      if (!wav.isFile) return null
      val txt = File(root, obj.optString("txt", "$id.txt"))
      val meta = File(root, obj.optString("meta", "$id.json"))
      val driveSyncStatus = obj.optString("driveSyncStatus", "pending")
      Entry(
        id = id,
        createdAtMs = obj.getLong("createdAtMs"),
        transcript = obj.optString("transcript", ""),
        triggerPhrase = obj.optString("triggerPhrase", ""),
        durationMs = obj.optInt("durationMs", 0),
        wavFile = wav,
        txtFile = txt,
        metaFile = meta,
        driveSyncStatus = driveSyncStatus,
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