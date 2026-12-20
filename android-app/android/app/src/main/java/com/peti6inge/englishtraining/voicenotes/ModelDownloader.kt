package com.peti6inge.englishtraining.voicenotes

import android.content.Context
import android.util.Log
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/**
 * Downloads and extracts Sherpa ONNX models into app private storage.
 * Reports progress, verifies required files, retries transient network errors.
 */
class ModelDownloader(private val context: Context) {
  data class Progress(val phase: String, val percent: Int, val message: String)

  data class Status(
    val enReady: Boolean,
    val frReady: Boolean,
    val downloading: Boolean,
    val lastError: String?,
  )

  interface Listener {
    fun onProgress(progress: Progress) {}

    fun onStatus(status: Status) {}
  }

  companion object {
    private const val TAG = "VoiceNotesModels"
    private const val MAX_ATTEMPTS = 4
    private const val CONNECT_TIMEOUT_MS = 30_000
    private const val READ_TIMEOUT_MS = 120_000
    private const val BUFFER_SIZE = 64 * 1024
  }

  @Volatile private var lastError: String? = null
  private val downloading = AtomicBoolean(false)
  private val listeners = mutableSetOf<Listener>()

  fun addListener(listener: Listener) = synchronized(listeners) { listeners.add(listener) }

  fun removeListener(listener: Listener) = synchronized(listeners) { listeners.remove(listener) }

  fun status(): Status =
    Status(
      enReady = isEnTriggerReady(),
      frReady = isFrOfflineReady(),
      downloading = downloading.get(),
      lastError = lastError,
    )

  fun isEnTriggerReady(): Boolean = verifyEnTriggerDir(VoiceNotesModels.enTriggerDir(context.filesDir))

  fun isFrOfflineReady(): Boolean = verifyFrOfflineDir(VoiceNotesModels.frOfflineDir(context.filesDir))

  fun areModelsReady(): Boolean = isEnTriggerReady() && isFrOfflineReady()

  fun ensureAll(listener: Listener? = null) {
    listener?.let { addListener(it) }
    if (!downloading.compareAndSet(false, true)) return
    lastError = null
    Thread(
        {
          try {
            ensureEnTrigger()
            ensureFrOffline()
            emitStatus()
          } catch (t: Throwable) {
            lastError = t.message ?: t.javaClass.simpleName
            Log.e(TAG, "Model download failed", t)
            emitProgress("error", 0, lastError ?: "error")
            emitStatus()
          } finally {
            downloading.set(false)
            listener?.let { removeListener(it) }
          }
        },
        "voice-notes-models",
      )
      .start()
  }

  private fun ensureEnTrigger() {
    val dir = VoiceNotesModels.enTriggerDir(context.filesDir)
    if (verifyEnTriggerDir(dir)) {
      emitProgress("en", 100, "EN trigger model ready")
      return
    }
    val root = VoiceNotesModels.modelsRoot(context.filesDir)
    root.mkdirs()
    val archive = File(root, "en-trigger.tar.bz2")
    downloadWithRetry(VoiceNotesModels.EN_TRIGGER_ARCHIVE_URL, archive) { pct ->
      emitProgress("en-download", pct, "Downloading EN trigger…")
    }
    emitProgress("en-extract", 0, "Extracting EN trigger…")
    extractTarBz2(archive, root)
    archive.delete()
    check(verifyEnTriggerDir(dir)) { "EN trigger model incomplete after extract" }
    emitProgress("en", 100, "EN trigger model ready")
  }

  private fun ensureFrOffline() {
    val dir = VoiceNotesModels.frOfflineDir(context.filesDir)
    if (verifyFrOfflineDir(dir)) {
      emitProgress("fr", 100, "FR offline model ready")
      return
    }
    val root = VoiceNotesModels.modelsRoot(context.filesDir)
    root.mkdirs()
    val archive = File(root, "fr-offline.zip")
    downloadWithRetry(VoiceNotesModels.FR_OFFLINE_ARCHIVE_URL, archive) { pct ->
      emitProgress("fr-download", pct, "Downloading FR offline…")
    }
    emitProgress("fr-extract", 0, "Extracting FR offline…")
    extractZip(archive, root)
    archive.delete()
    check(verifyFrOfflineDir(dir)) { "FR offline model incomplete after extract" }
    emitProgress("fr", 100, "FR offline model ready")
  }

