import assert from "node:assert/strict";
import { describe, it, beforeEach } from "node:test";
import {
  syncCorpusFromRemote,
  validateLexisWords,
  validatePhrases,
} from "./corpus-sync.js";

class MemoryStorage {
  #values = new Map();
  getItem(key) {
    return this.#values.has(key) ? this.#values.get(key) : null;
  }
  setItem(key, value) {
    this.#values.set(key, String(value));
  }
  removeItem(key) {
    this.#values.delete(key);
  }
}

const idbMem = new Map();

function setupFakeIdb() {
  globalThis.indexedDB = {
    open() {
      const req = {
        result: null,
        onupgradeneeded: null,
        onsuccess: null,
        onerror: null,
      };
      const db = {
        objectStoreNames: {
          contains: (name) => ["kv", "history", "corpus"].includes(name),
        },
        createObjectStore: () => {},
        transaction(storeName, mode) {
          const tx = {
            oncomplete: null,
            onerror: null,
            error: null,
            objectStore() {
              return {
                put(value, key) {
                  idbMem.set(`${storeName}:${key}`, value);
                  return {};
                },
                get(key) {
                  const r = {
                    result: idbMem.get(`${storeName}:${key}`),
                    onsuccess: null,
                    onerror: null,
                  };
                  queueMicrotask(() => r.onsuccess?.({ target: r }));
                  return r;
                },
                add(value) {
                  idbMem.set(`${storeName}:auto:${idbMem.size}`, value);
                  return {};
                },
              };
            },
          };
          queueMicrotask(() => tx.oncomplete?.());
          return tx;
        },
      };
      req.result = db;
      queueMicrotask(() => {
        req.onupgradeneeded?.({ target: req, oldVersion: 0 });
        req.onsuccess?.({ target: req });
      });
      return req;
    },
  };
}

globalThis.localStorage = new MemoryStorage();
setupFakeIdb();

const { storage } = await import("./storage.js");

describe("corpus validation", () => {
  it("accepts phrase and lexis shapes", () => {
    assert.equal(validatePhrases([{ id: "p1", fr: "Salut", en: "Hi" }]), true);
    assert.equal(
      validateLexisWords([
        { id: "1", word: "the", rank: 1, translationFr: "le", example: "x" },
      ]),
      true,
    );
    assert.equal(validatePhrases([{ id: "x" }]), false);
  });
});

describe("remote sync safety", () => {
  beforeEach(() => {
    idbMem.clear();
    globalThis.localStorage = new MemoryStorage();
    storage.resetProgress();
    storage.patchPhraseState("p001", { score: 3, lastAttemptStatus: "correct" });
  });

  it("rejects invalid JSON without wiping cache", async () => {
    const good = [
      { id: "p001", fr: "A", en: "B" },
      { id: "p002", fr: "C", en: "D" },
    ];
    await storage.setCorpusCache("phrases", { data: good, savedAt: new Date().toISOString() });
    storage.setCorpusMeta("phrases", { count: 2, syncedAt: null, source: "bundled" });

    const result = await syncCorpusFromRemote("phrases", {
      fetchImpl: async () => ({
        ok: true,
        async json() {
          return [{ bad: true }];
        },
      }),
    });

    assert.equal(result.ok, false);
    assert.equal(storage.getPhraseState("p001").score, 3);
    const cached = await storage.getCorpusCache("phrases");
    assert.equal(cached.data.length, 2);
  });

  it("updates corpus while keeping phrase progress", async () => {
    const initial = [{ id: "p001", fr: "A", en: "B" }];
    await storage.setCorpusCache("phrases", { data: initial, savedAt: new Date().toISOString() });

    const remote = [
      { id: "p001", fr: "A", en: "B" },
      { id: "p009", fr: "Nouveau", en: "New", priority: true },
    ];

    const result = await syncCorpusFromRemote("phrases", {
      fetchImpl: async () => ({
        ok: true,
        async json() {
          return remote;
        },
      }),
    });

    assert.equal(result.ok, true);
    assert.equal(result.count, 2);
    assert.equal(storage.getPhraseState("p001").score, 3);
    const cached = await storage.getCorpusCache("phrases");
    assert.equal(cached.data.length, 2);
  });
});