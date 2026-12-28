/**
 * Focused regression test: correction-phase voice commands must be detectable
 * on the live STT buffer (not only after physical Next / commitPartial).
 *
 * Run: node --test js/commands.test.mjs
 */
import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { detectCommand, stripCommands } from "./commands.js";

describe("correction voice commands (immediate dispatch)", () => {
  const cases = [
    { buffer: "repeat french", type: "REPEAT_FRENCH" },
    { buffer: "repeat english", type: "REPEAT_ENGLISH" },
    { buffer: "previous", type: "PREVIOUS" },
    { buffer: "next", type: "NEXT" },
    { buffer: "remind", type: "REMIND" },
    { buffer: "enough", type: "DONT_REMIND" },
    { buffer: "he know", type: "DONT_REMIND" },
    { buffer: "he knows", type: "DONT_REMIND" },
    { buffer: "you know", type: "DONT_REMIND" },
    { buffer: "stop", type: "STOP" },
  ];

  for (const { buffer, type } of cases) {
    it(`detects ${type} at end of buffer`, () => {
      const command = detectCommand(buffer, { phase: "correction" });
      assert.equal(command?.type, type, `expected ${type} for "${buffer}"`);
    });
  }

  it("does not treat mid-utterance commands as trailing", () => {
    assert.equal(detectCommand("repeat french please", { phase: "correction" }), null);
  });

  it("listening phase allows PREVIOUS, REPEAT_FRENCH, and NEXT", () => {
    assert.equal(detectCommand("previous", { phase: "listening" })?.type, "PREVIOUS");
    assert.equal(detectCommand("repeat french", { phase: "listening" })?.type, "REPEAT_FRENCH");
    assert.equal(detectCommand("next", { phase: "listening" })?.type, "NEXT");
    assert.equal(detectCommand("remind", { phase: "listening" }), null);
  });

  it("bare repeat and STT variants map by phase", () => {
    for (const word of [
      "repeat",
      "repeats",
      "rebate",
      "rebates",
      "with it",
      "repit",
      "rippit",
      "ribbit",
      "rip it",
      "rib it",
    ]) {
      assert.equal(detectCommand(word, { phase: "listening" })?.type, "REPEAT_FRENCH", word);
      assert.equal(detectCommand(word, { phase: "correction" })?.type, "REPEAT_ENGLISH", word);
    }
  });

  it("recognizes every repeat variant followed by french", () => {
    for (const word of [
      "repeat",
      "repeats",
      "rebate",
      "rebates",
      "with it",
      "repit",
      "rippit",
      "ribbit",
      "rip it",
      "rib it",
    ]) {
      const command = `${word} french`;
      assert.equal(detectCommand(command, { phase: "listening" })?.type, "REPEAT_FRENCH", command);
      assert.equal(detectCommand(command, { phase: "correction" })?.type, "REPEAT_FRENCH", command);
    }
  });
});

describe("take a note (English Learning session)", () => {
  const variants = ["take a note", "take note", "take notes", "taking notes", "taking a note", "make a note"];

  for (const buffer of variants) {
    for (const phase of ["listening", "correction"]) {
      it(`detects TAKE_NOTE for "${buffer}" in ${phase}`, () => {
        assert.equal(detectCommand(buffer, { phase })?.type, "TAKE_NOTE");
      });
    }
  }

  it("detects TAKE_NOTE at the end of a longer utterance and keeps the text before", () => {
    const command = detectCommand("the weather is nice take a note", { phase: "listening" });
    assert.equal(command?.type, "TAKE_NOTE");
    assert.equal(command?.before, "the weather is nice");
  });

  it("ignores take a note in the middle of an utterance", () => {
    assert.equal(detectCommand("take a note please", { phase: "listening" }), null);
  });

  it("does not treat note alone as TAKE_NOTE", () => {
    assert.equal(detectCommand("note", { phase: "correction" }), null);
  });

  it("keeps existing commands unchanged", () => {
    assert.equal(detectCommand("next", { phase: "listening" })?.type, "NEXT");
    assert.equal(detectCommand("previous", { phase: "correction" })?.type, "PREVIOUS");
    assert.equal(detectCommand("enough", { phase: "correction" })?.type, "DONT_REMIND");
  });

  it("stripCommands removes a trailing take-a-note variant", () => {
    assert.equal(stripCommands("hello there take a note"), "hello there");
    assert.equal(stripCommands("hello there make a note"), "hello there");
    assert.equal(stripCommands("take notes"), "");
  });
});
