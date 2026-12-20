import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { matchTriggerAtEnd, normalize } from "./voicenotes-trigger.js";

describe("voicenotes-trigger", () => {
  it("normalise et détecte take a note en suffixe", () => {
    assert.equal(normalize("okay I will take a note"), "okay i will take a note");
    const m = matchTriggerAtEnd("okay I will take a note");
    assert.ok(m);
    assert.ok(["take note", "take a note"].includes(m.phrase));
  });

  it("ignore les phrases misc quand miscEnabled est false", () => {
    assert.equal(matchTriggerAtEnd("enregistre une voice memo"), null);
    assert.ok(matchTriggerAtEnd("please make a note", { miscEnabled: true }));
  });
});