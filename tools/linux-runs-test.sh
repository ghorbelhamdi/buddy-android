#!/usr/bin/env bash
# Ending what Buddy keeps running in its Linux (LinuxRuns), on real processes: all of a session goes, also a program
# that left its tree or ignores SIGTERM, and another session stays.
#   tools/linux-runs-test.sh          with a stand-in for proot, which ignores SIGTERM as proot does
#   tools/linux-runs-test.sh proot    with the proot of this Termux
# Needs a JDK (javac and java, 8 or newer), and python3. Linux only (it reads /proc).
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/LinuxRuns.java tools/LinuxRunsTest.java
mkdir "$out/session"
# Android starts an app's programs with these signals blocked (SigBlk in /proc/<pid>/status), and they stay so
cat > "$out/as-app.py" <<'PY'
import os, signal, sys
signal.pthread_sigmask(signal.SIG_BLOCK, [signal.SIGPIPE, signal.SIGQUIT, signal.SIGUSR1])
os.execv(sys.argv[1], sys.argv[2:])
PY
as_app="exec \"$(command -v python3)\" \"$out/as-app.py\""
if [ "${1:-}" = proot ]; then
  printf '%s "%s" /lib/libproot.so --kill-on-exit -b "%s:/usr" /usr/bin/env -i "PATH=%s" "$@"\n' "$as_app" "$(command -v proot)" "$PREFIX" "$PATH" > "$out/run"
else
  # one program, ended with every process under it or left behind by it when that program ends or SIGQUIT or SIGABRT comes
  cat > "$out/proot.py" <<'PY'
import ctypes, os, signal, subprocess, sys
ctypes.CDLL(None).prctl(36, 1, 0, 0, 0)  # what leaves the tree comes here (proot knows it by tracing it)
signal.signal(signal.SIGTERM, signal.SIG_IGN)
def end_all(*_):
    while True:
        kids = subprocess.run(["ps", "-o", "pid=", "--ppid", str(os.getpid())], capture_output=True, text=True).stdout.split()
        for k in kids:
            try: os.kill(int(k), signal.SIGKILL)
            except OSError: pass
        try:
            while os.waitpid(-1, os.WNOHANG)[0]: pass
        except ChildProcessError: os._exit(1)
for s in signal.SIGQUIT, signal.SIGABRT: signal.signal(s, end_all)
args = sys.argv[sys.argv.index("-i") + 1:]
main = subprocess.Popen(args, preexec_fn=lambda: signal.signal(signal.SIGTERM, signal.SIG_DFL))
while os.wait()[0] != main.pid: pass
end_all()
PY
  # (its command line as proot's: python3 under that name takes the script from its options)
  printf '%s "%s" /lib/libproot.so "%s" /usr/bin/env -i "$@"\n' "$as_app" "$(command -v python3)" "$out/proot.py" > "$out/run"
fi
java -cp "$out" app.buddy.assistant.LinuxRunsTest "$out/run" "$out/session"
