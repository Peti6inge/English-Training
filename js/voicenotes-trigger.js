/** Port of Android [TriggerMatcher] (miscEnabled=false by default). */

export const DEFAULT_SIMILARITY_THRESHOLD = 0.85;
export const KEYWORD_WORD_THRESHOLD = 0.72;

const primaryPhrases = [
  "prends une note",
  "prend une note",
  "prendre une note",
  "prenez une note",
  "prenons une note",
  "prends note",
  "prend note",
];
const miscPhrases = ["note vocale", "nouvelle note", "enregistre une note"];

export function normalize(input) {
  if (!input) return "";
  let text = input.normalize("NFKC").toLowerCase();
  text = text.normalize("NFD").replace(/\p{Mn}+/gu, "");
  text = text.replace(/[^\p{L}\p{N}\s']/gu, " ");
  text = text.replace(/\s+/g, " ").trim();
  return text;
}

export function tokenize(input) {
  return normalize(input).split(" ").filter(Boolean);
}

function levenshtein(a, b) {
  if (a === b) return 0;
  if (!a.length) return b.length;
  if (!b.length) return a.length;
  let x = a;
  let y = b;
  if (x.length > y.length) [x, y] = [y, x];
  const prev = new Uint16Array(x.length + 1);
  const curr = new Uint16Array(x.length + 1);
  for (let i = 0; i <= x.length; i++) prev[i] = i;
  for (let j = 1; j <= y.length; j++) {
    curr[0] = j;
    for (let i = 1; i <= x.length; i++) {
      const cost = x[i - 1] === y[j - 1] ? 0 : 1;
      curr[i] = Math.min(curr[i - 1] + 1, prev[i] + 1, prev[i - 1] + cost);
    }
    prev.set(curr);
  }
  return prev[x.length];
}

function levenshteinSimilarity(a, b) {
  if (!a && !b) return 1;
  const dist = levenshtein(a, b);
  const maxLen = Math.max(a.length, b.length, 1);
  return 1 - dist / maxLen;
}

function diceCoefficient(a, b) {
  if (a === b) return 1;
  if (a.length < 2 || b.length < 2) return a === b ? 1 : 0;
  const counts = new Map();
  for (let i = 0; i < a.length - 1; i++) {
    const bg = a.slice(i, i + 2);
    counts.set(bg, (counts.get(bg) || 0) + 1);
  }
  let overlap = 0;
  for (let i = 0; i < b.length - 1; i++) {
    const bg = b.slice(i, i + 2);
    const n = counts.get(bg) || 0;
    if (n > 0) {
      counts.set(bg, n - 1);
      overlap += 1;
    }
  }
  return (2 * overlap) / (a.length - 1 + (b.length - 1));
}

function tokenSimilarity(a, b) {
  if (a === b) return 1;
  return Math.max(levenshteinSimilarity(a, b), diceCoefficient(a, b));
}

function tokensMatch(spoken, expected) {
  if (spoken === expected) return true;
  const shortest = Math.min(spoken.length, expected.length);
  if (shortest <= 2) return spoken === expected;
  const threshold =
    shortest <= 4 ? Math.max(KEYWORD_WORD_THRESHOLD, 0.75) : KEYWORD_WORD_THRESHOLD;
  return tokenSimilarity(spoken, expected) >= threshold;
}

function keywordsInOrder(spoken, expected) {
  const spokenTokens = tokenize(spoken);
  const expectedTokens = tokenize(expected);
  if (!expectedTokens.length) return { ok: true, score: 1 };
  if (!spokenTokens.length) return { ok: false, score: 0 };
  let si = 0;
  let matched = 0;
  for (const want of expectedTokens) {
    let found = false;
    while (si < spokenTokens.length) {
      if (tokensMatch(spokenTokens[si], want)) {
        found = true;
        si += 1;
        matched += 1;
        break;
      }
      si += 1;
    }
    if (!found) break;
  }
  const ok = matched === expectedTokens.length;
  return { ok, score: ok ? 1 : matched / expectedTokens.length };
}

function matchPhraseAtEnd(raw, phrase) {
  if (keywordsInOrder(raw, phrase).ok) {
    return { phrase, via: "keywords", score: 1 };
  }
  const normTail = normalize(raw);
  const normPhrase = normalize(phrase);
  if (normTail.endsWith(normPhrase)) {
    return { phrase, via: "suffix", score: 1 };
  }
  const tailWords = tokenize(raw).slice(-Math.max(tokenize(phrase).length, 1));
  const tail = tailWords.join(" ");
  if (tail) {
    const score = levenshteinSimilarity(normalize(tail), normPhrase);
    if (score >= DEFAULT_SIMILARITY_THRESHOLD) {
      return { phrase, via: "similarity", score };
    }
  }
  return null;
}

/**
 * @param {string} buffer
 * @param {{ miscEnabled?: boolean }} [opts]
 */
export function matchTriggerAtEnd(buffer, opts = {}) {
  const miscEnabled = opts.miscEnabled === true;
  const raw = (buffer || "").trim();
  if (!raw) return null;
  const phrases = [...primaryPhrases, ...(miscEnabled ? miscPhrases : [])];
  for (const phrase of phrases) {
    const m = matchPhraseAtEnd(raw, phrase);
    if (m) return m;
  }
  if (miscEnabled) {
    const m = matchPhraseAtEnd(raw, "note");
    if (m) return m;
  }
  return null;
}