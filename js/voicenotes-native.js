function plugin() {
  const cap = globalThis.Capacitor;
  if (!cap?.isNativePlatform?.()) return null;
  return cap.Plugins?.VoiceNotes ?? null;
}

export function isVoiceNotesNative() {
  return Boolean(plugin());
}

export function getVoiceNotes() {
  const p = plugin();
  if (!p) return null;

  const listeners = new Map();

  function on(event, handler) {
    const token = p.addListener(event, handler);
    listeners.set(handler, token);
    return () => {
      token.remove();
      listeners.delete(handler);
    };
  }

  return {
    getStatus: () => p.getStatus(),
    getModelsStatus: () => p.getModelsStatus(),
    downloadModels: () => p.downloadModels(),
    startListening: () => p.startListening(),
    stopListening: () => p.stopListening(),
    captureSingleNote: (triggerPhrase = "take a note") =>
      typeof p.captureSingleNote === "function"
        ? p.captureSingleNote({ triggerPhrase })
        : Promise.reject(new Error("captureSingleNote indisponible (APK à mettre à jour)")),
    listRecordings: () => p.listRecordings(),
    getRecordingAudio: (id) => p.getRecordingAudio({ id }),
    deleteRecording: (id) => p.deleteRecording({ id }),
    exportRecordingToDownloads: (id) => p.exportRecordingToDownloads({ id }),
    shareRecording: (id) => p.shareRecording({ id }),
    syncToDriveWebhook: (id, webhookUrl, secret = "") =>
      p.syncToDriveWebhook({ id, webhookUrl, secret }),
    setRecordingDriveSyncStatus: (id, status) =>
      p.setRecordingDriveSyncStatus({ id, status }),
    onState: (fn) => on("state", fn),
    onPartial: (fn) => on("partial", fn),
    onNote: (fn) => on("note", fn),
    onModelsProgress: (fn) => on("modelsProgress", fn),
    onModelsStatus: (fn) => on("modelsStatus", fn),
    dispose() {
      for (const token of listeners.values()) token.remove();
      listeners.clear();
    },
  };
}

/** @param {string} base64 */
export function wavBase64ToBlobUrl(base64) {
  const bin = atob(base64);
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
  const blob = new Blob([bytes], { type: "audio/wav" });
  return URL.createObjectURL(blob);
}