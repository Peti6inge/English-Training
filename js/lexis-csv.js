const HEADER =
  "id,rank,word,translation_fr,example,knowledge_index,last_reviewed_at";

function escapeCsv(value) {
  const v = String(value ?? "");
  if (/[",\n\r]/.test(v)) {
    return `"${v.replace(/"/g, '""')}"`;
  }
  return v;
}

function parseCsvLine(line) {
  const cells = [];
  let current = "";
  let inQuotes = false;

  for (let i = 0; i < line.length; i += 1) {
    const ch = line[i];
    if (inQuotes) {
      if (ch === '"') {
        if (line[i + 1] === '"') {
          current += '"';
          i += 1;
        } else {
          inQuotes = false;
        }
      } else {
        current += ch;
      }
    } else if (ch === '"') {
      inQuotes = true;
    } else if (ch === ",") {
      cells.push(current);
      current = "";
    } else {
      current += ch;
    }
  }
  cells.push(current);
  return cells;
}

export function buildLexisCsv(words, progress) {
  const rows = words.map((word) => {
    const p = progress[word.id] ?? { knowledgeIndex: 0, lastReviewedAt: null };
    return [
      word.id,
      String(word.rank),
      escapeCsv(word.word),
      escapeCsv(word.translationFr),
      escapeCsv(word.example),
      String(p.knowledgeIndex),
      p.lastReviewedAt ?? "",
    ].join(",");
  });
  return `${[HEADER, ...rows].join("\n")}\n`;
}

export function parseLexisProgressCsv(csv) {
  const lines = csv
    .replace(/^\uFEFF/, "")
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter(Boolean);

  if (lines.length === 0) return {};

  const header = parseCsvLine(lines[0]).map((h) => h.trim().toLowerCase());
  const idIdx = header.indexOf("id");
  const indexIdx = header.indexOf("knowledge_index");
  const reviewIdx = header.indexOf("last_reviewed_at");

  if (idIdx < 0 || indexIdx < 0) {
    throw new Error("CSV invalide : colonnes id et knowledge_index requises");
  }

  const progress = {};
  for (const line of lines.slice(1)) {
    const cells = parseCsvLine(line);
    const id = cells[idIdx]?.trim();
    if (!id) continue;

    const rawIndex = Number(cells[indexIdx] ?? 0);
    const knowledgeIndex = Math.min(
      5,
      Math.max(0, Number.isFinite(rawIndex) ? Math.trunc(rawIndex) : 0),
    );

    const rawReview = reviewIdx >= 0 ? cells[reviewIdx]?.trim() : "";
    const lastReviewedAt =
      rawReview && !Number.isNaN(Date.parse(rawReview))
        ? new Date(rawReview).toISOString()
        : null;

    progress[id] = { knowledgeIndex, lastReviewedAt };
  }
  return progress;
}