import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { matchTriggerAtEnd, normalize } from "./voicenotes-trigger.js";

describe("voicenotes-trigger", () => {
  it("normalise les accents et détecte prends une note en suffixe", () => {
    assert.equal(
      normalize("d'accord je vais prendre une note"),
      "d'accord je vais prendre une note",
    );
    assert.equal(normalize("Prenez une note!"), "prenez une note");
    const m = matchTriggerAtEnd("d'accord prends une note");
    assert.ok(m);
    assert.equal(m.phrase, "prends une note");
  });

  it("accepte les variantes courte prends note", () => {
    const m = matchTriggerAtEnd("ok prends note");
    assert.ok(m);
    assert.equal(m.phrase, "prends note");
  });

  it("ignore les phrases misc quand miscEnabled est false", () => {
    assert.equal(matchTriggerAtEnd("fais une note vocale"), null);
    assert.ok(matchTriggerAtEnd("fais une note vocale", { miscEnabled: true }));
  });
});