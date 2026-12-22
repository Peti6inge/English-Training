import { buildLexisCsv, parseLexisProgressCsv } from "./lexis-csv.js";
import { lexisAtmosphereGradient, lexisStatusStyle } from "./lexis-atmosphere.js";
import { applyLexisSwipe, buildLexisQueue } from "./lexis-queue.js";
import { lexisStorage } from "./lexis-storage.js";
import {
  formatCorpusMeta,
  loadActiveCorpus,
  scheduleBackgroundCorpusSync,
  syncCorpusFromRemote,
} from "./corpus-sync.js";
import { exportTextContent } from "./progress-export.js";
import { storage } from "./storage.js";

const $ = (id) => document.getElementById(id);
const SWIPE_THRESHOLD = 100;

let words = [];
let progress = {};
let cardQueue = [];
let revealed = false;
let undoSnapshot = null;
let homeGuard = null;
let bound = false;

const corpusById = new Map();

function rebuildQueue() {
  cardQueue = buildLexisQueue(words, progress);
  revealed = false;
  undoSnapshot = null;
  renderCard();
}

function current() {
  return cardQueue[0] ?? null;
}

function setAtmosphere() {
  const view = $("lexis-view");
  if (!view) return;
  view.style.background = lexisAtmosphereGradient();
  view.dataset.statusStyle = lexisStatusStyle();
}

function renderCard() {
  const word = current();
  const remaining = $("lexis-remaining");
  const card = $("lexis-card");
  const empty = $("lexis-empty");

  if (remaining) {
    remaining.textContent = word ? `${cardQueue.length} mot${cardQueue.length > 1 ? "s" : ""}` : "Terminé";
  }

  if (!word) {
    if (card) card.hidden = true;
    if (empty) empty.hidden = false;
    $("lexis-reveal")?.setAttribute("disabled", "true");
    $("lexis-swipe-left")?.setAttribute("disabled", "true");
    $("lexis-swipe-right")?.setAttribute("disabled", "true");
    return;
  }

  if (empty) empty.hidden = true;
  if (card) {
    card.hidden = false;
    card.style.transform = "";
    card.dataset.revealed = revealed ? "1" : "0";
    $("lexis-word").textContent = word.word;
    $("lexis-example").textContent = word.example || "";
    const fr = $("lexis-translation");
    if (fr) {
      fr.hidden = !revealed;
      fr.textContent = word.translationFr;
    }
    $("lexis-rank").textContent = `#${word.rank}`;
    $("lexis-level").textContent = `Niveau ${word.knowledgeIndex}/5`;
  }

  $("lexis-reveal")?.toggleAttribute("disabled", revealed);
  $("lexis-swipe-left")?.removeAttribute("disabled");
  const undoBtn = $("lexis-undo");
  if (undoBtn) {
    const canUndo = Boolean(undoSnapshot) && !revealed;
    undoBtn.hidden = !canUndo;
    undoBtn.disabled = !canUndo;
  }
  $("lexis-swipe-right")?.removeAttribute("disabled");
}

async function commitSwipe(direction) {
  const w = current();
  if (!w) return;
  if (!revealed && direction === "right") return;

  undoSnapshot = {
    wordId: w.id,
    progressBefore: { knowledgeIndex: w.knowledgeIndex, lastReviewedAt: w.lastReviewedAt },
    revealedBefore: revealed,
    hadStoredEntry: w.id in progress,
  };

  const next = applyLexisSwipe(w, revealed, direction);
  progress = lexisStorage.upsertProgress(progress, w.id, next);
  rebuildQueue();
}

async function undoLastSwipe() {
  if (!undoSnapshot) return;
  const entry = corpusById.get(undoSnapshot.wordId);
  if (!entry) {
    undoSnapshot = null;
    return;
  }
  progress = lexisStorage.restoreWordProgress(
    progress,
    undoSnapshot.wordId,
    undoSnapshot.progressBefore,
    undoSnapshot.hadStoredEntry,
  );
  const restored = { ...entry, ...undoSnapshot.progressBefore };
  const rest = buildLexisQueue(words, progress).filter((x) => x.id !== restored.id);
  cardQueue = [restored, ...rest];
  revealed = undoSnapshot.revealedBefore;
  undoSnapshot = null;
  renderCard();
}

