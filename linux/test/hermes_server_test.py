"""buddy-hermes.py: its server's parts, with stand-ins for Hermes and for Buddy (no Hermes needed). And buddy-hermes: an
update never ends a message that began just before it, and a start waits for another's repair no longer than it takes."""
import http.client
import http.server
import json
import os
import pathlib
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import time
import types

file = pathlib.Path(__file__).resolve().parents[1] / "buddy-hermes.py"
bh = types.ModuleType("bh")
bh.__file__ = str(file)
src = file.read_text().rstrip()
assert src.endswith("main()")
exec(compile(src[:-len("main()")] + "pass", str(file), "exec"), bh.__dict__)
tmp = tempfile.mkdtemp()


def until(what, seconds=8):
    end = time.monotonic() + seconds
    while not what():
        assert time.monotonic() < end, "took too long"
        time.sleep(0.05)


# ---- Buddy: says what came in, holds a card open at /mcp?hold, has the chat so far
came, ended = [], []


class Buddy(http.server.BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(n)
        came.append((self.path, self.headers.get("Authorization"), len(body)))
        if "hold" in self.path:
            self.connection.recv(1)  # (until the caller hangs up)
            ended.append(self.path)
            return
        said = b"User: the word is plum\n\n" if self.path == "/chat-so-far" else b"ok"
        self.send_response(200)
        self.send_header("Content-Length", str(len(said)))
        self.end_headers()
        self.wfile.write(said)

    do_GET = do_POST


srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Buddy)
threading.Thread(target=srv.serve_forever, daemon=True).start()
buddy = "http://127.0.0.1:%d" % srv.server_address[1]


def call(url, body=b"x", method="POST"):
    host, path = url[len("http://"):].split("/", 1)
    c = http.client.HTTPConnection(host, timeout=10)
    c.request(method, "/" + path, body)
    a = c.getresponse()
    return a.status, a.read()


# ---- the door
door = bh.Door(tmp)
a = bh.Run({"chat": "aaa", "token": "ta", "buddy": buddy, "model": "custom:buddy-one:m"})
b = bh.Run({"chat": "bbb", "token": "tb", "buddy": buddy, "model": ""})
assert call(door.base("aaa") + "/mcp?chat=aaa")[0] == 401  # nothing is being answered
# but Hermes's ping is answered, by the door itself, so that it keeps the server (issue #225)
ping = json.dumps({"jsonrpc": "2.0", "id": 7, "method": "ping"}).encode()
pong = {"jsonrpc": "2.0", "id": 7, "result": {}}


def pinged(url, body=ping):
    status, said = call(url, body)
    return status == 200 and json.loads(said) == pong


assert pinged(door.base("aaa") + "/mcp?chat=aaa") and pinged(door.base("aaa") + "/mcpx/notes")
for bad in [door.base("-") + "/mcp?chat=aaa", door.base("aaa") + "/event", door.base("aaa") + "/llm/one/o",
            door.base("aaa").replace("/aaa", "/bbb") + "/mcp?chat=bbb"]:
    assert call(bad, ping)[0] == 401, bad
for other in [b'{"jsonrpc": "2.0", "id": 7, "method": "tools/list"}', b'{"jsonrpc": "2.0", "method": "ping"}',
              b'{"jsonrpc": "2.0", "id": 7, "method": "tools/call", "params": {"name": "ping"}}', b"[" + ping + b"]",
              b"[" * 1900, b"{}", b"", ping + b" " * 2000]:
    assert call(door.base("aaa") + "/mcp?chat=aaa", other)[0] == 401, other[:60]
assert call(door.base("aaa") + "/mcp?chat=aaa", ping, "PUT")[0] == 401 and not came
door.running += [a, b]
assert pinged(door.base("bbb") + "/mcpx/notes") and not came  # nor does a server that doesn't know pings get one
listing = b'{"jsonrpc": "2.0", "id": 8, "method": "tools/list"}'
assert call(door.base("aaa") + "/mcp?chat=aaa", listing) == (200, b"ok") and came[-1][2] == len(listing)
assert call(door.base("aaa") + "/mcp?chat=aaa") == (200, b"ok") and came[-1][:2] == ("/mcp?chat=aaa", "Bearer ta")
assert call(door.base("bbb") + "/mcpx/notes")[0] == 200 and came[-1][1] == "Bearer tb"
n = len(came)
for bad in [door.base("-") + "/mcp?chat=bbb",  # the services' address, for a chat's tools
            door.base("-") + "/event", door.base("aaa") + "/event", door.base("aaa") + "/llm/one/o",
            door.base("aaa").replace("/aaa", "/bbb") + "/mcp?chat=bbb"]:  # one chat's key, for another chat
    assert call(bad)[0] == 401, bad
