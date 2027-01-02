#!/usr/bin/env bash
# onphone-get's downloads for Parakeet (stt-lib, stt-model), the models, and what every download shares, offline: a stand-in curl
# serves local files (resuming as curl -C - does) or fails the way curl does. Run by run.sh; exits 1 when a case fails.
set -u
cd "$(dirname "$0")" || exit 2
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
mkdir -p "$T/bin" "$T/src/jniLibs/arm64-v8a"
# (the interpreter's own path in its first line: Termux has no /usr/bin/env)
{ echo "#!$(command -v bash)"; cat <<'EOF'
out= url= resume=
while [ $# -gt 0 ]; do
  case $1 in
    -o) out=$2; shift ;;
    -C) resume=1; shift ;;
    --retry|--retry-delay|--connect-timeout|--proto|--proto-redir|--max-redirs|--max-filesize) echo "$1 $2" >> "$CURL_LOG.args"; shift ;;
    -*) ;;
    *) url=$1 ;;
  esac
  shift
done
echo "$out" >> "$CURL_LOG"
case $url in
  fail:*) echo "curl: (6) Could not resolve host: ${url#fail:}" >&2; exit 6 ;;
  big:*) echo more >> "$out"; echo "curl: (63) Exceeded the maximum allowed file size" >&2; exit 63 ;;
esac
start=0
[ -n "$resume" ] && [ -f "$out" ] && start=$(wc -c < "$out")
size=$(wc -c < "$url")
if [ "$start" -gt 0 ] && [ "$start" -ge "$size" ]; then echo "curl: (22) The requested URL returned error: 416" >&2; exit 22; fi
tail -c +$((start + 1)) "$url" >> "$out"
EOF
} > "$T/bin/curl"
chmod +x "$T/bin/curl"
export CURL_LOG=$T/curl.log
sum() { sha256sum "$1" | cut -d' ' -f1; }

# a small stand-in for sherpa-onnx's Android archive: the two libraries Buddy takes, and others it leaves
printf 'c api' > "$T/src/jniLibs/arm64-v8a/libsherpa-onnx-c-api.so"
printf 'onnx runtime' > "$T/src/jniLibs/arm64-v8a/libonnxruntime.so"
printf 'jni' > "$T/src/jniLibs/arm64-v8a/libsherpa-onnx-jni.so"
(cd "$T/src" && tar cjf "$T/sherpa.tar.bz2" ./jniLibs)
head -c 300000 /dev/urandom > "$T/encoder.int8.onnx"
LIB_SHA=$(sum "$T/sherpa.tar.bz2") ENC_SHA=$(sum "$T/encoder.int8.onnx")
BAD=0000000000000000000000000000000000000000000000000000000000000000

n=0 failed=0
get() { # get <case> → $out, $code (ONPHONE_DIR=$T/op)
  out=$(ONPHONE_DIR=$T/op PATH=$T/bin:$PATH bash ../onphone-get "$@" 2>&1)
  code=$?
}
check() { # check <case> <condition>
  n=$((n + 1))
  if eval "$2"; then echo "ok   onphone-get $1"
  else echo "FAIL onphone-get $1: exit $code, said '$out'"; failed=$((failed + 1)); fi
}
leftovers() { # files a download leaves behind in a folder (none when it's done or has failed cleanly)
  find "$1" -type f \( -name '*.sha' -o -name '*.err' -o -name '*.bz2' -o -name '*.part' \) 2>/dev/null | head -1
}

get stt-lib "$T/sherpa.tar.bz2" "$BAD" 2.0.1
check stt-lib-bad-checksum '[ $code = 1 ] && [ "$out" = "The download didn'"'"'t match its checksum. Try again." ] && [ ! -e "$T/op/stt/lib" ] && [ -z "$(leftovers "$T/op")" ]'

