import { CONFIG, LOOP_STATES } from "./config.js";
import { storage } from "./storage.js";
import { tts } from "./tts.js";
import { stt } from "./stt.js";
import { queue } from "./queue.js";
import { loop } from "./loop.js";
import { audioCues } from "./audio-cues.js";
import { wakeLock } from "./wake-lock.js";
import { CORRECTION_COMMAND_LABELS, LISTENING_COMMAND_LABELS } from "./commands.js";
import { initMediaSession } from "./media-session.js";
import { initNativeCarMedia, holdNativeCarMedia, isNativeAndroid } from "./car-media.js";
import { exportProgress as saveProgressExport, DEFAULT_PROGRESS_FILENAME } from "./progress-export.js";
import {
  formatCorpusMeta,
  loadActiveCorpus,
  scheduleBackgroundCorpusSync,
  syncCorpusFromRemote,
} from "./corpus-sync.js";

const $ = (id) => document.getElementById(id);
let homeNavigation = null;
const STATES = [
  LOOP_STATES.SPEAKING_FR,
  LOOP_STATES.LISTENING,
  LOOP_STATES.EVALUATING,
  LOOP_STATES.FEEDBACK,
  LOOP_STATES.CORRECTION,
  LOOP_STATES.NEXT_PHRASE,
];

let starting = false;

function log(message) {
  const el = $("log");
  const line = `[${new Date().toLocaleTimeString()}] ${message}`;
  el.textContent = `${line}\n${el.textContent}`.slice(0, 1200);
}

const MASTERED_SCORE = CONFIG.FORGETTING.masteredScore;

export function isLearningRunning() {
  return loop.running;
}

export async function stopLearningSession() {
  if (loop.running) await loop.trigger("STOP");
}

export async function reloadLearningCorpus(phrases) {
  if (!Array.isArray(phrases) || !phrases.length) return;
  queue.load(phrases);
  renderPhrase(queue.current());
  renderStats();
  renderCorpusSyncUi();
}

function applyView(mode) {
  const legacy = mode === "legacy";
  const progress = mode === "progress";
  document.body.classList.toggle("view-legacy", legacy);
  document.body.classList.toggle("view-minimal", !legacy && !progress);
  document.body.classList.toggle("view-progress", progress);
  $("legacy-view").hidden = !legacy;
  $("minimal-view").hidden = legacy || progress;
  $("progress-view").hidden = !progress;
  if (!progress) storage.setSettings({ uiMode: legacy ? "legacy" : "minimal" });
  if (progress) renderProgress();
}

/** 0 is red, the step just below mastered is green. */
function scoreColor(score) {
  const t = MASTERED_SCORE <= 0 ? 1 : Math.max(0, Math.min(1, score / MASTERED_SCORE));
  return `hsl(${Math.round(t * 120)} 70% 42%)`;
}

function renderScoreBadge(phrase) {
  const badge = $("ui-score-badge");
  if (!phrase) {
    badge.hidden = true;
    return;
  }
  const score = Math.max(0, Number(storage.getPhraseState(phrase.id).score) || 0);
  if (score >= MASTERED_SCORE) {
    badge.hidden = true;
    return;
  }
  badge.hidden = false;
  badge.textContent = `${score}/${MASTERED_SCORE}`;
  badge.style.background = scoreColor(score);
  badge.setAttribute("aria-label", `Avancement ${score} sur ${MASTERED_SCORE}`);
}

let progressFilter = MASTERED_SCORE;

function escapeHtml(value) {
  return String(value).replace(/[&<>"']/g, (ch) => ({
    "&": "&amp;",
    "<": "&lt;",
    ">": "&gt;",
    '"': "&quot;",
    "'": "&#39;",
  }[ch]));
}

function formatWhen(iso) {
  if (!iso) return "";
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return "";
  return date.toLocaleString("fr-FR", {
    day: "2-digit",
    month: "short",
    hour: "2-digit",
    minute: "2-digit",
  });
}

