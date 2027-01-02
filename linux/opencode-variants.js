// OpenCode's model variants (its effort levels) from the catalogue OpenCode keeps in its own database.
//
//   node opencode-variants.js [<model ids file>]
//
// Prints a JSON object {"provider/model": "low,high,max"} for each model of that catalogue that has variants (OpenCode
// takes the variant from the model id: -m provider/model#variant). With a file of model ids (one a line, as `opencode
// models` prints them), only those models are printed. Nothing when the database or the catalogue isn't there, or in
// another shape (OpenCode 1, an older Node, a newer database): the agent then just has no effort levels.
// OpenCode 2 keeps the models.dev catalogue in opencode.db, table kv: key models-dev:<version>:catalog, the value JSON
// whose "base" is the gzipped catalogue in base64 (the same models as `opencode models`, with each model's variants).
// Node's own SQLite (node:sqlite) reads it: OpenCode installs Node, and nothing has to be downloaded.
"use strict";
const fs = require("fs");
const os = require("os");
const path = require("path");
const zlib = require("zlib");

const data = process.env.XDG_DATA_HOME || path.join(process.env.HOME || os.homedir(), ".local", "share");
const file = path.join(data, "opencode", "opencode.db");
let wanted = null;
try {
  if (process.argv[2]) wanted = new Set(fs.readFileSync(process.argv[2], "utf8").split(/\r?\n/).filter(Boolean));
} catch (e) {
  // (no list: print them all)
}
try {
  if (!fs.existsSync(file)) process.exit(0);
  const { DatabaseSync } = require("node:sqlite");
  const db = new DatabaseSync(file, { readOnly: true });
  const row = db.prepare("SELECT value FROM kv WHERE key LIKE 'models-dev:%:catalog' ORDER BY time_updated DESC LIMIT 1").get();
  db.close();
  if (!row) process.exit(0);
  const saved = JSON.parse(row.value);
  const snaps = JSON.parse(zlib.gunzipSync(Buffer.from(saved.base, "base64")).toString("utf8"));
  const out = {};
  for (const snap of Array.isArray(snaps) ? snaps : Object.values(snaps || {})) {
    for (const m of (snap && snap.models) || []) {
      const levels = (m.variants || []).map((v) => v && v.id).filter((v) => typeof v === "string" && /^[a-z]{1,16}$/.test(v));
      if (!levels.length) continue;
      const provider = m.providerID || (snap.info && snap.info.id) || "";
      const id = m.id || m.modelID || "";
      const key = provider && id ? provider + "/" + id : "";
      if (key && (!wanted || wanted.has(key))) out[key] = levels.join(",");
    }
  }
  process.stdout.write(JSON.stringify(out));
} catch (e) {
  // (no node:sqlite, no catalogue, a locked database, another shape: no levels)
}