assert len(came) == n
assert call(door.base("-") + "/llm/one/o/chat")[0] == 200 and came[-1][1] == "Bearer ta"  # the chat that uses it
assert call(door.base("-") + "/llm/two/o/chat")[0] == 200 and came[-1][1] == "Bearer tb"  # or the newest
big = b"p" * 5_000_000
assert call(door.base("-") + "/llm/one/o/chat", big)[0] == 200 and came[-1][2] == len(big)
# refused before its body is read
s = socket.create_connection(("127.0.0.1", door.http.server_address[1]))
s.sendall(b"POST /nokey/aaa/mcp HTTP/1.1\r\nHost: x\r\nContent-Length: 1000000000\r\n\r\n")
s.settimeout(5)
assert b" 401 " in s.recv(200)
# a call that waits ends with its message
got = []


def waits():
    try:
        got.append(call(door.base("aaa") + "/mcp?hold"))
    except (OSError, http.client.HTTPException) as e:
        got.append(e)


threading.Thread(target=waits, daemon=True).start()
until(lambda: a.calls)
door.end(a)
until(lambda: ended and got)
assert b in door.running and not a.calls
assert call(door.base("aaa") + "/mcp?chat=aaa")[0] == 401
door.running.clear()
# the same from one start to the next; something else on its port: another port, with other keys
at, kept = door.http.server_address, door.since
door.http.shutdown()
door.http.server_close()
again = bh.Door(tmp)
assert not again.moved and (again.base("aaa"), again.since) == (door.base("aaa"), kept)
bh.Door.PORT_WAIT = 0.3
door = bh.Door(tmp)
assert door.moved and door.http.server_address != at and door.key("aaa") != again.key("aaa")
again.http.shutdown()
again.http.server_close()

# ---- Hermes: answers by what it's told, and keeps what it was asked
HERMES = r'''
import json, os, sys, threading, time
open_ = {}
def say(o):
    sys.stdout.write(json.dumps(o) + "\n"); sys.stdout.flush()
def note(m):
    with open(sys.argv[1], "a") as f: f.write(json.dumps([m["method"], m["params"]]) + "\n")
for line in sys.stdin:
    m = json.loads(line); p = m["params"]; note(m); k = m["method"]; sid = p.get("sessionId")
    if k == "session/new":
        say({"id": m["id"], "result": {"sessionId": "new-" + str(m["id"])}})
    elif k == "session/load" and sid.startswith("gone"):
        say({"id": m["id"], "error": {"code": -32603, "message": "Internal error", "data": {"details": "not_found"}}})
    elif k == "session/load" and sid.startswith("busy"):
        say({"id": m["id"], "error": {"code": -32603, "message": "Internal error", "data": {"details": "No such luck: busy"}}})
    elif k == "session/load":
        say({"method": "session/update", "params": {"sessionId": sid, "update": {"sessionUpdate": "user_message_chunk", "content": {"text": json.load(open(sys.argv[1] + "-back")) if os.path.exists(sys.argv[1] + "-back") else "the word is pear"}}}})
        say({"id": m["id"], "result": {}})
    elif k == "session/prompt":
        t = p["prompt"][0]["text"]
        if "slow" in t: open_[sid] = m["id"]; continue
        if "odd" in t:
            say([1]); say({"method": "session/update", "params": 7}); say({"method": "session/update", "params": {"sessionId": sid, "update": "x"}})
            say({"method": "session/update", "params": {"sessionId": sid, "update": {"sessionUpdate": "tool_call", "toolCallId": "u", "title": "web_extract: x", "rawInput": {"urls": {"a": 1}}}}})
            say({"method": "session/update", "params": {"sessionId": sid, "update": {"sessionUpdate": "tool_call", "toolCallId": "v", "title": ["?"]}}})
        say({"method": "session/update", "params": {"sessionId": sid, "update": {"sessionUpdate": "agent_message_chunk", "content": {"text": "fine"}}}})
        say({"id": m["id"], "result": {"stopReason": "end_turn"}})
    elif k == "session/cancel":
        time.sleep(1)
        if sid in open_: say({"id": open_.pop(sid), "result": {"stopReason": "cancelled"}})
    elif "id" in m:
        say({"id": m["id"], "result": {}})
'''
asked = tmp + "/asked"
real = bh.subprocess.Popen
bh.subprocess.Popen = lambda cmd, **kw: real([sys.executable, "-c", HERMES, asked], stdin=kw["stdin"], stdout=kw["stdout"])
acp = bh.Acp(tmp, None)
bh.subprocess.Popen = real
bh.yaml = lambda: types.SimpleNamespace(load=json.load)
pathlib.Path(tmp + "/config.yaml").write_text(json.dumps({"model": {"provider": "openai-codex", "default": "gpt"}, "providers": {"mine": {}}}))
assert bh.default_model(tmp) == "openai-codex:gpt"
sys.stderr = open(os.devnull, "w")
session = tmp + "/session"