function phraseBuckets() {
  const buckets = Array.from({ length: MASTERED_SCORE + 1 }, () => []);
  for (const phrase of queue.phrases) {
    const state = storage.getPhraseState(phrase.id);
    const score = Math.max(0, Math.min(MASTERED_SCORE, Number(state.score) || 0));
    buckets[score].push({ phrase, state, score });
  }
  for (const list of buckets) {
    list.sort((a, b) => {
      const left = a.state.lastReviewedAt ? Date.parse(a.state.lastReviewedAt) : 0;
      const right = b.state.lastReviewedAt ? Date.parse(b.state.lastReviewedAt) : 0;
      return right - left;
    });
  }
  return buckets;
}

function renderProgress() {
  const buckets = phraseBuckets();
  const filters = $("progress-filters");
  filters.replaceChildren();
  for (let score = MASTERED_SCORE; score >= 0; score -= 1) {
    const button = document.createElement("button");
    button.type = "button";
    button.className = `progress-filter${score === progressFilter ? " is-active" : ""}`;
    button.style.setProperty("--chip", scoreColor(score));
    button.innerHTML = `<b>${score}</b><span>${buckets[score].length}</span>`;
    button.setAttribute("aria-label", `Palier ${score}, ${buckets[score].length} phrases`);
    button.addEventListener("click", () => {
      progressFilter = score;
      renderProgress();
    });
    filters.appendChild(button);
  }

  const items = buckets[progressFilter] || [];
  const label = progressFilter >= MASTERED_SCORE ? "maîtrisé, plus de rappel" : `sur ${MASTERED_SCORE}`;
  $("progress-summary").textContent = `Palier maximum ${MASTERED_SCORE}. Filtre : ${progressFilter} ${label}.`;
  $("progress-count").textContent = `${items.length} phrase${items.length > 1 ? "s" : ""}`;
  const list = $("progress-list");
  if (!items.length) {
    list.innerHTML = `<li class="progress-empty">Aucune phrase au palier ${progressFilter}.</li>`;
    return;
  }
  list.innerHTML = items
    .map(({ phrase, state, score }) => {
      const due = score >= MASTERED_SCORE
        ? "Plus de rappel"
        : state.nextDueAt
          ? `Échéance ${formatWhen(state.nextDueAt)}`
          : "Jamais vue";
      const seen = state.lastReviewedAt ? ` · vue ${formatWhen(state.lastReviewedAt)}` : "";
      return `<li>
        <p class="progress-fr">${escapeHtml(phrase.fr)}</p>
        <p class="progress-en">${escapeHtml(phrase.en)}</p>
        <p class="progress-meta">${escapeHtml(due + seen)}</p>
      </li>`;
    })
    .join("");
  list.scrollTop = 0;
}

function renderMachine(state) {
  $("machine").innerHTML = STATES.map((s) => {
    const active = s === state ? " active" : "";
    return `<span class="step${active}">${s.replaceAll("_", " ")}</span>`;
  }).join("");
}

function renderCommandList(state) {
  const labels = state === LOOP_STATES.CORRECTION ? CORRECTION_COMMAND_LABELS : LISTENING_COMMAND_LABELS;
  const title =
    state === LOOP_STATES.CORRECTION
      ? "Après correction — commande vocale + Previous volant (suivant) ou Next (remind)"
      : "Pendant la saisie — Next / Previous volant uniquement";
  $("commands-title").textContent = title;
  $("commands").innerHTML = labels
    .map(
      (item) => `
    <div class="cmd"><span>${item.label}</span><code>${item.code}</code></div>`,
    )
    .join("");
}