  private fun downloadWithRetry(url: String, dest: File, onPercent: (Int) -> Unit) {
    var last: Exception? = null
    repeat(MAX_ATTEMPTS) { attempt ->
      try {
        downloadOnce(url, dest, onPercent)
        return
      } catch (e: Exception) {
        last = e
        dest.delete()
        val backoffMs = (1000L shl attempt).coerceAtMost(16_000L)
        Log.w(TAG, "Download attempt ${attempt + 1} failed: ${e.message}")
        Thread.sleep(backoffMs)
      }
    }
    throw last ?: IllegalStateException("download failed")
  }

  private fun downloadOnce(url: String, dest: File, onPercent: (Int) -> Unit) {
    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
      connectTimeout = CONNECT_TIMEOUT_MS
      readTimeout = READ_TIMEOUT_MS
      instanceFollowRedirects = true
    }
    connection.connect()
    val code = connection.responseCode
    check(code in 200..299) { "HTTP $code for $url" }
    val total = connection.contentLengthLong.takeIf { it > 0 } ?: -1L
    dest.parentFile?.mkdirs()
    connection.inputStream.use { raw ->
      BufferedInputStream(raw, BUFFER_SIZE).use { input ->
        FileOutputStream(dest).use { out ->
          val buf = ByteArray(BUFFER_SIZE)
          var readTotal = 0L
          while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
            readTotal += n
            if (total > 0) {
              val pct = ((readTotal * 100) / total).toInt().coerceIn(0, 100)
              onPercent(pct)
            }
          }
          out.fd.sync()
        }
      }
    }
    check(dest.length() > 0) { "empty download" }
    onPercent(100)
  }

  private fun extractTarBz2(archive: File, destRoot: File) {
    BZip2CompressorInputStream(BufferedInputStream(archive.inputStream())).use { bz ->
      TarArchiveInputStream(bz).use { tar ->
        var entry = tar.nextEntry
        while (entry != null) {
          if (!entry.isDirectory) {
            val outFile = File(destRoot, entry.name)
            outFile.parentFile?.mkdirs()
            FileOutputStream(outFile).use { out -> tar.copyTo(out) }
          }
          entry = tar.nextEntry
        }
      }
    }
  }

  private fun extractZip(archive: File, destRoot: File) {
    ZipInputStream(BufferedInputStream(archive.inputStream())).use { zip ->
      var entry: ZipEntry? = zip.nextEntry
      while (entry != null) {
        if (!entry.isDirectory) {
          val outFile = File(destRoot, entry.name)
          outFile.parentFile?.mkdirs()
          FileOutputStream(outFile).use { out -> zip.copyTo(out) }
        }
        entry = zip.nextEntry
      }
    }
  }

  fun verifyEnTriggerDir(dir: File): Boolean {
    if (!dir.isDirectory) return false
    return VoiceNotesModels.EN_TRIGGER_REQUIRED_FILES.all { name ->
      val f = File(dir, name)
      f.isFile && f.length() > 0L
    }
  }

  fun verifyFrOfflineDir(dir: File): Boolean {
    if (!dir.isDirectory) return false
    return VoiceNotesModels.FR_OFFLINE_REQUIRED_PATHS.all { rel ->
      val f = File(dir, rel)
      f.isFile && f.length() > 0L
    }
  }

  /** Optional SHA-256 for diagnostics (not shipped with models). */
  fun sha256(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
      val buf = ByteArray(BUFFER_SIZE)
      while (true) {
        val n = input.read(buf)
        if (n <= 0) break
        md.update(buf, 0, n)
      }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
  }

  private fun emitProgress(phase: String, percent: Int, message: String) {
    val p = Progress(phase, percent, message)
    VoiceNotesBridge.emitModelsProgress(phase, percent, message)
    synchronized(listeners) { listeners.forEach { it.onProgress(p) } }
  }

  private fun emitStatus() {
    val s = status()
    VoiceNotesBridge.emitModelsStatus(s.enReady, s.frReady, s.downloading, s.lastError)
    synchronized(listeners) { listeners.forEach { it.onStatus(s) } }
  }
}