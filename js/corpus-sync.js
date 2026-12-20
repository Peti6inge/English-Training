/**
 * Cached corpora in IndexedDB with bundled JSON fallback and optional remote sync.
 * Progress keys (phrase / word ids) are never wiped on sync — only the corpus payload updates.
 */

import { CONFIG } from "./config.js";
import { storage } from "./storage.js";

export function validatePhrases(data) {
  if (!Array.isArray(data) || data.length === 0) return false;
  return data.every(
    (p) =>
      p &&
      typeof p === "object" &&
      typeof p.id === "string" &&
      typeof p.fr === "string" &&
      typeof p.en === "string",
  );
}

export function validateLexisWords(data) {
  if (!Array.isArray(data) || data.length === 0) return false;
  return data.every(
    (w) =>
      w &&
      typeof w === "object" &&
      typeof w.id === "string" &&
      typeof w.word === "string" &&
      typeof w.translationFr === "string" &&
      typeof w.rank === "number",
  );
}

const VALIDATORS = {
  phrases: validatePhrases,
  "lexis-words": validateLexisWords,
};

function corpusDef(kind) {
  if (kind === "phrases") return { ...CONFIG.CORPUS.phrases, remotePath: CONFIG.REMOTE.phrasesPath };
  if (kind === "lexis") return { ...CONFIG.CORPUS.lexis, remotePath: CONFIG.REMOTE.lexisWordsPath };
  throw new Error(`Corpus inconnu : ${kind}`);
}

async function loadBundledJson(url) {
  const res = await fetch(url, { cache: "no-store" });
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return res.json();
}

async function loadBundledModule(moduleUrl, exportKey) {
  const mod = await import(moduleUrl);
  const data = mod[exportKey];
  if (!Array.isArray(data) || !data.length) throw new Error("Module bundle vide");
  return data;
}

async function loadBundled(def) {
  try {
    const data = await loadBundledModule(def.bundledModule, def.exportKey);
    return { data, source: def.bundledModule };
  } catch {
    /* web / dev without generated module */
  }
  const data = await loadBundledJson(def.bundledJson);
  return { data, source: def.bundledJson };
}

function remoteUrl(def) {
  return `${CONFIG.REMOTE.base}/${def.remotePath}`;
}

/**
 * @param {"phrases"|"lexis"} kind
 * @returns {Promise<{ data: unknown[], source: string, meta: object }>}
 */
export async function loadActiveCorpus(kind) {
  const def = corpusDef(kind);
  const validate = VALIDATORS[def.id];

  const cached = await storage.getCorpusCache(def.id);
  if (cached?.data && validate(cached.data)) {
    const meta = storage.getCorpusMeta(def.id);
    return { data: cached.data, source: `cache:${def.id}`, meta };
  }

  const bundled = await loadBundled(def);
  if (!validate(bundled.data)) throw new Error(`Corpus embarqué invalide (${kind})`);

  await storage.setCorpusCache(def.id, {
    data: bundled.data,
    savedAt: new Date().toISOString(),
  });
  storage.setCorpusMeta(def.id, {
    count: bundled.data.length,
    syncedAt: null,
    source: "bundled",
  });

  return {
    data: bundled.data,
    source: bundled.source,
    meta: storage.getCorpusMeta(def.id),
  };
}

/**
 * @param {"phrases"|"lexis"} kind
 * @param {{ fetchImpl?: typeof fetch }} [opts]
 */
export async function syncCorpusFromRemote(kind, { fetchImpl = fetch } = {}) {
  const def = corpusDef(kind);
  const validate = VALIDATORS[def.id];
  const url = remoteUrl(def);

  let res;
  try {
    res = await fetchImpl(url, { cache: "no-store" });
  } catch (err) {
    return {
      ok: false,
      status: "network",
      message: err?.message || "Réseau indisponible",
      meta: storage.getCorpusMeta(def.id),
    };
  }

  if (!res.ok) {
    return {
      ok: false,
      status: "http",
      message: `HTTP ${res.status}`,
      meta: storage.getCorpusMeta(def.id),
    };
  }

  let parsed;
  try {
    parsed = await res.json();
  } catch {
    return {
      ok: false,
      status: "parse",
      message: "JSON illisible",
      meta: storage.getCorpusMeta(def.id),
    };
  }

  if (!validate(parsed)) {
    return {
      ok: false,
      status: "validate",
      message: "Structure du corpus invalide",
      meta: storage.getCorpusMeta(def.id),
    };
  }

  const previous = await storage.getCorpusCache(def.id);
  if (!previous?.data || validate(previous.data)) {
    await storage.setCorpusCache(def.id, {
      data: parsed,
      savedAt: new Date().toISOString(),
    });
    storage.setCorpusMeta(def.id, {
      count: parsed.length,
      syncedAt: new Date().toISOString(),
      source: "remote",
    });
  }

  return {
    ok: true,
    status: "ok",
    count: parsed.length,
    data: parsed,
    meta: storage.getCorpusMeta(def.id),
  };
}

/** Fire-and-forget refresh when online (never throws). */
export function scheduleBackgroundCorpusSync(kind, onUpdated) {
  if (typeof navigator !== "undefined" && navigator.onLine === false) return;
  syncCorpusFromRemote(kind)
    .then((result) => {
      if (result.ok && typeof onUpdated === "function") onUpdated(result);
    })
    .catch(() => {});
}

export function formatCorpusMeta(meta) {
  if (!meta?.count) return "Corpus embarqué";
  const when = meta.syncedAt
    ? new Date(meta.syncedAt).toLocaleString("fr-FR", {
        day: "2-digit",
        month: "short",
        year: "numeric",
        hour: "2-digit",
        minute: "2-digit",
      })
    : "jamais synchronisé";
  return `${meta.count} entrées · sync ${when}`;
}