function renderPhrase(phrase, state = LOOP_STATES.IDLE) {
  if (!phrase) return;
  const showEn = state === LOOP_STATES.FEEDBACK || state === LOOP_STATES.CORRECTION;
  $("phrase-kicker").textContent = showEn ? "Phrase anglaise" : "Phrase française";
  $("phrase-fr").textContent = showEn ? phrase.en : phrase.fr;
  $("phrase-index").textContent = queue.isInterlude()
    ? `rappel · ${queue.indexOfCurrent() + 1} / ${queue.ids.length}`
    : `${queue.indexOfCurrent() + 1} / ${queue.ids.length}`;
  const blocked = storage.isDontRemind(phrase.id);
  const status = storage.getPhraseState(phrase.id).lastAttemptStatus;
  const onRemind = !blocked && (queue.isInterlude() || status === "correct" || status === "incorrect");
  $("phrase-tag").textContent = blocked
    ? "don't remind"
    : onRemind
      ? "remind"
      : (phrase.tags && phrase.tags[0]) || "phrase";
  $("reveal").hidden = true;
  $("reveal").textContent = phrase.en;

  $("ui-phrase-fr").textContent = phrase.fr;
  $("ui-phrase-en").textContent = phrase.en;
  renderScoreBadge(phrase);
  const correction = state === LOOP_STATES.CORRECTION;
  $("ui-phrase-en-wrap").hidden = !correction;
  $("minimal-view").classList.toggle("is-correction", correction);
}

function renderStats() {
  const s = queue.stats();
  $("stat-seen").textContent = s.seen;
  $("stat-ok").textContent = s.correct;
  $("stat-bad").textContent = s.incorrect;
  $("stat-remind").textContent = s.dontRemind;

  $("ui-seen").textContent = s.seen;
  $("ui-total-seen").textContent = s.total;
  $("ui-validated").textContent = s.dontRemind;
  $("ui-total-validated").textContent = s.total;

  const list = storage.getDontRemindList();
  const byId = new Map(queue.phrases.map((p) => [p.id, p]));
  $("remind-list").innerHTML = list.length
    ? list
        .map((item) => {
          const p = byId.get(item.phraseId);
          return `<li>${p ? p.fr : item.phraseId}</li>`;
        })
        .join("")
    : "<li>Aucune phrase en don't remind.</li>";
}

function setBadge(kind, label) {
  const badge = $("engine-badge");
  badge.className = `badge ${kind}`;
  $("engine-label").textContent = label;
}

function renderFeedback({ ok, score, spoken, phrase, phase }) {
  const el = $("feedback");
  if (phase !== "validated") {
    el.className = "feedback";
    el.innerHTML = "";
    return;
  }
  el.className = `feedback show ${ok ? "ok" : "bad"}`;
  const pct = Math.round((score || 0) * 100);
  el.innerHTML = `
    <strong>Validé</strong>
    · similarité ${pct}%
    <div>Vous : ${spoken || "—"}</div>
    <div>Attendu : ${phrase.en}</div>
    <div class="meter"><span style="width:${pct}%;background:${ok ? "var(--ok)" : "var(--bad)"}"></span></div>
    <div class="hint">${ok ? "Perfect — puis commande vocale, Previous volant pour continuer, ou Next pour remind." : "Correction lue — puis commande vocale, Previous volant pour continuer, ou Next pour remind."}</div>
  `;
}

function clearFeedback() {
  const el = $("feedback");
  el.className = "feedback";
  el.innerHTML = "";
}

function renderSettings() {
  const settings = storage.getSettings();
  $("setting-mic-cues").checked = settings.micCues;
  const note = $("wake-lock-note");
  note.textContent = wakeLock.supported
    ? "Écran actif automatiquement pendant une session (Wake Lock)."
    : "Wake Lock non supporté sur ce navigateur — la veille peut interrompre la session.";
}

