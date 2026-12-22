package com.peti6inge.englishtraining.voicenotes

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Locale

object VoiceNotesExport {
  private const val FOLDER = "EnglishTraining/NotesVocales"

  fun exportNoteToDownloads(context: Context, entry: RecordingStore.Entry): List<String> {
    val names = mutableListOf<String>()
    names.add(
      saveDownload(
        context,
        "${entry.id}.wav",
        "audio/wav",
        entry.wavFile.readBytes(),
      ),
    )
    if (entry.txtFile.isFile) {
      names.add(
        saveDownload(
          context,
          "${entry.id}.txt",
          "text/plain",
          entry.txtFile.readBytes(),
        ),
      )
    }
    if (entry.metaFile.isFile) {
      names.add(
        saveDownload(
          context,
          "${entry.id}.json",
          "application/json",
          entry.metaFile.readBytes(),
        ),
      )
    }
    return names
  }

  fun shareNote(context: Context, entry: RecordingStore.Entry) {
    val cacheDir = File(context.cacheDir, "voice-notes-share").also { it.mkdirs() }
    val wavOut = File(cacheDir, "${entry.id}.wav")
    entry.wavFile.copyTo(wavOut, overwrite = true)
    val uris = ArrayList<Uri>()
    uris.add(fileUri(context, wavOut))
    if (entry.txtFile.isFile) {
      val txtOut = File(cacheDir, "${entry.id}.txt")
      entry.txtFile.copyTo(txtOut, overwrite = true)
      uris.add(fileUri(context, txtOut))
    }
    if (entry.metaFile.isFile) {
      val jsonOut = File(cacheDir, "${entry.id}.json")
      entry.metaFile.copyTo(jsonOut, overwrite = true)
      uris.add(fileUri(context, jsonOut))
    }
    val intent =
      Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        type = "*/*"
        putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        putExtra(Intent.EXTRA_TEXT, entry.transcript)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(Intent.createChooser(intent, "Partager la note").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }

  private fun fileUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

  private fun saveDownload(
    context: Context,
    baseName: String,
    mimeType: String,
    bytes: ByteArray,
  ): String {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      saveViaMediaStore(context.contentResolver, baseName, mimeType, bytes)
    } else {
      saveLegacy(baseName, bytes)
    }
  }

  private fun saveViaMediaStore(
    resolver: ContentResolver,
    baseName: String,
    mimeType: String,
    bytes: ByteArray,
  ): String {
    val displayName = chooseName(resolver, baseName)
    val values = ContentValues()
    values.put(MediaStore.Downloads.DISPLAY_NAME, displayName)
    values.put(MediaStore.Downloads.MIME_TYPE, mimeType)
    values.put(MediaStore.Downloads.IS_PENDING, 1)
    values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER)
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
      ?: throw IOException("Impossible de créer $displayName")
    resolver.openOutputStream(uri)?.use { it.write(bytes) }
      ?: throw IOException("Flux indisponible pour $displayName")
    val published = ContentValues()
    published.put(MediaStore.Downloads.IS_PENDING, 0)
    resolver.update(uri, published, null, null)
    return displayName
  }

  private fun saveLegacy(baseName: String, bytes: ByteArray): String {
    val dir =
      File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        FOLDER.replace("/", File.separator),
      )
    if (!dir.exists() && !dir.mkdirs()) throw IOException("Dossier inaccessible")
    val out = File(dir, baseName)
    FileOutputStream(out).use { it.write(bytes) }
    return out.name
  }

  private fun chooseName(resolver: ContentResolver, baseName: String): String {
    if (!exists(resolver, baseName)) return baseName
    val dot = baseName.lastIndexOf('.')
    val stem = if (dot > 0) baseName.substring(0, dot) else baseName
    val ext = if (dot > 0) baseName.substring(dot) else ""
    for (i in 1 until 999) {
      val candidate = String.format(Locale.US, "%s (%d)%s", stem, i, ext)
      if (!exists(resolver, candidate)) return candidate
    }
    return "$stem-${System.currentTimeMillis()}$ext"
  }

  private fun exists(resolver: ContentResolver, displayName: String): Boolean {
    val selection = MediaStore.Downloads.DISPLAY_NAME + "=?"
    resolver.query(
      MediaStore.Downloads.EXTERNAL_CONTENT_URI,
      arrayOf(MediaStore.Downloads._ID),
      selection,
      arrayOf(displayName),
      null,
    ).use { c -> return c != null && c.moveToFirst() }
  }
}