import assert from "node:assert/strict";
import { describe, it, beforeEach, afterEach } from "node:test";
import {
  loadDriveSettings,
  saveDriveSettings,
  STORAGE_AUTO_SYNC,
  STORAGE_WEBHOOK,
  syncBadgeLabel,
} from "./voicenotes-drive.js";

describe("voicenotes-drive settings", () => {
  beforeEach(() => {
    globalThis.localStorage = {
      _data: new Map(),
      getItem(k) {
        return this._data.get(k) ?? null;
      },
      setItem(k, v) {
        this._data.set(k, v);
      },
    };
  });

  afterEach(() => {
    delete globalThis.localStorage;
  });

  it("persiste webhook et auto sync", () => {
    saveDriveSettings({ webhookUrl: "https://example.com/exec", autoSync: true });
    const s = loadDriveSettings();
    assert.equal(s.webhookUrl, "https://example.com/exec");
    assert.equal(s.autoSync, true);
    assert.equal(localStorage.getItem(STORAGE_WEBHOOK), "https://example.com/exec");
    assert.equal(localStorage.getItem(STORAGE_AUTO_SYNC), "1");
  });

  it("libellés de badge sync", () => {
    assert.equal(syncBadgeLabel("synced"), "Synchronisé");
    assert.equal(syncBadgeLabel("pending"), "En attente");
  });
});