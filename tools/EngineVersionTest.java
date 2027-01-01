package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONObject;

/** Run by tools/engineversion-test.sh. */
public final class EngineVersionTest {
    private static int checks, failed;

    private static void check(String what, Object got, Object want) {
        checks++;
        if (String.valueOf(got).equals(String.valueOf(want))) return;
        failed++;
        System.out.println("FAIL " + what + ": got " + got + ", not " + want);
    }

    private static final String A = new String(new char[64]).replace('\0', 'a'), B = new String(new char[64]).replace('\0', 'b');

    private static JSONObject file(String name, long size, String digest) {
        return new JSONObject().put("name", name).put("size", size).put("digest", digest).put("browser_download_url", "https://evil.example/x");
    }

    private static JSONObject release(String tag, JSONObject... files) {
        JSONArray l = new JSONArray();
        for (JSONObject f : files) l.put(f);
        return new JSONObject().put("tag_name", tag).put("published_at", "2026-12-30T20:01:57Z").put("prerelease", true).put("assets", l);
    }

    private static JSONObject good(String tag) {
        return release(tag, file("llama-" + tag + "-bin-win-cpu-x64.zip", 5, "sha256:" + A), file("llama-" + tag + "-bin-android-arm64.tar.gz", 82, "sha256:" + B),
                file("llama-" + tag + "-bin-android-arm64-snapdragon.tar.gz", 71, "sha256:" + A));
    }

    public static void main(String[] a) throws Exception {
        String[][] names = {{"b12847", "b12847"}, {" B12847 ", "b12847"}, {"12847", "b12847"}, {"v1.2.0", "v1.2.0"}, {"v1.2", "v1.2"},
                {"https://github.com/ggml-org/llama.cpp/releases/tag/b12847", "b12847"}, {"github.com/ggml-org/llama.cpp/releases/tag/b12847?x=1", "b12847"},
                {"https://github.com/ggml-org/llama.cpp/releases/download/b12847/llama-b12847-bin-android-arm64.tar.gz", "b12847"},
                {"https://github.com/other/llama.cpp/releases/tag/b12847", null}, {"https://evil.example/ggml-org/llama.cpp/releases/tag/b12847", null},
                {"", null}, {"b1", null}, {"latest", null}, {"b12847/../../x", null}, {"b12847 b1", null}, {"master", null}, {"v1.2.0-rc", null}};
        for (String[] n : names) check("typed " + n[0], EngineVersion.name(n[0]), n[1]);

        EngineVersion v = EngineVersion.of(good("b13842"));
        check("its name", v.tag, "b13842");
        check("its day", v.day, "2026-12-30");
        check("Snapdragon", v.url(true) + " " + v.sha(true) + " " + v.size(true), "https://github.com/ggml-org/llama.cpp/releases/download/b13842/"
                + "llama-b13842-bin-android-arm64-snapdragon.tar.gz " + A + " 71");
        check("plain", v.url(false) + " " + v.sha(false) + " " + v.size(false), "https://github.com/ggml-org/llama.cpp/releases/download/b13842/"
                + "llama-b13842-bin-android-arm64.tar.gz " + B + " 82");
        check("no files", EngineVersion.of(release("v1.2.0")), null);
        check("one of two", EngineVersion.of(release("b13842", file("llama-b13842-bin-android-arm64.tar.gz", 82, "sha256:" + B))), null);
        check("no checksum", EngineVersion.of(release("b13842", file("llama-b13842-bin-android-arm64.tar.gz", 82, null),
                file("llama-b13842-bin-android-arm64-snapdragon.tar.gz", 71, "sha256:" + A))), null);
        check("far too big", EngineVersion.of(release("b13842", file("llama-b13842-bin-android-arm64.tar.gz", 1L << 40, "sha256:" + B),
                file("llama-b13842-bin-android-arm64-snapdragon.tar.gz", 71, "sha256:" + A))), null);
        check("another name", EngineVersion.of(good("nightly/../b1")), null);
        check("a draft", EngineVersion.of(good("b13842").put("draft", true)), null);
        check("nothing in it", EngineVersion.of(new JSONObject()), null);
        check("the newest has files", EngineVersion.newest(new JSONArray().put(release("v1.3.0")).put(JSONObject.NULL).put(good("b13842")).put(good("b13841"))).tag, "b13842");
        check("none has", EngineVersion.newest(new JSONArray().put(release("v1.3.0"))), null);

        EngineVersion k = EngineVersion.kept(v.keep());
        check("kept", k.tag + k.day + k.url(true) + k.sha(true) + k.size(true) + k.sha(false) + k.size(false),
                v.tag + v.day + v.url(true) + v.sha(true) + v.size(true) + v.sha(false) + v.size(false));
        for (String s : new String[]{null, "", "{}", "x", "[]", v.keep().replace("b13842", "../b1"), v.keep().replace(A, "a")}) check("not kept: " + s, EngineVersion.kept(s), null);

        check("no library", EngineVersion.unusable("CPU: CANNOT LINK EXECUTABLE \"x\": library \"libfoo.so\" not found"), true);
        check("an option it doesn't take", EngineVersion.unusable("GPU: error: invalid argument: --no-webui"), true);
        check("another log", EngineVersion.unusable("NPU: " + EngineVersion.UNKNOWN_LOG), true);
        String old = "0.01.2 E llama_model_load: error loading model: error loading model architecture: unknown model architecture: 'minicpm5_moe'";
        check("a new model isn't its fault", EngineVersion.unusable(old), false);
        check("nor a phone without room", EngineVersion.unusable("GPU: ggml_opencl: failed to allocate buffer"), false);
        check("nor one that takes long", EngineVersion.unusable("It didn't get ready in 3 minutes."), false);
        check("a refused value", EngineVersion.unusable(EngineTurn.why("error while handling argument \"--reasoning\": unknown value\n\nusage:\n--reasoning on|off\n\n\nto show complete usage, run with -h\n")), true);
        check("no such chip here", EngineVersion.unusable(EngineTurn.why("error while handling argument \"-dev\": invalid device: HTP0\n\nusage:\n-dev x\n\n\nto show complete usage, run with -h\n")), false);
        check("newer", v.newer(EngineVersion.of(good("b12800"))), true);
        check("not newer than itself", v.newer(v), false);
        check("a name of the other kind", EngineVersion.of(good("v1.2.0")).newer(v), false);
        check("too old for the model", EngineVersion.tooOld(old), true);
        check("too old for its tokenizer", EngineVersion.tooOld("error loading model vocabulary: unknown pre-tokenizer type: 'x'"), true);
        check("not too old", EngineVersion.tooOld("failed to allocate buffer"), false);

        if (a.length > 0 && a[0].equals("live")) {
            EngineVersion n = EngineVersion.find(null), t = EngineVersion.find("b12800");
            System.out.println("newest: " + n.tag + " " + n.day + " " + n.size(true) + " " + n.sha(true));
            check("b12800, as Buddy has it", t.sha(true) + t.sha(false), "e836a0eca9116079a9293b222bcbc668bc8f5f8806bb878fcde5508d0da78fb8"
                    + "62ca4badf855f7ce0645f14afb4dd0902844ef40517bdef906b1d2ca96b6d138");
            check("one that isn't there", EngineVersion.find("b99999"), null);
        }
        System.out.println("engine version: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