: > "$CURL_LOG"
get stt-lib "$T/sherpa.tar.bz2" "$LIB_SHA" 2.0.1
check stt-lib '[ $code = 0 ] && [ "$out" = OK ] && [ "$(LC_ALL=C ls "$T/op/stt/lib" | paste -sd,)" = "VERSION,libonnxruntime.so,libsherpa-onnx-c-api.so" ] && [ "$(cat "$T/op/stt/lib/VERSION")" = 2.0.1 ] && [ "$(cat "$T/op/stt/lib/libonnxruntime.so")" = "onnx runtime" ] && [ -z "$(leftovers "$T/op")" ] && [ -z "$(ls "$T/op/stt/tmp")" ]'
check stt-lib-absolute-target '[ "$(cat "$CURL_LOG")" = "$T/op/stt/tmp/sherpa.tar.bz2" ]'

get stt-lib "$T/sherpa.tar.bz2" "$LIB_SHA" '2.0.1; rm -rf /'
check stt-lib-bad-version '[ $code = 2 ] && [ "$out" = "Bad version." ]'

get stt-model "$T/encoder.int8.onnx" "$ENC_SHA" encoder.int8.onnx
check stt-model '[ $code = 0 ] && [ "$out" = OK ] && cmp -s "$T/encoder.int8.onnx" "$T/op/stt/model/encoder.int8.onnx" && [ -z "$(leftovers "$T/op")" ]'

# a download that stopped halfway goes on from there
rm -f "$T/op/stt/model/encoder.int8.onnx"
head -c 120000 "$T/encoder.int8.onnx" > "$T/op/stt/model/encoder.int8.onnx.part"
echo "$ENC_SHA" > "$T/op/stt/model/encoder.int8.onnx.part.sha"
get stt-model "$T/encoder.int8.onnx" "$ENC_SHA" encoder.int8.onnx
check stt-model-resumed '[ $code = 0 ] && cmp -s "$T/encoder.int8.onnx" "$T/op/stt/model/encoder.int8.onnx" && [ -z "$(leftovers "$T/op")" ]'

for bad in ../x.onnx /etc/x.onnx .x.onnx x.so 'a b.onnx'; do
  get stt-model "$T/encoder.int8.onnx" "$ENC_SHA" "$bad"
  check "stt-model-bad-name($bad)" '[ $code = 2 ] && [ "$out" = "Bad file name." ]'
done

# curl's own words, and the partial file kept for the next try
get stt-model fail:nowhere.invalid "$ENC_SHA" tokens.txt
check stt-model-curl-error '[ $code = 1 ] && [ "$out" = "Download failed: curl: (6) Could not resolve host: nowhere.invalid" ] && [ -z "$(find "$T/op" -name "*.err")" ]'