def start(text, gone=None, **kw):
    mine, theirs = socket.socketpair()
    j = dict({"chat": "ccc", "token": "tc", "buddy": buddy, "mode": "chat", "home": tmp, "cwd": "/w", "session": session, "text": text,
              "first": "RULES", "servers": [{"name": "phone", "url": buddy + "/mcp?chat=ccc"}], "model": "", "effort": ""}, **kw)
    open(asked, "w").close()
    c = bh.Chat(acp, theirs, j, door)
    if gone:
        c.gone = lambda: gone(c)

    def go():
        with theirs:
            c.run()
    t = threading.Thread(target=go, daemon=True)
    t.start()
    return mine, t


def told():
    return [json.loads(x) for x in open(asked)]


def message(text, **kw):
    mine, t = start(text, **kw)
    out = [json.loads(x) for x in mine.makefile("r")]
    t.join(5)
    assert not door.running and not acp.chats
    return out, told()


def prompt(asks):
    return next(p for m, p in asks if m == "session/prompt")["prompt"][0]["text"]


out, asks = message("hello")
assert out[-1]["subtype"] == "success" and [m for m, _ in asks] == ["session/new", "session/prompt"], asks
heads = {h["name"]: h["value"] for h in asks[0][1]["mcpServers"][0]["headers"]}
assert heads == {bh.TOOLS_HEADER: "chat"} and "RULES" in prompt(asks)
first = open(session).read()
assert first.split(" ")[0] == "chat" and first.split(" ")[2:] == ["-", ""], first

# a model and an effort, then Default again: Hermes is told each time, also by a server that has only the file
_, asks = message("with one", model="custom:buddy-one:m", effort="high")
assert [m for m, _ in asks] == ["session/set_model", "session/set_config_option", "session/prompt"]
assert open(session).read().endswith(" high custom:buddy-one:m")
# (a server that has only the file names the model again once the services' address is another than back then)
acp.open.clear()
_, asks = message("the same address", model="custom:buddy-one:m", effort="high")
assert [m for m, _ in asks] == ["session/load", "session/prompt"], asks
acp.open.clear()
os.utime(session, (door.since - 9, door.since - 9))
_, asks = message("another address", model="custom:buddy-one:m", effort="high")
assert [m for m, _ in asks] == ["session/load", "session/set_model", "session/prompt"], asks
acp.open.clear()
_, asks = message("default")
assert [m for m, _ in asks] == ["session/load", "session/set_model", "session/set_config_option", "session/prompt"], asks
assert asks[1][1]["modelId"] == "openai-codex:gpt" and asks[2][1]["value"] == "default"
assert [m for m, _ in message("default still")[1]] == ["session/prompt"]
# no default to name: the conversation goes on in a new session
message("with one", model="custom:buddy-one:m")
pathlib.Path(tmp + "/config.yaml").write_text("{}")
_, asks = message("default")
assert [m for m, _ in asks] == ["session/load", "session/new", "session/prompt"] and "the word is pear" in prompt(asks)

# lines it doesn't understand
out, _ = message("odd")
assert out[-1]["subtype"] == "success" and any("fine" in json.dumps(o) for o in out) and not acp.closed, out

# a stopped message, and the next one right behind it
mine, t = start("slow")
until(lambda: any(m == "session/prompt" for m, _ in told()))
mine.close()
began = time.monotonic()
mine2, t2 = start("next")
assert mine2.makefile("r").read().count('"success"') == 1 and time.monotonic() - began > 0.9
t2.join(5)
assert [m for m, _ in told()] == ["session/cancel", "session/prompt"] and not t.is_alive() and not acp.done and not acp.left, told()
# one whose chat is gone before it began isn't sent
mine, t = start("never")
t.join(5)
mine.close()
lock = acp.turns["ccc"]
lock.acquire()
mine, t = start("never")
mine.close()
t.join(5)
lock.release()
assert not t.is_alive() and not told()

