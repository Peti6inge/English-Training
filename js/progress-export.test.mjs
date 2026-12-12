/**
 * Run: node --test js/progress-export.test.mjs
 */
import assert from "node:assert/strict";
import { describe, it, mock } from "node:test";
import {
  DEFAULT_PROGRESS_FILENAME,
  downloadProgressWeb,
  exportProgress,
  progressJsonBlob,
} from "./progress-export.js";

const sampleDoc = { format: "english-training-progress", version: 1 };

describe("progress-export", () => {
  it("progressJsonBlob serializes with indentation", async () => {
    const blob = progressJsonBlob(sampleDoc);
    assert.equal(blob.type, "application/json");
    const text = await blob.text();
    assert.ok(text.includes("\n"));
    assert.ok(text.includes('"format"'));
  });

  it("exportProgress uses native plugin when available", async () => {
    const calls = [];
    const plugin = {
      saveToDownloads: async (opts) => {
        calls.push(opts);
        return { displayName: "english-training-progress (1).json" };
      },
    };
    const result = await exportProgress({ doc: sampleDoc, plugin });
    assert.equal(result.method, "native");
    assert.equal(result.displayName, "english-training-progress (1).json");
    assert.equal(calls.length, 1);
    assert.equal(calls[0].fileName, DEFAULT_PROGRESS_FILENAME);
    assert.ok(calls[0].content.includes('"english-training-progress"'));
  });

  it("exportProgress falls back to web download without plugin", async () => {
    const clicks = [];
    const revoked = [];
    const fakeUrl = mock.fn(() => "blob:fake");
    const fakeDoc = {
      createElement: () => ({
        href: "",
        download: "",
        click: () => clicks.push(1),
      }),
    };
    const origDoc = globalThis.document;
    const origURL = globalThis.URL;
    globalThis.document = fakeDoc;
    globalThis.URL = { createObjectURL: fakeUrl, revokeObjectURL: (u) => revoked.push(u) };
    try {
      const result = await exportProgress({ doc: sampleDoc, plugin: null });
      assert.equal(result.method, "web");
      assert.equal(result.displayName, DEFAULT_PROGRESS_FILENAME);
      assert.equal(clicks.length, 1);
      assert.equal(fakeUrl.mock.callCount(), 1);
      assert.deepEqual(revoked, ["blob:fake"]);
    } finally {
      globalThis.document = origDoc;
      globalThis.URL = origURL;
    }
  });

  it("downloadProgressWeb sets download attribute and revokes blob URL", () => {
    const anchor = { href: "", download: "", click: mock.fn() };
    const fakeDoc = { createElement: () => anchor };
    const createObjectURL = mock.fn(() => "blob:test");
    const revokeObjectURL = mock.fn();
    downloadProgressWeb(sampleDoc, "custom.json", {
      document: fakeDoc,
      URL: { createObjectURL, revokeObjectURL },
    });
    assert.equal(anchor.download, "custom.json");
    assert.equal(anchor.href, "blob:test");
    assert.equal(anchor.click.mock.callCount(), 1);
    assert.equal(revokeObjectURL.mock.callCount(), 1);
  });

  it("rejects invalid document", async () => {
    await assert.rejects(() => exportProgress({ doc: null, plugin: null }), /invalide/);
  });
});