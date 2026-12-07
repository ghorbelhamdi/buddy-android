"""Checks Buddy's on-phone speech to text (native/stt.c with sherpa-onnx and Parakeet) on recordings, the way Buddy
feeds it: accuracy (word errors against reference texts), speed and peak memory. Run it in Termux after a sherpa-onnx
or model update. No recordings are in the repo: use your own 16 kHz mono 16-bit WAV files.

usage: LD_LIBRARY_PATH=<folder with libsherpa-onnx-c-api.so and libonnxruntime.so> \
         python3 -I tools/stt-bench.py <libbuddystt.so> <model dir> <threads> <wav dir> <refs.json> [sherpa version]
refs.json: {"en_0.wav": "what is said in it", ...}; the first two letters of a file name group the results.
"""
import json, os, re, struct, subprocess, sys, threading, time, wave

stt, model, threads, wavs, refs = sys.argv[1:6]
version = sys.argv[6] if len(sys.argv) > 6 else '2.0.1'
t0 = time.time()
p = subprocess.Popen([stt, model, threads, version], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
peak = [0]


def watch():
    while p.poll() is None:
        try:
            for line in open('/proc/%d/status' % p.pid):
                if line.startswith('VmRSS'):
                    peak[0] = max(peak[0], int(line.split()[1]))
        except Exception:
            pass
        time.sleep(0.05)


threading.Thread(target=watch, daemon=True).start()
first = p.stdout.readline().decode().strip()
print(first, '| load %.2fs' % (time.time() - t0))
if not first.startswith('READY'):
    print(p.stderr.read().decode()[-2000:])
    sys.exit(1)


def norm(s):
    return re.sub(r"[^\w\s']", ' ', s.lower().replace('’', "'").replace('-', ' ')).split()


def wer(r, h):
    r, h = norm(r), norm(h)
    d = list(range(len(h) + 1))
    for i in range(1, len(r) + 1):
        q = d[:]
        d[0] = i
        for j in range(1, len(h) + 1):
            d[j] = min(q[j] + 1, d[j - 1] + 1, q[j - 1] + (r[i - 1] != h[j - 1]))
    return d[len(h)], len(r)


ref = json.load(open(refs, encoding='utf-8'))
tot = {}
for fn in sorted(ref):
    w = wave.open(os.path.join(wavs, fn))
    pcm = w.readframes(w.getnframes())
    dur = len(pcm) / 32000
    t = time.time()
    p.stdin.write(struct.pack('>I', len(pcm)) + pcm)
    p.stdin.flush()
    out = p.stdout.readline().decode().rstrip('\n')
    el = time.time() - t
    hyp = out[5:] if out.startswith('TEXT ') else '<' + out + '>'
    e, n = wer(ref[fn], hyp)
    a = tot.setdefault(fn[:2], [0, 0, 0.0, 0.0])
    a[0] += e
    a[1] += n
    a[2] += dur
    a[3] += el
    print('%s %5.1fs audio -> %4.2fs errors %d/%d | %s' % (fn, dur, el, e, n, hyp[:100]))
p.stdin.write(struct.pack('>I', 0))
p.stdin.close()
p.wait()
for lang, (e, n, dur, el) in tot.items():
    print('%s: WER %.1f%% | %.0fs audio in %.1fs = %.2fx real time' % (lang, 100 * e / max(n, 1), dur, el, el / dur))
print('peak RSS %d MB, exit %d' % (peak[0] // 1024, p.returncode))
