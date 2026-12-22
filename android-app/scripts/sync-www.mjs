import { cpSync, mkdirSync, rmSync, existsSync, readFileSync, writeFileSync, readdirSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const repo = join(root, "..");
const www = join(root, "www");

function writeBundledModule(dest, exportName, data) {
  writeFileSync(dest, `export const ${exportName} = ${JSON.stringify(data)};\n`, "utf8");
}

const phrasesPath = join(repo, "phrases.json");
if (!existsSync(phrasesPath)) {
  throw new Error("phrases.json manquant");
}
const phrases = JSON.parse(readFileSync(phrasesPath, "utf8"));
if (!Array.isArray(phrases) || !phrases.length) {
  throw new Error("phrases.json vide ou invalide");
}
mkdirSync(join(repo, "js"), { recursive: true });
writeBundledModule(join(repo, "js", "phrases-data.js"), "PHRASES", phrases);

const lexisPath = join(repo, "data", "lexis-words.json");
if (!existsSync(lexisPath)) {
  throw new Error("data/lexis-words.json manquant");
}
const lexisWords = JSON.parse(readFileSync(lexisPath, "utf8"));
if (!Array.isArray(lexisWords) || !lexisWords.length) {
  throw new Error("data/lexis-words.json vide ou invalide");
}
writeBundledModule(join(repo, "js", "lexis-words-data.js"), "LEXIS_WORDS", lexisWords);

rmSync(www, { recursive: true, force: true });
mkdirSync(www, { recursive: true });

const files = [
  "index.html",
  "manifest.json",
  "phrases.json",
  "phrases.sample.json",
  "data/lexis-words.json",
  "css/styles.css",
  "css/minimal.css",
  "css/hub.css",
  "css/lexis.css",
  "css/voicenotes.css",
  "js/hub.js",
  "js/app.js",
  "js/audio-cues.js",
  "js/native-tts.js",
  "js/native-mic.js",
  "js/car-media.js",
  "js/commands.js",
  "js/config.js",
  "js/corpus-sync.js",
  "js/fuzzy.js",
  "js/loop.js",
  "js/media-session.js",
  "js/progress-export.js",
  "js/queue.js",
  "js/storage.js",
  "js/stt.js",
  "js/tts.js",
  "js/wake-lock.js",
  "js/phrases-data.js",
  "js/lexis-app.js",
  "js/lexis-atmosphere.js",
  "js/lexis-constants.js",
  "js/lexis-csv.js",
  "js/lexis-queue.js",
  "js/lexis-storage.js",
  "js/lexis-words-data.js",
  "icons/icon.svg",
  "icons/icon-192.png",
  "icons/icon-512.png",
];

const jsDir = join(repo, "js");
for (const entry of readdirSync(jsDir)) {
  if (entry.endsWith(".test.mjs")) continue;
  const rel = `js/${entry}`;
  if (!files.includes(rel)) {
    files.push(rel);
  }
}

for (const rel of files) {
  const from = join(repo, rel);
  if (!existsSync(from)) {
    throw new Error(`Fichier manquant pour le bundle Android : ${rel}`);
  }
  const to = join(www, rel);
  mkdirSync(dirname(to), { recursive: true });
  cpSync(from, to);
}

console.log(`www synchronisé (${files.length} fichiers)`);