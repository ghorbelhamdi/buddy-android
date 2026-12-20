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
print("hermes results: ok")
