#!/usr/bin/env python3
"""What buddy-run hands every agent, for tools/prompt-diff.sh: runs a commit's buddy-run with a stand-in for each agent
(as linux/test/run.sh does) and writes down the arguments, the environment and the files each one got.

runs.py <buddy-run> <texts: what AgentTexts wrote for that commit> <fixtures: linux/test/fixtures> <an empty folder> <output>
"""
import concurrent.futures
import glob
import json
import os
import pathlib
import re
import shutil
import subprocess
import sys

TOOLS = """bash cat sed sort paste find rm mv mkdir tail head grep sleep wc pgrep tr readlink ln env date basename dirname cut awk
ls touch chmod cp id rmdir timeout stat xargs sha256sum md5sum diff git cmp flock mktemp uniq ps kill comm tee jq seq""".split()
AGENTS = ["claude", "codex", "opencode", "agy", "grok", "copilot", "pi", "vibe", "muse", "hermes"]
SMALL = "gemma-4-e2b-tpu" # the model with the small window, and a prompt of its own
# What a stand-in writes down: how it was called, and each file it was given by name (a prompt goes to some that way,
# and is gone once they end). It answers as the agent did in a recorded run.
STAND_IN = r"""#!%(bash)s
{
  printf '== %%s\n' "${0##*/}"
  for a in "$@"; do
    printf 'argument: %%s\n' "$a"
    if [ -f "$a" ]; then echo 'which holds:'; cat "$a"; echo; fi
  done
  env | grep -E '^(HOME|OPENCODE|PI_|COPILOT|GROK|VIBE|XDG|CODEX|CLAUDE|ANTHROPIC|MUSE|BUDDY_TOKEN)' | sort
  if [ -n "${OPENCODE_CONFIG_CONTENT:-}" ]; then echo 'instructions:'; cat "$(jq -r '.instructions[0]' <<<"$OPENCODE_CONFIG_CONTENT")"; fi
} >> "$STAND_IN_LOG"
[ "${0##*/}" = hermes ] && printf 'chat abc12345 - ' > "$(jq -r .session "$2")"
[ "${1:-}" = inspect ] || cat "%(answers)s/${0##*/}"
"""


def main():
    script, texts, fixtures, home, output = [os.path.abspath(a) for a in sys.argv[1:6]]
    h = pathlib.Path(home)
    (h / "bin").mkdir(parents=True)
    for t in TOOLS:
        p = shutil.which(t)
        if p:
            (h / "bin" / t).symlink_to(p)
    bash = str(h / "bin/bash")
    # the agents, and what Buddy's server says to tools/list
    answers = h / "answers"
    answers.mkdir()
    local = h / ".local/bin"
    local.mkdir(parents=True)
    code = h / ".local/lib/node_modules/@opencode/cli"
    (code / "bin").mkdir(parents=True)
    (code / "package.json").write_text('{"name":"@opencode/cli","version":"2.3.0"}')
    for a in AGENTS:
        said = sorted(f for f in glob.glob(fixtures + "/" + a + "/text_*.jsonl") if ".expected." not in f)
        (answers / a).write_text(pathlib.Path(said[-1]).read_text() if said else '{"type":"result","subtype":"success","result":"ok"}\n')
        f = code / "bin/opencode" if a == "opencode" else local / a
        f.write_text(STAND_IN % {"bash": bash, "answers": answers})
        f.chmod(0o755)
        if a == "opencode":
            (local / a).symlink_to(f)
    tools = [json.loads(line) for line in pathlib.Path(texts, "tools.json").read_text().splitlines()]
    (answers / "tools").write_text(json.dumps({"jsonrpc": "2.0", "id": 1, "result": {"tools": tools}}))
    curl = h / "bin/curl"
    curl.write_text('#!%s\n[[ "$*" == *tools/list* ]] && cat "%s/tools"\n' % (bash, answers))
    curl.chmod(0o755)
    # what the app puts into Linux before a run
    b = h / ".buddy"
    (b / "providers").mkdir(parents=True)
    (b / "work").mkdir()
    for f in ("system-prompt.md", "lite-prompt.md", "small-prompt.md", "browser-prompt.md", "lite-install.md", "screen-prompt.md", "GUIDE.md"):
        if os.path.exists(texts + "/" + f):
            shutil.copy(texts + "/" + f, b / f)
    (b / "browser-on").touch()
    (b / "permissions.md").write_text("Apps the user set to Trust:\n- Notes (com.example.notes)\n")
    (b / "work/AGENTS.md").write_text("The user's own lines.\n")
    # Buddy's memory skill as it comes, switched off: nothing may be said of it
    memory = h / ".agents/skills/memory"
    memory.mkdir(parents=True)
    shutil.copy(pathlib.Path(__file__).resolve().parents[2] / "linux/memory/SKILL.md", memory / "SKILL.md.off")
    (b / "muse-models").write_text("muse-spark-1.3\n")
    (b / "mcp-servers.json").write_text('[{"name":"notes","tools":["find"],"sigs":"find(text)"}]')
    (b / "providers/onphone.json").write_text(json.dumps({"name": "This phone", "anthropic": "", "openai": "x", "local": True,
                                                         "models": {m: {"name": m, "window": 4096 if m == SMALL else 49152}
                                                                    for m in ("qwen4-35b-a3b", "another", SMALL)}}))

    # each agent in an ordinary chat, one with Linux tools and a notification rule's run, the first message and the next;
    # a project's folder; the lite chats
    cases = [(a + dev, a, dev, "", "", "") for a in AGENTS for dev in ("0", "1", "rule")]
    cases += [("project-" + a, a, "1", "", "", "games/maze") for a in ("claude", "codex", "hermes")]
    cases += [("lite-%s-%s" % (m[:4], dev), "opencode", dev, "@onphone/" + m, "lite", "") for m in ("qwen4-35b-a3b", "another")
              for dev in ("0", "1", "rule")]
    cases += [("small-" + dev, "opencode", dev, "@onphone/" + SMALL, "lite", "") for dev in ("0", "1", "rule")]

    def run(case):
        chat, agent, dev, model, lite, folder = case
        log = h / ("log-" + chat)
        s = b / "sessions" / chat
        s.mkdir(parents=True)
        (s / "update-code").write_text("abc123abc123")
        for text in ("the first message", "the next one"):
            with open(log, "a") as f:
                f.write("\n#### %s, Linux tools %s: %s\n" % (chat, dev, text))
            subprocess.run([bash, script, "test", "ask", chat, agent, dev, text, model, "", "", "", lite, folder],
                           env={"HOME": home, "STAND_IN_LOG": str(log), "BUDDY_TEST_EVENTS": str(h / ("events-" + chat)), "LANG": "C.UTF-8",
                                "PATH": str(h / "bin"), "TMPDIR": os.environ.get("TMPDIR", "/tmp")},
                           stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=120)
        out = [log.read_text(errors="replace")]
        # the settings it wrote for the agent stay in the chat's folder
        for f in sorted(s.rglob("*")):
            name = str(f.relative_to(s))
            if f.is_symlink():
                out.append("-- %s -> %s" % (name, os.readlink(f)))
            elif f.is_file() and not re.search(r"(^|/)(pid|pid\.lock|update-code|screen-told-\w+)$|\.log$|-last\.jsonl$", name):
                out.append("-- %s\n%s" % (name, f.read_text(errors="replace")))
        return "\n".join(out)

    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        said = "\n".join(pool.map(run, cases))
    said = re.sub(r"buddy-([\w-]+)-\d{9,}", r"buddy-\1-<now>", said.replace(home, "~"))
    pathlib.Path(output).write_text(said)


main()
