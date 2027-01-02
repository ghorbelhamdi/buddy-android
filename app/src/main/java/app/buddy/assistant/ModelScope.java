package app.buddy.assistant;

/**
 * Where ModelScope has the same files as the models Buddy offers from Hugging Face, which can't be reached in mainland
 * China: modelscope.cn, there, and for Buddy's own two files modelscope.ai, its site for other countries, which can be
 * reached there too (2026-12-29, asked from servers in China: 7 of 8 got an answer, none of 8 from Hugging Face). Found by checksum: each address names one version of a repository, so what is behind it
 * stays the same, and the download is checked against that SHA-256 as ever (linux/onphone-get), whoever put it there.
 * A file that isn't in this list comes from Hugging Face. No Android here: tools/modelscope-test.sh tries it, and with
 * "live" asks the site.
 */
final class ModelScope {
    private static final String SITE = "https://modelscope.cn/models/", ABROAD = "https://www.modelscope.ai/models/";
    private static final String QWEN4 = "unsloth/Qwen4-35B-A3B-GGUF/resolve/926874980b8daeb472a04dbf521236a97e0f2327/UD-IQ1_S/",
            PARAKEET = "lorneluo/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/ce5714bb062b503dd6dbeedfe20e3a3ec8dc8e09/";

    /** SHA-256, and the file's place there: in SITE, or its whole address. */
    static final String[][] FILES = {
            {"72d056066f34362adcecf6b76995de67ad899f6f33dfe9079593c1acd2984191",
                    "litert-community/gemma-4-E2B-it-litert-lm/resolve/83ef95024c0011fde0f1cfe3d524b545ee5becf4/gemma-4-E2B-it_Google_Tensor_G5.litertlm"},
            {"fa401b55b07ee70a54c6dae3903c783a6e65064312529ea57175cb5f8dec6634",
                    "google/gemma-4-E2B-it-qat-q4_0-gguf/resolve/2c2aec4a9e2e68356e3cfaab5d244f8e1bea825b/gemma-4-E2B_q4_0-it.gguf"},
            {"676c35070db6dbe52f93e9c864ee0fba4eddea94b9c875d9cb10daff453fbaee",
                    "google/gemma-4-E4B-it-qat-q4_0-gguf/resolve/951f984cd19bb29dd003b7a823b6e9ea0f402680/gemma-4-E4B_q4_0-it.gguf"},
            {"cd70221bebaee0503e0f6717e174250cd7825aa88438b3aabec9ad55731d9bb1",
                    "unsloth/Qwen3.5-2B-GGUF/resolve/90057e31161eb95cc0bc1413c4f53b44de9b49c8/Qwen3.5-2B-Q4_0.gguf"},
            {"298fcb5fe7a77ccc79745ae24751560c5ac56874caff4bb39b1f2055bd72b8bb",
                    "unsloth/Qwen3.5-4B-GGUF/resolve/167b4afc359863325cb4164418c715421b4e9118/Qwen3.5-4B-Q4_0.gguf"},
            // (the version before the first file changed there: Buddy's experts were made for this one)
            {"4356054864a5999aabbf931e13198f0c05bc3e9a65f95ab625caa412a2ce25ee", QWEN4 + "Qwen4-35B-A3B-UD-IQ1_S-00001-of-00002.gguf"},
            {"419b93856e79a6f2338160d98d3b6b75042c57786af92c3010405b7b808dc4b4", QWEN4 + "Qwen4-35B-A3B-UD-IQ1_S-00002-of-00002.gguf"},
            {"90806094f7050db6c351288ac29b1a9f30496e02c2668cdfdf073bc90d61950c", ABROAD
                    + "ghorbelhamdi/Qwen4-35B-A3B-buddy-experts/resolve/1192087418e7fcca7e20b8a392820a7bc2d0e12e/experts-q8-2bit.bme"},
            {"eaf2ebe86871055a18785b2dc2ab57879db6da36bf6d01bf0a5742aef5870e17",
                    "OpenBMB/MiniCPM5-15B-A2.5B-Q3_gud-LCO-GGUF/resolve/3b438effed91d75f2d8ef64cb37d58ffd6560738/MiniCPM5-15B-A2_5B-Q3_gud-LCO.gguf"},
            {"fde0fabf9b595f32952dc02e6a2906a192e7c7e4e64e1e5ff0a4dc07ab5e146b", ABROAD
                    + "ghorbelhamdi/gemma-4-E2B-buddy-GGUF/resolve/5fff2f30296281ae5abd42c226fc63804d3eb597/gemma-4-E2B-buddy-Q6_K.gguf"},
            {"d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d", PARAKEET + "tokens.txt"},
            {"0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5", PARAKEET + "decoder.int8.onnx"},
            {"cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98", PARAKEET + "joiner.int8.onnx"},
            {"1afbe69c1ffdabee94755f42e4daf1d93549131a3da11356bda84fcef0f2c479", PARAKEET + "encoder.int8.onnx"},
    };

    private ModelScope() {
    }

    /** Where the file with that SHA-256 is there, or null when Buddy knows of none. */
    static String address(String sha256) {
        for (String[] f : FILES) if (f[0].equals(sha256)) return f[1].startsWith("https://") ? f[1] : SITE + f[1];
        return null;
    }
}
