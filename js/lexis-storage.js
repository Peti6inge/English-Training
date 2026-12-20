import { CONFIG } from "./config.js";
import { LEXIS_STORAGE_KEY } from "./lexis-constants.js";

function readJson(key, fallback) {
  try {
    const raw = localStorage.getItem(key);
    return raw == null ? fallback : JSON.parse(raw);
  } catch {
    return fallback;
  }
}

function writeJson(key, value) {
  localStorage.setItem(key, JSON.stringify(value));
}

async function mirrorLexisProgress(progress) {
  try {
    const { storage } = await import("./storage.js");
    await storage.setCorpusCache("lexis-progress", { progress, savedAt: new Date().toISOString() });
  } catch {
    /* optional mirror */
  }
}

export const lexisStorage = {
  loadProgress() {
    const map = readJson(LEXIS_STORAGE_KEY, {});
    return map && typeof map === "object" ? map : {};
  },

  saveProgress(progress) {
    writeJson(LEXIS_STORAGE_KEY, progress);
    void mirrorLexisProgress(progress);
  },

  upsertProgress(progress, wordId, next) {
    const updated = { ...progress, [wordId]: next };
    this.saveProgress(updated);
    return updated;
  },

  replaceProgress(progress) {
    this.saveProgress(progress);
  },

  restoreWordProgress(progress, wordId, before, hadStoredEntry) {
    const updated = { ...progress };
    if (hadStoredEntry) {
      updated[wordId] = before;
    } else {
      delete updated[wordId];
    }
    this.saveProgress(updated);
    return updated;
  },

  async restoreFromIdbMirror() {
    if (localStorage.getItem(LEXIS_STORAGE_KEY) != null) return this.loadProgress();
    try {
      const { storage } = await import("./storage.js");
      const cached = await storage.getCorpusCache("lexis-progress");
      if (cached?.progress) {
        writeJson(LEXIS_STORAGE_KEY, cached.progress);
        return cached.progress;
      }
    } catch {
      /* ignore */
    }
    return {};
  },
};