#!/usr/bin/env bash
# linux/opencode-db.js (OpenCode's database for backups, without its sign-ins), on databases made here with OpenCode
# 2's tables: the copy keeps the conversations and loses every sign-in, its write-ahead log included; a restore takes
# the sign-ins out of the backup's file and puts this phone's in. Needs Node with node:sqlite (22.5 or newer).
set -u
cd "$(dirname "$0")" || exit 2
JS=$(cd .. && pwd)/opencode-db.js
if ! node -e 'require("node:sqlite")' 2>/dev/null; then
  echo "skip opencode-db (no node:sqlite here)"
  exit 0
fi
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
failed=0
sql() { node --no-warnings -e '
const { DatabaseSync } = require("node:sqlite");
const db = new DatabaseSync(process.argv[1]);
const q = process.argv[2];
if (/^\s*select/i.test(q)) console.log(db.prepare(q).all().map((r) => Object.values(r).join("|")).join("\n"));
else db.exec(q);
db.close();' "$@"; }
check() { # name, got, want
  if [ "$2" = "$3" ]; then echo "ok   opencode-db: $1"; else echo "FAIL opencode-db: $1: got '$2', want '$3'"; failed=$((failed + 1)); fi
}
schema="
CREATE TABLE credential (id text PRIMARY KEY, integration_id text, label text NOT NULL, value text NOT NULL,
  connector_id text, method_id text, active integer, time_created integer NOT NULL, time_updated integer NOT NULL);
CREATE TABLE account (id text PRIMARY KEY, email text NOT NULL, url text NOT NULL, access_token text NOT NULL,
  refresh_token text NOT NULL, token_expiry integer, time_created integer NOT NULL, time_updated integer NOT NULL);
CREATE TABLE account_state (id integer PRIMARY KEY, active_account_id text, active_org_id text);
CREATE TABLE control_account (email text NOT NULL, url text NOT NULL, access_token text NOT NULL,
  refresh_token text NOT NULL, token_expiry integer, active integer NOT NULL, time_created integer NOT NULL,
  time_updated integer NOT NULL, PRIMARY KEY(email, url));
CREATE TABLE session_share (session_id text PRIMARY KEY, id text NOT NULL, secret text NOT NULL, url text NOT NULL);
CREATE TABLE kv (key text PRIMARY KEY, value text NOT NULL);
CREATE TABLE session (id text PRIMARY KEY, title text);
"
# the backup's phone: a conversation, a Go key and an account, written partly into the write-ahead log
db=$T/opencode.db
sql "$db" "PRAGMA journal_mode = WAL; $schema
INSERT INTO session VALUES ('ses_1', 'first chat');
INSERT INTO credential VALUES ('cred_buddy_opencode_go', 'opencode-go', 'Buddy', '{\"type\":\"key\",\"key\":\"sk-SECRET-GO-KEY-0000000000\"}', NULL, NULL, 1, 1, 1);
INSERT INTO account VALUES ('acc', 'a@example.com', 'https://example.com', 'SECRET-ACCESS', 'SECRET-REFRESH', 0, 1, 1);
INSERT INTO account_state VALUES (1, 'acc', 'org');
INSERT INTO session_share VALUES ('ses_1', 'sh', 'SECRET-SHARE', 'https://example.com/s');
INSERT INTO kv VALUES ('opencode-console:x', 'org settings'), ('models-dev:v2:catalog', '{}');"
# (kept open with a write in its log, as OpenCode would: the copy must include what's only in the log so far)
node --no-warnings -e '
const { DatabaseSync } = require("node:sqlite");
const db = new DatabaseSync(process.argv[1]);
db.exec("PRAGMA wal_autocheckpoint = 0; INSERT INTO session VALUES ('\''ses_2'\'', '\''in the log'\'')");
require("child_process").execFileSync("node", ["--no-warnings", process.argv[2], "copy", process.argv[1], process.argv[3]]);
db.close();' "$db" "$JS" "$T/copy.db" || { echo "FAIL opencode-db: copy failed"; failed=$((failed + 1)); }
check "copy keeps the conversations" "$(sql "$T/copy.db" "SELECT id FROM session ORDER BY id" | paste -sd, -)" "ses_1,ses_2"
check "copy has no sign-ins" "$(sql "$T/copy.db" "SELECT (SELECT count(*) FROM credential) + (SELECT count(*) FROM account) + (SELECT count(*) FROM account_state) + (SELECT count(*) FROM session_share)")" "0"
check "copy keeps other settings" "$(sql "$T/copy.db" "SELECT key FROM kv ORDER BY key" | paste -sd, -)" "models-dev:v2:catalog"
check "copy is one file" "$(ls "$T" | grep -c '^copy\.db-')" "0"
check "no secret text left in the copy" "$(grep -c 'SECRET' "$T/copy.db")" "0"

# restore: an old backup's file (sign-ins in it) onto a phone with its own sign-in
cp "$db" "$T/old-backup.db"
sql "$T/old-backup.db" "PRAGMA wal_checkpoint(TRUNCATE)"
phone=$T/phone.db
sql "$phone" "$schema
INSERT INTO credential VALUES ('cred_phone', 'opencode', 'My org', '{\"type\":\"oauth\"}', NULL, 'device', 1, 2, 2);"
out=$(node --no-warnings "$JS" restore "$T/old-backup.db" "$phone" 2>&1)
check "restore says OK" "$out" "OK"
check "restore keeps the backup's conversations" "$(sql "$T/old-backup.db" "SELECT count(*) FROM session")" "2"
check "no secret text left in the restored file" "$(grep -c 'SECRET' "$T/old-backup.db")" "0"
check "restore takes no sign-ins from the backup, keeps this phone's" \
  "$(sql "$T/old-backup.db" "SELECT id FROM credential UNION ALL SELECT id FROM account UNION ALL SELECT secret FROM session_share" | paste -sd, -)" "cred_phone"

# a phone without OpenCode's database: the backup's, without sign-ins
cp "$T/copy.db" "$T/fresh.db"
check "restore without this phone's database" "$(node --no-warnings "$JS" restore "$T/fresh.db" "$T/none.db" 2>&1)" "OK"

# this phone's credential table has a column the backup's lacks: an error, so Buddy keeps this phone's file
sql "$T/odd.db" "CREATE TABLE credential (id text PRIMARY KEY, label text NOT NULL); CREATE TABLE session (id text);"
node --no-warnings "$JS" restore "$T/odd.db" "$phone" >/dev/null 2>&1
check "a table that differs fails the restore" "$?" "1"

# the same table, but this phone has no sign-ins in it: nothing to keep, so the backup's file comes in
sql "$T/odd2.db" "CREATE TABLE credential (id text PRIMARY KEY, label text NOT NULL); CREATE TABLE session (id text);
INSERT INTO session VALUES ('ses_old');"
sql "$T/empty-phone.db" "$schema"
check "a table that differs but is empty on this phone" "$(node --no-warnings "$JS" restore "$T/odd2.db" "$T/empty-phone.db" 2>&1)" "OK"
check "that restore keeps the backup's conversations" "$(sql "$T/odd2.db" "SELECT id FROM session")" "ses_old"

exit $((failed > 0))