# Linux tools switched, when the conversation can't be read now: an error, and it's still the chat's
pathlib.Path(session).write_text("chat busy-12345678 - ")
out, asks = message("switched", mode="dev")
assert out[-1]["subtype"] == "error" and "busy" in out[-1]["result"] and [m for m, _ in asks] == ["session/load"]
assert open(session).read() == "chat busy-12345678 - "
# Hermes doesn't have the conversation: what Buddy has of it goes along; not in a rule's run
pathlib.Path(session).write_text("chat gone-12345678")
_, asks = message("restored")
assert "the word is plum" in prompt(asks) and prompt(asks).endswith("restored") and open(session + ".old").read().endswith("gone-12345678\n")
pathlib.Path(session).write_text("rule gone-12345678 - ")
assert "plum" not in prompt(message("restored", mode="rule")[1])
# stopped when its new session was made but its first message hadn't gone: the chat keeps the one before
pathlib.Path(session).write_text("dev kept-12345678 - ")
mine, t = start("stopped", gone=lambda c: c.new)
t.join(5)
mine.close()
assert not t.is_alive() and [m for m, _ in told()] == ["session/load", "session/new", "session/cancel"], told()
assert open(session).read() == "dev kept-12345678 - " and "kept-12345678" not in open(session + ".old").read()
assert open(session + ".old").read().splitlines()[-1].startswith("new-") and not os.path.exists(session + ".new")
# incognito: a session of its own kind
_, asks = message("quiet", incognito=True)
assert asks[-2][1]["mcpServers"][0]["headers"][0]["value"] == "chat-private" and open(session).read().startswith("chat-private ")
assert not {"memory", "session_search", "skills", "cronjob"} & {t for k, v in bh.TOOLSETS.items() if k.endswith("-private") for t in v}

# the line before the user's first message: the full Buddy's by default, Buddy Code's from its environment. A
# conversation read back for a new session keeps the user's words alone, whichever of the two it has
assert "RULES\n\n---\n\nUser message from the Buddy bubble:\nfirst" in prompt(message("first", incognito=True, session=tmp + "/m1")[1])
for name, line in (("the Buddy bubble", None), ("Buddy", "User message from Buddy:")):
    other = types.ModuleType("bh2")
    other.__file__ = str(file)
    if line:
        os.environ["BUDDY_MSG_MARK"] = line
    exec(compile(src[:-len("main()")] + "pass", str(file), "exec"), other.__dict__)
    os.environ.pop("BUDDY_MSG_MARK", None)
    assert other.MARK == "\n\n---\n\nUser message from " + name + ":\n"
    pathlib.Path(asked + "-back").write_text(json.dumps("RULES" + other.MARK + "the word is lime"))
    pathlib.Path(session).write_text("dev old-12345678 - ")
    said = prompt(message("goes on")[1])
    assert "User: the word is lime\n\nThe user's new message:\ngoes on" in said and said.count("RULES") == 1, said

# attached files, with Linux tools off and on
for n, t in (("1_notes.txt", b"the word is fig"), ("2_long.txt", b"long " * 50000), ("3_x.zip", b"PK\0\1")):
    pathlib.Path(tmp, n).write_bytes(t)
files = [tmp + "/1_notes.txt", tmp + "/2_long.txt", tmp + "/3_x.zip"]
said = prompt(message("look", files=files)[1])
assert "What notes.txt says:]\nthe word is fig" in said and "its start" in said and "x.zip isn't a text" in said and len(said) < 102000
assert "fig" not in prompt(message("look", files=files, mode="dev")[1])

# Hermes ends: whoever waits hears of it
mine, t = start("slow")
until(lambda: any(m == "session/prompt" for m, _ in told()))
acp.p.kill()
assert "Hermes ended" in mine.makefile("r").read() and acp.closed
sys.stderr = sys.__stderr__
print("hermes server: ok")


