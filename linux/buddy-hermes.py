# Runs Hermes for Buddy's chats (started by linux/buddy-hermes, with Hermes's own Python).
#
# Hermes does its work in a background process per settings folder (HERMES_HOME), and takes a chat's tools from the
# program that shows it: over ACP (its protocol for editors) each session brings its own MCP servers. That is what a
# Buddy chat needs, as each has its own phone address.
#
# Starting Hermes's ACP program takes many seconds, so one is kept for a few minutes: "--buddy-serve" runs it and waits
# for messages on a socket in the settings folder. Buddy starts and holds that server (HermesServer.java): what a
# message's own run starts ends with it, as its proot ends everything in it. A chat's message ("--buddy-run", started by buddy-run) connects,
# hands over its job and writes what comes back as Claude Code stream lines. When its connection ends early (Stop, or
# Android ended it), the server has Hermes cancel the work, which happens in Hermes's background process.
#
# Buddy gives each message a token of its own, which ends with it, while Hermes keeps the addresses and keys it was
# given. So Hermes gets addresses of this server (Door), which passes its requests on to Buddy with the token of the
# message being answered, and refuses them when there's none. A chat's address has a key of its own, good for that chat's
# tools only; the services' address, which all chats share, is good for models only.
#
# A session keeps the tools it was made with, which is how a chat gets only what it may use (the ACP program has no
# option for it, so the creation request it sends gets the list added here; see acp_program):
#   dev   Linux tools on: everything Hermes has
#   chat  a normal chat: the phone, Buddy's MCP servers, web search, memory
#   rule  a rule's run: the phone (and Hermes's to-do list, as a list can't be empty)
# An incognito chat's are the "-private" ones: without Hermes's memory (which isn't read either), its earlier
# conversations, skills and scheduled jobs, which would keep something of the chat.
# Buddy's chats have a settings folder of their own, so they and a Hermes in the terminal don't get in each other's
# way; the sign-ins, memory, skills and settings in it are the user's (~/.hermes).
import base64
import contextlib
import difflib
import fcntl
import hmac
import http.client
import http.server
import io
import json
import mimetypes
import os
import re
import secrets
import shutil
import signal
import socket
import subprocess
import sys
import threading
import time
import urllib.parse

DIR = os.environ.get("BUDDY_HERMES_DIR", "/root/.local/share/buddy-hermes")
OWN = os.path.expanduser("~/.hermes")
TOOLSETS = {"chat": ["web", "memory", "session_search", "todo", "image_gen"], "rule": ["todo"],
            "chat-private": ["web", "todo", "image_gen"], "rule-private": ["todo"],
            "dev-private": ["terminal", "file", "code_execution", "web", "todo", "delegation", "image_gen"]}
# tools Buddy's chats don't need (pictures go to the model itself), whose checks hold up Hermes's start
UNUSED = ["vision", "video", "video_gen", "x_search", "computer_use", "tts", "browser"]


def idle():
    """Seconds the server waits for another message: Hermes takes about 600 MB meanwhile, and long to start."""
    try:
        with open("/proc/meminfo") as f:
            return 1200 if int(f.readline().split()[1]) > 9_000_000 else 300
    except (OSError, ValueError, IndexError):
        return 300


IDLE = idle()
LINKS = ("auth.json", ".env", ".anthropic_oauth.json", "SOUL.md", "memories", "skills")


def yaml():
    from ruamel.yaml import YAML
    y = YAML(typ="safe", pure=True)
    y.default_flow_style = False
    return y


def own_config():
    try:
        with open(OWN + "/config.yaml") as f:
            c = yaml().load(f)
        return c if isinstance(c, dict) else {}
    except Exception:  # (a file it can't read, or YAML it can't parse: see config_problem, which says so)
        return {}


def config_problem():
    """Why Hermes's own settings file can't be read, in words for the chat, or None. A YAML error there (ruamel's
    isn't a ValueError) took down every Hermes chat with only "Hermes didn't start"."""
    try:
        with open(OWN + "/config.yaml") as f:
            yaml().load(f)
    except OSError:
        return None
    except Exception as e:
        first = str(e).strip().splitlines()
        return ("its settings file ~/.hermes/config.yaml can't be read (%s). Fix it in Buddy's terminal, or remove it "
                "and Hermes makes a new one." % (first[0] if first else type(e).__name__))
    return None


def section(c, name):
    if not isinstance(c.get(name), dict):
        c[name] = {}
    return c[name]


def signed_in():
    """The providers the user signed Hermes in to, the last one first."""
    try:
        with open(OWN + "/auth.json") as f:
            a = json.load(f)
    except (OSError, ValueError):
        return []
    pool = a.get("credential_pool") or {}
    have = [p for p, rows in pool.items() if not p.startswith("custom:") and any(x.get("source") != "claude_code" for x in rows or [])]
    last = a.get("active_provider")
    return sorted(have, key=lambda p: p != last)


def first_model():
    """(provider, model) to use when the user named none: the first one Buddy lists for the provider signed in last."""
    have = signed_in()
    try:
        with open(os.path.dirname(OWN) + "/.buddy/hermes-models") as f:
            rows = [x[0].partition("/") for x in json.load(f)]
    except (OSError, ValueError, IndexError, AttributeError):
        return None
    for p in have:
        for provider, _, model in rows:
            if provider == p:
                return provider, model
    return None


def keep_login(mine, real):
    """A sign-in Hermes refreshed here replaced the link with a file: it goes back to the user's folder, if newer."""
    if os.path.isfile(mine) and not os.path.islink(mine):
        if not os.path.exists(real) or os.path.getmtime(mine) > os.path.getmtime(real):
            os.replace(mine, real)
        else:
            os.remove(mine)


