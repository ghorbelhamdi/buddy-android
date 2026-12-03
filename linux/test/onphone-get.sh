#!/usr/bin/env bash
# onphone-get's downloads for Parakeet (stt-lib, stt-model) and what every download shares, offline: a stand-in curl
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
    --retry|--retry-delay) shift ;;
    -*) ;;
    *) url=$1 ;;
  esac
  shift
done
echo "$out" >> "$CURL_LOG"
case $url in fail:*) echo "curl: (6) Could not resolve host: ${url#fail:}" >&2; exit 6 ;; esac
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

# the engine's download goes to an absolute path too (Cancel matches it)
: > "$CURL_LOG"
get engine fail:nowhere.invalid "$BAD"
check engine-absolute-target '[ $code = 1 ] && [ "$(cat "$CURL_LOG")" = "$T/op/tmp/engine.tgz" ]'

echo "onphone-get: $n cases, $failed failed"
[ "$failed" -eq 0 ]
