import { LEXIS_MAX_KNOWLEDGE, LEXIS_REVIEW_DELAYS_HOURS } from "./lexis-constants.js";

const HOUR_MS = 60 * 60 * 1000;

function isDue(progress, index, now) {
  if (progress.knowledgeIndex !== index) return false;
  if (progress.lastReviewedAt === null) {
    return index === 0;
  }
  const delayMs = LEXIS_REVIEW_DELAYS_HOURS[index] * HOUR_MS;
  return now - Date.parse(progress.lastReviewedAt) >= delayMs;
}

function byRank(a, b) {
  return a.rank - b.rank;
}

export function buildLexisQueue(words, progress, now = Date.now()) {
  const enriched = words.map((word) => {
    const p = progress[word.id] ?? { knowledgeIndex: 0, lastReviewedAt: null };
    return { ...word, ...p };
  });

  const queue = [];

  for (const index of [4, 3, 2, 1, 0]) {
    const due = enriched
      .filter((w) => isDue(w, index, now) && w.lastReviewedAt !== null)
      .sort(byRank);
    queue.push(...due);
  }

  const fresh = enriched
    .filter((w) => w.knowledgeIndex === 0 && w.lastReviewedAt === null)
    .sort(byRank);

  queue.push(...fresh);
  return queue;
}

export function applyLexisSwipe(current, revealed, direction, now = new Date()) {
  const iso = now.toISOString();

  if (!revealed) {
    if (direction === "right") {
      throw new Error("Right swipe is disabled before reveal");
    }
    const next = Math.min(LEXIS_MAX_KNOWLEDGE, current.knowledgeIndex + 2);
    return { knowledgeIndex: next, lastReviewedAt: iso };
  }

  if (direction === "left") {
    const next = Math.min(5, current.knowledgeIndex + 1);
    return { knowledgeIndex: next, lastReviewedAt: iso };
  }

  const next = Math.max(0, current.knowledgeIndex - 1);
  return { knowledgeIndex: next, lastReviewedAt: iso };
}