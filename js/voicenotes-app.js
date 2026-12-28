import { getVoiceNotes, wavBase64ToBlobUrl } from "./voicenotes-native.js";
import {
  loadDriveSettings,
  postNoteToDriveWebhook,
  saveDriveSettings,
  syncBadgeLabel,
} from "./voicenotes-drive.js";

const $ = (id) => document.getElementById(id);

/** True once the Notes vocales UI listens to note events (it then handles Drive auto-sync itself). */
let noteAutoSyncBound = false;
export function isVoiceNotesAutoSyncBound() {
  return noteAutoSyncBound;
}

function fmtTime(ms) {
  if (!ms) return "";
  try {
    return new Date(ms).toLocaleString("fr-FR", {
      dateStyle: "short",
      timeStyle: "short",
    });
  } catch {
    return String(ms);
  }
}

function fmtDuration(ms) {
  const s = Math.round((ms || 0) / 1000);
  const m = Math.floor(s / 60);
  const r = s % 60;
  return `${m}:${String(r).padStart(2, "0")}`;
}

export async function bootVoiceNotes({ onRequestHome } = {}) {
  const native = getVoiceNotes();
  const listEl = $("vn-list");
  const statusEl = $("vn-status");
  const modelsBanner = $("vn-models-banner");
  const modelsProgress = $("vn-models-progress");
  const modelsLabel = $("vn-models-progress-label");
  const listenBtn = $("vn-listen-toggle");
  const partialEl = $("vn-partial");
  const webhookInput = $("vn-drive-url");
  const autoSyncToggle = $("vn-drive-auto");
  const syncNowBtn = $("vn-drive-sync-now");

  const settings = loadDriveSettings();
  if (webhookInput) webhookInput.value = settings.webhookUrl;
  if (autoSyncToggle) autoSyncToggle.checked = settings.autoSync;

  const unsub = [];

  function setStatus(text) {
    if (statusEl) statusEl.textContent = text || "";
  }

  function modelsReady(state) {
    return Boolean(state?.modelsFrReady);
  }

  function updateModelsUi(state) {
    const ready = modelsReady(state);
    if (modelsBanner) modelsBanner.hidden = ready;
    if (ready && modelsProgress) modelsProgress.hidden = true;
  }

  function updateListenUi(state) {
    const listening = Boolean(state?.listening);
    if (!listenBtn) return;
    listenBtn.textContent = listening
      ? "Arrêter l'écoute"
      : "Écoute « Prends une note »";
    listenBtn.classList.toggle("vn-listen-on", listening);
    listenBtn.disabled =
      !native || !modelsReady(state) || Boolean(state?.modelsDownloading);
  }

  async function refreshState() {
    if (!native) {
      setStatus("Notes vocales natives : installez l'APK Android English Training.");
      if (listenBtn) listenBtn.disabled = true;
      if (modelsBanner) modelsBanner.hidden = false;
      return;
    }
    const state = await native.getStatus();
    updateModelsUi(state);
    updateListenUi(state);
    const phase = state?.phase || "idle";
    setStatus(
      [
        phase !== "idle" ? `État : ${phase}` : null,
        state?.partial ? `…${state.partial}` : null,
        state?.lastError ? state.lastError : null,
      ]
        .filter(Boolean)
        .join(" · "),
    );
    if (partialEl) partialEl.textContent = state?.partial || "";
  }

  async function loadRecordings() {
    if (!listEl) return;
    listEl.innerHTML = "";
    if (!native) {
      listEl.innerHTML =
        "<p class='vn-empty'>Ouvrez ce module dans l'application Android pour enregistrer et synchroniser.</p>";
      return;
    }
    const { recordings = [] } = await native.listRecordings();
    if (!recordings.length) {
      listEl.innerHTML = "<p class='vn-empty'>Aucune note pour l'instant.</p>";
      return;
    }
    for (const rec of recordings) {
      const card = document.createElement("article");
      card.className = "vn-card";
      card.dataset.id = rec.id;

      const head = document.createElement("header");
      head.className = "vn-card-head";
      head.innerHTML = `<time>${fmtTime(rec.createdAtMs)}</time><span class="vn-badge">${syncBadgeLabel(rec.driveSyncStatus)}</span>`;
      card.append(head);

      const audio = document.createElement("audio");
      audio.controls = true;
      audio.preload = "none";
      audio.className = "vn-audio";
      card.append(audio);

      const transcript = document.createElement("p");
      transcript.className = "vn-transcript";
      transcript.textContent = rec.transcript || "(transcription vide)";
      card.append(transcript);

      const meta = document.createElement("p");
      meta.className = "vn-meta";
      meta.textContent = `${fmtDuration(rec.durationMs)} · déclencheur : ${rec.triggerPhrase || "—"}`;
      card.append(meta);

      const actions = document.createElement("div");
      actions.className = "vn-actions";

      const playBtn = document.createElement("button");
      playBtn.type = "button";
      playBtn.textContent = "Charger l'audio";
      playBtn.addEventListener("click", async () => {
        playBtn.disabled = true;
        try {
          const { base64, url } = await native.getRecordingAudio(rec.id);
          audio.src = url || wavBase64ToBlobUrl(base64);
        } finally {
          playBtn.disabled = false;
        }
      });

      const copyBtn = document.createElement("button");
      copyBtn.type = "button";
      copyBtn.textContent = "Copier";
      copyBtn.addEventListener("click", async () => {
        await navigator.clipboard.writeText(rec.transcript || "");
        copyBtn.textContent = "Copié !";
        setTimeout(() => {
          copyBtn.textContent = "Copier";
        }, 1200);
      });

      const exportBtn = document.createElement("button");
      exportBtn.type = "button";
      exportBtn.textContent = "Export";
      exportBtn.addEventListener("click", async () => {
        await native.exportRecordingToDownloads(rec.id);
        setStatus("Exporté vers Téléchargements/EnglishTraining/NotesVocales/");
      });

      const shareBtn = document.createElement("button");
      shareBtn.type = "button";
      shareBtn.textContent = "Partager";
      shareBtn.addEventListener("click", () => native.shareRecording(rec.id));

      const delBtn = document.createElement("button");
      delBtn.type = "button";
      delBtn.className = "vn-danger";
      delBtn.textContent = "Supprimer";
      delBtn.addEventListener("click", async () => {
        if (!confirm("Supprimer cette note ?")) return;
        await native.deleteRecording(rec.id);
        await loadRecordings();
      });

      actions.append(playBtn, copyBtn, exportBtn, shareBtn, delBtn);
      card.append(actions);
      listEl.append(card);
    }
  }

  async function syncOneRecording(id, { silent } = {}) {
    const url = (webhookInput?.value || "").trim();
    if (!url) {
      if (!silent) alert("Collez d'abord l'URL du Web App Google Apps Script.");
      return false;
    }
    if (native) {
      await native.syncToDriveWebhook(id, url, "");
      return true;
    }
    return false;
  }

  async function syncPending() {
    if (!native) return;
    const url = (webhookInput?.value || "").trim();
    if (!url) {
      alert("URL Web App manquante.");
      return;
    }
    saveDriveSettings({ webhookUrl: url, autoSync: autoSyncToggle?.checked });
    const { recordings = [] } = await native.listRecordings();
    let n = 0;
    for (const rec of recordings) {
      if (rec.driveSyncStatus === "synced") continue;
      try {
        await native.syncToDriveWebhook(rec.id, url, "");
        n += 1;
      } catch (e) {
        setStatus(`Sync échouée (${rec.id}) : ${e.message}`);
      }
    }
    setStatus(n ? `${n} note(s) synchronisée(s).` : "Rien à synchroniser.");
    await loadRecordings();
  }

  $("vn-models-download")?.addEventListener("click", async () => {
    if (!native) return;
    if (modelsProgress) modelsProgress.hidden = false;
    await native.downloadModels();
  });

  listenBtn?.addEventListener("click", async () => {
    if (!native) return;
    const state = await native.getStatus();
    if (state.listening) await native.stopListening();
    else await native.startListening();
    await refreshState();
  });

  webhookInput?.addEventListener("change", () => {
    saveDriveSettings({ webhookUrl: webhookInput.value });
  });
  autoSyncToggle?.addEventListener("change", () => {
    saveDriveSettings({ autoSync: autoSyncToggle.checked });
  });
  syncNowBtn?.addEventListener("click", () => void syncPending());

  $("voice-notes-home")?.addEventListener("click", () => onRequestHome?.());

  if (native) {
    unsub.push(
      native.onModelsProgress((p) => {
        if (modelsProgress) modelsProgress.hidden = false;
        if (modelsLabel) {
          modelsLabel.textContent = `${p.percent || 0}% · ${p.message || p.phase || ""}`;
        }
        if (modelsProgress) modelsProgress.value = p.percent || 0;
      }),
    );
    unsub.push(
      native.onModelsStatus(() => {
        void refreshState();
      }),
    );
    noteAutoSyncBound = true;
    unsub.push(
      native.onNote(async (ev) => {
        await loadRecordings();
        if (autoSyncToggle?.checked && ev?.id) {
          await syncOneRecording(ev.id, { silent: true });
          await loadRecordings();
        }
      }),
    );
    unsub.push(native.onPartial((p) => {
      if (partialEl) partialEl.textContent = p.partial || "";
    }));
  }

  await refreshState();
  await loadRecordings();

  return () => {
    unsub.forEach((fn) => fn?.());
    native?.dispose();
  };
}