function syncSessionUi(state = loop.state) {
  const running = loop.running;
  $("minimal-view").classList.toggle("is-running", running);
  $("btn-start").disabled = running;
  $("btn-stop").disabled = !running;
  $("ui-start").disabled = running;
  $("ui-stop").disabled = !running;
  const dontRemindOk = !running || state === LOOP_STATES.CORRECTION;
  $("ui-dont-remind").disabled = !dontRemindOk;
  $("ui-idle-meta").hidden = running;
  $("ui-export").disabled = running;
  $("ui-import").disabled = running;
  const homeBtn = $("ui-home");
  if (homeBtn) {
    homeBtn.disabled = running;
    homeBtn.setAttribute("aria-disabled", running ? "true" : "false");
  }
}

function renderCorpusSyncUi(extra = "") {
  const el = $("learning-sync-status");
  if (!el) return;
  el.textContent = [formatCorpusMeta(storage.getCorpusMeta("phrases")), extra]
    .filter(Boolean)
    .join(" · ");
}

async function learningManualCorpusSync() {
  const btn = $("learning-sync-btn");
  if (btn) btn.disabled = true;
  renderCorpusSyncUi("Synchronisation…");
  const result = await syncCorpusFromRemote("phrases");
  if (result.ok) {
    await reloadLearningCorpus(result.data);
    renderCorpusSyncUi("Mis à jour");
  } else {
    renderCorpusSyncUi(result.message || "Échec");
  }
  if (btn) btn.disabled = false;
}

function resetProgress() {
  if (!confirm("Effacer la progression locale ?")) return;
  storage.resetProgress();
  queue.rebuild();
  renderPhrase(queue.current());
  renderStats();
}

const PROGRESS_FILENAME = DEFAULT_PROGRESS_FILENAME;

async function exportProgress() {
  if (loop.running) return;
  const doc = storage.exportProgressDocument();
  try {
    const { method, displayName } = await saveProgressExport({ doc, filename: PROGRESS_FILENAME });
    if (method === "native") {
      log(`Progression exportée vers Téléchargements (${displayName})`);
    } else {
      log("Progression exportée");
    }
  } catch (err) {
    log(`Export échoué : ${err?.message || err}`);
  }
}

async function importProgressFromFile(file) {
  if (!file || loop.running) return;
  let snapshot;
  try {
    const text = await file.text();
    snapshot = storage.parseProgressFile(text);
  } catch (err) {
    alert(err.message || "Import impossible");
    return;
  }
  if (!confirm("Remplacer toute la progression locale par ce fichier ?")) return;
  storage.applySnapshot(snapshot);
  queue.rebuild();
  renderPhrase(queue.current());
  renderStats();
  log("Progression importée");
}

async function startSession() {
  if (loop.running || starting) return;
  starting = true;
  $("btn-start").disabled = true;
  $("ui-start").disabled = true;
  $("btn-stop").disabled = false;
  $("ui-stop").disabled = false;
  try {
    const nativeOk = await initNativeCarMedia(loop, { onLog: log });
    const mediaOk = nativeOk ? false : initMediaSession(loop);
    if (nativeOk) log("Commodos volant reliés à la session");
    else if (mediaOk) log("Touches média volant actives (Next / Previous)");
    await stt.init();
    await loop.start();
    syncSessionUi(loop.state);
  } catch (err) {
    log(err.message || String(err));
    setBadge("error", "Micro refusé");
    $("btn-start").disabled = false;
    $("btn-stop").disabled = true;
    $("ui-start").disabled = false;
    $("ui-stop").disabled = true;
    syncSessionUi(LOOP_STATES.IDLE);
  } finally {
    starting = false;
  }
}

function onDontRemind() {
  if (!loop.running) {
    const phrase = queue.current();
    if (!phrase) return;
    storage.addDontRemind(phrase.id);
    queue.goTo(queue.indexOfCurrent() + 1);
    renderPhrase(queue.current());
    renderStats();
    log("Don't remind (+1 au score SRS)");
    return;
  }
  loop.trigger("DONT_REMIND");
}

async function loadPhrases() {
  const { data, source, meta } = await loadActiveCorpus("phrases");
  return { data, url: source, meta };
}