# ---- buddy-hermes itself, installed in a folder here: its Python runs a stand-in for buddy-hermes.py, which says it
# started and waits to be told to end; nothing is downloaded (curl fails); flock can be made to wait first
box = pathlib.Path(tempfile.mkdtemp())
V = box / "hermes-dir"
(V / "env/bin").mkdir(parents=True)
(V / "env/bin/python").symlink_to(sys.executable)
(box / "bin").mkdir()
shutil.copy(file.with_name("buddy-hermes"), box / "buddy-hermes")
(box / "hermes").symlink_to("buddy-hermes")  # (as ~/.local/bin/hermes)
(box / "buddy-hermes.py").write_text("""import os, sys, time
at = sys.argv[-1] if sys.argv[1] == "--buddy-run" else sys.argv[2]
open(at + ".started", "w").close()
end = time.monotonic() + 40
while not os.path.exists(at + ".end") and time.monotonic() < end:
    time.sleep(0.02)
""")
(box / "bin/curl").write_text("#!/bin/sh\necho asked >> '%s/curl.log'\nexit 1\n" % box)
# (WAIT_FOR="<flock's arguments>=<file>": that call says it is there in <file>.at, and goes on once <file> exists)
(box / "bin/flock").write_text("""#!/bin/sh
if [ -n "$WAIT_FOR" ] && [ "$*" = "${WAIT_FOR%%=*}" ]; then
  : > "${WAIT_FOR#*=}.at"
  while [ ! -e "${WAIT_FOR#*=}" ]; do sleep 0.05; done
fi
exec """ + shutil.which("flock") + ' "$@"\n')
for p in ("curl", "flock"):
    (box / "bin" / p).chmod(0o755)
started = []


def hermes(*args, name="hermes", wait_for=""):
    env = dict(os.environ, BUDDY_HERMES_DIR=str(V), PATH=str(box / "bin") + ":" + os.environ["PATH"], WAIT_FOR=wait_for)
    p = subprocess.Popen(["sh", str(box / name), *map(str, args)], env=env, stdin=subprocess.DEVNULL,
                         stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    started.append(p)
    return p


def is_there(name):
    return (box / name).exists


try:
    # a message under way, and the idle server beside it: the update refuses, and both live
    idle = hermes("--buddy-serve", box / "idle", "hold", name="buddy-hermes")
    run = hermes("--buddy-run", box / "a")
    until(is_there("idle.started"))
    until(is_there("a.started"))
    update = hermes("--buddy-install", "v9", name="buddy-hermes")
    assert "answering a message" in update.communicate(timeout=20)[0] and update.returncode == 1
    assert run.poll() is None and idle.poll() is None and not (box / "curl.log").exists()
    (box / "a.end").touch()
    assert run.wait(10) == 0

    # one that saw no update a moment before, and hasn't come to its Python yet: the same, and it goes on after it
    run = hermes("--buddy-run", box / "b", wait_for="-s 9=%s/go" % box)
    until(is_there("go.at"))
    update = hermes("--buddy-install", "v9", name="buddy-hermes")
    assert "answering a message" in update.communicate(timeout=20)[0]
    (box / "go").touch()
    until(is_there("b.started"))
    assert idle.poll() is None
    # one that begins after the update did, but before its lock
    update = hermes("--buddy-install", "v9", name="buddy-hermes", wait_for="-n -x 7=%s/go2" % box)
    until(is_there("go2.at"))
    second = hermes("--buddy-run", box / "c")
    until(is_there("c.started"))
    (box / "go2").touch()
    assert "answering a message" in update.communicate(timeout=20)[0]
    assert run.poll() is None and second.poll() is None and idle.poll() is None
    for n, p in (("b", run), ("c", second)):
        (box / (n + ".end")).touch()
        assert p.wait(10) == 0

    # no message: the idle server goes, and the update goes on (to a download that fails here)
    update = hermes("--buddy-install", "v9", name="buddy-hermes")
    assert "Couldn't download" in update.communicate(timeout=20)[0] and idle.wait(10) != 0

    # an update cut off: the first start puts the old one back and runs, a second one that also saw it goes on at once
    (V / "old/src").mkdir(parents=True)
    slow = hermes("--buddy-run", box / "e", wait_for="-n -x 9=%s/go3" % box)
    until(is_there("go3.at"))
    first = hermes("--buddy-run", box / "d")
    until(is_there("d.started"))
    assert not (V / "old").exists() and (V / "src").is_dir() and not (box / "e.started").exists()
    (box / "go3").touch()
    until(is_there("e.started"), 2)
    for n, p in (("d", first), ("e", slow)):
        (box / (n + ".end")).touch()
        assert p.wait(10) == 0
finally:
    for p in started:
        if p.poll() is None:
            p.kill()
shutil.rmtree(box)
print("hermes update: ok")
