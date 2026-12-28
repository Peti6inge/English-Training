/** Application-wide constants. Tune matching, engines, and storage here. */

/** "Repeat" and common STT transcriptions for the replay command. */
const VOICE_REPEAT_TOKEN =
  "(?:repeats?|rebates?|with\\s+it|repit|rippit|ribbit|rip\\s+it|rib\\s+it)";
const VOICE_REPEAT_BARE = new RegExp(`\\b${VOICE_REPEAT_TOKEN}\\b`, "i");
const VOICE_REPEAT_FRENCH = new RegExp(`\\b${VOICE_REPEAT_TOKEN}(?:\\s+the)?\\s+french\\b`, "i");
const VOICE_REPEAT_ENGLISH = new RegExp(`\\b${VOICE_REPEAT_TOKEN}(?:\\s+the)?\\s+english\\b`, "i");

export const CONFIG = {
  APP_NAME: "English Training",
  HUB_NAME: "English Training",
  STORAGE_PREFIX: "english-training",
  IDB_NAME: "english-training",
  IDB_VERSION: 2,

  /** Raw GitHub corpus URLs (main branch). */
  REMOTE: {
    base:
      "https://raw.githubusercontent.com/Peti6inge/English-Training/main",
    phrasesPath: "phrases.json",
    lexisWordsPath: "data/lexis-words.json",
  },

  CORPUS: {
    phrases: {
      id: "phrases",
      bundledJson: "./phrases.json",
      bundledModule: "./phrases-data.js",
      exportKey: "PHRASES",
    },
    lexis: {
      id: "lexis-words",
      bundledJson: "./data/lexis-words.json",
      bundledModule: "./lexis-words-data.js",
      exportKey: "LEXIS_WORDS",
    },
  },

  /** Fallback fuzzy matcher when keyword-in-order matching does not pass. */
  SIMILARITY_THRESHOLD: 0.85,
  /** Per-token similarity used when scanning expected keywords in order. */
  KEYWORD_WORD_THRESHOLD: 0.72,
  /**
   * Forgetting-curve ladder. Index is the score before a successful step:
   * score 0 is due again in 8h, score 5 in 840h, score 6 is mastered.
   * P(recall) = due / (due + balance).
   */
  FORGETTING: {
    intervalsHours: [8, 24, 72, 168, 384, 840],
    masteredScore: 6,
    balance: 7,
  },
  /** Pause (ms) before the post-validation audio sequence. */
  POST_VALIDATION_PAUSE_MS: 600,

  AUDIO_CUES: {
    micOn: { startHz: 880, endHz: 1175, durationMs: 120, volume: 0.18 },
    micOff: { startHz: 1175, endHz: 740, durationMs: 100, volume: 0.14 },
  },

  TTS: {
    fr: "fr-FR",
    en: "en-US",
    rate: 0.95,
    pitch: 1,
  },

  STT: {
    lang: "en-US",
    sampleRate: 16000,
    chunkMs: 2500,
    overlapMs: 400,
    /** Delay before restarting Android Web Speech after it auto-closes. Too low = overlapping sessions. */
    nativeRestartMs: 200,
    utteranceSilenceMs: 1400,
    /** Window in which an identical final result is treated as an Android echo. */
    finalEchoWindowMs: 1200,
    wasmTimeoutMs: 90_000,
    whisperModel: "Xenova/whisper-tiny.en",
    transformersCdn: "https://cdn.jsdelivr.net/npm/@xenova/transformers@2.17.2",
    voskCdn: "https://cdn.jsdelivr.net/npm/vosk-browser@0.0.8/+esm",
    voskModelUrls: [
      "https://ccoreilly.github.io/vosk-browser/models/vosk-model-small-en-us-0.15.tar.gz",
      "https://huggingface.co/ccoreilly/vosk-model-small-en-us-0.15/resolve/main/model.tar.gz",
    ],
  },

  COMMANDS: {
    /** During answer capture: navigation / replay by voice or volant. */
    listening: ["PREVIOUS", "REPEAT_FRENCH", "NEXT", "TAKE_NOTE"],
    /** Available after validation — correction / navigation phase. */
    correction: [
      "REPEAT_FRENCH",
      "REPEAT_ENGLISH",
      "NEXT",
      "PREVIOUS",
      "REMIND",
      "DONT_REMIND",
      "STOP",
      "TAKE_NOTE",
    ],
    aliases: {
      /** English Learning session: record a voice note via the Notes vocales pipeline. */
      take_note: [
        /\btake\s+a\s+note\b/i,
        /\btake\s+notes?\b/i,
        /\btaking\s+(?:a\s+)?notes?\b/i,
        /\bmake\s+a\s+note\b/i,
      ],
      stop: [/\bstop\b/i],
      dont_remind: [/\b(?:enough|he\s+knows?|you\s+know)\b/i],
      repeat_english: [VOICE_REPEAT_ENGLISH, VOICE_REPEAT_BARE],
      repeat_french: [VOICE_REPEAT_FRENCH, VOICE_REPEAT_BARE],
      previous: [/\bprevious\b/i],
      next: [/\bnext\b/i],
      remind: [/\bremind\b/i],
    },
  },
};

export const LOOP_STATES = Object.freeze({
  IDLE: "IDLE",
  SPEAKING_FR: "SPEAKING_FR",
  LISTENING: "LISTENING",
  EVALUATING: "EVALUATING",
  FEEDBACK: "FEEDBACK",
  CORRECTION: "CORRECTION",
  NEXT_PHRASE: "NEXT_PHRASE",
});
