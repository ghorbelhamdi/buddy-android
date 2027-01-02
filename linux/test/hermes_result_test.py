"""buddy-hermes.py: how a tool's start and end in Hermes's words become Buddy's steps (no Hermes needed)."""
import json
import pathlib
import types

file = pathlib.Path(__file__).resolve().parents[1] / "buddy-hermes.py"
bh = types.ModuleType("bh")
bh.__file__ = str(file)
src = file.read_text().rstrip()
assert src.endswith("main()")
exec(compile(src[:-len("main()")] + "pass", str(file), "exec"), bh.__dict__)


class Sock:
    out = b""

    def sendall(self, b):
        self.out += b


s = Sock()
c = bh.Chat(None, s, {"mode": "dev"}, None)
c.live = True
for u in [
    {"sessionUpdate": "tool_call", "toolCallId": "a", "title": "terminal: ls x", "rawInput": {"command": "ls x"}},
    {"sessionUpdate": "tool_call_update", "toolCallId": "a", "status": "in_progress"},
    {"sessionUpdate": "tool_call_update", "toolCallId": "a", "status": "completed", "rawOutput": json.dumps({"output": "no x", "exit_code": 2})},
    {"sessionUpdate": "tool_call", "toolCallId": "b", "title": "patch: a.txt", "rawInput": {"path": "a.txt", "old_string": "two", "new_string": "2"},
     "content": [{"type": "diff", "path": "a.txt", "oldText": "one\ntwo\n", "newText": "one\n2\n"}]},
    {"sessionUpdate": "tool_call_update", "toolCallId": "b", "status": "completed", "content": [{"type": "content", "content": {"type": "text", "text": "ok"}}]},
    {"sessionUpdate": "tool_call_update", "toolCallId": "never-began", "status": "completed"},
]:
    c.update(u)
got = [json.loads(x) for x in s.out.decode().splitlines()]
assert [g["type"] for g in got] == ["assistant", "buddy_result", "assistant", "buddy_result"], got
assert got[0]["message"]["content"][0]["id"] == "a"
assert got[1]["id"] == "a" and got[1]["failed"] and got[1]["text"] == "no x" and "ms" in got[1]
assert got[2]["message"]["content"][0]["input"] == {"file_path": "a.txt", "old_string": "two", "new_string": "2"}
assert not got[3]["failed"] and got[3]["text"] == "ok" and got[3]["diff"] == "@@ -1,2 +1,2 @@\n one\n-two\n+2", got[3]


# its web tools: the pages it found, the addresses it read
def web(tool, args, text=None, raw=None, status="completed"):
    s.out = b""
    c.seen.discard("w")
    c.update({"sessionUpdate": "tool_call", "toolCallId": "w", "title": tool + ": x", "rawInput": args})
    u = {"sessionUpdate": "tool_call_update", "toolCallId": "w", "status": status}
    if text is not None:
        u["content"] = [{"type": "content", "content": {"type": "text", "text": text}}]
    if raw is not None:
        u["rawOutput"] = raw
    c.update(u)
    a, b = (json.loads(x) for x in s.out.decode().splitlines())
    return a["message"]["content"][0], b


def same(got, want):
    assert got == want, "got %r, want %r" % (got, want)


_, r = web("web_search", {"query": "cats"}, raw=json.dumps({"success": True, "data": {"web": [
    {"url": "https://a.org/", "title": "A", "description": "Of cats.", "position": 1}, {"url": "file:///x", "title": "B"}, "odd"]}}))
same(r["web"], {"n": 3, "pages": [{"u": "https://a.org/", "t": "A", "s": "Of cats."}]})
bullets = "Web results: 12\n• A — B — https://a.org/x\n  Of cats — https://no.org\n• No address\n• Dash — only\n  Words\n• https://b.org — https://b.org"
step, r = web("web_search", {"query": "cats"}, bullets)
same((step["name"], step["input"]), ("WebSearch", {"query": "cats"}))
same(r["text"], bullets)
same(r["web"], {"n": 12, "pages": [{"u": "https://a.org/x", "t": "A — B", "s": "Of cats — https://no.org"}, {"u": "https://b.org", "t": "https://b.org"}]})
# cut by Hermes in the middle of an address: that one isn't an address any more
same(web("web_search", {}, "Web results: 2\n• A — https://a.org\n• B — https://b.or\n... (6000 chars total, truncated)")[1]["web"], {"n": 2, "pages": [{"u": "https://a.org", "t": "A"}]})
same(web("web_search", {}, "Web results: 0")[1]["web"], {"n": 0})
long = "Web results: 10" + "".join("\n• T%d — https://a.org/%d\n  %s" % (i, i, "x" * 1500) for i in range(10))
r = web("web_search", {}, long)[1]
same((len(r["text"]) < 12100, len(r["web"]["pages"]), len(r["web"]["pages"][5]["s"])), (True, 10, 300))
for tool, text in (("web_search", "Nothing to read here"), ("read_file", bullets), ("terminal", bullets)):
    assert "web" not in web(tool, {}, text)[1], tool
assert web("web_search", {}, raw=json.dumps({"success": False, "error": "no key"}))[1] | {"ms": 0} == {
    "type": "buddy_result", "id": "w", "text": "no key", "failed": True, "ms": 0}
two = {"urls": ["https://a.org/x", "https://b.org/y", "ftp://c.org"]}
step, r = web("web_extract", two)
same((step["input"], r["web"], r["failed"], r["text"]), ({"url": "https://a.org/x"}, {"open": ["https://a.org/x", "https://b.org/y"]}, False, ""))
part = "Web extract failed for 1 URL\n- B — https://b.org/y\n  Error: timed out"
r = web("web_extract", two, part)[1]
same((r["failed"], r["text"], r["web"]["bad"]), (False, part, [{"u": "https://b.org/y", "s": "Error: timed out"}]))
r = web("web_extract", two, part.replace("1 URL", "2 URLs") + "\n- https://a.org/x\n  Error: 404")[1]
same((r["failed"], "bad" in r["web"]), (True, False))
same(web("web_extract", {"urls": ["https://a.org"]}, "Web extract failed: no key")[1]["failed"], True)
assert not c.web and not c.began
print("hermes results: ok")
