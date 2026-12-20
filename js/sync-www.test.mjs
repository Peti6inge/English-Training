import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { readFileSync, readdirSync, existsSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const repo = join(dirname(fileURLToPath(import.meta.url)), "..");
const scriptPath = join(repo, "android-app", "scripts", "sync-www.mjs");
const script = readFileSync(scriptPath, "utf8");

function listRepoAssets() {
  const required = new Set();

  const addIfExists = (rel) => {
    if (existsSync(join(repo, rel))) required.add(rel);
  };

  addIfExists("index.html");
  addIfExists("manifest.json");
  addIfExists("phrases.json");
  addIfExists("data/lexis-words.json");

  for (const css of readdirSync(join(repo, "css"))) {
    if (css.endsWith(".css")) required.add(`css/${css}`);
  }

  for (const js of readdirSync(join(repo, "js"))) {
    if (js.endsWith(".test.mjs")) continue;
    if (js.endsWith(".js")) required.add(`js/${js}`);
  }

  addIfExists("icons/icon.svg");
  addIfExists("icons/icon-192.png");
  addIfExists("icons/icon-512.png");

  return required;
}

describe("sync-www.mjs coverage", () => {
  it("lists every js/css/html/json asset required by the hub", () => {
    const assets = listRepoAssets();
    const missing = [];
    for (const rel of assets) {
      if (!script.includes(`"${rel}"`) && !script.includes(`'${rel}'`)) {
        if (rel.startsWith("js/") && script.includes("readdirSync")) {
          continue;
        }
        missing.push(rel);
      }
    }
    assert.deepEqual(
      missing,
      [],
      `Assets non couverts par sync-www.mjs: ${missing.join(", ")}`,
    );
  });

  it("generates bundled data modules for phrases and lexis", () => {
    assert.match(script, /phrases-data\.js/);
    assert.match(script, /lexis-words-data\.js/);
    assert.match(script, /data\/lexis-words\.json/);
  });
});