function bindSwipe(card) {
  if (!card || card.dataset.swipeBound) return;
  card.dataset.swipeBound = "1";
  let startX = 0;
  let dragging = false;

  const onDown = (x) => {
    dragging = true;
    startX = x;
    card.style.transition = "none";
  };

  const onMove = (x) => {
    if (!dragging) return;
    const dx = x - startX;
    const clamped = revealed || undoSnapshot ? dx : Math.min(0, dx);
    const rot = (clamped / window.innerWidth) * 12;
    card.style.transform = `translateX(${clamped}px) rotate(${rot}deg)`;
  };

  const onUp = (x) => {
    if (!dragging) return;
    dragging = false;
    card.style.transition = "transform 220ms ease";
    const dx = x - startX;
  const allowRight = revealed || (undoSnapshot && !revealed);
    if (dx < -SWIPE_THRESHOLD) {
      card.style.transform = `translateX(-120vw) rotate(-12deg)`;
      window.setTimeout(() => void commitSwipe("left"), 200);
      return;
    }
    if (allowRight && dx > SWIPE_THRESHOLD) {
      card.style.transform = `translateX(120vw) rotate(12deg)`;
      window.setTimeout(async () => {
        if (undoSnapshot && !revealed) {
          await undoLastSwipe();
        } else {
          await commitSwipe("right");
        }
      }, 200);
      return;
    }
    card.style.transform = "";
  };

  card.addEventListener("pointerdown", (e) => {
    card.setPointerCapture(e.pointerId);
    onDown(e.clientX);
  });
  card.addEventListener("pointermove", (e) => onMove(e.clientX));
  card.addEventListener("pointerup", (e) => onUp(e.clientX));
  card.addEventListener("pointercancel", () => {
    dragging = false;
    card.style.transform = "";
  });
}

function updateSyncPanel(meta, status = "") {
  const el = $("lexis-sync-status");
  if (!el) return;
  el.textContent = [formatCorpusMeta(meta), status].filter(Boolean).join(" · ");
}

async function reloadCorpusFromCache() {
  const { data, meta } = await loadActiveCorpus("lexis");
  words = data;
  corpusById.clear();
  for (const w of words) corpusById.set(w.id, w);
  updateSyncPanel(meta);
  rebuildQueue();
}

async function manualSync() {
  const btn = $("lexis-sync-btn");
  if (btn) btn.disabled = true;
  updateSyncPanel(storage.getCorpusMeta("lexis-words"), "Synchronisation…");
  const result = await syncCorpusFromRemote("lexis");
  if (result.ok) {
    words = result.data;
    corpusById.clear();
    for (const w of words) corpusById.set(w.id, w);
    updateSyncPanel(result.meta, "Mis à jour");
    rebuildQueue();
  } else {
    updateSyncPanel(result.meta, result.message || "Échec");
  }
  if (btn) btn.disabled = false;
}

function bindUiOnce() {
  if (bound) return;
  bound = true;

  $("lexis-reveal")?.addEventListener("click", () => {
    undoSnapshot = null;
    revealed = true;
    renderCard();
  });
  $("lexis-swipe-left")?.addEventListener("click", () => void commitSwipe("left"));
  $("lexis-swipe-right")?.addEventListener("click", async () => {
    if (undoSnapshot && !revealed) {
      await undoLastSwipe();
      return;
    }
    await commitSwipe("right");
  });
  $("lexis-undo")?.addEventListener("click", () => void undoLastSwipe());
  $("lexis-home")?.addEventListener("click", () => homeGuard?.());

  $("lexis-export")?.addEventListener("click", async () => {
    const stamp = new Date().toISOString().slice(0, 10);
    const csv = buildLexisCsv(words, progress);
    try {
      await exportTextContent({
        content: csv,
        filename: `lexis-progress-${stamp}.csv`,
        mimeType: "text/csv",
      });
    } catch (err) {
      alert(err?.message || "Export impossible");
    }
  });

  $("lexis-import")?.addEventListener("click", () => $("lexis-import-file")?.click());
  $("lexis-import-file")?.addEventListener("change", async (ev) => {
    const file = ev.target.files?.[0];
    ev.target.value = "";
    if (!file) return;
    try {
      const imported = parseLexisProgressCsv(await file.text());
      progress = { ...progress, ...imported };
      lexisStorage.replaceProgress(progress);
      rebuildQueue();
      alert(`${Object.keys(imported).length} entrées importées.`);
    } catch (err) {
      alert(err?.message || "Import impossible");
    }
  });

  $("lexis-sync-btn")?.addEventListener("click", () => void manualSync());
  bindSwipe($("lexis-card"));
}

export async function bootLexis({ onRequestHome } = {}) {
  homeGuard = onRequestHome;
  bindUiOnce();
  setAtmosphere();
  progress = await lexisStorage.restoreFromIdbMirror();
  await reloadCorpusFromCache();
  scheduleBackgroundCorpusSync("lexis", async (result) => {
    words = result.data;
    corpusById.clear();
    for (const w of words) corpusById.set(w.id, w);
    updateSyncPanel(result.meta, "Sync auto");
    rebuildQueue();
  });
}

export function lexisBlocksHome() {
  return false;
}