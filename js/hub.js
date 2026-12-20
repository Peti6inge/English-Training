import { CONFIG } from "./config.js";
import { bootLearning, isLearningRunning, stopLearningSession } from "./app.js";
import { bootLexis } from "./lexis-app.js";
import { storage } from "./storage.js";
import {
  formatCorpusMeta,
  loadActiveCorpus,
  scheduleBackgroundCorpusSync,
  syncCorpusFromRemote,
} from "./corpus-sync.js";
import { bootVoiceNotes } from "./voicenotes-app.js";

const $ = (id) => document.getElementById(id);

let learningBooted = false;
let lexisBooted = false;
let voiceNotesBooted = false;
let currentModule = "hub";

function setBodyView(module) {
  currentModule = module;
  document.body.classList.remove(
    "view-hub",
    "view-learning",
    "view-lexis",
    "view-voice-notes",
    "view-minimal",
    "view-legacy",
    "view-progress",
  );
  document.body.classList.add(`view-${module === "learning" ? "learning" : module}`);
}

function showPanels(module) {
  $("hub-view").hidden = module !== "hub";
  $("learning-shell").hidden = module !== "learning";
  $("lexis-view").hidden = module !== "lexis";
  $("voice-notes-view").hidden = module !== "voice-notes";
}

function updateHubCorpusStatus(meta, extra = "") {
  const el = $("hub-phrases-meta");
  if (el) el.textContent = [formatCorpusMeta(meta), extra].filter(Boolean).join(" · ");
}

async function tryGoHub() {
  if (isLearningRunning()) {
    const ok = confirm("Une session vocale est en cours. L'arrêter et revenir à l'accueil ?");
    if (!ok) return;
    await stopLearningSession();
  }
  setBodyView("hub");
  showPanels("hub");
}

async function enterLearning() {
  setBodyView("learning");
  showPanels("learning");
  if (!learningBooted) {
    await bootLearning({ onRequestHome: tryGoHub });
    learningBooted = true;
  }
}

async function enterLexis() {
  setBodyView("lexis");
  showPanels("lexis");
  if (!lexisBooted) {
    await bootLexis({ onRequestHome: tryGoHub });
    lexisBooted = true;
  }
}

async function enterVoiceNotes() {
  if (isLearningRunning()) {
    const ok = confirm("Une session English Learning est active. L'arrêter et ouvrir Notes vocales ?");
    if (!ok) return;
    await stopLearningSession();
  }
  setBodyView("voice-notes");
  showPanels("voice-notes");
  if (!voiceNotesBooted) {
    await bootVoiceNotes({ onRequestHome: tryGoHub });
    voiceNotesBooted = true;
  }
}

async function hubManualPhrasesSync() {
  const btn = $("hub-sync-phrases");
  if (btn) btn.disabled = true;
  updateHubCorpusStatus(storage.getCorpusMeta("phrases"), "Sync…");
  const result = await syncCorpusFromRemote("phrases");
  if (result.ok) {
    updateHubCorpusStatus(result.meta, "OK");
    if (learningBooted) {
      const { reloadLearningCorpus } = await import("./app.js");
      await reloadLearningCorpus(result.data);
    }
  } else {
    updateHubCorpusStatus(result.meta, result.message || "Échec");
  }
  if (btn) btn.disabled = false;
}

async function bootHub() {
  await storage.init();
  setBodyView("hub");
  showPanels("hub");

  try {
    const { meta } = await loadActiveCorpus("phrases");
    updateHubCorpusStatus(meta);
    scheduleBackgroundCorpusSync("phrases", (result) => {
      updateHubCorpusStatus(result.meta, "Sync auto");
      if (learningBooted) {
        import("./app.js").then((m) => m.reloadLearningCorpus(result.data));
      }
    });
  } catch (err) {
    updateHubCorpusStatus({ count: 0 }, err?.message || "Corpus indisponible");
  }

  $("hub-learning")?.addEventListener("click", () => void enterLearning());
  $("hub-lexis")?.addEventListener("click", () => void enterLexis());
  $("hub-voice-notes")?.addEventListener("click", () => enterVoiceNotes());
  $("voice-notes-home")?.addEventListener("click", () => void tryGoHub());
  $("hub-sync-phrases")?.addEventListener("click", () => void hubManualPhrasesSync());

  document.title = CONFIG.HUB_NAME;
}

bootHub().catch((err) => {
  console.error(err);
  const el = $("hub-phrases-meta");
  if (el) el.textContent = err?.message || String(err);
});