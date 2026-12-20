export const STORAGE_WEBHOOK = "voicenotes.driveWebhookUrl";
export const STORAGE_AUTO_SYNC = "voicenotes.autoDriveSync";

export function loadDriveSettings() {
  try {
    return {
      webhookUrl: localStorage.getItem(STORAGE_WEBHOOK) || "",
      autoSync: localStorage.getItem(STORAGE_AUTO_SYNC) === "1",
    };
  } catch {
    return { webhookUrl: "", autoSync: false };
  }
}

export function saveDriveSettings({ webhookUrl, autoSync }) {
  try {
    if (webhookUrl != null) localStorage.setItem(STORAGE_WEBHOOK, String(webhookUrl).trim());
    if (autoSync != null) {
      localStorage.setItem(STORAGE_AUTO_SYNC, autoSync ? "1" : "0");
    }
  } catch {
    /* ignore quota errors */
  }
}

/**
 * Browser fallback sync (webhook accepts same JSON as native syncToDriveWebhook).
 * @param {string} webhookUrl
 * @param {{ id: string, secret?: string, transcript: string, wavBase64?: string, metaJson?: string }} payload
 */
export async function postNoteToDriveWebhook(webhookUrl, payload) {
  const url = (webhookUrl || "").trim();
  if (!url) throw new Error("URL Google Apps Script manquante");
  const res = await fetch(url, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  });
  if (!res.ok) {
    const text = await res.text().catch(() => "");
    throw new Error(text || `HTTP ${res.status}`);
  }
  return res.json().catch(() => ({ ok: true }));
}

/** @param {string} status */
export function syncBadgeLabel(status) {
  if (status === "synced") return "Synchronisé";
  if (status === "syncing") return "Sync…";
  return "En attente";
}