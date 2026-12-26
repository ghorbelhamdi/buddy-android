#!/usr/bin/env bash
# What Buddy takes from llama.cpp's archive (EngineFiles): the checked bytes, llama-server and its libraries only, and
# each without its debug symbols, still loaded and run by this computer.
#   tools/engine-files-test.sh     needs a JDK (javac and java, 8 or newer) and a C compiler (cc or clang), on 64-bit Linux
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
n=0 failed=0
check() { n=$((n + 1)); if [[ $2 != "$3" ]]; then failed=$((failed + 1)); printf 'FAIL %s\n  want: %s\n  got:  %s\n' "$1" "$3" "$2"; fi; }
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/EngineFiles.java tools/EngineFilesTest.java
t() { java -cp "$out" app.buddy.assistant.EngineFilesTest "$@"; }
CC=$(command -v cc || command -v clang)

echo checked > "$out/a"
sum=$(sha256sum "$out/a" | cut -d' ' -f1)
check "the right bytes" "$(t copy "$out/a" "$out/b" "$sum")$(cat "$out/b")" truechecked
echo changed > "$out/a"
check "others" "$(t copy "$out/a" "$out/b" "$sum")" false

x=$out/x/llama-b1
mkdir -p "$x"
printf 'int big[70000]; const char *said = "from the library"; const char *llama(void) { return big[5] ? "" : said; }\n' > "$out/l.c"
printf '#include <stdio.h>\nconst char *llama(void);\nint main(void) { puts(llama()); return 0; }\n' > "$out/m.c"
"$CC" -g3 -shared -fPIC -o "$x/libllama.so" "$out/l.c"
"$CC" -g3 -o "$x/llama-server" "$out/m.c" -L"$x" -lllama
for f in libggml-cpu.so libllama-server-impl.so libllama-cli-impl.so libggml-htp-v75.so llama-cli README.md; do echo "$f" > "$x/$f"; done
check "taken" "$(t pick "$out/x" "$out/e")" ""
check "only what is used" "$(cd "$out/e" && find . -type f | LC_ALL=C sort | paste -sd' ')" \
  "./bin/llama-server ./lib/libggml-cpu.so ./lib/libggml-htp-v75.so ./lib/libllama-server-impl.so ./lib/libllama.so"
check "one that is no 64-bit program: whole" "$(cat "$out/e/lib/libggml-htp-v75.so")" libggml-htp-v75.so
chmod +x "$out/e/bin/llama-server"
check "it runs" "$(LD_LIBRARY_PATH=$out/e/lib "$out/e/bin/llama-server")" "from the library"
dbg() { grep -q "$out/m.c" "$1" && echo there || echo gone; }
check "its debug symbols" "$(dbg "$x/llama-server"), then $(dbg "$out/e/bin/llama-server")" "there, then gone"
check "smaller" "$([[ $(wc -c < "$out/e/lib/libllama.so") -lt $(wc -c < "$x/libllama.so") ]] && echo yes)" yes
t trim "$out/e/lib/libllama.so" "$out/again.so"
check "once more changes nothing" "$(cmp "$out/e/lib/libllama.so" "$out/again.so" && echo same)" same
rm "$x/libllama.so"
check "an archive without its library" "$(t pick "$out/x" "$out/e2")" "The engine has no libllama.so."
check "no engine at all" "$(t pick "$out/e/lib" "$out/e3")" "The engine has no llama-server."
echo "engine files: $n checks, $failed failed"
[[ $failed = 0 ]]