def home(h, providers=None):
    """Makes Buddy's settings folder from the user's. One at a time: the server and a look at the models both do it."""
    os.makedirs(OWN, mode=0o700, exist_ok=True)
    os.makedirs(h, mode=0o700, exist_ok=True)
    with open(h + "/buddy.settings.lock", "w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        make_home(h, providers)


def make_home(h, providers):
    for d in ("memories", "skills"):
        os.makedirs(OWN + "/" + d, exist_ok=True)
    for n in LINKS:
        mine, real = h + "/" + n, OWN + "/" + n
        if n in ("auth.json", ".env", ".anthropic_oauth.json"):
            keep_login(mine, real)
        if os.path.exists(real) and not os.path.islink(mine):
            if os.path.isdir(mine):
                shutil.rmtree(mine)
            elif os.path.lexists(mine):
                os.remove(mine)
            os.symlink(real, mine)
    c = own_config()
    if providers is None:  # (the services of the last message stay)
        try:
            with open(h + "/config.yaml") as f:
                providers = {k: v for k, v in (yaml().load(f).get("providers") or {}).items() if k.startswith("buddy-")}
        except (OSError, ValueError, AttributeError):
            providers = {}
    # the phone's tools named to the model, not behind a search
    section(section(c, "tools"), "tool_search")["enabled"] = "off"
    section(c, "gateway")["unmanaged_idle_exit_seconds"] = IDLE
    section(c, "approvals")["timeout"] = 600
    # (a background process made for chats only: no task board, no update checks)
    section(c, "kanban")["dispatch_in_gateway"] = False
    section(c, "updates")["check"] = False
    # (never Claude Code's or Codex's own sign-in: renewing it here could sign them out)
    section(c, "auth")["adopt_external_logins"] = False
    a = section(c, "agent")
    a["disabled_toolsets"] = sorted(set(a.get("disabled_toolsets") or []) | set(UNUSED))
    m = section(c, "model")
    if not m.get("default"):  # what side jobs and a chat on Default use: a plan Hermes is signed in to, if any
        mine = first_model()
        if mine:
            m["provider"], m["default"] = mine
    if providers:  # (the services saved in Buddy, through its relay)
        section(c, "providers").update(providers)
        if not m.get("default") and not signed_in():
            n, one = next(iter(providers.items()))
            m["provider"], m["default"] = n, one.get("default_model") or next(iter(one.get("models") or {"": 0}))
    new = h + "/config.yaml.new"
    with open(new, "w") as f:
        os.chmod(new, 0o600)
        yaml().dump(c, f)
    try:
        same = open(new).read() == open(h + "/config.yaml").read()
    except OSError:
        same = False
    if same:
        os.remove(new)
    else:
        os.replace(new, h + "/config.yaml")


TOOLS_HEADER, MODEL_HEADER = "X-Buddy-Tools", "X-Buddy-Model"


def default_model(h):
    """The model of a chat on Default, as Hermes's "provider:model", or None when its settings don't name both."""
    try:
        with open(h + "/config.yaml") as f:
            c = yaml().load(f)
        m = c["model"]
        provider, model = str(m.get("provider") or ""), str(m.get("default") or "")
        if provider in ("", "auto") or not model:
            return None
        return ("custom:" if provider in (c.get("providers") or {}) else "") + provider + ":" + model
    except (OSError, ValueError, KeyError, TypeError, AttributeError):
        return None


UNFIT = 78  # the exit status of a Hermes that Buddy's chats can't use
UNFIT_SAYS = "This version of Hermes doesn't work with this version of Buddy."


def check():
    """Can Buddy's chats use this Hermes? (asked when it is installed, before the one there before goes)"""
    import inspect

    import hermes_cli.gateway_chat as g
    from acp_adapter.gateway_server import GatewayACPAgent
    from gateway.session_policy import CREATE_FIELDS
    g.env_launch_flags
    src = inspect.getsource(GatewayACPAgent.new_session)
    # (never a chat with more tools than it may have: a Hermes that makes its sessions another way doesn't start)
    return "env_launch_flags()" in src and "**flags" in src and {"toolsets", "yolo", "model", "provider", "ignore_rules"} <= set(CREATE_FIELDS)


def fit():
    try:
        if check():
            return
    except (ImportError, AttributeError, OSError, TypeError) as e:
        sys.stderr.write(repr(e) + "\n")
    sys.stderr.write(UNFIT_SAYS + "\n")
    sys.exit(UNFIT)


def acp_program():
    """Hermes's ACP program, whose new sessions get the tools their chat may use, and its model. Both come with the
    phone's address, as headers of it (an editor has no other place for them), taken out here."""
    fit()
    import contextvars

    import hermes_cli.gateway_chat as g
    from acp_adapter.gateway_server import GatewayACPAgent
    new, flags, made = GatewayACPAgent.new_session, g.env_launch_flags, contextvars.ContextVar("made")

    def launch_flags():
        return dict(flags(), **made.get())

    async def new_session(self, cwd, mcp_servers=None, **kwargs):
        found = {}
        for s in mcp_servers or []:
            for h in list(getattr(s, "headers", None) or []):
                if h.name in (TOOLS_HEADER, MODEL_HEADER):
                    found[h.name] = h.value
                    s.headers.remove(h)
        mode = found.get(TOOLS_HEADER)
        if mode != "dev" and mode not in TOOLSETS:
            raise ValueError("a session without its tools")
        with_ = {"toolsets": TOOLSETS[mode]} if mode in TOOLSETS else {}
        if mode.startswith("dev"):
            with_["yolo"] = True
        if mode.endswith("-private"):  # (its memory files stay out of the prompt, and nothing is added to them)
            with_["ignore_rules"] = True
        if found.get(MODEL_HEADER):
            from hermes_cli.models import parse_model_input
            provider, model = parse_model_input(found[MODEL_HEADER], "")
            with_.update({"model": model}, **({"provider": provider} if provider else {}))
        made.set(with_)
        return await new(self, cwd, mcp_servers, **kwargs)

    g.env_launch_flags = launch_flags
    GatewayACPAgent.new_session = new_session
    from hermes_cli.main import main as hermes
    sys.argv = ["hermes", "acp"]
    hermes()


class Acp:
    def __init__(self, h, log):
        self.p = subprocess.Popen([sys.executable, "-I", os.path.abspath(__file__), "--buddy-acp"], stdin=subprocess.PIPE,
                                  stdout=subprocess.PIPE, stderr=log, env=dict(os.environ, HERMES_HOME=h))
        self.n = 0
        self.lock = threading.Lock()
        self.cond = threading.Condition()
        self.done = {}
        self.closed = False
        self.chats = {}  # session id -> what takes its updates and questions
        self.open = {}  # session id -> how it was opened here last (servers, folder, model, effort)
        self.turns = {}  # Buddy's chat -> held while a message of it is answered, or a stopped one is being cancelled
        self.left = set()  # questions nobody waits for any more
        threading.Thread(target=self.read, daemon=True).start()

    def send(self, o):
        with self.lock:
            self.p.stdin.write((json.dumps(dict(o, jsonrpc="2.0")) + "\n").encode())
            self.p.stdin.flush()

    def read(self):
        try:
            for line in self.p.stdout:
                try:
                    m = json.loads(line)
                    if isinstance(m, dict):
                        self.take(m)
                except OSError:
                    raise
                except Exception as e:  # (one line it didn't expect: the other chats go on)
                    sys.stderr.write("buddy: a line of Hermes's wasn't understood: %r\n" % e)
        except OSError:
            pass  # (it ended)
        finally:
            with self.cond:
                self.closed = True
                self.cond.notify_all()

    def take(self, m):
        p = m.get("params") or {}
        chat = self.chats.get(p.get("sessionId")) if isinstance(p, dict) else None
        if "method" in m and "id" in m:
            if m["method"] == "session/request_permission":
                answer = {"outcome": {"outcome": "cancelled"}}
                try:
                    if chat:
                        answer = chat.allow(p)
                finally:
                    self.send({"id": m["id"], "result": answer})
            else:
                self.send({"id": m["id"], "error": {"code": -32601, "message": "Method not found"}})
        elif m.get("method") == "session/update":
            if chat:
                chat.update(p.get("update") or {})
        elif "id" in m:
            with self.cond:
                if m["id"] in self.left:
                    self.left.discard(m["id"])
                else:
                    self.done[m["id"]] = m
                    self.cond.notify_all()

    def settle(self, i, timeout):
        """Waits for the end of a question whose chat is gone. Returns whether it came."""
        end = time.monotonic() + timeout
        with self.cond:
            while i not in self.done and not self.closed and time.monotonic() < end:
                self.cond.wait(0.5)
            if self.done.pop(i, None) is None:
                self.left.add(i)
                return False
        return True

    def ask(self, method, params, timeout=None, gone=lambda: False, sent=None):
        if gone():
            raise Gone(None)
        with self.cond:
            self.n += 1
            i = self.n
        self.send({"id": i, "method": method, "params": params})
        if sent:
            sent()
        end = None if timeout is None else time.monotonic() + timeout
        with self.cond:
            while i not in self.done:
                if self.closed:
                    with contextlib.suppress(subprocess.TimeoutExpired):
                        if self.p.wait(5) == UNFIT:
                            raise RuntimeError(UNFIT_SAYS)
                    raise RuntimeError("Hermes ended before it answered.")
                if gone():
                    raise Gone(i)
                if end is not None and time.monotonic() > end:
                    self.left.add(i)
                    raise RuntimeError("Hermes didn't answer in time (" + method + ").")
                self.cond.wait(0.5)
            m = self.done.pop(i)
        if "error" in m:
            e = m["error"]
            d = e.get("data")
            more = d if isinstance(d, str) else (d.get("details") or d.get("message") or "") if isinstance(d, dict) else ""
            raise RuntimeError((str(e.get("message") or "error") + (": " + str(more) if more else "")).strip())
        return m.get("result") or {}


class Gone(Exception):
    """The chat's side of the connection ended before the answer did. Its argument: the question still open, if any."""


# What stands between Buddy's instructions and the user's own first message, as the app words it (as in buddy-run); a
# conversation read back can have either app's
MARK = "\n\n---\n\n" + (os.environ.get("BUDDY_MSG_MARK") or "User message from the Buddy bubble:") + "\n"
MARKS = re.compile("\n\n---\n\nUser message from (?:the Buddy bubble|Buddy):\n")
NAMES = {"terminal": "Bash", "process_manage": "Bash", "execute_code": "Bash", "read_file": "Read", "write_file": "Edit", "patch": "Edit",
         "search_files": "Grep", "web_search": "WebSearch", "web_extract": "WebFetch", "delegate_task": "Task"}


def clip(t):
    return t[:3000] + "\n…\n" + t[-9000:] if len(t) > 12000 else t


def address(u):
    return isinstance(u, str) and len(u) <= 2000 and re.match(r"https?://\S", u, re.I) is not None


def found(raw, text):
    """The pages of a web search, as buddy-run's found gives them: from its JSON, else from the bullets Hermes makes of it
    ("Web results: 12", then for ten of them "• title — address" and a line with a few words). {}: not to be read."""
    o = raw
    if isinstance(raw, str):
        try:
            o = json.loads(raw)
        except ValueError:
            pass
    d = o.get("data") if isinstance(o, dict) else None
    web = d.get("web") if isinstance(d, dict) else o.get("web") if isinstance(o, dict) else None
    if isinstance(web, list):
        n = len(web)
        web = [(x.get("url"), x.get("title"), x.get("description")) for x in web if isinstance(x, dict)]
    else:
        lines = text.split("\n")
        m = re.match(r"Web results: (\d+)$", lines[0].strip())
        if not m:
            return {}
        n, web = int(m.group(1)), []
        cut = re.match(r"\.\.\. \(\d+ chars total, truncated\)$", lines[-1])
        if cut:
            lines.pop()
        for k, line in enumerate(lines[1:], 1):
            if line.startswith("• ") and len(web) < min(n, 10):
                title, _, url = line[2:].rpartition(" — ")  # (a title can have a dash of its own)
                url = url.strip()
                if not address(url):
                    title, url = line[2:], None
                if cut and k == len(lines) - 1:  # (cut off here: this address may be a part of one)
                    url = None
                web.append([url, title.strip(), None])
            elif web and web[-1][2] is None and line.startswith("  "):
                web[-1][2] = line.strip()
    if not n:
        return {"n": 0}
    pages = []
    for url, title, words in web:
        if address(url):
            p = {"u": url, "t": title, "s": words}
            pages.append({k: v if k == "u" else v[:300] for k, v in p.items() if isinstance(v, str) and v})
    return {"n": n, "pages": pages[:30]} if pages else {}


def unread(text, urls):
    """Of the addresses web_extract was to read, those Hermes says it couldn't ("- title — address", then "  Error: …")."""
    bad = []
    if not re.match(r"Web extract failed for \d+ ", text):
        return bad
    lines = text.split("\n")
    for k, line in enumerate(lines):
        u = next((u for u in urls if line == "- " + u or line.startswith("- ") and line.endswith(" — " + u)), None)
        if u and all(b["u"] != u for b in bad):
            why = lines[k + 1].strip() if k + 1 < len(lines) and lines[k + 1].startswith("  ") else ""
            bad.append({"u": u, "s": why[:300]} if why else {"u": u})
    return bad


def result(u, tool="", urls=()):
    """How a tool ended, as buddy-run's other agents say it (see WORK there). Hermes's tools answer in JSON. tool: which
    one it was, in Hermes's words; urls: the addresses it was to read."""
    text, diff = [], ""
    for c in u.get("content") or []:
        if c.get("type") == "diff":
            old, new = c.get("oldText") or "", c.get("newText") or ""
            d = list(difflib.unified_diff(old.splitlines(), new.splitlines(), lineterm="", n=3))[2:]
            diff += ("\n" if diff else "") + "\n".join(d)
        elif isinstance(c.get("content"), dict):
            text.append(str(c["content"].get("text") or ""))
    raw = u.get("rawOutput")
    failed = u.get("status") == "failed"
    o = raw
    if isinstance(raw, str):
        try:
            o = json.loads(raw)
        except ValueError:
            pass
    if isinstance(o, dict):
        code = o.get("exit_code")
        failed = failed or bool(o.get("error")) or o.get("success") is False or code not in (None, 0)
        said = o.get("output") if isinstance(o.get("output"), str) else o.get("error") if isinstance(o.get("error"), str) else None
        if said is not None:
            text = [said]
        if not diff and isinstance(o.get("diff"), str):
            diff = o["diff"]
    elif not text and isinstance(raw, str):
        text = [raw]
    text, web = "\n".join(x for x in text if x), {}
    if tool == "web_search" and not failed:
        web = found(raw, text)  # (from all of it: clip can cut a page in two)
    elif tool == "web_extract" and urls:
        web["open"] = list(urls)
        bad = unread(text, urls)
        # (it ends well also when nothing could be read)
        failed = failed or text.startswith("Web extract failed: ") or len(bad) == len(set(urls))
        if bad and not failed:
            web["bad"] = bad
    r = {"type": "buddy_result", "id": u.get("toolCallId"), "text": clip(text), "failed": failed}
    if diff:
        r["diff"] = clip(diff)
    if web:
        r["web"] = web
    return r


def addresses(u):
    """What web_extract was asked to read: all of its addresses (the chat's step shows the first)."""
    i = u.get("rawInput")
    i = i if isinstance(i, dict) else {}
    urls = i.get("urls")
    urls = [i.get("url")] + (urls if isinstance(urls, list) else [urls])
    return list(dict.fromkeys(x.strip() for x in urls if isinstance(x, str) and address(x.strip())))[:30]


def step(u):
    """A tool's start as Claude Code says it: name and input. Hermes's title is "<tool>: <preview>"."""
    title = u.get("title") or ""
    t, _, preview = title.partition(":")
    t, preview = t.strip(), preview.strip()
    i = u.get("rawInput")
    i = i if isinstance(i, dict) else {}
    # an MCP server a session brought gets a name of its own there: mcp__editor_<name>_<hash>__<tool>
    m = re.match(r"mcp__editor_(.+)_[0-9a-f]{6,}__(.+)$", t)
    if m:
        return "mcp__" + m.group(1) + "__" + m.group(2), i
    if t.startswith("mcp__"):
        return t, i
    n = NAMES.get(t, t or "Tool")
    if n == "Bash":
        # (execute_code runs a Python script of its own: its first line that does something)
        code = [x.strip() for x in str(i.get("code") or "").splitlines()]
        code = [x for x in code if x and not re.match(r"(#|import |from \S+ import )", x)]
        i = {"command": i.get("command") or ("python: " + (code[0][:120] if code else preview or "script") if t == "execute_code" else preview)}
    elif n == "Read":
        i = {"file_path": i.get("path") or i.get("file_path") or preview}
    elif n == "Edit":
        # (what changes, for the chat's live window: see Work.java)
        more = {"old_string": i.get("old_string"), "new_string": i.get("new_string"), "content": i.get("content"), "diff": i.get("patch")}
        i = {"file_path": i.get("path") or i.get("file_path") or preview}
        i.update({k: clip(v) for k, v in more.items() if isinstance(v, str)})
    elif n == "Grep":
        i = {"pattern": i.get("pattern") or i.get("query") or preview, "path": i.get("path") or ""}
    elif n == "WebSearch":
        i = {"query": i.get("query") or preview}
    elif n == "WebFetch":
        urls = i.get("urls")
        i = {"url": i.get("url") or (urls[0] if isinstance(urls, list) and urls else urls if isinstance(urls, str) and urls else preview)}
    return n, i


class Body:
    """A request's body as it comes in, for passing it on: model requests carry a chat's pictures, tens of MB."""

    def __init__(self, f, size):
        self.f, self.size = f, size

    def read(self, n=-1):
        b = self.f.read(self.size if n < 0 else min(n, self.size)) if self.size else b""
        if self.size and not b:
            raise ConnectionAbortedError("the request was cut short")
        self.size -= len(b)
        return b


class Run:
    """A message being answered, as the door knows it."""

    def __init__(self, j):
        self.chat, self.token, self.buddy = j["chat"], j["token"], j["buddy"]
        m = re.match(r"custom:buddy-([a-z0-9-]+):", j.get("model") or "")
        self.service = m.group(1) if m else None
        self.calls = set()  # the connections to Buddy of its tool calls
        self.over = False


class Door:
    """Hermes's way to Buddy: /<key>/<chat>/<path at Buddy> for a chat's phone and MCP servers, /<key>/-/<path> for
    the services saved in Buddy. Each chat's key is its own, so one chat's address never opens another's phone tools.
    Between messages nothing gets through. Only Hermes's ping, by which it sees every 3 minutes that a server is still
    there, is answered, here: refused, it takes the server for lost and fails the chat's next messages (issue #225).
    The port and the keys stay the same from one start to the next, as Hermes's sessions keep them. When something else
    has the port by then, both are new (moved), and nothing may go on using the old address: see since."""
    PORT_WAIT = 5  # seconds for the server before this one to let go of the port
    PING_MAX = 2000  # bytes: a request that may be a ping, read to see if it is one

    def __init__(self, h):
        self.running = []  # the messages being answered (Run), the newest last
        door = self
        self.moved = False
        try:
            port, self.secret = open(h + "/buddy.door").read().split()
        except (OSError, ValueError):
            port = "0"

        class Handler(http.server.BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"
            timeout = 30  # (for saying what it wants: longer once its key is known, see handle)

            def log_message(self, *_):
                pass

            def pass_on(self):
                door.handle(self)

            do_GET = do_POST = do_DELETE = do_PUT = pass_on

        class Server(http.server.ThreadingHTTPServer):
            daemon_threads = True

            def verify_request(self, *_):
                return threading.active_count() < 300

        self.http, end = None, time.monotonic() + self.PORT_WAIT
        while port != "0" and not self.http:
            try:
                self.http = Server(("127.0.0.1", int(port)), Handler)
            except OSError:
                if time.monotonic() > end:
                    self.moved = True
                    break
                time.sleep(0.2)
        if not self.http:
            self.http, self.secret = Server(("127.0.0.1", 0), Handler), secrets.token_hex(24)
            with open(h + "/buddy.door", "w") as f:
                os.chmod(h + "/buddy.door", 0o600)
                f.write("%d %s" % (self.http.server_address[1], self.secret))
        self.since = os.path.getmtime(h + "/buddy.door")  # when this address was made
        threading.Thread(target=self.http.serve_forever, daemon=True).start()

    def key(self, chat):
        return hmac.new(self.secret.encode(), chat.encode("utf-8", "replace"), "sha256").hexdigest()[:48]

    def base(self, chat):
        """The address that stands for Buddy's in what Hermes is given: a chat's, or "-" for the services."""
        return "http://127.0.0.1:%d/%s/%s" % (self.http.server_address[1], self.key(chat), chat)

    def whose(self, path):
        """The message a request belongs to, None when it may not pass, and its path at Buddy, "" with a wrong key."""
        parts = path.split("/", 3)  # "", key, chat or "-", path
        if len(parts) != 4 or not secrets.compare_digest(parts[1].encode("utf-8", "replace"), self.key(parts[2]).encode()):
            return None, ""
        chat, to = parts[2:]
        runs = self.running[::-1]
        if chat == "-":  # (no chat is named: one that uses this service, or else the newest)
            service = to.split("/")[1] if to.startswith("llm/") else None
            run = None if service is None else next((x for x in runs if x.service == service), runs[0] if runs else None)
        elif to.startswith(("mcp?", "mcpx/")):
            run = next((x for x in runs if x.chat == chat), None)
        else:
            run = None
        return run, "/" + to

    def end(self, run):
        """Its message is over: what it still asks Buddy ends too, and with that a card it waits on."""
        run.over = True
        self.running.remove(run)
        for s in list(run.calls):
            with contextlib.suppress(OSError):
                s.shutdown(socket.SHUT_RDWR)

    @staticmethod
    def pong(body):
        """The answer to a ping, or None when it's something else."""
        try:
            q = json.loads(body)
        except (ValueError, RecursionError):
            return None
        if not isinstance(q, dict) or q.get("method") != "ping" or type(q.get("id")) not in (int, str):
            return None
        return json.dumps({"jsonrpc": "2.0", "id": q["id"], "result": {}}).encode()

    def handle(self, r):
        r.close_connection = True
        run, path = self.whose(r.path)
        try:
            size = max(0, int(r.headers.get("Content-Length") or 0))
        except ValueError:
            run, path = None, ""
        body = r.rfile
        # (also while a message is answered: a server that doesn't know pings would have Hermes list its tools instead
        # from then on, which is refused between messages)
        if r.command == "POST" and path.startswith(("/mcp?", "/mcpx/")) and 0 < size <= self.PING_MAX \
                and r.path.split("/", 3)[2] != "-":
            try:
                start = r.rfile.read(size)
            except OSError:
                return
            pong = self.pong(start)
            if pong:
                with contextlib.suppress(OSError):
                    r.send_response(200)
                    r.send_header("Content-Type", "application/json")
                    r.send_header("Content-Length", str(len(pong)))
                    r.send_header("Connection", "close")
                    r.end_headers()
                    r.wfile.write(pong)
                return
            body = io.BytesIO(start)
        if not run:  # (a longer body isn't read)
            r.send_response(401)
            r.send_header("Content-Length", "0")
            r.send_header("Connection", "close")
            r.end_headers()
            return
        r.connection.settimeout(600)
        head = {k: v for k, v in r.headers.items() if k.lower() not in
                ("host", "connection", "authorization", "x-api-key", "content-length", "transfer-encoding", "accept-encoding")}
        head["Authorization"] = "Bearer " + run.token
        head["Content-Length"] = str(size)
        to = urllib.parse.urlsplit(run.buddy)
        c = http.client.HTTPConnection(to.hostname, to.port, timeout=1800)
        s = None
        try:
            c.connect()
            if not path.startswith("/llm/"):
                s = c.sock
                run.calls.add(s)
                if run.over:
                    return
            try:
                c.request(r.command, path, Body(body, size), head)
            except (BrokenPipeError, ConnectionResetError):
                pass  # (Buddy answered before it had all of it: the answer says why)
            a = c.getresponse()
            r.send_response(a.status)
            for k, v in a.getheaders():
                if k.lower() not in ("connection", "transfer-encoding", "keep-alive", "date", "server"):
                    r.send_header(k, v)
            r.send_header("Connection", "close")
            r.end_headers()
            while True:
                b = a.read1(65536)
                if not b:
                    break
                r.wfile.write(b)
                r.wfile.flush()
        except (OSError, http.client.HTTPException):
            pass  # (either side went)
        finally:
            run.calls.discard(s)
            c.close()


def ask_buddy(j, method, path):
    """A question to Buddy itself, with the message's token. Its answer, or "" when there's none."""
    to = urllib.parse.urlsplit(j["buddy"])
    c = http.client.HTTPConnection(to.hostname, to.port, timeout=15)
    try:
        c.request(method, path, headers={"Authorization": "Bearer " + j["token"], "Content-Length": "0"})
        a = c.getresponse()
        return a.read().decode("utf-8", "replace") if a.status == 200 else ""
    except (OSError, http.client.HTTPException):
        return ""
    finally:
        c.close()


TEXT_MAX = 100_000  # characters of one attached file that go along with a message


def attached(files):
    """Attached files in words, for a chat that can't open them (Linux tools off)."""
    out = []
    for p in files:
        name = os.path.basename(p).split("_", 1)[-1]
        try:
            with open(p, "rb") as f:
                b = f.read(4 * TEXT_MAX + 1)
            t = None if b"\0" in b else b.decode("utf-8", "ignore" if len(b) > 4 * TEXT_MAX else "strict")
        except (OSError, ValueError):
            t = None
        if t is None:
            out.append("[%s isn't a text file or a picture, so it can't be opened in this chat. With the chat's Linux tools "
                       "on, it can.]" % name)
        else:
            cut = len(t) > TEXT_MAX
            out.append("[What %s says%s:]\n%s\n[End of %s]" % (name, " (its start: the rest is left out)" if cut else "", t[:TEXT_MAX], name))
    if out:
        out.insert(0, "[This chat has no Read tool: the attached files come here instead.]")
    return out


# how Hermes says that it doesn't have a session (any more): nothing else starts a conversation anew
MISSING = re.compile(r"\bnot_found\b|\b(session|conversation) not found|unknown session", re.I)


class Chat:
    """One message of a chat, on its connection."""

    def __init__(self, acp, conn, j, door):
        self.acp, self.conn, self.j, self.door = acp, conn, j, door
        self.tools = j["mode"] + ("-private" if j.get("incognito") else "")
        self.sid = None
        self.lost = False
        self.before = None  # the conversation so far, while an earlier session is only read
        self.think, self.words, self.seen = [], [], set()
        self.began, self.diffs = {}, {}  # the steps running: when each began, what it changes
        self.web = {}  # and those that search or read the web: the tool, the addresses it reads
        self.live = False
        self.new = False  # its session is a new one, and the first message hasn't gone yet
        self.t = time.monotonic()

    def took(self, what):
        """How long each part took, in buddy.log."""
        now = time.monotonic()
        sys.stderr.write("buddy: %s %.1f s\n" % (what, now - self.t))
        self.t = now

    def gone(self):
        if not self.lost:
            try:
                self.lost = self.conn.recv(1, socket.MSG_DONTWAIT | socket.MSG_PEEK) == b""
            except BlockingIOError:
                pass
            except OSError:
                self.lost = True
        return self.lost

    def emit(self, o):
        try:
            self.conn.sendall((json.dumps(o, ensure_ascii=False) + "\n").encode())
        except OSError:
            self.lost = True

    def said(self, c):
        self.emit({"type": "assistant", "message": {"content": [c]}})

    def flush(self):
        if self.think:
            t = "".join(self.think).strip()
            self.think.clear()
            if t:
                self.said({"type": "thinking", "thinking": t})
        if self.words:
            t = "".join(self.words).strip()
            self.words.clear()
            if t:
                self.said({"type": "text", "text": t})

    def update(self, u):
        k = u.get("sessionUpdate")
        t = (u.get("content") or {}).get("text") or "" if isinstance(u.get("content"), dict) else ""
        if self.before is not None:
            who = {"user_message_chunk": "User", "agent_message_chunk": "You"}.get(k)
            if who and t:
                if self.before and self.before[-1][0] == who:
                    self.before[-1][1] += t
                else:
                    self.before.append([who, t])
        elif not self.live:
            return
        elif k == "agent_thought_chunk":
            if self.words:
                self.flush()
            if t:
                self.think.append(t)
                self.emit({"type": "stream_event", "event": {"type": "content_block_delta", "delta": {"type": "thinking_delta", "thinking": t}}})
        elif k == "agent_message_chunk":
            if self.think:
                self.flush()
            self.words.append(t)
        elif k == "tool_call" and u.get("toolCallId") not in self.seen:
            self.seen.add(u.get("toolCallId"))
            self.flush()
            n, i = step(u)
            self.said({"type": "tool_use", "id": u.get("toolCallId"), "name": n, "input": i})
            self.began[u.get("toolCallId")] = time.monotonic()
            if n in ("WebSearch", "WebFetch"):
                self.web[u.get("toolCallId")] = ((u.get("title") or "").partition(":")[0].strip(), addresses(u))
            self.changes(u)
        elif k == "tool_call_update" and u.get("toolCallId") in self.began:
            self.changes(u)
            if u.get("status") in ("completed", "failed"):
                i = u["toolCallId"]
                r = result(u, *self.web.pop(i, ()))
                r["ms"] = int(1000 * (time.monotonic() - self.began.pop(i)))
                if "diff" not in r and i in self.diffs:
                    r["diff"] = self.diffs[i]
                self.emit(r)

    def changes(self, u):
        """An edit's diff, which Hermes may send with the call or while it waits for an OK."""
        d = result({"content": [c for c in u.get("content") or [] if c.get("type") == "diff"]}).get("diff")
        if d:
            self.diffs[u["toolCallId"]] = d

    def allow(self, p):
        # everything is allowed with Linux tools on (phone actions still ask on Buddy's cards); elsewhere nothing is
        want = "allow_once" if self.j["mode"] == "dev" else "reject_once"
        for o in p.get("options") or []:
            if o.get("kind") == want:
                if want == "reject_once":
                    self.emit({"type": "buddy_step", "text": "Not allowed in this chat: " + str((p.get("toolCall") or {}).get("title") or "")[:200]})
                return {"outcome": {"outcome": "selected", "optionId": o.get("optionId")}}
        return {"outcome": {"outcome": "cancelled"}}

    def open(self, servers):
        """The chat's session, opened again or new. Returns the message to send."""
        j, a = self.j, self.acp
        self.how = json.dumps([servers, j["cwd"]])
        was, old, effort, model = "", "", "", ""
        if os.path.exists(j["session"]):
            with open(j["session"]) as f:
                was, old, effort, model = (f.read().strip().split(" ", 3) + [""] * 4)[:4]
        text, so_far = j["text"], ""
        if old:
            # (back on Default, with no default to name to Hermes: only a new session gets the one it finds itself)
            same = was == self.tools and bool(j.get("model") or not model or default_model(j["home"]))
            a.chats[old] = self
            if same and a.open.get(old, {}).get("how") == self.how:
                self.sid = old
                return text
            self.before = []
            try:
                # (made with other tools, when Linux tools or incognito were switched since: only read, for the new one's
                # first message)
                a.ask("session/load", {"sessionId": old, "cwd": j["cwd"], "mcpServers": servers if same else []}, 240, self.gone)
                if same:
                    self.before = None
                    self.sid = old
                    # (a service's address, which Hermes keeps with the session, may be the door's earlier one: picked
                    # again, so that it's looked up anew)
                    if model.startswith("custom:buddy-") and os.path.getmtime(j["session"]) < self.door.since:
                        model = None
                    a.open[old] = {"how": self.how, "model": model, "effort": "" if effort == "-" else effort}
                    return text
            except RuntimeError as e:
                if not MISSING.search(str(e)):
                    raise  # (the conversation is there: the next message tries again)
                # Hermes doesn't have it, as after a backup was restored: Buddy has what was said
                if j["mode"] != "rule":
                    so_far = ask_buddy(j, "GET", "/chat-so-far").strip()
            a.chats.pop(old, None)
        before, self.before = self.before, None
        extra = [{"name": TOOLS_HEADER, "value": self.tools}]
        if j.get("model"):
            extra.append({"name": MODEL_HEADER, "value": j["model"]})
        first = [dict(servers[0], headers=servers[0]["headers"] + extra)]
        self.sid = a.ask("session/new", {"cwd": j["cwd"], "mcpServers": first + servers[1:]}, 240, self.gone)["sessionId"]
        a.chats[self.sid] = self
        a.open[self.sid] = {"how": self.how, "model": j.get("model") or "", "effort": ""}
        self.new, self.was = True, old  # (noted once its first message has gone: see keep)
        if before:  # (less Buddy's instructions, which led its first message)
            before[0][1] = MARKS.split(before[0][1], maxsplit=1)[-1]
            so_far = "\n\n".join(w + ": " + t.strip() for w, t in before)
        if so_far:
            text = "The chat so far:\n" + so_far[-24000:] + "\n\nThe user's new message:\n" + text
        if j["mode"] == "dev":
            with contextlib.suppress(RuntimeError):
                a.ask("session/set_mode", {"sessionId": self.sid, "modeId": "dont_ask"}, 60, self.gone)
        return j["first"] + MARK + text

    def forget_later(self, sid):
        """A session the chat has no more: deleting the chat removes it too."""
        if sid:
            with open(self.j["session"] + ".old", "a") as f:
                f.write(sid + "\n")

    def keep(self):
        """Notes the chat's session: "<tools> <id> <effort or -> <model>", the last two as picked ("": on Default)."""
        if self.new:
            return  # (a session without its first message, Buddy's instructions in it, isn't the chat's yet)
        now = self.acp.open[self.sid]
        # (whole or not at all: a write cut off midway would lose the id the conversation is found and deleted by)
        with open(self.j["session"] + ".new", "w") as f:
            f.write("%s %s %s %s" % (self.tools, self.sid, now["effort"] or "-", now["model"]))
        os.replace(self.j["session"] + ".new", self.j["session"])

    def first_sent(self):
        """A new session's first message, with the chat so far and Buddy's instructions, has gone to Hermes: only now
        is it the chat's, and the one before it no more. Not when the chat was stopped just before."""
        if self.new:
            self.new = False
            try:
                self.keep()
                self.forget_later(self.was)
            except OSError:  # (not noted: the chat stays with the one before, and this one goes when the chat does)
                self.new = True

    def run(self):
        turn = self.acp.turns.setdefault(self.j["chat"], threading.Lock())
        while not turn.acquire(timeout=0.5):  # (the message before this one was stopped, and Hermes is still at it)
            if self.gone():
                return
        try:
            self.answer()
        finally:
            turn.release()

    def answer(self):
        j, a = self.j, self.acp
        run = Run(j)
        self.door.running.append(run)
        try:
            text = self.open([{"type": "http", "name": s["name"], "headers": [],
                               "url": s["url"].replace(j["buddy"], self.door.base(j["chat"]), 1)} for s in j["servers"]])
            self.emit({"type": "system", "subtype": "init", "session_id": self.sid})
            self.took("session")
            now = a.open[self.sid]
            # (Hermes keeps a session's model and effort: one that goes back to Default is told so)
            model, effort = j.get("model") or "", j.get("effort") or ""
            if now["model"] != model:
                a.ask("session/set_model", {"sessionId": self.sid, "modelId": model or default_model(j["home"])}, 120, self.gone)
                now["model"] = model
                self.keep()
                self.took("model")
            if now["effort"] != effort:
                a.ask("session/set_config_option", {"sessionId": self.sid, "configId": "reasoning_effort", "value": effort or "default"}, 60, self.gone)
                now["effort"] = effort
                self.keep()
            images = j.get("images") or []
            if j["mode"] != "dev":
                text = "\n\n".join([text] + attached([p for p in j.get("files") or [] if p not in images]))
            prompt = [{"type": "text", "text": text}]
            for p in images:
                with open(p, "rb") as f:
                    prompt.append({"type": "image", "mimeType": mimetypes.guess_type(p)[0] or "image/jpeg", "data": base64.b64encode(f.read()).decode()})
            self.live = True
            why = a.ask("session/prompt", {"sessionId": self.sid, "prompt": prompt}, None, self.gone, self.first_sent).get("stopReason") or "end_turn"
            self.flush()
            self.took("answer")
            if why in ("end_turn", "cancelled"):
                self.emit({"type": "result", "subtype": "success", "result": ""})
            else:
                self.emit({"type": "result", "subtype": "error", "is_error": True, "result": "Hermes stopped: " + why})
        except Gone as e:
            if self.sid:
                with contextlib.suppress(OSError):
                    a.send({"method": "session/cancel", "params": {"sessionId": self.sid}})
            # (the chat's next message waits for this, or the cancel would reach that one)
            if e.args[0] is not None and not a.settle(e.args[0], 20):
                a.open.pop(self.sid, None)
        except (RuntimeError, OSError) as e:
            a.open.pop(self.sid, None)
            self.flush()
            self.emit({"type": "result", "subtype": "error", "is_error": True, "result": "Hermes: " + str(e)})
        finally:
            if self.new:
                with contextlib.suppress(OSError):
                    self.forget_later(self.sid)
            self.door.end(run)
            for k, v in list(a.chats.items()):
                if v is self:
                    a.chats.pop(k, None)


AGAIN = 77  # the server's exit status when Buddy should start it again: Hermes or Buddy was updated, or the phone changed zone


def version():
    """What a server was started from: another one is started when this changes (an update of Hermes or of Buddy, and the
    phone's time zone, which a program reads only once)."""
    try:
        v = open(DIR + "/version").read().strip()
    except OSError:
        v = ""
    try:
        zone = os.readlink("/etc/localtime")
    except OSError:
        zone = ""
    return v + " " + str(int(os.path.getmtime(os.path.abspath(__file__)))) + " " + zone


def serve(h):
    path = h + "/buddy.sock"
    os.makedirs(h, mode=0o700, exist_ok=True)  # (the first time, it isn't there yet)
    lock = open(h + "/buddy.lock", "w")
    try:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except OSError:
        return  # (another one is starting or running)
    with contextlib.suppress(OSError):
        os.remove(path)
    log = open(h + "/buddy.log", "wb", buffering=0)
    sys.stderr = open(h + "/buddy-times.log", "w", buffering=1)
    started = version()
    door = Door(h)
    home(h, {} if door.moved else None)  # (moved: the services' old addresses go, each message brings them anew)
    acp = Acp(h, log)
    srv = socket.socket(socket.AF_UNIX)
    os.umask(0o077)
    srv.bind(path)
    srv.listen(8)
    ready = threading.Event()
    busy, last, settings = [0], [time.monotonic()], threading.Lock()
    stale = []  # of the busy ones: the connections of messages for another version, which this server doesn't answer

    def hello():
        with contextlib.suppress(RuntimeError, OSError):
            acp.ask("initialize", {"protocolVersion": 1, "clientInfo": {"name": "buddy", "version": "1"},
                                   "clientCapabilities": {"fs": {"readTextFile": False, "writeTextFile": False}, "terminal": False}}, 240)
            # a session that isn't there: opening one is what starts Hermes's background process, and its first message
            # would wait for that otherwise
            acp.ask("session/load", {"sessionId": "buddy-warm", "cwd": "/root", "mcpServers": []}, 240)
        ready.set()

    threading.Thread(target=hello, daemon=True).start()

    def one(conn):
        old = False
        try:
            with conn, conn.makefile("r") as f:
                j = json.loads(f.readline())
                if j.get("version") != started:
                    # another chat's message is still being answered here: this one waits for its end, as the server
                    # can't leave before, and the message would give up asking
                    old = True
                    stale.append(conn)
                    if busy[0] > len(stale):
                        conn.sendall(b'{"type": "buddy_step", "text": "Waiting for Hermes to finish another chat\'s answer (it restarts after that)"}\n')
                    while busy[0] > len(stale):
                        with contextlib.suppress(BlockingIOError):
                            if conn.recv(1, socket.MSG_DONTWAIT | socket.MSG_PEEK) == b"":
                                return  # (stopped meanwhile)
                        time.sleep(0.5)
                    for c in list(stale):  # (every one that waited is told, before the server is gone)
                        with contextlib.suppress(OSError):
                            c.sendall(b'{"type": "restart"}\n')
                    leave(code=AGAIN)
                # (the services saved in Buddy, by way of the door)
                svcs = {k: dict(v, api=v["api"].replace(j["buddy"], door.base("-"), 1)) for k, v in (j.get("providers") or {}).items()}
                with settings:
                    home(h, svcs)
                if not ready.is_set():
                    conn.sendall(b'{"type": "buddy_step", "text": "Starting Hermes (it stays ready for a while afterwards)"}\n')
                ready.wait()
                Chat(acp, conn, j, door).run()
        except (OSError, ValueError):
            pass
        finally:
            if old:
                stale.remove(conn)
            busy[0] -= 1
            last[0] = time.monotonic()

    def leave(*_, code=0):
        with contextlib.suppress(OSError):
            os.remove(path)
        with contextlib.suppress(OSError):
            acp.p.stdin.close()
        with contextlib.suppress(subprocess.TimeoutExpired):
            acp.p.wait(5)
        acp.p.kill()
        os._exit(code)

    signal.signal(signal.SIGTERM, leave)
    srv.settimeout(5)
    while not acp.closed and (busy[0] or time.monotonic() - last[0] < IDLE):
        try:
            conn, _ = srv.accept()
        except TimeoutError:
            continue
        conn.settimeout(None)
        busy[0] += 1
        threading.Thread(target=one, args=(conn,), daemon=True).start()
    leave()


def connect(h, j):
    """The server's socket. Buddy starts the server, and is asked to again when it isn't there; one is started here only
    when that didn't help, as it ends with this message's run."""
    end = time.monotonic() + 90
    started = time.monotonic() + 15
    asked = time.monotonic() - 3
    while True:
        s = socket.socket(socket.AF_UNIX)
        try:
            s.connect(h + "/buddy.sock")
            return s
        except OSError:
            s.close()
        if time.monotonic() > end:
            raise RuntimeError("Hermes didn't start.")
        if time.monotonic() - asked > 5:
            asked = time.monotonic()
            ask_buddy(j, "POST", "/hermes")
        if time.monotonic() - started > 10:
            started = time.monotonic()
            subprocess.Popen([sys.executable, "-I", os.path.abspath(__file__), "--buddy-serve", h], stdin=subprocess.DEVNULL,
                             stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True, cwd="/").wait()
        time.sleep(0.3)


def run(job):
    """One message. The job: chat, buddy (its address), mode, home, cwd, session (a file: "<mode> <id>"), servers [{name,
    url}], text, first (what leads a new session's message: Buddy's instructions), images (files), model, effort,
    providers (Hermes's settings for the services saved in Buddy), files (all that's attached), incognito, error (a
    file)."""
    with open(job) as f:
        j = json.load(f)
    os.makedirs(j["home"], mode=0o700, exist_ok=True)
    j["token"], j["version"] = os.environ["BUDDY_TOKEN"], version()
    failed = ended = False
    try:
        bad = config_problem()
        if bad:
            raise RuntimeError(bad)
        for _ in range(5):
            again = False
            with connect(j["home"], j) as s:
                s.sendall((json.dumps(j) + "\n").encode())
                for line in s.makefile("r"):
                    if line.startswith('{"type": "restart"}'):
                        again = True
                        break
                    if '"type": "result"' in line[:24]:
                        ended, failed = True, '"is_error": true' in line
                    sys.stdout.write(line)
                    sys.stdout.flush()
            if not again:
                break
            time.sleep(1.5)
        if not ended:
            raise RuntimeError("Hermes ended before it answered.")
    except (RuntimeError, OSError) as e:
        failed = True
        print(json.dumps({"type": "result", "subtype": "error", "is_error": True, "result": "Hermes: " + str(e)}), flush=True)
    if failed:
        open(j["error"], "w").write("failed")
    return 1 if failed else 0


def models(h):
    """The models of the providers Hermes is signed in to, as rows [id, name]: "provider/model", as Buddy groups them
    (Hermes writes "provider:model"; buddy-run turns a picked one back). Not the services Buddy gave it itself."""
    os.environ["HERMES_HOME"] = h
    from hermes_cli.env_loader import load_hermes_dotenv
    load_hermes_dotenv(hermes_home=h)
    from acp_adapter.auth import detect_provider
    from acp_adapter.model_catalog import build_model_state
    m = own_config().get("model")
    m = m if isinstance(m, dict) else {}
    state = build_model_state(str(m.get("default") or ""), str(m.get("provider") or detect_provider() or ""), "")
    rows = []
    for x in (state.available_models if state else []):
        i = x.model_id
        if i.startswith("custom:buddy-"):
            continue
        # ("custom:<name>:<model>": the model's own name can have colons, "meta/llama-3.3:free")
        if i.startswith("custom:"):
            p = i.split(":", 2)
            provider, name = (p[0] + ":" + p[1], p[2]) if len(p) == 3 else ("", "")
        else:
            provider, _, name = i.partition(":")
        if provider and name:
            # (its names are "<provider> · <model>": Buddy lists a provider's models under its name already)
            rows.append([provider + "/" + name, (x.name or "").split(" · ", 1)[-1].strip() or name])
    print(json.dumps(rows))


def main():
    what = sys.argv[1]
    if what == "--buddy-home":
        home(sys.argv[2])
    elif what == "--buddy-models":
        home(sys.argv[2])
        models(sys.argv[2])
    elif what == "--buddy-serve":
        if sys.argv[3:] != ["hold"] and os.fork():  # (on its own: not one of the chat's processes)
            os._exit(0)
        serve(sys.argv[2])
    elif what == "--buddy-check":
        fit()
    elif what == "--buddy-acp":
        acp_program()
    elif what == "--buddy-run":
        sys.exit(run(sys.argv[2]))


main()