# a model: one of Buddy's list, and one the user added by a link (its size after its name): that one over https alone
M=$T/op/models
get model "$T/encoder.int8.onnx" "$ENC_SHA" a.gguf
check model '[ $code = 0 ] && [ "$out" = OK ] && cmp -s "$T/encoder.int8.onnx" "$M/a.gguf" && [ -z "$(leftovers "$M")" ] && ! grep -q -e "--proto" -e "--max" "$CURL_LOG.args"'
: > "$CURL_LOG.args"
: > "$CURL_LOG"
get model "$T/encoder.int8.onnx" "$ENC_SHA" own-b-00001-of-00003.gguf 900000
check model-by-link '[ $code = 0 ] && [ "$out" = OK ] && [ "$(cat "$CURL_LOG")" = "$M/own-b-00001-of-00003.gguf.part" ] && cmp -s "$T/encoder.int8.onnx" "$M/own-b-00001-of-00003.gguf" && [ -z "$(leftovers "$M")" ]'
check connect-timeout 'grep -q "^--connect-timeout 20$" "$CURL_LOG.args"'
check model-by-link-limits '[ "$(grep -c -e "^--proto =https$" -e "^--proto-redir =https$" -e "^--max-redirs 5$" -e "^--max-filesize 900000$" "$CURL_LOG.args")" = 4 ]'
head -c 120000 "$T/encoder.int8.onnx" > "$M/own-c.gguf.part"
echo "$ENC_SHA" > "$M/own-c.gguf.part.sha"
: > "$CURL_LOG.args"
get model "$T/encoder.int8.onnx" "$ENC_SHA" own-c.gguf 300000
check model-by-link-resumed '[ $code = 0 ] && cmp -s "$T/encoder.int8.onnx" "$M/own-c.gguf" && [ -z "$(leftovers "$M")" ]'
check model-by-link-resumed-limit 'grep -q "^--max-filesize 180000$" "$CURL_LOG.args"'
# (all of it here, only the checksum was still to come; and more than all of it, which no further try adds to)
: > "$CURL_LOG"
cp "$T/encoder.int8.onnx" "$M/own-h.gguf.part"
echo "$ENC_SHA" > "$M/own-h.gguf.part.sha"
get model "$T/encoder.int8.onnx" "$ENC_SHA" own-h.gguf 300000
check model-by-link-whole '[ $code = 0 ] && cmp -s "$T/encoder.int8.onnx" "$M/own-h.gguf" && [ -z "$(leftovers "$M")" ] && [ ! -s "$CURL_LOG" ]'
head -c 300001 /dev/zero > "$M/own-i.gguf.part"
echo "$ENC_SHA" > "$M/own-i.gguf.part.sha"
get model "$T/encoder.int8.onnx" "$ENC_SHA" own-i.gguf 300000
check model-by-link-more '[ $code = 1 ] && [[ "$out" == *"match its checksum"* ]] && [ ! -e "$M/own-i.gguf" ] && [ -z "$(leftovers "$M")" ] && [ ! -s "$CURL_LOG" ]'
get model big:x "$ENC_SHA" own-j.gguf 300000
check model-by-link-too-big '[ $code = 1 ] && [ "$out" = "Download failed: curl: (63) Exceeded the maximum allowed file size" ] && [ -z "$(leftovers "$M")" ]'
get model "$T/encoder.int8.onnx" "$BAD" own-d.gguf 300000
check model-bad-checksum '[ $code = 1 ] && [ "$out" = "The download didn'"'"'t match its checksum. Try again." ] && [ ! -e "$M/own-d.gguf" ] && [ -z "$(leftovers "$M")" ]'
get model fail:nowhere.invalid "$BAD" own-e.gguf 300000
check model-curl-error '[ $code = 1 ] && [ "$out" = "Download failed: curl: (6) Could not resolve host: nowhere.invalid" ] && [ -z "$(find "$T/op" -name "*.err")" ]'
for bad in ../x.gguf /etc/x.gguf x.sh 'a b.gguf' 'x$(id).gguf'; do
  get model "$T/encoder.int8.onnx" "$ENC_SHA" "$bad" 300000
  check "model-bad-name($bad)" '[ $code = 2 ] && [ "$out" = "Bad file name." ]'
done
get model "$T/encoder.int8.onnx" "$ENC_SHA" own-f.gguf '1 --output /x'
check model-bad-size '[ $code = 2 ] && [ "$out" = "Bad size." ] && [ ! -e "$M/own-f.gguf" ]'
# (the real curl: it won't leave https, so the address isn't even asked)
if real=$(PATH=${PATH#"$T/bin:"} command -v curl); then
  ln -sf "$real" "$T/bin/curl-real" && mv "$T/bin/curl" "$T/bin/curl-stand-in" && mv "$T/bin/curl-real" "$T/bin/curl"
  get model http://127.0.0.1:9/x "$BAD" own-g.gguf 300000
  check model-by-link-https-only '[ $code = 1 ] && [[ "$out" == *"rotocol"*"http"* ]] && [ ! -e "$M/own-g.gguf.part" ]'
  mv "$T/bin/curl-stand-in" "$T/bin/curl"
fi

# the engine's download goes to an absolute path too (Cancel matches it)
: > "$CURL_LOG"
get engine fail:nowhere.invalid "$BAD"
check engine-absolute-target '[ $code = 1 ] && [ "$(cat "$CURL_LOG")" = "$T/op/tmp/engine.tgz" ]'

echo "onphone-get: $n cases, $failed failed"
[ "$failed" -eq 0 ]