export async function bootLearning({ onRequestHome } = {}) {
  homeNavigation = onRequestHome;
  renderMachine(LOOP_STATES.IDLE);
  renderCommandList(LOOP_STATES.IDLE);
  await storage.init();
  applyView(storage.getSettings().uiMode === "legacy" ? "legacy" : "minimal");
  syncSessionUi(LOOP_STATES.IDLE);

  wakeLock.init(() => {
    loop.resumeAfterBackground();
    log("Retour au premier plan — reprise du micro");
  });
  renderSettings();

  try {
    const { data: phrases, url: phrasesSource } = await loadPhrases();
    queue.load(phrases);
    renderPhrase(queue.current());
    renderStats();
    renderCorpusSyncUi();
    scheduleBackgroundCorpusSync("phrases", (result) => {
      void reloadLearningCorpus(result.data);
      renderCorpusSyncUi("Sync auto");
    });
    log(`${phrases.length} phrases chargées (${phrasesSource})`);
  } catch (err) {
    log(err.message || String(err));
    setBadge("error", "Liste de phrases vide");
  }

  try {
    await tts.init();
    if (tts.available) log(tts._native ? "Synthèse vocale Android active" : "Synthèse vocale Web active");
    else log("Synthèse vocale indisponible sur cet appareil");
  } catch (err) {
    log(`TTS: ${err.message || String(err)}`);
  }

  if (isNativeAndroid()) {
    try {
      const held = await holdNativeCarMedia(loop, { onLog: log });
      if (held) log("Session média volant active (AVRCP / commodos)");
    } catch (err) {
      log(`Session média: ${err.message || String(err)}`);
    }
  } else {
    initMediaSession(loop);
  }

  stt.addEventListener("status", (ev) => {
    const { status, engine, message, ratio } = ev.detail;
    const blockingLoad = status === "loading-wasm" && !stt._listening;
    $("overlay").classList.toggle("show", blockingLoad);
    $("overlay").hidden = !blockingLoad;
    $("overlay").setAttribute("aria-hidden", blockingLoad ? "false" : "true");
    const pct = ratio != null ? ` (${Math.round(ratio * 100)}%)` : "";
    $("overlay-msg").textContent = `${message || "Chargement…"}${pct}`;
    if (status === "loading-wasm") setBadge("loading", `${message || "WASM…"}${pct}`);
    else if (status === "ready") setBadge("ready", `${engine} prêt`);
    else if (status === "fallback") setBadge("listen", `${engine} actif`);
    else if (status === "error") setBadge("error", "STT indisponible");
    if (message) log(`${message}${pct}`);
  });

  stt.addEventListener("log", (ev) => log(ev.detail.message));
  stt.addEventListener("listening", (ev) => {
    if (ev.detail.listening) setBadge("listen", `${stt.engine} · écoute`);
  });

  loop.addEventListener("log", (ev) => log(ev.detail.message));
  loop.addEventListener("state", (ev) => {
    renderMachine(ev.detail.state);
    renderPhrase(ev.detail.phrase, ev.detail.state);
    renderCommandList(ev.detail.state);
    syncSessionUi(ev.detail.state);
    if (ev.detail.state === LOOP_STATES.LISTENING) {
      setBadge("listen", `${stt.engine} · micro ouvert`);
      clearFeedback();
    }
    if (ev.detail.state === LOOP_STATES.CORRECTION) {
      setBadge("listen", `${stt.engine} · correction`);
    }
    if (ev.detail.state === LOOP_STATES.SPEAKING_FR || ev.detail.state === LOOP_STATES.NEXT_PHRASE) {
      $("ui-transcript").innerHTML = "";
    }
    renderStats();
  });

  loop.addEventListener("transcript", (ev) => {
    const partial = ev.detail.partial ? ` <em>${ev.detail.partial}</em>` : "";
    const html = `<strong>${ev.detail.buffer || "…"}</strong>${partial}`;
    $("transcript").innerHTML = html;
    $("ui-transcript").innerHTML = html;
  });

  loop.addEventListener("feedback", (ev) => {
    renderFeedback(ev.detail);
    renderStats();
  });

  loop.addEventListener("correction", () => {
    renderCommandList(LOOP_STATES.CORRECTION);
  });

  loop.addEventListener("remind", () => {
    renderStats();
    log("Phrase en Remind (retirée de Don't Remind si besoin)");
  });

  loop.addEventListener("dont-remind", () => {
    renderStats();
    log("Don't remind (+1 au score SRS)");
  });

  loop.addEventListener("session-stop", () => {
    $("btn-start").disabled = false;
    $("btn-stop").disabled = true;
    $("ui-start").disabled = false;
    $("ui-stop").disabled = true;
    $("ui-transcript").innerHTML = "";
    syncSessionUi(LOOP_STATES.IDLE);
    renderPhrase(queue.current(), LOOP_STATES.IDLE);
    setBadge("ready", `${stt.engine} en pause`);
  });

  loop.addEventListener("idle-start", () => {
    startSession();
  });

  $("btn-start").addEventListener("click", () => startSession());
  $("ui-start").addEventListener("click", () => startSession());

  $("btn-stop").addEventListener("click", async () => {
    await loop.trigger("STOP");
  });
  $("ui-stop").addEventListener("click", async () => {
    await loop.trigger("STOP");
  });

  $("btn-repeat-fr").addEventListener("click", () => loop.trigger("REPEAT_FRENCH"));
  $("btn-repeat-en").addEventListener("click", () => loop.trigger("REPEAT_ENGLISH"));
  $("ui-phrase-fr-wrap").addEventListener("click", () => loop.trigger("REPEAT_FRENCH"));
  $("ui-phrase-en-wrap").addEventListener("click", () => loop.trigger("REPEAT_ENGLISH"));

  $("btn-prev").addEventListener("click", () => loop.onPhysicalPrevious());
  $("btn-next").addEventListener("click", () => loop.onPhysicalNext());
  $("ui-prev").addEventListener("click", () => loop.onPhysicalPrevious());
  $("ui-next").addEventListener("click", () => loop.onPhysicalNext());

  $("btn-remind").addEventListener("click", () => loop.trigger("REMIND"));
  $("btn-dont-remind").addEventListener("click", () => loop.trigger("DONT_REMIND"));
  $("ui-dont-remind").addEventListener("click", () => onDontRemind());
  $("btn-reveal").addEventListener("click", () => {
    $("reveal").hidden = false;
  });
  $("btn-reset").addEventListener("click", () => resetProgress());
  $("ui-reset").addEventListener("click", () => resetProgress());

  $("ui-export").addEventListener("click", () => exportProgress());
  $("ui-import").addEventListener("click", () => $("ui-import-file").click());
  $("ui-import-file").addEventListener("change", async (ev) => {
    const input = ev.target;
    const file = input.files?.[0];
    input.value = "";
    await importProgressFromFile(file);
  });

  $("ui-progress").addEventListener("click", () => applyView("progress"));
  $("ui-progress-back").addEventListener("click", () => applyView("minimal"));
  $("ui-legacy").addEventListener("click", () => applyView("legacy"));
  $("ui-modern").addEventListener("click", () => applyView("minimal"));
  $("ui-home")?.addEventListener("click", async () => {
    if (loop.running) return;
    if (typeof homeNavigation === "function") await homeNavigation();
  });
  $("learning-sync-btn")?.addEventListener("click", () => void learningManualCorpusSync());

  $("setting-mic-cues").addEventListener("change", (ev) => {
    storage.setSettings({ micCues: ev.target.checked });
    if (ev.target.checked) audioCues.micOn();
  });

  if ("serviceWorker" in navigator && !isNativeAndroid()) {
    try {
      await navigator.serviceWorker.register("./sw.js");
      log("Service worker enregistré");
    } catch (err) {
      log(`SW: ${err.message}`);
    }
  }
}
