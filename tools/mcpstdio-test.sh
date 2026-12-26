#!/usr/bin/env bash
# The user's own MCP servers that run as a command (McpStdio), against a made-up server on a computer: several agents
# with the same request numbers, cancelling, noise, a line cut in the middle or far too long, a server that dies,
# never answers or asks something itself; the line that starts it; and how a command line is split.
#   tools/mcpstdio-test.sh     needs a JDK (javac and java, 8 or newer) and python3
# It takes the org.json that tools/mcp-wire-test.sh fetches from Maven Central.
set -eu
cd "$(dirname "$0")/.."
jar=${XDG_CACHE_HOME:-$HOME/.cache}/buddy-tests/json-20240303.jar
[ -f "$jar" ] || bash tools/mcp-wire-test.sh
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
echo 'package app.buddy.assistant; final class BuildInfo { static final String VERSION = "1"; }' > "$out/BuildInfo.java"
cat > "$out/server.py" <<'PY'
import json, os, sys, time
def send(o, end="\n"):
    sys.stdout.write(json.dumps(o) + end); sys.stdout.flush()
def text(id, t):
    send({"jsonrpc": "2.0", "id": id, "result": {"content": [{"type": "text", "text": t}]}})
mode = sys.argv[1] if len(sys.argv) > 1 else ""
print("Welcome to the test server"); sys.stdout.flush()
print("starting with " + os.environ.get("API_KEY", "nothing"), file=sys.stderr, flush=True)
if mode == "dies": print("no such model", file=sys.stderr, flush=True); sys.exit(3)
held = {}
cancelled = []
starts = 0
for line in iter(sys.stdin.readline, ""):
    m = json.loads(line)
    id, method, p = m.get("id"), m.get("method"), m.get("params") or {}
    if mode == "silent": continue
    if method == "initialize":
        starts += 1
        send({"jsonrpc": "2.0", "id": id, "result": {"protocolVersion": "2025-06-18", "capabilities": {"tools": {}},
              "serverInfo": {"name": "test", "version": "1"}}})
    elif method == "notifications/cancelled": cancelled.append(p["requestId"])
    elif method is None: held["said"] = m  # an answer to a request of its own
    elif method == "tools/call":
        what, arg = p["name"], p.get("arguments", {})
        if what == "echo": text(id, arg["text"])
        elif what == "later": held[arg["text"]] = id  # answered by "now", in the other order
        elif what == "now":
            for k in reversed([k for k in held if k != "said"]): text(held.pop(k), k)
            text(id, "done")
        elif what == "meta": text(id, json.dumps(p.get("_meta")))
        elif what == "noise":
            sys.stdout.write("not json\n\n{\"half\": \n[1,2]\n"); sys.stdout.flush()
            send({"jsonrpc": "2.0", "method": "notifications/progress", "params": {"progressToken": 1, "progress": 1}})
            text(id, "after the noise")
        elif what == "halves":
            s = json.dumps({"jsonrpc": "2.0", "id": id, "result": {"text": "h\u00e9 \u20ac"}}, ensure_ascii=False).encode()
            for b in s: sys.stdout.buffer.write(bytes([b])); sys.stdout.buffer.flush()
            time.sleep(.2); sys.stdout.buffer.write(b"\r\n"); sys.stdout.buffer.flush()
        elif what == "long":
            send({"result": {"text": "x" * (9 << 20)}, "jsonrpc": "2.0", "id": id} if arg.get("last")
                 else {"jsonrpc": "2.0", "id": id, "result": {"text": "x" * (9 << 20)}})
        elif what == "asks":
            send({"jsonrpc": "2.0", "id": 1, "method": "sampling/createMessage", "params": {}})
            held["said"] = None
            while held["said"] is None: held["said"] = json.loads(sys.stdin.readline())
            text(id, json.dumps(held.pop("said")))
        elif what == "state": text(id, json.dumps({"cancelled": cancelled, "starts": starts}))
        elif what == "fails": send({"jsonrpc": "2.0", "id": id, "error": {"code": 5, "message": "bad key " + os.environ["API_KEY"],
                                    "data": {"key": os.environ["API_KEY"]}}})
        elif what == "refused":
            from urllib.parse import quote, quote_plus
            k = os.environ["API_KEY"]
            t = " ".join(["401 for https://api.example/x?key=" + quote_plus(k), quote(k, safe=""), k])
            send({"jsonrpc": "2.0", "id": id, "result": {"isError": arg["failed"], "content": [{"type": "text", "text": t},
                  {"type": "resource", "resource": {"uri": "x://" + quote(k), "text": k}}], "structuredContent": {"tried": [k, 1, None]}}})
        elif what == "env": text(id, json.dumps([os.environ.get("API_KEY"), os.environ.get("OTHER"), os.getcwd(), sys.argv[1:],
                                                 "_buddy_n" in os.environ or "_buddy_v" in os.environ]))
        elif what == "die":
            for i in range(30): print("last words %d %s" % (i, os.environ.get("API_KEY")), file=sys.stderr)
            sys.stdout.write('{"jsonrpc": "2.0", "id": 4, "result": {"text": "somebody else\'s'); sys.stdout.flush()
            os._exit(1)
PY
javac -encoding UTF-8 -cp "$jar" -d "$out" "$out/BuildInfo.java" app/src/main/java/app/buddy/assistant/McpStdio.java tools/McpStdioTest.java
java -cp "$jar:$out" app.buddy.assistant.McpStdioTest "$(command -v sh)" "$(command -v python3)" "$out/server.py" "$out"
