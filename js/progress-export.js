/**
 * Export progression JSON — native Downloads on Capacitor Android, `<a download>` on web.
 */

export const DEFAULT_PROGRESS_FILENAME = "english-training-progress.json";

export function getProgressExportPlugin() {
  const cap = globalThis.Capacitor;
  if (!cap?.isNativePlatform?.()) return null;
  return cap.Plugins?.ProgressExport ?? null;
}

export function progressJsonBlob(doc) {
  return new Blob([JSON.stringify(doc, null, 2)], { type: "application/json" });
}

/**
 * @param {object} doc
 * @param {string} [filename]
 * @param {{ document?: Document, URL?: typeof URL }} [env]
 */
export function downloadProgressWeb(
  doc,
  filename = DEFAULT_PROGRESS_FILENAME,
  { document: docImpl = globalThis.document, URL: URLImpl = globalThis.URL } = {},
) {
  if (!docImpl?.createElement || !URLImpl?.createObjectURL) {
    throw new Error("Export navigateur indisponible");
  }
  const blob = progressJsonBlob(doc);
  const url = URLImpl.createObjectURL(blob);
  const a = docImpl.createElement("a");
  a.href = url;
  a.download = filename;
  a.click();
  URLImpl.revokeObjectURL(url);
}

/**
 * @param {object} opts
 * @param {object} opts.doc — document from storage.exportProgressDocument()
 * @param {string} [opts.filename]
 * @param {object | null} [opts.plugin] — injected for tests
 * @returns {Promise<{ method: "native" | "web", displayName: string }>}
 */
export async function exportProgress({
  doc,
  filename = DEFAULT_PROGRESS_FILENAME,
  plugin = getProgressExportPlugin(),
} = {}) {
  if (!doc || typeof doc !== "object") {
    throw new Error("Document d'export invalide");
  }
  const json = JSON.stringify(doc, null, 2);
  return exportTextContent({ content: json, filename, plugin, mimeType: "application/json" });
}

/**
 * @param {object} opts
 * @param {string} opts.content
 * @param {string} opts.filename
 * @param {object | null} [opts.plugin]
 * @param {string} [opts.mimeType]
 */
export async function exportTextContent({
  content,
  filename,
  plugin = getProgressExportPlugin(),
  mimeType = "text/plain",
} = {}) {
  if (typeof content !== "string") {
    throw new Error("Contenu d'export invalide");
  }
  if (plugin && typeof plugin.saveToDownloads === "function") {
    const result = await plugin.saveToDownloads({ fileName: filename, content, mimeType });
    const displayName = result?.displayName ?? filename;
    return { method: "native", displayName };
  }
  if (!globalThis.document?.createElement || !globalThis.URL?.createObjectURL) {
    throw new Error("Export navigateur indisponible");
  }
  const blob = new Blob([content], { type: mimeType });
  const url = globalThis.URL.createObjectURL(blob);
  const a = globalThis.document.createElement("a");
  a.href = url;
  a.download = filename;
  a.click();
  globalThis.URL.revokeObjectURL(url);
  return { method: "web", displayName: filename };
}