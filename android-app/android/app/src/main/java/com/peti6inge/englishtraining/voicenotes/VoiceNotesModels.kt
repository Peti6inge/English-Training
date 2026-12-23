package com.peti6inge.englishtraining.voicenotes

import java.io.File

/** Runtime ASR assets (downloaded on device, never bundled in the APK). */
object VoiceNotesModels {
  const val STORAGE_DIR = "voicenotes-models"

  /** Legacy EN streaming pack — removed from downloads; cleaned up on device if present. */
  const val LEGACY_EN_TRIGGER_DIR_NAME = "sherpa-onnx-streaming-zipformer-en-2023-06-26"

  const val FR_OFFLINE_ARCHIVE_URL =
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/vosk-model-small-fr-0.22-onnx-int8.zip"

  const val FR_OFFLINE_DIR_NAME = "vosk-model-small-fr-0.22-onnx-int8"

  /** Kaldi layout markers inside the Vosk FR ONNX int8 pack. */
  val FR_OFFLINE_REQUIRED_PATHS: List<String> =
    listOf(
      "am/final.int8.onnx",
      "am/transition_model.mdl",
      "am/model_meta.json",
      "conf/model.conf",
      "conf/mfcc.conf",
      "graph/Gr.fst",
      "graph/HCLr.fst",
      "graph/phones/word_boundary.int",
      "ivector/final.ie",
      "ivector/global_cmvn.stats",
    )

  fun modelsRoot(filesDir: File): File = File(filesDir, STORAGE_DIR)

  fun frOfflineDir(filesDir: File): File = File(modelsRoot(filesDir), FR_OFFLINE_DIR_NAME)

  fun legacyEnTriggerDir(filesDir: File): File =
    File(modelsRoot(filesDir), LEGACY_EN_TRIGGER_DIR_NAME)
}