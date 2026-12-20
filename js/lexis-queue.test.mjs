import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { applyLexisSwipe, buildLexisQueue } from "./lexis-queue.js";

const words = [
  { id: "1", word: "the", rank: 1, translationFr: "le", example: "The end." },
  { id: "2", word: "be", rank: 2, translationFr: "être", example: "Be kind." },
  { id: "3", word: "and", rank: 3, translationFr: "et", example: "You and I." },
  { id: "4", word: "of", rank: 4, translationFr: "de", example: "Cup of tea." },
  { id: "5", word: "a", rank: 5, translationFr: "un", example: "A day." },
];

const hours = (h) => h * 60 * 60 * 1000;
const now = Date.parse("2026-01-01T12:00:00.000Z");

function isoAgo(ms) {
  return new Date(now - ms).toISOString();
}

describe("Lexis queue", () => {
  it("orders due indices then fresh index-0 words", () => {
    const progress = {
      1: { knowledgeIndex: 5, lastReviewedAt: isoAgo(hours(1000)) },
      2: { knowledgeIndex: 4, lastReviewedAt: isoAgo(hours(400)) },
      3: { knowledgeIndex: 1, lastReviewedAt: isoAgo(hours(30)) },
      4: { knowledgeIndex: 0, lastReviewedAt: isoAgo(hours(9)) },
      5: { knowledgeIndex: 0, lastReviewedAt: null },
    };
    const queue = buildLexisQueue(words, progress, now);
    assert.deepEqual(queue.map((w) => w.id), ["2", "3", "4", "5"]);
  });

  it("applies +2 pre-reveal left swipe and blocks right", () => {
    const immediate = applyLexisSwipe(
      { ...words[4], knowledgeIndex: 0, lastReviewedAt: null },
      false,
      "left",
      new Date(now),
    );
    assert.equal(immediate.knowledgeIndex, 2);

    const capped = applyLexisSwipe(
      { ...words[1], knowledgeIndex: 4, lastReviewedAt: isoAgo(hours(400)) },
      false,
      "left",
      new Date(now),
    );
    assert.equal(capped.knowledgeIndex, 5);

    assert.throws(() =>
      applyLexisSwipe(
        { ...words[4], knowledgeIndex: 0, lastReviewedAt: null },
        false,
        "right",
        new Date(now),
      ),
    );
  });

  it("applies post-reveal left/right deltas", () => {
    const up = applyLexisSwipe(
      { ...words[3], knowledgeIndex: 0, lastReviewedAt: isoAgo(hours(9)) },
      true,
      "left",
      new Date(now),
    );
    assert.equal(up.knowledgeIndex, 1);

    const down = applyLexisSwipe(
      { ...words[2], knowledgeIndex: 1, lastReviewedAt: isoAgo(hours(30)) },
      true,
      "right",
      new Date(now),
    );
    assert.equal(down.knowledgeIndex, 0);
  });
});