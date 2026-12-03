// Buddy's on-phone speech to text (Parakeet): loads sherpa-onnx's C API, which Buddy downloads at runtime and finds
// through LD_LIBRARY_PATH, loads the speech model once, then turns recordings into text until stdin closes.
// Started by app.buddy.assistant.Parakeet as its own process. Build: native/build.sh → libbuddystt.so (a program)
//   usage: libbuddystt.so <model dir> <threads> <sherpa-onnx version it was built against>
//   in:  [4-byte big-endian n][n bytes of 16-bit little-endian mono PCM at 16 kHz] ... ; n == 0 or the end of stdin
//        ends it (so it ends by itself when Buddy does)
//   out: "READY <sherpa-onnx version>" once, then "TEXT <words>" per recording, each on a line of its own;
//        "ERROR <why>" and exit 1 when it can't go on. sherpa-onnx's and ONNX Runtime's own messages go to stderr.
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "c-api.h"

#define SYM(name) typeof(&name) p_##name = (typeof(&name)) dlsym(h, #name); \
    if (!p_##name) { printf("ERROR sherpa-onnx has no %s\n", #name); return 1; }

/** The longest recording taken in one piece: 2 minutes (Buddy sends pieces of 30 s at most). */
#define MAX_BYTES (16000u * 2 * 120)

static int readn(void *buf, size_t n) {
    return fread(buf, 1, n, stdin) == n;
}

int main(int argc, char **argv) {
    setvbuf(stdout, NULL, _IOLBF, 0);
    if (argc < 4) { printf("ERROR usage: stt <model dir> <threads> <sherpa-onnx version>\n"); return 2; }
    void *h = dlopen("libsherpa-onnx-c-api.so", RTLD_NOW);
    if (!h) { printf("ERROR %s\n", dlerror()); return 1; }
    // the version first: the structs below must be the ones this program was built with, or it may crash
    SYM(SherpaOnnxGetVersionStr)
    const char *version = p_SherpaOnnxGetVersionStr();
    if (!version || strcmp(version, argv[3]) != 0) {
        printf("ERROR sherpa-onnx %s is not %s\n", version ? version : "(unknown)", argv[3]);
        return 1;
    }
    SYM(SherpaOnnxCreateOfflineRecognizer) SYM(SherpaOnnxCreateOfflineStream) SYM(SherpaOnnxAcceptWaveformOffline)
    SYM(SherpaOnnxDecodeOfflineStream) SYM(SherpaOnnxGetOfflineStreamResult) SYM(SherpaOnnxDestroyOfflineRecognizerResult)
    SYM(SherpaOnnxDestroyOfflineStream)
    char enc[4096], dec[4096], join[4096], tok[4096];
    snprintf(enc, sizeof enc, "%s/encoder.int8.onnx", argv[1]);
    snprintf(dec, sizeof dec, "%s/decoder.int8.onnx", argv[1]);
    snprintf(join, sizeof join, "%s/joiner.int8.onnx", argv[1]);
    snprintf(tok, sizeof tok, "%s/tokens.txt", argv[1]);
    SherpaOnnxOfflineRecognizerConfig c;
    memset(&c, 0, sizeof c);
    c.feat_config.sample_rate = 16000;
    c.feat_config.feature_dim = 80; // (NeMo models take theirs from the model's own metadata)
    c.model_config.transducer.encoder = enc;
    c.model_config.transducer.decoder = dec;
    c.model_config.transducer.joiner = join;
    c.model_config.tokens = tok;
    c.model_config.num_threads = atoi(argv[2]) > 0 ? atoi(argv[2]) : 4;
    c.model_config.provider = "cpu";
    c.model_config.model_type = "nemo_transducer";
    c.decoding_method = "greedy_search";
    const SherpaOnnxOfflineRecognizer *r = p_SherpaOnnxCreateOfflineRecognizer(&c);
    if (!r) { printf("ERROR the model didn't load\n"); return 1; }
    printf("READY %s\n", version);
    for (;;) {
        unsigned char len[4];
        if (!readn(len, 4)) return 0;
        uint32_t n = ((uint32_t) len[0] << 24) | ((uint32_t) len[1] << 16) | ((uint32_t) len[2] << 8) | len[3];
        if (n == 0) return 0;
        if (n > MAX_BYTES || n % 2) { printf("ERROR a recording of %u bytes\n", n); return 1; }
        int16_t *pcm = malloc(n);
        float *f = malloc(sizeof(float) * (n / 2));
        if (!pcm || !f) { printf("ERROR out of memory\n"); return 1; }
        if (!readn(pcm, n)) { printf("ERROR the recording ended early\n"); return 1; }
        for (uint32_t i = 0; i < n / 2; i++) f[i] = pcm[i] / 32768.0f;
        const SherpaOnnxOfflineStream *s = p_SherpaOnnxCreateOfflineStream(r);
        if (!s) { printf("ERROR no stream\n"); return 1; }
        p_SherpaOnnxAcceptWaveformOffline(s, 16000, f, (int32_t) (n / 2));
        p_SherpaOnnxDecodeOfflineStream(r, s);
        const SherpaOnnxOfflineRecognizerResult *res = p_SherpaOnnxGetOfflineStreamResult(s);
        fputs("TEXT ", stdout);
        for (const char *p = res && res->text ? res->text : ""; *p; p++) putchar(*p == '\n' || *p == '\r' ? ' ' : *p);
        putchar('\n');
        if (res) p_SherpaOnnxDestroyOfflineRecognizerResult(res);
        p_SherpaOnnxDestroyOfflineStream(s);
        free(pcm);
        free(f);
    }
}
