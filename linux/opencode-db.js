// OpenCode's database (opencode.db) without its sign-ins, for Buddy's backups (Backup.java). OpenCode 2 keeps its
// conversations and its sign-ins in the same SQLite file, the sign-ins in plain text (a provider's key, an OpenCode
// account's tokens), so the file can't go into a backup as it is. Node's own SQLite (node:sqlite) does it: OpenCode
// installs Node, and nothing has to be downloaded.
//
//   node opencode-db.js copy <opencode.db> <copy> [<session> ...]
//       a consistent copy (its write-ahead log included) without them, and without those sessions (incognito chats')
//   node opencode-db.js restore <backup's db> [<this phone's db>]
//       the backup's copy without them (a backup from before Buddy took them out still has them), then this phone's
//       own sign-ins put into it, so a restore keeps this phone's and takes none from the file
//
// Prints OK at the end; anything else (an old Node without node:sqlite, a table that changed) ends with an error, and
// Buddy then leaves OpenCode's database out rather than take it as it is.
"use strict";
const fs = require("fs");
const { DatabaseSync } = require("node:sqlite");

// what holds a sign-in or a secret: credentials (keys, account tokens), OpenCode 1's account tables, share secrets
const SECRET = ["credential", "account", "account_state", "control_account", "session_share"];
// this phone's sign-ins that a restore keeps (in this order: account_state points at account)
const KEEP = ["credential", "account", "account_state", "control_account"];

function tables(db, schema) {
  return db.prepare("SELECT name FROM " + schema + ".sqlite_master WHERE type = ?").all("table").map((r) => r.name);
}

function columns(db, schema, table) {
  return db.prepare("PRAGMA " + schema + ".table_info(\"" + table + "\")").all().map((r) => r.name);
}

function scrub(db) {
  db.exec("PRAGMA secure_delete = ON"); // (deleted rows are overwritten, not left in free pages)
  const have = tables(db, "main");
  for (const t of SECRET) if (have.includes(t)) db.exec("DELETE FROM \"" + t + "\"");
  // (OpenCode Console's settings for an organization, kept as a cache: they're the account's, not this file's)
  if (have.includes("kv")) db.prepare("DELETE FROM kv WHERE key LIKE ?").run("opencode-console%");
}

// Conversations that stay out: each table's rows of them, by whatever it names a session with.
function without(db, ids) {
  const marks = ids.map(() => "?").join(", ");
  const tabs = tables(db, "main");
  const child = ids.length ? tabs.filter((t) => /^session(_v2)?$/.test(t) && columns(db, "main", t).includes("parent_id")) : [];
  // (their sub-agents' too)
  const more = new Set(ids);
  for (const t of child) for (const r of db.prepare("SELECT id FROM \"" + t + "\" WHERE parent_id IN (" + marks + ")").all(...ids)) more.add(r.id);
  if (more.size > ids.length) return without(db, [...more]);
  if (!ids.length) return;
  for (const t of tabs) {
    const by = columns(db, "main", t).filter((c) => ["session_id", "child_session_id", "aggregate_id"].includes(c)
      || (c === "id" && /^session(_v2)?$/.test(t)));
    for (const c of by) db.prepare("DELETE FROM \"" + t + "\" WHERE \"" + c + "\" IN (" + marks + ")").run(...ids);
  }
}

function left(db) {
  const have = tables(db, "main");
  let n = 0;
  for (const t of SECRET) if (have.includes(t)) n += db.prepare("SELECT count(*) AS n FROM \"" + t + "\"").get().n;
  return n;
}

const [mode, a, b, ...sessions] = process.argv.slice(2);
if (mode === "copy" && a && b) {
  if (fs.existsSync(b)) fs.unlinkSync(b);
  const live = new DatabaseSync(a, { readOnly: true });
  live.prepare("VACUUM INTO ?").run(b);
  live.close();
  const db = new DatabaseSync(b);
  db.exec("PRAGMA journal_mode = DELETE"); // one file, no log beside it
  scrub(db);
  without(db, sessions);
  db.exec("VACUUM"); // (deleted rows leave their text in free pages otherwise)
  if (left(db) !== 0) throw new Error("sign-ins still in the copy");
  db.close();
} else if (mode === "restore" && a) {
  const db = new DatabaseSync(a);
  db.exec("PRAGMA journal_mode = DELETE");
  scrub(db);
  if (b && fs.existsSync(b)) {
    db.prepare("ATTACH DATABASE ? AS cur").run(b);
    const theirs = tables(db, "main"), mine = tables(db, "cur");
    for (const t of KEEP) {
      if (!mine.includes(t)) continue;
      // (nothing of this phone's in it: nothing to keep, however the backup's table looks. A fresh OpenCode, newer
      // than the backup's, has its tables empty)
      if (db.prepare("SELECT count(*) AS n FROM cur.\"" + t + "\"").get().n === 0) continue;
      // a table this phone has and the backup's file hasn't, or with other columns: can't keep this phone's sign-ins
      if (!theirs.includes(t)) throw new Error("the backup's database has no " + t + " table");
      const there = new Set(columns(db, "main", t)), cols = columns(db, "cur", t);
      const odd = cols.filter((c) => !there.has(c));
      if (odd.length) throw new Error("the backup's " + t + " table has no " + odd.join(", "));
      const list = cols.map((c) => "\"" + c + "\"").join(", ");
      db.exec("INSERT OR IGNORE INTO main.\"" + t + "\" (" + list + ") SELECT " + list + " FROM cur.\"" + t + "\"");
    }
    db.exec("DETACH DATABASE cur");
  }
  db.close();
} else {
  throw new Error("usage: opencode-db.js copy <db> <copy> | restore <backup db> [<this phone's db>]");
}
console.log("OK");
