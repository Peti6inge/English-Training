/**
 * Web App Google Apps Script — reçoit les notes depuis l'app English Training.
 * Déployer en « Application web » : exécuter en moi, accès « Toute personne » (ou « Toute personne disposant du lien »).
 * Optionnel : définir la propriété script NOTES_SYNC_SECRET et envoyer le même secret depuis l'app.
 */

const FOLDER_NAME = "English Training - Notes vocales";

function doPost(e) {
  try {
    const raw = (e && e.postData && e.postData.contents) || "{}";
    const body = JSON.parse(raw);
    const secret = PropertiesService.getScriptProperties().getProperty("NOTES_SYNC_SECRET");
    if (secret && body.secret !== secret) {
      return jsonResponse({ ok: false, error: "unauthorized" });
    }
    const id = String(body.id || "");
    if (!id) return jsonResponse({ ok: false, error: "missing id" });

    const folder = getOrCreateFolder(FOLDER_NAME);
    const stamp = body.createdAtMs
      ? Utilities.formatDate(new Date(body.createdAtMs), Session.getScriptTimeZone(), "yyyy-MM-dd_HH-mm-ss")
      : Utilities.formatDate(new Date(), Session.getScriptTimeZone(), "yyyy-MM-dd_HH-mm-ss");
    const base = stamp + "_" + id.slice(0, 8);

    if (body.wavBase64) {
      const wavBytes = Utilities.base64Decode(body.wavBase64);
      folder.createFile(Utilities.newBlob(wavBytes, "audio/wav", base + ".wav"));
    }
    const transcript = body.transcript || body.txt || "";
    folder.createFile(base + ".txt", transcript, MimeType.PLAIN_TEXT);

    const meta =
      body.metaJson ||
      JSON.stringify(
        {
          id: id,
          transcript: transcript,
          triggerPhrase: body.triggerPhrase || "",
          createdAtMs: body.createdAtMs || Date.now(),
          durationMs: body.durationMs || 0,
          driveSyncStatus: "synced",
        },
        null,
        2,
      );
    folder.createFile(base + ".json", meta, MimeType.JSON);

    return jsonResponse({ ok: true, folder: FOLDER_NAME, baseName: base });
  } catch (err) {
    return jsonResponse({ ok: false, error: String(err) });
  }
}

function getOrCreateFolder(name) {
  const it = DriveApp.getFoldersByName(name);
  if (it.hasNext()) return it.next();
  return DriveApp.createFolder(name);
}

function jsonResponse(obj) {
  return ContentService.createTextOutput(JSON.stringify(obj)).setMimeType(
    ContentService.MimeType.JSON,
  );
}