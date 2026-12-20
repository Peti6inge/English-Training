package com.peti6inge.englishtraining.voicenotes

import java.io.File

/** Runtime ASR assets (downloaded on device, never bundled in the APK). */
object VoiceNotesModels {
  const val STORAGE_DIR = "voice-notes-models"

  const val EN_TRIGGER_ARCHIVE_URL =
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-en-2023-06-26.tar.bz2"

  const val EN_TRIGGER_DIR_NAME = "sherpa-onnx-streaming-zipformer-en-2023-06-26"

  val EN_TRIGGER_REQUIRED_FILES: List<String> =
    listOf(
      "encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
      "decoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
      "joiner-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
      "tokens.txt",
      "bpe.model",
    )

  const val FR_OFFLINE_ARCHIVE_URL =
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/vosk-model-small-fr-0.22-onnx-int8.zip"

  const val FR_OFFLINE_DIR_NAME = "vosk-model-small-fr-0.22-onnx-int8"

  /** Kaldi layout markers inside the Vosk FR pack. */
  val FR_OFFLINE_REQUIRED_PATHS: List<String> =
    listOf(
      "am/final.mdl",
      "conf/model.conf",
      "graph/Gr.fst",
      "graph/phones/word_boundary.int",
      "ivector/final.ie",
      "ivector/global_cmvn.stats",
    )

  fun modelsRoot(filesDir: File): File = File(filesDir, STORAGE_DIR)

  fun enTriggerDir(filesDir: File): File = File(modelsRoot(filesDir), EN_TRIGGER_DIR_NAME)

  fun frOfflineDir(filesDir: File): File = File(modelsRoot(filesDir), FR_OFFLINE_DIR_NAME)
}